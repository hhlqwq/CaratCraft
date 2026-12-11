const generatedFile = 'environment.local.js';
const apiPath = '/platform-framework-api/app/';

/** 生成与部署工具相同的三个小程序编译字段, 仅接受独立站点源. */
export function compileMiniappAddresses(origins, mode) {
    const develop = mode === 'off' ? '' : site(origins[mode], mode);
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
    const loopback = /^(?:localhost\.?|127\.|\[::1\])/i.test(url.hostname);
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
    return '/* 本机生成文件, 来源为平台地址版本 ' + Number(revision) + '. */\nmodule.exports = ' +
        JSON.stringify(addresses, null, 4) + ';\n';
}

/** 验证用户授予的项目目录, 只写本机忽略的生成文件. */
export async function writeMiniappConfig(directory, content) {
    if (directory.name !== 'config') throw new Error('请选择 CaratCraft 中 apps/miniapp/config 目录');
    const environment = await getProjectFile(directory, 'environment.js', 2048);
    const api = await getProjectFile(directory, 'api.js', 65536);
    if (!environment.includes("require('./environment.local.js')") || !api.includes("require('./environment.js')")) {
        throw new Error('所选目录与 CaratCraft 小程序配置不匹配');
    }
    try {
        const old = await getProjectFile(directory, generatedFile, 4096);
        if (old === content) return false;
        if (!/^\/\* 本机生成文件,[^\n]* \*\/\r?\nmodule\.exports = \{[\s\S]+\};\s*$/.test(old)) {
            throw new Error('现有配置由手工维护，请先备份并确认替换，或下载生成文件');
        }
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
    return true;
}

/** 只读与目录身份或生成标记相关的小文件. */
async function getProjectFile(directory, name, limit) {
    const handle = await directory.getFileHandle(name);
    const file = await handle.getFile();
    if (file.size > limit) throw new Error('配置文件大小异常，已停止同步');
    return file.text();
}
