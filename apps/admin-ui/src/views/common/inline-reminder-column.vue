<template>
    <el-table-column v-if="queue.enabled" label="提醒" :width="queue.active ? 145 : 112">
        <template #default="{row}">
            <div v-if="row.reminder" class="inline-reminder" @click.stop>
                <el-checkbox v-if="queue.active"
                    :model-value="queue.selected.some((item) => item.id === row.reminder.id)"
                    :disabled="queue.busy || loading" :aria-label="'选择提醒 ' + row.reminder.id"
                    @change="queue.select(row, $event)" />
                <el-button link :type="row.reminder.state === 'PENDING' ? 'warning' : 'primary'"
                    :disabled="queue.busy || loading" @click="change(row.reminder)">
                    {{ row.reminder.state === 'PENDING' ? '忽略提醒' : '恢复提醒' }}
                </el-button>
            </div>
            <span v-else>—</span>
        </template>
    </el-table-column>
</template>

<script setup>
const props = defineProps({queue:{type:Object, required:true}, loading:Boolean});
const emit = defineEmits(['reload']);

/** 在当前业务行更新本人提醒. */
async function change(row) {
    if (await props.queue.change({row})) emit('reload');
}
</script>

<style scoped>
.inline-reminder {display:flex; align-items:center; gap:6px; white-space:nowrap;}
</style>
