<template>
    <div class="picture-field">
        <el-image
            v-if="modelValue"
            :src="modelValue"
            fit="cover"
            :preview-src-list="[modelValue]"
            preview-teleported
        />
        <el-upload
            :http-request="upload"
            :show-file-list="false"
            accept="image/*"
            :disabled="uploading"
        >
            <el-button :loading="uploading">{{
                modelValue ? '更换实物图片' : '上传实物图片'
            }}</el-button>
        </el-upload>
        <el-progress v-if="uploading" :percentage="progress" />
        <el-button v-if="modelValue" link @click="emit('update:modelValue', '')">移除</el-button>
        <small v-if="error" role="alert">{{ error }}</small>
    </div>
</template>

<script setup>
import {ref} from 'vue';
import http from '@/utils/httpRequest';

defineProps({modelValue: {type: String, default: ''}});
const emit = defineEmits(['update:modelValue']);
const uploading = ref(false);
const progress = ref(0);
const error = ref('');

/** 复用现有素材登记接口, 上传失败时保留当前图片可重试. */
async function upload({file}) {
    const body = new FormData();
    body.append('file', file);
    uploading.value = true;
    progress.value = 0;
    error.value = '';
    try {
        const {data} = await http({
            url: '/sys/oss/upload',
            method: 'post',
            data: body,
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
