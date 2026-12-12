<template>
    <div class="mod-comment">
        <el-alert v-if="listError" :title="listError" type="error" :closable="false" />
        <el-table
            v-loading="loading"
            :empty-text="listError ? '—' : '暂无商品评价'"
            :data="dataList"
            border
            @selection-change="selectionChangeHandle"
            style="width: 100%"
        >
            <el-table-column
                type="selection"
                header-align="center"
                align="center"
                width="50"
            ></el-table-column>
            <el-table-column
                prop="id"
                header-align="center"
                align="center"
                label="ID"
                width="80"
            ></el-table-column>
            <el-table-column header-align="center" align="left" label="商品" min-width="220">
                <template #default="scope">
                    <el-link
                        type="primary"
                        :underline="false"
                        @click="showGoodsDetails(scope.row.valueId)"
                    >
                        {{ scope.row.goodsName || '商品ID: ' + scope.row.valueId }}
                    </el-link>
                </template>
            </el-table-column>
            <el-table-column
                prop="content"
                header-align="center"
                align="left"
                label="评论内容"
                show-overflow-tooltip
            ></el-table-column>
            <el-table-column
                prop="status"
                header-align="center"
                align="center"
                label="状态"
                width="90"
            >
                <template #default="scope">
                    <el-tag v-if="scope.row.status === 0" size="small">待审核</el-tag>
                    <el-tag v-if="scope.row.status === 1" size="small" type="success">通过</el-tag>
                </template>
            </el-table-column>
            <el-table-column
                prop="userNickname"
                header-align="center"
                align="center"
                label="评论用户"
                width="110"
            ></el-table-column>
            <el-table-column
                prop="addTime"
                header-align="center"
                align="center"
                label="评论时间"
                width="150"
            >
                <template #default="{row}">{{ formatTime(row.addTime) }}</template>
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
                        v-if="isAuth('mall:comment:info')"
                        type="text"
                        size="small"
                        @click="showDetails(scope.row.id)"
                    >
                        查看
                    </el-button>
                    <el-button
                        v-if="isAuth('mall:comment:update') && isAuth('mall:comment:info')"
                        type="text"
                        size="small"
                        @click="addOrUpdateHandle(scope.row.id)"
                        >编辑
                    </el-button>
                    <el-button
                        v-if="isAuth('mall:comment:delete')"
                        link
                        type="danger"
                        size="small"
                        @click="deleteHandle(scope.row.id)"
                    >
                        删除
                    </el-button>
                </template>
            </el-table-column>
        </el-table>

        <el-pagination
            @size-change="sizeChangeHandle"
            @current-change="currentChangeHandle"
            :current-page="pageIndex"
            :page-sizes="[10, 20, 50, 100]"
            :page-size="pageSize"
            :total="totalPage"
            layout="total, sizes, prev, pager, next, jumper"
        >
        </el-pagination>

        <add-or-update
            v-if="addOrUpdateVisible"
            ref="addOrUpdate"
            @refreshDataList="getDataList"
        ></add-or-update>
        <goods-detail v-if="goodsDetailVisible" ref="goodsDetail"></goods-detail>
    </div>
</template>

<script>
import AddOrUpdate from './comment-add-or-update';
import GoodsDetail from './goods-add-or-update';

export default {
    /** 初始化当前组件的响应式界面和表单状态. */
    data() {
        return {
            searchForm: {
                valueId: '',
                userId: '',
            },
            dataList: [],
            loading: false,
            listError: '',
            pageIndex: 1,
            pageSize: 10,
            totalPage: 0,
            dataListSelections: [],
            addOrUpdateVisible: false,
            goodsDetailVisible: false,
        };
    },
    components: {AddOrUpdate, GoodsDetail},
    /** 页面激活时刷新当前业务数据. */
    activated() {
        this.getDataList();
    },
    methods: {
        /** 只读展示历史时间戳与服务端已格式化的时间. */
        formatTime(value) {
            if (!value) return '—';
            if (!/^\d{10}(\d{3})?$/.test(String(value))) return value;
            return new Date(Number(value) * (String(value).length === 10 ? 1000 : 1)).toLocaleString('zh-CN', {hour12: false});
        },
        /** 按当前筛选和分页条件读取业务列表. */
        getDataList(page) {
            if (page) {
                this.pageIndex = page;
            }
            this.loading = true;
            this.listError = '';
            this.$http({
                url: '/mall/comment/list',
                method: 'get',
                showError: false,
                params: {
                    page: this.pageIndex,
                    limit: this.pageSize,
                    valueId: this.searchForm.valueId,
                    userId: this.searchForm.userId,
                },
            }).then(({data}) => {
                if (data && data.code === 0) {
                    this.dataList = data.data.records;
                    this.totalPage = data.data.total;
                } else {
                    this.listError = data?.code === 403 ? '没有权限查看商品评价' : '商品评价加载失败, 请重试';
                }
            }).catch(() => {
                this.listError = '商品评价加载失败, 请重试';
            }).finally(() => {
                this.loading = false;
            });
        },
        /** 调整每页数量并重新读取列表. */
        sizeChangeHandle(val) {
            this.pageSize = val;
            this.pageIndex = 1;
            this.getDataList();
        },
        /** 切换当前页码并读取对应列表. */
        currentChangeHandle(val) {
            this.pageIndex = val;
            this.getDataList();
        },
        /** 保存表格当前勾选项以供后续批量操作. */
        selectionChangeHandle(val) {
            this.dataListSelections = val;
        },
        /** 以只读方式打开指定记录的详情. */
        showDetails(id) {
            this.addOrUpdateVisible = true;
            this.$nextTick(() => {
                this.$refs.addOrUpdate.init(id, true);
            });
        },
        /** 打开新增或编辑弹窗并传入目标记录. */
        addOrUpdateHandle(id) {
            this.addOrUpdateVisible = true;
            this.$nextTick(() => {
                this.$refs.addOrUpdate.init(id);
            });
        },
        /** 核对商品标识后打开关联商品的只读详情. */
        showGoodsDetails(goodsId) {
            if (!goodsId) {
                this.$message.warning('未关联商品');
                return;
            }
            this.goodsDetailVisible = true;
            this.$nextTick(() => {
                this.$refs.goodsDetail.init(goodsId, true);
            });
        },
        /** 确认后删除指定或勾选的业务记录. */
        deleteHandle(id) {
            const ids = id ? [id] : this.dataListSelections.map((item) => item.id);
            this.$confirm('确定对所选项进行[删除]操作?', '提示', {
                confirmButtonText: '确定',
                cancelButtonText: '取消',
                type: 'warning',
            })
                .then(() => {
                    this.$http({
                        url: '/mall/comment/delete',
                        method: 'post',
                        data: ids,
                    }).then(({data}) => {
                        if (data && data.code === 0) {
                            this.$message({message: '操作成功', type: 'success', duration: 1500});
                            this.getDataList();
                        }
                    });
                })
                .catch(() => {});
        },
    },
};
</script>
