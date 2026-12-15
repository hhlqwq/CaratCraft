package com.platform.modules.custom.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.platform.common.utils.JsonContract;
import com.platform.modules.custom.dao.CustomDesignSnapshotDao;
import com.platform.modules.custom.entity.CustomDesignSnapshotEntity;
import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.util.List;

/** 定制报价的金额、版本、工作室权限以及建单重新校验. */
class FormalCustomizationTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CustomDesignSnapshotDao snapshots = mock(CustomDesignSnapshotDao.class);
    private final CustomQuoteService estimates = mock(CustomQuoteService.class);
    private final BusinessOrganization organizations = mock(BusinessOrganization.class);
    private final FormalCustomization service =
            new FormalCustomization(
                    jdbc,
                    snapshots,
                    estimates,
                    organizations,
                    mock(com.platform.modules.community.InspirationService.class));
    private final OrgActionScope studio = new OrgActionScope(false, List.of("01"));

    /** 报价及已受理作品禁止覆盖, 退回后仅能编辑而不能移除关联记录. */
    @Test
    @SuppressWarnings("unchecked")
    void protectsSubmittedDesignAndAllowsRequestedRevision() {
        when(organizations.defaultOrganization()).thenReturn("01");
        when(jdbc.queryForList(contains("CC_DESIGN_SNAPSHOT"), eq(Long.class), eq(17L), eq(7L)))
                .thenReturn(List.of(17L));
        when(jdbc.query(contains("WHERE snapshot_id=?"), any(RowMapper.class), eq(17L), eq(7L)))
                .thenReturn(List.of(row("ACCEPTED", 3, 1)), List.of(row("CHANGES", 4, 1)));
        assertThrows(IllegalArgumentException.class, () -> service.requireDraftChange(17, 7, false));
        service.requireDraftChange(17, 7, false);
        assertThrows(IllegalArgumentException.class, () -> service.requireDraftChange(17, 7, true));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    /** 并发编辑后拒绝提交旧预览对应的草稿版本. */
    @Test
    void refusesSubmittingAnOlderDesignVersion() {
        when(jdbc.queryForList(contains("CC_DESIGN_SNAPSHOT"), eq(Long.class), eq(17L), eq(7L)))
                .thenReturn(List.of(17L));
        when(snapshots.selectById(17L)).thenReturn(snapshot(4L));
        assertThrows(IllegalArgumentException.class, () -> service.submit(17, 7, null, 3L, false));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    /** 商家报价只能写入本工作室, 越权或陈旧版本时保留原状态. */
    @Test
    void rejectsOutOfScopeAndStaleQuoteBeforeWrite() {
        selected("SUBMITTED", 2, 0);
        var outside = new OrgActionScope(false, List.of("09"));
        assertThrows(IllegalArgumentException.class, () -> service.publish(18, form(2), outside));
        assertThrows(IllegalArgumentException.class, () -> service.publish(18, form(1), studio));
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    /** 已提交购买需求时, 即使商家已有调价权限也不能覆盖被冻结的报价. */
    @Test
    void protectsSubmittedPurchaseIntent() {
        selected("ACCEPTED", 4, 1);
        when(jdbc.queryForList(contains("active_design_id"), eq(7L), eq(17L), eq("01")))
                .thenReturn(List.of(java.util.Map.of("id", 91L, "status", "CONTACTED")));
        var error = assertThrows(IllegalArgumentException.class, () -> service.publish(18, form(4), studio));
        assertEquals("请先查看已提交的购买需求，处理后再修改报价", error.getMessage());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
    }

    /** 总价来自实际用量、人工单价与所有费用, 并保存冻结的材料清单. */
    @Test
    void publishesAnImmutableBreakdownAtTheActualAmount() {
        selected("SUBMITTED", 2, 0);
        configureEstimate(
                """
                {"checkoutReady":true,"totalPrice":10000,"components":[
                  {"optionId":51,"quantity":3,"linePrice":80,"unitPrice":60}],
                  "sizing":{"ready":true,"estimatedLengthMm":460}}
                """);
        assertEquals(1, service.publish(18, form(2), studio));
        var stored = ArgumentCaptor.forClass(String.class);
        verify(jdbc)
                .update(
                        contains("INSERT INTO CC_CUSTOM_FORMAL_QUOTE"),
                        eq(18L),
                        eq(1),
                        eq(1),
                        stored.capture(),
                        eq(new BigDecimal("49.30")),
                        eq(48));
        var data = JsonContract.object(stored.getValue());
        assertEquals(new BigDecimal("31.5"), data.path("materialSubtotal").decimalValue());
        assertEquals(3, data.path("components").get(0).path("quantity").intValue());
        assertEquals(1, data.path("formalQuoteVersion").intValue());
        assertEquals(5, data.path("productionDays").intValue());
    }

    /** 购买必须有本人确认的报价, 过期及设计被另行保存时均不可使用. */
    @Test
    void refusesUnconfirmedExpiredAndEditedDesigns() {
        when(jdbc.query(
                        contains("FROM CC_CUSTOM_REQUEST WHERE snapshot_id"),
                        any(RowMapper.class),
                        eq(17L),
                        eq(7L)))
                .thenReturn(List.of(row("QUOTED", 2, 1)));
        assertThrows(IllegalArgumentException.class, () -> service.forCheckout(17, 7, false));
        when(jdbc.query(
                        contains("FROM CC_CUSTOM_REQUEST WHERE snapshot_id"),
                        any(RowMapper.class),
                        eq(17L),
                        eq(7L)))
                .thenReturn(List.of(row("ACCEPTED", 3, 1)));
        var snapshot = snapshot(4L);
        when(snapshots.selectById(17L)).thenReturn(snapshot);
        when(jdbc.queryForObject(
                        contains("SELECT snapshot_version"), eq(Long.class), eq(18L), eq(1)))
                .thenReturn(4L);
        when(jdbc.queryForList(
                        contains("expires_at>NOW()"), eq(String.class), eq(18L), eq(1), eq(1)))
                .thenReturn(List.of());
        assertThrows(IllegalArgumentException.class, () -> service.forCheckout(17, 7, false));
        snapshot.setVersion(5L);
        assertThrows(IllegalArgumentException.class, () -> service.forCheckout(17, 7, false));
    }

    /** 成交金额保持约定值, 实物工艺变化则拒绝建单. */
    @Test
    void rechecksGeometryWithoutRepricingAnAcceptedQuote() {
        when(organizations.defaultOrganization()).thenReturn("01");
        when(jdbc.query(
                        contains("FROM CC_CUSTOM_REQUEST WHERE snapshot_id"),
                        any(RowMapper.class),
                        eq(17L),
                        eq(7L)))
                .thenReturn(List.of(row("ACCEPTED", 3, 1)));
        when(jdbc.queryForList(contains("CC_DESIGN_SNAPSHOT"), eq(Long.class), eq(17L), eq(7L)))
                .thenReturn(List.of(17L));
        when(snapshots.selectById(17L)).thenReturn(snapshot(4L));
        when(jdbc.queryForObject(
                        contains("SELECT snapshot_version"), eq(Long.class), eq(18L), eq(1)))
                .thenReturn(4L);
        when(jdbc.queryForList(
                        contains("expires_at>NOW()"), eq(String.class), eq(18L), eq(1), eq(1)))
                .thenReturn(
                        List.of(
                                """
                                {"totalPrice":49.3,"components":[{"optionId":51,"quantity":3,"linePrice":31.5}],
                                  "sizing":{"ready":true,"estimatedLengthMm":460}}
                                """));
        configureEstimate(
                """
                {"checkoutReady":true,"totalPrice":8000,"components":[
                  {"optionId":51,"quantity":3,"linePrice":500}],
                  "sizing":{"ready":true,"estimatedLengthMm":460.0}}
                """);
        ObjectNode approved = service.forCheckout(17, 7, true);
        assertEquals(new BigDecimal("49.3"), approved.path("totalPrice").decimalValue());
        configureEstimate(
                """
                {"checkoutReady":true,"totalPrice":8000,"components":[
                  {"optionId":51,"quantity":4,"linePrice":500}],
                  "sizing":{"ready":true,"estimatedLengthMm":460}}
                """);
        assertThrows(IllegalArgumentException.class, () -> service.forCheckout(17, 7, true));
    }

    /** 装配纯业务行, 由独立 SQL 验证检查真实数据库结构. */
    private FormalCustomization.Request row(String status, int revision, int quoteVersion) {
        return new FormalCustomization.Request(
                18, 17, 7, 11, "01", status, revision, 1, quoteVersion, null);
    }

    /** 通用模拟申请查询, 范围校验仍在真实业务代码执行. */
    @SuppressWarnings("unchecked")
    private void selected(String status, int revision, int quoteVersion) {
        when(jdbc.query(contains("FROM CC_CUSTOM_REQUEST WHERE id"), any(RowMapper.class), eq(18L)))
                .thenReturn(List.of(row(status, revision, quoteVersion)));
    }

    /** 配置当前材料库返回的报价夹具, 不改变冻结记录. */
    @SuppressWarnings("unchecked")
    private void configureEstimate(String json) {
        when(jdbc.queryForObject(
                        contains("SELECT configuration_json"), eq(String.class), eq(18L), eq(1)))
                .thenReturn("{\"goodsId\":11}");
        when(estimates.quote(any())).thenReturn(JsonContract.read(json, java.util.Map.class));
    }

    /** 一个由本人保存的草稿, 设计版本可模拟并发变更. */
    private CustomDesignSnapshotEntity snapshot(long version) {
        var snapshot = new CustomDesignSnapshotEntity();
        snapshot.setUserId(7L);
        snapshot.setVersion(version);
        snapshot.setStatus("DRAFT");
        return snapshot;
    }

    /** 商家明确填写材料实价及每项约定费用. */
    private FormalCustomization.QuoteForm form(int revision) {
        return new FormalCustomization.QuoteForm(
                revision,
                List.of(new FormalCustomization.Item(51, new BigDecimal("10.50"))),
                new BigDecimal("10"),
                new BigDecimal("5"),
                new BigDecimal("2.20"),
                new BigDecimal("5"),
                48,
                5,
                "按确认的尺寸制作");
    }
}
