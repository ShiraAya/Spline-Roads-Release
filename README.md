# Spline Roads 3.1.0 · Minecraft 1.21.1 NeoForge Beta

按默认键 `P` 打开编辑器。创造模式提供路网、设施、划区、建筑和地铁等工具，生存模式打开贴面装饰工具。

如果需要用 P 打开原版社交菜单，可在按键设置中为编辑器换一个键。

## 下载安装包

从 [GitHub Releases](https://github.com/ShiraAya/Spline-Roads-Release/releases) 选择与本分支匹配的 Beta JAR。不要把 GitHub 自动生成的 `Source code.zip` 放进 `mods`。

## 安装

- 使用 Java 21、Minecraft Java 版 1.21.1 和 NeoForge 21.1.268。
- 将 `splineroads-3.1.0-1.21.1-neoforge-beta.jar` 放入实例的 `mods`。每个实例只放一个 SR 文件，联机时客户端和服务端使用同一版本。
- 这是独立的 Beta 移植。请先备份世界和实例根目录中的 `sr_buildings`，建议在新世界或副本中试用。未验证从 Minecraft 1.20.1 Forge 直接迁移世界。
- Minecraft Transit Railway（MTR，NeoForge 4.1.0-beta.2）是可选模组。SR 用于建站台和连接轨道；装了对应版本的 MTR，SR 才能铺设 MTR 原生轨道。车厂和运营线路由玩家在 MTR 中创建。没装 MTR 时，SR 用原木标记轨道节点。Distant Horizons 为可选远景集成。以上模组均未包含在安装包内。

## 已知功能差异

- 未确认有被移除的 SR 独立工具。以下验证边界不表示对应功能未实现。

## 已验证与待验证

本版已在本机离线专用服务器实测编辑器、道路建造、撤销/重做、住宅划区、无 MTR 时的独立站建设及停服重进恢复。未验证正版账号认证。

- 已包含 MTR 接入；未验证装着 MTR 在游戏中铺轨并运行线路。原生轨道与线路采样已做独立测试。
- 未验证 DH、外部光影和跨版本或跨加载器存档迁移。安装 Beta 前请备份或使用新世界。

## 从源码构建

在项目根目录使用 JDK 21，首次构建需要联网下载依赖。

| 系统 | 构建命令 |
| --- | --- |
| Linux、macOS | `./gradlew clean build` |
| Windows | `gradlew.bat clean build` |

Gradle Wrapper 固定为 8.14.3，使用 ModDevGradle 2.0.151 和官方映射。Distant Horizons API 7.3.0 和 MTR 4.1.0-beta.2 仅用于编译。若已有对应的 JAR，可以添加 `-PmtrCompileJar=/path/to/mtr.jar`、`-PdhCompileJar=/path/to/dh-api.jar`。构建产物位于 `build/libs/`。

## 版本与来源

基于 ShiraAya 的 [Spline Roads 3.1.0 正式版源码](https://github.com/ShiraAya/Spline-Roads-Release/commit/fd7fd797bd8246d6401029321740db1d73b6fde2) 移植。保留原版源码中从本项目已编译类按官方映射恢复的部分 Java 文件，构建无需旧版 SR。该分支适配了 NeoForge 事件与网络、保存接口、物品数据组件、渲染缓冲、编辑器相机和选装模组接口。

## License

Copyright © 2026 ShiraAya. See the [Spline Roads Non-Commercial License](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md). Retain attribution and the license when redistributing. Clearly label modified distributions as unofficial. Commercial redistribution requires prior written permission from the original copyright holder.
