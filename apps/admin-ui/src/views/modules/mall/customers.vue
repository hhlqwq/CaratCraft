<template>
    <section>
        <el-form inline @submit.prevent="search">
            <el-form-item>
                <el-input
                    v-model.trim="keyword"
                    clearable
                    maxlength="60"
                    placeholder="搜索客户昵称"
                    aria-label="客户昵称"
                />
            </el-form-item>
            <el-form-item
                ><el-button native-type="submit" type="primary">查询</el-button></el-form-item
            >
        </el-form>
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <el-table v-loading="loading" :data="rows" table-layout="fixed">
            <el-table-column prop="name" label="客户昵称" min-width="160" />
            <el-table-column prop="maskedPhone" label="手机号" width="144" />
            <el-table-column prop="tierName" label="会员等级" width="122" />
            <el-table-column label="客户标签" min-width="170">
                <template #default="{row}">
                    <el-tag v-for="tag in row.tags" :key="tag" class="customer-tag">{{
                        tag
                    }}</el-tag>
                    <span v-if="row.legacyTags" class="customer-tag-note">有历史标签</span>
                </template>
            </el-table-column>
            <el-table-column prop="registeredAt" label="注册时间" width="182">
                <template #default="{row}">{{ row.registeredAt || '未知' }}</template>
            </el-table-column>
            <el-table-column v-if="isAuth('mall:customer:info')" label="操作" width="85" fixed="right">
                <template #default="{row}"
                    ><el-button size="small" @click="open(row)">详情</el-button></template
                >
            </el-table-column>
        </el-table>
        <el-pagination
            layout="total, prev, pager, next"
            :total="total"
            :page-size="20"
            :current-page="page"
            @current-change="load"
        />
        <el-drawer v-model="visible" title="客户详情" size="min(700px, 92vw)" :before-close="close">
            <el-alert v-if="detailError" :title="detailError" type="error" :closable="false" />
            <section v-if="detail" v-loading="saving">
                <h2>{{ detail.name }}</h2>
                <p>{{ detail.maskedPhone || '未绑定手机号' }}</p>
                <el-form label-width="90px" :disabled="!isAuth('mall:customer:update') || saving">
                    <el-form-item label="会员等级">
                        <el-select v-model="detail.tierId" placeholder="普通客户" clearable>
                            <el-option
                                v-for="tier in tiers"
                                :key="tier.id"
                                :label="tier.name"
                                :value="tier.id"
                            />
                        </el-select>
                    </el-form-item>
                    <el-form-item label="内部标签">
                        <details v-if="detail.legacyTags" class="customer-legacy-tags">
                            <summary>查看历史标签原文</summary>
                            <p>{{ detail.legacyTags }}</p>
                        </details>
                        <el-select
                            v-model="detail.tags"
                            multiple
                            filterable
                            allow-create
                            default-first-option
                            :multiple-limit="12"
                            placeholder="选择或输入标签后回车"
                        >
                            <el-option
                                v-for="tag in detail.tags"
                                :key="tag"
                                :label="tag"
                                :value="tag"
                            />
                        </el-select>
                    </el-form-item>
                    <el-form-item label="内部备注">
                        <el-input
                            v-model="detail.note"
                            type="textarea"
                            maxlength="500"
                            show-word-limit
                        />
                    </el-form-item>
                </el-form>
                <div v-if="couponReady" class="customer-coupon">
                    <h3>会员优惠券</h3>
                    <el-button v-if="!couponOpen" :loading="issuing" @click="loadCoupons"
                        >选择优惠券</el-button
                    >
                    <template v-else>
                        <el-select v-model="couponId" placeholder="选择可用活动" clearable>
                            <el-option
                                v-for="coupon in coupons"
                                :key="coupon.id"
                                :value="coupon.id"
                                :label="coupon.name"
                            />
                        </el-select>
                        <el-button
                            type="primary"
                            :disabled="!couponId"
                            :loading="issuing"
                            @click="issueCoupon"
                            >发放</el-button
                        >
                    </template>
                </div>
                <template v-if="detail.orders">
                    <h3>最近订单</h3>
                    <el-table :data="detail.orders">
                        <el-table-column prop="number" label="订单编号" min-width="140" />
                        <el-table-column prop="amount" label="订单金额" width="90" />
                        <el-table-column prop="placedAt" label="下单时间" min-width="150" />
                    </el-table>
                </template>
                <template v-if="detail.refunds">
                    <h3>最近退款</h3>
                    <el-table :data="detail.refunds">
                        <el-table-column prop="orderNumber" label="订单编号" min-width="140" />
                        <el-table-column prop="amount" label="退款金额" width="90" />
                        <el-table-column prop="updatedAt" label="更新时间" min-width="150" />
                    </el-table>
                </template>
                <template v-if="detail.requests">
                    <h3>最近定制申请</h3>
                    <el-table :data="detail.requests">
                        <el-table-column prop="id" label="申请编号" width="95" />
                        <el-table-column label="进度" min-width="120"
                            ><template #default="{row}">{{
                                businessStates[row.status] || '待核对'
                            }}</template></el-table-column
                        >
                        <el-table-column prop="updatedAt" label="最近更新" min-width="152" />
                    </el-table>
                </template>
                <template v-if="detail.care">
                    <h3>最近维修与改款</h3>
                    <el-table :data="detail.care">
                        <el-table-column prop="subject" label="首饰" min-width="130" />
                        <el-table-column label="进度" min-width="105"
                            ><template #default="{row}">{{
                                businessStates[row.status] || '待核对'
                            }}</template></el-table-column
                        >
                        <el-table-column prop="updatedAt" label="最近更新" min-width="152" />
                    </el-table>
                </template>
            </section>
            <p v-else-if="!detailError" role="status">正在读取客户资料…</p>
            <template v-if="detail && isAuth('mall:customer:update')" #footer>
                <el-button :disabled="saving" @click="visible = false">关闭</el-button>
                <el-button type="primary" :disabled="!editingReady" :loading="saving" @click="save"
                    >保存档案</el-button
                >
            </template>
        </el-drawer>
    </section>
</template>

<script setup>
import {computed, getCurrentInstance, onMounted, onUnmounted, ref, watch} from 'vue';
import {useRoute} from 'vue-router';
import {ElMessage, ElMessageBox} from 'element-plus';
import http from '@/utils/httpRequest';

const isAuth = getCurrentInstance().proxy.isAuth;
const route = useRoute();
const businessStates = {
    SUBMITTED: '待审核',
    CHANGES: '顾客修改中',
    DECLINED: '待重新报价',
    QUOTED: '待顾客确认',
    ACCEPTED: '顾客已确认',
    ORDERED: '已关联订单',
    NEW: '待审核',
    AWAIT_RETURN: '待寄回',
    IN_TRANSIT: '寄回途中',
    INSPECTED: '已收货检查',
    WAIT_PAYMENT: '待确认支付',
    READY: '待处理',
    WORKING: '处理中',
    QUALITY: '质检中',
    RETURN_READY: '待寄出',
    SENT: '寄回顾客途中',
    COMPLETED: '服务已完成',
};
const page = ref(1);
const total = ref(0);
const loading = ref(false);
const error = ref('');
const rows = ref([]);
const keyword = ref('');
let appliedKeyword = '';
let listVersion = 0;
let detailVersion = 0;
const visible = ref(false);
const detailError = ref('');
const detail = ref(null);
const tiers = ref([]);
const saving = ref(false);
const editingReady = ref(false);
const coupons = ref([]);
const couponOpen = ref(false);
const couponId = ref(null);
const issuing = ref(false);
const couponReady = computed(() => detail.value?.tierId && isAuth('mall:customer:coupon:issue'));

/** 新筛选回到首页, 分页保持上次已提交条件. */
function search() {
    appliedKeyword = keyword.value;
    return load(1);
}

/** 读取已授权客户页, 忽略过期请求. */
async function load(selectedPage = page.value) {
    const request = ++listVersion;
    loading.value = true;
    error.value = '';
    try {
        const {data} = await http({
            url: '/mall/customers',
            method: 'get',
            params: {page: selectedPage, search: appliedKeyword},
            showError: false,
            loading: false,
        });
        if (request === listVersion) {
            if (data?.code !== 0) {
                throw new Error(data?.msg || '客户列表读取失败');
            }
            rows.value = data.data.records;
            total.value = data.data.total;
            page.value = selectedPage;
        }
    } catch (failure) {
        if (request === listVersion) {
            error.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        if (request === listVersion) {
            loading.value = false;
        }
    }
}

/** 打开当前工作室客户的白名单详情及可分配等级. */
async function open(row) {
    const request = ++detailVersion;
    detail.value = null;
    couponOpen.value = false;
    couponId.value = null;
    detailError.value = '';
    editingReady.value = false;
    visible.value = true;
    try {
        const {data} = await http({
            url: '/mall/customers/' + row.id,
            method: 'get',
            params: {org: row.organization},
            showError: false,
            loading: false,
        });
        if (request !== detailVersion) {
            return;
        }
        if (data?.code !== 0) {
            throw new Error(data?.msg || '客户详情读取失败');
        }
        detail.value = {...data.data, tags: Array.isArray(data.data.tags) ? data.data.tags : []};
        if (isAuth('mall:customer:update')) {
            const lookup = await http({
                url: '/mall/customers/available-tiers',
                method: 'get',
                showError: false,
                loading: false,
            });
            if (request === detailVersion) {
                if (lookup.data?.code !== 0) {
                    throw new Error(lookup.data?.msg || '会员等级加载失败');
                }
                tiers.value = lookup.data.data.filter(
                    (tier) => tier.organization === row.organization
                );
                if (
                    detail.value.tierId &&
                    !tiers.value.some((tier) => tier.id === detail.value.tierId)
                ) {
                    tiers.value.push({
                        id: detail.value.tierId,
                        name: '已有停用等级（保留）',
                    });
                }
                editingReady.value = true;
            }
        }
    } catch (failure) {
        if (request === detailVersion) {
            detailError.value = failure.response?.data?.msg || failure.message;
        }
    }
}

/** 保存最小资料集, 服务端校验工作室和版本. */
async function save() {
    if (saving.value || !editingReady.value) {
        return;
    }
    saving.value = true;
    detailError.value = '';
    const {id, organization, version, tierId, tags, note} = detail.value;
    try {
        const {data} = await http({
            url: '/mall/customers/' + id,
            method: 'post',
            data: {organization, version, tierId: tierId || null, tags, note},
            showError: false,
        });
        if (data?.code !== 0) {
            throw new Error(data?.msg || '档案保存失败');
        }
        visible.value = false;
        await load();
    } catch (failure) {
        detailError.value = failure.response?.data?.msg || failure.message;
    } finally {
        saving.value = false;
    }
}

/** 模态保存结束后才允许关闭, 关闭使待返回的读请求失效. */
function close(done) {
    if (!saving.value && !issuing.value) {
        detailVersion++;
        done();
    }
}

/** 仅打开操作员有权发给当前会员的券列表. */
async function loadCoupons() {
    issuing.value = true;
    detailError.value = '';
    const {id, organization} = detail.value;
    try {
        const {data} = await http({
            url: '/mall/customers/' + id + '/coupon-choices',
            method: 'get',
            params: {org: organization},
            showError: false,
        });
        if (data?.code !== 0) {
            throw new Error(data?.msg || '无法读取可用优惠券');
        }
        coupons.value = data.data;
        couponOpen.value = true;
    } catch (failure) {
        detailError.value = failure.response?.data?.msg || failure.message;
    } finally {
        issuing.value = false;
    }
}

/** 只在用户确认后发放, 服务端防止重复提交. */
async function issueCoupon() {
    const coupon = coupons.value.find((item) => item.id === couponId.value);
    if (issuing.value || !coupon) {
        return;
    }
    const {id, organization, name} = detail.value;
    issuing.value = true;
    detailError.value = '';
    try {
        await ElMessageBox.confirm(`向 ${name} 发放「${coupon.name}」？`, '发放会员券', {
            confirmButtonText: '确认发放',
            cancelButtonText: '取消',
        });
        const {data} = await http({
            url: '/mall/customers/' + id + '/coupon',
            method: 'post',
            data: {organization, couponId: coupon.id},
            showError: false,
        });
        if (data?.code !== 0) {
            throw new Error(data?.msg || '优惠券发放失败');
        }
        couponId.value = null;
        couponOpen.value = false;
        ElMessage.success('会员券已发放');
    } catch (failure) {
        if (failure !== 'cancel' && failure !== 'close') {
            detailError.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        issuing.value = false;
    }
}

onMounted(() => load(1));
/** 详情链接仍由资料接口验证工作室与顾客关系. */
watch(() => [route.query.customerId, route.query.org], ([id, organization]) => {
    if (typeof id === 'string' && /^[1-9]\d*$/.test(id) && typeof organization === 'string') open({id, organization});
}, {immediate:true});
onUnmounted(() => {
    listVersion++;
    detailVersion++;
});
</script>

<style scoped>
.customer-tag {
    margin: 2px 5px 2px 0;
}
.customer-coupon {
    margin-block: 18px;
}
.customer-coupon .el-select {
    width: min(68%, 280px);
    margin-right: 10px;
}
.customer-legacy-tags {width:100%; margin-bottom:8px; overflow-wrap:anywhere;}
.customer-tag-note {color:var(--el-text-color-secondary); margin:0 4px; font-size:12px;}
</style>
