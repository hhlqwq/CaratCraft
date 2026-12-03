package com.platform.modules.custom.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.platform.common.utils.JsonContract;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 商家和消费者共用已保存排列与独立材料的映射. */
@Component
public class TemplatePreset {
    private final JdbcTemplate jdbc;

    /** 只从模板已有关系恢复数据. */
    public TemplatePreset(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 仅在映射可证明时补充显示字段, 不覆盖原始模板. */
    public ObjectNode read(int goodsId, String stored, boolean managed) {
        ObjectNode value = (ObjectNode) JsonContract.object(stored == null ? "{}" : stored);
        if (!managed) return value;
        var links = jdbc.queryForList(
                "SELECT o.id,o.material_id,m.name FROM CC_COMPONENT_OPTION o JOIN mall_goods g ON g.id=o.goods_id"
                        + " JOIN CC_MATERIAL m ON m.id=o.material_id AND m.scope_org_no=g.scope_org_no"
                        + " WHERE o.goods_id=? AND o.enabled=1 ORDER BY o.id", goodsId);
        Map<Long, Long> materialOf = new LinkedHashMap<>();
        Map<Long, Long> optionOf = new LinkedHashMap<>();
        Map<Long, String> names = new LinkedHashMap<>();
        for (var row : links) {
            long option = ((Number) row.get("id")).longValue();
            long material = ((Number) row.get("material_id")).longValue();
            materialOf.put(option, material);
            if (optionOf.put(material, option) != null) return value.put("needsReview", true);
            names.put(material, String.valueOf(row.get("name")));
        }
        JsonNode optionNodes = value.has("arrangementOptionIds")
                ? value.get("arrangementOptionIds") : value.get("optionIds");
        JsonNode materialNodes = value.get("arrangementMaterialIds");
        List<Long> options = ids(optionNodes);
        List<Long> materials = ids(materialNodes);
        if (options == null || materials == null || (optionNodes == null && materialNodes == null)) {
            return value.put("needsReview", true);
        }
        if (optionNodes == null) options = materials.stream().map(optionOf::get).toList();
        List<Long> linked = options.stream().map(materialOf::get).toList();
        if (linked.stream().anyMatch(Objects::isNull)
                || (materialNodes != null && !linked.equals(materials))) {
            return value.put("needsReview", true);
        }
        List<Long> selected = value.has("materialIds") ? ids(value.get("materialIds"))
                : new ArrayList<>(optionOf.keySet());
        if (selected == null || !selected.containsAll(linked) || !optionOf.keySet().containsAll(selected)) {
            return value.put("needsReview", true);
        }
        var optionArray = value.putArray("arrangementOptionIds");
        options.forEach(optionArray::add);
        var materialArray = value.putArray("arrangementMaterialIds");
        linked.forEach(materialArray::add);
        var selectedArray = value.putArray("materialIds");
        selected.forEach(selectedArray::add);
        var choices = value.putArray("selectedMaterials");
        for (Long id : selected) choices.addObject().put("id", id).put("name", names.get(id));
        return value;
    }

    /** 只接受合法的材料与选项标识, 保留每个实例的原顺序. */
    private static List<Long> ids(JsonNode node) {
        if (node == null) return List.of();
        if (!node.isArray()) return null;
        List<Long> result = new ArrayList<>();
        for (var value : node) {
            if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() <= 0) return null;
            result.add(value.longValue());
        }
        return result;
    }
}
