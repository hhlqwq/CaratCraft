const api = require('../../../config/api.js');
const {createPagedFeed} = require('../../../services/paged-feed.js');

const stages = {payment: '待付款', making: '制作中', shipping: '待发货', delivery: '待收货'};
const orders = createPagedFeed({
        url: api.OrderList,
        listField: 'orderList',
        responseField: 'records',
        refreshOnShow: true,
        requiresAccount: true,
        /** 接收个人中心传入的订单阶段, 后端按同一条件返回分页与总数. */
        filter(options) {
            const stage = options.stage;
            return Object.hasOwn(stages, stage) ? {stage} : {};
        },
    });

Page({
    ...orders,
    /** 与列表请求共用同一筛选, 从快捷入口进入时清楚显示当前范围. */
    onLoad(options = {}) {
        const loading = orders.onLoad.call(this, options);
        this.setData({stageLabel: stages[this._feedFilter.stage] || ''});
        return loading;
    },
    /** 清除阶段后仍在原列表, 废弃旧页的在途请求. */
    showAllOrders() {
        this._feedFilter = {};
        this.setData({stageLabel: ''});
        return this.resetFeed();
    },
    /** 只从当前已读取的可支付订单进入支付页, 金额由支付页重新核对. */
    payOrder(event) {
        const index = Number(event.currentTarget.dataset.orderIndex);
        const order = Number.isSafeInteger(index) && this.data.orderList[index];
        if (this.data.loading || this.data.error || !order || !order.handleOption?.pay) {
            return;
        }
        wx.navigateTo({url: '/pages/pay/pay?orderId=' + order.id});
    },
});
