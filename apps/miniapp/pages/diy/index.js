const util = require('../../utils/util.js');
const api = require('../../config/api.js');
const {recentDesign} = require('../../services/recent-design.js');
const {presentTemplate} = require('../../services/home-photo.js');
const {publicSlides} = require('../../services/home-campaign.js');


/** 将当前店铺开放的项链款式和个人设计入口汇在品牌首页. */
Page({
    data: {
        styles: [],
        slides: publicSlides('DIY'),
        banner: publicSlides('DIY_BANNER')[0],
        storefront: {},
        featured: [],
        loading: true,
        error: '',
        recentDraft: null,
        sizeGuide: false,
    },

    /** 首次入页加载真实款式. */
    onLoad() {
        this.loadStyles();
        this.loadCampaign();
    },

    /** 读取商家已发布配置, 网络异常时保留本地品牌画面. */
    async loadCampaign() {
        try {
            const response = await util.request(api.Storefront, {}, 'GET', 'application/json', true);
            if (!this._unloaded && response.code === 0) {
                const storefront = response.data || {};
                this.setData({storefront, slides: publicSlides('DIY', storefront, api.ApiOrigin),
                    banner: publicSlides('DIY_BANNER', storefront, api.ApiOrigin)[0]});
                this.refreshFeatured();
            }
        } catch {
            // 轮播暂不可读不影响款式选择.
        }
    },

    /** 返回首页时只展示当前会话经服务端确认的近期草稿. */
    async onShow() {
        const version = this.draftVersion = (this.draftVersion || 0) + 1;
        const token = wx.getStorageSync('token') || '';
        this.setData({recentDraft: null});
        if (!token) return;
        const current = () => version === this.draftVersion && token === wx.getStorageSync('token');
        try {
            const draft = await recentDesign(true);
            if (current()) this.setData({recentDraft: draft});
        } catch {
            // 摘要读取失败仍可由草稿入口查看完整个人设计.
        }
    },

    /** 隐藏后丢弃尚未完成的私有草稿摘要. */
    onHide() {
        this.draftVersion = (this.draftVersion || 0) + 1;
        if (this.data.sizeGuide) this.setData({sizeGuide: false});
    },

    /** 下拉刷新复用款式查询. */
    async onPullDownRefresh() {
        try {
            await Promise.all([this.loadStyles(), this.loadCampaign()]);
        } finally {
            wx.stopPullDownRefresh();
        }
    },

    /** 页面卸载后停止接收旧请求. */
    onUnload() {
        this._unloaded = true;
        this.draftVersion = (this.draftVersion || 0) + 1;
        this.stylesSequence = (this.stylesSequence || 0) + 1;
    },

    /** 只展示服务端返回的可用款式, 没有发布内容时展示空状态. */
    async loadStyles() {
        const sequence = (this.stylesSequence = (this.stylesSequence || 0) + 1);
        this.setData({loading: true, error: ''});
        try {
            const response = await util.request(api.CustomizationStyles, {}, 'GET');
            if (sequence !== this.stylesSequence) return;
            if (response.code !== 0 || !Array.isArray(response.data)) {
                throw new Error(response.msg || '项链款式暂时无法加载');
            }
            const styles = response.data.map((item) => presentTemplate(item, api.ApiOrigin));
            this.setData({styles, loading: false});
            this.refreshFeatured();
        } catch (error) {
            if (sequence === this.stylesSequence) {
                this.setData({loading: false, error: error.message || '网络不可用，请重试'});
            }
        }
    },

    /** 只在已公开的款式内应用商家的推荐顺序. */
    refreshFeatured() {
        const {styles, storefront} = this.data;
        const rank = new Map((storefront.templateRecommendations || []).map((row, index) => [Number(row.id), index]));
        this.setData({featured: styles.slice().sort((a, b) =>
            (rank.get(Number(a.goodsId)) ?? rank.size + a.rank) -
            (rank.get(Number(b.goodsId)) ?? rank.size + b.rank)).slice(0, 3)});
    },

    /** 开始设计时先展示可以选择的模板. */
    startDesign() {
        const header = this.selectComponent('#diy-header');
        const offset = header ? header.data.top + header.data.height + 8 : 94;
        wx.pageScrollTo({selector: '#diy-templates', offsetTop: -offset, duration: 180});
    },

    /** 轮播只可进入公开模板或确定的页面. */
    campaignAction(event) {
        const {action, id} = event.detail;
        if (action === 'template') this.openStyle({currentTarget: {dataset: {id}}});
        else if (action === 'inspiration') wx.switchTab({url: '/pages/community/index'});
        else if (action === 'templates') this.startDesign();
    },

    /** 横幅只使用相同的公开模板和页面入口. */
    bannerAction(event) {
        this.campaignAction({detail: event.currentTarget.dataset});
    },

    /** 进入全部在售模板列表, 小程序返回时保留首页滚动位置. */
    showAllStyles() {
        wx.navigateTo({url: '/pages/diy/templates'});
    },

    /** 续编最近的本人草稿, 没有草稿时打开现有设计列表. */
    openDrafts() {
        if (!wx.getStorageSync('token')) {
            wx.navigateTo({url: '/pages/auth/btnAuth/btnAuth'});
            return;
        }
        const id = this.data.recentDraft?.id;
        wx.navigateTo({url: id ? '/pages/designer/designer?snapshotId=' + id : '/pages/ucenter/design/design'});
    },

    /** 查看佩戴长度参考, 不预选或变更任何实际链材规格. */
    toggleSizeGuide() {
        this.setData({sizeGuide: !this.data.sizeGuide});
    },

    /** 阻止点尺寸指南内容时关闭弹层. */
    keepGuideOpen() {
        return false;
    },

    /** 编辑器使用明确商品编号, 自由设计只从可用配置打开. */
    openStyle(event) {
        const {id, free} = event.currentTarget.dataset;
        const goodsId = Number(id);
        if (!this.data.styles.some((item) => Number(item.goodsId) === goodsId)) return;
        wx.navigateTo({
            url: '/pages/designer/designer?goodsId=' + goodsId + (free ? '&free=1' : ''),
        });
    },

});
