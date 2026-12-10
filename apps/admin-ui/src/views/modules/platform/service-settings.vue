<template>
    <main class="platform-console environment-settings" v-loading="loading">
        <div class="platform-toolbar">
            <span class="platform-muted">先保存并核对，再确认生效。</span>
            <el-button @click="load">刷新状态</el-button>
        </div>
        <el-alert v-if="error" :title="error" type="error" :closable="false" />
        <template v-if="data">
            <el-alert v-if="!data.encryptionReady" title="私有加密根密钥未就绪" type="warning"
                description="当前只能查看。请由部署人员核对私密目录和独立根密钥，再返回保存。"
                :closable="false" />
            <section class="platform-panel">
                <div class="platform-section-heading"><h2>启动层</h2></div>
                <div class="platform-service-grid">
                    <div v-for="item in startup" :key="item.key" class="platform-service">
                        <span>{{ item.label }}</span>
                        <span class="config-status" :class="data.bootstrap[item.key] ? 'config-ready' : 'config-attention'">
                            {{ data.bootstrap[item.key] ? '配置已提供' : '未确认' }}
                        </span>
                    </div>
                </div>
                <p class="platform-muted">数据库、Redis、会话、Docker 与发行签名由部署环境管理。</p>
            </section>
            <section class="platform-panel">
                <el-tabs v-model="selected" @tab-change="fillForm">
                    <el-tab-pane v-for="item in definitions" :key="item.key" :label="item.name" :name="item.key" />
                </el-tabs>
                <template v-if="state">
                    <div class="platform-section-heading">
                        <h2>{{ definition.name }}</h2>
                        <span class="config-status" :class="statusTone">{{ statusLabel }}</span>
                    </div>
                    <p class="platform-muted">
                        {{ state.activeRevision ? '当前配置版本 ' + state.activeRevision : '当前使用部署或历史配置' }}
                        <template v-if="state.appliedAt"> · 生效 {{ time(state.appliedAt) }}</template>
                    </p>
                    <p v-if="definition.note" class="platform-muted">{{ definition.note }}</p>
                    <el-descriptions v-if="selected === 'miniapp' && data.miniappPhone" title="手机号授权诊断"
                                     :column="1" size="small" border>
                        <el-descriptions-item label="最近结果">{{ phoneDiagnosis }}</el-descriptions-item>
                        <el-descriptions-item v-if="data.miniappPhone.time" label="时间与配置版本">
                            {{ time(data.miniappPhone.time) }} · {{ data.miniappPhone.revision }}
                        </el-descriptions-item>
                        <el-descriptions-item v-if="data.miniappPhone.wechatCode" label="微信错误码">{{ data.miniappPhone.wechatCode }}</el-descriptions-item>
                        <el-descriptions-item label="核对方式">确认开发者工具及真机属于生效 AppID，在微信公众平台核对主体认证、手机号能力、可用额度及隐私声明，再用真机授权。</el-descriptions-item>
                    </el-descriptions>
                    <el-collapse v-if="selected === 'addresses'" class="environment-commands">
                        <el-collapse-item title="重新生成和切换小程序地址">
                            <p>把下载文件保存为 <code>deploy/private/miniapp-release-profile.json</code>。在项目根目录执行相应命令，再在微信开发者工具重新编译。</p>
                            <dl>
                                <dt>按当前部署配置生成</dt>
                                <dd><code>bash deploy/scripts/dev.sh miniapp</code></dd>
                                <dd><code>.\deploy\scripts\dev.ps1 -Action miniapp</code></dd>
                                <dt>模拟器切回本机</dt>
                                <dd><code>bash deploy/scripts/dev.sh miniapp --loopback</code></dd>
                                <dd><code>.\deploy\scripts\dev.ps1 -Action miniapp -MiniappNetwork loopback</code></dd>
                                <dt>真机调试或切换 Wi-Fi 后</dt>
                                <dd><code>bash deploy/scripts/dev.sh miniapp --lan</code></dd>
                                <dd><code>.\deploy\scripts\dev.ps1 -Action miniapp -MiniappNetwork lan</code></dd>
                            </dl>
                            <p>本机和局域网切换只影响开发版。体验版和正式版须使用各自的 HTTPS 合法域名，重新上传后才会使用新地址。</p>
                        </el-collapse-item>
                    </el-collapse>
                    <el-alert v-if="state.configurationIssues.length" type="warning" :closable="false"
                        :title="state.configurationIssues.join('；')" />
                    <el-form label-position="top" class="environment-form" @submit.prevent>
                        <el-form-item v-for="field in definition.fields" :key="field.key" :label="field.label">
                            <el-switch v-if="field.toggle" v-model="form[field.key]" :disabled="busy" />
                            <template v-else-if="field.file">
                                <input :key="fileInputKey" type="file" accept=".pem,.crt,.cer"
                                    :disabled="busy" :aria-label="field.label"
                                    @change="readPem(field.key, $event)" />
                                <span class="platform-muted">{{ filenames[field.key] || secretHint(field.key) }}</span>
                            </template>
                            <el-select v-else-if="field.options" v-model="form[field.key]" :disabled="busy">
                                <el-option v-for="option in field.options" :key="option.value" :value="option.value" :label="option.label" />
                            </el-select>
                            <el-input v-else v-model="form[field.key]" :disabled="busy"
                                :type="field.secret ? 'password' : 'text'"
                                :placeholder="field.secret ? secretHint(field.key) : ''"
                                :autocomplete="field.secret ? 'new-password' : 'off'" maxlength="512" />
                            <small v-if="!field.file && state.pending" class="environment-active">
                                生效值 {{ field.secret ? state.active[field.key] ? '已设置' : '未设置' : activeLabel(field) }}
                            </small>
                        </el-form-item>
                    </el-form>
                    <div class="studio-form-actions environment-actions">
                        <el-button v-if="selected === 'addresses'" :disabled="!canExportAddresses || busy"
                            @click="exportAddresses">下载生效地址</el-button>
                        <el-button type="primary" :disabled="!data.encryptionReady || busy" @click="save">保存并校验</el-button>
                        <el-button :disabled="!data.encryptionReady || !state.pending || !!state.configurationIssues.length || busy" @click="apply(false)">确认生效</el-button>
                        <el-button v-if="state.rollbackAvailable" :disabled="!data.encryptionReady || busy" @click="apply(true)">回退上一版本</el-button>
                    </div>
                </template>
            </section>
        </template>
    </main>
</template>

<script setup>
import {computed, onMounted, ref} from 'vue';
import {ElMessage, ElMessageBox} from 'element-plus';
import {platformRequest, time} from '@/utils/platform-console';

const definitions = [
    {key: 'commerce', name: '经营模式', note: '模式适用于新的结算。联系确认仅收集购买需求，已产生的订单沿用原流程。', fields: [
        {key: 'mode', label: '新购买的处理方式', options: [
            {label: '商家联系确认', value: 'CONTACT'}, {label: '微信在线支付', value: 'ONLINE'},
        ]},
    ]},
    {key: 'miniapp', name: '微信小程序', fields: [
        {key: 'appid', label: 'AppID'}, {key: 'secret', label: 'AppSecret', secret: true},
        {key: 'token', label: '消息 Token（可选）', secret: true},
        {key: 'aesKey', label: '消息 EncodingAESKey（可选）', secret: true},
    ]},
    {key: 'wechat-pay', name: '微信支付', note: '请使用同一小程序对应的商户。证书只用于私有配置。回调域名、平台白名单和实际交易另行验收。', fields: [
        {key: 'appid', label: '支付 AppID'}, {key: 'mchId', label: '商户号'},
        {key: 'merchantSerialNumber', label: '商户证书序列号'},
        {key: 'publicKeyId', label: '微信支付公钥 ID'}, {key: 'notifyUrl', label: 'HTTPS 回调地址'},
        {key: 'apiV3Key', label: 'APIv3 密钥', secret: true},
        {key: 'certificate', label: '商户证书', file: true, secret: true},
        {key: 'privateKey', label: '商户配套私钥（PKCS#8 PEM）', file: true, secret: true},
        {key: 'publicKey', label: '微信支付公钥', file: true, secret: true},
    ]},
    {key: 'wechat-mp', name: '微信公众号', fields: [
        {key: 'appid', label: '公众号 AppID'}, {key: 'secret', label: 'AppSecret', secret: true},
        {key: 'token', label: '消息 Token（可选）', secret: true},
        {key: 'aesKey', label: '消息 EncodingAESKey（可选）', secret: true},
    ]},
    {key: 'sms', name: '短信', fields: [
        {key: 'enabled', label: '启用短信', toggle: true},
        {key: 'recoveryEnabled', label: '允许员工使用短信找回', toggle: true},
        {key: 'type', label: '提供方', options: [{label: '腾讯云', value: '1'}, {label: '阿里云', value: '2'}]},
        {key: 'sign', label: '短信签名'}, {key: 'appid', label: '腾讯云应用 ID'},
        {key: 'appkey', label: '腾讯云应用密钥', secret: true}, {key: 'templateId', label: '腾讯云模板 ID'},
        {key: 'accessKeyId', label: '阿里云访问标识', secret: true}, {key: 'accessSecret', label: '阿里云访问密钥', secret: true},
        {key: 'templateCode', label: '阿里云模板编号'},
    ]},
    {key: 'email', name: '邮件', fields: [
        {key: 'enabled', label: '启用邮件及员工邮箱找回', toggle: true},
        {key: 'host', label: 'SMTP 主机'}, {key: 'port', label: 'SMTP 端口'},
        {key: 'username', label: '发件邮箱'}, {key: 'password', label: 'SMTP 密码', secret: true},
        {key: 'startTls', label: '启用 STARTTLS', toggle: true},
    ]},
    {key: 'addresses', name: '小程序地址', note: '保存并确认生效后，下载地址文件生成小程序编译配置。', fields: [
        {key: 'local', label: '本地 API 来源'}, {key: 'lan', label: '局域网 API 来源'},
        {key: 'trial', label: '体验版 HTTPS 来源'}, {key: 'release', label: '正式版 HTTPS 来源'},
    ]},
    {key: 'workspace', name: '默认工作室', note: '填写已启用的工作室编码。已有业务归属不随本配置迁移。', fields: [
        {key: 'organization', label: '工作室编码'},
    ]},
];
const startup = [
    {key: 'mysql', label: 'MySQL'},
    {key: 'redis', label: 'Redis'},
    {key: 'jwt', label: '登录会话'},
    {key: 'serviceEncryption', label: '私有配置加密'},
];
const data = ref(null);
const selected = ref('miniapp');
const form = ref({});
const filenames = ref({});
const fileInputKey = ref(0);
const loading = ref(false);
const busy = ref(false);
const error = ref('');
const definition = computed(() => definitions.find(({key}) => key === selected.value));
const state = computed(() => data.value?.channels[selected.value]);
const phoneDiagnosis = computed(() => {
    const observed = data.value?.miniappPhone || {};
    if (observed.time && (observed.revision >= 0 && observed.revision !== state.value?.activeRevision)) return '观测来自上一配置版本，当前能力待验证';
    return ({VERIFIED: '最近一次真实微信授权成功', CONFIGURATION: '微信服务配置异常',
        APP_ID_MISMATCH: '编译 AppID 与生效配置不一致', CODE_INVALID: '授权凭据无效或已使用',
        PERMISSION: '微信权限或额度不可用', WECHAT_ERROR: '微信接口返回异常', NUMBER_UNSUPPORTED: '号码不在支持范围',
        STORAGE_ERROR: '授权凭据存储失败', UNAVAILABLE: '诊断存储不可读', UNOBSERVED: '尚无服务端授权记录'}[observed.outcome]) || '待核验';
});
/** 只有实际生效的非空地址可用于生成编译配置. */
const canExportAddresses = computed(() => selected.value === 'addresses' && state.value?.activeRevision > 0
    && state.value.status !== 'ERROR' && Object.values(state.value.active).some(Boolean));
/** 以渠道真实状态区分本地通过、待生效与外部待验证. */
const statusLabel = computed(() => state.value.pending ? '已保存待生效' : ({
    DISABLED: '可选服务未启用', LOCAL_READY: '本地校验通过',
    PENDING_EXTERNAL: '本地配置齐全，外部待验证', ERROR: '配置异常',
}[state.value.status] || '待补齐'));
/** 给未就绪状态提供可辨认的色彩与文字组合. */
const statusTone = computed(() => {
    if (state.value.pending) return 'config-attention';
    if (state.value.status === 'LOCAL_READY') return 'config-ready';
    return state.value.status === 'DISABLED' ? '' : 'config-attention';
});

/** 重新读取脱敏记录后丢弃本地已使用的文件和秘密字段。 */
function fillForm() {
    const saved = state.value?.saved || {};
    filenames.value = {};
    fileInputKey.value++;
    form.value = Object.fromEntries(definition.value.fields.map((field) => [
        field.key, field.secret ? '' : field.toggle ? saved[field.key] === 'true' : saved[field.key] || '',
    ]));
}

/** 下载固定字段的生效地址, 排除未生效草稿和其他渠道数据. */
function exportAddresses() {
    if (!canExportAddresses.value) return;
    const {active, activeRevision} = state.value;
    const profile = {
        schemaVersion: 1,
        revision: activeRevision,
        origins: {local: active.local, lan: active.lan, trial: active.trial, release: active.release},
    };
    const url = URL.createObjectURL(new Blob([JSON.stringify(profile, null, 4) + '\n'], {type: 'application/json'}));
    const link = document.createElement('a');
    link.href = url;
    link.download = 'miniapp-release-profile.json';
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/** 读取固定渠道状态。 */
async function load() {
    loading.value = true;
    error.value = '';
    try {
        data.value = await platformRequest('service-settings');
        fillForm();
    } catch (failure) {
        error.value = failure.message;
    } finally {
        loading.value = false;
    }
}

/** 回显密钥状态时不展示长度、截断值或文件内容。 */
function secretHint(key) {
    return state.value?.saved[key] ? '已设置，留空保留' : '尚未设置';
}

/** 用人可读状态反馈当前生效的开关与提供方。 */
function activeLabel(field) {
    const value = state.value.active[field.key];
    if (field.toggle) return value === 'true' ? '启用' : '停用';
    return field.options?.find((option) => option.value === value)?.label || value || '未设置';
}

/** 证书直接进入仅写字段, 不进入公共文件上传和缓存。 */
async function readPem(key, event) {
    const [file] = event.target.files || [];
    if (!file) return;
    const editing = selected.value;
    if (file.size > 12288 || !/\.(pem|cer|crt)$/i.test(file.name)) {
        event.target.value = '';
        ElMessage.error('请选择不超过 12 KB 的 PEM 证书或密钥');
        return;
    }
    try {
        const content = await file.text();
        if (selected.value !== editing) return;
        if (!content.startsWith('-----BEGIN ')) throw new Error('文件不是 PEM 文本');
        form.value[key] = content;
        filenames.value[key] = '已选文件，保存时写入';
    } catch (failure) {
        event.target.value = '';
        ElMessage.error(failure.message);
    }
}

/** 保存读取到的版本, 避免覆盖另一个超管操作中的更改。 */
async function save() {
    if (busy.value || !state.value) return;
    busy.value = true;
    try {
        const result = await platformRequest('service-settings/save', {
            channel: selected.value, revision: state.value.revision,
            fields: Object.fromEntries(Object.entries(form.value).map(([key, value]) => [key, String(value)])),
        });
        await load();
        ElMessage[result.issues.length ? 'warning' : 'success'](
            result.issues.length ? '已保存，请补齐提示项目' : '已保存并通过本地检查，等待生效'
        );
    } catch (failure) {
        ElMessage.error(failure.message);
    } finally {
        busy.value = false;
    }
}

/** 确认影响范围后生效或回退, 刷新运行配置与待验状态。 */
async function apply(rollback) {
    if (busy.value || !state.value) return;
    const channel = selected.value;
    const revision = state.value.revision;
    busy.value = true;
    try {
        await ElMessageBox.confirm(
            (rollback ? '回退' : '生效') + definition.value.name + '会影响该渠道的后续请求。确认继续？',
            '确认服务配置变更'
        );
        await platformRequest('service-settings/apply', {channel, revision, rollback, confirmed: true});
        await load();
        ElMessage.success('运行配置已更新，外部渠道仍待验证');
    } catch (failure) {
        if (failure !== 'cancel' && failure !== 'close') ElMessage.error(failure.message);
    } finally {
        busy.value = false;
    }
}

onMounted(load);
</script>

<style scoped>
.config-status {
    background: #e9efec;
    border-radius: 4px;
    color: #344c42;
    font-size: 12px;
    line-height: 1.45;
    padding: 4px 8px;
    white-space: nowrap;
}
.config-ready {
    background: #dcece4;
    color: #205343;
}
.config-attention {
    background: #fbf0dd;
    color: #714917;
}
.environment-actions {
    flex-wrap: wrap;
    gap: 10px;
}
.environment-actions :deep(.el-button) {
    margin: 0;
}
.environment-form {
    display: grid;
    gap: 0 24px;
    grid-template-columns: repeat(auto-fit, minmax(240px, 1fr));
    margin-top: 18px;
}
.environment-form :deep(.el-form-item__content) {
    align-content: flex-start;
    display: flex;
    flex-wrap: wrap;
}
.environment-form :deep(.el-select) {
    width: 100%;
}
.environment-active {
    color: var(--el-text-color-secondary);
    flex-basis: 100%;
    line-height: 1.4;
    overflow-wrap: anywhere;
    padding-top: 6px;
}
</style>
