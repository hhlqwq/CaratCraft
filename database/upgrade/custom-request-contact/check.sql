SET @cc_compatible = EXISTS(SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_CUSTOM_REQUEST_DESIGN');
SET @cc_complete = EXISTS(SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_CUSTOM_REQUEST_CONTACT'
        AND COLUMN_NAME='phone' AND COLUMN_TYPE='varchar(11)' AND IS_NULLABLE='NO')
    AND (SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE
        WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_CUSTOM_REQUEST_CONTACT'
            AND ((CONSTRAINT_NAME='PRIMARY' AND COLUMN_NAME IN ('request_id','design_revision'))
                OR (CONSTRAINT_NAME='fk_cc_request_contact_design'
                    AND REFERENCED_TABLE_NAME='CC_CUSTOM_REQUEST_DESIGN'
                    AND ((COLUMN_NAME='request_id' AND REFERENCED_COLUMN_NAME='request_id')
                        OR (COLUMN_NAME='design_revision' AND REFERENCED_COLUMN_NAME='revision')))))=4;
