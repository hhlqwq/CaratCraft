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
