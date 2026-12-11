<template>
    <nav class="site-navbar">
        <div class="site-navbar__header">
            <div class="site-navbar__brand">
                <router-link class="site-navbar__brand-lg" :to="brandDestination">{{
                    brandLabel
                }}</router-link>
                <router-link
                    class="site-navbar__brand-mini"
                    :to="brandDestination"
                    :aria-label="brandLabel"
                    >{{ isPlatform ? 'C' : '珍' }}</router-link
                >
                <span v-if="releaseVersion && !sidebarFold" class="brand-version">{{ releaseVersion }}</span>
            </div>
        </div>
        <div class="site-navbar__body clearfix">
            <el-menu class="site-navbar__menu" mode="horizontal" :ellipsis="false">
                <el-menu-item
                    class="site-navbar__switch"
                    index="0"
                    aria-label="展开或折叠导航"
                    @click="sidebarFold = !sidebarFold"
                >
                    <!-- 折叠入口使用三横线图形, 避免旧几何图标看起来像文字. -->
                    <svg
                        viewBox="0 0 24 24"
                        width="18"
                        height="18"
                        fill="none"
                        stroke="currentColor"
                        stroke-width="1.8"
                        stroke-linecap="round"
                        aria-hidden="true"
                    >
                        <path d="M4 6h16M4 12h16M4 18h16" />
                    </svg>
                </el-menu-item>
            </el-menu>
            <span v-if="isPlatform" class="platform-identity">平台管理</span>
            <el-menu
                class="site-navbar__menu site-navbar__menu--right"
                mode="horizontal"
                :ellipsis="false"
            >
                <el-menu-item class="site-navbar__avatar" index="2">
                    <el-dropdown :show-timeout="0" placement="bottom">
                        <span class="el-dropdown-link">
                            <icon-svg name="studio-user"></icon-svg>{{ userName }}
                        </span>
                        <template #dropdown
                            ><el-dropdown-menu>
                                <el-dropdown-item @click="updatePasswordHandle()"
                                    >修改密码</el-dropdown-item
                                >
                                <el-dropdown-item @click="logoutHandle()">退出</el-dropdown-item>
                            </el-dropdown-menu></template
                        >
                    </el-dropdown>
                </el-menu-item>
            </el-menu>
        </div>
        <!-- 弹窗, 修改密码 -->
        <update-password v-if="updatePassowrdVisible" ref="updatePassowrd"></update-password>
    </nav>
</template>

<script>
import UpdatePassword from './main-navbar-update-password';
import {clearLoginInfo} from '@/utils';
import {merchantWorkspaceName} from '@/router/workspace-navigation';

export default {
    /** 初始化当前组件的响应式界面和表单状态. */
    data() {
        return {
            updatePassowrdVisible: false,
            releaseVersion: '',
        };
    },
    components: {
        UpdatePassword,
    },
    /** 从实际运行的发行清单读取品牌版本. */
    async mounted() {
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
    computed: {
        /** 平台身份沿用当前系统授权. */
        isPlatform() {
            return this.isAuth('platform:merchant:manage');
        },
        /** 登录后根据当前身份展示对应品牌. */
        brandLabel() {
            return this.isPlatform ? 'CaratCraft' : merchantWorkspaceName;
        },
        /** 品牌链接指向当前账号的主入口. */
        brandDestination() {
            return {name: this.isPlatform ? 'platform-overview' : 'home'};
        },
        sidebarFold: {
            /** 读取当前控件或页面的响应式绑定值. */
            get() {
                return this.$store.state.common.sidebarFold;
            },
            /** 将新值同步到当前控件或页面的绑定状态. */
            set(val) {
                this.$store.commit('common/updateSidebarFold', val);
            },
        },
        userName: {
            /** 读取当前控件或页面的响应式绑定值. */
            get() {
                return this.$store.state.user.name;
            },
        },
    },
    methods: {
        // 修改密码
        updatePasswordHandle() {
            this.updatePassowrdVisible = true;
            this.$nextTick(() => {
                this.$refs.updatePassowrd.init();
            });
        },
        // 退出
        logoutHandle() {
            this.$confirm(`确定进行[退出]操作?`, '提示', {
                confirmButtonText: '确定',
                cancelButtonText: '取消',
                type: 'warning',
            })
                .then(() => {
                    this.$http({
                        url: '/sys/logout',
                        method: 'post',
                    }).then(({data}) => {
                        if (data && data.code === 0) {
                            clearLoginInfo();
                            this.$router.push({path: '/login'});
                            location.reload();
                        }
                    });
                })
                .catch(() => {});
        },
    },
};
</script>

<style scoped>
.brand-version {margin-inline-start:8px; color:var(--studio-muted); font-size:11px; white-space:nowrap; font-variant-numeric:tabular-nums;}
.platform-identity {
    display: inline-flex;
    align-items: center;
    height: 60px;
    color: var(--el-text-color-secondary);
    padding-left: 12px;
}
</style>
