const SIDES = 26;
const RINGS = 18;
const TAU = Math.PI * 2;

/** 求三维向量长度. */
function length(x, y, z) {
    return Math.sqrt(x * x + y * y + z * z);
}

/** 求两点间直线距离. */
function distance(a, b) {
    return length(b[0] - a[0], b[1] - a[1], b[2] - a[2]);
}

/** 向量长度归一化, 保护软管局部退化处. */
function unit(x, y, z) {
    const scale = 1 / (length(x, y, z) || 1);
    return [x * scale, y * scale, z * scale];
}

/** 创建分段网格容器. */
function meshData() {
    return {vertices: [], indices: []};
}

/** 添加入射方向平滑的球体, 可缩放为金属铆钉. */
function appendSphere(mesh, center, scale, rings, sides) {
    const start = mesh.vertices.length / 6;
    for (let row = 0; row <= rings; row++) {
        const phi = (Math.PI * row) / rings;
        for (let column = 0; column <= sides; column++) {
            const theta = (TAU * column) / sides;
            const x = Math.sin(phi) * Math.cos(theta);
            const y = Math.cos(phi);
            const z = Math.sin(phi) * Math.sin(theta);
            const normal = unit(x / scale[0], y / scale[1], z / scale[2]);
            mesh.vertices.push(
                center[0] + x * scale[0],
                center[1] + y * scale[1],
                center[2] + z * scale[2],
                ...normal
            );
        }
    }
    appendFaces(mesh, start, rings, sides);
}

/** 追加两三角形构成的网格面. */
function appendFaces(mesh, base, rows, sides) {
    const stride = sides + 1;
    for (let row = 0; row < rows; row++) {
        for (let column = 0; column < sides; column++) {
            const index = base + row * stride + column;
            mesh.indices.push(
                index,
                index + stride,
                index + 1,
                index + 1,
                index + stride,
                index + stride + 1
            );
        }
    }
}

/** 生成共享珠体网格. */
function pearlMesh() {
    const mesh = meshData();
    appendSphere(mesh, [0, 0, 0], [1, 1, 1], RINGS, SIDES);
    return mesh;
}

/** 将有厚度的线材沿连续曲线扫掠成椭圆截面软管. */
function appendTube(mesh, points, widths, heights, sides, closed = false) {
    const first = mesh.vertices.length / 6;
    const last = points.length - 1;
    points.forEach((point, row) => {
        const a = points[row > 0 ? row - 1 : closed ? last - 1 : 0];
        const b = points[row < last ? row + 1 : closed ? 1 : last];
        const tx = b[0] - a[0];
        const ty = b[1] - a[1];
        const tz = b[2] - a[2];
        const side = unit(ty, -tx, 0);
        const up = unit(side[1] * tz, -side[0] * tz, side[0] * ty - side[1] * tx);
        const w = typeof widths === 'number' ? widths : widths[row];
        const h = typeof heights === 'number' ? heights : heights[row];
        for (let column = 0; column <= sides; column++) {
            const angle = (TAU * column) / sides;
            const j = Math.cos(angle);
            const k = Math.sin(angle);
            const normal = unit(
                (side[0] * j) / w + (up[0] * k) / h,
                (side[1] * j) / w + (up[1] * k) / h,
                (up[2] * k) / h
            );
            mesh.vertices.push(
                point[0] + side[0] * j * w + up[0] * k * h,
                point[1] + side[1] * j * w + up[1] * k * h,
                point[2] + up[2] * k * h,
                ...normal
            );
        }
    });
    appendFaces(mesh, first, last, sides);
}

/** 用夹扣局部坐标绘制金属连接件. */
function claspMesh(a, b) {
    const mesh = meshData();
    const tangent = unit(b[0] - a[0], b[1] - a[1], 0);
    const gap = distance(a, b);
    const center = a.map((value, axis) => (value + b[axis]) * 0.5);
    /** 从扣件局部坐标映射回项链平面. */
    function local(x, y, z) {
        return [
            center[0] + x * tangent[0] - y * tangent[1],
            center[1] + x * tangent[1] + y * tangent[0],
            center[2] + z,
        ];
    }
    /** 生成连接环, 两端环略微斜转以提供深度反差. */
    function ring(x, y, rad, lean, wire) {
        const points = Array.from({length: 33}, (_, index) => {
            const theta = (index * TAU) / 32;
            return local(
                x + rad * Math.cos(theta),
                y + rad * Math.sin(theta),
                lean * Math.sin(theta)
            );
        });
        appendTube(mesh, points, wire, wire, 9, true);
    }

    const left = -gap / 2;
    const right = gap / 2;
    ring(left + 1.05, 0, 1.37, 0.43, 0.38);
    ring(right - 1.05, 0, 1.37, -0.53, 0.38);
    ring(left + 2.96, 0.24, 1.15, -0.43, 0.3);
    ring(right - 2.96, -0.06, 1.17, 0.41, 0.32);

    const half = gap / 2 - 3.3;
    const body = [];
    const width = [];
    const height = [];
    for (let index = 0; index <= 55; index++) {
        const angle = 0.29 + (index * 5.52) / 55;
        const c = Math.cos(angle);
        const s = Math.sin(angle);
        body.push(local(half * c, (1.65 + 0.4 * c) * s + 0.3, 0.26 * c));
        width.push(0.55 + 0.26 * (1 - c) + 0.1 * Math.abs(s));
        height.push(0.48 + 0.18 * (1 - c));
    }
    appendTube(mesh, body, width, height, 12);
    appendSphere(mesh, body[0], [0.62, 0.62, 0.58], 10, 14);
    appendSphere(mesh, body[body.length - 1], [0.58, 0.61, 0.55], 10, 14);

    const gate = Array.from({length: 18}, (_, index) => {
        const t = index / 17;
        return local(half * (0.19 + 0.8 * t), -1.08 + 1.58 * t * t, 0.42);
    });
    appendTube(mesh, gate, 0.42, 0.46, 10);
    const lever = [
        local(-half * 0.55, 1.5, 0.0),
        local(-half * 0.37, 2.55, 0.02),
        local(-half * 0.09, 2.9, 0.02),
        local(half * 0.12, 2.64, 0.05),
    ];
    appendTube(mesh, lever, 0.42, 0.5, 10);
    appendSphere(mesh, lever[3], [0.62, 0.57, 0.61], 10, 14);
    appendSphere(mesh, local(-half * 0.5, 0.95, 0.62), [0.83, 0.82, 0.26], 12, 18);
    appendSphere(mesh, a, [0.92, 0.97, 0.91], 10, 14);
    appendSphere(mesh, b, [0.92, 0.97, 0.91], 10, 14);
    return mesh;
}

/** 密集排列使用共享的低成本网格. */
function smallPearlMesh() {
    const mesh = meshData();
    appendSphere(mesh, [0, 0, 0], [1, 1, 1], 12, 18);
    return mesh;
}

/** 通用配饰使用扁平轮廓而非球体. */
function charmMesh() {
    const mesh = meshData();
    appendSphere(mesh, [0, 0, 0], [0.64, 1, 0.26], 10, 16);
    return mesh;
}

/** 生成椭圆金属链环的共享网格. */
function linkMesh() {
    const mesh = meshData();
    const points = Array.from({length: 21}, (_, index) => {
        const angle = (index * TAU) / 20;
        return [0.75 * Math.cos(angle), 0.46 * Math.sin(angle), 0.2 * Math.sin(angle)];
    });
    appendTube(mesh, points, 0.16, 0.15, 6, true);
    return mesh;
}

/** 以独立链节截面展示实际款式, 共用链身路径和拾取. */
function styledLinkMesh(style) {
    const mesh = meshData();
    const square = style === 'box';
    const woven = style === 'chopin';
    const width = style === 'cartier' ? 0.36 : 0.48;
    for (let strand = 0; strand < (woven ? 2 : 1); strand++) {
        const points = Array.from({length: 25}, (_, index) => {
            const angle = (index * TAU) / 24;
            const x = Math.cos(angle);
            const y = Math.sin(angle);
            if (square) {
                return [0.77 * Math.sign(x) * Math.sqrt(Math.abs(x)), width * Math.sign(y) * Math.sqrt(Math.abs(y)), 0.1 * y];
            }
            return [0.77 * x, width * y, woven ? (strand === 0 ? 0.25 : -0.25) * Math.sin(angle * 2) : 0.12 * y];
        });
        appendTube(mesh, points, woven ? 0.12 : 0.14, 0.14, 6, true);
    }
    return mesh;
}


/** 归一化通用扣件几何, 由场景确定实际显示尺度. */
function genericClaspMesh() {
    const mesh = claspMesh([-7, 0, 0], [7, 0, 0]);
    mesh.vertices = mesh.vertices.map((value, index) => (index % 6 < 3 ? value / 7 : value));
    return mesh;
}

/** 构造供 GPU 及射线命中共同使用的列主序旋转. */
function rotation(yaw, pitch) {
    const cy = Math.cos(yaw);
    const sy = Math.sin(yaw);
    const cx = Math.cos(pitch);
    const sx = Math.sin(pitch);
    return new Float32Array([cy, 0, -sy, sy * sx, cx, cy * sx, sy * cx, -sx, cy * cx]);
}

/** 将局部珠心变换到观察空间. */
function viewPoint(point, matrix, depth) {
    const [x, y, z] = point;
    return [
        matrix[0] * x + matrix[3] * y + matrix[6] * z,
        matrix[1] * x + matrix[4] * y + matrix[7] * z,
        matrix[2] * x + matrix[5] * y + matrix[8] * z - depth,
    ];
}

/** 求与屏幕发出的射线最接近的可见珠体, 按交点深度处理前后重叠. */
function pick(pearls, matrix, depth, x, y, spread, aspect) {
    const ray = unit(x * spread * aspect, y * spread, -1);
    let nearest = Infinity;
    let selected = null;
    pearls.forEach((pearl) => {
        if (pearl.hiddenFromPick) return;
        const point = viewPoint(pearl.point, matrix, depth);
        const projection = point[0] * ray[0] + point[1] * ray[1] + point[2] * ray[2];
        const square = point[0] ** 2 + point[1] ** 2 + point[2] ** 2;
        const discriminant = projection ** 2 - square + (pearl.pickRadius || pearl.radius) ** 2;
        if (discriminant >= 0 && projection > 0) {
            const hit = projection - Math.sqrt(discriminant);
            if (hit >= 0 && hit < nearest) {
                selected = pearl;
                nearest = hit;
            }
        }
    });
    return selected;
}

/** 用不对称的波面和独立法线表示异形珠, 保持共享参考网格. */
function baroqueMesh() {
    const mesh = meshData();
    appendSphere(mesh, [0, 0, 0], [1, 1, 1], 22, 34);
    const bounds = [0, 0, 0];
    for (let i = 0; i < mesh.vertices.length; i += 6) {
        const [x, y, z] = mesh.vertices.slice(i, i + 3);
        const a = 4.4 * x + 3 * y + 1.2;
        const b = 5.4 * z - 3.5 * y - 0.7;
        const c = 2.6 * y - 1.8 * x;
        const radius = 0.92 + 0.075 * Math.sin(a) + 0.04 * Math.sin(b) + 0.06 * Math.sin(c);
        const gx = 0.33 * Math.cos(a) - 0.108 * Math.cos(c);
        const gy = 0.225 * Math.cos(a) - 0.14 * Math.cos(b) + 0.156 * Math.cos(c);
        const gz = 0.216 * Math.cos(b);
        const projected = gx * x + gy * y + gz * z;
        const normal = unit((radius + projected) * x - gx, (radius + projected) * y - gy,
            (radius + projected) * z - gz);
        const position = [x * radius, y * radius, z * radius];
        for (let axis = 0; axis < 3; axis++) bounds[axis] = Math.max(bounds[axis], Math.abs(position[axis]));
        mesh.vertices.splice(i, 6, ...position, ...normal);
    }
    // 归一设计模型外框, 上层继续根据各材料声明的毫米尺寸缩放.
    for (let i = 0; i < mesh.vertices.length; i += 6) {
        const normal = mesh.vertices.slice(i + 3, i + 6).map((value, axis) => value * bounds[axis]);
        const position = mesh.vertices.slice(i, i + 3).map((value, axis) => value / bounds[axis]);
        mesh.vertices.splice(i, 6, ...position, ...unit(...normal));
    }
    return mesh;
}

/** 用可重复的水滴轮廓展示异形珠, 不把参考模型描述为实物扫描. */
function dropMesh() {
    const mesh = meshData();
    appendSphere(mesh, [0, 0, 0], [0.82, 1, 0.79], 18, 26);
    for (let i = 0; i < mesh.vertices.length; i += 6) {
        const spread = 0.82 - 0.31 * mesh.vertices[i + 1];
        mesh.vertices[i] *= spread;
        mesh.vertices[i + 2] *= spread;
        mesh.vertices[i + 4] += 0.30 * Math.hypot(mesh.vertices[i + 3], mesh.vertices[i + 5]);
    }
    return mesh;
}

/** 构建商家选择的尾扣类别, 保证两端均留出链材连接环. */
function fastenerMesh(style) {
    const mesh = meshData();
    const band = style === 'magnetic' ? 0.32 : 0.28;
    for (const side of [-1, 1]) {
        if (style === 'hug') {
            const arc = Array.from({length: 20}, (_, index) => {
                const angle = -0.80 * Math.PI + index * 1.60 * Math.PI / 19;
                return [side * (0.20 + 0.31 * Math.cos(angle)), 0.43 * Math.sin(angle), 0.09 * side];
            });
            appendTube(mesh, arc, 0.12, 0.13, 8);
        } else {
            appendSphere(mesh, [side * 0.36, style === 'ingot' ? side * 0.08 : 0, 0],
                style === 'magnetic' ? [0.35, band, band] : [0.38, 0.38, 0.15], 12, 16);
        }
        const joint = Array.from({length: 14}, (_, index) => {
            const angle = index / 13 * TAU;
            return [side * 0.78 + 0.17 * Math.cos(angle), 0.17 * Math.sin(angle), 0];
        });
        appendTube(mesh, joint, 0.06, 0.06, 6, true);
    }
    return mesh;
}

/** 构建配饰类别示意轮廓, 几何尺寸与实物模型保持独立. */
function accessoryMesh(style) {
    const mesh = meshData();
    if (style === 'clover') {
        for (const [x, y] of [[0.39, 0.39], [-0.39, 0.39], [0.39, -0.39], [-0.39, -0.39]]) {
            appendSphere(mesh, [x, y, 0], [0.41, 0.41, 0.18], 10, 16);
        }
        appendSphere(mesh, [0, 0, 0.10], [0.25, 0.25, 0.17], 8, 14);
    } else if (style === 'crown') {
        appendTube(mesh, [
            [-0.82, -0.34, 0], [-0.90, 0.42, 0], [-0.44, 0.14, 0],
            [0, 0.74, 0], [0.44, 0.14, 0], [0.90, 0.42, 0],
            [0.82, -0.34, 0], [-0.82, -0.34, 0],
        ], 0.09, 0.11, 8);
        appendTube(mesh, [[-0.76, -0.62, 0], [0.76, -0.62, 0]], 0.11, 0.12, 8);
    } else {
        const outline = Array.from({length: 29}, (_, index) => {
            const angle = index / 28 * TAU;
            return [0.58 * Math.cos(angle) * (0.52 + 0.48 * Math.abs(Math.cos(angle))), 0.92 * Math.sin(angle), 0];
        });
        appendTube(mesh, outline, 0.10, 0.13, 8, true);
        appendSphere(mesh, [0, 0, 0.16], [0.37, 0.69, 0.26], 10, 16);
    }
    return mesh;
}

/** 生成连接用细线, 与链环共用相同中心线路径. */
function threadMesh() {
    const mesh = meshData();
    appendTube(mesh, [[-1, 0, 0], [1, 0, 0]], 0.18, 0.18, 6);
    return mesh;
}

module.exports = {
    baroqueMesh,
    dropMesh,
    accessoryMesh,
    fastenerMesh,
    threadMesh,
    pearlMesh,
    smallPearlMesh,
    charmMesh,
    linkMesh,
    styledLinkMesh,
    genericClaspMesh,
    rotation,
    viewPoint,
    pick,
};
