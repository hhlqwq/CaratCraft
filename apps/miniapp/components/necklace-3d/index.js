const {createRenderer} = require('./renderer.js');
const {previewScene} = require('./scene.js');
const {parseGlb, LIMIT_BYTES} = require('./glb.js');
const {coverPng} = require('./cover-png.js');
const {currentAssetAddress} = require('../../utils/asset-address.js');

const STARTUP_TIMEOUT = 5000;
const FRAME_FALLBACK = 80;
const MAX_MODELS = 12;
const MAX_CONCURRENT_DOWNLOADS = 2;
// 渲染器保存在模块私有空间, 避开微信组件实例属性.
const renderers = new WeakMap();
const modelLoads = new WeakMap();

/** GLB 只读同一微信 API 站点的发行资源或上传模型, 不附加登录凭据. */
function modelAddress(path, origin) {
    if (typeof path !== 'string') return null;
    const address = currentAssetAddress(path, origin);
    const local = address.startsWith(origin + '/') ? address.slice(origin.length) : address;
    if (!/^\/(?:upload\/model\/[0-9]{8}\/[0-9a-f]{32}|static\/images\/reference-jewelry\/models\/[a-z0-9-]+)\.glb$/.test(local)) {
        return null;
    }
    return origin + local;
}

/** 取 Canvas 输入的本地坐标, 兼容只报告 x/y 的基础库. */
function point(touch, bounds) {
    if (Number.isFinite(touch.clientX) && Number.isFinite(touch.clientY)) {
        return {x: touch.clientX - bounds.left, y: touch.clientY - bounds.top};
    }
    if (Number.isFinite(touch.x) && Number.isFinite(touch.y)) {
        return {x: touch.x, y: touch.y};
    }
    return {x: touch.pageX - bounds.left, y: touch.pageY - bounds.top};
}

/** 计算手势像素距离. */
function separation(a, b) {
    return Math.hypot(b.x - a.x, b.y - a.y);
}

/** 两指中心和距离使用同一画布坐标系. */
function midpoint(a, b) {
    return {x: (a.x + b.x) / 2, y: (a.y + b.y) / 2};
}

Component({
    properties: {
        captureEnabled: {type: Boolean, value: false},
        obscured: {type: Boolean, value: false},
        compact: {type: Boolean, value: false},
        interactiveTools: {type: Boolean, value: false},
        fullscreen: {type: Boolean, value: false},
        optionIds: {type: Array, value: []},
        groups: {type: Array, value: []},
        selected: {type: Number, value: -1},
        readOnly: {type: Boolean, value: false},
        lengthRules: {type: Object, value: {}},
        spacingMm: {type: Number, value: 0},
        offsetMm: {type: Number, value: 0},
        wireLengthMm: {type: Number, value: 0},
    },

    data: {loading: true, limitation: '', renderError: '', panMode: false, canvasVisible: true},

    observers: {
        /** 全屏、确认作品及紧凑布局沿用同一画布和视角, 等布局后重测. */
        'fullscreen, compact, interactiveTools'() {
            this.gesture = null;
            wx.nextTick(() => {
                if (renderers.has(this) && !this.hidden) this.resizePreview();
            });
        },
        /** 材料改动只更新 3D 投影, 不触发业务请求. */
        'optionIds, groups, lengthRules, spacingMm, offsetMm, wireLengthMm'() {
            if (renderers.has(this)) {
                try {
                    this.applyScene();
                    this.queue();
                } catch (error) {
                    this.unavailable(error);
                }
            }
        },

        /** 材料面板选中后立即同步高亮. */
        selected(index) {
            const renderer = renderers.get(this);
            if (renderer) {
                renderer.setSelection(this.properties.readOnly ? -1 : index);
                this.queue();
            }
        },
    },

    lifetimes: {
        /** 等待真实组件布局后申请 WebGL. */
        ready() {
            this.isReady = true;
            if (!this.hidden) {
                this.start();
            }
        },

        /** 销毁组件时注销异步回调并释放 GPU. */
        detached() {
            this.isReady = false;
            this.release();
        },
    },

    pageLifetimes: {
        /** 从后台回到原页时重建被释放的画布. */
        show() {
            this.hidden = false;
            if (this.isReady && !renderers.has(this) && !this.startup) {
                this.start();
            }
        },

        /** 切页后取消帧和初始化, 不占用 GPU. */
        hide() {
            this.hidden = true;
            this.viewState = renderers.get(this)?.viewState?.() || this.viewState;
            this.release();
        },

        /** 旋转设备后重新读取尺寸和触摸坐标. */
        resize() {
            if (this.isReady && !this.hidden) {
                this.resizePreview();
            }
        },
    },

    methods: {
        /** 写入本次真实 WebGL 帧, 调用方用完后释放临时 PNG. */
        async captureCover(maxSide = 640) {
            const renderer = renderers.get(this);
            if (!this.properties.captureEnabled || !renderer || this.data.loading || this.data.renderError) {
                throw new Error('请等 3D 作品加载后重试');
            }
            if (!this.renderedIds?.length || !this.renderedIds.every(
                (id, index) => id === this.properties.optionIds[index]
            ) || this.renderedIds.length !== this.properties.optionIds.length) {
                throw new Error('画面正在更新，请重试');
            }
            const ids = this.renderedIds;
            const data = coverPng(renderer.coverFrame(), maxSide);
            const files = wx.getFileSystemManager();
            const path = wx.env.USER_DATA_PATH + '/cc-cover-' + Date.now() + '-' +
                Math.random().toString(36).slice(2) + '.png';
            return new Promise((resolve, reject) => {
                let timedOut = false;
                const timeout = setTimeout(() => {
                    timedOut = true;
                    files.unlink({filePath: path});
                    reject(new Error('导出 3D 作品超时，请重试'));
                }, 5000);
                files.writeFile({
                    filePath: path, data,
                    success: () => {
                        if (!timedOut && !this.hidden && renderers.get(this) === renderer && this.renderedIds === ids) {
                            clearTimeout(timeout);
                            resolve(path);
                            return;
                        }
                        clearTimeout(timeout);
                        files.unlink({filePath: path});
                        reject(new Error('已退出 3D 预览，请重试'));
                    },
                    fail: () => {
                        clearTimeout(timeout);
                        files.unlink({filePath: path});
                        reject(new Error('无法保存 3D 作品，请重试'));
                    },
                });
            });
        },

        /** 节点挂载完成后再查询, 避免在微信视图层提交前读取新画布. */
        start() {
            this.release();
            const attempt = {};
            this.attempt = attempt;
            this.startup = setTimeout(() => {
                if (this.attempt === attempt) {
                    this.unavailable(new Error('画布节点查询未响应'));
                }
            }, STARTUP_TIMEOUT);
            this.setData({loading: true, renderError: '', canvasVisible: true}, () => {
                if (this.attempt === attempt) wx.nextTick(() => this.findCanvas(attempt));
            });
        },

        /** 原生节点用 NodeRef.node 获取, 几何位置独立读取同一画布矩形. */
        findCanvas(attempt) {
            if (this.attempt !== attempt || this.hidden) return;
            try {
                const query = this.createSelectorQuery();
                query.select('#necklace-webgl').node();
                query.select('.scene').boundingClientRect();
                query.exec((values) => {
                    if (this.attempt !== attempt || !this.isReady || this.hidden) return;
                    const canvas = values?.[0]?.node;
                    const rect = values?.[1];
                    if (typeof canvas?.getContext !== 'function' || !(rect?.width > 0 && rect?.height > 0)) {
                        this.unavailable(new Error(canvas ? 'WebGL 画布布局尺寸为零' : '未取得 WebGL 画布节点'));
                        return;
                    }
                    this.openCanvas(canvas, rect);
                });
            } catch (error) {
                this.unavailable(error);
            }
        },

        /** 建立上下文并验证第一帧, 不靠动画回调解除载入态. */
        openCanvas(canvas, rect) {
            try {
                this.bounds = rect;
                this.canvas = canvas;
                const renderer = createRenderer(canvas);
                renderers.set(this, renderer);
                if (typeof canvas.addEventListener === 'function') {
                    this.contextLost = (event) => {
                        event.preventDefault?.();
                        if (renderers.get(this) !== renderer || this.hidden) return;
                        this.viewState = renderer.viewState();
                        this.unavailable(new Error('WebGL 上下文已丢失'));
                    };
                    canvas.addEventListener('webglcontextlost', this.contextLost);
                }
                this.fitCanvas(renderer, rect);
                if (this.viewState) renderer.restoreView(this.viewState);
                this.applyScene();
                renderer.draw();
                clearTimeout(this.startup);
                this.startup = null;
                this.setData({loading: false});
            } catch (error) {
                this.unavailable(error);
            }
        },

        /** 设备尺寸变化只更新绘图区, 保留当前 WebGL 上下文和视角. */
        resizePreview() {
            const renderer = renderers.get(this);
            if (!renderer) {
                if (!this.startup) this.start();
                return;
            }
            const query = this.createSelectorQuery();
            query.select('.scene').boundingClientRect();
            query.exec(([rect] = []) => {
                if (renderers.get(this) !== renderer || !(rect?.width > 0 && rect?.height > 0)) return;
                this.bounds = rect;
                this.fitCanvas(renderer, rect);
                this.queue();
            });
        },

        /** 根据实际节点尺寸及设备像素比适配画面. */
        fitCanvas(renderer, rect) {
            const device = typeof wx.getWindowInfo === 'function' ? wx.getWindowInfo() : wx.getSystemInfoSync();
            renderer.fit(rect.width, rect.height, device.pixelRatio);
        },

        /** 将画面与实例索引配对, 保证选中事件对应当前排列. */
        applyScene() {
            const renderer = renderers.get(this);
            if (!renderer) return;
            const result = previewScene(
                this.properties.optionIds,
                this.properties.groups,
                this.properties.lengthRules || {},
                {
                    spacingMm: this.properties.spacingMm,
                    offsetMm: this.properties.offsetMm,
                    wireLengthMm: this.properties.wireLengthMm,
                }
            );
            renderer.setScene(result);
            renderer.setSelection(this.properties.readOnly ? -1 : this.properties.selected);
            this.renderedIds = result.optionIds;
            this.syncModels(result, renderer);
        },

        /** 只加载当前画面使用的不同模型, 切换材料时取消失效下载. */
        syncModels(scene, renderer) {
            const keys = Array.from(new Set(scene.parts.map((part) => part.model).filter(Boolean)));
            const active = new Set(keys.slice(0, MAX_MODELS));
            const state = modelLoads.get(this) || {entries: new Map()};
            state.scene = scene;
            state.omitted = keys.length > MAX_MODELS;
            modelLoads.set(this, state);
            for (const [key, entry] of state.entries) {
                if (!active.has(key)) {
                    state.entries.delete(key);
                    entry.task?.abort();
                }
            }
            for (const key of active) {
                if (!state.entries.has(key)) state.entries.set(key, {status: 'waiting'});
            }
            this.loadModels(state, renderer);
        },

        /** 下载上限、对象生命周期和二进制校验共同保护编辑交互. */
        loadModels(state, renderer) {
            let running = Array.from(state.entries.values()).filter((entry) => entry.status === 'loading').length;
            for (const [key, entry] of state.entries) {
                if (running >= MAX_CONCURRENT_DOWNLOADS) break;
                if (entry.status !== 'waiting') continue;
                const url = modelAddress(key, require('../../config/api.js').ApiOrigin);
                if (!url) {
                    entry.status = 'rejected';
                    continue;
                }
                entry.status = 'loading';
                running++;
                /** 异步回包仅更新发起时的场景和同一个渲染器. */
                const complete = (response) => {
                    if (renderers.get(this) !== renderer || state.entries.get(key) !== entry) return;
                    entry.task = null;
                    try {
                        if (response?.statusCode !== 200 || !(response.data.byteLength <= LIMIT_BYTES)) {
                            throw new Error('未获取模型');
                        }
                        renderer.putModel(key, parseGlb(response.data));
                        entry.status = 'ready';
                        this.queue();
                    } catch (error) {
                        entry.status = 'rejected';
                        console.warn('[CaratCraft DIY GLB]', error.message);
                    }
                    this.loadModels(state, renderer);
                };
                try {
                    entry.task = wx.request({
                        url,
                        method: 'GET',
                        responseType: 'arraybuffer',
                        timeout: 6500,
                        success: complete,
                        fail: () => complete(null),
                    });
                } catch (error) {
                    entry.status = 'rejected';
                    running--;
                }
            }
            const unavailable = state.omitted || Array.from(state.entries.values())
                .some((entry) => entry.status === 'rejected');
            this.setData({limitation: [
                state.scene.limitation,
                unavailable ? '部分独立模型不可用，仍可使用参数预览编辑。' : '',
            ].filter(Boolean).join(' ')});
        },

        /** 把渲染失败限制在预览区域, 不修改设计. */
        unavailable(error) {
            this.viewState = renderers.get(this)?.viewState() || this.viewState;
            this.release();
            console.warn('[CaratCraft DIY 3D]', error.message);
            this.setData({loading: false, canvasVisible: false, renderError: '3D 预览暂不可用，请重试。'});
            this.triggerEvent('unavailable');
        },

        /** 保留当前设计并重新申请画布. */
        retry() {
            if (this.isReady && !this.hidden) {
                this.start();
            }
        },

        /** 恢复首屏视角, 保留当前选中实例. */
        resetView() {
            const renderer = renderers.get(this);
            if (renderer) {
                renderer.resetView();
                this.queue();
            }
        },

        /** 每帧合并触摸和编辑, 原生帧未回调时兜底. */
        queue() {
            const renderer = renderers.get(this);
            if (!renderer || this.hidden || this.frame) {
                return;
            }
            const frame = {};
            this.frame = frame;
            const native = typeof this.canvas.requestAnimationFrame === 'function';
            const paint = () => {
                if (this.frame !== frame) {
                    return;
                }
                this.stopFrame();
                if (renderers.get(this) === renderer && !this.hidden) {
                    try {
                        renderer.draw();
                    } catch (error) {
                        this.unavailable(error);
                    }
                }
            };
            frame.timer = setTimeout(paint, native ? FRAME_FALLBACK : 16);
            if (native) {
                try {
                    frame.native = this.canvas.requestAnimationFrame(paint);
                } catch (error) {
                    console.warn('[CaratCraft DIY 3D] 采用定时重绘', error.message);
                }
            }
        },

        /** 取消当次原生帧及定时帧. */
        stopFrame() {
            const frame = this.frame;
            this.frame = null;
            if (frame) {
                clearTimeout(frame.timer);
                if (
                    frame.native != null &&
                    typeof this.canvas?.cancelAnimationFrame === 'function'
                ) {
                    try {
                        this.canvas.cancelAnimationFrame(frame.native);
                    } catch (error) {
                        console.warn('[CaratCraft DIY 3D] 取消原生帧失败', error.message);
                    }
                }
            }
        },

        /** 回收实例所有资源, 迟到的回调通过对象身份失效. */
        release() {
            this.attempt = null;
            clearTimeout(this.startup);
            this.startup = null;
            this.stopFrame();
            this.gesture = null;
            if (this.contextLost) {
                this.canvas?.removeEventListener?.('webglcontextlost', this.contextLost);
                this.contextLost = null;
            }
            const renderer = renderers.get(this);
            renderers.delete(this);
            const models = modelLoads.get(this);
            modelLoads.delete(this);
            for (const entry of models?.entries.values() || []) {
                entry.task?.abort();
            }
            if (renderer) {
                try {
                    renderer.dispose();
                } catch (error) {
                    console.warn('[CaratCraft DIY 3D] 回收失败', error.message);
                }
            }
            this.canvas = null;
        },

        /** 建立单指拖动或双指缩放手势, 双指后抬起不会被当作点选. */
        begin(event) {
            if (!renderers.has(this) || !event.touches.length) {
                return;
            }
            if (!this.gesture) {
                const start = point(event.touches[0], this.bounds);
                this.gesture = {
                    start,
                    last: start,
                    moved: false,
                    pinched: false,
                    startedAt: Date.now(),
                };
            }
            if (event.touches.length >= 2) {
                const points = event.touches.slice(0, 2).map((touch) => point(touch, this.bounds));
                this.gesture.span = separation(...points);
                this.gesture.midpoint = midpoint(...points);
                this.gesture.pinched = true;
            }
        },

        /** 接收平移或两指距离变化, 手指切换不造成旋转跳变. */
        move(event) {
            const g = this.gesture;
            const renderer = renderers.get(this);
            if (!renderer || !g || !event.touches.length) {
                return;
            }
            const first = point(event.touches[0], this.bounds);
            if (event.touches.length >= 2) {
                const second = point(event.touches[1], this.bounds);
                const nextSpan = separation(first, second);
                const current = midpoint(first, second);
                const previous = g.midpoint;
                if (previous && g.span > 8 && nextSpan > 8) {
                    renderer.scale(nextSpan / g.span, previous.x * 2 / this.bounds.width - 1,
                        1 - previous.y * 2 / this.bounds.height,
                        2 * (current.x - previous.x) / this.bounds.width,
                        -2 * (current.y - previous.y) / this.bounds.height);
                    this.queue();
                }
                g.span = nextSpan;
                g.midpoint = current;
                g.pinched = true;
                g.last = null;
                return;
            }
            if (!g.last) {
                g.last = first;
                return;
            }
            if (g.moved || g.pinched || separation(first, g.start) >= 5) {
                const dx = first.x - g.last.x;
                const dy = first.y - g.last.y;
                if (this.data.panMode) {
                    renderer.pan(2 * dx / this.bounds.width, -2 * dy / this.bounds.height);
                } else {
                    renderer.rotate(dx, dy);
                }
                g.moved = true;
                g.last = first;
                this.queue();
            }
        },

        /** 只在短触摸抬起时进行光线拾取. */
        end(event) {
            const g = this.gesture;
            const renderer = renderers.get(this);
            if (!g || !renderer) {
                return;
            }
            if (event.touches.length) {
                g.last = point(event.touches[0], this.bounds);
                g.span = null;
                g.midpoint = null;
                return;
            }
            this.gesture = null;
            if (
                this.properties.readOnly ||
                g.moved ||
                g.pinched ||
                Date.now() - g.startedAt > 380 ||
                !event.changedTouches.length
            ) {
                return;
            }
            const cursor = point(event.changedTouches[0], this.bounds);
            if (separation(cursor, g.start) > 6) {
                return;
            }
            const x = (2 * cursor.x) / this.bounds.width - 1;
            const y = 1 - (2 * cursor.y) / this.bounds.height;
            const index = renderer.select(x, y);
            const optionId = this.renderedIds[index];
            if (optionId != null) {
                this.triggerEvent('pick', {index, optionId});
                this.queue();
            }
        },

        /** 被系统取消的手势不触发点击. */
        cancel() {
            this.gesture = null;
        },

        /** 允许单指在旋转和平移之间切换, 短点仍可选材. */
        togglePan() {
            this.gesture = null;
            this.setData({panMode: !this.data.panMode});
        },

    },
});
