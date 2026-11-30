SET NAMES utf8mb4;

SET @cc_quote_tables = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('CC_CUSTOM_REQUEST','CC_CUSTOM_REQUEST_DESIGN',
        'CC_CUSTOM_FORMAL_QUOTE','CC_CUSTOM_REQUEST_EVENT'));
SET @cc_quote_valid_tables = (SELECT COUNT(*) FROM information_schema.TABLES t
    WHERE t.TABLE_SCHEMA=DATABASE() AND t.ENGINE='InnoDB'
      AND EXISTS (SELECT 1 FROM information_schema.STATISTICS s
        WHERE s.TABLE_SCHEMA=t.TABLE_SCHEMA AND s.TABLE_NAME=t.TABLE_NAME AND s.INDEX_NAME='PRIMARY'
        GROUP BY s.TABLE_NAME HAVING GROUP_CONCAT(s.COLUMN_NAME ORDER BY s.SEQ_IN_INDEX) =
            CASE t.TABLE_NAME
                WHEN 'CC_CUSTOM_REQUEST' THEN 'id'
                WHEN 'CC_CUSTOM_REQUEST_DESIGN' THEN 'request_id,revision'
                WHEN 'CC_CUSTOM_FORMAL_QUOTE' THEN 'request_id,version'
                WHEN 'CC_CUSTOM_REQUEST_EVENT' THEN 'request_id,revision'
            END)
      AND (SELECT COUNT(*) FROM information_schema.COLUMNS c WHERE c.TABLE_SCHEMA=t.TABLE_SCHEMA
        AND c.TABLE_NAME=t.TABLE_NAME AND CONCAT(c.COLUMN_NAME,':',c.COLUMN_TYPE,':',c.IS_NULLABLE) IN(
          'id:bigint:NO','snapshot_id:bigint:NO','user_id:bigint:NO','goods_id:int:NO',
          'scope_org_no:varchar(10):NO','status:varchar(20):NO','revision:int unsigned:NO',
          'design_revision:int unsigned:NO','quote_version:int unsigned:NO','order_id:int:YES',
          'updated_at:datetime:NO','request_id:bigint:NO','snapshot_version:bigint:NO',
          'configuration_json:json:NO','created_at:datetime:NO','version:int unsigned:NO',
          'details_json:json:NO','amount:decimal(10,2):NO','expires_at:datetime:NO',
          'action:varchar(24):NO','customer_visible:tinyint:NO','note:varchar(500):NO'
        )) = CASE t.TABLE_NAME WHEN 'CC_CUSTOM_REQUEST' THEN 11 WHEN 'CC_CUSTOM_REQUEST_DESIGN' THEN 5
            WHEN 'CC_CUSTOM_FORMAL_QUOTE' THEN 7 WHEN 'CC_CUSTOM_REQUEST_EVENT' THEN 6 END);

SET @cc_quote_keys = (SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_CUSTOM_REQUEST' AND NON_UNIQUE=0
      AND ((INDEX_NAME='uk_request_snapshot' AND COLUMN_NAME='snapshot_id')
        OR (INDEX_NAME='uk_request_order' AND COLUMN_NAME='order_id')));
SET @cc_quote_foreign_keys = (SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE
    WHERE TABLE_SCHEMA=DATABASE() AND CONSTRAINT_NAME IN
      ('fk_request_design','fk_formal_quote_request','fk_request_event')
      AND COLUMN_NAME='request_id' AND REFERENCED_TABLE_SCHEMA=DATABASE()
      AND REFERENCED_TABLE_NAME='CC_CUSTOM_REQUEST' AND REFERENCED_COLUMN_NAME='id');

SET @cc_quote_menus = (SELECT COUNT(*) FROM SYS_MENU WHERE MENU_ID IN ('9630','963001','963002'));
SET @cc_quote_matching_menus = (SELECT COUNT(*) FROM SYS_MENU WHERE CONCAT_WS('|',MENU_ID,PARENT_ID,COALESCE(URL,''),PERMS,TYPE) IN (
    '9630|0|custom/requests|custom:request:list|1',
    '963001|9630||custom:request:review|2',
    '963002|9630||custom:request:quote|2'
));
SET @cc_compatible = @cc_quote_tables=@cc_quote_valid_tables
    AND @cc_quote_menus=@cc_quote_matching_menus
    AND @cc_quote_keys=IF(EXISTS(SELECT 1 FROM information_schema.TABLES
        WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_CUSTOM_REQUEST'),2,0)
    AND @cc_quote_foreign_keys=(@cc_quote_tables-IF(@cc_quote_keys=2,1,0));
SET @cc_complete = @cc_compatible AND @cc_quote_tables=4 AND @cc_quote_menus=3;
