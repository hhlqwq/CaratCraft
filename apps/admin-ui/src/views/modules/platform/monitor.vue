<template>
    <main class="platform-console">
        <div class="platform-toolbar">
            <span class="platform-muted">最近刷新 {{ time(updatedAt) }} · 每15秒采样</span
            ><span>
                <el-button @click="runtime = true">运行日志与诊断</el-button>
                <el-button :loading="loading" @click="load">刷新状态</el-button>
            </span>
        </div>
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <el-alert
            v-if="data?.status === 'UNAVAILABLE'"
            title="维护监控服务不可用"
            :description="data.stale ? '保留上次成功采样数据，当前JVM信息独立获取。' : data.message"
            type="error"
            :closable="false"
        />
        <template v-if="data?.host">
            <el-alert
                :title="data.host.originLabel"
                :description="data.host.physicalHost.reason"
                type="info"
                :closable="false"
            />
            <section class="platform-panel" style="margin-top: 0">
                <div class="platform-section-heading">
                    <h2>资源概况</h2>
                    <span class="platform-muted">采样 {{ time(data.sampledAt) }}</span>
                </div>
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
                        <p class="platform-muted">{{ item.note }}</p>
                    </div>
                </div>
                <div class="platform-muted">
                    {{ data.host.os }} · {{ data.host.architecture }} ·
                    {{
                        typeof data.host.cpuModel === 'string'
                            ? data.host.cpuModel
                            : 'CPU型号未公开'
                    }}
                    · {{ data.host.cores }}核 · 内核运行
                    {{ duration(data.host.uptimeSeconds * 1000) }}
                </div>
            </section>
            <section class="platform-panel">
                <div class="platform-section-heading">
                    <h2>最近一小时资源趋势</h2>
                    <el-select v-model="selected" style="width: 240px"
                        ><el-option label="Docker宿主内核" value="host" /><el-option
                            v-for="service in data.services"
                            :key="service.service"
                            :label="serviceName(service.service)"
                            :value="service.service"
                    /></el-select>
                </div>
                <platform-trend :samples="trend" />
            </section>
        </template>
        <section v-if="data?.services?.length" class="platform-panel">
            <div class="platform-section-heading">
                <h2>六项服务</h2>
                <span class="platform-muted">CPU按容器实际多核用量显示</span>
            </div>
            <el-table :data="data.services"
                ><el-table-column label="服务" min-width="160" show-overflow-tooltip
                    ><template #default="{row}">{{
                        serviceName(row.service)
                    }}</template></el-table-column
                ><el-table-column label="运行状态" width="105"
                    ><template #default="{row}"
                        ><el-tag :type="tone(row.status)">{{ label(row.status) }}</el-tag></template
                    ></el-table-column
                ><el-table-column label="健康" width="95"
                    ><template #default="{row}"
                        ><el-tag :type="tone(row.health)">{{ label(row.health) }}</el-tag></template
                    ></el-table-column
                ><el-table-column label="CPU" width="95"
                    ><template #default="{row}">{{
                        percent(row.cpuPercent)
                    }}</template></el-table-column
                ><el-table-column label="内存" width="110"
                    ><template #default="{row}">{{
                        bytes(row.memoryUsed)
                    }}</template></el-table-column
                ><el-table-column label="软件版本" min-width="175">
                    <template #default="{row}">
                        <span class="platform-nowrap">{{ row.version || '版本未获取' }}</span>
                        <el-popover
                            v-if="row.imageId"
                            placement="bottom-end"
                            :width="345"
                            trigger="click"
                        >
                            <template #reference><el-button link>镜像详情</el-button></template>
                            <p>{{ row.image || '镜像名称未获取' }}</p>
                            <p class="platform-detail">{{ row.imageId }}</p>
                            <el-button link type="primary" @click="copyImage(row.imageId)"
                                >复制镜像标识</el-button
                            >
                        </el-popover>
                    </template> </el-table-column
                ><el-table-column prop="restartCount" label="重启" width="65" /><el-table-column
                    label="启动时间"
                    width="180"
                    class-name="platform-nowrap"
                    ><template #default="{row}">{{
                        time(row.startedAt)
                    }}</template></el-table-column
                ></el-table
            >
        </section>
        <section v-if="data?.jvm" class="platform-panel">
            <div class="platform-section-heading">
                <h2>管理服务JVM</h2>
                <span class="platform-muted">{{ data.jvm.origin }}</span>
            </div>
            <el-descriptions :column="3"
                ><el-descriptions-item label="Java版本">{{
                    data.jvm.metrics.jdkVersion
                }}</el-descriptions-item
                ><el-descriptions-item label="内存"
                    >{{ data.jvm.metrics.usedMemory }} /
                    {{ data.jvm.metrics.maxMemory }}</el-descriptions-item
                ><el-descriptions-item label="运行时间">{{
                    duration(data.jvm.metrics.uptime)
                }}</el-descriptions-item></el-descriptions
            >
        </section>
        <template v-if="data?.host">
            <section class="platform-panel">
                <div class="platform-section-heading">
                    <h2>主要活动网络接口</h2>
                    <span class="platform-muted">{{ data.host.originLabel }}</span>
                </div>
                <el-table :data="primaryNetworks" empty-text="暂无可识别的主要活动接口"
                    ><el-table-column
                        prop="name"
                        label="接口"
                        min-width="160"
                        class-name="platform-nowrap"
                    /><el-table-column label="累计接收"
                        ><template #default="{row}">{{
                            bytes(row.receivedBytes)
                        }}</template></el-table-column
                    ><el-table-column label="累计发送"
                        ><template #default="{row}">{{
                            bytes(row.sentBytes)
                        }}</template></el-table-column
                    ><el-table-column label="接收速率"
                        ><template #default="{row}">{{
                            rate(row.receiveBytesPerSecond)
                        }}</template></el-table-column
                    ><el-table-column label="发送速率"
                        ><template #default="{row}">{{
                            rate(row.sendBytesPerSecond)
                        }}</template></el-table-column
                    ></el-table
                ><el-collapse style="margin-top: 16px"
                    ><el-collapse-item
                        :title="'全部原始接口信息（' + (data.host.networks?.length || 0) + '）'"
                        name="all"
                        ><el-table :data="data.host.networks || []"
                            ><el-table-column
                                prop="name"
                                label="接口"
                                min-width="180"
                            /><el-table-column
                                prop="receivedBytes"
                                label="接收字节"
                                min-width="130"
                            /><el-table-column
                                prop="sentBytes"
                                label="发送字节"
                                min-width="130"
                            /><el-table-column label="接收速率"
                                ><template #default="{row}">{{
                                    rate(row.receiveBytesPerSecond)
                                }}</template></el-table-column
                            ><el-table-column label="发送速率"
                                ><template #default="{row}">{{
                                    rate(row.sendBytesPerSecond)
                                }}</template></el-table-column
                            ></el-table
                        ></el-collapse-item
                    ></el-collapse
                >
            </section>
            <section class="platform-panel">
                <div class="platform-section-heading"><h2>硬件支持边界</h2></div>
                <el-descriptions :column="1"
                    ><el-descriptions-item label="温度">{{
                        data.host.temperature.supported
                            ? data.host.temperature.readingsCelsius.join(' / ') +
                              '℃（已有内核传感器）'
                            : data.host.temperature.reason
                    }}</el-descriptions-item
                    ><el-descriptions-item label="磁盘I/O">{{
                        data.host.storage.io.reason
                    }}</el-descriptions-item
                    ><el-descriptions-item label="GPU">{{
                        data.host.gpu.supported
                            ? '仅显示现有只读接口提供的指标'
                            : data.host.gpu.reason
                    }}</el-descriptions-item></el-descriptions
                ><el-table v-if="data.host.gpu.devices?.length" :data="data.host.gpu.devices"
                    ><el-table-column prop="name" label="设备" min-width="190" /><el-table-column
                        label="显存"
                        ><template #default="{row}"
                            >{{ bytes(row.memoryUsed) }} / {{ bytes(row.memoryTotal) }}</template
                        ></el-table-column
                    ><el-table-column label="占用率"
                        ><template #default="{row}">{{
                            percent(row.utilizationPercent)
                        }}</template></el-table-column
                    ><el-table-column label="温度"
                        ><template #default="{row}">{{
                            row.temperature == null ? '未获取' : row.temperature + '℃'
                        }}</template></el-table-column
                    ><el-table-column prop="missingReason" label="缺失指标原因" min-width="220"
                /></el-table>
            </section>
        </template>
        <el-empty v-if="!data" description="等待首个真实样本" />
        <platform-runtime-logs v-model="runtime" />
    </main>
</template>
<script setup>
import {computed, ref} from 'vue';
import {ElCollapse, ElCollapseItem, ElMessage} from 'element-plus';
import PlatformRuntimeLogs from '@/components/platform-runtime-logs.vue';
import PlatformTrend from '@/components/platform-trend.vue';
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
const {data, error, loading, load, updatedAt} = usePlatformSnapshot('monitor', 15000);
const selected = ref('host');
const runtime = ref(false);

/** 通过用户主动操作复制完整镜像ID, 表格保留可读版本. */
async function copyImage(value) {
    try {
        await navigator.clipboard.writeText(value);
        ElMessage.success('已复制镜像 ID');
    } catch {
        ElMessage.warning('复制不可用，可查看完整镜像 ID 提示');
    }
}
const resources = computed(() => {
    const host = data.value?.host;
    return [
        {name: 'CPU占用', value: host?.cpuPercent, note: host?.cores + '核'},
        {
            name: '内存',
            value: host?.memoryPercent,
            note: bytes(host?.memoryUsed) + ' / ' + bytes(host?.memoryTotal),
        },
        {
            name: '磁盘',
            value: host?.storage?.percent,
            note: bytes(host?.storage?.available) + '可用 · 维护卷文件系统',
        },
    ];
});
const trend = computed(() =>
    (data.value?.history || []).map((sample) => {
        if (selected.value === 'host') {
            return sample;
        }
        const service = sample.services?.find(
            (item) =>
                item.service === selected.value ||
                item.name ===
                    data.value.services.find((row) => row.service === selected.value)?.name
        );
        return {
            time: sample.time,
            cpuPercent: service?.cpuPercent,
            memoryPercent: service?.memoryPercent,
        };
    })
);
const primaryNetworks = computed(() =>
    (data.value?.host?.networks || []).filter(
        (item) =>
            !/^(lo$|veth|br-|docker|virbr|tun|tap)/.test(item.name) &&
            (item.receivedBytes > 0 || item.sentBytes > 0)
    )
);
/** 网络速率与累计容量使用同一单位换算, 缺失速率保留待采样. */
function rate(value) {
    return Number.isFinite(value) ? bytes(value) + '/s' : '待采样';
}
</script>
