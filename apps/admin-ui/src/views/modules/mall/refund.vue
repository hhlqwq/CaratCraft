<template>
    <div v-if="$route.query.orderId" class="studio-filter-chip">
        <el-tag>从待办打开退款记录</el-tag>
        <el-button link @click="$router.replace({name: 'mall-refund', query: {}})">查看全部</el-button>
    </div>
    <refund-panel ref="panel" />
</template>

<script>
import RefundPanel from './refund-panel';

export default {
    components: {RefundPanel},
    /** 从工作台或菜单进入时读取本岗位的退款队列. */
    activated() {
        this.$refs.panel.open();
    },
    watch: {
        /** 工作台按任务跳转时立即请求其对应权限范围. */
        '$route.query'(query, old) {
            if (this.$route.name === 'mall-refund' && (query.todo !== old.todo || query.orderId !== old.orderId)) {
                this.$refs.panel?.open();
            }
        },
    },
};
</script>
