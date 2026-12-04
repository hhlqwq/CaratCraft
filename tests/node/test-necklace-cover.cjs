const assert = require('node:assert/strict');
const {test} = require('node:test');
const {inflateSync} = require('node:zlib');
const {coverPng} = require('../../apps/miniapp/components/necklace-3d/cover-png.js');

/** 读取 PNG 块, 独立解压并核对像素顺序和尺寸. */
function decode(buffer) {
    const png = Buffer.from(buffer);
    assert.equal(png.subarray(0, 8).toString('hex'), '89504e470d0a1a0a');
    const width = png.readUInt32BE(16);
    const height = png.readUInt32BE(20);
    assert.equal(png.subarray(37, 41).toString(), 'IDAT');
    return {png, width, height, scan: inflateSync(png.subarray(41, 41 + png.readUInt32BE(33)))};
}

test('作品 PNG 按底部原点翻转真实帧并去掉透明通道', () => {
    const frame = {width: 1, height: 2, pixels: Uint8Array.of(10, 11, 12, 255, 20, 21, 22, 255)};
    const result = decode(coverPng(frame, 192));
    assert.equal(result.width, 1);
    assert.equal(result.height, 2);
    assert.deepEqual([...result.scan], [0, 20, 21, 22, 0, 10, 11, 12]);
});

test('快照最长边限制内生成独立可解压的 PNG，低于后端 128 KiB 上限', () => {
    const pixels = new Uint8Array(512 * 512 * 4).fill(127);
    const result = decode(coverPng({width: 512, height: 512, pixels}, 192));
    assert.equal(result.width, 192);
    assert.equal(result.height, 192);
    assert.equal(result.scan.length, (192 * 3 + 1) * 192);
    assert.ok(result.png.length < 128 * 1024);
    assert.deepEqual([...result.scan.subarray(-3)], [127, 127, 127]);
});
