# Spline Roads 3.1.1 · Minecraft 1.20.1 Fabric Beta

道路网络与城市规划编辑器。创造模式下按默认键 `P` 打开编辑器，生存模式下同一快捷键打开贴面装饰工具。

## 下载安装包

从 [GitHub Releases](https://github.com/ShiraAya/Spline-Roads-Release/releases) 选择与本分支匹配的 Beta JAR。不要把 GitHub 自动生成的 `Source code.zip` 放进 `mods`。

## 安装

1. 为 Minecraft Java 1.20.1 建立独立实例，使用 Java 17、Fabric Loader 0.16.14 或更新版本，安装对应游戏版本的 Fabric API 0.92.6 或更新版本。
2. 将 `splineroads-3.1.1-1.20.1-fabric-beta.jar` 放入 `mods`。客户端和服务端应使用相同的 SR 版本。请勿同时安装其他 MC 版本或加载器的 SR。
3. 这是 Beta 移植版。请先备份存档及实例目录内的 `sr_roads`、`sr_buildings` 和 `sr_facilities`，建议使用新世界。尚未验证旧存档、跨加载器或跨 Minecraft 版本的迁移。

## 3.1.1 使用说明

- **全局强制建造** 默认关闭。创造模式的单人世界所有者或有管理权限的玩家按 `P`，点工具栏 `›`，再点「强制建造·关」开启。再次点击即可关闭。切换会清除旧预览，请重新预览。设置随世界保存，对全部维度和玩家生效。
- 开启后可以重叠施工和绕过部分净空、地形保护。施工可能覆盖现有方块或困住玩家，请先备份、离开施工区，完工后关闭。权限、世界边界、数据完整性与原生轨道端点唯一性仍受检查。
- 双向隧道的中央墙默认关闭。在隧道结构设置中启用后，隔墙沿有顶板的双向车道分界布置。已有路段可选中后重新预览改建。这一版也修复了洞口墙脚缺块，调整了桥墩造型。
- 自定义道路预设保存在实例目录 `sr_roads` 中，每个版本一个 `.srr` 文件。首次打开会尝试导入旧配置中的道路预设并保留原配置。

## 可选集成

**Xaero 地图**。可分别安装 [Xaero 小地图](https://modrinth.com/mod/xaeros-minimap) 和 [Xaero 世界地图](https://modrinth.com/mod/xaeros-world-map) 对应 1.20.1 的 Fabric 版。道路以深灰表示地面、浅灰表示高架、土黄表示地下。相交位置取较高路面。颜色受地图的调色、阴影和洞穴模式影响。若身处道路下方看不到高架，请在露天或地表模式查看。地图图层不会向世界放置方块，已探索区域在重新采样后更新。

**Minecraft Transit Railway**。本分支使用 [MTR](https://modrinth.com/mod/minecraft-transit-railway) Fabric 3.2.2-hotfix-1 或 4.0.5 作为编译参考。同一实例只装一代 MTR。不要在同一存档内切换 3.x 和 4.x。原生铺轨、站间接轨和选轨需要可用的 MTR。没有可用接口时仍能单独建站，以原木标示轨道节点。已有原生轨道的工程需恢复兼容的 MTR。车厂和运营线路由玩家在 MTR 中创建。

**其他模组**。可选用 Distant Horizons 的 API 接入和 Sodium 字形测量兼容。编译参考版本是 DH API 7.3.0、Sodium 0.5.13。Forge 专属的第三方车辆、光影或渲染补丁不适用于本 Fabric 包。

## 已知功能差异

Forge 的 Distant Horizons 旧式路面采样和光影下的远景路面专用接入尚未移植。

## 构建

安装 JDK 17，使用仓库内的 Gradle 8.8 Wrapper。Linux 和 macOS 运行 `./gradlew clean build`，Windows 运行 `gradlew.bat clean build`。成品位于 `build/libs/splineroads-3.1.1-1.20.1-fabric-beta.jar`。

首次构建联网下载 Fabric Loom 1.7.4、Minecraft 官方映射、Fabric Loader、Fabric API 和编译用依赖。也可为编译依赖指定本地路径 `-PmtrCompileJar=/path/to/mtr4.jar`、`-PmtrLegacyJar=/path/to/mtr3.jar`、`-PdhApiJar=/path/to/dh-api.jar` 和 `-PsodiumCompileJar=/path/to/sodium.jar`。各可选 API 单独解析并映射，仅供编译，不随 SR 分发。

本分支在 [Fabric 1.20.1 3.1.0 源码](https://github.com/ShiraAya/Spline-Roads-Release/commit/50bfb377110ef3d334c220895f1547fd7c393eca) 上移植功能修复。原始源码包含从本项目旧类文件恢复的部分实现。Fabric 保留独立的注册、事件、网络及 Mixin 接入，完整构建不依赖旧 SR 安装包。

## License

Copyright © 2026 ShiraAya. See the [Spline Roads Non-Commercial License](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md). Retain attribution and the license when redistributing. Clearly label modified distributions as unofficial. Commercial redistribution requires prior written permission from the original copyright holder.
