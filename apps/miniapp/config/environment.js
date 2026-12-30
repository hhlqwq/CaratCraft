/* 由 deploy/.env 生成本机专用模块, 微信项目不保存任何服务地址副本. */
try {
    module.exports = require('./environment.local.js');
} catch (error) {
    throw new Error(
        '请在项目的 deploy/tools 里双击对应电脑的「启动系统」，启动后回到微信开发者工具点击「编译」',
        {cause: error}
    );
}
