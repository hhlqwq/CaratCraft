-- 部分执行后只补缺失列, 不更新原号码与订单.
SET @cc_contact_source_ddl = IF(@cc_contact_source_present, 'SELECT 1',
    'ALTER TABLE CC_CUSTOM_REQUEST_CONTACT ADD contact_source VARCHAR(8) NULL');
PREPARE cc_contact_source_stmt FROM @cc_contact_source_ddl;
EXECUTE cc_contact_source_stmt;
DEALLOCATE PREPARE cc_contact_source_stmt;

SET @cc_intent_source_ddl = IF(@cc_intent_source_present, 'SELECT 1',
    'ALTER TABLE CC_PURCHASE_INTENT ADD contact_source VARCHAR(8) NULL');
PREPARE cc_intent_source_stmt FROM @cc_intent_source_ddl;
EXECUTE cc_intent_source_stmt;
DEALLOCATE PREPARE cc_intent_source_stmt;
