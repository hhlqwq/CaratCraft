package com.platform.modules.mall.service;

import com.platform.common.utils.JsonContract;
import com.platform.modules.sys.service.BusinessOrganization;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/** 单工作室的可视首页、配送资费和营业规则, 与微信凭据及支付密钥隔离. */
@Service
@RequiredArgsConstructor
public class StorefrontSettings {
    private final JdbcTemplate jdbc;
    private final BusinessOrganization studio;

    /** 首页固定内容槽, 实物图和关联合规商品从服务端记录验证. */
    public record Landing(
            int revision, String name, String description, String heroUrl, Integer heroGoodsId) {}

    /** 现有订单的运费列使用整数元, 满额包邮门槛支持分. */
    public record Delivery(
            int revision, int fee, BigDecimal freeAt, int dispatchDays, String description) {}

    /** 公开展示当前发布内容, 未配置时保留既有店名与零运费. */
    public Map<String, Object> current() {
        String shop = studio.defaultOrganization();
        var result = new LinkedHashMap<>(read(shop, "LANDING"));
        if (result.get("heroGoodsId") instanceof Number goods
                && !available(shop, goods.intValue())) {
            result.put("heroGoodsId", null);
        }
        result.put("delivery", read(shop, "DELIVERY"));
        return result;
    }

    /** 只可保存本工作室已登记的实拍图及在售链接. */
    @Transactional
    public void landing(Landing form) {
        String shop = requireShop();
        String url = text(form.heroUrl(), 1000);
        if (!url.isEmpty()
                && !Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM SYS_OSS WHERE URL=? AND"
                                        + " CREATE_USER_ORG_NO=?)",
                                Boolean.class,
                                url,
                                shop))) {
            throw new IllegalArgumentException("首页图必须是本店登记的实拍图");
        }
        if (form.heroGoodsId() != null && !available(shop, form.heroGoodsId())) {
            throw new IllegalArgumentException("请选择本店在售商品");
        }
        var body = new LinkedHashMap<String, Object>();
        body.put("name", text(form.name(), 36));
        body.put("description", text(form.description(), 320));
        body.put("heroUrl", url);
        body.put("heroGoodsId", url.isEmpty() ? null : form.heroGoodsId());
        store(shop, "LANDING", form.revision(), body);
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
        store(requireShop(), "DELIVERY", form.revision(), body);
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
    private void store(String shop, String section, int revision, Map<String, Object> body) {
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
