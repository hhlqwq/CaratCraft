-- 已补齐时重复执行不会更改任何顾客数据.
SET @cc_profile_phone_ddl = IF(@cc_profile_phone_present, 'SELECT 1',
    'ALTER TABLE WX_USER ADD PROFILE_CONTACT_PHONE VARCHAR(11) NULL');
PREPARE cc_profile_phone_stmt FROM @cc_profile_phone_ddl;
EXECUTE cc_profile_phone_stmt;
DEALLOCATE PREPARE cc_profile_phone_stmt;
