const util = require('../../../utils/util.js');
const api = require('../../../config/api.js');
const {withPageReads, readPage} = require('../../../services/page-read.js');
const {performPageAction} = require('../../../services/page-action.js');
const app = getApp();

/** 同时决定底栏提示和提交资格, 与服务端的手机号和须知检查保持一致. */
function checkoutIssue(data) {
    if (data.createdOrderId || data.submittedIntentId || !data.checkoutReady) return null;
    if (data.designQuote && !data.customTerms) {
        return {target: 'merchant-terms', message: '商家尚未发布定制购买须知，请联系商家。发布后返回本页刷新。'};
    }
    if (data.commerceMode === 'ONLINE' && data.paymentAvailable === false) {
        return {target: 'merchant-payment', message: '店铺选择了在线支付，但微信支付尚未就绪。请联系商家。'};
    }
    if (!data.checkedAddress.id) return {target: 'shipping-address', message: '请选择收货信息。'};
    if (data.commerceMode === 'CONTACT' && !/^1[3-9]\d{9}$/.test(data.checkedAddress.telNumber || '')) {
        return {target: 'shipping-address', message: '收货电话不完整，请修改或换一个地址。'};
    }
    if (data.commerceMode === 'CONTACT' && !data.contactConsent) {
        return {target: 'contact-consent', message: '请同意商家使用收货电话联系你。'};
    }
    if (data.designQuote && data.customTermsVersion !== data.customTerms.version) {
        return {target: 'customer-terms', message: '请阅读并同意当前版本的定制购买须知。'};
    }
    return null;
}

Page(
    withPageReads({
        data: {
            checkedGoodsList: [],
            checkedAddress: {},
            checkedCoupon: [],
            couponList: [],
            goodsTotalPrice: null,
            freightPrice: null,
            couponPrice: null,
            orderTotalPrice: null,
            actualPrice: null,
            addressId: 0,
            couponId: 0,
            couponDesc: '',
            couponCode: '',
            isBuy: false,
            buyType: 'cart',
            checkoutId: '',
            requestKey: '',
            designSnapshotId: null,
            checkoutReady: false,
            createdOrderId: null,
            commerceMode: '',
            attempted: false,
            contactConsent: false,
            submittedIntentId: null,
            designQuote: null,
            customTerms: null,
            customTermsVersion: 0,
            issue: null,
            checkoutFailure: '',
            submissionFailure: '',
            showMaterials: false,
        },
        /** 每次新结算建立独立提交键, 不复用其他页面的购买意图. */
        onLoad(options) {
            const isBuy = options.isBuy === true || options.isBuy === 'true';
            this.setData({
                isBuy,
                buyType: isBuy ? 'buy' : 'cart',
                checkoutId: options.checkoutId || '',
                designSnapshotId: isBuy ? Number(options.designSnapshotId || 0) || null : null,
                requestKey:
                    'checkout_' + Date.now().toString(36) + Math.random().toString(36).slice(2, 12),
            });
            wx.removeStorageSync('addressId');
            this._addressContact = '';
            this._designPhoneRead = null;
            app.globalData.userCoupon = 'NO_USE_COUPON';
            app.globalData.selectedCoupon = {};
        },
        /** 返回结算页重读选择, 已创建订单则保留继续付款入口. */
        async onShow() {
            if (this.data.createdOrderId) {
                return;
            }
            this.getCouponData();
            const selected = Number(wx.getStorageSync('addressId'));
            this.setData({
                addressId: Number.isSafeInteger(selected) && selected > 0 ? selected : 0,
            });
            await this.getCheckoutInfo();
        },
        /** 只接受本次服务端结算结果, 加载与失败时立即废弃旧价格. */
        getCheckoutInfo() {
            if (this.data.createdOrderId || this.data.submittedIntentId) {
                return Promise.resolve(false);
            }
            this.setData({
                checkoutReady: false,
                issue: null,
                checkoutFailure: '',
                submissionFailure: '',
                actualPrice: null,
                checkedAddress: {},
                checkedGoodsList: [],
                designQuote: null,
            });
            return readPage(
                this,
                'checkout',
                () =>
                    util.request(api.CartCheckout, {
                        addressId: this.data.addressId,
                        couponId: this.data.couponId,
                        type: this.data.buyType,
                        checkoutId: this.data.checkoutId,
                    }),
                (res) => {
                    const data = res.data;
                    if (
                        !data ||
                        !Array.isArray(data.checkedGoodsList) ||
                        data.checkedGoodsList.length === 0 ||
                        !data.checkedAddress ||
                        !/^\d+(\.\d{1,2})?$/.test(String(data.actualPrice))
                    ) {
                        throw new Error('结算信息无效, 请重新选择商品');
                    }
                    const snapshot = Number(data.designSnapshotId || 0) || null;
                    if (this.data.designSnapshotId && snapshot !== this.data.designSnapshotId) {
                        throw new Error('设计与购买信息不一致, 请重新结算');
                    }
                    if (snapshot && !(Number(data.designQuote?.formalQuoteVersion) > 0)) {
                        throw new Error('未找到这份设计的正式报价，请返回定制申请核对');
                    }
                    const terms = Number(data.customPurchaseTerms?.version) > 0
                        ? {...data.customPurchaseTerms, version: Number(data.customPurchaseTerms.version)}
                        : null;
                    const quoteVersion = Number(data.designQuote?.formalQuoteVersion) || null;
                    const addressContact = data.checkedAddress.id + ':' + (data.checkedAddress.telNumber || '');
                    const quoteKey = snapshot ? snapshot + ':' + quoteVersion : 'goods';
                    const sameQuote = this._lastQuoteKey === quoteKey;
                    this._lastQuoteKey = quoteKey;
                    const contactConsent = sameQuote && addressContact === this._addressContact && this.data.contactConsent;
                    this._addressContact = addressContact;
                    this.setData({
                        contactConsent,
                        checkedGoodsList: data.checkedGoodsList.map((item) => ({
                            ...item,
                            goodsName: item.goodsName || data.designQuote?.goodsName || (snapshot ? '定制项链' : '商品'),
                            linePrice: (Math.round(Number(item.retailPrice) * 100) * Number(item.number) / 100).toFixed(2),
                        })),
                        commerceMode: data.commerceMode || 'ONLINE',
                        paymentAvailable: data.paymentAvailable !== false,
                        checkedAddress: data.checkedAddress,
                        checkedCoupon: data.checkedCoupon || [],
                        couponList: data.couponList || [],
                        goodsTotalPrice: data.goodsTotalPrice,
                        freightPrice: data.freightPrice,
                        couponPrice: data.couponPrice,
                        orderTotalPrice: data.orderTotalPrice,
                        actualPrice: data.actualPrice,
                        addressId: Number(data.checkedAddress.id) || 0,
                        designSnapshotId: snapshot || this.data.designSnapshotId,
                        designQuote: data.designQuote ? {...data.designQuote, formalQuoteVersion: quoteVersion,
                            finishedCm: data.designQuote.sizing?.estimatedFinishedLengthMm > 0
                                ? Number(data.designQuote.sizing.estimatedFinishedLengthMm) / 10 : null,
                        } : null,
                        customTerms: terms,
                        customTermsVersion:
                            sameQuote && terms?.version === this.data.customTermsVersion
                                ? this.data.customTermsVersion
                                : 0,
                        checkoutFailure: '',
                        checkoutReady: true,
                    });
                    this.refreshCheckoutIssue();
                    this._designPhoneRead = snapshot && !data.checkedAddress.id
                        ? this.readDesignContact(snapshot, quoteVersion) : null;
                },
                (error) => this.setData({checkoutFailure: error.message}),
            );
        },
        /** 本人定制号码可作为新收货地址的可编辑初始值. */
        async readDesignContact(designId, quoteVersion) {
            const token = wx.getStorageSync('token') || '';
            try {
                const result = await util.request(api.PurchaseIntents + '/design-contact', {designId, quoteVersion},
                    'GET', 'application/json', true);
                if (token === wx.getStorageSync('token') && this._pageReads?.alive && result.code === 0) {
                    return result.data?.phone || '';
                }
            } catch {
                // 旧申请的号码不可读取时仍可新增地址.
            }
            return '';
        },
        /** 仅保存顾客主动确认且实际展示的定制须知版本. */
        acceptCustomTerms(event) {
            this.setData({
                customTermsVersion: event.detail.value.includes('agree')
                    ? this.data.customTerms?.version || 0
                    : 0,
            });
            this.refreshCheckoutIssue();
        },

        /** 每次顾客修改信息或读取新报价后重新计算当前待补项. */
        refreshCheckoutIssue() {
            this.setData({issue: checkoutIssue(this.data), submissionFailure: ''});
        },

        /** 固定栏将顾客送到具体字段或商家配置提示, 不发送写请求. */
        showCheckoutIssue() {
            const current = checkoutIssue(this.data);
            if (!current) return;
            this.setData({attempted: true, issue: current});
            if (current.target === 'shipping-address') return this.data.checkedAddress.id ? this.selectAddress() : this.addAddress();
            wx.pageScrollTo?.({selector: '#' + current.target, duration: 180});
        },

        /** 报价详情可按需展开, 不影响已确认费用和提交资格. */
        toggleMaterials() {
            this.setData({showMaterials: !this.data.showMaterials});
        },
        /** 同步本次主动选择的优惠券, 不把空字符串当作数字提交. */
        getCouponData() {
            const selected = app.globalData.selectedCoupon || {};
            if (app.globalData.userCoupon === 'USE_COUPON') {
                const id = Number(selected.user_coupon_id);
                this.setData({
                    couponDesc: selected.name || '',
                    couponId: Number.isSafeInteger(id) && id > 0 ? id : 0,
                });
            } else {
                this.setData({couponDesc: '不使用优惠券', couponId: 0});
            }
        },
        /** 只在可编辑状态选择地址, 不干扰已提交的购买意图. */
        selectAddress() {
            if (!this.data.actionBusy && !this.data.createdOrderId) {
                wx.navigateTo({url: '/pages/shopping/address/address'});
            }
        },
        /** 在结算前补充本人地址. */
        addAddress() {
            if (!this.data.actionBusy && !this.data.createdOrderId) {
                const token = wx.getStorageSync('token') || '';
                const stored = wx.getStorageSync('userInfo') || {};
                const to = this._designPhoneRead || Promise.resolve('');
                wx.navigateTo({url: '/pages/shopping/addressAdd/addressAdd',
                    success: ({eventChannel}) => {
                        to.then((previous) => {
                            if (token === wx.getStorageSync('token')) {
                                eventChannel.emit('prefillRecipient', previous || stored.contactPhone || stored.phone || '');
                            }
                        });
                    },
                });
            }
        },
        /** 仅在提交前进入优惠券选择页. */
        tapCoupon() {
            if (!this.data.actionBusy && !this.data.createdOrderId) {
                wx.navigateTo({
                    url:
                        '../selCoupon/selCoupon?buyType=' +
                        encodeURIComponent(this.data.buyType) +
                        '&checkoutId=' +
                        encodeURIComponent(this.data.checkoutId || ''),
                });
            }
        },
        /** 已创建订单只进入统一支付页, 导航失败也不能再次下单. */
        continuePayment() {
            if (
                this.data.actionBusy ||
                !this.data.createdOrderId ||
                !this._pageReads?.alive ||
                this._readToken !== (wx.getStorageSync('token') || '')
            ) {
                return false;
            }
            const context = this._pageReads;
            const token = this._readToken;
            this.setData({actionBusy: true});
            wx.redirectTo({
                url: '/pages/pay/pay?orderId=' + this.data.createdOrderId,
                fail: () => {
                    if (
                        this._pageReads === context &&
                        context.alive &&
                        token === (wx.getStorageSync('token') || '')
                    ) {
                        util.showErrorToast('订单已创建, 可重试进入付款或从我的订单继续');
                    }
                },
                complete: () => {
                    if (
                        this._pageReads === context &&
                        context.alive &&
                        token === (wx.getStorageSync('token') || '')
                    ) {
                        this.setData({actionBusy: false});
                    }
                },
            });
            return true;
        },
        /** 顾客可随时撤回当前尚未提交的联系授权. */
        allowContact(event) {
            this.setData({contactConsent: event.detail.value.includes('agree')});
            this.refreshCheckoutIssue();
        },

        /** 复用当前核价及提交保护, 成功后打开需求详情. */
        submitContact() {
            if (this.data.actionBusy || !this.data.checkoutReady || this.data.submittedIntentId) return false;
            const valid = () => this.data.commerceMode === 'CONTACT' && this.data.checkoutReady
                && !this.data.submittedIntentId && !checkoutIssue(this.data);
            if (!valid()) {
                this.showCheckoutIssue();
                return false;
            }
            this.setData({submissionFailure: ''});
            return performPageAction(this, {
                canRun: valid,
                onError: (submissionFailure) => this.setData({submissionFailure}),
                request: () => util.request(api.PurchaseIntents, {
                    addressId: this.data.addressId,
                    checkout: {
                        type: this.data.buyType,
                        checkoutId: this.data.checkoutId,
                        requestKey: this.data.requestKey,
                        expectedAmount: this.data.actualPrice,
                        items: this.data.checkedGoodsList.map(({goodsId, productId, number}) => ({goodsId, productId, number})),
                        consent: this.data.contactConsent,
                        designId: this.data.designSnapshotId,
                        quoteVersion: this.data.designQuote?.formalQuoteVersion ?? null,
                        termsVersion: this.data.customTermsVersion || null,
                    },
                }, 'POST', 'application/json'),
                onSuccess: ({data}) => {
                    const id = Number(data?.id);
                    if (!Number.isSafeInteger(id) || id < 1) throw new Error('请到购买需求列表核对提交状态');
                    this.setData({submittedIntentId: id, contactConsent: false});
                    this.showContactResult();
                },
            });
        },

        /** 跳转失败时仍可从本页打开已提交记录. */
        showContactResult() {
            if (this.data.submittedIntentId) {
                wx.redirectTo({url: '/pages/ucenter/purchaseIntents/index?id=' + this.data.submittedIntentId + '&submitted=1'});
            }
        },

        /** 提交冻结商品明细并从确认阶段防重, 所有迟到写入结果均核对账号与页面. */
        async submitOrder() {
            if (this.data.commerceMode === 'CONTACT') return this.submitContact();
            if (this.data.createdOrderId) {
                return this.continuePayment();
            }
            if (!this.data.checkoutReady || this.data.readLoading || this.data.readError) return false;
            if (checkoutIssue(this.data)) {
                this.showCheckoutIssue();
                return false;
            }
            this.setData({submissionFailure: ''});
            const succeeded = await performPageAction(this, {
                canRun: () =>
                    this.data.checkoutReady && this.data.addressId > 0
                    && !this.data.createdOrderId && !checkoutIssue(this.data),
                onError: (submissionFailure) => this.setData({submissionFailure}),
                request: () =>
                    util.request(
                        api.OrderSubmit,
                        {
                            addressId: this.data.addressId,
                            couponId: this.data.couponId,
                            type: this.data.buyType,
                            checkoutId: this.data.checkoutId,
                            requestKey: this.data.requestKey,
                            expectedActualPrice: this.data.actualPrice,
                            designSnapshotId: this.data.designSnapshotId,
                            ...(this.data.designQuote
                                ? {customTermsVersion: this.data.customTermsVersion}
                                : {}),
                            expectedItems: this.data.checkedGoodsList.map((item) => ({
                                goodsId: item.goodsId,
                                productId: item.productId,
                                number: item.number,
                            })),
                        },
                        'POST',
                        'application/json'
                    ),
                onSuccess: (res) => {
                    const id = Number(res.data?.orderInfo?.id);
                    if (!Number.isSafeInteger(id) || id < 1) {
                        throw new Error('订单返回信息异常, 请先从我的订单核对');
                    }
                    this.setData({createdOrderId: id, checkoutReady: false});
                    wx.removeStorageSync('designSnapshotId');
                    wx.removeStorageSync('designQuote');
                },
            });
            if (succeeded) {
                this.continuePayment();
            }
            return succeeded;
        },
    })
);
