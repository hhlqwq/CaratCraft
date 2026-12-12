/*
 *
 *      Copyright (c) 2018-2099, hehailong All rights reserved.
 *
 *  Redistribution and use in source and binary forms, with or without
 *  modification, are permitted provided that the following conditions are met:
 *
 * Redistributions of source code must retain the above copyright notice,
 *  this list of conditions and the following disclaimer.
 *  Redistributions in binary form must reproduce the above copyright
 *  notice, this list of conditions and the following disclaimer in the
 *  documentation and/or other materials provided with the distribution.
 *  Neither the name of the openwtai.com developer nor the names of its
 *  contributors may be used to endorse or promote products derived from
 *  this software without specific prior written permission.
 *  Author: hehailong(845367567@qq.com)
 *
 */
package com.platform.modules.mall.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.platform.common.exception.BusinessException;
import com.platform.common.utils.Query;
import com.platform.modules.mall.dao.MallGoodsDao;
import com.platform.modules.mall.entity.MallGoodsEntity;
import com.platform.modules.mall.service.MallGoodsService;
import com.platform.modules.mall.service.PearlProductValidator;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Service实现类
 *
 * @author hehailong
 * @since 2026-02-24 13:15:28
 */
@Service("mallGoodsService")
public class MallGoodsServiceImpl extends ServiceImpl<MallGoodsDao, MallGoodsEntity>
        implements MallGoodsService {
    @Autowired private PearlProductValidator pearlProductValidator;

    @Override
    public List<MallGoodsEntity> queryAll(Map<String, Object> params) {
        return baseMapper.queryAll(params);
    }

    @Override
    public List<MallGoodsEntity> queryAllByWrapper(QueryWrapper<MallGoodsEntity> queryWrapper) {
        return this.list(queryWrapper);
    }

    @Override
    public Page<MallGoodsEntity> queryPage(Map<String, Object> params) {
        // 排序仅使用已约定的列, 不拼入请求参数.
        String order =
                switch (String.valueOf(params.get("order"))) {
                    case "price-up", "price-down" -> "T.retail_price";
                    case "stock" -> "T.goods_number";
                    case "sales" -> "T.sell_volume";
                    default -> "T.id";
                };
        params.put("sidx", order);
        params.put("asc", "price-up".equals(params.get("order")));
        Page<MallGoodsEntity> page = new Query<MallGoodsEntity>(params).getPage();
        return page.setRecords(baseMapper.selectMallGoodsPage(page, params));
    }

    /** 稳定顺序锁定商品并复用单项校验, 任一失败整组维持原销售状态. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changeSaleBatch(List<Integer> ids, boolean onSale) {
        ids.stream().distinct().sorted().forEach(id -> changeSale(id, onSale));
    }

    @Override
    public Page<MallGoodsEntity> queryRecyclePage(Map<String, Object> params) {
        params.put("sidx", "T.delete_time");
        params.put("asc", false);
        Page<MallGoodsEntity> page = new Query<MallGoodsEntity>(params).getPage();
        return page.setRecords(baseMapper.selectRecyclePage(page, params));
    }

    /** 分类锁与分类删除互斥, 旧商品保留原归属时仍可编辑. */
    private void checkCategory(MallGoodsEntity goods, boolean editing) {
        Integer id = goods.getCategoryId();
        if (id == null || baseMapper.lockGoodsCategory(id) != null) {
            return;
        }
        MallGoodsEntity previous = editing ? getById(goods.getId()) : null;
        if (previous == null || !id.equals(previous.getCategoryId())) {
            throw new BusinessException("商品分类已不存在，请重新选择分类");
        }
    }

    /** 创建商品前校验珍珠参数, 视频地址由已完成上传的媒体记录确定. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean add(MallGoodsEntity mallGoods) {
        pearlProductValidator.validate(mallGoods);
        checkCategory(mallGoods, false);
        return this.save(mallGoods);
    }

    /** 保存商品参数并支持主动清空直径区间, 不影响SKU汇总使用的局部更新. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean update(MallGoodsEntity mallGoods) {
        if (mallGoods == null || mallGoods.getId() == null || mallGoods.getId() <= 0) {
            throw new IllegalArgumentException("更新商品必须提供有效商品标识");
        }
        pearlProductValidator.validate(mallGoods);
        checkCategory(mallGoods, true);
        return this.update(
                mallGoods,
                new UpdateWrapper<MallGoodsEntity>()
                        .eq("id", mallGoods.getId())
                        .set(mallGoods.getPearlDiameterMin() == null, "pearl_diameter_min", null)
                        .set(mallGoods.getPearlDiameterMax() == null, "pearl_diameter_max", null));
    }

    /** 锁定商品后校验上架条件, 只写回销售状态. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void changeSale(Integer id, boolean onSale) {
        MallGoodsEntity goods =
                getOne(
                        new QueryWrapper<MallGoodsEntity>()
                                .eq("id", id)
                                .eq("is_delete", 0)
                                .last("FOR UPDATE"));
        if (goods == null) {
            throw new BusinessException("商品不存在或已进入回收站");
        }
        int target = onSale ? 1 : 0;
        if (Integer.valueOf(target).equals(goods.getIsOnSale())) {
            return;
        }
        if (onSale) {
            goods.setIsOnSale(target);
            pearlProductValidator.validate(goods);
            pearlProductValidator.requireUploadedPhoto(goods);
            if (goods.getPrimaryProductId() == null || goods.getPrimaryProductId() <= 0) {
                throw new BusinessException("上架前请补齐可购买的规格和价格");
            }
        }
        update(
                new UpdateWrapper<MallGoodsEntity>()
                        .eq("id", id)
                        .eq("is_delete", 0)
                        .set("is_on_sale", target));
    }

    @Override
    public boolean delete(Integer id) {
        return deleteBatch(new Integer[] {id});
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteBatch(Integer[] ids) {
        List<Integer> goodsIds = validateIds(ids);
        int affectedRows = baseMapper.moveToRecycleBin(goodsIds, new Date());
        if (affectedRows == 0) {
            throw new BusinessException("所选商品不存在或已在回收站中");
        }
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean restoreBatch(Integer[] ids) {
        List<Integer> goodsIds = validateIds(ids);
        int affectedRows = baseMapper.restoreFromRecycleBin(goodsIds);
        if (affectedRows == 0) {
            throw new BusinessException("所选商品不在回收站中或已经恢复");
        }
        return true;
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int permanentlyDeleteBatch(Integer[] ids) {
        return permanentlyDelete(validateIds(ids));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int purgeExpiredRecycleBin(Date expireTime) {
        if (expireTime == null) {
            throw new BusinessException("回收站过期时间不能为空");
        }
        List<Integer> expiredIds = baseMapper.selectExpiredRecycleIds(expireTime);
        if (expiredIds == null || expiredIds.isEmpty()) {
            return 0;
        }
        return permanentlyDelete(expiredIds);
    }

    @Override
    public List<MallGoodsEntity> queryCatalogProductList(Map<String, Object> params) {
        return baseMapper.queryCatalogProductList(params);
    }

    @Override
    public List<MallGoodsEntity> queryList(Map<String, Object> param) {
        return baseMapper.queryList(param);
    }

    @Override
    public long queryTotal(Map<String, Object> params) {
        return baseMapper.queryTotal(params);
    }

    /**
     * 校验并规范商品 ID。
     *
     * @param ids 商品 ID。
     * @return 非空商品 ID 列表。
     */
    private List<Integer> validateIds(Integer[] ids) {
        if (ids == null || ids.length == 0) {
            throw new BusinessException("请选择商品");
        }
        List<Integer> goodsIds = Arrays.asList(ids);
        if (goodsIds.contains(null)) {
            throw new BusinessException("商品 ID 不能为空");
        }
        return goodsIds;
    }

    /**
     * 永久删除商品和可重建关联数据，保留订单及定制历史快照。
     *
     * @param goodsIds 商品 ID。
     * @return 实际删除商品数量。
     */
    private int permanentlyDelete(List<Integer> goodsIds) {
        List<Integer> safeIds = goodsIds == null ? Collections.emptyList() : goodsIds;
        if (safeIds.isEmpty()) {
            return 0;
        }
        baseMapper.deleteRecycleRelations(safeIds);
        int deletedRows = baseMapper.permanentlyDeleteGoods(safeIds);
        if (deletedRows == 0) {
            throw new BusinessException("所选商品不在回收站中，无法永久删除");
        }
        return deletedRows;
    }
}
