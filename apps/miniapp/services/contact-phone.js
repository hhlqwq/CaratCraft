const util = require('../utils/util.js');
const api = require('../config/api.js');

/** 根据微信本地回调区分取消、运行环境及能力错误, 不传播原始回调. */
function callbackIssue(detail) {
    const message = String(detail?.errMsg || '');
    if (/cancel|deny|denied/.test(message.toLowerCase())) return '你取消了手机号授权，可以稍后重新授权。';
    if (/no permission|not authorized|quota|未开通|权限不足/i.test(message)) {
        return '店铺暂时没有微信手机号授权权限，请联系商家。';
    }
    if (/mock|devtools|not support|not available|不支持|模拟/.test(message.toLowerCase())) {
        return '当前环境无法授权，请在微信真机打开此小程序后重试。';
    }
    return '微信没有返回授权凭据。若在开发者工具中，请用真机重试。';
}

/** 本次确认的微信授权凭据只发给当前商家服务. */
function exchange(requestKey, code) {
    const appId = typeof wx.getAccountInfoSync === 'function' ? wx.getAccountInfoSync()?.miniProgram?.appId : '';
    return util.request(api.PurchaseIntents + '/contact-phone', {requestKey, code, appId}, 'POST', 'application/json');
}

module.exports = {callbackIssue, exchange};
