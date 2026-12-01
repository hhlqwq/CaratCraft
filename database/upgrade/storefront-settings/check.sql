SET @cc_storefront_table=(SELECT COUNT(*) FROM information_schema.TABLES
  WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_STOREFRONT_SETTING');
SET @cc_storefront_valid=(SELECT COUNT(*) FROM information_schema.TABLES t
  WHERE t.TABLE_SCHEMA=DATABASE() AND t.TABLE_NAME='CC_STOREFRONT_SETTING' AND t.ENGINE='InnoDB'
  AND EXISTS (SELECT 1 FROM information_schema.STATISTICS s WHERE s.TABLE_SCHEMA=t.TABLE_SCHEMA
    AND s.TABLE_NAME=t.TABLE_NAME AND s.INDEX_NAME='PRIMARY'
    GROUP BY s.TABLE_NAME HAVING GROUP_CONCAT(s.COLUMN_NAME ORDER BY s.SEQ_IN_INDEX)='scope_org_no,section')
  AND (SELECT COUNT(*) FROM information_schema.COLUMNS c WHERE c.TABLE_SCHEMA=t.TABLE_SCHEMA AND c.TABLE_NAME=t.TABLE_NAME
    AND CONCAT(c.COLUMN_NAME,':',c.COLUMN_TYPE,':',c.IS_NULLABLE) IN (
      'scope_org_no:varchar(10):NO','section:varchar(16):NO','revision:int unsigned:NO',
      'content_json:json:NO','updated_at:datetime:NO'))=5);
SET @cc_storefront_legal=(SELECT COUNT(*) FROM CC_LEGAL_HEAD WHERE kind='CUSTOM_PURCHASE');
SET @cc_storefront_menus=(SELECT COUNT(*) FROM SYS_MENU WHERE MENU_ID IN ('9650','965001','965002','965003'));
SET @cc_storefront_menus_valid=(SELECT COUNT(*) FROM SYS_MENU WHERE
  CONCAT_WS('|',MENU_ID,PARENT_ID,COALESCE(URL,''),PERMS,TYPE) IN (
    '9650|0|merchant/storefront|merchant:storefront:list|1',
    '965001|9650||merchant:storefront:publish|2','965002|9650||merchant:delivery:update|2',
    '965003|9650||merchant:payment:status|2'));
SET @cc_compatible=@cc_storefront_table=@cc_storefront_valid AND @cc_storefront_menus=@cc_storefront_menus_valid;
SET @cc_complete=@cc_compatible AND @cc_storefront_table=1 AND @cc_storefront_legal=1 AND @cc_storefront_menus=4;
