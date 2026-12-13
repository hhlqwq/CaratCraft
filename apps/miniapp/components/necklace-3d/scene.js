const TRACK_STEPS = 512;
const SIZE_FIELDS = {pearl: 'diameterMm', chain: 'lengthMm', clasp: 'spanMm', accessory: 'spanMm'};
let trackSamples;

/** 从已有视觉版本提取真实三轴尺寸、颜色和光泽, 工艺尺寸仍来自材料参数. */
function appearance(visual) {
    const form = visual?.form;
    if (!form || !['ROUND', 'ELLIPSOID', 'GLB'].includes(form.template)) return null;
    const axes = [form.widthMm, form.heightMm, form.depthMm].map(measure);
    if (axes.some((value) => value === null)) return null;
    const color = /^#[0-9a-f]{6}$/i.test(form.tint) ? form.tint.match(/[0-9a-f]{2}/gi)
        .map((channel) => {
            const srgb = parseInt(channel, 16) / 255;
            return srgb <= 0.04045 ? srgb / 12.92 : ((srgb + 0.055) / 1.055) ** 2.4;
        }) : null;
    return {
        axes,
        color,
        roughness: Number.isFinite(form.roughness) ? Math.min(1, Math.max(0, form.roughness)) : null,
        metallic: Number.isFinite(form.metallic) ? Math.min(1, Math.max(0, form.metallic)) : null,
        model: form.template === 'GLB' && visual.modelUrl ? visual.modelUrl : null,
        connections: Array.isArray(form.connections) ? form.connections : [],
    };
}

/** 只接受商家配置的有效尺寸, 未知尺寸保留为空. */
function measure(value) {
    return Number.isFinite(value) && value > 0 && value <= 3000 ? value : null;
}

/** 保留实例顺序和材料规格, 与业务排列共享同一组 ID. */
function readMaterials(optionIds, groups) {
    const options = new Map();
    for (const group of groups) {
        for (const option of group.options || []) {
            options.set(Number(option.id), option);
        }
    }
    return optionIds.map((optionId, index) => {
        const option = options.get(optionId);
        const type = String(option?.componentType || '').toLowerCase();
        let params;
        try {
            params = JSON.parse(option?.materialParams || '{}') || {};
        } catch (error) {
            params = {};
        }
        const actualSize = measure(params[SIZE_FIELDS[type]]);
        const rangeMax = type === 'pearl' && option?.referenceOnly ? measure(params.candidateDiameterMaxMm) : null;
        const sizeMm = actualSize || rangeMax ||
            (type === 'accessory' ? measure(params.mountSpanMm) : null);
        const hanging = (type === 'pearl' || type === 'accessory') && params.lengthRole === 'HANGING';
        const spanMm = hanging ? measure(params.mountSpanMm) || sizeMm :
            (type === 'pearl' ? measure(params.axialMm) || sizeMm : sizeMm);
        return {
            index, optionId, type, sizeMm, spanMm, hanging,
            mounting: params.lengthRole || '',
            wire: type === 'chain' && params.carrierKind === 'WIRE',
            hole: type === 'pearl' ? measure(params.holeDiameterMm) : null,
            hangerPin: type === 'accessory' && hanging ? measure(params.hangerPinDiameterMm) : null,
            referenceOnly: Boolean(option?.referenceOnly),
            extender: params.claspRole === 'EXTENDER' || option?.optionCode === 'client-extension',
            chainStyle: params.chainStyle || '',
            dropMm: measure(params.dropMm),
            claspSpanMm: type === 'chain' ? measure(params.integratedClaspSpanMm) : null,
            shape: params.shape || '',
            luster: params.luster || '',
            wireDiameter: measure(params.wireDiameterMm),
            previewShape: params.previewShape || '',
            visual: appearance(option?.visual),
            name: option?.name || '',
            color: [params.color, params.variety, option?.name].filter(Boolean).join(' '),
            metal: params.metal || params.material || option?.name || '',
            claspStyle: params.claspStyle || option?.name || '',
        };
    });
}

/** 采样与实际长度无关的闭合中心线, 由同一运行环境的所有作品复用. */
function sampleTrack() {
    const points = [];
    const distances = [0];
    for (let index = 0; index <= TRACK_STEPS; index++) {
        const angle = (index * 2 * Math.PI) / TRACK_STEPS;
        const height = Math.cos(angle);
        const point = [-Math.sin(angle) * (1 + height * 0.085), 1.16 * height, 0];
        if (index) {
            const previous = points[index - 1];
            distances.push(distances[index - 1] + Math.hypot(point[0] - previous[0], point[1] - previous[1]));
        }
        points.push(point);
    }
    return {points, distances};
}

/** 按成品长度缩放同一中心线, 以等弧长定位材料和尾扣. */
function createTrack(length) {
    if (!trackSamples) trackSamples = sampleTrack();
    const {points, distances} = trackSamples;
    const scale = length / distances[TRACK_STEPS];

    /** 在同一条闭合曲线上插值, 支持跨尾扣中心的区间. */
    return function at(distance) {
        const target = (((distance % length) + length) % length) / scale;
        let low = 0;
        let high = TRACK_STEPS;
        while (high - low > 1) {
            const middle = (high + low) >> 1;
            if (distances[middle] <= target) {
                low = middle;
            } else {
                high = middle;
            }
        }
        const fraction = (target - distances[low]) / (distances[high] - distances[low]);
        const from = points[low];
        const to = points[high];
        return [
            (from[0] + fraction * (to[0] - from[0])) * scale,
            (from[1] + fraction * (to[1] - from[1])) * scale,
            0,
        ];
    };
}

/** 从声明颜色选择示意色, 未声明的材料保持中性. */
function pearlTint(color) {
    if (/真多麻|银灰/i.test(color)) return [0.73, 0.83, 0.96];
    if (/大溪地|黑|black/i.test(color)) return [0.49, 0.59, 0.60];
    if (/澳白/i.test(color)) return [1, 0.98, 0.94];
    if (/Akoya白|Akoya 海水/i.test(color)) return [0.97, 0.97, 1];
    if (/金珠|金色|羽黄金|黄|gold|yellow/i.test(color)) return [1, 0.65, 0.24];
    if (/橙|orange/i.test(color)) return [1, 0.61, 0.38];
    if (/粉|pink/i.test(color)) return [1, 0.74, 0.80];
    if (/紫|purple|lavender/i.test(color)) return [0.86, 0.66, 1];
    return [1, 1, 1];
}

/** 区分商家已声明的常见金属色, 未声明则显示中性金属. */
function metalTint(metal) {
    if (/玫瑰金|rose gold/i.test(metal)) return [1, 0.69, 0.53];
    if (/白金|银镀金（白）|18[Kk] 金（白）|white gold/i.test(metal)) return [0.87, 0.92, 1];
    if (/黄金|金色|18[Kk] 金|yellow gold/i.test(metal)) return [1, 0.82, 0.47];
    return [0.90, 0.92, 0.96];
}

/** 依据实际配置区分线材、盒仔、肖邦及卡地亚链节, 兼容未标款式的普通链. */
function chainMesh(item) {
    const style = item?.chainStyle || '';
    if (!item || item.wire || /钢丝|棉线/.test(style)) return 'thread';
    if (/盒仔/.test(style)) return 'box';
    if (/肖邦/.test(style)) return 'chopin';
    if (/卡地亚/.test(style)) return 'cartier';
    return 'chain';
}

/** 使用可辨识的类别轮廓, 材料无对应外观时保留通用示意. */
function itemMesh(item) {
    if (item.type === 'pearl' && item.sizeMm !== null) {
        if (/巴洛克|异形|baroque/i.test(item.shape + item.name)) return 'baroque';
        if (/水滴|drop/i.test(item.shape + item.name)) return 'drop';
        return 'pearl';
    }
    if (item.type !== 'accessory') return 'decoration';
    if (['crown', 'clover', 'marquise'].includes(item.previewShape)) return item.previewShape;
    if (/皇冠/.test(item.name)) return 'crown';
    if (/四叶草/.test(item.name)) return 'clover';
    return /戴妃/.test(item.name) ? 'marquise' : 'decoration';
}

/** 为一个渲染部件绑定可选模型. 延迟加载中仍保留现有原生三维网格. */
function display(part, item, usePathScale = false) {
    const visual = item.visual;
    if (!visual) return part;
    const stretch = visual.axes.map((size) => size / (2 * part.radius));
    if (usePathScale) stretch[0] = part.stretch?.[0] || 1;
    return {
        ...part,
        tint: visual.color || part.tint,
        roughness: visual.roughness,
        metallic: visual.metallic,
        model: visual.model,
        modelStretch: stretch,
        stretch: visual.model ? part.stretch : stretch,
        pickRadius: Math.max(part.pickRadius || part.radius, ...visual.axes.map((size) => size / 2)),
    };
}

/** 选择有明确款式的尾扣轮廓, 未知款式使用通用示意. */
function claspMesh(style) {
    if (/磁吸|magnetic/i.test(style)) return 'magnetic';
    if (/抱抱/i.test(style)) return 'hug';
    if (/元宝/i.test(style)) return 'ingot';
    return /弹簧|spring/i.test(style) ? 'chain' : 'clasp';
}

/** 将环线区间转换为相接的金属链环或连接线, 无材质叠盖. */
function connect(parts, at, item, start, end, step, through = false) {
    if (end - start < 0.01) return;
    const count = Math.max(1, Math.ceil((end - start) / step));
    const stride = (end - start) / count;
    const mesh = through ? 'thread' : chainMesh(item);
    const material = item && !/棉线/.test(item.chainStyle || '') ? 1 : 3;
    const tint = metalTint(item?.metal);
    let from = at(start);
    for (let index = 0; index < count; index++) {
        const to = at(start + (index + 1) * stride);
        const dx = to[0] - from[0];
        const dy = to[1] - from[1];
        const span = Math.hypot(dx, dy);
        const radius = mesh === 'thread' ? (span + Math.min(0.12, span / 4)) / 2 : span / 1.65;
        const thickness = mesh === 'thread' && radius > 0
            ? Math.min(1, (through ? 0.13 : (item?.wireDiameter || 0.6) / 2) / (radius * 0.18)) : 1;
        const part = {
            index: item ? item.index : -1,
            mesh,
            material,
            tint: tint.slice(),
            point: [(from[0] + to[0]) / 2, (from[1] + to[1]) / 2, (from[2] + to[2]) / 2],
            rotation: Math.atan2(dy, dx),
            twist: mesh === 'chain' || mesh === 'cartier' ? (index % 2 ? 0.82 : -0.32) : 0,
            stretch: [1, thickness, thickness],
            radius,
            pickRadius: through ? 0 : Math.max(0.85, span / 2),
            hiddenFromPick: through,
            extent: span / 2,
        };
        parts.push(!through && item ? display(part, item, true) : part);
        from = to;
    }
}

/** 连接配饰挂点和主体, 挂点占位不等同于挂件外形. */
function attachment(parts, item, anchor, radius) {
    const drop = Math.min(2.5, radius * 0.6);
    parts.push({
        index: item.index,
        mesh: 'chain',
        material: 1,
        tint: metalTint(item.metal),
        point: [anchor[0], anchor[1] - drop / 2, anchor[2]],
        rotation: Math.PI / 2,
        radius: drop / 1.65,
        extent: drop,
    });
    const top = item.visual?.connections.find((point) => point.name === '上端');
    return [
        anchor[0] - (Number(top?.x) || 0),
        anchor[1] - drop - (Number(top?.y) || radius),
        anchor[2] - (Number(top?.z) || 0),
    ];
}

/** 投影当前排列, 少量珠子居中, 串接部件占用的链线区间不再生成链环. */
function previewScene(optionIds, groups, rules = {}, placement = {}) {
    const items = readMaterials(optionIds, groups).map((item) => {
        const wireSize = item.wire ? measure(placement.wireLengthMm) : null;
        return {...item, sizeMm: wireSize || item.sizeMm,
            span: wireSize || item.spanMm || (item.type === 'chain' ? 420 : item.hanging ? 4 : 7)};
    });
    const attached = new Map();
    const children = new Set();
    for (let index = 1; index < items.length; index++) {
        const bead = items[index];
        const holder = items[index - 1];
        if (bead.type === 'pearl' && bead.mounting !== 'INLINE' && holder.hangerPin &&
            (bead.hole === null || bead.hole >= holder.hangerPin)) {
            attached.set(holder.index, bead);
            children.add(bead.index);
        }
    }
    const chains = items.filter((item) => item.type === 'chain');
    const clasps = items.filter((item) => item.type === 'clasp').sort((left, right) => Number(left.extender) - Number(right.extender));
    const beads = items.filter((item) => item.type !== 'chain' && item.type !== 'clasp' && !children.has(item.index));
    const spacing = Math.max(measure(rules.spacingMm) || 0, measure(placement.spacingMm) || 0);
    const occupied = beads.reduce((total, item) => total + item.span, 0) + Math.max(0, beads.length - 1) * spacing;
    const explicitClosure = clasps.some((item) => !item.extender);
    const integrated = !explicitClosure && chains.find((item) => item.claspSpanMm);
    const claspSpan = clasps.reduce((total, item) => total + item.span, 0)
        + (integrated ? integrated.claspSpanMm : 0);
    const chainSpan = chains.reduce((total, item) => total + item.span, 0);
    const useSum = rules.mode === 'SUM';
    const inline = beads.filter((item) => !item.hanging);
    const inlineLength = inline.reduce((total, item) => total + item.span, 0) +
        Math.max(0, inline.length - 1) * spacing;
    const usable = Math.max(occupied, chainSpan - (integrated ? integrated.claspSpanMm : 0) +
        (useSum ? inlineLength : 0), !chains.length && !beads.length ? 0 : 20);
    if (!usable) {
        return {parts: [], optionIds: optionIds.slice(), extent: 12, limitation: ''};
    }
    const hasClosure = integrated || explicitClosure;
    const openMm = chains.length && !hasClosure ? Math.min(8, usable / 8) : 0;
    const at = createTrack(usable + claspSpan + openMm);
    const start = (claspSpan + openMm) / 2;
    const end = start + usable;
    const maxOffset = (usable - occupied) / 2;
    const offset = Math.max(-maxOffset, Math.min(maxOffset, Number(placement.offsetMm) || 0));
    const bodyStart = start + maxOffset + offset;
    const bodyEnd = bodyStart + occupied;
    const parts = [];
    const chainStep = Math.max(3.2, Math.max(chainSpan, usable - occupied) / 100);
    let cusp = start - claspSpan;
    if (integrated) {
        const span = integrated.claspSpanMm;
        const from = at(cusp), to = at(cusp + span);
        const mesh = claspMesh(integrated.claspStyle);
        parts.push({
            index: integrated.index, mesh,
            material: 1, tint: metalTint(integrated.metal),
            point: at(cusp + span / 2),
            radius: Math.hypot(to[0] - from[0], to[1] - from[1]) / (mesh === 'chain' ? 1.65 : 2),
            rotation: Math.atan2(to[1] - from[1], to[0] - from[0]),
        });
        cusp += span;
    }
    for (const clasp of clasps) {
        if (clasp.extender) {
            connect(parts, at, clasp, cusp, cusp + clasp.span, 3.2);
            cusp += clasp.span;
            continue;
        }
        const center = cusp + clasp.span / 2;
        const from = at(cusp);
        const to = at(cusp + clasp.span);
        const mesh = claspMesh(clasp.claspStyle);
        const model = clasp.visual?.model;
        parts.push(display({
            index: clasp.index, mesh,
            material: clasp.sizeMm === null ? 2 : 1, tint: metalTint(clasp.metal),
            point: at(center), radius: Math.hypot(to[0] - from[0], to[1] - from[1]) / (mesh === 'chain' && !model ? 1.65 : 2),
            rotation: Math.atan2(to[1] - from[1], to[0] - from[0]),
        }, clasp));
        cusp += clasp.span;
    }

    /** 在金属链的剩余弧段分配实际链段顺序, 穿珠区只保留必要连接. */
    function drawChain(from, to, chainDistance) {
        if (!chains.length) return;
        const visible = usable - occupied;
        let boundary = 0;
        let cursor = from;
        for (const chain of chains) {
            boundary += (chain.span / chainSpan) * visible;
            const segmentEnd = Math.min(to, from + Math.max(0, boundary - chainDistance));
            if (segmentEnd > cursor) {
                connect(parts, at, chain, cursor, segmentEnd, chainStep);
                cursor = segmentEnd;
            }
        }
    }

    let cursor = bodyStart;
    drawChain(start, bodyStart, 0);
    for (let index = 0; index < beads.length; index++) {
        const item = beads[index];
        const from = at(cursor);
        const to = at(cursor + item.span);
        const point = at(cursor + item.span / 2);
        const radius = (item.sizeMm || item.span || 7) / 2;
        const axial = Math.max(0.12, Math.hypot(to[0] - from[0], to[1] - from[1]) / (2 * radius));
        if (!item.hanging) {
            // 用穿孔中心线连接珠体两端. 不把此绘制长度计入业务报价.
            connect(parts, at, chains[0], cursor, cursor + item.span, 2.7, true);
        }
        const renderedPoint = item.hanging ? attachment(parts, item, point, radius) : point;
        const mesh = itemMesh(item);
        parts.push(display({
            index: item.index,
            mesh,
            // 异形珠沿穿线轴错开朝向, 不改变穿孔位置和轴向占长.
            twist: mesh === 'baroque' && !item.hanging ? index * 2.4 : 0,
            material: item.sizeMm === null ? 2 : item.type === 'pearl' ? 0 : 1,
            tint: item.type === 'pearl' ? pearlTint(item.color) : metalTint(item.metal),
            roughness: item.type === 'pearl' ? (/强光/.test(item.luster) ? 0.20 : 0.35) : undefined,
            point: renderedPoint,
            rotation: item.hanging ? 0 : Math.atan2(to[1] - from[1], to[0] - from[0]),
            stretch: item.hanging ? [1, 1, 1] : [axial, 1, 1],
            radius,
            pickRadius: Math.max(radius, axial * radius),
        }, item));
        if (item.hanging) {
            const child = attached.get(item.index);
            if (child) {
                const childRadius = (child.sizeMm || child.span) / 2;
                const bottom = item.visual?.connections.find((point) => point.name === '下端');
                const anchor = [
                    renderedPoint[0] + (Number(bottom?.x) || 0),
                    renderedPoint[1] + (Number(bottom?.y) || -radius),
                    renderedPoint[2] + (Number(bottom?.z) || 0),
                ];
                parts.push(display({
                    index: child.index,
                    mesh: itemMesh(child),
                    material: child.sizeMm === null ? 2 : 0,
                    tint: pearlTint(child.color),
                    roughness: /强光/.test(child.luster) ? 0.20 : 0.35,
                    point: attachment(parts, child, anchor, childRadius),
                    radius: childRadius,
                    rotation: 0,
                    stretch: [1, 1, 1],
                    pickRadius: childRadius,
                }, child));
            }
            connect(parts, at, chains[0], cursor, cursor + item.span, chainStep);
        }
        cursor += item.span;
        if (index < beads.length - 1) {
            connect(parts, at, chains[0], cursor, cursor + spacing, chainStep, !chains.length);
            cursor += spacing;
        }
    }
    // 两侧共用预先算好的弧段边界, 避免逐颗累加小数后将右侧误判为左侧.
    drawChain(bodyEnd, end, bodyStart - start);
    const branch = chains.find((chain) => /^[Yy]字链/.test(chain.chainStyle));
    if (branch) {
        const anchor = at(start + usable / 2);
        const drop = branch.dropMm || 24;
        const down = (distance) => [anchor[0], anchor[1] - distance, anchor[2]];
        connect(parts, down, branch, 0, drop, 3.2);
    }
    const extent = parts.reduce((max, part) =>
        Math.max(max, Math.hypot(...part.point) + (part.extent || part.pickRadius || part.radius)), 12) * 1.03;
    const open = !chains.length ? '基础链条未选，当前仅展示搭配部件。' :
        (!hasClosure ? '尾扣未选，链身保留开口。' : '');
    const approximate = items.some((item) => item.referenceOnly || item.sizeMm === null || (item.spanMm === null && !(item.wire && measure(placement.wireLengthMm))) ||
        (/^[Yy]字链/.test(item.chainStyle) && !item.dropMm));
    return {
        parts, optionIds: optionIds.slice(), extent,
        limitation: [open, approximate ? '部分材料尺寸或挂点待确认。' : ''].filter(Boolean).join(' '),
    };
}

/** 单件材料预览使用作品相同的颜色、模型和尺寸, 固定链仍按整条展示. */
function previewMaterial(option, wireLengthMm) {
    if (option.componentType === 'chain') {
        return previewScene([option.id], [{options: [option]}], {}, {wireLengthMm});
    }
    const [item] = readMaterials([option.id], [{options: [option]}]);
    if (!item.sizeMm) return {parts: []};
    const pearl = item.type === 'pearl';
    const mesh = item.type === 'clasp' ? claspMesh(item.claspStyle) : itemMesh(item);
    const radius = item.sizeMm / 2;
    const part = display({
        index: 0, point: [0, 0, 0], mesh, radius,
        material: pearl ? 0 : 1,
        tint: pearl ? pearlTint(item.color) : metalTint(item.metal),
        roughness: pearl ? (/强光|极光/.test(item.luster) ? 0.20 : 0.35) : undefined,
    }, item);
    return {parts: [part], optionIds: [option.id], extent: Math.max(radius, part.extent || 0) * 1.28};
}

module.exports = {readMaterials, previewScene, previewMaterial};
