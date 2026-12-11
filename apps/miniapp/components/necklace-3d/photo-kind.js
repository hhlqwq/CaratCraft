const derivedParts = new Set(['a2', 'a3', 'a4', 'a5', 'c2', 'cg']);
const modelParts = new Set(['a1', 'c3']);
const photographedCatalogParts = new Set([
    'akoya-white', 'freshwater-white', 'freshwater-purple', 'tahiti-photo', 'o-white', 'chopin-white',
]);

/** 按随包素材的登记来源标注参考性质, 商家自己的上传图不作推断. */
function materialPhotoKind(url) {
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

module.exports = {materialPhotoKind};
