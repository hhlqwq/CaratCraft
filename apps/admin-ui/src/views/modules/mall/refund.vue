<template>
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
        '$route.query.todo'() {
            if (this.$route.name === 'mall-refund') {
                this.$refs.panel?.open();
            }
        },
    },
};
</script>
