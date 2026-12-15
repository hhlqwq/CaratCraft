const util = require('../../utils/util.js');
const api = require('../../config/api.js');
const arrangement = require('../../services/necklace-arrangement.js');
const contact = require('../../services/contact-phone.js');
const {materialPartPhoto, materialPhotoKind} = require('../../components/necklace-3d/photo-kind.js');

/** 使用共享的历史材料图片映射并标注实际展示来源. */
function repairSeedPartImage(option) {
    option.assetUrl = materialPartPhoto(option.optionCode, option.assetUrl);
    option.photoKind = materialPhotoKind(option.assetUrl);
    // 缩略图只替换编号和默认实拍路径均匹配的预置珍珠, 详情保留原图.
    const seed = /^REF014-(P45|P70|P82|P95|P105|P110)$/.exec(option.optionCode || '');
    const file = seed && seed[1].toLowerCase();
    const path = '/static/images/material-previews/' + file;
    option.modelThumb = seed && [path + '.jpg', path + '.webp'].includes(option.assetUrl)
        ? '/static/images/material-previews/model-' + file + '.jpg' : '';
}

/** 读取商家规则, 保留缺失或不可解析状态. */
function object(text) {
    try {
        const value = JSON.parse(text || '{}');
        return value && typeof value === 'object' && !Array.isArray(value) ? value : {};
    } catch (error) {
        return {};
    }
}

/** 在页面展示时从毫米转为厘米, 草稿和交易仍使用毫米. */
function inCm(value) {
    return value === null || value === '' || value === undefined ? '' : String(Number(value) / 10);
}

/** 从厘米输入转回服务端承认的毫米精度, 保留未填写状态. */
function inMm(value) {
    return value.trim() === '' ? '' : String(Number((Number(value) * 10).toFixed(3)));
}

/** 仅在服务端算出的固定成品长度超出款式范围时提前说明, 不替代正式校验. */
function fixedLengthWarning(mm, rules) {
    const min = Number(rules?.minLengthMm);
    const max = Number(rules?.maxLengthMm);
    if (!(mm > 0 && min > 0 && max >= min) || (mm >= min && mm <= max)) return '';
    const limit = min === max ? '只支持 ' + inCm(min) : '支持 ' + inCm(min) + '–' + inCm(max);
    return '这款' + limit + ' cm，当前搭配为 ' + inCm(mm) + ' cm。请调整尾扣或链材。';
}

/** 仅按登记的来源、外形或名称分组, 不据颜色猜测产地. */
function pearlCategory(option) {
    const params = object(option.materialParams);
    const label = (params.pearlSource || '') + option.name;
    if (params.shape === '巴洛克' || label.includes('巴洛克')) return '巴洛克';
    if (label.includes('淡水')) return '淡水珍珠';
    if (label.includes('海水')) return '海水珍珠';
    return params.variety || '其他珍珠';
}

/** 同名、同颜色和形状的可用商品规格才允许切换, 保留真实材料编号. */
function sizesOf(active, options) {
    const params = object(active.materialParams);
    const name = materialCaption(active).gridName;
    if (!params.diameterMm || !params.shape || !params.color) return [];
    return options.filter((item) => {
        const other = object(item.materialParams);
        return !item.referenceOnly && other.diameterMm > 0 && other.shape === params.shape &&
            other.color === params.color && other.variety === params.variety && materialCaption(item).gridName === name;
    }).map((item) => ({id: item.id, label: materialCaption(item).gridSize || item.sizeLabel,
        diameter: object(item.materialParams).diameterMm, current: item.id === active.id}))
        .sort((a, b) => a.diameter - b.diameter);
}

/** 按真实穿孔或挂点尺寸读取页面交互所需的规格. */
function optionSize(type, params) {
    return type === 'chain' ? params.lengthMm : type === 'pearl' ? params.diameterMm : params.spanMm;
}

/** 消费者链材名称只保留颜色和款式, 规格继续从服务端核对. */
function materialName(option, params) {
    const name = option.name || '';
    if (option.componentType !== 'chain') return name;
    if (params.carrierKind === 'WIRE') return '串珠钢丝';
    return name.replace(/(?:\s*[·/，,、（(]?\s*(?:[ØΦφ]\s*)?\d+(?:\.\d+)?\s*(?:cm|mm|厘米|毫米)\s*[）)]?)+$/i, '')
        .replace(/\s*[oＯ]\s*字链/i, 'O字链').trim() || '链材';
}

/** 已登记的尺寸用于选材提示, 缺项和最终工艺仍由服务端校验. */
function materialFitHint(option, carrier, hanger) {
    if (!carrier) return {};
    const part = object(option.materialParams);
    const pearl = option.componentType === 'pearl';
    if (!pearl && !(option.componentType === 'accessory' && part.lengthRole === 'INLINE')) return {};
    const pin = arrangement.hangerPin(hanger);
    if (pearl && pin && part.lengthRole !== 'INLINE') {
        if (!Number.isFinite(part.holeDiameterMm)) return {fitLabel: '尺寸待确认', fitHint: '扣头配合尺寸待确认'};
        return part.holeDiameterMm < pin
            ? {fitLabel: '扣针过粗', fitHint: '珠孔小于扣头穿针，建议换扣头'}
            : {fitLabel: '可配当前扣头', fitHint: '可配当前扣头'};
    }
    if (part.lengthRole === 'HANGING') return {};
    const base = object(carrier.materialParams);
    const wire = base.carrierKind === 'WIRE';
    const width = wire ? base.wireDiameterMm : base.endDiameterMm;
    if (!Number.isFinite(part.holeDiameterMm) || !Number.isFinite(width) || part.holeDiameterMm <= 0 || width <= 0) {
        return {fitLabel: '尺寸待确认', fitHint: wire ? '穿孔或钢丝直径待确认' : '穿孔或链端尺寸待确认'};
    }
    if (part.holeDiameterMm >= width) return {};
    return {
        cannotThread: true,
        fitLabel: '不适合直穿',
        fitHint: wire ? '穿孔太小，穿不过这根钢丝。请换一款孔更大的材料。'
            : '穿孔太小，穿不过这条链的链头。请换一款孔更大的材料。',
    };
}

/** 网格仅显示简短的适配结论与参考图类型, 详情保留完整说明和来源. */
function optionHints(option, carrier, active) {
    const photoLabel = /三维|结构/.test(option.photoKind || '') ? option.photoKind : '';
    return {fitHint: '', fitLabel: '', cannotThread: false, ...materialFitHint(option, carrier, active),
        photoLabel, ...materialCaption(option)};
}

/** 选中栏和材料格共用短名称与完整规格, 避免毫米单位单独折行. */
function materialCaption(option) {
    const name = (option.displayName || option.name || '').trim();
    const spec = name.match(/^(\S.*?)\s*(\d+(?:\.\d+)?(?:\s*[–-]\s*\d+(?:\.\d+)?)?)\s*mm$/i);
    const gridName = spec ? spec[1].trim() : name;
    const gridSize = spec ? spec[2] + ' mm' : '';
    const compact = option.componentType === 'pearl' && /^(淡水|海水).{2,}$/.test(gridName)
        ? gridName.slice(2) : gridName;
    const shortName = compact.replace(/^白色水滴珠$/, '水滴珠').replace(/^紫色近圆珠$/, '紫近圆珠');
    return {gridName, gridSize, shortName};
}

/** 根据服务端剩余空间和配置时的库存计算可追加件数. */
function additionalCapacity(option, type, rules, sizing, used) {
    const params = object(option.materialParams);
    const wire = type === 'chain' && params.carrierKind === 'WIRE';
    const shownSize = wire ? params.wireDiameterMm : optionSize(type, params);
    const span = params.lengthRole === 'HANGING' ? params.mountSpanMm || shownSize :
        type === 'pearl' ? params.axialMm || shownSize : shownSize;
    const spacing = Number(sizing?.spacingMm ?? rules.spacingMm) || 0;
    const remaining = sizing?.remainingCapacityMm;
    const lengthLimited = (type === 'pearl' || type === 'accessory') &&
        Number.isFinite(remaining) && Number.isFinite(span) && span > 0;
    let space = null;
    if (lengthLimited) {
        const first = sizing.placedCount ? 0 : spacing;
        space = sizing.capacityReady === false ? 0 :
            Math.max(0, Math.floor((remaining + first + 1e-9) / (span + spacing)));
    }
    const available = option.availableInstances;
    const stock = Number.isInteger(available) ? Math.max(0, available - used) : null;
    return {
        sizeLabel: Number.isFinite(shownSize) ?
            (type === 'chain' && !wire ? inCm(shownSize) + ' cm' : shownSize + ' mm') :
            (Number.isFinite(params.candidateDiameterMinMm) && Number.isFinite(params.candidateDiameterMaxMm)
                ? params.candidateDiameterMinMm + '–' + params.candidateDiameterMaxMm + ' mm' : '尺寸待商家确认'),
        addable: [space, stock].filter((count) => count !== null).reduce((a, b) => a === null ? b : Math.min(a, b), null),
        lengthCapacity: type === 'pearl' ? space : null,
        stockCapacity: stock,
        instanceUnit: type === 'pearl' ? ' 颗' : type === 'chain' ? ' 条' : ' 件',
        limitReason: stock !== null && (space === null || stock <= space) ? '库存不足' : '超出当前链身可用长度',
    };
}

/** 为账号切换创建全新的编辑状态, 不迁移其他账号的私人输入. */
function initialDesignerState() {
    return {
        goodsId: 0,
        checkingEdit: false,
        editConflict: null,
        materialInfo: null,
        editMode: 'insert',
        flowStage: 'edit',
        resolvingDefaults: false,
        previewFullscreen: false,
        previewPanMode: false,
        drawerOpen: true,
        materialsExpanded: false,
        accessoryView: '',
        activeMaterial: null,
        basisShowLengthGuide: false,
        basisChainLengths: [],
        basisChainFamily: '',
        confirmationLines: [],
        basisEditing: false,
        basisChain: 0,
        basisClasp: 0,
        basisTarget: '',
        basisRange: null,
        basisChoices: [],
        basisBusy: false,
        basisError: '',
        notes: '',
        designPhone: '',
        designPhoneGrant: '',
        designContactConsent: false,
        manualDesignPhone: '',
        designPhoneError: '',
        useAccountPhone: false,
        confirmAnchor: '',
        authorizingDesign: false,
        showTools: false,
        showBatch: false,
        panelAnchor: '',
        activeType: '',
        draftId: null,
        draftVersion: null,
        componentGroups: [],
        selectedOptionIds: [],
        selectedOptionNames: [],
        canRedo: false,
        arrangementOptionIds: [],
        arrangementNodes: [],
        emptyHangers: [],
        pairing: false,
        lengthRules: {},
        layoutSpacingMm: 0,
        layoutOffsetMm: 0,
        pearlCount: 0,
        pendantIndex: -1,
        estimatedLengthCm: '',
        wearingClearanceCm: '',
        neckCm: '',
        targetCm: '',
        addCount: 1,
        activeIndex: -1,
        copyCount: 1,
        canUndo: false,

        engraving: '',
        neckCircumferenceMm: '',
        targetLengthMm: '',
        quote: {},
        quoting: false,
        quoteError: '',
        primaryProductId: 0,
        saving: false,
        productConfig: {},
        loadingConfig: false,
        configError: '',
        showOptional: false,
        activeGroupType: '',
        activeGroupName: '',
        activeGroupRequired: false,
        activeGroupHasSelection: false,
        activeOptions: [],
        materialVariants: [],
        activeMaterialVariant: '',

        activeName: '',
        showSizing: false,
        showDetail: false,
        referencePreferences: ['贴颈', '锁骨', '宽松'],
        referencePreferenceIndex: 1,
        referenceLoading: false,
        referenceError: '',
        referenceResult: null,
    };
}

/** 从添加、撤销、恢复草稿或确认作品进入同一个配珠面板. */
function hangerSelection(index) {
    return {
        activeIndex: index, activeGroupType: 'pearl', activeMaterialVariant: '', accessoryView: '',
        drawerOpen: true, panelAnchor: 'editor-materials', editMode: 'insert', showBatch: false,
        addCount: 1, showTools: false, showSizing: false,
    };
}

/** 只接受可靠的正整数路由编号. */
function positiveId(value) {
    const id = Number(value);
    return Number.isSafeInteger(id) && id > 0 ? id : 0;
}

Page({
    data: initialDesignerState(),

    /** 偏好仅映射固定比较组, 不将用户文本拼成提示词或公式. */
    changeReferencePreference(event) {
        const index = Number(event.detail.value);
        if (!Number.isInteger(index) || index < 0 || index > 2) {
            return;
        }
        this.invalidateReference();
        this.setData({referencePreferenceIndex: index});
    },

    /** 参数、商品或账号变化时废弃参考, 保留用户正在编辑的设计. */
    invalidateReference() {
        this._referenceSeq = (this._referenceSeq || 0) + 1;
        this.setData({referenceResult: null, referenceError: '', referenceLoading: false});
    },

    /** 请求第一方规则参考, 不发送身高体重, 不自动采用长度或材料. */
    requestReference() {
        if (
            this.data.referenceLoading ||
            this.data.loadingConfig ||
            this.data.saving ||
            this.data.configError
        ) {
            return Promise.resolve();
        }
        const text = String(this.data.neckCircumferenceMm).trim();
        const neck = text === '' ? null : Number(text);
        if (
            neck !== null &&
            (!/^\d+(\.\d)?$/.test(text) || !Number.isFinite(neck) || neck < 200 || neck > 800)
        ) {
            this.setData({referenceError: '实测颈围须为 20 到 80 cm，最多两位小数'});
            return Promise.resolve();
        }
        const seq = (this._referenceSeq = (this._referenceSeq || 0) + 1);
        const goodsId = this.data.goodsId;
        const token = wx.getStorageSync('token') || '';
        const current = () =>
            seq === this._referenceSeq &&
            goodsId === this.data.goodsId &&
            !this._unloaded &&
            token === (wx.getStorageSync('token') || '');
        this.setData({referenceLoading: true, referenceError: '', referenceResult: null});
        return util
            .request(
                api.CustomizationReference,
                {
                    goodsId,
                    neckCircumferenceMm: neck,
                    preference: ['SHORT', 'MEDIUM', 'LONG'][this.data.referencePreferenceIndex],
                },
                'POST',
                'application/json'
            )
            .then((res) => {
                if (!current()) {
                    return;
                }
                if (
                    res.code !== 0 ||
                    !res.data ||
                    res.data.goodsId !== goodsId ||
                    !Array.isArray(res.data.lengthsMm)
                ) {
                    throw new Error(res.msg || '参考结果不可用, 请重试');
                }
                this.setData({
                    referenceLoading: false,
                    referenceResult: {
                        ...res.data,
                        lengthsLabel: res.data.lengthsMm
                            .map((length) => Number(length) / 10)
                            .join(' / '),
                        materialNames: (res.data.materials || [])
                            .slice(0, 12)
                            .map((material) => material.name)
                            .join('、'),
                        materialCount: (res.data.materials || []).length,
                    },
                });
            })
            .catch((error) => {
                if (current()) {
                    this.setData({
                        referenceLoading: false,
                        referenceError: error.message || '参考暂不可用, 可继续手动设计',
                    });
                }
            });
    },

    /** 采用用户主动选定的参考长度, 重新报价且保留现有材料. */
    applyReference(event) {
        const mm = Number(event.currentTarget.dataset.mm);
        if (!this.data.saving && this.data.referenceResult?.lengthsMm?.includes(mm)) {
            return this.applyCandidate(this.data.arrangementOptionIds, {
                targetCm: inCm(mm),
                targetLengthMm: String(mm),
            });
        }
    },

    /** 用原始输入比较未保存变更, 不把异步报价当作用户编辑. */
    designFingerprint() {
        return JSON.stringify([
            this.data.arrangementOptionIds,
            this.data.layoutSpacingMm,
            this.data.layoutOffsetMm,
            this.data.engraving,
            this.data.notes,
            this.data.neckCircumferenceMm,
            this.data.targetLengthMm,
        ]);
    },

    /** 控制系统返回, 仅在本页有未保存设计时提示. */
    syncExitProtection() {
        const dirty = Boolean(this._savedDesign && this.designFingerprint() !== this._savedDesign);
        if (dirty === this._exitProtected) return;
        this._exitProtected = dirty;
        if (dirty) {
            wx.enableAlertBeforeUnload?.({message: '当前设计尚未保存，离开后将丢弃修改。'});
        } else {
            wx.disableAlertBeforeUnload?.();
        }
    },

    /** 返回选择款式, 不让深链接覆盖当前打开的编辑状态. */
    changeStyle() {
        if (this.data.saving || this.data.checkingEdit) return;
        const leave = () => {
            wx.disableAlertBeforeUnload?.();
            wx.switchTab({url: '/pages/diy/index', fail: () => {
                this._exitProtected = false;
                this.syncExitProtection();
            }});
        };
        if (!this._savedDesign || this.designFingerprint() === this._savedDesign) {
            leave();
            return;
        }
        wx.showModal({
            title: '返回选款',
            content: '当前改动尚未保存，是否返回选款？',
            confirmText: '返回选款',
            success: ({confirm}) => { if (confirm) leave(); },
        });
    },

    /** 重新读取公开作品, 不使用原用户的草稿、私人尺寸或刻字. */
    async loadCommunityDesign(postId) {
        const sequence = (this._snapshotSeq = (this._snapshotSeq || 0) + 1);
        this._configSeq = (this._configSeq || 0) + 1;
        this.setData({loadingConfig: true, configError: ''});
        const current = () => sequence === this._snapshotSeq && !this._unloaded;
        try {
            const response = await util.request(api.CommunityBase + 'detail', {id: postId}, 'GET');
            if (!current()) return;
            const design = object(response.data?.designJson);
            const goodsId = Number(design.goodsId);
            if (response.code !== 0 || !Number.isSafeInteger(goodsId) || goodsId <= 0 ||
                !Array.isArray(design.arrangement) || !design.arrangement.length ||
                !design.arrangement.every((part) => part.componentType && part.optionCode)) {
                throw new Error(response.msg || '该公开作品暂不可制作同款');
            }
            this._sourcePost = postId;
            this.setData({goodsId, draftId: null, draftVersion: null});
            return this.loadConfig({
                publicMaterials: design.arrangement,
                layoutSpacingMm: design.spacingMm,
                layoutOffsetMm: design.offsetMm,
                targetLengthMm: design.targetLengthMm,
            });
        } catch (error) {
            if (current()) {
                this.setData({loadingConfig: false, configError: error.message || '公开设计加载失败'});
            }
        }
    },

    /** 加载定制商品配置 / Loads custom product configuration. */
    loadConfig(restoredConfiguration, frozenComponents = []) {
        this._snapshotSeq = (this._snapshotSeq || 0) + 1;
        this.invalidateReference();

        const configSeq = (this._configSeq = (this._configSeq || 0) + 1);
        const requestedGoodsId = this.data.goodsId;
        this._quoteSeq = (this._quoteSeq || 0) + 1;
        this.setData({
            loadingConfig: true,
            configError: '',
            componentGroups: [],
            saving: false,
            quote: {},
            primaryProductId: 0,
        });
        return util
            .request(api.CustomizationConfig, {goodsId: requestedGoodsId}, 'GET')
            .then((res) => {
                if (configSeq !== this._configSeq || requestedGoodsId !== this.data.goodsId) {
                    return;
                }
                if (res.code !== 0) {
                    this.setData({
                        loadingConfig: false,
                        configError: res.msg || '该商品暂不可定制',
                    });
                    return;
                }
                this._recreatedStyle = Boolean(this._entry?.postId || restoredConfiguration?.recreatedStyle);
                const title = this._recreatedStyle ? '同款设计' : this._freeStyle || restoredConfiguration?.freeStyle ? '自由设计' : res.data.goodsName;
                if (title) wx.setNavigationBarTitle({title});
                const groups = {};
                const groupNames = {
                    pearl: '珍珠',
                    clasp: '尾扣',
                    accessory: '配饰',
                    chain: '链条',
                };
                const primaryTypes = String((res.data.product || {}).requiredComponentTypes || '')
                    .split(',')
                    .map(function (type) {
                        return type.trim();
                    })
                    .filter(Boolean);
                const live = res.data?.options || [];
                const frozen = new Map(frozenComponents.map((item) => [Number(item.optionId), item]));
                const reference = (res.data?.referenceOptions || []).map((item) => ({...item, referenceOnly: true}));
                const options = live.concat(reference);
                if (!options.length) {
                    this.setData({loadingConfig: false, configError: '商家尚未配置可选组件'});
                    return;
                }
                if (
                    primaryTypes.some((type) => Object.keys(groupNames).indexOf(type) < 0) ||
                    options.some(
                        (option) => Object.keys(groupNames).indexOf(option.componentType) < 0
                    )
                ) {
                    this.setData({
                        loadingConfig: false,
                        configError: '材料分类尚未升级, 请商家按四类材料重新配置',
                    });
                    return;
                }
                options.forEach(function (option) {
                    const prior = frozen.get(Number(option.id));
                    option.visual = prior?.visual || res.data.visualVersions?.[option.id];
                    repairSeedPartImage(option);
                    const params = object(option.materialParams);
                    option.materialVariant = option.componentType === 'pearl' ? pearlCategory(option) : params.variety || params.chainStyle?.replace(/^o字链$/i, 'O字链') ||
                        ((option.componentType === 'clasp' || option.componentType === 'accessory') ? option.name : '');
                    option.displayName = materialName(option, params);
                    if (option.componentType === 'clasp' && /^\/static\/images\/designer\/layers\/chain-/i.test(option.assetUrl || '')) {
                        option.assetUrl = '';
                    }
                    option.availableInstances = res.data.availableInstances?.[option.id];
                    if (!groups[option.componentType]) {
                        groups[option.componentType] = {
                            type: option.componentType,
                            name: groupNames[option.componentType] || option.componentType,
                            required: primaryTypes.indexOf(option.componentType) >= 0,
                            primary: primaryTypes.indexOf(option.componentType) >= 0,
                            options: [],
                        };
                    }
                    groups[option.componentType].options.push(option);
                });
                const componentGroups = Object.keys(groups).map(function (key, index) {
                    return groups[key];
                });
                const groupOrder = ['pearl', 'accessory', 'chain', 'clasp'];
                componentGroups.sort(function (left, right) {
                    return groupOrder.indexOf(left.type) - groupOrder.indexOf(right.type);
                });
                let step = 0;
                componentGroups.forEach(function (group) {
                    if (group.primary) {
                        group.step = ++step;
                    }
                });
                restoredConfiguration = restoredConfiguration || (this._freeStyle ? null : res.data.preset);
                if (restoredConfiguration?.needsReview) {
                    this.setData({loadingConfig: false, configError: '模板的材料与排列需要商家核对，可返回选择其他模板。'});
                    return;
                }
                const publicMaterials = restoredConfiguration?.publicMaterials;
                const resolveDefaults = !this._entry?.copy && !this.data.draftId && !publicMaterials;
                const restoredOptionIds = publicMaterials ? publicMaterials.map((part) =>
                    Number(options.find((option) => !option.referenceOnly &&
                        option.componentType === part.componentType && option.optionCode === part.optionCode)?.id)
                ) :
                    restoredConfiguration &&
                    (restoredConfiguration.arrangementOptionIds || restoredConfiguration.optionIds)
                        ? (
                              restoredConfiguration.arrangementOptionIds ||
                              restoredConfiguration.optionIds
                          ).map(function (id) {
                              return Number(id);
                          })
                        : [];
                if (
                    restoredOptionIds.some(function (id) {
                        return !options.some(function (option) {
                            return Number(option.id) === id;
                        });
                    })
                ) {
                    this.setData({
                        loadingConfig: false,
                        configError: publicMaterials ? '同款作品使用的部分材料已经停用，可换款重新搭配。' :
                            '原草稿包含已停用材料，已保留原设计，请联系客服核对或新建设计',
                    });
                    return;
                }
                const selectedOptionIds = [];
                componentGroups.forEach(function (group) {
                    group.options.forEach(function (option) {
                        option.selected = restoredOptionIds.indexOf(Number(option.id)) >= 0;
                        if (option.selected) {
                            selectedOptionIds.push(Number(option.id));
                        }
                    });
                    if (
                        !restoredConfiguration && !this._freeStyle &&
                        (group.type === 'clasp' && group.required || group.type === 'chain' && group.options.filter((item) => !item.referenceOnly).length === 1) &&
                        !group.options.some(function (option) {
                            return option.selected;
                        }) &&
                        group.options.length > 0
                    ) {
                        const option = group.options.find((item) => !item.referenceOnly && !arrangement.isExtender(item));
                        if (option) {
                            option.selected = true;
                            selectedOptionIds.push(Number(option.id));
                        }
                    }
                    group.hasSelection = group.options.some(function (option) {
                        return option.selected;
                    });
                });
                this.setData({
                    componentGroups: componentGroups,
                    selectedOptionIds: selectedOptionIds,
                    selectedOptionNames: this.getSelectedOptionNames(
                        componentGroups,
                        selectedOptionIds
                    ),
                    notes: restoredConfiguration?.notes || '',
                    engraving:
                        restoredConfiguration && restoredConfiguration.engraving
                            ? restoredConfiguration.engraving
                            : '',
                    neckCircumferenceMm:
                        restoredConfiguration && restoredConfiguration.neckCircumferenceMm != null
                            ? String(restoredConfiguration.neckCircumferenceMm)
                            : '',
                    targetLengthMm:
                        restoredConfiguration && restoredConfiguration.targetLengthMm != null
                            ? String(restoredConfiguration.targetLengthMm)
                            : '',
                    primaryProductId: res.data.primaryProductId,
                    productConfig: res.data.product,
                    lengthRules: object(res.data.product?.lengthRules),
                    layoutSpacingMm: Number(restoredConfiguration?.layoutSpacingMm) || 0,
                    layoutOffsetMm: Number(restoredConfiguration?.layoutOffsetMm) || 0,
                    neckCm: inCm(restoredConfiguration?.neckCircumferenceMm),
                    targetCm: inCm(restoredConfiguration?.targetLengthMm),
                    resolvingDefaults: resolveDefaults,
                    loadingConfig: false,
                    configError: '',
                    activeIndex: -1,
                    activeMaterialVariant: '',
                    editMode: 'insert',
                    activeGroupType: !restoredConfiguration && groups.chain && groups.chain.options.length > 1
                        ? 'chain' : (groups.pearl ? 'pearl' : componentGroups[0]?.type || ''),
                });
                this._history = [];
                this._redo = [];
                const initialIds = restoredConfiguration ? restoredOptionIds : selectedOptionIds;
                if (resolveDefaults) {
                    // 自动选材先准备排列, 由基础条件确认后统一提交本次估价.
                    this.setArrangement(initialIds, false);
                    this.refreshActiveGroup();
                } else {
                    const review = this._reviewDraft && restoredConfiguration && !publicMaterials;
                    this._reviewDraft = false;
                    const refreshed = this.updateArrangement(initialIds, false);
                    if (review) {
                        // 仅本次草稿的估价返回时进入确认页, 离页、换号或手动编辑后不抢占操作.
                        const quoteSeq = this._quoteSeq;
                        refreshed.then(() => {
                            if (!this._unloaded && quoteSeq === this._quoteSeq && configSeq === this._configSeq &&
                                !this.data.quoteError && this.data.flowStage === 'edit' && !this.data.basisEditing) {
                                this.submitDesign();
                            }
                        });
                    }
                }
                this._savedDesign = this.designFingerprint();
                this.syncExitProtection();
                if (resolveDefaults) this.startWithDefaults(res.data.preset);
                else if (publicMaterials) this.setData({flowStage: 'edit', basisEditing: false});
            })
            .catch((error) => {
                if (configSeq !== this._configSeq || requestedGoodsId !== this.data.goodsId) {
                    return;
                }
                this.setData({
                    loadingConfig: false,
                    configError:
                        error && error.message ? error.message : '定制配置加载失败，请稍后重试',
                });
            });
    },

    /** 加载本人设计快照并恢复选项 / Loads an owned snapshot and restores its choices. */
    loadDesignSnapshot(snapshotId) {
        const seq = (this._snapshotSeq = (this._snapshotSeq || 0) + 1);
        this._configSeq = (this._configSeq || 0) + 1;
        this._quoteSeq = (this._quoteSeq || 0) + 1;
        this.setData({
            loadingConfig: true,
            configError: '',
            quote: {},
            saving: false,
            draftId: snapshotId,
            draftVersion: null,
        });
        return util
            .request(api.CustomizationDetail, {snapshotId: snapshotId})
            .then((res) => {
                if (seq !== this._snapshotSeq || this._unloaded) {
                    return;
                }
                if (res.code !== 0) {
                    this.setData({loadingConfig: false, configError: res.msg || '设计加载失败'});
                    return;
                }
                if (!res.data || res.data.status !== 'DRAFT') {
                    this.setData({
                        loadingConfig: false,
                        configError: '该设计已锁定或下单，无法继续编辑',
                    });
                    return;
                }
                try {
                    const configuration = JSON.parse(res.data.configurationJson || '{}');
                    this._freeStyle = configuration.freeStyle === true;
                    this._draftHasPreview = Boolean(configuration.previewPng);
                    const goodsId = Number(res.data.goodsId || configuration.goodsId || 0);
                    if (!goodsId) {
                        throw new Error('设计缺少商品信息');
                    }
                    this.setData({
                        goodsId: goodsId,
                        draftId: this._entry?.copy ? null : res.data.id,
                        draftVersion: this._entry?.copy ? null : res.data.version,
                    });
                    const components = object(res.data.priceBreakdownJson).components;
                    return this.loadConfig(configuration, Array.isArray(components) ? components : []);
                } catch (error) {
                    this.setData({
                        loadingConfig: false,
                        configError: error && error.message ? error.message : '设计配置解析失败',
                    });
                }
            })
            .catch((error) => {
                if (seq !== this._snapshotSeq || this._unloaded) {
                    return;
                }
                this.setData({
                    loadingConfig: false,
                    configError:
                        error && error.message ? error.message : '设计加载失败，请稍后重试',
                });
            });
    },

    /** 重新加载定制配置 / Reloads customizer configuration. */
    retryLoadConfig() {
        if (this._entry.snapshotId && !this._sessionToken) {
            this.openLogin();
            return;
        }
        if (this._entry.postId) {
            return this.loadCommunityDesign(this._entry.postId);
        }
        const snapshotId = this.data.draftId || (this._entry.copy && this._entry.snapshotId);
        if (snapshotId) {
            this.loadDesignSnapshot(snapshotId);
        } else {
            this.loadConfig();
        }
    },

    /** 优先使用款式自己的基础配置, 只在无法核对时请顾客选择. */
    async startWithDefaults(preset) {
        const config = this._configSeq;
        try {
            await this.openBasis(false, preset);
            if (config !== this._configSeq || this._unloaded) return;
            if (this.data.basisChain && this.data.basisTarget) await this.confirmBasis();
            if (config === this._configSeq && this.data.flowStage === 'edit') {
                this._savedDesign = this.designFingerprint();
                this.syncExitProtection();
            }
        } finally {
            if (config === this._configSeq && !this._unloaded) this.setData({resolvingDefaults: false});
        }
    },

    /** 进入基础确认或在保持当前作品的情况下更改基础条件. */
    openBasis(editing = true, preset) {
        const chain = this.data.arrangementNodes.find((node) => node.type === 'chain');
        const clasp = this.data.arrangementNodes.find((node) => node.type === 'clasp' && !node.extender);
        const basisChains = this.data.componentGroups.find((group) => group.type === 'chain')?.options
            .filter((item) => !item.referenceOnly)
            .map((item) => {
                const physical = object(item.materialParams);
                const description = physical.carrierKind === 'WIRE' ? '可裁剪，适合连续串珠'
                    : physical.chainStyle === '肖邦链' ? '链节紧密，适合吊坠搭配'
                      : /O\s*字链/i.test(physical.chainStyle || '') ? '圆环相扣，适合轻盈的混搭' : '';
                return {...item, name: item.displayName, description};
            }) || [];
        const basisClasps = this.data.componentGroups.find((group) => group.type === 'clasp')?.options
            .filter((item) => !item.referenceOnly && !arrangement.isExtender(item)) || [];
        const usableChains = basisChains.filter((option) => option.availableInstances == null || option.availableInstances > 0);
        const presetIds = new Set((preset?.arrangementOptionIds || preset?.optionIds || []).map(Number));
        const defaultChain = usableChains.find((option) => presetIds.has(Number(option.id)))
            || usableChains.find((option) => object(option.materialParams).carrierKind !== 'WIRE')
            || usableChains[0];
        const chainId = chain?.optionId || (!editing ? defaultChain?.id : 0) || 0;
        const requiredClasp = this.data.componentGroups.some((group) => group.type === 'clasp' && group.required);
        const usableClasps = basisClasps.filter((option) => option.availableInstances == null || option.availableInstances > 0);
        const defaultClasp = usableClasps.find((option) => presetIds.has(Number(option.id)))
            || (requiredClasp ? usableClasps[0] : null);
        const firstByName = new Map();
        for (const option of [...usableChains, ...basisChains]) {
            if (!firstByName.has(option.name)) firstByName.set(option.name, option.id);
        }
        for (const option of basisChains) option.familyFirst = firstByName.get(option.name) === option.id;
        this.setData({
            materialsExpanded: false,
            basisEditing: editing,
            drawerOpen: true,
            basisShowLengthGuide: false,
            flowStage: editing ? 'edit' : 'basis',
            basisChains, basisClasps,
            basisChain: chainId,
            basisClasp: clasp?.optionId || (!editing ? defaultClasp?.id : 0) || 0,
            basisTarget: this.data.targetCm || (!editing ? inCm(preset?.targetLengthMm) : ''),
            basisError: '',
            basisRange: null,
            basisChoices: [],
            basisChainLengths: this.chainLengths(basisChains, chainId),
            basisHint: basisChains.find((option) => option.id === chainId)?.description || '',
            basisChainFamily: basisChains.find((option) => option.id === chainId)?.name || '',
            panelAnchor: '',
        });
        if (chainId) return this.readBasis();
    },

    /** 在编辑页保留作品取景并打开基础调整区. */
    editBasis() {
        if (!this.data.saving && !this.data.checkingEdit) this.openBasis(true);
    },

    /** 读取表单中指定链材, 暂存变更不改动原排列. */
    selectBasisPart(event) {
        const {kind, id, family} = event.currentTarget.dataset;
        if (family && this.data.basisChainFamily === family) return;
        const key = kind === 'clasp' ? 'basisClasp' : 'basisChain';
        this.setData({[key]: Number(id), basisRange: null, basisChoices: [], basisError: '',
            basisHint: kind === 'clasp' ? this.data.basisHint :
                this.data.basisChains.find((option) => Number(option.id) === Number(id))?.description || '',
            basisChainFamily: kind === 'clasp' ? this.data.basisChainFamily :
                this.data.basisChains.find((option) => Number(option.id) === Number(id))?.name || '',
            basisChainLengths: this.chainLengths(this.data.basisChains, kind === 'clasp' ? this.data.basisChain : Number(id))});
        if (this.data.basisChain) this.readBasis();
    },

    /** 同一名称的链材按实际在售尺寸列出, 成品长度仍读服务端结果. */
    chainLengths(chains, id) {
        const name = chains.find((chain) => Number(chain.id) === Number(id))?.name;
        return chains.filter((chain) => chain.name === name)
            .map((chain) => ({id: chain.id, label: inCm(object(chain.materialParams).lengthMm)}))
            .filter((chain) => chain.label);
    },

    /** 把链材和主尾扣替换到原位置, 其余材料及排列完全保留. */
    basisArrangement() {
        const ids = this.data.arrangementOptionIds.slice();
        const replace = (node, id, front) => {
            if (node) ids.splice(ids.indexOf(node.optionId), 1, ...(id ? [id] : []));
            else if (id && front) ids.unshift(id);
            else if (id) ids.push(id);
        };
        replace(this.data.arrangementNodes.find((node) => node.type === 'chain'), this.data.basisChain, true);
        replace(this.data.arrangementNodes.find((node) => node.type === 'clasp' && !node.extender),
            this.data.basisClasp, false);
        return ids;
    },

    /** 使用原有请求契约核对基础条件, 目标长度始终为毫米. */
    async basisRequest(ids, targetLengthMm) {
        const res = await util.request(api.CustomizationBasis, {
            goodsId: this.data.goodsId, arrangementOptionIds: ids, targetLengthMm,
            neckCircumferenceMm: this.data.neckCircumferenceMm === '' ? null : Number(this.data.neckCircumferenceMm),
            layoutSpacingMm: this.data.layoutSpacingMm || null,
            layoutOffsetMm: this.data.layoutOffsetMm || null,
        }, 'POST', 'application/json', true);
        if (res.code !== 0 || !res.data) throw new Error(res.msg || '基础条件暂不可核对，请重试');
        return res.data;
    },

    /** 固定链只显示服务端核准的长度, 钢丝建议限定在当前材料可达范围. */
    async readBasis() {
        const sequence = this._basisSeq = (this._basisSeq || 0) + 1;
        const config = this._configSeq;
        const current = () => sequence === this._basisSeq && config === this._configSeq && !this._unloaded;
        this.setData({basisBusy: true, basisError: ''});
        try {
            const result = await this.basisRequest(this.basisArrangement(), null);
            if (!current()) return;
            const {adjustable, fixedLengthMm, minLengthMm, maxLengthMm} = result;
            const choices = adjustable && minLengthMm != null && maxLengthMm != null
                ? [380, 400, 420, 450, 500, 550, 600].filter((mm) => mm >= minLengthMm && mm <= maxLengthMm)
                    .map(inCm)
                : [];
            const prior = this.data.basisTarget;
            const target = adjustable ? (Number(prior) * 10 >= minLengthMm && Number(prior) * 10 <= maxLengthMm
                ? prior : (choices.includes('45') ? '45' : (choices[0] || inCm(minLengthMm)))) : inCm(fixedLengthMm);
            const warning = adjustable ? '' : fixedLengthWarning(fixedLengthMm, this.data.lengthRules);
            this.setData({
                basisRange: {...result, blocked: Boolean(warning)}, basisChoices: choices,
                basisTarget: target, basisError: warning,
            });
        } catch (error) {
            if (current()) this.setData({basisError: error.message || '基础条件读取失败，请重试'});
        } finally {
            if (current()) this.setData({basisBusy: false});
        }
    },

    /** 顾客输入厘米, 提交时集中验证. */
    inputBasis(event) {
        this.setData({basisTarget: event.detail.value});
    },

    /** 点击常见尺寸可复用服务端已筛选的长度. */
    selectBasisLength(event) {
        this.setData({basisTarget: String(event.currentTarget.dataset.cm)});
    },

    /** 佩戴位置参考只帮助理解, 不参与可制长度和规格计算. */
    toggleBasisLengthGuide() {
        this.setData({basisShowLengthGuide: !this.data.basisShowLengthGuide});
    },

    /** 取消基础编辑保留原设计. */
    closeBasis() {
        this._basisSeq = (this._basisSeq || 0) + 1;
        this.setData({basisEditing: false, basisBusy: false, basisError: ''});
    },

    /** 确认后同时校核基础长度与当前作品, 通过才更新实际设计. */
    async confirmBasis() {
        if (this.data.basisBusy || this.data.basisRange?.blocked || this.data.saving || this.data.checkingEdit) return;
        const target = inMm(String(this.data.basisTarget));
        if (!this.data.basisChain || !(Number(target) > 0)) {
            this.setData({basisError: '请选择基础链材并确认成品长度'});
            return;
        }
        const sequence = this._basisSeq = (this._basisSeq || 0) + 1;
        const config = this._configSeq;
        const current = () => sequence === this._basisSeq && config === this._configSeq && !this._unloaded;
        const ids = this.basisArrangement();
        this.setData({basisBusy: true, basisError: ''});
        try {
            const basis = await this.basisRequest(ids, Number(target));
            if (!current()) return;
            if (!basis.ready) throw new Error(basis.notice || '请选择该链材支持的长度');
            const result = await this.requestQuote(ids, {targetLengthMm: target});
            if (!current()) return;
            if (result.sizing.capacityReady === false) throw new Error(result.sizing.notice || '当前搭配超出可用长度');
            const remember = this.data.basisEditing;
            this.setData({flowStage: 'edit', basisEditing: false, activeIndex: -1, panelAnchor: '',
                editMode: 'insert', showBatch: false, addCount: 1, activeMaterialVariant: '',
                activeGroupType: this.data.componentGroups.some((group) => group.type === 'pearl')
                    ? 'pearl' : this.data.activeGroupType});
            await this.updateArrangement(ids, remember, {targetLengthMm: target, targetCm: inCm(target), activeIndex: -1}, result);
        } catch (error) {
            if (current()) this.setData({basisError: error.message || '无法使用当前基础条件'});
        } finally {
            if (current()) this.setData({basisBusy: false});
        }
    },

    /** 未选齐的基础配置也可以写入私人草稿. */
    saveBasisDraft() {
        if (this.data.basisBusy || this.data.saving) return;
        const target = inMm(String(this.data.basisTarget));
        if (target && !(Number(target) > 0)) {
            this.setData({basisError: '请填写有效长度，未确定时可留空'});
            return;
        }
        this.updateArrangement(this.basisArrangement(), true, {targetLengthMm: target, targetCm: inCm(target)});
        this.saveDraft();
    },

    /** 选择替换或添加, 材料点击前明确当前动作. */
    setEditMode(event) {
        const mode = event.currentTarget.dataset.mode;
        if (
            this.data.saving || this.data.checkingEdit ||
            !['replace', 'insert'].includes(mode) ||
            (mode === 'replace' && this.data.activeIndex < 0)
        ) {
            return;
        }
        this.setData({
            editMode: mode, showBatch: false, addCount: 1,
            activeGroupType: this.data.activeType, accessoryView: '', drawerOpen: true,
            activeMaterialVariant: '', panelAnchor: 'editor-materials',
        });
        this.refreshActiveGroup();
    },

    /** 链条与尾扣直接切换, 其他材料按当前动作添加或替换. */
    selectOption(event) {
        if (this.data.loadingConfig || this.data.saving || this.data.checkingEdit) return;
        const id = Number(event.currentTarget.dataset.id);
        const option = this.data.activeOptions.find((item) => Number(item.id) === id);
        if (!option) return;
        if (option.cannotThread) return this.showMaterialInfo(event);
        const {activeIndex, activeType, activeGroupType, arrangementNodes, arrangementOptionIds} = this.data;
        const dedicated = activeGroupType === 'chain' || activeGroupType === 'clasp';
        const extender = arrangement.isExtender(option);
        const fixedSlots = dedicated ? arrangementNodes.filter(
            (node) => node.type === activeGroupType && (activeGroupType !== 'clasp' || node.extender === extender)
        ) : [];
        const replacing = dedicated ? fixedSlots.length > 0 :
            this.data.editMode === 'replace' && activeGroupType === activeType && activeIndex >= 0;
        // 未选中时在基础链之后添加, 不拆开扣头和吊珠.
        let index = dedicated ? (fixedSlots[0]?.index ?? -1) : activeIndex;
        if (!dedicated && !replacing && !this.data.pairing) {
            if (index < 0 && arrangementNodes[0]?.type === 'chain') index = 0;
            if (this.data.activeMaterial?.hanger && arrangementNodes[index + 1]?.type === 'pearl') index++;
        }
        if (fixedSlots.length > 1) {
            wx.showToast({title: '这份设计的固定部件重复，请先从明细中移除多余部件', icon: 'none'});
            return;
        }
        if (replacing && arrangementOptionIds[index] === id) {
            wx.showToast({title: '已在使用这款材料', icon: 'none'});
            if (activeGroupType === 'pearl') return;
            this.setData({editMode: 'insert', panelAnchor: 'editor-materials'});
            this.refreshActiveGroup();
            return;
        }
        const count = dedicated || replacing || this.data.pairing ? 1 : Number(this.data.addCount);
        if (!Number.isSafeInteger(count) || count < 1) {
            wx.showToast({title: '请输入正整数数量', icon: 'none'});
            return;
        }
        if (option.stockCapacity !== null && option.stockCapacity !== undefined && count > option.stockCapacity) {
            wx.showToast({title: '该规格的可用库存不足', icon: 'none'});
            return;
        }
        try {
            const next = arrangement.edit(arrangementOptionIds, replacing ? 'replace' : 'insert', index, id, count);
            const keepReplacing = activeGroupType === 'pearl' && (replacing || this.data.pairing);
            return this.applyCandidate(next, {
                activeIndex: replacing ? index : index + count,
                editMode: keepReplacing ? 'replace' : 'insert',
                showBatch: false, materialsExpanded: false, addCount: 1, panelAnchor: 'editor-materials',
            });
        } catch (error) {
            wx.showToast({title: error.message, icon: 'none'});
        }
    },

    /** 对照当前排列核验 3D 拾取, 避免连续编辑后选错材料. */
    pickPreview(event) {
        const {index, optionId} = event.detail;
        if (this.data.arrangementOptionIds[index] === optionId) {
            this.selectIndex(index);
        }
    },

    /** 从排列清单选择具体位置. */
    selectInstance(event) {
        this.selectIndex(Number(event.currentTarget.dataset.index));
    },

    /** 点中珍珠后默认试换这一颗, 其他部件保持原有操作. */
    selectIndex(index) {
        const node = this.data.arrangementNodes[index];
        if (!node || this.data.saving || this.data.checkingEdit) {
            return;
        }
        if (this.data.emptyHangers.includes(index)) {
            this.focusHanger(index);
            return;
        }
        this.setData({
            activeIndex: index,
            activeName: node.name,
            activeType: node.type,
            drawerOpen: true,
            panelAnchor: 'editor-materials',
            accessoryView: '',
            editMode: node.type === 'pearl' ? 'replace' : 'insert',
            activeGroupType: node.type,
            showBatch: false,
            addCount: 1,
            activeMaterialVariant: '',
        });
        this.refreshActiveGroup();
    },

    /** 对准空扣头并切到单颗配珠, 清除上一次的筛选及批量设置. */
    focusHanger(index) {
        if (this.data.checkingEdit || this.data.saving || !this.data.emptyHangers.includes(index)) return;
        if (this.data.basisEditing) this.closeBasis();
        this.setData({
            ...hangerSelection(index),
            activeName: this.data.arrangementNodes[index].name,
            activeType: 'accessory',
        });
        this.refreshActiveGroup();
    },

    /** 离开配珠面板只取消选择, 保留扣头和原有排列. */
    deferPairing() {
        if (this.data.saving || this.data.checkingEdit) return;
        this.setData({materialsExpanded: false, panelAnchor: 'editor-materials'});
        this.clearSelection();
    },

    /** 批量复制数量仅影响当前选中材料, 超限时整次操作不执行. */
    changeCopyCount(event) {
        this.setData({copyCount: event.detail.value});
    },

    /** 保存批量添加的输入, 具体约束在提交操作时校验. */
    changeAddCount(event) {
        this.setData({addCount: event.detail.value});
    },

    /** 应用排列并更新参考估价, 已通过服务端校验时复用本次结果. */
    updateArrangement(ids, remember, placement = {}, checkedQuote) {
        this.setArrangement(ids, remember, placement);
        if (checkedQuote) {
            this._quoteSeq = (this._quoteSeq || 0) + 1;
            this.showQuote(checkedQuote);
            return Promise.resolve(checkedQuote);
        }
        this.refreshActiveGroup();
        return this.refreshQuote();
    },

    /** 应用当前排列及历史状态, 不触发估价请求. */
    setArrangement(ids, remember, placement = {}) {
        if (remember) {
            this._history = this._history || [];
            this._redo = [];
            this._history.push(this.arrangementCheckpoint());
            if (this._history.length > 50) {
                this._history.shift();
            }
        }
        const options = [];
        const groups = this.data.componentGroups.map(function (group) {
            group.options.forEach(function (option) {
                option.selected = ids.indexOf(Number(option.id)) >= 0;
                options.push(option);
            });
            group.hasSelection = group.options.some(function (option) {
                return option.selected;
            });
            return group;
        });
        const nodes = arrangement.describe(ids, options);
        const emptyHangers = arrangement.emptyHangerIndices(ids, options);
        // 按实际挂接关系识别单珠吊坠, 不依赖模板名称或默认材料编号.
        const pearls = nodes.filter((node) => node.type === 'pearl');
        const single = pearls.length === 1 && !emptyHangers.length ? pearls[0] : null;
        const holder = single && options.find((option) => Number(option.id) === ids[single.index - 1]);
        const pendantIndex = arrangement.hangerPin(holder) ? single.index : -1;
        if (pendantIndex >= 0 && (placement.activeGroupType ?? this.data.activeGroupType) === 'pearl') {
            placement = {...placement, activeIndex: pendantIndex, editMode: 'replace', showBatch: false, addCount: 1};
        }
        // 选择稍后再配后, 修改链材或尾扣不应把消费者强行拉回配珠步骤.
        const newGap = emptyHangers.find((index) => !this.data.emptyHangers.some(
            (previous) => this.data.arrangementOptionIds[previous] === ids[index]));
        if (emptyHangers.length && (newGap != null || !remember || this.data.pairing)) {
            placement = {...placement, ...hangerSelection(newGap ?? emptyHangers[0])};
        }
        const nextActiveIndex = Math.min(placement.activeIndex ?? this.data.activeIndex, ids.length - 1);
        this.setData({
            ...placement,
            arrangementOptionIds: ids.slice(),
            arrangementNodes: nodes,
            emptyHangers,
            pendantIndex,
            pearlCount: pearls.length,
            selectedOptionIds: Array.from(new Set(ids)),
            componentGroups: groups,
            canUndo: Boolean(this._history && this._history.length),
            canRedo: Boolean(this._redo?.length),
            activeIndex: nextActiveIndex,
            activeType: nodes[nextActiveIndex] ? nodes[nextActiveIndex].type : '',
            editMode: nextActiveIndex < 0 ? 'insert' : (placement.editMode || this.data.editMode),
            activeName:
                nextActiveIndex >= 0 && nodes[nextActiveIndex] ? nodes[nextActiveIndex].name : '',
            selectedOptionNames: nodes.map(function (node) {
                return node.name;
            }),
        });
        this.syncExitProtection();
    },

    /** 同步当前材料分组的选项到独立字段, 避免模板直接依赖嵌套下标. */
    refreshActiveGroup(groups) {
        const list = groups || this.data.componentGroups;
        const current = list.filter((group) => group.type === this.data.activeGroupType)[0];
        const counts = new Map();
        for (const id of this.data.arrangementOptionIds) {
            counts.set(id, (counts.get(id) || 0) + 1);
        }
        const picked = this.data.arrangementNodes[this.data.activeIndex];
        const active = picked && list.find((group) => group.type === picked.type)?.options
            .find((option) => Number(option.id) === Number(picked.optionId));
        const pairing = current?.type === 'pearl' && this.data.emptyHangers.includes(this.data.activeIndex);
        const previous = this.data.arrangementNodes[this.data.activeIndex - 1];
        const holder = previous?.type === 'accessory' && active?.componentType === 'pearl'
            ? list.find((group) => group.type === 'accessory')?.options.find(
                (option) => Number(option.id) === Number(previous.optionId)) : null;
        const previousPin = arrangement.hangerPin(holder);
        const attached = arrangement.fitsHanger(active, previousPin);
        const replacingDrop = attached && this.data.editMode === 'replace' && current?.type === 'pearl';
        /** 试换时只扣除被替换的这颗, 其余同款珠子仍计入用量. */
        const usedElsewhere = (id) => (counts.get(Number(id)) || 0) -
            (current?.type === 'pearl' && this.data.editMode === 'replace' && Number(id) === Number(active?.id) ? 1 : 0);
        const pin = pairing ? arrangement.hangerPin(active) : replacingDrop ? previousPin : 0;
        const options = (current?.options || []).filter((option) => {
            if (pin) {
                return !option.referenceOnly && arrangement.fitsHanger(option, pin) &&
                    (option.availableInstances == null || option.availableInstances > usedElsewhere(option.id));
            }
            if (current.type !== 'accessory' || !this.data.accessoryView) return true;
            return object(option.materialParams).lengthRole === this.data.accessoryView;
        });
        // 每个选项各占一类时不重复渲染同名按钮.
        const labels = [...new Set(options.map((option) => option.materialVariant).filter(Boolean))];
        const variants = labels.length > 1 && (current.type === 'pearl' || labels.length < options.length) ? labels : [];
        const variant = variants.includes(this.data.activeMaterialVariant) ? this.data.activeMaterialVariant : '';
        const carrier = list.find((group) => group.type === 'chain')?.options.find((option) => counts.has(Number(option.id)));
        const ids = this.data.arrangementOptionIds;
        const all = list.flatMap((group) => group.options);
        const movable = active && !['chain', 'clasp'].includes(picked.type);
        const sizes = current?.type === 'pearl' && picked?.type === 'pearl' && active &&
            this.data.editMode === 'replace' ? sizesOf(active, options) : [];
        const wireLine = this.data.quote?.components?.find((row) => row.unit === 'mm');
        this.setData({
            pairing,
            hasModelThumbs: options.some((option) => option.modelThumb),
            replacingDrop,
            sizeChoices: sizes.length > 1 && (!variant || active?.materialVariant === variant) ? sizes : [],
            canMoveLeft: !!movable && !!arrangement.movement(ids, all, picked.index, -1),
            canMoveRight: !!movable && !!arrangement.movement(ids, all, picked.index, 1),
            activeMaterial: active ? {
                name: active.displayName || active.name,
                ...materialCaption(active),
                size: materialCaption(active).gridSize || additionalCapacity(active, picked.type, this.data.lengthRules, this.data.quote?.sizing, 0).sizeLabel || '',
                used: counts.get(Number(active.id)) || 0,
                hanger: !!arrangement.hangerPin(active),
                attached,
                photo: active.modelThumb || active.assetUrl,
                ...additionalCapacity(active, picked.type, this.data.lengthRules, this.data.quote?.sizing,
                    counts.get(Number(active.id)) || 0),
            } : null,
            activeGroupName: current ? current.name : '',
            activeGroupRequired: current ? current.required : false,
            activeGroupHasSelection: current ? Boolean(current.hasSelection) : false,
            activeMaterialVariant: variant,
            materialVariants: variants,
            activeOptions: options.filter((option) => !variant || option.materialVariant === variant)
                .map((option) => ({
                    ...option,
                    usedCount: counts.get(Number(option.id)) || 0,
                    editing: Number(option.id) === Number(active?.id),
                    wireOption: current.type === 'chain' && object(option.materialParams).carrierKind === 'WIRE',
                    wireCost: wireLine?.optionId === option.id ? wireLine.linePrice : null,
                    ...optionHints(option, carrier, replacingDrop ? holder : pairing ? active : null),
                    ...additionalCapacity(option, current.type, this.data.lengthRules, this.data.quote.sizing,
                        usedElsewhere(option.id)),
                })),
        });
    },

    /** 完整名称、关键工艺和图片性质只在主动查看时显示. */
    showMaterialInfo(event) {
        const option = this.data.activeOptions.find((item) => Number(item.id) === Number(event.currentTarget.dataset.id));
        if (!option) return;
        const details = object(option.materialParams);
        const {activeGroupType, editMode, addCount} = this.data;
        const fixed = ['chain', 'clasp'].includes(activeGroupType);
        const replacing = editMode === 'replace' && activeGroupType === this.data.activeType && this.data.activeIndex >= 0;
        const count = Number(addCount) || 1;
        const action = this.data.pairing ? '挂上这颗珍珠' :
            fixed ? '使用这款' : replacing ? '换成这款' : '添加 ' + count + option.instanceUnit;
        const size = option.gridSize || option.sizeLabel;
        const facts = [...new Set([details.material, details.color, details.shape, details.luster]
            .filter((value) => typeof value === 'string' && /[\u3400-\u9fff]/.test(value)))];
        this.setData({materialInfo: {
            id: option.id, photo: option.assetUrl || '', name: option.gridName || option.name,
            size, facts: facts.join(' · '), action,
            price: option.referenceOnly ? '待确认' : option.wireOption ? (option.wireCost != null ? '本条 ¥' + option.wireCost : '按长度计价')
                : option.priceDelta != null ? '¥' + option.priceDelta : '待估价',
            photoKind: option.photoKind || '外形参考',
            credit: [option.photoCredit, option.photoSource, option.photoLicense].filter(Boolean).join(' · '),
            cannotThread: option.cannotThread,
            hint: option.fitHint || '', referenceOnly: !!option.referenceOnly,
            used: option.usedCount ? '已用 ' + option.usedCount + option.instanceUnit : '',
            soldOut: option.stockCapacity === 0,
        }});
    },

    /** 只关闭材料详情, 保留分类、滚动位置和当前编辑对象. */
    closeMaterialInfo() {
        this.setData({materialInfo: null});
    },

    /** 从详情选用时复用网格入口的原有工艺、数量和库存校验. */
    applyMaterialInfo(event) {
        const info = this.data.materialInfo;
        if (!info || info.cannotThread || info.soldOut || Number(info.id) !== Number(event.currentTarget.dataset.id)) return;
        this.closeMaterialInfo();
        return this.selectOption(event);
    },

    /** 单珠款回到换吊珠, 其他款取消点选, 不改动作品. */
    clearSelection() {
        if (this.data.activeGroupType === 'pearl' && this.data.pendantIndex >= 0) {
            this.selectIndex(this.data.pendantIndex);
            return;
        }
        this.setData({activeIndex: -1, activeName: '', activeType: '', activeMaterial: null, editMode: 'insert'});
        this.refreshActiveGroup();
    },

    /** 按需显示本次数量. */
    toggleBatch() {
        const showBatch = !this.data.showBatch;
        this.setData({showBatch, addCount: showBatch ? this.data.addCount : 1});
    },

    /** 按需展开排列、批量和费用工具. */
    toggleTools() {
        this.setData({showTools: !this.data.showTools});
    },

    /** 筛选当前材料组内的品种或款式, 保留已选材料和编辑位置. */
    selectMaterialVariant(event) {
        const variant = event.currentTarget.dataset.variant || '';
        this.setData({activeMaterialVariant: variant});
        this.refreshActiveGroup();
    },

    /** 切换底部材料分组, 插入操作仍落在当前选中实例之后. */
    switchGroup(event) {
        const {type, role = ''} = event.currentTarget.dataset;
        if (!type || this.data.saving || this.data.checkingEdit) return;
        const changed = type !== this.data.activeGroupType || role !== this.data.accessoryView;
        if (changed && type === 'pearl') {
            const index = this.data.activeType === 'pearl' ? this.data.activeIndex : this.data.pendantIndex;
            if (index >= 0) {
                this.selectIndex(index);
                return;
            }
        }
        this.setData({activeGroupType: type, accessoryView: role, drawerOpen: true,
            panelAnchor: changed ? 'editor-materials' : '',
            activeMaterialVariant: changed ? '' : this.data.activeMaterialVariant,
            showBatch: !changed && this.data.showBatch, addCount: changed ? 1 : this.data.addCount,
            editMode: changed ? 'insert' : this.data.editMode});
        this.refreshActiveGroup();
    },

    /** 隐藏或展开材料区, 选中的实例和镜头继续保留. */
    toggleDrawer() {
        this.setData({drawerOpen: !this.data.drawerOpen, materialsExpanded: false});
    },

    /** 展开材料区时保留画布节点和抽屉位置, 返回搭配时不重置视角. */
    toggleMaterialSpace() {
        this.setData({materialsExpanded: !this.data.materialsExpanded});
    },

    /** 全屏和普通编辑共享同一画布, 不重新载入作品. */
    toggleFullscreen() {
        this.setData({previewFullscreen: !this.data.previewFullscreen, materialsExpanded: false});
    },

    /** 在独立工具行切换画布输入, 避免原生画布遮住操作. */
    togglePreviewPan() {
        const preview = this.selectComponent?.('#design-preview');
        if (!preview) return;
        preview.togglePan();
        this.setData({previewPanMode: preview.data.panMode});
    },

    /** 将镜头复位, 保留材料和选中状态. */
    resetPreview() {
        this.selectComponent?.('#design-preview')?.resetView();
    },

    /** 从全屏点选返回同一个实例的精细编辑. */
    editFullscreenSelection() {
        this.setData({previewFullscreen: false, drawerOpen: true, panelAnchor: 'editor-materials'});
    },

    /** 调整使用链身的搭配间距和整体位置, 撤回与材料排列共享历史. */
    adjustPlacement(event) {
        if (this.data.saving || this.data.quoting || this.data.checkingEdit) return;
        const {action} = event.currentTarget.dataset;
        const {layoutSpacingMm, layoutOffsetMm, lengthRules, quote} = this.data;
        const available = quote.sizing?.remainingCapacityMm;
        const count = quote.sizing?.placedCount || 0;
        let spacing = layoutSpacingMm;
        let offset = layoutOffsetMm;
        if (action === 'space') {
            const next = Math.max(Number(lengthRules.spacingMm) || 0, spacing) + 1;
            if (count < 2 || !Number.isFinite(available) || available < count - 1) {
                wx.showToast({title: '当前设计没有更多可用间距', icon: 'none'});
                return;
            }
            spacing = next;
        } else if (action === 'left' || action === 'right') {
            if (!quote.sizing?.layoutFixedAllowed) {
                return;
            }
            const next = offset + (action === 'left' ? -2 : 2);
            if (!count || !Number.isFinite(available) || available < (Math.abs(next) - Math.abs(offset)) * 2) {
                wx.showToast({title: '当前设计无法移至该位置', icon: 'none'});
                return;
            }
            offset = next;
        } else if (action === 'reset') {
            spacing = offset = 0;
        } else {
            return;
        }
        if (spacing === layoutSpacingMm && offset === layoutOffsetMm) return;
        return this.applyCandidate(this.data.arrangementOptionIds, {
            layoutSpacingMm: spacing,
            layoutOffsetMm: offset,
        });
    },

    /** 根据后端成品尺寸与库存预算, 用选定串接珠铺到当前目标长度. */
    fillWire() {
        const {activeIndex, arrangementNodes, componentGroups, quote, lengthRules, arrangementOptionIds} = this.data;
        const node = arrangementNodes[activeIndex];
        if (this.data.saving || this.data.quoting || !quote.sizing?.wireCutLengthMm ||
            !this.data.targetLengthMm || node?.type !== 'pearl') {
            return;
        }
        const option = componentGroups.find((group) => group.type === 'pearl')?.options
            .find((item) => Number(item.id) === node.optionId);
        if (!option || object(option.materialParams).lengthRole === 'HANGING') {
            wx.showToast({title: '请选择穿孔串接珠', icon: 'none'});
            return;
        }
        const used = arrangementOptionIds.filter((id) => id === node.optionId).length;
        const capacity = additionalCapacity(option, 'pearl', lengthRules, quote.sizing, used);
        const count = capacity.addable;
        if (!Number.isInteger(count) || count < 1) {
            wx.showToast({title: capacity.limitReason, icon: 'none'});
            return;
        }
        try {
            return this.applyCandidate(arrangement.edit(arrangementOptionIds, 'copy', activeIndex, null, count), {
                activeIndex: activeIndex + count,
            });
        } catch (error) {
            wx.showToast({title: error.message, icon: 'none'});
        }
    },

    /** 当前珠数对应的目标长度由服务端按钢丝、扣件及工艺余量推算. */
    useWireLength() {
        const length = Number(this.data.quote.sizing?.suggestedTargetLengthMm);
        if (this.data.saving || this.data.quoting || !Number.isFinite(length) || length <= 0) {
            return;
        }
        return this.applyCandidate(this.data.arrangementOptionIds, {
            targetCm: inCm(length),
            targetLengthMm: String(length),
        });
    },

    /** 展开或收起尺寸与规则参考面板. */
    toggleSizing(event) {
        const scroll = event?.currentTarget?.dataset?.scroll;
        this.setData({showSizing: scroll ? true : !this.data.showSizing, panelAnchor: scroll ? 'editor-sizing' : ''});
    },

    /** 滚动开始后允许下次重新跳转到同一设置区域. */
    clearPanelAnchor() {
        if (this.data.panelAnchor) this.setData({panelAnchor: ''});
    },

    /** 展开或收起报价明细. */
    toggleDetail() {
        this.setData({showDetail: !this.data.showDetail});
    },

    /** 撤回最后一次排列操作, 不修改已下单快照. */
    undoArrangement() {
        if (!this._history || !this._history.length || this.data.saving || this.data.checkingEdit) {
            return;
        }
        this._redo = this._redo || [];
        this._redo.push(this.arrangementCheckpoint());
        const {ids, ...placement} = this._history.pop();
        this.updateArrangement(ids, false, placement);
    },

    /** 恢复刚撤回的材料和定位, 新编辑会清除重做记录. */
    redoArrangement() {
        if (!this._redo?.length || this.data.saving || this.data.checkingEdit) return;
        this._history.push(this.arrangementCheckpoint());
        const {ids, ...placement} = this._redo.pop();
        this.updateArrangement(ids, false, placement);
    },

    /** 历史同时记录材料实例和毫米制位置参数. */
    arrangementCheckpoint() {
        return {
            ids: this.data.arrangementOptionIds.slice(),
            activeIndex: this.data.activeIndex,
            editMode: this.data.editMode,
            activeGroupType: this.data.activeGroupType,
            accessoryView: this.data.accessoryView,
            activeMaterialVariant: '', showBatch: false, addCount: 1,
            targetLengthMm: this.data.targetLengthMm,
            targetCm: this.data.targetCm,
            layoutSpacingMm: this.data.layoutSpacingMm,
            layoutOffsetMm: this.data.layoutOffsetMm,
        };
    },

    /** 按实例索引操作, 清空经确认后仍可撤回. */
    editInstance(event) {
        if (this.data.saving || this.data.checkingEdit) {
            return;
        }
        const action = event.currentTarget.dataset.action;

        if (action === 'clear') {
            wx.showModal({
                title: '清空排列',
                content: '清空珍珠和配饰，保留基础链条和尾扣。',
                success: (res) => {
                    if (res.confirm) {
                        this.updateArrangement(this.data.arrangementNodes.filter((node) => node.type === 'chain' || node.type === 'clasp').map((node) => node.optionId), true);
                    }
                },
            });
            return;
        }
        try {
            const index = this.data.activeIndex;
            if (index < 0 || index >= this.data.arrangementOptionIds.length) {
                throw new Error('请先选中一个材料实例');
            }
            const count = action === 'copy' && !event.currentTarget.dataset.single ? Number(this.data.copyCount) : 1;
            const node = this.data.arrangementNodes[index];
            if ((node.type === 'clasp' || node.type === 'chain') &&
                (action === 'copy' || action === 'left' || action === 'right')) {
                throw new Error('请在材料栏切换链条或尾扣');
            }
            const ids = this.data.arrangementOptionIds;
            if (action === 'left' || action === 'right') {
                const move = arrangement.movement(ids, this.data.componentGroups.flatMap((group) => group.options),
                    index, action === 'left' ? -1 : 1);
                if (!move) return;
                return this.applyCandidate(move.ids, {activeIndex: move.index});
            }
            if (action === 'copy' && this.data.activeMaterial?.hanger) {
                throw new Error('请从吊坠中选择新扣头并配珠');
            }
            const next = arrangement.edit(ids, action, index, null, count);
            const neighbor = next[index] === ids[index] ? index : next[index - 1] === ids[index] ? index - 1 : -1;
            const activeIndex = action === 'copy' ? index + count : action === 'remove' ? neighbor : index;
            return this.applyCandidate(next, {activeIndex});
        } catch (error) {
            wx.showToast({title: error.message, icon: 'none'});
        }
    },

    /** 清除可选升级项 / Clears an optional upgrade selection. */
    clearOptional(event) {
        if (this.data.saving || this.data.checkingEdit) {
            return;
        }
        const type = event.currentTarget.dataset.type;
        const removed = [];
        this.data.componentGroups.forEach(function (group) {
            if (group.type === type && !group.required) {
                group.options.forEach(function (option) {
                    removed.push(Number(option.id));
                });
            }
        });
        this.updateArrangement(
            this.data.arrangementOptionIds.filter(function (id) {
                return removed.indexOf(id) < 0;
            }),
            true
        );
    },

    /** 获取当前已选组件名称 / Gets the names of selected component options. */
    getSelectedOptionNames(groups, selectedOptionIds) {
        const names = [];
        groups.forEach(function (group) {
            group.options.forEach(function (option) {
                if (selectedOptionIds.indexOf(option.id) >= 0) {
                    names.push(option.name);
                }
            });
        });
        return names;
    },

    /** 展开或收起可选搭配 / Toggles optional customization groups. */
    toggleOptional() {
        this.setData({showOptional: !this.data.showOptional});
    },

    /** 更新刻字并刷新报价（防抖）/ Updates engraving and refreshes quote with debounce. */
    changeEngraving(event) {
        if (this.data.saving || this.data.checkingEdit) {
            return;
        }

        this.setData({engraving: event.detail.value, quote: {}, quoting: true, quoteError: ''});
        this.syncExitProtection();
        this._quoteSeq = (this._quoteSeq || 0) + 1;
        if (this._engravingTimer) {
            clearTimeout(this._engravingTimer);
        }
        this._engravingTimer = setTimeout(() => {
            this.refreshQuote();
        }, 300);
    },

    /** 实测输入仅由用户填写, 每次改动废弃旧参考及报价. */
    changeSizing(event) {
        if (this.data.saving || this.data.checkingEdit) {
            return;
        }
        const field = event.currentTarget.dataset.field;
        if (!['neckCm', 'targetCm'].includes(field)) {
            return;
        }
        this.invalidateReference();
        this.setData({[field]: event.detail.value, [field === 'neckCm' ? 'neckCircumferenceMm' : 'targetLengthMm']: inMm(event.detail.value)});
        this.syncExitProtection();
        this.refreshQuote();
    },

    /** 展示原目标及服务端建议的新目标, 等待用户明确决定. */
    confirmWireLength(target, proposed) {
        return new Promise((resolve) => {
            this._resolveEditConflict = resolve;
            this.setData({editConflict: {
                target,
                proposed,
                excess: Number((proposed - target).toFixed(3)),
            }});
        });
    },

    /** 关闭候选弹层时只传递选择, 后续仍须再次校验. */
    resolveEditConflict(event) {
        const confirm = event?.currentTarget.dataset.confirm === true;
        const resolve = this._resolveEditConflict;
        this._resolveEditConflict = null;
        if (resolve) {
            this.setData({editConflict: null});
            resolve(confirm);
        }
    },

    /** 使用同一只读估价接口核对已应用设计和候选设计. */
    async requestQuote(ids, placement = {}) {
        const targetLength = placement.targetLengthMm ?? this.data.targetLengthMm;
        const response = await util.request(
            api.CustomizationQuote,
            {
                goodsId: this.data.goodsId,
                arrangementOptionIds: ids,
                layoutSpacingMm: (placement.layoutSpacingMm ?? this.data.layoutSpacingMm) || null,
                layoutOffsetMm: (placement.layoutOffsetMm ?? this.data.layoutOffsetMm) || null,
                engraving: this.data.engraving,
                neckCircumferenceMm: this.data.neckCircumferenceMm === '' ? null : Number(this.data.neckCircumferenceMm),
                targetLengthMm: targetLength === '' ? null : Number(targetLength),
            },
            'POST', 'application/json', true
        );
        if (response.code !== 0 || !response.data?.sizing) {
            throw new Error(response.msg || '参考估价暂时不可用');
        }
        return response.data;
    },

    /** 只有服务端确认后才提交候选, 超限取消不动设计及历史. */
    async applyCandidate(ids, placement = {}) {
        if (this.data.checkingEdit || this.data.saving) return;
        const generation = this._configSeq;
        const token = this._sessionToken;
        const current = () => !this._unloaded && generation === this._configSeq &&
            token === (wx.getStorageSync('token') || '');
        this.setData({checkingEdit: true});
        try {
            const options = this.data.componentGroups.flatMap((group) => group.options);
            const limit = Math.max(1, this.data.emptyHangers.length);
            const withinLimit = arrangement.pendingHangers(ids, options) <= limit;
            let result = withinLimit ? await this.requestQuote(ids, placement) : null;
            if (!current()) return;
            if (!withinLimit || Number(result.sizing.emptyHangers) >
                    Math.max(1, Number(this.data.quote.sizing?.emptyHangers) || 0)) {
                if (!this.data.emptyHangers.length) {
                    throw new Error('请先给一个扣头配好珍珠，再添加下一个。');
                }
                this.setData({checkingEdit: false});
                this.focusHanger(this.data.emptyHangers[0]);
                wx.showToast({title: '先给这个扣头选一颗珍珠', icon: 'none'});
                return;
            }
            const sizing = result.sizing;
            const target = Number(placement.targetLengthMm ?? this.data.targetLengthMm);
            const estimate = Number(sizing.estimatedFinishedLengthMm);
            const previous = Number(this.data.quote.sizing?.estimatedFinishedLengthMm);
            if (target > 0 && !sizing.wireCutLengthMm && estimate > 0 && estimate !== target && estimate !== previous) {
                throw new Error(fixedLengthWarning(estimate, this.data.lengthRules) ||
                    '这次调整会让成品从 ' + inCm(target) + ' cm 变为 ' + inCm(estimate) +
                    ' cm。请先调整链材和长度，或保留原搭配。');
            }
            const overflow = sizing.capacityReady === false ||
                (target > 0 && Number(sizing.estimatedFinishedLengthMm) > target &&
                    sizing.wireCutLengthMm > 0 && sizing.suggestedTargetLengthMm > target);
            if (overflow) {
                const proposed = Number(sizing.suggestedTargetLengthMm);
                if (!Number.isFinite(proposed) || !(proposed > target) || !sizing.wireCutLengthMm) {
                    throw new Error(sizing.notice || '当前材料超出链身可用长度，请换用其他规格');
                }
                const confirm = await this.confirmWireLength(target, proposed);
                if (!confirm || !current()) return;
                placement = {...placement, targetLengthMm: String(proposed), targetCm: inCm(proposed)};
                result = await this.requestQuote(ids, placement);
                if (!current()) return;
                if (result.sizing.capacityReady !== true || !result.sizing.wireCutLengthMm) {
                    throw new Error(result.sizing.notice || '新长度不符合制作规则');
                }
            }
            this.invalidateReference();
            return this.updateArrangement(ids, true, placement, result);
        } catch (error) {
            if (current()) {
                const message = error.message || '材料无法应用，请换一种材料后重试';
                const basis = /链材|链条|固定链|超出.*长度/.test(message);
                wx.showModal({
                    title: '当前搭配已保留', content: message,
                    confirmText: basis ? '调整链材' : '继续选材',
                    showCancel: basis,
                    success: ({confirm}) => {
                        if (confirm && basis && current()) this.openBasis();
                    },
                });
            }
        } finally {
            if (current()) this.setData({checkingEdit: false});
        }
    },

    /** 参考费用仅在有实际选材时展示, 与商家的正式报价区分. */
    showQuote(quote) {
        const options = new Map(this.data.componentGroups.flatMap((group) => group.options)
            .map((option) => [Number(option.id), option]));
        const confirmationLines = (quote.components || []).map((item) => {
            const option = options.get(Number(item.optionId));
            const wire = item.unit === 'mm';
            const diameter = option && object(option.materialParams).diameterMm;
            const size = item.componentType === 'pearl' && diameter ? diameter + ' mm' : '';
            return {...item, title: option?.displayName || item.name, photo: option?.assetUrl || item.assetUrl || '',
                usage: wire ? Number(item.quantity) / 1000 + ' 米' : item.instances + (item.componentType === 'pearl' ? ' 颗' : ' 件'),
                size: size && !option.displayName.replace(/\s/g, '').includes(size.replace(/\s/g, '')) ? size : ''};
        });
        this.setData({
            quote, confirmationLines, quoting: false, quoteError: '',
            estimatedLengthCm: inCm(quote.sizing?.estimatedFinishedLengthMm),
            wearingClearanceCm: inCm(quote.sizing?.wearingClearanceMm),
        });
        this.refreshActiveGroup();
    },

    /** 只更新当前设计对应的估价, 丢弃过期响应. */
    async refreshQuote() {
        const seq = (this._quoteSeq = (this._quoteSeq || 0) + 1);
        if (!this.data.arrangementOptionIds.length) {
            this.showQuote({});
            return;
        }
        this.setData({quote: {}, quoting: true, quoteError: '', estimatedLengthCm: '', wearingClearanceCm: ''});
        this.refreshActiveGroup();
        try {
            const quote = await this.requestQuote(this.data.arrangementOptionIds);
            if (seq === this._quoteSeq) this.showQuote(quote);
        } catch (error) {
            if (seq === this._quoteSeq) {
                this.setData({quote: {}, quoting: false, quoteError: error.message || '估价失败，请重试'});
            }
        }
    },

    /** 公开分享先保存本人珍珠排列, 不从渲染状态或示意尺寸直接生成订单. */
    shareDesign() {
        if (this.data.saving || !this.data.pearlCount || this.data.quote.referencePreview) return;
        this.persistDesign(false).then((id) => {
            if (id) wx.navigateTo({url: '/pages/community/publish?designId=' + encodeURIComponent(id)});
        }).catch(() => {});
    },

    /** 保存设计草稿 / Saves a design draft. */
    saveDraft() {
        this.persistDesign(false).catch(function () {});
    },

    /** 从当前真实画布读取小幅 PNG, 失败时保留现有编辑状态. */
    async previewPng() {
        if (!this.data.arrangementOptionIds.length) return null;
        const canvas = this.selectComponent?.('#design-preview');
        if (!canvas?.captureCover) throw new Error('请等 3D 预览就绪后重试');
        const file = await canvas.captureCover(352);
        const files = wx.getFileSystemManager();
        try {
            return await new Promise((resolve, reject) => files.readFile({
                filePath: file, encoding: 'base64',
                success: ({data}) => typeof data === 'string' && data.length <= 174764
                    ? resolve(data) : reject(new Error('作品预览过大，请重新生成')),
                fail: () => reject(new Error('读取作品预览失败，请重试')),
            }));
        } finally {
            files.unlink({filePath: file});
        }
    },

    /** 保存私人草稿, 或在校验通过后另行提交商家. */
    persistDesign(startCheckout) {
        if (this.data.checkingEdit) {
            return Promise.reject(new Error('正在校验材料'));
        }
        if (!wx.getStorageSync('token')) {
            this.openLogin();
            return Promise.reject(new Error('请先登录'));
        }
        if (this.data.saving) {
            return Promise.reject(new Error('正在保存'));
        }
        if (!this.data.goodsId || this.data.loadingConfig || this.data.configError) {
            return Promise.reject(new Error('请先加载有效的材料配置'));
        }
        if (
            startCheckout &&
            (this.data.quoting || this.data.quoteError || !this.data.quote.totalPrice)
        ) {
            return Promise.reject(new Error('请等待材料估价后再提交申请'));
        }
        if (startCheckout && ((this.data.quote.checkoutReady !== true && this.data.quote.evaluationAllowed !== true) || !this.data.pearlCount)) {
            wx.showToast({title: '请先完成成品长度校验', icon: 'none'});
            return Promise.reject(new Error('成品长度尚未校验通过'));
        }
        const token = wx.getStorageSync('token') || '';
        const sequence = this._configSeq;
        const current = () =>
            !this._unloaded &&
            sequence === this._configSeq &&
            token === (wx.getStorageSync('token') || '');
        this.setData({saving: true});
        const sameDraft = this.data.draftId && this._draftHasPreview &&
            this.designFingerprint() === this._savedDesign;
        const saving = sameDraft ? Promise.resolve({
            code: 0, data: {snapshotId: this.data.draftId, version: this.data.draftVersion, quote: this.data.quote},
        }) : this.previewPng().catch((error) => {
            if (startCheckout) throw error;
            return null;
        }).then((previewPng) => {
            if (!current()) return;
            return util.request(
                api.CustomizationSave,
                {
                    goodsId: this.data.goodsId,
                    draftId: this.data.draftId,
                    version: this.data.draftVersion,
                    previewPng,
                    freeStyle: Boolean(this._freeStyle),
                    recreatedStyle: Boolean(this._recreatedStyle),
                    notes: this.data.notes,
                    arrangementOptionIds: this.data.arrangementOptionIds,
                    layoutSpacingMm: this.data.layoutSpacingMm || null,
                    layoutOffsetMm: this.data.layoutOffsetMm || null,
                    engraving: this.data.engraving,
                    neckCircumferenceMm:
                        this.data.neckCircumferenceMm === ''
                            ? null
                            : Number(this.data.neckCircumferenceMm),
                    targetLengthMm:
                        this.data.targetLengthMm === '' ? null : Number(this.data.targetLengthMm),
                },
                'POST',
                'application/json'
            ).then((response) => {
                if (current() && response?.code === 0) this._draftHasPreview = Boolean(previewPng);
                return response;
            });
        });
        return saving
            .then((res) => {
                if (!current()) {
                    return;
                }
                if (res.code !== 0) {
                    throw new Error(res.msg || '保存失败');
                }
                const savedQuote = res.data.quote || {};
                this._savedDesign = this.designFingerprint();
                this.syncExitProtection();
                wx.setStorageSync('lastSavedDesignSnapshotId', res.data.snapshotId);
                this.setData({
                    draftId: res.data.snapshotId,
                    draftVersion: res.data.version,
                });
                if (!startCheckout) {
                    wx.showToast({
                        title:
                            savedQuote.checkoutReady === true
                                ? (this._draftHasPreview ? '设计已保存' : '草稿已保存，预览稍后可重试')
                                : '草稿已保存，尚不能下单',
                        icon: 'none',
                    });
                    return res.data.snapshotId;
                }
                if (savedQuote.checkoutReady !== true && savedQuote.evaluationAllowed !== true) {
                    const notice = (savedQuote.sizing || {}).notice || '当前设计尚不能下单';
                    this._quoteSeq = (this._quoteSeq || 0) + 1;
                    this.setData({quote: savedQuote, quoting: false, quoteError: notice});
                    throw new Error(notice);
                }
                return util
                    .request(
                        api.CustomRequests,
                        {snapshotId: res.data.snapshotId, snapshotVersion: res.data.version,
                            assessment: savedQuote.evaluationAllowed === true, sourcePostId: this._sourcePost || null,
                            requestKey: this.designContactKey, phoneGrant: this.data.designPhoneGrant,
                            manualPhone: this.data.manualDesignPhone || null,
                            useAccountPhone: this.data.useAccountPhone,
                            contactConsent: this.data.designContactConsent},
                        'POST',
                        'application/json'
                    )
                    .then((application) => {
                        if (!current()) {
                            return;
                        }
                        if (application.code !== 0) {
                            throw new Error(application.msg || '提交申请失败');
                        }
                        this.setData({manualDesignPhone: '', designPhone: '', designPhoneGrant: '', designContactConsent: false, useAccountPhone: false});
                        wx.navigateTo({
                            url: '/pages/ucenter/customRequests/index?id=' + application.data.id + '&submitted=1',
                        });
                        return res.data.snapshotId;
                    });
            })
            .catch((error) => {
                if (!current()) {
                    return;
                }
                if (startCheckout && error.message?.includes('手机号授权已失效')) {
                    this.setData({designPhone: '', designPhoneGrant: '', designContactConsent: false,
                        designPhoneError: error.message});
                    throw error;
                }
                wx.showToast({title: error.message || '操作失败', icon: 'none'});
                throw error;
            })
            .finally(() => {
                if (current()) {
                    this.setData({saving: false});
                }
            });
    },

    /** 进入同页作品确认, 缺项提供一步可达的调整入口. */
    submitDesign() {
        const {primaryProductId, pearlCount, quote, quoteError} = this.data;
        const missing = this.data.componentGroups.find((group) => group.required && !group.hasSelection);
        const gaps = arrangement.emptyHangerIndices(this.data.arrangementOptionIds,
            this.data.componentGroups.flatMap((group) => group.options));
        if (gaps.length) {
            this.setData({emptyHangers: gaps});
            this.focusHanger(gaps[0]);
            return;
        }
        if (!primaryProductId || !pearlCount || quoteError || (!quote.checkoutReady && !quote.evaluationAllowed)) {
            const notice = quoteError || quote.sizing?.notice || (!pearlCount ? '先添加一颗珍珠。' : '请补齐材料并校对长度。');
            wx.showModal({
                title: '还有一步', content: notice, confirmText: missing || !pearlCount ? '去选材' : '修改长度',
                success: ({confirm}) => {
                    if (!confirm) return;
                    if (missing || !pearlCount) {
                        this.switchGroup({currentTarget: {dataset: {type: missing?.type || 'pearl'}}});
                        this.setData({panelAnchor: 'editor-materials'});
                    } else this.openBasis();
                },
            });
            return;
        }
        this.setData({flowStage: 'confirm', materialsExpanded: false, basisEditing: false, confirmAnchor: '', showMaterials: false});
        this.selectAccountPhone();
    },

    /** 在确认页按需核对完整材料, 保持原始物料顺序与金额. */
    toggleMaterials() {
        this.setData({showMaterials: !this.data.showMaterials});
    },

    /** 备注跟随提交的设计版本, 不写入个人公开作品. */
    inputNotes(event) {
        this.setData({notes: event.detail.value});
        this.syncExitProtection();
    },

    /** 回到原编辑状态, 保留排列和视角. */
    backToDesign() {
        this.setData({flowStage: 'edit'});
    },

    /** 已核对本次作品才触发保存及提交. */
    confirmDesign() {
        if (this.data.saving || this.data.authorizingDesign) return;
        if (!wx.getStorageSync('token')) {
            this.openLogin();
            return;
        }
        this.selectAccountPhone();
        if (!(this.data.designPhoneGrant || this.data.manualDesignPhone || this.data.useAccountPhone)) {
            return this.chooseDesignPhone(true);
        }
        if (!this.data.designContactConsent) {
            this.setData({designPhoneError: '请确认同意商家就本次定制联系你。', confirmAnchor: 'design-contact-consent'});
            return;
        }
        this.persistDesign(true).catch(() => {});
    },

    /** 默认用当前账号保存的联系号码, 顾客可随时改成本次专用号码. */
    selectAccountPhone() {
        if (!wx.getStorageSync('token') || this.data.designPhone) return;
        const user = wx.getStorageSync('userInfo') || {};
        const phone = user.contactPhone || user.phone || '';
        if (!/^1[3-9]\d{9}$/.test(phone)) return;
        this.designContactKey = 'design_' + Date.now().toString(36) + Math.random().toString(36).slice(2, 12);
        this.setData({designPhone: contact.mask(phone), useAccountPhone: true});
    },

    /** 一次性更换本次号码, 只在提交被拦截时返回原提交动作. */
    chooseDesignPhone(resume) {
        if (!wx.getStorageSync('token')) return this.openLogin();
        return contact.openForm('design', (phone) => {
            this.designContactKey = 'design_' + Date.now().toString(36) + Math.random().toString(36).slice(2, 12);
            this.setData({manualDesignPhone: phone, designPhone: contact.mask(phone), designPhoneGrant: '',
                useAccountPhone: false, designContactConsent: true, designPhoneError: ''});
            this.submitAfterContact = resume === true;
        }, resume === true);
    },

    /** 通过真实微信回调验证定制电话, 切换账号或离开时丢弃结果. */
    async authorizeDesignPhone(event) {
        const token = wx.getStorageSync('token') || '';
        if (!token) {
            this.openLogin();
            return;
        }
        if (this.data.authorizingDesign || this.data.saving) return;
        const detail = event.detail;
        if (!detail?.code) {
            this.setData({designPhoneError: contact.callbackIssue(detail, 'design')});
            return;
        }
        const key = 'design_' + Date.now().toString(36) + Math.random().toString(36).slice(2);
        this.setData({authorizingDesign: true, designPhoneError: ''});
        try {
            const result = await contact.exchange(key, detail.code);
            if (this._unloaded || token !== wx.getStorageSync('token')) return;
            if (result?.code !== 0 || !result.data?.grant) throw new Error(result?.msg || '微信暂时无法取得号码');
            this.designContactKey = key;
            this.setData({designPhoneGrant: result.data.grant, designPhone: result.data.masked,
                manualDesignPhone: '', useAccountPhone: false, designContactConsent: false});
        } catch (error) {
            if (!this._unloaded && token === wx.getStorageSync('token')) this.setData({designPhoneError: error.message});
        } finally {
            if (!this._unloaded) this.setData({authorizingDesign: false});
        }
    },

    /** 本次联系须单独同意, 不能从登录或勾选协议继承. */
    allowDesignContact(event) {
        this.setData({designContactConsent: event.detail.value.includes('agree'), designPhoneError: '', confirmAnchor: ''});
    },

    /** 使用已验证的路由编号, 旧的编辑器深链接仍然有效. */
    onLoad(options) {
        this._unloaded = false;
        this._sessionToken = wx.getStorageSync('token') || '';
        const goodsId = positiveId(options?.goodsId);
        const snapshotId = positiveId(options?.snapshotId);
        const postId = positiveId(options?.postId);
        this._entry = {goodsId, snapshotId, postId, copy: !!snapshotId && options?.copy === '1'};
        this._reviewDraft = snapshotId && !postId && options?.review === '1';
        this._sourcePost = positiveId(options?.sourcePostId);
        this._freeStyle = options?.free === '1';
        this.loadEntry();
    },

    /** 显式进入登录页并在返回后保留匿名草稿上下文. */
    openLogin() {
        if (this._pendingLogin) return;
        this._pendingLogin = true;
        wx.navigateTo({
            url: '/pages/auth/btnAuth/btnAuth?returnToPage=1',
            fail: () => { this._pendingLogin = false; },
        });
    },

    /** 先恢复本人草稿或公开快照, 无目标时返回品牌首页. */
    loadEntry() {
        const {goodsId, snapshotId, postId} = this._entry;
        if (postId) return this.loadCommunityDesign(postId);
        if (snapshotId) {
            if (!this._sessionToken) {
                this.setData({configError: '登录后才能查看本人的设计草稿'});
                this.openLogin();
                return;
            }
            return this.loadDesignSnapshot(snapshotId);
        }
        if (goodsId) {
            this.setData({goodsId});
            return this.loadConfig();
        }
        wx.switchTab({url: '/pages/diy/index'});
    },

    /** 用户主动登录可保留匿名设计, 账号切换不共享私人草稿. */
    onShow() {
        const token = wx.getStorageSync('token') || '';
        const previous = this._sessionToken;
        if (token === previous) {
            this._pendingLogin = false;
            if (this.submitAfterContact) {
                this.submitAfterContact = false;
                this.confirmDesign();
            }
            return;
        }
        const preserve = this._pendingLogin && !previous && token && !this._entry.snapshotId;
        this._pendingLogin = false;
        this._sessionToken = token;
        this.designContactKey = '';
        this.submitAfterContact = false;
        this.setData({designPhone: '', designPhoneGrant: '', manualDesignPhone: '', designContactConsent: false, designPhoneError: '', useAccountPhone: false});
        if (previous && this._entry.snapshotId) this._entry = {goodsId: 0, snapshotId: 0, postId: 0};
        this.resolveEditConflict();
        if (preserve) {
            if (this.data.flowStage === 'confirm') {
                this.selectAccountPhone();
                this.setData({confirmAnchor: 'design-contact'});
                if (!this.data.designPhone) this.chooseDesignPhone(false);
            }
            this.refreshQuote();
            return;
        }
        this._configSeq = (this._configSeq || 0) + 1;
        this._snapshotSeq = (this._snapshotSeq || 0) + 1;
        this._quoteSeq = (this._quoteSeq || 0) + 1;
        this._history = [];
        this._redo = [];
        this._savedDesign = null;
        clearTimeout(this._engravingTimer);
        this.invalidateReference();
        this.setData(initialDesignerState());
        this.syncExitProtection();
        this.loadEntry();
    },

    /** 页面卸载时使未完成请求失效并清理防抖计时器. */
    onUnload() {
        this._unloaded = true;
        this.resolveEditConflict();
        wx.disableAlertBeforeUnload?.();
        this.invalidateReference();
        this._configSeq = (this._configSeq || 0) + 1;
        this._snapshotSeq = (this._snapshotSeq || 0) + 1;
        this._quoteSeq = (this._quoteSeq || 0) + 1;
        if (this._engravingTimer) {
            clearTimeout(this._engravingTimer);
        }
    },
});
