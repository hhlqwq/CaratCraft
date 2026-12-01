package com.platform.modules.mall.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.platform.modules.sys.service.BusinessOrganization;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 配送新订单依据实际商品小计, 定制须知仅接受明确当前发布版本. */
class StorefrontSettingsTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final BusinessOrganization studio = mock(BusinessOrganization.class);
    private final StorefrontSettings settings = new StorefrontSettings(jdbc, studio);

    /** 配送门槛与小计边界一致, 无有效配置保持原零运费. */
    @SuppressWarnings("unchecked")
    @Test
    void freightHasStableThresholdAndDefault() {
        assertEquals(0, settings.goodsFreight(new BigDecimal("49")));
        when(studio.defaultOrganization()).thenReturn("01");
        when(jdbc.query(
                        contains("FROM CC_STOREFRONT_SETTING"),
                        any(RowMapper.class),
                        eq("01"),
                        eq("DELIVERY")))
                .thenReturn(
                        List.of(
                                new LinkedHashMap<>(
                                        Map.of(
                                                "fee",
                                                12,
                                                "freeAt",
                                                new BigDecimal("99.90"),
                                                "revision",
                                                1))));
        assertEquals(12, settings.goodsFreight(new BigDecimal("99.89")));
        assertEquals(0, settings.goodsFreight(new BigDecimal("99.90")));
        assertEquals(0, settings.goodsFreight(BigDecimal.ZERO));
    }

    /** 已过期或未确认的须知不能在订单里写入任何接受记录. */
    @Test
    void staleOrMissingCustomTermsDoNotFreezeTheOrder() {
        var legal = new LegalDocumentService(jdbc);
        when(jdbc.queryForMap(contains("CC_LEGAL_HEAD"), eq("CUSTOM_PURCHASE")))
                .thenReturn(Map.of("published_version", 2));
        assertThrows(IllegalArgumentException.class, () -> legal.freezeCustomPurchase(14, 5, 1));
        assertThrows(IllegalArgumentException.class, () -> legal.freezeCustomPurchase(14, 5, null));
        verify(jdbc, never()).update(contains("INSERT INTO CC_ORDER_LEGAL"), any(Object[].class));
        legal.freezeCustomPurchase(14, 5, 2);
        verify(jdbc)
                .update(
                        contains("INSERT INTO CC_ORDER_LEGAL"),
                        eq(14),
                        eq(5L),
                        eq("CUSTOM_PURCHASE"),
                        eq(2));
    }
}
