SET @cc_inspiration_tables=(SELECT COUNT(*) FROM information_schema.TABLES
  WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('CC_INSPIRATION_FEATURE','CC_INSPIRATION_MARK','CC_INSPIRATION_LINK'));
SET @cc_inspiration_tables_valid=(SELECT COUNT(*) FROM information_schema.TABLES t
  WHERE t.TABLE_SCHEMA=DATABASE() AND t.ENGINE='InnoDB'
  AND t.TABLE_NAME IN ('CC_INSPIRATION_FEATURE','CC_INSPIRATION_MARK','CC_INSPIRATION_LINK')
  AND EXISTS(SELECT 1 FROM information_schema.KEY_COLUMN_USAGE k WHERE k.TABLE_SCHEMA=t.TABLE_SCHEMA
    AND k.TABLE_NAME=t.TABLE_NAME AND k.COLUMN_NAME='post_id' AND k.REFERENCED_TABLE_SCHEMA=DATABASE()
    AND k.REFERENCED_TABLE_NAME='CC_COMMUNITY_POST' AND k.REFERENCED_COLUMN_NAME='id')
  AND EXISTS(SELECT 1 FROM information_schema.STATISTICS s WHERE s.TABLE_SCHEMA=t.TABLE_SCHEMA
    AND s.TABLE_NAME=t.TABLE_NAME AND s.INDEX_NAME='PRIMARY'
    GROUP BY s.TABLE_NAME HAVING GROUP_CONCAT(s.COLUMN_NAME ORDER BY s.SEQ_IN_INDEX)=CASE t.TABLE_NAME
      WHEN 'CC_INSPIRATION_FEATURE' THEN 'post_id'
      WHEN 'CC_INSPIRATION_MARK' THEN 'post_id,customer_id,action' ELSE 'entity_kind,entity_id' END)
  AND (SELECT COUNT(*) FROM information_schema.COLUMNS c WHERE c.TABLE_SCHEMA=t.TABLE_SCHEMA AND c.TABLE_NAME=t.TABLE_NAME
    AND CONCAT(c.COLUMN_NAME,':',c.COLUMN_TYPE,':',c.IS_NULLABLE) IN (
      'post_id:bigint:NO','goods_id:int:YES','official:tinyint:NO','recommend_rank:int:NO',
      'customer_id:bigint:NO','action:varchar(16):NO','last_at:datetime:NO',
      'entity_kind:varchar(12):NO','entity_id:bigint:NO'))
    =IF(t.TABLE_NAME='CC_INSPIRATION_LINK',3,4));
SET @cc_inspiration_menus=(SELECT COUNT(*) FROM SYS_MENU WHERE MENU_ID IN ('9301','930101','930102'));
SET @cc_inspiration_menus_valid=(SELECT COUNT(*) FROM SYS_MENU WHERE
  CONCAT_WS('|',MENU_ID,PARENT_ID,COALESCE(URL,''),PERMS,TYPE) IN (
    '9301|0|community/inspiration|community:inspiration:list|1',
    '930101|9301||community:inspiration:curate|2','930102|9301||community:inspiration:publish|2'));
SET @cc_compatible=@cc_inspiration_tables=@cc_inspiration_tables_valid AND @cc_inspiration_menus=@cc_inspiration_menus_valid;
SET @cc_complete=@cc_compatible AND @cc_inspiration_tables=3 AND @cc_inspiration_menus=3;
