# Spline Roads 3.1.0 · Minecraft 1.21.1 Fabric Beta

道路网络与城市规划编辑器。创造模式下按默认键 `P` 打开编辑器，生存模式下同一快捷键打开贴面装饰工具。

## 安装

1. 为 Minecraft Java 1.21.1 建立独立实例，使用 Java 21、Fabric Loader 0.16.14 或更新版本，安装对应游戏版本的 Fabric API 0.116.1 或更新版本。
2. 将 `splineroads-3.1.0-1.21.1-fabric-beta.jar` 放入 `mods`。客户端和服务端应使用相同的 SR 版本。请勿同时安装其他 MC 版本或加载器的 SR。
3. 这是 Beta 移植版。请先备份存档及实例目录内的 `sr_buildings` 和 `sr_facilities`，建议使用新世界。尚未验证旧存档、跨加载器或跨 Minecraft 版本的迁移。

## 可选集成

地铁模拟器与原生轨道生成适配 Minecraft Transit Railway Fabric 4.1.0-beta.2。没有 MTR 时，高铁站可以用原木标出轨道节点。Distant Horizons 为可选的客户端远景集成。第三方模组均需另行安装，版本应与游戏对应。请优先使用原版渲染器测试道路和停车场。Forge 专用的车辆和光影补丁未包含在此版本中。

## 构建

使用 JDK 21 和随仓库提供的 Gradle 8.8 Wrapper。Linux、macOS 运行 `./gradlew clean build`，Windows 运行 `gradlew.bat clean build`。成品在 `build/libs/splineroads-3.1.0-1.21.1-fabric-beta.jar`。

首次构建需联网下载 Fabric Loom 1.7.4、Minecraft 官方映射、Fabric Loader、Fabric API 和编译用依赖。若已下载对应的 MTR Fabric JAR 和 Distant Horizons API 7.3.0，可指定 `-PmtrCompileJar=/path/to/mtr.jar` 和 `-PdhApiJar=/path/to/dh-api.jar`。两者均不打入成品。MTR 依赖使用较新版本的 Loom 发布，构建任务 `remapMtrApi` 通过 TinyRemapper 将其转换至当前游戏的编译命名空间。该中间文件仅供 javac 使用。

## 版本来源

本分支从 [SR 3.1.0 的 Forge 源码快照](https://github.com/ShiraAya/Spline-Roads-Release/commit/fd7fd797bd8246d6401029321740db1d73b6fde2) 移植。原始源码包含从本项目旧类文件恢复的部分实现。Fabric 版使用独立的注册、事件、网络和 Mixin 接入，不需要旧 SR JAR。

## License

Copyright © 2026 ShiraAya. See the [Spline Roads Non-Commercial License](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md). Retain attribution and the license when redistributing. Clearly label modified distributions as unofficial. Commercial redistribution requires prior written permission from the original copyright holder.
