SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS CC_STOREFRONT_SETTING (
    scope_org_no VARCHAR(10) NOT NULL,
    section VARCHAR(16) NOT NULL,
    revision INT UNSIGNED NOT NULL,
    content_json JSON NOT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (scope_org_no,section)
) ENGINE=InnoDB;

INSERT INTO CC_LEGAL_HEAD(kind,revision,published_version) VALUES ('CUSTOM_PURCHASE',0,0)
ON DUPLICATE KEY UPDATE kind=kind;

INSERT INTO SYS_MENU(MENU_ID,PARENT_ID,NAME,URL,PERMS,TYPE,ICON,ORDER_NUM) VALUES
('9650','0','店铺与首页设置','merchant/storefront','merchant:storefront:list',1,'studio-settings',47),
('965001','9650','维护店铺与首页装修',NULL,'merchant:storefront:publish',2,NULL,1),
('965002','9650','更新配送及业务规则',NULL,'merchant:delivery:update',2,NULL,2),
('965003','9650','查看支付配置状态',NULL,'merchant:payment:status',2,NULL,3)
ON DUPLICATE KEY UPDATE MENU_ID=MENU_ID;
