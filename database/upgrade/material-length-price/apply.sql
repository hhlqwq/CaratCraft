-- 扩大长度单价的小数精度, 不修改已有价格或毫米库存.
SET @cc_material_price_ddl = IF(@cc_material_price_scale='decimal(10,2)',
    'ALTER TABLE CC_MATERIAL MODIFY unit_price DECIMAL(13,5) NOT NULL DEFAULT 0',
    'SELECT 1');
PREPARE cc_material_price_stmt FROM @cc_material_price_ddl;
EXECUTE cc_material_price_stmt;
DEALLOCATE PREPARE cc_material_price_stmt;

SET @cc_option_price_ddl = IF(@cc_option_price_scale='decimal(10,2)',
    'ALTER TABLE CC_COMPONENT_OPTION MODIFY price_delta DECIMAL(13,5) NOT NULL DEFAULT 0',
    'SELECT 1');
PREPARE cc_option_price_stmt FROM @cc_option_price_ddl;
EXECUTE cc_option_price_stmt;
DEALLOCATE PREPARE cc_option_price_stmt;
