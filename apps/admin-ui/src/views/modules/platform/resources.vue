<template>
    <main class="platform-console">
        <section class="platform-panel resource-head">
            <div><h2>历史资源清理</h2><p class="platform-muted">只操作确认清单中的具体资源。运行版本、回退所需文件与有效备份由系统保护。</p></div>
            <el-button :loading="busy" @click="load">重新盘点</el-button>
        </section>
        <el-alert v-if="error" :title="error" type="warning" :closable="false" />
        <section v-if="scan" class="platform-panel">
            <el-descriptions :column="3" border>
                <el-descriptions-item label="磁盘占用"><el-progress :percentage="diskUsed" :color="diskUsageColor(diskUsed)" />剩余 {{ bytes(scan.availableBytes) }}</el-descriptions-item>
                <el-descriptions-item label="Docker 镜像">{{ scan.imageCount }} 个 · {{ bytes(scan.imageBytes) }}</el-descriptions-item>
                <el-descriptions-item label="构建缓存">{{ scan.cacheCount }} 条 · {{ bytes(scan.cacheBytes) }}</el-descriptions-item>
                <el-descriptions-item label="历史任务文件">{{ bytes(scan.upgradeBytes) }}</el-descriptions-item>
                <el-descriptions-item label="运行日志和归档">{{ bytes(scan.logBytes) }}</el-descriptions-item>
                <el-descriptions-item label="容器">{{ scan.containerCount }} 个</el-descriptions-item>
            </el-descriptions>
        </section>
        <section v-if="result" class="platform-panel" role="status">
            <h3>本次清理结果</h3>
            <p>成功 {{ result.counts.SUCCEEDED }} · 失败 {{ result.counts.FAILED }} · 跳过 {{ result.counts.SKIPPED }}</p>
            <p v-if="result.diskChangeBytes != null">可归属释放 {{ bytes(result.reportedBytes) }} · 磁盘可用净变化 {{ result.diskChangeBytes < 0 ? '减少 ' : '增加 ' }}{{ bytes(Math.abs(result.diskChangeBytes)) }}</p>
            <el-table :data="result.items">
                <el-table-column prop="label" label="资源" />
                <el-table-column label="结果"><template #default="{row}">{{ states[row.state] || (row.success ? '已清理' : '失败') }}{{ row.reason ? ' · ' + row.reason : '' }}</template></el-table-column>
                <el-table-column label="可归属释放"><template #default="{row}">{{ row.releasedBytes == null ? '—' : bytes(row.releasedBytes) }}</template></el-table-column>
            </el-table>
        </section>
        <section v-if="scan" class="platform-panel">
            <el-tabs v-model="category">
                <el-tab-pane v-for="(label, key) in categories" :key="key" :name="key" :label="label + ' ' + (scan.candidateCounts?.[key] ?? counts[key] ?? 0)" />
            </el-tabs>
            <div v-if="category === 'cache'" class="cache-boundary">
                <p>超过七天且可确认归属本项目的未共享构建记录才会列入清单。</p>
                <span v-for="(group, key) in scan.cacheProtection" :key="key">{{ cacheReasons[key] }} {{ group.count }} 条 · {{ bytes(group.bytes) }}</span>
            </div>
            <p v-if="scan.candidateCounts?.[category] > rows.length" class="platform-muted">本次显示该分类预计释放空间最多的 100 项。完成后可重新盘点。</p>
            <el-table :data="visibleRows" empty-text="当前分类没有可安全清理的资源" @sort-change="chooseSort">
                <el-table-column width="52">
                    <template #header><el-checkbox :model-value="allChecked" :indeterminate="someChecked && !allChecked" :disabled="!visibleRows.length || busy" aria-label="全选本页" @change="togglePage" /></template>
                    <template #default="{row}"><el-checkbox :model-value="picked.has(keyOf(row))" :disabled="busy" :aria-label="row.label" @change="toggle(row, $event)" /></template>
                </el-table-column>
                <el-table-column prop="label" label="资源" min-width="165" sortable="custom" />
                <el-table-column label="预计释放" prop="bytes" min-width="112" sortable="custom"><template #default="{row}">{{ bytes(row.bytes) }}</template></el-table-column>
                <el-table-column prop="impact" label="影响范围" min-width="230" />
                <el-table-column label="详情" width="95"><template #default="{row}"><el-button link @click="details = row">查看编号</el-button></template></el-table-column>
            </el-table>
            <el-pagination v-model:current-page="page" :page-size="12" :total="rows.length" layout="total, prev, pager, next" />
            <el-collapse v-if="category === 'archive' && scan.history.length">
                <el-collapse-item title="查看历史任务的归档保护">
                    <el-table :data="scan.history.slice(0,20)">
                        <el-table-column prop="version" label="发行版本" width="110" />
                        <el-table-column label="镜像归档" width="130"><template #default="{row}">{{ bytes(row.imageArchiveBytes) }}</template></el-table-column>
                        <el-table-column prop="archiveProtection" label="保护原因" />
                    </el-table>
                </el-collapse-item>
            </el-collapse>
            <div class="cleanup-footer">
                <div><strong>已选 {{ selection.length }} / 24 项</strong><span>预计释放 {{ bytes(estimated) }}</span></div>
                <div><el-button :disabled="!selection.length || busy" @click="picked = new Set()">取消所有选择</el-button>
                    <el-button type="danger" :loading="busy" :disabled="!selection.length" @click="review = true">核对清理清单</el-button></div>
            </div>
        </section>
        <el-dialog :model-value="!!details" title="资源详情" width="min(530px, 94vw)" @close="details = null">
            <p>{{ details?.label }}</p><code class="resource-id">{{ details?.id }}</code>
            <p v-if="details?.protection">{{ details.protection }}</p><p>{{ details?.impact }}</p>
        </el-dialog>
        <el-dialog v-model="review" title="确认执行以下清理" width="min(660px, 94vw)" :close-on-click-modal="false"
            :show-close="!busy" :close-on-press-escape="!busy">
            <p>共 {{ selection.length }} 项 · 预计释放 {{ bytes(estimated) }}</p>
            <el-table :data="selection" max-height="320">
                <el-table-column label="项目" min-width="160"><template #default="{row}">{{ row.label }} · {{ row.id.slice(-8) }}</template></el-table-column>
                <el-table-column prop="impact" label="影响范围" min-width="215" />
            </el-table>
            <template #footer><el-button :disabled="busy" @click="review = false">返回修改</el-button><el-button type="danger" :loading="busy" @click="clean">确认清理</el-button></template>
        </el-dialog>
    </main>
</template>

<script setup>
import {computed, onMounted, ref, watch} from 'vue';
import {platformRequest, bytes, diskUsageColor} from '@/utils/platform-console';
const categories = {archive:'历史归档', image:'Docker 镜像', cache:'构建缓存', worker:'停止的升级容器'};
const cacheReasons = {sharedOrInUse:'共享或使用中', dependencyMount:'项目依赖缓存保留', unknown:'无法确认归属', recentOrUnverified:'近期使用或时间不明', noReclaimableBytes:'无可回收空间'};
const states = {SUCCEEDED:'已清理', FAILED:'失败', SKIPPED:'跳过'};
const scan = ref(null);
const result = ref(null);
const error = ref('');
const busy = ref(false);
const category = ref('archive');
const page = ref(1);
const picked = ref(new Set());
const review = ref(false);
const details = ref(null);
const sort = ref({prop:'bytes', order:'descending'});
const counts = computed(() => (scan.value?.candidates || []).reduce((out, row) => ({...out, [row.kind]:(out[row.kind] || 0) + 1}), {}));
const diskUsed = computed(() => scan.value?.diskBytes ? Math.max(0, Math.min(100, Math.floor(100 * (1 - scan.value.availableBytes / scan.value.diskBytes)))) : 0);
const selection = computed(() => (scan.value?.candidates || []).filter((row) => picked.value.has(keyOf(row))));
const estimated = computed(() => selection.value.reduce((total, row) => total + row.bytes, 0));
const rows = computed(() => (scan.value?.candidates || []).filter((row) => row.kind === category.value).sort((left,right) => {
    const difference = sort.value.prop === 'label' ? left.label.localeCompare(right.label,'zh-CN') : left.bytes - right.bytes;
    return sort.value.order === 'ascending' ? difference : -difference;
}));
const visibleRows = computed(() => rows.value.slice((page.value - 1) * 12, page.value * 12));
const allChecked = computed(() => visibleRows.value.length > 0 && visibleRows.value.every((row) => picked.value.has(keyOf(row))));
const someChecked = computed(() => visibleRows.value.some((row) => picked.value.has(keyOf(row))));

/** 类型与不可变 ID 共同标识一次操作, 同名资源不会合并. */
function keyOf(row) { return row.kind + ':' + row.id; }
/** 保留跨分类选择, 单次最多执行 24 条. */
function toggle(row, checked) {
    const next = new Set(picked.value);
    if (checked && next.size < 24) next.add(keyOf(row));
    if (!checked) next.delete(keyOf(row));
    picked.value = next;
}
/** 分类分页只批量操作眼前显示的资源. */
function togglePage(checked) {
    for (const row of visibleRows.value) toggle(row, checked);
}
/** 排序更新后从第一页检查结果. */
function chooseSort(value) { sort.value = value; page.value = 1; }
/** 重新获取带签名的只读清单. */
async function load() {
    if (busy.value) return;
    busy.value = true;
    error.value = '';
    scan.value = null;
    picked.value = new Set();
    try { scan.value = await platformRequest('resource-preview'); page.value = 1; }
    catch (failure) { error.value = failure.message; }
    finally { busy.value = false; }
}
/** 仅提交最后确认窗口中展示的资源, 结束后自动复盘. */
async function clean() {
    if (busy.value || !review.value || !selection.value.length) return;
    const selected = selection.value.map(keyOf);
    const {plan, expires} = scan.value;
    busy.value = true;
    result.value = null;
    let failureText = '';
    try {
        const value = await platformRequest('resource-cleanup', {selected, plan, expires});
        result.value = {...value, counts:value.counts || {SUCCEEDED:value.items.filter((row) => row.success).length,
            FAILED:value.items.filter((row) => !row.success).length, SKIPPED:0}};
    } catch (failure) { failureText = failure.message; }
    finally {
        busy.value = false;
        review.value = false;
    }
    await load();
    if (failureText) error.value = failureText;
}
watch(category, () => { page.value = 1; });
onMounted(load);
</script>
<style scoped>
.resource-head,.cleanup-footer {display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between; gap:10px;}
.resource-head h2 {margin:0;}
.cache-boundary {padding:10px 0; color:var(--el-text-color-secondary);}
.cache-boundary p {margin:0 0 8px;}
.cache-boundary span,.cleanup-footer span {margin-right:12px;}
.cleanup-footer {position:sticky; bottom:0; z-index:3; background:#fff; padding:10px 0; border-top:1px solid var(--el-border-color-lighter);}
.cleanup-footer strong {margin-right:10px;}
.resource-id {overflow-wrap:anywhere;}
</style>
