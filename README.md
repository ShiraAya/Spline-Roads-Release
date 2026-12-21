# Spline Roads 3.1.0 · Minecraft 1.21.1 Fabric Beta

道路网络与城市规划编辑器。创造模式下按默认键 `P` 打开编辑器，生存模式下同一快捷键打开贴面装饰工具。

## 下载安装包

从 [GitHub Releases](https://github.com/ShiraAya/Spline-Roads-Release/releases) 选择与本分支匹配的 Beta JAR。不要把 GitHub 自动生成的 `Source code.zip` 放进 `mods`。

## 安装

1. 为 Minecraft Java 1.21.1 建立独立实例，使用 Java 21、Fabric Loader 0.16.14 或更新版本，安装对应游戏版本的 Fabric API 0.116.1 或更新版本。
2. 将 `splineroads-3.1.0-1.21.1-fabric-beta.jar` 放入 `mods`。客户端和服务端应使用相同的 SR 版本。请勿同时安装其他 MC 版本或加载器的 SR。
3. 这是 Beta 移植版。请先备份存档及实例目录内的 `sr_buildings` 和 `sr_facilities`，建议使用新世界。尚未验证旧存档、跨加载器或跨 Minecraft 版本的迁移。

## 可选集成

Minecraft Transit Railway（MTR，Fabric 4.1.0-beta.2）是可选模组。SR 用于建站台和连接轨道；装了对应版本的 MTR，SR 才能铺设 MTR 原生轨道。车厂和运营线路由玩家在 MTR 中创建。没装 MTR 时，SR 用原木标记轨道节点。Distant Horizons 为可选的客户端远景集成。第三方模组均需另行安装，版本应与游戏对应。请优先使用原版渲染器测试道路和停车场。Forge 专用的车辆和光影补丁未包含在此版本中。

## 已知功能差异

- Xaero 的地图采样没有接入 SR 连续路面，地图不会得到和 Forge 版相同的 SR 道路图层。
- Forge 版 Distant Horizons 旧式路面采样和光影下的远景路面专用接入未移植。已保留的 DH API 接入不等同于这两项；未实测远景效果。

## 已验证与待验证

本版已实测编辑器、道路建造、撤销/重做、高架地铁站施工和保存重进。专用服务器只检查了初始化，未做实际进服验收。

- 已包含 MTR 接入；未验证装着 MTR 在游戏中铺轨并运行线路。MTR 只验证了与独立服务器初始化共存。
- 未验证 DH、外部光影和跨版本或跨加载器存档迁移。安装 Beta 前请备份或使用新世界。

## 构建

使用 JDK 21 和随仓库提供的 Gradle 8.8 Wrapper。Linux、macOS 运行 `./gradlew clean build`，Windows 运行 `gradlew.bat clean build`。成品在 `build/libs/splineroads-3.1.0-1.21.1-fabric-beta.jar`。

首次构建需联网下载 Fabric Loom 1.7.4、Minecraft 官方映射、Fabric Loader、Fabric API 和编译用依赖。若已下载对应的 MTR Fabric JAR 和 Distant Horizons API 7.3.0，可指定 `-PmtrCompileJar=/path/to/mtr.jar` 和 `-PdhApiJar=/path/to/dh-api.jar`。两者均不打入成品。MTR 依赖使用较新版本的 Loom 发布，构建任务 `remapMtrApi` 通过 TinyRemapper 将其转换至当前游戏的编译命名空间。该中间文件仅供 javac 使用。

## 版本来源

本分支从 [SR 3.1.0 的 Forge 源码快照](https://github.com/ShiraAya/Spline-Roads-Release/commit/fd7fd797bd8246d6401029321740db1d73b6fde2) 移植。原始源码包含从本项目旧类文件恢复的部分实现。Fabric 版使用独立的注册、事件、网络和 Mixin 接入，不需要旧 SR JAR。

## License

Copyright © 2026 ShiraAya. See the [Spline Roads Non-Commercial License](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md). Retain attribution and the license when redistributing. Clearly label modified distributions as unofficial. Commercial redistribution requires prior written permission from the original copyright holder.
