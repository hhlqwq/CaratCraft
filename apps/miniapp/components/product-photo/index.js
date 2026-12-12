const {homePhoto} = require('../../services/home-photo.js');
const bundled = require('./bundled.js');
const api = require('../../config/api.js');
const {currentAssetAddress} = require('../../utils/asset-address.js');

/** 只替换已登记的参考图, 保留商家地址及上传图. */
function candidates(value, thumbnail) {
    const path = typeof value === 'string' ? currentAssetAddress(value.trim(), api.ApiOrigin) : '';
    if (!path) return [];
    const jpeg = bundled.jpegPath(path, api.ApiOrigin);
    if (jpeg) {
        const editorial = thumbnail ? homePhoto(jpeg, api.ApiOrigin) : jpeg;
        return [...new Set([editorial, jpeg, api.ApiOrigin + jpeg, jpeg.replace(/\.jpg$/, '.webp')])];
    }
    if (/^\/static\/images\/(?:material-reference\/parts|material-previews|reference-jewelry|brand)\/[a-z\d-]+\.(?:jpe?g|webp|png)$/i.test(path)) {
        return [path, api.ApiOrigin + path];
    }
    return [path];
}

/** 诊断只区分来源类别、失败阶段和错误类别, 不输出地址或用户图片信息. */
function category(path) {
    if (path.includes('/material-previews/')) return 'material';
    if (path.includes('/reference-jewelry/')) return 'catalog';
    if (path.includes('/upload/')) return 'upload';
    return /^https?:\/\//.test(path) ? 'remote' : 'packaged';
}

Component({
    options: {addGlobalClass: true},
    properties: {
        src: String,
        snapshot: String,
        thumbnail: Boolean,
        mode: {type: String, value: 'aspectFit'},
        label: {type: String, value: '商品图片'},
    },
    data: {current: '', failed: false},
    lifetimes: {
        /** 移除组件时释放仅供当前页面使用的图像文件. */
        detached() {
            this.generation = (this.generation || 0) + 1;
            this.removePreview();
        },
    },
    observers: {
        /** 私有设计图转成本地文件供 image 解码, 商品图沿用同源回退. */
        'src, snapshot, thumbnail'(value, snapshot) {
            this.loadImage(value, snapshot);
        },
    },
    methods: {
        /** 加载当前素材, 并忽略已切换素材的异步响应. */
        loadImage(value, snapshot) {
            const generation = this.generation = (this.generation || 0) + 1;
            this.removePreview();
            this.sources = candidates(value, this.data.thumbnail);
            this.imageCategory = snapshot ? 'private-preview' : category(this.sources[0] || '');
            this.index = 0;
            this.setData({current: this.sources[0] || '', failed: false});
            if (!snapshot) return;
            if (!wx.env?.USER_DATA_PATH || snapshot.length > 174764) {
                this.setData({current: '', failed: true});
                return;
            }
            const path = wx.env.USER_DATA_PATH + '/cc-preview-' + Date.now() + '-' +
                Math.random().toString(36).slice(2) + '.png';
            const files = wx.getFileSystemManager();
            files.writeFile({
                filePath: path, data: snapshot, encoding: 'base64',
                success: () => {
                    if (this.generation !== generation) {
                        files.unlink({filePath: path});
                        return;
                    }
                    this.previewPath = path;
                    this.sources = [path];
                    this.setData({current: path, failed: false});
                },
                fail: () => {
                    if (this.generation === generation) this.setData({current: '', failed: true});
                },
            });
        },
        /** 清理曾经写入的私有缩略图副本. */
        removePreview() {
            if (!this.previewPath) return;
            wx.getFileSystemManager().unlink({filePath: this.previewPath});
            this.previewPath = '';
        },
        /** 按同一素材的兼容地址继续加载, 不用其他商品图片顶替. */
        onError(event) {
            if (!this.data.current || event.currentTarget.dataset.source !== this.data.current) return;
            const address = this.sources[this.index];
            const stage = this.imageCategory === 'private-preview' ? 'local-preview' :
                /^https?:\/\//.test(address) ? 'http' : address.endsWith('.webp') ? 'webp-package' : 'package';
            const message = event.detail?.errMsg || '';
            const reason = /not found|404/i.test(message) ? 'missing' :
                /decode|format/i.test(message) ? 'decode' : 'unclassified';
            console.warn('[CaratCraft 图片]', this.imageCategory, stage, reason);
            const source = this.sources[++this.index];
            if (source) {
                this.setData({current: source});
                return;
            }
            this.setData({current: '', failed: true});
        },
        /** 清空失败提示并允许原地址重试. */
        retry() {
            this.loadImage(this.data.src, this.data.snapshot);
        },
    },
});
