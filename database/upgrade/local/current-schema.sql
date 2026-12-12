SET NAMES utf8mb4;

-- 当前应用版本依赖的结构. 后续版本按新契约维护此文件, 历史迁移SQL保持不可变.
SELECT 'current schema: cc_goods_question and mall_comment.staff_reply';
SET @cc_question_ok = EXISTS (
    SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'cc_goods_question'
      AND ENGINE = 'InnoDB' AND TABLE_COLLATION = 'utf8mb4_unicode_ci'
) AND (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'cc_goods_question'
      AND (
          (COLUMN_NAME = 'id' AND COLUMN_TYPE = 'bigint' AND IS_NULLABLE = 'NO' AND EXTRA = 'auto_increment')
          OR (COLUMN_NAME = 'goods_id' AND COLUMN_TYPE = 'int' AND IS_NULLABLE = 'NO')
          OR (COLUMN_NAME = 'user_id' AND COLUMN_TYPE = 'int unsigned' AND IS_NULLABLE = 'NO')
          OR (COLUMN_NAME = 'question' AND COLUMN_TYPE = 'varchar(500)' AND IS_NULLABLE = 'NO')
          OR (COLUMN_NAME = 'answer' AND COLUMN_TYPE = 'varchar(1000)' AND IS_NULLABLE = 'YES')
          OR (COLUMN_NAME = 'status' AND COLUMN_TYPE = 'varchar(12)' AND IS_NULLABLE = 'NO' AND COLUMN_DEFAULT = 'PENDING')
          OR (COLUMN_NAME = 'create_time' AND COLUMN_TYPE = 'datetime' AND IS_NULLABLE = 'NO' AND COLUMN_DEFAULT = 'CURRENT_TIMESTAMP')
          OR (COLUMN_NAME = 'update_time' AND COLUMN_TYPE = 'datetime' AND IS_NULLABLE = 'NO'
              AND COLUMN_DEFAULT = 'CURRENT_TIMESTAMP' AND EXTRA LIKE '%on update CURRENT_TIMESTAMP%')
      )
) = 8 AND (
    SELECT COUNT(*) FROM (
        SELECT INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS columns_in_order
        FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'cc_goods_question'
        GROUP BY INDEX_NAME
    ) indexes_found
    WHERE (INDEX_NAME = 'PRIMARY' AND columns_in_order = 'id')
       OR (INDEX_NAME = 'ix_goods_question_public' AND columns_in_order = 'goods_id,status,id')
       OR (INDEX_NAME = 'ix_goods_question_user' AND columns_in_order = 'user_id,create_time')
) = 3;

SET @cc_reply_ok = EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'mall_comment' AND COLUMN_NAME = 'staff_reply'
      AND COLUMN_TYPE = 'varchar(1000)' AND IS_NULLABLE = 'YES' AND COLUMN_DEFAULT IS NULL
);

CREATE TEMPORARY TABLE cc_current_schema_check (ok TINYINT NOT NULL CHECK (ok = 1));
INSERT INTO cc_current_schema_check
SELECT @cc_question_ok AND @cc_reply_ok AND EXISTS(
    SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'mall_comment' AND ENGINE = 'InnoDB'
);

-- 当前平台审计契约, 不重检历史迁移的旧结构.
CREATE TEMPORARY TABLE cc_platform_schema_check (ok TINYINT NOT NULL CHECK (ok=1));
INSERT INTO cc_platform_schema_check SELECT (EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='actor_id' AND COLUMN_TYPE='varchar(32)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='actor_type' AND COLUMN_TYPE='varchar(16)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='module' AND COLUMN_TYPE='varchar(50)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='operation_type' AND COLUMN_TYPE='varchar(32)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='target_id' AND COLUMN_TYPE='varchar(128)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='result' AND COLUMN_TYPE='varchar(16)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='summary' AND COLUMN_TYPE='varchar(1000)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='error_code' AND COLUMN_TYPE='varchar(40)' AND IS_NULLABLE='YES'));

-- 当前日志查询及归档所需索引.
SET NAMES utf8mb4;
-- 新增查询及批量归档索引, 同名异构索引必须停止.
SET @cc_log_index_0 = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND INDEX_NAME='ix_log_time_id');
SET @cc_log_index_0_ok = COALESCE(@cc_log_index_0='CREATE_TIME,ID',0);
SET @cc_log_index_1 = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND INDEX_NAME='ix_log_actor_time');
SET @cc_log_index_1_ok = COALESCE(@cc_log_index_1='USER_NAME,CREATE_TIME',0);
SET @cc_log_index_2 = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND INDEX_NAME='ix_log_module_time');
SET @cc_log_index_2_ok = COALESCE(@cc_log_index_2='module,CREATE_TIME',0);
SET @cc_log_index_3 = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND INDEX_NAME='ix_log_result_time');
SET @cc_log_index_3_ok = COALESCE(@cc_log_index_3='result,CREATE_TIME',0);
SET @cc_log_index_4 = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND INDEX_NAME='ix_log_scope_time');
SET @cc_log_index_4_ok = COALESCE(@cc_log_index_4='SCOPE_ORG_NO,CREATE_TIME',0);
SET @cc_compatible = (@cc_log_index_0 IS NULL OR @cc_log_index_0_ok) AND (@cc_log_index_1 IS NULL OR @cc_log_index_1_ok) AND (@cc_log_index_2 IS NULL OR @cc_log_index_2_ok) AND (@cc_log_index_3 IS NULL OR @cc_log_index_3_ok) AND (@cc_log_index_4 IS NULL OR @cc_log_index_4_ok);
SET @cc_complete = @cc_log_index_0_ok AND @cc_log_index_1_ok AND @cc_log_index_2_ok AND @cc_log_index_3_ok AND @cc_log_index_4_ok;
CREATE TEMPORARY TABLE cc_log_indexes_check (ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_log_indexes_check VALUES(@cc_complete);

-- 当前材料视觉资源契约.
SET NAMES utf8mb4;

SET @cc_visual_present = EXISTS (
    SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_MATERIAL_VISUAL_REVISION'
);
SET @cc_complete = @cc_visual_present
    AND EXISTS(SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_MATERIAL_VISUAL_REVISION' AND ENGINE='InnoDB')
    AND (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_MATERIAL_VISUAL_REVISION' AND IS_NULLABLE='NO'
        AND ((COLUMN_NAME='option_id' AND COLUMN_TYPE='bigint')
            OR (COLUMN_NAME='revision' AND COLUMN_TYPE='int unsigned')
            OR (COLUMN_NAME='resource_json' AND DATA_TYPE='json')
            OR (COLUMN_NAME='created_at' AND DATA_TYPE='datetime'
                AND UPPER(COLUMN_DEFAULT)='CURRENT_TIMESTAMP'))) = 4
    AND (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX)
        FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_MATERIAL_VISUAL_REVISION' AND INDEX_NAME='PRIMARY') = 'option_id,revision'
    AND EXISTS(SELECT 1 FROM information_schema.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_MATERIAL_VISUAL_REVISION' AND COLUMN_NAME='option_id'
        AND REFERENCED_TABLE_SCHEMA=DATABASE() AND REFERENCED_TABLE_NAME='CC_COMPONENT_OPTION'
        AND REFERENCED_COLUMN_NAME='id');
SET @cc_complete = COALESCE(@cc_complete,0);
SET @cc_compatible = NOT @cc_visual_present OR @cc_complete;
CREATE TEMPORARY TABLE cc_visual_schema_check (ok TINYINT NOT NULL CHECK (ok=1));
INSERT INTO cc_visual_schema_check VALUES (@cc_complete);

-- 当前顾客档案、登录活动和岗位权限节点契约.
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
CREATE TEMPORARY TABLE cc_customer_schema_check (ok TINYINT NOT NULL CHECK (ok=1));
INSERT INTO cc_customer_schema_check VALUES (@cc_complete);

-- 正式定制申请、版本及报价数据契约.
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

CREATE TEMPORARY TABLE cc_quote_schema_check(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_quote_schema_check VALUES(@cc_complete);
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

CREATE TEMPORARY TABLE cc_production_schema_check(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_production_schema_check VALUES(@cc_complete);
DROP TEMPORARY TABLE cc_production_schema_check;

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

CREATE TEMPORARY TABLE cc_after_care_schema_check(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_after_care_schema_check VALUES(@cc_complete);
DROP TEMPORARY TABLE cc_after_care_schema_check;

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

CREATE TEMPORARY TABLE cc_inspiration_schema_check(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_inspiration_schema_check VALUES(@cc_complete);
DROP TEMPORARY TABLE cc_inspiration_schema_check;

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

CREATE TEMPORARY TABLE cc_storefront_schema_check(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_storefront_schema_check VALUES(@cc_complete);
DROP TEMPORARY TABLE cc_storefront_schema_check;

SET @cc_dispatch_menu=(SELECT COUNT(*) FROM SYS_MENU WHERE MENU_ID='964005');
SET @cc_dispatch_valid=(SELECT COUNT(*) FROM SYS_MENU WHERE MENU_ID='964005'
  AND PARENT_ID='9640' AND COALESCE(URL,'')='' AND PERMS='mall:care:ship' AND TYPE=2);
SET @cc_compatible=@cc_dispatch_menu=@cc_dispatch_valid;
SET @cc_complete=@cc_compatible AND @cc_dispatch_valid=1;

CREATE TEMPORARY TABLE cc_dispatch_schema_check(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_dispatch_schema_check VALUES(@cc_complete);
DROP TEMPORARY TABLE cc_dispatch_schema_check;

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

CREATE TEMPORARY TABLE cc_business_history_schema_check(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_business_history_schema_check VALUES(@cc_complete);
DROP TEMPORARY TABLE cc_business_history_schema_check;

CREATE TEMPORARY TABLE cc_registration_schema_check(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_registration_schema_check VALUES((SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_CUSTOMER_PROFILE' AND COLUMN_NAME='registration_verified'
        AND COLUMN_TYPE='tinyint' AND IS_NULLABLE='NO' AND COLUMN_DEFAULT='0'));
DROP TEMPORARY TABLE cc_registration_schema_check;

SET @cc_material_table = (SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_MATERIAL');
SET @cc_material_valid = (SELECT COUNT(*) FROM information_schema.TABLES t
    WHERE t.TABLE_SCHEMA=DATABASE() AND t.TABLE_NAME='CC_MATERIAL' AND t.ENGINE='InnoDB'
    AND (SELECT COUNT(*) FROM information_schema.COLUMNS c WHERE c.TABLE_SCHEMA=t.TABLE_SCHEMA AND c.TABLE_NAME=t.TABLE_NAME
        AND CONCAT(c.COLUMN_NAME,':',c.COLUMN_TYPE,':',c.IS_NULLABLE) IN (
        'id:bigint:NO','scope_org_no:varchar(10):NO','material_no:varchar(64):NO','component_type:varchar(32):NO',
        'name:varchar(128):NO','unit_price:decimal(13,5):NO','photo_url:varchar(512):YES','physical_json:json:NO',
        'stock:int:NO','warn_at:int:NO','enabled:tinyint:NO','sample:tinyint:NO','revision:int unsigned:NO'))=13
    AND EXISTS(SELECT 1 FROM information_schema.STATISTICS s WHERE s.TABLE_SCHEMA=t.TABLE_SCHEMA AND s.TABLE_NAME=t.TABLE_NAME
        AND s.INDEX_NAME='uk_material_shop_code' AND s.NON_UNIQUE=0 GROUP BY s.INDEX_NAME
        HAVING GROUP_CONCAT(s.COLUMN_NAME ORDER BY s.SEQ_IN_INDEX)='scope_org_no,material_no'));
SET @cc_material_option = (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_COMPONENT_OPTION' AND COLUMN_NAME='material_id');
SET @cc_length_price_valid = EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='CC_COMPONENT_OPTION' AND COLUMN_NAME='price_delta' AND COLUMN_TYPE='decimal(13,5)' AND IS_NULLABLE='NO');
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
SET @cc_complete = @cc_compatible AND @cc_material_valid=1 AND @cc_material_fields=5 AND @cc_length_price_valid
    AND (SELECT COUNT(DISTINCT INDEX_NAME) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND
        ((TABLE_NAME='CC_COMPONENT_OPTION' AND INDEX_NAME='uk_cc_template_material') OR
         (TABLE_NAME='CC_STOCK_LOG' AND INDEX_NAME='ix_cc_material_history')))=2;

CREATE TEMPORARY TABLE cc_material_schema_check(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_material_schema_check VALUES(@cc_complete);
DROP TEMPORARY TABLE cc_material_schema_check;
SET NAMES utf8mb4;

SET @cc_settings_present = EXISTS (
    SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_SERVICE_SETTING'
);
SET @cc_complete = @cc_settings_present
    AND EXISTS(SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_SERVICE_SETTING' AND ENGINE='InnoDB')
    AND (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_SERVICE_SETTING'
        AND CONCAT(COLUMN_NAME,':',COLUMN_TYPE,':',IS_NULLABLE) IN (
        'channel:varchar(24):NO','revision:bigint unsigned:NO','draft:mediumtext:YES',
        'active:mediumtext:YES','previous:mediumtext:YES','active_revision:bigint unsigned:NO',
        'previous_revision:bigint:NO','applied_at:datetime(3):YES')) = 8
    AND (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX)
        FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_SERVICE_SETTING' AND INDEX_NAME='PRIMARY') = 'channel';
SET @cc_complete = COALESCE(@cc_complete, 0);
SET @cc_compatible = NOT @cc_settings_present OR @cc_complete;

CREATE TEMPORARY TABLE cc_service_settings_schema(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_service_settings_schema VALUES(@cc_complete);
DROP TEMPORARY TABLE cc_service_settings_schema;
SET NAMES utf8mb4;

SET @cc_intent_present = EXISTS (
    SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_PURCHASE_INTENT'
);
SET @cc_complete = @cc_intent_present
    AND EXISTS(SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_PURCHASE_INTENT' AND ENGINE='InnoDB')
    AND (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_PURCHASE_INTENT'
        AND CONCAT(COLUMN_NAME,':',COLUMN_TYPE,':',IS_NULLABLE) IN (
        'id:bigint unsigned:NO','scope_org_no:varchar(10):NO','user_id:bigint unsigned:NO',
        'request_key:varchar(80):NO','request_digest:char(64):NO','design_id:bigint unsigned:YES',
        'active_design_id:bigint unsigned:YES','status:varchar(16):NO','revision:int unsigned:NO',
        'contact_phone:varchar(20):NO','goods_name:varchar(255):NO','amount:decimal(12,2):NO',
        'snapshot_json:mediumtext:NO','contact_note:varchar(300):NO','created_at:datetime:NO',
        'updated_at:datetime:NO','contact_source:varchar(8):YES')) = 17
    AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_PURCHASE_INTENT' AND COLUMN_NAME='id' AND EXTRA='auto_increment')
    AND (SELECT COUNT(*) FROM (
        SELECT INDEX_NAME, NON_UNIQUE, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS fields
        FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_PURCHASE_INTENT'
        GROUP BY INDEX_NAME, NON_UNIQUE
    ) indexes_found WHERE (INDEX_NAME='PRIMARY' AND fields='id')
       OR (INDEX_NAME='ux_purchase_intent_request' AND NON_UNIQUE=0 AND fields='user_id,request_key')
       OR (INDEX_NAME='ux_purchase_intent_design' AND NON_UNIQUE=0 AND fields='user_id,active_design_id')
       OR (INDEX_NAME='ix_purchase_intent_queue' AND fields='scope_org_no,status,id')) = 4;
SET @cc_complete = COALESCE(@cc_complete, 0);
SET @cc_compatible = NOT @cc_intent_present OR @cc_complete;

CREATE TEMPORARY TABLE cc_purchase_intent_schema(ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_purchase_intent_schema VALUES(@cc_complete);
DROP TEMPORARY TABLE cc_purchase_intent_schema;

-- 校验当前版本的授权及员工提醒表, 同时覆盖空库基线和已登记的升级安装.
CREATE TEMPORARY TABLE cc_contact_reminder_schema (
    relation VARCHAR(40) NOT NULL PRIMARY KEY,
    ok TINYINT NOT NULL CHECK (ok=1)
);
INSERT INTO cc_contact_reminder_schema
SELECT 'CC_CUSTOM_REQUEST_CONTACT', COALESCE(
    EXISTS(SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_CUSTOM_REQUEST_CONTACT' AND ENGINE='InnoDB')
    AND (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_CUSTOM_REQUEST_CONTACT'
        AND CONCAT(COLUMN_NAME,':',COLUMN_TYPE,':',IS_NULLABLE) IN (
        'request_id:bigint:NO','design_revision:int unsigned:NO',
        'phone:varchar(11):NO','authorized_at:timestamp:NO','contact_source:varchar(8):YES'))=5
    AND (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX)
        FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_CUSTOM_REQUEST_CONTACT' AND INDEX_NAME='PRIMARY')='request_id,design_revision'
    AND EXISTS(SELECT 1 FROM information_schema.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_CUSTOM_REQUEST_CONTACT' AND REFERENCED_TABLE_SCHEMA=DATABASE()
        AND REFERENCED_TABLE_NAME='CC_CUSTOM_REQUEST_DESIGN'
        GROUP BY CONSTRAINT_NAME
        HAVING GROUP_CONCAT(COLUMN_NAME ORDER BY ORDINAL_POSITION)='request_id,design_revision'
            AND GROUP_CONCAT(REFERENCED_COLUMN_NAME ORDER BY ORDINAL_POSITION)='request_id,revision'), 0);
INSERT INTO cc_contact_reminder_schema
SELECT 'CC_STAFF_REMINDER_IGNORE', COALESCE(
    EXISTS(SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_STAFF_REMINDER_IGNORE' AND ENGINE='InnoDB')
    AND (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_STAFF_REMINDER_IGNORE'
        AND CONCAT(COLUMN_NAME,':',COLUMN_TYPE,':',IS_NULLABLE) IN (
        'staff_id:varchar(32):NO','kind:varchar(16):NO','target_id:bigint:NO','business_revision:bigint:NO'))=4
    AND (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX)
        FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_STAFF_REMINDER_IGNORE' AND INDEX_NAME='PRIMARY')='staff_id,kind,target_id', 0);
INSERT INTO cc_contact_reminder_schema
SELECT 'WX_USER.PROFILE_CONTACT_PHONE', EXISTS (
    SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
      AND UPPER(TABLE_NAME)='WX_USER' AND UPPER(COLUMN_NAME)='PROFILE_CONTACT_PHONE'
      AND COLUMN_TYPE='varchar(11)' AND IS_NULLABLE='YES');
DROP TEMPORARY TABLE cc_contact_reminder_schema;
