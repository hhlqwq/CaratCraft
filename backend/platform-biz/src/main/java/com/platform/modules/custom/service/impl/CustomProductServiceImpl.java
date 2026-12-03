package com.platform.modules.custom.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.platform.modules.custom.dao.ComponentStockDao;
import com.platform.modules.custom.dao.CustomComponentOptionDao;
import com.platform.modules.custom.dao.CustomProductDao;
import com.platform.modules.custom.entity.ComponentStockEntity;
import com.platform.modules.custom.entity.CustomComponentOptionEntity;
import com.platform.modules.custom.entity.CustomProductEntity;
import com.platform.modules.custom.service.ComponentRules;
import com.platform.modules.custom.service.CustomProductService;
import com.platform.modules.custom.service.MaterialVisualService;
import com.platform.modules.mall.entity.MallGoodsEntity;
import com.platform.modules.mall.entity.MallProductEntity;
import com.platform.modules.mall.service.MallGoodsService;
import com.platform.modules.mall.service.MallProductService;
import com.platform.modules.mall.service.ShopCatalogAccess;
import com.platform.modules.sys.service.BusinessOrganization;

import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 定制商品服务实现 / Custom product service implementation. */
@Service
public class CustomProductServiceImpl implements CustomProductService {
    private final CustomProductDao customProductDao;
    private final CustomComponentOptionDao componentOptionDao;
    private final ComponentStockDao componentStockDao;
    private final MallGoodsService mallGoodsService;
    private final MallProductService mallProductService;
    private final MaterialVisualService visuals;
    private final ShopCatalogAccess shopAccess;
    private final BusinessOrganization organization;

    @org.springframework.beans.factory.annotation.Autowired
    private com.platform.modules.custom.service.TemplatePreset presets;

    /** 注入定制商品配置及其商品和库存查询依赖. */
    public CustomProductServiceImpl(
            CustomProductDao customProductDao,
            CustomComponentOptionDao componentOptionDao,
            ComponentStockDao componentStockDao,
            MallGoodsService mallGoodsService,
            MallProductService mallProductService,
            MaterialVisualService visuals,
            ShopCatalogAccess shopAccess,
            BusinessOrganization organization) {
        this.customProductDao = customProductDao;
        this.componentOptionDao = componentOptionDao;
        this.componentStockDao = componentStockDao;
        this.mallGoodsService = mallGoodsService;
        this.mallProductService = mallProductService;
        this.visuals = visuals;
        this.shopAccess = shopAccess;
        this.organization = organization;
    }

    /** 获取定制器配置 / Gets customizer configuration. */
    @Override
    public Map<String, Object> getConfig(Integer goodsId) {
        if (goodsId == null) {
            throw new IllegalArgumentException("定制商品ID不能为空");
        }
        MallGoodsEntity goods = shopAccess.requireVisible(mallGoodsService.getById(goodsId));
        CustomProductEntity product = getByGoodsId(goodsId);
        if (product == null) {
            throw new IllegalArgumentException("该商品暂未开放定制");
        }
        Integer primaryProductId = goods.getPrimaryProductId();
        MallProductEntity primaryProduct =
                primaryProductId == null ? null : mallProductService.getById(primaryProductId);
        if (primaryProduct == null || !goodsId.equals(primaryProduct.getGoodsId())) {
            throw new IllegalArgumentException("定制商品缺少有效SKU，请联系商家");
        }
        List<CustomComponentOptionEntity> options = getEnabledOptions(goodsId);
        if (options.isEmpty()) {
            throw new IllegalArgumentException("商家尚未配置可选组件");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("product", product);
        result.put("goodsName", goods.getName());
        result.put("options", options);
        result.put(
                "visualVersions",
                visuals.latest(options.stream().map(CustomComponentOptionEntity::getId).toList()));
        var referenceOptions =
                componentOptionDao
                        .selectList(
                                new LambdaQueryWrapper<CustomComponentOptionEntity>()
                                        .eq(CustomComponentOptionEntity::getGoodsId, goodsId)
                                        .eq(CustomComponentOptionEntity::getEnabled, 0)
                                        .likeRight(
                                                CustomComponentOptionEntity::getOptionCode,
                                                "client-"))
                        .stream()
                        .filter(ComponentRules::isCatalogReference)
                        .toList();
        result.put("referenceOptions", referenceOptions);
        result.put(
                "referenceImages",
                com.platform.modules.custom.service.CustomerMaterialCatalog.referenceImages());
        result.put("availableInstances", availableInstances(goodsId, options));
        result.put("primaryProductId", primaryProductId);
        boolean managed = Integer.valueOf(1).equals(product.getManaged());
        if (product.getPresetJson() != null || managed) {
            result.put("preset", presets.read(goodsId, product.getPresetJson(), managed));
        }
        return result;
    }

    /** 查询启用材料的可追加库存件数, 正式报价和下单仍重新查库存. */
    private Map<Long, Integer> availableInstances(
            Integer goodsId, List<CustomComponentOptionEntity> options) {
        Map<String, Integer> stock = new LinkedHashMap<>();
        for (ComponentStockEntity row :
                componentStockDao.selectList(
                        new LambdaQueryWrapper<ComponentStockEntity>()
                                .eq(ComponentStockEntity::getGoodsId, goodsId))) {
            stock.put(row.getComponentType() + ":" + row.getOptionCode(), row.getStock());
        }
        Map<Long, Integer> availability = new LinkedHashMap<>();
        for (CustomComponentOptionEntity option : options) {
            int quantity = ComponentRules.minimumStock(option);
            if (quantity > 0) {
                int balance =
                        java.util.Objects.requireNonNullElse(
                                option.getMaterialId() == null
                                        ? stock.get(ComponentRules.key(option))
                                        : componentStockDao.sharedBalance(
                                                goodsId,
                                                option.getComponentType(),
                                                option.getOptionCode()),
                                0);
                availability.put(option.getId(), Math.max(0, balance / quantity));
            }
        }
        return availability;
    }

    /** 使用当前定制模板和商城状态提供款式, 避免客户端依赖示例编号. */
    @Override
    public List<Map<String, Object>> listNecklaceStyles() {
        String shop = organization.defaultOrganization();
        if (shop == null) {
            return List.of();
        }
        List<Integer> ids =
                customProductDao
                        .selectList(
                                new LambdaQueryWrapper<CustomProductEntity>()
                                        .select(CustomProductEntity::getGoodsId)
                                        .eq(CustomProductEntity::getEnabled, 1))
                        .stream()
                        .map(CustomProductEntity::getGoodsId)
                        .toList();
        if (ids.isEmpty()) {
            return List.of();
        }
        return mallGoodsService
                .list(
                        shopAccess.published()
                                .select(
                                        MallGoodsEntity::getId,
                                        MallGoodsEntity::getReferenceSample,
                                        MallGoodsEntity::getName,
                                        MallGoodsEntity::getPrimaryPicUrl)
                                .in(MallGoodsEntity::getId, ids)
                                .eq(MallGoodsEntity::getJewelryType, "NECKLACE")
                                .gt(MallGoodsEntity::getPrimaryProductId, 0)
                                .orderByAsc(MallGoodsEntity::getId))
                .stream()
                .map(
                        goods ->
                                Map.<String, Object>of(
                                        "goodsId",
                                        goods.getId(),
                                        "name",
                                        goods.getName(),
                                        "referenceSample",
                                        Boolean.TRUE.equals(goods.getReferenceSample()),
                                        "cover",
                                        java.util.Objects.requireNonNullElse(
                                                goods.getPrimaryPicUrl(), "")))
                .toList();
    }

    /** 根据商品ID获取定制商品 / Gets custom product by goods id. */
    @Override
    public CustomProductEntity getByGoodsId(Integer goodsId) {
        return customProductDao.selectOne(
                new LambdaQueryWrapper<CustomProductEntity>()
                        .eq(CustomProductEntity::getGoodsId, goodsId)
                        .eq(CustomProductEntity::getEnabled, 1));
    }

    /** 根据商品ID获取启用的组件选项 / Gets enabled options by goods id. */
    @Override
    public List<CustomComponentOptionEntity> getEnabledOptions(Integer goodsId) {
        return componentOptionDao.selectList(
                new LambdaQueryWrapper<CustomComponentOptionEntity>()
                        .eq(CustomComponentOptionEntity::getGoodsId, goodsId)
                        .eq(CustomComponentOptionEntity::getEnabled, 1)
                        .apply(
                                "(material_id IS NULL OR EXISTS (SELECT 1 FROM CC_MATERIAL m JOIN"
                                        + " mall_goods g ON g.id=CC_COMPONENT_OPTION.goods_id AND"
                                        + " g.scope_org_no=m.scope_org_no WHERE"
                                        + " m.id=CC_COMPONENT_OPTION.material_id AND m.enabled=1))")
                        .in(
                                CustomComponentOptionEntity::getComponentType,
                                com.platform.modules.custom.service.MaterialTypes.ALL)
                        .orderByAsc(CustomComponentOptionEntity::getZIndex));
    }
}
