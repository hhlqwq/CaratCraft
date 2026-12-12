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
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.platform.common.exception.BusinessException;
import com.platform.common.utils.Query;
import com.platform.modules.mall.dao.MallCategoryDao;
import com.platform.modules.mall.entity.MallCategoryEntity;
import com.platform.modules.mall.service.MallCategoryService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Service实现类
 *
 * @author hehailong
 * @since 2024-07-19 21:57:50
 */
@Service("mallCategoryService")
public class MallCategoryServiceImpl extends ServiceImpl<MallCategoryDao, MallCategoryEntity>
        implements MallCategoryService {

    @Override
    public List<MallCategoryEntity> queryAll(Map<String, Object> params) {
        return baseMapper.queryAll(params);
    }

    @Override
    public List<MallCategoryEntity> queryAllByWrapper(
            QueryWrapper<MallCategoryEntity> queryWrapper) {
        return this.list(queryWrapper);
    }

    @Override
    public Page<MallCategoryEntity> queryPage(Map<String, Object> params) {
        // 排序
        params.put("sidx", "T.id");
        params.put("asc", false);
        Page<MallCategoryEntity> page = new Query<MallCategoryEntity>(params).getPage();
        return page.setRecords(baseMapper.selectMallCategoryPage(page, params));
    }

    /** 确保保存分类时父级仍然存在, 防止与删除并发产生孤立分类. */
    private void checkParent(MallCategoryEntity category) {
        Integer parentId = category.getParentId();
        if (parentId != null && parentId != 0) {
            if (parentId.equals(category.getId()) || baseMapper.lockCategory(parentId) == null) {
                throw new BusinessException("请重新选择有效的上级分类");
            }
            if (category.getId() != null && baseMapper.findChild(category.getId()) != null) {
                throw new BusinessException("请先移走下级分类，再修改上级分类");
            }
        }
    }

    /** 创建分类前核对父级. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean add(MallCategoryEntity mallCategory) {
        checkParent(mallCategory);
        return this.save(mallCategory);
    }

    /** 分类被其他人删除时避免误报保存成功. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean update(MallCategoryEntity mallCategory) {
        checkParent(mallCategory);
        if (!this.updateById(mallCategory)) {
            throw new BusinessException("未能保存分类，请刷新后重试");
        }
        return true;
    }

    /** 单项与批量共用引用保护. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean delete(Integer id) {
        return deleteBatch(new Integer[] {id});
    }

    /** 只允许删除无下级且未被使用的分类, 不级联修改商品和历史记录. */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean deleteBatch(Integer[] ids) {
        if (ids == null || ids.length == 0 || Arrays.stream(ids).anyMatch(id -> id == null || id <= 0)) {
            throw new BusinessException("请选择要删除的分类");
        }
        List<Integer> selected = Arrays.stream(ids).distinct().sorted().toList();
        for (Integer id : selected) {
            if (baseMapper.lockCategory(id) == null) {
                throw new BusinessException("分类不存在，请刷新后重试");
            }
            if (baseMapper.findChild(id) != null) {
                throw new BusinessException("请先移走下级分类，或将该分类设为不显示");
            }
            if (baseMapper.findGoods(id) != null) {
                throw new BusinessException("仍有商品使用该分类，请先更换商品分类或检查回收站。也可将分类设为不显示");
            }
        }
        if (baseMapper.deleteByIds(selected) != selected.size()) {
            throw new BusinessException("分类已变更，请刷新后重试");
        }
        return true;
    }

    @Override
    public List<MallCategoryEntity> queryList(Map<String, Object> params) {
        return baseMapper.queryList(params);
    }
}
