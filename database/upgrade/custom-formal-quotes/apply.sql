SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS CC_CUSTOM_REQUEST (
    id BIGINT NOT NULL AUTO_INCREMENT,
    snapshot_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    goods_id INT NOT NULL,
    scope_org_no VARCHAR(10) NOT NULL,
    status VARCHAR(20) NOT NULL,
    revision INT UNSIGNED NOT NULL,
    design_revision INT UNSIGNED NOT NULL,
    quote_version INT UNSIGNED NOT NULL DEFAULT 0,
    order_id INT NULL,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY uk_request_snapshot (snapshot_id),
    UNIQUE KEY uk_request_order (order_id),
    KEY ix_request_shop (scope_org_no,status,id),
    KEY ix_request_customer (user_id,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS CC_CUSTOM_REQUEST_DESIGN (
    request_id BIGINT NOT NULL,
    revision INT UNSIGNED NOT NULL,
    snapshot_version BIGINT NOT NULL,
    configuration_json JSON NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (request_id,revision),
    CONSTRAINT fk_request_design FOREIGN KEY (request_id) REFERENCES CC_CUSTOM_REQUEST(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS CC_CUSTOM_FORMAL_QUOTE (
    request_id BIGINT NOT NULL,
    version INT UNSIGNED NOT NULL,
    design_revision INT UNSIGNED NOT NULL,
    details_json JSON NOT NULL,
    amount DECIMAL(10,2) NOT NULL,
    expires_at DATETIME NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (request_id,version),
    CONSTRAINT fk_formal_quote_request FOREIGN KEY (request_id) REFERENCES CC_CUSTOM_REQUEST(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS CC_CUSTOM_REQUEST_EVENT (
    request_id BIGINT NOT NULL,
    revision INT UNSIGNED NOT NULL,
    action VARCHAR(24) NOT NULL,
    customer_visible TINYINT NOT NULL DEFAULT 1,
    note VARCHAR(500) NOT NULL DEFAULT '',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (request_id,revision),
    CONSTRAINT fk_request_event FOREIGN KEY (request_id) REFERENCES CC_CUSTOM_REQUEST(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

INSERT INTO SYS_MENU(MENU_ID,PARENT_ID,NAME,URL,PERMS,TYPE,ICON,ORDER_NUM) VALUES
('9630','0','定制申请与报价','custom/requests','custom:request:list',1,'diamond',51),
('963001','9630','审核定制申请',NULL,'custom:request:review',2,NULL,1),
('963002','9630','发布正式报价',NULL,'custom:request:quote',2,NULL,2)
ON DUPLICATE KEY UPDATE MENU_ID=MENU_ID;
