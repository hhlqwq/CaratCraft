<template>
    <div class="phone-preview" aria-label="小程序商品详情">
        <header class="phone-navigation"><span aria-hidden="true">‹</span><span>商品详情</span><span class="phone-menu" aria-hidden="true">···　◉</span></header>
        <div class="phone-screen">
            <el-carousel v-if="photos.length > 1" :autoplay="false" height="auto" arrow="always" class="gallery-carousel">
                <el-carousel-item v-for="(photo, index) in photos" :key="index">
                    <el-image :src="photo" fit="contain" class="gallery-photo" />
                </el-carousel-item>
            </el-carousel>
            <el-image v-else-if="photos[0]" :src="photos[0]" fit="contain" class="gallery-photo" />
            <div v-else class="gallery-photo no-photo">待上传商品图片</div>
            <div class="phone-body">
                <header class="product-intro">
                    <small v-if="brand">{{ brand }}</small>
                    <h3>{{ goods.name || '请填写商品名称' }}</h3>
                    <div v-if="custom" class="template-note">设计后查看参考估价</div>
                    <strong v-else class="preview-price">¥{{ goods.retailPrice ?? '—' }}</strong>
                    <p v-if="goods.goodsBrief">{{ goods.goodsBrief }}</p>
                </header>
                <section v-if="!custom && !variableSpecs" ref="inlineQuantity" class="inline-quantity">
                    <div class="preview-fact"><span>数量</span>
                        <div class="preview-stepper">
                            <button type="button" aria-label="减少数量" :disabled="quantity <= 1" @click="quantity--">−</button>
                            <span>{{ quantity }}</span>
                            <button type="button" aria-label="增加数量" :disabled="!stock || quantity >= stock" @click="quantity++">+</button>
                        </div>
                    </div>
                    <div class="preview-fact variant-total"><strong>小计</strong><strong>{{ totalPrice === null ? '暂时缺货' : '¥' + totalPrice }}</strong></div>
                </section>
                <button v-else-if="!custom" class="spec-button" type="button" :aria-expanded="showSpecs"
                    @click="showSpecs = !showSpecs">
                    <span>选择规格与数量<small v-if="chosenLabel">{{ chosenLabel }}</small></span>
                    <span aria-hidden="true">{{ showSpecs ? '⌃' : '›' }}</span>
                </button>
                <section class="delivery" aria-label="配送与售后">
                    <div class="preview-fact"><strong>配送与售后</strong><span>联系客服 ›</span></div>
                    <p v-if="custom">制作安排与费用以商家正式报价为准。</p>
                    <p v-else-if="delivery?.revision > 0">{{ delivery.dispatchDays > 0 ? '预计 ' + delivery.dispatchDays + ' 天内发货' : '发货安排详见店铺说明' }}{{ delivery.description ? ' · ' + delivery.description : '' }}</p>
                </section>
                <div v-if="showSpecs && variableSpecs && !custom" class="preview-backdrop" @click="showSpecs = false"></div>
                <section v-if="showSpecs && variableSpecs && !custom" class="preview-sheet" aria-label="规格与数量预览">
                    <header class="preview-fact"><h4>{{ variableSpecs ? '选择规格' : '选择数量' }}</h4>
                        <button class="preview-close" type="button" @click="showSpecs = false">关闭</button>
                    </header>
                    <div class="preview-variant">
                        <el-image v-if="photos[0]" :src="photos[0]" fit="contain" />
                        <div><strong>{{ goods.name }}</strong><p>{{ product ? (stock ? '有货' : '该规格暂时缺货') : '请选择可用规格' }}</p></div>
                    </div>
                    <div class="variant-scroll">
                    <template v-for="spec in specGroups" :key="spec.specificationId">
                        <div v-if="spec.valueList.length > 1" class="preview-spec">
                            <strong>{{ spec.name }}</strong>
                            <button v-for="value in spec.valueList" :key="value.id" type="button"
                                :aria-pressed="value.checked" :disabled="value.disabled && !value.checked"
                                @click="selectValue(spec.specificationId, value.id)">{{ value.value }}</button>
                        </div>
                    </template>
                    <div class="preview-fact"><span>数量</span>
                        <div class="preview-stepper">
                            <button type="button" aria-label="减少数量" :disabled="quantity <= 1" @click="quantity--">−</button>
                            <span>{{ quantity }}</span>
                            <button type="button" aria-label="增加数量" :disabled="!stock || quantity >= stock" @click="quantity++">+</button>
                        </div>
                    </div>
                    </div>
                    <div class="preview-fact variant-total"><strong>合计</strong><strong>{{ totalPrice === null ? '—' : '¥' + totalPrice }}</strong></div>
                    <div class="preview-actions"><span>加入购物车</span><span class="primary">立即购买</span></div>
                </section>
                <section v-if="facts.length || detailHtml || goods.videoUrl" class="preview-editorial">
                    <h4>首饰详情</h4>
                    <div v-for="(item, index) in facts" :key="index" class="preview-fact"><span>{{ item.name }}</span><span>{{ item.value }}</span></div>
                    <video v-if="goods.videoUrl" :src="asset(goods.videoUrl)" :poster="asset(goods.primaryPicUrl) || undefined" controls preload="none" />
                    <div v-if="detailHtml" class="editorial" v-html="detailHtml"></div>
                </section>
                <section>
                    <h4>评价{{ published?.comment?.count > 0 ? ' · ' + published.comment.count : '' }}</h4>
                    <template v-if="published?.comment?.count && published.comment.data">
                        <div class="preview-fact"><strong>{{ published.comment.data.nickname }}</strong><small>{{ published.comment.data.addTime }}</small></div>
                        <p>{{ published.comment.data.content }}</p>
                        <p v-if="published.comment.data.staffReply">商家回复 · {{ published.comment.data.staffReply }}</p>
                        <div class="review-photos"><img v-for="photo in published.comment.data.picList || []" :key="photo.id"
                            :src="asset(photo.picUrl)" alt="评价图片" loading="lazy" /></div>
                    </template>
                    <p v-else>{{ published ? '这件首饰还没有评价。' : liveMessage }}</p>
                </section>
                <section>
                    <h4>商品问答{{ questions?.total > 0 ? ' · ' + questions.total : '' }}</h4>
                    <div v-for="item in questions?.records || []" :key="item.id" class="preview-answer">
                        <strong>{{ item.question }}</strong><p>商家回复 · {{ item.answer }}</p>
                    </div>
                    <p v-if="!questions?.records?.length">{{ questions ? '还没有顾客提问。' : liveMessage }}</p>
                </section>
                <section v-if="published?.issue?.length">
                    <h4>常见问题</h4>
                    <div v-for="item in published.issue" :key="item.id" class="preview-answer">
                        <strong>{{ item.question }}</strong><p>{{ item.answer }}</p>
                    </div>
                </section>
                <section v-if="related.length">
                    <h4>你可能也喜欢</h4>
                    <div class="preview-related">
                        <article v-for="row in related" :key="row.id">
                            <el-image :src="asset(row.primaryPicUrl || row.listPicUrl)" fit="contain" />
                            <p>{{ row.name }}</p><strong>¥{{ row.retailPrice }}</strong>
                        </article>
                    </div>
                </section>
            </div>
        </div>
        <footer class="preview-dock" aria-label="仅预览购买栏">
            <div class="phone-icon"><img :src="'/static/images/studio-icons/heart.svg'" alt="" /><span>收藏</span></div>
            <div class="phone-icon"><img :src="'/static/images/studio-icons/shop.png'" alt="" /><span>购物车</span></div>
            <template v-if="custom"><span class="primary">定制这款</span></template>
            <template v-else><button type="button" @click="previewChoice">加入购物车</button><button type="button" class="primary" @click="previewChoice">立即购买</button></template>
        </footer>
    </div>
</template>

<script setup>
import {computed, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {ElCarousel, ElCarouselItem} from 'element-plus';
import {sanitizeHtml} from '@/components/rich-text-editor/index.vue';
import pearlCatalog from 'storefront:pearl-catalog';
import photo from 'storefront:photo';
import sku from 'storefront:goods-sku';
import address from 'storefront:asset-address';

const props = defineProps({form: {type: Object, required: true}, specs: Array, brand: String, attributes: Array});
const goods = computed(() => props.form.goods);
const published = ref(null);
const delivery = ref(null);
const questions = ref(null);
const related = ref([]);
const showSpecs = ref(false);
const inlineQuantity = ref(null);

/** 多规格展示选项, 唯一规格直接定位页内数量, 预览不发起购买. */
function previewChoice() {
    if (variableSpecs.value) showSpecs.value = true;
    else inlineQuantity.value?.scrollIntoView({block: 'nearest', behavior: 'smooth'});
}
const picked = ref({});
const quantity = ref(1);
const requests = new AbortController();
const custom = computed(() => (goods.value.id && props.form.purchaseMode) === 'CUSTOM' || published.value?.purchaseMode === 'CUSTOM');
const isPublished = computed(() => Number(goods.value.id) > 0 && Number(goods.value.isOnSale) === 1);
const publicLoading = ref(false);
const liveMessage = computed(() => !isPublished.value ? '发布后可查看公开内容。'
    : publicLoading.value ? '正在读取公开内容。' : '当前入口暂时无法取得这项公开内容。');
const photos = computed(() => {
    const gallery = props.form.gallery.map(({imgUrl}) => imgUrl).filter(Boolean);
    return (gallery.length ? gallery : [goods.value.primaryPicUrl || goods.value.listPicUrl].filter(Boolean)).map((url) => asset(photo.homePhoto(url, window.location.origin)));
});
const facts = computed(() => pearlCatalog.parameters(goods.value).concat(props.form.attributes
    .filter((row) => row.value)
    .map((row) => ({name: props.attributes?.find((item) => String(item.id) === String(row.attributeId))?.name, value: row.value}))
    .filter((row) => row.name)));
const detailHtml = computed(() => sanitizeHtml(address.currentImageSources(goods.value.goodsDesc, window.location.origin)));
const groups = computed(() => (props.specs || []).map((spec) => ({
    specificationId: spec.specificationId,
    name: spec.specificationName,
    valueList: spec.values.map(({value}, index) => {
        const id = spec.specificationId + '-' + index;
        return {id, value, checked: spec.values.length === 1 || picked.value[spec.specificationId] === id};
    }),
})));
const variantIndex = computed(() => sku.prepare(props.form.skuList, groups.value));
const specGroups = computed(() => sku.updateAvailability(groups.value, variantIndex.value));
const product = computed(() => sku.findProduct(variantIndex.value, sku.selections(groups.value)));
const stock = computed(() => sku.availableStock(product.value));
// 商家编辑库存时同步纠正预览中已选数量.
watch(stock, (available) => {
    quantity.value = Math.max(1, Math.min(available || 1, quantity.value));
});
const totalPrice = computed(() => stock.value > 0 ? (Math.round(Number(product.value.retailPrice) * 100) * quantity.value / 100).toFixed(2) : null);
const variableSpecs = computed(() => groups.value.some((group) => group.valueList.length > 1));
const chosenLabel = computed(() => groups.value.filter((group) => group.valueList.length > 1)
    .flatMap((group) => group.valueList.filter((value) => value.checked).map((value) => value.value)).join(' · '));

/** 复用小程序旧站内资源的迁移规则, 对外部地址保留原样. */
function asset(url) {
    return address.currentAssetAddress(url || '', window.location.origin);
}

/** 和小程序一样按已选规格核对可用组合, 仅更新预览内选择. */
function selectValue(group, id) {
    picked.value = {...picked.value, [group]: picked.value[group] === id ? '' : id};
    quantity.value = 1;
}

/** 只读取正式小程序公开的数据, 草稿内容来自编辑表单. */
async function publicData(resource, query = '', method = 'GET') {
    try {
        const reply = await fetch('/platform-framework-api/app/' + resource + query,
            {method, credentials: 'omit', signal: requests.signal});
        if (!reply.ok) return null;
        const body = await reply.json();
        return body.code === 0 ? body.data : null;
    } catch {
        return null;
    }
}

/** 加载已发布的配送、评价和问答, 请求失败仍保留当前草稿预览. */
onMounted(async () => {
    publicData('merchant/storefront').then((data) => {delivery.value = data?.delivery;});
    const id = Number(goods.value.id);
    if (!Number.isSafeInteger(id) || !isPublished.value) return;
    publicLoading.value = true;
    await Promise.all([
        publicData('goods/detail', '?id=' + id, 'POST').then((data) => {published.value = data;}),
        publicData('goods/questions', '?goodsId=' + id + '&page=1').then((data) => {questions.value = data;}),
        publicData('goods/related', '?id=' + id, 'POST').then((data) => {related.value = (data?.goodsList || []).filter((row) => Number(row.id) !== id);}),
    ]);
    publicLoading.value = false;
});
onBeforeUnmount(() => requests.abort());
</script>

<style scoped>
.inline-quantity {display:grid; gap:10px; padding:12px 0;}
.phone-preview {position:relative; display:flex; flex-direction:column; width:100%; height:clamp(400px,calc(100dvh - 204px),780px);
    overflow:hidden; background:#f9f5ef; color:#40291f; border:1px solid #e4d6ca; border-radius:23px;}
.phone-navigation {display:grid; grid-template-columns:1fr 1fr 1fr; gap:6px; align-items:center; min-height:44px;
    padding:0 13px; text-align:center; background:#fffaf4; font-size:14px; font-weight:650;}
.phone-navigation span:first-child {text-align:left; font-size:24px;}
.phone-navigation .phone-menu {justify-self:end; border:1px solid #e5d8cc; border-radius:14px; padding:2px 6px;}
.phone-screen {flex:1; min-height:0; overflow:auto; overscroll-behavior:contain; scrollbar-width:thin;}
.gallery-photo {display:block; width:100%; height:auto; aspect-ratio:1.05; background:#f2e9de;}
.gallery-carousel :deep(.el-carousel__container) {aspect-ratio:1.05;}
.gallery-carousel :deep(.el-carousel__item) {height:100%;}
.no-photo {display:grid; place-items:center; color:#6f584a;}
.phone-body {padding:0 17px 20px;}
.product-intro {padding:22px 0 19px;}
.product-intro h3 {font:700 clamp(23px,2.5vw,29px)/1.24 "Songti SC", STSong, serif; margin:6px 0 9px;}
.product-intro small,.template-note {color:#76533c; font-size:14px;}
.phone-body section {padding:17px 0; border-bottom:1px solid #e8ded5;}
.phone-body h4 {font-size:19px; margin:0 0 8px;}
.phone-body p {overflow-wrap:anywhere; margin:6px 0; color:#6f584a; font-size:14px; line-height:1.6;}
.preview-price {font-size:24px; color:#5b3a2e; font-variant-numeric:tabular-nums;}
.preview-fact,.spec-button {display:flex; gap:10px; align-items:center; justify-content:space-between;}
.preview-fact {padding:6px 0; overflow-wrap:anywhere; font-size:14px;}
.spec-button {min-height:54px; width:100%; padding:9px 13px; border:0; border-radius:10px; background:#f1e6d9;
    color:inherit; font:inherit; font-weight:650; text-align:left; cursor:pointer;}
.spec-button small {display:block; margin-top:4px; color:#6f584a;}
.preview-backdrop {position:absolute; inset:0; z-index:2; background:#38251d55;}
.phone-body .preview-sheet {position:absolute; z-index:3; inset:auto 0 0; display:flex; flex-direction:column; gap:9px;
    max-height:84%; min-height:0; padding:11px 17px 21px; border:0; border-radius:20px 20px 0 0; background:#fffaf4;}
.preview-close {min-height:44px; padding:0 5px; border:0; background:none; color:#6f4c32; cursor:pointer;}
.preview-variant {display:flex; gap:10px; align-items:center;}
.preview-variant .el-image {width:65px; height:65px; flex:none; border-radius:8px; background:#f2e7dc;}
.variant-scroll {overflow:auto; min-height:58px; flex:1;}
.preview-spec {display:flex; gap:8px; align-items:center; flex-wrap:wrap; padding:8px 0;}
.preview-spec strong {width:100%;}
.preview-spec button {min-height:44px; padding:5px 12px; border:1px solid #dfd1c5; border-radius:20px; background:#fffaf4; color:inherit;}
.preview-spec button[aria-pressed=true] {border-color:#905722; background:#efe2d4;}
.preview-spec button:disabled {opacity:.5;}
.preview-stepper {display:flex; align-items:center; gap:10px; background:#f5ebe0; border-radius:22px;}
.preview-stepper button {width:44px; height:44px; border:0; background:none; color:#5b3a2e; font-size:20px;}
.variant-total {border-top:1px solid #ebdfd4; font-size:16px;}
.preview-actions {display:flex; gap:8px;}
.preview-editorial video,.editorial :deep(img) {max-width:100%; height:auto;}
.editorial {overflow-wrap:anywhere; padding-top:8px;}
.editorial :deep(table) {display:block; max-width:100%; overflow:auto;}
.review-photos {display:flex; gap:7px; flex-wrap:wrap;}
.review-photos img {width:66px; height:66px; object-fit:cover; border-radius:6px;}
.preview-answer {padding-top:7px;}
.preview-related {display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:11px;}
.preview-related .el-image {width:100%; height:auto; aspect-ratio:1; background:#efe7df; border-radius:8px;}
.preview-dock {display:flex; gap:6px; align-items:center; flex:none; background:#fffaf4; border-top:1px solid #e8ded5; padding:8px 10px 14px;}
.phone-icon {display:grid; justify-items:center; padding:0 3px; gap:3px; font-size:12px;}
.preview-dock img {width:20px; height:20px;}
.preview-dock button,.preview-dock > span,.preview-actions > span {display:flex; align-items:center; justify-content:center; flex:1;
    min-height:44px; padding:0 3px; text-align:center; border:1px solid #c8a98c; border-radius:22px; font-size:14px; color:#5b3a2e; background:#fffaf4;}
.preview-dock button {cursor:pointer;}
.preview-dock .primary,.preview-actions .primary {background:#5b3a2e; border-color:#5b3a2e; color:#fffaf4;}
</style>
