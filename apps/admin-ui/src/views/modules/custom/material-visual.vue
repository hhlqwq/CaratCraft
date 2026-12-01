<template>
    <el-dialog
        v-model="visible"
        title="三维资源"
        class="studio-scroll-dialog"
        align-center
        width="min(760px, 94vw)"
        :before-close="closeDialog"
    >
        <p v-if="option">{{ option.name }} · {{ option.optionCode }}</p>
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <el-form v-loading="loading" label-width="112px" :disabled="saving">
            <el-form-item label="已有版本">
                <el-select
                    v-model="selectedVersion"
                    placeholder="暂无版本"
                    clearable
                    @change="applyVersion"
                >
                    <el-option
                        v-for="item in history"
                        :key="item.revision"
                        :value="item.revision"
                        :label="'第 ' + item.revision + ' 版'"
                    />
                </el-select>
            </el-form-item>
            <el-form-item label="外观模板">
                <el-select v-model="form.template" @change="model = null">
                    <el-option label="标准圆珠" value="ROUND" />
                    <el-option label="参数化椭球" value="ELLIPSOID" />
                    <el-option label="独立 GLB 模型" value="GLB" />
                </el-select>
            </el-form-item>
            <el-form-item v-if="form.template === 'GLB'" label="模型文件">
                <div class="visual-model">
                    <input
                        type="file"
                        accept=".glb"
                        aria-label="选择 GLB 文件"
                        @change="pickModel"
                    />
                    <span v-if="!model && previousModel"
                        >将复用第 {{ selectedVersion }} 版模型</span
                    >
                    <span v-else-if="!model">上传包含法线的静态 GLB 2 模型（最多 5 MB、12,000 个顶点）。预览采用这里填写的颜色与光泽。</span>
                    <span v-else>{{ model.name }}</span>
                </div>
            </el-form-item>
            <el-form-item label="外观颜色">
                <el-color-picker v-model="form.tint" aria-label="设置模型颜色" />
            </el-form-item>
            <el-form-item label="表面效果">
                <div class="visual-fields">
                    <label
                        >金属度
                        <el-input-number
                            v-model="form.metallic"
                            aria-label="金属度"
                            :min="0"
                            :max="1"
                            :step="0.05"
                    /></label>
                    <label
                        >粗糙度
                        <el-input-number
                            v-model="form.roughness"
                            aria-label="粗糙度"
                            :min="0"
                            :max="1"
                            :step="0.05"
                    /></label>
                </div>
            </el-form-item>
            <el-form-item label="三轴尺寸（mm）">
                <div class="visual-fields">
                    <label v-for="field in dimensions" :key="field.key">
                        {{ field.label }}
                        <el-input-number
                            v-model="form[field.key]"
                            :aria-label="field.label"
                            :min="0.001"
                            :max="3000"
                            :precision="3"
                            :controls="false"
                        />
                    </label>
                </div>
            </el-form-item>
            <el-form-item label="实物连接点">
                <div class="visual-connections">
                    <div
                        v-for="(point, index) in form.connections"
                        :key="index"
                        class="visual-point"
                    >
                        <el-input
                            v-model.trim="point.name"
                            :aria-label="'连接点 ' + (index + 1) + ' 名称'"
                            placeholder="连接点名称"
                            maxlength="24"
                        />
                        <label v-for="axis in axes" :key="axis">
                            {{ axis.toUpperCase() }}
                            <el-input-number
                                v-model="point[axis]"
                                :aria-label="axis.toUpperCase() + ' 坐标'"
                                :precision="3"
                                :controls="false"
                            />
                        </label>
                        <el-button
                            size="small"
                            link
                            type="danger"
                            @click="form.connections.splice(index, 1)"
                            >移除</el-button
                        >
                    </div>
                    <el-button
                        size="small"
                        :disabled="form.connections.length >= 8"
                        @click="addConnection"
                        >添加连接点</el-button
                    >
                </div>
            </el-form-item>
            <p class="visual-help">
                尺寸及坐标以毫米填写，坐标原点为模型中心。每次保存保留一个新版本。
            </p>
        </el-form>
        <template #footer>
            <el-button :disabled="saving" @click="visible = false">关闭</el-button>
            <el-button
                v-if="isAuth('custom:config:update')"
                type="primary"
                :loading="saving"
                :disabled="loading || !ready"
                @click="publish"
                >保存新版本</el-button
            >
        </template>
    </el-dialog>
</template>

<script>
/** 创建三维外观参数, 实测尺寸和坐标由操作人员提供. */
function initialForm() {
    return {
        template: 'ROUND',
        tint: '#EEE5D5',
        metallic: 0,
        roughness: 0.35,
        widthMm: null,
        heightMm: null,
        depthMm: null,
        connections: [],
    };
}

export default {
    /** 初始化当前材料的视觉版本和输入状态. */
    data() {
        return {
            visible: false,
            option: null,
            form: initialForm(),
            history: [],
            model: null,
            selectedVersion: null,
            ready: false,
            loading: false,
            saving: false,
            error: '',
            dimensions: [
                {key: 'widthMm', label: '宽'},
                {key: 'heightMm', label: '高'},
                {key: 'depthMm', label: '深'},
            ],
            axes: ['x', 'y', 'z'],
        };
    },
    computed: {
        /** 部件模型只能复用同材料已保存且包含文件的版本. */
        previousModel() {
            return this.history.find((item) => item.revision === this.selectedVersion)?.modelUrl;
        },
    },
    methods: {
        /** 从服务端获取版本列表, 防止切换材料后覆盖当前窗体. */
        async open(option) {
            this.option = option;
            this.visible = true;
            this.loading = true;
            this.ready = false;
            this.history = [];
            this.error = '';
            this.selectedVersion = null;
            this.applyVersion(null);
            try {
                const {data} = await this.$http({
                    url: '/custom/configuration/option/' + option.id + '/visual',
                    method: 'get',
                    showError: false,
                    loading: false,
                });
                if (this.option === option && this.visible) {
                    if (data?.code !== 0 || !Array.isArray(data.data)) {
                        throw new Error(data?.msg || '资源版本加载失败');
                    }
                    this.history = data.data;
                    this.selectedVersion = this.history[0]?.revision ?? null;
                    this.applyVersion(this.selectedVersion);
                    this.ready = true;
                }
            } catch (error) {
                if (this.option === option) {
                    this.error = error.message || '资源版本加载失败';
                }
            } finally {
                if (this.option === option) {
                    this.loading = false;
                }
            }
        },
        /** 复制已保存版本, 表单修改不会改变历史记录. */
        applyVersion(revision) {
            const item = this.history.find((row) => row.revision === revision);
            this.form = item ? JSON.parse(JSON.stringify(item.form)) : initialForm();
            this.model = null;
        },
        /** 仅接收有效扩展名和大小, 服务端继续验证实际容器. */
        pickModel(event) {
            const file = event.target.files?.[0];
            event.target.value = '';
            if (!file) {
                return;
            }
            if (!/\.glb$/i.test(file.name) || !file.size || file.size > 5 * 1024 * 1024) {
                this.error = '请选择 5 MB 以内的 GLB 文件';
                return;
            }
            this.model = file;
            this.error = '';
        },
        /** 添加未填写的制作连接点. */
        addConnection() {
            this.form.connections.push({name: '', x: null, y: null, z: null});
        },
        /** 更新资源时锁定窗体, 失败保留用户已填写的参数. */
        async publish() {
            if (!this.ready || this.saving) {
                return;
            }
            const option = this.option;
            this.saving = true;
            this.error = '';
            try {
                const form = {
                    ...this.form,
                    reuseRevision:
                        this.form.template === 'GLB' && !this.model && this.previousModel
                            ? this.selectedVersion
                            : null,
                };
                const body = new FormData();
                body.append('form', new Blob([JSON.stringify(form)], {type: 'application/json'}));
                if (this.model) {
                    body.append('model', this.model);
                }
                const {data} = await this.$http({
                    url: '/custom/configuration/option/' + option.id + '/visual',
                    method: 'post',
                    data: body,
                    headers: {'Content-Type': 'multipart/form-data'},
                    showError: false,
                    loading: false,
                });
                if (data?.code !== 0 || !data.data) {
                    throw new Error(data?.msg || '保存资源失败');
                }
                this.history = [data.data, ...this.history].slice(0, 20);
                this.selectedVersion = data.data.revision;
                this.applyVersion(this.selectedVersion);
                this.$message.success('已保存资源版本');
            } catch (error) {
                this.error = error.response?.data?.msg || error.message || '保存资源失败';
            } finally {
                this.saving = false;
            }
        },
        /** 保存请求结束前保持当前窗体和结果反馈. */
        closeDialog(done) {
            if (!this.saving) {
                done();
            }
        },
    },
};
</script>

<style scoped>
.visual-fields {
    display: flex;
    gap: 12px;
    flex-wrap: wrap;
}
.visual-fields label,
.visual-model,
.visual-connections {
    display: grid;
    gap: 8px;
}
.visual-point {
    display: grid;
    grid-template-columns: 1.4fr repeat(3, minmax(55px, 1fr)) auto;
    align-items: end;
    gap: 8px;
    margin-bottom: 8px;
}
.visual-point .el-input-number {
    width: 100%;
}
.visual-help {
    color: var(--studio-muted);
}
</style>
