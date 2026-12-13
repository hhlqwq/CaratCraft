<template>
    <section v-loading="loading" :class="{'landing-open': loaded && tab === 'landing'}">
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <el-tabs v-if="loaded" v-model="tab" @tab-change="visit">
            <el-tab-pane label="店铺与首页" name="landing" class="landing-workbench">
                <header class="landing-toolbar">
                    <div>
                        <strong>{{ landing.revision ? '已发布版本 ' + landing.revision : '使用内置首页' }}</strong>
                        <span class="muted landing-status">{{ campaignVisible ? '编辑中的内容尚未应用' : draftNotice }}</span>
                    </div>
                    <div v-if="canEdit" class="landing-actions">
                        <el-button :disabled="editingBusy" @click="openLandingDraft">读取草稿</el-button>
                        <el-button :disabled="editingBusy" @click="saveLandingDraft">保存草稿</el-button>
                        <el-button type="primary" :loading="saving" :disabled="editingBusy" @click="saveLanding">发布首页</el-button>
                    </div>
                </header>
                <div class="landing-layout">
                    <div class="landing-editor" aria-label="首页内容编辑">
                        <el-radio-group v-model="homeTab" class="landing-sections" aria-label="首页配置分区">
                            <el-radio-button v-for="(label, key) in homeTabs" :key="key" :value="key">{{ label }}</el-radio-button>
                        </el-radio-group>
                        <div class="landing-scroll">
                        <el-form label-position="top" :disabled="!canEdit || editingBusy">
                            <template v-if="homeTab === 'BRAND'">
                                <el-form-item label="店铺显示名称"><el-input v-model.trim="landing.name" maxlength="36" placeholder="珍会玩" /></el-form-item>
                                <el-form-item label="店铺介绍"><el-input v-model.trim="landing.description" type="textarea" :rows="3" maxlength="320" show-word-limit /></el-form-item>
                                <el-form-item label="品牌标志">
                                    <reference-image-input v-model="landing.logoUrl" v-bind="imageOptions" @choose="openPicker('logo')" @busy="uploading = $event" />
                                </el-form-item>
                            </template>
                            <template v-else>
                                <div class="editor-heading">
                                    <h3>{{ homeTab === 'INSPIRATION' ? '灵感主图' : '首页轮播' }}</h3>
                                    <el-button v-if="homeTab !== 'INSPIRATION'" :disabled="campaignRows.length >= 3 || !defaultsReady" @click="editCampaign('carousel')">新增轮播</el-button>
                                </div>
                                <p v-if="defaultsError" class="muted" role="alert">内置首页图片读取失败，请重新加载页面。</p>
                                <p v-else-if="!campaignRows.length" class="muted">
                                    {{ homeTab === 'INSPIRATION' ? '暂无可预览的灵感主图。' : '暂无轮播，预览会跳过该区域。' }}
                                </p>
                                <p v-if="homeTab === 'INSPIRATION' && campaignRows[0]?.enabled === false" class="muted">店铺主图已停用，预览使用内置主图。</p>
                                <article v-for="(item, index) in campaignRows" :key="index" class="slide-card">
                                    <el-image :src="item.photo" :preview-src-list="item.photo ? [item.photo] : []" fit="cover" preview-teleported />
                                    <div class="slide-copy">
                                        <strong>{{ [item.title, item.secondLine].filter(Boolean).join(' ') }}</strong>
                                        <span v-if="item.subtitle">{{ item.subtitle }}</span>
                                        <span class="muted">{{ targetName(item) }}<template v-if="item.builtIn"> · 内置素材</template></span>
                                    </div>
                                    <div class="slide-actions">
                                        <el-switch :model-value="item.enabled" :disabled="!canEdit || editingBusy" active-text="启用" @change="toggleCampaign(index, $event)" />
                                        <div>
                                            <el-button link @click="editCampaign(homeTab === 'INSPIRATION' ? 'section' : 'carousel', index)">编辑</el-button>
                                            <template v-if="homeTab !== 'INSPIRATION'">
                                                <el-button link :disabled="index === 0" @click="moveCampaign(index, -1)">上移</el-button>
                                                <el-button link :disabled="index === campaignRows.length - 1" @click="moveCampaign(index, 1)">下移</el-button>
                                            </template>
                                            <el-button link type="danger" @click="removeCampaign(index)">{{ homeTab === 'INSPIRATION' ? '恢复默认' : '删除' }}</el-button>
                                        </div>
                                    </div>
                                </article>
                                <template v-if="homeTab !== 'INSPIRATION'">
                                    <div class="editor-heading"><h3>宣传横幅</h3><el-button link @click="editCampaign('banner')">编辑横幅</el-button></div>
                                    <article v-if="banner" class="slide-card">
                                        <el-image :src="banner.photo" :preview-src-list="[banner.photo]" fit="cover" preview-teleported />
                                        <div class="slide-copy"><strong>{{ banner.title }}{{ banner.secondLine }}</strong><span>{{ banner.subtitle }}</span><span class="muted">{{ targetName(banner) }}</span></div>
                                        <el-button link @click="resetSection(homeTab + '_BANNER')">恢复默认</el-button>
                                    </article>
                                    <el-form-item :label="homeTab === 'DIY' ? '推荐定制模板' : '精选商品'">
                                        <el-select v-model="landing[recommendationKey]" multiple filterable remote clearable :multiple-limit="12"
                                                   :remote-method="searchGoods" @visible-change="$event && searchGoods('')" placeholder="搜索同店在售内容">
                                            <el-option v-for="item in recommendationChoices" :key="item.id" :value="item.id" :label="item.name">
                                                <div class="recommendation-option"><img v-if="item.photo" :src="item.photo" alt="" /><span>{{ item.name }}</span><strong v-if="item.price != null">¥{{ item.price }}</strong></div>
                                            </el-option>
                                        </el-select>
                                    </el-form-item>
                                    <ol class="recommendation-order" v-if="landing[recommendationKey]?.length">
                                        <li v-for="(id, index) in landing[recommendationKey]" :key="id">
                                            <span>{{ choices.find((row) => row.id === id)?.name || '已选项目' }}</span>
                                            <el-button link :disabled="index === 0" @click="moveRecommendation(index,-1)">上移</el-button>
                                            <el-button link :disabled="index === landing[recommendationKey].length - 1" @click="moveRecommendation(index,1)">下移</el-button>
                                        </li>
                                    </ol>
                                </template>
                                <template v-if="homeTab === 'SHOP'">
                                    <el-collapse>
                                        <el-collapse-item title="店铺推荐（位于商城下方）" name="shop-promotion">
                                            <el-form-item label="店铺主推图">
                                                <reference-image-input :model-value="landing.heroUrl" v-bind="imageOptions"
                                                    @update:model-value="updateHero" @choose="openPicker('hero')" @busy="uploading = $event" />
                                            </el-form-item>
                                            <el-form-item v-if="landing.heroUrl" label="店铺主推图链接（选填）">
                                                <el-select v-model="landing.heroGoodsId" clearable filterable remote :remote-method="searchGoods"
                                                           @visible-change="$event && searchGoods('')" placeholder="搜索本店在售商品">
                                                    <el-option v-for="item in choices" :key="item.id" :value="item.id" :label="item.name" />
                                                </el-select>
                                            </el-form-item>
                                            <div class="legacy-gallery">
                                                <div v-for="(photo, index) in landing.carousel" :key="index">
                                                    <reference-image-input :model-value="photo" v-bind="imageOptions"
                                                        @update:model-value="updateAlbum(index, $event)" @choose="openPicker('album', index)" @busy="uploading = $event" />
                                                </div>
                                                <el-button v-if="landing.carousel.length < 5" @click="openPicker('album', landing.carousel.length)">添加店铺推荐图</el-button>
                                            </div>
                                        </el-collapse-item>
                                    </el-collapse>
                                </template>
                            </template>
                        </el-form>
                        <section v-if="campaignVisible" ref="campaignEditor" class="campaign-inline" aria-label="编辑运营内容">
                            <div class="editor-heading"><h3>{{ campaignIndex < 0 && campaignMode === 'carousel' ? '新增轮播' : '编辑运营内容' }}</h3><el-tag type="warning">尚未应用</el-tag></div>
                    <el-form v-if="campaignDraft" label-position="top" :disabled="editingBusy">
                        <p class="muted">主图建议宽 864 像素以上。满幅图请在左侧留出约四成无主体区域，横幅建议 3:1。标题每行最多 14 字，副标题最多 30 字。</p>
                        <el-form-item label="图片" required>
                            <reference-image-input v-model="campaignDraft.photo" v-bind="imageOptions"
                                @choose="openPicker('campaign')" @busy="uploading = $event" />
                        </el-form-item>
                        <div class="campaign-text">
                            <el-form-item label="标题" required><el-input v-model.trim="campaignDraft.title" maxlength="14" /></el-form-item>
                            <el-form-item label="第二行标题"><el-input v-model.trim="campaignDraft.secondLine" maxlength="14" /></el-form-item>
                        </div>
                        <el-form-item label="副标题"><el-input v-model.trim="campaignDraft.subtitle" maxlength="30" /></el-form-item>
                        <div class="campaign-text" v-if="!campaignDraft.page.endsWith('_BANNER') && campaignDraft.page !== 'INSPIRATION'">
                            <el-form-item label="图文构图"><el-radio-group v-model="campaignDraft.side"><el-radio-button :value="false">满幅</el-radio-button><el-radio-button :value="true">图文分栏</el-radio-button></el-radio-group></el-form-item>
                            <el-form-item label="文案对齐"><el-radio-group v-model="campaignDraft.alignment"><el-radio-button value="LEFT">靠左</el-radio-button><el-radio-button value="CENTER">居中</el-radio-button></el-radio-group></el-form-item>
                        </div>
                        <el-form-item label="跳转目标" required>
                            <el-select v-model="campaignDraft.action" @change="campaignDraft.id = null">
                                <el-option v-for="item in campaignTargets[campaignDraft.page]" :key="item.value" :value="item.value" :label="item.label" />
                            </el-select>
                        </el-form-item>
                        <el-form-item v-if="campaignDraft.action === 'post'" label="公开作品" required>
                            <el-select v-model="campaignDraft.id" remote filterable :remote-method="searchPosts" @visible-change="$event && searchPosts('')">
                                <el-option v-for="item in posts" :key="item.id" :value="item.id" :label="item.name" />
                            </el-select>
                        </el-form-item>
                        <el-form-item v-else-if="['goods', 'template'].includes(campaignDraft.action)" label="在售内容" required>
                            <el-select v-model="campaignDraft.id" remote filterable :remote-method="searchGoods" @visible-change="$event && searchGoods('')">
                                <el-option v-for="item in choices.filter((row) => Boolean(row.customized) === (campaignDraft.action === 'template'))"
                                           :key="item.id" :value="item.id" :label="item.name" />
                            </el-select>
                        </el-form-item>
                        <el-form-item v-if="campaignMode === 'carousel'" label="是否启用"><el-switch v-model="campaignDraft.enabled" /></el-form-item>
                    </el-form>
                    <div class="editor-heading">
                        <el-button :disabled="editingBusy" @click="campaignVisible = false">取消</el-button>
                        <el-button type="primary" :disabled="!canApplyCampaign || editingBusy" @click="applyCampaign">应用到首页草稿</el-button>
                    </div>
                        </section>
                        </div>
                    </div>
                    <storefront-preview v-model:page="previewPage" :landing="livePreview" :defaults="previewDefaults"
                                        :focus="campaignVisible ? campaignMode : ''" :frame-index="campaignIndex" />
                </div>
                <el-dialog v-model="pickerVisible" title="选择本店图片" width="min(650px, 94vw)">
                    <el-form inline @submit.prevent="loadAssets">
                        <el-form-item><el-input v-model.trim="assetKeyword" clearable placeholder="搜索素材名称" /></el-form-item>
                        <el-button native-type="submit">搜索</el-button>
                    </el-form>
                    <div v-if="pickerTarget === 'album' && pickerIndex === landing.carousel.length" class="picker-upload">
                        <reference-image-input v-bind="imageOptions" :library="false"
                            @update:model-value="takeImage" @busy="uploading = $event" />
                    </div>
                    <el-empty v-if="!pickerChoices.length && !assetLoading" description="没有可选择的本店图片" :image-size="56" />
                    <div v-loading="assetLoading" class="picker-grid">
                        <button v-for="row in pickerChoices" :key="row.url" type="button" :disabled="uploading" @click="takeImage(row.url)">
                            <img :src="row.url" :alt="row.name" /><span>{{ row.name }}</span>
                        </button>
                    </div>
                </el-dialog>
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
                    <el-table-column label="当前类别引用次数" width="165">
                        <template #default="{row}">{{ row.category === 'UPLOAD' ? '—' : row.referencesCount }}</template>
                    </el-table-column>
                </el-table>
            </el-tab-pane>
        </el-tabs>
        <el-button v-else-if="!loading" @click="load">重试加载店铺设置</el-button>
    </section>
</template>

<script setup>
import {computed, nextTick, onMounted, ref, watch} from 'vue';
import {ElMessage} from 'element-plus';
import {isAuth} from '@/utils';
import http from '@/utils/httpRequest';
import ReferenceImageInput from '../custom/reference-image-input.vue';
import StorefrontPreview from './storefront-preview.vue';

const tab = ref('landing');
const loading = ref(false);
const loaded = ref(false);
const saving = ref(false);
const error = ref('');
const landing = ref({});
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
const homeTabs = {BRAND: '品牌设置', DIY: 'DIY 首页', SHOP: '商城首页', INSPIRATION: '灵感首页'};
const homeTab = ref('BRAND');
const previewPage = ref('DIY');
const previewDefaults = ref({});
const defaultsReady = ref(false);
const defaultsError = ref(false);
const uploading = ref(false);
const canEdit = computed(() => isAuth('merchant:storefront:publish'));
const editingBusy = computed(() => saving.value || uploading.value);
const imageOptions = computed(() => ({
    accept: 'image/jpeg,image/png,image/webp,image/gif',
    maxSize: 5 * 1024 * 1024,
    library: true,
    disabled: !canEdit.value || saving.value,
}));
const campaignVisible = ref(false);
const campaignEditor = ref(null);
const campaignDraft = ref(null);
const campaignIndex = ref(-1);
const campaignMode = ref('carousel');
const pickerVisible = ref(false);
const pickerTarget = ref('');
const pickerIndex = ref(0);
const recommendationKey = computed(() => homeTab.value === 'DIY' ? 'featuredTemplates' : 'featuredGoods');
const recommendationChoices = computed(() =>
    choices.value.filter((item) => Boolean(item.customized) === (homeTab.value === 'DIY'))
);

/** 已发布槽位、停用状态与内置默认素材一起展示. */
function defaultCampaign(page, index = 0) {
    const row = previewDefaults.value[page]?.[index];
    return row && {...row, page, enabled: true, builtIn: true};
}

/** 横幅和灵感主图保留现有的缺省内容. */
function sectionRow(page) {
    return landing.value.campaigns?.find((item) => item.page === page) || defaultCampaign(page);
}

const campaignRows = computed(() => {
    const page = homeTab.value;
    if (page === 'BRAND') return [];
    if (page === 'INSPIRATION') return [sectionRow(page)].filter(Boolean);
    const configured = landing.value.campaigns || [];
    const primary = configured.find((item) => item.page === page + '_PRIMARY');
    const extra = configured.filter((item) => item.page === page);
    if (landing.value.managedCarousels?.includes(page)) return [primary, ...extra].filter(Boolean);
    return [
        primary || defaultCampaign(page),
        ...(extra.some((item) => item.enabled) || extra.length >= 2 ? extra : [defaultCampaign(page, 1), ...extra]),
    ].filter(Boolean);
});
const banner = computed(() => sectionRow(homeTab.value + '_BANNER'));

/** 改动后使用明确保存的顺序, 包括商家选择保留的停用卡片. */
function storeCarousel(rows) {
    const page = homeTab.value;
    landing.value.campaigns = landing.value.campaigns.filter((item) => item.page !== page && item.page !== page + '_PRIMARY');
    landing.value.campaigns.push(...rows.map(({builtIn, label, ...item}, index) => ({
        ...item, page: index === 0 ? page + '_PRIMARY' : page,
    })));
    if (!landing.value.managedCarousels.includes(page)) landing.value.managedCarousels.push(page);
}

/** 只在同一轮播区调整显示顺序. */
function moveCampaign(index, step) {
    const rows = [...campaignRows.value];
    rows.splice(index + step, 0, rows.splice(index, 1)[0]);
    storeCarousel(rows);
}

/** 恢复单个固定区域的默认内容. */
function resetSection(page) {
    landing.value.campaigns = landing.value.campaigns.filter((item) => item.page !== page);
}

/** 删除当前槽位, 灵感主图删除后恢复内置素材. */
function removeCampaign(index) {
    if (homeTab.value === 'INSPIRATION') resetSection('INSPIRATION');
    else storeCarousel(campaignRows.value.filter((_item, position) => position !== index));
}

/** 启用或停用当前卡片, 不改变其他卡片及原图. */
function toggleCampaign(index, enabled) {
    const row = {...campaignRows.value[index], enabled};
    if (homeTab.value === 'INSPIRATION') replaceSection(row);
    else storeCarousel(campaignRows.value.map((item, position) => position === index ? row : item));
}

/** 列表和发布表单沿用同一套受支持的导航目标. */
function targetName(item) {
    const name = campaignTargets[item.page]?.find((target) => target.value === item.action)?.label;
    const linked = (item.action === 'post' ? posts.value : choices.value).find((row) => row.id === item.id);
    return [name, linked?.name].filter(Boolean).join(' · ');
}

const canApplyCampaign = computed(() => {
    const row = campaignDraft.value;
    return row?.photo && row?.title && row.action
        && (!['goods', 'template', 'post'].includes(row.action) || row.id != null || !row.enabled);
});

/** 编辑副本, 取消时保留运营草稿原值. */
function editCampaign(mode, index = -1) {
    campaignIndex.value = index;
    campaignMode.value = mode;
    const page = mode === 'banner' ? homeTab.value + '_BANNER' : homeTab.value;
    const current = mode === 'banner' ? banner.value : campaignRows.value[index];
    campaignDraft.value = {
        title: '', secondLine: '', subtitle: '', photo: '', id: null, enabled: true, side: false, alignment: 'LEFT',
        ...current, page, action: current?.action || campaignTargets[page][0].value,
    };
    previewPage.value = homeTab.value;
    campaignVisible.value = true;
    nextTick(() => campaignEditor.value?.scrollIntoView({block:'nearest', behavior:'smooth'}));
}

/** 固定区域单独保留一个配置. */
function replaceSection({builtIn, label, ...item}) {
    resetSection(item.page);
    landing.value.campaigns.push(item);
}

/** 先更新本页状态供预览, 再由操作者单独保存或发布. */
function applyCampaign() {
    if (!canApplyCampaign.value || editingBusy.value) return;
    const row = {...campaignDraft.value};
    if (campaignMode.value === 'carousel') {
        const rows = [...campaignRows.value];
        if (campaignIndex.value < 0) rows.push(row);
        else rows[campaignIndex.value] = row;
        storeCarousel(rows);
    } else {
        replaceSection(row);
    }
    campaignVisible.value = false;
}

/** 打开同一素材库, 仅提供已登记的本店图片. */
function openPicker(target, index = 0) {
    if (!canEdit.value || editingBusy.value) return;
    pickerTarget.value = target;
    pickerIndex.value = index;
    assetType.value = '';
    assetKeyword.value = '';
    pickerVisible.value = true;
    loadAssets();
}

const pickerChoices = computed(() => Array.from(new Map(assets.value.filter(
    (row) => row.selectable && !['MODEL', 'VIDEO'].includes(row.category) && safeAsset(row.url)
).map((row) => [row.url, row])).values()));

/** 选图仅替换当前草稿槽位. */
function takeImage(url) {
    if (pickerTarget.value === 'logo') landing.value.logoUrl = url;
    else if (pickerTarget.value === 'hero') updateHero(url);
    else if (pickerTarget.value === 'campaign' && campaignDraft.value) campaignDraft.value.photo = url;
    else if (pickerTarget.value === 'album') updateAlbum(pickerIndex.value, url);
    pickerVisible.value = false;
}

/** 移除主推图时同步清除该图的跳转. */
function updateHero(url) {
    landing.value.heroUrl = url;
    if (!url) landing.value.heroGoodsId = undefined;
}

/** 既有店铺推荐图保持原顺序和五张上限. */
function updateAlbum(index, url) {
    if (url && !landing.value.carousel.includes(url) && index < 5) landing.value.carousel.splice(index, 1, url);
    else if (!url) landing.value.carousel.splice(index, 1);
}

/** 读取与小程序共享的公开默认素材清单, 加载失败保留真实状态. */
async function loadPreviewDefaults() {
    try {
        const response = await fetch('/static/images/brand/home-content.js', {cache: 'no-store'});
        if (!response.ok) throw new Error('内置素材不可用');
        previewDefaults.value = JSON.parse((await response.text()).replace(/^module\.exports = /, '').trim().replace(/;$/, ''));
        defaultsReady.value = true;
    } catch {
        defaultsError.value = true;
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

const draftRevision = ref(0);
const savedLanding = ref('');
const draftNotice = computed(() => savedLanding.value !== JSON.stringify(landingForm(0)) ? '有未保存修改' : draftRevision.value ? '草稿已保存' : '当前展示已发布内容');

const livePreview = computed(() => {
    const current = landing.value;
    if (!campaignVisible.value || !campaignDraft.value?.photo) return current;
    const row = {...campaignDraft.value, enabled:true};
    if (campaignMode.value !== 'carousel') return {
        ...current, campaigns:[...(current.campaigns || []).filter((item) => item.page !== row.page), row],
    };
    const rows = campaignRows.value.slice();
    const at = campaignIndex.value < 0 ? rows.length : campaignIndex.value;
    rows[at] = row;
    const kept = (current.campaigns || []).filter((item) => ![row.page, row.page + '_PRIMARY'].includes(item.page));
    return {...current, managedCarousels:[...new Set([...(current.managedCarousels || []), row.page])],
        campaigns:kept.concat(rows.map((item, index) => ({...item, page:index === 0 ? row.page + '_PRIMARY' : row.page})))};
});

/** 选择顺序与发布数据一致, 移动后立即反馈到预览. */
function moveRecommendation(index, delta) {
    const key = recommendationKey.value;
    const items = [...landing.value[key]];
    const target = index + delta;
    if (target < 0 || target >= items.length) return;
    [items[index], items[target]] = [items[target], items[index]];
    landing.value[key] = items;
}
const delivery = ref({});
const payment = ref(null);
const paymentLoading = ref(false);
const history = ref([]);
const historySection = ref('LANDING');
const historyLoading = ref(false);
const choices = ref([]);

const assetLabels = {
    GOODS: '商品图片',
    MATERIAL: '材料图片',
    LANDING: '首页图片',
    UPLOAD: '店铺上传图片',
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
            const pinned = new Set([landing.value.heroGoodsId, ...(landing.value.featuredGoods || []),
                ...(landing.value.featuredTemplates || []), ...landing.value.campaigns.map((item) => item.id)]);
            choices.value = Array.from(new Map([...choices.value.filter((item) => pinned.has(item.id)), ...items]
                .map((item) => [item.id, item])).values());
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
            managedCarousels: home.managedCarousels || [],
            featuredGoods: home.featuredGoods || (home.recommendations || []).map((item) => item.id),
            featuredTemplates: home.featuredTemplates || (home.templateRecommendations || []).map((item) => item.id),
        };
        savedLanding.value = JSON.stringify(landingForm(0));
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
        managedCarousels,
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
        managedCarousels,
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
        landing.value = {...landing.value, ...draft, managedCarousels: draft.managedCarousels || []};
        savedLanding.value = JSON.stringify(landingForm(0));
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
        savedLanding.value = JSON.stringify(landingForm(0));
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

// 切换编辑分区时预览对应首页, 预览也可独立切换.
watch(homeTab, (page) => {
    campaignVisible.value = false;
    if (page !== 'BRAND') previewPage.value = page;
});
onMounted(load);
</script>

<style scoped>
.landing-toolbar, .editor-heading {
    display: flex;
    align-items: center;
    justify-content: space-between;
    flex-wrap: wrap;
    gap: 12px;
}
.editor-heading h3 { margin: 0; }
.landing-status { margin-left: 12px; }
.landing-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.landing-actions .el-button + .el-button { margin: 0; }
.landing-layout {
    display: grid;
    grid-template-columns: minmax(0, 1fr) minmax(270px, 382px);
    gap: clamp(16px, 2.4vw, 30px);
    margin-top: 8px;
}
.landing-editor {
    min-width:0;
    min-height:0;
    display:grid;
    grid-template-rows:auto minmax(0,1fr);
}
.landing-scroll {min-height:0; padding:8px 14px 18px 0;}
.landing-sections {padding:0 0 9px;}
@media (min-width: 1041px) and (min-height: 610px) {
    .landing-open,.landing-open > .el-tabs,.landing-workbench {height:100%; min-height:0;}
    .landing-open > .el-tabs {display:flex; flex-direction:column;}
    .landing-open > .el-tabs :deep(> .el-tabs__header) {margin-bottom:10px;}
    .landing-workbench {display:grid; grid-template-columns:minmax(0,1fr) clamp(270px,26vw,382px);
        grid-template-rows:auto minmax(0,1fr); column-gap:20px; row-gap:10px;}
    .landing-layout .preview-pane {grid-column:2; grid-row:1 / 3; align-self:stretch;}
    .landing-editor {grid-column:1; grid-row:2;}
    .landing-toolbar {grid-column:1; grid-row:1; gap:8px;}
    .landing-actions {margin-left:auto;}
    .landing-open > .el-tabs :deep(> .el-tabs__content) {flex:1; min-height:0;}
    .landing-layout {
        display:contents;
        --storefront-preview-height:100%;
    }
    .landing-scroll {overflow:auto; overscroll-behavior:contain; scroll-padding:10px;}
    .landing-scroll :deep(.el-form-item__label) {margin-bottom:4px;}
    .landing-scroll :deep(.el-form-item) {margin-bottom:14px;}
    .landing-toolbar {position:sticky; top:0; z-index:4; background:var(--el-bg-color);}
}
.editor-heading { margin: 20px 0 10px; }
.editor-heading:first-child { margin-top: 0; }
.slide-card {
    display: grid;
    grid-template-columns: 92px minmax(0, 1fr) auto;
    align-items: center;
    gap: 12px;
    padding: 10px 12px;
    margin-bottom: 10px;
    border: 1px solid var(--el-border-color-lighter);
    border-radius: 6px;
}
.slide-card .el-image { width: 92px; aspect-ratio: 1.65; border-radius: 4px; }
.slide-copy { display: grid; gap: 3px; overflow-wrap: anywhere; }
.slide-actions { display: grid; justify-items: end; }
.slide-actions .el-button + .el-button { margin-inline-start: 8px; }
.campaign-text, .picker-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.picker-grid { grid-template-columns: repeat(auto-fill, minmax(115px, 1fr)); max-height: 52vh; overflow-y: auto; }
.picker-grid button {
    display: grid;
    gap: 5px;
    padding: 6px;
    border: 1px solid var(--el-border-color-lighter);
    border-radius: 5px;
    background: var(--el-bg-color);
    color: inherit;
    cursor: pointer;
}
.picker-grid button:hover, .picker-grid button:focus-visible { border-color: var(--el-color-primary); }
.picker-grid img { width: 100%; aspect-ratio: 1; object-fit: contain; background: var(--el-fill-color-light); }
.legacy-gallery { display: grid; gap: 12px; justify-items: start; }
.picker-upload { margin: 0 0 12px; }
.asset-thumb { display: block; width: 60px; height: 52px; border-radius: 6px; }
.delivery-form { max-width: 760px; }
.delivery-fields { display: grid; grid-template-columns: repeat(auto-fit, minmax(150px, 1fr)); gap: 10px; }
.muted { color: var(--el-text-color-secondary); }
.with-gap { margin-left: 8px; }
@media (max-width: 1040px) {
    .landing-layout { grid-template-columns: 1fr; }
    .landing-editor { padding-inline-end: 0; border-inline-end: 0; }
}
@media (max-width: 510px) {
    .slide-card { grid-template-columns: 72px minmax(0, 1fr); }
    .slide-card .el-image { width: 72px; }
    .slide-actions { grid-column: 1 / -1; justify-items: start; }
}
.landing-toolbar {position:sticky; top:0; z-index:5; padding:10px 0; background:#fff; border-bottom:1px solid var(--el-border-color-lighter);}
.campaign-inline {padding:14px; border:1px solid var(--el-border-color); border-radius:8px; margin-top:16px;}
.recommendation-option,.recommendation-order li {display:flex; gap:8px; align-items:center;}
.recommendation-option img {width:27px; height:27px; object-fit:contain;}
.recommendation-option span,.recommendation-order li span {flex:1; overflow:hidden; text-overflow:ellipsis;}
.recommendation-option strong {font-size:12px;}
.recommendation-order {margin:0 0 14px; padding:0; list-style:none;}
.recommendation-order li {padding:3px 0; border-bottom:1px solid var(--el-border-color-lighter);}
</style>
