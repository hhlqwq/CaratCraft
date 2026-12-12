package com.platform.modules.mall.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.platform.common.exception.BusinessException;
import com.platform.modules.mall.dao.MallCategoryDao;
import com.platform.modules.mall.service.impl.MallCategoryServiceImpl;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

/** 隔离验证分类引用保护, 不连接业务库. */
class MallCategoryProtectionTest {
    private final MallCategoryDao dao = mock(MallCategoryDao.class);
    private final MallCategoryServiceImpl service = new MallCategoryServiceImpl();

    /** 只给服务注入模拟映射器. */
    MallCategoryProtectionTest() {
        ReflectionTestUtils.setField(service, "baseMapper", dao);
        when(dao.lockCategory(1)).thenReturn(1);
        // 按单行查询未命中的返回值设置, Mockito 对 Integer 的缺省值是 0.
        when(dao.findChild(1)).thenReturn(null);
        when(dao.findGoods(1)).thenReturn(null);
    }

    /** 查询条件隐藏了子分类时, 后端仍须阻止删除. */
    @Test
    void protectsHiddenChildren() {
        when(dao.findChild(1)).thenReturn(2);
        assertThrows(BusinessException.class, () -> service.delete(1));
    }

    /** 商品或回收站仍有引用时禁止删除. */
    @Test
    void protectsGoods() {
        when(dao.findGoods(1)).thenReturn(9);
        assertThrows(BusinessException.class, () -> service.deleteBatch(new Integer[] {1}));
    }

    /** 无引用时可删除, 再次请求不能误报成功. */
    @Test
    void deletesUnusedCategoryOnlyOnce() {
        when(dao.deleteByIds(List.of(1))).thenReturn(1, 0);
        assertTrue(service.deleteBatch(new Integer[] {1, 1}));
        assertThrows(BusinessException.class, () -> service.delete(1));
    }
}
