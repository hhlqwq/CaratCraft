const util = require('../utils/util.js');
const api = require('../config/api.js');
const community = require('./community.js');

/** 为商城与历史分类入口创建独立筛选状态, 共用相同商品服务. */
function pearlStore(isStoreHome) {
    return {
        data: {
            sources: [
                {id: 'FRESHWATER', name: '淡水珍珠'},
                {id: 'SEAWATER', name: '海水珍珠'},
            ],
            types: [
                {id: '', name: '全部'},
                {id: 'NECKLACE', name: '项链'},
                {id: 'EARRINGS', name: '耳饰'},
                {id: 'BRACELET', name: '手链'},
                {id: 'RING', name: '戒指'},
            ],
            isStoreHome,
            promotions: [],
            storefront: {},
            inspiration: [],
            source: 'FRESHWATER',
            type: '',
            goods: [],
            visibleGoods: [],
            featured: null,
            visibleRecommendations: [],
            total: 0,
            page: 1,
            loading: false,
            hasMore: true,
            error: '',
            cartCount: 0,
        },

        /** 回到商城时读取登录用户的实际购物车件数, 游客不发受保护请求. */
        async onShow() {
            if (!this.data.isStoreHome) return;
            const token = wx.getStorageSync('token') || '';
            this.setData({cartCount: 0});
            if (!token) return;
            const sequence = this.cartSequence = (this.cartSequence || 0) + 1;
            try {
                const response = await util.request(api.CartGoodsCount, {}, 'POST', undefined, true);
                if (token === wx.getStorageSync('token') && sequence === this.cartSequence && response.code === 0) {
                    this.setData({cartCount: response.data?.cartTotal?.goodsCount || 0});
                }
            } catch {
                // 购物车件数暂不可读时, 仍保留进入购物车的入口.
            }
        },

        /** 读取入口筛选参数, 首次加载使用与列表分页一致的查询. */
        onLoad(options = {}) {
            this.requestVersion = 0;
            const source = this.data.sources.some((item) => item.id === options.source)
                ? options.source
                : 'FRESHWATER';
            const type = this.data.types.some((item) => item.id === options.type)
                ? options.type
                : '';
            this.setData({source, type});
            if (this.data.isStoreHome) this.loadPromotions();
            this.reload();
        },

        /** 读取商家后台维护的首页宣传图, 仅接受商城商品详情作为跳转. */
        async loadPromotions() {
            const version = (this.promotionVersion = (this.promotionVersion || 0) + 1);
            const storefront = util
                .request(api.Storefront, {}, 'GET', 'application/json', true)
                .then((result) => {
                    if (version === this.promotionVersion && result.code === 0) {
                        this.setData({storefront: result.data || {}});
                        this.presentGoods();
                    }
                })
                .catch(() => {
                    if (version === this.promotionVersion) {
                        this.setData({storefront: {}});
                    }
                });
            try {
                const response = await util.request(api.IndexUrlBanner);
                const rows = response.code === 0 ? response.data?.banner : null;
                if (version === this.promotionVersion) {
                    this.setData({
                        promotions: (Array.isArray(rows) ? rows : [])
                            .filter((row) => row.imageUrl)
                            .map((row) => ({
                                ...row,
                                productPath: /^\/pages\/goods\/goods\?id=\d+$/.test(row.link || '')
                                    ? row.link
                                    : '',
                            })),
                    });
                }
            } catch (error) {
                if (version === this.promotionVersion) {
                    this.setData({promotions: []});
                }
            }
            await storefront;
            if (version !== this.promotionVersion || !this.data.isStoreHome) return;
            try {
                const response = await util.request(api.CommunityBase + 'list', {page: 1, limit: 8},
                    'GET', 'application/json', true);
                if (response.code === 0 && version === this.promotionVersion) {
                    const inspiration = (response.data?.records || [])
                        .map((entry) => community.present(entry))
                        .filter((entry) => entry.official && entry.images.length)
                        .slice(0, 3);
                    this.setData({inspiration});
                }
            } catch (error) {
                if (version === this.promotionVersion) this.setData({inspiration: []});
            }
        },

        /** 切换一个维度保留另一个维度, 不允许迟到请求覆盖新的筛选结果. */
        selectFilter(event) {
            const field = event.currentTarget.dataset.field;
            const value = event.currentTarget.dataset.id;
            const choices =
                field === 'source' ? this.data.sources : field === 'type' ? this.data.types : [];
            if (!choices.some((item) => item.id === value) || this.data[field] === value) {
                return;
            }
            this.setData({[field]: value});
            this.reload();
        },

        /** 创建新的请求代次, 清空旧分页并从第一页重新加载. */
        reload() {
            this.requestVersion++;
            this.setData({goods: [], visibleGoods: [], page: 1, total: 0, loading: false, hasMore: true, error: ''});
            this.presentGoods();
            return this.loadMore();
        },

        /** 成功后才推进页码, 错误时保留当前页供用户重试. */
        async loadMore() {
            if (this.data.loading || !this.data.hasMore) {
                return;
            }
            const version = this.requestVersion;
            const page = this.data.page;
            this.setData({loading: true, error: ''});
            try {
                const response = await util.request(
                    api.PearlCatalog,
                    {
                        source: this.data.source,
                        type: this.data.type,
                        page,
                        limit: 20,
                    },
                    'GET'
                );
                if (version !== this.requestVersion) {
                    return;
                }
                if (response.code !== 0) {
                    throw new Error(response.msg || '商品加载失败');
                }
                const records = response.data.records || [];
                const goods = this.data.goods.concat(records);
                this.setData({
                    goods,
                    total: response.data.total,
                    page: page + 1,
                    hasMore: records.length > 0 && goods.length < response.data.total,
                });
                this.presentGoods();
            } catch (error) {
                if (version === this.requestVersion) {
                    this.setData({error: error.message || '暂时无法加载商品, 请重试'});
                }
            } finally {
                if (version === this.requestVersion) {
                    this.setData({loading: false});
                }
            }
        },

        /** 主推只取商品或店铺发布的资料, 同一个商品只在一个成品区域展示. */
        presentGoods() {
            const {goods, isStoreHome, source, type, storefront} = this.data;
            const defaultShelf = isStoreHome && source === 'FRESHWATER' && !type && !storefront.carousel?.length;
            const published = (storefront.recommendations || []).filter((row) => row.id && row.photo);
            const chosen = defaultShelf ?
                (published.find((row) => Number(row.id) === Number(storefront.heroGoodsId)) ||
                    (storefront.heroGoodsId ? goods.find((row) => Number(row.id) === Number(storefront.heroGoodsId)) : null) ||
                    published[0] || goods.find((row) => row.listPicUrl || row.primaryPicUrl)) : null;
            const featured = chosen ? {...chosen, retailPrice: chosen.retailPrice ?? chosen.price, photo:
                (Number(chosen.id) === Number(storefront.heroGoodsId) && storefront.heroUrl) ||
                chosen.photo || chosen.primaryPicUrl || chosen.listPicUrl} : null;
            const used = new Set(featured ? [Number(featured.id)] : []);
            const visibleRecommendations = published.filter((entry) => !used.has(Number(entry.id)));
            for (const entry of visibleRecommendations) used.add(Number(entry.id));
            this.setData({featured, visibleRecommendations, visibleGoods: goods.filter((row) => !used.has(Number(row.id)))});
        },

        /** 触底继续加载下一页, 加载中和到达末页时保持当前列表. */
        onReachBottom() {
            this.loadMore();
        },

        /** 重新请求当前筛选结果, 完成后结束微信下拉刷新提示. */
        async onPullDownRefresh() {
            try {
                await Promise.allSettled([
                    this.reload(),
                    this.data.isStoreHome && this.loadPromotions(),
                ]);
            } finally {
                wx.stopPullDownRefresh();
            }
        },

        /** 离开页面即废弃请求代次, 避免异步完成后再次更新销毁页面. */
        onUnload() {
            this.requestVersion++;
            this.promotionVersion++;
        },
    };
}

module.exports = {pearlStore};
