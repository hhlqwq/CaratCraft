const api = require('../../config/api.js');
const util = require('../../utils/util.js');
const {presentTemplate} = require('../../services/home-photo.js');

Page({
    data: {items: [], loading: true, error: ''},

    /** 首次只查询正式开放的定制款式. */
    onLoad() {
        this.readTemplates();
    },

    /** 在当前页面刷新实际库存模板状态. */
    onPullDownRefresh() {
        this.readTemplates().finally(() => wx.stopPullDownRefresh());
    },

    /** 卸载后忽略迟到的请求. */
    onUnload() {
        this.readVersion = (this.readVersion || 0) + 1;
    },

    /** 排序只调整推荐顺序, 保留其他发布模板及原始名称. */
    async readTemplates() {
        const version = this.readVersion = (this.readVersion || 0) + 1;
        this.setData({loading: true, error: ''});
        try {
            const response = await util.request(api.CustomizationStyles, {}, 'GET');
            if (version !== this.readVersion) return;
            if (response.code !== 0 || !Array.isArray(response.data)) {
                throw new Error(response.msg || '款式暂不可读取');
            }
            const items = response.data.map((item) => presentTemplate(item, api.ApiOrigin))
                .sort((a, b) => a.rank - b.rank);
            this.setData({items, loading: false, illustratedShelf: items.every((item) => item.photoNote)});
        } catch (error) {
            if (version === this.readVersion) this.setData({error: error.message, loading: false});
        }
    },
});
