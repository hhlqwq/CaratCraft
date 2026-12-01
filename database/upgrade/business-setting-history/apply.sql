CREATE TABLE IF NOT EXISTS CC_BUSINESS_SETTING_HISTORY (
    scope_org_no VARCHAR(10) NOT NULL,
    setting_key VARCHAR(16) NOT NULL,
    revision INT UNSIGNED NOT NULL,
    content_json JSON NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (scope_org_no,setting_key,revision)
) ENGINE=InnoDB;
