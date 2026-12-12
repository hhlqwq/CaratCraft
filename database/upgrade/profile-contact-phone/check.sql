-- 核对账号联系号码为独立可空列, 保留原微信或短信验证号码.
SET @cc_profile_phone_present = EXISTS (
    SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
      AND UPPER(TABLE_NAME)='WX_USER' AND UPPER(COLUMN_NAME)='PROFILE_CONTACT_PHONE');
SET @cc_compatible = EXISTS (
    SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
      AND UPPER(TABLE_NAME)='WX_USER' AND ENGINE='InnoDB')
    AND NOT EXISTS (
    SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
      AND UPPER(TABLE_NAME)='WX_USER' AND UPPER(COLUMN_NAME)='PROFILE_CONTACT_PHONE'
      AND (COLUMN_TYPE<>'varchar(11)' OR IS_NULLABLE<>'YES'));
SET @cc_complete = @cc_compatible AND @cc_profile_phone_present;
