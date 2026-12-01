SET NAMES utf8mb4;

SET @cc_registration_table=(SELECT COUNT(*) FROM information_schema.TABLES
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_CUSTOMER_PROFILE');
SET @cc_registration_column=(SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_CUSTOMER_PROFILE' AND COLUMN_NAME='registration_verified');
SET @cc_registration_valid=(SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_CUSTOMER_PROFILE' AND COLUMN_NAME='registration_verified'
        AND COLUMN_TYPE='tinyint' AND IS_NULLABLE='NO' AND COLUMN_DEFAULT='0');
-- 兼容基线预检时先前迁移尚未创建客户档案表.
SET @cc_compatible=@cc_registration_column=@cc_registration_valid;
SET @cc_complete=@cc_compatible AND @cc_registration_table=1 AND @cc_registration_valid=1;
