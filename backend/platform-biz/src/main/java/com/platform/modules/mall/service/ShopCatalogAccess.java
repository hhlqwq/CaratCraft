package com.platform.modules.mall.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.platform.modules.mall.entity.MallGoodsEntity;
import com.platform.modules.sys.service.BusinessOrganization;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

import java.util.Map;

/** 小程序从部署配置确定工作室, 目录、报价和购买均不接受客户端指定工作室. */
@Component
@RequiredArgsConstructor
public class ShopCatalogAccess {
    private final BusinessOrganization organization;

    @org.springframework.beans.factory.annotation.Value("${caratcraft.environment:${CARATCRAFT_ENV:production}}")
    private String environment = "production";

    /** 为原有 XML 查询附加来自服务端的公开目录范围. */
    public void constrain(Map<String, Object> parameters) {
        parameters.put("publicWorkspace", true);
        parameters.put("workspaceOrgNo", organization.defaultOrganization());
        parameters.put("includeReferenceSamples", referenceSamplesAllowed());
    }

    /** 普通目录排除内部生成的定制款交易锚点, 定制款详情和款式列表各自可读. */
    public LambdaQueryWrapper<MallGoodsEntity> listing() {
        return published().notExists(
                        "SELECT 1 FROM CC_CUSTOM_PRODUCT p WHERE p.goods_id=mall_goods.id AND"
                            + " p.managed=1");
    }

    /** 商品详情和独立定制入口共享生产样例边界. */
    public LambdaQueryWrapper<MallGoodsEntity> published() {
        return new LambdaQueryWrapper<MallGoodsEntity>()
                .eq(MallGoodsEntity::getScopeOrgNo, organization.defaultOrganization())
                .eq(MallGoodsEntity::getIsDelete, 0)
                .eq(MallGoodsEntity::getIsOnSale, 1)
                .eq(!referenceSamplesAllowed(), MallGoodsEntity::getReferenceSample, false);
    }

    /** 参考样例仅供本地和局域网验收, 由服务端部署环境决定. */
    public boolean referenceSamplesAllowed() {
        return "local".equals(environment) || "lan".equals(environment);
    }

    /** 已下架、未知归属及范围外的商品都不可从客户侧读取或交易. */
    public boolean visible(MallGoodsEntity item) {
        String workspace = organization.defaultOrganization();
        return workspace != null
                && item != null
                && workspace.equals(item.getScopeOrgNo())
                && Integer.valueOf(0).equals(item.getIsDelete())
                && Integer.valueOf(1).equals(item.getIsOnSale())
                && (referenceSamplesAllowed() || !Boolean.TRUE.equals(item.getReferenceSample()));
    }

    /** 当请求直接带商品编号时先核对真实数据库归属. */
    public MallGoodsEntity requireVisible(MallGoodsEntity item) {
        if (!visible(item)) {
            throw new IllegalArgumentException("商品已下架或不存在");
        }
        return item;
    }
}
