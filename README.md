# Spline Roads 3.0.0

Spline Roads 是 Minecraft 的道路建造模组。你可以绘制样条道路，连接路口与匝道，建造立交、桥梁和隧道，也可以设置道路标志和交通信号灯。模组还提供可选的 MTR 和 Create 铁路路基联动。

## 安装与使用

1. 准备 Java 17、Minecraft 1.20.1 和 Forge 47.4.20。
2. 下载 [splineroads-3.0.0.jar](https://github.com/ShiraAya/Spline-Roads-Release/releases/download/3.0.0/splineroads-3.0.0.jar)，放入游戏实例的 `mods` 目录。升级时先移出旧版 JAR。联机时，客户端和服务端安装相同版本。
3. 使用 Forge 启动游戏，在创造模式中按默认键 `P` 打开道路编辑器。

## 获取源码与构建

本次提交提供 3.0.0 源码。请在本页通过 **Code → Download ZIP** 下载，或克隆本仓库。GitHub 在 3.0.0 发布页底部自动生成的两个 **Source code** 归档仍指向 2.2 版源码。

安装 JDK 17，在源码根目录运行 `./gradlew jar`。Windows 使用 `gradlew.bat jar`。首次构建需要联网下载 Gradle、Forge、MTR 和 Distant Horizons API 等编译依赖。构建完成后，重混淆的安装包位于 `build/libs/splineroads-3.0.0.jar`。

## 许可

Spline Roads 原创内容采用[自定义非商业许可](LICENSE)。随附资源和构建工具的许可见[第三方声明](THIRD_PARTY_NOTICES.md)。
