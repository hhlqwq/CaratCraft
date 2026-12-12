const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {test} = require('node:test');
const directory = path.resolve(__dirname, '../../apps/miniapp/components/necklace-3d');
const {previewScene} = require(path.join(directory, 'scene.js'));
const {coverPng} = require(path.join(directory, 'cover-png.js'));

/** 仅模拟微信节点查询、页面生命周期及绘制提交. */
function fixture() {
    let definition;
    let draws = 0;
    let releases = 0;
    let scene;
    let pick = 1;
    const queries = [];
    const timers = new Map();
    const events = [];
    const writes = [];
    const removed = [];
    const renderer = {
        fit() {},
        draw: () => draws++,
        dispose: () => releases++,
        setScene: (value) => {
            scene = value;
        },
        setSelection() {},
        select: () => pick,
        coverFrame: () => ({width: 1, height: 1, pixels: Uint8Array.of(10, 11, 12, 255)}),
    };
    const canvas = {getContext() {}, requestAnimationFrame: () => 0, cancelAnimationFrame() {}};
    let token = 0;
    vm.runInNewContext(fs.readFileSync(path.join(directory, 'index.js'), 'utf8'), {
        require: (name) =>
            name === './renderer.js' ? {createRenderer: () => renderer} : {previewScene, coverPng},
        Component: (value) => {
            definition = value;
        },
        wx: {
            nextTick: (callback) => callback(),
            getWindowInfo: () => ({pixelRatio: 2}),
            env: {USER_DATA_PATH: '/wx'},
            getFileSystemManager() {
                return {writeFile(value) { writes.push(value); }, unlink(value) { removed.push(value.filePath); }};
            },
        },
        setTimeout: (callback, delay) => {
            timers.set(++token, {callback, delay});
            return token;
        },
        clearTimeout: (id) => timers.delete(id),
        console: {warn() {}},
    });
    const instance = {
        ...definition.methods,
        data: {...definition.data},
        properties: {
            captureEnabled: true,
            optionIds: [8, 8],
            groups: [
                {options: [{id: 8, componentType: 'pearl', materialParams: '{"diameterMm":8}'}]},
            ],
            selected: -1,
        },
        setData(delta, callback) {
            Object.assign(this.data, delta);
            callback?.();
        },
        triggerEvent: (name, detail) => events.push({name, detail}),
        createSelectorQuery: () => ({
            select: () => ({node() {}, boundingClientRect() {}}),
            exec: (callback) => queries.push(callback),
        }),
    };
    Object.defineProperty(instance, 'renderer', {value: 'webview', writable: false});
    definition.lifetimes.ready.call(instance);

    /** 模拟原生画布及其真实显示矩形. */
    function accept(at) {
        assert.ok(queries[at], '组件应在视图更新后查询画布节点');
        queries[at]([{node: canvas}, {left: 20, top: 20, width: 320, height: 300}]);
    }

    /** 触发一个没有自然返回的原生异步步骤. */
    function expire(delay) {
        const match = [...timers].find(([, timer]) => timer.delay === delay);
        assert.ok(match);
        timers.delete(match[0]);
        match[1].callback();
    }

    return {
        instance,
        definition,
        accept,
        expire,
        events,
        writes,
        removed,
        draws: () => draws,
        releases: () => releases,
        scene: () => scene,
        setPick: (value) => {
            pick = value;
        },
    };
}

/** 验证点击同料的第二个实例, 不按材料 ID 把它映射回第一个. */
test('3D 首帧不等动画回调且保留重复材料的原始位置', () => {
    const t = fixture();
    t.accept(0);
    assert.equal(t.instance.renderer, 'webview');
    assert.equal(t.draws(), 1);
    const touch = {clientX: 180, clientY: 160};
    t.instance.begin({touches: [touch]});
    t.instance.end({touches: [], changedTouches: [touch]});
    assert.equal(t.events[0].name, 'pick');
    assert.equal(t.events[0].detail.index, 1);
    assert.equal(t.events[0].detail.optionId, 8);
    t.definition.observers.selected.call(t.instance, 1);
    t.expire(80);
    assert.equal(t.draws(), 2);
});

/** WebGL 帧提交为独立 PNG, 离页后的迟到文件不能交给申请流程. */
test('导出使用 PNG 文件，离页会释放尚未交付的快照', async () => {
    const t = fixture();
    t.accept(0);
    const exportCover = t.instance.captureCover(192);
    expectPng(t.writes[0]);
    t.writes[0].success();
    assert.equal(await exportCover, t.writes[0].filePath);
    const abandoned = t.instance.captureCover(192);
    t.definition.pageLifetimes.hide.call(t.instance);
    t.writes[1].success();
    await assert.rejects(abandoned, /已退出/);
    assert.deepEqual(t.removed, [t.writes[1].filePath]);
});

/** 核对二进制头, 文件并非画布 ID 或假图片路径. */
function expectPng(write) {
    assert.equal(Buffer.from(write.data).subarray(0, 8).toString('hex'), '89504e470d0a1a0a');
}

/** 超时后仅通知回退一次, 旧画布结果失去有效性. */
test('3D 查询超时或离开后忽略迟到回调', () => {
    const t = fixture();
    t.expire(5000);
    t.accept(0);
    assert.equal(t.events[0].name, 'unavailable');
    assert.equal(t.draws(), 0);
    t.definition.pageLifetimes.show.call(t.instance);
    t.accept(1);
    t.definition.pageLifetimes.hide.call(t.instance);
    assert.equal(t.draws(), 1);
    assert.equal(t.releases(), 1);
    t.definition.pageLifetimes.show.call(t.instance);
    t.definition.lifetimes.detached.call(t.instance);
    t.accept(2);
    assert.equal(t.draws(), 1);
});
