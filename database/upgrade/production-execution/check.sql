SET @cc_production_tables=(SELECT COUNT(*) FROM information_schema.TABLES
  WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('CC_WORK_ORDER_EXECUTION','CC_WORK_ORDER_PHOTO'));
SET @cc_production_valid_tables=(SELECT COUNT(*) FROM information_schema.TABLES t
  WHERE t.TABLE_SCHEMA=DATABASE() AND t.ENGINE='InnoDB'
  AND t.TABLE_NAME IN ('CC_WORK_ORDER_EXECUTION','CC_WORK_ORDER_PHOTO')
  AND EXISTS(SELECT 1 FROM information_schema.KEY_COLUMN_USAGE k
    WHERE k.CONSTRAINT_SCHEMA=t.TABLE_SCHEMA AND k.TABLE_NAME=t.TABLE_NAME
    AND k.COLUMN_NAME='work_order_id' AND k.REFERENCED_TABLE_NAME='CC_PRODUCTION_WORK_ORDER'
    AND k.REFERENCED_TABLE_SCHEMA=DATABASE() AND k.REFERENCED_COLUMN_NAME='id')
  AND EXISTS(SELECT 1 FROM information_schema.STATISTICS s
    WHERE s.TABLE_SCHEMA=t.TABLE_SCHEMA AND s.TABLE_NAME=t.TABLE_NAME AND s.INDEX_NAME='PRIMARY'
    GROUP BY s.TABLE_NAME HAVING GROUP_CONCAT(s.COLUMN_NAME ORDER BY s.SEQ_IN_INDEX)
      =IF(t.TABLE_NAME='CC_WORK_ORDER_EXECUTION','work_order_id','id'))
  AND (SELECT COUNT(*) FROM information_schema.COLUMNS c
      WHERE c.TABLE_SCHEMA=t.TABLE_SCHEMA AND c.TABLE_NAME=t.TABLE_NAME
      AND CONCAT(c.COLUMN_NAME,':',c.COLUMN_TYPE,':',c.IS_NULLABLE) IN (
        'work_order_id:bigint:NO','id:bigint:NO','revision:int unsigned:NO','maker_id:varchar(32):NO',
        'maker_name:varchar(64):NO','instructions:varchar(1000):NO','materials_json:json:NO',
        'quality_result:varchar(12):YES','measured_length_mm:decimal(8,2):YES','quality_note:varchar(500):YES',
        'updated_at:datetime:NO','content:mediumblob:NO','created_at:datetime:NO'))
      =IF(t.TABLE_NAME='CC_WORK_ORDER_EXECUTION',10,4));
SET @cc_production_menus=(SELECT COUNT(*) FROM SYS_MENU WHERE MENU_ID IN ('200103','200104'));
SET @cc_production_matching_menus=(SELECT COUNT(*) FROM SYS_MENU
  WHERE CONCAT_WS('|',MENU_ID,PARENT_ID,COALESCE(URL,''),PERMS,TYPE) IN (
    '200103|2001||custom:work-order:materials|2','200104|2001||custom:work-order:quality|2'));
SET @cc_compatible=@cc_production_tables=@cc_production_valid_tables
  AND @cc_production_menus=@cc_production_matching_menus;
SET @cc_complete=@cc_compatible AND @cc_production_tables=2 AND @cc_production_menus=2;
