const {jpegPath} = require('../components/product-photo/bundled.js');

const retouched = new Set([
    'baroque-ring', 'center-pearl', 'full-strand', 'gourd-pendant',
    'green-pendant', 'mixed-beads', 'pearl-bracelet', 'positioning-beads', 'silver-earrings', 'silver-pendant',
]);

/** 只在首页替换原始参考照片的取景, 商家重新上传的实拍沿用原地址. */
function homePhoto(cover, origin) {
    const url = typeof cover === 'string' ? cover : '';
    const reference = jpegPath(url, origin);
    const name = /^\/static\/images\/reference-jewelry\/([a-z-]+)\.jpg$/.exec(reference)?.[1];
    return retouched.has(name) ? '/static/images/brand/editorial-' + name + '.jpg' : url;
}

/** 设计模板沿用同编号实拍, 品牌页优先展示三类代表结构. */
function presentTemplate(item, origin) {
    const names = ['full-strand', 'gourd-pendant', 'mixed-beads'];
    const notes = ['连续串珠', '链式单珠吊坠', '珍珠与金属隔珠'];
    const cover = typeof item.cover === 'string' ? item.cover : '';
    const registered = jpegPath(cover, origin);
    const rank = names.findIndex((name) => registered === '/static/images/reference-jewelry/' + name + '.jpg');
    return {...item, cardPhoto: homePhoto(cover, origin), photoNote: notes[rank] || '',
        rank: rank >= 0 ? rank : names.length + (cover ? 0 : 1)};
}

module.exports = {homePhoto, presentTemplate};
