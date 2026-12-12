<template>
    <div v-if="queue.enabled" class="queue-toolbar" aria-label="业务提醒">
        <el-radio-group :model-value="queue.mode" :disabled="queue.busy"
            aria-label="提醒状态" @change="switchMode">
            <el-radio-button value="ALL">全部业务</el-radio-button>
            <el-radio-button value="PENDING">待办</el-radio-button>
            <el-radio-button value="IGNORED">已忽略</el-radio-button>
        </el-radio-group>
        <template v-if="queue.active">
            <span class="queue-count">{{ queue.total }} 条</span>
            <el-button v-if="queue.selected.length" :disabled="loading || queue.busy" @click="change(false)">
                {{ queue.mode === 'PENDING' ? '忽略所选' : '恢复所选' }}（{{ queue.selected.length }}）
            </el-button>
            <el-button :disabled="loading || queue.busy || (!queue.total && queue.mode === 'PENDING')" @click="change(true)">
                {{ queue.mode === 'PENDING' ? '忽略全部待办' : '恢复全部提醒' }}
            </el-button>
        </template>
        <el-alert v-if="queue.error" :title="queue.error" type="warning" :closable="false" />
    </div>
</template>

<script setup>
const props = defineProps({queue:{type:Object, required:true}, loading:Boolean});
const emit = defineEmits(['reload']);

/** 将提醒筛选应用到现有业务列表. */
function switchMode(mode) {
    props.queue.setMode(mode);
    emit('reload');
}

/** 更新提醒后回到第一页面, 避免最后一页变成空页. */
async function change(all) {
    if (await props.queue.change({all})) emit('reload');
}
</script>

<style scoped>
.queue-toolbar {display:flex; flex-wrap:wrap; align-items:center; gap:8px 12px; margin:0 0 14px;}
.queue-count {color:var(--el-text-color-secondary); font-size:13px;}
</style>
