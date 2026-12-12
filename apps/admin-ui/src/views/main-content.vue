<template>
    <main class="studio-content">
        <el-breadcrumb separator="/" v-if="$route.meta.parent">
            <el-breadcrumb-item
                v-if="$route.meta.parent"
                :to="{name: $route.meta.parent, query: $route.query}"
            >
                {{ $route.meta.parentTitle }}
            </el-breadcrumb-item>
        </el-breadcrumb>
        <header v-if="$route.meta.title && $route.name !== 'home'" class="studio-page-heading">
            <h1 class="studio-page-title">{{ $route.meta.title }}</h1>
        </header>
        <iframe
            v-if="$route.meta.iframeUrl"
            :src="$route.meta.iframeUrl"
            :title="$route.meta.title"
        />
        <el-card v-else shadow="never" :class="{'studio-workbench-frame': $route.name === 'home'}">
            <workspace-reminders v-if="!['home', 'custom-requests'].includes($route.name) && !$route.query.id && !$route.query.workId &&
                !$route.query.orderId && !$route.query.feedbackId && !$route.query.intentId"
                :key="$route.name" :route-name="String($route.name)" compact @changed="reminderRevision++" />
            <router-view v-slot="{Component}">
                <keep-alive :max="1">
                    <component
                        :is="Component"
                        :key="$route.query.todo ? $route.path + ':' + reminderRevision : $route.path"
                    />
                </keep-alive>
            </router-view>
        </el-card>
    </main>
</template>

<script>
import {ElBreadcrumb, ElBreadcrumbItem} from 'element-plus';
import WorkspaceReminders from './common/workspace-reminders.vue';

export default {
    components: {ElBreadcrumb, ElBreadcrumbItem, WorkspaceReminders},
    /** 忽略或恢复后刷新当前待办队列, 普通业务列表继续使用原分页. */
    data() { return {reminderRevision: 0}; },
};
</script>

<style scoped>
.studio-content {
    min-width: 0;
    padding: 14px 20px 20px;
}
.studio-content .el-breadcrumb {
    margin-bottom: 9px;
}
.studio-page-heading {
    margin-bottom: 9px;
}
.studio-page-heading p {
    margin: 0 0 4px;
    color: var(--studio-muted);
    font-size: 13px;
}
.studio-content iframe {
    width: 100%;
    min-height: calc(100vh - 140px);
    border: 0;
}
.studio-page-title {
    margin: 0;
    color: var(--studio-text);
    font-size: clamp(23px, 2vw, 29px);
    font-weight: 650;
}
.studio-content :deep(> .el-card) {
    border-radius: 10px;
}
.studio-content .studio-workbench-frame {
    border: 0;
    background: transparent;
}
.studio-workbench-frame :deep(.el-card__body) {
    padding: 0;
}
</style>
