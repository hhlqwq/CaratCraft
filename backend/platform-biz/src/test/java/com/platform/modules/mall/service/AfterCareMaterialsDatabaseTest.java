package com.platform.modules.mall.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.platform.modules.custom.dao.ComponentStockDao;
import com.platform.modules.custom.service.CustomDesignService;
import com.platform.modules.mall.dao.MallOrderGoodsDao;
import com.platform.modules.mall.dao.MallProductDao;
import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;
import com.platform.support.TransactionTestSupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;

import java.math.BigDecimal;
import java.util.List;

/** 在独立测试库核对真实材料、扣减流水、版本重试与数据库事务回滚. */
@EnabledIfEnvironmentVariable(named = "CARATCRAFT_DATABASE_TEST", matches = "true")
class AfterCareMaterialsDatabaseTest {
    private static final String SHOP = "test-careA";
    private static final String OTHER = "test-careB";
    private static final OrgActionScope SCOPE = new OrgActionScope(false, List.of(SHOP, OTHER));
    private JdbcTemplate jdbc;
    private DataSourceTransactionManager transactions;
    private AfterCareService care;

    /** 生产库存DAO使用测试数据库, 支付接口使用不出款的替身. */
    @BeforeEach
    void setUp() throws Exception {
        var source = MerchantRegistrationDatabaseTest.database();
        jdbc = new JdbcTemplate(source);
        transactions = new DataSourceTransactionManager(source);
        var factory = new MybatisSqlSessionFactoryBean();
        var configuration = new MybatisConfiguration();
        configuration.addMapper(ComponentStockDao.class);
        factory.setConfiguration(configuration);
        factory.setDataSource(source);
        var global = new GlobalConfig();
        global.setDbConfig(new GlobalConfig.DbConfig());
        global.setIdentifierGenerator(new DefaultIdentifierGenerator(2L, 1L));
        factory.setGlobalConfig(global);
        factory.afterPropertiesSet();
        var stocks = new SqlSessionTemplate(factory.getObject()).getMapper(ComponentStockDao.class);
        var materials =
                transactional(new AfterCareMaterials(jdbc, stocks), AfterCareMaterials.class);
        var workspace = mock(BusinessOrganization.class);
        org.mockito.Mockito.when(workspace.defaultOrganization()).thenReturn(SHOP);
        care =
                transactional(
                        new AfterCareService(
                                jdbc,
                                mock(MallOrderService.class),
                                workspace,
                                mock(LegalDocumentService.class),
                                mock(CustomDesignService.class),
                                mock(MallOrderGoodsDao.class),
                                mock(MallProductDao.class),
                                mock(OrderRefundService.class),
                                materials),
                        AfterCareService.class);
    }

    /** 独立材料无需先挂到模板, 只对本店实际用料扣减一次. */
    @Test
    void independentMaterialIsSharedAndNeverReturnsCustomerPartsToStock() {
        long order = caseFor("independent-material", "INSPECTED");
        for (String shop : List.of(SHOP, OTHER)) {
            jdbc.update(
                    """
                    INSERT INTO CC_MATERIAL(scope_org_no,material_no,component_type,name,physical_json,stock,enabled)
                    VALUES (?,'care-reference','accessory','独立维修配饰',JSON_OBJECT('stockUnit','件'),8,1)
                    """,
                    shop);
        }
        long id =
                jdbc.queryForObject(
                        "SELECT id FROM CC_MATERIAL WHERE scope_org_no=? AND"
                            + " material_no='care-reference'",
                        Long.class,
                        SHOP);
        long foreign =
                jdbc.queryForObject(
                        "SELECT id FROM CC_MATERIAL WHERE scope_org_no=? AND"
                            + " material_no='care-reference'",
                        Long.class,
                        OTHER);
        assertEquals(
                List.of(id),
                care.materialChoices(order, "独立维修配饰", SCOPE).stream()
                        .map(AfterCareMaterials.Choice::materialId)
                        .toList());
        var wrong =
                new AfterCareMaterials.Selection(
                        0, AfterCareMaterials.Usage.REPLACE, 2, BigDecimal.ZERO, foreign);
        assertThrows(
                IllegalArgumentException.class, () -> care.quote(order, offer(1, wrong), SCOPE));
        var right =
                new AfterCareMaterials.Selection(
                        0, AfterCareMaterials.Usage.REPLACE, 2, BigDecimal.ZERO, id);
        care.quote(order, offer(1, right), SCOPE);
        care.decide(order, 7L, new AfterCareService.Decision(2, true, true));
        act(order, 3, "START", false);
        assertThrows(IllegalArgumentException.class, () -> act(order, 3, "START", false));
        assertEquals(
                6,
                jdbc.queryForObject("SELECT stock FROM CC_MATERIAL WHERE id=?", Integer.class, id));
        assertEquals(
                8,
                jdbc.queryForObject(
                        "SELECT stock FROM CC_MATERIAL WHERE id=?", Integer.class, foreign));
        assertEquals(1, movements(order));
        assertEquals(
                -2,
                jdbc.queryForObject(
                        "SELECT quantity_delta FROM CC_STOCK_LOG WHERE material_id=? AND reason=?",
                        Integer.class,
                        id,
                        reason(order)));
    }

    /** 归属、实际数量与单位核对后只在开工扣减, 重试及返工保持原余额. */
    @Test
    void startIssuesOnlySelectedStockOnce() {
        long order = caseFor("scope-and-replay", "AWAIT_RETURN");
        long pearl = stock("test-pearl", SHOP, 9, "颗");
        long wire = stock("test-wire", SHOP, 450, "mm");
        long foreign = stock("outside", OTHER, 12, "颗");
        care.staffAction(
                order,
                new AfterCareService.Action(
                        1,
                        "RECEIVE",
                        "顾客旧首饰已寄回",
                        false,
                        "测试快递",
                        "ONLY-TEST",
                        BigDecimal.ZERO,
                        "SHOP"),
                SCOPE,
                false,
                "test-maker");
        assertEquals(9, balance(pearl));
        assertEquals(0, movements(order));
        assertEquals(
                List.of(pearl),
                care.materialChoices(order, "test-pearl", SCOPE).stream()
                        .map(AfterCareMaterials.Choice::optionId)
                        .toList());
        assertEquals(List.of(), care.materialChoices(order, "outside", SCOPE));
        assertThrows(
                IllegalArgumentException.class,
                () -> care.quote(order, offer(2, line(foreign, 1)), SCOPE));
        assertThrows(
                IllegalArgumentException.class,
                () -> care.quote(order, offer(2, line(pearl, 10)), SCOPE));
        care.quote(order, offer(2, line(pearl, 2), line(wire, 100)), SCOPE);
        care.decide(order, 7L, new AfterCareService.Decision(3, true, true));
        assertEquals(9, balance(pearl));
        assertEquals(450, balance(wire));
        assertEquals(0, movements(order));
        act(order, 4, "START", false);
        assertThrows(IllegalArgumentException.class, () -> act(order, 4, "START", false));
        act(order, 5, "SUBMIT_QUALITY", false);
        act(order, 6, "REWORK", true);
        assertEquals(7, balance(pearl));
        assertEquals(350, balance(wire));
        assertEquals(12, balance(foreign));
        assertEquals(2, movements(order));
        assertEquals(
                List.of(-100, -2),
                jdbc.queryForList(
                        "SELECT quantity_delta FROM CC_STOCK_LOG WHERE reason=? AND"
                                + " operator_name='test-maker' ORDER BY quantity_delta",
                        Integer.class,
                        reason(order)));
    }

    /** 后一项已缺货时回滚前一项库存与流水, 补货重试后一次性成功. */
    @Test
    void unavailableSecondMaterialRollsBackTheWholeStart() {
        long order = caseFor("rollback", "INSPECTED");
        long first = stock("rollback-first", SHOP, 4, "件");
        long second = stock("rollback-second", SHOP, 3, "件");
        care.quote(order, offer(1, line(first, 2), line(second, 2)), SCOPE);
        care.decide(order, 7L, new AfterCareService.Decision(2, true, false));
        setStock(second, 1);
        assertThrows(IllegalArgumentException.class, () -> act(order, 3, "START", false));
        assertEquals(4, balance(first));
        assertEquals(1, balance(second));
        assertEquals(0, movements(order));
        assertEquals(
                "READY",
                jdbc.queryForObject(
                        "SELECT status FROM CC_AFTER_CARE WHERE id=?", String.class, order));
        setStock(second, 3);
        act(order, 3, "START", false);
        assertEquals(2, balance(first));
        assertEquals(1, balance(second));
        assertEquals(2, movements(order));
    }

    /** 历史文字明细不能通过顾客确认隐式变成库存有效凭据. */
    @Test
    void descriptionOnlyQuoteCannotTriggerStockOrOrder() {
        long order = caseFor("old-text-offer", "QUOTED");
        jdbc.update(
                "UPDATE CC_AFTER_CARE SET offer_json=? WHERE id=?",
                "{\"materials\":[{\"description\":\"旧配件\",\"quantity\":1,\"unitPrice\":0}],\"total\":0}",
                order);
        assertThrows(
                IllegalArgumentException.class,
                () -> care.decide(order, 7L, new AfterCareService.Decision(1, true, false)));
        assertEquals(0, movements(order));
        assertEquals(
                1,
                jdbc.queryForObject(
                        "SELECT revision FROM CC_AFTER_CARE WHERE id=?", Integer.class, order));
    }

    /** 构造真实服务代理, 观察生产注解的事务传播. */
    private <T> T transactional(T value, Class<T> type) {
        var proxy = new ProxyFactory(value);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice(TransactionTestSupport.interceptor(transactions));
        return type.cast(proxy.getProxy());
    }

    /** 测试工单只使用专用数据库和固定合成身份. */
    private long caseFor(String subject, String state) {
        jdbc.update(
                "INSERT INTO"
                    + " CC_AFTER_CARE(scope_org_no,customer_id,kind,status,subject,problem,quality_problem)"
                    + " VALUES (?,7,'RESTYLE',?,?,'试验用料',0)",
                SHOP,
                state,
                subject);
        return jdbc.queryForObject(
                "SELECT id FROM CC_AFTER_CARE WHERE subject=? AND scope_org_no=?",
                Long.class,
                subject,
                SHOP);
    }

    /** 各测试材料建在独立商品下, 库存键和实际单位与生产字段一致. */
    private long stock(String code, String shop, int quantity, String unit) {
        jdbc.update("INSERT INTO mall_goods(name,scope_org_no) VALUES (?,?)", code, shop);
        int goods =
                jdbc.queryForObject("SELECT id FROM mall_goods WHERE name=?", Integer.class, code);
        jdbc.update(
                "INSERT INTO"
                    + " CC_COMPONENT_OPTION(goods_id,component_type,option_code,name,material_params)"
                    + " VALUES (?,'accessory',?,?,JSON_OBJECT('stockUnit',?))",
                goods,
                code,
                code,
                unit);
        jdbc.update(
                "INSERT INTO CC_COMPONENT_STOCK(goods_id,component_type,option_code,stock) VALUES"
                        + " (?,'accessory',?,?)",
                goods,
                code,
                quantity);
        return jdbc.queryForObject(
                "SELECT id FROM CC_COMPONENT_OPTION WHERE goods_id=?", Long.class, goods);
    }

    /** 设置报价的实际材料, 免费方案仍会正常领料. */
    private AfterCareService.Offer offer(int revision, AfterCareMaterials.Selection... items) {
        return new AfterCareService.Offer(
                revision,
                List.of(items),
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                "顾客已确认的方案");
    }

    /** 构造按既有库存单位领用的替换明细. */
    private AfterCareMaterials.Selection line(long option, int quantity) {
        return new AfterCareMaterials.Selection(
                option, AfterCareMaterials.Usage.REPLACE, quantity, BigDecimal.ZERO);
    }

    /** 以真实员工参数调用处理入口. */
    private void act(long id, int version, String step, boolean inspection) {
        care.staffAction(
                id,
                new AfterCareService.Action(version, step, "处理说明", null, null, null, null, null),
                SCOPE,
                inspection,
                "test-maker");
    }

    /** 用真实库存余额判断出库副作用. */
    private int balance(long option) {
        return jdbc.queryForObject(
                "SELECT s.stock FROM CC_COMPONENT_STOCK s JOIN CC_COMPONENT_OPTION o ON"
                        + " o.goods_id=s.goods_id AND o.component_type=s.component_type AND"
                        + " o.option_code=s.option_code WHERE o.id=?",
                Integer.class,
                option);
    }

    /** 模拟报价确认后另一业务消耗该材料的库存变化. */
    private void setStock(long option, int quantity) {
        jdbc.update(
                "UPDATE CC_COMPONENT_STOCK s JOIN CC_COMPONENT_OPTION o ON o.goods_id=s.goods_id"
                    + " AND o.component_type=s.component_type AND o.option_code=s.option_code SET"
                    + " s.stock=? WHERE o.id=?",
                quantity,
                option);
    }

    /** 查询关联同一个售后单的真实领料流水. */
    private int movements(long careId) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM CC_STOCK_LOG WHERE reason=?", Integer.class, reason(careId));
    }

    /** 按售后单编号精确匹配库存流水. */
    private String reason(long careId) {
        return "售后单 #" + careId + " 开工领料";
    }
}
