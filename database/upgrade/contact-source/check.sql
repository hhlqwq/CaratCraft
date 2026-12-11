-- 联系来源可为空, 以便保留未登记来源的历史号码.
SET @cc_contact_source_present = EXISTS(
    SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
      AND TABLE_NAME='CC_CUSTOM_REQUEST_CONTACT' AND COLUMN_NAME='contact_source');
SET @cc_intent_source_present = EXISTS(
    SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
      AND TABLE_NAME='CC_PURCHASE_INTENT' AND COLUMN_NAME='contact_source');
SET @cc_compatible = (SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('CC_CUSTOM_REQUEST_CONTACT','CC_PURCHASE_INTENT')
      AND ENGINE='InnoDB') = 2
    AND NOT EXISTS(SELECT 1 FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('CC_CUSTOM_REQUEST_CONTACT','CC_PURCHASE_INTENT')
          AND COLUMN_NAME='contact_source' AND (COLUMN_TYPE<>'varchar(8)' OR IS_NULLABLE<>'YES'));
SET @cc_complete = @cc_compatible AND @cc_contact_source_present AND @cc_intent_source_present;
