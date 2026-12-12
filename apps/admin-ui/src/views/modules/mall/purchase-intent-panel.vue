<template>
    <section>
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <div class="intent-filter">
            <el-radio-group v-if="canRead && canWrite" v-model="reminders" aria-label="购买需求提醒" @change="selectReminders">
                <el-radio-button value="ALL">全部需求</el-radio-button>
                <el-radio-button value="PENDING">待联系</el-radio-button>
                <el-radio-button value="IGNORED">已忽略</el-radio-button>
            </el-radio-group>
            <el-select v-if="reminders === 'ALL'" v-model="status" aria-label="需求状态" @change="load(1)">
                <el-option label="全部状态" value="" />
                <el-option v-for="(label, key) in statusNames" :key="key" :label="label" :value="key" />
            </el-select>
            <el-button v-if="selection.length" :disabled="loading" @click="changeReminders(selection)">
                {{ reminders === 'IGNORED' ? '恢复所选提醒' : '忽略所选提醒' }}
            </el-button>
            <el-button v-else text @click="load(page)">刷新</el-button>
        </div>
        <el-table v-loading="loading" :data="rows" row-key="id" @selection-change="selection = $event" :empty-text="loading ? '正在读取购买需求' : error ? '购买需求读取失败' : '暂无购买需求'"
                  @row-click="(row) => canRead && open(row.id)">
            <el-table-column v-if="reminders !== 'ALL'" type="selection" width="48" />
            <el-table-column prop="id" label="需求编号" width="115" />
            <el-table-column prop="goodsName" label="商品或作品" min-width="195" />
            <el-table-column prop="amount" label="核对金额" width="120" />
            <el-table-column label="处理状态" width="130">
                <template #default="{row}"><el-tag :type="row.status === 'PENDING' ? 'warning' : 'info'">{{ statusNames[row.status] }}</el-tag></template>
            </el-table-column>
            <el-table-column prop="createdAt" label="提交时间" min-width="172" />
            <el-table-column v-if="canRead" label="操作" width="148">
                <template #default="{row}">
                    <el-button link type="primary" @click.stop="open(row.id)">查看</el-button>
                    <el-button v-if="row.reminder && canWrite" link :disabled="loading" @click.stop="changeReminders([row])">
                        {{ row.reminder === 'IGNORED' ? '恢复提醒' : '忽略提醒' }}
                    </el-button>
                </template>
            </el-table-column>
        </el-table>
        <div v-if="!error && (page > 1 || rows.length === 20)" class="intent-filter">
            <el-button :disabled="page <= 1 || loading" @click="load(page - 1)">上一页</el-button>
            <el-button :disabled="rows.length < 20 || loading" @click="load(page + 1)">下一页</el-button>
        </div>
        <el-dialog v-model="visible" title="购买需求" width="min(700px, 94vw)" destroy-on-close @close="resetDetail">
            <el-alert v-if="detailError" :title="detailError" type="error" :closable="false" />
            <div v-loading="detailLoading" class="intent-detail">
                <template v-if="detail">
                    <el-descriptions :column="2" border>
                        <el-descriptions-item label="需求编号">#{{ detail.id }}</el-descriptions-item>
                        <el-descriptions-item label="处理状态">{{ statusNames[detail.status] }} · 未收款</el-descriptions-item>
                        <el-descriptions-item label="本次联系电话">{{ detail.phone || '未登记' }}
                            <el-tag v-if="detail.phone" size="small" type="info">{{ {MANUAL:'顾客填写', WECHAT:'微信核验', ADDRESS:'本次收货电话'}[detail.contactSource] || '历史号码' }}</el-tag>
                        </el-descriptions-item>
                        <el-descriptions-item label="核对金额">¥{{ detail.amount }}</el-descriptions-item>
                        <el-descriptions-item v-if="detail.snapshot.shippingAddress" label="收货信息" :span="2">
                            {{ detail.snapshot.shippingAddress.name }} · {{ detail.snapshot.shippingAddress.phone }}
                            <br />{{ detail.snapshot.shippingAddress.region }} {{ detail.snapshot.shippingAddress.detail }}
                        </el-descriptions-item>
                    </el-descriptions>
                    <img v-if="detail.snapshot.quote?.previewPng" class="intent-preview"
                        :src="'data:image/png;base64,' + detail.snapshot.quote.previewPng" alt="提交时的作品预览" />
                    <el-table :data="detail.snapshot.products" max-height="30vh">
                        <el-table-column label="商品">
                            <template #default="{row}"><div class="intent-product">
                                <el-image v-if="row.image" :src="row.image" fit="contain" />{{ row.name }}
                            </div></template>
                        </el-table-column>
                        <el-table-column prop="specification" label="规格" min-width="100" />
                        <el-table-column prop="item.number" label="数量" width="75" />
                        <el-table-column prop="unitPrice" label="单价" width="100" />
                    </el-table>
                    <template v-if="detail.snapshot.quote">
                        <h4>正式报价第 {{ detail.snapshot.quote.formalQuoteVersion }} 版</h4>
                        <p>材料 ¥{{ detail.snapshot.quote.materialSubtotal }} · 加工 ¥{{ detail.snapshot.quote.labor }} · 运费 ¥{{ detail.snapshot.quote.freight }}</p>
                        <div v-for="item in detail.snapshot.quote.components" :key="item.optionId">{{ item.name }} · {{ item.quantity }} {{ item.unit }}</div>
                    </template>
                    <p v-else>运费 ¥{{ detail.snapshot.freight }}</p>
                    <el-input v-if="canWrite && detail.status !== 'CANCELLED'" v-model="note" type="textarea" maxlength="300"
                        show-word-limit aria-label="联系结果" placeholder="记录联系结果或取消原因" />
                    <p v-else-if="detail.note">{{ detail.note }}</p>
                </template>
            </div>
            <template v-if="canWrite && detail && detail.status !== 'CANCELLED'" #footer>
                <el-button :disabled="writing" @click="change('CANCELLED')">取消需求</el-button>
                <el-button v-if="detail.status !== 'CONFIRMED'" :disabled="writing" @click="change('CONTACTED')">记录已联系</el-button>
                <el-button v-if="detail.status !== 'CONFIRMED'" type="primary" :disabled="writing"
                    @click="change('CONFIRMED')">确认需求</el-button>
            </template>
        </el-dialog>
    </section>
</template>

<script setup>
import {ref, onMounted, watch} from 'vue';
import {ElMessage, ElMessageBox} from 'element-plus';
import http from '@/utils/httpRequest';
import {notifyDashboardChange} from '@/utils/dashboard-summary';

const props = defineProps({canRead: Boolean, canWrite: Boolean, pendingOnly: Boolean, initialStatus: String, selectedId: String});
const statusNames = {PENDING: '待联系', CONTACTED: '已联系', CONFIRMED: '已确认', CANCELLED: '已取消'};
const status = ref(Object.hasOwn(statusNames, props.initialStatus) ? props.initialStatus : props.pendingOnly ? 'PENDING' : '');
const reminders = ref(props.pendingOnly && status.value === 'PENDING' ? 'PENDING' : 'ALL');
const selection = ref([]);
const page = ref(1);
const rows = ref([]);
const detail = ref(null);
const error = ref('');
const detailError = ref('');
const note = ref('');
const loading = ref(false);
const detailLoading = ref(false);
const visible = ref(false);
const writing = ref(false);
let listSequence = 0;
let detailSequence = 0;

/** 复用订单后台的真实请求入口及鉴权. */
async function query(suffix = '', options = {}) {
    const {data} = await http({url: '/mall/purchase-intent' + suffix, method: 'get', loading: false, showError: false, ...options});
    if (data.code !== 0) throw new Error(data.msg || '购买需求暂不可用');
    return data.data;
}

/** 查询范围以服务端岗位为准, 只展示当前筛选结果. */
async function load(next) {
    const sequence = ++listSequence;
    loading.value = true;
    error.value = '';
    try {
        const result = await query('', {params: {page: next, status: status.value, reminders: reminders.value}});
        if (sequence === listSequence) {
            rows.value = result;
            page.value = next;
        }
    } catch (failure) {
        if (sequence === listSequence) {
            rows.value = [];
            error.value = failure.response?.data?.msg || failure.message || '暂时无法读取购买需求';
        }
    } finally {
        if (sequence === listSequence) loading.value = false;
    }
}

/** 待联系和已忽略使用与侧栏相同的待办修订, 不需要第二个表格. */
function selectReminders() {
    status.value = '';
    selection.value = [];
    return load(1);
}

/** 只取消或恢复选中需求的个人提醒, 业务处理继续使用原入口. */
async function changeReminders(items) {
    if (loading.value || !items.length) return;
    const ignore = items[0].reminder === 'PENDING';
    loading.value = true;
    error.value = '';
    try {
        const {data} = await http({url:'/mall/dashboard/reminders', method:'post', params:{kind:'CONTACT'},
            data:{targets:items.map(({id, revision}) => ({id, revision})), ignore}, loading:false, showError:false});
        if (data.code !== 0) throw new Error(data.msg);
        if (data.data.updated !== items.length) ElMessage.warning('部分需求状态已变化，列表已刷新');
        else ElMessage.success(ignore ? '提醒已忽略' : '提醒已恢复');
        notifyDashboardChange();
        await load(1);
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        loading.value = false;
    }
}

/** 查看单条授权联系方式及其冻结作品. */
async function open(id) {
    const sequence = ++detailSequence;
    visible.value = true;
    detail.value = null;
    detailError.value = '';
    detailLoading.value = true;
    try {
        const result = await query('/' + id);
        if (sequence === detailSequence) {
            detail.value = result;
            note.value = result.note || '';
        }
    } catch (failure) {
        if (sequence === detailSequence) detailError.value = failure.message;
    } finally {
        if (sequence === detailSequence) detailLoading.value = false;
    }
}

/** 关闭弹窗清除联系人和预览数据. */
function resetDetail() {
    detailSequence += 1;
    detail.value = null;
    note.value = '';
}

/** 以当前修订号处理需求, 不产生收款、支付或发货状态. */
async function change(next) {
    if (!detail.value || writing.value) return;
    const {id, revision} = detail.value;
    const sequence = detailSequence;
    const currentNote = note.value;
    writing.value = true;
    detailError.value = '';
    try {
        if (next !== 'CONTACTED') {
            const message = next === 'CONFIRMED' ? '确认商家已与顾客核对需求？这一步仅记录联系结果。' : '确定取消这条购买需求？';
            if (!await ElMessageBox.confirm(message, '核对处理结果').then(() => true, () => false)) return;
        }
        if (sequence !== detailSequence || !visible.value) return;
        await query('/' + id, {method: 'post', data: {revision, status: next, note: currentNote}});
        notifyDashboardChange();
        await load(page.value);
        if (visible.value && sequence === detailSequence) await open(id);
    } catch (failure) {
        if (sequence === detailSequence) detailError.value = failure.message;
    } finally {
        writing.value = false;
    }
}

onMounted(() => load(1));
watch(() => props.initialStatus, (value) => {
    if (Object.hasOwn(statusNames, value)) {
        reminders.value = props.pendingOnly && value === 'PENDING' ? 'PENDING' : 'ALL';
        status.value = value;
        load(1);
    }
});
/** 从待办打开单条记录, 读取动作仍受后台权限限制. */
watch(() => props.selectedId, (id) => {
    if (props.canRead && /^[1-9]\d*$/.test(id || '')) open(id);
}, {immediate:true});
</script>

<style scoped>
.intent-filter {display:flex; flex-wrap:wrap; gap:12px; margin:10px 0;}
.intent-filter .el-select {width: 145px;}
.intent-detail {min-height: 90px; display: grid; gap: 16px;}
.intent-preview {width: 100%; max-height: 225px; object-fit: contain; background: #f4efeb;}
.intent-product {display:flex; align-items:center; gap:8px;}
.intent-product .el-image {width:38px; height:38px; flex:none;}
</style>
