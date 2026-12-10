<template>
    <main class="platform-console" v-loading="loading && !data">
        <div class="platform-toolbar">
            <span class="platform-muted">最近刷新 {{ time(updatedAt) }} · 每15秒自动刷新</span>
            <el-button :loading="loading" @click="load">刷新状态</el-button>
        </div>
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <template v-if="data">
            <el-alert
                v-if="data.monitor.status === 'UNAVAILABLE'"
                title="维护监控服务不可用"
                :description="
                    data.monitor.stale
                        ? '下方资源数据为上次成功采样，账号统计仍独立刷新。'
                        : '账号统计可独立查看，资源和维护状态暂不可获取。'
                "
                type="error"
                :closable="false"
            />
            <div class="platform-metrics">
                <div class="platform-metric">
                    <div class="platform-metric-label">当前软件版本</div>
                    <div class="platform-metric-value">{{ data.release.version || '未获取' }}</div>
                    <div class="platform-metric-note">{{ label(data.environment) }}</div>
                </div>
                <div class="platform-metric">
                    <div class="platform-metric-label">后台运行时间</div>
                    <div class="platform-metric-value" style="font-size: 21px">
                        {{ duration(data.uptimeMillis) }}
                    </div>
                    <div class="platform-metric-note">当前管理服务进程</div>
                </div>
                <div class="platform-metric">
                    <div class="platform-metric-label">商家管理员</div>
                    <div class="platform-metric-value">
                        {{ data.merchants.total }} <small>个</small>
                    </div>
                    <div class="platform-metric-note">
                        启用 {{ data.merchants.active }} · 停用 {{ data.merchants.disabled }}
                    </div>
                </div>
                <div class="platform-metric">
                    <div class="platform-metric-label">服务健康</div>
                    <div class="platform-metric-value">{{ healthy }} / 6</div>
                    <div class="platform-metric-note">
                        <el-tag :type="healthy === 6 ? 'success' : 'warning'">{{
                            healthy === 6 ? '全部健康' : '请检查服务状态'
                        }}</el-tag>
                    </div>
                </div>
            </div>
            <section v-if="data.businessReadiness" class="platform-panel">
                <div class="platform-section-heading">
                    <h2>业务就绪检查</h2>
                    <el-button link @click="go('service-settings')">环境与服务配置</el-button>
                </div>
                <div class="platform-service-grid">
                    <div v-for="(state, key) in data.businessReadiness" :key="key" class="platform-service">
                        <span>{{ readinessNames[key] }}</span>
                        <el-tag :type="state === 'LOCAL_READY' ? 'success' : state === 'DISABLED' ? 'info' : 'warning'">
                            {{ readinessLabels[state] }}
                        </el-tag>
                    </div>
                </div>
            </section>
            <section class="platform-panel">
                <div class="platform-section-heading">
                    <h2>资源使用概况</h2>
                    <el-button link @click="go('monitor')">查看系统监控</el-button>
                </div>
                <p class="platform-muted">
                    {{ data.monitor.host?.originLabel || '采集来源暂不可用' }} · 采样
                    {{ time(data.monitor.sampledAt) }}
                </p>
                <div class="platform-resource-grid">
                    <div v-for="item in resources" :key="item.name">
                        <div class="platform-resource-label">
                            <span>{{ item.name }}</span
                            ><strong>{{ percent(item.value) }}</strong>
                        </div>
                        <el-progress
                            :percentage="Math.min(100, item.value || 0)"
                            :show-text="false"
                            :color="item.name === '磁盘' ? diskUsageColor(item.value) : (item.value >= 90 ? '#bc4c45' : '#27654f')"
                        />
                        <p class="platform-muted">{{ item.description }}</p>
                    </div>
                </div>
            </section>
            <section class="platform-panel">
                <div class="platform-section-heading">
                    <h2>六项服务</h2>
                    <el-button link @click="go('monitor')">查看详情</el-button>
                </div>
                <div class="platform-service-grid">
                    <div
                        v-for="service in services"
                        :key="service.service"
                        class="platform-service"
                    >
                        <span class="platform-service-name">{{ serviceName(service.service) }}</span
                        ><el-tag :type="tone(service.health || service.status)">{{
                            label(service.health || service.status)
                        }}</el-tag>
                    </div>
                </div>
            </section>
            <div class="platform-columns">
                <section class="platform-panel">
                    <div class="platform-section-heading">
                        <h2>重要安全及管理事件</h2>
                        <el-button link @click="go('logs')">查看日志</el-button>
                    </div>
                    <ul v-if="data.events.length" class="platform-events">
                        <li v-for="(event, index) in data.events" :key="index">
                            <div class="platform-event-row">
                                <span>{{ event.operation }}</span
                                ><el-tag :type="tone(event.result)">{{
                                    label(event.result)
                                }}</el-tag>
                            </div>
                            <small
                                >{{ event.actor || '历史未分类' }} · {{ time(event.time) }}</small
                            >
                        </li>
                    </ul>
                    <el-empty v-else description="暂无重要事件" :image-size="48" />
                </section>
                <section class="platform-panel">
                    <div class="platform-section-heading">
                        <h2>维护与升级</h2>
                        <el-button link @click="go('releases')">版本与更新</el-button>
                    </div>
                    <el-alert
                        v-if="!data.jobsAvailable"
                        title="维护任务状态暂不可用"
                        type="warning"
                        :closable="false"
                    />
                    <el-tag v-else :type="activeJob ? 'warning' : 'success'">{{
                        activeJob ? '正在维护' : '当前无执行中的维护任务'
                    }}</el-tag>
                    <ul v-if="data.jobs.length" class="platform-events">
                        <li v-for="job in data.jobs.slice(0, 2)" :key="job.id">
                            <div class="platform-event-row">
                                <span>目标版本 {{ job.version }}</span
                                ><el-tag :type="tone(job.status)">{{ label(job.status) }}</el-tag>
                            </div>
                            <small>{{ label(job.stage) }} · {{ time(job.updatedAt) }}</small>
                        </li>
                    </ul>
                    <el-empty
                        v-else-if="data.jobsAvailable"
                        description="尚无升级记录"
                        :image-size="48"
                    />
                </section>
            </div>
        </template>
    </main>
</template>
<script setup>
import {computed} from 'vue';
import {useRouter} from 'vue-router';
import {
    serviceName,
    usePlatformSnapshot,
    bytes,
    time,
    percent,
    diskUsageColor,
    duration,
    label,
    tone,
} from '@/utils/platform-console';
const router = useRouter();
const {data, error, loading, load, updatedAt} = usePlatformSnapshot('overview', 15000);
const readinessNames = {
    miniapp: '微信小程序', 'wechat-pay': '微信支付', 'wechat-mp': '微信公众号',
    sms: '短信', email: '邮件', addresses: '小程序访问地址', workspace: '默认工作室',
};
const readinessLabels = {
    MISSING: '配置待补齐', DISABLED: '可选未启用', PENDING_EXTERNAL: '外部待验证',
    LOCAL_READY: '本地校验通过', ERROR: '配置异常',
};
const names = {
    mysql: 'platform-mysql',
    redis: 'platform-redis',
    'platform-admin': 'platform-admin',
    'platform-api': 'platform-api',
    nginx: 'platform-nginx',
    maintenance: 'platform-maintenance',
};
const services = computed(() =>
    Object.entries(names).map(
        ([key, name]) =>
            data.value?.monitor.services?.find((item) => item.service === key) || {
                service: key,
                name,
                status: 'UNAVAILABLE',
            }
    )
);
const healthy = computed(() =>
    data.value?.monitor.status === 'UNAVAILABLE'
        ? 0
        : services.value.filter((item) => item.health === 'healthy' && item.status === 'running')
              .length
);
const activeJob = computed(() =>
    data.value?.jobs.some(
        (item) =>
            !['SUCCEEDED', 'FAILED', 'FAILED_RECOVERED', 'RESTORED', 'VALIDATED'].includes(
                item.status
            )
    )
);
const resources = computed(() => {
    const host = data.value?.monitor.host;
    return [
        {name: 'CPU', value: host?.cpuPercent, description: host ? host.cores + ' 核' : '等待采样'},
        {
            name: '内存',
            value: host?.memoryPercent,
            description: host
                ? bytes(host.memoryUsed) + ' / ' + bytes(host.memoryTotal)
                : '等待采样',
        },
        {
            name: '磁盘',
            value: host?.storage?.percent,
            description: host ? bytes(host.storage?.available) + ' 可用' : '等待采样',
        },
    ];
});
/** 进入现有已授权详情路由, 接口仍独立校验超管权限. */
function go(page) {
    router.push({name: 'platform-' + page});
}
</script>
