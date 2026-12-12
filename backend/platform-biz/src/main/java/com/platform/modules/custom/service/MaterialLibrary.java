package com.platform.modules.custom.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.platform.common.utils.JsonContract;
import com.platform.modules.custom.entity.CustomComponentOptionEntity;
import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;

import lombok.RequiredArgsConstructor;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 维护工作室独立材料及唯一库存, 不依赖普通商品或模板状态. */
@Service
@RequiredArgsConstructor
public class MaterialLibrary {
    private static final Set<String> PHYSICAL_FIELDS =
            Set.of(
                    "diameterMm",
                    "axialMm",
                    "spanMm",
                    "holeDiameterMm",
                    "mountSpanMm",
                    "hangerPinDiameterMm",
                    "wireDiameterMm",
                    "minUseLengthMm",
                    "maxUseLengthMm",
                    "lengthMm",
                    "widthOfChainMm",
                    "endDiameterMm",
                    "dropMm",
                    "lengthRole",
                    "fixation",
                    "chainStyle",
                    "material",
                    "color",
                    "shape",
                    "luster");
    private static final String SELECT =
            "SELECT"
                + " id,scope_org_no,material_no,component_type,name,unit_price,photo_url,physical_json,stock,warn_at,enabled,sample,revision"
                + " FROM CC_MATERIAL";

    private final JdbcTemplate jdbc;
    private final BusinessOrganization organization;

    /** 材料资料和实际库存具有各自的动作授权. */
    public record Form(
            String type,
            String name,
            BigDecimal price,
            String photo,
            Map<String, Object> physical,
            int warning,
            boolean enabled,
            int revision) {}

    /** 库存按当前余额修改一次, 每次操作记录实物出入库原因. */
    public record Adjustment(int expected, int stock, String reason) {}

    /** 批量状态更新只接受选中材料及其当前修订. */
    public record StatusTarget(long id, int revision) {}

    /** 显式启用或停用当前选择, 不修改材料资料和库存. */
    public record StatusBatch(Boolean enabled, List<StatusTarget> targets) {}

    /** 材料详情提供中文界面所需的规范字段, 保留来源及版本. */
    public record Material(
            long id,
            String shop,
            String code,
            String type,
            String name,
            BigDecimal price,
            String photo,
            JsonNode physical,
            int stock,
            int warning,
            boolean enabled,
            boolean sample,
            int revision) {
        /** 钢丝独立展示, 共用现有链材工艺分类. */
        public String componentType() {
            return "wire".equals(type) ? "chain" : type;
        }
    }

    /** 按当前动作范围检索材料, 缺失范围不会放宽读取. */
    public Map<String, Object> list(
            OrgActionScope scope, String type, String search, boolean low, int page, int size) {
        return list(scope, type, search, low, page, size, null, null, null, List.of());
    }

    /** 支持围绕一条库存提醒定位材料, 仅待办队列扣除本人已忽略修订. */
    public Map<String, Object> list(
            OrgActionScope scope, String type, String search, boolean low, int page, int size,
            Long materialId, String staffId, Boolean enabled, List<Long> ids) {
        if (page < 1
                || page > 10000
                || size < 1
                || size > 100
                || search != null && search.length() > 80) {
            throw new IllegalArgumentException("材料分页或搜索参数无效");
        }
        var args = new ArrayList<Object>();
        String where = " WHERE 1=1" + scope.andWhere("scope_org_no", args)
                + com.platform.modules.mall.service.StaffReminders.idFilter("id", ids, args);
        if (type != null && !type.isBlank()) {
            args.add(componentType(type));
            where += " AND component_type=?";
            if ("wire".equals(type)) {
                where += " AND physical_json->>'$.carrierKind'='WIRE'";
            } else if ("chain".equals(type)) {
                where += " AND COALESCE(physical_json->>'$.carrierKind','CHAIN')<>'WIRE'";
            }
        }
        if (search != null && !search.isBlank()) {
            args.add(search.trim());
            args.add(search.trim());
            where += " AND (INSTR(name,?)>0 OR INSTR(material_no,?)>0)";
        }
        if (low) where += " AND enabled=1 AND stock<=warn_at";
        if (enabled != null && materialId == null && !low) {
            where += " AND enabled=?";
            args.add(enabled);
        }
        if (materialId != null) {
            where += " AND id=?";
            args.add(materialId);
        } else if (low && staffId != null) {
            where += " AND NOT EXISTS (SELECT 1 FROM CC_STAFF_REMINDER_IGNORE m WHERE m.staff_id=?"
                    + " AND m.kind='STOCK' AND m.target_id=CC_MATERIAL.id AND m.business_revision=CC_MATERIAL.revision)";
            args.add(staffId);
        }
        Long total =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM CC_MATERIAL" + where, Long.class, args.toArray());
        args.add(size);
        args.add((page - 1) * size);
        var rows =
                jdbc.query(
                        SELECT + where + " ORDER BY enabled DESC,id DESC LIMIT ? OFFSET ?",
                        (row, index) -> material(row),
                        args.toArray());
        return Map.of("records", rows, "total", total);
    }

    /** 创建独立材料时按服务端配置确定归属并生成业务编号. */
    @Transactional
    public long create(Form input, OrgActionScope scope) {
        String shop = organization.defaultOrganization();
        requireShop(scope, shop);
        String code =
                "MAT-"
                        + UUID.randomUUID()
                                .toString()
                                .substring(0, 12)
                                .toUpperCase(java.util.Locale.ROOT);
        String physical = validate(input, shop, 0, null);
        jdbc.update(
                "INSERT INTO"
                    + " CC_MATERIAL(scope_org_no,material_no,component_type,name,unit_price,photo_url,physical_json,warn_at,enabled)"
                    + " VALUES(?,?,?,?,?,?,?,?,?)",
                shop,
                code,
                componentType(input.type()),
                input.name().trim(),
                input.price(),
                blank(input.photo()),
                physical,
                input.warning(),
                input.enabled());
        return jdbc.queryForObject(
                "SELECT id FROM CC_MATERIAL WHERE scope_org_no=? AND material_no=?",
                Long.class,
                shop,
                code);
    }

    /** 新旧设计使用稳定编号, 公开选项只同步实时名称、工艺及价格. */
    @Transactional
    public void edit(long id, Form input, OrgActionScope scope) {
        var row = get(id, scope, true);
        if (input.revision() != row.revision() || !row.type().equals(input.type())) {
            throw new IllegalArgumentException("材料已变更或修改了库存单位, 请刷新并保留原分类");
        }
        String physical = validate(input, row.shop(), row.stock(), row.photo());
        jdbc.update(
                "UPDATE CC_MATERIAL SET"
                    + " name=?,unit_price=?,photo_url=?,physical_json=?,warn_at=?,enabled=?,revision=revision+1"
                    + " WHERE id=?",
                input.name().trim(),
                input.price(),
                blank(input.photo()),
                physical,
                input.warning(),
                input.enabled(),
                id);
        jdbc.update(
                "UPDATE CC_COMPONENT_OPTION o JOIN mall_goods g ON g.id=o.goods_id"
                        + " SET o.name=?,o.price_delta=?,o.asset_url=?,o.material_params=?"
                        + " WHERE o.material_id=? AND g.scope_org_no=?",
                input.name().trim(),
                input.price(),
                blank(input.photo()),
                physical,
                id,
                row.shop());
    }

    /** 同一事务内按编号锁定并验证所有行, 任一行失效则整批保留原状态. */
    @Transactional
    public int changeStatus(StatusBatch input, OrgActionScope scope) {
        if (input == null || input.enabled() == null || input.targets() == null
                || input.targets().isEmpty() || input.targets().size() > 50
                || input.targets().stream().anyMatch(row -> row == null || row.id() <= 0 || row.revision() < 0)
                || input.targets().stream().map(StatusTarget::id).distinct().count() != input.targets().size()) {
            throw new IllegalArgumentException("请选择有效且不重复的材料");
        }
        int updated = 0;
        for (var target : input.targets().stream().sorted(java.util.Comparator.comparingLong(StatusTarget::id)).toList()) {
            var row = get(target.id(), scope, true);
            if (row.revision() != target.revision()) {
                throw new IllegalArgumentException("材料已变更，请刷新列表后重新选择");
            }
            if (row.enabled() == input.enabled()) continue;
            if (input.enabled()) {
                try {
                    validateAvailable(row.componentType(), row.physical().toString(), row.price(), row.photo(), row.stock());
                } catch (IllegalArgumentException failure) {
                    throw new IllegalArgumentException("「" + row.name() + "」暂不能启用，" + failure.getMessage());
                }
            }
            updated += jdbc.update("UPDATE CC_MATERIAL SET enabled=?,revision=revision+1 WHERE id=?",
                    input.enabled(), row.id());
        }
        return updated;
    }

    /** 直接维护材料的唯一余额, 共享模板不保留另一份可扣库存. */
    @Transactional
    public void adjust(long id, Adjustment input, OrgActionScope scope, String operator) {
        var row = get(id, scope, true);
        if (row.stock() != input.expected()
                || input.stock() < 0
                || input.stock() > 100000000
                || input.reason() == null
                || input.reason().isBlank()
                || input.reason().length() > 160) {
            throw new IllegalArgumentException("请核对当前余额、目标库存及出入库原因");
        }
        int change = input.stock() - row.stock();
        if (change != 0) {
            jdbc.update("UPDATE CC_MATERIAL SET stock=? WHERE id=?", input.stock(), id);
            jdbc.update(
                    "INSERT INTO"
                        + " CC_STOCK_LOG(goods_id,component_type,option_code,material_id,quantity_delta,balance,operator_name,reason)"
                        + " VALUES(0,?,?,?,?,?,?,?)",
                    row.componentType(),
                    row.code(),
                    id,
                    change,
                    input.stock(),
                    operator,
                    input.reason().trim());
        }
    }

    /** 历史库存流水由原单保留, 新材料流水按材料身份读取. */
    public List<Map<String, Object>> history(long id, OrgActionScope scope) {
        get(id, scope, false);
        return jdbc.queryForList(
                "SELECT id,goods_id AS goodsId,quantity_delta AS delta,balance,operator_name AS"
                    + " operator,reason,create_time AS time FROM CC_STOCK_LOG WHERE material_id=?"
                    + " ORDER BY id DESC LIMIT 100",
                id);
    }

    /** 选材、报价和调整库存统一校验工作室, 需要变更时加行锁. */
    public Material get(long id, OrgActionScope scope, boolean lock) {
        var result =
                jdbc.query(
                        SELECT + " WHERE id=?" + (lock ? " FOR UPDATE" : ""),
                        (row, index) -> material(row),
                        id);
        if (result.isEmpty()) throw new IllegalArgumentException("材料不存在");
        var entry = result.getFirst();
        requireShop(scope, entry.shop());
        return entry;
    }

    /** 将数据库记录转换为不含任何凭据的材料文档. */
    private Material material(ResultSet row) throws SQLException {
        JsonNode physical = JsonContract.object(row.getString("physical_json"));
        String type =
                "WIRE".equals(physical.path("carrierKind").asText())
                        ? "wire"
                        : row.getString("component_type");
        return new Material(
                row.getLong("id"),
                row.getString("scope_org_no"),
                row.getString("material_no"),
                type,
                row.getString("name"),
                row.getBigDecimal("unit_price"),
                row.getString("photo_url"),
                physical,
                row.getInt("stock"),
                row.getInt("warn_at"),
                row.getBoolean("enabled"),
                row.getBoolean("sample"),
                row.getInt("revision"));
    }

    /** 使用可视化表单的白名单字段构造合法工艺, 不接收客户端库存或样例权限. */
    private String validate(Form form, String shop, int stock, String oldPhoto) {
        if (form == null
                || form.name() == null
                || form.name().isBlank()
                || form.name().length() > 128
                || form.price() == null
                || form.price().signum() < 0
                || form.price().stripTrailingZeros().scale() > ("wire".equals(form.type()) ? 5 : 2)
                || form.price().compareTo(new BigDecimal("999999.99")) > 0
                || form.warning() < 0
                || form.warning() > 100000000
                || form.physical() == null
                || !PHYSICAL_FIELDS.containsAll(form.physical().keySet())) {
            throw new IllegalArgumentException("请核对材料名称、工艺、价格和库存预警");
        }
        var type = componentType(form.type());
        var physical = new LinkedHashMap<String, Object>(form.physical());
        physical.values()
                .removeIf(value -> value == null || value instanceof String s && s.isBlank());
        for (var value : physical.values()) {
            if (!(value instanceof Number) && !(value instanceof String s && s.length() <= 40)) {
                throw new IllegalArgumentException("材料工艺仅接受明确的数值或选项");
            }
        }
        physical.put("stockQuantity", 1);
        physical.put(
                "stockUnit",
                switch (form.type()) {
                    case "wire" -> "mm";
                    case "pearl" -> "颗";
                    case "chain" -> "条";
                    default -> "件";
                });
        if ("chain".equals(type))
            physical.put("carrierKind", "wire".equals(form.type()) ? "WIRE" : "CHAIN");
        String json = JsonContract.write(physical);
        ComponentRules.parse(json);
        String photo = blank(form.photo());
        if (photo != null
                && !photo.equals(oldPhoto)
                && !Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                "SELECT EXISTS(SELECT 1 FROM SYS_OSS WHERE URL=? AND"
                                    + " CREATE_USER_ORG_NO=?)",
                                Boolean.class,
                                photo,
                                shop))) {
            throw new IllegalArgumentException("请选择本工作室上传的实物图片");
        }
        if (form.enabled()) validateAvailable(type, json, form.price(), photo, stock);
        return json;
    }

    /** 单条和批量启用均核对现有图片、工艺和最低可用库存. */
    private static void validateAvailable(String type, String physical, BigDecimal price, String photo, int stock) {
        var option = new CustomComponentOptionEntity();
        option.setComponentType(type);
        option.setMaterialParams(physical);
        option.setPriceDelta(price);
        CustomConfigurationService.validatePhysical(option);
        if (photo == null || photo.isBlank() || stock < ComponentRules.minimumStock(option)) {
            throw new IllegalArgumentException("请先上传实物图片、保存材料并录入库存");
        }
    }

    /** 将钢丝分类投影到现有工艺协议中的链材类型. */
    private String componentType(String type) {
        return "wire".equals(type) ? "chain" : MaterialTypes.require(type);
    }

    /** 拒绝未知、未配置及未获授权的工作室. */
    private void requireShop(OrgActionScope scope, String shop) {
        if (shop == null || !scope.permits(shop))
            throw new IllegalArgumentException("材料不在当前工作室授权范围内");
    }

    /** 将清空图片映射为数据库空值. */
    private String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
