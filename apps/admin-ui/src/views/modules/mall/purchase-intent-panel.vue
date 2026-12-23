<template>
    <section>
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <inline-reminder-toolbar :queue="reminders" :loading="loading" @reload="load(1)" />
        <div v-if="!reminders.active" class="intent-filter">
            <el-select v-model="status" aria-label="需求状态" placeholder="全部状态" @change="load(1)">
                <el-option label="全部状态" value="" />
                <el-option v-for="(label, key) in statusNames" :key="key" :label="label" :value="key" />
            </el-select>
            <el-button text @click="load(page)">刷新</el-button>
        </div>
        <el-table v-loading="loading" :data="rows" row-key="id" :empty-text="loading ? '正在读取购买需求' : error ? '购买需求读取失败' : '暂无购买需求'"
                  @row-click="(row) => canRead && open(row.id)">
            <inline-reminder-column :queue="reminders" :loading="loading" @reload="load(1)" />
            <el-table-column prop="id" label="需求编号" width="115" />
            <el-table-column prop="goodsName" label="商品或作品" min-width="195" />
            <el-table-column prop="amount" label="核对金额" width="120" />
            <el-table-column label="处理状态" width="130">
                <template #default="{row}"><el-tag :type="row.status === 'PENDING' ? 'warning' : 'info'">{{ statusNames[row.status] }}</el-tag></template>
            </el-table-column>
            <el-table-column prop="createdAt" label="提交时间" min-width="172" />
            <el-table-column v-if="canRead" label="操作" width="90">
                <template #default="{row}">
                    <el-button link type="primary" @click.stop="open(row.id)">查看</el-button>
                </template>
            </el-table-column>
        </el-table>
        <div v-if="!error && (page > 1 || (reminders.active ? page * 20 < reminders.total : rows.length === 20))" class="intent-filter">
            <el-button :disabled="page <= 1 || loading" @click="load(page - 1)">上一页</el-button>
            <el-button :disabled="(reminders.active ? page * 20 >= reminders.total : rows.length < 20) || loading" @click="load(page + 1)">下一页</el-button>
        </div>
        <el-dialog v-model="visible" :title="detail ? '购买需求 · ' + statusNames[detail.status] : '购买需求'" width="min(1060px, 94vw)" top="5vh" destroy-on-close @close="resetDetail">
            <el-alert v-if="detailError" :title="detailError" type="error" :closable="false" />
            <div v-loading="detailLoading" class="intent-detail">
                <template v-if="detail">
                    <aside class="intent-contact">
                    <h3>联系顾客</h3>
                    <el-descriptions :column="1">
                        <el-descriptions-item label="需求编号">#{{ detail.id }}</el-descriptions-item>
                        <el-descriptions-item label="处理状态">{{ statusNames[detail.status] }} · 未收款</el-descriptions-item>
                        <el-descriptions-item label="本次联系电话">{{ detail.phone || '未登记' }}
                            <el-tag v-if="detail.phone" size="small" type="info">{{ {MANUAL:'顾客填写', WECHAT:'微信核验', ADDRESS:'本次收货电话'}[detail.contactSource] || '历史号码' }}</el-tag>
                        </el-descriptions-item>

                        <el-descriptions-item v-if="detail.snapshot.shippingAddress" label="收货信息">
                            {{ detail.snapshot.shippingAddress.name }} · {{ detail.snapshot.shippingAddress.phone }}
                            <br />{{ detail.snapshot.shippingAddress.region }} {{ detail.snapshot.shippingAddress.detail }}
                        </el-descriptions-item>
                    </el-descriptions>
                    <el-input v-if="canWrite && detail.status !== 'CANCELLED'" v-model="note" type="textarea" :rows="3" maxlength="300"
                        show-word-limit aria-label="联系结果" :placeholder="detail.status === 'CONFIRMED' ? '如需取消，请填写原因' : '记录联系结果或取消原因'" />
                    <p v-else-if="detail.note">{{ detail.note }}</p>
                    </aside>
                    <section class="intent-items">
                    <el-alert v-if="detail.quoteExpired" type="warning" :closable="false" title="原报价已过期，请先联系顾客。双方同意重新报价后，再取消这条需求，顾客需重新确认新报价。" />
                    <h3>核对清单 <strong>¥{{ detail.amount }}</strong></h3>
                    <img v-if="detail.snapshot.quote?.previewPng" class="intent-preview"
                        :src="'data:image/png;base64,' + detail.snapshot.quote.previewPng" alt="提交时的作品预览" />
                    <el-table :data="detail.snapshot.products">
                        <el-table-column label="商品" min-width="165">
                            <template #default="{row}"><div class="intent-product">
                                <el-image v-if="row.image" :src="row.image" fit="contain" />{{ row.name }}
                            </div></template>
                        </el-table-column>
                        <el-table-column label="规格" min-width="100">
                            <template #default="{row}">{{ specification(row, detail.snapshot.quote) }}</template>
                        </el-table-column>
                        <el-table-column prop="item.number" label="数量" width="75" />
                        <el-table-column label="单价" width="104" align="right">
                            <template #default="{row}">{{ row.unitPrice == null ? '—' : '¥' + row.unitPrice }}</template>
                        </el-table-column>
                    </el-table>
                    <template v-if="detail.snapshot.quote">
                        <h4>正式报价第 {{ detail.snapshot.quote.formalQuoteVersion }} 版</h4>
                        <p>材料 ¥{{ detail.snapshot.quote.materialSubtotal }} · 加工 ¥{{ detail.snapshot.quote.labor }} · 运费 ¥{{ detail.snapshot.quote.freight }}</p>
                        <div v-for="item in detail.snapshot.quote.components" :key="item.optionId">{{ item.name }} · {{ item.quantity }} {{ item.unit }}</div>
                    </template>
                    <p v-else>运费 ¥{{ detail.snapshot.freight }}</p>
                    </section>
                </template>
            </div>
            <template v-if="canWrite && detail && detail.status !== 'CANCELLED'" #footer>
                <el-button v-if="detail.quoteExpired && isAuth('custom:request:list') && isAuth('custom:request:quote')" type="primary" :disabled="writing" @click="change('CANCELLED', true)">取消需求并去重新报价</el-button>
                <el-button v-else :disabled="writing" @click="change('CANCELLED')">取消需求</el-button>
                <el-button v-if="detail.status === 'PENDING'" :disabled="writing" @click="change('CONTACTED')">记录已联系</el-button>
                <el-button v-if="detail.status !== 'CONFIRMED' && !detail.quoteExpired" type="primary" :disabled="writing"
                    @click="change('CONFIRMED')">确认需求</el-button>
            </template>
        </el-dialog>
    </section>
</template>

<script setup>
import InlineReminderToolbar from '@/views/common/inline-reminder-toolbar.vue';
import InlineReminderColumn from '@/views/common/inline-reminder-column.vue';
import {useReminderQueue} from '@/utils/reminder-queue';
import {ref, onMounted, watch} from 'vue';
import {useRouter} from 'vue-router';
import {isAuth} from '@/utils';
import {ElMessageBox} from 'element-plus';
import http from '@/utils/httpRequest';
import {notifyDashboardChange} from '@/utils/dashboard-summary';

/** 定制规格取自确认时的报价, 不回查后续修改过的款式. */
function specification(row, quote) {
    if (!quote) return row.specification || '—';
    const mm = Number(quote.sizing?.estimatedFinishedLengthMm ?? quote.estimatedLengthMm);
    return Number.isFinite(mm) && mm > 0 ? (mm / 10) + ' cm' : '按确认作品制作';
}

const router = useRouter();
const props = defineProps({canRead: Boolean, canWrite: Boolean, pendingOnly: Boolean, initialStatus: String, selectedId: String});
const statusNames = {PENDING: '待联系', CONTACTED: '已联系 · 待确认', CONFIRMED: '已确认', CANCELLED: '已取消'};
const status = ref(Object.hasOwn(statusNames, props.initialStatus) ? props.initialStatus : '');
const reminders = useReminderQueue('contacts', (route) => route.query.todo === 'contactPending'
    && (!route.query.intentStatus || route.query.intentStatus === 'PENDING'));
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
        const result = await reminders.read(next, 20, async (paging) => ({records:await query('', {
            params:{...paging, status:paging.reminderIds ? undefined : status.value},
        })}));
        if (sequence === listSequence) {
            rows.value = result.records;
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
async function change(next, requote = false) {
    if (!detail.value || writing.value) return;
    const {id, revision, customRequestId} = detail.value;
    const sequence = detailSequence;
    const currentNote = note.value;
    writing.value = true;
    detailError.value = '';
    try {
        if (next !== 'CONTACTED') {
            const message = requote ? '已和顾客确认取消本次购买需求？取消后将打开原定制申请，新报价需单独发布。'
                : next === 'CONFIRMED' ? '确认商家已与顾客核对需求？这一步仅记录联系结果。' : '确定取消这条购买需求？';
            if (!await ElMessageBox.confirm(message, '核对处理结果').then(() => true, () => false)) return;
        }
        if (sequence !== detailSequence || !visible.value) return;
        await query('/' + id, {method: 'post', data: {revision, status: next, note: currentNote}});
        notifyDashboardChange();
        await load(page.value);
        if (visible.value && sequence === detailSequence) {
            if (requote && customRequestId) {
                visible.value = false;
                await router.push({name: 'custom-requests', query: {id: customRequestId}});
            } else {
                await open(id);
            }
        }
    } catch (failure) {
        if (sequence === detailSequence) detailError.value = failure.message;
    } finally {
        writing.value = false;
    }
}

onMounted(() => load(1));
watch(() => [props.initialStatus, props.pendingOnly], ([value]) => {
    status.value = Object.hasOwn(statusNames, value) ? value : '';
    load(1);
});
/** 从待办打开单条记录, 读取动作仍受后台权限限制. */
watch(() => props.selectedId, (id) => {
    if (props.canRead && /^[1-9]\d*$/.test(id || '')) open(id);
}, {immediate:true});
</script>

<style scoped>
.intent-filter {display:flex; flex-wrap:wrap; gap:12px; margin:10px 0;}
.intent-filter .el-select {width: 145px;}
.intent-detail {min-height: 90px; display:grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1.55fr); gap:24px; max-height:65vh; overflow:auto;}
.intent-detail h3 {display:flex; justify-content:space-between; margin:0 0 16px; font-size:17px;}
.intent-contact, .intent-items {min-width:0; overflow:auto; overflow-wrap:anywhere; line-height:1.7;}
.intent-contact {padding-right:18px; border-right:1px solid var(--el-border-color-lighter);}
.intent-items h3 strong {color:var(--el-color-primary);}
@media (max-width:800px) {
    .intent-detail {display:block;}
    .intent-contact {padding:0 0 16px; border:0;}
}
.intent-preview {width: 100%; max-height: 225px; object-fit: contain; background: #f4efeb;}
.intent-product {display:flex; align-items:center; gap:8px;}
.intent-product .el-image {width:38px; height:38px; flex:none;}
</style>
