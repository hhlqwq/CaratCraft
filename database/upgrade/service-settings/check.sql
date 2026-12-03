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
