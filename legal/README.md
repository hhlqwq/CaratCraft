# CaratCraft应用发布许可材料

实际应用依赖见[运行组件索引](generated/runtime-components.json). 前端及复制样式组件为28个. 微信支付切换至官方 APIv3 后, 管理端249个、API242个运行JAR, 保留小程序和公众号模块, 移除旧支付、企业微信、开放平台模块及其不再使用的传递库. 每次重新打包须核对项目模块哈希和完整分发门禁. 原始声明、发布POM和NOTICE在`generated/evidence/`, 对应库源码及原始MIT发布包在`sources/`.

本轮新增实际入包的`vue`、`@vue/reactivity`、`@vue/runtime-core`及`@vue/runtime-dom`均为锁定的3.5.44版本, 随附各原始npm包内的完整MIT文本及元数据. 兼容运行时不再入包, 旧许可证据不删除. `tools/legal/sync-frontend-license-inventory.py --date 2026-10-21`仅为这四个已核对的固定版本同步原始文本, 其他新依赖仍会拒绝并要求单独核对.

## 保留、替换与义务

- Highcharts、旧UEditor静态插件、EXE/SWF、旧wxParse、Oracle JDBC和aizuda-monitor已从当前应用源码/依赖中移除. 商品详情改用项目HTML编辑组件及微信原生rich-text, 监控改为直接使用OSHI.
- 当前JDBC为MariaDB Connector/J3.5.10, 连接现有MySQL服务. 选择LGPL-2.1-or-later, 保留许可证、对应源码, 并允许接收者替换库及为调试该库进行必要的分析. 这不把应用其他代码转为该库的版权.
- JNA、JSqlParser、Javassist等多许可组件选择其Apache2分支. Logback、AspectJ、JaCoCo及相应Jakarta库选择适用EPL分支; 老Java API库按所附CDDL分支处理. 不以出现GPL候选字样就认定应用必须全部开源.
- 当前发布索引列出12份需要随应用交付处理的对应Java库源码. 历史原文和源码仍保留在仓库. 微信支付 SDK 的[上游固定版本许可证](licenses/wechatpay-java-0.2.17/LICENSE)随发布材料提供.
- 若旧MIT npm包未附独立LICENSE, 保留同版本官方MIT元数据、经完整性校验的原始发布包及标准MIT文本. 原包内版权声明原样保留, 不编造版权日期或把作者改为项目作者.
- CSS内复制的normalize.css7.0.0另有MIT证据. ElementUI图标字体保留原已核验的2.15.10副本, 新组件运行代码使用Element Plus, 保留其MIT文本; 这些库字体不是项目自有字体.
- [材料参考实拍来源](material-reference-images.json)记录每张参考图的作者、原始页面、许可与缩略图哈希. 图片用于识别品种, SKU售价及实测属性由商家确认.
- [项目素材来源](project-assets.json)记录自绘图标、功能示意、获准使用的实拍和裁剪派生图。首页佩戴灵感摄影为 Jose Carranza Coico，采用 [Pexels 许可](https://www.pexels.com/license/)。REF014-W45 裁自 Arnold Reinhold 的 [Wire.agr.jpg](https://commons.wikimedia.org/wiki/File:Wire.agr.jpg)，JPEG 及 WebP 衍生图按 [CC BY-SA 3.0](https://creativecommons.org/licenses/by-sa/3.0/) 提供。白色水滴珠和巴洛克珠裁自 W.carter 的 [Strands of freshwater pearls threaded on silk](https://commons.wikimedia.org/wiki/File:Strands_of_freshwater_pearls_threaded_on_silk.jpg)，JPEG 及 WebP 裁片按 [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) 提供。上述裁片均用于外形参考。
- DIY 与商城首屏、珠宝工作台横幅和五个品类导航图标采用 ImageGen 视觉素材。宣传图标注概念用途，九张首页商品或模板裁片均源自对应实拍，记录见素材来源。

源码原有BSD/Apache版权头保留, 包括只出现在法律声明里的历史名称. [源码声明集合](SOURCE-NOTICES.txt)同时随应用提供. 无关品牌的产品展示、推广、回调默认值和统计账号已清理. 许可材料中出现第三方名字不表示其为本项目提供背书.

## 接收者替换JDBC库

把修改后的兼容JDBC JAR放到`overrides/`, 可以使用应用中已有的Spring Boot PropertiesLauncher启动:

```sh
java -Dloader.path=./overrides -cp platform-api.jar org.springframework.boot.loader.launch.PropertiesLauncher
java -Dloader.path=./overrides -cp platform-admin.jar org.springframework.boot.loader.launch.PropertiesLauncher
```

历史交付曾用当时API发布JAR验证外部JDBC优先加载机制, 并验证独立数据库连接、提交、回滚、分页和字符集. 本轮结构调整不将这些历史结果作为当前数据库验收. 接收者还可修改Maven依赖并使用完整项目源码重新构建. 商业交付条款不得禁止依法替换这些库及必要的调试.

## 应用交付与基础服务的边界

本次核验和交付对象是项目源码、应用JAR、前端/小程序资产及上述材料. MySQL、Redis、JRE、Nginx和基础操作系统镜像由部署者从各自官方渠道取得, 不包含在应用交付包内. 开发用Docker Compose中的MySQL可以保留自用, 不能据此把基础镜像作为没有分发义务的闭源/OEM安装包出售.

若另行交付完整OCI镜像、数据库服务器或整机安装包, 必须针对确切镜像摘要核验OS/JRE/数据库内全部软件的许可、声明、对应源码和提供方式. 本轮没有构建、上传或批准这种整包交付. 不需要安装付费组件即可运行应用, 但允许使用仍有各组件的分发条件.

## 重新构建与检查

在项目根目录使用既有依赖环境, 顺序执行:

```sh
node --openssl-legacy-provider tools/delivery/build-copyright-ui.cjs
python tools/legal/build-license-bundle.py
python tools/legal/complete-license-evidence.py
python tools/legal/prepare-license-sources.py
python tools/legal/check-copyright-distribution.py
```

后端应先按当前Maven配置打包admin/API. 补齐证据的脚本只从官方仓库读取小型文件, 不会静默批准未知许可. 更新依赖后必须重新生成并审核索引, 不能把本次索引当成所有未来版本的授权.

2026-10-19新增社区和排列编辑未增加运行依赖. 仅修改本仓库`platform-common`/`platform-biz`代码时, 在重新打包两个应用后可先执行`python tools/legal/sync-project-module-hashes.py`, 再运行分发检查. 该工具要求应用内模块与本地构建产物字节一致、项目坐标和既有许可选择不变, 只同步这两个项目模块的哈希及项目来源说明; 不批准或覆盖第三方组件哈希. 本轮分发复核无阻断, 原许可和对应源码继续随应用保留.

完整修改和验证记录见[项目维护文档](../docs/项目维护文档.md). 本材料不是对未知权利主张的零风险保证; 商家另外添加的商品摄影、字体、文案、商标和数据也须有自己的来源与授权.

原底座 Apache 许可原文见 [UPSTREAM-LICENSE](UPSTREAM-LICENSE)。本目录集中维护发布许可、素材来源及原始版权声明。

巴洛克候选材料使用仓库已有的海水巴洛克珍珠摄影作为外观参考, 保留原图及商家上传图片。摄影 W.carter。 [作品页面](https://commons.wikimedia.org/wiki/File:Silver_clasp_on_a_pearl_necklace_with_cultured_baroque_saltwater_pearls.jpg) · [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)
