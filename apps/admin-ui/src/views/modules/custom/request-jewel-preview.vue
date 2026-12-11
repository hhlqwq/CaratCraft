<template>
    <section class="preview" :class="{'preview-expanded': expanded}" aria-label="珠宝三维预览">
        <canvas v-show="!error" ref="canvas" tabindex="0" aria-label="拖动旋转，滚轮缩放三维模型"
                @pointerdown="begin" @pointermove="move" @pointerup="stop" @pointercancel="stop"
                @wheel.prevent="scale" />
        <div v-if="error" class="preview-status" role="status">
            <p>{{ error }}</p>
            <el-image v-if="cover" :src="cover" :preview-src-list="[cover]" fit="contain" preview-teleported />
        </div>
        <div class="preview-actions">
            <span v-if="!error">拖动旋转，滚轮缩放</span>
            <el-button v-if="!error" text @click="reset">复位</el-button>
            <el-button text @click="expanded = !expanded">{{ expanded ? '退出放大' : '放大查看' }}</el-button>
        </div>
    </section>
</template>

<script setup>
import {computed, onBeforeUnmount, onMounted, ref} from 'vue';
import graphics from 'jewelry:renderer';
import sceneBuilder from 'jewelry:scene';
import glb from 'jewelry:glb';

const props = defineProps({detail: Object, material: Object});
const canvas = ref(null);
const expanded = ref(false);
const error = ref('');
const cover = computed(() => props.detail?.design.previewPng ? 'data:image/png;base64,' + props.detail.design.previewPng : '');
let renderer, resize, drag;
const loads = new AbortController();

/** 接收经业务权限校验的设计副本, 只读取同源 GLB. */
onMounted(() => {
    try {
        renderer = graphics.createRenderer(canvas.value);
        const scene = props.material
            ? sceneBuilder.previewMaterial(props.material.option, props.material.wireLengthMm)
            : buildDesignScene(props.detail);
        if (!scene.parts.length) throw new Error();
        renderer.setScene(scene);
        resize = new ResizeObserver(fit);
        resize.observe(canvas.value);
        fit();
        for (const key of [...new Set(scene.parts.map((part) => part.model).filter(Boolean))].slice(0, 12)) {
            loadModel(key);
        }
    } catch {
        error.value = '三维预览暂不可用。可查看已保存的作品封面。';
    }
});

/** 按正式设计快照中的原始排列与规则显示作品. */
function buildDesignScene({design, estimate}) {
    const options = (estimate.components || []).map((part) => ({...part, id: part.optionId}));
    return sceneBuilder.previewScene(design.arrangementOptionIds || [], [{options}], estimate.sizing?.rules || {}, {
        spacingMm: estimate.sizing?.spacingMm ?? design.layoutSpacingMm,
        offsetMm: estimate.sizing?.layoutOffsetMm ?? design.layoutOffsetMm,
        wireLengthMm: estimate.sizing?.wireCutLengthMm,
    });
}

/** 保持同源路径白名单, 读取后由与小程序相同的 GLB 解析器校验. */
async function loadModel(key) {
    if (!/^\/(?:upload\/model\/\d{8}\/[a-f0-9]{32}|static\/images\/reference-jewelry\/models\/[a-z0-9-]+)\.glb$/.test(key)) return;
    try {
        const response = await fetch(key, {signal: loads.signal, credentials: 'same-origin'});
        if (!response.ok || Number(response.headers.get('content-length')) > glb.LIMIT_BYTES) return;
        const data = await response.arrayBuffer();
        if (!loads.signal.aborted && data.byteLength <= glb.LIMIT_BYTES) {
            renderer.putModel(key, glb.parseGlb(data));
            renderer.draw();
        }
    } catch {
        // 模型文件不可用时保留相同参数的实时基础网格.
    }
}

/** 适配容器变化, 保留当前取景. */
function fit() {
    if (!renderer || !canvas.value) return;
    const {width, height} = canvas.value.getBoundingClientRect();
    renderer.fit(width, height, window.devicePixelRatio);
    renderer.draw();
}
/** 捕获一次拖动及其鼠标或触屏坐标. */
function begin(event) {
    if (!renderer) return;
    canvas.value.setPointerCapture(event.pointerId);
    drag = [event.clientX, event.clientY];
}
/** 旋转预览, 不修改申请副本. */
function move(event) {
    if (!drag || !renderer) return;
    renderer.rotate(event.clientX - drag[0], event.clientY - drag[1]);
    drag = [event.clientX, event.clientY];
    renderer.draw();
}
/** 结束当前拖动, 不影响下一次交互. */
function stop() { drag = null; }
/** 仅缩放相机, 保留设计比例. */
function scale(event) {
    if (!renderer) return;
    renderer.scale(event.deltaY < 0 ? 1.12 : 1 / 1.12);
    renderer.draw();
}
/** 回到完整的默认取景. */
function reset() { renderer?.resetView(); renderer?.draw(); }
/** 页面关闭时注销尺寸观察并回收 GPU. */
onBeforeUnmount(() => { loads.abort(); resize?.disconnect(); renderer?.dispose(); });
</script>

<style scoped>
.preview {background:#f4ebe1; border:1px solid #e5d9cc; border-radius:8px; overflow:hidden;}
.preview canvas {display:block; width:100%; height:clamp(180px,42vh,430px); touch-action:none; cursor:grab;}
.preview-status {padding:12px; color:var(--el-text-color-secondary);}
.preview-status .el-image {width:100%; max-height:380px;}
.preview-actions {display:flex; gap:8px; justify-content:flex-end; align-items:center; padding:4px 8px; font-size:12px;}
.preview-expanded {position:fixed; z-index:40; inset:6vh 5vw; display:flex; flex-direction:column; box-shadow:0 0 0 100vmax #30211966;}
.preview-expanded canvas {flex:1; min-height:0;}
</style>
