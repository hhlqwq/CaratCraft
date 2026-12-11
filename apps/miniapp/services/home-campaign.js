const defaults = require('../static/images/brand/home-content.js');

/** 让旧服务端及无运营配置环境仍有已验收的首图和可用的第二张品牌图. */
function publicSlides(page, storefront = {}, origin = '', base = defaults) {
    const defaultsForPage = base[page] || [];
    const configured = Array.isArray(storefront.campaigns) ? storefront.campaigns.filter((slide) =>
        slide?.enabled && typeof slide.photo === 'string' && slide.photo &&
        (!slide.photo.startsWith('http:') || (origin.startsWith('http://')
            && slide.photo.startsWith(origin + '/upload/')))) : [];
    const labels = {templates: '挑选模板', template: '开始设计', goods: '查看商品',
        products: '选购首饰', inspiration: '浏览灵感', diy: '开始设计',
        explore: '探索灵感', post: '查看作品'};
    const carousel = page === 'SHOP' || page === 'DIY';
    const section = configured.filter((slide) => slide.page === page);
    const primary = carousel ? configured.find((slide) => slide.page === page + '_PRIMARY') : null;
    const managed = carousel && storefront.managedCarousels?.includes(page);
    const slides = managed ? [primary, ...section.slice(0, 2)].filter(Boolean) : carousel
        ? [primary || defaultsForPage[0], ...(section.length ? section.slice(0, 2) : defaultsForPage.slice(1))]
        : section.length ? section.slice(0, 1) : defaultsForPage;
    return slides.filter(Boolean).map((slide, index) => ({...slide, key: page + '-' + index,
        label: index === 0 && carousel && !managed && !primary ? slide.label : slide.label || labels[slide.action]}));
}

module.exports = {publicSlides};
