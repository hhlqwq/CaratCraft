SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS CC_CUSTOMER_TIER (
    id BIGINT NOT NULL AUTO_INCREMENT,
    scope_org_no VARCHAR(10) NOT NULL,
    name VARCHAR(48) NOT NULL,
    benefits VARCHAR(600) NOT NULL DEFAULT '',
    enabled TINYINT NOT NULL DEFAULT 1,
    version INT UNSIGNED NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_customer_tier_name (scope_org_no,name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS CC_CUSTOMER_PROFILE (
    scope_org_no VARCHAR(10) NOT NULL,
    user_id MEDIUMINT UNSIGNED NOT NULL,
    registered_at DATETIME NULL,
    tier_id BIGINT NULL,
    tags JSON NULL,
    note VARCHAR(500) NOT NULL DEFAULT '',
    version INT UNSIGNED NOT NULL DEFAULT 1,
    PRIMARY KEY (scope_org_no,user_id),
    KEY ix_customer_registration (scope_org_no,registered_at,user_id),
    CONSTRAINT fk_customer_profile_user FOREIGN KEY (user_id) REFERENCES WX_USER(ID)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS CC_CUSTOMER_ACTIVE_DAY (
    scope_org_no VARCHAR(10) NOT NULL,
    activity_day DATE NOT NULL,
    user_id MEDIUMINT UNSIGNED NOT NULL,
    PRIMARY KEY (scope_org_no,activity_day,user_id),
    CONSTRAINT fk_customer_active_user FOREIGN KEY (user_id) REFERENCES WX_USER(ID)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

-- 新权限节点不写入角色和账号授权关系.
INSERT INTO SYS_MENU (MENU_ID,PARENT_ID,NAME,URL,PERMS,TYPE,ICON,ORDER_NUM) VALUES
('9600','0','客户档案','mall/customers','mall:customer:list',1,'studio-user',48),
('960001','9600','查看客户详情',NULL,'mall:customer:info',2,NULL,1),
('960002','9600','编辑客户档案',NULL,'mall:customer:update',2,NULL,2),
('960003','9600','发放会员优惠券',NULL,'mall:customer:coupon:issue',2,NULL,3),
('9610','0','会员等级','mall/customer-tiers','mall:customer-tier:list',1,'studio-user',49),
('961001','9610','维护会员等级',NULL,'mall:customer-tier:save',2,NULL,1),
('9620','0','经营概览','mall/merchant-insights','mall:dashboard:metrics',1,'studio-home',50)
ON DUPLICATE KEY UPDATE MENU_ID=MENU_ID;

SET @cc_ddl = IF(@cc_ix_order_scope_paid IS NULL,
    'ALTER TABLE mall_order ADD INDEX ix_order_scope_paid (scope_org_no,pay_time,user_id)', 'DO 0');
PREPARE cc_add_customer_index FROM @cc_ddl;
EXECUTE cc_add_customer_index;
DEALLOCATE PREPARE cc_add_customer_index;

SET @cc_ddl = IF(@cc_ix_order_scope_added IS NULL,
    'ALTER TABLE mall_order ADD INDEX ix_order_scope_added (scope_org_no,add_time,user_id)', 'DO 0');
PREPARE cc_add_customer_index FROM @cc_ddl;
EXECUTE cc_add_customer_index;
DEALLOCATE PREPARE cc_add_customer_index;

SET @cc_ddl = IF(@cc_ix_order_customer_paid IS NULL,
    'ALTER TABLE mall_order ADD INDEX ix_order_customer_paid (scope_org_no,user_id,pay_time)', 'DO 0');
PREPARE cc_add_customer_index FROM @cc_ddl;
EXECUTE cc_add_customer_index;
DEALLOCATE PREPARE cc_add_customer_index;
