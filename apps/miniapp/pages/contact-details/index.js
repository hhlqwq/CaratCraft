Page({
    data: {phone: '', consent: false, error: '', target: '需求', resume: false},

    /** 从可用入口确定本次联系用途. */
    onLoad(options) {
        this.setData({
            target: options?.from === 'design' ? '定制申请' : '购买需求',
            resume: options?.resume === '1',
        });
    },

    /** 输入过程中只保留手机号数字. */
    inputPhone(event) {
        this.setData({phone: String(event.detail.value).replace(/\D/g, '').slice(0, 11), error: ''});
    },

    /** 联系同意需要消费者主动确认. */
    changeConsent(event) {
        this.setData({consent: event.detail.value.includes('agree'), error: ''});
    },

    /** 返回号码和联系同意, 由来源页面按原有交易条件提交. */
    continueSubmit() {
        if (this.completed) return;
        const {phone, consent} = this.data;
        if (!/^1[3-9]\d{9}$/.test(phone) || !consent) {
            this.setData({error: !/^1[3-9]\d{9}$/.test(phone) ? '请填写有效的手机号' : '请确认本次联系用途'});
            return;
        }
        const channel = this.getOpenerEventChannel();
        if (!channel?.emit || getCurrentPages().length < 2) {
            this.setData({error: '请返回原页面重新提交'});
            return;
        }
        this.completed = true;
        channel.emit('contact', phone);
        wx.navigateBack();
    },
});
