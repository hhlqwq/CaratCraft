SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS CC_AFTER_CARE (
    id BIGINT NOT NULL AUTO_INCREMENT,
    scope_org_no VARCHAR(10) NOT NULL,
    customer_id BIGINT NULL,
    original_order_id INT NULL,
    service_order_id INT NULL,
    kind VARCHAR(12) NOT NULL,
    status VARCHAR(24) NOT NULL,
    subject VARCHAR(100) NOT NULL,
    problem VARCHAR(500) NOT NULL,
    revision INT UNSIGNED NOT NULL DEFAULT 1,
    quality_problem TINYINT NULL,
    offer_json JSON NULL,
    keep_old_parts TINYINT NOT NULL DEFAULT 1,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_care_service_order (service_order_id),
    KEY ix_care_shop (scope_org_no,status,id),
    KEY ix_care_customer (customer_id,id),
    KEY ix_care_original (original_order_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS CC_AFTER_CARE_EVENT (
    care_id BIGINT NOT NULL,
    revision INT UNSIGNED NOT NULL,
    action VARCHAR(24) NOT NULL,
    details_json JSON NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (care_id,revision),
    CONSTRAINT fk_after_care_event FOREIGN KEY (care_id) REFERENCES CC_AFTER_CARE(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS CC_AFTER_CARE_POLICY (
    scope_org_no VARCHAR(10) NOT NULL,
    warranty_days INT UNSIGNED NOT NULL,
    start_basis VARCHAR(16) NULL,
    version INT UNSIGNED NOT NULL,
    PRIMARY KEY (scope_org_no)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS CC_AFTER_CARE_PHOTO (
    id BIGINT NOT NULL AUTO_INCREMENT,
    care_id BIGINT NOT NULL,
    content MEDIUMBLOB NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    KEY ix_care_photo (care_id,id),
    CONSTRAINT fk_after_care_photo FOREIGN KEY (care_id) REFERENCES CC_AFTER_CARE(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO SYS_MENU(MENU_ID,PARENT_ID,NAME,URL,PERMS,TYPE,ICON,ORDER_NUM) VALUES
('9640','0','维修与改款','mall/aftercare','mall:care:list',1,'studio-support',46),
('964001','9640','登记和处理维修改款',NULL,'mall:care:process',2,NULL,1),
('964002','9640','发布维修改款报价',NULL,'mall:care:quote',2,NULL,2),
('964003','9640','验收维修改款质量',NULL,'mall:care:quality',2,NULL,3),
('964004','9640','维护维修规则',NULL,'mall:care:policy',2,NULL,4)
ON DUPLICATE KEY UPDATE MENU_ID=MENU_ID;
