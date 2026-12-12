/* 账号隔离回归使用合成状态, 不访问微信或业务接口. */
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {test} = require('node:test');
const root = path.join(__dirname, '../../apps/miniapp');

/** 给页面提供独立存储和可控制的请求, 不共享其他用例的会话. */
function fixture(file, dependencies = {}) {
    let page;
    const storage = {token: 'A', userInfo: {nickname: 'A'}};
    const app = {globalData: {token: 'A', userInfo: {nickname: 'A'}, selectedCoupon: {id: 7}}};
    const calls = [];
    const wx = {
        getStorageSync: (key) => storage[key],
        setStorageSync: (key, value) => {
            storage[key] = value;
        },
        removeStorageSync: (key) => {
            delete storage[key];
        },
        showLoading() {},
        hideLoading() {},
        showToast() {},
        switchTab() {},
        showModal: (options) => options.success({confirm: true}),
        request: (options) => calls.push(options),
    };
    const context = {
        module: {exports: {}},
        wx,
        getApp: () => app,
        getCurrentPages: () => [],
        setTimeout,
        clearTimeout,
        Page: (definition) => {
            page = {...definition, data: structuredClone(definition.data)};
        },
        require: (name) => {
            if (name === './client-diagnostics.js') {
                return {record() {}};
            }
            if (name === '../../services/page-read.js') {
                const shared = {module: {exports: {}}, wx};
                vm.runInNewContext(
                    fs.readFileSync(path.join(root, 'services/page-read.js'), 'utf8'),
                    shared
                );
                return shared.module.exports;
            }
            if (name.endsWith('/asset-address.js')) return require('../../apps/miniapp/utils/asset-address.js');
            if (name.endsWith('/photo-kind.js')) return require('../../apps/miniapp/components/necklace-3d/photo-kind.js');
            if (name.endsWith('/contact-phone.js') && !dependencies[name]) return {mask: (phone) => phone.slice(-4)};
            if (!(name in dependencies)) {
                throw new Error('测试未提供依赖: ' + name);
            }
            return dependencies[name];
        },
    };
    vm.runInNewContext(fs.readFileSync(path.join(root, file), 'utf8'), context);
    if (page) {
        page.setData = (values) => Object.assign(page.data, values);
    }
    return {page, storage, app, calls, exported: context.module.exports, wx};
}

/** 主动退出清空身份及购买上下文, 保留无关应用设置. */
test('会话清理覆盖全局令牌与本地购买上下文', () => {
    const {storage, app, exported} = fixture('utils/util.js', {'../config/api.js': {}});
    Object.assign(storage, {userId: 1, addressId: 9, designerSnapshotId: 12, theme: 'light'});
    exported.clearSession();
    assert.equal(storage.token, undefined);
    assert.equal(storage.userId, undefined);
    assert.equal(storage.designerSnapshotId, undefined);
    assert.equal(app.globalData.token, '');
    assert.equal(app.globalData.userCoupon, 'NO_USE_COUPON');
    assert.equal(Object.keys(app.globalData.selectedCoupon).length, 0);
    assert.equal(storage.theme, 'light');
});

/** 普通成功响应也必须核对令牌, 不能只对401做账号隔离. */
test('旧账号成功响应在令牌变化后被拒绝', async () => {
    const {storage, calls, exported} = fixture('utils/util.js', {'../config/api.js': {}});
    const pending = exported.request('/profile');
    storage.token = 'B';
    calls[0].success({statusCode: 200, data: {code: 0, data: {nickname: 'A'}}});
    calls[0].complete();
    await assert.rejects(pending, /账号已切换/);
    assert.equal(storage.token, 'B');
});

/** 协议更新只打开一个确认页, 不清除会话或自动重放交易请求. */
test('协议更新导航去重且保留现有会话', async () => {
    const {calls, exported, wx, storage} = fixture('utils/util.js', {'../config/api.js': {}});
    const navigation = [];
    wx.navigateTo = (options) => navigation.push(options);
    const results = Promise.allSettled([exported.request('/first'), exported.request('/second')]);
    for (const request of calls) {
        request.success({statusCode: 200, data: {code: 428}});
        request.complete();
    }
    const completed = await results;
    assert.equal(
        completed.every((item) => item.status === 'rejected'),
        true
    );
    assert.equal(navigation.length, 1);
    assert.equal(navigation[0].url, '/pages/ucenter/legal/index');
    assert.equal(storage.token, 'A');
    assert.equal(calls.length, 2);
});

/** 个人中心即使使用独立请求替身, 迟到资料也不能覆盖新账号存储. */
test('个人资料回调同时核对账号和页面代次', async () => {
    let complete;
    const util = {
        request: () =>
            new Promise((resolve) => {
                complete = resolve;
            }),
    };
    const {page, storage} = fixture('pages/ucenter/index/index.js', {
        '../../../utils/util.js': util,
        '../../../config/api.js': {},
        '../../../services/recent-design.js': {recentDesign: async () => null},
    });
    page.onShow();
    storage.token = 'B';
    storage.userInfo = {nickname: 'B'};
    complete({code: 0, data: {nickname: 'A'}});
    await new Promise(setImmediate);
    assert.equal(storage.userInfo.nickname, 'B');
});

/** 微信授权后取消资料编辑, 不应提前写入账号或在下一次编辑沿用凭据. */
test('资料号码仅保存时提交，取消和离页清空临时选择', async () => {
    const writes = [];
    const {page} = fixture('pages/ucenter/index/index.js', {
        '../../../utils/util.js': {request: async (url, data) => {
            writes.push(data);
            return {code: 0, data: {nickname: 'A'}};
        }},
        '../../../config/api.js': {},
        '../../../services/recent-design.js': {},
        '../../../services/contact-phone.js': {
            exchange: async () => ({code: 0, data: {masked: '138****0000', grant: 'temporary'}}),
        },
    });
    const event = {detail: {code: 'one-time'}};
    page.openProfileEditor();
    await page.authorizeProfilePhone(event);
    assert.equal(page.data.phonePreview, '138****0000');
    page.closeProfileEditor();
    assert.equal(page.pendingPhone, null);
    assert.equal(writes.length, 0);
    page.openProfileEditor();
    await page.authorizeProfilePhone(event);
    page.saveProfile();
    await new Promise(setImmediate);
    assert.equal(writes.length, 1);
    assert.match(writes[0].profileKey, /^profile_/);
    assert.equal(writes[0].phoneGrant, 'temporary');
    assert.equal(writes[0].contactPhone, undefined);
    page.onHide();
    assert.equal(page.pendingPhone, null);
    assert.equal(page.data.phonePreview, '');
});

/** 常驻DIY在账号切换时清除私人输入, 同账号切页仍保留正在编辑的内容. */
test('DIY账号切换清除草稿和身体输入但同账号保留编辑', () => {
    const {page, storage} = fixture('pages/designer/designer.js', {
        '../../utils/util.js': {},
        '../../config/api.js': {},
        '../../services/necklace-arrangement.js': {},
    });
    page._sessionToken = 'A';
    page.invalidateReference = () => {};
    page._entry = {goodsId: 0, snapshotId: 9, postId: 0};
    Object.assign(page.data, {
        draftId: 9,
        engraving: 'A的刻字',
        neckCircumferenceMm: 350,
        referenceResult: {goodsId: 10},
    });
    page.onShow();
    assert.equal(page.data.draftId, 9);
    storage.token = 'B';
    page.onShow();
    assert.equal(page.data.draftId, null);
    assert.equal(page.data.engraving, '');
    assert.equal(page.data.neckCircumferenceMm, '');
    assert.equal(page.data.referenceResult, null);
});

/** 游客首页读取宣传及组合筛选, 不交换微信身份或写会话. */
test('商城游客首页只请求宣传和组合商品，切换品类保留珍珠来源', async () => {
    const calls = [];
    const request = (endpoint, data) => {
        calls.push({endpoint, data});
        return Promise.resolve({code: 0, data: {banner: [], records: [], total: 0}});
    };
    const {exported} = fixture('services/pearl-store.js', {
        '../utils/util.js': {request},
        './community.js': {present: (record) => record},
        './home-photo.js': {...require('../../apps/miniapp/services/home-photo.js'), homePhoto: (url) => url},
        './home-campaign.js': require('../../apps/miniapp/services/home-campaign.js'),
        '../config/api.js': {Storefront: 'storefront', IndexUrlBanner: 'banner', PearlCatalog: 'catalog', CommunityBase: 'community/'},
    });
    const {page} = fixture('pages/index/index.js', {'../../services/pearl-store.js': exported});
    page.onLoad({source: 'SEAWATER'});
    await new Promise((resolve) => setImmediate(resolve));
    page.selectFilter({currentTarget: {dataset: {field: 'type', id: 'RING'}}});
    assert.equal(calls.map((item) => item.endpoint).join(','), 'storefront,banner,catalog,community/list,catalog');
    assert.equal(calls.at(-1).data.source, 'SEAWATER');
    assert.equal(calls.at(-1).data.type, 'RING');
});

/** 首屏精选根据实际筛选商品去重, 不从商家宣传数据伪造商品或价格. */
test('商城精选只展示当前来源的真实商品且不会在下方重复', () => {
    const {exported} = fixture('services/pearl-store.js', {
        '../utils/util.js': {},
        './community.js': {},
        './home-photo.js': {...require('../../apps/miniapp/services/home-photo.js'), homePhoto: (url) => url},
        './home-campaign.js': require('../../apps/miniapp/services/home-campaign.js'),
        '../config/api.js': {},
    });
    const {page} = fixture('pages/index/index.js', {'../../services/pearl-store.js': exported});
    page.setData({
        storefront: {
            recommendations: [{id: 10}, {id: 2, price: 1}],
        },
        goods: [
            {id: 1, retailPrice: 99, primaryPicUrl: 'one.jpg'},
            {id: 2, retailPrice: 120, listPicUrl: 'two.jpg'},
            {id: 3, retailPrice: 160, listPicUrl: 'three.jpg'},
            {id: 4, retailPrice: 55, listPicUrl: 'four.jpg'},
        ],
    });
    page.presentGoods();
    assert.equal(page.data.showcase.map((item) => item.id).join(','), '2,1,3');
    assert.equal(page.data.showcase[0].retailPrice, 120);
    assert.equal(page.data.visibleGoods.map((item) => item.id).join(','), '4');
    page.setData({type: 'RING'});
    page.presentGoods();
    assert.equal(page.data.showcase.length, 0);
    assert.equal(page.data.visibleGoods.length, 4);
});

/** 确保只允许开发环境的同源上传 HTTP 地址, 默认轮播和栏目横幅各自使用不同素材. */
test('默认首页运营素材独立且本地上传只接受开发同源地址', () => {
    const {publicSlides} = require('../../apps/miniapp/services/home-campaign.js');
    const sections = ['DIY', 'SHOP', 'DIY_BANNER', 'SHOP_BANNER'];
    const photos = sections.flatMap((section) => publicSlides(section).map((slide) => slide.photo));
    assert.equal(new Set(photos).size, photos.length);
    const origin = 'http://127.0.0.1:8888';
    const photo = origin + '/upload/sample.jpg';
    const config = {campaigns: [{page: 'SHOP', enabled: true, action: 'products', photo}]};
    assert.equal(publicSlides('SHOP', config, origin)[1].photo, photo);
    assert.notEqual(publicSlides('SHOP', config, 'https://release.example.test')[1].photo, photo);
});
