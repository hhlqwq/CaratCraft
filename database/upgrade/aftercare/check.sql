SET @cc_care_tables=(SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('CC_AFTER_CARE','CC_AFTER_CARE_EVENT',
        'CC_AFTER_CARE_POLICY','CC_AFTER_CARE_PHOTO'));
SET @cc_care_valid_tables=(SELECT COUNT(*) FROM information_schema.TABLES t
    WHERE t.TABLE_SCHEMA=DATABASE() AND t.ENGINE='InnoDB'
      AND EXISTS (SELECT 1 FROM information_schema.STATISTICS s
        WHERE s.TABLE_SCHEMA=t.TABLE_SCHEMA AND s.TABLE_NAME=t.TABLE_NAME AND s.INDEX_NAME='PRIMARY'
        GROUP BY s.TABLE_NAME HAVING GROUP_CONCAT(s.COLUMN_NAME ORDER BY s.SEQ_IN_INDEX) =
            CASE t.TABLE_NAME WHEN 'CC_AFTER_CARE' THEN 'id' WHEN 'CC_AFTER_CARE_EVENT' THEN 'care_id,revision'
                WHEN 'CC_AFTER_CARE_POLICY' THEN 'scope_org_no' WHEN 'CC_AFTER_CARE_PHOTO' THEN 'id' END)
      AND (SELECT COUNT(*) FROM information_schema.COLUMNS c WHERE c.TABLE_SCHEMA=t.TABLE_SCHEMA
        AND c.TABLE_NAME=t.TABLE_NAME AND CONCAT(c.COLUMN_NAME,':',c.COLUMN_TYPE,':',c.IS_NULLABLE) IN(
          'id:bigint:NO','customer_id:bigint:YES','original_order_id:int:YES','service_order_id:int:YES',
          'scope_org_no:varchar(10):NO','status:varchar(24):NO','kind:varchar(12):NO',
          'subject:varchar(100):NO','problem:varchar(500):NO','revision:int unsigned:NO',
          'quality_problem:tinyint:YES','offer_json:json:YES','keep_old_parts:tinyint:NO',
          'updated_at:datetime:NO','care_id:bigint:NO','created_at:datetime:NO','action:varchar(24):NO',
          'details_json:json:NO','warranty_days:int unsigned:NO','start_basis:varchar(16):YES',
          'version:int unsigned:NO','content:mediumblob:NO'
        )) = CASE t.TABLE_NAME WHEN 'CC_AFTER_CARE' THEN 15 WHEN 'CC_AFTER_CARE_EVENT' THEN 5
            WHEN 'CC_AFTER_CARE_POLICY' THEN 4 WHEN 'CC_AFTER_CARE_PHOTO' THEN 4 END);
SET @cc_care_unique=(SELECT COUNT(*) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_AFTER_CARE'
  AND INDEX_NAME='uk_care_service_order' AND COLUMN_NAME='service_order_id' AND NON_UNIQUE=0);
SET @cc_care_foreign=(SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE
  WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('CC_AFTER_CARE_EVENT','CC_AFTER_CARE_PHOTO')
  AND COLUMN_NAME='care_id' AND REFERENCED_TABLE_SCHEMA=DATABASE()
  AND REFERENCED_TABLE_NAME='CC_AFTER_CARE' AND REFERENCED_COLUMN_NAME='id');
SET @cc_care_children=(SELECT COUNT(*) FROM information_schema.TABLES
  WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('CC_AFTER_CARE_EVENT','CC_AFTER_CARE_PHOTO'));
SET @cc_care_menus=(SELECT COUNT(*) FROM SYS_MENU WHERE MENU_ID IN ('9640','964001','964002','964003','964004'));
SET @cc_care_valid_menus=(SELECT COUNT(*) FROM SYS_MENU
  WHERE CONCAT_WS('|',MENU_ID,PARENT_ID,COALESCE(URL,''),PERMS,TYPE) IN (
  '9640|0|mall/aftercare|mall:care:list|1','964001|9640||mall:care:process|2',
  '964002|9640||mall:care:quote|2','964003|9640||mall:care:quality|2','964004|9640||mall:care:policy|2'));
SET @cc_compatible=@cc_care_tables=@cc_care_valid_tables AND @cc_care_children=@cc_care_foreign
  AND @cc_care_menus=@cc_care_valid_menus AND @cc_care_unique=IF(EXISTS(SELECT 1
    FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_AFTER_CARE'),1,0);
SET @cc_complete=@cc_compatible AND @cc_care_tables=4 AND @cc_care_menus=5;
