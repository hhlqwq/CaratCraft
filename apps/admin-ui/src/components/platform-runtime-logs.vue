<template>
    <el-dialog
        v-model="open"
        title="运行日志与故障诊断"
        class="studio-scroll-dialog"
        width="min(1160px, calc(100vw - 32px))"
    >
        <div class="platform-console platform-dialog-scroll">
            <el-alert v-if="failure" :title="failure" type="error" :closable="false" />
            <p class="platform-muted">
                查看六服务、后台及小程序的脱敏运行记录。诊断包按所选时间范围收集全部服务，可在生成后
                30 分钟内下载。
            </p>
            <el-form inline @submit.prevent="search">
                <el-form-item label="服务">
                    <el-select
                        v-model="filters.service"
                        clearable
                        placeholder="全部服务"
                        style="width: 170px"
                    >
                        <el-option
                            v-for="[id, title] in services"
                            :key="id"
                            :label="title"
                            :value="id"
                        />
                    </el-select>
                </el-form-item>
                <el-form-item label="时间">
                    <el-select v-model="filters.hours" style="width: 135px">
                        <el-option
                            v-for="hours in [1, 6, 24, 72]"
                            :key="hours"
                            :label="'最近 ' + hours + ' 小时'"
                            :value="hours"
                        />
                    </el-select>
                </el-form-item>
                <el-form-item label="级别">
                    <el-select
                        v-model="filters.level"
                        clearable
                        placeholder="全部级别"
                        style="width: 125px"
                    >
                        <el-option
                            v-for="[id, name] in levels"
                            :key="id"
                            :label="name"
                            :value="id"
                        />
                    </el-select>
                </el-form-item>
                <el-form-item label="关键字">
                    <el-input v-model.trim="filters.keyword" maxlength="80" clearable />
                </el-form-item>
                <el-form-item label="追踪编号">
                    <el-input v-model.trim="filters.trace" maxlength="32" clearable />
                </el-form-item>
                <el-button type="primary" native-type="submit" :loading="loading">查询</el-button>
            </el-form>
            <el-table v-loading="loading" :data="data.records" empty-text="当前条件下暂无可用日志">
                <el-table-column label="时间" width="176">
                    <template #default="{row}">{{ time(row.time) }}</template>
                </el-table-column>
                <el-table-column label="服务" width="150">
                    <template #default="{row}">{{ services.get(row.service) }}</template>
                </el-table-column>
                <el-table-column label="级别" width="74">
                    <template #default="{row}">
                        <el-tag size="small" effect="light" :type="levelTones[row.level]">{{
                            levels.get(row.level) || '未分类'
                        }}</el-tag>
                    </template>
                </el-table-column>
                <el-table-column label="追踪编号" min-width="250">
                    <template #default="{row}">
                        <div v-if="row.trace">
                            <code class="trace-code">{{ row.trace }}</code>
                            <el-button link type="primary" @click="copy(row.trace)">复制</el-button>
                            <el-button link @click="findTrace(row.trace)">关联日志</el-button>
                        </div>
                        <span v-else>—</span>
                    </template>
                </el-table-column>
                <el-table-column label="安全摘要" min-width="260">
                    <template #default="{row}"
                        ><span class="platform-detail">{{ summary(row.detail) }}</span></template
                    >
                </el-table-column>
            </el-table>
            <p v-if="data.from" class="platform-muted">
                当前日志 {{ time(data.from) }} 至 {{ time(data.through) }}
            </p>
            <p v-if="exportRange" class="platform-muted" role="status">
                诊断包已采集 {{ exportRange.hours }} 小时 · {{ time(exportRange.from) }} 至
                {{ time(exportRange.through) }}
            </p>
            <div class="platform-toolbar" style="margin-top: 12px">
                <span>第 {{ filters.page }} 段</span>
                <span>
                    <el-button :disabled="loading" @click="load">刷新</el-button>
                    <el-button :disabled="filters.page === 1 || loading" @click="move(-1)"
                        >上一段</el-button
                    >
                    <el-button :disabled="!data.more || loading" @click="move(1)">下一段</el-button>
                </span>
            </div>
            <p
                v-for="(state, service) in data.collection"
                v-show="state !== '已采集'"
                :key="service"
            >
                {{ services.get(service) }} · {{ state }}
            </p>
        </div>
        <template #footer>
            <el-button :disabled="!data.records.length" @click="downloadLogs"
                >下载本段日志</el-button
            >
            <el-button type="primary" :loading="exporting" @click="exportPackage"
                >导出最近 {{ filters.hours }} 小时诊断</el-button
            >
            <el-button v-if="exported" @click="downloadPackage">重新下载</el-button>
            <el-button @click="open = false">关闭</el-button>
        </template>
    </el-dialog>
</template>

<script setup>
import {reactive, ref, watch} from 'vue';
import {ElMessage} from 'element-plus';
import http from '@/utils/httpRequest';
import {platformRequest, time, serviceName} from '@/utils/platform-console';

const open = defineModel({type: Boolean, required: true});
const services = new Map(
    [
        'mysql',
        'redis',
        'platform-admin',
        'platform-api',
        'nginx',
        'maintenance',
        'web',
        'miniapp',
    ].map((id) => [id, serviceName(id)])
);
const levelTones = {
    ERROR: 'danger',
    WARN: 'warning',
    INFO: 'success',
    DEBUG: 'info',
    UNKNOWN: 'info',
};
const levels = new Map([
    ['DEBUG', '调试'],
    ['INFO', '信息'],
    ['WARN', '警告'],
    ['ERROR', '错误'],
    ['UNKNOWN', '未分类'],
]);
const filters = reactive({service: '', hours: 24, level: '', keyword: '', trace: '', page: 1});
const data = ref({records: [], more: false});
const failure = ref('');
const exporting = ref(false);
const exported = ref('');
const exportRange = ref(null);
const loading = ref(false);

/** 按当前条件获取一段安全投影, 保留可重试的错误提示. */
async function load() {
    loading.value = true;
    failure.value = '';
    try {
        data.value = await platformRequest('runtime-logs', undefined, {params: {...filters}});
    } catch (error) {
        failure.value = error.message || '运行日志暂不可用';
    } finally {
        loading.value = false;
    }
}

/** 查询条件变更后从第一段开始. */
function search() {
    filters.page = 1;
    load();
}

/** 在服务器分页结果中前后移动. */
function move(delta) {
    filters.page += delta;
    load();
}

/** 只显示服务端白名单字段, HTTP耗时以秒展示. */
function summary(value) {
    const titles = {
        module: '模块',
        method: '方法',
        route: '接口',
        status: '状态码',
        seconds: '耗时',
        event: '事件',
        cause: '异常',
        exception: '异常类型',
        line: '行号',
        frame: '调用位置',
        source: '源码',
        mysqlCode: '数据库错误码',
        databaseCode: '数据库错误码',
        sqlState: 'SQLState',
        category: '分类',
        providerCode: '渠道错误码',
    };
    return [
        value.type,
        ...Object.entries(value)
            .filter(([key]) => key !== 'type')
            .map(
                ([key, text]) =>
                    (titles[key] ? titles[key] + ' ' : '') +
                    (key === 'category' ? databaseCategory(text) : text) +
                    (key === 'seconds' ? ' 秒' : '')
            ),
    ]
        .filter(Boolean)
        .join(' · ');
}

/** 只翻译维护服务已识别的 SQLState 分类. */
function databaseCategory(value) {
    return (
        {
            CONNECTION: '连接',
            CONSTRAINT: '数据约束',
            TRANSACTION: '事务冲突',
            STATEMENT: '语句或结构',
            DATABASE: '数据库异常',
        }[value] || '未分类'
    );
}

/** 在所有六服务和客户端中查询同一个已知请求编号. */
function findTrace(value) {
    filters.service = '';
    filters.level = '';
    filters.keyword = '';
    filters.trace = value;
    search();
}

/** 复制受限追踪编号供排障. */
async function copy(value) {
    try {
        await navigator.clipboard.writeText(value);
        ElMessage.success('已复制追踪编号');
    } catch {
        window.prompt('复制完整追踪编号', value);
    }
}

/** 生成经鉴权的短期诊断包并触发下载. */
async function exportPackage() {
    exporting.value = true;
    failure.value = '';
    try {
        const result = await platformRequest(
            'diagnostics',
            {hours: filters.hours},
            {timeout: 45000}
        );
        exported.value = result.id;
        exportRange.value = result.from ? result : null;
        await downloadPackage();
    } catch (error) {
        failure.value = error.message || '诊断包生成失败';
    } finally {
        exporting.value = false;
    }
}

/** 使用已授权的当前分页数据下载固定范围的脱敏日志. */
function downloadLogs() {
    saveFile(
        new Blob([JSON.stringify(data.value.records, null, 4)], {type: 'application/json'}),
        'CaratCraft-runtime-logs.json'
    );
}

/** 保存已经获得的有界文件并及时回收浏览器对象地址. */
function saveFile(blob, filename) {
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = filename;
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/** 下载仅使用已鉴权的固定API, 不把凭据写入URL. */
async function downloadPackage() {
    try {
        const response = await http({
            url: '/platform/diagnostics/' + exported.value,
            method: 'get',
            responseType: 'blob',
            loading: false,
            showError: false,
        });
        if (!response.headers['content-type']?.includes('application/zip')) {
            throw new Error('诊断包不可下载，请重新导出');
        }
        saveFile(response.data, 'CaratCraft-diagnostic-' + exported.value + '.zip');
    } catch (error) {
        failure.value = error.message || '诊断包下载失败';
    }
}

watch(open, (value) => {
    if (value) {
        search();
    }
});
</script>

<style scoped>
.trace-code {
    display: block;
    white-space: nowrap;
    color: var(--el-text-color-regular);
    font-size: 11px;
}
</style>
