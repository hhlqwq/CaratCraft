<template>
    <div class="work-execution" v-loading="loading">
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <template v-if="detail">
            <div class="execution-heading">
                <div>
                    <h3>{{ work.workOrderNo }}</h3>
                    <p>
                        订单 {{ work.orderId }} · 制作人 {{ detail.record.makerName || '待分配' }}
                    </p>
                </div>
                <el-tag
                    v-if="detail.record.qualityResult"
                    :type="detail.record.qualityResult === 'PASSED' ? 'success' : 'warning'"
                >
                    {{ detail.record.qualityResult === 'PASSED' ? '质检通过' : '已安排返工' }}
                </el-tag>
            </div>
            <el-tabs v-model="tab">
                <el-tab-pane label="制作与用料" name="materials">
                    <el-form label-position="top" :disabled="busy || !canEdit">
                        <div class="assignment">
                            <el-form-item label="制作人员" required>
                                <el-select
                                    v-if="canEdit"
                                    v-model="form.makerId"
                                    filterable
                                    placeholder="选择启用员工"
                                >
                                    <el-option
                                        v-for="employee in detail.makers"
                                        :key="employee.id"
                                        :value="employee.id"
                                        :label="employee.name"
                                    />
                                </el-select>
                                <span v-else>{{ detail.record.makerName || '待分配' }}</span>
                            </el-form-item>
                            <el-form-item label="现场制作说明">
                                <el-input
                                    v-model="form.instructions"
                                    type="textarea"
                                    :rows="2"
                                    maxlength="1000"
                                />
                            </el-form-item>
                        </div>
                        <p v-if="craft.instructions" class="exhibit">
                            顾客确认的制作要求：{{ craft.instructions }}
                        </p>
                        <p v-if="craft.estimatedLengthMm" class="exhibit">
                            工艺预估成品长度 {{ craft.estimatedLengthMm }} mm
                        </p>
                        <el-table
                            :data="form.materials"
                            size="small"
                            empty-text="冻结设计缺少用料，请先核对原订单"
                        >
                            <el-table-column prop="name" label="冻结材料" min-width="110" />
                            <el-table-column label="订单已领" min-width="83">
                                <template #default="{row}"
                                    >{{ row.quantity }}{{ row.unit }}</template
                                >
                            </el-table-column>
                            <el-table-column
                                v-for="(label, key) in usageColumns"
                                :key="key"
                                :label="label"
                                min-width="104"
                            >
                                <template #default="{row}">
                                    <el-input-number
                                        v-if="canEdit && work.status === 'PRODUCING'"
                                        v-model="row[key]"
                                        :aria-label="row.name + label"
                                        :min="row.previous[key]"
                                        :max="10000"
                                        :step="1"
                                        :precision="0"
                                        :controls="false"
                                        size="small"
                                    />
                                    <span v-else>{{ row[key] }}{{ row.unit }}</span>
                                </template>
                            </el-table-column>
                        </el-table>
                        <div v-if="canEdit" class="execution-footer">
                            <el-button
                                type="primary"
                                :loading="busy"
                                :disabled="!form.makerId || !form.materials.length"
                                @click="save"
                            >
                                保存制作记录
                            </el-button>
                        </div>
                    </el-form>
                </el-tab-pane>
                <el-tab-pane label="成品照片" name="photos">
                    <div class="photo-strip">
                        <el-button
                            v-for="photo in detail.photos"
                            :key="photo"
                            :disabled="busy"
                            @click="viewPhoto(photo)"
                        >
                            查看照片 {{ detail.photos.indexOf(photo) + 1 }}
                        </el-button>
                        <el-empty
                            v-if="!detail.photos.length"
                            description="尚未上传成品照片"
                            :image-size="64"
                        />
                    </div>
                    <img
                        v-if="photoUrl"
                        :src="photoUrl"
                        alt="当前工单成品照片"
                        class="finished-photo"
                    />
                    <label v-if="canUpload" class="upload-field">
                        <span>添加实拍照片</span>
                        <input
                            type="file"
                            accept="image/png,image/jpeg,image/gif"
                            :disabled="busy"
                            @change="upload"
                        />
                    </label>
                </el-tab-pane>
                <el-tab-pane
                    v-if="canInspect || detail.record.qualityResult"
                    label="质量检查"
                    name="quality"
                >
                    <div v-if="detail.record.qualityResult" class="exhibit">
                        上次实测 {{ detail.record.measuredLengthMm }} mm ·
                        {{ detail.record.qualityNote }}
                    </div>
                    <el-form v-if="canInspect" label-position="top" :disabled="busy">
                        <el-form-item label="实测成品长度（毫米）" required>
                            <el-input-number
                                v-model="quality.measuredLengthMm"
                                :min="0.01"
                                :max="99999.99"
                                :precision="2"
                            />
                        </el-form-item>
                        <el-form-item label="质检记录" required>
                            <el-input
                                v-model.trim="quality.note"
                                type="textarea"
                                :rows="4"
                                maxlength="425"
                                show-word-limit
                            />
                        </el-form-item>
                        <div class="execution-footer">
                            <el-button :disabled="!qualityReady" @click="inspect(false)"
                                >登记返工</el-button
                            >
                            <el-button
                                type="primary"
                                :disabled="!qualityReady"
                                @click="inspect(true)"
                                >确认质检通过</el-button
                            >
                        </div>
                    </el-form>
                </el-tab-pane>
            </el-tabs>
        </template>
    </div>
</template>

<script setup>
import {computed, onBeforeUnmount, onMounted, ref} from 'vue';
import {ElMessage, ElMessageBox} from 'element-plus';
import {isAuth} from '@/utils';
import http from '@/utils/httpRequest';

const props = defineProps({work: {type: Object, required: true}});
const emit = defineEmits(['changed']);
const path = '/custom/work-order/' + props.work.id;
const usageColumns = {extra: '补充领料', used: '实际用量', loss: '材料损耗', returned: '剩余退料'};
const loading = ref(false);
const busy = ref(false);
const error = ref('');
const detail = ref(null);
const form = ref(null);
const quality = ref({measuredLengthMm: undefined, note: ''});
const tab = ref(
    props.work.status === 'QUALITY_CHECK' && isAuth('custom:work-order:quality')
        ? 'quality'
        : 'materials'
);
const photoUrl = ref('');
let active = true;
const canEdit = computed(
    () =>
        isAuth('custom:work-order:materials') &&
        ['REVIEWED', 'PRODUCING'].includes(props.work.status)
);
const canUpload = computed(
    () =>
        isAuth('custom:work-order:materials') &&
        ['PRODUCING', 'QUALITY_CHECK'].includes(props.work.status)
);
const canInspect = computed(
    () => isAuth('custom:work-order:quality') && props.work.status === 'QUALITY_CHECK'
);
const qualityReady = computed(() => Boolean(quality.value.measuredLengthMm && quality.value.note));
const craft = computed(() => {
    try {
        return JSON.parse(props.work.craftJson || '{}');
    } catch {
        return {};
    }
});

/** 读取已冻结的订单用料和现有制作实绩. */
async function load() {
    loading.value = true;
    try {
        const {data} = await http({
            url: path + '/execution',
            method: 'get',
            loading: false,
            showError: false,
        });
        if (data?.code !== 0) {
            throw new Error(data?.msg || '工单记录加载失败');
        }
        if (active) {
            const result = data.data;
            const used = new Map(result.usage.map((line) => [line.optionId, line]));
            form.value = {
                revision: result.record.revision || 0,
                makerId: result.record.makerId || '',
                instructions: result.record.instructions || '',
                materials: result.planned.map((material) => {
                    const previous = used.get(material.id) || {
                        extra: 0,
                        used: 0,
                        loss: 0,
                        returned: 0,
                    };
                    return {
                        ...material,
                        extra: previous.extra,
                        used: previous.used,
                        loss: previous.loss,
                        returned: previous.returned,
                        previous,
                    };
                }),
            };
            detail.value = result;
        }
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        loading.value = false;
    }
}

/** 保存或上传成功后读取服务器已提交的新状态. */
async function write(suffix, payload, message, headers) {
    if (busy.value) {
        return;
    }
    busy.value = true;
    error.value = '';
    try {
        const {data} = await http({
            url: path + suffix,
            method: 'post',
            data: payload,
            headers,
            loading: false,
            showError: false,
        });
        if (data?.code !== 0) {
            throw new Error(data?.msg || '保存失败');
        }
        if (active) {
            ElMessage.success(message);
            await load();
            emit('changed', suffix === '/quality');
        }
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        busy.value = false;
    }
}

/** 只提交累计用量与版本, 价格、材料配置及身份由服务端读取. */
function save() {
    const {revision, makerId, instructions, materials} = form.value;
    write(
        '/execution',
        {
            revision,
            makerId,
            instructions,
            materials: materials.map(({id, extra, used, loss, returned}) => ({
                optionId: id,
                extra,
                used,
                loss,
                returned,
            })),
        },
        '制作记录已保存'
    );
}

/** 上传由员工选择的真实成品图, 不使用商品图自动充当实拍. */
function upload(event) {
    const file = event.target.files?.[0];
    event.target.value = '';
    if (!file) {
        return;
    }
    if (file.size > 2 * 1024 * 1024) {
        error.value = '请使用不超过 2 MB 的照片';
        return;
    }
    const data = new FormData();
    data.append('file', file);
    write('/photo', data, '成品照片已上传', {'Content-Type': 'multipart/form-data'});
}

/** 私有照片使用已认证请求, 离页释放图像地址. */
async function viewPhoto(photoId) {
    error.value = '';
    try {
        const response = await http({
            url: path + '/photo/' + photoId,
            method: 'get',
            loading: false,
            showError: false,
            responseType: 'blob',
        });
        if (response.data.type !== 'image/png') {
            throw new Error('照片不可用或权限已变更');
        }
        if (active) {
            URL.revokeObjectURL(photoUrl.value);
            photoUrl.value = URL.createObjectURL(response.data);
        }
    } catch (failure) {
        error.value = failure.message || '照片加载失败';
    }
}

/** 通过与返工使用同一验收表单, 确认后写入审计. */
async function inspect(passed) {
    const payload = {...quality.value, passed};
    try {
        await ElMessageBox.confirm(
            passed ? '确定通过质检并允许订单进入发货流程？' : '确定退回制作并记录质检问题？',
            '提交质检结果',
            {type: 'warning'}
        );
    } catch {
        return;
    }
    await write('/quality', payload, passed ? '质检通过' : '已登记返工');
}

/** 清理私有照片临时地址并取消离页后的视图写入. */
function dispose() {
    active = false;
    URL.revokeObjectURL(photoUrl.value);
}

onMounted(load);
onBeforeUnmount(dispose);
</script>

<style scoped>
.work-execution {
    min-height: 145px;
}
.execution-heading {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 16px;
}
.execution-heading h3 {
    margin: 0;
}
.execution-heading p,
.exhibit {
    color: var(--el-text-color-secondary);
}
.assignment {
    display: grid;
    grid-template-columns: minmax(165px, 1fr) 2fr;
    gap: 16px;
}
.el-input-number {
    width: 78px;
}
.execution-footer,
.photo-strip {
    display: flex;
    gap: 9px;
    justify-content: flex-end;
    margin-top: 16px;
}
.photo-strip {
    justify-content: flex-start;
    flex-wrap: wrap;
}
.photo-strip .el-button {
    margin-left: 0;
}
.finished-photo {
    display: block;
    max-width: 100%;
    max-height: 460px;
    margin: 18px auto;
}
.upload-field {
    display: flex;
    gap: 12px;
    align-items: center;
    margin-top: 18px;
}
</style>
