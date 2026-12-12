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
package com.platform.modules.mall.dao;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.platform.modules.mall.entity.MallGoodsEntity;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Dao
 *
 * @author hehailong
 * @since 2026-02-24 13:15:28
 */
@Mapper
public interface MallGoodsDao extends BaseMapper<MallGoodsEntity> {

    /** 商品写入期间保留分类引用, 避免打开旧编辑页后保存到已删除的分类. */
    @Select("SELECT id FROM mall_category WHERE id=#{id} LOCK IN SHARE MODE")
    Integer lockGoodsCategory(@Param("id") int id);

    /**
     * 查询所有列表
     *
     * @param params 查询参数
     * @return List
     */
    List<MallGoodsEntity> queryAll(@Param("params") Map<String, Object> params);

    /**
     * 自定义分页查询
     *
     * @param page 分页参数
     * @param params 查询参数
     * @return List
     */
    List<MallGoodsEntity> selectMallGoodsPage(
            Page<MallGoodsEntity> page, @Param("params") Map<String, Object> params);

    /**
     * 查询回收站商品。
     *
     * @param page 分页参数。
     * @param params 查询参数。
     * @return 回收站商品列表。
     */
    List<MallGoodsEntity> selectRecyclePage(
            Page<MallGoodsEntity> page, @Param("params") Map<String, Object> params);

    /**
     * 将商品移入回收站并强制下架。
     *
     * @param ids 商品 ID。
     * @param deleteTime 删除时间。
     * @return 更新行数。
     */
    int moveToRecycleBin(@Param("ids") List<Integer> ids, @Param("deleteTime") Date deleteTime);

    /**
     * 从回收站恢复商品。
     *
     * @param ids 商品 ID。
     * @return 更新行数。
     */
    int restoreFromRecycleBin(@Param("ids") List<Integer> ids);

    /**
     * 查询超过保留期的商品 ID。
     *
     * @param expireTime 最晚删除时间。
     * @return 商品 ID 列表。
     */
    List<Integer> selectExpiredRecycleIds(@Param("expireTime") Date expireTime);

    /**
     * 删除商品可重建关联数据。
     *
     * @param ids 商品 ID。
     * @return 受影响行数。
     */
    int deleteRecycleRelations(@Param("ids") List<Integer> ids);

    /**
     * 物理删除回收站商品。
     *
     * @param ids 商品 ID。
     * @return 删除行数。
     */
    int permanentlyDeleteGoods(@Param("ids") List<Integer> ids);

    /** 按目录筛选条件查询商品列表. */
    List<MallGoodsEntity> queryCatalogProductList(Map<String, Object> params);

    /** 按给定条件查询当前领域记录列表. */
    List<MallGoodsEntity> queryList(Map<String, Object> param);

    /** 统计符合当前查询条件的记录数量. */
    int queryTotal(Map<String, Object> map);
}
