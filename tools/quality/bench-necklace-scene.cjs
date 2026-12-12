// 使用固定的非空作品比较场景计算, 不测 GPU、网络或整页帧率.
const crypto = require('node:crypto');
const path = require('node:path');
const {performance} = require('node:perf_hooks');

const source = process.argv[2] || path.join(__dirname, '../../apps/miniapp/components/necklace-3d/scene.js');
const {previewScene, previewMaterial, readMaterials} = require(path.resolve(source));
const form = {template: 'ELLIPSOID', widthMm: 7, heightMm: 7.4, depthMm: 6, tint: '#fcf6ec', roughness: 0.25};
const options = [
    {id: 1, componentType: 'chain', name: '串珠钢丝', materialParams: '{"carrierKind":"WIRE","wireDiameterMm":0.6}'},
    {id: 2, componentType: 'chain', name: '金色肖邦链', materialParams: '{"lengthMm":450,"chainStyle":"肖邦链","metal":"黄金"}'},
    {id: 3, componentType: 'clasp', name: '弹簧扣', materialParams: '{"spanMm":7}', visual: {
        form: {...form, template: 'GLB'},
        modelUrl: 'static/images/reference-jewelry/models/lobster-clasp-r1.glb',
    }},
    {id: 4, componentType: 'pearl', name: '淡水珍珠', materialParams: '{"diameterMm":7,"holeDiameterMm":0.8,"luster":"强光"}', visual: {form}},
    {id: 5, componentType: 'pearl', name: '海水金珠', materialParams: '{"diameterMm":10,"holeDiameterMm":0.9,"axialMm":10}', visual: {
        form: {...form, widthMm: 10, heightMm: 9.8, depthMm: 9.7, tint: '#e8bc6d'},
    }},
    {id: 6, componentType: 'pearl', name: '巴洛克珍珠', materialParams: '{"diameterMm":12,"holeDiameterMm":0.8,"shape":"巴洛克"}'},
    {id: 7, componentType: 'accessory', name: '吊坠扣', materialParams: '{"spanMm":4,"mountSpanMm":4,"lengthRole":"HANGING","hangerPinDiameterMm":0.6}', visual: {
        form: {...form, connections: [{name: '下端', x: 0, y: -3, z: 0}]},
    }},
    {id: 8, componentType: 'clasp', name: '延长链', materialParams: '{"spanMm":35,"claspRole":"EXTENDER","chainStyle":"卡地亚"}'},
];
const groups = [{options}];
const cases = [
    ['满串', [1, 3, ...Array(56).fill(4)], {}, {wireLengthMm: 440, spacingMm: 0.28}],
    ['吊坠', [2, 3, 8, 7, 6], {}, {offsetMm: 5}],
    ['混搭', [2, 3, 4, 5, 4, 6, 7, 5, 6, 4, 5, 4], {mode: 'SUM', spacingMm: 1.5}, {spacingMm: 2, offsetMm: 11}],
];

/** 同时校验场景、材料读取和单件预览的输出内容. */
function digest(ids, rules, placement) {
    const scene = previewScene(ids, groups, rules, placement);
    const outputs = [scene, readMaterials(ids, groups),
        ...options.map((option) => previewMaterial(option, placement.wireLengthMm))];
    return {parts: scene.parts.length, sha256: crypto.createHash('sha256').update(JSON.stringify(outputs)).digest('hex')};
}

/** 先热身, 再报告每次场景计算的样本中位数及范围, 单位为微秒. */
function measureScenes() {
    let parts = 0;
    const hashes = {};
    const samples = {};
    for (const [name, ids, rules, placement] of cases) {
        hashes[name] = digest(ids, rules, placement);
    }
    for (const [, ids, rules, placement] of cases) {
        for (let i = 0; i < 650; i++) parts += previewScene(ids, groups, rules, placement).parts.length;
    }
    for (const [name, ids, rules, placement] of cases) {
        const results = [];
        for (let sample = 0; sample < 9; sample++) {
            global.gc?.();
            const start = performance.now();
            for (let i = 0; i < 1600; i++) parts += previewScene(ids, groups, rules, placement).parts.length;
            results.push((performance.now() - start) * 1000 / 1600);
        }
        results.sort((left, right) => left - right);
        samples[name] = {
            medianUs: Number(results[4].toFixed(2)),
            minUs: Number(results[0].toFixed(2)),
            maxUs: Number(results[8].toFixed(2)),
        };
    }
    return {node: process.version, arch: process.arch, hashes, samples, parts};
}

console.log(JSON.stringify(measureScenes()));
