<template>
    <el-dialog title="反馈详情" :close-on-click-modal="false" :lock-scroll="false" v-model="visible">
        <el-alert v-if="readError" type="error" :title="readError" :closable="false" />
        <el-descriptions v-if="dataForm.msgId" :column="3" border>
            <el-descriptions-item>
                <template #label> 手机 </template>
                {{ dataForm.mobile }}
            </el-descriptions-item>
            <el-descriptions-item>
                <template #label> 反馈时间 </template>
                {{ dataForm.addTime }}
            </el-descriptions-item>
            <el-descriptions-item>
                <template #label> 反馈类型 </template>
                <el-dict code="FEED_TYPE" disabled v-model="dataForm.feedType"></el-dict>
            </el-descriptions-item>
            <el-descriptions-item>
                <template #label> 详细内容 </template>
                {{ dataForm.content }}
            </el-descriptions-item>
        </el-descriptions>
        <el-form v-if="dataForm.msgId" label-position="top" style="margin-top: 16px" @submit.prevent>
            <el-form-item label="处理记录">
                <el-input v-if="isAuth('mall:feedback:update')" v-model="dataForm.staffReply" type="textarea"
                    :rows="3" maxlength="500" show-word-limit :disabled="saving"
                    placeholder="填写店铺内部处理结果" />
                <span v-else>{{ dataForm.staffReply || '暂无处理记录' }}</span>
            </el-form-item>
            <el-alert v-if="replyError" type="error" :title="replyError" :closable="false" />
        </el-form>
        <template #footer
            ><span class="dialog-footer">
                <el-button @click="visible = false">关闭</el-button>
                <el-button
                    v-if="isAuth('mall:feedback:update')"
                    :disabled="!dataForm.msgId || !String(dataForm.staffReply || '').trim()"
                    :loading="saving"
                    type="primary"
                    @click="saveReply"
                    >保存并标为已处理</el-button
                >
            </span></template
        >
    </el-dialog>
</template>

<script>
import {notifyDashboardChange} from '@/utils/dashboard-summary';
export default {
    /** 初始化当前组件的响应式界面和表单状态. */
    data() {
        return {
            visible: false,
            saving: false,
            replyError: '',
            readError: '',
            dataForm: {},
        };
    },
    methods: {
        /** 由独立反馈处理权限保存回复, 只提交反馈编号和处理说明. */
        async saveReply() {
            const staffReply = String(this.dataForm.staffReply || '').trim();
            if (this.saving || !this.dataForm.msgId || !staffReply) {
                return;
            }
            this.replyError = '';
            this.saving = true;
            try {
                const {data} = await this.$http({
                    url: '/mall/feedback/update',
                    method: 'post',
                    data: {msgId: this.dataForm.msgId, staffReply},
                });
                if (data.code === 0) {
                    this.visible = false;
                    notifyDashboardChange();
                    this.$emit('refreshDataList');
                } else this.replyError = data.msg || '暂时无法保存处理记录';
            } catch (failure) {
                this.replyError = failure.response?.data?.msg || '暂时无法保存处理记录';
            } finally {
                this.saving = false;
            }
        },
        /** 按传入上下文初始化当前界面的数据和选择状态. */
        async init(id) {
            this.dataForm = {id};
            this.replyError = '';
            this.readError = '';
            this.visible = true;
            const form = this.dataForm;
            try {
                const {data} = await this.$http({url: `/mall/feedback/info/${id}`, method: 'get'});
                if (this.dataForm !== form) return;
                if (data?.code === 0 && data.data?.msgId) this.dataForm = data.data;
                else this.readError = data?.msg || '暂时无法读取反馈详情';
            } catch (failure) {
                if (this.dataForm === form) this.readError = failure.response?.data?.msg || '暂时无法读取反馈详情';
            }
        },
    },
};
</script>
