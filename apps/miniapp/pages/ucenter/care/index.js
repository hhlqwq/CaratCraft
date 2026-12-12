const api = require('../../../config/api.js');
const util = require('../../../utils/util.js');

const statusNames = {
    NEW: '等待商家审核',
    AWAIT_RETURN: '待寄回',
    IN_TRANSIT: '寄回途中',
    INSPECTED: '已检查待报价',
    QUOTED: '待确认方案',
    READY: '准备处理',
    WAIT_PAYMENT: '服务费用待支付',
    WORKING: '正在处理',
    QUALITY: '质量检查中',
    RETURN_READY: '待寄出',
    SENT: '寄回途中',
    COMPLETED: '服务已完成',
    REFUND_PENDING: '退货已验收，等待退款处理',
    EXCHANGE_CANCELLED: '换货已作废',
};
const eventNames = {
    APPLY: '提交申请',
    APPROVE: '商家同意寄回',
    SHIP_IN: '登记寄回物流',
    RECEIVE: '商家已检查',
    QUOTE: '商家发布方案',
    ACCEPT: '已确认方案',
    DECLINE: '已退回报价',
    START: '开始处理',
    SUBMIT_QUALITY: '完成并送检',
    PASS: '质检通过',
    REWORK: '重新处理',
    SHIP_OUT: '商家已寄出',
    CONFIRM_RECEIPT: '已确认收到',
    LINK_CUSTOMER: '已关联账户',
    RENEW_FEE: '费用单已更新',
    REGISTER_RETURN: '已登记整单退款审核',
    RESERVE_EXCHANGE: '同款换货已备货',
    CANCEL_EXCHANGE: '已取消换货',
};

/** 获取本人维修记录, 统一读取业务错误. */
async function send(path, method, data = {}) {
    const response = await util.request(api.AfterCare + path, data, method, 'application/json');
    if (response.code !== 0) {
        throw new Error(response.msg || '暂时无法处理，请重试');
    }
    return response.data;
}

/** 区分实际付款结果和售后处理进度. */
function present(data) {
    const label =
        data.refundState === 'SUCCEEDED'
            ? '退货退款已完成'
            : data.status === 'WAIT_PAYMENT' && data.bill?.payStatus === 2
              ? '服务费用已付，等待处理'
              : statusNames[data.status] || '状态待确认';
    return {
        ...data,
        label,
        kindText:
            {REPAIR: '维修', RESTYLE: '改款', RETURN: '整单退货', EXCHANGE: '同款换货'}[
                data.kind
            ] || '售后',
        events: (data.events || []).map((item) => ({
            ...item,
            label: eventNames[item.action] || '记录已更新',
        })),
    };
}

Page({
    data: {
        id: 0,
        orderId: 0,
        standard: false,
        loading: false,
        acting: false,
        error: '',
        rows: [],
        detail: null,
        page: 1,
        total: 0,
        picture: '',
        intake: {kind: 'REPAIR', subject: '', problem: ''},
        logistics: {carrier: '', tracking: '', freight: '', note: ''},
        waiveOldParts: false,
    },

    /** 支持订单直达申请页、服务单详情和个人中心入口. */
    onLoad(query) {
        const id = Number(query.id);
        const orderId = Number(query.orderId);
        let subject = '';
        try {
            subject = decodeURIComponent(query.subject || '').trim().slice(0, 100);
        } catch {
            subject = '';
        }
        this.setData({
            id: Number.isSafeInteger(id) && id > 0 ? id : 0,
            orderId: Number.isSafeInteger(orderId) && orderId > 0 ? orderId : 0,
            standard: query.standard === '1',
            'intake.subject': orderId > 0 ? subject : '',
        });
    },

    /** 返回付款页后重新取得实际的渠道处理状态. */
    onShow() {
        const token = wx.getStorageSync('token') || '';
        if (this.readToken !== token) {
            this.generation = (this.generation || 0) + 1;
            this.readToken = token;
            this.setData({detail: null, rows: [], picture: '', total: 0, error: '', loading: false});
        }
        this.setData({signInRequired: !token});
        if (!token) return;
        if (!this.data.orderId || this.data.id) {
            this.load(1);
        }
    },

    /** 去除私有照片, 并禁止离页请求写入. */
    onUnload() {
        this.generation = (this.generation || 0) + 1;
        this.setData({picture: ''});
    },

    /** 读取当前售后或本人分页, 账号变更时不复用旧响应. */
    async load(page = 1) {
        const token = wx.getStorageSync('token');
        if (!token || token !== this.readToken) return;
        if (!Number.isInteger(page)) page = 1;
        const generation = (this.generation || 0) + 1;
        this.generation = generation;
        const {id} = this.data;
        this.setData({loading: true, error: ''});
        try {
            if (id) {
                const data = await send('/' + id, 'GET');
                if (generation === this.generation && this.readToken === wx.getStorageSync('token')) {
                    this.setData({detail: present(data)});
                }
            } else {
                const data = await send('', 'GET', {page});
                if (generation === this.generation && this.readToken === wx.getStorageSync('token')) {
                    this.setData({
                        rows: (page === 1 ? [] : this.data.rows).concat(data.records.map(present)),
                        page,
                        total: data.total,
                    });
                }
            }
        } catch (error) {
            if (generation === this.generation && this.readToken === wx.getStorageSync('token')) {
                this.setData({error: error.message, detail: null, rows: [], total: 0});
            }
        } finally {
            if (generation === this.generation && this.readToken === wx.getStorageSync('token')) {
                this.setData({loading: false});
            }
        }
    },

    /** 用户主动加载更多真实工单. */
    more() {
        if (!this.data.loading && this.data.rows.length < this.data.total) {
            this.load(this.data.page + 1);
        }
    },

    /** 失败保留输入, 成功重新同步服务端状态. */
    async write(action) {
        if (this.data.acting) {
            return;
        }
        this.setData({acting: true, error: ''});
        try {
            await action();
            await this.load(1);
        } catch (error) {
            this.setData({error: error.message});
        } finally {
            this.setData({acting: false});
        }
    },

    /** 仅更新当前作用域表单允许编辑的字段. */
    field(event) {
        const {form, field} = event.currentTarget.dataset;
        this.setData({[form + '.' + field]: event.detail.value});
    },

    /** 选择实际维修或改款需求. */
    choose(event) {
        this.setData({'intake.kind': event.detail.value});
    },

    /** 提交本人订单的维修或改款需求. */
    submitIntake() {
        this.write(async () => {
            const id = await send('', 'POST', {...this.data.intake, orderId: this.data.orderId});
            this.setData({id});
        });
    },

    /** 打开个人中心中的售后详情. */
    open(event) {
        wx.navigateTo({url: '/pages/ucenter/care/index?id=' + event.currentTarget.dataset.id});
    },

    /** 顾客可填写寄回资料或明确确认已收到处理后的首饰. */
    process(event) {
        const step = event.currentTarget.dataset.step;
        this.write(async () => {
            const input = this.data.logistics;
            await send('/' + this.data.id + '/process', 'POST', {
                revision: this.data.detail.revision,
                step,
                ...input,
                freight: input.freight === '' ? 0 : Number(input.freight),
                bearer: 'CUSTOMER',
            });
        });
    },

    /** 旧配件默认保留, 只有顾客主动勾选才放弃. */
    setWaiver(event) {
        this.setData({waiveOldParts: event.detail.value.includes('waive')});
    },

    /** 声明顾客明确接受对应报价及旧配件选择. */
    decide(event) {
        const accept = event.currentTarget.dataset.accept === 'yes';
        this.write(async () => {
            await send('/' + this.data.id + '/decision', 'POST', {
                revision: this.data.detail.revision,
                accept,
                waiveOldParts: accept && this.data.waiveOldParts,
            });
        });
    },

    /** 已关闭费用单才可使用原报价金额重新生成支付订单. */
    renew() {
        this.write(async () => {
            await send('/' + this.data.id + '/renew?revision=' + this.data.detail.revision, 'POST');
        });
    },

    /** 进入现有支付入口, 由服务端读取本人费用订单金额. */
    pay() {
        wx.navigateTo({url: '/pages/pay/pay?orderId=' + this.data.detail.bill.id});
    },

    /** 复制原定制快照后回到当前正式三维编辑器. */
    copyDesign() {
        this.write(async () => {
            const design = await send('/' + this.data.id + '/design', 'POST');
            wx.navigateTo({url: '/pages/designer/designer?snapshotId=' + design.snapshotId});
        });
    },

    /** 图片仍由当前账号认证, 临时仅保存在本页内存中. */
    viewPhoto(event) {
        const token = wx.getStorageSync('token') || '';
        const generation = this.generation;
        wx.request({
            url: api.AfterCare + '/' + this.data.id + '/photo/' + event.currentTarget.dataset.id,
            method: 'GET',
            responseType: 'arraybuffer',
            header: {token},
            /** 检查响应来源、类型和请求是否仍属于本页. */
            success: (result) => {
                if (
                    generation !== this.generation ||
                    token !== (wx.getStorageSync('token') || '')
                ) {
                    return;
                }
                const typeKey = Object.keys(result.header || {}).find(
                    (name) => name.toLowerCase() === 'content-type'
                );
                if (
                    result.statusCode === 200 &&
                    typeKey &&
                    result.header[typeKey].startsWith('image/png')
                ) {
                    this.setData({
                        picture: 'data:image/png;base64,' + wx.arrayBufferToBase64(result.data),
                    });
                } else {
                    this.setData({error: '照片暂时不可读，请确认登录状态'});
                }
            },
            /** 告知顾客可重试, 保留表单和其余处理记录. */
            fail: () => {
                if (generation === this.generation) {
                    this.setData({error: '照片加载失败，请重试'});
                }
            },
        });
    },
});
