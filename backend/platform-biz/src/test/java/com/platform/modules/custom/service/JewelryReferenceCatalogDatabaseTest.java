package com.platform.modules.custom.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.config.GlobalConfig;
import com.baomidou.mybatisplus.core.incrementer.DefaultIdentifierGenerator;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.platform.common.utils.JsonContract;
import com.platform.modules.custom.dao.ComponentStockDao;
import com.platform.modules.custom.dao.CustomComponentOptionDao;
import com.platform.modules.custom.dao.CustomProductDao;
import com.platform.modules.custom.dto.CustomQuoteRequest;
import com.platform.modules.custom.service.impl.CustomQuoteServiceImpl;
import com.platform.modules.mall.dao.MallGoodsDao;
import com.platform.modules.mall.service.LegalDocumentService;
import com.platform.modules.mall.service.MallGoodsService;
import com.platform.modules.mall.service.ShopCatalogAccess;
import com.platform.modules.mall.service.StorefrontSettings;
import com.platform.modules.sys.service.BusinessOrganization;
import com.platform.modules.sys.service.OrgActionScope;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

/** 在随机独立 MySQL 库验证参考目录升级、手工资料保留和共享库存. */
@EnabledIfEnvironmentVariable(named = "CARATCRAFT_DATABASE_TEST", matches = "true")
class JewelryReferenceCatalogDatabaseTest {
    /** 使用真实目录和模板关联核对生产机制, 所有记录在用例结束后回滚. */
    @Test
    void installsOnceAndSharesInventoryWithoutLegacyWrites() throws Exception {
        String url = System.getenv("CARATCRAFT_DATABASE_TEST_URL");
        if (url == null
                || !url.matches(
                        "jdbc:mariadb://127\\.0\\.0\\.1:[0-9]+/caratcraft_init_audit_[0-9]{8}_[a-f0-9]{6}")) {
            throw new IllegalStateException("只允许随机隔离数据库");
        }
        var source =
                new DriverManagerDataSource(
                        url, "root", System.getenv("CARATCRAFT_DATABASE_TEST_PASSWORD"));
        var jdbc = new JdbcTemplate(source);
        var transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        var factory = new MybatisSqlSessionFactoryBean();
        var configuration = new MybatisConfiguration();
        configuration.addMapper(ComponentStockDao.class);
        configuration.addMapper(CustomComponentOptionDao.class);
        configuration.addMapper(CustomProductDao.class);
        configuration.addMapper(MallGoodsDao.class);
        factory.setConfiguration(configuration);
        factory.setDataSource(source);
        var global = new GlobalConfig();
        global.setDbConfig(new GlobalConfig.DbConfig());
        global.setIdentifierGenerator(new DefaultIdentifierGenerator(2L, 1L));
        factory.setGlobalConfig(global);
        factory.afterPropertiesSet();
        var session = new SqlSessionTemplate(factory.getObject());
        var stocks = session.getMapper(ComponentStockDao.class);
        transactions.executeWithoutResult(
                status -> {
                    status.setRollbackOnly();
                    String local = "FIX-014-A";
                    String production = "FIX-014-B";
                    jdbc.update(
                            "INSERT INTO SYS_ORG(ORG_NO,ORG_NAME,STATUS,CREATE_TIME) VALUES"
                                    + " (?,'参考本机',1,NOW()),(?,'正式验收',1,NOW())",
                            local,
                            production);
                    assertTrue(install(jdbc, local, "local"));
                    assertTrue(install(jdbc, production, "production"));
                    verifyQuotes(jdbc, session, transactions, local);
                    var publicShop = new ShopCatalogAccess(new BusinessOrganization(jdbc, local));
                    var goodsDao = session.getMapper(MallGoodsDao.class);
                    assertTrue(goodsDao.selectList(publicShop.listing()).isEmpty());
                    org.springframework.test.util.ReflectionTestUtils.setField(publicShop, "environment", "local");
                    assertEquals(10, goodsDao.selectList(publicShop.listing()).size());
                    assertTrue(
                            goodsDao.selectList(publicShop.listing()).stream()
                                    .allMatch(goodsRow -> local.equals(goodsRow.getScopeOrgNo())));
                    var storefront =
                            new StorefrontSettings(jdbc, new BusinessOrganization(jdbc, local));
                    org.springframework.test.util.ReflectionTestUtils.setField(storefront, "environment", "local");
                    var landing = storefront.current();
                    assertEquals(3, ((List<?>) landing.get("recommendations")).size());
                    assertEquals(3, ((List<?>) landing.get("templateRecommendations")).size());
                    assertEquals(
                            7,
                            count(
                                    jdbc,
                                    """
                                    SELECT COUNT(*) FROM mall_goods g JOIN CC_CUSTOM_PRODUCT p ON p.goods_id=g.id
                                    WHERE g.scope_org_no=? AND g.jewelry_type='NECKLACE'
                                      AND p.enabled=1 AND g.is_on_sale=1 AND g.is_delete=0 AND g.primary_product_id>0
                                    """,
                                    local));
                    var form =
                            new StorefrontSettings.Landing(
                                    0, "尚未发布的店铺", "", "", null, "", List.of(), List.of(),
                                    List.of());
                    assertEquals(1, storefront.saveLandingDraft(form).get("revision"));
                    assertEquals("尚未发布的店铺", storefront.landingDraft().get("name"));
                    assertEquals(landing, storefront.current());
                    assertThrows(
                            IllegalArgumentException.class,
                            () -> storefront.saveLandingDraft(form));
                    assertEquals(
                            0,
                            new StorefrontSettings(jdbc, new BusinessOrganization(jdbc, production))
                                    .landingDraft()
                                    .get("revision"));
                    storefront.delivery(
                            new StorefrontSettings.Delivery(
                                    0, 8, null, 2, "按预计周期发货", "发货地址", "退件地址"));
                    storefront.delivery(
                            new StorefrontSettings.Delivery(1, 0, null, 0, "旧端更新运费", null, null));
                    assertEquals("发货地址", storefront.deliveryDetails().get("shipFrom"));
                    assertEquals("退件地址", storefront.deliveryDetails().get("returnAddress"));
                    var publicDelivery = (Map<?, ?>) storefront.current().get("delivery");
                    assertFalse(publicDelivery.containsKey("shipFrom"));
                    assertFalse(publicDelivery.containsKey("returnAddress"));
                    var legal = new LegalDocumentService(jdbc);
                    var published = legal.published();
                    legal.prepareBrandDrafts();
                    legal.prepareBrandDrafts();
                    assertEquals(published, legal.published());
                    assertEquals(
                            2,
                            count(
                                    jdbc,
                                    """
                                    SELECT COUNT(*) FROM CC_LEGAL_DOCUMENT WHERE version=2 AND status='DRAFT'
                                    AND operator_id=? AND title LIKE '珍会玩%' AND content LIKE '版本：2%'
                                    """,
                                    "system-brand-draft"));
                    assertEquals(
                            130,
                            count(
                                    jdbc,
                                    "SELECT COUNT(*) FROM CC_MATERIAL WHERE scope_org_no=?",
                                    local));
                    assertEquals(
                            18,
                            count(
                                    jdbc,
                                    "SELECT COUNT(*) FROM CC_MATERIAL WHERE scope_org_no=? AND"
                                            + " enabled=1",
                                    local));
                    assertEquals(
                            17,
                            count(
                                    jdbc,
                                    "SELECT COUNT(*) FROM mall_goods WHERE scope_org_no=? AND"
                                            + " reference_sample=1 AND is_on_sale=1",
                                    local));
                    assertEquals(
                            7,
                            count(
                                    jdbc,
                                    "SELECT COUNT(*) FROM CC_CUSTOM_PRODUCT p JOIN mall_goods g ON"
                                            + " g.id=p.goods_id WHERE g.scope_org_no=? AND"
                                            + " p.preset_json IS NOT NULL",
                                    local));
                    assertEquals(
                            10,
                            count(
                                    jdbc,
                                    """
                                    SELECT COUNT(*) FROM mall_product p
                                    JOIN mall_goods g ON g.id=p.goods_id
                                    JOIN mall_goods_specification s ON s.goods_id=g.id
                                    WHERE g.scope_org_no=? AND g.goods_sn LIKE 'REF014-G%'
                                      AND p.goods_specification_ids=CONCAT(s.specification_id,':',s.value)
                                    """,
                                    local));
                    assertEquals(
                            2,
                            count(
                                    jdbc,
                                    """
                                    SELECT COUNT(*) FROM mall_help_issue i JOIN mall_help_type t
                                      ON t.id=i.type_id WHERE t.type_name=?
                                    """,
                                    "定制与保养"));
                    assertEquals(
                            0,
                            count(
                                    jdbc,
                                    "SELECT COUNT(*) FROM mall_goods WHERE scope_org_no=? AND"
                                            + " is_on_sale=1",
                                    production));
                    assertEquals(
                            0,
                            count(
                                    jdbc,
                                    "SELECT COUNT(*) FROM CC_MATERIAL WHERE scope_org_no=? AND"
                                            + " stock>0",
                                    production));
                    assertEquals(
                            3,
                            count(
                                    jdbc,
                                    "SELECT COUNT(*) FROM CC_COMMUNITY_POST WHERE scope_org_no=?"
                                            + " AND user_id=0 AND status='PUBLISHED'",
                                    local));
                    jdbc.update(
                            "UPDATE mall_goods SET name='编辑后名称' WHERE scope_org_no=? AND"
                                    + " goods_sn='REF014-G01'",
                            local);
                    assertFalse(install(jdbc, local, "local"));
                    verifyLegacyPresentation(jdbc, local);
                    assertEquals(
                            1,
                            count(
                                    jdbc,
                                    "SELECT COUNT(*) FROM mall_goods WHERE scope_org_no=? AND"
                                            + " name='编辑后名称'",
                                    local));
                    List<Integer> goods =
                            jdbc.queryForList(
                                    "SELECT id FROM mall_goods WHERE scope_org_no=? AND goods_sn IN"
                                            + " ('REF014-T01','REF014-T02') ORDER BY id",
                                    Integer.class,
                                    local);
                    int start = stocks.sharedBalance(goods.getFirst(), "pearl", "REF014-P70");
                    assertEquals(1, stocks.deductStock(goods.getFirst(), "pearl", "REF014-P70", 2));
                    assertEquals(
                            start - 2,
                            stocks.sharedBalance(goods.getLast(), "pearl", "REF014-P70"));
                    assertEquals(
                            1,
                            stocks.logMovement(
                                    goods.getFirst(),
                                    "pearl",
                                    "REF014-P70",
                                    -2,
                                    "fixture",
                                    "共享材料测试"));
                    assertEquals(1, stocks.restoreStock(goods.getLast(), "pearl", "REF014-P70", 2));
                    assertEquals(
                            start, stocks.sharedBalance(goods.getFirst(), "pearl", "REF014-P70"));
                    assertEquals(
                            0,
                            count(
                                    jdbc,
                                    "SELECT COUNT(*) FROM CC_COMPONENT_STOCK WHERE option_code=?",
                                    "REF014-P70"));
                    long item =
                            jdbc.queryForObject(
                                    "SELECT id FROM CC_MATERIAL WHERE scope_org_no=? AND"
                                            + " material_no='REF014-P70'",
                                    Long.class,
                                    local);
                    var library = new MaterialLibrary(jdbc, new BusinessOrganization(jdbc, local));
                    assertThrows(
                            IllegalArgumentException.class,
                            () ->
                                    library.get(
                                            item,
                                            new OrgActionScope(false, List.of(production)),
                                            false));
                });
    }

    /** 七款本地模板从持久化排列走真实报价与库存查询, 不下单也不写款. */
    private void verifyQuotes(
            JdbcTemplate jdbc,
            SqlSessionTemplate session,
            TransactionTemplate transactions,
            String shop) {
        var goods = mock(MallGoodsService.class);
        var goodsDao = session.getMapper(MallGoodsDao.class);
        when(goods.getById(anyInt()))
                .thenAnswer(call -> goodsDao.selectById((Integer) call.getArgument(0)));
        var visuals = new MaterialVisualService(jdbc, transactions);
        var quote =
                new CustomQuoteServiceImpl(
                        goods,
                        session.getMapper(CustomComponentOptionDao.class),
                        session.getMapper(CustomProductDao.class),
                        session.getMapper(ComponentStockDao.class),
                        visuals);
        jdbc.query(
                """
                SELECT p.preset_json,g.id,g.goods_sn FROM CC_CUSTOM_PRODUCT p
                JOIN mall_goods g ON g.id=p.goods_id WHERE g.scope_org_no=? AND g.goods_sn LIKE 'REF014-T%'
                """,
                row -> {
                    var preset = JsonContract.object(row.getString(1));
                    var request = new CustomQuoteRequest();
                    var ids = new java.util.ArrayList<Long>();
                    preset.path("arrangementOptionIds").forEach(item -> ids.add(item.asLong()));
                    request.setArrangementOptionIds(ids);
                    request.setTargetLengthMm(preset.path("targetLengthMm").decimalValue());
                    request.setGoodsId(row.getInt(2));
                    String code = row.getString(3);
                    var result = quote.quote(request);
                    assertEquals(
                            Boolean.TRUE,
                            result.get("checkoutReady"),
                            () -> code + " " + result.get("sizing"));
                    var lines = (List<?>) result.get("components");
                    if ("REF014-T02".equals(code)) {
                        assertTrue(
                                lines.stream()
                                        .anyMatch(
                                                line -> ((Map<?, ?>) line).containsKey("visual")));
                    }
                },
                shop);
    }

    /** 在随机测试库重现旧值, 验证升级匹配和保留商家的资料. */
    private void verifyLegacyPresentation(JdbcTemplate jdbc, String shop) {
        jdbc.update("DELETE FROM SYS_CONFIG WHERE PARAM_KEY=?", "caratcraft.references.presentation.017." + shop);
        jdbc.update("""
                UPDATE mall_goods SET name='参考 · 钢丝淡水小珠满串'
                WHERE scope_org_no=? AND goods_sn='REF014-T01'
                """, shop);
        jdbc.update("""
                UPDATE mall_goods_specification s JOIN mall_goods g ON g.id=s.goods_id
                JOIN mall_product p ON p.id=g.primary_product_id SET s.value='参考标准款',
                    p.goods_specification_ids=CONCAT(s.specification_id,':参考标准款')
                WHERE g.scope_org_no=? AND g.goods_sn='REF014-G02'
                """, shop);
        jdbc.update("""
                UPDATE CC_COMPONENT_OPTION o JOIN CC_MATERIAL m ON m.id=o.material_id
                SET m.photo_url='/static/images/reference-jewelry/gourd-pendant.webp',
                    o.asset_url='/static/images/reference-jewelry/gourd-pendant.webp'
                WHERE m.scope_org_no=? AND m.material_no='REF014-A2'
                """, shop);
        jdbc.update("""
                UPDATE CC_MATERIAL SET name='商家自订配饰', photo_url='/upload/staff-part.jpg'
                WHERE scope_org_no=? AND material_no='REF014-A3'
                """, shop);
        assertTrue(install(jdbc, shop, "local"));
        assertFalse(install(jdbc, shop, "local"));
        assertEquals(1, count(jdbc, """
                SELECT COUNT(*) FROM mall_goods WHERE scope_org_no=? AND goods_sn='REF014-T01'
                    AND name='淡水珍珠满串项链' AND reference_sample=1 AND is_on_sale=1
                """, shop));
        assertEquals(1, count(jdbc, """
                SELECT COUNT(*) FROM mall_goods_specification s JOIN mall_goods g ON g.id=s.goods_id
                JOIN mall_product p ON p.id=g.primary_product_id WHERE g.scope_org_no=?
                    AND g.goods_sn='REF014-G02' AND p.goods_sn='REF014-G02-01'
                    AND s.value='标准款' AND p.goods_specification_ids=CONCAT(s.specification_id,':',s.value)
                """, shop));
        assertEquals(7, count(jdbc, """
                SELECT COUNT(*) FROM CC_COMPONENT_OPTION o JOIN CC_MATERIAL m ON m.id=o.material_id
                WHERE m.scope_org_no=? AND m.material_no='REF014-A2'
                    AND m.photo_url='/static/images/material-previews/a2.webp'
                    AND BINARY o.asset_url=BINARY m.photo_url
                """, shop));
        assertEquals(1, count(jdbc, """
                SELECT COUNT(*) FROM CC_MATERIAL WHERE scope_org_no=? AND material_no='REF014-A3'
                    AND name='商家自订配饰' AND photo_url='/upload/staff-part.jpg' AND stock=120 AND enabled=1
                """, shop));
    }

    /** 材料与模板走真实 JDBC 事务, 只替换随机测试库中的部署环境. */
    private boolean install(JdbcTemplate jdbc, String shop, String environment) {
        var organization = new BusinessOrganization(jdbc, shop);
        var materials = new MaterialLibrary(jdbc, organization);
        try {
            return new JewelryReferenceCatalog(
                            jdbc,
                            organization,
                            new NecklaceTemplates(jdbc, organization, materials, new TemplatePreset(jdbc)))
                    .install(environment);
        } catch (java.io.IOException error) {
            throw new IllegalStateException(error);
        }
    }

    /** 执行测试只读计数. */
    private int count(JdbcTemplate jdbc, String sql, String value) {
        return jdbc.queryForObject(sql, Integer.class, value);
    }
}
