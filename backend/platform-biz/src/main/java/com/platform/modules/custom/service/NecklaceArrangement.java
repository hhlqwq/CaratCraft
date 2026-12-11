package com.platform.modules.custom.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.platform.common.utils.JsonContract;
import com.platform.modules.custom.entity.CustomComponentOptionEntity;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 冻结逐颗顺序和商家实测尺寸, 未知尺寸不推算为生产承诺. */
public final class NecklaceArrangement {
    /** 工具类不允许实例化. */
    private NecklaceArrangement() {}

    /** 按实例顺序复制公开制作参数, 价格和库存仍由报价服务统一计算. */
    public static Map<String, Object> describe(
            List<Long> ids, List<CustomComponentOptionEntity> options) {
        Map<Long, CustomComponentOptionEntity> indexed = new LinkedHashMap<>();
        options.forEach(option -> indexed.put(option.getId(), option));
        List<Map<String, Object>> arrangement = new ArrayList<>();
        BigDecimal occupied = BigDecimal.ZERO;
        BigDecimal chain = BigDecimal.ZERO;
        boolean complete = true;
        for (Long id : ids) {
            CustomComponentOptionEntity option = indexed.get(id);
            JsonNode params =
                    option.getMaterialParams() == null || option.getMaterialParams().isBlank()
                            ? JsonContract.object("{}")
                            : JsonContract.object(option.getMaterialParams());
            boolean pearl = "pearl".equalsIgnoreCase(option.getComponentType());
            boolean isChain = "chain".equalsIgnoreCase(option.getComponentType());
            BigDecimal size =
                    dimension(params, pearl ? "diameterMm" : isChain ? "lengthMm" : "spanMm");
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("optionId", id);
            item.put("position", arrangement.size());
            item.put("componentType", option.getComponentType());
            item.put("optionCode", option.getOptionCode());
            item.put("name", option.getName());
            item.put("sizeMm", size);
            item.put("assetUrl", option.getAssetUrl());
            if (isChain && "WIRE".equals(params.path("carrierKind").asText())) {
                item.put("carrierKind", "WIRE");
                item.put("minUseLengthMm", dimension(params, "minUseLengthMm"));
                item.put("maxUseLengthMm", dimension(params, "maxUseLengthMm"));
            }
            if (isChain && params.hasNonNull("fixation")) {
                item.put("fixation", params.path("fixation").asText());
            }
            if (ComponentRules.isExtender(option)) {
                item.put("claspRole", "EXTENDER");
            }
            if (pearl || "accessory".equalsIgnoreCase(option.getComponentType())) {
                item.put("lengthRole", params.path("lengthRole").asText(null));
                item.put("mountSpanMm", dimension(params, "mountSpanMm"));
            }
            if (pearl) {
                BigDecimal axial = dimension(params, "axialMm");
                item.put("axialMm", axial == null ? size : axial);
                item.put("shape", params.path("shape").asText(null));
                item.put("luster", params.path("luster").asText(null));
                item.put("blemish", params.path("blemish").asText(null));
                BigDecimal hole = dimension(params, "holeDiameterMm");
                if (hole != null) {
                    item.put("holeDiameterMm", hole);
                }
                if (!"INLINE".equals(item.get("lengthRole")) && !arrangement.isEmpty()) {
                    var holder = arrangement.getLast();
                    if (holder.get("hangerPinDiameterMm") instanceof BigDecimal pin) {
                        if (hole != null && hole.compareTo(pin) < 0) {
                            throw new IllegalArgumentException("悬挂珍珠孔径小于扣头穿针, 请选择孔径匹配的珍珠或更换扣头");
                        }
                        if (hole == null) {
                            item.put("fitNeedsMeasurement", true);
                        }
                        item.put("lengthRole", "HANGING");
                        item.put("attachedToPosition", holder.get("position"));
                    }
                }
            } else if ("accessory".equalsIgnoreCase(option.getComponentType())
                    && "HANGING".equals(item.get("lengthRole"))) {
                BigDecimal pin = dimension(params, "hangerPinDiameterMm");
                if (pin != null) {
                    item.put("hangerPinDiameterMm", pin);
                }
            }
            for (String key :
                    List.of("color", "variety", "chainStyle", "claspStyle", "metal", "material")) {
                String value = params.path(key).asText(null);
                if (value != null) item.put(key, value);
            }
            BigDecimal drop = dimension(params, "dropMm");
            if (drop != null) item.put("dropMm", drop);
            arrangement.add(item);
            if (size == null
                    && !("HANGING".equals(item.get("lengthRole"))
                            && item.get("mountSpanMm") != null)) {
                complete = false;
            } else if (isChain) {
                chain = chain.add(size);
            } else if (!item.containsKey("attachedToPosition")) {
                occupied = occupied.add(size == null ? (BigDecimal) item.get("mountSpanMm") : size);
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("arrangement", arrangement);
        result.put("lengthComplete", complete && !ids.isEmpty());
        result.put("estimatedLengthMm", complete && !ids.isEmpty() ? occupied.max(chain) : null);
        result.put("lengthNotice", "长度为材料尺寸估算, 链材与串珠重叠部分不重复相加, 实际成品长度须由商家确认");
        return result;
    }

    /** 只接受商家配置的正数尺寸, 不取规格区间中点或用户传入尺寸. */
    private static BigDecimal dimension(JsonNode params, String key) {
        if (!params.hasNonNull(key)) {
            return null;
        }
        try {
            if (!params.get(key).isNumber()) {
                throw new IllegalArgumentException();
            }
            BigDecimal value = params.get(key).decimalValue();
            if (value.signum() <= 0
                    || value.compareTo(new BigDecimal("3000")) > 0
                    || value.scale() > 3) {
                throw new IllegalArgumentException();
            }
            return value;
        } catch (RuntimeException failure) {
            throw new IllegalArgumentException("材料尺寸无效, 请商家维护" + key);
        }
    }
}
