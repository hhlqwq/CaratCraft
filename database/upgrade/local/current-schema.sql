SET NAMES utf8mb4;

-- 当前应用版本依赖的结构. 后续版本按新契约维护此文件, 历史迁移SQL保持不可变.
SELECT 'current schema: cc_goods_question and mall_comment.staff_reply';
SET @cc_question_ok = EXISTS (
    SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'cc_goods_question'
      AND ENGINE = 'InnoDB' AND TABLE_COLLATION = 'utf8mb4_unicode_ci'
) AND (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'cc_goods_question'
      AND (
          (COLUMN_NAME = 'id' AND COLUMN_TYPE = 'bigint' AND IS_NULLABLE = 'NO' AND EXTRA = 'auto_increment')
          OR (COLUMN_NAME = 'goods_id' AND COLUMN_TYPE = 'int' AND IS_NULLABLE = 'NO')
          OR (COLUMN_NAME = 'user_id' AND COLUMN_TYPE = 'int unsigned' AND IS_NULLABLE = 'NO')
          OR (COLUMN_NAME = 'question' AND COLUMN_TYPE = 'varchar(500)' AND IS_NULLABLE = 'NO')
          OR (COLUMN_NAME = 'answer' AND COLUMN_TYPE = 'varchar(1000)' AND IS_NULLABLE = 'YES')
          OR (COLUMN_NAME = 'status' AND COLUMN_TYPE = 'varchar(12)' AND IS_NULLABLE = 'NO' AND COLUMN_DEFAULT = 'PENDING')
          OR (COLUMN_NAME = 'create_time' AND COLUMN_TYPE = 'datetime' AND IS_NULLABLE = 'NO' AND COLUMN_DEFAULT = 'CURRENT_TIMESTAMP')
          OR (COLUMN_NAME = 'update_time' AND COLUMN_TYPE = 'datetime' AND IS_NULLABLE = 'NO'
              AND COLUMN_DEFAULT = 'CURRENT_TIMESTAMP' AND EXTRA LIKE '%on update CURRENT_TIMESTAMP%')
      )
) = 8 AND (
    SELECT COUNT(*) FROM (
        SELECT INDEX_NAME, GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) AS columns_in_order
        FROM information_schema.STATISTICS
        WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'cc_goods_question'
        GROUP BY INDEX_NAME
    ) indexes_found
    WHERE (INDEX_NAME = 'PRIMARY' AND columns_in_order = 'id')
       OR (INDEX_NAME = 'ix_goods_question_public' AND columns_in_order = 'goods_id,status,id')
       OR (INDEX_NAME = 'ix_goods_question_user' AND columns_in_order = 'user_id,create_time')
) = 3;

SET @cc_reply_ok = EXISTS (
    SELECT 1 FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'mall_comment' AND COLUMN_NAME = 'staff_reply'
      AND COLUMN_TYPE = 'varchar(1000)' AND IS_NULLABLE = 'YES' AND COLUMN_DEFAULT IS NULL
);

CREATE TEMPORARY TABLE cc_current_schema_check (ok TINYINT NOT NULL CHECK (ok = 1));
INSERT INTO cc_current_schema_check
SELECT @cc_question_ok AND @cc_reply_ok AND EXISTS(
    SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA = DATABASE() AND LOWER(TABLE_NAME) = 'mall_comment' AND ENGINE = 'InnoDB'
);

-- 当前平台审计契约, 不重检历史迁移的旧结构.
CREATE TEMPORARY TABLE cc_platform_schema_check (ok TINYINT NOT NULL CHECK (ok=1));
INSERT INTO cc_platform_schema_check SELECT (EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='actor_id' AND COLUMN_TYPE='varchar(32)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='actor_type' AND COLUMN_TYPE='varchar(16)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='module' AND COLUMN_TYPE='varchar(50)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='operation_type' AND COLUMN_TYPE='varchar(32)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='target_id' AND COLUMN_TYPE='varchar(128)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='result' AND COLUMN_TYPE='varchar(16)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='summary' AND COLUMN_TYPE='varchar(1000)' AND IS_NULLABLE='YES') AND EXISTS(SELECT 1 FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND COLUMN_NAME='error_code' AND COLUMN_TYPE='varchar(40)' AND IS_NULLABLE='YES'));

-- 当前日志查询及归档所需索引.
SET NAMES utf8mb4;
-- 新增查询及批量归档索引, 同名异构索引必须停止.
SET @cc_log_index_0 = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND INDEX_NAME='ix_log_time_id');
SET @cc_log_index_0_ok = COALESCE(@cc_log_index_0='CREATE_TIME,ID',0);
SET @cc_log_index_1 = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND INDEX_NAME='ix_log_actor_time');
SET @cc_log_index_1_ok = COALESCE(@cc_log_index_1='USER_NAME,CREATE_TIME',0);
SET @cc_log_index_2 = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND INDEX_NAME='ix_log_module_time');
SET @cc_log_index_2_ok = COALESCE(@cc_log_index_2='module,CREATE_TIME',0);
SET @cc_log_index_3 = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND INDEX_NAME='ix_log_result_time');
SET @cc_log_index_3_ok = COALESCE(@cc_log_index_3='result,CREATE_TIME',0);
SET @cc_log_index_4 = (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX) FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='SYS_LOG' AND INDEX_NAME='ix_log_scope_time');
SET @cc_log_index_4_ok = COALESCE(@cc_log_index_4='SCOPE_ORG_NO,CREATE_TIME',0);
SET @cc_compatible = (@cc_log_index_0 IS NULL OR @cc_log_index_0_ok) AND (@cc_log_index_1 IS NULL OR @cc_log_index_1_ok) AND (@cc_log_index_2 IS NULL OR @cc_log_index_2_ok) AND (@cc_log_index_3 IS NULL OR @cc_log_index_3_ok) AND (@cc_log_index_4 IS NULL OR @cc_log_index_4_ok);
SET @cc_complete = @cc_log_index_0_ok AND @cc_log_index_1_ok AND @cc_log_index_2_ok AND @cc_log_index_3_ok AND @cc_log_index_4_ok;
CREATE TEMPORARY TABLE cc_log_indexes_check (ok TINYINT NOT NULL CHECK(ok=1));
INSERT INTO cc_log_indexes_check VALUES(@cc_complete);

-- 当前材料视觉资源契约.
SET NAMES utf8mb4;

SET @cc_visual_present = EXISTS (
    SELECT 1 FROM information_schema.TABLES
    WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='CC_MATERIAL_VISUAL_REVISION'
);
SET @cc_complete = @cc_visual_present
    AND EXISTS(SELECT 1 FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_MATERIAL_VISUAL_REVISION' AND ENGINE='InnoDB')
    AND (SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_MATERIAL_VISUAL_REVISION' AND IS_NULLABLE='NO'
        AND ((COLUMN_NAME='option_id' AND COLUMN_TYPE='bigint')
            OR (COLUMN_NAME='revision' AND COLUMN_TYPE='int unsigned')
            OR (COLUMN_NAME='resource_json' AND DATA_TYPE='json')
            OR (COLUMN_NAME='created_at' AND DATA_TYPE='datetime'
                AND UPPER(COLUMN_DEFAULT)='CURRENT_TIMESTAMP'))) = 4
    AND (SELECT GROUP_CONCAT(COLUMN_NAME ORDER BY SEQ_IN_INDEX)
        FROM information_schema.STATISTICS WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_MATERIAL_VISUAL_REVISION' AND INDEX_NAME='PRIMARY') = 'option_id,revision'
    AND EXISTS(SELECT 1 FROM information_schema.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA=DATABASE()
        AND TABLE_NAME='CC_MATERIAL_VISUAL_REVISION' AND COLUMN_NAME='option_id'
        AND REFERENCED_TABLE_SCHEMA=DATABASE() AND REFERENCED_TABLE_NAME='CC_COMPONENT_OPTION'
        AND REFERENCED_COLUMN_NAME='id');
SET @cc_complete = COALESCE(@cc_complete,0);
SET @cc_compatible = NOT @cc_visual_present OR @cc_complete;
CREATE TEMPORARY TABLE cc_visual_schema_check (ok TINYINT NOT NULL CHECK (ok=1));
INSERT INTO cc_visual_schema_check VALUES (@cc_complete);
