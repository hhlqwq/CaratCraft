const retouched = new Set([
    'full-strand', 'gourd-pendant', 'pearl-bracelet', 'green-pendant',
]);

/** 只从本项目静态路径或本站来源识别经过确认的原图. */
function referenceName(value, origin) {
    const url = typeof value === 'string' ? value : '';
    const path = origin && url.startsWith(origin + '/static/') ? url.slice(origin.length) : url;
    return /^\/static\/images\/reference-jewelry\/([a-z-]+)\.(?:jpg|webp)$/.exec(path)?.[1];
}

/** 仅为首页和缩略图替换原始参考照片的取景, 商家重新上传的实拍沿用原地址. */
function homePhoto(cover, origin) {
    const url = typeof cover === 'string' ? cover : '';
    const name = referenceName(url, origin);
    if (retouched.has(name)) return '/static/images/brand/editorial-' + name + '.jpg';
    // 旧缩略图带有明显的羽化边框, 改用同编号原始实拍, 不处理商家自有图片.
    if (['baroque-ring', 'center-pearl', 'mixed-beads', 'positioning-beads', 'silver-earrings', 'silver-pendant'].includes(name)) {
        return '/static/images/reference-jewelry/' + name + '.jpg';
    }
    return url;
}

/** 灵感卡使用核过构图的同款近景, 用户上传图始终完整展示. */
function inspirationPhoto(value, origin) {
    const name = referenceName(value, origin);
    if (name === 'positioning-beads' || name === 'silver-pendant') {
        return {cover: '/static/images/brand/editorial-' + name + '.jpg', closeup: true};
    }
    return {cover: homePhoto(value, origin), closeup: false};
}

/** 保留商品原名, 在窄列中优先按材料和款式断行, 避免拆开单珠和绿玉髓等词组. */
function titleParts(name) {
    return String(name || '').split(/(淡水|海水|满串|珍珠|单珠|吊坠|项链|手链|耳饰|戒指|混搭|绿玉髓|巴洛克|银色|金色|多颗珍珠|不同扣头|三珠)/).filter(Boolean);
}

// 款式示意仅用于预置模板的选款入口. 商家改图或改名后仍使用自己发布的内容.
const styleGuides = [
    {cover: 'full-strand', names: ['淡水珍珠满串项链', '钢丝淡水小珠满串'], title: '经典满串', photo: 'style-strand'},
    {cover: 'gourd-pendant', names: ['单珠吊坠项链', 'O 字链单颗吊坠'], title: '单珠吊坠', photo: 'style-drop'},
    {cover: 'mixed-beads', names: ['多珠混搭项链', '多颗珍珠与不同扣头'], title: '三珠混搭', photo: 'style-trio'},
    {cover: 'center-pearl', names: ['淡水满串单珠吊坠项链', '钢丝满串与中央单珠吊坠'], title: '满串吊坠', photo: 'style-center'},
    {cover: 'golden-pendant', names: ['肖邦链三石扣金珠项链', '肖邦链与三钻金珠'], title: '金珠吊坠', photo: 'style-golden'},
    {cover: 'through-chain', names: ['肖邦链双珠项链', '肖邦链直接穿双珠'], title: '双珠穿链', photo: 'style-duo'},
    {cover: 'positioning-beads', names: ['定位珠与隔珠混搭项链', 'O 字链定位珠及隔珠混搭'], title: '金白混搭', photo: 'style-spacer'},
];

/** 保留真实款式编号、名称和封面供编辑使用, 区分选款示意与实拍. */
function presentTemplate(item, origin) {
    const cover = typeof item.cover === 'string' ? item.cover : '';
    const known = referenceName(cover, origin);
    const rank = styleGuides.findIndex((style) => style.cover === known);
    const style = styleGuides[rank];
    const illustrated = item.referenceSample === true && !!style && style.names.includes(item.name);
    return {
        ...item, titleParts: titleParts(item.name), shortTitle: illustrated ? style.title : '',
        cardPhoto: illustrated ? '/static/images/brand/' + style.photo + '.jpg' : homePhoto(cover, origin),
        photoNote: illustrated ? '款式示意' : '',
        rank: rank >= 0 && rank < 3 ? rank : 3 + (cover ? 0 : 1),
    };
}

/** 仅在公开可用的款式内应用运营排序, 其余维持代表结构顺序. */
function featuredTemplates(templates, preferred) {
    const rank = new Map(preferred.map((id, index) => [Number(id), index]));
    return templates.slice().sort((left, right) =>
        (rank.get(Number(left.goodsId)) ?? rank.size + left.rank) -
        (rank.get(Number(right.goodsId)) ?? rank.size + right.rank)).slice(0, 3);
}

/** 预览与商城只使用当前在售列表中的推荐商品, 无图跳过, 相同编号仅展示一次. */
function shopSelection(goods, preferred) {
    const byId = new Map(goods.map((row) => [Number(row.id), row]));
    const used = new Set();
    const selected = [];
    for (const row of preferred.map((id) => byId.get(Number(id))).concat(goods)) {
        if (!row || !(row.primaryPicUrl || row.listPicUrl || row.photo) || used.has(Number(row.id))) continue;
        selected.push(row);
        used.add(Number(row.id));
        if (selected.length === 3) break;
    }
    return selected;
}

/** 兼容历史照片地址, 管理端预览和小程序沿用相同的公开图片范围. */
function publicPictures(images, origin, normalize) {
    return (Array.isArray(images) ? images : [])
        .filter((url) => typeof url === 'string' && (/^https:\/\//i.test(url) ||
            /^\/upload\//.test(url) ||
            /^\/static\/images\/reference-jewelry\/[a-z0-9-]+\.(?:webp|jpg)$/.test(url) ||
            normalize(url, origin) !== url))
        .map((url) => normalize(url, origin));
}

module.exports = {homePhoto, inspirationPhoto, titleParts, presentTemplate, featuredTemplates, shopSelection, publicPictures};
