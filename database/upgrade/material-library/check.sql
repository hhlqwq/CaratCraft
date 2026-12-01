SET NAMES utf8mb4;

SET @cc_material_table = (SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_MATERIAL');
SET @cc_material_valid = (SELECT COUNT(*) FROM information_schema.TABLES t
    WHERE t.TABLE_SCHEMA=DATABASE() AND t.TABLE_NAME='CC_MATERIAL' AND t.ENGINE='InnoDB'
    AND (SELECT COUNT(*) FROM information_schema.COLUMNS c WHERE c.TABLE_SCHEMA=t.TABLE_SCHEMA AND c.TABLE_NAME=t.TABLE_NAME
        AND CONCAT(c.COLUMN_NAME,':',c.COLUMN_TYPE,':',c.IS_NULLABLE) IN (
        'id:bigint:NO','scope_org_no:varchar(10):NO','material_no:varchar(64):NO','component_type:varchar(32):NO',
        'name:varchar(128):NO','unit_price:decimal(10,2):NO','photo_url:varchar(512):YES','physical_json:json:NO',
        'stock:int:NO','warn_at:int:NO','enabled:tinyint:NO','sample:tinyint:NO','revision:int unsigned:NO'))=13
    AND EXISTS(SELECT 1 FROM information_schema.STATISTICS s WHERE s.TABLE_SCHEMA=t.TABLE_SCHEMA AND s.TABLE_NAME=t.TABLE_NAME
        AND s.INDEX_NAME='uk_material_shop_code' AND s.NON_UNIQUE=0 GROUP BY s.INDEX_NAME
        HAVING GROUP_CONCAT(s.COLUMN_NAME ORDER BY s.SEQ_IN_INDEX)='scope_org_no,material_no'));
SET @cc_material_option = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_COMPONENT_OPTION' AND COLUMN_NAME='material_id');
SET @cc_material_log = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_STOCK_LOG' AND COLUMN_NAME='material_id');
SET @cc_material_preset = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_CUSTOM_PRODUCT' AND COLUMN_NAME='preset_json');
SET @cc_material_managed = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_CUSTOM_PRODUCT' AND COLUMN_NAME='managed');
SET @cc_material_sample_goods = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='mall_goods' AND COLUMN_NAME='reference_sample');
SET @cc_material_fields = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND CONCAT(TABLE_NAME,':',COLUMN_NAME,':',COLUMN_TYPE,':',IS_NULLABLE) IN (
        'CC_COMPONENT_OPTION:material_id:bigint:YES','CC_STOCK_LOG:material_id:bigint:YES',
        'CC_CUSTOM_PRODUCT:preset_json:json:YES','CC_CUSTOM_PRODUCT:managed:tinyint:NO','mall_goods:reference_sample:tinyint:NO'));
SET @cc_compatible = @cc_material_table=@cc_material_valid AND @cc_material_fields=
    @cc_material_option+@cc_material_log+@cc_material_preset+@cc_material_managed+@cc_material_sample_goods;
SET @cc_complete = @cc_compatible AND @cc_material_valid=1 AND @cc_material_fields=5
    AND (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND
        ((TABLE_NAME='CC_COMPONENT_OPTION' AND INDEX_NAME='uk_cc_template_material') OR
         (TABLE_NAME='CC_STOCK_LOG' AND INDEX_NAME='ix_cc_material_history')))=2;
