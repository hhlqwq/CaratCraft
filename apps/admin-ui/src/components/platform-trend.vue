<template>
    <section class="platform-trend" aria-label="最近一小时真实CPU及内存采样">
        <div class="platform-trend-legend">
            <span><i class="cpu-mark"></i>CPU占用</span>
            <span><i class="memory-mark"></i>内存使用率</span>
            <small>缺失样本保留空白</small>
        </div>
        <el-empty v-if="!points.length" description="等待真实采样" :image-size="48" />
        <svg v-else viewBox="0 0 720 190" role="img" aria-label="真实资源折线图">
            <g v-for="tick in [0, maximum / 2, maximum]" :key="tick" class="trend-grid">
                <line x1="45" :y1="y(tick)" x2="700" :y2="y(tick)" />
                <text x="35" :y="y(tick) + 4" text-anchor="end">{{ Math.round(tick) }}%</text>
            </g>
            <g v-for="series in definitions" :key="series.key" :class="series.key">
                <path v-for="(path, index) in paths(series.key)" :key="index" :d="path" />
                <circle
                    v-for="point in points.filter((item) => Number.isFinite(item[series.key]))"
                    :key="point.time"
                    :cx="x(point.time)"
                    :cy="y(point[series.key])"
                    r="1.5"
                />
            </g>
            <text x="45" y="182">{{ timeLabel(start) }}</text>
            <text x="700" y="182" text-anchor="end">{{ timeLabel(end) }}</text>
        </svg>
    </section>
</template>
<script setup>
import {computed} from 'vue';
const props = defineProps({samples: {type: Array, default: () => []}});
const definitions = [{key: 'cpuPercent'}, {key: 'memoryPercent'}];
const points = computed(() =>
    props.samples.filter((item) => Number.isFinite(Date.parse(item.time)))
);
const end = computed(() =>
    points.value.length ? Date.parse(points.value.at(-1).time) : Date.now()
);
const start = computed(() => end.value - 3600000);
const maximum = computed(() =>
    Math.max(
        100,
        Math.ceil(
            Math.max(
                ...points.value.flatMap((point) =>
                    definitions.map(({key}) => (Number.isFinite(point[key]) ? point[key] : 0))
                ),
                0
            ) / 50
        ) * 50
    )
);
/** 将实际采样时刻映射到固定一小时横轴, 不填充缺失点. */
function x(value) {
    return 45 + ((Date.parse(value) - start.value) * 655) / 3600000;
}
/** 按实际CPU上限缩放纵轴, 容器多核CPU允许超过100%. */
function y(value) {
    return 155 - (value * 135) / maximum.value;
}
/** 缺值和长时间停机都分段绘制, 不连线伪装连续采样. */
function paths(key) {
    const result = [];
    let current = '';
    let previous = null;
    for (const point of points.value) {
        const timestamp = Date.parse(point.time);
        const missing = !Number.isFinite(point[key]);
        if (missing || (previous != null && timestamp - previous > 45000)) {
            if (current) {
                result.push(current);
            }
            current = '';
        }
        if (!missing) {
            current += `${current ? ' L' : 'M'}${x(point.time).toFixed(2)},${y(point[key]).toFixed(2)}`;
        }
        previous = timestamp;
    }
    if (current) {
        result.push(current);
    }
    return result;
}
/** 轴标签只显示当前浏览器本地时分, 原始时间来自接口. */
function timeLabel(value) {
    return new Date(value).toLocaleTimeString('zh-CN', {
        hour: '2-digit',
        minute: '2-digit',
        hour12: false,
    });
}
</script>
