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
    return {...item, statusText: statusNames[item.status] || '待确认状态'};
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
    async load() {
        const sequence = (this.sequence || 0) + 1;
        this.sequence = sequence;
        const {id} = this.data;
        if (!wx.getStorageSync('token')) {
            this.setData({loading: false, error: '请先登录查看定制申请'});
            return;
        }
        this.setData({loading: true, error: ''});
        try {
            const result = await fetchData(api.CustomRequests + (id ? '/' + id : ''), 'GET');
            if (sequence !== this.sequence) {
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
                        request: presentRequest(result.request),
                        quote: quote || null,
                        events: result.events.map((event) => ({
                            ...event,
                            label: statusNames[event.action] || '申请更新',
                        })),
                    },
                });
            } else {
                this.setData({rows: result.map(presentRequest), detail: null});
            }
        } catch (error) {
            if (sequence === this.sequence) {
                this.setData({error: error.message, detail: null, rows: []});
            }
        } finally {
            if (sequence === this.sequence) {
                this.setData({loading: false});
            }
        }
    },

    /** 下拉时主动重新读取服务器状态. */
    async onPullDownRefresh() {
        try {
            await this.load();
        } finally {
            wx.stopPullDownRefresh();
        }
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
        if (acting || !detail?.quote) {
            return;
        }
        this.setData({acting: true, actionError: ''});
        try {
            await fetchData(api.CustomRequests + '/' + id + '/decision', 'POST', {
                version: detail.quote.version,
                accepted: event.currentTarget.dataset.accept === 'yes',
            });
            await this.load();
        } catch (error) {
            this.setData({actionError: error.message});
        } finally {
            this.setData({acting: false});
        }
    },

    /** 将已确认申请交给现有立即购买和订单支付流程. */
    async checkout() {
        const {detail, acting} = this.data;
        if (acting || !detail?.primaryProductId || detail.quote?.expired) {
            return;
        }
        this.setData({acting: true, actionError: ''});
        try {
            const {checkoutId} = await fetchData(api.BuyAdd, 'POST', {
                goodsId: detail.request.goodsId,
                productId: detail.primaryProductId,
                number: 1,
                designSnapshotId: detail.request.snapshotId,
            });
            wx.navigateTo({
                url:
                    '/pages/shopping/checkout/checkout?isBuy=true&checkoutId=' +
                    encodeURIComponent(checkoutId) +
                    '&designSnapshotId=' +
                    detail.request.snapshotId,
            });
        } catch (error) {
            this.setData({actionError: error.message});
        } finally {
            this.setData({acting: false});
        }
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
