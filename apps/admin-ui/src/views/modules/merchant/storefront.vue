<template>
    <section v-loading="loading">
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <el-tabs v-if="loaded" v-model="tab" @tab-change="visit">
            <el-tab-pane label="店铺与首页" name="landing">
                <div class="landing-layout">
                    <el-form
                        label-position="top"
                        :disabled="saving || !isAuth('merchant:storefront:publish')"
                    >
                        <el-form-item label="店铺显示名称">
                            <el-input
                                v-model.trim="landing.name"
                                maxlength="36"
                                placeholder="珍会玩"
                            />
                        </el-form-item>
                        <el-form-item label="首页介绍">
                            <el-input
                                v-model.trim="landing.description"
                                type="textarea"
                                :rows="3"
                                maxlength="320"
                                show-word-limit
                            />
                        </el-form-item>
                        <el-form-item label="品牌标志">
                            <label class="picture-control"
                                >上传标志
                                <input
                                    type="file"
                                    accept="image/png,image/jpeg,image/webp"
                                    @change="upload($event, 'logoUrl')"
                                />
                            </label>
                            <el-button v-if="landing.logoUrl" link @click="landing.logoUrl = ''"
                                >移除标志</el-button
                            >
                        </el-form-item>
                        <el-form-item label="首页主图">
                            <div class="picture-control">
                                <label
                                    >上传工作室实拍
                                    <input
                                        type="file"
                                        accept="image/png,image/jpeg,image/gif"
                                        @change="upload($event, 'heroUrl')"
                                /></label>
                                <el-button
                                    v-if="landing.heroUrl"
                                    link
                                    type="danger"
                                    @click="removeHero"
                                    >移除主图</el-button
                                >
                            </div>
                        </el-form-item>
                        <el-form-item label="轮播实拍">
                            <label class="picture-control"
                                >添加照片（最多五张）
                                <input
                                    :disabled="landing.carousel.length >= 5"
                                    type="file"
                                    accept="image/png,image/jpeg,image/webp"
                                    @change="upload($event, 'carousel')"
                                />
                            </label>
                            <div class="landing-gallery">
                                <div v-for="(photo, index) in landing.carousel" :key="photo">
                                    <img :src="photo" alt="首页轮播" />
                                    <el-button
                                        link
                                        type="danger"
                                        @click="landing.carousel.splice(index, 1)"
                                        >移除</el-button
                                    >
                                </div>
                            </div>
                        </el-form-item>
                        <el-form-item label="品牌轮播、横幅及灵感">
                            <div class="campaign-editor">
                                <el-button v-for="(label, page) in campaignNames" :key="page"
                                           :disabled="landing.campaigns.filter((item) => item.page === page).length >= campaignLimit[page]"
                                           @click="addCampaign(page)">添加{{ label }}</el-button>
                                <div v-for="(slide, index) in landing.campaigns" :key="index" class="campaign-entry">
                                    <strong>{{ campaignNames[slide.page] }}</strong>
                                    <el-switch v-model="slide.enabled" active-text="启用" />
                                    <el-button link :disabled="index === 0" @click="moveCampaign(index, -1)">上移</el-button>
                                    <el-button link :disabled="index === landing.campaigns.length - 1" @click="moveCampaign(index, 1)">下移</el-button>
                                    <el-button link type="danger" @click="landing.campaigns.splice(index, 1)">移除</el-button>
                                    <label class="picture-control">上传图片
                                        <input type="file" accept="image/jpeg,image/png,image/webp" @change="upload($event, slide)" />
                                    </label>
                                    <img v-if="slide.photo" :src="slide.photo" alt="轮播图片" />
                                    <el-input v-model="slide.title" maxlength="14" placeholder="标题" />
                                    <el-input v-model="slide.secondLine" maxlength="14" placeholder="第二行标题（选填）" />
                                    <el-input v-model="slide.subtitle" maxlength="30" placeholder="副标题（选填）" />
                                    <el-select v-model="slide.action" @change="slide.id = null" placeholder="点击后前往">
                                        <el-option v-for="item in campaignTargets[slide.page]" :key="item.value"
                                                   :label="item.label" :value="item.value" />
                                    </el-select>
                                    <el-select v-if="slide.action === 'post'" v-model="slide.id"
                                               remote filterable :remote-method="searchPosts" @visible-change="$event && searchPosts('')"
                                               placeholder="选本店已公开的作品">
                                        <el-option v-for="item in posts" :key="item.id" :label="item.name" :value="item.id" />
                                    </el-select>
                                    <el-select v-if="slide.action === 'goods' || slide.action === 'template'" v-model="slide.id"
                                               remote filterable :remote-method="searchGoods" @visible-change="$event && searchGoods('')"
                                               placeholder="选本店在售内容">
                                        <el-option v-for="item in choices.filter((item) => Boolean(item.customized) === (slide.action === 'template'))"
                                                   :key="item.id" :label="item.name" :value="item.id" />
                                    </el-select>
                                </div>
                            </div>
                        </el-form-item>
                        <el-form-item label="精选商品">
                            <el-select
                                v-model="landing.featuredGoods"
                                multiple
                                filterable
                                remote
                                clearable
                                :multiple-limit="12"
                                :remote-method="searchGoods"
                                @visible-change="$event && searchGoods('')"
                                placeholder="搜索本店在售商品"
                            >
                                <el-option
                                    v-for="item in choices.filter((item) => !item.customized)"
                                    :key="item.id"
                                    :value="item.id"
                                    :label="item.name"
                                />
                            </el-select>
                        </el-form-item>
                        <el-form-item label="推荐定制模板">
                            <el-select
                                v-model="landing.featuredTemplates"
                                multiple
                                filterable
                                remote
                                clearable
                                :multiple-limit="12"
                                :remote-method="searchGoods"
                                @visible-change="$event && searchGoods('')"
                                placeholder="搜索在售定制模板"
                            >
                                <el-option
                                    v-for="item in choices.filter((item) => item.customized)"
                                    :key="item.id"
                                    :value="item.id"
                                    :label="item.name"
                                />
                            </el-select>
                        </el-form-item>
                        <el-form-item label="主图链接商品">
                            <el-select
                                v-model="landing.heroGoodsId"
                                :disabled="!landing.heroUrl"
                                filterable
                                remote
                                clearable
                                :remote-method="searchGoods"
                                @visible-change="$event && searchGoods('')"
                                placeholder="搜索本店在售商品"
                            >
                                <el-option
                                    v-for="item in choices"
                                    :key="item.id"
                                    :value="item.id"
                                    :label="item.name"
                                >
                                    {{ item.name }} ·
                                    {{ item.customized ? '定制模板' : '普通商品' }}
                                </el-option>
                            </el-select>
                        </el-form-item>
                        <div v-if="isAuth('merchant:storefront:publish')">
                            <el-button :disabled="saving" @click="openLandingDraft"
                                >读取草稿</el-button
                            >
                            <el-button :disabled="saving" @click="saveLandingDraft"
                                >保存草稿</el-button
                            >
                            <el-button type="primary" :loading="saving" @click="saveLanding"
                                >发布店铺首页</el-button
                            >
                        </div>
                    </el-form>
                    <aside class="landing-preview" aria-label="小程序运营内容预览">
                        <img
                            v-if="landing.logoUrl"
                            :src="landing.logoUrl"
                            alt="品牌标志"
                            class="preview-logo"
                        />
                        <div class="preview-name">{{ landing.name || '珍会玩' }}</div>
                        <p v-if="landing.description">{{ landing.description }}</p>
                        <el-select v-model="previewPage" aria-label="选择预览内容">
                            <el-option v-for="(label, page) in campaignNames" :key="page" :value="page" :label="label" />
                        </el-select>
                        <div v-for="(slide, index) in previewSlides" :key="index" class="preview-feature">
                            <div><strong>{{ slide.title }}{{ slide.secondLine }}</strong><small>{{ slide.subtitle }}</small></div>
                            <img :src="slide.photo" alt="首页运营图片" />
                        </div>
                        <div v-for="shelf in previewShelves" :key="shelf.title" class="preview-shelf">
                            <template v-if="shelf.items.length">
                                <h3>{{ shelf.title }}</h3>
                                <div class="preview-products">
                                    <div v-for="item in shelf.items" :key="item.id">
                                        <img v-if="item.photo" :src="item.photo" :alt="item.name" />
                                        <div v-else class="preview-empty">待上传图片</div>
                                        <span>{{ item.name }}</span>
                                    </div>
                                </div>
                            </template>
                        </div>
                    </aside>
                </div>
            </el-tab-pane>
            <el-tab-pane label="配送与营业规则" name="delivery">
                <el-form
                    label-position="top"
                    :disabled="saving || !isAuth('merchant:delivery:update')"
                    class="delivery-form"
                >
                    <p class="muted">
                        {{
                            !delivery.revision
                                ? '配送规则尚未设置'
                                : delivery.fee === 0
                                  ? '普通商品免运费'
                                  : '普通商品按设置的基础运费计费'
                        }}
                    </p>
                    <div class="delivery-fields">
                        <el-form-item label="普通商品基础运费（元）">
                            <el-input-number
                                v-model="delivery.fee"
                                :min="0"
                                :max="9999"
                                :precision="0"
                            />
                        </el-form-item>
                        <el-form-item label="满额包邮（元，选填）">
                            <el-input-number
                                v-model="delivery.freeAt"
                                :min="0.01"
                                :max="999999.99"
                                :precision="2"
                                :controls="false"
                            />
                        </el-form-item>
                        <el-form-item label="预计发货天数">
                            <el-input-number
                                v-model="delivery.dispatchDays"
                                :min="0"
                                :max="90"
                                :precision="0"
                            />
                        </el-form-item>
                    </div>
                    <div v-if="isAuth('merchant:delivery:update')" class="delivery-fields">
                        <el-form-item label="发货地址">
                            <el-input
                                v-model.trim="delivery.shipFrom"
                                type="textarea"
                                :rows="2"
                                maxlength="300"
                                placeholder="省市区、街道、门牌号"
                            />
                        </el-form-item>
                        <el-form-item label="售后寄回地址">
                            <el-input
                                v-model.trim="delivery.returnAddress"
                                type="textarea"
                                :rows="2"
                                maxlength="300"
                                placeholder="省市区、街道、门牌号"
                            />
                        </el-form-item>
                    </div>
                    <el-form-item label="配送说明与营业安排">
                        <el-input
                            v-model.trim="delivery.description"
                            type="textarea"
                            :rows="4"
                            maxlength="500"
                            show-word-limit
                        />
                    </el-form-item>
                    <p class="muted">满额门槛按商品小计计算。定制订单按顾客确认的报价计算运费。</p>
                    <el-button
                        v-if="isAuth('merchant:delivery:update')"
                        type="primary"
                        :loading="saving"
                        @click="saveDelivery"
                        >发布配送规则</el-button
                    >
                </el-form>
            </el-tab-pane>
            <el-tab-pane
                v-if="isAuth('merchant:payment:status')"
                label="支付配置状态"
                name="payment"
            >
                <div v-loading="paymentLoading">
                    <el-descriptions v-if="payment" :column="1" border>
                        <el-descriptions-item label="微信支付渠道">
                            <el-tag :type="payment.configured ? 'success' : 'warning'">{{
                                payment.configured ? '已加载配置' : '未加载配置'
                            }}</el-tag>
                        </el-descriptions-item>
                        <el-descriptions-item label="小程序应用">
                            <span>{{ payment.maskedAppId || '未配置' }}</span>
                            <el-tag
                                v-if="payment.configured"
                                class="with-gap"
                                :type="payment.applicationMatches ? 'success' : 'warning'"
                                >{{
                                    payment.applicationMatches ? '与支付应用一致' : '应用不一致'
                                }}</el-tag
                            >
                        </el-descriptions-item>
                        <el-descriptions-item label="回调地址">{{
                            payment.httpsCallback ? '已配置 HTTPS' : '需要配置 HTTPS'
                        }}</el-descriptions-item>
                    </el-descriptions>
                    <p class="muted">
                        凭据由部署负责人管理。此页显示配置状态，实际支付结果以微信渠道为准。
                    </p>
                    <el-button :loading="paymentLoading" @click="loadPayment"
                        >刷新配置状态</el-button
                    >
                </div>
            </el-tab-pane>
            <el-tab-pane label="发布记录" name="history">
                <el-radio-group v-model="historySection" @change="loadHistory">
                    <el-radio-button value="LANDING">店铺首页</el-radio-button>
                    <el-radio-button v-if="isAuth('merchant:delivery:update')" value="DELIVERY"
                        >配送规则</el-radio-button
                    >
                    <el-radio-button v-if="isAuth('mall:care:policy')" value="WARRANTY"
                        >维修保修</el-radio-button
                    >
                </el-radio-group>
                <el-table
                    :data="history"
                    v-loading="historyLoading"
                    empty-text="当前类别尚无发布记录"
                >
                    <el-table-column prop="revision" label="发布版本" width="100" />
                    <el-table-column prop="publishedAt" label="发布时间" min-width="166" />
                    <el-table-column label="版本内容" min-width="240">
                        <template #default="{row}">{{ historyText(row.content) }}</template>
                    </el-table-column>
                </el-table>
            </el-tab-pane>
            <el-tab-pane v-if="isAuth('merchant:storefront:publish')" label="素材库" name="assets">
                <el-form inline @submit.prevent="loadAssets">
                    <el-form-item label="类别">
                        <el-select
                            v-model="assetType"
                            clearable
                            placeholder="全部素材"
                            style="width: 146px"
                            @change="loadAssets"
                        >
                            <el-option
                                v-for="(label, key) in assetLabels"
                                :key="key"
                                :value="key"
                                :label="label"
                            />
                        </el-select>
                    </el-form-item>
                    <el-form-item label="名称">
                        <el-input
                            v-model.trim="assetKeyword"
                            maxlength="64"
                            clearable
                            placeholder="搜索引用场景"
                        />
                    </el-form-item>
                    <el-button native-type="submit" type="primary">查询素材</el-button>
                </el-form>
                <el-table :data="assets" v-loading="assetLoading" empty-text="没有匹配的素材">
                    <el-table-column label="素材预览" min-width="135">
                        <template #default="{row}">
                            <a
                                v-if="
                                    (row.category === 'MODEL' || row.category === 'VIDEO') &&
                                    safeAsset(row.url)
                                "
                                :href="row.url"
                                target="_blank"
                                rel="noopener noreferrer"
                                >打开文件</a
                            >
                            <el-image
                                v-else-if="safeAsset(row.url)"
                                :src="row.url"
                                :preview-src-list="[row.url]"
                                preview-teleported
                                fit="cover"
                                class="asset-thumb"
                            />
                            <span v-else>文件地址不可用</span>
                        </template>
                    </el-table-column>
                    <el-table-column prop="name" label="引用场景" min-width="160" />
                    <el-table-column label="分类" width="135">
                        <template #default="{row}">{{ assetLabels[row.category] }}</template>
                    </el-table-column>
                    <el-table-column prop="referencesCount" label="当前类别引用次数" width="165" />
                </el-table>
            </el-tab-pane>
        </el-tabs>
        <el-button v-else-if="!loading" @click="load">重试加载店铺设置</el-button>
    </section>
</template>

<script setup>
import {computed, onMounted, ref} from 'vue';
import {ElMessage} from 'element-plus';
import {isAuth} from '@/utils';
import http from '@/utils/httpRequest';

const tab = ref('landing');
const loading = ref(false);
const loaded = ref(false);
const saving = ref(false);
const error = ref('');
const landing = ref({});
const campaignNames = {DIY_PRIMARY: '定制首图', SHOP_PRIMARY: '商城首图', DIY: '定制轮播', SHOP: '商城轮播',
    DIY_BANNER: '定制横幅', SHOP_BANNER: '商城横幅', INSPIRATION: '灵感主图'};
const campaignLimit = {DIY: 2, SHOP: 2, DIY_PRIMARY: 1, SHOP_PRIMARY: 1, DIY_BANNER: 1, SHOP_BANNER: 1, INSPIRATION: 1};
const diyTargets = [{value: 'templates', label: '模板列表'}, {value: 'template', label: '指定模板'}, {value: 'inspiration', label: '灵感'}];
const shopTargets = [{value: 'products', label: '商品列表'}, {value: 'goods', label: '指定商品'}, {value: 'diy', label: '定制首页'}, {value: 'inspiration', label: '灵感'}];
const campaignTargets = {
    DIY: diyTargets,
    DIY_PRIMARY: diyTargets,
    SHOP: shopTargets,
    SHOP_PRIMARY: shopTargets,
    DIY_BANNER: [{value: 'inspiration', label: '灵感'}, {value: 'templates', label: '模板列表'}, {value: 'template', label: '指定模板'}],
    SHOP_BANNER: [{value: 'diy', label: '定制首页'}, {value: 'products', label: '商品列表'}, {value: 'goods', label: '指定商品'}, {value: 'inspiration', label: '灵感'}],
    INSPIRATION: [{value: 'explore', label: '灵感列表'}, {value: 'post', label: '指定公开作品'}, {value: 'diy', label: '定制首页'}],
};
const posts = ref([]);
const previewPage = ref('DIY');
const previewDefaults = ref({});
const previewSlides = computed(() => {
    const page = previewPage.value;
    const fallback = previewDefaults.value[page.replace('_PRIMARY', '')] || [];
    const configured = (landing.value.campaigns || []).filter((slide) => slide.enabled && slide.photo);
    const matching = configured.filter((slide) => slide.page === page);
    if (page.endsWith('_PRIMARY')) return matching.length ? matching : fallback.slice(0, 1);
    if (page === 'DIY' || page === 'SHOP') {
        const primary = configured.find((slide) => slide.page === page + '_PRIMARY') || fallback[0];
        return [primary, ...(matching.length ? matching : fallback.slice(1))].filter(Boolean);
    }
    return matching.length ? matching : fallback;
});

/** 读取和小程序一致的公开默认素材清单, 作为运营预览的首图及缺省内容. */
async function loadPreviewDefaults() {
    try {
        const response = await fetch('/static/images/brand/home-content.js');
        if (response.ok) previewDefaults.value = JSON.parse((await response.text()).replace(/^module\.exports = /, '').trim().replace(/;$/, ''));
    } catch {
        previewDefaults.value = {};
    }
}

let postSequence = 0;
/** 搜索本店已公开的灵感作品, 忽略迟到的查询结果. */
async function searchPosts(keyword) {
    const sequence = ++postSequence;
    try {
        const result = await request('/merchant/storefront/inspiration-choices', 'get', {params: {keyword}});
        if (sequence === postSequence) posts.value = result;
    } catch (failure) {
        if (sequence === postSequence) error.value = failure.message;
    }
}

onMounted(loadPreviewDefaults);

/** 在已验收首屏之后追加可独立启停的内容. */
function addCampaign(page) {
    landing.value.campaigns.push({
        page, photo: '', title: '', secondLine: '', subtitle: '', action: campaignTargets[page][0].value,
        id: null, enabled: true,
    });
}

/** 顺序与已有草稿及发布表单一同保存. */
function moveCampaign(index, amount) {
    const rows = landing.value.campaigns;
    const target = index + amount;
    if (target >= 0 && target < rows.length) rows.splice(target, 0, rows.splice(index, 1)[0]);
}
const draftRevision = ref(0);
const delivery = ref({});
const payment = ref(null);
const paymentLoading = ref(false);
const history = ref([]);
const historySection = ref('LANDING');
const historyLoading = ref(false);
const choices = ref([]);

const previewShelves = computed(() => [
    {
        title: '更多成品',
        items: (landing.value.featuredGoods || []).filter((id) => id !== landing.value.heroGoodsId)
            .map((id) => choices.value.find((item) => item.id === id)).filter(Boolean),
    },
    {
        title: '推荐定制',
        items: (landing.value.featuredTemplates || []).map((id) => choices.value.find((item) => item.id === id)).filter(Boolean),
    },
]);

const assetLabels = {
    GOODS: '商品图片',
    MATERIAL: '材料图片',
    LANDING: '首页图片',
    VIDEO: '商品视频',
    MODEL: '3D 模型',
};
const assets = ref([]);
const assetType = ref('');
const assetKeyword = ref('');
const assetLoading = ref(false);
let choiceSequence = 0;
let assetSequence = 0;
let historySequence = 0;

/** 素材预览只打开站内路径或普通 HTTP 媒体地址. */
function safeAsset(url) {
    return typeof url === 'string' && /^(?:\/(?![/\\])|https?:\/\/[^\s/]+\/)/i.test(url);
}

/** 使用已有后台会话及明确业务接口. */
async function request(url, method = 'get', options = {}) {
    const {data} = await http({url, method, showError: false, loading: false, ...options});
    if (data?.code !== 0) {
        throw new Error(data?.msg || '无法加载店铺设置');
    }
    return data.data;
}

/** 只显示服务端确认的在售商品, 忽略晚到的先前搜索. */
async function searchGoods(keyword) {
    const sequence = ++choiceSequence;
    try {
        const items = await request('/merchant/storefront/choices', 'get', {params: {keyword}});
        if (sequence === choiceSequence) {
            choices.value = items;
        }
    } catch (failure) {
        if (sequence === choiceSequence) {
            error.value = failure.message;
        }
    }
}

/** 按引用类别搜索本店实际素材, 切换分类后不展示旧请求结果. */
async function loadAssets() {
    const sequence = ++assetSequence;
    assetLoading.value = true;
    error.value = '';
    try {
        const items = await request('/merchant/storefront/assets', 'get', {
            params: {category: assetType.value, keyword: assetKeyword.value},
        });
        if (sequence === assetSequence) {
            assets.value = items;
        }
    } catch (failure) {
        if (sequence === assetSequence) {
            error.value = failure.message;
        }
    } finally {
        if (sequence === assetSequence) {
            assetLoading.value = false;
        }
    }
}

/** 为每一发布部分保留服务器返回的版本. */
async function load() {
    loading.value = true;
    error.value = '';
    try {
        const {delivery: publicRules, ...home} = await request('/merchant/storefront');
        const rules = isAuth('merchant:delivery:update')
            ? await request('/merchant/storefront/delivery')
            : publicRules;
        landing.value = {
            name: '',
            description: '',
            heroUrl: '',
            ...home,
            heroGoodsId: home.heroGoodsId || undefined,
            logoUrl: home.logoUrl || '',
            carousel: Array.isArray(home.carousel) ? home.carousel : [],
            campaigns: Array.isArray(home.campaigns) ? home.campaigns : [],
            featuredGoods: (home.recommendations || []).map((item) => item.id),
            featuredTemplates: (home.templateRecommendations || []).map((item) => item.id),
        };
        choices.value = (home.recommendations || []).concat(
            (home.templateRecommendations || []).map((item) => ({...item, customized: true}))
        );
        delivery.value = {
            fee: 0,
            dispatchDays: 0,
            description: '',
            shipFrom: '',
            returnAddress: '',
            ...rules,
            freeAt: rules.freeAt || undefined,
        };
        loaded.value = true;
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        loading.value = false;
    }
}

/** 内容可以先预览, 只有明确发布会改变小程序. */
async function upload(event, slot) {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file || !isAuth('merchant:storefront:publish')) {
        return;
    }
    if (file.size > 5 * 1024 * 1024) {
        error.value = '照片不能超过 5 MB';
        return;
    }
    saving.value = true;
    error.value = '';
    const data = new FormData();
    data.append('file', file);
    try {
        const image = await request('/sys/oss/upload', 'post', {
            data,
            headers: {'Content-Type': 'multipart/form-data'},
        });
        if (typeof slot === 'object') {
            slot.photo = image.url;
        } else if (slot === 'carousel') {
            if (!landing.value.carousel.includes(image.url) && landing.value.carousel.length < 5) {
                landing.value.carousel.push(image.url);
            }
        } else {
            landing.value[slot] = image.url;
        }
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        saving.value = false;
    }
}

/** 清除同一主图的链接, 已发布内容仍以服务端版本为准. */
function removeHero() {
    landing.value.heroUrl = '';
    landing.value.heroGoodsId = undefined;
}

/** 发布时只提交对应业务合同的字段和版本. */
async function save(path, form) {
    if (saving.value) {
        return;
    }
    saving.value = true;
    error.value = '';
    try {
        await request('/merchant/storefront/' + path, 'post', {data: form});
        await load();
        ElMessage.success('商家设置已发布');
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        saving.value = false;
    }
}

/** 两个写入口使用相同首页字段, 各自携带对应的版本号. */
function landingForm(revision) {
    const {
        name,
        description,
        heroUrl,
        heroGoodsId,
        logoUrl,
        carousel,
        campaigns,
        featuredGoods,
        featuredTemplates,
    } = landing.value;
    return {
        revision,
        name,
        description,
        heroUrl,
        heroGoodsId,
        logoUrl,
        carousel,
        campaigns,
        featuredGoods,
        featuredTemplates,
    };
}

/** 发布店铺首页固定内容. */
function saveLanding() {
    return save('landing', landingForm(landing.value.revision));
}

/** 从工作室恢复保存草稿, 保留当前公开版本用于后续发布. */
async function openLandingDraft() {
    saving.value = true;
    error.value = '';
    try {
        const {revision, ...draft} = await request('/merchant/storefront/landing/draft');
        if (!revision) {
            ElMessage.info('暂无已保存的草稿');
            return;
        }
        draftRevision.value = revision;
        landing.value = {...landing.value, ...draft};
        await searchGoods('');
        ElMessage.success('已读取首页草稿');
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        saving.value = false;
    }
}

/** 私有草稿写入成功后更新版本, 商城仍使用当前发布的内容. */
async function saveLandingDraft() {
    saving.value = true;
    error.value = '';
    try {
        const draft = await request('/merchant/storefront/landing/draft', 'post', {
            data: landingForm(draftRevision.value),
        });
        draftRevision.value = draft.revision;
        ElMessage.success('店铺首页草稿已保存');
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        saving.value = false;
    }
}

/** 只影响之后提交的新订单配送费. */
function saveDelivery() {
    return save('delivery', delivery.value);
}

/** 真实支付配置仅在进入该页签且有权限时读取. */
function visit(key) {
    if (key === 'payment') {
        loadPayment();
    } else if (key === 'assets') {
        loadAssets();
    } else if (key === 'history') {
        loadHistory();
    }
}

/** 取回掩码与配置状态, 无渠道密钥进入浏览器. */
async function loadPayment() {
    paymentLoading.value = true;
    error.value = '';
    try {
        payment.value = await request('/merchant/storefront/payment');
    } catch (failure) {
        payment.value = null;
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        paymentLoading.value = false;
    }
}

/** 分类别核对真实发布记录, 快速切换时只接受当前类别响应. */
async function loadHistory() {
    const sequence = ++historySequence;
    historyLoading.value = true;
    history.value = [];
    error.value = '';
    try {
        const list = await request('/merchant/storefront/history/' + historySection.value);
        if (sequence === historySequence) {
            history.value = list;
        }
    } catch (failure) {
        if (sequence === historySequence) {
            error.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        if (sequence === historySequence) {
            historyLoading.value = false;
        }
    }
}

/** 显示用户需要核对的版本内容, 不呈现存储结构. */
function historyText(content) {
    if (historySection.value === 'LANDING') {
        return [
            content.name || '珍会玩',
            content.description,
            content.heroUrl ? '有首页主图' : '无首页主图',
        ]
            .filter(Boolean)
            .join(' · ');
    }
    if (historySection.value === 'DELIVERY') {
        return [
            '运费 ¥' + content.fee,
            content.freeAt ? '满 ¥' + content.freeAt + ' 包邮' : '',
            content.dispatchDays ? '预计 ' + content.dispatchDays + ' 天发货' : '',
            content.description,
        ]
            .filter(Boolean)
            .join(' · ');
    }
    const bases = {PAYMENT: '从支付起算', RECEIPT: '从确认收货起算'};
    return content.days + ' 天 · ' + (bases[content.basis] || '起算待确认');
}

onMounted(load);
</script>

<style scoped>
.campaign-editor {width: 100%;}
.campaign-entry {display: flex; align-items: center; flex-wrap: wrap; gap: 7px; margin-top: 8px; padding: 10px; border: 1px solid var(--el-border-color-lighter);}
.campaign-entry img {width: 110px; height: 60px; object-fit: cover;}
.campaign-entry .el-input, .campaign-entry .el-select {width: 175px;}
.landing-gallery {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    margin-top: 8px;
}
.landing-gallery img {
    width: 68px;
    height: 68px;
    object-fit: cover;
    display: block;
}
.landing-preview .preview-logo {
    height: 54px;
    width: 54px;
    object-fit: contain;
}
.asset-thumb {
    display: block;
    width: 60px;
    height: 52px;
    border-radius: 6px;
}
.landing-layout {
    display: grid;
    grid-template-columns: minmax(220px, 1fr) minmax(230px, 340px);
    gap: 28px;
    max-width: 920px;
}
.landing-preview {
    background: #f6f4ef;
    border: 1px solid var(--el-border-color-light);
    padding: 18px;
    align-self: start;
}
.preview-name {
    font-size: 24px;
    font-weight: 650;
    color: #254932;
}
.landing-preview img {
    display: block;
    margin-top: 14px;
    width: 100%;
    aspect-ratio: 2 / 1;
    object-fit: cover;
}
.preview-empty {
    display: grid;
    place-items: center;
    margin-top: 14px;
    min-height: 128px;
    background: #eaece5;
    color: #566a59;
}
.picture-control {
    display: flex;
    align-items: center;
    gap: 8px;
}
.picture-control label {
    display: grid;
}
.delivery-form {
    max-width: 760px;
}
.delivery-fields {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
    gap: 10px;
}
.muted {
    color: var(--el-text-color-secondary);
}
.with-gap {
    margin-left: 8px;
}
@media (max-width: 760px) {
    .landing-layout {
        grid-template-columns: 1fr;
    }
}

.preview-shelves, .preview-products {
    display: flex;
    gap: 12px;
}
.preview-shelves {
    border-bottom: 1px solid #e7e0df;
    font-size: 13px;
    padding: 9px 0;
}
.preview-shelves strong {
    color: #682d45;
}
.preview-feature {
    align-items: stretch;
    background: #f4e9ee;
    display: grid;
    grid-template-columns: 42% 58%;
    overflow: hidden;
}
.preview-feature > div {
    align-self: end;
    display: grid;
    gap: 6px;
    padding: 12px;
}
.preview-feature > img {
    background: #f4efeb;
    height: 170px;
    object-fit: contain;
    width: 100%;
}
.preview-shelf h3 {
    margin: 12px 0 6px;
    font-size: 14px;
}
.preview-products > div {
    flex: 1 1 0;
    min-width: 0;
}
.preview-products img {
    background: #f4efeb;
    height: 82px;
    object-fit: contain;
    width: 100%;
}
.preview-products span {
    color: #272123;
    display: block;
    font-size: 11px;
    padding-top: 4px;
}
</style>
