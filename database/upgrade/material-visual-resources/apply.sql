SET NAMES utf8mb4;

-- 资源版本独立保存, 不回填现有选项, 不写历史快照.
CREATE TABLE IF NOT EXISTS CC_MATERIAL_VISUAL_REVISION (
    option_id BIGINT NOT NULL,
    revision INT UNSIGNED NOT NULL,
    resource_json JSON NOT NULL,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (option_id, revision),
    CONSTRAINT fk_visual_revision_option FOREIGN KEY (option_id) REFERENCES CC_COMPONENT_OPTION(id)
) ENGINE=InnoDB;
