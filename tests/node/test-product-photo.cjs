const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {createHash} = require('node:crypto');

const root = path.join(__dirname, '../..');
const miniapp = path.join(root, 'apps/miniapp');
const base = path.join(miniapp, 'components/product-photo');
const bundled = require(path.join(base, 'bundled.js'));
const {homePhoto, inspirationPhoto, presentTemplate} = require(path.join(miniapp, 'services/home-photo.js'));

/** 捕获组件状态与微信文件回调, 无登录和网络. */
function loadComponent() {
    let definition;
    const calls = [];
    const removed = [];
    vm.runInNewContext(fs.readFileSync(path.join(base, 'index.js'), 'utf8'), {
        Component(value) { definition = value; },
        require(name) { if (name.endsWith("/home-photo.js")) return {homePhoto}; return name.endsWith('/asset-address.js') ? require(path.join(miniapp, 'utils/asset-address.js')) : name === './bundled.js' ? bundled : {ApiOrigin: 'https://example.test'}; },
        wx: {
            env: {USER_DATA_PATH: 'wxfile://usr'},
            getFileSystemManager() {
                return {writeFile(value) { calls.push(value); }, unlink(value) { removed.push(value.filePath); }};
            },
        },
        console: {warn() {}},
    });
    const component = {
        data: {...definition.data}, ...definition.methods,
        setData(value) { Object.assign(this.data, value); },
    };
    return {component, calls, removed};
}

test('登记的每张兼容 JPEG 都有原始 WebP 和匹配的素材摘要', () => {
    const ledger = new Map(require(path.join(root, 'legal/project-assets.json')).map((asset) => [asset.file, asset.sha256]));
    const included = require(path.join(miniapp, 'project.config.example.json')).packOptions.include;
    for (const source of bundled.paths) {
        const relative = source.slice(1);
        const bytes = fs.readFileSync(path.join(miniapp, relative));
        const original = fs.readFileSync(path.join(miniapp, relative.replace(/\.jpg$/, '.webp')));
        assert.equal(bytes.subarray(0, 3).toString('hex'), 'ffd8ff');
        assert.equal(original.subarray(8, 12).toString(), 'WEBP');
        assert.equal(ledger.get('apps/miniapp/' + relative), createHash('sha256').update(bytes).digest('hex'));
        assert.ok(included.some((entry) => entry.type === 'folder' && entry.value === path.dirname(relative)));
    }
});

test('同源参考图回退，上传照片仍使用原地址，且旧图的错误不覆盖新图', () => {
    const {component} = loadComponent();
    const reference = '/static/images/reference-jewelry/center-pearl';
    component.data.src = reference + '.webp';
    component.retry();
    assert.equal(component.data.current, reference + '.jpg');
    const onError = (source) => component.onError({currentTarget: {dataset: {source}}});
    onError(component.data.current);
    assert.equal(component.data.current, 'https://example.test' + reference + '.jpg');
    onError(component.data.current);
    assert.equal(component.data.current, reference + '.webp');
    onError(component.data.current);
    assert.equal(component.data.failed, true);
    component.data.src = '/upload/merchant-photo.webp';
    component.retry();
    onError(reference + '.webp');
    assert.equal(component.data.current, 'https://example.test/upload/merchant-photo.webp');
});

test('首页裁片只用于准确对应的参考照片', () => {
    const origin = 'https://example.test';
    const original = '/static/images/reference-jewelry/full-strand.webp';
    const {component} = loadComponent();
    component.data.thumbnail = true;
    component.data.src = original;
    component.retry();
    assert.equal(component.data.current, '/static/images/brand/editorial-full-strand.jpg');
    component.onError({currentTarget: {dataset: {source: component.data.current}}});
    assert.equal(component.data.current, original.replace('.webp', '.jpg'));
    const editorial = homePhoto(origin + original, origin);
    assert.equal(editorial, '/static/images/brand/editorial-full-strand.jpg');
    assert.ok(fs.existsSync(path.join(miniapp, editorial.slice(1))));
    assert.equal(homePhoto('/upload/full-strand.webp', origin), '/upload/full-strand.webp');
    assert.equal(homePhoto('https://other.test' + original, origin), 'https://other.test' + original);
});

test('七套样例模板的示意图只出现在原封面和名称匹配的选款入口', () => {
    const preset = require('../../backend/platform-biz/src/main/resources/catalog/reference-jewelry-014.json');
    const ledger = require('../../legal/project-assets.json');
    const seen = new Set();
    for (const row of preset.templates) {
        const origin = 'https://example.test';
        const cover = origin + '/static/images/reference-jewelry/' + row.photo + '.webp';
        const sample = {name: row.name, referenceSample: true, cover};
        const item = presentTemplate(sample, origin);
        assert.equal(item.photoNote, '款式示意');
        assert.equal(item.cover, cover);
        assert.equal(presentTemplate({...sample, name: row.legacyName}, origin).cardPhoto, item.cardPhoto);
        assert.notEqual(homePhoto(cover, origin), item.cardPhoto);
        for (const variant of [{name: '店主改款'}, {referenceSample: false}, {cover: '/upload/custom.jpg'}]) {
            const custom = presentTemplate({...sample, ...variant}, origin);
            assert.equal(custom.cardPhoto, homePhoto(variant.cover || cover, origin));
            assert.equal(custom.photoNote, '');
        }
        const record = ledger.find((entry) => entry.file === 'apps/miniapp' + item.cardPhoto);
        assert.ok(record.purpose.includes(row.code));
        assert.equal(record.sha256, createHash('sha256').update(fs.readFileSync(path.join(root, record.file))).digest('hex'));
        seen.add(item.cardPhoto);
    }
    assert.equal(seen.size, 7);
});

test('私有预览写入失败后可重试，更换照片会移除本地预览', () => {
    const {component, calls, removed} = loadComponent();
    component.data.snapshot = 'AAAA';
    component.retry();
    calls[0].fail();
    assert.equal(component.data.failed, true);
    component.retry();
    calls[1].success();
    assert.equal(component.data.current, calls[1].filePath);
    component.loadImage('/upload/photo.jpg', '');
    assert.deepEqual(removed, [calls[1].filePath]);
});

/** 预置近景和原图一一对应, 不按文件名覆盖顾客或商家上传的照片. */
test('灵感缩略图仅使用同源同款近景', () => {
    for (const name of ['positioning-beads', 'silver-pendant']) {
        const result = inspirationPhoto('/static/images/reference-jewelry/' + name + '.jpg');
        assert.equal(result.closeup, true);
        assert.ok(fs.existsSync(path.join(miniapp, result.cover)));
        const cover = '/upload/' + name + '.jpg';
        assert.deepEqual(inspirationPhoto(cover), {cover, closeup: false});
    }
});
