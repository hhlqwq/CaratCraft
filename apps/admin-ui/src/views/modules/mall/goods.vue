<template>
    <div class="mod-goods">
        <div class="catalog-actions">
            <p>
                共 {{ totalPage }} 件商品<span v-if="selected.length">
                    · 已选 {{ selected.length }} 件</span
                >
            </p>
            <el-button v-if="isAuth('mall:goods:save')" type="primary" @click="addOrUpdateHandle()">
                新建商品
            </el-button>
        </div>
        <el-form :inline="true" :model="searchForm" @keyup.enter="getDataList(1)">
            <el-form-item>
                <el-input v-model="searchForm.name" placeholder="商品名称" clearable></el-input>
            </el-form-item>
            <el-form-item v-for="filter in filters" :key="filter.key">
                <el-select
                    v-model="searchForm[filter.key]"
                    :placeholder="filter.label"
                    clearable
                    style="width: 130px"
                    @change="getDataList(1)"
                >
                    <el-option
                        v-for="[value, label] in filter.options"
                        :key="value"
                        :value="value"
                        :label="label"
                    />
                </el-select>
            </el-form-item>
            <el-form-item class="catalog-commands">
                <el-button @click="getDataList(1)">查询</el-button>
                <el-dropdown v-if="selected.length && isAuth('mall:goods:update')" trigger="click">
                    <el-button :disabled="salePending !== null">批量操作</el-button>
                    <template #dropdown>
                        <el-dropdown-menu>
                            <el-dropdown-item @click="changeSelected(true)"
                                >批量上架</el-dropdown-item
                            >
                            <el-dropdown-item @click="changeSelected(false)"
                                >批量下架</el-dropdown-item
                            >
                        </el-dropdown-menu>
                    </template>
                </el-dropdown>
            </el-form-item>
        </el-form>
        <el-alert v-if="listError" :title="listError" type="error" :closable="false" />

        <el-table
            :data="dataList"
            v-loading="loading"
            row-key="id"
            empty-text="当前条件下没有商品"
            @selection-change="selected = $event"
        >
            <el-table-column v-if="isAuth('mall:goods:update')" type="selection" width="45" />
            <el-table-column label="商品" min-width="235">
                <template #default="{row}">
                    <div class="catalog-product">
                        <el-image v-if="row.primaryPicUrl || row.listPicUrl" class="product-thumb"
                            :src="row.primaryPicUrl || row.listPicUrl" fit="contain"
                            :preview-src-list="[row.primaryPicUrl || row.listPicUrl]" preview-teleported>
                            <template #error><span class="image-pending">图片不可用</span></template>
                        </el-image>
                        <span v-else class="image-pending">待上传图片</span>
                        <div class="catalog-description">
                            <span class="catalog-name">{{ row.name }}</span>
                            <div class="catalog-code">{{ row.goodsSn || '编号待填写' }}</div>
                        </div>
                    </div>
                </template>
            </el-table-column>
            <el-table-column label="品类" min-width="105">
                <template #default="{row}">
                    <div>{{ categoryLabel(row.jewelryType) }}</div>
                    <div class="catalog-code">
                        {{
                            row.pearlSource === 'FRESHWATER'
                                ? '淡水'
                                : row.pearlSource === 'SEAWATER'
                                  ? '海水'
                                  : '来源待填写'
                        }}
                    </div>
                </template>
            </el-table-column>
            <el-table-column
                prop="retailPrice"
                header-align="center"
                align="center"
                label="价格"
                width="108"
            >
                <template #default="{row}">
                    <small>{{ row.customTemplate ? '参考加工费' : '零售价' }}</small>
                    <div>{{ row.retailPrice == null ? '未设置' : '¥' + row.retailPrice }}</div>
                </template>
            </el-table-column>
            <el-table-column label="库存与销量" width="112">
                <template #default="{row}">
                    <div v-if="row.customTemplate">按材料核算</div>
                    <div v-else>库存 {{ row.goodsNumber ?? '—' }}</div>
                    <small>销量 {{ row.sellVolume ?? '—' }}</small>
                </template>
            </el-table-column>
            <el-table-column
                prop="isOnSale"
                header-align="center"
                align="center"
                label="销售状态"
                width="90"
            >
                <template #default="scope">
                    <el-tag :type="scope.row.isOnSale !== 1 ? 'info' : isSoldOut(scope.row) ? 'warning' : 'success'" size="small">
                        {{ scope.row.isOnSale !== 1 ? '草稿／下架' : isSoldOut(scope.row) ? '已上架 · 缺货' : '已上架' }}
                    </el-tag>
                </template>
            </el-table-column>
            <el-table-column fixed="right" align="center" width="240" label="操作">
                <template #default="{row}">
                    <div class="product-actions">
                        <el-button
                            v-if="isAuth('mall:goods:info')"
                            link
                            type="primary"
                            @click="showDetails(row.id)"
                            >查看</el-button
                        >
                        <el-button
                            v-if="isAuth('mall:goods:update') && isAuth('mall:goods:info')"
                            link
                            type="primary"
                            @click="addOrUpdateHandle(row.id)"
                            >编辑</el-button
                        >
                        <el-button
                            v-if="isAuth('mall:goods:update')"
                            plain
                            size="small"
                            :disabled="salePending !== null"
                            @click="changeSale(row)"
                        >
                            {{ row.isOnSale === 1 ? '下架' : '上架' }}
                        </el-button>
                        <el-dropdown v-if="isAuth('mall:goods:delete')" trigger="click">
                            <el-button link aria-label="更多商品操作">更多</el-button>
                            <template #dropdown>
                                <el-dropdown-menu>
                                    <el-dropdown-item @click="deleteHandle(row.id)">
                                        移入回收站
                                    </el-dropdown-item>
                                </el-dropdown-menu>
                            </template>
                        </el-dropdown>
                    </div>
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
    </div>
</template>

<script>
export default {
    /** 初始化当前组件的响应式界面和表单状态. */
    data() {
        return {
            searchForm: {
                name: '',
                jewelryType: '',
                pearlSource: '',
                inventory: '',
                sale: '',
                order: '',
            },
            filters: [
                {
                    key: 'jewelryType',
                    label: '成品品类',
                    options: [
                        ['NECKLACE', '项链'],
                        ['EARRINGS', '耳饰'],
                        ['BRACELET', '手链'],
                        ['RING', '戒指'],
                        ['PENDANT', '吊坠'],
                    ],
                },
                {
                    key: 'pearlSource',
                    label: '珍珠来源',
                    options: [
                        ['FRESHWATER', '淡水'],
                        ['SEAWATER', '海水'],
                    ],
                },
                {
                    key: 'inventory',
                    label: '成品库存',
                    options: [
                        ['available', '有库存'],
                        ['out', '已缺货'],
                    ],
                },
                {
                    key: 'sale',
                    label: '销售状态',
                    options: [
                        ['listed', '已上架'],
                        ['draft', '草稿／下架'],
                    ],
                },
                {
                    key: 'order',
                    label: '排序',
                    options: [
                        ['price-up', '价格从低到高'],
                        ['price-down', '价格从高到低'],
                        ['stock', '库存从多到少'],
                        ['sales', '销量从多到少'],
                    ],
                },
            ],
            selected: [],
            loading: false,
            listError: '',
            dataList: [],
            pageIndex: 1,
            pageSize: 10,
            totalPage: 0,
            salePending: null,
        };
    },
    /** 页面激活时刷新当前业务数据. */
    activated() {
        const query = this.$route.query;
        for (const key of Object.keys(this.searchForm)) {
            this.searchForm[key] = query[key] || '';
        }
        this.pageSize = [10, 20, 50, 100].includes(Number(query.limit)) ? Number(query.limit) : 10;
        this.getDataList(Math.max(1, Number.parseInt(query.page, 10) || 1));
    },
    methods: {
        /** 定制模板按搭配材料核算, 不使用成品库存判断可用性. */
        isSoldOut(row) {
            return !row.customTemplate && Number(row.goodsNumber ?? 0) === 0;
        },
        /** 按当前筛选和分页条件读取业务列表. */
        async getDataList(page) {
            if (page) {
                this.pageIndex = page;
            }
            const sequence = (this._listSequence = (this._listSequence || 0) + 1);
            this.loading = true;
            this.listError = '';
            const filters = Object.fromEntries(
                Object.entries(this.searchForm).filter(([, value]) => value)
            );
            try {
                const {data} = await this.$http({
                    url: '/mall/goods/list',
                    method: 'get',
                    params: {
                        page: this.pageIndex,
                        limit: this.pageSize,
                        ...filters,
                    },
                });
                if (sequence !== this._listSequence) {
                    return;
                }
                if (data?.code !== 0) {
                    throw new Error(data?.msg || '商品读取失败');
                }
                this.dataList = data.data.records;
                this.totalPage = data.data.total;
                if (this.$route.name === 'mall-goods') {
                    this.$router.replace({
                        name: 'mall-goods',
                        query: {
                            ...filters,
                            page: this.pageIndex > 1 ? String(this.pageIndex) : undefined,
                            limit: this.pageSize === 10 ? undefined : String(this.pageSize),
                        },
                    });
                }
            } catch (error) {
                if (sequence === this._listSequence) {
                    this.listError = error.message;
                }
            } finally {
                if (sequence === this._listSequence) {
                    this.loading = false;
                }
            }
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
        /** 显示现有成品品类, 历史空值留待商家补齐. */
        categoryLabel(type) {
            return (
                {
                    NECKLACE: '项链',
                    EARRINGS: '耳饰',
                    BRACELET: '手链',
                    RING: '戒指',
                    PENDANT: '吊坠',
                }[type] || '待填写'
            );
        },
        /** 逐项权限和上架资料由服务端核查, 原子提交选中商品. */
        async changeSelected(onSale) {
            if (this.salePending !== null || !this.selected.length) {
                return;
            }
            const ids = this.selected.map((row) => row.id);
            this.salePending = 'batch';
            try {
                await this.$confirm(
                    onSale
                        ? '请核对选中商品的图片、规格、售价和库存。'
                        : '下架后将从商城隐藏选中商品。',
                    onSale ? '确认批量上架' : '确认批量下架',
                    {confirmButtonText: '确认', cancelButtonText: '取消', type: 'warning'}
                );
                const {data} = await this.$http({
                    url: '/mall/goods/sale/batch',
                    method: 'post',
                    showError: false,
                    data: {ids, onSale},
                });
                if (data?.code !== 0) {
                    throw new Error(data?.msg || '无法变更销售状态');
                }
                this.$message.success(onSale ? '选中商品已上架' : '选中商品已下架');
                await this.getDataList();
            } catch (error) {
                if (error !== 'cancel' && error !== 'close') {
                    this.$message.error(error.response?.data?.msg || error.message);
                }
            } finally {
                this.salePending = null;
            }
        },
        /** 上架或下架只请求修改商品销售状态. */
        async changeSale(row) {
            if (this.salePending !== null) {
                return;
            }
            this.salePending = row.id;
            try {
                const onSale = row.isOnSale !== 1;
                const {data} = await this.$http({
                    url: '/mall/goods/sale',
                    method: 'post',
                    data: {id: row.id, onSale},
                    showError: false,
                });
                if (data?.code !== 0) {
                    throw new Error(data?.msg || '操作失败，请重试');
                }
                this.$message.success(onSale ? '商品已上架' : '商品已下架');
                this.getDataList();
            } catch (error) {
                this.$message.error(error.response?.data?.msg || error.message);
            } finally {
                this.salePending = null;
            }
        },
        /** 路由进入商品详情, 保留名称筛选和分页. */
        showDetails(id) {
            return this.$router.push({
                name: 'mall-goods-detail',
                params: {id},
                query: this.$route.query,
            });
        },
        /** 在独立路径编辑或新增商品, 从列表带入可恢复查询. */
        addOrUpdateHandle(id) {
            return this.$router.push(
                id
                    ? {name: 'mall-goods-edit', params: {id}, query: this.$route.query}
                    : {name: 'mall-goods-new', query: this.$route.query}
            );
        },
        /** 二次确认后将指定商品移入回收站. */
        deleteHandle(id) {
            const ids = [id];
            this.$confirm(
                '商品将从商城下架并移入回收站，三十天内可恢复。是否继续？',
                '移入回收站',
                {
                    confirmButtonText: '确定',
                    cancelButtonText: '取消',
                    type: 'warning',
                }
            )
                .then(() => {
                    this.$http({
                        url: '/mall/goods/delete',
                        method: 'post',
                        data: ids,
                    }).then(({data}) => {
                        if (data && data.code === 0) {
                            this.$message({
                                message: data.msg || '商品已移入回收站',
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

<style scoped>
.catalog-actions {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
    margin-bottom: 20px;
}
.catalog-actions p,
.catalog-code {
    color: var(--studio-muted);
}
.catalog-code {
    font-size: 12px;
}
.catalog-name {
    font-weight: 600;
}
.catalog-product {
    display:flex;
    align-items:center;
    gap:12px;
}
.catalog-product .product-thumb,
.catalog-product .image-pending {
    flex:none;
}
.catalog-description {
    min-width:0;
    overflow-wrap:anywhere;
}
.catalog-commands :deep(.el-form-item__content) {
    gap: 10px;
}
.product-actions {
    display: flex;
    gap: 10px;
    align-items: center;
    justify-content: center;
    white-space: nowrap;
}
.product-actions :deep(.el-button) {
    margin-left: 0;
}
.product-thumb,
.image-pending {
    width: 72px;
    height: 56px;
    border-radius: 4px;
}
.image-pending {
    display: inline-grid;
    place-items: center;
    color: #52615a;
    background: #f0eee8;
    font-size: 12px;
}
</style>
