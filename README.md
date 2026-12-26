# Spline Roads 3.1.1 · Minecraft 1.21.1 NeoForge Beta

在创造模式按 `P` 打开道路编辑器，使用道路、设施、划区、建筑和地铁工具。生存模式下同一按键打开贴面装饰工具。若要保留原版社交菜单的快捷键，可在按键设置中修改编辑器按键。

## 安装

使用 Java 21、Minecraft Java 版 1.21.1 和 NeoForge 21.1.268。从 [GitHub Releases](https://github.com/ShiraAya/Spline-Roads-Release/releases) 下载 `splineroads-3.1.1-1.21.1-neoforge-beta.jar`，放进实例的 `mods` 目录。客户端和服务端均只保留这一份 SR。安装前备份世界和实例目录下的 `sr_buildings`。请先在副本中试用，跨版本或跨加载器迁移存档未验证。

## 本版变化

- 在编辑器工具栏点 `›` 可以找到「强制建造」。新世界和没有该设置的旧世界默认关闭。创造模式下的单人世界房主或具备相应权限的管理员可以切换。设置随世界保存，所有玩家和维度共用。切换后需要重新预览并确认，历史操作按原施工模式恢复。
- 强制建造允许冲突或重叠，可能覆盖方块、容器或让玩家被建筑围住。请先备份并清空施工范围，完成后关闭。权限、世界边界、输入有效性和原生轨道端点唯一性仍受检查。拆除重叠的停车场铺面时请先移除上层。
- 公路结构设置选择「隧道」，可开启「双向中央墙」。默认沿用原截面。只有带顶盖且正反向车道分离的公路隧道会生成墙。改建旧路须先选中路段、预览改建并确认。
- 道路预设支持按名称或 ID 搜索、收藏和查看最近使用。自定义预设保存在实例根目录 `sr_roads/` 下，首次迁移保留旧配置。
- 修复隧道衔接缺块、自由匝道重复接入和自动立交连接问题，重做桥墩模型，修正设施文字排版。详见 [中英文更新说明](CHANGELOG.md)。

## 功能差异与可选集成

与本轮 Forge 版相比，未发现明确缺少的 SR 独立工具。下列集成取决于第三方是否提供对应版本，所有第三方模组均需另装。

- Minecraft Transit Railway（MTR）使用 NeoForge 1.21.1 的 4.1.0-beta.1 或 beta.2，二选一。SR 可建站、铺设原生轨道并接轨。车厂与运营线路由玩家在 MTR 设置。没有可用的 MTR 时，独立站仍可建造，轨道节点使用原木标记。没有确认到适用于该平台的 MTR 3.x 发布包。
- 现有 Xaero 地图采样、Distant Horizons 远景与机械动力选轨接入保留。第三方的每个版本组合并未逐一测试。

## 从源码构建

使用完整 JDK 21，在项目根目录执行 `./gradlew clean build`，Windows 使用 `gradlew.bat clean build`。首次构建需联网。安装包生成于 `build/libs/`。

工程使用 Gradle Wrapper 8.14.3、ModDevGradle 2.0.151 和官方映射。Distant Horizons API 7.3.0 与 MTR 4.1.0-beta.2 仅用于编译。已有对应依赖时可添加 `-PdhCompileJar=/path/to/dh-api.jar` 和 `-PmtrCompileJar=/path/to/mtr.jar`。无需旧版 SR。

本分支延续 [NeoForge 3.1.0](https://github.com/ShiraAya/Spline-Roads-Release/commit/307f8715e3c238e62ff039b85dfa7504c0775504) 的事件、网络、存储和渲染适配。保留[上游工程](https://github.com/ShiraAya/Spline-Roads-Release/commit/fd7fd797bd8246d6401029321740db1d73b6fde2)中从本项目已编译类按官方映射恢复的部分 Java 文件。

## License

Copyright © 2026 ShiraAya. See the [Spline Roads Non-Commercial License](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md). Retain attribution and the license when redistributing. Clearly label modified distributions as unofficial. Commercial redistribution requires prior written permission from the original copyright holder.
