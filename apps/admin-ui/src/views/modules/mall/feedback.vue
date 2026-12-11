<template>
    <div class="mod-feedback">
        <div v-if="$route.query.feedbackId || $route.query.todo" class="studio-filter-chip">
            <el-tag>{{ $route.query.feedbackId ? '从待办打开反馈' : '待处理反馈' }}</el-tag>
            <el-button link @click="$router.replace({name: $route.name, query: {}})">查看全部</el-button>
        </div>
        <el-form :inline="true" :model="searchForm" @keyup.enter="getDataList(1)">
            <el-form-item>
                <el-input v-model="searchForm.nickname" placeholder="顾客昵称" clearable></el-input>
            </el-form-item>
            <el-form-item>
                <el-input v-model="searchForm.mobile" placeholder="手机号" clearable></el-input>
            </el-form-item>
            <el-form-item v-if="!$route.query.todo && !$route.query.feedbackId">
                <el-select
                    v-model="searchForm.status"
                    clearable
                    placeholder="状态"
                    @change="getDataList(1)"
                >
                    <el-option key="0" label="待处理" value="0" />
                    <el-option key="1" label="已处理" value="1" />
                </el-select>
            </el-form-item>
            <el-form-item>
                <el-select v-model="searchForm.customerType" placeholder="全部顾客" clearable
                    style="width: 140px" @change="getDataList(1)">
                    <el-option label="普通顾客" value="regular" />
                    <el-option label="有效等级会员" value="member" />
                </el-select>
            </el-form-item>
            <el-form-item>
                <el-dict code="FEED_TYPE" v-model="searchForm.feedType"></el-dict>
            </el-form-item>
            <el-form-item>
                <el-button @click="getDataList(1)">查询</el-button>
                <el-button
                    v-if="isAuth('mall:feedback:delete')"
                    type="danger"
                    @click="deleteHandle()"
                    :disabled="dataListSelections.length <= 0"
                    >批量删除
                </el-button>
            </el-form-item>
        </el-form>
        <el-table
            :data="dataList"
            border
            @selection-change="selectionChangeHandle"
            style="width: 100%"
        >
            <el-table-column type="selection" header-align="center" align="center" width="50">
            </el-table-column>
            <el-table-column
                width="200"
                prop="nickname"
                header-align="center"
                align="center"
                label="顾客昵称"
            >
            </el-table-column>
            <el-table-column label="顾客类型" min-width="116">
                <template #default="{row}">{{ row.memberTier || '普通顾客' }}</template>
            </el-table-column>
            <el-table-column prop="mobile" header-align="center" align="center" label="手机号">
            </el-table-column>
            <el-table-column prop="feedType" header-align="center" align="center" label="反馈类型">
                <template #default="scope">
                    <span>{{ transDict('FEED_TYPE', scope.row.feedType) }}</span>
                </template>
            </el-table-column>
            <el-table-column
                show-tooltip-when-overflow
                prop="content"
                header-align="center"
                align="center"
                label="详细内容"
            >
            </el-table-column>
            <el-table-column prop="status" header-align="center" align="center" label="状态">
                <template #default="scope">
                    <el-tag v-if="scope.row.status === 0" size="small" type="danger">待处理</el-tag>
                    <el-tag v-else-if="scope.row.status === 1" size="small" type="success"
                        >已处理</el-tag
                    >
                </template>
            </el-table-column>
            <el-table-column prop="addTime" header-align="center" align="center" label="反馈时间">
            </el-table-column>
            <el-table-column
                fixed="right"
                header-align="center"
                align="center"
                width="150"
                label="操作"
            >
                <template #default="scope">
                    <el-button
                        v-if="isAuth('mall:feedback:info')"
                        type="text"
                        size="small"
                        @click="showDetails(scope.row.msgId)"
                    >
                        查看
                    </el-button>
                    <el-button
                        v-if="isAuth('mall:feedback:delete')"
                        type="text"
                        size="small"
                        @click="deleteHandle(scope.row.msgId)"
                    >
                        删除
                    </el-button>
                </template>
            </el-table-column>
        </el-table>
        <el-pagination
            v-if="totalPage > pageSize"
            @size-change="sizeChangeHandle"
            @current-change="currentChangeHandle"
            :current-page="pageIndex"
            :page-sizes="[10, 20, 50, 100]"
            :page-size="pageSize"
            :total="totalPage"
            layout="total, sizes, prev, pager, next, jumper"
        >
        </el-pagination>
        <!-- 弹窗, 新增 / 修改 -->
        <add-or-update
            v-if="addOrUpdateVisible"
            ref="addOrUpdate"
            @refreshDataList="getDataList"
        ></add-or-update>
    </div>
</template>

<script>
import AddOrUpdate from './feedback-add-or-update';
import {notifyDashboardChange} from '@/utils/dashboard-summary';

export default {
    /** 初始化当前组件的响应式界面和表单状态. */
    data() {
        return {
            searchForm: {
                nickname: '',
                mobile: '',
                status: '',
                feedType: '',
                customerType: '',
            },
            dataList: [],
            pageIndex: 1,
            pageSize: 10,
            totalPage: 0,
            dataListSelections: [],
            addOrUpdateVisible: false,
        };
    },
    components: {
        AddOrUpdate,
    },
    /** 页面激活时刷新当前业务数据. */
    activated() {
        this.getDataList();
    },
    watch: {
        /** 业务队列与单据定位切换后从第一页重新读取. */
        '$route.query'(query, old) {
            if (this.$route.name === 'mall-feedback' && (query.todo !== old.todo || query.feedbackId !== old.feedbackId)) {
                this.getDataList(1);
            }
        },
    },
    methods: {
        // 获取数据列表
        getDataList(page) {
            if (page) {
                this.pageIndex = page;
            }
            this.$http({
                url: '/mall/feedback/list',
                method: 'get',
                params: {
                    page: this.pageIndex,
                    limit: this.pageSize,
                    nickname: this.searchForm.nickname,
                    mobile: this.searchForm.mobile,
                    status: this.$route.query.feedbackId ? undefined : this.searchForm.status,
                    todo: this.$route.query.todo,
                    id: this.$route.query.feedbackId,
                    feedType: this.searchForm.feedType,
                    customerType: this.searchForm.customerType,
                },
            }).then(({data}) => {
                if (data && data.code === 0) {
                    this.dataList = data.data.records;
                    this.totalPage = data.data.total;
                } else {
                    this.dataList = [];
                    this.totalPage = 0;
                }
            });
        },
        // 每页数
        sizeChangeHandle(val) {
            this.pageSize = val;
            this.pageIndex = 1;
            this.getDataList();
        },
        // 当前页
        currentChangeHandle(val) {
            this.pageIndex = val;
            this.getDataList();
        },
        // 多选
        selectionChangeHandle(val) {
            this.dataListSelections = val;
        },
        // 查看详情
        showDetails(id) {
            this.addOrUpdateVisible = true;
            this.$nextTick(() => {
                this.$refs.addOrUpdate.init(id);
            });
        },
        // 删除
        deleteHandle(id) {
            const ids = id
                ? [id]
                : this.dataListSelections.map((item) => {
                      return item.msgId;
                  });
            this.$confirm('确定对所选项进行[删除]操作?', '提示', {
                confirmButtonText: '确定',
                cancelButtonText: '取消',
                type: 'warning',
            })
                .then(() => {
                    this.$http({
                        url: '/mall/feedback/delete',
                        method: 'post',
                        data: ids,
                    }).then(({data}) => {
                        if (data && data.code === 0) {
                            notifyDashboardChange();
                            this.$message({
                                message: '操作成功',
                                type: 'success',
                                duration: 1500,
                            });
                            this.getDataList();
                        }
                    });
                })
                .catch(() => {});
        },
    },
};
</script>
