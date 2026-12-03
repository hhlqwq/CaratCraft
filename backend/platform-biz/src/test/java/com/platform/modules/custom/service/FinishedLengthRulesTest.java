package com.platform.modules.custom.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.platform.modules.custom.dto.CustomQuoteRequest;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 验证工艺计算、缺失尺寸、输入边界及冻结规则不随编辑变化. */
class FinishedLengthRulesTest {
    private static final String RULES =
            "{\"mode\":\"SUM\",\"claspMm\":10,\"connectionMm\":2,"
                    + "\"lossMm\":2,\"toleranceMm\":1,\"minLengthMm\":300,\"maxLengthMm\":700}";

    /** 有实测颈围及目标长度时按工艺计算, 不重复累计扣件或悬挂件. */
    @Test
    void computesFinishedLengthFromProductionRules() {
        var result =
                FinishedLengthRules.evaluate(
                        RULES, request("350", "450"), arrangement("200", "240"));
        assertEquals(true, result.get("ready"));
        assertEquals(new BigDecimal("450"), result.get("estimatedFinishedLengthMm"));
        assertEquals(new BigDecimal("350"), result.get("neckCircumferenceMm"));
    }

    /** 承载链与串珠重叠时取较长部分, 不把二维预览估算直接当生产长度. */
    @Test
    void overlayModeDoesNotDoubleCountChain() {
        var result =
                FinishedLengthRules.evaluate(
                        RULES.replace("SUM", "OVERLAY_MAX"),
                        request("350", "450"),
                        arrangement("200", "440"));
        assertEquals(true, result.get("ready"));
        assertEquals(new BigDecimal("450"), result.get("estimatedFinishedLengthMm"));
    }

    /** 钢丝目标长度扣除扣件净占长, 并校验实际可裁剪区间. */
    @Test
    void wireCutUsesManufacturingAllowanceAndRange() {
        var wire =
                Map.<String, Object>of(
                        "componentType",
                        "chain",
                        "carrierKind",
                        "WIRE",
                        "minUseLengthMm",
                        new BigDecimal("350"),
                        "maxUseLengthMm",
                        new BigDecimal("500"));
        var materials = Map.<String, Object>of("arrangement", List.of(item("pearl", "430"), wire));
        String rules = RULES.replace("SUM", "OVERLAY_MAX");
        var sized = FinishedLengthRules.evaluate(rules, request("350", "450"), materials);
        assertEquals(true, sized.get("ready"));
        assertEquals(new BigDecimal("440"), sized.get("wireCutLengthMm"));
        var byBeads = FinishedLengthRules.evaluate(rules, request("350", null), materials);
        assertEquals(new BigDecimal("440"), byBeads.get("suggestedTargetLengthMm"));
        assertEquals(false, byBeads.get("ready"));
        assertEquals(
                false,
                FinishedLengthRules.evaluate(rules, request("350", "530"), materials).get("ready"));
        assertEquals(
                false,
                FinishedLengthRules.evaluate(RULES, request("350", "450"), materials).get("ready"));
    }

    /** 满串换大珠时, 建议长度须包含吊坠挂点并能通过同一容量校验. */
    @Test
    void wireLengthSuggestionIncludesPendantMount() {
        var wire = Map.<String, Object>of(
                "componentType", "chain", "carrierKind", "WIRE",
                "minUseLengthMm", new BigDecimal("350"), "maxUseLengthMm", new BigDecimal("500"));
        var pendant = item("accessory", "25");
        pendant.put("lengthRole", "HANGING");
        pendant.put("mountSpanMm", new BigDecimal("5"));
        var materials = Map.<String, Object>of("arrangement", List.of(item("pearl", "438"), pendant, wire));
        String rules = RULES.replace("SUM", "OVERLAY_MAX");
        var overflow = FinishedLengthRules.evaluate(rules, request(null, "450"), materials);
        assertEquals(false, overflow.get("capacityReady"));
        assertEquals(new BigDecimal("453"), overflow.get("suggestedTargetLengthMm"));
        var fitted = FinishedLengthRules.evaluate(rules, request(null, "453"), materials);
        assertEquals(true, fitted.get("ready"));
        assertEquals(BigDecimal.ZERO, fitted.get("remainingCapacityMm"));
    }

    /** 用户可使用自定义长度, 缺少商家规则或材料尺寸仍只能存草稿. */
    @Test
    void incompleteMeasurementsAndRulesStayDraftOnly() {
        assertEquals(
                false,
                FinishedLengthRules.evaluate(null, request(null, null), arrangement("200", "240"))
                        .get("ready"));
        assertEquals(
                true,
                FinishedLengthRules.evaluate(RULES, request(null, "450"), arrangement("200", "240"))
                        .get("ready"));
        assertEquals(
                false,
                FinishedLengthRules.evaluate(RULES, request("350", "450"), arrangement(null, "240"))
                        .get("ready"));
    }

    /** 超出容差、短于颈围及超出制作范围都不能进入结算. */
    @Test
    void rejectsUnmakeableTargets() {
        for (String target : List.of("300", "460", "800")) {
            assertEquals(
                    false,
                    FinishedLengthRules.evaluate(
                                    RULES, request("350", target), arrangement("200", "240"))
                            .get("ready"));
        }
    }

    /** 商家规则不得省略零值项或使用负数、倒置区间及过多小数. */
    @Test
    void rejectsInvalidRulesAndMeasurements() {
        for (String rules :
                List.of(
                        "{}",
                        "null",
                        "[]",
                        RULES.replace("\"lossMm\":2", "\"lossMm\":-1"),
                        RULES.replace("\"maxLengthMm\":700", "\"maxLengthMm\":200"))) {
            assertThrows(IllegalArgumentException.class, () -> FinishedLengthRules.parse(rules));
        }
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        FinishedLengthRules.evaluate(
                                RULES, request("0", "450"), arrangement("200", "240")));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        FinishedLengthRules.evaluate(
                                RULES, request("350.0001", "450"), arrangement("200", "240")));
    }

    /** 四类中的配饰跨度必须有实测依据, 不再按旧款式类别静默忽略. */
    @Test
    void accessorySpanIsMeasuredAndUnknownSpanPreventsCheckout() {
        var measured =
                Map.<String, Object>of(
                        "arrangement",
                        List.of(
                                item("pearl", "200"),
                                item("chain", "235"),
                                item("accessory", "5")));
        assertEquals(
                true,
                FinishedLengthRules.evaluate(RULES, request("350", "450"), measured).get("ready"));
        var unknown =
                Map.<String, Object>of(
                        "arrangement",
                        List.of(
                                item("pearl", "200"),
                                item("chain", "235"),
                                item("accessory", null)));
        assertEquals(
                false,
                FinishedLengthRules.evaluate(RULES, request("350", "450"), unknown).get("ready"));
    }

    /** 悬挂配饰不占周长, 未确认位置则阻止生产, 不根据名称推断. */
    @Test
    void hangingAccessoryRequiresExplicitLengthRole() {
        var accessory = new LinkedHashMap<String, Object>();
        accessory.put("componentType", "accessory");
        accessory.put("lengthRole", "HANGING");
        accessory.put("mountSpanMm", new BigDecimal("5"));
        var arrangement =
                Map.<String, Object>of(
                        "arrangement",
                        List.of(item("pearl", "200"), item("chain", "240"), accessory));
        assertEquals(
                true,
                FinishedLengthRules.evaluate(RULES, request("350", "450"), arrangement)
                        .get("ready"));
        accessory.remove("lengthRole");
        assertEquals(
                false,
                FinishedLengthRules.evaluate(RULES, request("350", "450"), arrangement)
                        .get("ready"));
        assertThrows(
                IllegalArgumentException.class,
                () -> ComponentRules.parse("{\"lengthRole\":\"guess\"}"));
    }

    /** 混径、异形连接、挂点和间距共同占用链身, 换短链重新校验. */
    @Test
    void measuresAvailableSpaceWithMixedAndHangingMaterials() {
        String overlay = RULES.replace("SUM", "OVERLAY_MAX");
        var request = request(null, "450");
        request.setLayoutSpacingMm(new BigDecimal("2"));
        request.setLayoutOffsetMm(new BigDecimal("5"));
        Map<String, Object> irregular = item("pearl", "12");
        irregular.put("axialMm", new BigDecimal("9"));
        Map<String, Object> hanging = item("accessory", "30");
        hanging.put("lengthRole", "HANGING");
        hanging.put("mountSpanMm", new BigDecimal("3"));
        Map<String, Object> carrier = item("chain", "440");
        carrier.put("fixation", "STOPPER");
        var arrangement =
                Map.<String, Object>of(
                        "arrangement", List.of(carrier, item("pearl", "7"), irregular, hanging));
        var result = FinishedLengthRules.evaluate(overlay, request, arrangement);
        assertEquals(true, result.get("ready"));
        assertEquals(new BigDecimal("407"), result.get("remainingCapacityMm"));
        request.setLayoutOffsetMm(new BigDecimal("211"));
        assertEquals(
                false,
                FinishedLengthRules.evaluate(overlay, request, arrangement).get("capacityReady"));
        var tooShort =
                Map.<String, Object>of(
                        "arrangement", List.of(item("chain", "8"), item("pearl", "7"), irregular));
        request.setLayoutOffsetMm(BigDecimal.ZERO);
        assertEquals(
                false,
                FinishedLengthRules.evaluate(overlay, request, tooShort).get("capacityReady"));
    }

    /** 链条未声明可用固定件时, 任意手动偏移只能回到居中. */
    @Test
    void offsetRequiresVerifiedFixation() {
        var offset = request("350", "450");
        offset.setLayoutOffsetMm(new BigDecimal("2"));
        var output = FinishedLengthRules.evaluate(RULES, offset, arrangement("200", "240"));
        assertEquals(false, output.get("layoutFixedAllowed"));
        assertEquals(false, output.get("ready"));
    }

    /** 同类别配饰实例可各自挂一颗珠, 实际连接针必须能通过对应珠孔. */
    @Test
    @SuppressWarnings("unchecked")
    void pairsDistinctPearlsAndHoldersInOrder() {
        var charm = new com.platform.modules.custom.entity.CustomComponentOptionEntity();
        charm.setId(5L);
        charm.setComponentType("accessory");
        charm.setMaterialParams(
                "{\"spanMm\":3,\"mountSpanMm\":2,\"lengthRole\":\"HANGING\",\"hangerPinDiameterMm\":0.7}");
        var pearl = new com.platform.modules.custom.entity.CustomComponentOptionEntity();
        pearl.setId(6L);
        pearl.setComponentType("pearl");
        pearl.setMaterialParams(
                "{\"diameterMm\":4,\"lengthRole\":\"HANGING\",\"holeDiameterMm\":0.8}");
        var result = NecklaceArrangement.describe(List.of(5L, 6L, 5L, 6L), List.of(charm, pearl));
        var rows = (List<Map<String, Object>>) result.get("arrangement");
        assertEquals(0, rows.get(1).get("attachedToPosition"));
        assertEquals(2, rows.get(3).get("attachedToPosition"));
        pearl.setMaterialParams(
                "{\"diameterMm\":4,\"lengthRole\":\"HANGING\",\"holeDiameterMm\":0.6}");
        assertThrows(
                IllegalArgumentException.class,
                () -> NecklaceArrangement.describe(List.of(5L, 6L), List.of(charm, pearl)));
    }

    /** 创建实测输入, 不使用任何AI估计字段. */
    private CustomQuoteRequest request(String neck, String target) {
        var request = new CustomQuoteRequest();
        request.setNeckCircumferenceMm(neck == null ? null : new BigDecimal(neck));
        request.setTargetLengthMm(target == null ? null : new BigDecimal(target));
        return request;
    }

    /** 测试明确包含未知跨度的扣件, 以验证由工艺规则统一计量. */
    private Map<String, Object> arrangement(String pearl, String chain) {
        return Map.of(
                "arrangement",
                List.of(item("pearl", pearl), item("chain", chain), item("clasp", null)));
    }

    /** 未知尺寸使用null保留原义, 不转换为零. */
    private Map<String, Object> item(String type, String size) {
        var item = new LinkedHashMap<String, Object>();
        item.put("componentType", type);
        item.put("sizeMm", size == null ? null : new BigDecimal(size));
        if ("accessory".equals(type)) {
            item.put("lengthRole", "INLINE");
        }
        return item;
    }
}
