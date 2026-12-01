<template>
    <section class="platform-trend" aria-label="最近一小时真实CPU及内存采样">
        <div class="platform-trend-legend">
            <span><i class="cpu-mark"></i>CPU占用</span>
            <span><i class="memory-mark"></i>内存使用率</span>
            <small v-if="latest">
                最近有效采样 {{ timeLabel(Date.parse(latest.time)) }} · {{ validCount }} 个采样点
            </small>
        </div>
        <el-empty v-if="validCount === 0" description="等待真实采样" :image-size="48" />
        <svg v-else viewBox="0 0 720 193" role="img" aria-label="真实资源折线图">
            <rect x="45" y="20" width="655" height="135" rx="3" class="plot-background" />
            <g
                v-for="tick in [0, maximum / 4, maximum / 2, maximum * 0.75, maximum]"
                :key="tick"
                class="trend-grid"
            >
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
                    r="2"
                >
                    <title>
                        {{ timeLabel(Date.parse(point.time)) }} · {{ series.label }}
                        {{ point[series.key] }}%
                    </title>
                </circle>
            </g>
            <text
                v-for="(tick, index) in ticks"
                :key="tick"
                :x="x(new Date(tick).toISOString())"
                y="182"
                :text-anchor="index === 0 ? 'start' : index === 4 ? 'end' : 'middle'"
            >
                {{ timeLabel(tick) }}
            </text>
        </svg>
    </section>
</template>
<script setup>
import {computed} from 'vue';
const props = defineProps({samples: {type: Array, default: () => []}});
const definitions = [
    {key: 'cpuPercent', label: 'CPU占用'},
    {key: 'memoryPercent', label: '内存使用率'},
];
const points = computed(() =>
    props.samples
        .filter((item) => Number.isFinite(Date.parse(item.time)))
        .sort((a, b) => Date.parse(a.time) - Date.parse(b.time))
);
const end = computed(() =>
    points.value.length ? Date.parse(points.value.at(-1).time) : Date.now()
);
const start = computed(() => end.value - 3600000);
const ticks = computed(() => [0, 1, 2, 3, 4].map((part) => start.value + part * 900000));
const valid = computed(() =>
    points.value.filter((point) => definitions.some(({key}) => Number.isFinite(point[key])))
);
const validCount = computed(() => valid.value.length);
const latest = computed(() => valid.value.at(-1));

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

<style scoped>
.plot-background {
    fill: #f8faf8;
}
</style>
