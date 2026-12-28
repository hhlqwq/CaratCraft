<template>
    <main class="platform-console">
        <section class="resource-head">
            <div>
                <p class="platform-muted">升级成功后自动清理满 3 天的旧发行镜像和镜像包，保留当前和上一版。构建缓存需手动选择。</p>
                <p v-if="scan?.retention" class="platform-muted">
                    最近自动检查 {{ localTime(scan.retention.checked * 1000) }} · 清理镜像及归档 {{ scan.retention.counts.SUCCEEDED }} 项 · 清理旧备份 {{ scan.retention.backups }} 份
                    <span v-if="scan.retention.counts.FAILED"> · 失败 {{ scan.retention.counts.FAILED }} 项</span>
                </p>
            </div>
            <el-button :loading="busy" @click="load">重新盘点</el-button>
        </section>
        <el-alert v-if="error" :title="error" type="warning" :closable="false" />
        <section v-if="scan" class="platform-panel">
            <div class="resource-overview">
                <div class="disk-summary">
                    <el-progress type="dashboard" :width="82" :stroke-width="9" :percentage="diskUsed" :color="diskUsageColor(diskUsed)" />
                    <div><span>Docker 磁盘可用</span><strong>{{ bytes(scan.availableBytes) }}</strong>
                        <small>{{ diskUsed >= 90 ? '空间紧张，请优先检查' : diskUsed >= 80 ? '空间偏少，建议核对' : '磁盘空间充足' }}</small></div>
                </div>
                <div v-for="item in usage" :key="item.label" class="resource-stat">
                    <span>{{ item.label }}</span><strong>{{ bytes(item.size) }}</strong><small>{{ item.note }}</small>
                </div>
            </div>
        </section>
        <section v-if="result" class="platform-panel" role="status">
            <h3>本次清理结果</h3>
            <p>成功 {{ result.counts.SUCCEEDED }} · 失败 {{ result.counts.FAILED }} · 跳过 {{ result.counts.SKIPPED }} · 待核对 {{ result.counts.UNKNOWN }}</p>
            <p v-if="result.diskChangeBytes != null">Docker 可用空间净{{ result.diskChangeBytes < 0 ? '减少' : '增加' }} <strong>{{ bytes(Math.abs(result.diskChangeBytes)) }}</strong></p>
            <p v-else>未取得清理后的磁盘读数，请重新盘点。</p>
            <p v-if="result.items.some(row => row.releasedBytes != null)">已返回释放量的项目合计 {{ bytes(result.reportedBytes) }}</p>
            <p v-if="result.items.some(row => row.state === 'SUCCEEDED' && row.releasedBytes == null)" class="platform-muted">
                镜像移除后，共享文件可能仍由其他镜像或构建缓存使用。Docker 不单独报告这类资源释放的空间。
            </p>
            <el-table :data="result.items" max-height="350">
                <el-table-column prop="label" label="资源" />
                <el-table-column label="结果"><template #default="{row}">{{ states[row.state] || (row.success ? '已清理' : '失败') }}{{ row.reason ? ' · ' + row.reason : '' }}</template></el-table-column>
                <el-table-column label="单项释放"><template #default="{row}">{{ row.releasedBytes == null ? (row.state === 'SUCCEEDED' ? '未单独统计' : '—') : bytes(row.releasedBytes) }}</template></el-table-column>
            </el-table>
        </section>
        <section v-if="scan" class="platform-panel">
            <el-tabs v-model="category">
                <el-tab-pane v-for="(label, key) in categories" :key="key" :name="key" :label="label + ' · 可选 ' + (scan.candidateCounts?.[key] ?? counts[key] ?? 0)" />
            </el-tabs>
            <div v-if="category === 'cache' && scan.cacheTargetBytes" class="cache-target">
                <div>
                    <strong>可清理缓存 {{ bytes(cacheSize) }} · 受保护 {{ bytes(Math.max(0, scan.cacheBytes - cacheSize)) }}</strong>
                    <p>建议保留 {{ bytes(scan.cacheTargetBytes) }} 以便下次构建。可优先选择最久未用的缓存，也可以全选本分类。清理不影响当前服务。</p>
                </div>
                <el-button v-if="suggested.length" :disabled="busy" @click="selectSuggested">勾选建议项 · {{ bytes(suggestedSize) }}</el-button>
            </div>
            <details v-if="protectionRows.length" :key="category" :open="!rows.length" class="protected-resources">
                <summary>为什么还有 {{ protectedCount }} {{ category === 'image' ? '个镜像' : '条缓存' }}不能清理？</summary>
                <div v-for="group in protectionRows" :key="group.reason" class="protected-row">
                    <span>{{ group.reason }}</span><span>{{ group.count }} 项</span><strong>{{ bytes(group.bytes) }}</strong>
                    <span>{{ group.nextCheck ? '最早复查 ' + localTime(group.nextCheck) : group.note }}</span>
                </div>
                <small>{{ category === 'image' ? '镜像只估算独占层，实际释放空间取决于其他引用。' : '镜像与缓存可能共享同一份数据，不能直接相加。每组缓存包含关联的构建步骤。' }}</small>
            </details>
            <div class="resource-selection">
                <span>{{ categories[category] }} · 可选 {{ rows.length }} {{ category === 'cache' ? '组' : '项' }} · 预计 {{ bytes(categorySize) }}</span>
                <el-button :disabled="busy || !rows.length" @click="toggleAll">{{ categoryChecked ? '取消本分类选择' : '全选本分类' }}</el-button>
            </div>
            <el-table :data="visibleRows" empty-text="当前分类没有可安全清理的资源" @sort-change="chooseSort">
                <el-table-column width="52">
                    <template #header><el-checkbox :model-value="allChecked" :indeterminate="someChecked && !allChecked" :disabled="!visibleRows.length || busy" aria-label="全选本页" @change="togglePage" /></template>
                    <template #default="{row}"><el-checkbox :model-value="picked.has(keyOf(row))" :disabled="busy" :aria-label="row.label" @change="toggle(row, $event)" /></template>
                </el-table-column>
                <el-table-column prop="label" label="资源" min-width="185" sortable="custom">
                    <template #default="{row}">{{ row.label }}<small v-if="row.lastUsed" class="resource-last-used">上次使用 {{ localTime(row.lastUsed) }}</small></template>
                </el-table-column>
                <el-table-column label="资源大小" prop="bytes" min-width="112" sortable="custom"><template #default="{row}">{{ bytes(row.bytes) }}</template></el-table-column>
                <el-table-column prop="impact" label="影响范围" min-width="230" />
                <el-table-column label="详情" width="95"><template #default="{row}"><el-button link @click="details = row">查看编号</el-button></template></el-table-column>
            </el-table>
            <el-pagination v-if="rows.length > 12" v-model:current-page="page" :page-size="12" :total="rows.length" layout="total, prev, pager, next" />
            <el-collapse v-if="category === 'archive' && scan.history.length">
                <el-collapse-item title="查看历史任务的归档保护">
                    <el-table :data="scan.history">
                        <el-table-column prop="version" label="发行版本" width="110" />
                        <el-table-column label="镜像归档" width="130"><template #default="{row}">{{ bytes(row.imageArchiveBytes) }}</template></el-table-column>
                        <el-table-column prop="archiveProtection" label="保护原因" />
                        <el-table-column label="到期复查"><template #default="{row}">{{ localTime(row.reviewAt) }}</template></el-table-column>
                    </el-table>
                </el-collapse-item>
            </el-collapse>
            <div class="cleanup-footer">
                <div><strong>已选 {{ selection.length }} 项</strong><span>{{ selectionSummary }}</span><span>标称大小合计 {{ bytes(estimated) }}</span></div>
                <div><el-button :disabled="!selection.length || busy" @click="picked = new Set()">取消所有选择</el-button>
                    <el-button type="danger" :loading="busy" :disabled="!selection.length" @click="review = true">核对清理清单</el-button></div>
            </div>
        </section>
        <el-dialog :model-value="!!details" title="资源详情" width="min(530px, 94vw)" @close="details = null">
            <p>{{ details?.label }}</p>
            <code v-for="id in details?.cacheIds || [details?.id]" :key="id" class="resource-id">{{ id }}</code>
            <p v-if="details?.protection">{{ details.protection }}</p><p>{{ details?.impact }}</p>
        </el-dialog>
        <el-dialog v-model="review" title="确认执行以下清理" width="min(730px, 94vw)" :close-on-click-modal="false"
            :show-close="!busy" :close-on-press-escape="!busy">
            <p><strong>{{ selectionSummary }}</strong></p>
            <p>共 {{ selection.length }} 项 · 标称大小 {{ bytes(estimated) }}。镜像依赖共享层，实际释放空间以结果为准。</p>
            <p v-if="busy" role="status">已核对 {{ processed }} / {{ selection.length }} 项</p>
            <el-table :data="selection" max-height="320">
                <el-table-column label="项目" min-width="160"><template #default="{row}">{{ row.label }} · {{ row.id.slice(-8) }}</template></el-table-column>
                <el-table-column label="大小" min-width="90"><template #default="{row}">{{ bytes(row.bytes) }}</template></el-table-column>
                <el-table-column label="影响范围" min-width="215">
                    <template #default="{row}">{{ row.impact }}
                        <details v-if="row.cacheIds"><summary>核对构建步骤编号</summary>
                            <code v-for="id in row.cacheIds" :key="id" class="resource-id">{{ id }}</code>
                        </details>
                    </template>
                </el-table-column>
            </el-table>
            <template #footer><el-button :disabled="busy" @click="review = false">返回修改</el-button><el-button type="danger" :loading="busy" @click="clean">确认清理</el-button></template>
        </el-dialog>
    </main>
</template>

<script setup>
import {computed, onMounted, ref, watch} from 'vue';
import isEqual from 'lodash/isEqual';
import {platformRequest, bytes, diskUsageColor} from '@/utils/platform-console';
const categories = {archive:'历史归档', image:'Docker 镜像', cache:'构建缓存', worker:'停止的升级容器'};
const reasons = {
    container: ['已有容器引用', '运行中及已停止的容器均保留'],
    protected: ['安装与回退保护', '对应版本及任务见历史归档'],
    recent: ['旧版维护服务保留', '请检查维护服务版本'],
    external: ['仓库引用或标识不明', '无法确认独占使用'],
    sharedOrInUse: ['共享或使用中', '避免影响其他构建'],
    dependencyMount: ['依赖缓存', '保留已下载的依赖'],
    linked: ['仍有关联步骤', '其他构建步骤需要使用'],
    untaggedInput: ['源码或复制记录', '不能单凭文件名确认归属'],
    invalidTime: ['使用时间异常', '请检查构建时间和系统时钟'],
    noReclaimableBytes: ['没有可释放空间', '无需清理'],
    unknown: ['无法确认项目归属', '不操作其他项目的资源'],
};
const states = {SUCCEEDED:'已清理', FAILED:'失败', SKIPPED:'跳过', UNKNOWN:'待核对'};
const executionBatch = 4;
const scan = ref(null);
const result = ref(null);
const error = ref('');
const busy = ref(false);
const category = ref('archive');
const page = ref(1);
const picked = ref(new Set());
const review = ref(false);
const details = ref(null);
const processed = ref(0);
const sort = ref({prop:'bytes', order:'descending'});
const counts = computed(() => (scan.value?.candidates || []).reduce((out, row) => ({...out, [row.kind]:(out[row.kind] || 0) + 1}), {}));
const diskUsed = computed(() => scan.value?.diskBytes ? Math.max(0, Math.min(100, Math.floor(100 * (1 - scan.value.availableBytes / scan.value.diskBytes)))) : 0);
const selection = computed(() => (scan.value?.candidates || []).filter((row) => picked.value.has(keyOf(row))));
const estimated = computed(() => selection.value.reduce((total, row) => total + row.bytes, 0));
const rows = computed(() => (scan.value?.candidates || []).filter((row) => row.kind === category.value).sort((left,right) => {
    const difference = sort.value.prop === 'label' ? left.label.localeCompare(right.label,'zh-CN') : left.bytes - right.bytes;
    return sort.value.order === 'ascending' ? difference : -difference;
}));
/** 统一使用管理员所在时区展示最早复查时间. */
function localTime(value) {
    return value ? new Date(value).toLocaleString('zh-CN', {hour12:false}) : '—';
}
const protectionRows = computed(() => {
    const groups = category.value === 'cache' ? scan.value?.cacheProtection :
        category.value === 'image' ? scan.value?.imageProtection : null;
    return Object.entries(groups || {}).map(([key, group]) => {
        const [reason, note] = reasons[key] || reasons.unknown;
        return {...group, reason, note};
    }).sort((a,b) => b.bytes - a.bytes);
});
const protectedCount = computed(() => protectionRows.value.reduce((total,item) => total + item.count, 0));
const categorySize = computed(() => rows.value.reduce((total,item) => total + item.bytes, 0));
const cacheSize = computed(() => (scan.value?.candidates || []).reduce(
    (total, row) => total + (row.kind === 'cache' ? row.bytes : 0), 0));
const excess = computed(() => category.value === 'cache' ? Math.max(0, cacheSize.value - (scan.value?.cacheTargetBytes || 0)) : 0);
const suggested = computed(() => {
    if (!excess.value) {return [];}
    let remaining = excess.value;
    const oldest = [...rows.value].sort((a, b) => a.lastUsed.localeCompare(b.lastUsed));
    return oldest.filter((row) => {
        if (remaining <= 0) {return false;}
        remaining -= row.bytes;
        return true;
    });
});
const suggestedSize = computed(() => suggested.value.reduce((total,item) => total + item.bytes, 0));
/** 按建议容量替换缓存勾选项, 其他分类不变, 仍须核对并确认. */
function selectSuggested() {
    const next = new Set(picked.value);
    for (const row of rows.value) {next.delete(keyOf(row));}
    for (const row of suggested.value) {next.add(keyOf(row));}
    picked.value = next;
}
const visibleRows = computed(() => rows.value.slice((page.value - 1) * 12, page.value * 12));
const allChecked = computed(() => visibleRows.value.length > 0 && visibleRows.value.every((row) => picked.value.has(keyOf(row))));
const someChecked = computed(() => visibleRows.value.some((row) => picked.value.has(keyOf(row))));

/** 类型与不可变 ID 共同标识一次操作, 同名资源不会合并. */
function keyOf(row) { return row.kind + ':' + row.id; }
/** 保留跨分类选择, 执行前逐批复核保护情况. */
function toggle(row, checked) {
    const next = new Set(picked.value);
    if (checked) {next.add(keyOf(row));}
    if (!checked) {next.delete(keyOf(row));}
    picked.value = next;
}
/** 分类分页只批量操作眼前显示的资源. */
function togglePage(checked) {
    const next = new Set(picked.value);
    for (const row of visibleRows.value) {
        if (checked) {next.add(keyOf(row));}
        else {next.delete(keyOf(row));}
    }
    picked.value = next;
}
const categoryChecked = computed(() => rows.value.length > 0 && rows.value.every(row => picked.value.has(keyOf(row))));
const selectionSummary = computed(() => Object.entries(categories).map(([key, label]) => {
    const count = selection.value.filter(row => row.kind === key).length;
    return count ? label + ' ' + count + ' 项' : '';
}).filter(Boolean).join('、'));
const usage = computed(() => [
    {label:'镜像', size:scan.value.imageBytes, note:scan.value.imageCount + ' 个镜像 · ' + scan.value.containerCount + ' 个容器'},
    {label:'构建缓存', size:scan.value.cacheBytes, note:scan.value.cacheCount + ' 条 · 可清理 ' + bytes(cacheSize.value)},
    {label:'升级任务', size:scan.value.upgradeBytes, note:'含受保护的备份'},
    {label:'日志和归档', size:scan.value.logBytes, note:'按保留策略管理'},
]);
/** 仅勾选或取消当前分类, 不改变其他分类已明确选中的项目. */
function toggleAll() {
    const next = new Set(picked.value);
    for (const row of rows.value) {
        if (categoryChecked.value) {next.delete(keyOf(row));}
        else {next.add(keyOf(row));}
    }
    picked.value = next;
}
/** 首次确认后, 同时比对每项资源的身份、大小、归属和影响范围. */
function sameCandidate(original, current) {
    return Boolean(current) && isEqual(original, current);
}
/** 排序更新后从第一页检查结果. */
function chooseSort(value) { sort.value = value; page.value = 1; }
/** 重新获取带签名的只读清单. */
async function load() {
    if (busy.value) {return;}
    busy.value = true;
    error.value = '';
    scan.value = null;
    picked.value = new Set();
    try {
        const first = !result.value && !processed.value;
        scan.value = await platformRequest('resource-preview');
        if (first && !rows.value.length && scan.value.candidates.length) {
            category.value = scan.value.candidates.reduce((a,b) => a.bytes >= b.bytes ? a : b).kind;
        }
        page.value = 1;
    }
    catch (failure) { error.value = failure.message; }
    finally { busy.value = false; }
}
/** 仅提交最后确认窗口中展示的资源, 结束后自动复盘. */
async function clean() {
    if (busy.value || !review.value || !selection.value.length) {return;}
    const confirmed = selection.value.slice();
    const availableBefore = scan.value.availableBytes;
    const items = [];
    let current = scan.value;
    let reportedBytes = 0;
    processed.value = 0;
    busy.value = true;
    result.value = null;
    let failureText = '';
    try {
        for (let i = 0; i < confirmed.length;) {
            if (i > 0 || current.expires <= Date.now() / 1000) {current = await platformRequest('resource-preview');}
            const eligible = new Map(current.candidates.map((row) => [keyOf(row), row]));
            // 每次只提交一组关联缓存, 避免慢操作阻塞其他批次.
            const batch = confirmed.slice(i, i + (confirmed[i].kind === 'cache' ? 1 : executionBatch))
                .filter(row => row.kind === confirmed[i].kind);
            i += batch.length;
            const approved = batch.filter((row) => sameCandidate(row, eligible.get(keyOf(row))));
            for (const row of batch) {
                if (!approved.includes(row)) {items.push({label: row.label, state: 'SKIPPED', reason: '资源或保护条件已变化'});}
            }
            if (approved.length) {
                const {plan, expires} = current;
                try {
                    const reply = await platformRequest('resource-cleanup', {selected: approved.map(keyOf), plan, expires}, {timeout: batch[0].kind === 'cache' ? 340000 : 95000});
                    items.push(...reply.items);
                    reportedBytes += reply.reportedBytes || 0;
                } catch (failure) {
                    for (const row of approved) {items.push({label: row.label, state: 'UNKNOWN', reason: '本批结果未返回，请重新盘点核对'});}
                    processed.value += batch.length;
                    throw failure;
                }
            }
            processed.value += batch.length;
        }
    } catch (failure) {
        failureText = failure.message;
        for (const row of confirmed.slice(processed.value)) {items.push({label: row.label, state: 'SKIPPED', reason: '此前批次中断，未提交'});}
    }
    finally {
        busy.value = false;
        review.value = false;
    }
    await load();
    result.value = {
        items, reportedBytes,
        counts: Object.fromEntries(Object.keys(states).map((state) => [state, items.filter((row) => row.state === state).length])),
        diskChangeBytes: scan.value ? scan.value.availableBytes - availableBefore : null,
    };
    if (failureText) {error.value = failureText;}
}
watch(category, () => { page.value = 1; });
onMounted(load);
</script>
<style scoped>
.resource-overview {display:grid; grid-template-columns:minmax(240px,1.6fr) repeat(4,minmax(126px,1fr)); gap:12px; align-items:center;}
.disk-summary {display:flex; align-items:center; gap:12px; padding:10px 14px; background:var(--el-color-primary-light-9); border-radius:14px;}
.resource-overview strong,.resource-overview small {display:block;}
.resource-overview strong {font-size:22px; font-variant-numeric:tabular-nums; margin:5px 0; color:var(--el-text-color-primary);}
.resource-overview small {font-size:13px; color:var(--el-text-color-secondary);}
.resource-head p {margin:0;}
.resource-selection {margin:10px 0;}
@media(max-width:1180px) {.resource-overview {grid-template-columns:repeat(2,minmax(0,1fr));} .disk-summary {grid-column:1/-1;}}

.resource-head,.cleanup-footer,.resource-selection {display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; gap:10px;}
.resource-head h2,.resource-head p {margin:0;}
.resource-head {padding-bottom:4px;}
.resource-selection {padding-block:6px;}
.cache-target {display:flex; align-items:center; justify-content:space-between; gap:12px; flex-wrap:wrap;
    background:var(--el-color-primary-light-9); padding:14px 16px; border-radius:9px;}
.cache-target p {margin:5px 0 0; line-height:1.6;}
.protected-resources {margin:14px 0; color:var(--el-text-color-regular);}
.protected-resources summary, .cache-target strong {color:var(--el-color-primary);}
summary {cursor:pointer; padding:6px 0;}
.protected-row {display:grid; grid-template-columns:minmax(0,2fr) minmax(0,1fr) minmax(0,1.25fr) minmax(0,3fr); overflow-wrap:anywhere; gap:8px; padding:7px 0; font-variant-numeric:tabular-nums;}
.protected-resources small {display:block; margin-top:8px; font-size:13px;}
.cleanup-footer span {margin-right:12px;}
.cleanup-footer {position:sticky; bottom:0; z-index:3; background:#fff; padding:10px 0; border-top:1px solid var(--el-border-color-lighter);}
.cleanup-footer strong {margin-right:10px;}
.resource-id {display:block; overflow-wrap:anywhere;}
.resource-last-used {display:block; color:var(--el-text-color-regular);}
</style>
