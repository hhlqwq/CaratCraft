SET NAMES utf8mb4;

SET @cc_customer_tables = (
    SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME IN ('CC_CUSTOMER_TIER','CC_CUSTOMER_PROFILE','CC_CUSTOMER_ACTIVE_DAY')
);
SET @cc_customer_matching_tables = (
    SELECT COUNT(*) FROM information_schema.TABLES t WHERE t.TABLE_SCHEMA=DATABASE()
    AND t.ENGINE='InnoDB'
    AND EXISTS (SELECT 1 FROM information_schema.STATISTICS s WHERE s.TABLE_SCHEMA=t.TABLE_SCHEMA
        AND s.TABLE_NAME=t.TABLE_NAME AND s.INDEX_NAME='PRIMARY' GROUP BY s.TABLE_NAME
        HAVING GROUP_CONCAT(s.COLUMN_NAME ORDER BY s.SEQ_IN_INDEX) =
            CASE t.TABLE_NAME
                WHEN 'CC_CUSTOMER_TIER' THEN 'id'
                WHEN 'CC_CUSTOMER_PROFILE' THEN 'scope_org_no,user_id'
                WHEN 'CC_CUSTOMER_ACTIVE_DAY' THEN 'scope_org_no,activity_day,user_id'
            END)
    AND (SELECT COUNT(*) FROM information_schema.COLUMNS c WHERE c.TABLE_SCHEMA=t.TABLE_SCHEMA
        AND c.TABLE_NAME=t.TABLE_NAME AND CONCAT(c.COLUMN_NAME,':',c.COLUMN_TYPE,':',c.IS_NULLABLE) IN (
        'id:bigint:NO','scope_org_no:varchar(10):NO','name:varchar(48):NO','benefits:varchar(600):NO',
        'enabled:tinyint:NO','version:int unsigned:NO','user_id:mediumint unsigned:NO',
        'registered_at:datetime:YES','tier_id:bigint:YES','tags:json:YES','note:varchar(500):NO',
        'activity_day:date:NO'
    )) = CASE t.TABLE_NAME WHEN 'CC_CUSTOMER_TIER' THEN 6 WHEN 'CC_CUSTOMER_PROFILE' THEN 7
         WHEN 'CC_CUSTOMER_ACTIVE_DAY' THEN 3 END
);
SET @cc_customer_menu_count = (
    SELECT COUNT(*) FROM SYS_MENU WHERE MENU_ID IN ('9600','960001','960002','960003','9610','961001','9620')
);
SET @cc_customer_menu_match = (
    SELECT COUNT(*) FROM SYS_MENU WHERE CONCAT_WS('|',MENU_ID,PARENT_ID,COALESCE(URL,''),PERMS,TYPE) IN (
        '9600|0|mall/customers|mall:customer:list|1',
        '960001|9600||mall:customer:info|2',
        '960002|9600||mall:customer:update|2',
        '960003|9600||mall:customer:coupon:issue|2',
        '9610|0|mall/customer-tiers|mall:customer-tier:list|1',
        '961001|9610||mall:customer-tier:save|2',
        '9620|0|mall/merchant-insights|mall:dashboard:metrics|1'
    )
);
SET @cc_compatible = @cc_customer_tables=@cc_customer_matching_tables AND @cc_customer_menu_count=@cc_customer_menu_match;
SET @cc_ix_order_scope_paid = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX)
    FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='mall_order' AND INDEX_NAME='ix_order_scope_paid');
SET @cc_ix_order_scope_added = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX)
    FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='mall_order' AND INDEX_NAME='ix_order_scope_added');
SET @cc_ix_order_customer_paid = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX)
    FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='mall_order' AND INDEX_NAME='ix_order_customer_paid');
SET @cc_compatible = @cc_compatible AND (@cc_ix_order_scope_paid IS NULL OR @cc_ix_order_scope_paid='scope_org_no,pay_time,user_id') AND (@cc_ix_order_scope_added IS NULL OR @cc_ix_order_scope_added='scope_org_no,add_time,user_id') AND (@cc_ix_order_customer_paid IS NULL OR @cc_ix_order_customer_paid='scope_org_no,user_id,pay_time');
SET @cc_complete = @cc_compatible AND @cc_customer_tables=3 AND @cc_customer_menu_count=7
    AND COALESCE(@cc_ix_order_scope_paid='scope_org_no,pay_time,user_id',0)
    AND COALESCE(@cc_ix_order_scope_added='scope_org_no,add_time,user_id',0)
    AND COALESCE(@cc_ix_order_customer_paid='scope_org_no,user_id,pay_time',0);
