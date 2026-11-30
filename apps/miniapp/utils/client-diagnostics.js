const allowed = {
    index: 'shop',
    catalog: 'shop',
    goods: 'shop',
    designer: 'diy',
    community: 'community',
    uc: 'my',
};
const sent = new Map();

/** 只发送固定异常分类和粗粒度运行环境, 不传递异常原文、输入或设备标识. */
function record(kind, trace = '') {
    try {
        const api = require('../config/api.js');
        const token = wx.getStorageSync('token');
        if (!token) return;
        const pages = getCurrentPages();
        const segment = pages[pages.length - 1]?.route?.split('/')[1];
        const route = Object.hasOwn(allowed, segment) ? allowed[segment] : 'other';
        const now = Date.now();
        const key = kind + ':' + route;
        if (now - (sent.get(key) || 0) < 60000) return;
        sent.set(key, now);
        const account = wx.getAccountInfoSync?.().miniProgram;
        const device = wx.getDeviceInfo?.();
        const platform = device?.platform || '';
        wx.request({
            url: api.ClientDiagnostic,
            method: 'POST',
            header: {'Content-Type': 'application/json', token},
            data: {
                kind,
                route,
                trace: /^[0-9a-f]{32}$/.test(trace) ? trace : '',
                version: /^[0-9]{1,6}(?:\.[0-9]{1,6}){2}$/.test(account?.version || '')
                    ? account.version
                    : 'unknown',
                environment: ['ios', 'android', 'devtools'].includes(platform)
                    ? platform
                    : 'unknown',
            },
            timeout: 5000,
        });
    } catch {
        // 本地诊断能力不可用时保持正常业务流程.
    }
}

module.exports = {record};
