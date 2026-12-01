<template>
    <main class="platform-console">
        <el-alert
            v-if="error || message"
            :title="error || message"
            :type="error ? 'warning' : 'info'"
            :closable="false"
        />
        <el-descriptions v-if="release" title="当前安装" :column="2" border>
            <el-descriptions-item label="软件版本">{{
                release.version || '待登记'
            }}</el-descriptions-item>
            <el-descriptions-item label="构建时间">{{
                time(release.builtAt)
            }}</el-descriptions-item>
            <el-descriptions-item label="首次安装">{{
                time(release.installedAt)
            }}</el-descriptions-item>
            <el-descriptions-item label="最近更新">{{
                time(release.updatedAt)
            }}</el-descriptions-item>
        </el-descriptions>
        <h2 style="margin-top: 24px">离线升级</h2>
        <p>
            仅接受与本机架构匹配、由预置信任公钥签名的发行包。升级会短暂停止应用，任务在独立维护服务中持续执行。
        </p>
        <p>微信小程序发布独立进行，本入口只更新服务器应用。</p>
        <input
            type="file"
            accept=".zip"
            :disabled="busy || active"
            @change="choose"
            aria-label="选择签名离线发行包"
        />
        <el-button type="primary" :disabled="!file || active" :loading="busy" @click="upload"
            >上传并校验</el-button
        >
        <section v-if="busy && file" class="platform-panel">
            <strong>{{ file.name }}</strong>
            <p>{{ bytes(uploaded) }} / {{ bytes(file.size) }} · 已耗时 {{ uploadElapsed }}</p>
            <el-progress :percentage="progress" />
            <p v-if="uploaded < file.size">
                {{ speed > 0 ? bytes(speed) + '/s' : '正在测量上传速度' }} ·
                {{
                    speed > 0
                        ? '预计剩余 ' + Math.ceil((file.size - uploaded) / speed) + ' 秒'
                        : '暂无法估算剩余时间'
                }}
            </p>
            <p v-else>文件已上传，服务器正在校验。</p>
        </section>
        <section v-if="watching && selectedId" class="platform-panel">
            <el-button link @click="openProgress">在当前标签页查看执行进度</el-button>
            <p v-if="connection">{{ connection }}</p>
            <p v-if="currentStage">
                {{ progressLabel(currentStage.stage) }} ·
                {{
                    currentStage.recoveryRequired
                        ? '需要人工恢复'
                        : progressLabel(currentStage.status)
                }}
            </p>
            <el-progress
                v-if="currentStage?.work?.total"
                :percentage="
                    Math.floor((currentStage.work.completed * 100) / currentStage.work.total)
                "
            />
        </section>
        <el-button
            v-if="validated"
            type="primary"
            :disabled="busy || active"
            @click="confirm(validated.id)"
            >确认升级至 {{ validated.version }}</el-button
        >
        <h2 style="margin: 24px 0 16px">升级与恢复记录</h2>
        <el-table :data="jobs || []" empty-text="尚无升级记录">
            <el-table-column prop="version" label="目标版本" />
            <el-table-column label="状态" min-width="155"
                ><template #default="{row}"
                    ><el-tag :type="tone(row.status)">{{
                        progressLabel(row.status)
                    }}</el-tag></template
                ></el-table-column
            >
            <el-table-column label="阶段" min-width="170"
                ><template #default="{row}">{{
                    progressLabel(row.stage)
                }}</template></el-table-column
            >
            <el-table-column label="最近变化" min-width="175"
                ><template #default="{row}">{{ time(row.updatedAt) }}</template></el-table-column
            >
            <el-table-column label="操作"
                ><template #default="{row}"
                    ><el-button link @click="viewTask(row)">查看进度</el-button
                    ><el-button
                        v-if="row.status === 'VALIDATED'"
                        link
                        :disabled="active"
                        @click="confirm(row.id)"
                        >确认升级</el-button
                    ><el-button v-if="row.recoverable" link type="danger" @click="recover(row.id)"
                        >恢复备份</el-button
                    ></template
                ></el-table-column
            >
        </el-table>
        <el-dialog
            :model-value="showDetails"
            title="任务记录"
            class="studio-scroll-dialog"
            width="min(660px, 94vw)"
            @close="showDetails = false"
        >
            <div class="platform-dialog-scroll">
                <el-timeline>
                    <el-timeline-item
                        v-for="(event, index) in events"
                        :key="index"
                        :timestamp="eventTime(event.time)"
                        :type="event.failed ? 'danger' : event.end ? 'success' : 'primary'"
                    >
                        <strong>{{ progressLabel(event.stage) }}</strong>
                        <p
                            v-if="
                                event.message &&
                                progressMessage(event.message) !== progressLabel(event.stage)
                            "
                        >
                            {{ progressMessage(event.message) }}
                        </p>
                        <small v-if="event.end">耗时 {{ event.duration }}</small>
                    </el-timeline-item>
                </el-timeline>
            </div>
        </el-dialog>
    </main>
</template>
<script setup>
import {ref, computed, onMounted, onBeforeUnmount} from 'vue';
import {ElMessageBox} from 'element-plus';
import {platformRequest, usePlatformSnapshot, time, tone, bytes} from '@/utils/platform-console';
import {
    elapsed,
    eventTime,
    progressLabel,
    progressMessage,
    timeline,
    activeTaskKey,
} from '@/../static/maintenance/progress-model';
const {data: jobs, error, load} = usePlatformSnapshot('jobs', 5000);
const {data: release} = usePlatformSnapshot('release', 15000);
const file = ref(null);
const validated = ref(null);
const busy = ref(false);
const submitting = ref(false);
const watching = ref(false);
const uploaded = ref(0);
const speed = ref(0);
const startedAt = ref(null);
const now = ref(Date.now());
const message = ref('');
const selectedId = ref(null);
const currentStage = ref(null);
const showDetails = ref(false);
const connection = ref('');
const progress = computed(() =>
    file.value ? Math.min(100, Math.floor((uploaded.value * 100) / file.value.size)) || 0 : 0
);
const uploadElapsed = computed(() => elapsed(startedAt.value, new Date(now.value).toISOString()));
const events = computed(() =>
    timeline(
        currentStage.value?.id === selectedId.value
            ? currentStage.value
            : jobs.value?.find((job) => job.id === selectedId.value)
    )
);
const active = computed(
    () =>
        submitting.value ||
        jobs.value?.some(
            (job) =>
                !['SUCCEEDED', 'FAILED_RECOVERED', 'FAILED', 'RESTORED', 'VALIDATED'].includes(
                    job.status
                )
        )
);
let timer;
let polling = false;

/** 从独立状态接口读取实际任务, 短暂失联仅更新连接提示. */
async function poll() {
    now.value = Date.now();
    if (!watching.value || polling) {
        return;
    }
    polling = true;
    const id = selectedId.value;
    try {
        const response = await window.fetch('/maintenance-progress/status', {
            cache: 'no-store',
            signal: window.AbortSignal.timeout(6500),
        });
        if (response.status === 401) {
            connection.value = '进度凭证已失效，请从任务列表重新打开。';
        } else if (!response.ok) {
            throw new Error();
        } else {
            const data = await response.json();
            if (selectedId.value === id && data.id === id) {
                currentStage.value = data;
                connection.value = '';
            }
        }
    } catch {
        connection.value = '正在重新连接维护服务…';
    } finally {
        polling = false;
    }
}

/** 签发HttpOnly进度凭证, 浏览器只持有非敏感任务编号. */
async function watchTask(id) {
    const grant = await platformRequest('progress-ticket', {id});
    selectedId.value = grant.id;
    currentStage.value = null;
    watching.value = true;
    await poll();
}

/** 在独立页继续查看, 管理进程停止时仍能刷新. */
function openProgress() {
    window.location.assign('/maintenance-progress');
}

/** 从任务历史重新取得只读权限并查看执行详情. */
async function viewTask(row) {
    selectedId.value = row.id;
    currentStage.value = null;
    showDetails.value = true;
    try {
        await watchTask(row.id);
    } catch (failure) {
        connection.value = failure.response?.data?.msg || failure.message;
    }
}

onMounted(() => {
    if (sessionStorage.getItem(activeTaskKey)) {
        window.location.replace('/maintenance-progress');
        return;
    }
    timer = setInterval(poll, 1000);
});
onBeforeUnmount(() => clearInterval(timer));

/** 选择发行文件时清空上次尚未确认的展示状态. */
function choose(event) {
    file.value = event.target.files?.[0] || null;
    validated.value = null;
    message.value = '';
}
/** 真实上传字节进度与后续校验阶段分别展示. */
async function upload() {
    if (!file.value || busy.value) {
        return;
    }
    busy.value = true;
    error.value = '';
    uploaded.value = 0;
    speed.value = 0;
    startedAt.value = new Date().toISOString();
    try {
        await watchTask(null);
        validated.value = await platformRequest('packages', file.value, {
            headers: {
                'Content-Type': 'application/octet-stream',
                'X-Upgrade-Task': selectedId.value,
            },
            timeout: 900000,
            onUploadProgress(event) {
                uploaded.value = Math.min(event.loaded, file.value.size);
                speed.value =
                    event.rate ||
                    (uploaded.value * 1000) /
                        Math.max(1000, Date.now() - Date.parse(startedAt.value));
            },
        });
        message.value = '签名、文件、架构与服务校验通过，请确认升级。';
        await load();
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        busy.value = false;
    }
}
/** 明确确认停机更新后提交任务, 页面关闭不会中断工作容器. */
async function confirm(id) {
    if (submitting.value) {
        return;
    }
    submitting.value = true;
    try {
        await ElMessageBox.confirm('将备份数据并短暂停止应用，确认开始升级？', '确认离线升级');
        await watchTask(id);
        sessionStorage.setItem(activeTaskKey, id);
        try {
            await platformRequest('confirm', {id});
            openProgress();
        } catch (failure) {
            await poll();
            if (
                currentStage.value &&
                !['VALIDATED', 'WAITING'].includes(currentStage.value.status)
            ) {
                openProgress();
            } else if (!currentStage.value) {
                openProgress();
            } else {
                sessionStorage.removeItem(activeTaskKey);
                throw failure;
            }
        }
    } catch (failure) {
        if (failure instanceof Error) {
            error.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        submitting.value = false;
    }
}
/** 只对维护中失败任务恢复数据库、上传文件及原镜像的一致备份. */
async function recover(id) {
    if (submitting.value) {
        return;
    }
    submitting.value = true;
    try {
        await ElMessageBox.confirm(
            '恢复停机前的数据库、上传文件和应用镜像，确认继续？',
            '恢复失败升级'
        );
        await watchTask(id);
        sessionStorage.setItem(activeTaskKey, id);
        try {
            await platformRequest('restore', {id});
            openProgress();
        } catch (failure) {
            sessionStorage.removeItem(activeTaskKey);
            throw failure;
        }
    } catch (failure) {
        if (failure instanceof Error) {
            error.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        submitting.value = false;
    }
}
</script>
