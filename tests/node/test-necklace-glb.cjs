const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {test} = require('node:test');
const {parseGlb} = require('../../apps/miniapp/components/necklace-3d/glb.js');
const {previewScene} = require('../../apps/miniapp/components/necklace-3d/scene.js');

const directory = path.resolve(__dirname, '../../apps/miniapp/static/images/reference-jewelry/models');

/** 按小程序下载契约返回真实二进制资源, 不以替身模型代替文件. */
function model(name) {
    const file = fs.readFileSync(path.join(directory, name + '-r1.glb'));
    return file.buffer.slice(file.byteOffset, file.byteOffset + file.byteLength);
}

/** 项目发布的每款模型都可直接解包为原生渲染器的顶点与法线. */
test('样例实际 GLB 可解包且具有独立有效几何', () => {
    const counts = new Set();
    for (const name of ['drop-pearl', 'pendant-bail', 'lobster-clasp', 'chopin-link']) {
        const {vertices, indices} = parseGlb(model(name));
        assert.ok(vertices.length > 100 && indices.length % 3 === 0);
        assert.ok(indices.every((i) => i < vertices.length / 6));
        assert.ok(vertices.every(Number.isFinite));
        counts.add(vertices.length);
    }
    assert.equal(counts.size, 4);
});

/** 非法尺寸、截断和伪装模型被拒绝, 不进入 GPU 上传. */
test('拒绝损坏容器和不完整的二进制内容', () => {
    const contents = model('drop-pearl');
    assert.throws(() => parseGlb(contents.slice(0, contents.byteLength - 4)));
    new Uint32Array(contents)[4] = 0x01020304;
    assert.throws(() => parseGlb(contents));
});

/** 共享排列索引和毫米计算, 独立模型只替换渲染层网格. */
test('版本资源使用登记挂点和轴长且保留点选索引', () => {
    const accessory = {
        id: 1,
        componentType: 'accessory',
        name: '吊挂扣',
        materialParams: '{"lengthRole":"HANGING","mountSpanMm":5,"hangerPinDiameterMm":0.55}',
        visual: {
            revision: 1,
            modelUrl: '/static/images/reference-jewelry/models/pendant-bail-r1.glb',
            form: {
                template: 'GLB',
                tint: '#F0ECE8',
                widthMm: 5,
                heightMm: 8,
                depthMm: 2,
                connections: [{name: '上端', x: 1, y: 4, z: 0}, {name: '下端', x: 0, y: -4, z: 0}],
            },
        },
    };
    const pearl = {
        id: 2, componentType: 'pearl', name: '水滴珍珠',
        materialParams: '{"diameterMm":9.5,"holeDiameterMm":0.8,"lengthRole":"HANGING","shape":"水滴"}',
    };
    const options = [{options: [accessory, pearl]}];
    const scene = previewScene([1, 2], options);
    const bail = scene.parts.find((part) => part.model);
    const bead = scene.parts.find((part) => part.mesh === 'drop');
    assert.equal(bail.index, 0);
    assert.equal(bead.index, 1);
    assert.deepEqual(bail.modelStretch.map((value) => value * 2 * bail.radius), [5, 8, 2]);
    assert.ok(bead.point[1] + bead.radius < bail.point[1] - 4);
    assert.deepEqual(scene.optionIds, [1, 2]);
});
