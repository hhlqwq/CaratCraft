/** 兼容版照片清单仅对应既有真实素材或零件示意. */
const paths = new Set([
    '/static/images/material-previews/a1.jpg',
    '/static/images/material-previews/a2.jpg',
    '/static/images/material-previews/a3.jpg',
    '/static/images/material-previews/a4.jpg',
    '/static/images/material-previews/a5.jpg',
    '/static/images/material-previews/c1.jpg',
    '/static/images/material-previews/c2.jpg',
    '/static/images/material-previews/c3.jpg',
    '/static/images/material-previews/cg.jpg',
    '/static/images/material-previews/co.jpg',
    '/static/images/material-previews/cs.jpg',
    '/static/images/material-previews/p105.jpg',
    '/static/images/material-previews/p110.jpg',
    '/static/images/material-previews/p45.jpg',
    '/static/images/material-previews/p70.jpg',
    '/static/images/material-previews/p82.jpg',
    '/static/images/material-previews/p95.jpg',
    '/static/images/material-previews/w45.jpg',
    '/static/images/reference-jewelry/baroque-ring.jpg',
    '/static/images/reference-jewelry/center-pearl.jpg',
    '/static/images/reference-jewelry/cherry-pendant.jpg',
    '/static/images/reference-jewelry/full-strand.jpg',
    '/static/images/reference-jewelry/golden-pendant.jpg',
    '/static/images/reference-jewelry/gourd-pendant.jpg',
    '/static/images/reference-jewelry/green-pendant.jpg',
    '/static/images/reference-jewelry/mixed-beads.jpg',
    '/static/images/reference-jewelry/pearl-bracelet.jpg',
    '/static/images/reference-jewelry/positioning-beads.jpg',
    '/static/images/reference-jewelry/silver-earrings.jpg',
    '/static/images/reference-jewelry/silver-pendant.jpg',
    '/static/images/reference-jewelry/through-chain.jpg',
]);

/** 已登记的包内 JPEG 同时可从同源静态目录访问. */
function jpegPath(url, origin) {
    const relative = origin && url.startsWith(origin + '/static/') ? url.slice(origin.length) : url;
    const jpeg = relative.replace(/\.webp$/, '.jpg');
    return paths.has(jpeg) ? jpeg : '';
}

module.exports = {paths, jpegPath};
