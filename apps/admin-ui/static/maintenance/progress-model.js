export const activeTaskKey = 'caratcraft.upgrade-task.active';

/** 仅当前标签发起并跟踪的任务成功时刷新后台, 历史或其他任务只展示状态. */
export function shouldRefreshConsole(job, activeId) {
    return Boolean(activeId && activeId === job?.id && job.status === 'SUCCEEDED');
}

const labels = {
    WAITING: '等待上传',
    UPLOADING: '正在接收发行包',
    VALIDATING: '正在校验',
    VALIDATED: '校验通过，等待确认',
    VALIDATION_FAILED: '校验未通过',
    RECEIVING: '接收发行包',
    CHECK_FORMAT: '检查发行包格式',
    CHECK_SIGNATURE: '验证发行签名',
    CHECK_ARCHITECTURE: '核对镜像架构',
    CHECK_CONTRACT: '核对部署契约',
    CHECK_INTEGRITY: '核对文件完整性',
    CHECK_VERSION: '核对当前与目标版本',
    CHECK_SERVICES: '核对服务、结构与磁盘空间',
    QUEUED: '等待执行',
    PREPARING: '准备升级任务',
    LOADING_IMAGES: '加载新版镜像',
    STOPPING_APPLICATIONS: '暂停业务服务',
    BACKING_UP: '备份数据库',
    BACKING_UP_UPLOADS: '备份上传文件',
    MIGRATING: '执行数据库增量迁移',
    DEPLOYING: '部署新版容器',
    STARTING_SERVICES: '启动服务',
    VERIFYING: '核对版本和健康状态',
    RUNNING: '执行中',
    SUCCEEDED: '升级成功',
    FAILED_RECOVERED: '升级失败，原环境已恢复',
    FAILED: '升级未完成',
    RECOVERY_QUEUED: '已提交恢复请求',
    CHECKING_RESTORE: '核对恢复条件和备份完整性',
    RESTORING: '暂停应用并准备恢复',
    RESTORING_DATABASE: '恢复数据库',
    RESTORING_UPLOADS: '恢复上传文件',
    RESTORING_SERVICES: '启动原版本服务',
    VERIFYING_RESTORE: '检查恢复后的健康状态',
    RESTORED: '恢复成功',
    RECOVERY_FAILED: '恢复失败，需人工处理',
    WORKER_START_FAILED: '工作进程未能启动',
    WORKER_INTERRUPTED: '工作进程中断',
};

export const upgradeSteps = [
    'PREPARING',
    'LOADING_IMAGES',
    'STOPPING_APPLICATIONS',
    'BACKING_UP',
    'BACKING_UP_UPLOADS',
    'MIGRATING',
    'DEPLOYING',
    'STARTING_SERVICES',
    'VERIFYING',
    'SUCCEEDED',
];

export const recoverySteps = [
    'CHECKING_RESTORE',
    'RESTORING',
    'RESTORING_DATABASE',
    'RESTORING_UPLOADS',
    'RESTORING_SERVICES',
    'VERIFYING_RESTORE',
    'RESTORED',
];

/** 进度页和后台弹窗共享实际阶段的中文名称. */
export function progressLabel(value) {
    return labels[value] || '状态待确认';
}

/** 将后端的已知阶段名转成中文, 其余安全说明原样显示. */
export function progressMessage(value) {
    return String(value || '').replace(/[A-Z][A-Z_]{2,}/g, (word) => labels[word] || word);
}

/** 展示实际阶段及状态, 译名相同时只保留一次. */
export function stageText(stage, status, recoveryRequired = false) {
    const phase = progressLabel(stage);
    const state = recoveryRequired ? '需要人工恢复' : progressLabel(status);
    return phase === state ? state : phase + ' · ' + state;
}

/** 按实际阶段开始结束时间计算已耗时, 未结束阶段使用当前时钟. */
export function elapsed(start, end) {
    const seconds = Math.max(
        0,
        Math.floor(((end ? Date.parse(end) : Date.now()) - Date.parse(start)) / 1000)
    );
    return Number.isFinite(seconds)
        ? Math.floor(seconds / 60) + ' 分 ' + (seconds % 60) + ' 秒'
        : '待采集';
}

/** 日期使用浏览器本地时区, 包含时分秒. */
export function eventTime(value) {
    return value ? new Date(value).toLocaleString('zh-CN', {hour12: false}) : '—';
}

/** 按下一实际事件结束前一阶段, 区分失败中断与已完成阶段. */
export function timeline(job) {
    const events = job?.events || [];
    return events.map((event, index) => {
        const next = events[index + 1];
        const terminal = [
            'SUCCEEDED',
            'FAILED',
            'FAILED_RECOVERED',
            'RESTORED',
            'VALIDATION_FAILED',
        ].includes(event.status);
        const end = next?.time || (terminal || event.status === 'VALIDATED' ? event.time : null);
        const failed =
            ['FAILED', 'FAILED_RECOVERED', 'VALIDATION_FAILED'].includes(event.status) ||
            ['FAILED', 'VALIDATION_FAILED', 'FAILED_RECOVERED'].includes(next?.status) ||
            next?.stage === 'CHECKING_RESTORE';
        return {...event, end, failed, duration: elapsed(event.time, end)};
    });
}
