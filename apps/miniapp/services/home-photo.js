const retouched = new Set([
    'baroque-ring', 'center-pearl', 'full-strand', 'gourd-pendant',
    'green-pendant', 'mixed-beads', 'pearl-bracelet', 'positioning-beads', 'silver-earrings', 'silver-pendant',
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
    return retouched.has(name) ? '/static/images/brand/editorial-' + name + '.jpg' : url;
}

/** 设计模板沿用同编号实拍, 品牌页优先展示三类代表结构. */
function presentTemplate(item, origin) {
    const names = ['full-strand', 'gourd-pendant', 'mixed-beads'];
    const notes = ['连续串珠', '链式单珠吊坠', '珍珠与金属隔珠'];
    const cover = typeof item.cover === 'string' ? item.cover : '';
    const rank = names.indexOf(referenceName(cover, origin));
    return {...item, cardPhoto: homePhoto(cover, origin), photoNote: notes[rank] || '',
        rank: rank >= 0 ? rank : names.length + (cover ? 0 : 1)};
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

module.exports = {homePhoto, presentTemplate, featuredTemplates, shopSelection, publicPictures};
