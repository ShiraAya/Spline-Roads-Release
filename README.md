# Spline Roads 3.1.1 · Forge 1.20.1

按 **P** 打开道路与城市规划编辑器。道路、立交、街区、建筑、停车场、地铁和高铁站共用一个模组。此分支为 Forge 正式版，提供本轮完整功能。详见 [中英文更新记录](CHANGELOG.md)。

## 安装与升级

使用 Minecraft Java 版 1.20.1、Java 17 及 Forge 47.4.20 或更新的 47.x。先备份世界以及实例内的 `sr_buildings`、`sr_roads` 和旧版配置，再将旧版替换为 `splineroads-3.1.1.jar`。每个实例只保留一份 SR，客户端和服务端使用相同版本。

## 编辑器

- **强制建造**　按 P → 工具栏「›」→「强制建造·关」开启，再点一次关闭。此设置默认关闭，按世界保存，影响所有维度和使用者。单人房主或有权限的创造模式管理员可以切换。
- **施工前先备份**　开启后会放行重叠、净空和部分地形冲突，可能覆盖已有方块或把玩家困在地基内。请清空工地，切换后重新预览。关闭后保留已建工程，新操作恢复常规检查。权限、世界边界和输入有效性仍受检查。原生轨道端点对不能重复，一个站台只能归属一个车站。
- **隧道**　在「结构」→「隧道」中选择「双向中央墙」。默认沿用原截面。开启后沿有顶板的双向公路正反车道分界设置实体隔墙。已有隧道需选中后预览改建并确认。
- **预设与标牌**　在道路库点「预设」可搜索名称或 ID、收藏和查看最近使用。自定义横截面保存在实例目录 `sr_roads`，首次导入旧预设时保留原文件。新建龙门架后可继续点选安装位置，修改已有标牌时从列表选择目标。

## 可选集成

| 模组 | 作用与边界 |
| --- | --- |
| Minecraft Transit Railway | 使用与 1.20.1 Forge 对应的一套 MTR 和依赖。3.x 与 4.x 分别处理原生车站、站台、接轨和选轨。已验证过的版本包括 3.2.2-hotfix-1、3.2.2-hotfix-2、4.0.0 和 4.0.5。其他版本需有匹配的接口。请勿混装两个主版本或交叉读档。 |
| Xaero’s Minimap / World Map | 保留地图道路采样。依赖对应版本的地图写入接口。 |
| Distant Horizons | 可选远景显示。 |
| Rubidium / Embeddium | 路牌文字适配覆盖 Rubidium 0.7.1 和 Embeddium 0.3.31。两者任选其一，也可都不安装。 |

不装 MTR 仍可单独建地铁站、高铁站，用原木标记轨道节点。已有原生轨道的项目请恢复匹配的 MTR 后继续操作。3.x 原生接口探测未通过时，独立建站也会回退到标记模式。

部分道路预检、施工、轨道规划和重进场景曾测得额外开销。本次未合入实验性优化，不保证帧率或耗时与旧版相同。

## 从源码构建

使用 JDK 17，首次构建需联网获取 Forge、Minecraft 和编译依赖。无需旧版 Spline Roads、游戏存档或第三方模组安装目录。Distant Horizons API 7.3.0、MTR 3.2.2-hotfix-2、MTR 4.0.5、Rubidium 0.7.1 只用于编译，不打入安装包。

**正式包构建路径**　Linux x86-64，Python 3.10 以上和 curl。设置 `JAVA_HOME` 指向完整 JDK 17，在项目根目录执行以下命令。目录路径请避开冒号。

```sh
python3 tools/build_forge.py
```

脚本核对 Forge 47.4.20 安装器、Mojang 1.20.1 文件及可选依赖摘要，在 `build/forge` 准备官方映射和编译类路径，编译全部 Java 源码，再用 Forge Auto Renaming Tool 生成运行时名称。产物为 `build/libs/splineroads-3.1.1.jar`。仅分发模组包，请勿分发构建缓存和游戏依赖。

**Gradle 工程**　保留 Gradle Wrapper 8.8 与 ForgeGradle 6.0.54。开发构建命令为 `./gradlew clean build`，Windows 使用 `gradlew.bat clean build`。若已有相应的本地 Forge 编译依赖，可分别用 `-Pmtr3CompileJar=路径`、`-PmtrCompileJar=路径` 和 `-PvertexWriterCompileJar=路径` 指定 MTR 3、MTR 4 和 Rubidium。

本工程基于公开的 [3.1.0 源码](https://github.com/ShiraAya/Spline-Roads-Release/tree/fd7fd797bd8246d6401029321740db1d73b6fde2)。早期部分 Java 文件由本模组的已编译类配合官方映射恢复。编译器、调试信息和压缩方式可能导致重新构建的文件校验值不同。

## License

Copyright © 2026 ShiraAya. See the [Spline Roads Non-Commercial License](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md). Retain attribution and the license when redistributing. Clearly label modified distributions as unofficial. Commercial redistribution requires prior written permission from the original copyright holder.
