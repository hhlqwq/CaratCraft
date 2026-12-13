const util = require('../../utils/util.js');
const api = require('../../config/api.js');
const pearlCatalog = require('../../services/pearl-catalog.js');
const sku = require('../../services/goods-sku.js');
const bundledPhotos = require('../../components/product-photo/bundled.js');
const {currentImageSources} = require('../../utils/asset-address.js');

Page({
    data: {
        id: 0,
        goodsDetailHtml: '',
        goods: {},
        goodsError: '',
        relatedError: '',
        videoError: false,
        loading: true,
        submitting: false,
        collecting: false,
        gallery: [],
        galleryIndex: 0,
        attribute: [],
        issueList: [],
        questions: [],
        questionsPage: 1,
        questionsTotal: 0,
        questionsLoading: false,
        questionError: '',
        questionOpen: false,
        questionDraft: '',
        questionSending: false,
        comment: {},
        brand: {},
        specificationList: [],
        productList: [],
        relatedGoods: [],
        selectedProduct: null,
        selectedStock: 0,
        cartGoodsCount: 0,
        userHasCollect: 0,
        number: 1,
        selectedTotal: '',
        checkedSpecText: '请选择规格数量',
        openAttr: false,
        purchaseMode: '',
        customizationState: '',
        delivery: null,
        noCollectImage: '/static/images/studio-icons/heart.svg',
        hasCollectImage: '/static/images/studio-icons/heart-active.svg',
        collectBackImage: '/static/images/studio-icons/heart.svg',
    },
    /** 捕获当前页面及账号, 异步完成时只允许原页面和原账号接收结果. */
    requestContext() {
        return {epoch: this._epoch, token: wx.getStorageSync('token') || ''};
    },
    /** 页面卸载或账号切换后的成功和失败响应均不能修改当前界面. */
    isCurrent(context) {
        return (
            !this._unloaded &&
            context.epoch === this._epoch &&
            context.token === (wx.getStorageSync('token') || '')
        );
    },
    /** 初始化合法商品编号, 不向接口发送NaN或不完整编号. */
    onLoad(options) {
        this._epoch = 1;
        this._unloaded = false;
        this._token = wx.getStorageSync('token') || '';
        const id = Number(options.id);
        if (!Number.isSafeInteger(id) || id < 1) {
            this.setData({goodsError: '商品编号无效', loading: false});
            return;
        }
        const source = Number(options.source);
        this._sourcePost = Number.isSafeInteger(source) && source > 0 ? source : null;
        this.setData({id});
        this.refreshPage();
        this.loadDelivery();
    },
    /** 配送说明来自当前店铺已发布配置, 读取失败仍保留商品详情. */
    async loadDelivery() {
        try {
            const response = await util.request(api.Storefront, {}, 'GET', 'application/json', true);
            if (!this._unloaded && response.code === 0 && response.data?.delivery?.revision > 0) {
                this.setData({delivery: response.data.delivery});
            }
        } catch (error) {
            // 可通过客服获取配送资料, 不阻塞商品加载.
        }
    },
    /** 返回时更新购物车数量, 账号变化则清除个人状态并重新读取详情. */
    onShow() {
        const token = wx.getStorageSync('token') || '';
        const restoreCollect = this._collectLogin && !this._token && token;
        this._collectLogin = false;
        if (this._token !== token) {
            this._token = token;
            this._epoch++;
            this.setData({
                cartGoodsCount: 0,
                userHasCollect: 0,
                collecting: false,
                submitting: false,
                openAttr: false,
                questionOpen: false,
                questionDraft: '',
                questionSending: false,
                questionsLoading: false,
                collectBackImage: this.data.noCollectImage,
            });
            const load = this.refreshPage();
            const context = this.requestContext();
            if (restoreCollect) {
                Promise.resolve(load).then(() => {
                    if (this.isCurrent(context) && !this.data.userHasCollect && !this.data.goodsError) {
                        this.closeAttrOrCollect();
                    }
                });
            }
        } else if (this._shown) {
            this.loadCartCount();
        }
        this._shown = true;
    },
    /** 使所有尚未完成的读取和提交失效, 不取消服务端已接收的操作. */
    onUnload() {
        this._unloaded = true;
        this._epoch++;
    },
    /** 详情与可选辅助数据分别收尾, 辅助失败不遮挡商品正文. */
    refreshPage() {
        if (!this.data.id) {
            return;
        }
        const detail = this.getGoodsInfo();
        this.loadCartCount();
        return detail;
    },
    /** 读取详情及规格, 重试产生新代次以防旧响应覆盖最新结果. */
    async getGoodsInfo() {
        if (!this.data.id) {
            return;
        }
        const context = this.requestContext();
        const version = (this._detailVersion = (this._detailVersion || 0) + 1);
        this._customizationVersion = (this._customizationVersion || 0) + 1;
        this.setData({loading: true, goodsError: '', videoError: false, purchaseMode: '', customizationState: ''});
        try {
            const res = await util.request(api.GoodsDetail, {id: this.data.id});
            if (!this.isCurrent(context) || version !== this._detailVersion) {
                return;
            }
            if (res.code !== 0 || !res.data || !res.data.info) {
                throw new Error(res.msg || '商品暂时不可查看');
            }
            const detail = res.data;
            const purchaseMode = detail.purchaseMode;
            this.setData({
                goods: detail.info,
                purchaseMode,
                openAttr: purchaseMode === 'STANDARD' && this.data.openAttr,
                gallery: (detail.gallery || []).filter((photo) => photo?.imgUrl),
                galleryIndex: 0,
                attribute: pearlCatalog.parameters(detail.info).concat(detail.attribute || []),
                issueList: detail.issue || [],
                comment: detail.comment || {},
                brand: detail.brand || {},
                productList: detail.productList || [],
                userHasCollect: Number(detail.userHasCollect) === 1 ? 1 : 0,
                goodsDetailHtml: currentImageSources(detail.info.goodsDesc, api.ApiOrigin),
                number: 1,
                selectedTotal: '',
            });
            this.setDefSpecInfo(detail.specificationList || []);
            this.updateCollectImage();
            if (purchaseMode === 'CUSTOM') {
                this.loadCustomization();
            }
            this.getGoodsRelated();
            this.loadQuestions(1);
        } catch (error) {
            if (this.isCurrent(context) && version === this._detailVersion) {
                this.setData({goodsError: error.message || '商品暂时不可查看, 请重试'});
            }
        } finally {
            if (this.isCurrent(context) && version === this._detailVersion) {
                this.setData({loading: false});
            }
        }
    },
    /** 独立读取问答, 接口失败不遮挡商品详情及结算. */
    async loadQuestions(page) {
        if (this.data.questionsLoading) return;
        const context = this.requestContext();
        this.setData({questionsLoading: true, questionError: ''});
        try {
            const response = await util.request(api.GoodsQuestions, {goodsId: this.data.id, page}, 'GET');
            if (!this.isCurrent(context)) return;
            if (response.code !== 0) throw new Error(response.msg || '问答暂时无法读取');
            const records = response.data?.records || [];
            this.setData({
                questions: page > 1 ? this.data.questions.concat(records) : records,
                questionsPage: page,
                questionsTotal: response.data?.total || 0,
            });
        } catch (error) {
            if (this.isCurrent(context)) this.setData({questionError: error.message || '问答暂时无法读取'});
        } finally {
            if (this.isCurrent(context)) this.setData({questionsLoading: false});
        }
    },

    /** 继续读取当前商品已审核的问题. */
    moreQuestions() {
        return this.loadQuestions(this.data.questionsPage + 1);
    },

    /** 从第一批重新读取当前商品问答. */
    retryQuestions() {
        return this.loadQuestions(1);
    },

    /** 仅由用户手势打开提问表单. */
    toggleQuestion() {
        this.setData({questionOpen: !this.data.questionOpen});
    },

    /** 保存输入, 服务端失败后允许继续修改和重试. */
    inputQuestion(event) {
        if (!this.data.questionSending) this.setData({questionDraft: event.detail.value});
    },

    /** 提交问题后等待后台审核和回复. */
    async submitQuestion() {
        if (this.data.questionSending) return;
        const question = this.data.questionDraft.trim();
        if (!question || question.length > 500) {
            util.showErrorToast('请输入 1 到 500 字的商品问题');
            return;
        }
        const context = this.requestContext();
        if (!context.token) {
            wx.navigateTo({url: '/pages/auth/btnAuth/btnAuth?returnToPage=1'});
            return;
        }
        this.setData({questionSending: true});
        try {
            const response = await util.request(api.GoodsQuestions, {goodsId: this.data.id, question}, 'POST', 'application/json');
            if (!this.isCurrent(context)) return;
            if (response.code !== 0) throw new Error(response.msg || '提问提交失败');
            this.setData({questionOpen: false, questionDraft: ''});
            wx.showToast({title: '已提交审核', icon: 'success'});
        } catch (error) {
            if (this.isCurrent(context)) util.showErrorToast(error.message || '提问提交失败');
        } finally {
            if (this.isCurrent(context)) this.setData({questionSending: false});
        }
    },

    /** 游客不请求私人购物车, 数量读取失败可在下次进入页面时重试. */
    async loadCartCount() {
        const context = this.requestContext();
        if (!context.token) {
            this.setData({cartGoodsCount: 0});
            return;
        }
        const version = (this._cartVersion = (this._cartVersion || 0) + 1);
        try {
            const res = await util.request(api.CartGoodsCount);
            if (this.isCurrent(context) && version === this._cartVersion && res.code === 0) {
                this.setData({cartGoodsCount: res.data.cartTotal.goodsCount});
            }
        } catch (error) {
            // 辅助统计失败不改变购物车内容, 不阻断当前商品浏览.
        }
    },
    /** 仅定制商品查询配置, 失败时保留定制类型并提供重试. */
    async loadCustomization() {
        if (this.data.purchaseMode !== 'CUSTOM' || this.data.customizationState === 'loading') {
            return;
        }
        const context = this.requestContext();
        const version = (this._customizationVersion = (this._customizationVersion || 0) + 1);
        this.setData({customizationState: 'loading'});
        try {
            const res = await util.request(api.CustomizationConfig, {goodsId: this.data.id}, 'GET');
            if (this.isCurrent(context) && version === this._customizationVersion) {
                const ready = res.code === 0 && res.data?.product && res.data?.options?.length;
                this.setData({customizationState: ready ? 'ready' : 'unavailable'});
            }
        } catch (error) {
            if (this.isCurrent(context) && version === this._customizationVersion) {
                this.setData({customizationState: 'unavailable'});
            }
        }
    },
    /** 推荐有独立失败提示和重试, 不影响商品正文及购买. */
    async getGoodsRelated() {
        const context = this.requestContext();
        const version = (this._relatedVersion = (this._relatedVersion || 0) + 1);
        this.setData({relatedError: ''});
        try {
            const res = await util.request(api.GoodsRelated, {id: this.data.id});
            if (!this.isCurrent(context) || version !== this._relatedVersion) {
                return;
            }
            if (res.code !== 0) {
                throw new Error(res.msg || '推荐商品暂时不可查看');
            }
            this.setData({relatedGoods: (res.data.goodsList || []).filter((row) => Number(row.id) !== Number(this.data.id))});
        } catch (error) {
            if (this.isCurrent(context) && version === this._relatedVersion) {
                this.setData({relatedError: error.message || '推荐商品加载失败'});
            }
        }
    },
    /** 视频失败仅影响视频区域, 保留图片与购买入口. */
    handleVideoError() {
        this.setData({videoError: true});
    },
    /** 商品图片加载失败时替换为本地占位图. */
    handleImageError(event) {
        const type = event.currentTarget.dataset.imageType;
        const index = Number(event.currentTarget.dataset.index || 0);
        const paths = {
            gallery: `gallery[${index}].imgUrl`,
            related: `relatedGoods[${index}].listPicUrl`,
            goods: 'goods.listPicUrl',
        };
        if (paths[type]) {
            this.setData({[paths[type]]: '/static/images/logo.png'});
        }
    },
    /** 只自动选择单值规格, 多值规格保持用户主动选择. */
    setDefSpecInfo(specifications) {
        this._skuIndex = sku.prepare(this.data.productList, specifications);
        this.setData({
            specificationList: specifications.map((group) => ({
                ...group,
                valueList: group.valueList.map((value) => ({
                    ...value,
                    checked: group.valueList.length === 1,
                })),
            })),
        });
        this.changeSpecInfo();
    },
    /** 切换可用规格, 已选项始终允许取消, 提交过程中冻结购买参数. */
    clickSkuValue(event) {
        if (this.data.submitting) {
            return;
        }
        const {nameId, valueId} = event.currentTarget.dataset;
        const group = this.data.specificationList.find(
            (item) => String(item.specificationId) === String(nameId)
        );
        const value = group && group.valueList.find((item) => String(item.id) === String(valueId));
        if (!value || (value.disabled && !value.checked)) {
            return;
        }
        const checked = !value.checked;
        group.valueList.forEach((item) => {
            item.checked = item === value && checked;
        });
        this.changeSpecInfo();
    },
    /** 同步候选可用性、选中价格库存及数量, 未知SKU不可购买. */
    changeSpecInfo() {
        const specifications = sku.updateAvailability(this.data.specificationList, this._skuIndex);
        const selected = sku.selections(specifications);
        const product = selected.every(Boolean) ? sku.findProduct(this._skuIndex, selected) : null;
        const stock = sku.availableStock(product);
        const number = Math.max(1, Math.min(this.data.number, stock || 1));
        const labels = specifications.flatMap((group) =>
            group.valueList.filter((value) => value.checked).map((value) => value.value)
        );
        this.setData({
            specificationList: specifications,
            variableSpecs: specifications.some((group) => group.valueList.length > 1),
            selectedProduct: product,
            selectedStock: stock,
            selectedTotal: stock > 0 ? this.selectedAmount(product, number) : '',
            number,
            checkedSpecText: labels.filter((label) => !['标准款', '默认规格'].includes(label)).join(' / '),
        });
    },
    /** 使用当前收藏及面板状态更新图标. */
    updateCollectImage() {
        this.setData({
            collectBackImage: this.data.openAttr
                ? '/static/images/detail_back.png'
                : this.data.userHasCollect
                  ? this.data.hasCollectImage
                  : this.data.noCollectImage,
        });
    },
    /** 初次点击购买只打开规格面板, 不隐式提交. */
    switchAttrPop() {
        if (this.data.purchaseMode === 'STANDARD' && !this.data.loading && !this.data.goodsError && !this.data.submitting) {
            this.setData({openAttr: true});
            this.updateCollectImage();
        }
    },
    /** 关闭面板或串行切换收藏, 失败保留原状态供重试. */
    async closeAttrOrCollect() {
        if (this.data.submitting) {
            return;
        }
        if (this.data.openAttr) {
            this.setData({openAttr: false});
            this.updateCollectImage();
            return;
        }
        if (this.data.collecting || this.data.loading || this.data.goodsError) {
            return;
        }
        const context = this.requestContext();
        if (!context.token) {
            if (this._collectLogin) return;
            this._collectLogin = true;
            wx.navigateTo({
                url: '/pages/auth/btnAuth/btnAuth?returnToPage=1',
                fail: () => { this._collectLogin = false; },
            });
            return;
        }
        this.setData({collecting: true});
        try {
            const res = await util.request(
                api.CollectAddOrDelete,
                {typeId: 0, valueId: this.data.id},
                'POST',
                'application/json'
            );
            if (!this.isCurrent(context)) {
                return;
            }
            if (res.code !== 0) {
                throw new Error(res.msg || '收藏操作失败');
            }
            this.setData({userHasCollect: res.data.type === 'add' ? 1 : 0});
            this.updateCollectImage();
        } catch (error) {
            if (this.isCurrent(context)) {
                util.showErrorToast(error.message || '收藏操作失败, 请重试');
            }
        } finally {
            if (this.isCurrent(context)) {
                this.setData({collecting: false});
            }
        }
    },
    /** 两种入口共用完整规格和数量校验, 最终价格库存仍由服务器复核. */
    async submitPurchase(buyNow) {
        if (this.data.purchaseMode !== 'STANDARD' || this.data.loading || this.data.goodsError || this.data.submitting) {
            return;
        }
        if (!this.data.openAttr && (this.data.variableSpecs || this.data.productList.length !== 1)) {
            this.switchAttrPop();
            return;
        }
        const selected = sku.selections(this.data.specificationList);
        const product = selected.every(Boolean) ? sku.findProduct(this._skuIndex, selected) : null;
        if (!selected.every(Boolean)) {
            util.showErrorToast('请选择完整规格');
            return;
        }
        if (!product || sku.availableStock(product) < this.data.number) {
            util.showErrorToast('该规格库存不足, 请重新选择');
            return;
        }
        if (!Number.isSafeInteger(this.data.number) || this.data.number < 1) {
            util.showErrorToast('购买数量须为1到9999');
            return;
        }
        const context = this.requestContext();
        this._cartVersion = (this._cartVersion || 0) + 1;
        this.setData({submitting: true});
        try {
            const res = await util.request(
                buyNow ? api.BuyAdd : api.CartAdd,
                {goodsId: this.data.goods.id, number: this.data.number, productId: product.id,
                    ...(buyNow && this._sourcePost ? {sourcePostId: this._sourcePost} : {})},
                'POST',
                'application/json'
            );
            if (!this.isCurrent(context)) {
                return;
            }
            if (res.code !== 0) {
                throw new Error(res.msg || '提交失败');
            }
            if (buyNow) {
                if (!res.data.checkoutId) {
                    throw new Error('购买信息不可用, 请重试');
                }
                await new Promise((resolve, reject) =>
                    wx.navigateTo({
                        url:
                            '/pages/shopping/checkout/checkout?isBuy=true&checkoutId=' +
                            encodeURIComponent(res.data.checkoutId),
                        success: resolve,
                        fail: () => reject(new Error('结算页面打开失败, 请重试')),
                    })
                );
            } else {
                this.setData({cartGoodsCount: res.data.cartTotal.goodsCount});
                this.setData({cartAdded: true});
            }
            if (this.isCurrent(context)) {
                this.setData({openAttr: false});
                this.updateCollectImage();
            }
        } catch (error) {
            if (this.isCurrent(context)) {
                util.showErrorToast(error.message || '提交失败, 请重试');
            }
        } finally {
            if (this.isCurrent(context)) {
                this.setData({submitting: false});
            }
        }
    },
    /** 立即购买只创建本人结算上下文, 商品页不直接发起支付. */
    buyGoods() {
        return this.submitPurchase(true);
    },
    /** 加购物车失败不自动重试, 用户确认后可再次提交. */
    addToCart() {
        return this.submitPurchase(false);
    },
    /** 同步轮播位置, 让看大图与直接点击当前图片打开同一张原图. */
    onGalleryChange(event) {
        const index = event.detail.current;
        if (Number.isInteger(index) && this.data.gallery[index] && index !== this.data.galleryIndex) {
            this.setData({galleryIndex: index});
        }
    },
    /** 支持主图完整预览, 只预览页面实际展示的图片. */
    previewGallery(event) {
        const photoUrl = (url) => {
            const origin = api.ApiOrigin;
            const jpeg = bundledPhotos.jpegPath(url, origin);
            if (jpeg) return origin + jpeg;
            return url.startsWith('/upload/') ? origin + url : url;
        };
        const gallery = this.data.gallery.map((photo) => photo.imgUrl).filter(Boolean);
        const fallback = this.data.goods.primaryPicUrl || this.data.goods.listPicUrl;
        const urls = (gallery.length ? gallery : fallback ? [fallback] : []).map(photoUrl);
        const tapped = event.currentTarget.dataset.url;
        const current = tapped ? photoUrl(tapped) : urls[this.data.galleryIndex] || urls[0];
        if (urls.includes(current)) wx.previewImage({urls, current});
    },

    /** 使用整数分维护单价和数量的界面合计, 后端仍校验交易金额. */
    selectedAmount(product, number) {
        const amount = Number(product?.retailPrice);
        return Number.isFinite(amount) && amount >= 0 && Number.isSafeInteger(number)
            ? (Math.round(amount * 100) * number / 100).toFixed(2) : '';
    },

    /** 数量不低于一件, 提交时不改变购买数量. */
    cutNumber() {
        if (!this.data.submitting) {
            const number = Math.max(1, this.data.number - 1);
            this.setData({number, selectedTotal: this.selectedAmount(this.data.selectedProduct, number)});
        }
    },
    /** 选中在库SKU后允许增加数量, 同时限制服务端数量上限. */
    addNumber() {
        if (this.data.submitting) {
            return;
        }
        if (this.data.number >= this.data.selectedStock) {
            util.showErrorToast(
                this.data.selectedProduct ? '已达该规格可购买数量' : '请先选择完整规格'
            );
            return;
        }
        const number = this.data.number + 1;
        this.setData({number, selectedTotal: this.selectedAmount(this.data.selectedProduct, number)});
    },
    /** 跳转到独立购物车页面. */
    openCartPage() {
        wx.navigateTo({url: '/pages/cart/cart'});
    },
    /** 将明确商品编号传给常驻DIY页签, 由设计页负责读取和校验. */
    openDesigner() {
        if (this.data.purchaseMode !== 'CUSTOM' || this.data.customizationState !== 'ready') {
            return;
        }
        wx.navigateTo({url: '/pages/designer/designer?goodsId=' + this.data.id});
    },
});
