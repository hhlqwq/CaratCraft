package com.platform.modules.custom.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.platform.modules.custom.dao.ComponentStockDao;
import com.platform.modules.custom.dao.ProductionWorkOrderDao;
import com.platform.modules.custom.dao.WorkOrderLogDao;
import com.platform.modules.custom.entity.ProductionWorkOrderEntity;
import com.platform.modules.custom.entity.WorkOrderLogEntity;
import com.platform.modules.mall.entity.MallOrderEntity;
import com.platform.modules.mall.service.MallOrderService;
import com.platform.modules.sys.service.OrgActionScope;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** 工单只登记订单预扣以外的库存差额, 并拒绝无归属材料. */
class ProductionExecutionTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final MallOrderService orders = mock(MallOrderService.class);
    private final ProductionWorkOrderDao works = mock(ProductionWorkOrderDao.class);
    private final ComponentStockDao stock = mock(ComponentStockDao.class);
    private final WorkOrderLogDao history = mock(WorkOrderLogDao.class);
    private final ProductionExecution service =
            new ProductionExecution(jdbc, orders, works, stock, history);
    private final ProductionWorkOrderEntity work = new ProductionWorkOrderEntity();
    private final OrgActionScope shop = new OrgActionScope(false, List.of("01"));

    /** 模拟一份已由订单预扣十颗珍珠的工单. */
    @BeforeEach
    void setup() {
        work.setId(21L);
        work.setOrderId(15);
        work.setWorkOrderNo("CC-15");
        work.setStatus("PRODUCING");
        work.setCraftJson(
                """
                {"goodsId":30,"components":[{"optionId":51,"quantity":10,"componentType":"pearl",
                   "optionCode":"pearl-real","name":"珍珠","unit":"颗"}],
                   "sizing":{"targetLengthMm":450,"rules":{"toleranceMm":3}}}
                """);
        when(works.selectById(21L)).thenReturn(work);
        when(works.selectOne(any())).thenReturn(work);
        var order = new MallOrderEntity();
        order.setScopeOrgNo("01");
        order.setOrderStatus(201);
        order.setPayStatus(2);
        when(orders.lockById(15)).thenReturn(order);
        when(orders.getById(15)).thenReturn(order);
        when(jdbc.queryForList(anyString(), eq(String.class), eq("7"), eq("01")))
                .thenReturn(List.of("测试制作员"));
        when(jdbc.queryForList(anyString(), eq(21L)))
                .thenReturn(
                        List.of(
                                Map.of(
                                        "revision",
                                        2,
                                        "materials_json",
                                        """
                                        [{"optionId":51,"extra":2,"used":8,"loss":1,"returned":1}]
                                        """)));
        when(history.insert(any(WorkOrderLogEntity.class))).thenReturn(1);
    }

    /** 补料和退料按上次保存与本次累计值之差更新, 不重扣订单预留. */
    @Test
    void adjustmentOnlyMovesNewSupplementAndReturn() {
        when(stock.deductStock(30, "pearl", "pearl-real", 1)).thenReturn(1);
        when(stock.restoreStock(30, "pearl", "pearl-real", 2)).thenReturn(1);
        when(stock.logMovement(
                        eq(30), eq("pearl"), eq("pearl-real"), eq(-1), eq("制作员"), anyString()))
                .thenReturn(1);
        when(stock.logMovement(
                        eq(30), eq("pearl"), eq("pearl-real"), eq(2), eq("制作员"), anyString()))
                .thenReturn(1);
        service.save(21, form(2, new ProductionExecution.Usage(51, 3, 9, 1, 3)), shop, 7, "制作员");
        verify(stock).deductStock(30, "pearl", "pearl-real", 1);
        verify(stock).restoreStock(30, "pearl", "pearl-real", 2);
    }

    /** 跨工作室、过期版本、改换材料和重复用料均不得写库存. */
    @Test
    void staleVersionOrUnavailableMaterialDoesNotMoveStock() {
        var usage = new ProductionExecution.Usage(51, 2, 9, 1, 1);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        service.save(
                                21,
                                form(2, usage),
                                new OrgActionScope(false, List.of("02")),
                                7,
                                "制作员"));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.save(21, form(1, usage), shop, 7, "制作员"));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        service.save(
                                21,
                                form(2, new ProductionExecution.Usage(61, 2, 8, 1, 1)),
                                shop,
                                7,
                                "制作员"));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        service.save(
                                21,
                                form(2, new ProductionExecution.Usage(51, 2, 11, 1, 1)),
                                shop,
                                7,
                                "制作员"));
        verifyNoInteractions(stock);
    }

    /** 成品尺寸超出顾客确认的工艺容差时不能通过质量检查. */
    @Test
    void failsQualityWhenActualLengthOutsideOriginalTolerance() {
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        service.recordQuality(
                                work,
                                new ProductionExecution.Quality(
                                        true, new BigDecimal("455"), "成品测量")));
    }

    /** 制作表单只写指定工单和该行的版本. */
    private ProductionExecution.Form form(int revision, ProductionExecution.Usage usage) {
        return new ProductionExecution.Form(revision, "7", "记录实耗", List.of(usage));
    }
}
