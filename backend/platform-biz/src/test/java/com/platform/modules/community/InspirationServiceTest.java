package com.platform.modules.community;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;
import java.util.Map;

/** 灵感只记录本人真实点击, 保持商品归因和当前工作室一致. */
class InspirationServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final BusinessOrganization studio = mock(BusinessOrganization.class);
    private final InspirationService inspiration = new InspirationService(jdbc, studio);

    /** 伪造他人来源或同款商品与真实入口不一致时不产生转化. */
    @Test
    void sourceRequiresRecentActionFromSameCustomerForMatchingGoods() {
        when(studio.defaultOrganization()).thenReturn("01");
        when(jdbc.queryForList(contains("SELECT p.id,p.kind"), eq(7L), eq("01")))
                .thenReturn(List.of(Map.of("id", 7, "goodsId", 42)));
        when(jdbc.queryForObject(
                        contains("last_at>=DATE_SUB"),
                        eq(Boolean.class),
                        eq(7L),
                        eq(99L),
                        eq("BUY")))
                .thenReturn(true);
        assertEquals(7L, inspiration.trustedSource(7L, 99L, 42, false));
        assertNull(inspiration.trustedSource(7L, 98L, 42, false));
        assertNull(inspiration.trustedSource(7L, 99L, 43, false));
        assertNull(inspiration.trustedSource(7L, 99L, 42, true));
        assertNull(inspiration.trustedSource(8L, 99L, 42, false));
    }

    /** 推荐权限仅允许已经公开并且拥有本工作室归属的作品. */
    @Test
    void rejectsUnownedCuration() {
        when(jdbc.queryForList(contains("FOR UPDATE"), eq(String.class), eq(7L)))
                .thenReturn(List.of("02"));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        inspiration.feature(
                                7L,
                                new InspirationService.Feature(42, 5),
                                new OrgActionScope(false, List.of("01"))));
    }
}
