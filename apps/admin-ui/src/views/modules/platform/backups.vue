<template>
    <main class="platform-console">
        <section class="platform-panel">
            <header class="backup-heading">
                <p class="platform-muted">升级前保存数据库和上传文件。保留最近 3 份成功升级备份，较早的备份满 3 天后经校验自动清理。恢复时请到「版本与更新」打开中断任务。</p>
                <el-button :loading="busy" :disabled="!!checking" @click="load">刷新备份记录</el-button>
            </header>
            <el-alert v-if="error" :title="error" type="warning" :closable="false" />
            <el-tabs v-if="scan" v-model="category">
                <el-tab-pane :label="'升级前备份 · ' + upgradeBackups.length" name="upgrade" />
                <el-tab-pane :label="'结构迁移前备份 · ' + (scan.startupBackups || []).length" name="startup" />
            </el-tabs>
            <el-table v-if="scan" :data="rows" empty-text="暂无此类备份记录">
                <el-table-column v-if="category === 'upgrade'" prop="version" label="升级目标" width="115" />
                <el-table-column label="记录时间" min-width="158"><template #default="{row}">{{ time(row.updatedAt || row.time) }}</template></el-table-column>
                <el-table-column label="数据库" min-width="105"><template #default="{row}">{{ bytes(row.databaseBackupBytes) }}</template></el-table-column>
                <el-table-column v-if="category === 'upgrade'" label="上传资源"><template #default="{row}">{{ bytes(row.uploadsBackupBytes) }}</template></el-table-column>
                <el-table-column label="完整性登记" min-width="150"><template #default="{row}"><el-tag :type="row.rotatedAt ? 'info' : row.backupComplete ? 'success' : 'warning'">{{ row.rotatedAt ? '已自动清理' : row.backupComplete ? '已登记校验信息' : '记录不完整' }}</el-tag></template></el-table-column>
                <el-table-column label="操作" min-width="200">
                    <template #default="{row}">
                        <el-button link @click="selected = row.id">查看编号</el-button>
                        <el-button v-if="!row.rotatedAt" link type="primary" :loading="checking === row.id" :disabled="!!checking"
                            @click="check(row.id)">校验完整性</el-button>
                        <el-tag v-if="checks[row.id] !== undefined" :type="checks[row.id] ? 'success' : 'danger'">
                            {{ checks[row.id] ? '摘要相符' : '不完整' }}
                        </el-tag>
                    </template>
                </el-table-column>
            </el-table>
            <p v-if="scan && backups.length" class="platform-muted">盘点时读取备份登记。点击校验可核对实际文件摘要，耗时取决于备份大小。</p>
            <el-pagination v-if="backups.length > 12" v-model:current-page="page" :page-size="12" :total="backups.length" layout="total, prev, pager, next" />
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
const checking = ref('');
const checks = ref({});
const upgradeBackups = computed(() => (scan.value?.history || []).filter((row) => row.backupBytes > 0 || row.backupComplete || row.backupRegistered));
const backups = computed(() => category.value === 'upgrade' ? upgradeBackups.value : scan.value?.startupBackups || []);
const rows = computed(() => backups.value.slice((page.value - 1) * 12, page.value * 12));

/** 仅读取维护卷登记状态, 原备份内容及恢复权限保留在维护服务. */
async function load() {
    busy.value = true;
    error.value = '';
    try { scan.value = await platformRequest('backup-inventory'); checks.value = {}; page.value = 1; }
    catch (failure) { error.value = failure.message; }
    finally { busy.value = false; }
}
/** 仅触发持久备份的只读摘要核验, 耗时取决于已有文件大小. */
async function check(id) {
    if (checking.value) return;
    checking.value = id;
    error.value = '';
    try {
        const reply = await platformRequest('backup-check', {id, kind: category.value}, {timeout: 115000});
        checks.value[id] = Boolean(reply.valid);
    } catch (failure) {
        error.value = failure.message;
    } finally {
        checking.value = '';
    }
}
watch(category, () => { page.value = 1; });
onMounted(load);
</script>
<style scoped>
.backup-heading {display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:10px;}
</style>
