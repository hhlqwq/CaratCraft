SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS CC_PURCHASE_INTENT (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    scope_org_no VARCHAR(10) NOT NULL,
    user_id BIGINT UNSIGNED NOT NULL,
    request_key VARCHAR(80) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    design_id BIGINT UNSIGNED NULL,
    active_design_id BIGINT UNSIGNED NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'PENDING',
    revision INT UNSIGNED NOT NULL DEFAULT 1,
    contact_phone VARCHAR(20) NOT NULL,
    goods_name VARCHAR(255) NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    snapshot_json MEDIUMTEXT NOT NULL,
    contact_note VARCHAR(300) NOT NULL DEFAULT '',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id),
    UNIQUE KEY ux_purchase_intent_request (user_id, request_key),
    UNIQUE KEY ux_purchase_intent_design (user_id, active_design_id),
    KEY ix_purchase_intent_queue (scope_org_no, status, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
