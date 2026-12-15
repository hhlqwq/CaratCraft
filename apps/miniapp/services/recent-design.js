const util = require('../utils/util.js');
const api = require('../config/api.js');

/** 从本人设计列表提取近期可续编记录或最新记录, 封面只读取原快照. */
async function recentDesign(draftOnly = false) {
    const response = await util.request(api.CustomizationList, {page: 1, limit: 1, editableOnly: draftOnly},
        'POST', 'application/x-www-form-urlencoded', true);
    const records = response.data?.records;
    if (response.code !== 0 || !Array.isArray(records)) throw new Error('设计列表暂不可用');
    const row = draftOnly ? records.find((item) => item.status === 'DRAFT' && (!item.request || ['CHANGES', 'DECLINED'].includes(item.request.status))) : records[0];
    if (!row) return null;
    let previewPng = '';
    let title = '';
    try {
        const configuration = JSON.parse(row.configurationJson || '{}');
        title = configuration?.designName || row.goodsName || '';
        previewPng = configuration?.previewThumbnailPng || configuration?.previewPng || '';
    } catch {
        // 旧稿封面暂缺时仍保留本人记录的入口.
    }
    return {id: row.id, status: row.status, title, previewPng};
}

module.exports = {recentDesign};
