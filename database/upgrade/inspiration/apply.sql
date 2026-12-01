SET NAMES utf8mb4;

CREATE TABLE IF NOT EXISTS CC_INSPIRATION_FEATURE (
    post_id BIGINT NOT NULL,
    goods_id INT NULL,
    official TINYINT NOT NULL DEFAULT 0,
    recommend_rank INT NOT NULL DEFAULT 0,
    PRIMARY KEY (post_id),
    CONSTRAINT fk_inspiration_feature FOREIGN KEY (post_id) REFERENCES CC_COMMUNITY_POST(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS CC_INSPIRATION_MARK (
    post_id BIGINT NOT NULL,
    customer_id BIGINT NOT NULL,
    action VARCHAR(16) NOT NULL,
    last_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (post_id,customer_id,action),
    KEY ix_inspiration_customer (customer_id,action,last_at),
    CONSTRAINT fk_inspiration_mark FOREIGN KEY (post_id) REFERENCES CC_COMMUNITY_POST(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS CC_INSPIRATION_LINK (
    entity_kind VARCHAR(12) NOT NULL,
    entity_id BIGINT NOT NULL,
    post_id BIGINT NOT NULL,
    PRIMARY KEY (entity_kind,entity_id),
    KEY ix_inspiration_link (post_id,entity_kind),
    CONSTRAINT fk_inspiration_link FOREIGN KEY (post_id) REFERENCES CC_COMMUNITY_POST(id)
) ENGINE=InnoDB;

INSERT INTO SYS_MENU(MENU_ID,PARENT_ID,NAME,URL,PERMS,TYPE,ICON,ORDER_NUM) VALUES
('9301','0','作品推荐与转化','community/inspiration','community:inspiration:list',1,'studio-community',46),
('930101','9301','推荐灵感与关联商品',NULL,'community:inspiration:curate',2,NULL,1),
('930102','9301','发布官方作品',NULL,'community:inspiration:publish',2,NULL,2)
ON DUPLICATE KEY UPDATE MENU_ID=MENU_ID;
