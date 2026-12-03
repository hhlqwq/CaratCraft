<template>
    <el-input-number :precision="2" :formatter="display" inputmode="decimal" @focus="selectValue" />
</template>

<script setup>
/** 缩短显示尾零, 仍使用组件的两位金额精度和数字模型. */
function display(value) {
    const text = String(value ?? '');
    return /^-?\d+\.\d{2}$/.test(text) ? text.replace(/0+$/, '').replace(/\.$/, '') : text;
}

/** 聚焦时可直接覆盖原金额. */
function selectValue(event) {
    event.target?.select?.();
}
</script>
