<template>
    <section class="requests-page">
        <div v-if="!selected">
        <el-alert v-if="purchaseNoticeMissing" class="purchase-notice-alert" type="warning" :closable="false"
                  title="定制购买须知尚未发布，顾客确认报价后仍无法提交购买需求。">
            <router-link :to="{name: 'merchant-legal', query: {kind: 'CUSTOM_PURCHASE'}}">前往定制购买须知</router-link>
        </el-alert>
        <inline-reminder-toolbar :queue="reminders" :loading="loading" @reload="filter" />
        <div v-if="!reminders.active" class="request-toolbar">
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
            <el-button text @click="refreshRequests">刷新</el-button>
        </div>
        <el-alert v-if="listError" :title="listError" type="error" :closable="false" />
        <el-table :data="rows" row-key="id" v-loading="loading" :empty-text="listError ? '申请列表读取失败' : '暂无符合条件的定制申请'"
                  @row-click="(row) => viewRequest(row.id)">
            <inline-reminder-column :queue="reminders" :loading="loading" @reload="filter" />
            <el-table-column label="作品与申请时间" min-width="220">
                <template #default="{row}">
                    <button type="button" class="request-thumb-link" @click.stop="viewRequest(row.id)">
                        <img v-if="row.previewThumbnailPng" :src="'data:image/png;base64,' + row.previewThumbnailPng" alt="" loading="lazy" />
                        <span>{{ row.goodsName || '定制项链' }}<small>#{{ row.id }} · 设计第 {{ row.designRevision }} 版</small><small>{{ row.submittedAt }}</small></span>
                    </button>
                </template>
            </el-table-column>
            <el-table-column label="顾客" min-width="127">
                <template #default="{row}">{{ row.customerName || '未设置昵称' }}
                    <small v-if="isAuth('custom:request:review')" class="request-phone">{{ row.contactMasked || '未留联系号码' }}</small>
                </template>
            </el-table-column>
            <el-table-column label="报价与估价" min-width="140">
                <template #default="{row}"><div>{{ row.quoteVersion ? (row.quoteAmount == null ? '金额待核对' : '¥' + row.quoteAmount) + ' · 第 ' + row.quoteVersion + ' 版' : '尚未报价' }}</div>
                    <small>参考估价 {{ row.referenceEstimate == null ? '未保存' : '¥' + row.referenceEstimate }}</small></template>
            </el-table-column>
            <el-table-column label="处理状态" min-width="135">
                <template #default="{row}">
                    <span v-if="row.reminder?.state === 'PENDING'" class="request-dot" title="待办提醒"></span>
                    <el-tag :type="statusTone(row)" effect="light">
                        {{ statusText(row) }}
                    </el-tag>
                    <div v-if="row.orderId">订单 #{{ row.orderId }}</div>
                </template>
            </el-table-column>
            <el-table-column label="操作" width="90" fixed="right">
                <template #default="{row}">
                    <el-button link type="primary" @click.stop="viewRequest(row.id)">查看详情</el-button>
                </template>
            </el-table-column>
        </el-table>
        <el-pagination
            v-if="total > 20"
            v-model:current-page="page"
            :page-size="20"
            :total="total"
            layout="total, prev, pager, next"
            @current-change="load"
        />

        </div>
        <div v-else v-loading="detailLoading" class="request-detail">
            <header class="detail-route-heading">
                <el-button text :disabled="saving" @click="backToList">返回定制申请</el-button>
                <strong>定制申请 #{{ selected }}</strong>
                <el-tag v-if="detail" :type="statusTone(detailStatus)">{{ statusText(detailStatus) }}</el-tag>
                <div v-if="expiredReminder" class="expiry-action">
                    <span>{{ expiredReminder.state === 'IGNORED' ? '本次过期已读' : '本次过期仍在待办中' }}</span>
                    <el-button link type="primary" :disabled="saving || reminders.busy" @click="changeExpiry()">
                        {{ expiredReminder.state === 'IGNORED' ? '恢复提醒' : '关闭提醒' }}
                    </el-button>
                </div>
                <el-button v-if="expiryError" link type="danger" :disabled="reminders.busy" @click="syncExpiry(detailSequence, false)">
                    提醒未同步，重试
                </el-button>
            </header>
            <el-alert v-if="error" :title="error" type="error" :closable="false" />
            <div v-if="detail" class="detail-layout">
                <aside class="detail-artwork">
                    <h2>{{ detail.goodsName || '定制项链' }}</h2>
                    <p>设计第 {{ detail.request.designRevision }} 版</p>
                    <section class="contact-summary">
                        <div class="contact-line">
                            <span>顾客</span><strong>{{ detail.customerName || '未设置昵称' }}</strong>
                            <router-link v-if="isAuth('mall:customer:list')" :to="{name:'mall-customers', query:{customerId: detail.request.userId, org: detail.request.organization}}">客户档案</router-link>
                        </div>
                        <div v-if="detail.canViewContact" class="contact-line">
                            <span>定制联系</span><strong>{{ fullPhone || detail.contactMasked || '未留联系号码' }}</strong>
                            <el-button v-if="detail.contactMasked && !fullPhone && isAuth('custom:request:review')" link type="primary" @click="showPhone">查看号码</el-button>
                            <small v-if="fullPhone">{{ {MANUAL:'顾客填写', WECHAT:'微信核验', ACCOUNT:'账号联系方式'}[detail.contactSource] || '历史号码' }}</small>
                        </div>
                        <div v-if="detail.design.notes" class="customer-notes"><span>顾客备注</span> {{ detail.design.notes }}</div>
                    </section>
                    <request-jewel-preview :key="selected + ':' + detail.request.designRevision" :detail="detail" />
                    <div class="detail-length">
                        <div v-if="detail.estimate.sizing?.estimatedFinishedLengthMm">预计成品 <b>{{ detail.estimate.sizing.estimatedFinishedLengthMm / 10 }} cm</b></div>
                        <div v-if="detail.design.targetLengthMm">设定目标 <b>{{ detail.design.targetLengthMm / 10 }} cm</b></div>
                        <div v-if="detail.estimate.sizing?.wearingClearanceMm != null">佩戴余量 <b>{{ detail.estimate.sizing.wearingClearanceMm / 10 }} cm</b></div>
                        <div v-if="detail.estimate.sizing?.wireCutLengthMm">钢丝用量 <b>{{ detail.estimate.sizing.wireCutLengthMm }} mm</b></div>
                    </div>
                </aside>
                <div class="detail-business">
                    <div v-if="detail.hasIntent || detail.request.orderId" class="request-progress">
                        <div class="request-delivery">
                            <strong v-if="detail.request.orderId">订单 {{ detail.shipping?.orderNumber || '#' + detail.request.orderId }}</strong>
                            <strong v-else>购买需求{{ detail.purchaseIntentId ? ' #' + detail.purchaseIntentId : '' }} · {{ purchaseStates[detail.purchaseStatus] || '已提交' }}</strong>
                            <template v-if="detail.shipping?.detail || detail.shipping?.name">
                                <div class="delivery-line"><span>收货人</span><b>{{ detail.shipping.name || '未留姓名' }}</b><span>{{ detail.shipping.phone || '未留收货电话' }}</span></div>
                                <div class="delivery-line"><span>收货地址</span><span>{{ detail.shipping.region }}{{ detail.shipping.detail || '未留详细地址' }}</span></div>
                            </template>
                            <div v-else>{{ detail.shipping ? '此记录未保存收货地址，请联系顾客核实' : '收货信息仅限有订单详情权限的员工查看' }}</div>
                        </div>
                        <el-button v-if="detail.purchaseIntentId && isAuth('mall:order:list') && isAuth('mall:order:info')"
                            type="primary" @click="router.push({name:'mall-order', query:{intentId:detail.purchaseIntentId}})">查看购买需求</el-button>
                    </div>
                    <el-alert v-if="detail.design.assessment" title="顾客申请工艺评估" type="warning" :closable="false" />
                    <el-alert v-if="detail.historical" :title="detail.estimateNotice || '按顾客提交时的报价展示，当前材料价格不影响这份记录。'" type="info" :closable="false" />
                    <el-alert v-else-if="!detail.estimate.checkoutReady" :title="detail.estimate.sizing?.notice || '当前设计未通过制作校验'" type="warning" :closable="false" />
                    <el-tabs v-model="tab">
                        <el-tab-pane label="材料与工艺" name="materials">
                            <el-table :data="detail.estimate.components || []" >
                                <el-table-column label="材料" min-width="180">
                                    <template #default="{row}"><div class="material-cell">
                                        <el-image v-if="row.assetUrl" :src="row.assetUrl" fit="contain" />
                                        <div>{{ row.name }}<small v-if="materialSize(row)">{{ materialSize(row) }}</small></div>
                                    </div></template>
                                </el-table-column>
                                <el-table-column label="制作总用量" min-width="105">
                                    <template #default="{row}"
                                        >{{ row.unit === 'mm' ? row.quantity / 1000 + ' 米' : row.quantity + ' ' + row.unit }}</template
                                    >
                                </el-table-column>
                                <el-table-column label="参考单价" min-width="110">
                                    <template #default="{row}">¥{{ row.unit === 'mm' ? (Number(row.unitPrice) * 1000).toFixed(2) + ' / 米' : row.unitPrice + ' / ' + row.unit }}</template>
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
                                    <el-form-item label="有效期（小时）" required>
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
                                <el-table :data="form.items" class="quote-lines">
                                    <el-table-column label="材料" min-width="145">
                                        <template #default="{row}"><div class="material-cell">
                                            <el-image v-if="row.assetUrl" :src="row.assetUrl" fit="contain" />{{ row.name }}
                                        </div></template>
                                    </el-table-column>
                                    <el-table-column label="实际用量" min-width="90">
                                        <template #default="{row}"
                                            >{{ row.unit === 'mm' ? row.quantity / 1000 + ' 米' : row.quantity + ' ' + row.unit }}</template
                                        >
                                    </el-table-column>
                                    <el-table-column label="小计" width="95">
                                        <template #default="{row}">¥{{ centsToMoney(lineCents(row)) }}</template>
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
                                <el-form-item label="制作要求或调价说明" :required="needsExplanation">
                                    <el-input
                                        v-model="form.instructions"
                                        type="textarea"
                                        :rows="3"
                                        maxlength="500"
                                        show-word-limit
                                    />
                                </el-form-item>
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
                                        <span class="quote-history-title">第 {{ quote.version }} 版 <strong>¥{{ quote.details.totalPrice }}</strong>
                                            <el-tag v-if="quote.designRevision !== detail.request.designRevision || quote.version !== detail.request.quoteVersion || !['QUOTED','ACCEPTED'].includes(detail.request.status)" size="small" type="info">历史报价</el-tag>
                                            <el-tag v-else size="small" :type="quote.expired ? 'info' : 'success'">{{ quote.expired ? '已过期' : '有效期内' }}</el-tag>
                                        </span>
                                    </template>
                                    <div class="request-note">
                                        设计第 {{ quote.designRevision }} 版 · 预计制作
                                        {{ quote.details.productionDays }} 天
                                        <div>报价时间 {{ quote.createdAt }}</div>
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
                    <div v-if="tab === 'quote' && mayQuote" class="quote-footer">
                        <strong>正式报价总额 ¥{{ centsToMoney(quoteCents) }}</strong>
                        <el-button type="primary" :loading="saving" :disabled="!canPublish" @click="publish">发布正式报价</el-button>
                    </div>
                </div>
            </div>
        </div>
    </section>
</template>

<script setup>
import InlineReminderToolbar from '@/views/common/inline-reminder-toolbar.vue';
import InlineReminderColumn from '@/views/common/inline-reminder-column.vue';
import {useReminderQueue} from '@/utils/reminder-queue';
import {computed, onMounted, ref, watch} from 'vue';
import {ElMessage, ElMessageBox} from 'element-plus';
import {useRoute, useRouter} from 'vue-router';
import RequestJewelPreview from './request-jewel-preview.vue';
import {notifyDashboardChange} from '@/utils/dashboard-summary';
import {isAuth} from '@/utils';
import http from '@/utils/httpRequest';

const reminders = useReminderQueue('custom');
const expiredReminder = ref(null);
const expiryError = ref(false);
const purchaseStates = {PENDING:'待联系', CONTACTED:'已联系', CONFIRMED:'商家已确认'};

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
const router = useRouter();
const status = ref('');
const loading = ref(false);
const listError = ref('');
const purchaseNoticeMissing = ref(false);
const detailLoading = ref(false);
const fullPhone = ref('');
const selected = ref(0);
const detail = ref(null);
const detailStatus = computed(() => {
    const current = detail.value;
    if (!current) {return {};}
    const quote = current.quotes.find((item) => item.version === current.request.quoteVersion &&
        item.designRevision === current.request.designRevision);
    return {...current.request, hasIntent: current.hasIntent, quoteExpired: quote?.expired};
});

/** 仅当前版本已过期且未转为交易的报价属于到期提醒. */
function expiredQuote(row) {
    return !row.hasIntent && !row.orderId && row.quoteExpired && ['QUOTED', 'ACCEPTED'].includes(row.status);
}

/** 列表和详情使用一致的交易进度和到期状态. */
function statusText(row) {
    if (row.hasIntent) {return '已提交购买需求';}
    return expiredQuote(row) ? '报价已过期' : states[row.status] || '待核对';
}

/** 过期报价不沿用已确认的绿色标识. */
function statusTone(row) {
    return expiredQuote(row) ? 'warning' : tones[row.status] || 'info';
}

/** 详情加载成功后只标记本人当前过期提醒, 待审核和待重新报价不变. */
async function syncExpiry(sequence, markRead) {
    if (sequence !== detailSequence || !expiredQuote(detailStatus.value)) {return;}
    const {id, revision} = detailStatus.value;
    expiryError.value = false;
    try {
        const reminder = await reminders.readOne(id, revision);
        if (sequence !== detailSequence) {return;}
        expiredReminder.value = reminder;
        if (markRead && reminder?.state === 'PENDING') {await changeExpiry();}
    } catch {
        if (sequence === detailSequence) {expiryError.value = true;}
    }
}

/** 只更新本人的当前修订, 重新读取服务端状态后才显示已读. */
async function changeExpiry() {
    const sequence = detailSequence;
    const row = expiredReminder.value;
    if (!row || reminders.busy || !expiredQuote(detailStatus.value)) {return;}
    const ok = await reminders.change({row, quiet:true});
    if (ok) {load();}
    if (sequence !== detailSequence) {return;}
    if (ok) {await syncExpiry(sequence, false);}
    else {expiryError.value = true;}
}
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
        !detail.value?.hasIntent && detail.value?.estimate.checkoutReady &&
        (['SUBMITTED', 'DECLINED', 'QUOTED'].includes(detail.value.request.status) ||
            (detail.value.request.status === 'ACCEPTED' && detail.value.quotes[0]?.expired))
);
const quoteCents = computed(() => {
    const fields = form.value;
    if (!fields) {
        return 0;
    }
    const materials = fields.items.reduce((sum, line) => sum + lineCents(line), 0);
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
        ) && (!needsExplanation.value || Boolean(form.value.instructions.trim()))
);
const needsExplanation = computed(() => form.value && detail.value &&
    (cents(form.value.labor) !== cents(detail.value.estimate.basePrice)
        || form.value.items.some((line) => Math.round(cents(line.unitPrice) * line.quantity / (line.unit === 'mm' ? 1000 : 1)) !== cents(line.linePrice))));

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

/** 用相同的整数分计算各材料行小计与正式总额. */
function lineCents(line) {
    return Math.round(cents(line.unitPrice) * line.quantity / (line.unit === 'mm' ? 1000 : 1));
}

/** 获取经工作室权限过滤的申请队列. */
async function load() {
    const sequence = ++listSequence;
    loading.value = true;
    listError.value = '';
    try {
        const result = await reminders.read(page.value, 20, (paging) => request('', 'get', {
            params: {...paging, size:paging.limit, status:paging.reminderIds ? undefined : status.value || undefined},
        }));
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
async function open(id, section = 'materials') {
    const sequence = ++detailSequence;
    expiredReminder.value = null;
    expiryError.value = false;
    selected.value = id;
    fullPhone.value = '';
    detailLoading.value = true;
    detail.value = null;
    tab.value = section;
    error.value = '';
    advice.value = '';
    try {
        const result = await request('/' + id);
        if (sequence !== detailSequence) {
            return;
        }
        const previous = result.quotes.find((quote) => quote.designRevision === result.request.designRevision
            && quote.version === result.request.quoteVersion)?.details;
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
            labor: Number(previous?.labor ?? result.estimate.basePrice ?? 0),
            extra: previous?.extra ?? 0,
            discount: previous?.discount ?? 0,
            freight: previous?.freight ?? 0,
            validHours: 72,
            productionDays: previous?.productionDays,
            instructions: previous?.instructions || '',
        };
        detail.value = result;
        syncExpiry(sequence, true);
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
        notifyDashboardChange();
        await Promise.all([open(selected.value, 'history'), load()]);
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
            '向顾客发送的正式报价总额为 ¥' + amount + '，确认发布？',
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

/** 从工作台进入待办时直接展示整个申请队列. */
function loadRoute() {
    status.value = '';
    filter();
}

/** 沿用协议读取权限, 向有资格的商家显示真正缺失的发布配置. */
async function loadPurchaseNotice() {
    if (!isAuth('merchant:legal:read')) {return;}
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
watch(() => route.query.id, loadDetailRoute, {immediate: true});

/** 进入独立可返回和刷新的详情链接. */
function viewRequest(id) {
    router.push({name: route.name, query: {...route.query, id}});
}

/** 回到原筛选, 清除私人联系号码. */
function backToList() {
    const query = {...route.query};
    delete query.id;
    router.push({name: route.name, query});
}

/** 从路由读取详情, 晚到回包不得打开其他客户的记录. */
function loadDetailRoute(id) {
    if (/^[1-9]\d*$/.test(String(id ?? ''))) {
        open(id);
        return;
    }
    ++detailSequence;
    expiredReminder.value = null;
    expiryError.value = false;
    selected.value = 0;
    fullPhone.value = '';
    detail.value = null;
}

/** 处理岗位主动查看授权号码, 服务器负责工作室权限和审计. */
async function showPhone() {
    const id = selected.value;
    const revision = detail.value.request.revision;
    try {
        const result = await request('/' + id + '/contact');
        if (id === selected.value && revision === detail.value?.request.revision) {fullPhone.value = result.phone || '';}
    } catch (failure) {
        ElMessage.error(failure.response?.data?.msg || failure.message);
    }
}

/** 优先展示材料实测参数, 旧快照缺失时沿用名称. */
function materialSize(row) {
    try {
        const specs = JSON.parse(row.materialParams || '{}');
        const mm = specs.diameterMm || specs.spanMm;
        return mm && !row.name.replace(/\s/g, '').includes(mm + 'mm') ? mm + ' mm' : '';
    } catch {
        return '';
    }
}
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
    flex-wrap: wrap;
}
.request-dot {display:inline-block; width:7px; height:7px; border-radius:50%; background:var(--el-color-danger); margin-right:6px;}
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
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 0 12px;
}
.quote-fields :deep(.el-form-item) {margin-bottom:12px;}
.quote-fields :deep(.el-form-item__label) {margin-bottom:4px;}
.quote-lines {margin-bottom:14px;}
@media (min-width:1740px) {
    .quote-fields {grid-template-columns:repeat(6,minmax(0,1fr));}
}
@media (max-width:640px) {
    .quote-fields {grid-template-columns:repeat(2,minmax(0,1fr));}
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
.detail-route-heading,.expiry-action {display:flex; align-items:center; flex-wrap:wrap; gap:8px 12px;}
.detail-route-heading {padding:0 0 12px;}
.expiry-action {margin-left:auto; color:var(--el-text-color-regular);}
.detail-layout {display:grid; grid-template-columns:minmax(258px, 31%) minmax(0,1fr); gap:18px; align-items:start;}
.detail-artwork {position:sticky; top:10px; min-width:0;}
.detail-artwork h2,.detail-artwork p {margin:0 0 8px;}
.detail-length {display:flex; gap:8px 16px; flex-wrap:wrap; margin:10px 0 16px; color:var(--el-text-color-secondary);}
.detail-business {display:flex; flex-direction:column; min-width:0; min-height:0;}
@media (min-width:1041px) and (min-height:610px) {
    .requests-page,.request-detail {height:100%;}
    .request-detail {display:flex; flex-direction:column;}
    .detail-layout {flex:1; min-height:0; grid-template-rows:minmax(0,1fr); align-items:stretch;}
    .detail-artwork {position:static; overflow:auto;}
}
.detail-business :deep(.el-tabs) {flex:1; min-height:0; display:flex; flex-direction:column;}
.detail-business :deep(.el-tabs__content) {flex:1; min-height:0; overflow-y:auto; padding:0 8px 16px 0; scroll-padding:12px;}
.request-thumb-link {border:0; background:transparent; color:inherit; display:flex; align-items:center; gap:8px; padding:0; text-align:left; cursor:pointer;}
.request-thumb-link img {flex:none; width:58px; height:58px; object-fit:contain; border-radius:5px; background:#f3ece4;}
.request-thumb-link small,.request-phone {display:block; color:var(--el-text-color-secondary);}
.quote-history-title {display:flex; align-items:center; gap:10px;}
.contact-summary {display:grid; gap:6px; margin:10px 0; line-height:1.6; overflow-wrap:anywhere;}
.contact-line {display:flex; align-items:baseline; flex-wrap:wrap; gap:2px 8px;}
.contact-line a {margin-left:auto; color:var(--el-color-primary);}
.request-delivery {flex:1; min-width:min(100%,220px); line-height:1.65; overflow-wrap:anywhere;}
.delivery-line {display:flex; align-items:baseline; flex-wrap:wrap; gap:0 10px; color:var(--el-text-color-primary);}
.delivery-line span:first-child {flex:none; width:4em; color:var(--el-text-color-regular);}
.delivery-line span:last-child {flex:1; min-width:min(100%,110px);}
.contact-summary span,.material-cell small {color:var(--el-text-color-secondary); margin-right:6px;}
.request-progress {display:flex; flex-wrap:wrap; align-items:center; justify-content:space-between;
    padding:10px 16px; gap:8px; background:var(--el-color-primary-light-9); color:var(--el-color-primary);}
.customer-notes {width:100%; white-space:pre-wrap; overflow-wrap:anywhere;}
.material-cell {display:flex; align-items:center; gap:8px;}
.material-cell .el-image {width:35px; height:35px; flex:none; border-radius:4px; background:#f2eee8;}
.material-cell small {display:block;}
.detail-business :deep(.el-tabs__header) {position:sticky; top:0; z-index:3; background:white;}
.quote-footer {flex:none; background:white; padding:10px 0 0; flex-wrap:wrap;}
@media (max-width:1040px), (max-height:609px) {.detail-layout {grid-template-columns:minmax(0,1fr);} .detail-artwork {position:static;} .detail-business {height:auto;}}
</style>
