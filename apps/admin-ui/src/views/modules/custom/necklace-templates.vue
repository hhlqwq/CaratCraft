<template>
    <section>
        <header class="template-title">
            <div>
                <h2>搭配模板</h2>
                <p>选择独立材料、设置默认排列和加工规则，发布到小程序 DIY。</p>
            </div>
            <el-button v-if="isAuth('custom:config:update')" type="primary" @click="open()"
                >新建模板</el-button
            >
        </header>
        <el-alert v-if="listError" :title="listError" type="error" :closable="false" />
        <el-table v-loading="loading" :data="rows" empty-text="暂无搭配模板">
            <el-table-column label="搭配模板" min-width="230"
                ><template #default="{row}">
                    <div class="template-item">
                        <el-image
                            v-if="row.photo"
                            :src="row.photo"
                            fit="cover"
                            :preview-src-list="[row.photo]"
                            preview-teleported
                        />
                        <div>
                            <strong>{{ row.name }}</strong
                            ><small>{{
                                row.sample
                                    ? '实物参考样例'
                                    : row.managed
                                      ? '独立材料搭配'
                                      : '旧款模板'
                            }}</small>
                        </div>
                    </div>
                </template></el-table-column
            >
            <el-table-column label="默认排列" min-width="115"
                ><template #default="{row}">{{
                    row.preset?.needsReview ? '待核对原配置' : (row.preset?.arrangementOptionIds?.length ?? '未保存')
                }}</template></el-table-column
            >
            <el-table-column label="默认长度" min-width="115"
                ><template #default="{row}">{{
                    row.preset?.targetLengthMm ? `${row.preset.targetLengthMm} mm` : '待配置'
                }}</template></el-table-column
            >
            <el-table-column label="加工参考价" prop="labor" min-width="115" />
            <el-table-column label="状态" width="100"
                ><template #default="{row}"
                    ><el-tag :type="row.enabled ? 'success' : 'info'">{{
                        row.enabled ? '已启用' : '草稿'
                    }}</el-tag></template
                ></el-table-column
            >
            <el-table-column label="操作" width="110" fixed="right"
                ><template #default="{row}"
                    ><el-button
                        v-if="row.managed && !row.preset?.needsReview && isAuth('custom:config:update')"
                        type="primary"
                        link
                        @click="open(row)"
                        >编辑模板</el-button
                    ></template
                ></el-table-column
            >
        </el-table>

        <el-dialog
            v-model="visible"
            :title="active ? '编辑搭配模板' : '新建搭配模板'"
            width="min(800px, 95vw)"
            class="studio-scroll-dialog"
        >
            <el-alert v-if="error" :title="error" type="error" :closable="false" />
            <el-form label-position="top" :disabled="saving">
                <div class="template-fields">
                    <el-form-item label="模板名称" required
                        ><el-input v-model.trim="form.name" maxlength="100"
                    /></el-form-item>
                    <el-form-item label="加工参考价（元）"
                        ><el-input-number v-model="form.labor" :min="0" :precision="2"
                    /></el-form-item>
                </div>
                <el-form-item label="实物参考封面"
                    ><ReferenceImageInput v-model="form.photo"
                /></el-form-item>
                <el-form-item label="可选材料" required>
                    <el-select
                        v-model="form.materialIds"
                        multiple
                        collapse-tags
                        filterable
                        remote
                        :remote-method="searchMaterials"
                        placeholder="搜索材料并选择"
                        @change="removeUnavailable"
                    >
                        <el-option
                            v-for="choice in choices"
                            :key="choice.id"
                            :label="choice.name"
                            :value="choice.id"
                        />
                    </el-select>
                </el-form-item>
                <el-form-item label="默认排列（按从左到右顺序）">
                    <div class="template-arrangement">
                        <div
                            v-for="(part, index) in arrangement"
                            :key="index"
                            class="template-line"
                        >
                            <el-select v-model="part.id" placeholder="选择材料">
                                <el-option
                                    v-for="choice in selectedChoices"
                                    :key="choice.id"
                                    :value="choice.id"
                                    :label="choice.name"
                                />
                            </el-select>
                            <el-input-number
                                v-model="part.quantity"
                                :min="1"
                                :max="150"
                                :precision="0"
                                aria-label="连续数量"
                            />
                            <el-button link :disabled="index === 0" @click="move(index, -1)"
                                >上移</el-button
                            >
                            <el-button
                                link
                                :disabled="index === arrangement.length - 1"
                                @click="move(index, 1)"
                                >下移</el-button
                            >
                            <el-button link type="danger" @click="arrangement.splice(index, 1)"
                                >移除</el-button
                            >
                        </div>
                        <el-button
                            :disabled="!form.materialIds.length"
                            @click="arrangement.push({id: form.materialIds[0], quantity: 1})"
                            >添加排列材料</el-button
                        >
                    </div>
                </el-form-item>
                <div class="template-fields">
                    <el-form-item
                        v-for="[key, label] in measurements"
                        :key="key"
                        :label="label + '（毫米）'"
                    >
                        <el-input-number v-model="form[key]" :min="0" :max="3000" :precision="3" />
                    </el-form-item>
                </div>
                <el-checkbox v-model="form.separateClasp">设计中须选择独立尾扣</el-checkbox>
            </el-form>
            <template #footer>
                <el-button @click="visible = false">取消</el-button>
                <el-button
                    :loading="saving"
                    :disabled="!form.name || !form.materialIds.length"
                    @click="save(false)"
                    >保存草稿 / 停用</el-button
                >
                <el-button
                    type="primary"
                    :loading="saving"
                    :disabled="!form.name || !form.materialIds.length"
                    @click="save(true)"
                    >启用模板</el-button
                >
            </template>
        </el-dialog>
    </section>
</template>

<script setup>
import {computed, onMounted, ref} from 'vue';
import {isAuth} from '@/utils';
import http from '@/utils/httpRequest';
import ReferenceImageInput from './reference-image-input.vue';

const rows = ref([]);
const loading = ref(false);
const listError = ref('');
const error = ref('');
const visible = ref(false);
const saving = ref(false);
const active = ref(0);
const choices = ref([]);
const arrangement = ref([]);
const form = ref({materialIds: []});
const measurements = [
    ['target', '目标长度'],
    ['minimum', '最短成品'],
    ['maximum', '最长成品'],
    ['clasp', '扣件计长'],
    ['connection', '连接余量'],
    ['loss', '加工缩短'],
    ['tolerance', '允许误差'],
];
let choiceVersion = 0;
const selectedChoices = computed(() =>
    choices.value.filter((item) => form.value.materialIds.includes(item.id))
);

/** 调用实际模板接口, 保留服务端表单错误. */
async function request(path = '', method = 'get', value = {}) {
    const {data} = await http({
        url: '/custom/templates' + path,
        method,
        loading: false,
        showError: false,
        ...(method === 'get' ? {params: value} : {data: value}),
    });
    if (data?.code !== 0) {
        throw new Error(data?.msg || '模板操作失败');
    }
    return data.data;
}

/** 读取可管理的工作室模板. */
async function load() {
    loading.value = true;
    listError.value = '';
    try {
        rows.value = await request();
    } catch (failure) {
        listError.value = failure.response?.data?.msg || failure.message;
    } finally {
        loading.value = false;
    }
}

/** 搜索新材料时保留已选项及原有排列, 丢弃迟到的搜索响应. */
async function searchMaterials(query) {
    const version = ++choiceVersion;
    try {
        const result = await request('/materials', 'get', {search: query});
        if (version !== choiceVersion || !visible.value) {
            return;
        }
        const known = new Map(selectedChoices.value.map((row) => [row.id, row]));
        result.records.forEach((row) => known.set(row.id, row));
        choices.value = [...known.values()];
    } catch (failure) {
        if (version === choiceVersion) {
            error.value = failure.response?.data?.msg || failure.message;
        }
    }
}

/** 打开模板并把连续相同的实例归为一行, 展开时保留实际排列顺序. */
function open(row) {
    const rules = row?.rules || {};
    const preset = row?.preset || {};
    active.value = row?.id || 0;
    form.value = {
        name: row?.name || '',
        photo: row?.photo || '',
        labor: Number(row?.labor) || 0,
        separateClasp: row?.requiredTypes?.split(',').includes('clasp') ?? false,
        materialIds: [...(preset.materialIds || [])],
        target: row ? (preset.targetLengthMm ?? null) : 450,
        minimum: rules.minLengthMm ?? 450,
        maximum: rules.maxLengthMm ?? 450,
        clasp: rules.claspMm ?? 0,
        connection: rules.connectionMm ?? 0,
        loss: rules.lossMm ?? 0,
        tolerance: rules.toleranceMm ?? 0,
    };
    choices.value = preset.selectedMaterials || [];
    arrangement.value = [];
    for (const id of preset.arrangementMaterialIds || []) {
        if (arrangement.value.at(-1)?.id === id) {
            arrangement.value.at(-1).quantity++;
        } else {
            arrangement.value.push({id, quantity: 1});
        }
    }
    error.value = '';
    visible.value = true;
    searchMaterials('');
}

/** 从可选材料移除后, 不保留引用无效的排列项. */
function removeUnavailable() {
    arrangement.value = arrangement.value.filter((item) =>
        form.value.materialIds.includes(item.id)
    );
}

/** 调整实际排列顺序. */
function move(index, direction) {
    const [item] = arrangement.value.splice(index, 1);
    arrangement.value.splice(index + direction, 0, item);
}

/** 保存真实模板与排列, 失败保持原表单用于检查. */
async function save(enabled) {
    if (saving.value) return;
    if (active.value && (!form.value.materialIds.length || !arrangement.value.length)) {
        error.value = '请保留原有材料并设置完整排列后保存';
        return;
    }
    saving.value = true;
    error.value = '';
    try {
        const parts = arrangement.value.flatMap((item) =>
            Array.from({length: item.quantity}, () => item.id)
        );
        await request(active.value ? '/' + active.value : '', 'post', {
            ...form.value,
            enabled,
            arrangement: parts,
        });
        visible.value = false;
        await load();
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        saving.value = false;
    }
}

onMounted(load);
</script>

<style scoped>
.template-title,
.template-item,
.template-line {
    display: flex;
    align-items: center;
    gap: 10px;
}
.template-title {
    justify-content: space-between;
    margin-bottom: 20px;
}
.template-title h2 {
    margin: 0 0 8px;
    font-size: 22px;
}
.template-title p,
.template-item small {
    margin: 0;
    color: var(--el-text-color-secondary);
}
.template-item :deep(.el-image) {
    width: 54px;
    height: 54px;
    flex: none;
    border-radius: 6px;
}
.template-item small {
    display: block;
    margin-top: 4px;
}
.template-fields {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
    gap: 0 16px;
}
.template-arrangement {
    width: 100%;
}
.template-line {
    margin-bottom: 8px;
    flex-wrap: wrap;
}
.template-line :deep(.el-select) {
    flex: 1;
    min-width: 170px;
}
</style>
