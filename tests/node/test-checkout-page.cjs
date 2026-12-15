/* 真实结算页面和共享读写服务回归, 不访问微信或业务账号. */
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {test} = require('node:test');

/** 装配真实CommonJS依赖并用可控网络观察页面状态和导航. */
function fixture() {
    let page;
    let token = 'A';
    const calls = [];
    const navigation = [];
    const messages = [];
    const app = {globalData: {}};
    const api = {CartCheckout: 'checkout', OrderSubmit: 'submit', PurchaseIntents: 'intent'};
    const util = {
        showErrorToast: (message) => messages.push(message),
        request: (url, data) =>
            new Promise((resolve, reject) => calls.push({url, data, resolve, reject})),
    };
    const wx = {
        getStorageSync: (key) => (key === 'token' ? token : key === 'addressId' ? 12 : undefined),
        stopPullDownRefresh() {},
        removeStorageSync() {},
        redirectTo: (options) => {
            navigation.push(options.url);
            options.fail?.({});
            options.complete?.();
        },
    };
    const cache = new Map();
    /** 仅替换传输和宿主边界, 页面与公共服务均加载仓库原件. */
    function load(file) {
        if (file.endsWith('/utils/util.js')) {
            return util;
        }
        if (file.endsWith('/config/api.js')) {
            return api;
        }
        if (cache.has(file)) {
            return cache.get(file);
        }
        const box = {exports: {}};
        vm.runInNewContext(fs.readFileSync(file, 'utf8'), {
            module: box,
            console,
            wx,
            Page: (definition) => {
                page = definition;
            },
            getApp: () => app,
            require: (name) => load(path.resolve(path.dirname(file), name).replaceAll('\\', '/')),
        });
        cache.set(file, box.exports);
        return box.exports;
    }
    load(path.resolve('apps/miniapp/pages/shopping/checkout/checkout.js').replaceAll('\\', '/'));
    page.setData = (patch) => Object.assign(page.data, patch);
    page.onLoad({});
    /** 提供一次明确的服务端结算成功响应. */
    function resolveCheckout(call, price = '10.00', options = {}) {
        call.resolve({
            code: 0,
            data: {
                checkedGoodsList: [{goodsId: 1, productId: 2, number: 1}],
                checkedAddress: {id: 12},
                actualPrice: price,
                ...options,
            },
        });
    }
    /** 完成首次真实页面读取, 后续用例只操作提交边界. */
    async function ready() {
        const reading = page.onShow();
        resolveCheckout(calls.at(-1));
        await reading;
    }
    return {
        page,
        calls,
        navigation,
        messages,
        ready,
        resolveCheckout,
        setToken: (next) => {
            token = next;
        },
    };
}

/** 联系确认只使用已同意的收货地址, 不新建订单或进入支付页. */
test('普通商品联系确认复用收货地址且需要明确同意', async () => {
    const f = fixture();
    const reading = f.page.onShow();
    f.resolveCheckout(f.calls[0], '10.00', {
        commerceMode: 'CONTACT', paymentAvailable: false, checkedAddress: {id: 12, telNumber: '13800000000'},
    });
    await reading;
    await f.page.submitOrder();
    assert.equal(f.calls.length, 1);
    f.page.allowContact({detail: {value: ['agree']}});
    const submitting = f.page.submitOrder();
    assert.equal(f.calls[1].url, 'intent');
    assert.equal(f.calls[1].data.addressId, 12);
    assert.equal(f.calls[1].data.checkout.phone, undefined);
    assert.equal(f.calls[1].data.checkout.consent, true);
    f.calls[1].resolve({code: 0, data: {id: 55}});
    await submitting;
    assert.deepEqual(f.navigation, ['/pages/ucenter/purchaseIntents/index?id=55&submitted=1']);
    assert.equal(f.page.data.contactConsent, false);
});

/** 收件号码改变后, 上一位收件人的联系同意不能继续使用. */
test('同一地址修改电话后需要重新确认联系', async () => {
    const f = fixture();
    const read = f.page.onShow();
    f.resolveCheckout(f.calls[0], '10.00', {
        commerceMode: 'CONTACT', checkedAddress: {id: 12, telNumber: '13800000000'},
    });
    await read;
    f.page.allowContact({detail: {value: ['agree']}});
    assert.equal(f.page.data.contactConsent, true);
    const reload = f.page.getCheckoutInfo();
    f.resolveCheckout(f.calls[1], '10.00', {
        commerceMode: 'CONTACT', checkedAddress: {id: 12, telNumber: '13900000000'},
    });
    await reload;
    assert.equal(f.page.data.contactConsent, false);
    assert.equal(f.page.data.issue.target, 'contact-consent');
});

/** 加载和失败期间不允许以旧价或默认零元提交. */
test('结算读取失败阻止下单并允许显式重试', async () => {
    const f = fixture();
    const reading = f.page.onShow();
    await f.page.submitOrder();
    assert.equal(f.calls.length, 1);
    f.calls[0].reject(new Error('断网'));
    await reading;
    assert.ok(f.page.data.readError);
    assert.equal(f.page.data.actualPrice, null);
    await f.page.submitOrder();
    assert.equal(f.calls.length, 1);
    const retry = f.page.retryRead();
    f.resolveCheckout(f.calls[1]);
    await retry;
    assert.equal(f.page.data.checkoutReady, true);
});

/** 后发读取优先, 旧报价不能覆盖新的金额. */
test('结算隔离乱序报价', async () => {
    const f = fixture();
    const first = f.page.onShow();
    const second = f.page.getCheckoutInfo();
    f.resolveCheckout(f.calls[1], '20.00');
    await second;
    f.resolveCheckout(f.calls[0], '10.00');
    await first;
    assert.equal(f.page.data.actualPrice, '20.00');
});

/** 连点只创建一次订单, 导航失败后仍只能继续已有订单付款. */
test('结算冻结明细防重并恢复已有订单付款', async () => {
    const f = fixture();
    await f.ready();
    const submit = f.page.submitOrder();
    await f.page.submitOrder();
    assert.equal(f.calls.length, 2);
    assert.equal(f.calls[1].url, 'submit');
    assert.equal(
        JSON.stringify(f.calls[1].data.expectedItems),
        '[{"goodsId":1,"productId":2,"number":1}]'
    );
    f.calls[1].resolve({code: 0, data: {orderInfo: {id: 98}}});
    await submit;
    assert.equal(f.page.data.createdOrderId, 98);
    f.page.onShow();
    await f.page.submitOrder();
    assert.equal(f.calls.length, 2);
    assert.deepEqual(f.navigation, ['/pages/pay/pay?orderId=98', '/pages/pay/pay?orderId=98']);
});

/** 账号切换和离页均不能接收旧下单结果或跳到上一账号支付页. */
test('结算写入结果核对账号与页面', async () => {
    for (const leave of [false, true]) {
        const f = fixture();
        await f.ready();
        const submit = f.page.submitOrder();
        if (leave) {
            f.page.onUnload();
        } else {
            f.setToken('B');
            f.page.onShow();
        }
        f.calls[1].resolve({code: 0, data: {orderInfo: {id: 98}}});
        await submit;
        assert.equal(f.navigation.length, 0);
        assert.equal(f.page.data.createdOrderId, null);
    }
});

/** 服务端设计身份与路由不一致时, 不能继续使用旧快照. */
test('结算拒绝错配设计和损坏响应', async () => {
    const f = fixture();
    f.page.setData({designSnapshotId: 88});
    const reading = f.page.onShow();
    f.calls[0].resolve({
        code: 0,
        data: {
            designSnapshotId: 99,
            checkedAddress: {id: 12},
            checkedGoodsList: [{goodsId: 1, productId: 2, number: 1}],
            actualPrice: '10.00',
        },
    });
    await reading;
    assert.ok(f.page.data.readError);
    assert.equal(f.page.data.checkoutReady, false);
});

/** 两个版本随同购买需求发送, 顾客须主动确认确切的发布版本. */
test('定制购买分别处理商家未发布和顾客待确认，并保留报价与须知版本', async () => {
    const f = fixture();
    f.page.setData({designSnapshotId: 88, checkoutId: 'accepted-quote'});
    const quote = {
        commerceMode: 'CONTACT',
        checkedAddress: {id: 12, telNumber: '13800000000'},
        designSnapshotId: 88,
        designQuote: {formalQuoteVersion: 2},
    };
    const missing = f.page.onShow();
    f.resolveCheckout(f.calls[0], '99.00', quote);
    await missing;
    assert.equal(f.page.data.issue.target, 'merchant-terms');
    await f.page.submitOrder();
    assert.equal(f.calls.length, 1);

    const published = f.page.getCheckoutInfo();
    f.resolveCheckout(f.calls[1], '99.00', {...quote, customPurchaseTerms: {version: 7}});
    await published;
    assert.equal(f.page.data.issue.target, 'contact-consent');
    f.page.allowContact({detail: {value: ['agree']}});
    assert.equal(f.page.data.issue.target, 'customer-terms');
    f.page.acceptCustomTerms({detail: {value: ['agree']}});

    const updated = f.page.getCheckoutInfo();
    f.resolveCheckout(f.calls[2], '99.00', {...quote, customPurchaseTerms: {version: 8}});
    await updated;
    assert.equal(f.page.data.issue.target, 'customer-terms');
    await f.page.submitOrder();
    assert.equal(f.calls.length, 3);
    f.page.acceptCustomTerms({detail: {value: ['agree']}});
    const submit = f.page.submitOrder();
    await f.page.submitOrder();
    assert.equal(f.calls.length, 4);
    assert.equal(f.calls[3].url, 'intent');
    assert.equal(f.calls[3].data.checkout.checkoutId, 'accepted-quote');
    assert.equal(f.calls[3].data.checkout.quoteVersion, 2);
    assert.equal(f.calls[3].data.checkout.termsVersion, 8);
    assert.equal(f.calls[3].data.checkout.expectedAmount, '99.00');
    f.calls[3].resolve({code: 0, data: {id: 56}});
    await submit;
    assert.deepEqual(f.navigation, ['/pages/ucenter/purchaseIntents/index?id=56&submitted=1']);
});

/** 地址和须知未变时不重复勾选, 报价更新后必须核对新费用及授权. */
test('同一报价刷新保留同意，新报价重新确认', async () => {
    const f = fixture();
    f.page.setData({designSnapshotId: 88, checkoutId: 'accepted-quote'});
    for (const [index, version] of [2, 2, 3].entries()) {
        const reading = f.page.getCheckoutInfo();
        f.resolveCheckout(f.calls[index], '99.00', {
            commerceMode: 'CONTACT', checkedAddress: {id: 12, telNumber: '13800000000'},
            designSnapshotId: 88, designQuote: {formalQuoteVersion: version}, customPurchaseTerms: {version: 7},
        });
        await reading;
        assert.equal(f.page.data.contactConsent, index === 1);
        assert.equal(f.page.data.customTermsVersion, index === 1 ? 7 : 0);
        f.page.allowContact({detail: {value: ['agree']}});
        f.page.acceptCustomTerms({detail: {value: ['agree']}});
    }
});
