package com.platform.modules.mall.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.platform.modules.custom.dao.ComponentStockDao;
import com.platform.modules.custom.service.CustomDesignService;
import com.platform.modules.mall.entity.MallOrderEntity;
import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.util.List;

@SuppressWarnings("unchecked")
/** 维修改款款项只能来自顾客明确确认的独立费用, 权限与质量责任分开. */
class AfterCareServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final MallOrderService orders = mock(MallOrderService.class);
    private final LegalDocumentService agreements = mock(LegalDocumentService.class);
    private final com.platform.modules.mall.dao.MallOrderGoodsDao orderLines =
            mock(com.platform.modules.mall.dao.MallOrderGoodsDao.class);
    private final com.platform.modules.mall.dao.MallProductDao products =
            mock(com.platform.modules.mall.dao.MallProductDao.class);
    private final OrderRefundService refunds = mock(OrderRefundService.class);
    private final BusinessOrganization workspace = mock(BusinessOrganization.class);
    private final AfterCareService service =
            new AfterCareService(
                    jdbc,
                    orders,
                    workspace,
                    agreements,
                    mock(CustomDesignService.class),
                    orderLines,
                    products,
                    refunds,
                    new AfterCareMaterials(jdbc, mock(ComponentStockDao.class)));
    private final OrgActionScope shop = new OrgActionScope(false, List.of("01"));

    /** 当前顾客流程在单工作室配置下运行, 不伪造其他店铺的归属. */
    @org.junit.jupiter.api.BeforeEach
    void configureWorkspace() {
        when(workspace.defaultOrganization()).thenReturn("01");
    }

    /** 商家报价后仍不能建单, 只有顾客确认有金额的报价才生成独立账单. */
    @Test
    void acceptedAmountCreatesSeparateOrderWithoutUpdatingOriginal() throws Exception {
        record("QUOTED", false, "{\"total\":25.5,\"materials\":[]}", null);
        when(orders.save(any()))
                .thenAnswer(
                        invocation -> {
                            MallOrderEntity saved = invocation.getArgument(0);
                            saved.setId(75);
                            return true;
                        });
        service.decide(10, 7, new AfterCareService.Decision(3, true, false));
        var invoice = ArgumentCaptor.forClass(MallOrderEntity.class);
        verify(orders).save(invoice.capture());
        assertEquals("S", invoice.getValue().getOrderType());
        assertEquals(new BigDecimal("25.5"), invoice.getValue().getActualPrice());
        assertEquals(44, invoice.getValue().getParentId());
        assertEquals(75, invoice.getValue().getId());
        verify(orders, never()).lockById(44);
        verify(agreements).freezeForOrder(75, 7L);
    }

    /** 质量问题的必要材料、加工及运费不能由顾客承担. */
    @Test
    void rejectsCustomerChargesForQualityCase() throws Exception {
        record("INSPECTED", true, null, null);
        var form =
                new AfterCareService.Offer(
                        3,
                        List.of(),
                        BigDecimal.ZERO,
                        new BigDecimal("3.50"),
                        BigDecimal.ZERO,
                        "质量原因返修");
        assertThrows(IllegalArgumentException.class, () -> service.quote(10, form, shop));
        verifyNoInteractions(orders, agreements);
    }

    /** 外工作室、旧版本和未支付均不得启动维修制作. */
    @Test
    void rejectsOutOfScopeStaleOrUnpaidWork() throws Exception {
        record("WAIT_PAYMENT", false, "{\"total\":25.5}", 75);
        MallOrderEntity bill = new MallOrderEntity();
        bill.setId(75);
        bill.setPayStatus(1);
        when(orders.lockById(75)).thenReturn(bill);
        var action = new AfterCareService.Action(3, "START", "开始返修", null, null, null, null, null);
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        service.staffAction(
                                10, action, new OrgActionScope(false, List.of("09")), false, "工匠"));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        service.staffAction(
                                10,
                                new AfterCareService.Action(
                                        2, "START", "旧版本", null, null, null, null, null),
                                shop,
                                false,
                                "工匠"));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.staffAction(10, action, shop, false, "工匠"));
        verify(jdbc, never())
                .update(contains("UPDATE CC_AFTER_CARE SET status="), eq("WORKING"), eq(10L));
    }

    /** 未关联本人或服务费已确认时重复请求不会另建付费订单. */
    @Test
    void cannotDuplicatePaymentOrUseAnotherCustomer() throws Exception {
        record("WAIT_PAYMENT", false, "{\"total\":25.5}", 75);
        service.decide(10, 7, new AfterCareService.Decision(2, true, false));
        assertThrows(
                IllegalArgumentException.class,
                () -> service.decide(10, 8, new AfterCareService.Decision(2, true, false)));
        verifyNoInteractions(orders);
    }

    /** 旧客服处理接口不可发出换货和维修包裹, 错误动作不会打开退款通道. */
    @Test
    void customerServiceCannotDispatch() throws Exception {
        record("RETURN_READY", false, null, null);
        var command =
                new AfterCareService.Action(
                        3, "SHIP_OUT", "已寄出", false, "测试物流", "A0123", BigDecimal.ZERO, "SHOP");
        assertThrows(
                IllegalArgumentException.class,
                () -> service.staffAction(10, command, shop, false, "工匠"));
        verifyNoInteractions(refunds, products);
    }

    /** 同款退换货需要重查原单和实际订单商品, 已退款或用户伪造商品无法扣库存. */
    @Test
    void exchangeCannotReserveProductsFromAnotherOrder() throws Exception {
        record("INSPECTED", false, null, null);
        var original = new MallOrderEntity();
        original.setScopeOrgNo("01");
        original.setPayStatus(2);
        when(orders.lockById(44)).thenReturn(original);
        var line = new com.platform.modules.mall.entity.MallOrderGoodsEntity();
        line.setOrderId(91);
        when(orderLines.selectById(9)).thenReturn(line);
        jdbcKind = "EXCHANGE";
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        service.staffAction(
                                10,
                                new AfterCareService.Action(
                                        3,
                                        "RESERVE_EXCHANGE",
                                        "已检",
                                        false,
                                        null,
                                        null,
                                        null,
                                        null,
                                        9),
                                shop,
                                false,
                                "工匠"));
        verifyNoInteractions(products, refunds);
    }

    private String jdbcKind = "REPAIR";

    /** 模拟服务版本及订单关联, 不调用生产数据库. */
    private void record(String status, boolean quality, String offer, Integer bill)
            throws Exception {
        var row = mock(ResultSet.class);
        when(row.getLong("id")).thenReturn(10L);
        when(row.getString("scope_org_no")).thenReturn("01");
        when(row.getObject("customer_id", Long.class)).thenReturn(7L);
        when(row.getObject("original_order_id", Integer.class)).thenReturn(44);
        when(row.getObject("service_order_id", Integer.class)).thenReturn(bill);
        when(row.getString("kind")).thenAnswer(call -> jdbcKind);
        when(row.getString("status")).thenReturn(status);
        when(row.getInt("revision")).thenReturn(3);
        when(row.getObject("quality_problem", Boolean.class)).thenReturn(quality);
        when(row.getString("offer_json")).thenReturn(offer);
        when(jdbc.query(
                        contains("SELECT * FROM CC_AFTER_CARE WHERE id="),
                        any(RowMapper.class),
                        eq(10L)))
                .thenAnswer(
                        invocation ->
                                List.of(invocation.<RowMapper<?>>getArgument(1).mapRow(row, 0)));
    }
}
