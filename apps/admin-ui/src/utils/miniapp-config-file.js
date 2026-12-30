const generatedFile = 'environment.local.js';
const hostNetworkFile = '.miniapp-host-network.json';
const apiPath = '/platform-framework-api/app/';
const addressKeys = ['developBaseUrl', 'trialBaseUrl', 'releaseBaseUrl'];
const loopbackName = /^(?:localhost\.?|127(?:\.\d{1,3}){3}|\[::1\])$/i;
const privateIpv4 = /^(?:10\.\d{1,3}|192\.168|172\.(?:1[6-9]|2\d|3[01]))(?:\.\d{1,3}){2}$/;

/** 从后台当前可访问的入口确定临时调试来源. */
export function currentDevelopmentOrigin({hostname, origin}) {
    if (loopbackName.test(hostname)) return {mode: 'local', origin};
    return privateIpv4.test(hostname) ? {mode: 'lan', origin} : null;
}

/** 生成与部署工具相同的三个小程序编译字段, 仅接受独立站点源. */
export function compileMiniappAddresses(origins, mode, current) {
    const develop = mode === 'off' ? ''
        : mode === 'current' ? site(current?.origin, current?.mode) : site(origins[mode], mode);
    if (mode !== 'off' && !develop) throw new Error('请先设置并生效所选的开发地址');
    const addresses = {
        developBaseUrl: develop,
        trialBaseUrl: site(origins.trial, 'published'),
        releaseBaseUrl: site(origins.release, 'published'),
    };
    if (!Object.values(addresses).some(Boolean)) throw new Error('请先设置至少一个生效地址');
    return addresses;
}

/** 拒绝凭据、路径、查询及发布环境中的本地地址. */
function site(value, mode) {
    if (!value) return '';
    const url = new URL(value);
    const loopback = loopbackName.test(url.hostname);
    const valid = ['http:', 'https:'].includes(url.protocol) && !url.username && !url.password &&
        url.pathname === '/' && !url.search && !url.hash && !['0.0.0.0', '[::]'].includes(url.hostname);
    if (!valid || (mode === 'lan' && loopback) ||
        (mode === 'published' && (url.protocol !== 'https:' ||
            !/^(?:[a-z0-9-]+\.)+[a-z][a-z0-9-]*$/i.test(url.hostname) || loopback))) {
        throw new Error('地址须为满足对应环境的站点源');
    }
    return url.origin + apiPath;
}

/** 仅输出受控生成标记与固定 JSON, 浏览器不复制任何凭据. */
export function miniappFileContent(addresses, revision) {
    const version = Number(revision);
    const source = Number.isSafeInteger(version) && version > 0 ? '平台地址版本 ' + version : 'deploy/.env';
    return '/* 本机生成文件, 来源为 ' + source + '. */\nmodule.exports = ' +
        JSON.stringify(addresses, null, 4) + ';\n';
}

/** 保存浏览器授予的目录句柄, 权限由浏览器按来源管理. */
export async function miniappDirectoryHandle(directory) {
    const database = await new Promise((resolve, reject) => {
        const open = indexedDB.open('caratcraft-miniapp-directory', 1);
        open.onupgradeneeded = () => open.result.createObjectStore('settings');
        open.onsuccess = () => resolve(open.result);
        open.onerror = () => reject(open.error);
        open.onblocked = () => reject(new Error('目录关联暂不可用'));
    });
    try {
        return await new Promise((resolve, reject) => {
            const change = database.transaction('settings', directory ? 'readwrite' : 'readonly');
            const store = change.objectStore('settings');
            const request = directory ? store.put(directory, 'miniapp-config') : store.get('miniapp-config');
            change.oncomplete = () => resolve(request.result);
            change.onabort = () => reject(change.error || request.error);
        });
    } finally {
        database.close();
    }
}

/** 同一站点入口提供可用的本机或已确认局域网地址, 不扫描访客网卡. */
export function developmentTargets(active, current, network) {
    const localUrl = current?.mode === 'local' ? new URL(current.origin) : null;
    const detected = localUrl && network?.address ? localUrl.protocol + '//' + network.address + (localUrl.port ? ':' + localUrl.port : '') : null;
    return {
        ...active,
        local: current?.mode === 'local' ? current.origin : active.local,
        lan: localUrl && network ? detected || '' : (current?.mode === 'lan' ? current.origin : active.lan),
    };
}

/** 只读宿主机工具在授权项目写出的短效 IPv4, 不读取环境文件. */
export async function readHostNetwork(directory, now = Date.now()) {
    if (!directory) return null;
    if (directory.name === 'config') return {issue: 'ROOT'};
    try {
        const deploy = await directory.getDirectoryHandle('deploy');
        const raw = JSON.parse(await getProjectFile(deploy, hostNetworkFile, 160));
        const age = now / 1000 - raw.observedAt;
        if (!Number.isInteger(raw.observedAt) || age < -2 || age > 25) return {issue: 'STALE'};
        const address = typeof raw.address === 'string' && privateIpv4.test(raw.address) &&
            raw.address.split('.').every((part) => Number(part) <= 255) ? raw.address : '';
        return address ? {address} : {issue: 'OFFLINE'};
    } catch (error) {
        return {issue: error.name === 'NotAllowedError' ? 'PERMISSION' : 'MISSING'};
    }
}

/** 仅识别平台或标准脚本生成的三个字段, 不执行文件内容. */
function generatedAddresses(content) {
    const match = /^\/\* 本机生成文件, 来源为 ?(?:deploy\/\.env|超管发布地址版本 \d+|平台地址版本 \d+)\. \*\/\r?\nmodule\.exports = (\{[\s\S]+\});\s*$/.exec(content);
    if (!match) return null;
    try {
        const values = JSON.parse(match[1]);
        return Object.keys(values).length === addressKeys.length &&
            addressKeys.every((key) => typeof values[key] === 'string') ? values : null;
    } catch {
        return null;
    }
}

/** 只进入 CaratCraft 根目录下固定的小程序配置目录. */
export async function miniappConfigDirectory(directory) {
    if (directory.name !== 'config') {
        try {
            const apps = await directory.getDirectoryHandle('apps');
            const miniapp = await apps.getDirectoryHandle('miniapp');
            directory = await miniapp.getDirectoryHandle('config');
        } catch {
            throw new Error('请选择 CaratCraft 项目根目录');
        }
    }
    const environment = await getProjectFile(directory, 'environment.js', 2048);
    const api = await getProjectFile(directory, 'api.js', 65536);
    if (!environment.includes("require('./environment.local.js')") || !api.includes("require('./environment.js')")) {
        throw new Error('所选目录与 CaratCraft 小程序配置不匹配');
    }
    return directory;
}

/** 验证用户授予的项目目录, 只写本机忽略的生成文件. */
export async function writeMiniappConfig(project, content) {
    const directory = await miniappConfigDirectory(project);
    const next = generatedAddresses(content);
    if (!next) throw new Error('生成的编译配置格式不正确');
    try {
        const old = generatedAddresses(await getProjectFile(directory, generatedFile, 4096));
        if (!old) {
            throw new Error('无法识别现有配置的生成来源。请备份后再按需要替换，或下载配置另行核对');
        }
        if (addressKeys.every((key) => old[key] === next[key])) return false;
    } catch (failure) {
        if (failure.name !== 'NotFoundError') throw failure;
    }
    const file = await directory.getFileHandle(generatedFile, {create: true});
    const writer = await file.createWritable({mode: 'exclusive'});
    try {
        await writer.write(content);
        await writer.close();
    } catch (failure) {
        await writer.abort().catch(() => {});
        throw failure;
    }
    if (await getProjectFile(directory, generatedFile, 4096) !== content) {
        throw new Error('写入后的配置与预期不一致，请检查是否同时运行了配置生成脚本');
    }
    return true;
}

/** 只读与目录身份或生成标记相关的小文件. */
async function getProjectFile(directory, name, limit) {
    const handle = await directory.getFileHandle(name);
    const file = await handle.getFile();
    if (file.size > limit) throw new Error('配置文件大小异常，已停止同步');
    return file.text();
}
