CREATE TABLE IF NOT EXISTS CC_STAFF_REMINDER_IGNORE (
    staff_id VARCHAR(32) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    target_id BIGINT NOT NULL,
    business_revision BIGINT NOT NULL,
    PRIMARY KEY (staff_id, kind, target_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
