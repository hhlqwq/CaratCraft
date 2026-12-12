<template>
    <div class="merchant-home" :aria-busy="loading">
        <header class="workbench-heading">
            <h1>工作台</h1>
            <div class="heading-actions">
                <el-button
                    v-if="isAuth('sys:monitor:server')"
                    @click="monitorVisible = !monitorVisible"
                    >{{ monitorVisible ? '返回业务待办' : '系统监控' }}</el-button
                >
                <el-button v-if="!monitorVisible" :loading="loading" @click="load">刷新</el-button>
            </div>
        </header>
        <server-monitor v-if="monitorVisible" />
        <template v-else>
            <el-alert v-if="error" :title="error" type="error" :closable="false" />
            <div
                v-else-if="taskCards.length || shortcuts.length"
                class="workbench-grid"
                :class="{'workbench-grid--paired': taskCards.length && shortcuts.length}"
            >
                <section v-if="taskCards.length" class="workbench-panel">
                    <h2>业务待办</h2>
                    <div v-for="group in taskGroups" :key="group.name" class="task-group">
                        <h3>{{ group.name }}</h3>
                        <div class="task-grid">
                            <button
                                v-for="card in group.cards"
                                :key="card.key"
                                type="button"
                                class="task-card"
                                @click="go(card)"
                            >
                                <span>{{ card.label }}</span>
                                <strong>{{ summary[card.key] }}</strong>
                            </button>
                        </div>
                    </div>
                </section>
                <section v-if="shortcuts.length" class="workbench-panel">
                    <h2>快捷入口</h2>
                    <router-link
                        v-for="card in shortcuts"
                        :key="card.key"
                        :to="{name: card.route}"
                        class="shortcut"
                    >
                        <icon-svg v-if="card.icon" :name="card.icon" aria-hidden="true" />
                        {{ card.label }}
                    </router-link>
                </section>
            </div>
            <p v-else-if="loading" class="workbench-panel" role="status">正在加载工作台…</p>
            <p v-else class="workbench-panel" role="status">
                当前账号没有可查看的工作台待办。可从左侧进入已授权的功能。
            </p>
            <section v-if="summary.commerceMode === 'CONTACT' && summary.contactPending != null" class="workbench-contact">
                <h2>购买需求进度</h2>
                <router-link :to="{name:'mall-order', query:{todo:'contactPending', intentStatus:'CONTACTED'}}">待确认 <strong>{{ summary.contactInProgress }}</strong></router-link>
                <router-link :to="{name:'mall-order', query:{todo:'contactPending', intentStatus:'CONFIRMED'}}">已确认 <strong>{{ summary.contactConfirmed }}</strong></router-link>
            </section>
            <merchant-insights v-if="$router.hasRoute('mall-merchant-insights')" compact />
        </template>
    </div>
</template>

<script>
import ServerMonitor from '../modules/sys/server-monitor';
import MerchantInsights from '../modules/mall/merchant-insights';
import {loadDashboardSummary} from '@/utils/dashboard-summary';

export default {
    components: {ServerMonitor, MerchantInsights},
    /** 初始化只读业务统计, 不填充虚构经营数据. */
    data() {
        return {
            summary: {},
            loading: false,
            error: '',
            monitorVisible: false,
            cards: [
                {key: 'goods', label: '商品列表', route: 'mall-goods'},
                {
                    key: 'stockOut',
                    label: '库存异常',
                    route: 'custom-component-stock',
                    todo: 'stockOut',
                },
                {key: 'diy', label: '定制配置', route: 'custom-configuration'},
                {key:'customTasks', label:'待处理定制', route:'custom-requests', todo:'requests'},
                {key:'workPending', label:'待处理工单', route:'custom-work-order', todo:'work'},
                {key: 'contactPending', label: '待跟进需求', route: 'mall-order', todo: 'contactPending'},
                {key: 'toShip', label: '待发货', route: 'mall-order', todo: 'toShip'},
                {
                    key: 'supportPending',
                    label: '待处理售后',
                    route: 'mall-aftersale',
                    todo: 'supportPending',
                },
                {key:'carePending', label:'待处理维修与改款', route:'mall-aftercare', todo:'care'},
                {key: 'feedback', label: '客户反馈', route: 'mall-feedback'},
                {
                    key: 'feedbackPending',
                    label: '待回复事项',
                    route: 'mall-feedback',
                    todo: 'feedbackPending',
                },
                {key:'refundPending', label:'待处理退款', route:'mall-refund', todo:'refunds'},
                {
                    key: 'communityReview',
                    label: '待审核灵感内容',
                    route: 'community-posts',
                    todo: 'communityReview',
                },
                {key: 'employees', label: '员工账号', route: 'sys-user'},
                {key: 'roles', label: '岗位与权限', route: 'sys-role'},
                {key: 'audit', label: '操作日志', route: 'sys-log'},
                {key: 'customers', label: '客户列表', route: 'mall-customers'},
                {key: 'metrics', label: '完整经营报表', route: 'mall-merchant-insights'},
            ],
        };
    },
    computed: {
        /** 待办必须同时有可进入的路由及服务端返回的数量, 保留真实零值. */
        taskCards() {
            return this.cards.filter(
                ({key, route}) =>
                    this.$router.hasRoute(route) && typeof this.summary[key] === 'number'
            );
        },
        /** 只分组服务端实际授权的待办, 空分组保持隐藏. */
        taskGroups() {
            const names = {
                'custom-requests': '定制与报价',
                'custom-work-order': '生产与质检',
                'mall-order': '发货履约',
                'mall-refund': '资金退款',
                'mall-aftersale': '客服与售后',
                'mall-aftercare': '客服与售后',
                'mall-feedback': '客服与售后',
                'custom-component-stock': '库存预警',
            };
            const sections = new Map();
            for (const task of this.taskCards) {
                const name = names[task.route] || '内容审核';
                if (!sections.has(name)) {
                    sections.set(name, {name, cards: []});
                }
                sections.get(name).cards.push(task);
            }
            return Array.from(sections.values());
        },
        /** 快捷入口仅取服务端明确启用并已注册的页面. */
        shortcuts() {
            return this.cards
                .filter(
                    ({key, route}) => this.summary[key] === true && this.$router.hasRoute(route)
                )
                .map((card) => ({
                    ...card,
                    icon: this.$router.resolve({name: card.route}).meta.icon,
                }));
        },
    },
    /** 每次进入读取最新数据, 不创建后台定时器. */
    activated() {
        this.load();
    },
    /** 接收其他业务页面完成处理后的即时刷新. */
    mounted() { window.addEventListener('caratcraft-dashboard-change', this.load); },
    /** 页面销毁后停止接收待办事件. */
    beforeUnmount() { window.removeEventListener('caratcraft-dashboard-change', this.load); },
    methods: {
        /** 加载业务数据并清除过期显示. */
        async load() {
            if (this.loading) {
                return;
            }
            this.loading = true;
            this.error = '';
            try {
                const summary = await loadDashboardSummary();
                this.summary = {...summary};
                for (const [name, fields, overlap] of [
                    ['customTasks', ['customReview','customQuote'], 'customOverlap'],
                    ['workPending', ['workReview','workMaking','workQuality']],
                    ['carePending', ['careReview','careShipping']],
                    ['refundPending', ['refundReview','refundExecute','refundRetry','refundAttention'], 'refundOverlap'],
                ]) {
                    if (fields.some((key) => typeof summary[key] === 'number')) {
                        this.summary[name] = fields.reduce((sum,key) => sum + (summary[key] || 0), 0) - (summary[overlap] || 0);
                    }
                }
            } catch (error) {
                this.summary = {};
                this.error = error.message || '业务待办读取失败';
            } finally {
                this.loading = false;
            }
        },
        /** 使用已有菜单路由进入实际业务页面. */
        go(card) {
            this.$router
                .push({name: card.route, query: card.todo ? {todo: card.todo} : {}})
                .catch(() => {});
        },
    },
};
</script>

<style scoped>
.merchant-home {
    color: var(--studio-text);
}
.workbench-heading {
    display: flex;
    justify-content: space-between;
    align-items: center;
    flex-wrap: wrap;
    gap: 12px;
    margin-bottom: 12px;
}
h1 {
    margin: 0;
    font-size: 26px;
    font-weight: 650;
}
.heading-actions {
    display: flex;
    flex-wrap: wrap;
    gap: 10px;
}
.workbench-grid {
    display: grid;
    align-items: start;
    gap: 16px;
}
.workbench-grid--paired {
    grid-template-columns: minmax(0, 3fr) minmax(210px, 1fr);
}
.workbench-panel {
    margin: 0;
    padding: 20px;
    background: var(--studio-surface);
    border: 1px solid var(--studio-edge);
    border-radius: 8px;
}
.workbench-panel h2 {
    margin: 0 0 16px;
    font-size: 16px;
    font-weight: 650;
}
.task-grid {
    display: flex;
    flex-wrap: wrap;
    gap: 10px;
}
.task-group + .task-group {
    margin-top: 12px;
    padding-top: 10px;
    border-top: 1px solid var(--studio-edge);
}
.task-group h3 {
    color: var(--studio-muted);
    font-size: 14px;
    margin: 0 0 8px;
}
.task-card {
    flex: 1 1 150px;
    min-width: 0;
    min-height: 44px;
    padding: 6px 10px;
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 6px;
    text-align: left;
    border: 1px solid var(--studio-edge);
    border-radius: 6px;
    background: #f8faf8;
    color: var(--studio-text);
    cursor: pointer;
}
.task-card:hover,
.shortcut:hover {
    border-color: var(--el-color-primary-light-5);
    background: var(--el-color-primary-light-9);
}
.task-card:focus-visible,
.shortcut:focus-visible {
    outline: 2px solid var(--studio-brand);
    outline-offset: 2px;
}
.task-card strong {
    display: block;
    color: var(--studio-brand);
    font-size: 17px;
    font-variant-numeric: tabular-nums;
    font-weight: 600;
}
.shortcut {
    display: flex;
    align-items: center;
    gap: 10px;
    min-height: 40px;
    padding: 6px 10px;
    border: 1px solid transparent;
    border-radius: 6px;
    color: var(--studio-text);
}
.shortcut .icon-svg {
    width: 18px;
    height: 18px;
    color: var(--studio-brand);
}
@media (max-width: 860px) {
    .workbench-grid--paired {
        grid-template-columns: minmax(0, 1fr);
    }
}
.workbench-contact {display:flex; flex-wrap:wrap; align-items:center; gap:10px 24px; margin:12px 0; padding:12px 18px; background:var(--studio-surface); border-radius:8px;}
.workbench-contact h2 {font-size:16px; margin:0;}
.workbench-contact a {color:var(--el-text-color-regular);}
</style>
