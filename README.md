# Spline Roads 3.1.0

Spline Roads 是面向 Minecraft Java 版 1.20.1 的道路网络与城市规划编辑器。按默认键 `P` 打开编辑器。道路、划区、建筑和地铁工具都在同一个 Forge 模组中。

## 安装

1. 使用 Java 17 和 Minecraft 1.20.1 对应的 Forge 47.4.20 或更新的 47.x 版本。
2. 先备份世界和实例根目录中的 `sr_buildings`，再将旧版 SR 替换为 `splineroads-3.1.0.jar`。同一实例只留一个 SR 文件。联机时请让服务端和客户端使用同一版本。
3. 若要生成原生站台轨道，可安装对应的 Minecraft Transit Railway。未安装时，高铁站用原木标出轨道节点。Distant Horizons 是可选的远景集成。两者均需另行获取。

## 从源码构建

在项目根目录使用 JDK 17。首次构建需要联网下载 Gradle、Forge 及编译依赖。

| 系统 | 构建命令 |
| --- | --- |
| Linux、macOS | `./gradlew clean build` |
| Windows | `gradlew.bat clean build` |

Gradle Wrapper 固定为 8.8，ForgeGradle 为 6.0.54，使用 Minecraft 1.20.1 官方映射和 Forge 47.4.20。Distant Horizons API 7.3.0 和 MTR 4.0.5 仅用于编译。若已取得对应的 MTR Forge JAR，可在命令末尾添加 `-PmtrCompileJar=/path/to/mtr.jar`。构建产物位于 `build/libs/splineroads-3.1.0.jar`。

## 版本与来源

正式版沿用 3.1.0-Beta.5 的程序逻辑，仅更新版本标识、模组信息和编辑器内的版本文字。安装包的 SHA-256 为 `65654f8c57114e715f5b3a0105a3d0bd83f11a8804383c9274a6d47859083ac0`。

本仓库提供该版本的独立源码快照，构建时无需旧版 SR。源码包含从早期工程沿用的文件、本版维护源码，以及使用官方映射从本模组已编译类恢复的部分 Java 文件。恢复过程可能改变局部变量名和控制流写法。重新编译的字节码、调试信息和压缩结果可能与发行文件不同。安装时请使用发行页的正式 JAR。

## License

Copyright © 2026 ShiraAya. See the [Spline Roads Non-Commercial License](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md). Retain attribution and the license when redistributing. Clearly label modified distributions as unofficial. Commercial redistribution requires prior written permission from the original copyright holder.
