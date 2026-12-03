const util = require('../../utils/util.js');
const api = require('../../config/api.js');

/** 将当前店铺开放的项链款式和个人设计入口汇在品牌首页. */
Page({
    data: {styles: [], loading: true, error: '', hasSavedDesign: false},

    /** 首次入页加载真实款式. */
    onLoad() {
        this.loadStyles();
    },

    /** 回到首页时按当前会话判断是否可续编. */
    onShow() {
        this.setData({
            hasSavedDesign: Boolean(wx.getStorageSync('token') &&
                wx.getStorageSync('lastSavedDesignSnapshotId')),
        });
    },

    /** 下拉刷新复用款式查询. */
    async onPullDownRefresh() {
        try {
            await this.loadStyles();
        } finally {
            wx.stopPullDownRefresh();
        }
    },

    /** 页面卸载后停止接收旧请求. */
    onUnload() {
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
            this.setData({styles: response.data, loading: false});
        } catch (error) {
            if (sequence === this.stylesSequence) {
                this.setData({loading: false, error: error.message || '网络不可用，请重试'});
            }
        }
    },

    /** 开始设计时先展示可以选择的模板. */
    startDesign() {
        wx.pageScrollTo({selector: '#diy-templates', duration: 180});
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

    /** 续编仍由快照接口验证当前用户归属. */
    resumeDesign() {
        const snapshotId = Number(wx.getStorageSync('lastSavedDesignSnapshotId'));
        if (this.data.hasSavedDesign && Number.isSafeInteger(snapshotId) && snapshotId > 0) {
            wx.navigateTo({url: '/pages/designer/designer?snapshotId=' + snapshotId});
        }
    },
});
