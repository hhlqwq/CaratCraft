<template>
    <main class="studio-content">
        <header v-if="$route.meta.parent || ($route.meta.title && $route.name !== 'home')" class="studio-page-heading">
            <el-breadcrumb separator="/" v-if="$route.meta.parent">
                <el-breadcrumb-item
                    v-if="$route.meta.parent"
                    :to="{name: $route.meta.parent, query: $route.query}"
                >
                    {{ $route.meta.parentTitle }}
                </el-breadcrumb-item>
            </el-breadcrumb>
                <h1 v-if="$route.meta.title && $route.name !== 'home'" class="studio-page-title">{{ $route.meta.title }}</h1>
        </header>
        <iframe
            v-if="$route.meta.iframeUrl"
            :src="$route.meta.iframeUrl"
            :title="$route.meta.title"
        />
        <el-card v-else shadow="never" :class="{'studio-workbench-frame': $route.name === 'home'}">
            <router-view v-slot="{Component}">
                <keep-alive :max="1">
                    <component
                        :is="Component"
                        :key="$route.path"
                    />
                </keep-alive>
            </router-view>
        </el-card>
    </main>
</template>

<script>
import {ElBreadcrumb, ElBreadcrumbItem} from 'element-plus';

export default {
    components: {ElBreadcrumb, ElBreadcrumbItem},
};
</script>

<style scoped>
.studio-content {
    min-width: 0;
    padding: 12px 16px 14px;
}
.studio-content .el-breadcrumb {
    margin:0;
    padding-right:14px;
    border-right:1px solid var(--studio-edge);
}
.studio-page-heading {
    display:flex;
    flex-wrap:wrap;
    gap:6px 14px;
    align-items:center;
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
    font-size: clamp(21px, 1.7vw, 26px);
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
/* 常用双栏编辑页由外层分配剩余高度, 标题和工具条换行时不挤出保存区. */
.studio-content :deep(> .el-card > .el-card__body) {padding:16px;}
.studio-content :deep(.studio-workbench-frame > .el-card__body) {padding:0;}
@media (min-width: 1041px) and (min-height: 610px) {
    .studio-content:has(.product-editor, .request-detail, .landing-open) {
        height:calc(100dvh - 60px);
        box-sizing:border-box;
        display:flex;
        flex-direction:column;
    }
    .studio-content :deep(> .el-card:has(.product-editor, .request-detail, .landing-open)) {
        flex:1; min-height:0; overflow:auto;
    }
    .studio-content :deep(> .el-card > .el-card__body:has(.product-editor, .request-detail, .landing-open)) {
        height:100%; box-sizing:border-box;
    }
}
</style>
