const {pearlStore} = require('../../services/pearl-store.js');

const store = pearlStore(true);
Page({
    ...store,
    data: {
        ...store.data,
        stickyTop: 64,
        categoryIcons: {
            NECKLACE: 'necklace',
            EARRINGS: 'earrings',
            BRACELET: 'bracelet',
            RING: 'ring',
        },
    },

    /** 贴合原生胶囊页头底边, 共享同一坐标定位分类. */
    onReady() {
        const header = this.selectComponent('#shop-header');
        if (header) this.setData({stickyTop: header.data.top + header.data.height});
    },

    /** 招牌入口进入下方真实的商品筛选, 保留已选珍珠来源和品类. */
    browseProducts() {
        wx.pageScrollTo({selector: '#jewelry-catalog', offsetTop: -this.headerOffset(), duration: 180});
    },

    /** 从精选陈列定位到品类下的其余在售成品. */
    browseAll() {
        wx.pageScrollTo({selector: '#shop-all', offsetTop: -this.headerOffset(), duration: 180});
    },

    /** 使用当前设备品牌页头的实际高度对齐滚动位置. */
    headerOffset() {
        const header = this.selectComponent?.('#shop-header');
        return (header ? header.data.top + header.data.height : this.data.stickyTop) + 74;
    },

    /** 分类和系列按钮沿用原查询, 将筛选结果带入当前视口. */
    chooseCollection(event) {
        store.selectFilter.call(this, event);
        this.browseProducts();
    },

    /** 跳转目标只来自公开配置与允许的页面, 商品编号仍由详情接口校验. */
    campaignAction(event) {
        const {action, id} = event.detail;
        const goods = Number(id);
        if (action === 'goods' && Number.isSafeInteger(goods) && goods > 0) {
            wx.navigateTo({url: '/pages/goods/goods?id=' + goods});
        } else if (action === 'inspiration') {
            wx.switchTab({url: '/pages/community/index'});
        } else if (action === 'diy') {
            wx.switchTab({url: '/pages/diy/index'});
        } else if (action === 'products') {
            this.browseProducts();
        }
    },

    /** 复用品牌轮播的业务跳转处理横幅点击. */
    bannerAction(event) {
        this.campaignAction({detail: event.currentTarget.dataset});
    },
});
