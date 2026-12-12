const util = require('../../../utils/util.js');
const api = require('../../../config/api.js');
const {recentDesign} = require('../../../services/recent-design.js');
const contact = require('../../../services/contact-phone.js');
const app = getApp();
const DEFAULT_AVATAR = '/static/images/logo.png';

Page({
    data: {
        userInfo: {},
        hasMobile: '',
        avatarUrl: DEFAULT_AVATAR,
        waitingQuotes: 0,
        commerceMode: '',
        nicknameText: '游客',
        profileVisible: false,
        profileForm: {
            nickname: '',
            avatarUrl: '',
        },
        profileSaving: false,
        signedIn: false,
        memberLevel: '',
        designStatus: 'guest',
        latestDesign: null,
        orderLinks: [
            {title: '待付款', stage: 'payment'},
            {title: '待制作', stage: 'making'},
            {title: '待发货', stage: 'shipping'},
            {title: '待收货', stage: 'delivery'},
        ],
        menuGroups: [
            {title: '售后服务', icon: 'topic', links: [
                {title: '退换货与退款', url: '/pages/ucenter/aftersales/index'},
                {title: '维修与改款', url: '/pages/ucenter/care/index'},
            ]},
            {title: '我的权益', icon: 'choice', links: [
                {title: '优惠券', url: '/pages/ucenter/coupon/coupon'},
            ]},
            {title: '常用服务', icon: 'shoping', links: [
                {title: '浏览记录', url: '/pages/ucenter/footprint/footprint'},
            ]},
            {title: '客户服务', icon: 'topic', contact: true, links: [
                {title: '帮助中心', url: '/pages/ucenter/help/help'},
                {title: '意见反馈', url: '/pages/ucenter/feedback/feedback'},
            ]},
            {title: '账户设置', icon: 'me', account: true, links: [
                {title: '协议与隐私', url: '/pages/ucenter/legal/index'},
            ]},
        ],
    },

    /** 页面再次展示时恢复有效会话并刷新个人中心资料. */
    onShow() {
        this.profileVersion = (this.profileVersion || 0) + 1;
        const userInfo = wx.getStorageSync('userInfo');
        const token = wx.getStorageSync('token');

        if (userInfo && token) {
            app.globalData.userInfo = this.normalizeUserInfo(userInfo);
            app.globalData.token = token;
        }

        this.refreshUserInfo();
        this.loadDesignSummary();
        this.loadQuoteReminder();
        this.readCommerceMode();
    },

    /** 按实际经营模式组织交易区, 未知时保留历史订单入口. */
    async readCommerceMode() {
        const version = this.profileVersion;
        try {
            const response = await util.request(api.Storefront, {}, 'GET', 'application/json', true);
            if (version === this.profileVersion && response.code === 0) {
                this.setData({commerceMode: response.data?.commerceMode || ''});
            }
        } catch {
            // 公开设置暂不可读时不推断当前支付能力.
        }
    },

    /** 从本人当前申请刷新待确认报价, 游客不访问私人接口. */
    async loadQuoteReminder() {
        this.setData({waitingQuotes: 0});
        const token = wx.getStorageSync('token');
        const version = this.profileVersion;
        if (!token) return;
        try {
            const result = await util.request(api.CustomRequests, {}, 'GET', undefined, true);
            if (this.isCurrentProfileRequest(token, version) && result.code === 0 && Array.isArray(result.data)) {
                this.setData({waitingQuotes: result.data.filter((row) => row.status === 'QUOTED' && !row.quoteExpired && !row.hasIntent).length});
            }
        } catch {
            // 辅助数量暂不可用时, 顾客仍可进入定制列表手动刷新.
        }
    },

    /** 离页使资料回调失效, 隐藏编辑层中的本地头像和昵称. */
    onHide() {
        this.profileVersion = (this.profileVersion || 0) + 1;
        this.pendingPhone = null;
        this.setData({profileVisible: false, phonePreview: '', profileSaving: false, profilePhoneBusy: false, profileForm: {}});
    },

    /** 卸载后不再接收个人资料请求结果. */
    onUnload() {
        this.pendingPhone = null;
        this.profileVersion = (this.profileVersion || 0) + 1;
    },

    /** 个人资料请求同时绑定令牌和页面代次, 不把旧资料写入新会话. */
    isCurrentProfileRequest(token, version) {
        return token === (wx.getStorageSync('token') || '') && version === this.profileVersion;
    },

    /** 请求用户主动授权的资料并交给登录流程处理. */
    openAccount() {
        const userInfo = wx.getStorageSync('userInfo');
        const token = wx.getStorageSync('token');
        if (userInfo && token) {
            app.globalData.userInfo = this.normalizeUserInfo(userInfo);
            app.globalData.token = token;
            this.openProfileEditor();
            return;
        }
        wx.navigateTo({url: '/pages/auth/btnAuth/btnAuth?returnToPage=1'});
    },
    /** 旧版资料授权入口统一转到包含协议确认的登录页. */
    bindGetUserInfo() {
        this.openAccount();
    },
    /** 确认后清除本机会话并恢复游客展示. */
    exitLogin() {
        wx.showModal({
            title: '',
            confirmColor: '#b4282d',
            content: '退出登录？',
            success: (res) => {
                if (res.confirm) {
                    this.profileVersion = (this.profileVersion || 0) + 1;
                    util.clearSession();
                    app.globalData.userInfo = {
                        nickname: 'Hi, 游客',
                        userName: '点击去登录',
                        avatar: DEFAULT_AVATAR,
                    };
                    util.showSuccessToast('退出成功');
                    wx.switchTab({
                        url: '/pages/index/index',
                    });
                }
            },
        });
    },
    /** 按当前会话刷新个人资料, 无有效会话时显示游客状态. */
    refreshUserInfo() {
        const token = wx.getStorageSync('token') || '';
        const version = this.profileVersion;
        const userInfo = this.normalizeUserInfo(app.globalData.userInfo || {});
        this.setData({
            userInfo: userInfo,
            avatarUrl: userInfo.avatar || DEFAULT_AVATAR,
            nicknameText: token ? userInfo.nickname : '游客',
            signedIn: Boolean(token),
            memberLevel: '',
        });
        if (token) {
            util.request(api.UserLevel, {}, 'POST', 'application/json', true).then((result) => {
                if (this.isCurrentProfileRequest(token, version) && result.code === 0) {
                    this.setData({memberLevel: result.data || ''});
                }
            }).catch(() => {});
            util.request(api.UserProfile, {}, 'POST', undefined, true)
                .then((res) => {
                    if (
                        this.isCurrentProfileRequest(token, version) &&
                        res.code === 0 &&
                        res.data
                    ) {
                        this.applyUserInfo(this.normalizeUserInfo(res.data));
                    }
                })
                .catch(() => {});
        }
    },
    /** 只查询当前会话的第一条设计, 以真实列表区分无设计和网络失败. */
    async loadDesignSummary() {
        const token = wx.getStorageSync('token') || '';
        const version = this.profileVersion;
        this.setData({designStatus: token ? 'loading' : 'guest', latestDesign: null});
        if (!token) return;
        try {
            const latest = await recentDesign();
            if (this.isCurrentProfileRequest(token, version)) {
                this.setData({designStatus: latest ? 'saved' : 'empty', latestDesign: latest});
            }
        } catch (error) {
            if (this.isCurrentProfileRequest(token, version)) this.setData({designStatus: 'error'});
        }
    },

    // 统一服务端与小程序头像字段 / Normalizes server and mini-program avatar fields.
    normalizeUserInfo(userInfo) {
        const normalized = Object.assign({}, userInfo || {});
        normalized.avatar = normalized.headImgUrl || normalized.avatar || DEFAULT_AVATAR;
        normalized.headImgUrl = normalized.avatar;
        return normalized;
    },
    // 应用并持久化用户资料 / Applies and persists the user profile.
    applyUserInfo(userInfo) {
        const normalized = this.normalizeUserInfo(userInfo);
        app.globalData.userInfo = normalized;
        wx.setStorageSync('userInfo', normalized);
        this.setData({
            userInfo: normalized,
            avatarUrl: normalized.avatar,
            nicknameText: normalized.nickname || 'Hi, 游客',
        });
    },
    // 打开资料编辑层 / Opens the profile editor.
    openProfileEditor() {
        const userInfo = this.normalizeUserInfo(app.globalData.userInfo || {});
        this.pendingPhone = null;
        this.originalContactPhone = userInfo.contactPhone || userInfo.phone || '';
        this.setData({
            profileVisible: true, phonePreview: '',
            profileForm: {
                nickname: userInfo.nickname || '',
                avatarUrl: userInfo.avatar || DEFAULT_AVATAR,
                contactPhone: this.originalContactPhone,
            },
            profilePhoneError: '',
        });
    },
    // 关闭资料编辑层 / Closes the profile editor.
    closeProfileEditor() {
        if (!this.data.profileSaving && !this.data.profilePhoneBusy) {
            this.pendingPhone = null;
            this.setData({profileVisible: false, phonePreview: ''});
        }
    },
    // 接收微信头像选择结果 / Receives the avatar selected from WeChat.
    chooseAvatar(event) {
        const url = event.detail?.avatarUrl;
        if (!this.data.profileSaving && this.data.profileVisible && url) {
            this.setData({'profileForm.avatarUrl': url});
        }
    },
    // 接收昵称输入 / Receives nickname input.
    inputNickname(event) {
        this.setData({'profileForm.nickname': event.detail.value});
    },
    /** 账号联系号码可留空, 只保存本次修改的有效号码. */
    inputContactPhone(event) {
        this.setData({'profileForm.contactPhone': String(event.detail.value || '').replace(/\D/g, '').slice(0, 11),
            profilePhoneError: ''});
    },
    /** 切回用户编辑的原号码, 不写入账号. */
    undoPhoneChoice() {
        this.pendingPhone = null;
        this.setData({phonePreview: '', profilePhoneError: ''});
    },
    /** 只暂存短期凭据, 提交保存时再与昵称头像一起更新. */
    async authorizeProfilePhone(event) {
        if (this.data.profileSaving || this.data.profilePhoneBusy || !this.data.profileVisible) return;
        const code = event.detail?.code;
        if (!code) {
            this.setData({profilePhoneError: contact.callbackIssue(event.detail, 'profile')});
            return;
        }
        const token = wx.getStorageSync('token');
        const version = this.profileVersion;
        const current = () => this.isCurrentProfileRequest(token, version);
        this.setData({profilePhoneBusy: true, profilePhoneError: ''});
        try {
            const profileKey = 'profile_' + Date.now().toString(36) + Math.random().toString(36).slice(2);
            const response = await contact.exchange(profileKey, code);
            if (!current()) return;
            if (response.code !== 0 || !response.data?.grant || !response.data?.masked) {
                throw new Error(response.msg || '微信暂未提供号码，可手动填写');
            }
            this.pendingPhone = {profileKey, phoneGrant: response.data.grant};
            this.setData({phonePreview: response.data.masked});
        } catch (error) {
            if (current()) this.setData({profilePhoneError: error.message});
        } finally {
            if (current()) this.setData({profilePhoneBusy: false});
        }
    },
    // 保存昵称和头像 / Saves nickname and avatar.
    saveProfile() {
        if (this.data.profileSaving || this.data.profilePhoneBusy || !this.data.profileVisible) return;
        const token = wx.getStorageSync('token') || '';
        const version = this.profileVersion;
        const current = () => this.isCurrentProfileRequest(token, version);
        const nickname = (this.data.profileForm.nickname || '').trim();
        const contactPhone = this.data.profileForm.contactPhone || '';
        if (!this.pendingPhone && contactPhone && !/^1[3-9]\d{9}$/.test(contactPhone)) {
            this.setData({profilePhoneError: '请输入有效的 11 位手机号'});
            return;
        }
        if (!nickname || nickname.length > 32) {
            wx.showToast({title: '昵称应为1到32个字符', icon: 'none'});
            return;
        }
        this.setData({profileSaving: true});
        this.uploadAvatarIfNeeded(this.data.profileForm.avatarUrl)
            .then((avatarUrl) => {
                if (!current()) {
                    throw new Error('账号或页面已变化, 请重新操作');
                }
                return util.request(
                    api.UpdateUserProfile,
                    {
                        nickname: nickname,
                        avatarUrl: avatarUrl,
                        ...(this.pendingPhone || (contactPhone !== this.originalContactPhone ? {contactPhone} : {})),
                    },
                    'POST',
                    'application/json'
                );
            })
            .then((res) => {
                if (!current()) {
                    return;
                }
                if (res.code !== 0) {
                    throw new Error(res.msg || '保存失败');
                }
                this.applyUserInfo(this.normalizeUserInfo(res.data));
                this.pendingPhone = null;
                this.setData({profileVisible: false, phonePreview: ''});
                wx.showToast({title: '资料已保存', icon: 'success'});
            })
            .catch((error) => {
                if (!current()) {
                    return;
                }
                wx.showToast({title: error.message || '资料保存失败', icon: 'none'});
            })
            .finally(() => {
                if (current()) {
                    this.setData({profileSaving: false});
                }
            });
    },
    // 仅上传本地选择的新头像 / Uploads only a newly selected local avatar.
    uploadAvatarIfNeeded(avatarUrl) {
        if (
            !avatarUrl ||
            /^https?:\/\//.test(avatarUrl) ||
            avatarUrl.indexOf('/static/') === 0 ||
            avatarUrl.indexOf('/upload/') === 0
        ) {
            return Promise.resolve(avatarUrl);
        }
        const token = wx.getStorageSync('token') || '';
        return new Promise((resolve, reject) => {
            wx.uploadFile({
                url: api.UploadFile,
                filePath: avatarUrl,
                name: 'file',
                header: {token},
                success: (response) => {
                    if (token !== (wx.getStorageSync('token') || '')) {
                        reject(new Error('账号已切换, 请重新选择头像'));
                        return;
                    }
                    try {
                        const result = JSON.parse(response.data);
                        if (response.statusCode === 200 && result.code === 0 && result.data) {
                            resolve(util.normalizeAssetUrls(result).data);
                            return;
                        }
                        reject(new Error(result.msg || '头像上传失败'));
                    } catch (error) {
                        reject(new Error('头像上传响应异常'));
                    }
                },
                fail: () => reject(new Error('头像上传失败')),
            });
        });
    },
});
