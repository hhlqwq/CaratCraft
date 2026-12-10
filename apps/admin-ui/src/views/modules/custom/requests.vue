<template>
    <section>
        <el-alert v-if="purchaseNoticeMissing" class="purchase-notice-alert" type="warning" :closable="false"
                  title="定制购买须知尚未发布，顾客确认报价后仍无法提交购买需求。">
            <router-link :to="{name: 'merchant-legal', query: {kind: 'CUSTOM_PURCHASE'}}">前往定制购买须知</router-link>
        </el-alert>
        <div class="request-toolbar">
            <el-select
                v-model="status"
                placeholder="全部处理状态"
                clearable
                aria-label="处理状态"
                @change="filter"
            >
                <el-option label="待商家报价" value="TO_QUOTE" />
                <el-option v-for="(name, key) in states" :key="key" :label="name" :value="key" />
            </el-select>
            <el-button @click="refreshRequests">刷新申请</el-button>
        </div>
        <el-alert v-if="listError" :title="listError" type="error" :closable="false" />
        <el-table :data="rows" v-loading="loading" empty-text="暂无符合条件的定制申请">
            <el-table-column label="定制申请" min-width="150">
                <template #default="{row}">{{ row.goodsName || '定制项链' }} · #{{ row.id }}</template>
            </el-table-column>
            <el-table-column prop="customerName" label="顾客昵称" min-width="110" />
            <el-table-column prop="submittedAt" label="提交时间" min-width="158" />
            <el-table-column label="参考估价" min-width="105">
                <template #default="{row}">{{ row.referenceEstimate == null ? '未保存' : '¥' + row.referenceEstimate }}</template>
            </el-table-column>
            <el-table-column label="处理状态" min-width="135">
                <template #default="{row}">
                    <el-tag :type="tones[row.status] || 'info'" effect="light">
                        {{ states[row.status] || '待核对' }}
                    </el-tag>
                </template>
            </el-table-column>
            <el-table-column label="提交设计" min-width="115">
                <template #default="{row}">第 {{ row.designRevision }} 版</template>
            </el-table-column>
            <el-table-column label="正式报价" min-width="115">
                <template #default="{row}">
                    {{ row.quoteVersion ? '第 ' + row.quoteVersion + ' 版' : '尚未报价' }}
                </template>
            </el-table-column>
            <el-table-column label="已建订单" min-width="115">
                <template #default="{row}">{{ row.orderId || '—' }}</template>
            </el-table-column>
            <el-table-column label="操作" width="118">
                <template #default="{row}">
                    <el-button link type="primary" @click="open(row.id)">处理申请</el-button>
                </template>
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
            :title="'定制申请 #' + selected"
            width="min(850px, 94vw)"
            class="studio-scroll-dialog"
            align-center
            :close-on-click-modal="false"
            :show-close="!saving"
        >
            <div v-loading="detailLoading" class="request-detail">
                <el-alert v-if="error" :title="error" type="error" :closable="false" />
                <template v-if="detail">
                    <header class="request-heading">
                        <div>
                            <el-tag :type="tones[detail.request.status] || 'info'">
                                {{ states[detail.request.status] }}
                            </el-tag>
                            <h3>提交设计 · 第 {{ detail.request.designRevision }} 版</h3>
                        </div>
                        <div>
                            <span v-if="detail.estimate.estimatedLengthMm">
                                预计成品 {{ detail.estimate.estimatedLengthMm }} mm
                            </span>
                            <p v-if="detail.design.targetLengthMm">
                                目标 {{ detail.design.targetLengthMm }} mm
                            </p>
                        </div>
                    </header>
                    <el-alert v-if="detail.design.assessment" title="顾客申请工艺评估" type="warning" :closable="false" />
                    <p v-if="detail.design.notes">顾客备注：{{ detail.design.notes }}</p>
                    <el-image v-if="detail.design.previewPng" class="submitted-preview" fit="contain"
                         :src="'data:image/png;base64,' + detail.design.previewPng"
                         :preview-src-list="['data:image/png;base64,' + detail.design.previewPng]"
                         preview-teleported alt="当前提交版本的三维预览，点击放大" />
                    <p v-else class="request-copy">该提交版本没有保存三维预览。</p>
                    <p v-if="detail.design.referenceEstimate != null" class="request-copy">
                        提交时参考估价 ¥{{ detail.design.referenceEstimate }}。正式报价可按实际工艺调整。
                    </p>
                    <p v-if="detail.estimate.basePrice != null" class="request-copy">
                        当前参考估价含模板基础加工参考费 ¥{{ detail.estimate.basePrice }}。
                    </p>
                    <el-alert
                        v-if="!detail.estimate.checkoutReady"
                        :title="detail.estimate.sizing?.notice || '当前设计未通过制作校验'"
                        type="warning"
                        :closable="false"
                    />
                    <el-tabs v-model="tab">
                        <el-tab-pane label="材料与工艺" name="materials">
                            <el-table :data="detail.estimate.components || []">
                                <el-table-column prop="name" label="材料" min-width="165" />
                                <el-table-column label="制作总用量" min-width="105">
                                    <template #default="{row}"
                                        >{{ row.unit === 'mm' ? row.quantity / 1000 + ' 米' : row.quantity + ' ' + row.unit }}</template
                                    >
                                </el-table-column>
                                <el-table-column
                                    prop="linePrice"
                                    label="当前参考小计（元）"
                                    min-width="136"
                                />
                            </el-table>
                            <p v-if="detail.design.engraving" class="request-note">
                                顾客刻字：{{ detail.design.engraving }}
                            </p>
                            <el-collapse v-if="detail.estimate.arrangement?.length">
                                <el-collapse-item title="材料排列与实物顺序" name="order">
                                    <ol class="arrangement-list">
                                        <li
                                            v-for="item in detail.estimate.arrangement"
                                            :key="item.position"
                                        >
                                            {{ item.name }}
                                        </li>
                                    </ol>
                                </el-collapse-item>
                            </el-collapse>
                            <el-form v-if="mayAdvise" label-position="top">
                                <el-form-item label="给顾客的制作修改建议">
                                    <el-input
                                        v-model.trim="advice"
                                        type="textarea"
                                        :rows="3"
                                        maxlength="500"
                                        show-word-limit
                                    />
                                </el-form-item>
                                <el-button
                                    :loading="saving"
                                    :disabled="!advice"
                                    @click="sendAdvice"
                                >
                                    发送修改建议
                                </el-button>
                            </el-form>
                        </el-tab-pane>
                        <el-tab-pane v-if="mayQuote" label="制作报价" name="quote">
                            <el-form label-position="top" :disabled="saving">
                                <el-table :data="form.items">
                                    <el-table-column prop="name" label="材料" min-width="130" />
                                    <el-table-column label="实际用量" min-width="90">
                                        <template #default="{row}"
                                            >{{ row.unit === 'mm' ? row.quantity / 1000 + ' 米' : row.quantity + ' ' + row.unit }}</template
                                        >
                                    </el-table-column>
                                    <el-table-column label="实际单价（元）" min-width="165">
                                        <template #default="{row}">
                                            <money-input
                                                v-model="row.unitPrice"
                                                :aria-label="row.unit === 'mm' ? '实际单价（元/米）' : '实际单价'"
                                                :min="0"
                                                :controls="false"
                                            />
                                            <span v-if="row.unit === 'mm'">元 / 米</span>
                                        </template>
                                    </el-table-column>
                                </el-table>
                                <div class="quote-fields">
                                    <el-form-item
                                        v-for="(name, key) in fees"
                                        :key="key"
                                        :label="name"
                                    >
                                        <money-input
                                            v-model="form[key]"
                                            :min="0"

                                            :controls="false"
                                        />
                                    </el-form-item>
                                    <el-form-item label="报价有效时间（小时）" required>
                                        <el-input-number
                                            v-model="form.validHours"
                                            :min="1"
                                            :max="720"
                                        />
                                    </el-form-item>
                                    <el-form-item label="预计制作周期（天）" required>
                                        <el-input-number
                                            v-model="form.productionDays"
                                            :min="1"
                                            :max="365"
                                        />
                                    </el-form-item>
                                </div>
                                <el-form-item label="制作要求或报价说明">
                                    <el-input
                                        v-model="form.instructions"
                                        type="textarea"
                                        :rows="3"
                                        maxlength="500"
                                        show-word-limit
                                    />
                                </el-form-item>
                                <div class="quote-footer">
                                    <strong>顾客实付 ¥{{ centsToMoney(quoteCents) }}</strong>
                                    <el-button
                                        type="primary"
                                        :loading="saving"
                                        :disabled="!canPublish"
                                        @click="publish"
                                    >
                                        发布正式报价
                                    </el-button>
                                </div>
                            </el-form>
                        </el-tab-pane>
                        <el-tab-pane label="报价与处理记录" name="history">
                            <el-collapse v-if="detail.quotes.length">
                                <el-collapse-item
                                    v-for="quote in detail.quotes"
                                    :key="quote.version"
                                    :name="String(quote.version)"
                                >
                                    <template #title>
                                        第 {{ quote.version }} 版报价 · ¥{{
                                            quote.details.totalPrice
                                        }}
                                        · {{ quote.expired ? '已过期' : '有效期内' }}
                                    </template>
                                    <div class="request-note">
                                        设计第 {{ quote.designRevision }} 版 · 预计制作
                                        {{ quote.details.productionDays }} 天
                                        <div v-if="quote.details.instructions">
                                            {{ quote.details.instructions }}
                                        </div>
                                    </div>
                                </el-collapse-item>
                            </el-collapse>
                            <el-timeline class="request-timeline">
                                <el-timeline-item
                                    v-for="(event, index) in detail.events"
                                    :key="index"
                                    :timestamp="event.time"
                                >
                                    <strong>{{ states[event.action] || '状态更新' }}</strong>
                                    <p v-if="event.note" class="request-note">{{ event.note }}</p>
                                </el-timeline-item>
                            </el-timeline>
                        </el-tab-pane>
                    </el-tabs>
                </template>
            </div>
        </el-dialog>
    </section>
</template>

<script setup>
import {computed, onMounted, ref, watch} from 'vue';
import {ElMessage, ElMessageBox} from 'element-plus';
import {useRoute} from 'vue-router';
import {isAuth} from '@/utils';
import http from '@/utils/httpRequest';

const states = {
    SUBMITTED: '待审核',
    CHANGES: '待顾客修改',
    DECLINED: '待重新报价',
    QUOTED: '待确认报价',
    ACCEPTED: '顾客已确认',
    ORDERED: '已创建订单',
};
const tones = {
    SUBMITTED: 'warning',
    CHANGES: 'warning',
    QUOTED: 'primary',
    ACCEPTED: 'success',
    ORDERED: 'success',
};
const fees = {
    labor: '加工费（元）',
    extra: '特别费用（元）',
    discount: '优惠（元）',
    freight: '运费（元）',
};
const rows = ref([]);
const page = ref(1);
const total = ref(0);
const route = useRoute();
const status = ref('');
const loading = ref(false);
const listError = ref('');
const purchaseNoticeMissing = ref(false);
const detailLoading = ref(false);
const visible = ref(false);
const selected = ref(0);
const detail = ref(null);
const tab = ref('materials');
const error = ref('');
const saving = ref(false);
const advice = ref('');
const form = ref(null);
let listSequence = 0;
let detailSequence = 0;
const mayAdvise = computed(
    () =>
        isAuth('custom:request:review') &&
        ['SUBMITTED', 'DECLINED', 'QUOTED'].includes(detail.value?.request.status)
);
const mayQuote = computed(
    () =>
        isAuth('custom:request:quote') &&
        detail.value?.estimate.checkoutReady &&
        (['SUBMITTED', 'DECLINED', 'QUOTED'].includes(detail.value.request.status) ||
            (detail.value.request.status === 'ACCEPTED' && detail.value.quotes[0]?.expired))
);
const quoteCents = computed(() => {
    const fields = form.value;
    if (!fields) {
        return 0;
    }
    const materials = fields.items.reduce(
        (sum, line) => sum + Math.round(cents(line.unitPrice) * line.quantity / (line.unit === 'mm' ? 1000 : 1)),
        0
    );
    return (
        materials +
        cents(fields.labor) +
        cents(fields.extra) +
        cents(fields.freight) -
        cents(fields.discount)
    );
});
const canPublish = computed(
    () =>
        quoteCents.value > 0 &&
        Boolean(form.value.validHours) &&
        Boolean(form.value.productionDays) &&
        form.value.items.every(({unitPrice}) => typeof unitPrice === 'number' && unitPrice >= 0) &&
        Object.keys(fees).every(
            (key) => typeof form.value[key] === 'number' && form.value[key] >= 0
        )
);

/** 将表单金额转换为分, 供本地合计预览. */
function cents(amount) {
    return Math.round((amount || 0) * 100);
}

/** 显示报价预览的两位人民币金额. */
function centsToMoney(amount) {
    return (amount / 100).toFixed(2);
}

/** 正式报价接口统一沿用后台权限会话并保留服务端校验消息. */
async function request(path = '', method = 'get', options = {}) {
    const {data} = await http({
        url: '/custom/request' + path,
        method,
        loading: false,
        showError: false,
        ...options,
    });
    if (data?.code !== 0) {
        throw new Error(data?.msg || '无法处理申请');
    }
    return data.data;
}

/** 筛选范围改变时回到第一页. */
function filter() {
    page.value = 1;
    load();
}

/** 获取经工作室权限过滤的申请队列. */
async function load() {
    const sequence = ++listSequence;
    loading.value = true;
    listError.value = '';
    try {
        const result = await request('', 'get', {
            params: {page: page.value, status: status.value || undefined},
        });
        if (sequence === listSequence) {
            rows.value = result.records;
            total.value = result.total;
        }
    } catch (failure) {
        if (sequence === listSequence) {
            rows.value = [];
            total.value = 0;
            listError.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        if (sequence === listSequence) {
            loading.value = false;
        }
    }
}

/** 打开单个申请并用当前制作明细填入报价编辑表单. */
async function open(id) {
    const sequence = ++detailSequence;
    selected.value = id;
    visible.value = true;
    detailLoading.value = true;
    detail.value = null;
    tab.value = 'materials';
    error.value = '';
    advice.value = '';
    try {
        const result = await request('/' + id);
        if (sequence !== detailSequence) {
            return;
        }
        const previous = result.quotes[0]?.details;
        const lastItems = new Map(
            (previous?.components || []).map((line) => [line.optionId, line.unitPrice])
        );
        form.value = {
            items: (result.estimate.components || []).map((line) => ({
                ...line,
                unitPrice:
                    Math.round(Number(lastItems.get(line.optionId) ??
                        (line.unit === 'mm' ? line.unitPrice : Number(line.linePrice) / (line.quantity || 1)))
                        * (line.unit === 'mm' ? 1000 : 1) * 100) / 100,
            })),
            labor: previous?.labor ?? 0,
            extra: previous?.extra ?? 0,
            discount: previous?.discount ?? 0,
            freight: previous?.freight ?? 0,
            validHours: 72,
            productionDays: previous?.productionDays,
            instructions: previous?.instructions || '',
        };
        detail.value = result;
    } catch (failure) {
        if (sequence === detailSequence) {
            error.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        if (sequence === detailSequence) {
            detailLoading.value = false;
        }
    }
}

/** 保存当前申请版本的动作并在成功后重新读取. */
async function update(action, payload, message) {
    if (saving.value) {
        return;
    }
    saving.value = true;
    error.value = '';
    try {
        await request('/' + selected.value + '/' + action, 'post', {
            data: {...payload, revision: detail.value.request.revision},
        });
        ElMessage.success(message);
        await Promise.all([open(selected.value), load()]);
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        saving.value = false;
    }
}

/** 将审核建议写入顾客可见的处理记录. */
function sendAdvice() {
    if (mayAdvise.value && advice.value) {
        update('advice', {note: advice.value}, '修改建议已发送');
    }
}

/** 发布前请报价人员确认顾客实际支付的金额. */
async function publish() {
    if (!mayQuote.value || !canPublish.value || saving.value) {
        return;
    }
    const amount = centsToMoney(quoteCents.value);
    const fields = form.value;
    try {
        await ElMessageBox.confirm(
            '送达顾客的实付金额为 ¥' + amount + '，确认发布？',
            '发布定制报价',
            {type: 'warning'}
        );
    } catch {
        return;
    }
    if (fields !== form.value || amount !== centsToMoney(quoteCents.value)) {
        error.value = '报价已变更，请重新确认';
        return;
    }
    const items = fields.items.map(({optionId, unitPrice, unit}) => ({
        optionId, unitPrice: unit === 'mm' ? Number((unitPrice / 1000).toFixed(5)) : unitPrice,
    }));
    await update('quote', {...fields, items}, '正式报价已发布');
}

/** 工作台待办跳转后采用对应的申请状态筛选. */
function loadRoute() {
    const next = route.query.todo;
    status.value = next === 'TO_QUOTE' || Object.hasOwn(states, next) ? next : '';
    filter();
}

/** 沿用协议读取权限, 向有资格的商家显示真正缺失的发布配置. */
async function loadPurchaseNotice() {
    if (!isAuth('merchant:legal:read')) return;
    purchaseNoticeMissing.value = false;
    try {
        const result = await request('', 'get', {url: '/merchant/legal/CUSTOM_PURCHASE'});
        purchaseNoticeMissing.value = Number(result?.head?.published_version) === 0;
    } catch {
        // 无法读取时不能将网络或权限错误标为协议未发布.
    }
}

/** 同时刷新申请及发布状态, 以反映商家刚完成的发布操作. */
function refreshRequests() {
    load();
    loadPurchaseNotice();
}

onMounted(() => {
    loadRoute();
    loadPurchaseNotice();
});
watch(() => route.query.todo, loadRoute);
</script>

<style scoped>
.purchase-notice-alert {margin-bottom:12px;}
.request-toolbar,
.request-heading,
.quote-footer {
    display: flex;
    gap: 12px;
    align-items: center;
}
.request-toolbar {
    margin-bottom: 14px;
}
.request-toolbar .el-select {
    width: 170px;
}
.request-detail {
    min-height: 135px;
}
.request-heading,
.quote-footer {
    justify-content: space-between;
}
.request-heading {
    padding: 12px 0 4px;
}
.request-heading h3 {
    margin: 7px 0;
}
.request-heading p {
    margin: 5px 0;
    color: var(--el-text-color-secondary);
}
.quote-fields {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(145px, 1fr));
    gap: 0 15px;
    margin-top: 16px;
}
.quote-fields .el-input-number {
    width: 100%;
}
.quote-footer {
    border-top: 1px solid var(--el-border-color-lighter);
    padding-top: 15px;
}
.quote-footer strong {
    font-size: 17px;
    color: var(--el-color-primary);
}
.submitted-preview {display: block; width: min(100%, 480px); height: clamp(200px, 42vw, 375px); margin: 10px 0; background: #f7f4ef; cursor: zoom-in;}
.request-copy {color: #655b60; margin: 8px 0;}

.arrangement-list {
    max-height: 150px;
    overflow: auto;
    margin: 0;
    padding-left: 24px;
}
.request-timeline {
    margin-top: 18px;
    padding-left: 8px;
}
.request-note {
    white-space: pre-wrap;
    color: var(--el-text-color-secondary);
}
</style>
