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
import com.platform.modules.mall.entity.MallCategoryEntity;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * Dao
 *
 * @author hehailong
 * @since 2024-07-19 21:57:50
 */
@Mapper
public interface MallCategoryDao extends BaseMapper<MallCategoryEntity> {

    /** 锁定待删除分类, 与新增下级分类和商品保存串行. */
    @Select("SELECT id FROM mall_category WHERE id=#{id} FOR UPDATE")
    Integer lockCategory(@Param("id") int id);

    /** 仅判断是否存在下级, 不依赖界面的查询条件. */
    @Select("SELECT id FROM mall_category WHERE parent_id=#{id} LIMIT 1 FOR UPDATE")
    Integer findChild(@Param("id") int id);

    /** 共享目录需要保护所有工作室的引用, 包括回收站, 不向前端返回商品信息. */
    @Select("SELECT id FROM mall_goods WHERE category_id=#{id} LIMIT 1 FOR UPDATE")
    Integer findGoods(@Param("id") int id);

    /**
     * 查询所有列表
     *
     * @param params 查询参数
     * @return List
     */
    List<MallCategoryEntity> queryAll(@Param("params") Map<String, Object> params);

    /**
     * 自定义分页查询
     *
     * @param page 分页参数
     * @param params 查询参数
     * @return List
     */
    List<MallCategoryEntity> selectMallCategoryPage(
            Page<MallCategoryEntity> page, @Param("params") Map<String, Object> params);

    /** 按给定条件查询当前领域记录列表. */
    List<MallCategoryEntity> queryList(Map<String, Object> param);
}
