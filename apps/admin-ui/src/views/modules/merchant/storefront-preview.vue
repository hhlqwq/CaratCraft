<template>
    <aside class="preview-pane" aria-label="小程序首页实时预览">
        <div class="preview-heading">
            <strong>实时预览</strong>
            <el-select :model-value="page" :disabled="!!focus" aria-label="选择预览首页" @change="emit('update:page', $event)">
                <el-option v-for="(label, key) in pages" :key="key" :value="key" :label="label" />
            </el-select>
        </div>
        <p v-if="failed" class="preview-status" role="status">部分公开内容暂时无法预览。</p>
        <p v-else-if="landing.matchesMiniappWorkspace === false" class="preview-status" role="status">
            当前工作室未设为小程序的默认工作室。预览展示本店运营配置及当前已发布的推荐内容。
        </p>
        <div class="phone">
            <div ref="screen" class="screen">
                <header class="brand-header">
                    <img v-if="landing.logoUrl" :src="landing.logoUrl" alt="" />
                    <i v-else class="pearl-mark" aria-hidden="true" />
                    <strong>{{ landing.name || '珍会玩' }}</strong><span>{{ subtitles[page] }}</span>
                    <span v-if="page === 'SHOP'" class="brand-tools" aria-hidden="true">
                        <img :src="iconPath('search')" alt="" /><img :src="iconPath('cart')" alt="" />
                    </span>
                </header>
                <div v-if="page === 'INSPIRATION'" class="category-rail text-rail">
                    <span>灵感推荐</span><span>定制搭配</span><span>成品佩戴</span><span>收藏夹</span>
                </div>
                <div v-if="current" class="hero" :class="{tall: page === 'DIY', 'inspiration-hero': page === 'INSPIRATION', 'hero-side': current.side && page !== 'INSPIRATION', 'hero-centered': current.alignment === 'CENTER'}">
                    <img :src="current.photo" alt="" />
                    <div class="hero-copy">
                        <div>{{ current.title }}</div><div v-if="current.secondLine">{{ current.secondLine }}</div>
                        <small v-if="current.subtitle">{{ current.subtitle }}</small>
                        <span v-if="current.label" class="pill">{{ current.label }} ›</span>
                    </div>
                    <div v-if="slides.length > 1" class="dots" aria-label="选择轮播图">
                        <button v-for="(row, index) in slides" :key="index" type="button" :aria-label="'第 ' + (index + 1) + ' 张'"
                                :aria-pressed="frame === index" @click="selectFrame(index)"><i /></button>
                    </div>
                </div>
                <div v-if="page === 'DIY'" class="design-actions">
                    <span class="pill">选款设计 ›</span><span class="pill secondary">自由搭配</span>
                </div>
                <div v-if="rail.length" class="category-rail" :style="{gridTemplateColumns: 'repeat(' + rail.length + ', minmax(0, 1fr))'}">
                    <div v-for="[label, path] in rail" :key="label"><img :src="path" alt="" /><span>{{ label }}</span></div>
                </div>
                <div class="content">
                    <section v-for="shelf in shelves" :key="shelf.title">
                        <header v-if="shelf.title" class="shelf-title">
                            <h3>{{ shelf.title }}</h3>
                            <small v-if="shelf.illustrated">款式示意</small>
                            <div v-if="shelf.catalog" class="origin">
                                <b>全部来源</b><span>淡水</span><span>海水</span>
                            </div>
                            <small v-else-if="shelf.link">{{ shelf.link }} ›</small>
                        </header>
                        <div v-if="shelf.banner" class="banner" :class="{'diy-banner': page === 'DIY', 'shop-banner': page === 'SHOP', 'shop-studio': page === 'SHOP' && shelf.banner.photo === '/static/images/brand/design-parts-banner.jpg'}">
                            <img :src="shelf.banner.photo" alt="" />
                            <div class="banner-copy">
                                <h3>{{ shelf.banner.title }}<br v-if="shelf.banner.secondLine" />{{ shelf.banner.secondLine }}</h3>
                                <small v-if="page === 'SHOP'">{{ shelf.banner.subtitle }}</small>
                                <span>{{ shelf.banner.label }} ›</span>
                            </div>
                        </div>
                        <div v-else-if="shelf.items?.length" class="cards" :class="[shelf.style, {'design-shelf':page === 'DIY'}, {'single-feature': shelf.title === '精选设计' && shelf.items.length === 1}]">
                            <article v-for="(item, index) in shelf.items" :key="item.id || item.goodsId || index"
                                     :class="{'lead': shelf.style === 'inspiration' && index === 0 && item.photo}">
                                <div class="thumb" :class="{'style-guide':item.shortTitle || item.closeup}">
                                    <img v-if="item.photo" :src="item.photo" :alt="item.name" />
                                    <span v-else>图片待上传</span>
                                </div>
                                <div class="caption">
                                    <span><span v-for="(word, part) in photos.titleParts(item.shortTitle || item.name)" :key="part" class="jewel-word">{{ word }}</span></span>
                                    <small v-if="shelf.style === 'inspiration'">{{ item.author }} · {{ item.date }}</small>
                                    <small v-if="item.note && !shelf.illustrated && (shelf.style !== 'inspiration' || index === 0)">{{ item.note }}</small>
                                    <span v-if="shelf.style === 'inspiration'" class="preview-like">查看搭配 ›　点赞{{ item.likes > 0 ? ' ' + item.likes : '' }}</span>
                                    <strong v-if="item.price != null">¥{{ item.price }}</strong>
                                </div>
                            </article>
                        </div>
                        <p v-else-if="shelf.empty">{{ shelf.empty }}</p>
                        <div v-if="shelf.catalog && shelf.link" class="catalog-more">{{ shelf.link }} ›</div>
                    </section>
                    <div v-if="page === 'SHOP' && shopPromotions.length" class="promotion">
                        <h3>店铺推荐</h3>
                        <div class="promotion-photos">
                            <img :src="shopPromotions[promotionFrame] || shopPromotions[0]" alt="店铺推荐图" />
                            <div v-if="shopPromotions.length > 1" class="dots" aria-label="选择店铺推荐图片">
                                <button v-for="(photo, index) in shopPromotions" :key="index" type="button"
                                        :aria-label="'第 ' + (index + 1) + ' 张推荐图'" :aria-pressed="promotionFrame === index"
                                        @click="promotionFrame = index"><i /></button>
                            </div>
                        </div>
                    </div>
                    <div v-if="page === 'INSPIRATION'" class="inspiration-footer"><span class="pill secondary">分享我的作品</span></div>
                </div>
            </div>
            <footer class="phone-tabs">
                <button v-for="[key, label, icon] in navigation" :key="key" type="button"
                        :aria-current="key === page ? 'page' : undefined" :disabled="key === 'ACCOUNT'"
                        @click="emit('update:page', key)">
                    <img :src="iconPath(icon + (key === page ? '-active' : ''))" alt="" />{{ label }}
                </button>
            </footer>
        </div>
    </aside>
</template>

<script setup>
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import campaign from 'storefront:campaign';
import photos from 'storefront:photo';
import assets from 'storefront:asset-address';

const props = defineProps({page: String, landing: Object, defaults: Object, focus: String, frameIndex: Number});
const emit = defineEmits(['update:page']);
const pages = {DIY: 'DIY 首页', SHOP: '商城首页', INSPIRATION: '灵感首页'};
const subtitles = {DIY: '珠宝设计工作室', SHOP: '珍珠首饰', INSPIRATION: '珍珠佩戴与搭配'};
const navigation = [['DIY', 'DIY', 'diy'], ['SHOP', '商城', 'shop'], ['INSPIRATION', '灵感', 'inspiration'], ['ACCOUNT', '我的', 'account']];
const frame = ref(0);
const promotionFrame = ref(0);
const goods = ref([]);
const templates = ref([]);
const posts = ref([]);
const promotions = ref([]);
const failed = ref(false);
const screen = ref(null);
let publicRead = 0;
let rotateTimer;
let manualUntil = 0;

/** 使用与小程序相同的当前发布口径及相对资源地址. */
async function publicContent(path, method = 'GET') {
    const response = await fetch('/platform-framework-api/app/' + path, {method, cache: 'no-store'});
    if (!response.ok) throw new Error('公开内容读取失败');
    const value = await response.json();
    if (value.code !== 0) throw new Error('公开内容不可用');
    return value.data;
}

/** 各首页预览复用小程序公开数据, 单项异常不遮住其他模块. */
async function loadPublicContent() {
    const generation = ++publicRead;
    failed.value = false;
    goods.value = [];
    templates.value = [];
    posts.value = [];
    promotions.value = [];
    if (props.landing.matchesMiniappWorkspace !== true) return;
    const results = await Promise.allSettled([
        publicContent('pearl-catalog/list?page=1&limit=20'), publicContent('customization/styles'),
        publicContent('community/list?page=1&limit=20'), publicContent('index/banner', 'POST'),
    ]);
    if (generation !== publicRead) return;
    const [catalog, styles, inspiration, banners] = results.map((item) => item.status === 'fulfilled' ? item.value : null);
    goods.value = catalog?.records || [];
    templates.value = Array.isArray(styles) ? styles : [];
    posts.value = inspiration?.records || [];
    promotions.value = banners?.banner || [];
    failed.value = results.some((item) => item.status === 'rejected');
}

/** 对照正式导航图标配置. */
function iconPath(name) {
    return '/static/images/studio-icons/' + name + '.png';
}

/** 与消费者端共用轮播启用、顺序、数量及素材来源规则. */
function pageSlides(page) {
    return campaign.publicSlides(page, props.landing, window.location.origin, props.defaults);
}

const slides = computed(() => pageSlides(props.page));
const current = computed(() => slides.value[frame.value] || slides.value[0]);
watch(() => props.page, () => { frame.value = 0; });
watch(() => slides.value.length, () => {
    if (frame.value >= slides.value.length) frame.value = 0;
});
/** 编辑具体运营槽时保持手机预览在同一位置. */
watch(() => [props.focus, props.frameIndex, slides.value.length], ([focus, index, length]) => {
    if (!focus) return;
    if (focus === 'carousel' && length) frame.value = Math.min(index < 0 ? length - 1 : index, length - 1);
    nextTick(() => {
        const viewport = screen.value;
        if (!viewport) return;
        const target = viewport.querySelector(focus === 'banner' ? '.banner' : '.hero');
        if (target) viewport.scrollTo({top:target.getBoundingClientRect().top - viewport.getBoundingClientRect().top + viewport.scrollTop, behavior:'smooth'});
    });
});

/** 切换预览图后留下核对素材与文案的时间. */
function selectFrame(index) {
    frame.value = index;
    manualUntil = Date.now() + 8000;
}
const rail = computed(() => {
    if (props.page === 'DIY') return [['我的草稿', 'drafts'], ['尺寸参考', 'ruler'], ['专属咨询', 'headset']]
        .map(([label, icon]) => [label, iconPath(icon)]);
    if (props.page !== 'SHOP') return [];
    return [['全部', iconPath('shop')], ...[['项链', 'necklace'], ['耳饰', 'earrings'], ['手链', 'bracelet'], ['戒指', 'ring']]
        .map(([label, name]) => [label, '/static/images/brand/category-' + name + '.png'])];
});

const templateCards = computed(() => {
    const rows = props.landing.matchesMiniappWorkspace === false
        ? (props.landing.templateRecommendations || []).map((row) => ({...row, goodsId: row.id, cover: row.photo}))
        : templates.value;
    const presented = rows.map((row) => photos.presentTemplate(row, window.location.origin));
    return photos.featuredTemplates(presented, props.landing.featuredTemplates || [])
        .map((row) => ({...row, photo: row.cardPhoto, note: row.photoNote}));
});

const productCards = computed(() => {
    const rows = props.landing.matchesMiniappWorkspace === false ? props.landing.recommendations || [] : goods.value;
    return rows.map((row) => ({
        ...row, photo: photos.homePhoto(row.primaryPicUrl || row.listPicUrl || row.photo, window.location.origin), price: row.retailPrice ?? row.price,
    }));
});
const showcase = computed(() => photos.shopSelection(productCards.value, props.landing.featuredGoods || [])
    .map((item) => ({...item, cover: true})));

const inspiration = computed(() => posts.value.map((row) => {
    let pictures = [];
    try {
        pictures = JSON.parse(row.imagesJson || '[]');
    } catch {
        // 损坏的选图数据保留作品标题.
    }
    const photo = photos.publicPictures(pictures, window.location.origin, assets.currentAssetAddress)[0];
    const author = row.official ? '珍会玩' : row.authorNickname || '珍会玩用户';
    const {cover, closeup} = photos.inspirationPhoto(photo, window.location.origin);
    return {...row, name: row.title, photo: cover, closeup,
        author, date: typeof row.createTime === 'string' ? row.createTime.slice(0, 10) : '', note: row.content};
}));
const shelves = computed(() => {
    if (props.page === 'DIY') return [
        {title: '灵感模板', link: templates.value.length > 3 ? '查看更多' : '', items: templateCards.value,
            style: 'diy-tiles', illustrated: templateCards.value.length > 0 && templateCards.value.every((item) => item.photoNote), empty: '店铺暂未开放项链定制。'},
        {title: '', banner: pageSlides('DIY_BANNER')[0]},
    ].filter((row) => row.title || row.banner);
    if (props.page === 'INSPIRATION') return [{title: '本期灵感', link: '我的分享',
        items: inspiration.value, style: 'inspiration', empty: props.landing.matchesMiniappWorkspace === false
            ? '当前工作室未对外展示，无法预览公开作品' : '这一类作品暂未发布'}];
    const remaining = productCards.value.filter((item) => !showcase.value.some((row) => row.id === item.id));
    return [
        {title: showcase.value.length ? '精选设计' : '在售成品', catalog: true, link: showcase.value.length && remaining.length ? '浏览更多首饰' : '',
            items: showcase.value, style: 'shop-tiles', empty: !productCards.value.length ? '这个品类暂没有在售首饰。' : ''},
        {title: '', banner: pageSlides('SHOP_BANNER')[0]},
        {title: '灵感穿搭', link: '更多灵感',
            items: inspiration.value.slice(0, 8).filter((row) => row.official && row.photo)
                .slice(0, 3).map(({note, ...row}) => row), style: 'shop-tiles'},
        {title: showcase.value.length ? '更多成品' : '在售成品', link: '搜索全店', items: remaining, style: 'products'},
    ].filter((row, index) => index === 0 || row.banner || row.items?.length);
});
const shopPromotions = computed(() => {
    if (props.landing.carousel?.length) return props.landing.carousel;
    if (props.landing.heroUrl && !productCards.value.some((row) => Number(row.id) === Number(props.landing.heroGoodsId))) {
        return [props.landing.heroUrl];
    }
    return promotions.value.map((row) => row.imageUrl).filter(Boolean);
});
watch(() => shopPromotions.value.length, () => {
    if (promotionFrame.value >= shopPromotions.value.length) promotionFrame.value = 0;
});

/** 同小程序使用五秒节奏, 保留手动轮播状态. */
watch(() => props.landing.matchesMiniappWorkspace, loadPublicContent, {immediate: true});
onMounted(() => {
    rotateTimer = window.setInterval(() => {
        if (!props.focus && Date.now() >= manualUntil && slides.value.length > 1) {
            frame.value = (frame.value + 1) % slides.value.length;
        }
    }, 5000);
});
onBeforeUnmount(() => {
    publicRead++;
    window.clearInterval(rotateTimer);
});
</script>

<style scoped>
.preview-pane { min-width: 0; min-height: 0; max-height: var(--storefront-preview-height, none); display: flex; flex-direction: column; }
.preview-heading { display: flex; justify-content: space-between; align-items: center; gap: 12px; margin-bottom: 10px; }
.preview-heading .el-select { max-width: 140px; }
.preview-status { font-size: 14px; color: #86532f; }
.phone { flex:1; min-height: 0; display: flex; flex-direction: column; overflow: hidden; border: 1px solid #e4d7cb; border-radius: 23px; background: #f9f5ef; color: #3f281b; container-type: inline-size; }
.screen { flex:1; min-height:0; height:clamp(230px,calc(199cqw - 54px),670px); overflow: auto; overscroll-behavior: contain; scrollbar-width: thin; }
.phone-tabs { flex: none; }
.phone h3, .brand-header strong, .hero-copy > div { margin: 0; font-family: 'Songti SC', STSong, serif; font-weight: 700; }
.brand-header { position: sticky; top: 0; z-index: 3; display: flex; align-items: center; gap: 8px; padding: 11px 13px; background: #fbf6ef; }
.brand-header strong { font-size: 22px; }
.brand-header span { font-size: 11px; color: #715d50; }
.brand-header img { width: 23px; height: 23px; object-fit: contain; }
.pearl-mark { width: 16px; height: 16px; border: 1px solid #b78b69; border-radius: 50%; }
.brand-tools { margin-inline-start: auto; display: flex; gap: 8px; }
.brand-tools img { width: 16px; height: 16px; }
.hero, .banner { position: relative; overflow: hidden; background: #efe2d3; }
.hero { height: clamp(174px, 53cqw, 330px); }
.hero.tall { height: clamp(202px, 56cqw, 351px); }
.hero.inspiration-hero { height: clamp(190px, 57cqw, 315px); }
.hero > img, .banner > img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.hero-side {display:flex; align-items:center; background:#f2e5d9;}
.hero-side > img {inset:0 0 0 auto; width:57%; object-fit:contain;}
.hero-side .hero-copy {width:43%; padding:0 8px 12px 13px;}
.hero-side .hero-copy > div {font-size:clamp(16px,5cqw,23px);}
.hero-centered .hero-copy {text-align:center;}
.inspiration-hero::after { content: ''; position: absolute; inset: 0; background: linear-gradient(90deg, #fbf1e6ee, #fbf1e684 36%, transparent 71%); }
.hero-copy, .banner-copy { position: relative; z-index: 1; padding: 16px 18px; }
.hero-copy {max-width:calc(55% + 36px);}
.hero-copy > div { font-size: clamp(20px, 5.7cqw, 33px); line-height: 1.15; }
.tall .hero-copy > div, .inspiration-hero .hero-copy > div { font-size: clamp(24px, 6.5cqw, 38px); }
.hero-copy small, .banner-copy small { display: block; font-size: 14px; margin: 8px 0; color: #5b4235; }
.pill { display: inline-block; padding: 7px 14px; border-radius: 22px; background: #5b3a2e; color: #fffaf4; font-size: 14px; }
.pill.secondary { background: #f8f0e7; color: #60402e; border: 1px solid #d5bfae; }
.dots { position: absolute; z-index: 2; left: 50%; bottom: 0; display: flex; transform: translateX(-50%); }
.dots button { width: 32px; height: 30px; border: 0; background: none; padding: 0; cursor: pointer; }
.dots i { display: inline-block; width: 5px; height: 5px; border-radius: 5px; background: #b79880; }
.dots [aria-pressed=true] i { width: 15px; background: #67442f; }
.design-actions { display: grid; grid-template-columns: 1.24fr 1fr; gap: 8px; padding: 4px 13px; text-align: center; background: #f8f0e7; }
.category-rail { display: grid; text-align: center; padding: 7px 8px; border-bottom: 1px solid #eee2d5; font-size: 14px; color: #71584a; }
.category-rail img { display: block; margin: 0 auto 4px; width: 30px; height: 30px; object-fit: contain; }
.text-rail { grid-template-columns: repeat(4, 1fr); padding: 12px 8px; }
.text-rail span:first-child { color: #603915; text-decoration: underline; text-underline-offset: 5px; font-weight: 700; }
.content { padding: 0 12px 12px; }
.content section, .promotion { margin-top: 15px; }
.content h3 { font-size: 20px; }
.shelf-title { display: flex; justify-content: space-between; align-items: center; margin-bottom: 7px; }
.origin {display:flex; gap:10px; align-items:center; color:#71584a; font-size:14px;}
.origin b {padding:5px 9px; border-radius:18px; color:#673917; background:#f1e0cf;}
.catalog-more {padding:12px 0; text-align:center; color:#765033; font-size:15px;}
.cards { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px 8px; }
.design-shelf article:only-child {grid-column:1/-1; display:grid; grid-template-columns:46% 1fr; align-items:center; gap:15px;}
.cards.design-shelf, .cards.shop-tiles, .cards.products, .cards.inspiration { grid-template-columns: repeat(2, minmax(0, 1fr)); }
.thumb { display: grid; place-items: center; height: 27cqw; border-radius: 7px; overflow: hidden; background: #eedfd0; font-size: 11px; }
.thumb.style-guide img {object-fit:cover;}
.thumb img { width: 100%; height: 100%; object-fit: contain; }

.cards.single-feature {grid-template-columns:minmax(0,1fr);}
.cards.single-feature .thumb {height:60cqw;}
.diy-tiles .thumb { height: min(44cqw, 244px); }
@container (min-width:300px) {
    .cards.design-shelf:has(article:nth-child(3)) {grid-template-columns:repeat(3,minmax(0,1fr));}
    .design-shelf:has(article:nth-child(3)) .thumb {height:25cqw;}
}
@container (min-width:375px) {
    .cards.shop-tiles:has(article:nth-child(3):last-child) {grid-template-columns:repeat(3,minmax(0,1fr));}
    .shop-tiles:has(article:nth-child(3):last-child) .thumb {height:29cqw;}
}
.shop-tiles .thumb, .products .thumb, .inspiration .thumb { height: 44cqw; }
.inspiration .lead { grid-column: 1 / -1; display:grid; grid-template-columns:48% minmax(0,1fr); gap:14px; align-items:center; background:linear-gradient(110deg,#f1e4d6,#fffaf4); border-radius:14px; padding-right:10px; }
.inspiration .lead .thumb { height:100%; min-height:clamp(170px,48cqw,260px); }
.inspiration .lead .caption { padding:0; font-size:18px; }
.caption { display: grid; gap: 3px; padding: 4px 0; font-size: 14px; color: #503223; }
.jewel-word {display:inline-block; max-width:100%; overflow-wrap:anywhere;}
.caption small { color: #715d50; }
.inspiration .caption small {
    display: -webkit-box;
    overflow: hidden;
    -webkit-box-orient: vertical;
    -webkit-line-clamp: 2;
}
.banner { border-radius: 9px; min-height: 116px; }
.banner-copy { width: 56%; padding: 12px; }
.diy-banner .banner-copy { width: 44%; }
.shop-banner {display:grid; grid-template-columns:1fr; border-radius:15px; padding:0;}
.shop-banner > img {position:static; display:block; height:38cqw; min-height:115px; object-fit:cover;}
.shop-banner .banner-copy {width:auto; padding:14px 16px;}
.shop-banner .banner-copy small {font-size:14px;}
.shop-banner .banner-copy span {font-size:15px; line-height:1.4;}
.shop-studio {align-items:center; min-height:clamp(146px,41cqw,258px);}
.shop-studio > img {position:absolute; height:100%;}
.shop-studio .banner-copy {display:grid; justify-items:start; align-self:stretch; align-content:center; width:56%; background:linear-gradient(90deg,#fff4e8df,#fff4e800);}
.shop-studio .banner-copy span {display:inline-block; background:#5b3726; border-radius:20px; padding:8px 12px; color:white;}
.banner-copy span { display: block; font-size: 11px; margin-top: 7px; color: #724526; }
.promotion img { display: block; width: 100%; height: 61cqw; object-fit: contain; background: #f0e7de; border-radius: 7px; }
.promotion-photos { position: relative; }
.preview-like {display:block; margin-top:6px; color:#805024; font-size:13px;}
.inspiration-footer { padding: 18px 0 0; text-align: center; }
.phone-tabs { display: grid; grid-template-columns: repeat(4, 1fr); border-top: 1px solid #eee2d5; background: #faf7f0; }
.phone-tabs button { padding: 7px 0 9px; border: 0; background: none; color: #5b4235; font-size: 11px; cursor: pointer; }
.phone-tabs button[aria-current] { color: #9b6029; font-weight: 700; }
.phone-tabs img { display: block; width: 22px; height: 22px; margin: 0 auto 2px; }
</style>
