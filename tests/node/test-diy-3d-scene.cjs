const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {test} = require('node:test');

const mini = path.resolve(__dirname, '../../apps/miniapp');
const {previewScene, readMaterials} = require(
    path.join(mini, 'components/necklace-3d/scene.js')
);
const arrangement = require(path.join(mini, 'services/necklace-arrangement.js'));
const palette = [
    {
        type: 'pearl',
        options: [
            {id: 8, componentType: 'pearl', name: '六毫米', materialParams: '{"diameterMm":6}'},
            {id: 9, componentType: 'pearl', name: '十二毫米', materialParams: '{"diameterMm":12}'},
            {id: 10, componentType: 'pearl', name: '未测量', materialParams: '{"diameterMm":"8"}'},
        ],
    },
    {
        type: 'chain',
        options: [
            {id: 15, componentType: 'chain', name: '链条', materialParams: '{"lengthMm":400}'},
            {id: 16, componentType: 'chain', name: '长链', materialParams: '{"lengthMm":880}'},
        ],
    },
    {
        type: 'clasp',
        options: [{id: 21, componentType: 'clasp', name: '扣件', materialParams: '{"spanMm":10}'}],
    },
    {
        type: 'accessory',
        options: [
            {
                id: 33,
                componentType: 'accessory',
                name: '隔珠',
                materialParams: '{"spanMm":3,"lengthRole":"INLINE"}',
            },
            {
                id: 34,
                componentType: 'accessory',
                name: '坠饰',
                materialParams: '{"spanMm":15,"lengthRole":"HANGING"}',
            },
        ],
    },
];

/** 混排保留重复实例, 真珠径按比例显示, 通用配饰采用独立结构. */
test('3D 真实配置保留材料数、相对比例、阵列顺序与不同形状', () => {
    const ids = [8, 15, 9, 33, 8, 21, 34, 10];
    const scene = previewScene(ids, palette);
    const item = (index) => scene.parts.find((part) => part.index === index && (index === 1 || part.mesh !== 'chain'));
    assert.deepEqual(scene.optionIds, ids);
    assert.deepEqual(
        [...new Set(scene.parts.map((part) => part.index))].sort((left, right) => left - right),
        ids.map((_, index) => index)
    );
    assert.equal(item(2).radius / item(0).radius, 2);
    assert.equal(item(0).radius, item(4).radius);
    assert(item(0).point[0] < item(2).point[0] && item(2).point[0] < item(3).point[0]);
    assert.equal(item(1).mesh, 'chain');
    assert(scene.parts.filter((part) => part.index === 1).length > 2);
    assert.equal(item(5).mesh, 'clasp');
    assert.equal(item(6).mesh, 'decoration');
    assert(item(6).point[1] < item(3).point[1]);
    assert.equal(item(7).mesh, 'decoration');
    assert.equal(readMaterials(ids, palette)[7].sizeMm, null);
    assert.match(scene.limitation, /尺寸或挂点待确认/);
    assert(scene.parts.every((part) => scene.extent >= Math.hypot(...part.point) + part.radius));
});

/** 空链、少量珍珠、混排和大规模渲染应由同一中心线处理. */
test('空链与单、双、三颗珍珠不改变珠径，链环不覆盖珠串', () => {
    const empty = previewScene([15, 21], palette);
    assert(empty.parts.length > 2);
    assert.equal(empty.parts.some((part) => part.mesh === 'pearl'), false);
    for (const ids of [[8], [8, 8], [8, 9, 8]]) {
        const model = previewScene([15, 21, ...ids], palette);
        const beads = model.parts.filter((part) => part.mesh === 'pearl');
        assert.equal(beads.length, ids.length);
        assert(Math.abs(beads[0].point[0]) < 13);
        assert.equal(beads[0].radius, 3);
        assert(beads.every((bead) => model.parts.filter((part) => part.mesh === 'chain')
            .every((link) => Math.hypot(link.point[0] - bead.point[0], link.point[1] - bead.point[1]) > bead.radius)));
    }
});

/** 不将旧渲染上限作为业务材料限制, 同时确认间距和偏移几何. */
test('超过旧渲染上限的材料完整保留，支持间隔及非对称', () => {
    const ids = [16, 21, ...Array(110).fill(8)];
    const model = previewScene(ids, palette);
    assert.equal(new Set(model.parts.map((item) => item.index)).size, ids.length);
    assert.equal(model.parts.filter((item) => item.mesh === 'pearl').length, 110);
    const pearls = (placement) => previewScene([15, 8, 8, 8], palette, {}, placement).parts.filter((part) => part.mesh === 'pearl');
    const tight = pearls({});
    const loose = pearls({spacingMm: 4, offsetMm: 12});
    assert(loose[1].point[0] > tight[1].point[0] + 10);
    assert(loose[1].point[0] - loose[0].point[0] > tight[1].point[0] - tight[0].point[0] + 3);
    assert.equal(loose[1].radius, tight[1].radius);
});

/** 加载现有页面方法, 只替换网络及微信事件. */
function pageFixture(overrides = {}) {
    let page;
    const requests = [];
    const urls = {
        CustomizationConfig: '/config',
        CustomizationQuote: '/quote',
        CustomizationBasis: '/basis',
        CustomizationSave: '/save',
        CustomRequests: '/requests',
    };
    const client = {
        request(url, payload) {
            requests.push({url, payload: JSON.parse(JSON.stringify(payload))});
            if (url === '/quote' && overrides.quoteError) {
                return Promise.resolve({code: 1, msg: overrides.quoteError});
            }
            return Promise.resolve({
                code: 0,
                data:
                    url === '/quote'
                        ? (overrides.quote?.(payload) || {totalPrice: 200, checkoutReady: true, sizing: {capacityReady: true}})
                        : url === '/basis'
                          ? (overrides.basis?.(payload) || {ready: payload.targetLengthMm === 450, fixedLengthMm: 450, notice: '请选择原链规格'})
                          : url === '/config'
                            ? overrides.config
                            : url === '/save'
                              ? {snapshotId: 22, version: 3, quote: {checkoutReady: true}}
                              : {id: 35},
            });
        },
    };
    vm.runInNewContext(fs.readFileSync(path.join(mini, 'pages/designer/designer.js'), 'utf8'), {
        require: (name) => {
            if (name.endsWith('/util.js')) {
                return client;
            }
            if (name.endsWith('/api.js')) {
                return urls;
            }
            if (name.endsWith('/photo-kind.js')) {
                return require(path.join(mini, 'components/necklace-3d/photo-kind.js'));
            }
            return arrangement;
        },
        Page: (value) => {
            page = value;
        },
        wx: {
            getStorageSync: () => 'isolated',
            setStorageSync() {},
            showToast() {},
            navigateTo() {},
            showModal: (options) => options.success?.({confirm: Boolean(overrides.confirm)}),
        },
    });
    page.previewPng = async () => 'dGVzdA==';
    page._sessionToken = 'isolated';
    page.setData = (delta) => Object.assign(page.data, delta);
    page.setData({goodsId: 50, primaryProductId: 51, componentGroups: structuredClone(palette)});
    return {page, requests};
}

/** 模板首次打开沿用真实页面入口, 等待自动选材及校验完成. */
async function openInitialTemplate(overrides = {}) {
    const chain = overrides.wire
        ? {id: 15, componentType: 'chain', name: '串珠钢丝', materialParams: '{"carrierKind":"WIRE"}'}
        : {...palette[1].options[0], materialParams: '{"lengthMm":450}'};
    const arrangementOptionIds = [15, 8, 8];
    const fixture = pageFixture({
        ...overrides,
        config: {
            primaryProductId: 51,
            product: {requiredComponentTypes: 'chain,pearl'},
            options: structuredClone([chain, palette[0].options[0]]),
            preset: {arrangementOptionIds, targetLengthMm: 450},
        },
    });
    const {page} = fixture;
    const original = page.startWithDefaults;
    let started;
    page.startWithDefaults = function (preset) {
        started = original.call(this, preset);
        return started;
    };
    await page.loadConfig();
    assert.ok(started, '模板必须进入自动基础条件校验');
    await started;
    return fixture;
}

/** 固定链确认后才提交一次估价, 保留已选的重复珍珠实例. */
test('首次打开固定链模板只为完成校验的排列估价一次', async () => {
    const {page, requests} = await openInitialTemplate();
    assert.deepEqual(requests.map(({url}) => url), ['/config', '/basis', '/basis', '/quote']);
    assert.deepEqual(requests.slice(1).map(({payload}) => payload.targetLengthMm), [null, 450, 450]);
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [15, 8, 8]);
    assert.equal(page.data.flowStage, 'edit');
    assert.equal(page.data.resolvingDefaults, false);
    assert.equal(page.data.quote.totalPrice, 200);
});

/** 钢丝的可裁剪范围和实际用量以前后两次服务端校验为准. */
test('首次打开钢丝模板保留核准长度和实际裁剪用量', async () => {
    const {page, requests} = await openInitialTemplate({
        wire: true,
        basis: ({targetLengthMm}) => ({
            adjustable: true, minLengthMm: 420, maxLengthMm: 500, ready: targetLengthMm === 450,
        }),
        quote: () => ({totalPrice: 230, sizing: {capacityReady: true, wireCutLengthMm: 456}}),
    });
    assert.deepEqual(requests.map(({url}) => url), ['/config', '/basis', '/basis', '/quote']);
    assert.equal(page.data.flowStage, 'edit');
    assert.equal(page.data.targetLengthMm, '450');
    assert.equal(page.data.quote.sizing.wireCutLengthMm, 456);
});

/** 库存变化仍能阻止进入编辑, 待顾客按原流程调整基础材料. */
test('自动设置遇到库存不足时保留基础条件和可读错误', async () => {
    const {page, requests} = await openInitialTemplate({quoteError: '淡水珍珠库存不足'});
    assert.equal(requests.filter(({url}) => url === '/quote').length, 1);
    assert.equal(page.data.flowStage, 'basis');
    assert.equal(page.data.resolvingDefaults, false);
    assert.equal(page.data.basisError, '淡水珍珠库存不足');
    assert.equal(page.data.quote.totalPrice, undefined);
});

/** 同一款式的规则从读取到确认期间变化时, 旧长度不可直接进入编辑. */
test('自动设置时服务端拒绝变更后的工艺组合便不请求估价', async () => {
    const {page, requests} = await openInitialTemplate({
        basis: ({targetLengthMm}) => ({
            adjustable: false, fixedLengthMm: targetLengthMm == null ? 450 : 460,
            ready: targetLengthMm == null, notice: '商家已调整固定链的可用长度',
        }),
    });
    assert.deepEqual(requests.map(({url}) => url), ['/config', '/basis', '/basis']);
    assert.equal(page.data.flowStage, 'basis');
    assert.equal(page.data.resolvingDefaults, false);
    assert.equal(page.data.basisError, '商家已调整固定链的可用长度');
});

/** 从真实页面路径验证 3D 无独立的报价、存储、顺序或结算分支. */
test('连续编辑和撤回后，3D 与列表顺序和定制申请输入一致', async () => {
    const {page, requests} = pageFixture();
    const original = [15, 8, 9, 8, 21];
    await page.updateArrangement(original, false);
    page.pickPreview({detail: {index: 3, optionId: 33}});
    assert.equal(page.data.activeIndex, -1);
    page.pickPreview({detail: {index: 3, optionId: 8}});
    assert.equal(page.data.activeIndex, 3);
    assert.equal(page.data.editMode, 'replace');
    await page.selectOption({currentTarget: {dataset: {id: 9}}});
    assert.equal(page.data.editMode, 'replace');
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [15, 8, 9, 9, 21]);
    page.setEditMode({currentTarget: {dataset: {mode: 'insert'}}});
    await page.selectOption({currentTarget: {dataset: {id: 8}}});
    await page.editInstance({currentTarget: {dataset: {action: 'copy'}}});
    await page.editInstance({currentTarget: {dataset: {action: 'left'}}});
    await page.editInstance({currentTarget: {dataset: {action: 'remove'}}});
    const arranged = Array.from(page.data.arrangementOptionIds);
    assert.equal(arranged.length, 6);
    page.undoArrangement();
    const active = Array.from(page.data.arrangementOptionIds);
    assert.equal(active.length, 7);
    assert.deepEqual(
        Array.from(page.data.arrangementNodes, (item) => item.optionId),
        active
    );
    assert.deepEqual(previewScene(active, page.data.componentGroups).optionIds, active);
    await page.refreshQuote();
    await page.persistDesign(true);
    assert.deepEqual(
        requests.findLast(({url}) => url === '/quote').payload.arrangementOptionIds,
        active
    );
    assert.deepEqual(
        requests.find(({url}) => url === '/save').payload.arrangementOptionIds,
        active
    );
    assert.equal(requests.find(({url}) => url === '/requests').payload.snapshotId, 22);
    assert.equal(requests.find(({url}) => url === '/requests').payload.snapshotVersion, 3);
    assert.equal(requests.find(({url}) => url === '/save').payload.previewPng, 'dGVzdA==');
    await page.persistDesign(true);
    assert.equal(requests.filter(({url}) => url === '/save').length, 1);

});

/** 超限不修改原报价及排列, 接受调长后可一次撤回. */
test('满串换珠超限须确认可裁剪钢丝长度, 取消后保持原设计', async () => {
    const quote = (payload) => {
        const changed = payload.arrangementOptionIds.includes(9);
        const allowed = !changed || payload.targetLengthMm === 453;
        return {totalPrice: changed ? 209 : 200, sizing: {
            capacityReady: allowed, wireCutLengthMm: allowed && changed ? 443 : 440,
            suggestedTargetLengthMm: 453, estimatedFinishedLengthMm: changed ? 453 : 450,
        }};
    };
    for (const confirm of [false, true]) {
        const {page, requests} = pageFixture({quote, confirm});
        page.setData({targetLengthMm: '450', targetCm: '45'});
        await page.updateArrangement([15, 8, 8, 21], false);
        page.pickPreview({detail: {index: 2, optionId: 8}});
        page.setEditMode({currentTarget: {dataset: {mode: 'replace'}}});
        const edit = page.selectOption({currentTarget: {dataset: {id: 9}}});
        await new Promise(setImmediate);
        assert.equal(page.data.editConflict.proposed, 453);
        page.resolveEditConflict({currentTarget: {dataset: {confirm}}});
        await edit;
        assert.deepEqual(Array.from(page.data.arrangementOptionIds), confirm ? [15, 8, 9, 21] : [15, 8, 8, 21]);
        assert.equal(page.data.targetLengthMm, confirm ? '453' : '450');
        assert.equal(page.data.quote.totalPrice, confirm ? 209 : 200);
        assert.equal(page.data.canUndo, confirm);
        assert.equal(requests.length, confirm ? 3 : 2);
        if (confirm) {
            page.undoArrangement();
            assert.equal(page.data.targetLengthMm, '450');
            assert.deepEqual(Array.from(page.data.arrangementOptionIds), [15, 8, 8, 21]);
        }
    }
});

/** 固定链超限与缺货候选都不能提交. */
test('固定链超限不能调长, 工艺失败不改变实例', async () => {
    const {page, requests} = pageFixture({
        confirm: true,
        quote: (payload) => ({
            totalPrice: 200,
            sizing: {capacityReady: !payload.arrangementOptionIds.includes(9), notice: '固定链长度不足'},
        }),
    });
    await page.updateArrangement([15, 8, 8, 21], false);
    page.pickPreview({detail: {index: 2, optionId: 8}});
    await page.selectOption({currentTarget: {dataset: {id: 9}}});
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [15, 8, 8, 21]);
    assert.equal(page.data.canUndo, false);
    assert.deepEqual(requests.map(({url}) => url), ['/quote', '/quote', '/basis']);
});

/** 前置核对未通过时保持原排列, 通过后进入同一个编辑器. */
test('模板继承材料与链长并拒绝无效长度', async () => {
    const {page, requests} = pageFixture();
    await page.updateArrangement([15, 8, 8, 21], false);
    page.openBasis(false);
    page.setData({basisBusy: false, basisTarget: '48'});
    await page.confirmBasis();
    assert.equal(page.data.flowStage, 'basis');
    assert.match(page.data.basisError, /原链规格/);
    assert.deepEqual(Array.from(page.data.arrangementOptionIds), [15, 8, 8, 21]);
    page.setData({basisTarget: '45'});
    await page.confirmBasis();
    assert.equal(page.data.flowStage, 'edit');
    assert.deepEqual(requests.at(-1).payload.arrangementOptionIds, [15, 8, 8, 21]);
    assert.equal(requests.at(-1).payload.targetLengthMm, 450);
});

/** 独立挂件下方显示实际配对珍珠, 各实例仍能被原索引选中. */
test('两个挂件各连接一颗小尺寸珍珠', () => {
    const paired = structuredClone(palette);
    paired[0].options.push({id: 12, componentType: 'pearl', name: '四毫米',
        materialParams: '{"diameterMm":4,"lengthRole":"HANGING","holeDiameterMm":0.8}'});
    paired[3].options[1].materialParams = '{"spanMm":4,"lengthRole":"HANGING","hangerPinDiameterMm":0.7}';
    const result = previewScene([15, 34, 12, 34, 12, 21], paired);
    for (const child of [2, 4]) {
        const pearl = result.parts.find((part) => part.index === child && part.mesh === 'pearl');
        const holder = result.parts.find((part) => part.index === child - 1 && part.mesh === 'decoration');
        assert.equal(pearl.point[0], holder.point[0]);
        assert(pearl.point[1] < holder.point[1]);
        assert.equal(pearl.radius, 2);
    }
});

/** 还原保存排列时, 重复实例及3D 和材料操作列表的顺序保持一致. */
test('已保存的有序 ID 可直接恢复列表与 3D', () => {
    const stored = JSON.parse('{"arrangementOptionIds":[8,15,8,34,9,21,8]}').arrangementOptionIds;
    const nodes = arrangement.describe(
        stored,
        palette.flatMap((group) => group.options)
    );
    assert.deepEqual(
        nodes.map((node) => node.optionId),
        previewScene(stored, palette).optionIds
    );
});

/** 同一链式排列加延长件保留原有内置扣, 无扣线材仍保留真实开口. */
test('延长件不会掩盖自带尾扣，钢丝只在已有扣件时闭合', () => {
    const groups = [{options: [
        {id: 31, componentType: 'chain', name: '肖邦链', materialParams:
            '{"lengthMm":450,"chainStyle":"肖邦链","integratedClaspSpanMm":6,"claspStyle":"龙虾扣"}'},
        {id: 32, componentType: 'clasp', name: '延长链', materialParams: '{"spanMm":10,"claspRole":"EXTENDER"}'},
        {id: 33, componentType: 'chain', name: '线材', materialParams:
            '{"carrierKind":"WIRE","lengthMm":450}'},
        {id: 34, componentType: 'clasp', name: '弹簧扣', materialParams: '{"spanMm":9}'},
        {id: 35, componentType: 'pearl', name: '白珠', materialParams: '{"diameterMm":7,"axialMm":7}'},
    ]}];
    const ids = [31, 35, 35, 32];
    const chain = previewScene(ids, groups);
    assert.deepEqual(chain.optionIds, ids);
    assert.ok(chain.parts.some((item) => item.index === 0 && item.mesh === 'clasp'));
    assert.ok(chain.parts.some((item) => item.index === 3));
    assert.doesNotMatch(chain.limitation, /开口/);
    const open = previewScene([33, 35, 35, 32], groups, {}, {wireLengthMm: 450});
    assert.match(open.limitation, /开口/);
    assert.ok(open.parts.some((item) => item.index === 0 && item.mesh === 'thread'));
    const closed = previewScene([33, 35, 35, 34], groups, {}, {wireLengthMm: 450});
    const spring = closed.parts.find((item) => item.index === 3);
    assert.doesNotMatch(closed.limitation, /开口/);
    assert.equal(spring.mesh, 'chain');
    assert.ok(spring.radius * 0.9 > 4.5, '弹簧扣环的外缘覆盖半个扣位跨度');
});

/** 逐颗累加毫米小数时, 左右露出的链条都应一直延伸至扣头. */
test('45 cm 肖邦链混搭 28 颗珍珠后两侧仍与尾扣相接', () => {
    const {materials} = require('../../backend/platform-biz/src/main/resources/catalog/reference-jewelry-014.json');
    const options = materials.map((item, id) => ({
        id, componentType: item.type, materialParams: JSON.stringify(item.physical),
    }));
    const codes = ['CS', 'P110', 'P95', 'P82', ...Array(22).fill('P110'), 'P82', 'P70', 'P45'];
    const ids = codes.map((code) => materials.findIndex((item) => item.code === code));
    for (const spacingMm of [0, 0.1, 0.2, 0.4, 0.7]) {
        for (const offsetMm of [-15, 0, 15]) {
            const scene = previewScene(ids, [{options}], {spacingMm}, {offsetMm});
            assert.deepEqual(scene.optionIds, ids);
            const clasp = scene.parts.find((part) => part.mesh === 'clasp');
            const links = scene.parts.filter((part) => part.mesh === 'chopin');
            for (const side of [-1, 1]) {
                const half = links.filter((part) => side * part.point[0] > 0);
                assert.ok(half.some((part) => Math.hypot(part.point[0] - clasp.point[0],
                    part.point[1] - clasp.point[1]) <= clasp.radius + part.radius),
                '链节未到达扣头, 间距 ' + spacingMm + ', 偏移 ' + offsetMm + ', 侧 ' + side);
            }
        }
    }
});
