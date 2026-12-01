const LIMIT_BYTES = 5 * 1024 * 1024;
const MAX_VERTICES = 12000;
const MAX_INDICES = 72000;
const IDENTITY = [1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1];

/** 我们仅使用内部静态网格和编辑器光照, 拒绝外链、压缩和动画资源. */
function invalid() {
    return new Error('模型需要使用带法线的静态 GLB 2 三角网格');
}

/** 微信基础环境可能没有 TextDecoder, 使用同一份 UTF-8 解码处理名称. */
function jsonText(view) {
    const encoded = Array.from(view, (byte) => '%' + byte.toString(16).padStart(2, '0')).join('');
    return JSON.parse(decodeURIComponent(encoded));
}

/** 验证单个访问器在内部数据区的读写范围和步长. */
function accessor(doc, id, type, allowed, length) {
    const item = doc.accessors?.[id];
    const region = doc.bufferViews?.[item?.bufferView];
    const width = item?.componentType === 5121 ? 1 : item?.componentType === 5123 ? 2 : 4;
    const element = width * (type === 'VEC3' ? 3 : 1);
    const start = (region?.byteOffset || 0) + (item?.byteOffset || 0);
    const stride = region?.byteStride || element;
    const end = start + stride * ((item?.count || 0) - 1) + element;
    if (!item || !region || region.buffer !== 0 || item.type !== type ||
        !allowed.includes(item.componentType) || item.sparse || item.normalized ||
        !Number.isSafeInteger(start) || !Number.isSafeInteger(stride) ||
        !Number.isSafeInteger(item.count) || item.count < 1 || start < 0 ||
        stride < element || end > length || end > (region.byteOffset || 0) + region.byteLength) {
        throw invalid();
    }
    return {start, stride, count: item.count, component: item.componentType};
}

/** 依 glTF 列主序计算节点变换, 保留作者对零件的组合与姿态. */
function matrixOf(node) {
    const [x, y, z, w] = node.rotation || [0, 0, 0, 1];
    const [a, b, c] = node.scale || [1, 1, 1];
    const [tx, ty, tz] = node.translation || [0, 0, 0];
    const matrix = node.matrix || [
        a * (1 - 2*y*y - 2*z*z), a * (2*x*y + 2*z*w), a * (2*x*z - 2*y*w), 0,
        b * (2*x*y - 2*z*w), b * (1 - 2*x*x - 2*z*z), b * (2*y*z + 2*x*w), 0,
        c * (2*x*z + 2*y*w), c * (2*y*z - 2*x*w), c * (1 - 2*x*x - 2*y*y), 0,
        tx, ty, tz, 1,
    ];
    if (!Array.isArray(matrix) || matrix.length !== 16 || !matrix.every(Number.isFinite) ||
        matrix[3] || matrix[7] || matrix[11] || matrix[15] !== 1) {
        throw invalid();
    }
    return matrix;
}

/** 伴随矩阵把法线随非均匀缩放变换到模型场景. */
function normalBasis(m) {
    const a = [m[0], m[1], m[2]], b = [m[4], m[5], m[6]], c = [m[8], m[9], m[10]];
    /** 求变换后平面的法线. */
    const cross = (u, v) => [
        u[1]*v[2] - u[2]*v[1], u[2]*v[0] - u[0]*v[2], u[0]*v[1] - u[1]*v[0],
    ];
    const vectors = [cross(b, c), cross(c, a), cross(a, b)];
    const determinant = vectors[0].reduce((sum, value, index) => sum + value * a[index], 0);
    if (!Number.isFinite(determinant) || Math.abs(determinant) < 1e-20) throw invalid();
    return {vectors, sign: Math.sign(determinant)};
}

/** 展开场景网格并归一到每轴半径, 最终由已登记的毫米尺寸恢复真实比例. */
function parseGlb(buffer) {
    if (!(buffer instanceof ArrayBuffer) || buffer.byteLength < 32 || buffer.byteLength > LIMIT_BYTES) {
        throw invalid();
    }
    const input = new DataView(buffer);
    if (input.getUint32(0, true) !== 0x46546c67 || input.getUint32(4, true) !== 2 ||
        input.getUint32(8, true) !== buffer.byteLength || input.getUint32(16, true) !== 0x4e4f534a) {
        throw invalid();
    }
    const jsonLength = input.getUint32(12, true);
    const next = 20 + jsonLength;
    if (jsonLength % 4 || jsonLength > 512 * 1024 || next + 8 > buffer.byteLength ||
        input.getUint32(next + 4, true) !== 0x004e4942 ||
        input.getUint32(next, true) !== buffer.byteLength - next - 8) {
        throw invalid();
    }
    const doc = jsonText(new Uint8Array(buffer, 20, jsonLength));
    const binary = new DataView(buffer, next + 8);
    if (doc.asset?.version !== '2.0' || doc.buffers?.length !== 1 || doc.buffers[0].uri ||
        doc.extensionsUsed?.length || doc.animations?.length || doc.skins?.length ||
        !doc.nodes?.length || doc.nodes.length > 64) {
        throw invalid();
    }
    const vertices = [];
    const indices = [];
    const visited = new Set();
    const low = [Infinity, Infinity, Infinity];
    const high = [-Infinity, -Infinity, -Infinity];

    /** 按验证过的属性和索引翻译一个节点, 有环或重复挂载直接拒绝. */
    function visit(id, parent) {
        const node = doc.nodes[id];
        if (!node || visited.has(id) || node.skin != null) throw invalid();
        visited.add(id);
        const local = matrixOf(node);
        const m = local.map((_, index) => {
            const row = index % 4, col = index - row;
            return parent[row]*local[col] + parent[4+row]*local[col+1] +
                parent[8+row]*local[col+2] + parent[12+row]*local[col+3];
        });
        const {vectors, sign} = normalBasis(m);
        for (const primitive of doc.meshes?.[node.mesh]?.primitives || []) {
            if ((primitive.mode ?? 4) !== 4 || primitive.targets || primitive.extensions) throw invalid();
            const p = accessor(doc, primitive.attributes?.POSITION, 'VEC3', [5126], binary.byteLength);
            const n = accessor(doc, primitive.attributes?.NORMAL, 'VEC3', [5126], binary.byteLength);
            const ix = primitive.indices == null ? null :
                accessor(doc, primitive.indices, 'SCALAR', [5121, 5123, 5125], binary.byteLength);
            const count = ix?.count || p.count;
            const base = vertices.length / 6;
            if (p.count !== n.count || base + p.count > MAX_VERTICES ||
                indices.length + count > MAX_INDICES || count % 3) throw invalid();
            for (let i = 0; i < p.count; i++) {
                const position = [0, 1, 2].map((axis) => binary.getFloat32(p.start + p.stride*i + axis*4, true));
                const normal = [0, 1, 2].map((axis) => binary.getFloat32(n.start + n.stride*i + axis*4, true));
                const transformed = normal.map((_, axis) =>
                    sign * (normal[0]*vectors[0][axis] + normal[1]*vectors[1][axis] + normal[2]*vectors[2][axis]));
                const length = Math.hypot(...transformed);
                if (!Number.isFinite(length) || !length) throw invalid();
                for (let axis = 0; axis < 3; axis++) {
                    const value = m[axis]*position[0] + m[4+axis]*position[1] + m[8+axis]*position[2] + m[12+axis];
                    if (!Number.isFinite(value)) throw invalid();
                    low[axis] = Math.min(low[axis], value);
                    high[axis] = Math.max(high[axis], value);
                    vertices.push(value);
                }
                vertices.push(...transformed.map((value) => value / length));
            }
            for (let i = 0; i < count; i++) {
                const j = sign > 0 || i % 3 === 0 ? i : i + (i % 3 === 1 ? 1 : -1);
                const offset = ix && ix.start + j*ix.stride;
                const index = !ix ? j : ix.component === 5121 ? binary.getUint8(offset) :
                    ix.component === 5123 ? binary.getUint16(offset, true) : binary.getUint32(offset, true);
                if (index >= p.count) throw invalid();
                indices.push(base + index);
            }
        }
        for (const child of node.children || []) visit(child, m);
    }
    for (const root of doc.scenes?.[doc.scene ?? 0]?.nodes || []) visit(root, IDENTITY);
    if (!indices.length) throw invalid();
    const halves = high.map((value, axis) => (value - low[axis]) / 2);
    for (let i = 0; i < vertices.length; i += 6) {
        for (let axis = 0; axis < 3; axis++) {
            vertices[i + axis] = halves[axis] ? (vertices[i + axis] - low[axis]) / halves[axis] - 1 : 0;
        }
        const normal = vertices.slice(i + 3, i + 6).map((value, axis) => value * (halves[axis] || 1));
        const length = Math.hypot(...normal);
        for (let axis = 0; axis < 3; axis++) vertices[i + 3 + axis] = normal[axis] / length;
    }
    return {vertices, indices};
}

module.exports = {parseGlb, LIMIT_BYTES};
