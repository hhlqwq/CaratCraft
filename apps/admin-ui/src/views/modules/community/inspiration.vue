<template>
    <section>
        <div class="toolbar">
            <el-radio-group v-model="filter" @change="changeFilter">
                <el-radio-button value="">全部公开作品</el-radio-button>
                <el-radio-button value="OFFICIAL">官方作品</el-radio-button>
                <el-radio-button value="RECOMMENDED">已推荐</el-radio-button>
            </el-radio-group>
            <el-button
                v-if="isAuth('community:inspiration:publish')"
                type="primary"
                @click="edit()"
            >
                发布官方作品
            </el-button>
        </div>
        <p class="detail-note">
            浏览与同款点击按登录顾客去重。成交按已产生支付记录的关联订单统计。
        </p>
        <el-alert v-if="listError" :title="listError" type="error" :closable="false" />
        <el-table :data="rows" v-loading="loading" empty-text="本工作室暂无已公开的真实作品">
            <el-table-column label="公开作品" min-width="200">
                <template #default="{row}">
                    <strong>{{ row.title }}</strong>
                    <div class="detail-note">
                        {{ row.official ? '官方作品' : '顾客作品'
                        }}{{ row.rank ? ' · 已推荐' : '' }}
                    </div>
                </template>
            </el-table-column>
            <el-table-column prop="goodsName" label="关联同款" min-width="140">
                <template #default="{row}">{{ row.goodsName || '未人工关联' }}</template>
            </el-table-column>
            <el-table-column prop="views" label="浏览人数" width="100" align="right" />
            <el-table-column prop="clicks" label="同款点击人数" width="128" align="right" />
            <el-table-column prop="requests" label="定制申请" width="103" align="right" />
            <el-table-column prop="paidOrders" label="支付订单" width="102" align="right" />
            <el-table-column label="成交金额" width="115" align="right">
                <template #default="{row}">¥{{ Number(row.paidAmount).toFixed(2) }}</template>
            </el-table-column>
            <el-table-column v-if="isAuth('community:inspiration:curate')" label="操作" width="115">
                <template #default="{row}">
                    <el-button link type="primary" @click="edit(row)">维护推荐</el-button>
                </template>
            </el-table-column>
        </el-table>
        <el-pagination
            v-model:current-page="page"
            :page-size="20"
            :total="total"
            layout="total, prev, pager, next"
            @current-change="load"
        />
        <el-dialog
            v-model="visible"
            :title="selected ? '维护作品推荐' : '发布官方作品'"
            align-center
            width="min(630px, 94vw)"
            class="studio-scroll-dialog"
            :close-on-click-modal="false"
            :show-close="!busy"
        >
            <el-alert v-if="error" :title="error" type="error" :closable="false" />
            <el-form label-position="top" :disabled="busy">
                <template v-if="!selected">
                    <el-form-item label="作品标题" required
                        ><el-input v-model.trim="form.title" maxlength="60"
                    /></el-form-item>
                    <el-form-item label="作品说明" required
                        ><el-input
                            v-model.trim="form.description"
                            type="textarea"
                            :rows="4"
                            maxlength="2000"
                    /></el-form-item>
                    <el-form-item label="工作室实拍图片" required>
                        <div class="image-strip">
                            <div v-for="(url, index) in form.images" :key="url" class="image-tile">
                                <img :src="url" alt="已上传实拍" /><el-button
                                    link
                                    type="danger"
                                    @click="form.images.splice(index, 1)"
                                    >移除</el-button
                                >
                            </div>
                            <label v-if="form.images.length < 6"
                                >添加照片<input
                                    type="file"
                                    accept="image/png,image/jpeg,image/gif"
                                    @change="upload"
                            /></label>
                        </div>
                    </el-form-item>
                </template>
                <el-form-item label="关联在售商品或定制款">
                    <el-select
                        v-model="form.goodsId"
                        filterable
                        remote
                        clearable
                        :remote-method="findGoods"
                        :loading="goodsLoading"
                        placeholder="按商品名称搜索，也可保留为空"
                    >
                        <el-option
                            v-for="item in goods"
                            :key="item.id"
                            :label="item.name"
                            :value="item.id"
                        />
                    </el-select>
                </el-form-item>
                <el-form-item label="推荐排序">
                    <el-input-number v-model="form.rank" :min="0" :max="1000" />
                    <span class="detail-note rank-note">0 为普通展示，分值越高越靠前。</span>
                </el-form-item>
            </el-form>
            <template #footer>
                <el-button :disabled="busy" @click="visible = false">取消</el-button>
                <el-button type="primary" :loading="busy" :disabled="!canSave" @click="save">
                    {{ selected ? '保存推荐' : '发布作品' }}
                </el-button>
            </template>
        </el-dialog>
    </section>
</template>

<script setup>
import {computed, onMounted, ref} from 'vue';
import {ElMessage} from 'element-plus';
import {isAuth} from '@/utils';
import http from '@/utils/httpRequest';

const rows = ref([]);
const filter = ref('');
const page = ref(1);
const total = ref(0);
const loading = ref(false);
const listError = ref('');
const visible = ref(false);
const busy = ref(false);
const error = ref('');
const selected = ref(0);
const form = ref({});
const goods = ref([]);
const goodsLoading = ref(false);
let queryEpoch = 0;
let listEpoch = 0;
const canSave = computed(
    () =>
        selected.value || (form.value.title && form.value.description && form.value.images?.length)
);

/** 沿用现有后台 HTTP 会话, 返回真实状态或服务端业务错误. */
async function request(url, method = 'get', config = {}) {
    const {data} = await http({url, method, loading: false, showError: false, ...config});
    if (data?.code !== 0) {
        throw new Error(data?.msg || '无法完成灵感操作');
    }
    return data.data;
}

/** 切换当前真实数据筛选. */
function changeFilter() {
    page.value = 1;
    load();
}

/** 读取已公开作品和实际转化数据. */
async function load() {
    const epoch = ++listEpoch;
    loading.value = true;
    listError.value = '';
    try {
        const data = await request('/community/inspiration', 'get', {
            params: {page: page.value, filter: filter.value || undefined},
        });
        if (epoch === listEpoch) {
            rows.value = data.records;
            total.value = data.total;
        }
    } catch (failure) {
        if (epoch === listEpoch) {
            listError.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        if (epoch === listEpoch) {
            loading.value = false;
        }
    }
}

/** 发布和推荐复用关联及排序字段. */
function edit(row) {
    ++queryEpoch;
    selected.value = row?.id || 0;
    error.value = '';
    form.value = {
        title: '',
        description: '',
        images: [],
        goodsId: row?.goodsId,
        rank: row?.rank || 0,
    };
    goods.value = row?.goodsId ? [{id: row.goodsId, name: row.goodsName}] : [];
    visible.value = true;
}

/** 模糊搜索可关联的本工作室款式. */
async function findGoods(query) {
    const epoch = ++queryEpoch;
    goodsLoading.value = true;
    try {
        const data = await request('/community/inspiration/goods', 'get', {
            params: {query, official: !selected.value},
        });
        if (epoch === queryEpoch) {
            goods.value = data;
        }
    } catch (failure) {
        if (epoch === queryEpoch) {
            error.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        if (epoch === queryEpoch) {
            goodsLoading.value = false;
        }
    }
}

/** 上传经过服务端解码的工作室真实照片. */
async function upload(event) {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file || busy.value) {
        return;
    }
    if (file.size > 5 * 1024 * 1024) {
        error.value = '照片不能超过 5 MB';
        return;
    }
    const data = new FormData();
    data.append('file', file);
    busy.value = true;
    error.value = '';
    try {
        const {url} = await request('/sys/oss/upload', 'post', {
            data,
            headers: {'Content-Type': 'multipart/form-data'},
        });
        form.value.images.push(url);
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        busy.value = false;
    }
}

/** 保存推荐或实际官方作品并刷新队列. */
async function save() {
    if (busy.value || !canSave.value) {
        return;
    }
    busy.value = true;
    error.value = '';
    try {
        const fields = form.value;
        const feature = {goodsId: fields.goodsId || null, rank: fields.rank || 0};
        const path = '/community/inspiration/' + (selected.value || 'official');
        await request(path, 'post', {data: selected.value ? feature : {...fields, feature}});
        visible.value = false;
        ElMessage.success('作品已更新');
        await load();
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        busy.value = false;
    }
}

onMounted(load);
</script>

<style scoped>
.toolbar,
.image-strip,
.image-tile {
    display: flex;
    gap: 10px;
    align-items: center;
}
.toolbar {
    justify-content: space-between;
    flex-wrap: wrap;
}
.detail-note {
    color: var(--el-text-color-secondary);
}
.rank-note {
    margin-left: 10px;
}
.image-strip {
    flex-wrap: wrap;
}
.image-tile {
    flex-direction: column;
}
.image-tile img {
    width: 78px;
    height: 78px;
    object-fit: cover;
    border-radius: 4px;
}
.image-strip label {
    display: grid;
    gap: 8px;
}
</style>
