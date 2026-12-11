const util = require('../../../utils/util.js');
const api = require('../../../config/api.js');
const {withPageReads, readPage} = require('../../../services/page-read.js');
const {performPageAction} = require('../../../services/page-action.js');

const status = {PENDING: '待商家联系', CONTACTED: '商家已联系', CONFIRMED: '商家已确认', CANCELLED: '已取消'};

/** 使用固定状态文案, 所有联系需求均独立于实际支付. */
function present(row) {
    return {...row, label: status[row.status] || '处理中', canCancel: ['PENDING', 'CONTACTED'].includes(row.status)};
}

Page(withPageReads({
    data: {id: 0, signedIn: false, submitted: false, rows: [], detail: null, page: 1, more: false},

    /** 只接收有效记录编号, 详情权限由服务端校验. */
    onLoad(options) {
        const id = Number(options?.id || 0);
        this.setData({id: Number.isSafeInteger(id) && id > 0 ? id : 0, submitted: options?.submitted === '1'});
    },

    /** 返回本页时刷新商家处理状态. */
    onShow() {
        const signedIn = Boolean(wx.getStorageSync('token'));
        this.setData({signedIn});
        if (signedIn) this.load();
    },

    /** 本人列表及冻结明细共用读状态和账号切换保护. */
    load(page = 1) {
        if (!this.data.signedIn) return;
        if (!Number.isInteger(page)) page = 1;
        const {id} = this.data;
        return readPage(this, 'purchaseIntents',
            () => util.request(api.PurchaseIntents + (id ? '/' + id : ''), id ? {} : {page}, 'GET'),
            ({data}) => {
                if (id) {
                    const snapshot = data.snapshot || {};
                    const products = (snapshot.products || []).map((row, index) => ({
                        ...row, lineKey: `${row.item?.productId || 'legacy'}-${index}`,
                    }));
                    this.setData({detail: present({...data, snapshot: {...snapshot, products}}), rows: []});
                } else {
                    this.setData({detail: null, rows: (page === 1 ? [] : this.data.rows).concat(data.map(present)),
                        page, more: data.length === 20});
                }
            });
    },

    /** 追加下一页本人记录. */
    more() {
        if (!this.data.readLoading && this.data.more) this.load(this.data.page + 1);
    },

    /** 撤回时携带浏览到的修订号. */
    cancel() {
        const row = this.data.detail;
        return performPageAction(this, {
            canRun: () => !!row?.canCancel && this.data.detail === row,
            confirmation: '撤回后商家会在队列中看到已取消状态。',
            request: () => util.request(api.PurchaseIntents + '/' + row.id + '/cancel',
                {revision: row.revision, status: 'CANCELLED'}, 'POST', 'application/json'),
            onSuccess: () => this.load(),
        });
    },
}));
