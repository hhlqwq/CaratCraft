/** 判断历史本地或私网地址, 保留正常的外部素材来源. */
function privateHost(host) {
    if (host === 'localhost' || host === '[::1]') return true;
    if (!/^\d{1,3}(?:\.\d{1,3}){3}$/.test(host)) return false;
    const [first, second, ...rest] = host.split('.').map(Number);
    return [first, second, ...rest].every((part) => part <= 255) &&
        (first === 127 || first === 10 || (first === 192 && second === 168) ||
            (first === 172 && second >= 16 && second <= 31));
}

/** 把旧环境站内资源改用当前环境, 保持外部地址及素材文件名不变. */
function currentAssetAddress(value, origin) {
    if (typeof value !== 'string') return value;
    const legacy = /^https?:\/\/(\[[0-9a-f:]+\]|[^/:?#]+)(?::\d+)?(\/[^?#]*)([?#].*)?$/i.exec(value);
    const path = legacy && privateHost(legacy[1].toLowerCase()) ? legacy[2] : value;
    if (/(?:\\|%2e|%2f|%5c|(?:^|\/)\.\.?(?:\/|[?#]|$))/i.test(path)) return value;
    if (path.startsWith('/upload/')) return origin + path + (legacy?.[3] || '');
    if (path !== value && /^\/static\/images\//.test(path)) return path;
    return value;
}

/** 修正详情富文本中引用本站旧上传目录的图片, 不改正文或外部链接. */
function currentImageSources(markup, origin) {
    if (typeof markup !== 'string') return '';
    return markup.replace(/(<img\b[^<>]*?\s+src\s*=\s*)(["'])([^<>]*?)\2/gi,
        (match, prefix, quote, address) => prefix + quote + currentAssetAddress(address, origin) + quote);
}

module.exports = {currentAssetAddress, currentImageSources};
