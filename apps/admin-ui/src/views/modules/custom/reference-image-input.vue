<template>
    <div class="picture-field">
        <el-image
            v-if="modelValue"
            :src="preview || modelValue"
            fit="cover"
            :preview-src-list="[preview || modelValue]"
            preview-teleported
        />
        <el-upload
            :http-request="upload"
            :show-file-list="false"
            :accept="accept"
            :disabled="disabled || uploading"
        >
            <el-button :loading="uploading" :disabled="disabled">{{
                modelValue ? (library ? '更换图片' : '更换实物图片') : (library ? '上传图片' : '上传实物图片')
            }}</el-button>
        </el-upload>
        <el-progress v-if="uploading" :percentage="progress" />
        <el-button v-if="library" :disabled="disabled || uploading" @click="emit('choose')">从素材库选择</el-button>
        <el-button v-if="modelValue" link type="danger" :disabled="disabled || uploading"
                   @click="emit('update:modelValue', '')">移除</el-button>
        <small v-if="error" role="alert">{{ error }}</small>
    </div>
</template>

<script setup>
import {ref} from 'vue';
import http from '@/utils/httpRequest';

const props = defineProps({
    modelValue: {type: String, default: ''},
    preview: String,
    accept: {type: String, default: 'image/*'},
    disabled: Boolean,
    library: Boolean,
    maxSize: {type: Number, default: 0},
});
const emit = defineEmits(['update:modelValue', 'choose', 'busy']);
const uploading = ref(false);
const progress = ref(0);
const error = ref('');

/** 复用现有素材登记接口, 上传失败时保留当前图片可重试. */
async function upload({file}) {
    error.value = '';
    if (props.disabled || uploading.value) return;
    if (props.maxSize && (!props.accept.split(',').includes(file.type) || file.size > props.maxSize)) {
        error.value = '请选择 5 MB 以内的 JPEG、PNG、WebP 或 GIF 图片';
        return;
    }
    const body = new FormData();
    body.append('file', file);
    uploading.value = true;
    emit('busy', true);
    progress.value = 0;
    error.value = '';
    try {
        const {data} = await http({
            url: '/sys/oss/upload',
            method: 'post',
            data: body,
            headers: {'Content-Type': 'multipart/form-data'},
            loading: false,
            showError: false,
            onUploadProgress: ({loaded, total}) => {
                if (total) {
                    progress.value = Math.min(100, Math.floor((loaded * 100) / total));
                }
            },
        });
        if (data?.code !== 0 || !data.data?.url) {
            throw new Error(data?.msg || '上传失败');
        }
        emit('update:modelValue', data.data.url);
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message || '图片上传失败';
    } finally {
        uploading.value = false;
        emit('busy', false);
    }
}
</script>

<style scoped>
.picture-field {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: 12px;
}
.picture-field :deep(.el-image) {
    width: 72px;
    height: 72px;
    border-radius: 6px;
}
.picture-field :deep(.el-progress),
.picture-field small {
    min-width: 140px;
}
.picture-field small {
    color: var(--el-color-danger);
}
</style>
