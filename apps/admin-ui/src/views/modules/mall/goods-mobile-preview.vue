<template>
    <div class="phone-preview" aria-label="小程序商品详情">
        <div class="phone-screen">
            <el-carousel v-if="photos.length > 1" :autoplay="false" height="330px" arrow="always">
                <el-carousel-item v-for="(photo, index) in photos" :key="index">
                    <el-image :src="photo" fit="contain" class="gallery-photo" />
                </el-carousel-item>
            </el-carousel>
            <el-image v-else-if="photos[0]" :src="photos[0]" fit="contain" class="gallery-photo" />
            <div v-else class="gallery-photo no-photo">待上传商品图片</div>
            <div class="phone-body">
                <header>
                    <small v-if="brand">{{ brand }}</small>
                    <h3>{{ goods.name || '请填写商品名称' }}</h3>
                    <p v-if="custom">设计后查看参考估价</p>
                    <strong v-else class="preview-price">¥{{ goods.retailPrice ?? '—' }}</strong>
                    <p v-if="goods.goodsBrief">{{ goods.goodsBrief }}</p>
                </header>
                <button v-if="!custom" class="spec-button" type="button" :aria-expanded="showSpecs"
                    @click="showSpecs = !showSpecs">
                    <span>{{ variableSpecs ? '选择规格与数量' : '选择数量' }}<small v-if="chosenLabel">{{ chosenLabel }}</small></span>
                    <span aria-hidden="true">{{ showSpecs ? '⌃' : '›' }}</span>
                </button>
                <section v-if="showSpecs && !custom" aria-label="规格与数量预览">
                    <template v-for="spec in specGroups" :key="spec.specificationId">
                        <div v-if="spec.valueList.length > 1" class="preview-spec">
                            <strong>{{ spec.name }}</strong>
                            <button v-for="value in spec.valueList" :key="value.id" type="button"
                                :aria-pressed="value.checked" :disabled="value.disabled && !value.checked"
                                @click="selectValue(spec.specificationId, value.id)">{{ value.value }}</button>
                        </div>
                    </template>
                    <div class="preview-fact"><span>{{ product ? (stock ? '有货' : '该规格暂时缺货') : '请选择可用规格' }}</span>
                        <strong>¥{{ product?.retailPrice ?? goods.retailPrice ?? '—' }}</strong></div>
                    <div class="preview-fact"><span>数量</span>
                        <el-input-number v-model="quantity" :min="1" :max="Math.max(1, stock)" :disabled="!stock" size="small" />
                    </div>
                </section>
                <section>
                    <div class="preview-fact"><strong>配送与售后</strong><span>联系客服</span></div>
                    <p v-if="custom">制作安排与费用以商家正式报价为准。</p>
                    <p v-else-if="delivery?.revision > 0">{{ delivery.dispatchDays > 0 ? '预计 ' + delivery.dispatchDays + ' 天内发货' : '发货安排详见店铺说明' }}{{ delivery.description ? ' · ' + delivery.description : '' }}</p>
                </section>
                <section v-if="facts.length || detailHtml || goods.videoUrl">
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
            <img :src="'/static/images/studio-icons/heart.svg'" alt="收藏" />
            <img :src="'/static/images/studio-icons/shop.png'" alt="购物车" />
            <template v-if="custom"><span class="primary">定制这款</span></template>
            <template v-else><span>加入购物车</span><span class="primary">立即购买</span></template>
        </footer>
    </div>
</template>

<script setup>
import {computed, onBeforeUnmount, onMounted, ref} from 'vue';
import {ElCarousel, ElCarouselItem} from 'element-plus';
import {sanitizeHtml} from '@/components/rich-text-editor/index.vue';
import pearlCatalog from 'storefront:pearl-catalog';
import sku from 'storefront:goods-sku';
import address from 'storefront:asset-address';

const props = defineProps({form: {type: Object, required: true}, specs: Array, brand: String, attributes: Array});
const goods = computed(() => props.form.goods);
const published = ref(null);
const delivery = ref(null);
const questions = ref(null);
const related = ref([]);
const showSpecs = ref(false);
const picked = ref({});
const quantity = ref(1);
const requests = new AbortController();
const custom = computed(() => published.value?.purchaseMode === 'CUSTOM');
const isPublished = computed(() => Number(goods.value.id) > 0 && Number(goods.value.isOnSale) === 1);
const publicLoading = ref(false);
const liveMessage = computed(() => !isPublished.value ? '发布后可查看公开内容。'
    : publicLoading.value ? '正在读取公开内容。' : '当前入口暂时无法取得这项公开内容。');
const photos = computed(() => {
    const gallery = props.form.gallery.map(({imgUrl}) => imgUrl).filter(Boolean);
    return (gallery.length ? gallery : [goods.value.primaryPicUrl || goods.value.listPicUrl].filter(Boolean)).map(asset);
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
.phone-preview {display:flex;flex-direction:column;height:min(68dvh,680px);min-height:240px;overflow:hidden;background:#f9f5ef;color:#40291f;border:1px solid #e5d9cc;border-radius:10px;}
.phone-screen {min-height:0;overflow:auto;overscroll-behavior:contain;}
.gallery-photo {display:block;width:100%;height:330px;background:#efe7df;}
.no-photo {display:grid;place-items:center;color:#6f584a;}
.phone-body {padding:14px 16px;}
.phone-body header,.phone-body section {padding:12px 0;border-bottom:1px solid #e8ded5;}
.phone-body h3,.phone-body h4 {margin:3px 0 8px;}
.phone-body p {overflow-wrap:anywhere;margin:6px 0;color:#6f584a;line-height:1.5;}
.preview-price {font-size:21px;color:#5b3a2e;}
.preview-fact,.spec-button {display:flex;gap:10px;align-items:center;justify-content:space-between;}
.preview-fact {padding:6px 0;overflow-wrap:anywhere;}
.spec-button {min-height:44px;width:100%;padding:8px 0;border:0;border-bottom:1px solid #e8ded5;background:transparent;color:inherit;font:inherit;text-align:left;cursor:pointer;}
.spec-button small {display:block;margin-top:4px;}
.preview-spec {display:flex;gap:6px;align-items:center;flex-wrap:wrap;margin-bottom:7px;}
.preview-spec button {padding:6px;border:1px solid #dfd1c5;border-radius:5px;background:#fffaf4;color:inherit;}
.preview-spec button[aria-pressed=true] {border-color:#905722;}
.preview-spec button:disabled {opacity:.5;}
.phone-body video,.editorial :deep(img) {max-width:100%;height:auto;}
.editorial {overflow-wrap:anywhere;}
.editorial :deep(table) {display:block;max-width:100%;overflow:auto;}
.review-photos {display:flex;gap:5px;flex-wrap:wrap;}
.review-photos img {width:54px;height:54px;object-fit:cover;}
.preview-answer {padding-top:6px;}
.preview-related {display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:8px;}
.preview-related .el-image {width:100%;height:110px;background:#efe7df;}
.preview-dock {display:flex;gap:6px;align-items:center;flex:none;background:#fffaf4;border-top:1px solid #e8ded5;padding:8px;}
.preview-dock img {width:20px;height:20px;}
.preview-dock span {flex:1;text-align:center;border:1px solid #b59278;border-radius:6px;padding:8px 2px;}
.preview-dock .primary {background:#5b3a2e;color:#fff;}
</style>
