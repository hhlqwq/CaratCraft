const assert = require('node:assert/strict');
const {test} = require('node:test');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const arrangement = require('../../apps/miniapp/services/necklace-arrangement.js');
const root = path.resolve(__dirname, '../../apps/miniapp');

test('穿珠扣头可按一扣一珠分别连接，空扣与孔径不匹配均计入待配对', () => {
    const options = [
        {id: 1, componentType: 'accessory', materialParams: '{"lengthRole":"HANGING","hangerPinDiameterMm":0.6}'},
        {id: 2, componentType: 'pearl', materialParams: '{"holeDiameterMm":0.7}'},
        {id: 3, componentType: 'pearl', materialParams: '{"holeDiameterMm":0.45}'},
        {id: 4, componentType: 'accessory', materialParams: '{"lengthRole":"HANGING"}'},
    ];
    assert.equal(arrangement.pendingHangers([1, 2, 1, 2, 4], options), 0);
    assert.equal(arrangement.pendingHangers([1, 1, 2, 1, 3], options), 2);
    assert.equal(arrangement.pendingHangers([2, 1], options), 1);
});

/** 隔离微信运行环境, 控制请求返回顺序和登录身份. */
function pageFixture(relative, dependencies, wx = {}) {
    let page;
    vm.runInNewContext(fs.readFileSync(path.join(root, relative), 'utf8'), {
        require: (name) => {
            if (name === '../../services/home-photo.js') {
                return require('../../apps/miniapp/services/home-photo.js');
            }
            if (name.endsWith('/asset-address.js')) return require('../../apps/miniapp/utils/asset-address.js');
            if (name.endsWith('/photo-kind.js')) return require('../../apps/miniapp/components/necklace-3d/photo-kind.js');
            if (name.endsWith('/contact-phone.js')) return {mask: (phone) => phone.slice(-4)};
            if (!(name in dependencies)) {
                throw new Error(name);
            }
            return dependencies[name];
        },
        Page: (definition) => {
            page = definition;
        },
        wx,
    });
    page.setData = (values) => Object.assign(page.data, values);
    return page;
}

/** 两个相同扣头和一个尾扣, 只有第二个扣头需要配珠. */
async function matchingEditor(stock = 2) {
    const page = pageFixture('pages/designer/designer.js', {
        '../../config/api.js': {},
        '../../utils/util.js': {
            request: async () => ({code: 0, data: {sizing: {capacityReady: true}}}),
        },
        '../../services/necklace-arrangement.js': arrangement,
    }, {getStorageSync: () => '', showToast: () => {}});
    page._sessionToken = '';
    page.data.componentGroups = [
        {type: 'accessory', options: [
            {id: 1, componentType: 'accessory', name: '吊挂扣',
                materialParams: '{"lengthRole":"HANGING","hangerPinDiameterMm":0.65}'},
        ]},
        {type: 'clasp', options: [{id: 2, componentType: 'clasp', name: '元宝尾扣'}]},
        {type: 'pearl', options: [
            {id: 3, name: '白珠', availableInstances: stock, materialParams: '{"holeDiameterMm":0.65}'},
            {id: 4, name: '小孔珠', materialParams: '{"holeDiameterMm":0.5}'},
            {id: 5, name: '未测珠', materialParams: '{}'},
            {id: 6, name: '串珠', materialParams: '{"lengthRole":"INLINE","holeDiameterMm":0.8}'},
            {id: 7, name: '缺货珠', availableInstances: 0, materialParams: '{"holeDiameterMm":0.8}'},
            {id: 8, name: '参考珠', referenceOnly: true, materialParams: '{"holeDiameterMm":0.8}'},
        ].map((item) => ({...item, componentType: 'pearl'}))},
    ];
    page.setData({addCount: 5, showBatch: true, activeGroupType: 'clasp', activeMaterialVariant: '旧筛选'});
    await page.updateArrangement([1, 3, 1, 2], false);
    return page;
}

test('自动定位缺珠的扣头, 只列出已核对且库存足够的珍珠, 一次只配一颗', async () => {
    const page = await matchingEditor();
    assert.equal(page.data.pairing, true);
    assert.equal(page.data.activeIndex, 2);
    assert.equal(page.data.showBatch, false);
    assert.deepEqual(Array.from(page.data.activeOptions, (item) => item.id), [3]);
    await page.selectOption({currentTarget: {dataset: {id: 4}}});
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [1, 3, 1, 2]);
    await page.selectOption({currentTarget: {dataset: {id: 3}}});
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [1, 3, 1, 3, 2]);
    assert.equal(page.data.activeMaterial.attached, true);
    assert.equal(page.data.pairing, false);
    page.undoArrangement();
    assert.equal(page.data.pairing, true);
    page.redoArrangement();
    assert.equal(page.data.emptyHangers.length, 0);
});

test('单珠吊坠按穿针试换同一位置, 仅显式加珠使用链端条件, 撤销后仍可换吊珠', async () => {
    const page = await matchingEditor(1);
    page.data.componentGroups.push({type: 'chain', options: [
        {id: 9, name: '银链', componentType: 'chain', materialParams: '{"endDiameterMm":0.8}'},
    ]});
    page.data.componentGroups.find((group) => group.type === 'pearl').options.push({
        id: 10, componentType: 'pearl', name: '水滴珠', materialParams: '{"holeDiameterMm":0.7}',
    });
    await page.updateArrangement([9, 1, 3, 2], false, {activeIndex: -1, activeGroupType: 'pearl'});
    assert.equal(page.data.activeIndex, 2);
    assert.equal(page.data.replacingDrop, true);
    assert.deepEqual(Array.from(page.data.activeOptions, (item) => item.id), [3, 10]);
    await page.selectOption({currentTarget: {dataset: {id: 3}}});
    assert.equal(page.data.canUndo, false);
    assert.equal(page.data.editMode, 'replace');
    page.selectIndex(0);
    page.switchGroup({currentTarget: {dataset: {type: 'pearl'}}});
    assert.equal(page.data.activeIndex, 2);
    const drop = {currentTarget: {dataset: {id: 10}}};
    page.showMaterialInfo(drop);
    assert.equal(page.data.materialInfo.action, '换成这款');
    await page.applyMaterialInfo(drop);
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [9, 1, 10, 2]);
    assert.equal(page.data.replacingDrop, true);
    page.setEditMode({currentTarget: {dataset: {mode: 'insert'}}});
    assert.equal(page.data.activeOptions.find((item) => item.id === 3).cannotThread, true);
    await page.selectOption({currentTarget: {dataset: {id: 6}}});
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [9, 1, 10, 6, 2]);
    page.undoArrangement();
    assert.equal(page.data.replacingDrop, true);
    page.redoArrangement();
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [9, 1, 10, 6, 2]);
});

test('同一颗珠子可挂扣但不能直穿粗链, 未测量和临界尺寸保留服务端校验', async () => {
    const page = await matchingEditor();
    page.data.componentGroups.push({type: 'chain', options: [
        {id: 9, name: '银链', componentType: 'chain', materialParams: '{"endDiameterMm":0.8}'},
    ]});
    await page.updateArrangement([9, 1, 3, 1, 2], false);
    assert.equal(page.data.pairing, true);
    assert.equal(page.data.activeOptions.find((option) => option.id === 3).cannotThread, false);
    page.deferPairing();
    page.switchGroup({currentTarget: {dataset: {type: 'pearl'}}});
    const blocked = (id) => page.data.activeOptions.find((option) => option.id === id).cannotThread;
    assert.equal(blocked(5), false);
    assert.equal(blocked(6), false);
    assert.equal(blocked(3), true);
    page.selectOption({currentTarget: {dataset: {id: 3}}});
    assert.equal(page.data.materialInfo.cannotThread, true);
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [9, 1, 3, 1, 2]);
});

test('没有合适的珍珠时可暂缓, 确认时重新定位, 移除空扣不影响尾扣和原配对', async () => {
    const page = await matchingEditor(1);
    assert.equal(page.data.activeOptions.length, 0);
    page.deferPairing();
    page.switchGroup({currentTarget: {dataset: {type: 'clasp'}}});
    assert.equal(page.data.pairing, false);
    page.submitDesign();
    assert.equal(page.data.pairing, true);
    assert.equal(page.data.activeIndex, 2);
    await page.editInstance({currentTarget: {dataset: {action: 'remove'}}});
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [1, 3, 2]);
    assert.equal(page.data.emptyHangers.length, 0);
});

/** 重复材料实例独立编辑, 撤回所需原数组保持不变. */
test('重复材料插入复制调序删除保持实例顺序', () => {
    const original = [1, 2];
    const added = arrangement.edit(original, 'insert', 0, 1);
    assert.deepEqual(added, [1, 1, 2]);
    assert.deepEqual(original, [1, 2]);
    assert.deepEqual(arrangement.edit(added, 'replace', 1, 7), [1, 7, 2]);
    assert.deepEqual(added, [1, 1, 2]);
    assert.throws(() => arrangement.edit(added, 'replace', -1, 7), /选中/);
    assert.deepEqual(arrangement.edit(added, 'copy', 1), [1, 1, 1, 2]);
    assert.deepEqual(arrangement.edit(added, 'right', 1), [1, 2, 1]);
    assert.deepEqual(arrangement.edit(added, 'remove', 0), [1, 2]);
    assert.deepEqual(arrangement.edit(added, 'clear', 0), []);
    assert.throws(() => arrangement.edit(Array(2048).fill(1), 'insert', 0, 1), /2048/);
});

/** 清空可撤回, 报价请求包含重复实例而不退回单选模型. */
test('编辑器清空撤回恢复完整排列并发送有序报价', async () => {
    const requests = [];
    const page = pageFixture(
        'pages/designer/designer.js',
        {
            '../../utils/util.js': {
                request: (url, data) => {
                    requests.push(data);
                    return Promise.resolve({code: 0, data: {totalPrice: 10, sizing: {capacityReady: true}}});
                },
            },
            '../../config/api.js': {},
            '../../services/necklace-arrangement.js': arrangement,
        },
        {getStorageSync: () => '', showModal: (options) => options.success({confirm: true})}
    );
    page._sessionToken = '';
    page.data.componentGroups = [{type: 'pearl', options: [{id: 1, name: '珍珠', componentType: 'pearl'}]}];
    await page.updateArrangement([1, 1], false);
    page.editInstance({currentTarget: {dataset: {action: 'clear'}}});
    assert.equal(page.data.arrangementOptionIds.length, 0);
    page.undoArrangement();
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [1, 1]);
    assert.deepEqual(Array.from(requests.at(-1).arrangementOptionIds), [1, 1]);
    assert.equal(requests.at(-1).optionIds, undefined);
    page.setData({activeIndex: 0, copyCount: 5});
    await page.editInstance({currentTarget: {dataset: {action: 'copy'}}});
    assert.equal(page.data.arrangementOptionIds.length, 7);
    page.undoArrangement();
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [1, 1]);
});

/** 草稿详情切换与配置切换使用同一代次边界, 防止恢复旧设计覆盖新设计. */
test('连续打开草稿时迟到详情不能覆盖最新草稿', async () => {
    const requests = [];
    const page = pageFixture('pages/designer/designer.js', {
        '../../utils/util.js': {
            request: (url, data) => new Promise((resolve) => requests.push({url, data, resolve})),
        },
        '../../config/api.js': {
            CustomizationDetail: '/detail',
            CustomizationConfig: '/config',
            CustomizationQuote: '/quote',
        },
        '../../services/necklace-arrangement.js': arrangement,
    });
    const first = page.loadDesignSnapshot(1);
    const second = page.loadDesignSnapshot(2);
    requests[1].resolve({
        code: 0,
        data: {
            id: 2,
            goodsId: 20,
            version: 3,
            status: 'DRAFT',
            configurationJson: '{"arrangementOptionIds":[7,7]}',
        },
    });
    requests[0].resolve({
        code: 0,
        data: {id: 1, goodsId: 10, version: 0, status: 'DRAFT', configurationJson: '{}'},
    });
    await first;
    assert.equal(page.data.draftId, 2);
    assert.equal(page.data.goodsId, 20);
    requests[2].resolve({
        code: 0,
        data: {
            product: {requiredComponentTypes: 'pearl'},
            options: [{id: 7, name: '珍珠', componentType: 'pearl'}],
            primaryProductId: 22,
        },
    });
    await second;
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [7, 7]);
    assert.equal(page.data.draftVersion, 3);
    requests[3].resolve({code: 0, data: {totalPrice: 100}});
});

/** 社区分类切换后的旧响应不能污染新信息流. */
test('社区分类切换隔离迟到响应', async () => {
    const pending = [];
    const page = pageFixture(
        'pages/community/index.js',
        {
            '../../config/api.js': {ApiOrigin: 'https://example.test'},
            '../../utils/util.js': {},
            '../../services/home-campaign.js': require('../../apps/miniapp/services/home-campaign.js'),
            '../../services/community.js': {
                request: () => new Promise((resolve) => pending.push(resolve)),
                present: (item) => item,
            },
        },
        {getStorageSync: () => '', stopPullDownRefresh: () => {}}
    );
    const first = page.load(true);
    page.data.kind = 'DESIGN';
    const second = page.load(true);
    pending[1]({records: [{id: 2}], total: 1});
    await second;
    pending[0]({records: [{id: 1}], total: 1});
    await first;
    assert.equal(page.data.records[0].id, 2);
});

/** 失败分页不前移页码, 下一次仍请求相同页. */
test('社区分页失败可以重试同一页', async () => {
    const pages = [];
    const page = pageFixture(
        'pages/community/index.js',
        {
            '../../config/api.js': {ApiOrigin: 'https://example.test'},
            '../../utils/util.js': {},
            '../../services/home-campaign.js': require('../../apps/miniapp/services/home-campaign.js'),
            '../../services/community.js': {
                request: (route, data) => {
                    pages.push(data.page);
                    return Promise.reject(new Error('offline'));
                },
                present: (item) => item,
            },
        },
        {getStorageSync: () => '', stopPullDownRefresh: () => {}}
    );
    Object.assign(page.data, {page: 1, records: [{id: 1}], total: 21});
    await page.load(false);
    await page.load(false);
    assert.deepEqual(pages, [2, 2]);
    assert.equal(page.data.page, 1);
});

/** 网络失败后正文和图片不能丢失, 重试使用同一发布键. */
test('社区发布失败保留内容并沿用幂等键', async () => {
    const keys = [];
    const page = pageFixture('pages/community/publish.js', {
        '../../services/community.js': {
            loggedIn: () => true,
            request: (route, data) => {
                keys.push(data.requestKey);
                return Promise.reject(new Error('offline'));
            },
        },
        '../../utils/util.js': {},
        '../../config/api.js': {},
    });
    Object.assign(page.data, {
        kindIndex: 2,
        title: '建议',
        content: '希望添加新材料',
        images: [{id: 7}],
    });
    page._requestKey = 'stable_publish_request';
    page.submit();
    await new Promise((resolve) => setImmediate(resolve));
    page.submit();
    await new Promise((resolve) => setImmediate(resolve));
    assert.deepEqual(keys, ['stable_publish_request', 'stable_publish_request']);
    assert.equal(page.data.content, '希望添加新材料');
    assert.equal(page.data.images[0].id, 7);
    assert.equal(page.data.saving, false);
});

/** 同一作品重复点击保留本人主动勾选, 更换作品要求重新授权. */
test('社区设计按作品身份选中并分别校验公开授权', () => {
    const page = pageFixture('pages/community/publish.js', {
        '../../services/community.js': {loggedIn: () => true, requestKey: () => 'request-key'},
        '../../utils/util.js': {},
        '../../config/api.js': {},
    });
    Object.assign(page.data, {title: '作品分享', designs: [{id: 3, key: '3'}, {id: 4, key: '4'}]});
    page.submit();
    assert.equal(page.data.error, '请选择一份已保存的珍珠设计');
    const first = {currentTarget: {dataset: {id: '3'}}};
    page.selectDesign(first);
    page.submit();
    assert.equal(page.data.error, '请确认同意公开所选设计的材料排列');
    page.consent({detail: {value: ['yes']}});
    page.selectDesign(first);
    assert.equal(page.data.consent, true);
    page.selectDesign({currentTarget: {dataset: {id: '4'}}});
    assert.equal(page.data.consent, false);
});

/** 品牌重命名后保留DIY、灵感和购物车的实际路由. */
test('四板块导航和购物车路由保持一致', () => {
    const app = JSON.parse(fs.readFileSync(path.join(root, 'app.json'), 'utf8'));
    assert.deepEqual(
        app.tabBar.list.map((item) => item.text),
        ['DIY', '商城', '灵感', '我的']
    );
    assert.equal(app.window.navigationBarTitleText, '珍会玩');
    assert.equal(app.pages[0], 'pages/diy/index');
    assert.equal(app.tabBar.list[0].pagePath, 'pages/diy/index');
    assert.ok(app.pages.includes('pages/designer/designer'));
    assert.ok(!app.tabBar.list.some((item) => item.pagePath === 'pages/designer/designer'));
    assert.equal(app.tabBar.list[2].pagePath, 'pages/community/index');
    assert.ok(app.pages.includes('pages/cart/cart'));
    assert.ok(
        fs
            .readFileSync(path.join(root, 'pages/ucenter/index/index.wxml'), 'utf8')
            .includes('url="/pages/cart/cart"')
    );
    assert.match(
        fs.readFileSync(path.join(root, 'pages/goods/goods.js'), 'utf8'),
        /wx\.navigateTo\(\{\s*url: '\/pages\/cart\/cart'/
    );
});

/** 社区二维示意只从公开副本重建, 不需要原草稿或内部材料ID. */
test('公开设计副本仅在详情创建只读三维材料', () => {
    const module = {exports: {}};
    vm.runInNewContext(fs.readFileSync(path.join(root, 'services/community.js'), 'utf8'), {
        module,
        require: (name) =>
            name === './home-photo.js' ? require('../../apps/miniapp/services/home-photo.js') :
            name.endsWith('asset-address.js') ? require('../../apps/miniapp/utils/asset-address.js') :
            name === './necklace-arrangement.js'
                ? arrangement
                : name === '../config/api.js'
                  ? {ApiOrigin: 'https://merchant.example'}
                  : {},
    });
    const post = module.exports.present({
        designJson: JSON.stringify({
            arrangement: [
                {position: 0, componentType: 'pearl', name: '小珠', sizeMm: 5},
                {position: 1, componentType: 'pearl', name: '大珠', sizeMm: 10},
            ],
        }),
        imagesJson: '["/upload/owned.png"]',
    }, true);
    assert.equal(post.publicOptionIds.length, 2);
    const [first, second] = post.publicGroups[0].options;
    assert.equal(JSON.parse(second.materialParams).diameterMm / JSON.parse(first.materialParams).diameterMm, 2);
    assert.equal(post.images[0], 'https://merchant.example/upload/owned.png');
});

test('多珠款前后移动保留两组吊珠和固定链扣位置', () => {
    const options = [
        {id: 1, componentType: 'chain'},
        {id: 2, componentType: 'accessory', materialParams: '{"lengthRole":"HANGING","hangerPinDiameterMm":0.6}'},
        {id: 3, componentType: 'pearl', materialParams: '{"holeDiameterMm":0.7}'},
        {id: 4, componentType: 'pearl', materialParams: '{"holeDiameterMm":0.9}'},
        {id: 5, componentType: 'clasp'},
    ];
    const ids = [1, 2, 3, 4, 2, 4, 5];
    const move = arrangement.movement(ids, options, 2, 1);
    assert.deepEqual(move, {ids: [1, 4, 2, 3, 2, 4, 5], index: 3});
    assert.deepEqual(arrangement.movement(move.ids, options, 2, -1).ids, ids);
    assert.equal(arrangement.movement(ids, options, 1, -1), null);
    assert.equal(arrangement.movement(ids, options, 5, 1), null);
});
