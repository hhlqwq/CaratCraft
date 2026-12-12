-- 仅处理原始预置分类签名, 保护商家已改过的名称及描述.
SET @cc_compatible = EXISTS (
    SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
      AND UPPER(TABLE_NAME)='MALL_CATEGORY');
SET @cc_complete = @cc_compatible AND NOT EXISTS (
    SELECT 1 FROM mall_category WHERE id=1999000 AND parent_id=0
      AND BINARY name='珠宝成品演示' AND BINARY keywords='演示,珠宝,定制'
      AND BINARY front_desc='商家维护的珠宝成品与 DIY 演示数据。');
