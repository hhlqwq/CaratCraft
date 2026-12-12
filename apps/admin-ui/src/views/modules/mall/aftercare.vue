<template>
    <section>
        <div class="care-toolbar">
            <el-radio-group v-model="kind" @change="filter">
                <el-radio-button value="">全部服务</el-radio-button>
                <el-radio-button value="REPAIR">维修</el-radio-button>
                <el-radio-button value="RESTYLE">改款</el-radio-button>
                <el-radio-button value="RETURN">退货</el-radio-button>
                <el-radio-button value="EXCHANGE">同款换货</el-radio-button>
            </el-radio-group>
            <el-button v-if="isAuth('mall:care:policy')" @click="openPolicy">保修规则</el-button>
            <el-button v-if="isAuth('mall:care:process')" type="primary" @click="openIntake"
                >登记服务</el-button
            >
        </div>
        <el-alert v-if="listError" :title="listError" type="error" :closable="false" />
        <inline-reminder-toolbar :queue="reminders" :loading="loading" @reload="filter" />
        <el-table :data="rows" v-loading="loading" empty-text="暂无符合条件的售后申请">
            <inline-reminder-column :queue="reminders" :loading="loading" @reload="filter" />
            <el-table-column label="首饰与来源" min-width="200">
                <template #default="{row}">
                    <strong>{{ row.subject }}</strong>
                    <el-tag v-if="route.query.todo === 'process' || route.query.todo === 'dispatch'" size="small" type="warning">待处理</el-tag>
                    <div class="care-meta">
                        {{
                            row.originalOrderId ? '本店订单 #' + row.originalOrderId : '非本店首饰'
                        }}
                    </div>
                </template>
            </el-table-column>
            <el-table-column label="服务" width="95">
                <template #default="{row}">{{ kinds[row.kind] || '售后' }}</template>
            </el-table-column>
            <el-table-column label="当前进度" min-width="135">
                <template #default="{row}"
                    ><el-tag :type="row.status === 'COMPLETED' ? 'success' : 'info'">{{
                        states[row.status]
                    }}</el-tag></template
                >
            </el-table-column>
            <el-table-column prop="updatedAt" label="最近更新" min-width="166" />
            <el-table-column label="操作" width="105">
                <template #default="{row}"
                    ><el-button link type="primary" @click="open(row.id)"
                        >查看处理</el-button
                    ></template
                >
            </el-table-column>
        </el-table>
        <el-pagination
            v-model:current-page="page"
            :page-size="20"
            :total="total"
            layout="total, prev, pager, next"
            @current-change="load"
        />

        <el-dialog
            v-model="visible"
            :title="selected ? '售后 #' + selected : '登记售后服务'"
            class="studio-scroll-dialog"
            width="min(820px, 95vw)"
            align-center
            :close-on-click-modal="false"
            :show-close="!saving"
        >
            <div v-loading="detailLoading">
                <el-alert v-if="error" :title="error" type="error" :closable="false" />
                <el-form v-if="!selected" label-position="top" :disabled="saving">
                    <div class="care-fields">
                        <el-form-item label="服务类型">
                            <el-radio-group v-model="intake.kind">
                                <el-radio-button value="REPAIR">维修</el-radio-button
                                ><el-radio-button value="RESTYLE">改款</el-radio-button>
                                <el-radio-button value="RETURN">整单退货</el-radio-button>
                                <el-radio-button value="EXCHANGE">同款换货</el-radio-button>
                            </el-radio-group>
                        </el-form-item>
                        <el-form-item label="关联订单编号（非本店可空）"
                            ><el-input-number v-model="intake.orderId" :min="1" :controls="false"
                        /></el-form-item>
                        <el-form-item label="顾客档案编号（人工登记选填）"
                            ><el-input-number
                                v-model="intake.customerId"
                                :min="1"
                                :controls="false"
                        /></el-form-item>
                    </div>
                    <el-form-item label="首饰名称" required
                        ><el-input v-model.trim="intake.subject" maxlength="100"
                    /></el-form-item>
                    <el-form-item label="问题与处理诉求" required
                        ><el-input
                            v-model.trim="intake.problem"
                            maxlength="500"
                            type="textarea"
                            :rows="3"
                    /></el-form-item>
                    <div class="care-footer">
                        <el-button @click="visible = false">取消</el-button>
                        <el-button
                            type="primary"
                            :loading="saving"
                            :disabled="!intake.subject || !intake.problem"
                            @click="create"
                            >登记服务</el-button
                        >
                    </div>
                </el-form>
                <template v-else-if="detail">
                    <div class="care-heading">
                        <div>
                            <h3>{{ detail.subject }}</h3>
                            <p>{{ detail.problem }}</p>
                        </div>
                        <el-tag>{{ states[detail.status] }}</el-tag>
                    </div>
                    <div class="facts">
                        <div>
                            <span>来源</span
                            ><strong>{{
                                detail.originalOrderId
                                    ? '订单 #' + detail.originalOrderId
                                    : '人工登记'
                            }}</strong>
                        </div>
                        <div>
                            <span>保修</span
                            ><strong>{{ warrantyNames[detail.warranty] || '待核对' }}</strong>
                        </div>
                        <div>
                            <span>服务费用</span
                            ><strong>{{
                                detail.bill
                                    ? '¥' + detail.bill.amount + ' · ' + billStatus(detail.bill)
                                    : detail.offer
                                      ? '¥' + detail.offer.total
                                      : '待报价'
                            }}</strong>
                        </div>
                    </div>
                    <el-tabs v-model="tab">
                        <el-tab-pane label="处理与物流" name="workflow">
                            <div
                                v-if="!detail.hasCustomer && isAuth('mall:care:process')"
                                class="care-toolbar"
                            >
                                <el-input-number
                                    v-model="linkId"
                                    :min="1"
                                    :controls="false"
                                    placeholder="顾客档案编号"
                                />
                                <el-button :disabled="!linkId || saving" @click="link"
                                    >关联当前工作室顾客</el-button
                                >
                            </div>
                            <el-form
                                v-if="available.length"
                                label-position="top"
                                :disabled="saving"
                            >
                                <el-form-item label="下一步">
                                    <el-select v-model="action.step" placeholder="选择处理动作">
                                        <el-option
                                            v-for="key in available"
                                            :key="key"
                                            :label="steps[key]"
                                            :value="key"
                                        />
                                    </el-select>
                                </el-form-item>
                                <el-form-item
                                    v-if="action.step === 'RECEIVE'"
                                    label="是否属于质量问题"
                                    required
                                >
                                    <el-radio-group v-model="action.qualityProblem">
                                        <el-radio :value="true">质量问题</el-radio
                                        ><el-radio :value="false">非质量问题</el-radio>
                                    </el-radio-group>
                                </el-form-item>
                                <el-form-item
                                    v-if="action.step === 'RESERVE_EXCHANGE'"
                                    label="换货商品"
                                    required
                                >
                                    <el-select
                                        v-model="action.exchangeItemId"
                                        placeholder="选择原订单中的商品"
                                    >
                                        <el-option
                                            v-for="item in detail.exchangeLines || []"
                                            :key="item.id"
                                            :value="item.id"
                                            :label="item.name + '（原单 ' + item.number + ' 件）'"
                                        />
                                    </el-select>
                                </el-form-item>
                                <div v-if="shippingAction" class="care-fields">
                                    <el-form-item label="物流公司或到店交接"
                                        ><el-input v-model.trim="action.carrier" maxlength="60"
                                    /></el-form-item>
                                    <el-form-item label="物流单号"
                                        ><el-input v-model.trim="action.tracking" maxlength="60"
                                    /></el-form-item>
                                    <el-form-item label="实付运费（元）"
                                        ><money-input
                                            v-model="action.freight"
                                            :min="0"

                                    /></el-form-item>
                                    <el-form-item label="运费承担方"
                                        ><el-select v-model="action.bearer"
                                            ><el-option label="商家" value="SHOP" /><el-option
                                                label="顾客"
                                                value="CUSTOMER" /></el-select
                                    ></el-form-item>
                                </div>
                                <el-form-item label="处理说明" required
                                    ><el-input
                                        v-model.trim="action.note"
                                        type="textarea"
                                        :rows="3"
                                        maxlength="500"
                                        show-word-limit
                                /></el-form-item>
                                <el-button
                                    type="primary"
                                    :loading="saving"
                                    :disabled="
                                        !action.step ||
                                        !action.note ||
                                        (action.step === 'RESERVE_EXCHANGE' &&
                                            !action.exchangeItemId)
                                    "
                                    @click="advance"
                                    >提交处理结果</el-button
                                >
                            </el-form>
                            <p v-if="action.step === 'START'" class="care-meta">
                                确认开工将按顾客已确认的清单领用商家库存。
                            </p>
                            <p v-if="detail.refundState" class="care-meta">
                                原订单退款进度：{{
                                    refundStates[detail.refundState] || '待退款负责人核对'
                                }}
                            </p>
                            <p v-if="detail.kind === 'RESTYLE'" class="care-meta">
                                {{
                                    detail.keepOldParts
                                        ? '旧配件随成品寄回'
                                        : '顾客已明确放弃旧配件'
                                }}
                            </p>
                        </el-tab-pane>
                        <el-tab-pane
                            v-if="canQuote || detail.offer"
                            label="方案与费用"
                            name="quote"
                        >
                            <el-form v-if="canQuote" label-position="top" :disabled="saving">
                                <el-form-item label="维修或改款方案" required
                                    ><el-input
                                        v-model.trim="offer.plan"
                                        type="textarea"
                                        :rows="3"
                                        maxlength="1500"
                                /></el-form-item>
                                <el-alert
                                    v-if="materialError"
                                    :title="materialError"
                                    type="error"
                                    :closable="false"
                                />
                                <div
                                    v-for="(item, i) in offer.materials"
                                    :key="i"
                                    class="care-material"
                                >
                                    <el-select
                                        v-model="item.selectionKey"
                                        filterable
                                        remote
                                        clearable
                                        :remote-method="searchMaterials"
                                        :loading="materialsLoading"
                                        aria-label="新增或更换材料"
                                        placeholder="搜索名称、编号或所属商品"
                                        @visible-change="(opened) => opened && searchMaterials('')"
                                        @change="(id) => selectMaterial(item, id)"
                                    >
                                        <el-option
                                            v-if="
                                                item.selectionKey &&
                                                !materialChoices.some(
                                                    (row) => materialKey(row) === item.selectionKey
                                                )
                                            "
                                            :value="item.selectionKey"
                                            :label="`${item.description} · ${item.optionCode}`"
                                        />
                                        <el-option
                                            v-for="choice in materialChoices"
                                            :key="materialKey(choice)"
                                            :value="materialKey(choice)"
                                            :label="`${choice.description} · ${choice.optionCode} · ${choice.goodsName} · 库存 ${choice.available} ${choice.unit}`"
                                            :disabled="
                                                !choice.available ||
                                                offer.materials.some(
                                                    (row) =>
                                                        row !== item &&
                                                        row.selectionKey === materialKey(choice)
                                                )
                                            "
                                        />
                                    </el-select>
                                    <el-select v-model="item.usage" aria-label="用料方式">
                                        <el-option value="ADD" label="新增" />
                                        <el-option value="REPLACE" label="更换" />
                                    </el-select>
                                    <div class="care-quantity">
                                        <el-input-number
                                            v-model="item.quantity"
                                            aria-label="用量"
                                            :min="1"
                                            :max="10000"
                                            :precision="0"
                                            :controls="false"
                                        />
                                        <span>{{ item.unit || '单位' }}</span>
                                    </div>
                                    <money-input
                                        v-model="item.unitPrice"
                                        aria-label="实际单价（元）"
                                        :min="0"

                                        :controls="false"
                                    />
                                    <el-button
                                        type="danger"
                                        link
                                        @click="offer.materials.splice(i, 1)"
                                        >移除</el-button
                                    >
                                </div>
                                <el-button
                                    :disabled="offer.materials.length >= 60"
                                    @click="addMaterial"
                                    >添加库存材料</el-button
                                >
                                <div class="care-fields">
                                    <el-form-item label="加工费（元）"
                                        ><money-input
                                            v-model="offer.labor"
                                            :min="0"

                                    /></el-form-item>
                                    <el-form-item label="顾客承担寄回运费（元）"
                                        ><money-input
                                            v-model="offer.inbound"
                                            :min="0"

                                    /></el-form-item>
                                    <el-form-item label="顾客承担寄出运费（元）"
                                        ><money-input
                                            v-model="offer.outbound"
                                            :min="0"

                                    /></el-form-item>
                                </div>
                                <div class="care-footer">
                                    <strong>报价 ¥{{ estimated }}</strong>
                                    <el-button
                                        type="primary"
                                        :disabled="
                                            !offer.plan ||
                                            offer.materials.some(
                                                (row) =>
                                                    !row.selectionKey ||
                                                    !row.quantity ||
                                                    row.unitPrice == null
                                            )
                                        "
                                        :loading="saving"
                                        @click="publish"
                                        >发布给顾客</el-button
                                    >
                                </div>
                            </el-form>
                            <template v-else-if="detail.offer">
                                <p class="care-note">{{ detail.offer.plan }}</p>
                                <ul
                                    v-if="detail.offer.materials?.length"
                                    class="care-material-summary"
                                >
                                    <li v-for="(item, i) in detail.offer.materials" :key="i">
                                        {{ materialUsages[item.usage] }} {{ item.description }}
                                        {{ item.optionCode ? '· ' + item.optionCode : '' }}
                                        · {{ item.quantity }} {{ item.unit }} · 单价 ¥{{
                                            item.unitPrice
                                        }}
                                    </li>
                                </ul>
                                <p>
                                    材料 ¥{{ detail.offer.materialTotal }} · 加工 ¥{{
                                        detail.offer.labor
                                    }}
                                </p>
                                <p>
                                    寄回 ¥{{ detail.offer.inbound }} · 寄出 ¥{{
                                        detail.offer.outbound
                                    }}
                                    · 合计 ¥{{ detail.offer.total }}
                                </p>
                            </template>
                        </el-tab-pane>
                        <el-tab-pane label="照片与历史" name="history">
                            <div class="care-toolbar">
                                <el-button
                                    v-for="(img, index) in detail.photos"
                                    :key="img"
                                    @click="viewPhoto(img)"
                                    >查看实拍 {{ index + 1 }}</el-button
                                >
                                <label v-if="canUpload"
                                    >追加实拍照片
                                    <input
                                        type="file"
                                        accept="image/png,image/jpeg,image/gif"
                                        :disabled="saving"
                                        @change="upload"
                                /></label>
                            </div>
                            <img v-if="photo" :src="photo" class="care-photo" alt="售后实拍照片" />
                            <el-timeline class="care-history">
                                <el-timeline-item
                                    v-for="(event, index) in detail.events"
                                    :key="index"
                                    :timestamp="event.time"
                                >
                                    <strong>{{ steps[event.action] || '状态更新' }}</strong>
                                    <p
                                        v-if="event.details.note || event.details.plan"
                                        class="care-note"
                                    >
                                        {{ event.details.note || event.details.plan }}
                                    </p>
                                    <p v-if="event.details.carrier">
                                        {{ event.details.carrier }} {{ event.details.tracking }} ·
                                        运费 ¥{{ event.details.freight }}（{{
                                            event.details.bearer === 'SHOP' ? '商家' : '顾客'
                                        }}承担）
                                    </p>
                                    <p v-if="Number.isFinite(event.details.total)">
                                        约定费用 ¥{{ event.details.total }}
                                    </p>
                                </el-timeline-item>
                            </el-timeline>
                        </el-tab-pane>
                    </el-tabs>
                </template>
            </div>
        </el-dialog>

        <el-dialog
            v-model="policyVisible"
            title="维修保修规则"
            width="min(460px, 94vw)"
            :close-on-click-modal="false"
        >
            <el-alert v-if="policyError" :title="policyError" type="error" :closable="false" />
            <el-form label-position="top" :disabled="policyLoading">
                <el-form-item label="本店免费维修期限（天）"
                    ><el-input-number v-model="policy.days" :min="0" :max="3650"
                /></el-form-item>
                <el-form-item label="期限从何时起算">
                    <el-select v-model="policy.basis">
                        <el-option label="尚未确定，人工核对" value="" /><el-option
                            label="支付成功"
                            value="PAYMENT"
                        /><el-option label="确认收货" value="RECEIPT" />
                    </el-select>
                </el-form-item>
                <p class="care-meta">产品质量问题的必要服务和往返运费由商家承担。</p>
            </el-form>
            <template #footer>
                <el-button @click="policyVisible = false">关闭</el-button>
                <el-button type="primary" :loading="policyLoading" @click="savePolicy"
                    >保存保修规则</el-button
                >
            </template>
        </el-dialog>
    </section>
</template>

<script setup>
import InlineReminderToolbar from '@/views/common/inline-reminder-toolbar.vue';
import InlineReminderColumn from '@/views/common/inline-reminder-column.vue';
import {useReminderQueue} from '@/utils/reminder-queue';
import {computed, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {useRoute} from 'vue-router';
import {ElMessage, ElMessageBox} from 'element-plus';
import {isAuth} from '@/utils';
import http from '@/utils/httpRequest';
import {notifyDashboardChange} from '@/utils/dashboard-summary';

const kinds = {
    REPAIR: '维修',
    RESTYLE: '改款',
    RETURN: '整单退货',
    EXCHANGE: '同款换货',
};
const refundStates = {
    PENDING_REVIEW: '待审核',
    PROCESSING: '渠道处理中',
    RETRY: '等待重试',
    SUCCEEDED: '退款成功',
    REJECTED: '审核未通过',
    MANUAL_REVIEW: '等待人工核对',
};
const states = {
    NEW: '待审核',
    AWAIT_RETURN: '待寄回',
    IN_TRANSIT: '寄回途中',
    INSPECTED: '已验收待报价',
    QUOTED: '待顾客确认',
    WAIT_PAYMENT: '待服务费用',
    READY: '待执行',
    WORKING: '处理中',
    QUALITY: '待质检',
    RETURN_READY: '待寄出',
    SENT: '寄回顾客途中',
    COMPLETED: '已完成',
    REFUND_PENDING: '退款处理中',
    EXCHANGE_CANCELLED: '换货已作废',
};
const steps = {
    APPLY: '登记申请',
    APPROVE: '同意寄回',
    SHIP_IN: '顾客寄回',
    RECEIVE: '收货并检查',
    QUOTE: '发布服务方案',
    ACCEPT: '顾客确认方案',
    DECLINE: '顾客拒绝报价',
    START: '开始维修或改款',
    SUBMIT_QUALITY: '完成并送检',
    PASS: '通过质检',
    REWORK: '返工',
    SHIP_OUT: '寄回顾客',
    CONFIRM_RECEIPT: '顾客确认收到',
    LINK_CUSTOMER: '关联客户档案',
    RENEW_FEE: '重新签发费用订单',
    REGISTER_RETURN: '登记整单退款审核',
    RESERVE_EXCHANGE: '核对同款并扣减库存',
    CANCEL_EXCHANGE: '作废并回补换货库存',
};
const warrantyNames = {
    COVERED: '保修期内',
    EXPIRED: '超出保修期',
    EXTERNAL: '非本店物品',
    UNCONFIGURED: '起算规则待配置',
    PENDING: '原单缺起算凭证',
};
const materialUsages = {ADD: '新增', REPLACE: '更换'};
const route = useRoute();
const reminders = useReminderQueue('care');
const rows = ref([]);
const kind = ref('');
const page = ref(1);
const total = ref(0);
const loading = ref(false);
const listError = ref('');
const selected = ref(0);
const visible = ref(false);
const detail = ref(null);
const detailLoading = ref(false);
const saving = ref(false);
const error = ref('');
const tab = ref('workflow');
const intake = ref({});
const action = ref({});
const offer = ref({});
const materialChoices = ref([]);
const materialsLoading = ref(false);
const materialError = ref('');
const linkId = ref(null);
const photo = ref('');
const policy = ref({});
const policyVisible = ref(false);
const policyLoading = ref(false);
const policyError = ref('');
let readId = 0;
let listId = 0;
let materialReadId = 0;
const shippingAction = computed(() => ['RECEIVE', 'SHIP_OUT'].includes(action.value.step));
const canQuote = computed(
    () =>
        isAuth('mall:care:quote') &&
        detail.value?.hasCustomer &&
        ['REPAIR', 'RESTYLE'].includes(detail.value.kind) &&
        ['INSPECTED', 'QUOTED'].includes(detail.value.status)
);
const canUpload = computed(
    () =>
        isAuth('mall:care:process') &&
        detail.value &&
        [
            'INSPECTED',
            'QUOTED',
            'WAIT_PAYMENT',
            'READY',
            'WORKING',
            'QUALITY',
            'RETURN_READY',
        ].includes(detail.value.status)
);
const available = computed(() => {
    if (!detail.value) {
        return [];
    }
    const status = detail.value.status;
    if (status === 'QUALITY') {
        return isAuth('mall:care:quality') ? ['PASS', 'REWORK'] : [];
    }
    if (status === 'RETURN_READY') {
        if (!isAuth('mall:care:ship')) {
            return [];
        }
        return detail.value.kind === 'EXCHANGE' ? ['SHIP_OUT', 'CANCEL_EXCHANGE'] : ['SHIP_OUT'];
    }
    if (!isAuth('mall:care:process')) {
        return [];
    }
    return (
        {
            NEW: ['APPROVE'],
            AWAIT_RETURN: ['RECEIVE'],
            IN_TRANSIT: ['RECEIVE'],
            READY: ['START'],
            WAIT_PAYMENT: detail.value.bill?.payStatus === 2 ? ['START'] : [],
            WORKING: ['SUBMIT_QUALITY'],
            INSPECTED:
                detail.value.kind === 'RETURN'
                    ? ['REGISTER_RETURN']
                    : detail.value.kind === 'EXCHANGE'
                      ? ['RESERVE_EXCHANGE']
                      : [],
        }[status] || []
    );
});
const estimated = computed(() => {
    const form = offer.value;
    const materials = (form.materials || []).reduce(
        (sum, line) => sum + cents(line.unitPrice) * (line.quantity || 0),
        0
    );
    return (
        (materials + cents(form.labor) + cents(form.inbound) + cents(form.outbound)) /
        100
    ).toFixed(2);
});

/** 报价预览按分显示. */
function cents(value) {
    return Math.round((value || 0) * 100);
}

/** 显示费用订单实际查询状态. */
function billStatus(bill) {
    return (
        {2: '已付', 3: '退款处理中', 4: '已退款'}[bill.payStatus] ||
        (bill.status === 101 ? '已关闭' : '待支付')
    );
}

/** 管理端接口沿用已认证会话, 服务端做金额和范围检验. */
async function request(path = '', method = 'get', payload = {}, options = {}) {
    const {data} = await http({
        url: '/mall/care' + path,
        method,
        loading: false,
        showError: false,
        ...(method === 'get' ? {params: payload} : {data: payload}),
        ...options,
    });
    if (data?.code !== 0) {
        throw new Error(data?.msg || '无法处理售后');
    }
    return data.data;
}

/** 按服务类型筛选当前队列. */
function filter() {
    page.value = 1;
    load();
}

/** 分页读取真实工作室服务记录. */
async function load() {
    const generation = ++listId;
    loading.value = true;
    listError.value = '';
    try {
        const data = await reminders.read(page.value, 20, (paging) => request('', 'get',
            paging.reminderIds ? paging : {...paging, kind:kind.value || undefined}));
        if (generation === listId) {
            rows.value = data.records;
            total.value = data.total;
        }
    } catch (failure) {
        if (generation === listId) {
            listError.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        if (generation === listId) {
            loading.value = false;
        }
    }
}

/** 展开一张服务单, 查询并显示独立费用订单及时间线. */
async function open(id, selectedTab = 'workflow') {
    const generation = ++readId;
    materialReadId++;
    selected.value = id;
    visible.value = true;
    detailLoading.value = true;
    error.value = '';
    detail.value = null;
    materialChoices.value = [];
    materialError.value = '';
    materialsLoading.value = false;
    tab.value = selectedTab;
    releasePhoto();
    try {
        const data = await request('/' + id);
        if (generation !== readId) {
            return;
        }
        detail.value = data;
        linkId.value = null;
        action.value = {
            step: '',
            note: '',
            carrier: '',
            tracking: '',
            freight: 0,
            bearer: 'SHOP',
        };
        offer.value = {
            plan: data.offer?.plan || '',
            labor: data.offer?.labor || 0,
            inbound: data.offer?.inbound || 0,
            outbound: data.offer?.outbound || 0,
            materials: (data.offer?.materials || []).map((row) => ({
                ...row,
                usage: row.usage || 'REPLACE',
                selectionKey: materialKey(row),
            })),
        };
    } catch (failure) {
        if (generation === readId) {
            error.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        if (generation === readId) {
            detailLoading.value = false;
        }
    }
}

/** 使用空录入表单, 外店首饰可独立登记. */
function openIntake() {
    ++readId;
    selected.value = 0;
    detailLoading.value = false;
    error.value = '';
    intake.value = {kind: kind.value || 'REPAIR', subject: '', problem: ''};
    visible.value = true;
}

/** 保留失败的字段输入, 成功后重新加载已提交状态. */
async function write(callback) {
    if (saving.value) {
        return;
    }
    saving.value = true;
    error.value = '';
    try {
        await callback();
        notifyDashboardChange();
        ElMessage.success('售后记录已保存');
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        saving.value = false;
    }
}

/** 登记实际首饰及请求后打开服务记录. */
function create() {
    write(async () => {
        const id = await request('', 'post', intake.value);
        await Promise.all([open(id), load()]);
    });
}

/** 版本和处理动作同时提交, 不能并发覆盖更新. */
function advance() {
    const input = {...action.value, revision: detail.value.revision};
    const endpoint = ['PASS', 'REWORK'].includes(input.step)
        ? '/quality'
        : ['SHIP_OUT', 'CANCEL_EXCHANGE'].includes(input.step)
          ? '/dispatch'
          : '/process';
    write(async () => {
        await request('/' + selected.value + endpoint, 'post', input);
        await Promise.all([open(selected.value), load()]);
    });
}

/** 异步搜索本服务单可报价库存, 换单后丢弃旧搜索. */
async function searchMaterials(search) {
    const generation = ++materialReadId;
    const careId = selected.value;
    materialsLoading.value = true;
    materialError.value = '';
    try {
        const data = await request('/' + careId + '/materials', 'get', {search});
        if (generation === materialReadId && careId === selected.value && visible.value) {
            materialChoices.value = data;
        }
    } catch (failure) {
        if (generation === materialReadId && careId === selected.value && visible.value) {
            materialError.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        if (generation === materialReadId && careId === selected.value) {
            materialsLoading.value = false;
        }
    }
}

/** 选择控件在数字重叠时仍区分独立材料与旧款选项. */
function materialKey(row) {
    return row.materialId ? 'm:' + row.materialId : row.optionId ? 'o:' + row.optionId : '';
}

/** 界面用真实材料显示名称、单位及编号, 发布时由服务端重新核对. */
function selectMaterial(item, id) {
    const choice = materialChoices.value.find((row) => materialKey(row) === id);
    item.materialId = choice?.materialId || null;
    item.optionId = choice?.optionId || 0;
    item.description = choice?.description || '';
    item.optionCode = choice?.optionCode || '';
    item.unit = choice?.unit || '';
}

/** 向报价表加入待选材的实际用料行. */
function addMaterial() {
    offer.value.materials.push({
        optionId: 0,
        materialId: null,
        selectionKey: '',
        usage: 'REPLACE',
        unitPrice: 0,
        quantity: 1,
    });
}

/** 报价发布后等待顾客确认, 不会发起支付. */
async function publish() {
    const id = selected.value;
    const input = {
        ...offer.value,
        revision: detail.value.revision,
        materials: offer.value.materials.map(
            ({optionId, materialId, usage, quantity, unitPrice}) => ({
                optionId,
                materialId,
                usage,
                quantity,
                unitPrice,
            })
        ),
    };
    try {
        await ElMessageBox.confirm(
            '顾客确认后独立支付 ¥' + estimated.value + '，是否发布？',
            '发布服务报价',
            {type: 'warning'}
        );
    } catch {
        return;
    }
    write(async () => {
        await request('/' + id + '/quote', 'post', input);
        await Promise.all([open(id, 'quote'), load()]);
    });
}

/** 外店登记可按本工作室已核实的客户档案编号关联. */
function link() {
    write(async () => {
        await request('/' + selected.value + '/customer', 'post', {
            customerId: linkId.value,
            revision: detail.value.revision,
        });
        await open(selected.value);
    });
}

/** 工单照片通过鉴权接口表单上传. */
function upload(event) {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) {
        return;
    }
    if (file.size > 2 * 1024 * 1024) {
        error.value = '请使用不超过 2 MB 的照片';
        return;
    }
    const form = new FormData();
    form.append('file', file);
    write(async () => {
        await request('/' + selected.value + '/photo', 'post', form, {
            headers: {'Content-Type': 'multipart/form-data'},
        });
        await open(selected.value, 'history');
    });
}

/** 读取当前工作室能访问的图片, 加载后仍不暴露静态地址. */
async function viewPhoto(id) {
    const generation = readId;
    try {
        const {data} = await http({
            url: '/mall/care/' + selected.value + '/photo/' + id,
            method: 'get',
            responseType: 'blob',
            showError: false,
            loading: false,
        });
        if (data.type !== 'image/png') {
            throw new Error('照片无法读取，请检查权限');
        }
        if (generation === readId && visible.value) {
            releasePhoto();
            photo.value = URL.createObjectURL(data);
        }
    } catch (failure) {
        error.value = failure.message;
    }
}

/** 销毁浏览器中的私有照片临时地址. */
function releasePhoto() {
    URL.revokeObjectURL(photo.value);
    photo.value = '';
}

/** 读取当前版本保修规则, 起算方式未确认时保留为空. */
async function openPolicy() {
    policyVisible.value = true;
    policyLoading.value = true;
    policyError.value = '';
    try {
        const state = await request('/policy');
        policy.value = {...state, basis: state.basis || ''};
    } catch (failure) {
        policyError.value = failure.message;
    } finally {
        policyLoading.value = false;
    }
}

/** 保存工作室保修设置并记录变更. */
async function savePolicy() {
    policyLoading.value = true;
    policyError.value = '';
    try {
        await request('/policy', 'post', {
            ...policy.value,
            basis: policy.value.basis || null,
        });
        policyVisible.value = false;
        ElMessage.success('保修规则已更新');
    } catch (failure) {
        policyError.value = failure.message;
    } finally {
        policyLoading.value = false;
    }
}

/** 打开待办链接时定位实际单据, 详情仍按工作室访问权限读取. */
function followReminder() {
    const id = Number(route.query.id);
    if (Number.isSafeInteger(id) && id > 0) open(id);
}
onMounted(() => { load(); followReminder(); });
watch(() => route.query.todo, filter);
watch(() => route.query.id, followReminder);
onBeforeUnmount(releasePhoto);
</script>

<style scoped>
.care-toolbar,
.care-heading,
.care-footer {
    display: flex;
    align-items: center;
    gap: 10px;
    margin-bottom: 15px;
}
.care-heading,
.care-footer {
    justify-content: space-between;
}
.care-heading h3,
.care-heading p {
    margin: 3px 0 7px;
}
.care-meta,
.care-heading p {
    color: var(--el-text-color-secondary);
}
.facts,
.care-fields {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
    gap: 10px;
}
.facts > div {
    border: 1px solid var(--el-border-color-lighter);
    padding: 12px;
}
.facts strong {
    display: block;
    margin-top: 4px;
}
.facts span {
    color: var(--el-text-color-secondary);
}
.care-material {
    display: grid;
    grid-template-columns:
        minmax(190px, 1fr) 88px minmax(78px, 104px) minmax(78px, 104px)
        auto;
    gap: 8px;
    align-items: center;
    margin-bottom: 8px;
}
.care-material :deep(.el-input-number) {
    width: 100%;
}
.care-quantity {
    display: flex;
    align-items: center;
    gap: 5px;
}
.care-quantity span {
    white-space: nowrap;
    color: var(--el-text-color-secondary);
}
.care-material-summary {
    padding-left: 20px;
}
@media (max-width: 620px) {
    .care-material {
        grid-template-columns: 1fr 1fr;
    }
    .care-material > :first-child {
        grid-column: 1 / -1;
    }
}
.care-note {
    white-space: pre-wrap;
}
.care-history {
    padding: 12px 8px;
}
.care-footer {
    margin-top: 12px;
}
.care-photo {
    display: block;
    max-height: 420px;
    max-width: 100%;
    margin: 0 auto 14px;
}
</style>
