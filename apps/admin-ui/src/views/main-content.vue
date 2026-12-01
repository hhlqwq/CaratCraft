<template>
    <main class="studio-content">
        <el-breadcrumb separator="/" v-if="$route.meta.parent">
            <el-breadcrumb-item
                v-if="$route.meta.group && $route.meta.group !== $route.meta.parentTitle"
                >{{ $route.meta.group }}</el-breadcrumb-item
            >
            <el-breadcrumb-item
                v-if="$route.meta.parent"
                :to="{name: $route.meta.parent, query: $route.query}"
            >
                {{ $route.meta.parentTitle }}
            </el-breadcrumb-item>
            <el-breadcrumb-item>{{ $route.meta.title }}</el-breadcrumb-item>
        </el-breadcrumb>
        <header v-if="$route.meta.title && $route.name !== 'home'" class="studio-page-heading">
            <p
                v-if="
                    !$route.meta.parent &&
                    $route.meta.group &&
                    $route.meta.group !== $route.meta.title
                "
            >
                {{ $route.meta.group }}
            </p>
            <h1 class="studio-page-title">{{ $route.meta.title }}</h1>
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
                        :key="$route.name === 'home' ? 'home' : $route.path"
                    />
                </keep-alive>
            </router-view>
        </el-card>
    </main>
</template>

<script>
import {ElBreadcrumb, ElBreadcrumbItem} from 'element-plus';

export default {components: {ElBreadcrumb, ElBreadcrumbItem}};
</script>

<style scoped>
.studio-content {
    min-width: 0;
    padding: 20px 24px 24px;
}
.studio-content .el-breadcrumb {
    margin-bottom: 18px;
}
.studio-page-heading {
    margin-bottom: 18px;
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
