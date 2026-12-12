<template>
    <div class="mod-category">
        <el-form :inline="true" :model="searchForm" @keyup.enter="getDataList()">
            <el-form-item>
                <el-input v-model="searchForm.pName" placeholder="上级分类" clearable></el-input>
            </el-form-item>
            <el-form-item>
                <el-input v-model="searchForm.name" placeholder="分类名称" clearable></el-input>
            </el-form-item>
            <el-form-item>
                <el-button @click="getDataList()">查询</el-button>
                <el-button
                    v-if="isAuth('mall:category:save')"
                    type="primary"
                    @click="addOrUpdateHandle()"
                    >新增</el-button
                >
            </el-form-item>
        </el-form>
        <el-table :data="dataList" border row-key="id" style="width: 100%">
            <el-table-column prop="name" header-align="center" min-width="180" label="分类名称">
                <template #default="{row}">
                    <span>{{ row.name }}</span>
                    <small v-if="row.frontName && row.frontName !== row.name"> · {{ row.frontName }}</small>
                </template>
            </el-table-column>
            <el-table-column
                prop="parentName"
                header-align="center"
                align="center"
                label="上级分类"
            >
                <template #default="{row}">{{ row.parentName || (row.parentId || row.level === 'L2' ? '二级' : '一级') }}</template>
            </el-table-column>
            <el-table-column
                width="118"
                show-tooltip-when-overflow
                prop="id"
                header-align="center"
                align="center"
                label="小程序内链接"
            >
                <template #default="scope">
                    <el-button
                        link type="primary"
                        size="small"
                        v-clipboard:copy="'/pages/category/category?id=' + scope.row.id"
                        v-clipboard:success="copySuccess"
                    >
                        复制链接
                    </el-button>
                </template>
            </el-table-column>
            <el-table-column prop="sortOrder" header-align="center" align="center" label="排序">
            </el-table-column>
            <el-table-column prop="isShow" header-align="center" align="center" label="是否显示">
                <template #default="scope">
                    <el-tag v-if="scope.row.isShow === 0" size="small" type="danger">否</el-tag>
                    <el-tag v-else-if="scope.row.isShow === 1" size="small" type="success"
                        >是</el-tag
                    >
                </template>
            </el-table-column>
            <el-table-column prop="imgUrl" header-align="center" align="center" label="顶部大图">
                <template #default="scope">
                    <img
                        style="height: 50%; width: 50%"
                        v-if="scope.row.imgUrl"
                        @click="openImg(scope.row.imgUrl)"
                        :src="scope.row.imgUrl"
                    />
                </template>
            </el-table-column>
            <el-table-column prop="iconUrl" header-align="center" align="center" label="分类图标">
                <template #default="scope">
                    <img
                        style="height: 50%; width: 50%"
                        v-if="scope.row.iconUrl"
                        @click="openImg(scope.row.iconUrl)"
                        :src="scope.row.iconUrl"
                    />
                </template>
            </el-table-column>
            <el-table-column
                fixed="right"
                header-align="center"
                align="center"
                width="214"
                label="操作"
            >
                <template #default="scope">
                    <div class="category-controls">
                    <el-button
                        v-if="isAuth('mall:category:info')"
                        link type="primary"
                        size="small"
                        @click="showDetails(scope.row.id)"
                    >
                        查看
                    </el-button>
                    <el-button
                        v-if="isAuth('mall:category:update') && isAuth('mall:category:info')"
                        link type="primary"
                        size="small"
                        @click="addOrUpdateHandle(scope.row.id)"
                        >编辑
                    </el-button>
                    <el-button
                        v-if="isAuth('mall:category:delete')"
                        link
                        type="danger"
                        size="small"
                        :loading="deleting === scope.row.id"
                        :disabled="!!deleting"
                        @click="deleteHandle(scope.row)"
                    >
                        删除
                    </el-button>
                    </div>
                </template>
            </el-table-column>
        </el-table>
        <!-- 弹窗, 新增 / 修改 -->
        <add-or-update
            v-if="addOrUpdateVisible"
            ref="addOrUpdate"
            @refreshDataList="getDataList"
        ></add-or-update>
    </div>
</template>

<script>
import AddOrUpdate from './category-add-or-update';

export default {
    /** 初始化当前组件的响应式界面和表单状态. */
    data() {
        return {
            searchForm: {
                name: '',
                pName: '',
            },
            dataList: [],
            deleting: null,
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
    methods: {
        /** 向用户提示当前内容已复制成功. */
        copySuccess() {
            this.$message({
                message: '复制成功',
                type: 'success',
            });
        },
        // 获取数据列表
        getDataList() {
            this.$http({
                url: '/mall/category/queryAll',
                method: 'get',
                params: {
                    name: this.searchForm.name,
                    pName: this.searchForm.pName,
                },
            }).then(({data}) => {
                if (data && data.code === 0) {
                    this.dataList = this.treeDataTranslate(data.data, 'id', 'parentId');
                } else {
                    this.dataList = [];
                }
            });
        },
        // 查看详情
        showDetails(id) {
            this.addOrUpdateVisible = true;
            this.$nextTick(() => {
                this.$refs.addOrUpdate.init(id, true);
            });
        },
        // 新增 / 修改
        addOrUpdateHandle(id) {
            this.addOrUpdateVisible = true;
            this.$nextTick(() => {
                this.$refs.addOrUpdate.init(id);
            });
        },
        /** 仅提交本行分类, 引用关系由后端在事务内复核. */
        async deleteHandle(row) {
            if (this.deleting) return;
            if (row.children?.length) {
                this.$message.warning('请先移走下级分类。只想停止使用，可在编辑中选择不显示。');
                return;
            }
            try {
                await this.$confirm('确定删除「' + row.name + '」？仍有关联商品的分类会保留。', '删除分类', {
                    confirmButtonText: '删除分类', cancelButtonText: '取消', type: 'warning',
                });
            } catch {
                return;
            }
            this.deleting = row.id;
            try {
                const {data} = await this.$http({
                    url: '/mall/category/delete', method: 'post', data: [row.id],
                    showError: false,
                });
                if (data?.code !== 0) {
                    this.$message.error(data?.msg || '删除未完成，请刷新后重试');
                    return;
                }
                this.$message.success('已删除「' + row.name + '」');
                this.getDataList();
            } catch {
                this.$message.error('无法确认删除结果，请重新查询分类');
            } finally {
                this.deleting = null;
            }
        },
    },
};
</script>

<style scoped>
.category-controls {display:flex; align-items:center; justify-content:center; gap:16px;}
.category-controls .el-button {margin:0; padding:4px; min-width:38px; font-size:14px;}
</style>
