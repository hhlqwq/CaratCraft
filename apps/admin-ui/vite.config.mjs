import {defineConfig} from 'vite';
import vue from '@vitejs/plugin-vue';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const root = path.dirname(fileURLToPath(import.meta.url));
const output = process.env.CARATCRAFT_UI_OUTPUT || path.join(root, 'dist');
const graphicsRoot = path.resolve(root, '../miniapp/components/necklace-3d');

/** 在管理端复用小程序的纯渲染模块, 不装载微信组件或运行时适配层. */
function jewelryGraphics() {
    const names = new Set(['renderer', 'geometry', 'materials', 'scene', 'glb', 'photo-kind']);
    return {
        name: 'caratcraft-jewelry-graphics',
        resolveId(id, importer) {
            const relative = importer?.startsWith('\0jewelry:') ? /^\.\/([a-z]+)\.js$/.exec(id) : null;
            const name = id.startsWith('jewelry:') ? id.slice(8) : relative?.[1];
            return names.has(name) ? '\0jewelry:' + name : null;
        },
        load(id) {
            if (!id.startsWith('\0jewelry:')) return null;
            const filename = path.join(graphicsRoot, id.slice(9) + '.js');
            this.addWatchFile(filename);
            return fs.readFileSync(filename, 'utf8')
                .replace(/^const (\w+) = require\(('\.\/[a-z]+\.js')\);$/gm, 'import $1 from $2;')
                .replace(/^module\.exports = /m, 'export default ');
        },
    };
}

/** 预览只复用已列入构建输入的首页规则和默认素材模块. */
function storefrontRules() {
    const files = {
        'storefront:campaign': '../miniapp/services/home-campaign.js',
        'storefront:photo': '../miniapp/services/home-photo.js',
        'storefront:defaults': '../miniapp/static/images/brand/home-content.js',
        'storefront:pearl-catalog': '../miniapp/services/pearl-catalog.js',
        'storefront:goods-sku': '../miniapp/services/goods-sku.js',
        'storefront:asset-address': '../miniapp/utils/asset-address.js',
    };
    return {
        name: 'caratcraft-storefront-rules',
        resolveId(id) {
            return Object.hasOwn(files, id) ? '\0' + id : null;
        },
        load(id) {
            if (!id.startsWith('\0storefront:') || !Object.hasOwn(files, id.slice(1))) return null;
            const filename = path.resolve(root, files[id.slice(1)]);
            this.addWatchFile(filename);
            return fs.readFileSync(filename, 'utf8')
                .replace("const defaults = require('../static/images/brand/home-content.js');", "import defaults from 'storefront:defaults';")
                .replace(/^module\.exports = /m, 'export default ');
        },
    };
}

/** 复制静态资源和实际入包模块清单, 供部署及许可证核验使用. */
function distribution() {
    return {
        name: 'caratcraft-distribution',
        /** 在打包完成的HTML前置运行配置, 保留部署时修改接口地址的能力. */
        transformIndexHtml() {
            return [
                {tag: 'script', attrs: {src: './static/config/index.js'}, injectTo: 'head-prepend'},
            ];
        },
        /** 复制唯一静态资源目录, 不额外生成运行配置副本. */
        closeBundle() {
            fs.cpSync(path.join(root, 'static'), path.join(output, 'static'), {recursive: true});
        },
        /** 输出实际模块清单用于许可核验. */
        generateBundle() {
            if (process.env.CARATCRAFT_UI_STATS) {
                const modules = [...this.getModuleIds()]
                    .filter((id) => !id.startsWith('\0'))
                    .map((identifier) => ({identifier}));
                fs.writeFileSync(
                    process.env.CARATCRAFT_UI_STATS,
                    JSON.stringify({modules, errors: [], warnings: []})
                );
            }
        },
    };
}

export default defineConfig({
    base: './',
    publicDir: false,
    plugins: [vue(), jewelryGraphics(), storefrontRules(), distribution()],
    resolve: {
        alias: [{find: '@', replacement: path.join(root, 'src')}],
        extensions: ['.mjs', '.js', '.json', '.vue'],
    },
    define: {
        'process.env.NODE_ENV': JSON.stringify(process.env.NODE_ENV || 'production'),
        'process.env.OPEN_PROXY': 'false',
    },
    css: {postcss: {plugins: []}},
    build: {
        outDir: output,
        emptyOutDir: true,
        rolldownOptions: {
            output: {
                codeSplitting: {
                    groups: [{name: 'lodash', test: /node_modules[\\/]lodash(?:-es)?[\\/]/}],
                },
            },
        },
    },
    server: {host: '127.0.0.1', port: 8081, strictPort: true},
});
