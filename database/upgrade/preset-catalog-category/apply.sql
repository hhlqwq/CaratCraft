-- 原分类 ID 和商品引用保持有效, 不创建或删除商家数据.
UPDATE mall_category SET name='珍珠首饰', keywords='珠宝,珍珠', front_desc='珍珠首饰分类。'
 WHERE id=1999000 AND parent_id=0 AND BINARY name='珠宝成品演示'
   AND BINARY keywords='演示,珠宝,定制' AND BINARY front_desc='商家维护的珠宝成品与 DIY 演示数据。';
