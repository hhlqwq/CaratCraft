package com.platform.modules.custom.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.platform.common.utils.JsonContract;
import com.platform.modules.custom.entity.CustomComponentOptionEntity;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 商家可配置的单件用量及跨组件规则, 不虚构真实工艺限制. */
public record ComponentRules(
        int quantity, String unit, Set<String> incompatible, Set<String> required) {

    /** 默认一件用一单位, 支持虚拟选项用量0, 无规则时不增加臆测限制. */
    public static ComponentRules parse(String json) {
        if (json == null || json.isBlank()) {
            return new ComponentRules(1, "件", Set.of(), Set.of());
        }
        try {
            if (json.length() > 8192) {
                throw new IllegalArgumentException();
            }
            JsonNode root = JsonContract.object(json);
            if (!root.isObject()) {
                throw new IllegalArgumentException();
            }
            JsonNode count = root.path("stockQuantity");
            int quantity = count.isMissingNode() ? 1 : count.intValue();
            if ((!count.isMissingNode() && (!count.isIntegralNumber() || !count.canConvertToInt()))
                    || quantity < 0
                    || quantity > 10000) {
                throw new IllegalArgumentException();
            }
            String unit = root.path("stockUnit").asText("件");
            if (unit.isBlank() || unit.length() > 10) {
                throw new IllegalArgumentException();
            }
            for (String key :
                    List.of(
                            "diameterMm",
                            "spanMm",
                            "lengthMm",
                            "axialMm",
                            "mountSpanMm",
                            "hangerPinDiameterMm",
                            "holeDiameterMm",
                            "wireDiameterMm",
                            "dropMm",
                            "widthMm",
                            "heightMm",
                            "depthMm",
                            "widthOfChainMm",
                            "endDiameterMm",
                            "minUseLengthMm",
                            "maxUseLengthMm",
                            "salesSizeMinMm",
                            "salesSizeMaxMm")) {
                JsonNode value = root.path(key);
                if (!value.isMissingNode() && !value.isNull()) {
                    if (!value.isNumber()) {
                        throw new IllegalArgumentException();
                    }
                    var size = value.decimalValue();
                    if (size.signum() <= 0
                            || size.compareTo(new java.math.BigDecimal("3000")) > 0
                            || size.scale() > 3) {
                        throw new IllegalArgumentException();
                    }
                }
            }
            for (String key : List.of("shape", "luster", "blemish")) {
                JsonNode value = root.path(key);
                if (!value.isMissingNode()
                        && (!value.isTextual()
                                || value.asText().isBlank()
                                || value.asText().length() > 30)) {
                    throw new IllegalArgumentException();
                }
            }
            JsonNode role = root.path("lengthRole");
            if (!role.isMissingNode()
                    && !role.isNull()
                    && (!role.isTextual()
                            || !List.of("INLINE", "HANGING").contains(role.asText()))) {
                throw new IllegalArgumentException();
            }
            JsonNode claspRole = root.path("claspRole");
            if (!claspRole.isMissingNode()
                    && !claspRole.isNull()
                    && !List.of("CLOSURE", "EXTENDER").contains(claspRole.asText())) {
                throw new IllegalArgumentException();
            }
            validateRange(root, "salesSizeMinMm", "salesSizeMaxMm");
            validateRange(root, "minUseLengthMm", "maxUseLengthMm");
            JsonNode carrier = root.path("carrierKind");
            if (!carrier.isMissingNode()
                    && !carrier.isNull()
                    && !List.of("WIRE", "CHAIN").contains(carrier.asText())) {
                throw new IllegalArgumentException();
            }
            JsonNode fixation = root.path("fixation");
            if (!fixation.isMissingNode()
                    && !fixation.isNull()
                    && !List.of("CRIMP", "STOPPER", "FIXED_LINK").contains(fixation.asText())) {
                throw new IllegalArgumentException();
            }
            return new ComponentRules(
                    quantity,
                    unit,
                    keys(root.path("incompatibleWith")),
                    keys(root.path("requires")));
        } catch (Exception failure) {
            throw new IllegalArgumentException("材料规则格式无效, 请检查单位、用量、尺寸、品质和搭配规则");
        }
    }

    /** 范围规则只有两端同时存在才生效, 不把空值解释为零. */
    private static void validateRange(JsonNode root, String low, String high) {
        if (root.hasNonNull(low) != root.hasNonNull(high)
                || root.hasNonNull(low)
                        && root.path(low).decimalValue().compareTo(root.path(high).decimalValue())
                                > 0) {
            throw new IllegalArgumentException();
        }
    }

    /** 扩展链位于尾扣组, 但和主尾扣属于不同连接职责. */
    public static boolean isExtender(CustomComponentOptionEntity option) {
        if (!"clasp".equals(option.getComponentType())) {
            return false;
        }
        return "EXTENDER".equals(parameters(option).path("claspRole").asText())
                || "client-extension".equals(option.getOptionCode());
    }

    /** 只有明确配置的线材使用按毫米计价, 旧链材仍使用原计量契约. */
    public static boolean isWire(CustomComponentOptionEntity option) {
        return "chain".equals(option.getComponentType())
                && "WIRE".equals(parameters(option).path("carrierKind").asText());
    }

    /** 开放配置或提示缺货时, 钢丝使用最短可制作长度对应的毫米数. */
    public static int minimumStock(CustomComponentOptionEntity option) {
        if (isWire(option)) {
            return parameters(option)
                    .path("minUseLengthMm")
                    .decimalValue()
                    .setScale(0, java.math.RoundingMode.CEILING)
                    .intValueExact();
        }
        return parse(option.getMaterialParams()).quantity();
    }

    /** 只公开目录参考项, 常规停用材料继续从消费者选项中隐藏. */
    public static boolean isCatalogReference(CustomComponentOptionEntity option) {
        return Integer.valueOf(0).equals(option.getEnabled())
                && option.getOptionCode() != null
                && option.getOptionCode().startsWith("client-")
                && parameters(option).path("candidateOnly").asBoolean(false);
    }

    /** 读取可选配置字段, 旧材料没有字段时沿用主尾扣等既有语义. */
    private static JsonNode parameters(CustomComponentOptionEntity option) {
        String json = option.getMaterialParams();
        return JsonContract.object(json == null || json.isBlank() ? "{}" : json);
    }

    /** 配件稳定标识用于工艺规则, 与数据库自增ID和展示名解耦. */
    public static String key(CustomComponentOptionEntity option) {
        return option.getComponentType() + ":" + option.getOptionCode();
    }

    /** 报价和下单共同执行互斥与依赖, 不只在页面隐藏不可选组合. */
    public static void validate(List<CustomComponentOptionEntity> selected) {
        Set<String> keys = new HashSet<>();
        selected.forEach(option -> keys.add(key(option)));
        for (CustomComponentOptionEntity option : selected) {
            ComponentRules rules = parse(option.getMaterialParams());
            if (rules.incompatible().stream().anyMatch(keys::contains)) {
                throw new IllegalArgumentException(option.getName() + "与所选材料不能组合");
            }
            if (!keys.containsAll(rules.required())) {
                throw new IllegalArgumentException(option.getName() + "缺少商家要求的搭配材料");
            }
        }
    }

    /** 区分尚待实测的规格和已知不能制作的组合. */
    public static final class MeasurementNeeded extends IllegalArgumentException {
        /** 保留可向顾客说明的缺失资料. */
        public MeasurementNeeded(String message) {
            super(message);
        }
    }

    /** 穿链与连续串接使用实际孔径校验, 垂挂件沿用商家配置的连接件约束. */
    public static void validateFit(
            List<CustomComponentOptionEntity> selected, Set<Long> directPearls) {
        var carrier =
                selected.stream()
                        .filter(option -> "chain".equals(option.getComponentType()))
                        .map(ComponentRules::parameters)
                        .findFirst();
        if (carrier.isEmpty()) {
            return;
        }
        String missing = null;
        for (CustomComponentOptionEntity option : selected) {
            JsonNode params = parameters(option);
            boolean directPearl = directPearls.contains(option.getId());
            boolean measuredSpacer = "accessory".equals(option.getComponentType())
                    && "INLINE".equals(params.path("lengthRole").asText())
                    && params.path("holeDiameterMm").isNumber();
            if (!directPearl && !measuredSpacer) {
                continue;
            }
            if ("HANGING".equals(params.path("lengthRole").asText())) {
                continue;
            }
            JsonNode base = carrier.get();
            JsonNode hole = params.path("holeDiameterMm");
            boolean chain = "CHAIN".equals(base.path("carrierKind").asText());
            JsonNode diameter = params.path("diameterMm");
            if (directPearl && chain && !diameter.isNumber()) {
                missing = option.getName() + "的实测珠径待确认";
            } else if (directPearl && chain && diameter.decimalValue().compareTo(java.math.BigDecimal.valueOf(5)) < 0) {
                throw new IllegalArgumentException(option.getName() + "小于 5 mm，请加适用扣头改为悬挂，或改选钢丝");
            }
            JsonNode passThrough =
                    base.hasNonNull("endDiameterMm")
                            ? base.path("endDiameterMm")
                            : base.path("wireDiameterMm");
            if (directPearl && chain && (!hole.isNumber() || !passThrough.isNumber())) {
                missing = "直接穿链需商家实测珠孔和链条穿入端尺寸";
            }
            if (hole.isNumber()
                    && passThrough.isNumber()
                    && hole.decimalValue().compareTo(passThrough.decimalValue()) < 0) {
                throw new IllegalArgumentException(option.getName() + "的孔径小于所选链材，请换孔径匹配的材料或更细的链材");
            }
        }
        if (missing != null) throw new MeasurementNeeded(missing);
    }

    /** 每项规则限定为组件类型和代码, 拒绝任意脚本或无限数组. */
    private static Set<String> keys(JsonNode values) {
        if (values.isMissingNode()) {
            return Set.of();
        }
        if (!values.isArray() || values.size() > 100) {
            throw new IllegalArgumentException();
        }
        Set<String> result = new HashSet<>();
        for (JsonNode value : values) {
            if (!value.isTextual()
                    || !value.asText().matches("[A-Za-z0-9_-]{1,32}:[A-Za-z0-9_.-]{1,64}")) {
                throw new IllegalArgumentException();
            }
            MaterialTypes.require(value.asText().split(":", 2)[0]);
            result.add(value.asText());
        }
        return Set.copyOf(result);
    }
}
