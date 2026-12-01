SET NAMES utf8mb4;

SET @cc_registration_ddl=IF(@cc_registration_column=0,
    'ALTER TABLE CC_CUSTOMER_PROFILE ADD COLUMN registration_verified TINYINT NOT NULL DEFAULT 0 AFTER registered_at',
    'DO 0');
PREPARE cc_registration_source FROM @cc_registration_ddl;
EXECUTE cc_registration_source;
DEALLOCATE PREPARE cc_registration_source;
