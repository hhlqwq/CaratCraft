package com.platform.modules.mall.service;

import com.platform.common.utils.JsonContract;
import com.platform.modules.sys.service.BusinessOrganization;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 单工作室的可视首页、配送资费和营业规则, 与微信凭据及支付密钥隔离. */
@Service
@RequiredArgsConstructor
public class StorefrontSettings {
    private static final String LANDING_DRAFT = "LANDING_DRAFT";
    private final JdbcTemplate jdbc;
    private final BusinessOrganization studio;

    @org.springframework.beans.factory.annotation.Value("${caratcraft.environment:${CARATCRAFT_ENV:production}}")
    private String environment = "production";

    /** 首页固定内容槽, 实物图和关联合规商品从服务端记录验证. */
    public record Landing(
            int revision,
            String name,
            String description,
            String heroUrl,
            Integer heroGoodsId,
            String logoUrl,
            List<String> carousel,
            List<Integer> featuredGoods,
            List<Integer> featuredTemplates,
            List<Campaign> campaigns,
            List<String> managedCarousels) {
        /** 保留使用既有首页字段的调用方. */
        public Landing(int revision, String name, String description, String heroUrl,
                Integer heroGoodsId, String logoUrl, List<String> carousel,
                List<Integer> featuredGoods, List<Integer> featuredTemplates) {
            this(revision, name, description, heroUrl, heroGoodsId, logoUrl, carousel,
                    featuredGoods, featuredTemplates, null, null);
        }
    }

    /** 首页追加轮播槽位, 顺序由发布数组决定. */
    public record Campaign(String page, String photo, String title, String secondLine,
            String subtitle, String action, Integer id, boolean enabled, boolean side, String alignment) {
        /** 历史首页延用默认居左和原图构图. */
        public Campaign(String page, String photo, String title, String secondLine,
                String subtitle, String action, Integer id, boolean enabled) {
            this(page, photo, title, secondLine, subtitle, action, id, enabled, false, "LEFT");
        }
    }

    /** 现有订单的运费列使用整数元, 满额包邮门槛支持分. */
    public record Delivery(
            int revision,
            int fee,
            BigDecimal freeAt,
            int dispatchDays,
            String description,
            String shipFrom,
            String returnAddress) {}

    /** 公开展示当前发布内容, 未配置时保留既有店名与零运费. */
    public Map<String, Object> current() {
        return publicStorefront(studio.defaultOrganization());
    }

    /** 读取指定工作室的发布内容, 同一范围内过滤公开链接及字段. */
    private Map<String, Object> publicStorefront(String shop) {
        var result = new LinkedHashMap<>(read(shop, "LANDING"));
        if (result.get("heroGoodsId") instanceof Number goods
                && !publicLink(shop, goods.intValue())) {
            result.put("heroGoodsId", null);
        }
        var delivery = new LinkedHashMap<>(read(shop, "DELIVERY"));
        delivery.remove("shipFrom");
        delivery.remove("returnAddress");
        result.put("delivery", delivery);
        if (shop != null) {
            result.put("recommendations", links(shop, result.remove("featuredGoods"), false));
            result.put(
                    "templateRecommendations",
                    links(shop, result.remove("featuredTemplates"), true));
            if (result.get("campaigns") instanceof List<?> campaigns) {
                result.put("campaigns", campaigns.stream().filter(candidate ->
                        candidate instanceof Map<?, ?> slide && Boolean.TRUE.equals(slide.get("enabled"))
                                && linkedCampaign(shop, slide.get("action"), slide.get("id"))).toList());
            }
        }
        return result;
    }

    /** 商家编辑页保留停用与暂时下架的轮播记录. */
    public Map<String, Object> campaignEditor() {
        String shop = requireShop();
        var result = publicStorefront(shop);
        result.putAll(read(shop, "LANDING"));
        boolean matchesMiniappWorkspace;
        try {
            matchesMiniappWorkspace = shop.equals(studio.defaultOrganization());
        } catch (IllegalStateException invalidDefault) {
            // 默认工作室暂不可用时仍可编辑本店运营内容, 禁止读取公开预览数据.
            matchesMiniappWorkspace = false;
        }
        result.put("matchesMiniappWorkspace", matchesMiniappWorkspace);
        return result;
    }

    /** 发货和售后寄回地址只用于授权后台, 商城保留公开运费及配送说明. */
    public Map<String, Object> deliveryDetails() {
        return read(requireShop(), "DELIVERY");
    }

    /** 仅返回同店且目前在售的配置项, 保留店铺自行设置的顺序. */
    private List<Map<String, Object>> links(String shop, Object raw, boolean custom) {
        if (!(raw instanceof List<?> values)) {
            return List.of();
        }
        return values.stream()
                .limit(12)
                .filter(Number.class::isInstance)
                .map(Number.class::cast)
                .flatMap(id -> linkedGoods(shop, id.intValue(), custom).stream())
                .toList();
    }

    /** 判断首页链接当前是否对顾客开放, 正式端不能使用验收数据链接. */
    private boolean publicLink(String shop, int id) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM mall_goods WHERE scope_org_no=? AND id=?"
                        + " AND is_delete=0 AND is_on_sale=1 AND (? OR reference_sample=0))",
                Boolean.class, shop, id, "local".equals(environment) || "lan".equals(environment)));
    }

    /** 以现有定制配置区分购物入口, 且不公开下架或范围外的商品. */
    private List<Map<String, Object>> linkedGoods(String shop, int id, boolean custom) {
        return jdbc.queryForList(
                """
                SELECT g.id,g.name,g.primary_pic_url AS photo,g.retail_price AS price,g.reference_sample AS referenceSample
                FROM mall_goods g LEFT JOIN CC_CUSTOM_PRODUCT p ON p.goods_id=g.id
                WHERE g.scope_org_no=? AND g.id=? AND g.is_delete=0 AND g.is_on_sale=1
                AND (? OR g.reference_sample=0)
                AND (CASE WHEN ? THEN COALESCE(p.enabled,0)=1 ELSE p.goods_id IS NULL END)
                """,
                shop,
                id,
                "local".equals(environment) || "lan".equals(environment),
                custom);
    }

    /** 经营界面只从当前已授权工作室的目录选择在售、可链接记录. */
    public List<Map<String, Object>> choices(String keyword) {
        String search = text(keyword, 64);
        return jdbc.queryForList(
                """
                SELECT g.id,g.name,g.primary_pic_url AS photo,g.retail_price AS price,
                       COALESCE(p.enabled,0)=1 AS customized
                FROM mall_goods g LEFT JOIN CC_CUSTOM_PRODUCT p ON p.goods_id=g.id
                WHERE g.scope_org_no=? AND g.is_delete=0 AND g.is_on_sale=1
                  AND (?='' OR INSTR(g.name,?)>0 OR INSTR(g.goods_sn,?)>0)
                ORDER BY g.id DESC LIMIT 40
                """,
                requireShop(),
                search,
                search,
                search);
    }

    /** 统一查找当前工作室已引用的图片、视频与模型, 相同路径显示实际引用数. */
    public List<Map<String, Object>> assets(String category, String keyword) {
        var type = text(category, 20);
        var search = text(keyword, 64);
        String shop = requireShop();
        return jdbc.queryForList(
                """
                WITH assets AS (
                    SELECT 'GOODS' AS category,CONVERT(name USING utf8mb4) COLLATE utf8mb4_general_ci AS name,
                        CONVERT(primary_pic_url USING utf8mb4) COLLATE utf8mb4_bin AS url
                    FROM mall_goods WHERE scope_org_no=? AND is_delete=0
                    UNION ALL SELECT 'GOODS',CONVERT(g.name USING utf8mb4) COLLATE utf8mb4_general_ci,
                        CONVERT(p.img_url USING utf8mb4) COLLATE utf8mb4_bin FROM mall_goods_gallery p
                    JOIN mall_goods g ON g.id=p.goods_id WHERE g.scope_org_no=? AND g.is_delete=0
                    UNION ALL SELECT 'VIDEO',CONVERT(name USING utf8mb4) COLLATE utf8mb4_general_ci,
                        CONVERT(video_url USING utf8mb4) COLLATE utf8mb4_bin FROM mall_goods WHERE scope_org_no=? AND is_delete=0
                    UNION ALL SELECT 'MATERIAL',CONVERT(name USING utf8mb4) COLLATE utf8mb4_general_ci,
                        CONVERT(photo_url USING utf8mb4) COLLATE utf8mb4_bin FROM CC_MATERIAL WHERE scope_org_no=?
                    UNION ALL SELECT 'MODEL',CONVERT(o.name USING utf8mb4) COLLATE utf8mb4_general_ci,
                        CONVERT(v.resource_json->>'$.modelUrl' USING utf8mb4) COLLATE utf8mb4_bin
                    FROM CC_MATERIAL_VISUAL_REVISION v JOIN CC_COMPONENT_OPTION o ON o.id=v.option_id
                    JOIN mall_goods g ON g.id=o.goods_id WHERE g.scope_org_no=?
                    UNION ALL SELECT 'LANDING',_utf8mb4'首页主图' COLLATE utf8mb4_general_ci,
                        CONVERT(content_json->>'$.heroUrl' USING utf8mb4) COLLATE utf8mb4_bin
                    FROM CC_STOREFRONT_SETTING WHERE scope_org_no=? AND section='LANDING'
                    UNION ALL SELECT 'UPLOAD',_utf8mb4'店铺上传图片' COLLATE utf8mb4_general_ci,
                        CONVERT(URL USING utf8mb4) COLLATE utf8mb4_bin
                    FROM SYS_OSS WHERE CREATE_USER_ORG_NO=? AND LOWER(URL) REGEXP '[.](jpe?g|png|webp|gif)$'
                )
                SELECT category,MAX(name) AS name,url,COUNT(*) AS referencesCount,
                    EXISTS(SELECT 1 FROM SYS_OSS WHERE CREATE_USER_ORG_NO=? AND BINARY URL=BINARY assets.url)
                        AS selectable
                FROM assets WHERE url IS NOT NULL AND url<>'' AND url<>'null'
                    AND (?='' OR category=?) AND (?='' OR INSTR(name,?)>0)
                GROUP BY category,url ORDER BY category,MAX(name),url LIMIT 120
                """,
                shop,
                shop,
                shop,
                shop,
                shop,
                shop,
                shop,
                shop,
                type,
                type,
                search,
                search);
    }

    /** 现有商品、材料、视觉版本及首页历史引用的地址应保留登记. */
    public boolean assetReferenced(String url) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                        SELECT EXISTS(SELECT 1 FROM mall_goods WHERE primary_pic_url=? OR list_pic_url=? OR video_url=?)
                            OR EXISTS(SELECT 1 FROM mall_goods_gallery WHERE img_url=?)
                            OR EXISTS(SELECT 1 FROM CC_MATERIAL WHERE photo_url=?)
                            OR EXISTS(SELECT 1 FROM CC_COMPONENT_OPTION WHERE asset_url=?)
                            OR EXISTS(SELECT 1 FROM CC_MATERIAL_VISUAL_REVISION WHERE resource_json->>'$.modelUrl'=?)
                            OR EXISTS(SELECT 1 FROM CC_STOREFRONT_SETTING WHERE JSON_SEARCH(content_json,'one',?) IS NOT NULL)
                            OR EXISTS(SELECT 1 FROM CC_BUSINESS_SETTING_HISTORY
                                      WHERE setting_key='LANDING' AND JSON_SEARCH(content_json,'one',?) IS NOT NULL)
                        """,
                        Boolean.class,
                        url,
                        url,
                        url,
                        url,
                        url,
                        url,
                        url,
                        url,
                        url));
    }

    /** 只可保存本工作室已登记的实拍图及在售链接. */
    @Transactional
    public void landing(Landing form) {
        String shop = requireShop();
        store(shop, "LANDING", form.revision(), landingContent(shop, form), true);
    }

    /** 读取工作室私有草稿, 商城和发布记录均不使用该配置. */
    public Map<String, Object> landingDraft() {
        return read(requireShop(), LANDING_DRAFT);
    }

    /** 保存与已发布版本隔离的草稿, 并返回新版本用于继续编辑. */
    public Map<String, Object> saveLandingDraft(Landing form) {
        String shop = requireShop();
        store(shop, LANDING_DRAFT, form.revision(), landingContent(shop, form), false);
        return read(shop, LANDING_DRAFT);
    }

    /** 草稿和发布都验证图片及引用是否属于当前工作室. */
    private Map<String, Object> landingContent(String shop, Landing form) {
        var previous = read(shop, "LANDING");
        String url = picture(shop, form.heroUrl(), previous.get("heroUrl"));
        String logo = picture(shop, form.logoUrl(), previous.get("logoUrl"));
        var album = form.carousel() == null ? List.<String>of() : form.carousel();
        if (album.size() > 5) {
            throw new IllegalArgumentException("首页轮播最多5张照片");
        }
        List<String> images =
                album.stream()
                        .filter(java.util.Objects::nonNull)
                        .map(
                                image ->
                                        picture(
                                                shop,
                                                image,
                                                previous.get("carousel") instanceof List<?> old
                                                                && old.contains(image)
                                                        ? image
                                                        : null))
                        .filter(image -> !image.isEmpty())
                        .distinct()
                        .toList();
        if (form.heroGoodsId() != null && !java.util.Objects.equals(previous.get("heroGoodsId"), form.heroGoodsId())
                && !available(shop, form.heroGoodsId())) {
            throw new IllegalArgumentException("请选择本店在售商品");
        }
        var body = new LinkedHashMap<String, Object>();
        body.put("name", text(form.name(), 36));
        body.put("description", text(form.description(), 320));
        body.put("heroUrl", url);
        body.put("heroGoodsId", url.isEmpty() ? null : form.heroGoodsId());
        body.put("logoUrl", logo);
        body.put("carousel", images);
        body.put("featuredGoods", recommend(shop, form.featuredGoods(), previous.get("featuredGoods"), false));
        body.put("featuredTemplates", recommend(shop, form.featuredTemplates(), previous.get("featuredTemplates"), true));
        body.put("campaigns", form.campaigns() == null
                ? previous.getOrDefault("campaigns", List.of())
                : campaignContent(shop, form.campaigns(), previous.get("campaigns")));
        List<String> managed = form.managedCarousels();
        if (managed != null && managed.stream().anyMatch(
                page -> !"DIY".equals(page) && !"SHOP".equals(page))) {
            throw new IllegalArgumentException("轮播分区无效");
        }
        body.put("managedCarousels", managed == null
                ? previous.getOrDefault("managedCarousels", List.of())
                : managed.stream().distinct().toList());
        return body;
    }

    /** 过滤下架的轮播目标, 店铺固定入口无需商品编号. */
    private boolean linkedCampaign(String shop, Object action, Object id) {
        if ("post".equals(action)) {
            return id instanceof Number target && inspirationAvailable(shop, target.intValue());
        }
        if ("goods".equals(action) || "template".equals(action)) {
            return id instanceof Number target
                    && !linkedGoods(shop, target.intValue(), "template".equals(action)).isEmpty();
        }
        return id == null && action instanceof String value
                && List.of("templates", "diy", "products", "inspiration", "explore").contains(value);
    }

    /** 灵感运营可选择本工作室已公开的作品, 不读取作者资料. */
    public List<Map<String, Object>> inspirationChoices(String keyword) {
        String search = text(keyword, 64);
        return jdbc.queryForList("""
                SELECT id,title AS name FROM CC_COMMUNITY_POST
                WHERE scope_org_no=? AND status='PUBLISHED' AND (?='' OR INSTR(title,?)>0)
                ORDER BY id DESC LIMIT 40
                """, requireShop(), search, search);
    }

    /** 发布和公开输出共用作品状态及归属校验. */
    private boolean inspirationAvailable(String shop, int id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM CC_COMMUNITY_POST
                    WHERE scope_org_no=? AND id=? AND status='PUBLISHED')
                """, Boolean.class, shop, id));
    }

    /** 复用首页图片与同店商品校验, 配置仍保存在原首页发布版本. */
    private List<Campaign> campaignContent(String shop, List<Campaign> campaigns, Object previous) {
        if (campaigns.size() > 9 || campaigns.stream().anyMatch(item -> item == null || item.page() == null)) {
            throw new IllegalArgumentException("首页运营内容数量或分区无效");
        }
        var limits = Map.of("DIY", 2, "SHOP", 2, "DIY_PRIMARY", 1, "SHOP_PRIMARY", 1,
                "DIY_BANNER", 1, "SHOP_BANNER", 1, "INSPIRATION", 1);
        for (var limit : limits.entrySet()) {
            if (campaigns.stream().filter(item -> limit.getKey().equals(item.page())).count() > limit.getValue()) {
                throw new IllegalArgumentException("运营分区已达到内容数量上限");
            }
        }
        var result = new java.util.ArrayList<Campaign>();
        for (Campaign slide : campaigns) {
            var actions = switch (slide.page()) {
                case "DIY", "DIY_PRIMARY", "DIY_BANNER" -> List.of("templates", "template", "inspiration");
                case "SHOP", "SHOP_PRIMARY", "SHOP_BANNER" -> List.of("products", "goods", "diy", "inspiration");
                case "INSPIRATION" -> List.of("explore", "post", "diy");
                default -> List.<String>of();
            };
            boolean retainedTarget = previous instanceof List<?> old && old.stream().anyMatch(entry ->
                    entry instanceof Map<?, ?> map && Boolean.TRUE.equals(map.get("enabled"))
                            && java.util.Objects.equals(map.get("action"), slide.action())
                            && java.util.Objects.equals(map.get("id"), slide.id()));
            if (slide.action() == null
                    || !actions.contains(slide.action())
                    || (slide.enabled() && !retainedTarget && !linkedCampaign(shop, slide.action(), slide.id()))) {
                throw new IllegalArgumentException("请选择当前首页可用的链接目标");
            }
            Object existing = previous instanceof List<?> old && old.stream().anyMatch(entry ->
                    entry instanceof Map<?, ?> map && java.util.Objects.equals(map.get("photo"), slide.photo()))
                    ? slide.photo() : null;
            String image = builtInCampaignPhoto(slide.photo())
                    ? slide.photo() : picture(shop, slide.photo(), existing);
            String title = text(slide.title(), 14);
            if (image.isEmpty() || title.isEmpty()) {
                throw new IllegalArgumentException("轮播须填写标题并上传店铺图片");
            }
            result.add(new Campaign(slide.page(), image, title, text(slide.secondLine(), 14),
                    text(slide.subtitle(), 30), slide.action(), slide.id(), slide.enabled(), slide.side(),
                    "CENTER".equals(slide.alignment()) ? "CENTER" : "LEFT"));
        }
        return result;
    }

    /** 允许明确列出的品牌内置图参加同一首页运营流程. */
    private boolean builtInCampaignPhoto(String url) {
        return url != null && List.of(
                        "diy-campaign.jpg", "atelier-campaign.jpg", "shop-campaign.jpg", "shop-strand.jpg",
                        "editorial-pearl-bracelet.jpg", "inspiration-wear.jpg", "editorial-gourd-pendant.jpg",
                        "design-parts-banner.jpg", "gold-pearl-study.jpg")
                .stream()
                .anyMatch(name -> url.equals("/static/images/brand/" + name))
                || "/static/images/reference-jewelry/pearl-bracelet.jpg".equals(url);
    }

    /** 新图必须登记在本店, 商家可保留该首页已发布的参考图. */
    private String picture(String shop, String value, Object current) {
        String url = text(value, 1000);
        if (!url.isEmpty()
                && !url.equals(current)
                && !Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM SYS_OSS WHERE BINARY URL=? AND"
                                        + " CREATE_USER_ORG_NO=?)",
                                Boolean.class,
                                url,
                                shop))) {
            throw new IllegalArgumentException("首页图必须是本店已登记的实拍图");
        }
        return url;
    }

    /** 推荐只使用实际有权发布的类型和在售项目. */
    private List<Integer> recommend(String shop, List<Integer> requested, Object previous, boolean custom) {
        var ids = requested == null ? List.<Integer>of() : requested;
        var retained = previous instanceof List<?> old ? old : List.of();
        if (ids.size() > 12
                || ids.stream()
                        .anyMatch(id -> id == null || (!retained.contains(id) && linkedGoods(shop, id, custom).isEmpty()))) {
            throw new IllegalArgumentException("推荐列表只接受本店在售的相应商品或定制模板，最多12项");
        }
        return ids.stream().distinct().toList();
    }

    /** 配送配置只改变之后的结算, 已有订单保持原资费. */
    @Transactional
    public void delivery(Delivery form) {
        if (form.fee() < 0
                || form.fee() > 9999
                || form.dispatchDays() < 0
                || form.dispatchDays() > 90
                || form.freeAt() != null
                        && (form.freeAt().signum() <= 0
                                || form.freeAt().scale() > 2
                                || form.freeAt().compareTo(new BigDecimal("999999.99")) > 0)) {
            throw new IllegalArgumentException("填写有效的配送费、包邮门槛及预计发货天数");
        }
        var body = new LinkedHashMap<String, Object>();
        body.put("fee", form.fee());
        body.put("freeAt", form.freeAt());
        body.put("dispatchDays", form.dispatchDays());
        body.put("description", text(form.description(), 500));
        String shop = requireShop();
        var previous = read(shop, "DELIVERY");
        body.put("shipFrom", address(form.shipFrom(), previous.get("shipFrom")));
        body.put("returnAddress", address(form.returnAddress(), previous.get("returnAddress")));
        store(shop, "DELIVERY", form.revision(), body, true);
    }

    /** 旧客户端未提交新字段时保留原地址, 明确提交空字符串时清空. */
    private String address(String value, Object previous) {
        return value == null && previous instanceof String stored ? stored : text(value, 300);
    }

    /** 标准商品的金额统一用于结算预览和正式建单, 定制运费进入正式报价快照. */
    public int goodsFreight(BigDecimal subtotal) {
        var delivery = read(studio.defaultOrganization(), "DELIVERY");
        Object threshold = delivery.get("freeAt");
        if (subtotal.signum() <= 0
                || threshold instanceof Number value
                        && subtotal.compareTo(new BigDecimal(value.toString())) >= 0) {
            return 0;
        }
        return ((Number) delivery.getOrDefault("fee", 0)).intValue();
    }

    /** 工作室只可查看已经真实发布的经营配置历史. */
    public java.util.List<Map<String, Object>> history(String section) {
        if (!java.util.Set.of("LANDING", "DELIVERY", "WARRANTY").contains(section)) {
            throw new IllegalArgumentException("经营配置类别无效");
        }
        return jdbc.query(
                """
                SELECT revision,created_at,content_json FROM CC_BUSINESS_SETTING_HISTORY
                WHERE scope_org_no=? AND setting_key=? ORDER BY revision DESC LIMIT 30
                """,
                (row, index) ->
                        Map.of(
                                "revision",
                                row.getInt("revision"),
                                "publishedAt",
                                row.getTimestamp("created_at"),
                                "content",
                                JsonContract.object(row.getString("content_json"))),
                requireShop(),
                section);
    }

    /** 使用工作室确认的作用域读取任意公开配置. */
    private Map<String, Object> read(String shop, String section) {
        if (shop == null) {
            return Map.of("revision", 0);
        }
        return jdbc
                .query(
                        """
                        SELECT revision,content_json FROM CC_STOREFRONT_SETTING WHERE scope_org_no=? AND section=?
                        """,
                        (row, index) -> {
                            @SuppressWarnings("unchecked")
                            Map<String, Object> content =
                                    JsonContract.read(
                                            row.getString("content_json"), LinkedHashMap.class);
                            content.put("revision", row.getInt("revision"));
                            return content;
                        },
                        shop,
                        section)
                .stream()
                .findFirst()
                .orElse(Map.of("revision", 0));
    }

    /** 使用真实版本防止并行编辑覆盖, 初次添加也禁止覆盖已存在记录. */
    private void store(
            String shop, String section, int revision, Map<String, Object> body, boolean publish) {
        String json = JsonContract.write(body);
        int changed =
                revision == 0
                        ? jdbc.update(
                                """
                                INSERT IGNORE INTO CC_STOREFRONT_SETTING(scope_org_no,section,revision,content_json) VALUES (?,?,1,?)
                                """,
                                shop,
                                section,
                                json)
                        : jdbc.update(
                                """
                                UPDATE CC_STOREFRONT_SETTING SET content_json=?,revision=revision+1
                                WHERE scope_org_no=? AND section=? AND revision=?
                                """,
                                json,
                                shop,
                                section,
                                revision);
        if (changed != 1) {
            throw new IllegalArgumentException("设置已更新, 请刷新后重试");
        }
        if (!publish) {
            return;
        }
        jdbc.update(
                """
                INSERT INTO CC_BUSINESS_SETTING_HISTORY(scope_org_no,setting_key,revision,content_json)
                VALUES (?,?,?,?)
                """,
                shop,
                section,
                revision + 1,
                json);
    }

    /** 商品链接不会公开其他机构或已下架商品. */
    private boolean available(String shop, int id) {
        return Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                        SELECT EXISTS(SELECT 1 FROM mall_goods WHERE scope_org_no=? AND id=? AND is_delete=0 AND is_on_sale=1)
                        """,
                        Boolean.class,
                        shop,
                        id));
    }

    /** 不猜测已有环境的工作室标识. */
    private String requireShop() {
        String shop = studio.defaultOrganization();
        if (shop == null) {
            throw new IllegalArgumentException("请先启用当前工作室");
        }
        return shop;
    }

    /** 文本内容按固定显示位置限制长度. */
    private String text(String raw, int size) {
        if (raw != null && raw.length() > size) {
            throw new IllegalArgumentException("配置内容超过允许的长度");
        }
        return raw == null ? "" : raw.trim();
    }
}
