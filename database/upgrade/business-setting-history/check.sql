SET @cc_business_history_table=(SELECT COUNT(*) FROM information_schema.TABLES
  WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_BUSINESS_SETTING_HISTORY');
SET @cc_business_history_valid=(SELECT COUNT(*) FROM information_schema.TABLES t
  WHERE t.TABLE_SCHEMA=DATABASE() AND t.TABLE_NAME='CC_BUSINESS_SETTING_HISTORY' AND t.ENGINE='InnoDB'
  AND EXISTS (SELECT 1 FROM information_schema.STATISTICS s WHERE s.TABLE_SCHEMA=t.TABLE_SCHEMA
    AND s.TABLE_NAME=t.TABLE_NAME AND s.INDEX_NAME='PRIMARY'
    GROUP BY s.TABLE_NAME HAVING GROUP_CONCAT(s.COLUMN_NAME ORDER BY s.SEQ_IN_INDEX)='scope_org_no,setting_key,revision')
  AND (SELECT COUNT(*) FROM information_schema.COLUMNS c WHERE c.TABLE_SCHEMA=t.TABLE_SCHEMA AND c.TABLE_NAME=t.TABLE_NAME
    AND CONCAT(c.COLUMN_NAME,':',c.COLUMN_TYPE,':',c.IS_NULLABLE) IN (
      'scope_org_no:varchar(10):NO','setting_key:varchar(16):NO','revision:int unsigned:NO',
      'content_json:json:NO','created_at:datetime:NO'))=5);
SET @cc_compatible=@cc_business_history_table=@cc_business_history_valid;
SET @cc_complete=@cc_compatible AND @cc_business_history_valid=1;
