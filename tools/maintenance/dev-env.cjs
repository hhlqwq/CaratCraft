const fs = require('node:fs');
const {isIPv4} = require('node:net');
const path = require('node:path');
const {spawnSync} = require('node:child_process');
const {randomBytes} = require('node:crypto');

const root = path.resolve(__dirname, '../..');
// 标准入口挂载当前用户的运行目录, 旧版独立工具兼容原部署路径.
const runtimeRoot = process.env.CARATCRAFT_TOOL_RUNTIME || path.join(root, 'deploy');
const envFile = path.join(runtimeRoot, '.env');
const target = path.join(root, 'apps/miniapp/config/environment.local.js');
const releaseProfile = path.join(root, 'deploy/private/miniapp-release-profile.json');
const apiPath = '/platform-framework-api/app/';
const profileOrigins = {
    local: 'MINIAPP_LOCAL_ORIGIN',
    lan: 'MINIAPP_LAN_ORIGIN',
    trial: 'MINIAPP_TRIAL_ORIGIN',
    release: 'MINIAPP_PRODUCTION_ORIGIN',
};

/** 校验离线安装指针, 只输出固定格式的镜像身份给两平台脚本. */
function installedDeployment() {
    const file = path.join(runtimeRoot, 'private/installed.json');
    if (!fs.existsSync(file)) {
        return;
    }
    const value = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (value.mode !== 'OFFLINE' || !/^\d+\.\d+\.\d+$/.test(value.version)) {
        throw new Error('离线安装记录无效, 请恢复原记录');
    }
    for (const key of ['backend', 'admin-ui', 'maintenance']) {
        const item = value.deployment?.[key];
        if (
            !item ||
            !/^sha256:[a-f0-9]{64}$/.test(item.id) ||
            !/^[a-f0-9]{64}$/.test(item.sourceDigest)
        ) {
            throw new Error('离线镜像身份记录无效');
        }
        console.log(item.id + ' ' + item.sourceDigest);
    }
}

/** 为独立维护服务准备专用令牌及受限运行证书副本, 不更改源证书或现有配置. */
function provisionMaintenance() {
    if (process.getuid?.() !== 0) {
        throw new Error('维护凭据准备必须通过标准部署入口执行');
    }
    const folder = path.join(runtimeRoot, 'private');
    const token = path.join(folder, 'maintenance/token');
    const runtime = path.join(folder, 'runtime-secrets');
    for (const directory of [folder, path.dirname(token), runtime]) {
        const metadata = fs.lstatSync(directory, {throwIfNoEntry: false});
        if (metadata && (!metadata.isDirectory() || metadata.isSymbolicLink())) {
            throw new Error('维护私有目录不能使用链接或普通文件');
        }
        fs.mkdirSync(directory, {recursive: true});
    }
    const existingToken = fs.lstatSync(token, {throwIfNoEntry: false});
    if (existingToken && (!existingToken.isFile() || existingToken.isSymbolicLink())) {
        throw new Error('维护令牌必须为独立普通文件');
    }
    if (!fs.existsSync(token)) {
        fs.writeFileSync(token, randomBytes(32).toString('base64url'), {flag: 'wx', mode: 0o600});
        fs.chownSync(token, 999, 999);
    }
    if (!/^[A-Za-z0-9_-]{43}$/.test(fs.readFileSync(token, 'utf8'))) {
        throw new Error('维护令牌格式异常, 请恢复原文件');
    }
    fs.chownSync(token, 999, 999);
    fs.chmodSync(token, 0o600);
    const config = readConfig(envFile);
    for (const key of [
        'WX_PAY_PRIVATE_KEY_PATH',
        'WX_PAY_PUBLIC_KEY_PATH',
        'CARATCRAFT_SUPER_ADMIN_BOOTSTRAP_FILE',
    ]) {
        const configured = config[key];
        if (!configured) {
            continue;
        }
        if (!/^\/run\/secrets\/[A-Za-z0-9_.-]+$/.test(configured)) {
            throw new Error(`${key} 应指向 /run/secrets 内的单个文件`);
        }
        const name = path.basename(configured);
        if (name === 'service-settings.key') throw new Error('支付证书和引导文件不得占用服务配置根密钥路径');
        const source = path.join(runtimeRoot, 'secrets', name);
        const targetFile = path.join(runtime, name);
        if (!fs.existsSync(source)) {
            if (fs.existsSync(targetFile)) {
                fs.unlinkSync(targetFile);
            }
            continue;
        }
        const metadata = fs.lstatSync(source);
        if (!metadata.isFile() || metadata.isSymbolicLink() || metadata.size > 2 * 1024 * 1024) {
            throw new Error(`${key} 的私有源文件不合法`);
        }
        const targetMetadata = fs.lstatSync(targetFile, {throwIfNoEntry: false});
        if (targetMetadata && (!targetMetadata.isFile() || targetMetadata.isSymbolicLink())) {
            throw new Error(`${key} 的运行副本不允许链接`);
        }
        const bytes = fs.readFileSync(source);
        if (!fs.existsSync(targetFile) || !bytes.equals(fs.readFileSync(targetFile))) {
            fs.writeFileSync(targetFile, bytes, {mode: 0o600});
        }
        fs.chownSync(targetFile, 999, 999);
        fs.chmodSync(targetFile, 0o600);
    }
    fs.chownSync(runtime, 999, 999);
    fs.chmodSync(runtime, 0o700);
    console.log('维护凭据与容器运行证书准备完成, 私有源文件保持原内容');
}

/** 只为全新环境生成独立配置与超管引导文件, 已有文件使用排他创建保护. */
function configureEnvironment() {
    if (fs.existsSync(envFile)) {
        console.log('沿用本机已有配置');
        return;
    }
    const bootstrap = path.join(runtimeRoot, 'secrets/platform-bootstrap.txt');
    const runtime = path.join(runtimeRoot, 'secrets/platform-bootstrap.runtime.txt');
    if (fs.existsSync(bootstrap) || fs.existsSync(runtime)) {
        throw new Error('配置缺失但超管引导文件仍在, 请恢复原配置并核对数据');
    }
    const uid = Number(process.env.CARATCRAFT_TOOL_UID || process.getuid?.());
    const gid = Number(process.env.CARATCRAFT_TOOL_GID || process.getgid?.());
    if (
        process.getuid?.() !== 0 ||
        !Number.isInteger(uid) ||
        !Number.isInteger(gid) ||
        uid < 0 ||
        gid < 0
    ) {
        throw new Error('请通过标准部署入口在配置容器中生成首次配置');
    }
    let template = fs.readFileSync(envExample, 'utf8');
    for (const key of [
        'MYSQL_ROOT_PASSWORD',
        'MYSQL_APP_PASSWORD',
        'REDIS_PASSWORD',
        'JWT_SECRET',
    ]) {
        const expression = new RegExp(`^${key}=[^\\r\\n]*`, 'gm');
        if ([...template.matchAll(expression)].length !== 1) {
            throw new Error(`公开模板必须且只能包含一个 ${key}`);
        }
        template = template.replace(expression, `${key}=${randomBytes(32).toString('base64')}`);
    }
    template = template.replace(
        /^CARATCRAFT_SUPER_ADMIN_BOOTSTRAP_FILE=.*$/m,
        'CARATCRAFT_SUPER_ADMIN_BOOTSTRAP_FILE=/run/secrets/platform-bootstrap.runtime.txt'
    );
    if (!fs.existsSync(path.dirname(bootstrap))) {
        fs.mkdirSync(path.dirname(bootstrap), {recursive: true});
        fs.chownSync(path.dirname(bootstrap), uid, gid);
    }
    const password = randomBytes(24).toString('base64url');
    fs.writeFileSync(bootstrap, password, {flag: 'wx', mode: 0o600});
    fs.chownSync(bootstrap, uid, gid);
    // 与Dockerfile中的应用用户保持一致, 运行副本仅应用用户可读.
    fs.writeFileSync(runtime, password, {flag: 'wx', mode: 0o600});
    fs.chownSync(runtime, 999, 999);
    fs.writeFileSync(envFile, template, {flag: 'wx', mode: 0o600});
    fs.chownSync(envFile, uid, gid);
    console.log('已生成独立配置与超管临时凭据, 请妥善保管本机私有文件');
}

/** 读取项目唯一配置, 拒绝重复键, 保留秘密供本机进程使用. */
function readConfig(file) {
    return parseConfig(fs.readFileSync(file, 'utf8'));
}

/** 解析 UTF-8 键值, 区分缺失键和空值. */
function parseConfig(text) {
    const config = Object.create(null);
    const lines = text.replace(/^\uFEFF/, '').split(/\r?\n/);
    for (const line of lines) {
        if (!line.trim() || line.trimStart().startsWith('#')) {
            continue;
        }
        const pair = /^([A-Z][A-Z0-9_]*)=(.*)$/.exec(line);
        if (!pair || Object.hasOwn(config, pair[1])) {
            throw new Error(`配置包含无效或重复的键 ${pair?.[1] || ''}`);
        }
        config[pair[1]] = pair[2].trim();
    }
    return config;
}

const envExample = path.join(root, 'deploy/.env.example');

/** 读取公开模板声明的启动规则及安全默认值. */
function configurationPolicy(template) {
    const defaults = parseConfig(template);
    const rules = new Map();
    for (const match of template.matchAll(
        /^# @startup (default|port|required|secret)\r?\n([A-Z][A-Z0-9_]*)=/gm
    )) {
        rules.set(match[2], match[1]);
    }
    return {defaults, rules};
}

/** 只对标记了安全策略的缺失项提供默认值, 保留所有已有值. */
function safeDefault(key, config, {rules, defaults}) {
    const rule = rules.get(key);
    const value = defaults[key];
    if (!value || (rule !== 'default' && rule !== 'port')) {
        return false;
    }
    if (key === 'CARATCRAFT_ENV' && config.MINIAPP_LAN_ORIGIN) {
        return false;
    }
    return (
        rule !== 'port' ||
        (/^[0-9]{1,5}$/.test(value) &&
            Number(value) >= 1 &&
            Number(value) <= 65535 &&
            !Array.from(rules).some(
                ([other, type]) =>
                    other !== key && type === 'port' && Number(config[other]) === Number(value)
            ))
    );
}

/** 汇总配置错误, 只返回键名和操作提示. */
function inspectStartup(config, policy, allowProduction = false) {
    const issues = [];
    const ports = new Map();
    for (const [key, rule] of policy.rules) {
        const value = config[key];
        if (!value) {
            const repairable = !Object.hasOwn(config, key) && safeDefault(key, config, policy);
            issues.push(
                key +
                    ' 缺失。' +
                    (repairable
                        ? '可执行 repair-config 补齐安全默认值。'
                        : '请手工核对并填写原配置。')
            );
        } else if (rule === 'secret' && value.length < 24) {
            issues.push(key + ' 不足24个字符。请核对原有凭据。');
        } else if (rule === 'port') {
            const number = Number(value);
            if (!/^[0-9]{1,5}$/.test(value) || number < 1 || number > 65535) {
                issues.push(key + ' 端口无效。');
            } else if (ports.has(number)) {
                issues.push(key + ' 与 ' + ports.get(number) + ' 端口重复。');
            } else {
                ports.set(number, key);
            }
        }
    }
    const jwt = config.JWT_SECRET;
    if (jwt && jwt.length >= 24) {
        const bytes = Buffer.from(jwt, 'base64');
        if (bytes.length < 32 || bytes.toString('base64') !== jwt) {
            issues.push('JWT_SECRET 应为至少32字节随机数的标准 Base64 编码。');
        }
    }
    if (config.MYSQL_APP_USER?.toLowerCase() === 'root') {
        issues.push('MYSQL_APP_USER 不得使用 root。');
    }
    const modes = allowProduction ? ['local', 'lan', 'production'] : ['local', 'lan'];
    if (config.CARATCRAFT_ENV && !modes.includes(config.CARATCRAFT_ENV)) {
        issues.push('CARATCRAFT_ENV 必须是 ' + modes.join('、') + '。');
    }
    if (config.CARATCRAFT_ENV === 'lan' && !config.MINIAPP_LAN_ORIGIN) {
        issues.push('MINIAPP_LAN_ORIGIN 缺失。请填写手机可访问的局域网地址。');
    }
    return issues;
}

/** 串行追加可安全修复的缺项, 既有内容保持原样. */
function repairConfig(file, policy) {
    if (!fs.lstatSync(file).isFile()) {
        throw new Error('本机配置必须是普通文件。');
    }
    const lock = file + '.compat.lock';
    const handle = fs.openSync(lock, 'wx', 0o600);
    try {
        const raw = fs.readFileSync(file);
        const text = raw.toString('utf8');
        const config = parseConfig(text);
        const added = [];
        for (const key of policy.rules.keys()) {
            if (!Object.hasOwn(config, key) && safeDefault(key, config, policy)) {
                config[key] = policy.defaults[key];
                added.push(key);
            }
        }
        if (added.length) {
            const newline = text.includes('\r\n') ? '\r\n' : '\n';
            if (!raw.equals(fs.readFileSync(file))) {
                throw new Error('本机配置已被其他进程修改，请重新执行。');
            }
            const prefix = text.endsWith('\n') || !text ? '' : newline;
            fs.appendFileSync(
                file,
                prefix + added.map((key) => key + '=' + config[key]).join(newline) + newline
            );
        }
        return added;
    } finally {
        fs.closeSync(handle);
        fs.unlinkSync(lock);
    }
}

/** 同时显示旧文件遗漏的可选键, 缺失值及秘密不进入日志. */
function reportConfiguration(config, policy, allowProduction) {
    const missing = Object.keys(policy.defaults).filter((key) => !Object.hasOwn(config, key));
    if (missing.length) {
        console.log('配置文件缺少这些键（含可选项） ' + missing.join('、'));
    }
    const issues = inspectStartup(config, policy, allowProduction);
    for (const issue of issues) {
        console.error(issue);
    }
    return issues.length === 0;
}

/** 校验独立环境的站点源, 拒绝凭据、子路径及发布环境的非 HTTPS 地址. */
function origin(value, name, mode) {
    let url;
    try {
        url = new URL(value);
    } catch {
        throw new Error(`${name} 缺失或无效, 请填写完整站点地址`);
    }
    const loopback = /^(localhost\.?$|127\.|\[::1\]$)/i.test(url.hostname);
    const dnsName = /^(?:[a-z0-9-]+\.)+[a-z][a-z0-9-]*$/i.test(url.hostname);
    if (
        !['http:', 'https:'].includes(url.protocol) ||
        url.username ||
        url.password ||
        url.pathname !== '/' ||
        url.search ||
        url.hash ||
        ['0.0.0.0', '[::]'].includes(url.hostname) ||
        (mode === 'lan' && loopback) ||
        (mode === 'production' && (url.protocol !== 'https:' || !dnsName || loopback))
    ) {
        throw new Error(`${name} 与 ${mode} 环境要求不符, 请检查协议、域名及路径`);
    }
    return url.origin + apiPath;
}

/** 从模式选择单一开发地址, 体验版和正式版分别配置. */
function resolveMiniapp(config, profile = null, developer = null) {
    if (profile !== null) {
        const origins = profile?.origins;
        if (profile?.schemaVersion !== 1 || !Number.isSafeInteger(profile.revision) || profile.revision < 1 ||
            Object.keys(profile).length !== 3 || !origins || Array.isArray(origins) || Object.keys(origins).length !== 4 ||
            !Object.keys(profileOrigins).every((key) => typeof origins[key] === 'string' && origins[key].length <= 512) ||
            !Object.values(origins).some(Boolean)) {
            throw new Error('小程序发布地址文件无效，请从超级管理员后台重新导出已生效版本');
        }
        config = {...config};
        for (const [key, variable] of Object.entries(profileOrigins)) {
            const mode = key === 'trial' || key === 'release' ? 'production' : key;
            if (origins[key]) origin(origins[key], variable, mode);
            config[variable] = origins[key];
        }
    }
    const mode = config.CARATCRAFT_ENV;
    if (!['local', 'lan', 'production'].includes(mode)) {
        throw new Error('CARATCRAFT_ENV 必须是 local、lan 或 production');
    }
    const port = Number(config.NGINX_PORT);
    if (!Number.isInteger(port) || port < 1 || port > 65535) {
        throw new Error('NGINX_PORT 缺失或无效');
    }
    let localOverride;
    if (developer?.mode === 'loopback') {
        localOverride = origin(`http://127.0.0.1:${port}`, '本机模拟器地址', 'local');
    } else if (developer?.mode === 'lan') {
        const address = developer.address;
        if (!isIPv4(address) || !/^(?:10\.|192\.168\.|172\.(?:1[6-9]|2[0-9]|3[01])\.)/.test(address)) {
            throw new Error('请输入当前 Wi-Fi 或局域网网卡的私有 IPv4');
        }
        localOverride = origin(`http://${address}:${port}`, '当前网卡地址', 'lan');
    }
    const production = config.MINIAPP_PRODUCTION_ORIGIN;
    return {
        developBaseUrl: localOverride ?? (
            mode === 'local'
                ? origin(
                      config.MINIAPP_LOCAL_ORIGIN || `http://127.0.0.1:${port}`,
                      'MINIAPP_LOCAL_ORIGIN',
                      mode
                  )
                : mode === 'lan'
                  ? origin(config.MINIAPP_LAN_ORIGIN, 'MINIAPP_LAN_ORIGIN', mode)
                  : ''),
        trialBaseUrl: config.MINIAPP_TRIAL_ORIGIN
            ? origin(config.MINIAPP_TRIAL_ORIGIN, 'MINIAPP_TRIAL_ORIGIN', 'production')
            : '',
        releaseBaseUrl:
            production || mode === 'production'
                ? origin(production, 'MINIAPP_PRODUCTION_ORIGIN', 'production')
                : '',
    };
}

/** 源码首装或启动时只补缺失的开发配置, 不改用户已选的真机和发布地址. */
function prepareMiniapp(config, destination, profileFile) {
    if (!['local', 'lan'].includes(config.CARATCRAFT_ENV) ||
        fs.lstatSync(destination, {throwIfNoEntry: false})) return;
    const addresses = generate(config, destination, readReleaseProfile(profileFile), {mode: 'loopback'});
    console.log('小程序已就绪。请在微信开发者工具打开 apps/miniapp，已打开时点击「编译」。');
    return addresses;
}

/** 保存本机生成物, 公共源码和应用镜像不包含此文件. */
function generate(config, destination, profile = null, developer = null) {
    const old = fs.existsSync(destination) ? fs.readFileSync(destination, 'utf8') : null;
    let existing;
    if (old !== null) {
        const match = /^\/\* 本机生成文件, 来源为 ?(deploy\/\.env|超管发布地址版本 \d+|平台地址版本 \d+)\. \*\/\r?\nmodule\.exports = (\{[\s\S]+\});\s*$/.exec(old);
        try {
            const addresses = JSON.parse(match?.[2] || 'null');
            if (addresses && Object.keys(addresses).length === 3 &&
                ['developBaseUrl', 'trialBaseUrl', 'releaseBaseUrl'].every((key) => typeof addresses[key] === 'string')) {
                existing = {source: match[1], addresses};
            }
        } catch {
            // 识别失败时交由下方统一提示, 不能覆盖手工文件.
        }
        if (!existing) throw new Error('现有小程序编译配置不是可识别的生成文件，请先备份并移走后再生成');
    }
    const addresses = resolveMiniapp(config, profile, developer);
    let source = profile === null ? 'deploy/.env' : `超管发布地址版本 ${profile.revision}`;
    if (developer && existing) {
        // 切换本机和局域网时保留生成文件中已采用的两个发布环境.
        for (const key of ['trialBaseUrl', 'releaseBaseUrl']) {
            const previous = existing.addresses[key];
            if (previous && (!previous.endsWith(apiPath) ||
                origin(previous.slice(0, -apiPath.length), key, 'production') !== previous)) {
                throw new Error('现有体验版或正式版地址无效，请先生成完整的编译配置');
            }
            addresses[key] = previous;
        }
        source = existing.source;
    }
    const content = `/* 本机生成文件, 来源为 ${source}. */\nmodule.exports = ${JSON.stringify(addresses, null, 4)};\n`;
    if (old === content) return addresses;
    if (old !== null) console.warn('本次将更新小程序本机生成文件。请在发布地址配置中管理变更。');
    fs.writeFileSync(destination, content, {mode: 0o600});
    return addresses;
}

/** 读取固定位置的非秘密发布地址文件, 文件错误时不回退至部署旧地址. */
function readReleaseProfile(file) {
    const entry = fs.lstatSync(file, {throwIfNoEntry: false});
    if (!entry) return null;
    if (!entry.isFile() || entry.size > 4096) {
        throw new Error('小程序发布地址文件不是有效的普通 JSON 文件');
    }
    try {
        return JSON.parse(fs.readFileSync(file, 'utf8')) ?? {};
    } catch {
        throw new Error('小程序发布地址文件无法解析，请从超级管理员后台重新导出');
    }
}

/** 调用只读命令, 隐藏可能带服务器凭据的原生命令错误. */
function capture(executable, args) {
    const result = spawnSync(executable, args, {cwd: root, encoding: 'utf8', timeout: 8000});
    return result.status === 0 ? result.stdout.trim() : '';
}

/** 显示当前机器的应用链路、运行版本和持久化状态. */
function diagnose(config, addresses) {
    console.log(`仓库 ${root}`);
    console.log(
        `Git ${capture('git', ['branch', '--show-current']) || '分支不可用'} ${capture('git', ['rev-parse', 'HEAD']) || '提交不可用'}`
    );
    console.log(`本机配置 · ${config.CARATCRAFT_ENV}`);
    console.log(`小程序预期地址 ${JSON.stringify(addresses)}`);
    try {
        const actual = JSON.parse(
            fs.readFileSync(target, 'utf8').split('module.exports = ')[1].trim().replace(/;$/, '')
        );
        console.log(
            `小程序已生成地址 ${JSON.stringify(actual)} · ${JSON.stringify(actual) === JSON.stringify(addresses) ? '一致' : '需重新生成'}`
        );
    } catch {
        console.log('小程序本机配置尚未生成或无法识别');
    }
    const docker = (...args) => capture('docker', args);
    for (const image of ['carat-craft-backend:local', 'carat-craft-admin-ui:local']) {
        const labels = docker('image', 'inspect', '--format', '{{json .Config.Labels}}', image);
        const metadata = labels ? JSON.parse(labels) : {};
        console.log(
            `${image} Git=${metadata['org.opencontainers.image.revision'] || '-'} 摘要=${metadata['io.caratcraft.source-digest'] || '-'}`
        );
    }
    for (const service of [
        'platform-mysql',
        'platform-redis',
        'platform-admin',
        'platform-api',
        'platform-nginx',
    ]) {
        const status = docker(
            'container',
            'inspect',
            '--format',
            '{{.State.Status}} {{if .State.Health}}{{.State.Health.Status}}{{end}} {{.Image}}',
            service
        );
        console.log(`${service} ${status || '无法读取或尚未启动'}`);
    }
    const nginx = docker('exec', 'platform-nginx', 'nginx', '-T');
    console.log(
        `Nginx upstream ${
            nginx
                .split('\n')
                .map((line) => line.trim())
                .filter((line) =>
                    /^set \$(admin|api)_upstream |^proxy_pass http:\/\/platform-/.test(line)
                )
                .join(' | ') || '无法读取'
        }`
    );
    const mysql = docker(
        'exec',
        'platform-mysql',
        'sh',
        '-c',
        'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql -u"$MYSQL_USER" -D"$MYSQL_DATABASE" -Nse "SELECT VERSION FROM CC_SCHEMA_VERSION WHERE ID=1"'
    );
    console.log(`MySQL 应用账号结构版本 ${/^\d+$/.test(mysql) ? mysql : '无法读取'}`);
    const redis = docker(
        'exec',
        'platform-redis',
        'sh',
        '-c',
        'REDISCLI_AUTH="$REDIS_PASSWORD" exec redis-cli ping'
    );
    console.log(`Redis ${redis === 'PONG' ? 'PONG' : '无法读取'}`);
    const requestBase =
        config.CARATCRAFT_ENV === 'production'
            ? addresses.releaseBaseUrl
            : addresses.developBaseUrl;
    for (const [method, endpoint] of [
        ['POST', 'index/newGoods'],
        ['POST', 'goods/count'],
        ['GET', 'community/list?page=1&size=1'],
        ['GET', 'customization/config?goodsId=1999105'],
    ]) {
        const result = capture('curl', [
            '--silent',
            '--show-error',
            '--connect-timeout',
            '3',
            '--max-time',
            '5',
            '--request',
            method,
            '--output',
            process.platform === 'win32' ? 'NUL' : '/dev/null',
            '--write-out',
            'HTTP %{http_code} · IP %{remote_ip} · TLS %{ssl_verify_result}',
            requestBase + endpoint,
        ]);
        console.log(`${method} ${endpoint} ${result || '网络或 TLS 检查未通过'}`);
    }
    for (const service of ['platform-admin', 'platform-nginx']) {
        const mounts = docker('inspect', '--format', '{{json .Mounts}}', service);
        const uploads = (mounts ? JSON.parse(mounts) : []).find(
            (mount) =>
                mount.Destination === '/data/uploads' ||
                mount.Destination === '/usr/share/nginx/html/upload'
        );
        console.log(
            `${service} 上传 ${uploads ? `${uploads.Destination} · ${uploads.Type} · ${uploads.Name || '宿主挂载'}` : '未发现持久挂载'}`
        );
    }
    for (const name of ['apiclient_key.pem', 'wechatpay_public_key.pem']) {
        console.log(
            `本机凭据目录/${name} ${fs.existsSync(path.join(runtimeRoot, 'secrets', name)) ? '存在' : '未配置'}`
        );
    }
    for (const name of [
        'WX_MINIAPP_APPID',
        'WX_MINIAPP_SECRET',
        'WX_PAY_API_V3_KEY',
        'CARATCRAFT_DEFAULT_BUSINESS_ORG',
    ]) {
        console.log(`${name} ${config[name] ? '已配置' : '未配置'}`);
    }
}

/** 从仓库定位文件并运行生成或只读诊断. */
function main(command) {
    if (command === 'release-version') {
        const release = JSON.parse(fs.readFileSync(path.join(root, 'release.json'), 'utf8'));
        if (!/^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$/.test(release.version)) {
            throw new Error('发行版本无效');
        }
        console.log(release.version);
        return;
    }
    if (command === 'installed-deployment') {
        installedDeployment();
        return;
    } else if (command === 'provision-maintenance') {
        provisionMaintenance();
        return;
    }
    if (command === 'configure') {
        configureEnvironment();
        return;
    }
    if (!fs.existsSync(envFile)) {
        throw new Error('缺少本机配置, 请先按维护文档执行 configure');
    }
    if (command === 'prepare-miniapp') {
        prepareMiniapp(readConfig(envFile), target, releaseProfile);
        return;
    }
    if (command === 'miniapp') {
        const config = readConfig(envFile);
        const [mode, address, extra] = process.argv.slice(3);
        if (extra || (mode && !['lan', 'loopback'].includes(mode)) || (mode === 'loopback' && address)) {
            throw new Error('请选择局域网或本机模拟器');
        }
        const developer = mode ? {mode, address} : null;
        const urls = generate(config, target, readReleaseProfile(releaseProfile), developer);
        console.log(`已生成 ${target} · 当前开发地址 ${urls.developBaseUrl || '未配置'}`);
    } else if (['diagnose', 'check-config', 'repair-config'].includes(command)) {
        const policy = configurationPolicy(fs.readFileSync(envExample, 'utf8'));
        if (command === 'repair-config') {
            const added = repairConfig(envFile, policy);
            console.log(added.length ? '已追加 ' + added.join('、') : '没有可安全追加的配置项');
        }
        const config = readConfig(envFile);
        if (!reportConfiguration(config, policy, command === 'diagnose')) {
            process.exitCode = 1;
            return;
        }
        if (command === 'diagnose') {
            const addresses = resolveMiniapp(config, readReleaseProfile(releaseProfile));
            if (process.env.CARATCRAFT_CONTAINER_TOOL) {
                console.log('小程序预期地址 ' + JSON.stringify(addresses));
                let actual;
                try {
                    actual = JSON.parse(
                        fs
                            .readFileSync(target, 'utf8')
                            .split('module.exports = ')[1]
                            .trim()
                            .replace(/;$/, '')
                    );
                } catch {
                    // 本机配置缺失时由下一行明确提示, 不猜测实际地址.
                }
                console.log(
                    '小程序配置 ' +
                        (JSON.stringify(actual) === JSON.stringify(addresses)
                            ? '一致'
                            : '缺失或需重新生成')
                );
            } else {
                diagnose(config, addresses);
            }
        } else {
            console.log('启动配置检查通过');
        }
    } else {
        throw new Error('请选择 configure、miniapp、diagnose、check-config 或 repair-config');
    }
}

if (require.main === module) {
    try {
        main(process.argv[2]);
    } catch (error) {
        console.error(error.message);
        process.exitCode = 1;
    }
}

module.exports = {
    configureEnvironment,
    readConfig,
    resolveMiniapp,
    prepareMiniapp,
    generate,
    configurationPolicy,
    inspectStartup,
    repairConfig,
};
