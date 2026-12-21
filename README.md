# Spline Roads 3.1.0 · Minecraft 1.21.1 NeoForge Beta

按默认键 `P` 打开编辑器。创造模式提供路网、设施、划区、建筑和地铁等工具，生存模式打开贴面装饰工具。

如果需要用 P 打开原版社交菜单，可在按键设置中为编辑器换一个键。

## 安装

- 使用 Java 21、Minecraft Java 版 1.21.1 和 NeoForge 21.1.268。
- 将 `splineroads-3.1.0-1.21.1-neoforge-beta.jar` 放入实例的 `mods`。每个实例只放一个 SR 文件，联机时客户端和服务端使用同一版本。
- 这是独立的 Beta 移植。请先备份世界和实例根目录中的 `sr_buildings`，建议在新世界或副本中试用。未验证从 Minecraft 1.20.1 Forge 直接迁移世界。
- 原生轨道及线路编辑需要另装 Minecraft Transit Railway 4.1.0-beta.2 的 NeoForge 1.21.1 版。未安装时，独立车站可使用标记节点。Distant Horizons 为可选远景集成。以上模组均未包含在安装包内。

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
