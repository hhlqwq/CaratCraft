<template>
    <aside class="site-sidebar" aria-label="主导航">
        <div class="site-sidebar__inner">
            <el-menu
                :default-active="$route.meta.menuName || $route.name"
                :default-openeds="$route.meta.group ? [$route.meta.group] : []"
                :collapse="$store.state.common.sidebarFold"
                :collapse-transition="false"
                unique-opened
                class="site-sidebar__menu"
                router
            >
                <el-menu-item
                    v-if="!isAuth('platform:merchant:manage')"
                    index="home"
                    :route="{name: 'home'}"
                >
                    <icon-svg name="studio-home" class="site-sidebar__menu-icon" />
                    <template #title>工作台</template>
                </el-menu-item>
                <template v-for="group in groups" :key="group.title">
                    <el-menu-item
                        v-if="group.standalone"
                        :index="group.pages[0].name"
                        :route="{name: group.pages[0].name}"
                    >
                        <icon-svg :name="group.icon" class="site-sidebar__menu-icon" />
                        <template #title>{{ group.title }}</template>
                    </el-menu-item>
                    <el-sub-menu v-else :index="group.title">
                        <template #title>
                            <icon-svg :name="group.icon" class="site-sidebar__menu-icon" />
                            <span>{{ group.title }}</span>
                            <span v-if="groupCount(group)" class="todo-badge todo-badge--group"
                                  :aria-label="'待办 ' + groupCount(group) + ' 项'">{{ badge(groupCount(group)) }}</span>
                        </template>
                        <el-menu-item
                            v-for="page in group.pages"
                            :key="page.name"
                            :index="page.name"
                            :route="{name: page.name}"
                        >
                            {{ page.title }}
                            <button v-if="pageCount(page.name)" type="button" class="todo-badge"
                                :aria-label="'打开' + page.title + '待办 ' + pageCount(page.name) + ' 项'"
                                @click.stop="openPending(page.name)">{{ badge(pageCount(page.name)) }}</button>
                        </el-menu-item>
                    </el-sub-menu>
                </template>
            </el-menu>
            <footer v-if="releaseVersion" class="site-sidebar-version">
                <span :title="releaseVersion">{{ releaseVersion }}</span>
            </footer>
        </div>
    </aside>
</template>

<script>
import {workspaceGroups} from '@/router/workspace-navigation';
import {loadDashboardSummary} from '@/utils/dashboard-summary';

const todoKeys = {
    'custom-component-stock': ['stockOut'],
    'custom-requests': ['customReview', 'customQuote'],
    'custom-work-order': ['workReview', 'workMaking', 'workQuality'],
    'mall-order': ['contactPending', 'toShip'],
    'mall-aftersale': ['supportPending'],
    'mall-aftercare': ['careReview', 'careShipping'],
    'mall-refund': ['refundReview', 'refundExecute', 'refundRetry', 'refundAttention'],
    'mall-feedback': ['feedbackPending'],
    'community-posts': ['communityReview'],
};

export default {
    /** 仅从当前已认证账号的服务端菜单构建分组. */
    data() {
        return {
            groups: workspaceGroups(JSON.parse(sessionStorage.getItem('menuList') || '[]')),
            summary: {},
            releaseVersion: '',
            timer: null,
        };
    },
    watch: {
        /** 切换页面时重新读取状态, 查看页面本身不扣减待办. */
        '$route.name'() {
            this.refreshTodos();
        },
    },
    /** 仅在商家导航存在可办事项时持续更新服务端统计. */
    mounted() {
        this.readReleaseVersion();
        if (this.groups.some((group) => group.pages.some((page) => todoKeys[page.name]))) {
            this.refreshTodos();
            this.timer = window.setInterval(this.refreshTodos, 30000);
            window.addEventListener('focus', this.refreshTodos);
            window.addEventListener('caratcraft-dashboard-change', this.refreshTodos);
        }
    },
    /** 退出管理布局后停止查询. */
    beforeUnmount() {
        window.clearInterval(this.timer);
        window.removeEventListener('focus', this.refreshTodos);
        window.removeEventListener('caratcraft-dashboard-change', this.refreshTodos);
    },
    methods: {
        /** 从实际运行的发行清单读取品牌版本. */
        async readReleaseVersion() {
            try {
                const response = await fetch('/release.json', {cache: 'no-store'});
                if (!response.ok) return;
                const {version} = await response.json();
                if (typeof version === 'string' && /^\d+\.\d+\.\d+(?:-[a-zA-Z0-9.-]+)?$/.test(version)) {
                    this.releaseVersion = 'v' + version;
                }
            } catch {
                // 发行清单不可读时保留已有标题.
            }
        },

        /** 仅显示已授权的真实数字, 临时失败时保留上次成功值. */
        async refreshTodos() {
            if (document.hidden || !this.groups.some((group) =>
                group.pages.some((page) => todoKeys[page.name]))) return;
            try {
                this.summary = await loadDashboardSummary();
            } catch {
                // 下一次刷新从服务端重新读取.
            }
        },
        /** 角标直接打开业务待办, 订单优先进入有提醒的队列. */
        openPending(name) {
            const todo = name === 'mall-order'
                ? (this.summary.contactPending > 0 ? 'contactPending' : 'toShip')
                : 'pending';
            this.$router.push({name, query:{todo}});
        },
        /** 相同记录若匹配同页两个待办, 只在角标计一次. */
        pageCount(name) {
            const count = (todoKeys[name] || []).reduce((sum, key) => sum + (this.summary[key] || 0), 0);
            const overlap = {'custom-requests': 'customOverlap', 'mall-refund': 'refundOverlap'}[name];
            return Math.max(0, count - (this.summary[overlap] || 0));
        },
        /** 售后受理与退款页的同一笔申请只在一级角标计一次. */
        groupCount(group) {
            const names = group.pages.map((page) => page.name);
            const count = names.reduce((sum, name) => sum + this.pageCount(name), 0);
            const overlap = names.includes('mall-aftersale') && names.includes('mall-refund')
                ? (this.summary.supportReviewOverlap || 0) + (this.summary.supportExecuteOverlap || 0)
                : 0;
            return Math.max(0, count - overlap);
        },
        /** 角标限制三字符, 完整数量由无障碍标签提供. */
        badge(count) {
            return count > 99 ? '99+' : count;
        },
    },
};
</script>

<style scoped>
.site-sidebar__inner {
    display: flex;
    flex-direction: column;
    height: 100%;
}
.site-sidebar__menu {flex:1; min-height:0; overflow-y:auto;}
.site-sidebar-version {
    flex: none;
    display: flex;
    justify-content: center;
    align-items: center;
    gap: 12px;
    padding: 12px 12px 3px;
    color: var(--studio-muted);
    font-size: 13px;
    line-height: 22px;
    font-variant-numeric: tabular-nums;
}
.site-sidebar-version::before, .site-sidebar-version::after {
    content: '';
    flex: 1;
    height: 1px;
    background: var(--studio-edge);
}
.site-sidebar-version span {max-width:100%; overflow:hidden; white-space:nowrap; text-overflow:ellipsis;}
.site-sidebar--fold .site-sidebar-version {padding-inline:2px; gap:0; font-size:12px;}
.site-sidebar--fold .site-sidebar-version::before, .site-sidebar--fold .site-sidebar-version::after {display:none;}
.todo-badge {
    margin-inline-start: auto;
    margin-inline-end: 14px;
    padding: 0 5px;
    min-width: 18px;
    border-radius: 9px;
    background: #b83b42;
    color: white;
    text-align: center;
    font-size: 11px;
    font-variant-numeric: tabular-nums;
    line-height: 18px;
}
button.todo-badge {border:0; cursor:pointer;}
.el-menu--collapse .todo-badge--group {
    position: absolute;
    inset: 2px 2px auto auto;
    margin: 0;
}
</style>
