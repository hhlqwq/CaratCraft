const util = require('../utils/util.js');
const api = require('../config/api.js');
const lastReported = new Map();

/** 根据微信本地回调区分取消、运行环境及能力错误, 不传播原始回调. */
function callbackIssue(detail, entry) {
    const message = String(detail?.errMsg || '');
    if (/cancel|deny|denied/i.test(message)) {
        observe('DENIED', entry);
        return '你取消了手机号授权，可以稍后重新授权。（DENIED）';
    }
    if (/no permission|not authorized|quota|未开通|权限不足/i.test(message)) {
        observe('PERMISSION_HINT', entry);
        return '微信提示手机号授权权限不可用，请联系商家核对。（PERMISSION_HINT）';
    }
    if (/mock|devtools|not support|not available|不支持|模拟/i.test(message) || wx.getDeviceInfo?.()?.platform === 'devtools') {
        observe('UNSUPPORTED', entry);
        return '请在微信真机打开此小程序，再试一次手机号授权。（UNSUPPORTED）';
    }
    observe('EMPTY_CALLBACK', entry);
    return '微信未提供授权凭据。请重试，或向商家提供错误码。（EMPTY_CALLBACK）';
}

/** 独立提交脱敏的失败观察, 本地提示不等待网络也不需要微信凭据. */
function observe(outcome, entry) {
    try {
        const token = wx.getStorageSync('token');
        if (!token || !['checkout', 'design'].includes(entry)) return;
        const slot = entry + ':' + outcome;
        const now = Date.now();
        if (now - (lastReported.get(slot) || 0) < 30000) return;
        lastReported.set(slot, now);
        const platform = wx.getDeviceInfo?.()?.platform;
        wx.request({url: api.PurchaseIntents + '/contact-phone-observation', method: 'POST',
            header: {'content-type': 'application/json', token},
            data: {outcome, entry, environment: ['ios', 'android', 'devtools'].includes(platform) ? platform : 'unknown'},
            timeout: 4000});
    } catch {
        // 诊断不会改变本地授权提示或联系流程.
    }
}

/** 本次确认的微信授权凭据只发给当前商家服务. */
function exchange(requestKey, code) {
    const appId = typeof wx.getAccountInfoSync === 'function' ? wx.getAccountInfoSync()?.miniProgram?.appId : '';
    return util.request(api.PurchaseIntents + '/contact-phone', {requestKey, code, appId}, 'POST', 'application/json');
}

module.exports = {callbackIssue, exchange};
