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
        'updated_at:datetime:NO')) = 16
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
