<template>
    <section class="insights" :aria-busy="loading">
        <div class="insights-top">
            <h2 v-if="compact">经营概况</h2>
            <el-radio-group v-model="days" size="small" aria-label="统计期间">
                <el-radio-button :label="1">今日</el-radio-button>
                <el-radio-button :label="-1">昨日</el-radio-button>
                <el-radio-button :label="7">近 7 天</el-radio-button>
                <el-radio-button :label="30">近 30 天</el-radio-button>
                <el-radio-button :label="90">近 90 天</el-radio-button>
                <el-radio-button :label="0">自定义</el-radio-button>
            </el-radio-group>
            <el-date-picker
                v-if="days === 0"
                v-model="dateRange"
                type="daterange"
                start-placeholder="开始日期"
                end-placeholder="结束日期"
                value-format="YYYY-MM-DD"
            />
            <el-button v-if="error" size="small" @click="load">重试</el-button>
        </div>
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <p v-else-if="!summary" role="status">
            {{ loading ? '正在读取经营数据…' : '请选择统计日期' }}
        </p>
        <template v-else>
            <div class="insights-range">{{ summary.start }} 至 {{ summary.end }}</div>
            <div class="insight-grid" :class="{'insight-grid--compact': compact}">
                <div v-for="card in cards" :key="card.label" class="insight-card">
                    <span>{{ card.label }}</span>
                    <strong>{{ card.value }}</strong>
                    <small v-if="card.note">{{ card.note }}</small>
                </div>
            </div>
            <template>
                <div class="insight-panels">
                    <section class="insight-panel">
                        <div class="insights-top">
                            <h2>经营趋势</h2>
                            <el-radio-group v-model="trend" size="small" aria-label="趋势指标">
                                <el-radio-button label="amount">实收金额</el-radio-button>
                                <el-radio-button label="paidOrders">支付订单</el-radio-button>
                                <el-radio-button label="growth">新增客户</el-radio-button>
                            </el-radio-group>
                        </div>
                        <p v-if="!points.length" class="empty-copy">此期间暂无记录</p>
                        <div v-else>
                            <div class="trend-chart" :aria-label="trendLabel">
                                <button
                                    v-for="point in points"
                                    :key="point.day"
                                    type="button"
                                    class="trend-day"
                                    :class="{'trend-day--selected': focusDay === point.day}"
                                    :aria-label="point.day + ' ' + displayPoint(point.value)"
                                    @focus="focusDay = point.day"
                                    @mouseenter="focusDay = point.day"
                                    @click="focusDay = point.day"
                                >
                                    <span :style="{height: point.height + '%'}"></span>
                                </button>
                            </div>
                            <div class="trend-caption">
                                <span>{{ summary.start }}</span>
                                <strong v-if="focused"
                                    >{{ focused.day }} · {{ trendLabel }}
                                    {{ displayPoint(focused.value) }}</strong
                                >
                                <span>{{ summary.end }}</span>
                            </div>
                        </div>
                    </section>
                    <section class="insight-panel" v-if="!compact">
                        <h2>成交构成</h2>
                        <dl>
                            <div>
                                <dt>普通商品</dt>
                                <dd>{{ money(summary.revenue.standardAmount) }}</dd>
                            </div>
                            <div>
                                <dt>DIY 定制</dt>
                                <dd>{{ money(summary.revenue.customAmount) }}</dd>
                            </div>
                            <div>
                                <dt>定制申请／已付</dt>
                                <dd>
                                    {{ summary.customConversion?.requested }}／{{
                                        summary.customConversion?.paid
                                    }}
                                </dd>
                            </div>
                        </dl>
                        <p class="empty-copy">转化按期间首次提交的申请和当前已支付结果计算。</p>
                    </section>
                </div>
                <div class="insight-panels insight-panels--equal">
                    <section
                        v-for="panel in compact ? rankings.slice(0, 1) : rankings"
                        :key="panel.title"
                        class="insight-panel"
                    >
                        <h2>{{ panel.title }}</h2>
                        <ol v-if="panel.rows.length" class="insight-ranking">
                            <li
                                v-for="item in panel.rows"
                                :key="item.id || item.type + ':' + item.code"
                            >
                                <span>{{ item.name }}</span
                                ><strong>{{ number(item.quantity) }}</strong>
                            </li>
                        </ol>
                        <p v-else class="empty-copy">此期间暂无成交记录</p>
                    </section>
                </div>
                <section v-if="!compact" class="insight-panel">
                    <h2>最近支付动态</h2>
                    <el-table :data="summary.recent" empty-text="此期间暂无支付记录">
                        <el-table-column label="订单编号" prop="number" min-width="150" />
                        <el-table-column label="支付时间" prop="time" min-width="150" />
                        <el-table-column label="实付金额" min-width="110">
                            <template #default="{row}">{{ money(row.amount) }}</template>
                        </el-table-column>
                    </el-table>
                </section>
            </template>
        </template>
    </section>
</template>

<script setup>
import {computed, onUnmounted, ref, watch} from 'vue';
import http from '@/utils/httpRequest';

const props = defineProps({compact: Boolean});
const days = ref(30);
const dateRange = ref(null);
const summary = ref(null);
const loading = ref(false);
const error = ref('');
const trend = ref('amount');
const focusDay = ref('');
let generation = 0;
const amountFormatter = new Intl.NumberFormat('zh-CN', {
    style: 'currency',
    currency: 'CNY',
});
const numberFormatter = new Intl.NumberFormat('zh-CN');
const trendLabels = {
    amount: '实收金额',
    paidOrders: '支付订单',
    growth: '新增客户',
};
const trendLabel = computed(() => trendLabels[trend.value]);

/** 货币和计数分别格式化, 不用零替代缺失指标. */
function money(value) {
    return value == null ? '—' : amountFormatter.format(value);
}

/** 计数以服务端真实值呈现. */
function number(value) {
    return value == null ? '—' : numberFormatter.format(value);
}

/** 图表根据所选指标格式化读数. */
function displayPoint(value) {
    return trend.value === 'amount' ? money(value) : number(value);
}

const cards = computed(() => {
    const {orders, revenue, customers, returning, active} = summary.value;
    const core = [
        {
            label: '成交金额',
            value: money(revenue.paidAmount),
            note: '已支付订单金额',
        },
        {label: '下单人数', value: number(orders.placedCustomers)},
        {label: '支付订单', value: number(revenue.paidOrders)},
        {label: '支付人数', value: number(revenue.paidCustomers)},
        {label: '累计注册客户', value: number(customers.registered)},
        {label: '会员人数', value: number(customers.members)},
        {
            label: '期间新增注册',
            value: number(customers.newRegistrations),
            note: '按实际创建账号统计',
        },
    ];
    if (props.compact) {
        return core;
    }
    return core.concat([
        {label: '下单量', value: number(orders.orders)},
        {label: '已完成退款', value: money(revenue.refundAmount), note: '按退款确认日期统计'},
        {
            label: '净成交额',
            value: money(revenue.netAmount),
            note: '期间成交金额扣减同期已完成退款',
        },
        {
            label: '客单价',
            value: money(revenue.averageOrderAmount),
            note: '期间成交金额除以支付订单数',
        },
        {label: '复购人数', value: number(returning)},
        {
            label: '历史关联注册',
            value: number(customers.historicalRegistrations),
            note: '无已核实的本店注册事件',
        },
        {label: '会员人数', value: number(customers.members)},
        {
            label: '期间活跃客户',
            value: number(active),
            note: '按实际登录或进入小程序去重',
        },
        {label: '访客统计', value: '未接入', note: '匿名访客尚无可用来源'},
    ]);
});
const rankings = computed(() => [
    {title: '热销商品', rows: summary.value.topGoods},
    {title: '热门定制材料（使用实例）', rows: summary.value.topMaterials},
]);

const points = computed(() => {
    const data = summary.value;
    const source = trend.value === 'growth' ? data.growth : data.payments;
    if (!source.length) {
        return [];
    }
    const key = trend.value === 'growth' ? 'customers' : trend.value;
    const recorded = new Map(source.map((row) => [row.day, Number(row[key])]));
    const maximum = Math.max(...recorded.values(), 1);
    const start = Date.parse(data.start + 'T00:00:00Z');
    const end = Date.parse(data.end + 'T00:00:00Z');
    return Array.from({length: 1 + (end - start) / 86_400_000}, (_, index) => {
        const day = new Date(start + index * 86_400_000).toISOString().slice(0, 10);
        const value = recorded.get(day) ?? 0;
        return {day, value, height: Math.max(0, (value / maximum) * 100)};
    });
});
const focused = computed(() => points.value.find((item) => item.day === focusDay.value));

/** 按当前选择查询经营数据, 较早响应不能覆盖新日期范围. */
async function load() {
    const request = ++generation;
    error.value = '';
    focusDay.value = '';
    summary.value = null;
    if (days.value === 0 && !dateRange.value?.length) {
        loading.value = false;
        return;
    }
    loading.value = true;
    try {
        const {data} = await http({
            url: '/mall/dashboard/metrics',
            method: 'get',
            params:
                days.value === 0
                    ? {from: dateRange.value[0], through: dateRange.value[1]}
                    : {days: Math.max(days.value, 1), yesterday: days.value === -1},
            loading: false,
            showError: false,
        });
        if (request === generation) {
            if (data?.code !== 0 || !data.data?.orders) {
                throw new Error(data?.msg || '经营数据读取失败');
            }
            summary.value = data.data;
        }
    } catch (failure) {
        if (request === generation) {
            error.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        if (request === generation) {
            loading.value = false;
        }
    }
}

watch([days, dateRange], load, {immediate: true});
onUnmounted(() => generation++);
</script>

<style scoped>
.insights {
    display: grid;
    gap: 14px;
    margin-bottom: 20px;
}
.insights-top,
.trend-caption {
    display: flex;
    gap: 12px;
    flex-wrap: wrap;
    align-items: center;
    justify-content: space-between;
}
.insights-top h2,
.insight-panel h2 {
    margin: 0;
    font-size: 16px;
}
.insights-range,
.empty-copy,
.trend-caption,
.insight-card small {
    color: var(--studio-muted);
}
.insight-grid,
.insight-panels {
    display: grid;
    gap: 12px;
}
.insight-grid {
    grid-template-columns: repeat(auto-fit, minmax(min(100%, 190px), 1fr));
}
.insight-grid--compact {
    grid-template-columns: repeat(12, minmax(0, 1fr));
}
.insight-grid--compact .insight-card {
    grid-column: span 3;
}
.insight-grid--compact .insight-card:nth-child(n + 5) {
    grid-column: span 4;
}
@media (max-width: 800px) {
    .insight-grid--compact .insight-card {
        grid-column: span 6;
    }
    .insight-grid--compact .insight-card:nth-child(n + 5) {
        grid-column: span 4;
    }
}
.insight-card,
.insight-panel {
    padding: 18px;
    background: var(--studio-surface);
    border: 1px solid var(--studio-edge);
    border-radius: 8px;
}
.insight-card {
    display: grid;
    gap: 4px;
}
.insight-card strong {
    color: var(--studio-brand);
    font-size: 25px;
    font-variant-numeric: tabular-nums;
}
.insight-panels {
    grid-template-columns: minmax(0, 3fr) minmax(0, 1fr);
}
.insight-panels--equal {
    grid-template-columns: repeat(2, minmax(0, 1fr));
}
.trend-chart {
    display: flex;
    height: 162px;
    margin: 18px 0 10px;
    border-bottom: 1px solid var(--studio-edge);
    background: repeating-linear-gradient(to top, transparent 0 39px, var(--studio-edge) 39px 40px);
}
.trend-day {
    position: relative;
    flex: 1;
    min-width: 0;
    padding: 0;
    border: 0;
    background: transparent;
    cursor: pointer;
}
.trend-day span {
    position: absolute;
    bottom: 0;
    left: 15%;
    width: 70%;
    background: var(--studio-brand);
    border-radius: 2px 2px 0 0;
}
.trend-day--selected {
    background: var(--el-color-primary-light-9);
}
.insight-ranking,
.insight-panel dl {
    padding: 0;
    margin-bottom: 0;
}
.insight-ranking li,
.insight-panel dl div {
    display: flex;
    gap: 12px;
    justify-content: space-between;
    padding: 9px 0;
    border-bottom: 1px solid var(--studio-edge);
}
.insight-panel dd {
    margin: 0;
    font-weight: 600;
}
@media (max-width: 880px) {
    .insight-panels {
        grid-template-columns: minmax(0, 1fr);
    }
}
</style>
