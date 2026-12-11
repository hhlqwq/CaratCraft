package com.platform.modules.custom.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.platform.modules.custom.dao.ComponentStockDao;
import com.platform.modules.custom.dao.CustomComponentOptionDao;
import com.platform.modules.custom.dao.CustomProductDao;
import com.platform.modules.custom.dto.CustomQuoteRequest;
import com.platform.modules.custom.entity.ComponentStockEntity;
import com.platform.modules.custom.entity.CustomComponentOptionEntity;
import com.platform.modules.custom.entity.CustomProductEntity;
import com.platform.modules.custom.service.ComponentRules;
import com.platform.modules.custom.service.CustomQuoteService;
import com.platform.modules.custom.service.MaterialVisualService;
import com.platform.modules.mall.entity.MallGoodsEntity;
import com.platform.modules.mall.service.MallGoodsService;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 服务端定制报价实现 / Server-side custom quote implementation. */
@Service
public class CustomQuoteServiceImpl implements CustomQuoteService {
    private final MallGoodsService mallGoodsService;
    private final CustomComponentOptionDao componentOptionDao;
    private final CustomProductDao customProductDao;
    private final ComponentStockDao componentStockDao;
    private final MaterialVisualService visuals;

    /** 注入可信商品、材料与库存来源, 报价不采用客户端传入的价格或尺寸. */
    public CustomQuoteServiceImpl(
            MallGoodsService mallGoodsService,
            CustomComponentOptionDao componentOptionDao,
            CustomProductDao customProductDao,
            ComponentStockDao componentStockDao,
            MaterialVisualService visuals) {
        this.mallGoodsService = mallGoodsService;
        this.componentOptionDao = componentOptionDao;
        this.customProductDao = customProductDao;
        this.componentStockDao = componentStockDao;
        this.visuals = visuals;
    }

    /**
     * 根据选项计算最终价格 / Calculates final price from selected options.
     *
     * @param request 报价请求 / quote request
     * @return 报价结果 / quote result
     */
    @Override
    public Map<String, Object> quote(CustomQuoteRequest request) {
        return quote(request, false, false);
    }

    /** 允许保存已知材料的未完成组合, 订单仍走严格报价. */
    @Override
    public Map<String, Object> quoteDraft(CustomQuoteRequest request) {
        return quote(request, true, false);
    }

    /** 使用相同材料归属和制作规则, 提前给出可选择的真实长度. */
    @Override
    public Map<String, Object> basis(CustomQuoteRequest request) {
        return quote(request, false, true);
    }

    /** 先验证请求和材料归属, 再区分草稿与交易的工艺要求. */
    private Map<String, Object> quote(CustomQuoteRequest request, boolean draft, boolean basis) {
        if (request == null || request.getGoodsId() == null) {
            throw new IllegalArgumentException("请选择定制商品");
        }
        MallGoodsEntity goods = mallGoodsService.getById(request.getGoodsId());
        if (goods == null
                || Integer.valueOf(1).equals(goods.getIsDelete())
                || !Integer.valueOf(1).equals(goods.getIsOnSale())) {
            throw new IllegalArgumentException("定制商品不可售");
        }
        if (request.getEngraving() != null && request.getEngraving().length() > 20) {
            throw new IllegalArgumentException("刻字不能超过20个字符");
        }
        if (request.getNotes() != null && request.getNotes().length() > 200) {
            throw new IllegalArgumentException("备注最多200字");
        }
        for (BigDecimal dimension : new BigDecimal[] {request.getTargetLengthMm(),
                request.getNeckCircumferenceMm(), request.getLayoutSpacingMm(), request.getLayoutOffsetMm()}) {
            if (dimension != null && (dimension.abs().compareTo(BigDecimal.valueOf(3000)) > 0 || dimension.scale() > 3)) {
                throw new IllegalArgumentException("尺寸或间距超出支持范围");
            }
        }
        boolean arranged = request.getArrangementOptionIds() != null;
        List<Long> instanceIds =
                arranged ? request.getArrangementOptionIds() : request.getOptionIds();
        if (arranged && request.getOptionIds() != null && !request.getOptionIds().isEmpty()) {
            throw new IllegalArgumentException("不能同时提交排列和旧版选项");
        }
        if (instanceIds != null && instanceIds.size() > 2048) {
            throw new IllegalArgumentException("排列请求超过2048项处理容量");
        }
        Map<Long, Integer> counts = new LinkedHashMap<>();
        if (instanceIds != null) {
            for (Long id : instanceIds) {
                if (id == null || id <= 0) {
                    throw new IllegalArgumentException("材料ID无效");
                }
                counts.merge(id, 1, Integer::sum);
            }
        }
        CustomProductEntity customProduct =
                customProductDao.selectOne(
                        new LambdaQueryWrapper<CustomProductEntity>()
                                .eq(CustomProductEntity::getGoodsId, request.getGoodsId())
                                .eq(CustomProductEntity::getEnabled, 1));
        if (customProduct == null) {
            throw new IllegalArgumentException("该商品未开放定制");
        }
        List<CustomComponentOptionEntity> options =
                componentOptionDao.selectList(
                        new LambdaQueryWrapper<CustomComponentOptionEntity>()
                                .eq(CustomComponentOptionEntity::getGoodsId, request.getGoodsId())
                                .apply(
                                        "(material_id IS NULL OR EXISTS (SELECT 1 FROM CC_MATERIAL"
                                                + " m JOIN mall_goods g ON"
                                                + " g.id=CC_COMPONENT_OPTION.goods_id AND"
                                                + " g.scope_org_no=m.scope_org_no WHERE"
                                                + " m.id=CC_COMPONENT_OPTION.material_id AND"
                                                + " m.enabled=1))"));
        Map<Long, CustomComponentOptionEntity> selected = new LinkedHashMap<>();
        Set<String> selectedTypes = new HashSet<>();
        for (Long optionId : counts.keySet()) {
            if (!arranged && counts.get(optionId) > 1) {
                throw new IllegalArgumentException("定制选项不能重复");
            }
            CustomComponentOptionEntity option =
                    options.stream()
                            .filter(item -> item.getId().equals(optionId))
                            .filter(
                                    item ->
                                            Integer.valueOf(1).equals(item.getEnabled())
                                                    || ComponentRules.isCatalogReference(item))
                            .findFirst()
                            .orElseThrow(() -> new IllegalArgumentException("包含无效的定制选项"));
            if (!selectedTypes.add(option.getComponentType()) && !arranged) {
                throw new IllegalArgumentException("同类组件只能选择一个");
            }
            selected.put(optionId, option);
        }
        if ("NECKLACE".equals(goods.getJewelryType())) {
            validateNecklaceSlots(counts, selected);
        }
        if (basis) return validateBasis(request, customProduct, instanceIds, selected);
        if (selected.values().stream().anyMatch(ComponentRules::isCatalogReference)) {
            return Map.of(
                    "goodsId",
                    goods.getId(),
                    "checkoutReady",
                    false,
                    "referencePreview",
                    true,
                    "sizing",
                    Map.of("ready", false, "notice", "设计含待核对材料，可保存草稿，确认库存、价格及工艺后再购买"));
        }
        try {
            return calculate(request, goods, customProduct, instanceIds, counts, selected);
        } catch (IllegalArgumentException error) {
            if (!draft) {
                throw error;
            }
            return Map.of(
                    "goodsId", goods.getId(),
                    "checkoutReady", false,
                    "sizing",
                            Map.of(
                                    "ready",
                                    false,
                                    "notice",
                                    Objects.requireNonNullElse(error.getMessage(), "当前组合无法制作")));
        }
    }

    /** 钢丝范围由材料和制作规则的交集决定, 金属链返回当前配置可达成的长度. */
    private Map<String, Object> validateBasis(CustomQuoteRequest request, CustomProductEntity product,
            List<Long> ids, Map<Long, CustomComponentOptionEntity> selected) {
        var carrier = selected.values().stream().filter(item -> "chain".equals(item.getComponentType()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("请先选择基础链条或钢丝"));
        if (selected.values().stream().anyMatch(ComponentRules::isCatalogReference)) {
            throw new IllegalArgumentException("请选择商家确认可用的基础材料");
        }
        var arrangement = com.platform.modules.custom.service.NecklaceArrangement.describe(ids, List.copyOf(selected.values()));
        var sizing = com.platform.modules.custom.service.FinishedLengthRules.evaluate(product.getLengthRules(), request, arrangement);
        boolean wire = ComponentRules.isWire(carrier);
        var result = new LinkedHashMap<String, Object>();
        result.put("adjustable", wire);
        result.put("minLengthMm", sizing.get("basisMinLengthMm"));
        result.put("maxLengthMm", sizing.get("basisMaxLengthMm"));
        Object estimate = sizing.get("estimatedFinishedLengthMm");
        result.put("fixedLengthMm", wire ? null : estimate);
        boolean ready = Boolean.TRUE.equals(sizing.get("ready"));
        boolean closure = selected.values().stream().anyMatch(item ->
                "clasp".equals(item.getComponentType()) && !ComponentRules.isExtender(item));
        boolean requiresClosure = List.of(com.platform.modules.custom.service.MaterialTypes
                .required(product.getRequiredComponentTypes()).split(",")).contains("clasp");
        if (!wire && request.getTargetLengthMm() != null && estimate instanceof BigDecimal length) {
            ready = ready && length.compareTo(request.getTargetLengthMm()) == 0;
        }
        result.put("ready", ready && (!requiresClosure || closure));
        result.put("notice", requiresClosure && !closure ? "该款式需要选择主尾扣" :
                !wire && !ready && estimate != null ? "当前链材只能使用支持的成品长度" : sizing.get("notice"));
        return result;
    }

    /** 草稿、参考预览和交易采用相同的固定槽位数量限制. */
    private static void validateNecklaceSlots(
            Map<Long, Integer> counts, Map<Long, CustomComponentOptionEntity> selected) {
        int chains = 0;
        int closures = 0;
        int extenders = 0;
        for (var option : selected.values()) {
            int instances = counts.get(option.getId());
            if ("chain".equals(option.getComponentType())) {
                chains += instances;
            } else if (ComponentRules.isExtender(option)) {
                extenders += instances;
            } else if ("clasp".equals(option.getComponentType())) {
                closures += instances;
            }
        }
        if (chains > 1) {
            throw new IllegalArgumentException("项链只能使用一条基础链");
        }
        if (closures > 1) {
            throw new IllegalArgumentException("项链只能使用一个主尾扣");
        }
        if (extenders > 1) {
            throw new IllegalArgumentException("项链只能使用一条延长链");
        }
    }

    /** 按实耗向上取整为库存毫米, 缺少长度时不返回可以交易的报价. */
    private static int wireQuantity(Map<String, Object> sizing) {
        if (sizing.get("wireCutLengthMm") instanceof BigDecimal cut) {
            return cut.setScale(0, java.math.RoundingMode.CEILING).intValueExact();
        }
        throw new IllegalArgumentException(String.valueOf(sizing.get("notice")));
    }

    /** 按库存、价格和工艺计算可展示报价, 保留有序排列及冻结库存清单. */
    private Map<String, Object> calculate(
            CustomQuoteRequest request,
            MallGoodsEntity goods,
            CustomProductEntity customProduct,
            List<Long> instanceIds,
            Map<Long, Integer> counts,
            Map<Long, CustomComponentOptionEntity> selected) {
        boolean arranged = request.getArrangementOptionIds() != null;
        BigDecimal basePrice = Objects.requireNonNullElse(goods.getRetailPrice(), BigDecimal.ZERO);
        BigDecimal optionTotal = BigDecimal.ZERO;
        java.util.List<CustomComponentOptionEntity> selectedOptions = new java.util.ArrayList<>();
        java.util.List<Map<String, Object>> components = new java.util.ArrayList<>();
        Set<String> selectedTypes = new HashSet<>();
        Map<String, Object> arrangement =
                com.platform.modules.custom.service.NecklaceArrangement.describe(
                        instanceIds == null ? List.of() : instanceIds,
                        List.copyOf(selected.values()));
        Map<String, Object> sizing =
                com.platform.modules.custom.service.FinishedLengthRules.evaluate(
                        customProduct.getLengthRules(), request, arrangement);
        Map<Long, MaterialVisualService.Version> visualVersions = visuals.latest(selected.keySet());
        for (CustomComponentOptionEntity option : selected.values()) {
            Long optionId = option.getId();
            selectedTypes.add(option.getComponentType());
            com.platform.modules.custom.service.MaterialTypes.require(option.getComponentType());
            selectedOptions.add(option);
            var rules =
                    com.platform.modules.custom.service.ComponentRules.parse(
                            option.getMaterialParams());
            Map<String, Object> component = new LinkedHashMap<>();
            component.put("optionId", option.getId());
            component.put("componentType", option.getComponentType());
            component.put("optionCode", option.getOptionCode());
            if (option.getMaterialId() != null) {
                component.put("materialId", option.getMaterialId());
            }
            component.put("name", option.getName());
            int instances = counts.get(optionId);
            boolean wire = ComponentRules.isWire(option);
            int quantity =
                    wire ? wireQuantity(sizing) : Math.multiplyExact(rules.quantity(), instances);
            if (quantity > 10000) {
                throw new IllegalArgumentException("单种材料累计用量不能超过10000单位");
            }
            component.put("instances", instances);
            component.put("quantity", quantity);
            component.put("unit", rules.unit());
            BigDecimal unitPrice =
                    Objects.requireNonNullElse(option.getPriceDelta(), BigDecimal.ZERO);
            if (unitPrice.signum() < 0) {
                throw new IllegalArgumentException("材料价格不能为负数");
            }
            component.put("unitPrice", unitPrice);
            BigDecimal linePrice =
                    unitPrice.multiply(BigDecimal.valueOf(wire ? quantity : instances))
                            .setScale(2, java.math.RoundingMode.HALF_UP);
            component.put("linePrice", linePrice);
            component.put("assetUrl", option.getAssetUrl());
            component.put("zIndex", option.getZIndex());
            component.put("materialParams", option.getMaterialParams());
            if (visualVersions.containsKey(optionId)) {
                component.put("visual", visualVersions.get(optionId));
            }
            components.add(component);
            // 校验组件库存 / Validate component stock
            Integer available = availableStock(request.getGoodsId(), option);
            if (quantity > 0 && (available == null || available < quantity)) {
                throw new IllegalArgumentException("组件 " + option.getName() + " 库存不足");
            }
            optionTotal = optionTotal.add(linePrice);
        }
        boolean requiredComplete = hasRequiredTypes(customProduct, selectedTypes);
        ComponentRules.validate(selectedOptions);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> placements =
                (List<Map<String, Object>>) arrangement.get("arrangement");
        Set<Long> directPearls = new HashSet<>();
        for (var placement : placements) {
            if ("pearl".equals(placement.get("componentType"))
                    && !"HANGING".equals(placement.get("lengthRole"))) {
                directPearls.add((Long) placement.get("optionId"));
            }
        }
        String measurementNotice = null;
        try {
            ComponentRules.validateFit(selectedOptions, directPearls);
        } catch (ComponentRules.MeasurementNeeded pending) {
            measurementNotice = pending.getMessage();
        }
        if (measurementNotice == null
                && placements.stream().anyMatch(item -> Boolean.TRUE.equals(item.get("fitNeedsMeasurement")))) {
            measurementNotice = "悬挂珍珠孔径待商家实测确认，可先提交制作评估";
        }
        BigDecimal totalPrice = basePrice.add(optionTotal);
        if (totalPrice.compareTo(new BigDecimal("0.01")) < 0) {
            throw new IllegalArgumentException("定制商品价格配置无效");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("goodsId", goods.getId());
        result.put("basePrice", basePrice);
        result.put("optionTotal", optionTotal);
        result.put("totalPrice", totalPrice);
        result.put("selectedOptionIds", request.getOptionIds());
        result.put("components", components);
        if (arranged) {
            result.putAll(arrangement);
        }
        boolean necklace = "NECKLACE".equals(goods.getJewelryType());
        long claspCount =
                selected.values().stream()
                        .filter(
                                option ->
                                        "clasp".equals(option.getComponentType())
                                                && !ComponentRules.isExtender(option))
                        .mapToLong(option -> counts.get(option.getId()))
                        .sum();
        long extenderCount =
                selected.values().stream()
                        .filter(ComponentRules::isExtender)
                        .mapToLong(option -> counts.get(option.getId()))
                        .sum();
        Set<Object> usedHangers = new HashSet<>();
        placements.stream().map(item -> item.get("attachedToPosition"))
                .filter(Objects::nonNull).forEach(usedHangers::add);
        long emptyHangers = placements.stream().filter(item -> item.get("hangerPinDiameterMm") != null
                && !usedHangers.contains(item.get("position"))).count();
        if (necklace && emptyHangers > 0) sizing.put("emptyHangers", emptyHangers);
        if (necklace && !selectedTypes.contains("pearl")) {
            sizing.put("ready", false);
            sizing.put("notice", "请至少添加一颗珍珠");
        } else if (necklace && extenderCount > 0 && claspCount != 1) {
            sizing.put("ready", false);
            sizing.put("notice", "延长链须搭配一个兼容的主尾扣");
        } else if (necklace && emptyHangers > 0) {
            sizing.put("ready", false);
            sizing.put("notice", "请在每个穿珠扣头后配一颗孔径匹配的珍珠，或移除空扣头");
        } else if (!requiredComplete) {
            sizing.put("ready", false);
            sizing.put("notice", "必选材料尚未补齐, 可以保存草稿后继续编辑");
        } else if (measurementNotice != null && Boolean.TRUE.equals(sizing.get("ready"))) {
            sizing.put("ready", false);
            sizing.put("notice", measurementNotice);
            result.put("evaluationAllowed", true);
        }
        // 基础表单的可选区间不进入正式报价快照, 以免旧报价发生伪变更.
        sizing.remove("basisMinLengthMm");
        sizing.remove("basisMaxLengthMm");
        result.put("sizing", sizing);
        result.put("checkoutReady", sizing.get("ready"));
        result.put("previewWidth", customProduct.getPreviewWidth());
        result.put("previewHeight", customProduct.getPreviewHeight());
        result.put("engraving", request.getEngraving());
        return result;
    }

    /** 校验商品配置的必选组件组 / Validates required component groups. */
    private boolean hasRequiredTypes(CustomProductEntity product, Set<String> selectedTypes) {
        String required =
                com.platform.modules.custom.service.MaterialTypes.required(
                        product.getRequiredComponentTypes());
        if (required.isBlank()) {
            return true;
        }
        for (String requiredType : required.split(",")) {
            if (!requiredType.isBlank() && !selectedTypes.contains(requiredType.trim())) {
                return false;
            }
        }
        return true;
    }

    /** 新模板读取工作室共享余额, 历史项继续使用原库存键. */
    private Integer availableStock(Integer goodsId, CustomComponentOptionEntity option) {
        if (option.getMaterialId() != null) {
            return componentStockDao.sharedBalance(
                    goodsId, option.getComponentType(), option.getOptionCode());
        }
        var stock =
                componentStockDao.selectOne(
                        new LambdaQueryWrapper<ComponentStockEntity>()
                                .eq(ComponentStockEntity::getGoodsId, goodsId)
                                .eq(
                                        ComponentStockEntity::getComponentType,
                                        option.getComponentType())
                                .eq(ComponentStockEntity::getOptionCode, option.getOptionCode()));
        return stock == null ? null : stock.getStock();
    }
}
