<template>
    <section v-if="available.length" class="reminders">
        <el-button v-if="compact" text type="primary" @click="expanded = !expanded">{{ expanded ? '收起待办提醒' : '管理待办提醒' }}</el-button>
        <template v-if="expanded">
        <header><h2 v-if="!compact">待办提醒</h2><el-radio-group v-model="ignored" size="small">
            <el-radio-button :value="false">待处理</el-radio-button>
            <el-radio-button :value="true">已忽略</el-radio-button>
        </el-radio-group></header>
        <div class="reminder-filters">
            <el-select v-model="kind" size="small" aria-label="待办业务">
                <el-option v-for="item in available" :key="item.id" :value="item.id" :label="item.label" />
            </el-select>
            <el-button :disabled="!selected.length || busy" @click="change(selected)">
                {{ ignored ? '恢复所选提醒' : '忽略所选提醒' }}
            </el-button>
        </div>
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <el-table v-loading="busy" :data="rows" row-key="id" :empty-text="ignored ? '暂无已忽略提醒' : '当前没有待处理提醒'"
                  @selection-change="selected = $event">
            <el-table-column type="selection" width="42" />
            <el-table-column label="待办记录" min-width="125">
                <template #default="{row}"><router-link :to="recordTarget(row)">{{ row.label || current.label + ' #' + row.id }}</router-link></template>
            </el-table-column>
            <el-table-column label="操作" width="100">
                <template #default="{row}"><el-button link :disabled="busy" @click="change([row])">{{ ignored ? '恢复' : '忽略' }}</el-button></template>
            </el-table-column>
        </el-table>
        <footer><small>忽略只影响本人提醒，业务有新进展时会再次提醒。</small>
            <div v-if="page > 1 || rows.length >= 30"><el-button size="small" :disabled="page <= 1 || busy" @click="page--">上一页</el-button>
                 <el-button size="small" :disabled="rows.length < 30 || busy" @click="page++">下一页</el-button></div>
        </footer>
        </template>
    </section>
</template>
<script setup>
import {computed, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {ElMessage} from 'element-plus';
import {useRouter} from 'vue-router';
import {isAuth} from '@/utils';
import http from '@/utils/httpRequest';
import {notifyDashboardChange} from '@/utils/dashboard-summary';
const router = useRouter();
const props = defineProps({compact: Boolean, routeName: {type: String, default: ''}});
const emit = defineEmits(['changed']);
const expanded = ref(!props.compact);
const definitions = [
    {id:'CUSTOM_REVIEW', label:'待审核定制', route:'custom-requests', perms:['custom:request:list','custom:request:review']},
    {id:'CUSTOM', label:'待报价定制', route:'custom-requests', perms:['custom:request:list','custom:request:quote']},
    {id:'COMMUNITY', label:'作品审核', route:'community-posts', perms:['community:post:list','community:post:moderate']},
    {id:'CONTACT', label:'购买需求', route:'mall-order', perms:['mall:order:list','mall:order:info','mall:order:save']},
    {id:'CARE_PROCESS', label:'待处理实物售后', route:'mall-aftercare', todo:'process', perms:['mall:care:list','mall:care:process']},
    {id:'CARE_DISPATCH', label:'待寄出售后', route:'mall-aftercare', todo:'dispatch', perms:['mall:care:list','mall:care:ship']},
    {id:'STOCK', label:'库存预警', route:'custom-component-stock', todo:'stockOut', perms:['custom:stock:list','custom:stock:update']},
    {id:'WORK_REVIEW', label:'待审核工单', route:'custom-work-order', target:'workId', perms:['custom:work-order:list','custom:work-order:update']},
    {id:'WORK_MAKING', label:'待制作工单', route:'custom-work-order', target:'workId', perms:['custom:work-order:list','custom:work-order:update']},
    {id:'WORK_QUALITY', label:'待质检工单', route:'custom-work-order', target:'workId', perms:['custom:work-order:list','custom:work-order:quality']},
    {id:'SHIPMENT', label:'待发货', route:'mall-order', target:'orderId', perms:['mall:order:list','mall:order:ship']},
    {id:'REFUND_REVIEW', label:'待审核退款', route:'mall-refund', target:'orderId', perms:['mall:refund:list','mall:refund:review']},
    {id:'REFUND_EXECUTE', label:'待执行退款', route:'mall-refund', target:'orderId', perms:['mall:refund:list','mall:refund:execute']},
    {id:'REFUND_RETRY', label:'待重试退款', route:'mall-refund', target:'orderId', perms:['mall:refund:list','mall:refund:retry']},
    {id:'REFUND_ATTENTION', label:'待核对退款', route:'mall-refund', target:'orderId', perms:['mall:refund:list','mall:refund:reconcile']},
    {id:'REFUND_SUPPORT', label:'待处理售后', route:'mall-aftersale', target:'orderId', perms:['mall:aftersale:list','mall:aftersale:handle']},
    {id:'FEEDBACK', label:'待处理反馈', route:'mall-feedback', target:'feedbackId', perms:['mall:feedback:list','mall:feedback:update','mall:feedback:info']},
];
const available = definitions.filter((item) => (!props.routeName || item.route === props.routeName) &&
    router.hasRoute(item.route) && item.perms.every(isAuth));
const kind = ref(available[0]?.id);
const current = computed(() => available.find((item) => item.id === kind.value));
const ignored = ref(false);
const page = ref(1);
const rows = ref([]);
const selected = ref([]);
const busy = ref(false);
const error = ref('');
let generation = 0;

/** 根据业务类型进入已有详情或待办列表. */
function recordTarget(row) {
    const task = current.value;
    const query = task.target ? {[task.target]: row.id}
        : kind.value === 'CONTACT' ? {todo:'contactPending', intentId:row.id}
            : {id:row.id, todo:task.todo || 'PENDING'};
    return {name:task.route, query};
}

/** 查询当前员工的提醒, 丢弃切换条件前的响应. */
async function load() {
    if (!kind.value || !expanded.value) return;
    const seq = ++generation;
    rows.value = [];
    selected.value = [];
    busy.value = true;
    error.value = '';
    try {
        const {data} = await http({url:'/mall/dashboard/reminders', method:'get', loading:false,
            params:{kind:kind.value, ignored:ignored.value, page:page.value}});
        if (seq !== generation) return;
        if (data.code !== 0) throw new Error(data.msg);
        rows.value = data.data;
    } catch (failure) {
        if (seq === generation) error.value = failure.response?.data?.msg || failure.message;
    } finally {
        if (seq === generation) busy.value = false;
    }
}

/** 仅提交明确选中的记录, 处理成功后同步原有角标. */
async function change(items) {
    if (busy.value || !items.length) return;
    const seq = generation;
    const restore = ignored.value;
    busy.value = true;
    try {
        const {data} = await http({url:'/mall/dashboard/reminders', method:'post', params:{kind:kind.value},
            data:{targets:items.map(({id, revision}) => ({id, revision})), ignore:!ignored.value}, loading:false});
        if (data.code !== 0) throw new Error(data.msg);
        notifyDashboardChange();
        emit('changed');
        if (seq === generation) {
            const count = data.data.updated;
            if (count !== items.length) ElMessage.warning('部分事项已更新或结束，已刷新列表');
            else ElMessage.success(restore ? '所选提醒已恢复' : '所选提醒已忽略');
            await load();
            if (seq + 1 === generation && rows.value.length === 0 && page.value > 1 && !error.value) {
                page.value--;
            }
        }
    } catch (failure) {
        if (seq === generation) {
            error.value = failure.response?.data?.msg || failure.message;
            busy.value = false;
        }
    }
}
/** 业务处理后刷新仍展开的提醒, 跳过本面板正在提交的操作. */
function refreshOnBusinessChange() {
    if (!busy.value) load();
}
watch([kind, ignored], () => { if (page.value === 1) load(); else page.value = 1; }, {immediate:true});
watch(page, load);
watch(expanded, load);
onMounted(() => window.addEventListener('caratcraft-dashboard-change', refreshOnBusinessChange));
onBeforeUnmount(() => window.removeEventListener('caratcraft-dashboard-change', refreshOnBusinessChange));
</script>
<style scoped>
.reminders {border-top:1px solid var(--el-border-color-lighter); margin-top:16px; padding-top:12px;}
.reminders header,.reminders footer,.reminder-filters {display:flex; justify-content:space-between; align-items:center; flex-wrap:wrap; gap:7px; margin:8px 0;}
.reminders h2 {margin:0;}
.reminder-filters .el-select {width:170px;}
.reminders small {color:var(--el-text-color-secondary);}
</style>
