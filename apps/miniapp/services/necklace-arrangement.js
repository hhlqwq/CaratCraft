/** 检查有序实例上限, 每次编辑返回新数组供撤回使用. */
function edit(ids, action, index, optionId, count = 1) {
    let next = ids.slice();
    if (action === 'replace') {
        const id = Number(optionId);
        if (!Number.isSafeInteger(index) || index < 0 || index >= next.length) {
            throw new Error('请先选中要替换的材料');
        }
        if (!Number.isSafeInteger(id) || id <= 0) {
            throw new Error('材料无效');
        }
        next[index] = id;
    } else if (action === 'insert' || action === 'copy') {
        if (!Number.isSafeInteger(count) || count < 1 || next.length + count > 2048) {
            throw new Error('排列请求超过2048项处理容量');
        }
        if (action === 'copy' && (index < 0 || index >= next.length)) {
            return next;
        }
        const id = action === 'copy' ? next[index] : Number(optionId);
        if (!Number.isSafeInteger(id) || id <= 0) {
            throw new Error('材料无效');
        }
        next.splice(Math.max(0, Math.min(next.length, index + 1)), 0, ...Array(count).fill(id));
    } else if (action === 'remove') {
        if (index >= 0 && index < next.length) {
            next.splice(index, 1);
        }
    } else if (action === 'left' || action === 'right') {
        const target = index + (action === 'left' ? -1 : 1);
        if (index >= 0 && index < next.length && target >= 0 && target < next.length) {
            const value = next[index];
            next[index] = next[target];
            next[target] = value;
        }
    } else if (action === 'clear') {
        next = [];
    }
    return next;
}

/** 扩展链沿用原有稳定编码, 新材料从商家配置读取连接职责. */
function isExtender(option) {
    if (option?.componentType !== 'clasp') return false;
    try {
        return option.optionCode === 'client-extension' ||
            JSON.parse(option.materialParams || '{}')?.claspRole === 'EXTENDER';
    } catch (error) {
        return false;
    }
}

/** 从唯一的材料排列生成管理列表, 不计算二维坐标. */
function describe(ids, options) {
    const byId = new Map(options.map((option) => [Number(option.id), option]));
    return ids.map((id, index) => {
        const option = byId.get(id);
        return {index, optionId: id, name: option?.name || '已停用材料', type: option?.componentType || 'unknown', extender: isExtender(option)};
    });
}

/** 仅带穿针的悬挂配饰需要配珠, 普通吊坠和项链尾扣不参与. */
function hangerPin(option) {
    if (option?.componentType !== 'accessory') return 0;
    try {
        const params = JSON.parse(option.materialParams || '{}');
        const pin = Number(params?.hangerPinDiameterMm);
        return params?.lengthRole === 'HANGING' && Number.isFinite(pin) && pin > 0 ? pin : 0;
    } catch {
        return 0;
    }
}

/** 只推荐明确匹配的材料, 未知孔径不能当成已验证. */
function fitsHanger(option, pin) {
    if (!pin || option?.componentType !== 'pearl') return false;
    try {
        const params = JSON.parse(option.materialParams || '{}');
        const hole = Number(params?.holeDiameterMm);
        return params?.lengthRole !== 'INLINE' && Number.isFinite(hole) && hole >= pin;
    } catch {
        return false;
    }
}

/** 返回具体排列位置, 同款扣头出现多次也只处理缺珠的那一个. */
function emptyHangerIndices(ids, options) {
    const entries = new Map(options.map((item) => [Number(item.id), item]));
    const missing = [];
    ids.forEach((id, index) => {
        const pin = hangerPin(entries.get(Number(id)));
        if (pin && !fitsHanger(entries.get(Number(ids[index + 1])), pin)) missing.push(index);
    });
    return missing;
}

/** 保留原有整条项链的待配对计数校验. */
function pendingHangers(ids, options) {
    return emptyHangerIndices(ids, options).length;
}

module.exports = {edit, describe, isExtender, pendingHangers, emptyHangerIndices, fitsHanger, hangerPin};
