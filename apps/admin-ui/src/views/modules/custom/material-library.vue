<template>
    <section class="material-library">
        <header class="library-title">
            <div>
                <h2>独立材料库</h2>
                <p>同一材料可以用在多种搭配，库存统一计算。</p>
            </div>
            <el-button v-if="isAuth('custom:config:update')" type="primary" @click="edit(null)"
                >新增材料</el-button
            >
        </header>
        <inline-reminder-toolbar :queue="reminders" :loading="loading" @reload="restart" />
        <div v-if="!reminders.active" class="library-tools">
            <el-radio-group v-model="type" @change="restart">
                <el-radio-button value="">全部</el-radio-button>
                <el-radio-button v-for="(label, key) in types" :key="key" :value="key">{{
                    label
                }}</el-radio-button>
            </el-radio-group>
            <el-input
                v-model.trim="search"
                maxlength="80"
                placeholder="搜索材料名称或编号"
                clearable
                @keyup.enter="restart"
                @clear="restart"
            />
            <el-button @click="restart">查询</el-button>
            <el-select v-model="enabledFilter" clearable placeholder="全部状态" aria-label="材料状态"
                style="width: 124px" :disabled="low || !!selectedMaterial" @change="restart">
                <el-option label="启用" :value="true" />
                <el-option label="停用" :value="false" />
            </el-select>
            <el-switch
                v-if="isAuth('custom:stock:update')"
                v-model="low"
                active-text="库存预警"
                @change="restart"
            />
        </div>
        <div v-if="isAuth('custom:config:update') && !selectedMaterial && !reminders.active" class="library-tools">
            <span>本页已选 {{ selectedRows.length }} 项</span>
            <el-button :disabled="!selectedRows.some((row) => !row.enabled) || loading || saving" @click="reviewBatch(true)">批量启用</el-button>
            <el-button :disabled="!selectedRows.some((row) => row.enabled) || loading || saving" @click="reviewBatch(false)">批量停用</el-button>
        </div>
        <div v-if="selectedMaterial && !reminders.active" class="library-tools">
            <el-tag>从库存提醒打开</el-tag>
            <el-button link @click="router.replace({name: route.name})">返回全部材料</el-button>
        </div>
        <el-alert v-if="loadError" type="error" :title="loadError" :closable="false" />
        <el-table v-loading="loading" :data="rows" empty-text="暂无符合条件的材料" row-key="id"
            @selection-change="selectedRows = $event">
            <inline-reminder-column :queue="reminders" :loading="loading" @reload="restart" />
            <el-table-column v-if="isAuth('custom:config:update') && !selectedMaterial && !reminders.active" type="selection" width="44" />
            <el-table-column label="材料" min-width="245">
                <template #default="{row}">
                    <div class="material-identity">
                        <el-image
                            v-if="row.displayPhoto"
                            :src="row.displayPhoto"
                            fit="contain"
                            :preview-src-list="[row.displayPhoto]"
                            preview-teleported
                        />
                        <div v-else class="no-photo">待上传</div>
                        <div>
                            <strong>{{ row.name }}</strong
                            ><small>{{ types[row.type] }} · {{ row.code }}</small>
                            <small v-if="row.displayPhoto">{{ photoLabel(row.displayPhoto) }}</small>
                        </div>
                    </div>
                </template>
            </el-table-column>
            <el-table-column label="规格材质" min-width="150">
                <template #default="{row}">{{ specs(row) }}</template>
            </el-table-column>
            <el-table-column label="参考单价" width="105">
                <template #default="{row}">¥ {{ quotedRate(row) }} / {{ units[row.type] }}</template>
            </el-table-column>
            <el-table-column label="可用库存" min-width="135">
                <template #default="{row}">
                    <strong>{{ quantityLabel(row.stock, row.type) }}</strong>
                    <el-tag
                        v-if="row.enabled && row.stock <= row.warning"
                        type="warning"
                        size="small"
                        >预警</el-tag
                    >
                </template>
            </el-table-column>
            <el-table-column label="状态" min-width="146">
                <template #default="{row}">
                    <el-tag :type="row.enabled ? 'success' : 'info'">{{
                        row.enabled ? '启用' : '停用'
                    }}</el-tag>
                </template>
            </el-table-column>
            <el-table-column label="操作" fixed="right" min-width="170">
                <template #default="{row}">
                    <el-button
                        v-if="isAuth('custom:config:update')"
                        type="primary"
                        link
                        @click="edit(row)"
                        >编辑</el-button
                    >
                    <el-button
                        v-if="isAuth('custom:stock:update')"
                        type="primary"
                        link
                        @click="stock(row)"
                        >出入库</el-button
                    >
                    <el-button link @click="history(row)">流水</el-button>
                </template>
            </el-table-column>
        </el-table>
        <el-pagination
            v-if="total > 20"
            v-model:current-page="page"
            :page-size="20"
            :total="total"
            layout="total, prev, pager, next"
            @current-change="load"
        />

        <el-dialog
            v-model="visible"
            :title="selected ? '编辑材料' : '新增材料'"
            width="min(730px, 95vw)"
            class="studio-scroll-dialog"
        >
            <el-alert v-if="error" type="error" :title="error" :closable="false" />
            <el-form label-position="top" :disabled="saving">
                <div class="material-fields">
                    <el-form-item label="材料名称" required
                        ><el-input v-model.trim="form.name" maxlength="128"
                    /></el-form-item>
                    <el-form-item label="材料分类" required>
                        <el-select
                            v-model="form.type"
                            :disabled="Boolean(selected)"
                            @change="form.physical = {}"
                        >
                            <el-option
                                v-for="(label, key) in types"
                                :key="key"
                                :label="label"
                                :value="key"
                            />
                        </el-select>
                    </el-form-item>
                </div>
                <el-form-item label="材料图片"
                    ><ReferenceImageInput v-model="form.photo" :preview="editingPhoto"
                /><small v-if="editingPhoto">{{ photoLabel(editingPhoto) }}</small></el-form-item>
                <div class="material-fields">
                    <el-form-item label="材质"
                        ><el-input v-model.trim="form.physical.material" maxlength="40"
                    /></el-form-item>
                    <el-form-item label="颜色"
                        ><el-input v-model.trim="form.physical.color" maxlength="40"
                    /></el-form-item>
                    <el-form-item v-if="form.type === 'pearl'" label="形状">
                        <el-select v-model="form.physical.shape" clearable>
                            <el-option
                                v-for="shape in shapes"
                                :key="shape"
                                :label="shape"
                                :value="shape"
                            />
                        </el-select>
                    </el-form-item>
                    <el-form-item v-if="form.type === 'pearl'" label="光泽">
                        <el-select v-model="form.physical.luster" clearable placeholder="未实测">
                            <el-option
                                v-for="label in ['极光', '强光', '中光', '弱光']"
                                :key="label"
                                :label="label"
                                :value="label"
                            />
                        </el-select>
                    </el-form-item>
                    <el-form-item v-if="form.type === 'chain'" label="链条样式">
                        <el-select v-model="form.physical.chainStyle" clearable
                            ><el-option label="O 字链" value="O字链" /><el-option
                                label="肖邦链"
                                value="肖邦链"
                        /></el-select>
                    </el-form-item>
                    <el-form-item v-if="form.type === 'accessory'" label="连接方式">
                        <el-select v-model="form.physical.lengthRole"
                            ><el-option label="穿串或隔珠" value="INLINE" /><el-option
                                label="吊挂扣头"
                                value="HANGING"
                        /></el-select>
                    </el-form-item>
                    <el-form-item
                        v-if="['accessory', 'chain'].includes(form.type)"
                        label="可用定位工艺"
                    >
                        <el-select v-model="form.physical.fixation" clearable
                            ><el-option label="定位珠" value="STOPPER" /><el-option
                                label="压扣"
                                value="CRIMP" /><el-option label="固定链节" value="FIXED_LINK"
                        /></el-select>
                    </el-form-item>
                    <el-form-item
                        v-for="[key, label] in dimensions"
                        :key="key"
                        :label="label + '（毫米）'"
                    >
                        <el-input-number
                            v-model="form.physical[key]"
                            :min="0.001"
                            :max="3000"
                            :precision="3"
                            :controls="false"
                        />
                    </el-form-item>
                    <el-form-item :label="'参考单价（元 / ' + units[form.type] + '）'"
                        ><money-input v-model="form.price" :min="0"
                    /></el-form-item>
                    <el-form-item :label="'库存预警（' + units[form.type] + '）'"
                        ><el-input-number v-model="form.warning" :min="0" :precision="form.type === 'wire' ? 3 : 0"
                    /></el-form-item>
                    <el-form-item label="可用于搭配"
                        ><el-switch v-model="form.enabled" active-text="启用"
                    /></el-form-item>
                </div>
                <p class="material-hint">珠孔和穿入端影响穿串搭配。请按实测填写，待核实的材料可先停用。</p>
                <el-button v-if="previewInput" @click="visualPreview = previewInput">查看三维外观</el-button>
            </el-form>
            <template #footer
                ><el-button @click="visible = false">取消</el-button
                ><el-button type="primary" :loading="saving" :disabled="!form.name" @click="save"
                    >保存材料</el-button
                ></template
            >
        </el-dialog>

        <el-dialog v-model="batchVisible" :title="batchEnabled ? '核对批量启用' : '核对批量停用'" width="min(520px, 94vw)"
            :close-on-click-modal="!saving">
            <p v-if="batchEnabled">将逐项检查图片、实测规格和可用库存。任何一项未满足条件时，整批保留原状态。</p>
            <p v-else>停用后，这些材料不再供顾客新选用。历史作品、库存和流水继续保留。</p>
            <el-alert v-if="error" :title="error" type="error" :closable="false" />
            <ul class="batch-materials"><li v-for="row in batchRows" :key="row.id">{{ row.name }}</li></ul>
            <template #footer>
                <el-button :disabled="saving" @click="batchVisible = false">取消</el-button>
                <el-button type="primary" :loading="saving" @click="saveBatch">确认{{ batchEnabled ? '启用' : '停用' }} {{ batchRows.length }} 项</el-button>
            </template>
        </el-dialog>

        <el-dialog :model-value="!!visualPreview" title="材料三维外观" width="min(620px, 94vw)"
            append-to-body @close="visualPreview = null">
            <p class="material-hint">根据已填写的尺寸和外观生成，用于核对设置。实物以材料照片及实测为准。</p>
            <RequestJewelPreview v-if="visualPreview" :material="visualPreview" />
        </el-dialog>

        <el-dialog v-model="stockVisible" title="调整库存" width="min(500px, 92vw)">
            <el-alert v-if="error" :title="error" type="error" :closable="false" />
            <el-form label-position="top">
                <el-form-item v-if="selected?.type === 'wire'" :label="selected.name">
                    <el-radio-group v-model="adjustment.mode">
                        <el-radio-button value="balance">调整库存</el-radio-button>
                        <el-radio-button value="roll">按卷入库</el-radio-button>
                    </el-radio-group>
                </el-form-item>
                <el-form-item v-if="adjustment.mode === 'balance'" :label="'目标库存（' + units[selected?.type] + '）'">
                    <el-input-number
                        v-model="adjustment.stock"
                        :min="0"
                        :precision="selected?.type === 'wire' ? 3 : 0"
                    />
                </el-form-item>
                <template v-if="adjustment.mode === 'roll'">
                    <el-form-item label="入库卷数（卷）"><el-input-number v-model="adjustment.rolls" :min="1" :precision="0" /></el-form-item>
                    <el-form-item label="每卷长度（米）"><el-input-number v-model="adjustment.meters" :min="0.001" :precision="3" /></el-form-item>
                </template>
                <el-descriptions v-if="selected" :column="3" direction="vertical" border class="stock-summary">
                    <el-descriptions-item label="原库存">{{ quantityLabel(adjustment.expected, selected.type) }}</el-descriptions-item>
                    <el-descriptions-item label="本次变动">
                        <span v-if="Number.isSafeInteger(adjustedStock)" :class="deltaTone(adjustedStock - adjustment.expected)">
                            {{ signedQuantity(adjustedStock - adjustment.expected, selected.type) }}
                        </span>
                        <span v-else>—</span>
                    </el-descriptions-item>
                    <el-descriptions-item label="变动后库存">
                        {{ Number.isSafeInteger(adjustedStock) ? quantityLabel(adjustedStock, selected.type) : '—' }}
                    </el-descriptions-item>
                </el-descriptions>
                <el-form-item label="调整原因" required
                    ><el-input
                        v-model.trim="adjustment.reason"
                        maxlength="160"
                        placeholder="例如补货、制作领用或盘点" /></el-form-item
            ></el-form>
            <template #footer
                ><el-button @click="stockVisible = false">取消</el-button
                ><el-button
                    type="primary"
                    :loading="saving"
                    :disabled="!adjustment.reason || !Number.isSafeInteger(adjustedStock)"
                    @click="saveStock"
                    >登记变动</el-button
                ></template
            >
        </el-dialog>
        <el-dialog v-model="historyVisible" title="库存流水" width="min(720px, 94vw)">
            <el-alert v-if="error" :title="error" type="error" :closable="false" />
            <el-table :data="movements" empty-text="暂无库存变动"
                ><el-table-column prop="time" label="时间" min-width="155" />
                <el-table-column label="变动" width="110"><template #default="{row}">
                    <span :class="deltaTone(row.delta)">{{ signedQuantity(row.delta, historyType) }}</span>
                </template></el-table-column>
                <el-table-column label="变动后库存" width="124"><template #default="{row}">{{ quantityLabel(row.balance, historyType) }}</template></el-table-column>
                <el-table-column
                    prop="operator"
                    label="操作人"
                    min-width="90" /><el-table-column prop="reason" label="原因" min-width="170"
            /></el-table>
        </el-dialog>
    </section>
</template>

<script setup>
import InlineReminderToolbar from '@/views/common/inline-reminder-toolbar.vue';
import InlineReminderColumn from '@/views/common/inline-reminder-column.vue';
import {useReminderQueue} from '@/utils/reminder-queue';
import {computed, onMounted, ref, watch} from 'vue';
import {useRoute, useRouter} from 'vue-router';
import http from '@/utils/httpRequest';
import {notifyDashboardChange} from '@/utils/dashboard-summary';
import {isAuth} from '@/utils';
import ReferenceImageInput from './reference-image-input.vue';
import RequestJewelPreview from './request-jewel-preview.vue';
import materialPhotos from 'jewelry:photo-kind';

const types = {pearl: '珍珠', wire: '钢丝与可裁剪线材', chain: '固定规格链条', accessory: '配饰', clasp: '尾扣'};
const units = {pearl: '颗', wire: '米', chain: '条', accessory: '件', clasp: '件'};
const historyType = ref('');

/** 余额和流水按经营单位显示, 存储计量保持毫米. */
function quantityLabel(value, type) {
    return (type === 'wire' ? Number(value) / 1000 : value) + ' ' + (units[type] || '');
}

/** 同时用符号和颜色区分增减. */
function signedQuantity(value, type) {
    return (value > 0 ? '+' : '') + quantityLabel(value, type);
}

/** 负数强调出库, 正数强调入库. */
function deltaTone(value) {
    return value > 0 ? 'stock-in' : value < 0 ? 'stock-out' : '';
}

/** 既有元/毫米单价按等值换算为元/米. */
function quotedRate(row) {
    return (row.type === 'wire' ? Number(row.price) * 1000 : Number(row.price)).toFixed(2);
}
const shapes = ['正圆', '圆', '近圆', '米珠', '水滴', '扁圆', '巴洛克'];
const physicalKeys = [
    'material',
    'color',
    'shape',
    'luster',
    'chainStyle',
    'lengthRole',
    'fixation',
    'diameterMm',
    'axialMm',
    'holeDiameterMm',
    'wireDiameterMm',
    'minUseLengthMm',
    'maxUseLengthMm',
    'lengthMm',
    'widthOfChainMm',
    'endDiameterMm',
    'mountSpanMm',
    'hangerPinDiameterMm',
    'spanMm',
    'dropMm',
];
const route = useRoute();
const reminders = useReminderQueue('stock');
const router = useRouter();
const selectedMaterial = computed(() => /^[1-9]\d*$/.test(String(route.query.id || '')) ? route.query.id : undefined);
const rows = ref([]);
const total = ref(0);
const page = ref(1);
const type = ref('');
const enabledFilter = ref('');
const search = ref('');
const low = ref(route.query.todo === 'stockOut');
const loading = ref(false);
const loadError = ref('');
const error = ref('');
const saving = ref(false);
const selectedRows = ref([]);
const batchRows = ref([]);
const batchEnabled = ref(false);
const batchVisible = ref(false);
const visible = ref(false);
const stockVisible = ref(false);
const historyVisible = ref(false);
const form = ref({physical: {}});
const visualPreview = ref(null);
const previewInput = computed(() => {
    const {type, name, physical} = form.value;
    const size = {
        pearl: physical.diameterMm,
        wire: physical.wireDiameterMm && physical.minUseLengthMm,
        chain: physical.lengthMm,
        accessory: physical.spanMm || physical.mountSpanMm,
        clasp: physical.spanMm,
    }[type];
    if (!(Number(size) > 0)) return null;
    return {option: {
        id: 1,
        name,
        componentType: type === 'wire' ? 'chain' : type,
        materialParams: JSON.stringify(type === 'wire' ? {...physical, carrierKind: 'WIRE'} : physical),
    }, wireLengthMm: type === 'wire' ? size : undefined};
});
const selected = ref(null);
const editingPhoto = computed(() => materialPhotos.materialPartPhoto(selected.value?.code, form.value.photo));
const adjustment = ref({});
const adjustedStock = computed(() => {
    const {expected, stock, mode, rolls, meters} = adjustment.value;
    if (mode === 'roll') {
        if (!Number.isFinite(meters) || meters < 0.001 || !Number.isSafeInteger(rolls) || rolls < 1) return NaN;
        return expected + rolls * Math.round(meters * 1000);
    }
    if (!Number.isFinite(stock) || stock < 0) return NaN;
    return selected.value?.type === 'wire' ? Math.round(stock * 1000) : stock;
});
const movements = ref([]);
let generation = 0;
const dimensions = computed(
    () =>
        ({
            pearl: [
                ['diameterMm', '直径'],
                ['axialMm', '轴向占长'],
                ['holeDiameterMm', '珠孔内径'],
            ],
            wire: [
                ['wireDiameterMm', '钢丝直径'],
                ['minUseLengthMm', '最短可裁'],
                ['maxUseLengthMm', '最长可裁'],
            ],
            chain: [
                ['lengthMm', '链身长度'],
                ['widthOfChainMm', '链身宽度'],
                ['endDiameterMm', '穿入端直径'],
            ],
            accessory:
                form.value.physical.lengthRole === 'HANGING'
                    ? [
                          ['mountSpanMm', '连接宽度'],
                          ['hangerPinDiameterMm', '连接针直径'],
                          ['dropMm', '吊挂长度'],
                      ]
                    : [
                          ['spanMm', '占长'],
                          ['holeDiameterMm', '内孔'],
                      ],
            clasp: [['spanMm', '扣件占长']],
        })[form.value.type] || []
);

/** 只给仓库中明确登记的参考图标注来源类型. */
function photoLabel(photo) {
    return materialPhotos.materialPhotoKind(photo) || '店铺图片';
}

/** 材料接口沿用现有认证和错误响应. */
async function request(path = '', method = 'get', payload = {}) {
    const {data} = await http({
        url: '/custom/materials' + path,
        method,
        loading: false,
        showError: false,
        ...(method === 'get' ? {params: payload} : {data: payload}),
    });
    if (data?.code !== 0) {
        throw new Error(data?.msg || '无法读取材料');
    }
    return data.data;
}

/** 分页读取真实材料与余额, 搜索切换不会接收已过期响应. */
async function load() {
    const attempt = ++generation;
    loading.value = true;
    loadError.value = '';
    try {
        const result = await reminders.read(page.value, 20, (paging) => request('', 'get',
            paging.reminderIds ? paging : {
                ...paging, type:type.value, search:search.value, low:low.value && !selectedMaterial.value,
                enabled:typeof enabledFilter.value === 'boolean' ? enabledFilter.value : undefined,
                materialId:selectedMaterial.value,
            }));
        if (attempt === generation) {
            rows.value = result.records.map((row) => ({
                ...row, displayPhoto: materialPhotos.materialPartPhoto(row.code, row.photo),
            }));
            total.value = result.total;
        }
    } catch (failure) {
        if (attempt === generation) {
            loadError.value = failure.response?.data?.msg || failure.message;
        }
    } finally {
        if (attempt === generation) {
            loading.value = false;
        }
    }
}

/** 查询或分类变化回到第一页. */
function restart() {
    page.value = 1;
    return load();
}

/** 冻结本页已选且需要变更的材料, 便于核对影响范围. */
function reviewBatch(enabled) {
    batchRows.value = selectedRows.value.filter((row) => row.enabled !== enabled);
    if (!batchRows.value.length) return;
    error.value = '';
    batchEnabled.value = enabled;
    batchVisible.value = true;
}

/** 只提交编号和修订, 由服务端一次性验证并更新状态. */
function saveBatch() {
    return write('/status', {
        enabled: batchEnabled.value,
        targets: batchRows.value.map(({id, revision}) => ({id, revision})),
    }, batchVisible);
}

/** 展示已经登记的物理规格, 保留未知状态. */
function specs(row) {
    const p = row.physical;
    const length = p.diameterMm || p.wireDiameterMm || p.lengthMm || p.spanMm || p.mountSpanMm;
    return (
        [p.material, p.shape, length ? `${length} mm` : '', p.color].filter(Boolean).join(' · ') ||
        '待补实测资料'
    );
}

/** 表单只接收已定义的工艺字段, 样例的来源标志不由前端写入. */
function edit(row) {
    selected.value = row;
    error.value = '';
    form.value = row
        ? {
              ...row,
              price: Number(quotedRate(row)),
              warning: row.type === 'wire' ? row.warning / 1000 : row.warning,
              physical: Object.fromEntries(
                  physicalKeys
                      .filter((key) => row.physical[key] != null)
                      .map((key) => [key, row.physical[key]])
              ),
          }
        : {
              name: '',
              type: type.value || 'pearl',
              price: 0,
              photo: '',
              physical: {},
              enabled: false,
              warning: 0,
              revision: 0,
          };
    visible.value = true;
}

/** 保存验证失败不清空表单. */
async function save() {
    const {type, name, price, photo, physical, warning, enabled, revision} = form.value;
    if (!Number.isFinite(price) || !Number.isFinite(warning)) {
        error.value = '请填写有效单价和库存预警';
        return;
    }
    await write(
        selected.value ? '/' + selected.value.id : '',
        {type, name, price: type === 'wire' ? Number((price / 1000).toFixed(5)) : price,
            photo, physical, warning: type === 'wire' ? Math.round(warning * 1000) : warning, enabled, revision},
        visible
    );
}

/** 库存登记保留此次读取的实际余额, 防止覆盖其他操作. */
function stock(row) {
    selected.value = row;
    adjustment.value = {expected: row.stock, stock: row.type === 'wire' ? row.stock / 1000 : row.stock,
        reason: '', mode: 'balance', rolls: 1, meters: undefined};
    error.value = '';
    stockVisible.value = true;
}

/** 保存实际出入库变动. */
async function saveStock() {
    const {expected, reason} = adjustment.value;
    const quantity = adjustedStock.value;
    if (!Number.isSafeInteger(quantity) || quantity < 0) {
        error.value = '请填写有效库存或入库卷数及每卷长度';
        return;
    }
    await write('/' + selected.value.id + '/stock', {expected, stock: quantity, reason}, stockVisible);
}

/** 同时保护重复提交和可恢复的表单状态. */
async function write(path, payload, dialog) {
    if (saving.value) {
        return;
    }
    saving.value = true;
    error.value = '';
    try {
        await request(path, 'post', payload);
        notifyDashboardChange();
        dialog.value = false;
        await load();
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    } finally {
        saving.value = false;
    }
}

/** 读取当前材料独立的库存流水. */
async function history(row) {
    historyType.value = row.type;
    movements.value = [];
    error.value = '';
    historyVisible.value = true;
    try {
        movements.value = await request('/' + row.id + '/history');
    } catch (failure) {
        error.value = failure.response?.data?.msg || failure.message;
    }
}

onMounted(load);
watch(() => [route.query.todo, route.query.id], () => {
    low.value = route.query.todo === 'stockOut';
    type.value = '';
    search.value = '';
    restart();
});
</script>

<style scoped>
.material-hint { color: var(--el-text-color-secondary); }
.batch-materials { max-height: 42dvh; overflow: auto; padding-inline-start: 24px; }
.stock-summary { margin-bottom: 16px; }
.stock-in { color: #27654f; font-weight: 650; }
.stock-out { color: #ae3d39; font-weight: 650; }
.library-title,
.library-tools,
.material-identity {
    display: flex;
    align-items: center;
    gap: 12px;
}
.library-title {
    justify-content: space-between;
    margin-bottom: 20px;
}
.library-title h2 {
    margin: 0 0 8px;
    font-size: 22px;
}
.library-title p,
.material-identity small {
    color: var(--el-text-color-secondary);
    margin: 0;
}
.library-tools {
    flex-wrap: wrap;
    margin-bottom: 16px;
}
.library-tools :deep(.el-input) {
    width: 220px;
}
.material-identity :deep(.el-image),
.no-photo {
    width: 54px;
    height: 54px;
    flex: none;
    border-radius: 6px;
}
.no-photo {
    display: grid;
    place-items: center;
    background: #f2f1ee;
    color: #63736c;
    font-size: 12px;
}
.material-identity small {
    display: block;
    margin-top: 4px;
    white-space: nowrap;
}
.material-fields {
    display: grid;
    grid-template-columns: repeat(auto-fit, minmax(190px, 1fr));
    column-gap: 16px;
}
</style>
