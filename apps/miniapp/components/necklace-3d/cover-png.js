const SIGNATURE = [137, 80, 78, 71, 13, 10, 26, 10];
const WINDOW = 65521;
const BLOCK = 65535;
const CRC = new Uint32Array(256);
for (let byte = 0; byte < CRC.length; byte++) {
    let value = byte;
    for (let bit = 0; bit < 8; bit++) value = (value >>> 1) ^ ((value & 1) ? 0xedb88320 : 0);
    CRC[byte] = value;
}

/** 按 PNG 约定写入长度、类型、数据和 CRC32. */
function chunk(output, offset, type, data) {
    const view = new DataView(output.buffer);
    view.setUint32(offset, data.length);
    for (let i = 0; i < 4; i++) output[offset + 4 + i] = type.charCodeAt(i);
    output.set(data, offset + 8);
    let crc = 0xffffffff;
    for (let i = offset + 4; i < offset + 8 + data.length; i++) {
        crc = (crc >>> 8) ^ CRC[(crc ^ output[i]) & 255];
    }
    view.setUint32(offset + 8 + data.length, (crc ^ 0xffffffff) >>> 0);
    return offset + 12 + data.length;
}

/** 使用 DEFLATE 原始块, 无需微信 2D 画布或第三方压缩依赖. */
function zlib(data) {
    const output = new Uint8Array(6 + Math.ceil(data.length / BLOCK) * 5 + data.length);
    const view = new DataView(output.buffer);
    output.set([0x78, 0x01]);
    let written = 2;
    let a = 1;
    let b = 0;
    for (let start = 0; start < data.length; start += BLOCK) {
        const block = data.subarray(start, start + BLOCK);
        output[written] = start + block.length === data.length ? 1 : 0;
        view.setUint16(written + 1, block.length, true);
        view.setUint16(written + 3, block.length ^ 0xffff, true);
        output.set(block, written + 5);
        written += block.length + 5;
        for (const byte of block) {
            a = (a + byte) % WINDOW;
            b = (b + a) % WINDOW;
        }
    }
    view.setUint32(written, (b << 16) | a);
    return output;
}

/** 将有不透明背景的 WebGL 帧按比例缩小, 并将左下原点翻成 PNG 顶行. */
function coverPng(frame, maxSide) {
    const ratio = Math.min(1, Math.max(1, Math.min(640, maxSide)) / Math.max(frame.width, frame.height));
    const width = Math.max(1, Math.round(frame.width * ratio));
    const height = Math.max(1, Math.round(frame.height * ratio));
    const scan = new Uint8Array(height * (width * 3 + 1));
    for (let y = 0; y < height; y++) {
        const sourceY = frame.height - 1 - Math.floor((y + 0.5) * frame.height / height);
        for (let x = 0; x < width; x++) {
            const sourceX = Math.floor((x + 0.5) * frame.width / width);
            const source = (sourceY * frame.width + sourceX) * 4;
            const target = y * (1 + width * 3) + 1 + 3 * x;
            scan[target] = frame.pixels[source];
            scan[target + 1] = frame.pixels[source + 1];
            scan[target + 2] = frame.pixels[source + 2];
        }
    }
    const header = new Uint8Array(13);
    const dimensions = new DataView(header.buffer);
    dimensions.setUint32(0, width);
    dimensions.setUint32(4, height);
    header.set([8, 2], 8);
    const image = zlib(scan);
    const png = new Uint8Array(57 + image.length);
    png.set(SIGNATURE);
    let offset = chunk(png, 8, 'IHDR', header);
    offset = chunk(png, offset, 'IDAT', image);
    chunk(png, offset, 'IEND', new Uint8Array());
    return png.buffer;
}

module.exports = {coverPng};
