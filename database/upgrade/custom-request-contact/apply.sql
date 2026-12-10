CREATE TABLE IF NOT EXISTS CC_CUSTOM_REQUEST_CONTACT (
    request_id BIGINT NOT NULL,
    design_revision INT UNSIGNED NOT NULL,
    phone VARCHAR(11) NOT NULL,
    authorized_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (request_id, design_revision),
    CONSTRAINT fk_cc_request_contact_design FOREIGN KEY (request_id, design_revision)
        REFERENCES CC_CUSTOM_REQUEST_DESIGN (request_id, revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
