import {ref, onMounted, onBeforeUnmount} from 'vue';
import http from './httpRequest';

const serviceNames = {
    mysql: '业务数据库',
    redis: '缓存服务',
    'platform-admin': '管理后台服务',
    'platform-api': '小程序接口服务',
    nginx: '网站代理',
    maintenance: '系统维护服务',
    web: '后台客户端',
    miniapp: '小程序客户端',
};

/** 六项服务在总览、监控和日志统一使用业务名称. */
export function serviceName(service) {
    return serviceNames[service] || '未知服务';
}

/** 平台页面仅调用固定后端前缀, 错误由当前页面明确展示. */
export async function platformRequest(resource, payload, options = {}) {
    const {data} = await http({
        url: '/platform/' + resource,
        method: payload === undefined ? 'get' : 'post',
        data: payload,
        loading: false,
        showError: false,
        ...options,
    });
    if (data?.code !== 0) {
        throw new Error(data?.msg || '平台请求未完成');
    }
    return data.data;
}

/** 可见页面定时读取真实快照, 离开即释放定时器, 不制造历史样本. */
export function usePlatformSnapshot(resource, interval = 0) {
    const data = ref(null);
    const error = ref('');
    const loading = ref(false);
    const updatedAt = ref(null);
    let timer;
    let active = true;
    /** 一次只读取一个快照, 维护停机期间保留上次结果并显示连接状态. */
    async function load() {
        if (loading.value || !active) {
            return;
        }
        loading.value = true;
        try {
            const result = await platformRequest(resource);
            if (active) {
                if (result.status === 'UNAVAILABLE' && data.value) {
                    data.value = {
                        ...data.value,
                        ...result,
                        host: data.value.host,
                        services: data.value.services,
                        history: data.value.history,
                        stale: true,
                    };
                } else if (
                    resource === 'overview' &&
                    result.monitor?.status === 'UNAVAILABLE' &&
                    data.value?.monitor
                ) {
                    data.value = {
                        ...result,
                        monitor: {
                            ...data.value.monitor,
                            ...result.monitor,
                            host: data.value.monitor.host,
                            services: data.value.monitor.services,
                            history: data.value.monitor.history,
                            stale: true,
                        },
                    };
                } else {
                    data.value = result;
                }
                updatedAt.value = new Date().toISOString();
                error.value = '';
            }
        } catch (failure) {
            if (active) {
                error.value =
                    failure.response?.data?.msg || failure.message || '维护中或连接暂不可用';
            }
        } finally {
            loading.value = false;
        }
    }
    onMounted(() => {
        load();
        if (interval) {
            timer = setInterval(() => {
                if (!document.hidden) {
                    load();
                }
            }, interval);
        }
    });
    onBeforeUnmount(() => {
        active = false;
        clearInterval(timer);
    });
    return {data, error, loading, load, updatedAt};
}

/** 缺失容量保留未知, 不将不支持的指标显示成零. */
export function bytes(value) {
    if (!Number.isFinite(value) || value < 0) {
        return '未获取';
    }
    const units = ['B', 'KiB', 'MiB', 'GiB', 'TiB'];
    const index =
        value > 0 ? Math.max(0, Math.min(4, Math.floor(Math.log(value) / Math.log(1024)))) : 0;
    return (value / 1024 ** index).toFixed(index === 0 ? 0 : 2) + ' ' + units[index];
}

/** 百分比缺失时只显示待采样, 不附加误导性的百分号. */
export function percent(value) {
    return Number.isFinite(value) ? value.toFixed(1) + '%' : '待采样';
}

/** 平台磁盘统一显示三级容量提示. */
export function diskUsageColor(value) {
    return value >= 90 ? '#bc4c45' : value >= 80 ? '#b76119' : '#27654f';
}

/** 用中文表达后台实际运行时长, 缺失值保持未知. */
export function duration(milliseconds) {
    if (!Number.isFinite(milliseconds)) {
        return '未获取';
    }
    const minutes = Math.floor(milliseconds / 60000);
    if (minutes < 1) {
        return '不足1分钟';
    }
    if (minutes < 60) {
        return minutes + '分钟';
    }
    if (minutes < 1440) {
        return Math.floor(minutes / 60) + '小时' + (minutes % 60) + '分钟';
    }
    return Math.floor(minutes / 1440) + '天' + Math.floor((minutes % 1440) / 60) + '小时';
}

/** 状态、身份和环境的展示统一中文, 未识别值不直接暴露底层枚举. */
export function label(value) {
    return (
        {
            local: '本地测试',
            lan: '局域网测试',
            production: '生产环境',
            PLATFORM_ADMIN: '平台超级管理员',
            MERCHANT_ADMIN: '商家管理员',
            EMPLOYEE: '员工',
            ANONYMOUS: '未登录',
            SYSTEM: '系统任务',
            running: '运行中',
            exited: '已停止',
            created: '已创建',
            restarting: '重启中',
            paused: '已暂停',
            dead: '异常停止',
            healthy: '健康',
            unhealthy: '异常',
            starting: '启动中',
            OK: '采集正常',
            COLLECTING: '正在采样',
            UNAVAILABLE: '不可用',
            SUCCESS: '成功',
            FAILED: '失败',
            UNKNOWN: '历史未分类',
            SUCCEEDED: '已完成',
            FAILED_RECOVERED: '失败后已恢复',
            RESTORED: '已恢复',
            VALIDATED: '校验通过待确认',
            QUEUED: '已排队',
            RUNNING: '执行中',
            LOADING_IMAGES: '加载镜像',
            STOPPING_APPLICATIONS: '停止应用',
            BACKING_UP: '备份数据',
            MIGRATING: '执行增量',
            DEPLOYING: '部署应用',
            VERIFYING: '验证运行状态',
            RESTORING: '恢复原环境',
            RECOVERY_FAILED: '恢复未完成',
            WORKER_INTERRUPTED: '任务中断',
            WORKER_START_FAILED: '工作进程启动失败',
            READY: '运行正常',
            UNREGISTERED: '尚未登记',
            SOURCE: '源码部署',
            OFFLINE: '离线安装',
            BUSINESS: '普通业务操作',
            LOGIN: '正常登录及退出',
            SECURITY: '安全异常',
            ACCOUNT: '账号密码及权限',
            CONFIG: '系统配置',
            MAINTENANCE: '升级恢复及维护',
            AVAILABLE: '可下载',
            EXPIRED: '已过期',
            NEVER_RUN: '尚未执行',
            POLICY: '策略修改',
            ARCHIVE: '归档清理',
            CHANGE: '业务变更',
            SERVICE_DRAFT: '保存服务配置草稿',
            SERVICE_APPLY: '生效服务配置',
            SERVICE_ROLLBACK: '回退服务配置',
            UPDATE: '版本维护',
        }[value] || '未分类'
    );
}

/** 用一致的状态色区分异常、处理中及正常结果. */
export function tone(value) {
    if (['FAILED', 'UNAVAILABLE', 'unhealthy', 'dead', 'RECOVERY_FAILED'].includes(value)) {
        return 'danger';
    }
    if (
        [
            'RUNNING',
            'QUEUED',
            'starting',
            'restarting',
            'FAILED_RECOVERED',
            'WORKER_INTERRUPTED',
        ].includes(value)
    ) {
        return 'warning';
    }
    if (
        ['SUCCESS', 'SUCCEEDED', 'RESTORED', 'healthy', 'running', 'READY', 'AVAILABLE'].includes(
            value
        )
    ) {
        return 'success';
    }
    return 'info';
}

/** 时间统一按当前浏览器本地时区显示. */
export function time(value) {
    return value ? new Date(value).toLocaleString('zh-CN', {hour12: false}) : '未获取';
}
