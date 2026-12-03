package com.platform.modules.custom.service;

import com.platform.common.utils.JsonContract;
import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 模板选择独立材料, 系统创建既有报价和订单所需的内部交易引用. */
@Service
@RequiredArgsConstructor
public class NecklaceTemplates {
    private final JdbcTemplate jdbc;
    private final BusinessOrganization organization;
    private final MaterialLibrary materials;
    private final TemplatePreset presets;

    /** 模板的工艺、默认排列和估价基准由商家明确设置. */
    public record Form(
            String name,
            String photo,
            BigDecimal labor,
            boolean enabled,
            boolean separateClasp,
            List<Long> materialIds,
            List<Long> arrangement,
            BigDecimal minimum,
            BigDecimal maximum,
            BigDecimal target,
            BigDecimal clasp,
            BigDecimal connection,
            BigDecimal loss,
            BigDecimal tolerance) {}

    /** 模板列表与旧后台的查询动作范围一致. */
    public List<Map<String, Object>> list(OrgActionScope scope) {
        var params = new ArrayList<Object>();
        var rows =
                jdbc.queryForList(
                        """
                        SELECT g.id,g.name,g.primary_pic_url AS photo,g.retail_price AS labor,p.enabled,
                          CAST(p.managed AS UNSIGNED) AS managed,g.reference_sample AS sample,
                          CAST(p.length_rules AS CHAR) AS rules,CAST(p.preset_json AS CHAR) AS preset,
                          p.required_component_types AS requiredTypes
                        FROM CC_CUSTOM_PRODUCT p JOIN mall_goods g ON g.id=p.goods_id
                        WHERE g.is_delete=0
                        """
                                + scope.andWhere("g.scope_org_no", params)
                                + " ORDER BY g.id DESC LIMIT 200",
                        params.toArray());
        for (var row : rows) {
            String stored = row.get("preset") instanceof String text ? text : null;
            Object flag = row.get("managed");
            boolean managed = Boolean.TRUE.equals(flag) || (flag instanceof Number number && number.intValue() == 1);
            if (stored != null || managed) {
                row.put("preset", presets.read(((Number) row.get("id")).intValue(), stored, managed));
            }
            if (row.get("rules") instanceof String text)
                row.put("rules", JsonContract.object(text));
        }
        return rows;
    }

    /** 新模板无需先创建商城商品, 由服务端建立稳定的交易引用和报价规格. */
    @Transactional
    public int create(Form form, OrgActionScope scope) {
        String shop = organization.defaultOrganization();
        if (shop == null || !scope.permits(shop))
            throw new IllegalArgumentException("没有此工作室的模板维护权限");
        validate(form, shop, null);
        return createCatalog(form, shop, "DIY-" + UUID.randomUUID(), false);
    }

    /** 为可追溯样例创建可独立关闭的定制模板. */
    @Transactional
    public int createCatalog(Form form, String shop, String code, boolean sample) {
        String photo = form.photo();
        var key = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    var sql =
                            connection.prepareStatement(
                                    """
                                    INSERT INTO mall_goods(name,goods_sn,scope_org_no,primary_pic_url,list_pic_url,
                                       retail_price,jewelry_type,is_on_sale,is_delete,reference_sample)
                                    VALUES(?,?,?,?,?,?,'NECKLACE',0,0,?)
                                    """,
                                    Statement.RETURN_GENERATED_KEYS);
                    sql.setString(1, form.name().trim());
                    sql.setString(2, code);
                    sql.setString(3, shop);
                    sql.setString(4, photo);
                    sql.setString(5, photo);
                    sql.setBigDecimal(6, form.labor());
                    sql.setBoolean(7, sample);
                    return sql;
                },
                key);
        int goods = key.getKey().intValue();
        jdbc.update(
                "INSERT INTO"
                    + " mall_product(goods_id,goods_sn,goods_number,goods_specification_ids,retail_price)"
                    + " VALUES(?,?,1,'',?)",
                goods,
                code,
                form.labor());
        jdbc.update(
                "UPDATE mall_goods SET primary_product_id=(SELECT id FROM mall_product WHERE"
                        + " goods_id=?) WHERE id=?",
                goods,
                goods);
        jdbc.update(
                "INSERT INTO CC_CUSTOM_PRODUCT(goods_id,template_code,enabled,managed)"
                        + " VALUES(?,?,0,1)",
                goods,
                code);
        saveConfiguration(goods, shop, form);
        return goods;
    }

    /** 更新模板只停用旧引用, 保持旧设计和库存流水仍能解析原编号. */
    @Transactional
    public void edit(int goods, Form form, OrgActionScope scope) {
        var rows =
                jdbc.queryForList(
                        "SELECT g.scope_org_no,g.primary_pic_url,CAST(p.preset_json AS CHAR) AS preset_json"
                                + " FROM mall_goods g JOIN"
                            + " CC_CUSTOM_PRODUCT p ON p.goods_id=g.id AND p.managed=1 WHERE g.id=?"
                            + " AND g.is_delete=0 FOR UPDATE",
                        goods);
        if (rows.isEmpty()
                || !(rows.getFirst().get("scope_org_no") instanceof String shop)
                || !scope.permits(shop)) {
            throw new IllegalArgumentException("模板不存在或不在当前工作室");
        }
        var current = rows.getFirst();
        String stored = current.get("preset_json") instanceof String text ? text : null;
        if (presets.read(goods, stored, true).path("needsReview").asBoolean()) {
            throw new IllegalArgumentException("原模板的材料与排列存在冲突，请核对后再修改");
        }
        validate(form, shop, (String) current.get("primary_pic_url"));
        saveConfiguration(goods, shop, form);
    }

    /** 完整校验当前模板和材料, 然后发布同一套配置给所有客户端. */
    private void saveConfiguration(int goods, String shop, Form form) {
        var formScope = new OrgActionScope(false, List.of(shop));
        var selected = new LinkedHashMap<Long, MaterialLibrary.Material>();
        for (long id : new LinkedHashSet<>(form.materialIds()))
            selected.put(id, materials.get(id, formScope, true));
        if (!selected.keySet().containsAll(form.arrangement()) || selected.isEmpty())
            throw new IllegalArgumentException("请从已选择的材料编排默认方案");
        if (form.enabled() && selected.values().stream().anyMatch(material -> !material.enabled()))
            throw new IllegalArgumentException("启用前请补齐材料规格、图片并启用所选材料");
        String rules =
                JsonContract.write(
                        Map.of(
                                "mode",
                                "OVERLAY_MAX",
                                "minLengthMm",
                                form.minimum(),
                                "maxLengthMm",
                                form.maximum(),
                                "claspMm",
                                form.clasp(),
                                "connectionMm",
                                form.connection(),
                                "lossMm",
                                form.loss(),
                                "toleranceMm",
                                form.tolerance()));
        FinishedLengthRules.parse(rules);
        jdbc.update(
                "UPDATE CC_COMPONENT_OPTION SET enabled=0 WHERE goods_id=? AND material_id IS NOT"
                        + " NULL",
                goods);
        var options = new LinkedHashMap<Long, Long>();
        for (var material : selected.values()) {
            jdbc.update(
                    """
                    INSERT INTO CC_COMPONENT_OPTION(goods_id,component_type,option_code,name,price_delta,asset_url,material_params,enabled,material_id)
                    VALUES (?,?,?,?,?,?,?,1,?) ON DUPLICATE KEY UPDATE enabled=1
                    """,
                    goods,
                    material.componentType(),
                    material.code(),
                    material.name(),
                    material.price(),
                    material.photo(),
                    material.physical().toString(),
                    material.id());
            options.put(
                    material.id(),
                    jdbc.queryForObject(
                            "SELECT id FROM CC_COMPONENT_OPTION WHERE goods_id=? AND material_id=?",
                            Long.class,
                            goods,
                            material.id()));
        }
        var preset =
                JsonContract.write(
                        Map.of(
                                "materialIds",
                                selected.keySet(),
                                "arrangementMaterialIds",
                                form.arrangement(),
                                "arrangementOptionIds",
                                form.arrangement().stream().map(options::get).toList(),
                                "targetLengthMm",
                                form.target()));
        jdbc.update(
                "UPDATE CC_CUSTOM_PRODUCT SET"
                        + " required_component_types=?,length_rules=?,preset_json=?,enabled=? WHERE"
                        + " goods_id=?",
                form.separateClasp() ? "pearl,clasp,chain" : "pearl,chain",
                rules,
                preset,
                form.enabled(),
                goods);
        jdbc.update(
                "UPDATE mall_goods SET"
                    + " name=?,primary_pic_url=?,list_pic_url=?,retail_price=?,is_on_sale=? WHERE"
                    + " id=? AND scope_org_no=?",
                form.name().trim(),
                form.photo(),
                form.photo(),
                form.labor(),
                form.enabled(),
                goods,
                shop);
        jdbc.update(
                "UPDATE mall_product SET retail_price=? WHERE id=(SELECT primary_product_id FROM"
                        + " mall_goods WHERE id=?)",
                form.labor(),
                goods);
    }

    /** 完整性、价格和真实封面先校验, 内部编号与像素由系统管理. */
    private void validate(Form form, String shop, String existingPhoto) {
        if (form == null
                || form.name() == null
                || form.name().isBlank()
                || form.name().length() > 100
                || form.materialIds() == null
                || form.materialIds().isEmpty()
                || form.materialIds().size() > 100
                || form.arrangement() == null
                || form.arrangement().size() > 300
                || form.materialIds().stream().anyMatch(id -> id == null || id < 1)
                || form.arrangement().stream().anyMatch(id -> id == null || id < 1)
                || form.labor() == null
                || form.labor().signum() < 0
                || form.labor().scale() > 2
                || form.labor().compareTo(new BigDecimal("999999.99")) > 0
                || form.minimum() == null
                || form.maximum() == null
                || form.target() == null
                || form.clasp() == null
                || form.connection() == null
                || form.loss() == null
                || form.tolerance() == null) {
            throw new IllegalArgumentException("请核对模板、加工参考价和成品工艺参数");
        }
        if (form.target().compareTo(form.minimum()) < 0
                || form.target().compareTo(form.maximum()) > 0) {
            throw new IllegalArgumentException("默认目标长度须在可制作范围内");
        }
        if (form.enabled()
                && (form.photo() == null
                        || form.photo().isBlank()
                        || form.arrangement().isEmpty())) {
            throw new IllegalArgumentException("请配置模板实拍图和默认排列");
        }
        if (form.photo() != null
                && !form.photo().isBlank()
                && !form.photo().equals(existingPhoto)
                && !Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM SYS_OSS WHERE URL=? AND"
                                        + " CREATE_USER_ORG_NO=?)",
                                Boolean.class,
                                form.photo(),
                                shop))) throw new IllegalArgumentException("请选择本工作室的已上传图片");
    }
}
