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
                <details class="environment-advanced">
                <summary>部署基础状态</summary>
                <div class="platform-service-grid">
                    <div v-for="item in startup" :key="item.key" class="platform-service">
                        <span>{{ item.label }}</span>
                        <span class="config-status" :class="data.bootstrap[item.key] ? 'config-ready' : 'config-attention'">
                            {{ data.bootstrap[item.key] ? '配置已提供' : '未确认' }}
                        </span>
                    </div>
                </div>
                <p class="platform-muted">数据库、Redis、会话、Docker 与发行签名由部署环境管理。</p>
                </details>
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
                    <details v-if="selected === 'miniapp' && data.miniappPhone" class="environment-advanced">
                    <summary>手机号授权诊断</summary>
                    <el-descriptions :column="1" size="small" border>
                        <el-descriptions-item label="生效 AppID">{{ state.active.appid || '未设置' }}</el-descriptions-item>
                        <el-descriptions-item label="最近一次服务端核验">{{ phoneDiagnosis }}</el-descriptions-item>
                        <el-descriptions-item v-if="data.miniappPhone.time" label="时间与配置版本">
                            {{ time(data.miniappPhone.time) }} · {{ data.miniappPhone.revision }}
                        </el-descriptions-item>
                        <el-descriptions-item v-if="data.miniappPhone.wechatCode" label="微信错误码">{{ data.miniappPhone.wechatCode }}</el-descriptions-item>
                        <el-descriptions-item label="客户端凭据缺失">{{ clientPhoneDiagnosis }}</el-descriptions-item>
                        <el-descriptions-item v-if="data.miniappPhoneClient?.time" label="客户端观察时间">
                            {{ time(data.miniappPhoneClient.time) }} · 服务配置版本 {{ data.miniappPhoneClient.revision }}
                        </el-descriptions-item>
                        <el-descriptions-item label="核对方式">确认开发者工具及真机属于生效 AppID，在微信公众平台核对主体认证、手机号能力、可用额度及隐私声明，再用真机授权。</el-descriptions-item>
                    </el-descriptions>
                    </details>
                    <div v-if="selected === 'addresses'" class="environment-commands">
                        <h3>切换微信开发调试</h3>
                        <p v-if="state.pending">有尚未生效的发布地址。调试切换继续使用当前生效的发布配置。</p>
                        <p v-if="syncDirectory && currentOrigin?.mode === 'local'" class="network-result" role="status">
                            {{ networkHint }}
                            <el-button v-if="hostNetwork?.issue === 'ROOT'" text type="primary" @click="switchDevelopment('lan', true)">选择根目录并切换真机</el-button>
                        </p>
                        <p v-if="!canWriteLocally">请在这台电脑的 localhost 管理后台使用支持目录授权的浏览器。</p>
                        <div v-else class="development-targets">
                            <button type="button" :disabled="!localTargets.local || busy || syncing" @click="switchDevelopment('local')">
                                <strong>电脑模拟器</strong><span>开发者工具里查看</span>
                            </button>
                            <button type="button" :disabled="busy || syncing" @click="switchDevelopment('lan')">
                                <strong>手机真机</strong><span>手机和电脑连接同一网络</span>
                            </button>
                        </div>
                        <p>{{ syncStatus }}。切换后在微信开发者工具重新编译。</p>
                        <details class="environment-advanced" :open="networkHelp">
                        <summary>网络检测、项目目录和备用下载</summary>
                        <div class="environment-command-options">
                            <el-select v-model="syncMode" :disabled="syncing" aria-label="小程序开发地址">
                                <el-option v-if="currentOrigin" :label="currentOrigin.mode === 'lan'
                                    ? '用当前局域网站点调试' : '用当前站点调试模拟器'" value="current" />
                                <el-option label="本机模拟器" value="local" />
                                <el-option label="局域网真机" value="lan" />
                                <el-option label="仅生成体验版与正式版" value="off" />
                            </el-select>
                            <el-button v-if="canWriteLocally" type="primary" :loading="syncing"
                                :disabled="!syncPreview || busy" @click="syncToProject()">
                                {{ syncDirectory ? '同步到已选项目' : '选择目录并同步' }}
                            </el-button>
                            <el-button v-if="syncDirectory" :disabled="busy || syncing"
                                @click="syncToProject(true)">关联项目根目录</el-button>
                            <el-button :disabled="!syncPreview || syncing" @click="downloadConfig">下载编译配置</el-button>
                        </div>
                        <el-descriptions v-if="syncPreview" :column="1" size="small" border>
                            <el-descriptions-item label="本次开发版">{{ syncPreview.developBaseUrl || '未设置' }}</el-descriptions-item>
                            <el-descriptions-item label="本次体验版">{{ syncPreview.trialBaseUrl || '未设置' }}</el-descriptions-item>
                            <el-descriptions-item label="本次正式版">{{ syncPreview.releaseBaseUrl || '未设置' }}</el-descriptions-item>
                            <el-descriptions-item label="本机文件">{{ syncStatus }}</el-descriptions-item>
                        </el-descriptions>
                        <p v-else>请先设置并确认生效所选地址。</p>
                        <p v-if="syncMode === 'current'">当前站点地址仅用于本次开发版配置。切换 Wi-Fi 后，可从新地址打开后台并重新生成。</p>
                        <p v-if="canWriteLocally">首次授权 CaratCraft 项目根目录。已有小程序配置目录也可继续写入，关联根目录后可读取本机网卡。浏览器会记住关联，按提示续授权。</p>
                        <p v-else>当前页面无法写入目录。浏览器需支持目录授权且在本机地址或 HTTPS 入口打开。也可以将下载文件保存为 <code>apps/miniapp/config/environment.local.js</code> 后重新编译。</p>
                        <details :open="networkHelp">
                            <summary>开启电脑网络检测</summary>
                        <p>每次开发会话开启一次检测，换 Wi-Fi 后会自动更新。保持检测窗口打开，在本机管理后台点击「手机真机」，然后重新编译。</p>
                        <p>macOS / Linux <code>bash deploy/scripts/dev.sh miniapp --watch-network</code></p>
                        <p>Windows <code>powershell -File deploy/scripts/dev.ps1 -Action miniapp -WatchMiniappNetwork</code></p>
                        <div class="environment-command-options">
                            <el-radio-group v-model="addressPlatform" aria-label="开发电脑系统">
                                <el-radio-button value="unix">macOS / Linux</el-radio-button>
                                <el-radio-button value="windows">Windows</el-radio-button>
                            </el-radio-group>
                            <el-select v-model="addressTarget" aria-label="生成方式">
                                <el-option label="真机自动识别局域网" value="lan" />
                                <el-option label="模拟器使用本机" value="loopback" />
                                <el-option label="按生效配置生成" value="profile" />
                            </el-select>
                        </div>
                        <el-input :model-value="addressCommand" readonly aria-label="生成小程序配置命令"
                            @focus="$event.target.select()" />
                        <p v-if="addressTarget === 'profile'">
                            将下载的地址文件保存到 <code>deploy/private/miniapp-release-profile.json</code>。
                        </p>
                        </details>
                        <p>体验版和正式版使用已发布的 HTTPS 地址。</p>
                        </details>
                    </div>
                    <el-alert v-if="state.configurationIssues.length" type="warning" :closable="false"
                        :title="state.configurationIssues.join('；')" />
                    <details v-if="selected === 'addresses'" class="environment-advanced">
                        <summary>修改发布地址与备用开发地址</summary>
                        <p>体验版和正式版的地址保存并确认生效后，还需重新编译上传并核对微信合法域名。</p>
                        <el-form label-position="top" class="environment-form" @submit.prevent>
                            <el-form-item v-for="field in definition.fields" :key="field.key" :label="field.label">
                                <el-input v-model="form[field.key]" :disabled="busy" maxlength="512" />
                                <small class="environment-active">生效值 {{ activeLabel(field) }}</small>
                            </el-form-item>
                        </el-form>
                        <div class="studio-form-actions environment-actions">
                            <el-button :disabled="!canExportAddresses || busy" @click="exportAddresses">下载生效地址</el-button>
                            <el-button type="primary" :disabled="!data.encryptionReady || busy" @click="save">保存并校验</el-button>
                            <el-button :disabled="!data.encryptionReady || !state.pending || !!state.configurationIssues.length || busy" @click="apply(false)">确认生效</el-button>
                            <el-button v-if="state.rollbackAvailable" :disabled="!data.encryptionReady || busy" @click="apply(true)">回退上一版本</el-button>
                        </div>
                    </details>
                    <template v-else>
                    <el-form label-position="top" class="environment-form" @submit.prevent>
                        <el-form-item v-for="field in definition.fields" :key="field.key" :label="field.label">
                            <el-switch v-if="field.toggle" v-model="form[field.key]" :disabled="busy" />
                            <template v-else-if="field.file">
                                <el-upload :auto-upload="false" :show-file-list="false" accept=".pem,.crt,.cer"
                                    :disabled="busy" :on-change="(file) => readPem(field.key, file.raw)">
                                    <el-button :disabled="busy">{{ filenames[field.key] ? '更换文件' : '选择文件' }}</el-button>
                                </el-upload>
                                <span class="platform-muted">{{ filenames[field.key] || secretHint(field.key) }}</span>
                            </template>
                            <el-select v-else-if="field.options" v-model="form[field.key]" :disabled="busy">
                                <el-option v-for="option in field.options" :key="option.value" :value="option.value" :label="option.label" />
                            </el-select>
                            <el-input v-else v-model="form[field.key]" :disabled="busy"
                                :type="field.secret ? 'password' : 'text'"
                                :placeholder="field.secret ? secretHint(field.key) : ''"
                                :autocomplete="field.secret ? 'new-password' : 'off'" maxlength="512" />
                            <small v-if="!field.file && (state.pending || selected === 'addresses')" class="environment-active">
                                生效值 {{ field.secret ? state.active[field.key] ? '已设置' : '未设置' : activeLabel(field) }}
                            </small>
                        </el-form-item>
                    </el-form>
                    <div class="studio-form-actions environment-actions">
                        <el-button type="primary" :disabled="!data.encryptionReady || busy" @click="save">保存并校验</el-button>
                        <el-button :disabled="!data.encryptionReady || !state.pending || !!state.configurationIssues.length || busy" @click="apply(false)">确认生效</el-button>
                        <el-button v-if="state.rollbackAvailable" :disabled="!data.encryptionReady || busy" @click="apply(true)">回退上一版本</el-button>
                    </div>
                    </template>
                </template>
            </section>
        </template>
    </main>
</template>

<script setup>
import {computed, onBeforeUnmount, onMounted, ref, shallowRef} from 'vue';
import {ElMessage, ElMessageBox} from 'element-plus';
import {platformRequest, time} from '@/utils/platform-console';
import {compileMiniappAddresses, currentDevelopmentOrigin, developmentTargets, miniappConfigDirectory, miniappDirectoryHandle, miniappFileContent, readHostNetwork, writeMiniappConfig} from '@/utils/miniapp-config-file';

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
    {key: 'addresses', name: '小程序地址', note: '长期使用的地址由平台保存并确认生效。临时调试可从当前站点生成编译配置。', fields: [
        {key: 'local', label: '本机模拟器地址'}, {key: 'lan', label: '局域网真机地址'},
        {key: 'trial', label: '微信体验版 HTTPS 地址'}, {key: 'release', label: '微信正式版 HTTPS 地址'},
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
const selected = ref(currentDevelopmentOrigin(window.location) ? 'addresses' : 'miniapp');
const form = ref({});
const filenames = ref({});
const addressPlatform = ref(navigator.platform.startsWith('Win') ? 'windows' : 'unix');
const addressTarget = ref('lan');
const currentOrigin = currentDevelopmentOrigin(window.location);
const syncMode = ref(currentOrigin ? 'current' : 'local');
const syncing = ref(false);
const syncDirectory = shallowRef(null);
const hostNetwork = ref(null);
const networkHelp = ref(false);
const lastSynced = ref(null);
const canWriteLocally = window.isSecureContext && typeof window.showDirectoryPicker === 'function';
const loading = ref(false);
const busy = ref(false);
const error = ref('');
const definition = computed(() => definitions.find(({key}) => key === selected.value));
const state = computed(() => data.value?.channels[selected.value]);
const localTargets = computed(() => developmentTargets(state.value?.active || {}, currentOrigin, hostNetwork.value));
const networkHint = computed(() => {
    if (hostNetwork.value?.address) return '当前电脑地址 ' + hostNetwork.value.address;
    return ({
        ROOT: '关联的是配置文件夹。请选择 CaratCraft 项目根目录，才能检测当前网络。',
        PERMISSION: '目录授权已过期，请点击调试目标重新授权。',
        STALE: '网络检测已停止或过期。请重新开启下方的网络检测，再点手机真机。',
        OFFLINE: '电脑还没有可用的局域网地址，请检查 Wi-Fi 连接。',
        MISSING: '尚未读到网络检测记录。请在下方查看开启方法。',
    })[hostNetwork.value?.issue] || '正在读取本机网络…';
});
let hostNetworkTimer;
/** 只取生效的站点源或本次开发入口, 不将表单草稿写入项目. */
const syncPreview = computed(() => {
    if (selected.value !== 'addresses' || !state.value?.active || state.value.status === 'ERROR') return null;
    try {
        return compileMiniappAddresses(localTargets.value, syncMode.value, currentOrigin);
    } catch {
        return null;
    }
});

const syncStatus = computed(() => {
    if (!lastSynced.value) return syncDirectory.value ? '已关联项目，尚未核对本机文件' : '尚未关联或写入本机项目';
    if (JSON.stringify(syncPreview.value) !== lastSynced.value) return '所选地址与本页上次同步不同';
    return '本页已核对为所选地址，微信编译状态请在开发者工具中确认';
});

/** 用户主动切换调试目标, 复用已关联目录并同步编译文件. */
function switchDevelopment(mode, changeDirectory = false) {
    syncMode.value = mode;
    return syncToProject(changeDirectory, mode === 'lan');
}

/** 由浏览器在主动点击后请求目录写入权限, 不在服务端写宿主机. */
async function syncToProject(changeDirectory = false, freshLan = false) {
    if (syncing.value || !canWriteLocally || !state.value?.active) return;
    syncing.value = true;
    try {
        let directory = changeDirectory ? null : syncDirectory.value;
        if (!directory) {
            directory = await window.showDirectoryPicker({id: 'caratcraft-project', mode: 'readwrite'});
        } else if (await directory.requestPermission({mode: 'readwrite'}) !== 'granted') {
            throw new Error('浏览器未授予写入权限，请更换目录重新授权或下载配置');
        }
        const configuration = await miniappConfigDirectory(directory);
        hostNetwork.value = currentOrigin?.mode === 'local' ? await readHostNetwork(directory) : null;
        if (syncDirectory.value !== directory) lastSynced.value = null;
        syncDirectory.value = directory;
        try {
            await miniappDirectoryHandle(directory);
        } catch {
            ElMessage.warning('浏览器未保留目录关联，重新打开后需再次授权');
        }
        if (freshLan && currentOrigin?.mode === 'local' && !hostNetwork.value?.address) {
            ElMessage.info(networkHint.value);
            networkHelp.value = ['STALE', 'MISSING'].includes(hostNetwork.value?.issue);
            return;
        }
        const addresses = syncPreview.value;
        if (!addresses) {
            ElMessage.info('目录已关联。所选地址暂不可用，编译配置未写入。');
            return;
        }
        const content = miniappFileContent(addresses, state.value.activeRevision);
        const updated = await writeMiniappConfig(configuration, content);
        lastSynced.value = JSON.stringify(addresses);
        ElMessage.success(updated ? '编译配置已同步，请在微信开发者工具重新编译' : '本机配置已是本次选定的地址');
    } catch (failure) {
        if (failure.name !== 'AbortError') {
            lastSynced.value = null;
            ElMessage.error(failure.message || '同步失败，可改用下载编译配置');
        }
    } finally {
        syncing.value = false;
    }
}

/** 仅刷新当前已授权项目的宿主机网卡状态, 不自动写入编译文件. */
async function refreshHostNetwork() {
    if (selected.value !== 'addresses' || currentOrigin?.mode !== 'local' || !syncDirectory.value || syncing.value) return;
    const directory = syncDirectory.value;
    const network = await readHostNetwork(directory);
    if (syncDirectory.value === directory && !syncing.value &&
        (network?.address !== hostNetwork.value?.address || network?.issue !== hostNetwork.value?.issue)) {
        hostNetwork.value = network;
    }
}

/** 不支持目录授权时, 下载同一份编译配置. */
function downloadConfig() {
    if (!syncPreview.value) return;
    download('environment.local.js', miniappFileContent(syncPreview.value, state.value.activeRevision), 'text/plain');
}
/** 用现有脚本生成只读命令, 区分本地调试和发布配置. */
const addressCommand = computed(() => {
    const target = addressTarget.value;
    if (addressPlatform.value === 'windows') {
        return '.\\deploy\\scripts\\dev.ps1 -Action miniapp' + (target === 'profile' ? '' : ' -MiniappNetwork ' + target);
    }
    return 'bash deploy/scripts/dev.sh miniapp' + (target === 'profile' ? '' : ' --' + target);
});

const phoneDiagnosis = computed(() => {
    const observed = data.value?.miniappPhone || {};
    if (observed.time && (observed.revision >= 0 && observed.revision !== state.value?.activeRevision)) return '观测来自上一配置版本，当前能力待验证';
    return ({VERIFIED: '最近一次真实微信授权成功', CONFIGURATION: '微信服务配置异常',
        APP_ID_MISMATCH: '编译 AppID 与生效配置不一致', CODE_INVALID: '授权凭据无效或已使用',
        PERMISSION: '微信权限或额度不可用', WECHAT_ERROR: '微信接口返回异常', NUMBER_UNSUPPORTED: '号码不在支持范围',
        STORAGE_ERROR: '授权凭据存储失败', UNAVAILABLE: '诊断存储不可读', UNOBSERVED: '尚无服务端授权记录'}[observed.outcome]) || '待核验';
});
/** 单独呈现客户端报告的观察, 保留其来源与时间, 不视为微信核验. */
const clientPhoneDiagnosis = computed(() => {
    const observed = data.value?.miniappPhoneClient || {};
    if (!observed.time) return observed.outcome === 'UNAVAILABLE' ? '暂时无法读取' : '尚无客户端报告';
    const outcome = {DENIED:'取消授权', UNSUPPORTED:'环境受限', PERMISSION_HINT:'微信提示权限不可用',
        EMPTY_CALLBACK:'未返回授权凭据'}[observed.outcome];
    const environment = {ios:'iOS', android:'Android', devtools:'开发者工具'}[observed.environment] || '环境未知';
    const entry = observed.entry === 'design' ? '定制申请' : '购买确认';
    return [outcome, entry, environment].filter(Boolean).join(' · ');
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
    download('miniapp-release-profile.json', JSON.stringify(profile, null, 4) + '\n', 'application/json');
}

/** 使用浏览器标准下载入口, 及时回收临时地址. */
function download(name, content, type) {
    const url = URL.createObjectURL(new Blob([content], {type}));
    const link = document.createElement('a');
    link.href = url;
    link.download = name;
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
async function readPem(key, file) {
    if (!file) return;
    const editing = selected.value;
    if (file.size > 12288 || !/\.(pem|cer|crt)$/i.test(file.name)) {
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

/** 恢复已有目录关联, 不在页面打开时申请写权限或更新文件. */
onMounted(() => {
    load();
    if (canWriteLocally) {
        miniappDirectoryHandle().then((directory) => {
            if (directory?.kind === 'directory' && !syncDirectory.value) {
                syncDirectory.value = directory;
                refreshHostNetwork();
            }
        }).catch(() => {});
        hostNetworkTimer = window.setInterval(refreshHostNetwork, 4000);
    }
});
onBeforeUnmount(() => window.clearInterval(hostNetworkTimer));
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
.environment-commands {
    background: #f5f7f5;
    border: 1px solid #e3e8e4;
    border-radius: 6px;
    margin: 16px 0;
    padding: 16px;
}
.environment-commands h3 {
    margin: 0;
}
.environment-commands p {
    color: var(--el-text-color-secondary);
    line-height: 1.6;
    margin: 10px 0 0;
}
.environment-commands details {
    margin-top:14px;
}
.environment-commands summary {
    cursor:pointer;
    color:#42584c;
}
.environment-commands .el-button {
    margin-top: 10px;
}
.environment-command-options {
    display: flex;
    flex-wrap: wrap;
    gap: 8px;
    margin: 12px 0 8px;
}
.environment-command-options .el-select {
    width: 205px;
}
.development-targets {display:grid; grid-template-columns:repeat(auto-fit,minmax(190px,1fr)); gap:10px; max-width:540px;}
.development-targets button {padding:14px 16px; min-height:65px; text-align:left; border-radius:8px; cursor:pointer;
    border:1px solid var(--el-border-color); background:var(--el-fill-color-light); color:var(--el-text-color-primary);}
.development-targets span {display:block; margin-top:5px; color:var(--el-text-color-secondary);}
.development-targets button:disabled {opacity:.6; cursor:default;}
.environment-advanced {margin:10px 0;}
.environment-advanced summary {padding:8px 0; cursor:pointer; color:var(--el-color-primary); font-weight:600;}
</style>
