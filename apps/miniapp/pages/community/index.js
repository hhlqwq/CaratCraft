const community = require('../../services/community.js');
const api = require('../../config/api.js');
const util = require('../../utils/util.js');
const {inspirationPhoto} = require('../../services/home-photo.js');
const {publicSlides} = require('../../services/home-campaign.js');

/** 社区公共信息流与本人审核进度, 不提供用户主页或评论入口. */
Page({
    data: {
        records: [],
        total: 0,
        page: 1,
        loading: false,
        error: '',
        kind: '',
        mine: false,
        favorites: false,
        storefront: {},
        hero: publicSlides('INSPIRATION')[0],
        kinds: [
            {key: '', name: '全部'},
            {key: 'DESIGN', name: '定制搭配'},
            {key: 'FINISHED', name: '成品佩戴'},
        ],
    },

    /** 从详情返回后刷新审核状态和点赞数. */
    onShow() {
        const app = getApp();
        if (app.globalData.openOwnInspiration) {
            app.globalData.openOwnInspiration = false;
            if (wx.getStorageSync('token')) this.setData({mine: true, favorites: false, kind: ''});
        }
        if (!wx.getStorageSync('token') && (this.data.favorites || this.data.mine)) {
            this.setData({favorites: false, mine: false});
        }
        this.load(true);
    },

    /** 读取已经发布的灵感入口, 失败时继续使用内置内容. */
    onLoad() {
        util.request(api.Storefront, {}, 'GET', 'application/json', true).then((result) => {
            if (result.code === 0) {
                const storefront = result.data || {};
                this.setData({storefront, hero: publicSlides('INSPIRATION', storefront, api.ApiOrigin)[0]});
            }
        }).catch(() => {});
    },

    /** 主视觉引导到当前公开灵感列表. */
    explore() {
        const {action, id} = this.data.hero;
        const post = Number(id);
        if (action === 'post' && Number.isSafeInteger(post) && post > 0) {
            wx.navigateTo({url: '/pages/community/detail?id=' + post});
            return;
        }
        if (action === 'diy') {
            wx.switchTab({url: '/pages/diy/index'});
            return;
        }
        const header = this.selectComponent('#inspiration-header');
        const offset = header ? header.data.top + header.data.height + 8 : 94;
        wx.pageScrollTo({selector: '#inspiration-results', offsetTop: -offset, duration: 180});
    },

    /** 切换分类后从第一页重新读取. */
    filter(event) {
        this.setData({kind: event.currentTarget.dataset.kind, mine: false, favorites: false});
        this.load(true);
    },

    /** 本人列表需登录, 展示审核原因并允许删除自己的分享. */
    toggleMine() {
        if (!community.loggedIn()) {
            return;
        }
        this.setData({mine: !this.data.mine, favorites: false});
        this.load(true);
    },

    /** 收藏列表仅显示本人仍公开的作品. */
    toggleFavorites() {
        if (community.loggedIn()) {
            this.setData({favorites: !this.data.favorites, mine: false});
            this.load(true);
        }
    },

    /** 分页响应带请求序号, 分类切换时丢弃旧响应. */
    load(reset) {
        if (!reset && (this.data.loading || this.data.records.length >= this.data.total)) {
            return Promise.resolve();
        }
        const seq = (this._seq = (this._seq || 0) + 1);
        const token = wx.getStorageSync('token') || '';
        if (reset) this.interactionGeneration = (this.interactionGeneration || 0) + 1;
        const page = reset ? 1 : this.data.page + 1;
        const mine = this.data.mine;
        this.setData(reset ? {loading: true, error: '', records: [], total: 0} : {loading: true, error: ''});
        const request = this.data.favorites
            ? community
                  .inspiration('favorites')
                  .then((records) => ({records, total: records.length}))
            : community.request(mine ? 'mine' : 'list', {
                  kind: this.data.kind,
                  page: page,
                  limit: 20,
              });
        return request
            .then((data) => {
                if (seq !== this._seq) {
                    return;
                }
                const records = data.records.map((entry) => {
                    const record = community.present(entry);
                    return {...record, ...inspirationPhoto(record.images?.[0], api.ApiOrigin), likeReady: !token};
                });
                this.setData({
                    records: reset ? records : this.data.records.concat(records),
                    total: data.total,
                    page: page,
                });
                if (records.length && wx.getStorageSync('token')) {
                    return community
                        .request(
                            'states',
                            records
                                .map(function (row) {
                                    return row.id;
                                })
                                .slice(-100),
                            'POST',
                            true
                        )
                        .then((states) => {
                            if (seq !== this._seq) {
                                return;
                            }
                            this.setData({
                                records: this.data.records.map(function (row) {
                                    const state = states.find(function (value) {
                                        return value.id === row.id;
                                    });
                                    return state
                                        ? Object.assign({}, row, {
                                              liked: Boolean(Number(state.liked)),
                                              owned: Boolean(Number(state.owned)),
                                              likeReady: true,
                                          })
                                        : row;
                                }),
                            });
                        });
                }
            })
            .catch((error) => {
                if (seq === this._seq) {
                    this.setData({error: error.message});
                }
            })
            .finally(() => {
                if (seq === this._seq) {
                    this.setData({loading: false});
                }
                wx.stopPullDownRefresh();
            });
    },

    /** 页尾继续加载, 不跳过失败页. */
    onReachBottom() {
        this.load(false);
    },
    /** 下拉刷新同一信息流. */
    onPullDownRefresh() {
        this.load(true);
    },
    /** 重试保持当前分类并重新读取第一页. */
    retry() {
        this.load(true);
    },
    /** 发布前要求登录, 登录完成后用户主动选择内容. */
    compose() {
        if (community.loggedIn()) {
            wx.navigateTo({url: '/pages/community/publish'});
        }
    },
    /** 详情仅打开公开内容, 私人审核反馈直接显示在本人列表. */
    open(event) {
        const id = String(event.currentTarget.dataset.id || '');
        if (!/^[1-9][0-9]*$/.test(id) || this.opening) return;
        const item = this.data.records.find(function (row) {
            return String(row.id) === id;
        });
        if (item && (!this.data.mine || item.status === 'PUBLISHED')) {
            this.opening = true;
            wx.navigateTo({url: '/pages/community/detail?id=' + id,
                fail: () => wx.showToast({title: '暂时无法打开作品，请重试', icon: 'none'}),
                complete: () => {this.opening = false;}});
        }
    },
    /** 目标点赞状态支持网络重试, 按帖子阻止在途重复点击. */
    like(event) {
        if (!community.loggedIn()) {
            return;
        }

        const id = Number(event.currentTarget.dataset.id);
        const item = this.data.records.find(function (row) {
            return row.id === id;
        });
        if (!item || item.busy || !item.likeReady) {
            return;
        }
        const generation = this.interactionGeneration;
        const token = wx.getStorageSync('token');
        const current = () => generation === this.interactionGeneration && token === wx.getStorageSync('token');
        const index = this.data.records.indexOf(item);
        this.setData({['records[' + index + '].busy']: true});
        community
            .request('like', {id: id, liked: !item.liked}, 'POST')
            .then((result) => {
                if (current()) this.setData({
                    records: this.data.records.map(function (row) {
                        return row.id === id ? Object.assign({}, row, result, {busy: false}) : row;
                    }),
                });
            })
            .catch((error) => {
                if (current()) {
                    const rowIndex = this.data.records.findIndex((row) => row.id === id);
                    if (rowIndex >= 0) this.setData({['records[' + rowIndex + '].busy']: false});
                    wx.showToast({title: error.message, icon: 'none'});
                }
            });
    },
    /** 管理入口只在本人分享中出现. */
    manageShare(event) {
        const id = event.currentTarget.dataset.id;
        if (!this.data.mine) return;
        wx.showActionSheet({itemList: ['删除分享'], success: () => this.remove({currentTarget: {dataset: {id}}})});
    },

    /** 删除前确认, 失败时保留当前内容和操作入口. */
    remove(event) {
        wx.showModal({
            title: '删除分享',
            content: '删除后不再公开, 此操作无法撤回。',
            success: (res) => {
                if (res.confirm) {
                    community
                        .request('remove', {id: event.currentTarget.dataset.id}, 'POST')
                        .then(() => {
                            this.load(true);
                        })
                        .catch(function (error) {
                            wx.showToast({title: error.message, icon: 'none'});
                        });
                }
            },
        });
    },
    /** 离开页面废弃在途响应. */
    onUnload() {
        this._seq = (this._seq || 0) + 1;
    },
});
