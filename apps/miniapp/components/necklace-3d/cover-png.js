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
    const indexed = height * (width * 3 + 1) > 126000;
    const stride = width * (indexed ? 1 : 3) + 1;
    const scan = new Uint8Array(height * stride);
    const levels = new Map();
    const colors = indexed ? new Uint16Array(width * height) : null;
    for (let y = 0; y < height; y++) {
        const sourceY = frame.height - 1 - Math.floor((y + 0.5) * frame.height / height);
        for (let x = 0; x < width; x++) {
            const sourceX = Math.floor((x + 0.5) * frame.width / width);
            const source = (sourceY * frame.width + sourceX) * 4;
            const r = frame.pixels[source], g = frame.pixels[source + 1], b = frame.pixels[source + 2];
            if (indexed) {
                const key = ((r >> 3) << 10) | ((g >> 3) << 5) | (b >> 3);
                colors[y * width + x] = key;
                const level = levels.get(key) || [0, 0, 0, 0];
                level[0]++; level[1] += r; level[2] += g; level[3] += b;
                levels.set(key, level);
            } else {
                const target = y * stride + 1 + 3 * x;
                scan.set([r, g, b], target);
            }
        }
    }
    const palette = indexed ? assignPalette(levels, colors, scan, width, height, stride) : null;
    const header = new Uint8Array(13);
    const dimensions = new DataView(header.buffer);
    dimensions.setUint32(0, width);
    dimensions.setUint32(4, height);
    header.set([8, indexed ? 3 : 2], 8);
    const image = zlib(scan);
    const png = new Uint8Array(57 + image.length + (palette ? palette.length + 12 : 0));
    png.set(SIGNATURE);
    let offset = chunk(png, 8, 'IHDR', header);
    if (palette) offset = chunk(png, offset, 'PLTE', palette);
    offset = chunk(png, offset, 'IDAT', image);
    chunk(png, offset, 'IEND', new Uint8Array());
    return png.buffer;
}

/** 为大预览保留场景实际常见颜色, 使 352 像素仍适合现有 PNG 体积上限. */
function assignPalette(levels, pixels, scan, width, height, stride) {
    const entries = Array.from(levels.entries()).sort((a, b) => b[1][0] - a[1][0]);
    const colors = entries.slice(0, 256).map(([key, [count, r, g, b]], index) => {
        levels.set(key, index);
        return [Math.round(r / count), Math.round(g / count), Math.round(b / count)];
    });
    for (const [key, [count, r, g, b]] of entries.slice(256)) {
        let best = Infinity;
        let matched = 0;
        for (let i = 0; i < colors.length; i++) {
            const [red, green, blue] = colors[i];
            const delta = (red - r / count) ** 2 + 2 * (green - g / count) ** 2 + (blue - b / count) ** 2;
            if (delta < best) {
                best = delta;
                matched = i;
            }
        }
        levels.set(key, matched);
    }
    for (let y = 0; y < height; y++) {
        for (let x = 0; x < width; x++) scan[y * stride + 1 + x] = levels.get(pixels[y * width + x]);
    }
    return Uint8Array.from(colors.flat());
}

module.exports = {coverPng};
