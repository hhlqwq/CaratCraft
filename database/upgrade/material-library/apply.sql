SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS CC_MATERIAL (
    id BIGINT NOT NULL AUTO_INCREMENT,
    scope_org_no VARCHAR(10) NOT NULL,
    material_no VARCHAR(64) NOT NULL,
    component_type VARCHAR(32) NOT NULL,
    name VARCHAR(128) NOT NULL,
    unit_price DECIMAL(10,2) NOT NULL DEFAULT 0,
    photo_url VARCHAR(512) NULL,
    physical_json JSON NOT NULL,
    stock INT NOT NULL DEFAULT 0,
    warn_at INT NOT NULL DEFAULT 0,
    enabled TINYINT NOT NULL DEFAULT 0,
    sample TINYINT NOT NULL DEFAULT 0,
    revision INT UNSIGNED NOT NULL DEFAULT 1,
    PRIMARY KEY (id),
    UNIQUE KEY uk_material_shop_code (scope_org_no,material_no),
    KEY ix_material_shop_type (scope_org_no,component_type,enabled,id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

SET @cc_ddl=IF(@cc_material_option=0,'ALTER TABLE CC_COMPONENT_OPTION ADD COLUMN material_id BIGINT NULL','DO 0');
PREPARE cc_material_change FROM @cc_ddl;
EXECUTE cc_material_change;
DEALLOCATE PREPARE cc_material_change;
SET @cc_ddl=IF(@cc_material_log=0,'ALTER TABLE CC_STOCK_LOG ADD COLUMN material_id BIGINT NULL','DO 0');
PREPARE cc_material_change FROM @cc_ddl;
EXECUTE cc_material_change;
DEALLOCATE PREPARE cc_material_change;
SET @cc_ddl=IF(@cc_material_preset=0,'ALTER TABLE CC_CUSTOM_PRODUCT ADD COLUMN preset_json JSON NULL','DO 0');
PREPARE cc_material_change FROM @cc_ddl;
EXECUTE cc_material_change;
DEALLOCATE PREPARE cc_material_change;
SET @cc_ddl=IF(@cc_material_managed=0,'ALTER TABLE CC_CUSTOM_PRODUCT ADD COLUMN managed TINYINT NOT NULL DEFAULT 0','DO 0');
PREPARE cc_material_change FROM @cc_ddl;
EXECUTE cc_material_change;
DEALLOCATE PREPARE cc_material_change;
SET @cc_ddl=IF(@cc_material_sample_goods=0,'ALTER TABLE mall_goods ADD COLUMN reference_sample TINYINT NOT NULL DEFAULT 0','DO 0');
PREPARE cc_material_change FROM @cc_ddl;
EXECUTE cc_material_change;
DEALLOCATE PREPARE cc_material_change;
SET @cc_ddl=IF(EXISTS(SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='CC_COMPONENT_OPTION' AND INDEX_NAME='uk_cc_template_material'),'DO 0',
    'ALTER TABLE CC_COMPONENT_OPTION ADD UNIQUE KEY uk_cc_template_material (goods_id,material_id)');
PREPARE cc_material_change FROM @cc_ddl;
EXECUTE cc_material_change;
DEALLOCATE PREPARE cc_material_change;
SET @cc_ddl=IF(EXISTS(SELECT 1 FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
    AND TABLE_NAME='CC_STOCK_LOG' AND INDEX_NAME='ix_cc_material_history'),'DO 0',
    'ALTER TABLE CC_STOCK_LOG ADD KEY ix_cc_material_history (material_id,id)');
PREPARE cc_material_change FROM @cc_ddl;
EXECUTE cc_material_change;
DEALLOCATE PREPARE cc_material_change;
