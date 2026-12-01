package com.platform.modules.mall.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.util.List;
import java.util.Map;

/** 用独立 MySQL 验证真实登记口径, 合成数据在用例结束后回滚. */
@EnabledIfEnvironmentVariable(named = "CARATCRAFT_DATABASE_TEST", matches = "true")
class MerchantRegistrationDatabaseTest {
    private static final String SHOP = "test-reg-A";
    private static final String OTHER = "test-reg-B";
    private static final Timestamp ORIGINAL = Timestamp.valueOf("2020-02-03 04:05:06");
    private static final OrgActionScope FIRST = new OrgActionScope(false, List.of(SHOP));
    private static final OrgActionScope SECOND = new OrgActionScope(false, List.of(OTHER));

    /** 旧客、自助重登、无归属、无注册日期和跨工作室记录按事实分别统计. */
    @Test
    void countsVerifiedAndHistoricalCustomersWithoutReassigningThem() {
        var source = database();
        var jdbc = new JdbcTemplate(source);
        var organizations = mock(BusinessOrganization.class);
        when(organizations.defaultOrganization()).thenReturn(SHOP);
        var customers = new MerchantCustomers(jdbc, organizations);
        var insights = new MerchantInsights(jdbc);
        new TransactionTemplate(new DataSourceTransactionManager(source))
                .executeWithoutResult(
                        status -> {
                            status.setRollbackOnly();
                            long legacy = user(jdbc, "legacy", ORIGINAL);
                            long undated = user(jdbc, "undated", null);
                            long elsewhere = user(jdbc, "elsewhere", ORIGINAL);
                            long unknown = user(jdbc, "unknown", ORIGINAL);
                            long fresh =
                                    user(
                                            jdbc,
                                            "fresh",
                                            jdbc.queryForObject("SELECT NOW()", Timestamp.class));
                            long publicOnly = user(jdbc, null, ORIGINAL);
                            order(jdbc, "old-1", legacy, SHOP);
                            order(jdbc, "old-2", legacy, SHOP);
                            order(jdbc, "old-3", legacy, OTHER);
                            order(jdbc, "old-other", elsewhere, OTHER);
                            order(jdbc, "open-id-only", publicOnly, SHOP);
                            jdbc.update(
                                    "INSERT INTO"
                                        + " CC_CUSTOMER_PROFILE(scope_org_no,user_id,registered_at)"
                                        + " VALUES (?,?,NOW())",
                                    SHOP,
                                    undated);
                            assertEquals(ORIGINAL, customerDate(customers, legacy));
                            assertNull(customerDate(customers, undated));
                            assertCounts(insights.read(7, FIRST), 2, 2, 0, 0);

                            customers.visit(legacy, false);
                            customers.visit(legacy, false);
                            customers.visit(elsewhere, false);
                            customers.visit(unknown, false);
                            customers.visit(fresh, true);
                            customers.visit(fresh, false);

                            assertCounts(insights.read(7, FIRST), 3, 2, 1, 4);
                            assertCounts(insights.read(7, SECOND), 2, 2, 0, 0);
                            assertCounts(
                                    insights.read(
                                            7, new OrgActionScope(false, List.of(SHOP, OTHER))),
                                    4,
                                    3,
                                    1,
                                    4);
                            assertEquals(
                                    3L,
                                    ((Number) customers.list(1, 10, null, null, FIRST).get("total"))
                                            .longValue());
                            assertEquals(
                                    ORIGINAL,
                                    jdbc.queryForObject(
                                            "SELECT registered_at FROM CC_CUSTOMER_PROFILE WHERE"
                                                + " scope_org_no=? AND user_id=?",
                                            Timestamp.class,
                                            SHOP,
                                            legacy));
                            assertEquals(
                                    0L,
                                    jdbc.queryForObject(
                                            "SELECT COUNT(*) FROM CC_CUSTOMER_PROFILE WHERE"
                                                + " scope_org_no=? AND user_id IN (?,?)",
                                            Long.class,
                                            SHOP,
                                            elsewhere,
                                            unknown));
                            assertThrows(
                                    IllegalArgumentException.class,
                                    () -> customerDate(customers, elsewhere));
                            assertEquals(
                                    1, ((List<?>) insights.read(7, FIRST).get("growth")).size());
                        });
    }

    /** 测试只连接显式创建的随机测试库. */
    static DriverManagerDataSource database() {
        String url = System.getenv("CARATCRAFT_DATABASE_TEST_URL");
        if (url == null
                || !url.matches(
                        "jdbc:mariadb://127\\.0\\.0\\.1:[0-9]+/caratcraft_init_audit_[0-9]{8}_[a-f0-9]{6}")) {
            throw new IllegalStateException("只允许连接随机独立测试库");
        }
        return new DriverManagerDataSource(
                url, "root", System.getenv("CARATCRAFT_DATABASE_TEST_PASSWORD"));
    }

    /** 查阅不包含任何其他经营权限的客户档案. */
    private Object customerDate(MerchantCustomers customers, long id) {
        var none = new OrgActionScope(false, List.of());
        return customers.detail(id, SHOP, FIRST, none, none, none, none).get("registeredAt");
    }

    /** 写入可区分的原始微信注册凭据. */
    private long user(JdbcTemplate jdbc, String openid, Timestamp registeredAt) {
        String contact = "caratcraft-registration-" + (openid == null ? "public" : openid);
        jdbc.update(
                "INSERT INTO WX_USER(MA_OPENID,OPENID,REGISTER_TIME) VALUES (?,?,?)",
                openid,
                contact,
                registeredAt);
        return jdbc.queryForObject("SELECT ID FROM WX_USER WHERE OPENID=?", Long.class, contact);
    }

    /** 合成明确归属的订单关系. */
    private void order(JdbcTemplate jdbc, String number, long user, String shop) {
        jdbc.update(
                "INSERT INTO mall_order(order_sn,user_id,scope_org_no) VALUES (?,?,?)",
                number,
                user,
                shop);
    }

    /** 验证汇总按用户去重且注册与活跃分开统计. */
    private void assertCounts(
            Map<String, Object> summary, int total, int legacy, int created, int active) {
        var customers = (Map<?, ?>) summary.get("customers");
        assertEquals(total, ((Number) customers.get("registered")).intValue());
        assertEquals(legacy, ((Number) customers.get("historicalRegistrations")).intValue());
        assertEquals(created, ((Number) customers.get("newRegistrations")).intValue());
        assertEquals(active, ((Number) summary.get("active")).intValue());
    }
}
