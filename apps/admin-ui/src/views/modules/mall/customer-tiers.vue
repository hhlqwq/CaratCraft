<template>
    <section>
        <div class="tier-actions">
            <el-button :loading="loading" @click="load">刷新</el-button>
            <el-button
                v-if="isAuth('mall:customer-tier:save')"
                type="primary"
                :disabled="loading"
                @click="edit()"
                >新增会员等级</el-button
            >
        </div>
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <el-table :data="tiers" v-loading="loading">
            <el-table-column prop="name" label="等级名称" min-width="145" />
            <el-table-column
                prop="benefits"
                label="权益说明"
                min-width="270"
                show-overflow-tooltip
            />
            <el-table-column label="状态" width="130">
                <template #default="{row}">
                    <el-tag :type="row.enabled ? 'success' : 'info'">{{
                        row.enabled ? '启用' : '停用'
                    }}</el-tag>
                </template>
            </el-table-column>
            <el-table-column v-if="isAuth('mall:customer-tier:save')" label="操作" width="100">
                <template #default="{row}"
                    ><el-button size="small" @click="edit(row)">编辑</el-button></template
                >
            </el-table-column>
        </el-table>

        <el-dialog
            v-model="visible"
            :title="form.id ? '编辑会员等级' : '新增会员等级'"
            class="studio-scroll-dialog"
            align-center
            width="min(540px, 94vw)"
            :close-on-click-modal="false"
            :show-close="!saving"
            :close-on-press-escape="!saving"
        >
            <el-alert v-if="saveError" :title="saveError" type="error" :closable="false" />
            <el-form label-width="95px" :disabled="saving" @submit.prevent="save">
                <el-form-item label="等级名称" required>
                    <el-input v-model.trim="form.name" maxlength="48" />
                </el-form-item>
                <el-form-item label="权益说明">
                    <el-input
                        v-model="form.benefits"
                        maxlength="600"
                        type="textarea"
                        :rows="4"
                        show-word-limit
                    />
                </el-form-item>
                <el-form-item label="供员工分配">
                    <el-switch v-model="form.enabled" />
                </el-form-item>
            </el-form>
            <template #footer>
                <el-button :disabled="saving" @click="visible = false">取消</el-button>
                <el-button type="primary" :disabled="!form.name" :loading="saving" @click="save"
                    >保存</el-button
                >
            </template>
        </el-dialog>
    </section>
</template>

<script setup>
import {onMounted, ref} from 'vue';
import http from '@/utils/httpRequest';

const tiers = ref([]);
const loading = ref(false);
const error = ref('');
const saveError = ref('');
const visible = ref(false);
const saving = ref(false);
const form = ref({});

/** 获取已授权工作室可查看的会员等级. */
async function load() {
    if (loading.value) {
        return;
    }
    loading.value = true;
    error.value = '';
    try {
        const {data} = await http({
            url: '/mall/customer-tiers',
            method: 'get',
            loading: false,
            showError: false,
        });
        if (data?.code !== 0) {
            throw new Error(data?.msg || '会员等级加载失败');
        }
        tiers.value = data.data;
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        loading.value = false;
    }
}

/** 复制待维护配置, 取消不会改写已展示的等级. */
function edit(row) {
    saveError.value = '';
    form.value = row
        ? {...row, enabled: Boolean(row.enabled)}
        : {name: '', benefits: '', enabled: true};
    visible.value = true;
}

/** 按原记录版本保存, 遇到冲突保留输入. */
async function save() {
    if (saving.value || !form.value.name) {
        return;
    }
    saving.value = true;
    saveError.value = '';
    try {
        const {data} = await http({
            url: '/mall/customer-tiers',
            method: 'post',
            data: form.value,
            showError: false,
        });
        if (data?.code !== 0) {
            throw new Error(data?.msg || '会员等级保存失败');
        }
        visible.value = false;
        await load();
    } catch (failure) {
        saveError.value = failure.response?.data?.msg || failure.message;
    } finally {
        saving.value = false;
    }
}

onMounted(load);
</script>

<style scoped>
.tier-actions {
    display: flex;
    gap: 8px;
    margin-bottom: 14px;
}
.tier-actions .el-button {
    margin-left: 0;
}
</style>
