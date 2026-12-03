<template>
    <main class="platform-console">
        <div class="platform-toolbar">
            <span class="platform-muted">只读操作审计 · 历史未分类结果保留原样</span
            ><el-button @click="openManagement">日志管理</el-button>
        </div>
        <el-form inline @submit.prevent="search">
            <el-form-item label="操作账号"
                ><el-input v-model.trim="filters.account" clearable style="width: 150px"
            /></el-form-item>
            <el-form-item label="模块"
                ><el-select v-model="filters.module" clearable style="width: 150px"
                    ><el-option
                        v-for="module in [
                            '账户与权限',
                            '身份认证',
                            '系统操作',
                            '系统配置',
                            '系统维护',
                            '日志管理',
                        ]"
                        :key="module"
                        :label="module"
                        :value="module" /></el-select
            ></el-form-item>
            <el-form-item label="结果"
                ><el-select v-model="filters.result" clearable style="width: 135px"
                    ><el-option label="成功" value="SUCCESS" /><el-option
                        label="失败"
                        value="FAILED" /><el-option label="历史未分类" value="UNKNOWN" /></el-select
            ></el-form-item>
            <el-form-item label="操作类型"
                ><el-select v-model="filters.type" clearable style="width: 150px"
                    ><el-option
                        v-for="type in [
                            'LOGIN',
                            'CHANGE',
                            'SERVICE_DRAFT',
                            'SERVICE_APPLY',
                            'SERVICE_ROLLBACK',
                            'SECURITY',
                            'UPDATE',
                            'ARCHIVE',
                            'POLICY',
                        ]"
                        :key="type"
                        :label="label(type)"
                        :value="type" /></el-select
            ></el-form-item>
            <el-form-item label="起止日期"
                ><el-date-picker
                    v-model="dates"
                    type="daterange"
                    value-format="YYYY-MM-DD"
                    style="width: 260px"
            /></el-form-item>
            <el-button type="primary" native-type="submit">查询</el-button>
        </el-form>
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <el-table :data="records" v-loading="loading" empty-text="暂无符合条件的日志">
            <el-table-column label="时间" width="175" class-name="platform-nowrap"
                ><template #default="{row}">{{ time(row.createTime) }}</template></el-table-column
            >
            <el-table-column prop="userName" label="账号" min-width="115" show-overflow-tooltip />
            <el-table-column label="身份" width="145"
                ><template #default="{row}">{{ label(row.actorType) }}</template></el-table-column
            >
            <el-table-column prop="module" label="模块" width="105" />
            <el-table-column prop="operation" label="操作" min-width="150" show-overflow-tooltip />
            <el-table-column label="结果" width="115"
                ><template #default="{row}"
                    ><el-tag :type="tone(row.result)">{{ label(row.result) }}</el-tag></template
                ></el-table-column
            >
            <el-table-column
                prop="ip"
                label="来源IP"
                min-width="150"
                class-name="platform-nowrap"
            />
            <el-table-column label="详情" width="75" fixed="right"
                ><template #default="{row}"
                    ><el-button link @click="selected = row">查看</el-button></template
                ></el-table-column
            >
        </el-table>
        <el-pagination
            v-model:current-page="page"
            v-model:page-size="pageSize"
            :page-sizes="[10, 20, 50, 100]"
            layout="total, sizes, prev, pager, next, jumper"
            :total="total"
            @current-change="load"
            @size-change="search"
        />
        <el-dialog
            :model-value="!!selected"
            title="日志详情"
            width="min(720px, calc(100vw - 32px))"
            @close="selected = null"
            ><el-descriptions v-if="selected" :column="1" border
                ><el-descriptions-item label="操作时间">{{
                    time(selected.createTime)
                }}</el-descriptions-item
                ><el-descriptions-item label="账号及身份"
                    >{{ selected.userName || '未获取' }} ·
                    {{ label(selected.actorType) }}</el-descriptions-item
                ><el-descriptions-item label="所属工作室">{{
                    selected.scopeOrgNo ||
                    (selected.actorType || selected.module ? '平台级' : '历史未分类')
                }}</el-descriptions-item
                ><el-descriptions-item label="模块及操作"
                    >{{ selected.module || '历史未分类' }} ·
                    {{ selected.operation }}</el-descriptions-item
                ><el-descriptions-item label="操作类型">{{
                    label(selected.operationType)
                }}</el-descriptions-item
                ><el-descriptions-item label="操作对象"
                    ><div class="platform-detail">
                        {{ selected.targetId || '未记录' }}
                    </div></el-descriptions-item
                ><el-descriptions-item label="执行结果"
                    ><el-tag :type="tone(selected.result)">{{
                        label(selected.result)
                    }}</el-tag></el-descriptions-item
                ><el-descriptions-item label="安全摘要"
                    ><div class="platform-detail">
                        {{ progressMessage(selected.summary) || '历史日志未记录安全摘要' }}
                    </div></el-descriptions-item
                ><el-descriptions-item label="公开失败信息">{{
                    selected.result === 'FAILED'
                        ? (selected.errorCode ? '错误标识 ' + selected.errorCode + '，' : '') +
                          (progressMessage(selected.summary) || '请检查授权或系统诊断')
                        : '无'
                }}</el-descriptions-item
                ><el-descriptions-item label="来源IP">{{
                    selected.ip || '未获取'
                }}</el-descriptions-item></el-descriptions
            ><template #footer
                ><el-button @click="selected = null">关闭</el-button></template
            ></el-dialog
        >
        <el-dialog
            v-model="managementOpen"
            title="日志管理"
            width="min(1060px, calc(100vw - 32px))"
            class="platform-console"
            :close-on-click-modal="false"
        >
            <el-alert
                v-if="managementError"
                :title="managementError"
                type="error"
                :closable="false"
            />
            <div v-loading="managementLoading" class="platform-dialog-scroll">
                <template v-if="management">
                    <div class="platform-metrics">
                        <div class="platform-metric">
                            <div class="platform-metric-label">在线日志</div>
                            <strong>{{ management.onlineCount }} 条</strong>
                        </div>
                        <div class="platform-metric">
                            <div class="platform-metric-label">数据库占用估算</div>
                            <strong>{{ bytes(management.onlineBytes) }}</strong>
                        </div>
                        <div class="platform-metric">
                            <div class="platform-metric-label">有效归档文件</div>
                            <strong>{{ management.archiveCount }} 份</strong>
                        </div>
                        <div class="platform-metric">
                            <div class="platform-metric-label">归档文件占用</div>
                            <strong>{{ bytes(management.archiveBytes) }}</strong>
                        </div>
                    </div>
                    <section class="platform-panel">
                        <div class="platform-section-heading">
                            <h2>执行计划</h2>
                            <el-tag :type="tone(management.lastRun.status)">{{
                                label(management.lastRun.status)
                            }}</el-tag>
                        </div>
                        <p>
                            最近执行
                            {{
                                time(management.lastRun.finishedAt || management.lastRun.startedAt)
                            }}
                            · 下一次计划 {{ scheduleTime(management.nextRunAt) }}
                        </p>
                        <el-alert
                            v-if="management.lastRun.message"
                            :title="management.lastRun.message"
                            type="error"
                            :closable="false"
                        />
                        <p v-if="management.nextAttemptAt" class="platform-muted">
                            {{
                                management.maintenanceActive
                                    ? management.scheduleMessage
                                    : '上次计划延迟'
                            }}
                            · 下次尝试
                            {{ scheduleTime(management.nextAttemptAt) }}
                        </p>
                        <p v-if="management.catchUpPending" class="platform-muted">
                            存在错过的计划，将在维护互斥允许后补执行。
                        </p>
                        <el-alert
                            v-if="management.policyAuditPending"
                            title="策略变更审计待补记，系统将自动重试。"
                            type="warning"
                            :closable="false"
                        />
                        <p class="platform-muted">
                            在线占用来自MySQL估算，删除记录后InnoDB文件可能保留可复用空间。
                        </p>
                    </section>
                    <section class="platform-panel">
                        <div class="platform-section-heading">
                            <h2>保留策略</h2>
                            <span class="platform-muted">正式交付前需按适用要求确认</span>
                        </div>
                        <el-form v-if="policy" label-width="155px" @submit.prevent="savePolicy"
                            ><div class="platform-policy-grid">
                                <el-form-item
                                    v-for="category in categories"
                                    :key="category"
                                    :label="label(category)"
                                    ><el-input-number
                                        v-model="policy.onlineDays[category]"
                                        :min="30"
                                        :max="3650"
                                        controls-position="right"
                                    />
                                    <span>天</span></el-form-item
                                ><el-form-item label="归档额外保留"
                                    ><el-input-number
                                        v-model="policy.archiveDays"
                                        :min="30"
                                        :max="3650"
                                        controls-position="right"
                                    />
                                    <span>天</span></el-form-item
                                ><el-form-item label="每天执行小时"
                                    ><el-input-number
                                        v-model="policy.hour"
                                        :min="0"
                                        :max="23"
                                        controls-position="right"
                                    />
                                    <span>点</span></el-form-item
                                ><el-form-item label="计划时区"
                                    ><el-select v-model="policy.timezone" style="width: 210px"
                                        ><el-option
                                            label="中国标准时间"
                                            value="Asia/Shanghai" /><el-option
                                            label="协调世界时"
                                            value="UTC" /></el-select
                                ></el-form-item>
                            </div>
                            <p class="platform-muted">
                                未分类历史日志按最长在线期限保留。归档采用安全审计字段，历史请求参数及方法原文不进入下载文件。
                            </p>
                            <el-button type="primary" native-type="submit" :loading="saving"
                                >保存保留策略</el-button
                            ></el-form
                        >
                    </section>
                    <section class="platform-panel">
                        <div class="platform-section-heading">
                            <h2>归档记录</h2>
                            <el-button @click="loadManagement">刷新</el-button>
                        </div>
                        <el-form inline @submit.prevent="searchArchives"
                            ><el-form-item label="归档分类"
                                ><el-select
                                    v-model="archiveFilters.category"
                                    clearable
                                    style="width: 190px"
                                    ><el-option
                                        v-for="category in categories"
                                        :key="category"
                                        :label="label(category)"
                                        :value="category" /></el-select></el-form-item
                            ><el-form-item label="日志月份"
                                ><el-date-picker
                                    v-model="archiveFilters.month"
                                    type="month"
                                    value-format="YYYY-MM"
                                    style="width: 160px" /></el-form-item
                            ><el-button native-type="submit">查询归档</el-button></el-form
                        ><el-table :data="management.archives" empty-text="尚无归档"
                            ><el-table-column label="分类" min-width="160"
                                ><template #default="{row}">{{
                                    label(row.category)
                                }}</template></el-table-column
                            ><el-table-column
                                prop="month"
                                label="日志月份"
                                width="100"
                            /><el-table-column
                                prop="count"
                                label="条数"
                                width="70"
                            /><el-table-column label="大小" width="100"
                                ><template #default="{row}">{{
                                    bytes(row.bytes)
                                }}</template></el-table-column
                            ><el-table-column
                                label="归档时间"
                                min-width="175"
                                class-name="platform-nowrap"
                                ><template #default="{row}">{{
                                    time(row.created_at)
                                }}</template></el-table-column
                            ><el-table-column label="状态" width="90"
                                ><template #default="{row}"
                                    ><el-tag :type="tone(row.state)">{{
                                        label(row.state)
                                    }}</el-tag></template
                                ></el-table-column
                            ><el-table-column label="操作" width="80"
                                ><template #default="{row}"
                                    ><el-button
                                        v-if="row.state === 'AVAILABLE'"
                                        link
                                        :disabled="downloading"
                                        @click="download(row)"
                                        >下载</el-button
                                    ></template
                                ></el-table-column
                            ></el-table
                        ><el-pagination
                            v-model:current-page="archivePage"
                            :page-size="20"
                            :total="management.archiveTotal"
                            layout="total, prev, pager, next"
                            @current-change="loadManagement"
                        />
                        <p class="platform-muted">文件位于私有维护卷，下载时会再次校验完整性。</p>
                    </section>
                </template>
            </div>
            <template #footer><el-button @click="managementOpen = false">关闭</el-button></template>
        </el-dialog>
    </main>
</template>
<script setup>
import {ref, reactive, onMounted} from 'vue';
import {progressMessage} from '@/../static/maintenance/progress-model';
import http from '@/utils/httpRequest';
import {platformRequest, time, bytes, label, tone} from '@/utils/platform-console';
const filters = reactive({account: '', module: '', result: '', type: ''});
const dates = ref([]);
const page = ref(1);
const pageSize = ref(20);
const total = ref(0);
const records = ref([]);
const error = ref('');
const loading = ref(false);
const selected = ref(null);
const managementOpen = ref(false);
const managementLoading = ref(false);
const management = ref(null);
const managementError = ref('');
const policy = ref(null);
const saving = ref(false);
const downloading = ref(false);
const archivePage = ref(1);
const archiveFilters = reactive({category: '', month: ''});
const categories = ['BUSINESS', 'LOGIN', 'SECURITY', 'ACCOUNT', 'CONFIG', 'MAINTENANCE', 'UNKNOWN'];
/** 按筛选与分页读取安全审计投影, 不查询历史请求参数. */
async function load() {
    loading.value = true;
    try {
        const result = await platformRequest('logs', undefined, {
            params: {
                ...filters,
                page: page.value,
                pageSize: pageSize.value,
                start: dates.value?.[0],
                end: dates.value?.[1],
            },
        });
        records.value = result.records;
        total.value = result.total;
        error.value = '';
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        loading.value = false;
    }
}
/** 查询及每页条数变化后从第一页读取. */
function search() {
    page.value = 1;
    load();
}
/** 从同一页面进入超管日志管理, 后端仍单独鉴权. */
function openManagement() {
    managementOpen.value = true;
    policy.value = null;
    loadManagement();
}
/** 归档分类或月份变化后重置分页, 不丢弃尚未保存的策略输入. */
function searchArchives() {
    archivePage.value = 1;
    loadManagement();
}
/** 获取在线统计、私有归档和已经实际执行的生命周期状态. */
async function loadManagement() {
    managementLoading.value = true;
    try {
        management.value = await platformRequest('logs/management', undefined, {
            params: {page: archivePage.value, pageSize: 20, ...archiveFilters},
        });
        if (!policy.value) {
            policy.value = JSON.parse(JSON.stringify(management.value.policy));
        }
        managementError.value = '';
    } catch (failure) {
        managementError.value = failure.response?.data?.msg || failure.message;
    } finally {
        managementLoading.value = false;
    }
}
/** 仅提交完整策略, 后端核对范围和保守历史保留规则. */
async function savePolicy() {
    saving.value = true;
    try {
        await platformRequest('logs/policy', policy.value);
        await loadManagement();
        await load();
    } catch (failure) {
        managementError.value = failure.response?.data?.msg || failure.message;
    } finally {
        saving.value = false;
    }
}
/** 计划时间按实际已保存的系统时区展示, 不受浏览器所在时区影响. */
function scheduleTime(value) {
    return value
        ? new Date(value).toLocaleString('zh-CN', {
              hour12: false,
              timeZone: management.value.policy.timezone,
          }) +
              '（' +
              (management.value.policy.timezone === 'Asia/Shanghai'
                  ? '中国标准时间'
                  : management.value.policy.timezone === 'UTC'
                    ? '协调世界时'
                    : management.value.policy.timezone) +
              '）'
        : '未获取';
}
/** 通过授权接口下载经校验的归档, 不访问公开静态目录或携带URL令牌. */
async function download(row) {
    downloading.value = true;
    let url;
    try {
        const response = await http({
            url: '/platform/logs/archives/' + row.id,
            method: 'get',
            responseType: 'blob',
            loading: false,
            showError: false,
        });
        if (!response.headers['content-type']?.includes('application/gzip')) {
            throw new Error('归档下载未通过，请刷新后重试');
        }
        url = URL.createObjectURL(response.data);
        const link = document.createElement('a');
        link.href = url;
        link.download = '日志归档-' + row.month + '-' + row.id + '.jsonl.gz';
        link.click();
    } catch (failure) {
        managementError.value = failure.response?.data?.msg || failure.message;
    } finally {
        if (url) {
            URL.revokeObjectURL(url);
        }
        downloading.value = false;
    }
}
onMounted(load);
</script>
