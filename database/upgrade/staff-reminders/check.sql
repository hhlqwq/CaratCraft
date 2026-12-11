SET @cc_compatible = 1;
SET @cc_complete = (SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_STAFF_REMINDER_IGNORE'
        AND COLUMN_NAME IN ('staff_id','kind','target_id','business_revision') AND IS_NULLABLE='NO')=4
    AND (SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE
        WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_STAFF_REMINDER_IGNORE'
            AND CONSTRAINT_NAME='PRIMARY' AND COLUMN_NAME IN ('staff_id','kind','target_id'))=3;
