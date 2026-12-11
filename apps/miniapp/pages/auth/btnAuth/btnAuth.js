const user = require('../../../services/user.js');

Page({
    data: {returnToPage: false, legalAcceptance: null, saving: false, loginError: ''},
    /** 只初始化能力和返回位置, 用户主动授权前不请求微信登录凭证. */
    onLoad(options) {
        this.setData({returnToPage: options?.returnToPage === '1'});
    },
    /** 接收本次主动勾选, 取消勾选立即撤销本次登录的协议参数. */
    consentChanged(event) {
        this.setData({legalAcceptance: event.detail});
    },
    /** 先确认协议, 再由用户手势请求身份登录, 昵称头像另行自愿填写. */
    confirmLogin() {
        if (!this.data.legalAcceptance || this.data.saving) {
            return;
        }
        this.loginByWeixin();
    },
    /** 共用登录服务, 失败只显示一条提示并保留协议查看入口. */
    async loginByWeixin(profile) {
        if (!this.data.legalAcceptance || this.data.saving) {
            return;
        }
        this.setData({saving: true, loginError: ''});
        try {
            await user.loginByWeixin(profile, this.data.legalAcceptance);
            this.leaveLogin();
        } catch (error) {
            this.setData({loginError: error.message || error.msg || '登录失败，请重试'});
        } finally {
            this.setData({saving: false});
        }
    },
    /** 登录完成或取消时回到发起任务, 单独打开登录页则回品牌首页. */
    leaveLogin() {
        if (this.data.returnToPage && getCurrentPages().length > 1) {
            wx.navigateBack();
        } else {
            wx.switchTab({url: '/pages/diy/index'});
        }
    },
});
