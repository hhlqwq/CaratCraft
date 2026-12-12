const baroqueReference = '/static/images/material-reference/baroque-w-carter.jpg';
const derivedParts = new Set(['a2', 'a3', 'a4', 'a5', 'c2', 'cg']);
const modelParts = new Set(['a1', 'c3']);
const photographedCatalogParts = new Set([
    'akoya-white', 'freshwater-white', 'freshwater-purple', 'tahiti-photo', 'o-white', 'chopin-white',
]);
const seedPartPhotos = {
    P45: 'full-strand', P70: 'center-pearl', P95: 'silver-pendant', P82: 'cherry-pendant',
    P105: 'golden-pendant', P110: 'baroque-ring', W45: 'full-strand', CO: 'positioning-beads',
    CS: 'silver-pendant', CG: 'golden-pendant', A1: 'silver-pendant', A2: 'gourd-pendant',
    A3: 'golden-pendant', A4: 'positioning-beads', A5: 'mixed-beads', C1: 'center-pearl',
    C2: 'full-strand', C3: 'green-pendant',
};

/** 仅修正原始预置编号与误用成品照片同时匹配的旧引用, 保留店铺图片. */
function materialPartPhoto(code, url) {
    if (code === 'client-baroque' && url === '/static/images/material-reference/parts/baroque.webp') {
        return baroqueReference;
    }
    if (!code?.startsWith('REF014-')) return url || '';
    const part = code.slice('REF014-'.length);
    const original = seedPartPhotos[part];
    if (original && ['/static/images/reference-jewelry/' + original + '.webp',
        '/static/images/reference-jewelry/' + original + '.jpg'].includes(url)) {
        return '/static/images/material-previews/' + part.toLowerCase() + '.webp';
    }
    return url || '';
}

/** 按随包素材的登记来源标注参考性质, 商家自己的上传图不作推断. */
function materialPhotoKind(url) {
    if (url === baroqueReference) return '实拍外形参考 · W.carter';
    const seed = /^\/static\/images\/material-previews\/([a-z0-9]+)\.(?:jpe?g|webp)$/.exec(url || '');
    if (seed) {
        if (modelParts.has(seed[1])) return '三维参考图';
        if (derivedParts.has(seed[1])) return '结构参考图';
        return '实物外形参考图';
    }
    const catalog = /^\/static\/images\/material-reference\/parts\/([a-z0-9-]+)\.(?:jpe?g|webp)$/.exec(url || '');
    if (!catalog) return '';
    if (catalog[1] === 'chopin-yellow') return '结构参考图';
    return photographedCatalogParts.has(catalog[1]) ? '实物外形参考图' : '三维参考图';
}

module.exports = {materialPhotoKind, materialPartPhoto};
