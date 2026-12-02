package com.platform.modules.custom.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.platform.common.utils.JsonContract;
import com.platform.modules.sys.service.BusinessOrganization;

import lombok.RequiredArgsConstructor;

import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 向已配置工作室添加本版本的参考目录, 按固定编号保留所有已有资料. */
@Service
@RequiredArgsConstructor
public class JewelryReferenceCatalog {
    private static final String IMAGE_ROOT = "/static/images/reference-jewelry/";
    private static final Map<String, String> CATEGORY_NAMES =
            Map.of(
                    "NECKLACE",
                    "项链",
                    "BRACELET",
                    "手链",
                    "EARRINGS",
                    "耳饰",
                    "RING",
                    "戒指",
                    "PENDANT",
                    "吊坠");
    private static final BigDecimal LENGTH = BigDecimal.valueOf(450);
    private static final String SEED_KEY = "caratcraft.references.014.";

    private final JdbcTemplate jdbc;
    private final BusinessOrganization organization;
    private final NecklaceTemplates templates;

    /** 新建或从旧版升级后一次导入, 安装事务不会覆盖已停用或商家编辑过的参考样例. */
    @Transactional
    public boolean install(String environment) throws IOException {
        String shop = organization.defaultOrganization();
        if (shop == null) return false;
        jdbc.queryForObject(
                "SELECT ORG_NO FROM SYS_ORG WHERE ORG_NO=? FOR UPDATE", String.class, shop);
        String key = SEED_KEY + shop;
        if (Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM SYS_CONFIG WHERE PARAM_KEY=?)",
                        Boolean.class,
                        key))) return false;
        boolean local = Set.of("local", "lan").contains(environment);
        JsonNode catalog;
        try (var input =
                new ClassPathResource("catalog/reference-jewelry-014.json").getInputStream()) {
            catalog = JsonContract.object(new String(input.readAllBytes(), StandardCharsets.UTF_8));
        }
        for (var option : CustomerMaterialCatalog.options()) {
            jdbc.update(
                    "INSERT INTO"
                        + " CC_MATERIAL(scope_org_no,material_no,component_type,name,physical_json,sample)"
                        + " VALUES(?,?,?,?,?,1) ON DUPLICATE KEY UPDATE id=id",
                    shop,
                    option.getOptionCode(),
                    option.getComponentType(),
                    option.getName(),
                    option.getMaterialParams());
        }
        var materialIds = new java.util.LinkedHashMap<String, Long>();
        for (var item : catalog.path("materials")) {
            var physical = item.path("physical").toString();
            ComponentRules.parse(physical);
            String code = "REF014-" + item.path("code").asText();
            jdbc.update(
                    "INSERT INTO"
                        + " CC_MATERIAL(scope_org_no,material_no,component_type,name,photo_url,unit_price,physical_json,stock,warn_at,enabled,sample)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,1) ON DUPLICATE KEY UPDATE id=id",
                    shop,
                    code,
                    item.path("type").asText(),
                    item.path("name").asText(),
                    image(item),
                    item.path("price").decimalValue(),
                    physical,
                    local ? item.path("stock").asInt() : 0,
                    2,
                    local);
            materialIds.put(
                    item.path("code").asText(),
                    jdbc.queryForObject(
                            "SELECT id FROM CC_MATERIAL WHERE scope_org_no=? AND material_no=?",
                            Long.class,
                            shop,
                            code));
        }
        for (var item : catalog.path("goods")) addGoods(shop, item, local);
        for (var item : catalog.path("templates")) addTemplate(shop, item, materialIds, local);
        addDefaults(shop, local);
        jdbc.update(
                "INSERT INTO SYS_CONFIG(ID,PARAM_KEY,PARAM_VALUE,STATUS,REMARK)"
                        + " VALUES (REPLACE(UUID(),'-',''),?, '1', 0, '参考商品与独立材料初始化')",
                key);
        return true;
    }

    /** 创建有图库和真实 SKU 的参考成品, 生产环境保持下架和零参考库存. */
    private void addGoods(String shop, JsonNode item, boolean local) {
        String code = item.path("code").asText();
        if (existingGoods(shop, code) != null) return;
        var category = CATEGORY_NAMES.get(item.path("type").asText());
        var categories =
                jdbc.queryForList(
                        "SELECT id FROM mall_category WHERE name=? ORDER BY id LIMIT 1",
                        Integer.class,
                        category);
        if (categories.isEmpty()) {
            jdbc.update(
                    "INSERT INTO mall_category(name,level,is_show) VALUES (?,'L2',1)", category);
            categories =
                    jdbc.queryForList(
                            "SELECT id FROM mall_category WHERE name=? ORDER BY id LIMIT 1",
                            Integer.class,
                            category);
        }
        String photo = image(item);
        String name = "参考 · " + item.path("name").asText();
        int stock = local ? 12 : 0;
        jdbc.update(
                """
                INSERT INTO mall_goods(goods_sn,name,scope_org_no,category_id,pearl_source,jewelry_type,
                  primary_pic_url,list_pic_url,retail_price,goods_number,goods_brief,goods_desc,is_on_sale,is_delete,reference_sample)
                VALUES (?,?,?,?,?,?,?,?,?,?,?, ?,?,0,1)
                """,
                code,
                name,
                shop,
                categories.getFirst(),
                item.path("source").asText(),
                item.path("type").asText(),
                photo,
                photo,
                item.path("price").decimalValue(),
                stock,
                "参考样例 · 价格与库存仅供验收",
                "<p>" + item.path("note").asText() + "</p><p>图片为实物款式参考, 公开销售前请核对原材料、库存与价格。</p>",
                local);
        int goods = existingGoods(shop, code);
        int specification = sharedName("mall_specification", "name", "规格");
        String value = "参考标准款";
        jdbc.update(
                "INSERT INTO mall_goods_specification(goods_id,specification_id,value,pic_url)"
                        + " VALUES (?,?,?,?)",
                goods,
                specification,
                value,
                photo);
        jdbc.update(
                "INSERT INTO"
                    + " mall_product(goods_id,goods_sn,goods_number,goods_specification_ids,retail_price)"
                    + " VALUES (?,?,?,?,?)",
                goods,
                code + "-01",
                stock,
                specification + ":" + value,
                item.path("price").decimalValue());
        jdbc.update(
                "UPDATE mall_goods SET primary_product_id=(SELECT id FROM mall_product WHERE"
                        + " goods_id=?) WHERE id=?",
                goods,
                goods);
        jdbc.update(
                "INSERT INTO mall_goods_gallery(goods_id,img_url,img_desc,sort_order) VALUES"
                        + " (?,?,?,1)",
                goods,
                photo,
                "实物参考");
    }

    /** 展开可编辑的实例排列, 多款模板共享同一份参考库存. */
    private void addTemplate(String shop, JsonNode item, Map<String, Long> ids, boolean local) {
        String code = item.path("code").asText();
        if (existingGoods(shop, code) != null) return;
        boolean wire = item.path("wire").asBoolean();
        var arrangement = new ArrayList<Long>();
        for (var pair : item.path("body")) {
            var material = ids.get(pair.get(0).asText());
            int amount = pair.get(1).asInt();
            if (material == null || amount < 1 || amount > 110)
                throw new IllegalStateException("参考模板材料引用不完整");
            for (int i = 0; i < amount; i++) arrangement.add(material);
        }
        int goods =
                templates.createCatalog(
                        new NecklaceTemplates.Form(
                                "参考 · " + item.path("name").asText(),
                                image(item),
                                BigDecimal.valueOf(25),
                                local,
                                wire,
                                List.copyOf(ids.values()),
                                arrangement,
                                wire ? BigDecimal.valueOf(260) : LENGTH,
                                wire ? BigDecimal.valueOf(680) : LENGTH,
                                LENGTH,
                                BigDecimal.ZERO,
                                BigDecimal.ZERO,
                                BigDecimal.ZERO,
                                BigDecimal.valueOf(6)),
                        shop,
                        code,
                        true);
        addReferenceModels(goods);
    }

    /** 四个项目自制模型配合参考材料, 连接点单位为毫米. */
    private void addReferenceModels(int goods) {
        addReferenceModel(goods, "P95", "drop-pearl", "#F6EDE3", 0, 0.25, 8, 9.5, 7.5);
        addReferenceModel(goods, "A1", "pendant-bail", "#ECECF2", 1, 0.2, 5, 7, 2.5);
        addReferenceModel(goods, "C1", "lobster-clasp", "#E1E5F0", 1, 0.18, 9, 4, 2.8);
        addReferenceModel(goods, "CS", "chopin-link", "#E1E5F0", 1, 0.21, 3.8, 2.1, 1.9);
    }

    /** 只为这次新建的样例选项登记可追溯版本. */
    private void addReferenceModel(
            int goods,
            String code,
            String asset,
            String tint,
            int metallic,
            double roughness,
            double width,
            double height,
            double depth) {
        var w = BigDecimal.valueOf(width);
        var h = BigDecimal.valueOf(height);
        var half = BigDecimal.valueOf(code.equals("A1") ? height / 2 : width / 2);
        var zero = BigDecimal.ZERO;
        var points =
                code.equals("A1")
                        ? List.of(
                                new MaterialVisualService.Connection("上端", zero, half, zero),
                                new MaterialVisualService.Connection(
                                        "下端", zero, half.negate(), zero))
                        : List.of(
                                new MaterialVisualService.Connection(
                                        "左端", half.negate(), zero, zero),
                                new MaterialVisualService.Connection("右端", half, zero, zero));
        var form =
                new MaterialVisualService.Form(
                        "GLB",
                        tint,
                        BigDecimal.valueOf(metallic),
                        BigDecimal.valueOf(roughness),
                        w,
                        h,
                        BigDecimal.valueOf(depth),
                        points,
                        null);
        var resource =
                new MaterialVisualService.Version(
                        1, form, IMAGE_ROOT + "models/" + asset + "-r1.glb");
        jdbc.update(
                """
                INSERT INTO CC_MATERIAL_VISUAL_REVISION(option_id,revision,resource_json)
                SELECT id,1,? FROM CC_COMPONENT_OPTION WHERE goods_id=? AND option_code=?
                """,
                JsonContract.write(resource),
                goods,
                "REF014-" + code);
    }

    /** 补齐独立于账号、订单和营销优惠的可编辑经营参考资料. */
    private void addDefaults(String shop, boolean local) {
        addReferenceHelp();
        for (String name : List.of("珍珠会员", "雅致会员", "收藏会员")) {
            jdbc.update(
                    "INSERT INTO CC_CUSTOMER_TIER(scope_org_no,name,benefits,enabled) VALUES"
                            + " (?,?,?,0) ON DUPLICATE KEY UPDATE id=id",
                    shop,
                    name,
                    "参考等级，权益由商家另行确认");
        }
        publishReference(
                shop,
                "REF014-P01",
                "钢丝小珠满串",
                "图中为商家提供的满串与尾扣结构参考。",
                "full-strand",
                "REF014-T01",
                local);
        publishReference(
                shop,
                "REF014-P02",
                "中央挂坠搭配",
                "参考链条、扣头和实物珍珠的连接方式。",
                "silver-pendant",
                "REF014-G04",
                local);
        publishReference(
                shop,
                "REF014-P03",
                "多珠与定位效果",
                "可参考固定结构和不同珠径的排列。",
                "positioning-beads",
                "REF014-T06",
                local);
        if (local) {
            jdbc.update(
                    "INSERT INTO CC_STOREFRONT_SETTING(scope_org_no,section,revision,content_json)"
                            + " VALUES (?,'LANDING',1,?) ON DUPLICATE KEY UPDATE"
                            + " scope_org_no=scope_org_no",
                    shop,
                    JsonContract.write(
                            Map.of(
                                    "name",
                                    "珍会玩",
                                    "description",
                                    "看实物案例，搭配自己的珍珠项链。",
                                    "heroUrl",
                                    IMAGE_ROOT + "green-pendant.webp",
                                    "heroGoodsId",
                                    existingGoods(shop, "REF014-G01"),
                                    "featuredGoods",
                                    List.of(
                                            existingGoods(shop, "REF014-G01"),
                                            existingGoods(shop, "REF014-G08"),
                                            existingGoods(shop, "REF014-G10")),
                                    "featuredTemplates",
                                    List.of(
                                            existingGoods(shop, "REF014-T02"),
                                            existingGoods(shop, "REF014-T03"),
                                            existingGoods(shop, "REF014-T07")))));
        }
    }

    /** 使用现有通用分类, 同名经营资料保留原值. */
    private int sharedName(String table, String column, String name) {
        String query = "SELECT id FROM " + table + " WHERE " + column + "=? ORDER BY id LIMIT 1";
        List<Integer> existing = jdbc.queryForList(query, Integer.class, name);
        if (existing.isEmpty()) {
            jdbc.update("INSERT INTO " + table + "(" + column + ") VALUES (?)", name);
            existing = jdbc.queryForList(query, Integer.class, name);
        }
        return existing.getFirst();
    }

    /** 仅提供适用所有工作室的操作说明, 不初始化未经确认的经营政策. */
    private void addReferenceHelp() {
        int type = sharedName("mall_help_type", "type_name", "定制与保养");
        Map<String, String> questions =
                Map.of(
                        "参考估价如何转为正式报价？",
                        "提交设计后由商家核对可制作性、材料和费用，确认正式报价后再进入结算。",
                        "如何查看珍珠款式的实物信息？",
                        "实物资料以商家录入的图片、尺寸及其补充说明为准，参考样例与三维预览均不能作为实物鉴定依据。");
        questions.forEach(
                (question, answer) ->
                        jdbc.update(
                                """
                                INSERT INTO mall_help_issue(type_id,question,answer,sort)
                                SELECT ?,?,?,80
                                WHERE NOT EXISTS (SELECT 1 FROM mall_help_issue WHERE question=?)
                                """,
                                type,
                                question,
                                answer,
                                question));
    }

    /** 官方样例署名为店铺, 不伪造用户、点赞、浏览或成交. */
    private void publishReference(
            String shop,
            String key,
            String title,
            String content,
            String photo,
            String goodsCode,
            boolean local) {
        String request = key + "-" + shop;
        String photos = JsonContract.write(List.of(IMAGE_ROOT + photo + ".webp"));
        jdbc.update(
                "INSERT INTO"
                    + " CC_COMMUNITY_POST(user_id,request_key,request_hash,kind,title,content,images_json,status,scope_org_no)"
                    + " VALUES (0,?,SHA2(?,256),'FINISHED',?,?,?,?,?) ON DUPLICATE KEY UPDATE"
                    + " id=id",
                request,
                request,
                "参考 · " + title,
                content,
                photos,
                local ? "PUBLISHED" : "PENDING",
                shop);
        jdbc.update(
                "INSERT INTO CC_INSPIRATION_FEATURE(post_id,goods_id,official,recommend_rank)"
                    + " SELECT id,?,1,10 FROM CC_COMMUNITY_POST WHERE user_id=0 AND request_key=?"
                    + " AND scope_org_no=? ON DUPLICATE KEY UPDATE post_id=post_id",
                existingGoods(shop, goodsCode),
                request,
                shop);
    }

    /** 唯一业务编号结合现有明确归属判断是否已有资料. */
    private Integer existingGoods(String shop, String code) {
        return jdbc
                .queryForList(
                        "SELECT id FROM mall_goods WHERE scope_org_no=? AND goods_sn=? ORDER BY id"
                                + " LIMIT 1",
                        Integer.class,
                        shop,
                        code)
                .stream()
                .findFirst()
                .orElse(null);
    }

    /** 受审核的参考清单只引用项目随包交付的照片. */
    private String image(JsonNode item) {
        String name = item.path("photo").asText();
        if (!name.matches("[a-z0-9-]+")) throw new IllegalArgumentException("参考图片名称无效");
        return IMAGE_ROOT + name + ".webp";
    }
}
