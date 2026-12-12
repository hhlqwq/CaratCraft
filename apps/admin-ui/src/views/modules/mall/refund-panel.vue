<template>
    <section class="refund-queue" aria-label="退款申请" :aria-busy="loading">
        <header class="refund-header">
            <div>
                <h2>退款申请</h2>
                <p>先核实退货安排，再记录审核或执行退款。最终状态以渠道查单为准。</p>
            </div>
            <el-button
                v-if="isAuth('mall:refund:reconcile')"
                :loading="writing"
                :disabled="loading || needsReload || Boolean(listError)"
                @click="reconcile"
                >对账并更新状态</el-button
            >
        </header>
        <inline-reminder-toolbar :queue="reminders" :loading="loading" @reload="load(1)" />
        <el-form v-if="!reminders.active" class="refund-filters" inline @submit.prevent="load(1)">
            <el-form-item label="订单编号">
                <el-input v-model.trim="orderNumber" maxlength="64" clearable />
            </el-form-item>
            <el-form-item label="处理状态">
                <el-select
                    v-model="filterStatus"
                    clearable
                    placeholder="全部状态"
                    style="width: 140px"
                >
                    <el-option
                        v-for="status in statuses"
                        :key="status"
                        :value="status"
                        :label="statusName(status)"
                    />
                </el-select>
            </el-form-item>
            <el-button native-type="submit" :disabled="writing" type="primary">查询退款</el-button>
        </el-form>
        <el-alert
            v-if="listError || writeError"
            :title="listError || writeError"
            type="error"
            :closable="false"
        >
            <el-button @click="load(requestedPage)">重新读取售后列表</el-button>
        </el-alert>
        <el-table v-loading="loading" :data="rows" empty-text="当前条件下没有退款申请">
            <inline-reminder-column :queue="reminders" :loading="loading" @reload="load(1)" />
            <el-table-column prop="order_sn" label="订单号" min-width="180" />
            <el-table-column label="申请金额" min-width="110"
                ><template #default="scope"
                    >¥{{ (scope.row.amount_fen / 100).toFixed(2) }}</template
                ></el-table-column
            >
            <el-table-column prop="reason" label="申请理由" min-width="180" />
            <el-table-column label="处理状态" min-width="130"
                ><template #default="{row}">
                    <el-tag :type="statusColor(row.status)" effect="light">{{
                        statusName(row.status)
                    }}</el-tag>
                </template></el-table-column
            >
            <el-table-column label="审核结论" min-width="110">
                <template #default="{row}">
                    {{
                        row.review_result === 'APPROVE'
                            ? '通过'
                            : row.review_result === 'REJECT'
                              ? '拒绝'
                              : '待审核'
                    }}
                </template>
            </el-table-column>
            <el-table-column prop="review_note" label="审核记录" min-width="150" />
            <el-table-column prop="decision_note" label="执行说明" min-width="180" />
            <el-table-column label="操作" min-width="160"
                ><template #default="scope">
                    <el-button
                        v-if="
                            scope.row.status === 'PENDING_REVIEW' &&
                            scope.row.can_review &&
                            isAuth('mall:refund:review')
                        "
                        link
                        :disabled="writing || loading || needsReload || Boolean(listError)"
                        @click="review(scope.row)"
                        >记录审核</el-button
                    >
                    <template
                        v-if="
                            scope.row.status === 'PENDING_REVIEW' &&
                            scope.row.review_result &&
                            scope.row.can_execute &&
                            isAuth('mall:refund:execute')
                        "
                    >
                        <el-button
                            v-if="scope.row.review_result === 'APPROVE'"
                            type="text"
                            :disabled="writing || loading || needsReload || Boolean(listError)"
                            @click="decide(scope.row, true)"
                            >执行退款</el-button
                        >
                        <el-button
                            v-if="scope.row.review_result === 'REJECT'"
                            type="text"
                            :disabled="writing || loading || needsReload || Boolean(listError)"
                            @click="decide(scope.row, false)"
                            >确认拒绝</el-button
                        >
                    </template>
                    <el-button
                        v-else-if="
                            scope.row.status === 'RETRY' &&
                            scope.row.can_retry &&
                            isAuth('mall:refund:retry')
                        "
                        type="text"
                        :disabled="writing || loading || needsReload || Boolean(listError)"
                        @click="retry(scope.row)"
                        >重试退款</el-button
                    >
                    <span v-else>{{
                        scope.row.status === 'MANUAL_REVIEW'
                            ? '请在微信商户平台处理异常'
                            : '等待对账或已完成'
                    }}</span>
                </template></el-table-column
            >
        </el-table>
        <el-pagination
            :current-page="page"
            :page-size="20"
            :total="total"
            layout="total, prev, pager, next"
            @current-change="load"
        />
    </section>
</template>

<script>
import InlineReminderToolbar from '@/views/common/inline-reminder-toolbar.vue';
import InlineReminderColumn from '@/views/common/inline-reminder-column.vue';
import {useReminderQueue} from '@/utils/reminder-queue';
import {notifyDashboardChange} from '@/utils/dashboard-summary';
export default {
    /** 将个人待办放入当前业务表格. */
    setup() {return {reminders:useReminderQueue('refunds')}},
    components: {InlineReminderToolbar, InlineReminderColumn},
    /** 读取与写入各自持有状态, 页面每次激活使用独立生命周期. */
    data() {
        return {
            visible: false,
            orderNumber: '',
            filterStatus: '',
            statuses: [
                'PENDING_REVIEW',
                'APPROVED',
                'PROCESSING',
                'RETRY',
                'MANUAL_REVIEW',
                'SUCCEEDED',
                'REJECTED',
            ],
            rows: [],
            page: 1,
            requestedPage: 1,
            total: 0,
            panelEpoch: 0,
            loading: false,
            writing: false,
            listError: '',
            writeError: '',
            needsReload: false,
            decisionDraft: {orderId: null, note: ''},
        };
    },
    /** 离开订单页面时关闭售后弹窗. */
    deactivated() {
        this.close();
    },
    /** 销毁后不允许旧读取或确认继续更新页面. */
    beforeUnmount() {
        this.close();
    },
    methods: {
        /** 新打开只显示本次读取结果, 写入锁保留到原请求结束. */
        open() {
            this.panelEpoch++;
            this.visible = true;
            this.rows = [];
            this.listError = '';
            this.writeError = '';
            return this.load(1);
        },
        /** 显式废弃弹窗读取和确认上下文. */
        close() {
            this.visible = false;
            this.panelEpoch++;
            this.loading = false;
        },
        /** 最新分页成功后才替换已展示数据, 失败保留原页供重试. */
        async load(page = this.page) {
            const version = (this._readVersion = (this._readVersion || 0) + 1);
            const epoch = this.panelEpoch;
            this.requestedPage = page;
            this.loading = true;
            this.listError = '';
            try {
                const result = await this.reminders.read(page, 20, async (paging) => {
                    const {data} = await this.$http({
                        url: '/mall/refund/list', method:'get', showError:false,
                        params: paging.reminderIds ? {...paging} : {...{
                        page,
                        limit: 20,
                        todo: this.$route.query.todo,
                        orderId: this.$route.query.orderId,
                        orderNumber: this.$route.query.orderId ? undefined : this.orderNumber || undefined,
                        status: this.filterStatus || undefined,
                    }, ...paging,
                            todo:undefined},
                    });
                    if (data?.code !== 0 || !Array.isArray(data.data?.records)) {
                        throw new Error(data?.msg || '退款列表读取失败');
                    }
                    return data.data;
                }, 'order_id');
                if (!this.visible || epoch !== this.panelEpoch || version !== this._readVersion) {
                    return;
                }
                this.rows = result.records;
                this.total = result.total;
                this.page = page;
                this.needsReload = false;
                this.writeError = '';
            } catch (error) {
                if (this.visible && epoch === this.panelEpoch && version === this._readVersion) {
                    this.listError = error.message || '售后列表读取失败';
                }
            } finally {
                if (epoch === this.panelEpoch && version === this._readVersion) {
                    this.loading = false;
                }
            }
        },
        /** 写入结果不确定时先重查, 之前在途的读取不能解除保护. */
        requireReload(text) {
            this._readVersion = (this._readVersion || 0) + 1;
            this.loading = false;
            this.needsReload = true;
            this.writeError = text + ', 请重新读取并核对状态';
        },
        /** 确认前防重, 确认后复核申请仍待审核, 不将审核通过当作退款成功. */
        async decide(row, approved, reviewOnly = false) {
            if (
                this.writing ||
                this.loading ||
                this.listError ||
                this.needsReload ||
                !this.visible ||
                row.status !== 'PENDING_REVIEW'
            ) {
                return;
            }
            const epoch = this.panelEpoch;
            const orderId = row.order_id;
            this.writing = true;
            let submitted = false;
            try {
                const {value} = await this.$prompt(
                    approved ? '请确认退货/免退货安排并填写审核说明' : '请填写拒绝理由',
                    reviewOnly ? '记录非资金审核' : '确认退款执行',
                    {
                        inputValue:
                            this.decisionDraft.orderId === orderId ? this.decisionDraft.note : '',
                        inputValidator: (value) =>
                            Boolean(value && value.trim() && value.length <= 200) ||
                            '请填写1到200字说明',
                    }
                );
                if (!this.visible || epoch !== this.panelEpoch) {
                    return;
                }
                this.decisionDraft = {orderId, note: value};
                if (!value?.trim() || value.length > 200) {
                    throw new Error('请填写1到200字说明');
                }
                const current = this.rows.find((item) => item.order_id === orderId);
                if (
                    this.loading ||
                    this.listError ||
                    this.needsReload ||
                    !current ||
                    current.status !== 'PENDING_REVIEW'
                ) {
                    throw new Error('申请状态已变化, 请重新读取后审核');
                }
                submitted = true;
                const {data} = await this.$http({
                    url: reviewOnly ? '/mall/refund/review' : '/mall/refund/decide',
                    method: 'post',
                    showError: false,
                    data: {orderId, approved, note: value.trim()},
                });
                if (!this.visible || epoch !== this.panelEpoch) {
                    return;
                }
                if (!data || data.code !== 0) {
                    throw new Error(data?.msg || '审核失败');
                }
                notifyDashboardChange();
                this.decisionDraft = {orderId: null, note: ''};
                this.$message.success(
                    reviewOnly ? '审核记录已保存' : '处理结果已保存，退款进度以渠道为准'
                );
                await this.load();
            } catch (error) {
                if (
                    this.visible &&
                    epoch === this.panelEpoch &&
                    error !== 'cancel' &&
                    error !== 'close'
                ) {
                    const text = error.message || '审核结果未确认';
                    if (submitted) {
                        this.requireReload(text);
                    }
                    this.$message.error(text);
                }
            } finally {
                this.writing = false;
            }
        },
        /** 单独收集审核建议, 选择结论后复用必填备注和写入锁. */
        async review(row) {
            let approved;
            const epoch = this.panelEpoch;
            try {
                await this.$confirm('该操作只记录审核意见，请选择结论。', '退款审核', {
                    confirmButtonText: '建议通过',
                    cancelButtonText: '建议拒绝',
                    distinguishCancelAndClose: true,
                });
                approved = true;
            } catch (error) {
                if (error !== 'cancel') {
                    return;
                }
                approved = false;
            }
            if (this.visible && epoch === this.panelEpoch) {
                await this.decide(row, approved, true);
            }
        },
        /** 触发仅查单的批量写回. */
        reconcile() {
            return this.runCompensation();
        },
        /** 只允许从待重试记录发起单笔退款重试. */
        retry(row) {
            if (row.status === 'RETRY') {
                return this.runCompensation(row.order_id);
            }
        },
        /** 重试及对账共用写入锁, 失败后先重读服务端状态. */
        async runCompensation(orderId = null) {
            if (
                this.writing ||
                this.loading ||
                this.listError ||
                this.needsReload ||
                !this.visible
            ) {
                return;
            }
            const epoch = this.panelEpoch;
            const retrying = orderId !== null;
            this.writing = true;
            let submitted = false;
            try {
                if (retrying) {
                    await this.$confirm(
                        '渠道查无记录时将按原退款号提交, 确认重试这笔退款?',
                        '退款重试'
                    );
                    if (!this.visible || epoch !== this.panelEpoch) {
                        return;
                    }
                    const current = this.rows.find((row) => row.order_id === orderId);
                    if (
                        this.loading ||
                        this.listError ||
                        this.needsReload ||
                        current?.status !== 'RETRY'
                    ) {
                        throw new Error('售后状态已变化, 请重新读取后重试');
                    }
                }
                submitted = true;
                const {data} = await this.$http({
                    url: retrying ? '/mall/refund/retry' : '/mall/refund/reconcile',
                    method: 'post',
                    params: retrying ? {orderId} : undefined,
                    showError: false,
                });
                if (!this.visible || epoch !== this.panelEpoch) {
                    return;
                }
                if (
                    !data ||
                    data.code !== 0 ||
                    (!retrying &&
                        (!Number.isInteger(data.data?.processed) || data.data.processed < 0))
                ) {
                    throw new Error(data?.msg || (retrying ? '重试结果未确认' : '对账结果未确认'));
                }
                notifyDashboardChange();
                this.$message.success(
                    retrying
                        ? '本次退款重试已处理, 请核对最新状态'
                        : '本次处理 ' + data.data.processed + ' 项, 退款结果请核对实际状态'
                );
                await this.load();
            } catch (error) {
                if (
                    this.visible &&
                    epoch === this.panelEpoch &&
                    error !== 'cancel' &&
                    error !== 'close'
                ) {
                    const text = error.message || (retrying ? '重试结果未确认' : '对账结果未确认');
                    if (submitted) {
                        this.requireReload(text);
                    }
                    this.$message.error(text);
                }
            } finally {
                this.writing = false;
            }
        },
        /** 使用商家可读状态名称. */
        statusName(status) {
            return (
                {
                    PENDING_REVIEW: '待审核',
                    APPROVED: '待提交退款',
                    PROCESSING: '退款处理中',
                    RETRY: '等待补偿重试',
                    SUCCEEDED: '退款已完成',
                    REJECTED: '审核未通过',
                    MANUAL_REVIEW: '需人工处理',
                }[status] || '待核对'
            );
        },
        /** 资金结果以业务状态明示, 处理中的申请使用中性色. */
        statusColor(status) {
            return (
                {
                    SUCCEEDED: 'success',
                    RETRY: 'warning',
                    MANUAL_REVIEW: 'danger',
                    REJECTED: 'info',
                    PENDING_REVIEW: 'warning',
                }[status] || 'info'
            );
        },
    },
};
</script>

<style scoped>
.refund-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    flex-wrap: wrap;
    gap: 14px;
    margin-bottom: 20px;
}
.refund-header h2 {
    margin: 0 0 5px;
    font-size: 18px;
}
.refund-header p {
    margin: 0;
    color: var(--studio-muted);
}
.refund-filters {
    margin-bottom: 12px;
}
.refund-queue .el-pagination {
    margin-top: 18px;
}
</style>
