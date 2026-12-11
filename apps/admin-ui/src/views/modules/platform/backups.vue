<template>
    <main class="platform-console">
        <section class="platform-panel">
            <header class="backup-heading">
                <div><h2>数据备份</h2><p class="platform-muted">展示离线升级与结构迁移自动生成的备份。发生维护任务中断时，由版本与更新按原任务验证及恢复。</p></div>
                <el-button :loading="busy" @click="load">刷新备份记录</el-button>
            </header>
            <el-alert v-if="error" :title="error" type="warning" :closable="false" />
            <el-tabs v-if="scan" v-model="category">
                <el-tab-pane label="升级前备份" name="upgrade" />
                <el-tab-pane label="结构迁移前备份" name="startup" />
            </el-tabs>
            <el-table v-if="scan" :data="rows" empty-text="暂无此类备份记录">
                <el-table-column v-if="category === 'upgrade'" prop="version" label="升级目标" width="115" />
                <el-table-column label="记录时间" min-width="158"><template #default="{row}">{{ time(row.updatedAt || row.time) }}</template></el-table-column>
                <el-table-column label="数据库" min-width="105"><template #default="{row}">{{ bytes(row.databaseBackupBytes) }}</template></el-table-column>
                <el-table-column v-if="category === 'upgrade'" label="上传资源"><template #default="{row}">{{ bytes(row.uploadsBackupBytes) }}</template></el-table-column>
                <el-table-column label="备份登记" min-width="125"><template #default="{row}"><el-tag :type="row.backupComplete ? 'success' : 'warning'">{{ row.backupComplete ? '有校验记录' : '记录不完整' }}</el-tag></template></el-table-column>
                <el-table-column label="编号" width="90"><template #default="{row}"><el-button link @click="selected = row.id">查看</el-button></template></el-table-column>
            </el-table>
            <el-pagination v-if="scan" v-model:current-page="page" :page-size="12" :total="backups.length" layout="total, prev, pager, next" />
        </section>
        <el-dialog :model-value="!!selected" title="备份记录编号" @close="selected = ''" width="min(500px, 94vw)"><code>{{ selected }}</code></el-dialog>
    </main>
</template>
<script setup>
import {computed, onMounted, ref, watch} from 'vue';
import {platformRequest, bytes, time} from '@/utils/platform-console';
const scan = ref(null);
const category = ref('upgrade');
const page = ref(1);
const busy = ref(false);
const error = ref('');
const selected = ref('');
const backups = computed(() => category.value === 'upgrade' ? (scan.value?.history || []).filter((row) => row.backupBytes > 0 || row.backupComplete) : scan.value?.startupBackups || []);
const rows = computed(() => backups.value.slice((page.value - 1) * 12, page.value * 12));

/** 仅读取维护卷登记状态, 原备份内容及恢复权限保留在维护服务. */
async function load() {
    busy.value = true;
    error.value = '';
    try { scan.value = await platformRequest('resource-preview'); page.value = 1; }
    catch (failure) { error.value = failure.message; }
    finally { busy.value = false; }
}
watch(category, () => { page.value = 1; });
onMounted(load);
</script>
<style scoped>
.backup-heading {display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:10px;}
.backup-heading h2 {margin:0;}
</style>
