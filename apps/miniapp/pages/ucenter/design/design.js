const util = require('../../../utils/util.js');
const api = require('../../../config/api.js');

/** 只换算快照的展示单位, 不改动原始毫米值. */
function lengthLabel(sizing) {
    const finished = Number(sizing?.estimatedFinishedLengthMm);
    const mm = finished > 0 ? finished : Number(sizing?.targetLengthMm);
    if (!Number.isFinite(mm) || mm <= 0) return '待确认成品长度';
    return (finished > 0 ? '预计成品 ' : '目标长度 ') + Number((mm / 10).toFixed(2)) + ' cm';
}

Page({
    data: {
        designList: [],
        loading: false,
        loadError: '',
        signedIn: false,
        page: 1,
        total: 0,
    },

    /** 页面显示时读取当前用户的设计快照 / Loads the current user's design snapshots. */
    onShow() {
        this.setData({page: 1});
        this.loadDesigns();
    },

    /** 加载设计列表并转换为展示字段 / Loads designs and prepares display fields. */
    loadDesigns(nextPage) {
        const requestedPage = Number.isInteger(nextPage) ? nextPage : 1;
        const token = wx.getStorageSync('token') || '';
        const generation = (this.designGeneration || 0) + 1;
        this.designGeneration = generation;
        const current = () => generation === this.designGeneration && token === (wx.getStorageSync('token') || '');
        this.setData({signedIn: Boolean(token), loading: Boolean(token), loadError: '',
            ...(requestedPage === 1 ? {designList: [], total: 0} : {})});
        if (!token) return;
        util.request(api.CustomizationList, {page: requestedPage, limit: 20})
            .then((res) => {
                if (!current()) return;
                if (res.code !== 0) throw new Error(res.msg || '设计列表加载失败');
                const designList = (res.data.records || []).map((item) => {
                    const sizing = this.getFrozenSizing(item.priceBreakdownJson);
                    let configuration = {};
                    try { configuration = JSON.parse(item.configurationJson || '{}'); } catch {}
                    const submitted = item.request?.snapshotVersion === item.version;
                    return {
                        id: item.id,
                        title: configuration.designName || item.goodsName || '定制项链',
                        goodsId: item.goodsId,
                        version: item.version,
                        sizing,
                        lengthLabel: lengthLabel(sizing),
                        previewPng: configuration.previewThumbnailPng || '',
                        request: item.request,
                        submitted,
                        copyOnly: Boolean(item.request && !['CHANGES', 'DECLINED'].includes(item.request.status)),
                        canContinue: item.status === 'DRAFT',
                        canReview: item.status === 'DRAFT' && !item.request && Boolean(sizing && sizing.ready === true),
                        canViewOrder: item.status === 'ORDERED' && Boolean(item.orderId),
                        orderId: Number(item.orderId || 0),
                        statusText: this.getStatusText(item.status),
                        createTime: item.createTime || '',
                        priceText: this.getPriceText(item.priceBreakdownJson),
                    };
                });
                this.setData({
                    page: requestedPage,
                    designList:
                        requestedPage === 1 ? designList : this.data.designList.concat(designList),
                    total: res.data.total,
                });
            })
            .catch((error) => {
                if (current()) this.setData({loadError: error.message || '设计列表加载失败'});
            })
            .finally(() => {
                if (current()) this.setData({loading: false});
            });
    },

    /** 加载下一页, 不重复请求已加载页. */
    loadMore() {
        if (this.data.loading || this.data.designList.length >= this.data.total) {
            return;
        }
        this.loadDesigns(this.data.page + 1);
    },

    /** 展示保存时的尺寸与工艺校验状态, 不依据当前材料重新推算历史草稿. */
    getFrozenSizing(json) {
        try {
            return JSON.parse(json || '{}').sizing || null;
        } catch (error) {
            return null;
        }
    },

    /** 用户确认后归档本人版本, 下单设计不显示删除操作. */
    archiveDesign(event) {
        wx.showModal({
            title: '移除草稿',
            content: '从我的设计中移除此草稿, 已下单设计不受影响。',
            success: (res) => {
                if (!res.confirm) {
                    return;
                }
                util.request(api.CustomizationArchive, {
                    snapshotId: event.currentTarget.dataset.id,
                    version: event.currentTarget.dataset.version,
                })
                    .then((response) => {
                        if (response.code !== 0) {
                            throw new Error(response.msg || '移除失败');
                        }
                        this.setData({page: 1});
                        this.loadDesigns();
                    })
                    .catch(function (error) {
                        wx.showToast({title: error.message || '移除失败', icon: 'none'});
                    });
            },
        });
    },

    /** 获取设计状态文案 / Gets design status text. */
    getStatusText(status) {
        return {DRAFT: '可继续编辑', LOCKED: '已锁定', ORDERED: '已下单'}[status] || '已保存';
    },

    /** 从报价 JSON 提取总价 / Extracts total price from quote JSON. */
    getPriceText(priceBreakdownJson) {
        try {
            const breakdown = JSON.parse(priceBreakdownJson || '{}');
            return breakdown.totalPrice === undefined ? '--' : '￥' + breakdown.totalPrice;
        } catch (error) {
            return '--';
        }
    },

    /** 申请前进入原有确认页, 复用重新估价、联系方式和主动同意流程. */
    continueDesign(event) {
        const {snapshotId, review} = event.currentTarget.dataset;
        const draft = this.data.designList.find((item) => Number(item.id) === Number(snapshotId));
        if (!draft?.canContinue || !Number.isSafeInteger(Number(snapshotId)) || Number(snapshotId) <= 0) return;
        const suffix = draft.copyOnly ? '&copy=1' : review && draft.canReview ? '&review=1' : '';
        wx.navigateTo({url: '/pages/designer/designer?snapshotId=' + snapshotId + suffix});
    },

    /** 打开设计已经关联的订单 / Opens the order related to a submitted design. */
    viewOrder(event) {
        const orderId = Number(event.currentTarget.dataset.orderId || 0);
        if (!orderId) {
            wx.showToast({title: '订单信息不存在', icon: 'none'});
            return;
        }
        wx.navigateTo({url: '/pages/ucenter/orderDetail/orderDetail?id=' + orderId});
    },
});
