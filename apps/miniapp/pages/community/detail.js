const community = require('../../services/community.js');

/** 分享详情仅展示审核后的公开副本. */
Page({
    data: {
        id: 0,
        post: null,
        loading: false,
        error: '',
        liked: false,
        owned: false,
        busy: false,
        favorite: false,
        target: null,
        targetLoading: false,
        targetError: '',
        stateError: '',
        favoriteReady: false,
        likeReady: false,
        show3d: false,
    },
    /** 读取公开帖子ID, 非法参数交给服务端统一拒绝. */
    onLoad(options) {
        this.setData({id: Number(options.id || 0)});
    },
    /** 离页时废弃所有回调, 避免旧作品影响下一次浏览. */
    onUnload() {
        this._seq = (this._seq || 0) + 1;
    },
    /** 每次进入重新检查公开状态. */
    onShow() {
        this.load();
    },
    /** 不保留旧详情到新请求失败之后, 隐藏内容立即显示不可用. */
    load() {
        const seq = (this._seq = (this._seq || 0) + 1);
        this.setData({loading: true, readingLike: false, error: '', targetError: '', stateError: '', post: null, target: null, favorite: false, show3d: false,
            liked: false, owned: false, busy: false, favoriteReady: false, likeReady: false});
        return community
            .request('detail', {id: this.data.id})
            .then((post) => {
                if (seq !== this._seq) {
                    return;
                }
                const presented = community.present(post, true);
                presented.images = Array.from(new Set(presented.images));
                this.setData({post: presented, loading: false});
                this.loadTarget(seq);
                if (wx.getStorageSync('token')) {
                    return this.readLikeState(seq);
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
    /** 点赞读取失败时只重试这一项, 保留已经展开的作品、选中图片和搭配入口. */
    async readLikeState(seq) {
        const token = wx.getStorageSync('token');
        const current = () => seq === this._seq && token === wx.getStorageSync('token');
        this.setData({readingLike: true, stateError: ''});
        try {
            const [state] = await community.request('states', [this.data.id], 'POST', true);
            if (!state) throw new Error('点赞状态未返回');
            if (current()) {
                this.setData({liked: Boolean(Number(state.liked)), owned: Boolean(Number(state.owned)), likeReady: true});
            }
        } catch {
            if (current()) this.setData({stateError: '暂时未能读取点赞状态'});
        } finally {
            if (seq === this._seq) this.setData({readingLike: false});
        }
    },
    /** 仅重读搭配入口, 登录后仍使用服务端去重的本人状态. */
    retryTarget() {
        if (!this.data.targetLoading) return this.loadTarget(this._seq);
    },
    /** 已登录时计入本人访问, 游客仍可浏览真实同款. */
    async loadTarget(seq) {
        this.setData({targetLoading: true, targetError: ''});
        const id = this.data.id;
        try {
            const token = wx.getStorageSync('token');
            const target = await (token
                ? community.inspiration(String(id), {action: 'VIEW', enabled: true}, 'POST', true)
                : community.inspiration(String(id), {}, 'GET', true));
            if (seq === this._seq) {
                this.setData({target, favorite: Boolean(Number(target.favorite)), favoriteReady: true});
            }
        } catch {
            if (seq === this._seq) {
                this.setData({target: null, targetError: '暂时无法读取搭配'});
            }
        } finally {
            if (seq === this._seq) this.setData({targetLoading: false});
        }
    },

    /** 收藏是本人的独立状态, 与点赞及浏览区分. */
    async favorite() {
        if (!community.loggedIn() || this.data.busy) return;
        if (!this.data.favoriteReady) {
            return this.retryTarget();
        }
        const seq = this._seq;
        this.setData({busy: true});
        try {
            const result = await community.inspiration(
                String(this.data.id),
                {action: 'FAVORITE', enabled: !this.data.favorite},
                'POST'
            );
            if (seq === this._seq) {
                this.setData({favorite: Boolean(Number(result.favorite)), 'post.favoriteCount': result.favoriteCount});
            }
        } catch (error) {
            wx.showToast({title: error.message, icon: 'none'});
        } finally {
            if (seq === this._seq) {
                this.setData({busy: false});
            }
        }
    },

    /** 同款入口只发送公开编号, 目标由服务端重新确认. */
    async recreate() {
        if (this.data.busy || !this.data.target?.goodsId) {
            return;
        }
        const id = this.data.id;
        const before = this.data.target;
        const design =
            Boolean(Number(before.customTemplate)) || Boolean(this.data.post?.canRecreate);
        this.setData({busy: true});
        try {
            const signedIn = Boolean(wx.getStorageSync('token'));
            const target = signedIn
                ? await community.inspiration(
                      String(id),
                      {action: design ? 'DESIGN' : 'BUY', enabled: true},
                      'POST'
                  )
                : before;
            if (!target.goodsId) {
                throw new Error('该同款已下架');
            }
            if (design) {
                const context = this.data.post?.canRecreate
                    ? 'postId=' + id
                    : 'goodsId=' + target.goodsId + (signedIn ? '&sourcePostId=' + id : '');
                wx.navigateTo({url: '/pages/designer/designer?' + context});
            } else {
                wx.navigateTo({
                    url:
                        '/pages/goods/goods?id=' +
                        target.goodsId +
                        (signedIn ? '&source=' + id : ''),
                });
            }
        } catch (error) {
            wx.showToast({title: error.message, icon: 'none'});
        } finally {
            this.setData({busy: false});
        }
    },

    /** 图片点击使用平台预览, 不打开任意外部网页. */
    preview(event) {
        wx.previewImage({current: event.currentTarget.dataset.url, urls: this.data.post.images});
    },
    /** 原生画布单独显示, 避免盖住作品固定操作和滚动内容. */
    toggle3d() {
        this.setData({show3d: !this.data.show3d});
    },
    /** 本人管理操作收纳在更多入口, 二次确认仍由删除流程处理. */
    manage() {
        if (this.data.owned) {
            wx.showActionSheet({itemList: ['删除分享'], success: () => this.remove()});
        }
    },
    /** 发送目标点赞状态, 同一详情只允许一个在途操作. */
    like() {
        if (!community.loggedIn() || this.data.busy) return;
        if (!this.data.likeReady) {
            if (!this.data.readingLike) return this.readLikeState(this._seq);
            return;
        }

        const seq = this._seq;
        this.setData({busy: true});
        community
            .request('like', {id: this.data.id, liked: !this.data.liked}, 'POST')
            .then((result) => {
                if (seq === this._seq) this.setData({liked: result.liked, 'post.likes': result.likes});
            })
            .catch(function (error) {
                wx.showToast({title: error.message, icon: 'none'});
            })
            .finally(() => {
                if (seq === this._seq) this.setData({busy: false});
            });
    },
    /** 删除本人帖子后返回列表. */
    remove() {
        wx.showModal({
            title: '删除分享',
            content: '删除后不可恢复。',
            success: (res) => {
                if (res.confirm) {
                    community
                        .request('remove', {id: this.data.id}, 'POST')
                        .then(function () {
                            wx.navigateBack();
                        })
                        .catch(function (error) {
                            wx.showToast({title: error.message, icon: 'none'});
                        });
                }
            },
        });
    },
    /** 下拉刷新公开状态. */
    onPullDownRefresh() {
        this.load();
    },
    /** 废弃离开后的在途详情请求. */
    onUnload() {
        this._seq = (this._seq || 0) + 1;
    },
});
