const util = require('../utils/util.js');
const api = require('../config/api.js');
const lastReported = new Map();

/** 根据微信本地回调区分取消、运行环境及能力错误, 不传播原始回调. */
function callbackIssue(detail, entry) {
    const message = String(detail?.errMsg || '');
    if (/cancel|deny|denied/i.test(message)) {
        observe('DENIED', entry);
        return '已取消微信授权，可填写联系手机号。';
    }
    if (/no permission|not authorized|quota|未开通|权限不足/i.test(message)) {
        observe('PERMISSION_HINT', entry);
        return '微信暂时无法提供号码，可填写联系手机号。';
    }
    if (/mock|devtools|not support|not available|不支持|模拟/i.test(message) || wx.getDeviceInfo?.()?.platform === 'devtools') {
        observe('UNSUPPORTED', entry);
        return '当前设备暂不支持微信手机号授权，可填写联系手机号。';
    }
    observe('EMPTY_CALLBACK', entry);
    return '没有获取到微信手机号，可重试或填写号码。';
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
            timeout: 4000,
            success(result) {
                if (result.statusCode === 200 && result.data?.code === 0) return;
                lastReported.delete(slot);
                const header = Object.keys(result.header || {}).find((key) => key.toLowerCase() === 'x-trace-id');
                const trace = result.header?.[header] || '';
                const businessCode = Number.isSafeInteger(result.data?.code) ? result.data.code : '';
                console.warn('[手机号诊断]', entry, 'response', result.statusCode, businessCode,
                    /^[a-f0-9]{32}$/.test(trace) ? trace : '');
            },
            fail() {
                lastReported.delete(slot);
                console.warn('[手机号诊断]', entry, 'network');
            }});
    } catch {
        console.warn('[手机号诊断]', 'unavailable');
    }
}

/** 本次确认的微信授权凭据只发给当前商家服务. */
function exchange(requestKey, code) {
    const appId = typeof wx.getAccountInfoSync === 'function' ? wx.getAccountInfoSync()?.miniProgram?.appId : '';
    return util.request(api.PurchaseIntents + '/contact-phone', {requestKey, code, appId}, 'POST', 'application/json');
}

/** 只将号码通过页面间事件交还当次交易, 不写 URL 或本地存储. */
function openForm(entry, onContact, resume = false) {
    const token = wx.getStorageSync('token') || '';
    return wx.navigateTo({url: '/pages/contact-details/index?from=' + entry + (resume ? '&resume=1' : ''),
        events: {contact: (value) => {
            if (token && token === wx.getStorageSync('token')) onContact(value);
        }},
        fail: () => wx.showToast({title: '暂时无法打开，请重试', icon: 'none'})});
}

/** 联系信息在来源页面只显示脱敏号码. */
function mask(phone) {
    return phone.slice(0, 3) + '****' + phone.slice(-4);
}

module.exports = {callbackIssue, exchange, openForm, mask};
