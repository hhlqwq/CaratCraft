const api = require('../../../config/api.js');
const util = require('../../../utils/util.js');

const statusNames = {
    SUBMITTED: '等待商家审核',
    CHANGES: '待修改后重新提交',
    DECLINED: '等待商家重新报价',
    QUOTED: '待确认报价',
    ACCEPTED: '已确认报价',
    ORDERED: '已进入订单',
};

/** 将申请状态及时间转换为个人中心显示字段. */
function presentRequest(item) {
    const expired = item.quoteExpired && ['ACCEPTED', 'QUOTED'].includes(item.status);
    return {...item, statusText: item.hasIntent ? '已提交购买需求'
        : expired ? '等待更新报价' : statusNames[item.status] || '待确认状态'};
}

/** 已确认报价仍须具备当前版本、有效期和主规格才能进入结算. */
function checkoutBlock(detail) {
    if (detail.purchaseIntent || detail.hasIntent) return '已提交购买需求';
    if (!detail.quote) return '当前没有可用的正式报价，请联系商家更新。';
    if (detail.quote.expired) return '这份报价已过期，请联系商家重新报价。';
    if (!detail.primaryProductId) return '商家尚未配置该款式的购买规格，请联系商家处理。';
    return '';
}

/** 读取统一接口结果, 由列表或详情呈现失败原因. */
async function fetchData(url, method, payload) {
    const response = await util.request(url, payload || {}, method, 'application/json');
    if (response.code !== 0) {
        throw new Error(response.msg || '暂时无法处理，请重试');
    }
    return response.data;
}

Page({
    data: {id: 0, submitted: false, loading: true, acting: false, error: '', actionError: '', rows: [], detail: null},

    /** 支持列表入口和申请提交后的详情直达. */
    onLoad(query) {
        const id = Number(query.id || 0);
        this.setData({id: Number.isSafeInteger(id) && id > 0 ? id : 0, submitted: query.submitted === '1'});
    },

    /** 从编辑器或订单页返回后刷新申请状态. */
    onShow() {
        this.load();
    },

    /** 请求回调使用序号, 离页或跳转后不会覆盖当前申请. */
    onUnload() {
        this.sequence = (this.sequence || 0) + 1;
    },

    /** 按登录身份读取本人申请列表或选定详情. */
    async load(append = false) {
        append = append === true && this.data.rows.length > 0;
        const sequence = (this.sequence || 0) + 1;
        this.sequence = sequence;
        const {id} = this.data;
        const token = wx.getStorageSync('token') || '';
        if (this.readToken !== token) {
            append = false;
            this.readToken = token;
            this.setData({detail: null, rows: [], actionError: ''});
        }
        if (!token) {
            this.setData({signInRequired: true, loading: false, error: '', detail: null, rows: []});
            return;
        }
        const current = () => sequence === this.sequence && token === wx.getStorageSync('token');
        this.setData({signInRequired: false, loading: !append, loadingMore: append, moreError: '', error: ''});
        try {
            const result = await fetchData(api.CustomRequests + (id ? '/' + id : append ? '?beforeId=' + this.data.rows[this.data.rows.length - 1].id : ''), 'GET');
            if (!current()) {
                return;
            }
            if (id) {
                const quote = result.quotes.find(
                    (row) =>
                        row.version === result.request.quoteVersion &&
                        row.designRevision === result.request.designRevision
                );
                this.setData({
                    detail: {
                        ...result,
                        request: presentRequest({...result.request, quoteExpired: quote?.expired,
                            hasIntent: Boolean(result.purchaseIntent)}),
                        intentLabel: {PENDING:'等待商家联系', CONTACTED:'商家已联系，待确认', CONFIRMED:'商家已确认需求'}[result.purchaseIntent?.status],
                        canContinue: ['QUOTED', 'ACCEPTED'].includes(result.request.status)
                            && !checkoutBlock({...result, quote}),
                        quote: quote || null,
                        checkoutBlock: checkoutBlock({...result, quote}),
                        events: result.events.map((event) => ({
                            ...event,
                            label: statusNames[event.action] || '申请更新',
                        })),
                    },
                });
            } else {
                const rows = result.map(presentRequest);
                this.setData({rows: append ? this.data.rows.concat(rows) : rows, hasMore: rows.length === 50, detail: null});
            }
        } catch (error) {
            if (current()) {
                this.setData(append ? {moreError: '加载失败，点此重试'} : {error: error.message, detail: null, rows: []});
            }
        } finally {
            if (current()) {
                this.setData({loading: false, loadingMore: false});
            }
        }
    },

    /** 保留已读列表, 从最后一条申请继续往前读取. */
    loadMore() {
        if (!this.data.loadingMore && this.data.hasMore) return this.load(true);
    },

    /** 下拉时主动重新读取服务器状态. */
    async onPullDownRefresh() {
        try {
            await this.load();
        } finally {
            wx.stopPullDownRefresh();
        }
    },

    /** 按需展开费用明细, 不重新拉取整份申请. */
    toggleFees() {
        this.setData({showFees: !this.data.showFees});
    },

    /** 从列表查看一项本人申请. */
    open(event) {
        wx.navigateTo({
            url: '/pages/ucenter/customRequests/index?id=' + event.currentTarget.dataset.id,
        });
    },

    /** 按当前显示的报价版本提交决定. */
    async decide(event) {
        const {id, detail, acting} = this.data;
        const accepted = event.currentTarget.dataset.accept === 'yes';
        const token = wx.getStorageSync('token');
        if (acting || !token || !detail?.quote || detail.purchaseIntent || (accepted && checkoutBlock(detail))) {
            return;
        }
        const sequence = this.sequence;
        this.setData({acting: true, actionError: ''});
        try {
            await fetchData(api.CustomRequests + '/' + id + '/decision', 'POST', {
                version: detail.quote.version,
                accepted,
            });
            if (sequence !== this.sequence || token !== wx.getStorageSync('token')) return;
            const reading = this.load();
            const refreshed = this.sequence;
            await reading;
            if (refreshed !== this.sequence || token !== wx.getStorageSync('token')) return;
            if (accepted && !this.data.error && this.data.detail?.request.status === 'ACCEPTED'
                && !this.data.detail.checkoutBlock) {
                await this.openCheckoutFor(this.data.detail, token, refreshed);
            }
        } catch (error) {
            if (token === wx.getStorageSync('token')) this.setData({actionError: error.message});
        } finally {
            this.setData({acting: false});
        }
    },

    /** 将已确认申请交给现有立即购买和订单支付流程. */
    async checkout() {
        const {detail, acting} = this.data;
        const token = wx.getStorageSync('token');
        if (acting || !token || detail?.request.status !== 'ACCEPTED' || checkoutBlock(detail)) {
            return;
        }
        this.setData({acting: true, actionError: ''});
        try {
            await this.openCheckoutFor(detail, token, this.sequence);
        } catch (error) {
            if (token === wx.getStorageSync('token')) this.setData({actionError: error.message});
        } finally {
            this.setData({acting: false});
        }
    },

    /** 使用服务端颁发的购买上下文, 离页或换号后忽略旧响应. */
    async openCheckoutFor(detail, token, sequence) {
        const {checkoutId} = await fetchData(api.BuyAdd, 'POST', {
            goodsId: detail.request.goodsId,
            productId: detail.primaryProductId,
            number: 1,
            designSnapshotId: detail.request.snapshotId,
        });
        if (this.sequence !== sequence || token !== wx.getStorageSync('token')) return;
        if (!checkoutId) throw new Error('暂未生成结算信息，请从当前报价重新进入');
        wx.navigateTo({
            url: '/pages/shopping/checkout/checkout?isBuy=true&checkoutId='
                + encodeURIComponent(checkoutId) + '&designSnapshotId=' + detail.request.snapshotId,
        });
    },

    /** 回到现有三维编辑器处理商家的修改建议. */
    revise() {
        const request = this.data.detail.request;
        wx.navigateTo({url: '/pages/designer/designer?snapshotId=' + request.snapshotId});
    },

    /** 使用原有订单页查看付款与制作进度. */
    order() {
        wx.navigateTo({
            url: '/pages/ucenter/orderDetail/orderDetail?id=' + this.data.detail.request.orderId,
        });
    },
});
