# Spline Roads 3.2.0

Spline Roads 是为 Minecraft 打造的道路与城市规划模组，提供道路、立交、街区、建筑、港口、停车场、地铁和高铁站等建造工具。

创造模式按 **P** 打开编辑器，悬停工具后按 **F1** 查看操作指南。支持简体中文、繁体中文、英语、日语和韩语。

- [GitHub Releases](https://github.com/ShiraAya/Spline-Roads-Release/releases)：下载与游戏版本和加载器匹配的安装包。
- [更新记录 / Changelog](CHANGELOG.md)

## 主要功能

### 道路与立交

- 支持直线、三点圆弧、自由曲线，编辑道路横截面、标线、设施和道路纵坡。
- 支持道路端点接续、节点与切线吸附、横截面继承和平滑纵坡。
- 支持路口、环岛、信号灯、车道转向、自由匝道及自动立交；在匝道工具中按 **M** 切换俯视编辑。
- 支持地面道路、高架、隧道及相应的地形边界处理。

### 城市规划

- 使用矩形或多边形规划街区及内部道路，也可独立放置和编辑建筑。
- 建筑库共 685 款，包含住宅、商业、办公、工业、公共建筑、学校、景点、游乐设施及道路服务设施。
- 支持岸堤、港口及滨水步道规划，港区道路可接入既有路网。
- 支持停车场、地铁站及高铁站建造。

### 道路设施与操作指南

- **Michi 道标工坊**内置 118 个模板，支持编辑、预览、放置和导出道路标牌模型。
- 道路横截面预设支持搜索、收藏、最近使用及自定义编辑。自定义预设存放在实例的 `sr_roads` 目录。
- **F1 操作指南**覆盖 55 个流程、95 个演示分支。

## 安装与升级（Forge 1.20.1）

- Minecraft Java 版 1.20.1
- Java 17
- Forge 47.4.20 及以上的 47.x 版本

下载 `splineroads-forge-1.20.1-3.2.0.jar`，放入实例的 `mods` 文件夹。每个实例只保留一个 SR 版本，客户端和服务端须使用相同版本。升级前请备份世界、`sr_buildings`、`sr_roads` 和配置。

## 操作说明

- **续画**：在绘制工具中从普通道路或高速公路开放端点起笔，可继承既有横截面。反向续画时对应调整方向和两侧配置；也可关闭继承、自选预设或编辑横截面。
- **纵坡**：在绘制设置中选择「纵坡 · 平滑」，使高差变化更平顺。
- **强制拆除**：进入「选择」→「强制拆除」，检查预览范围和保留数量，再按提示确认；按 **Esc** 取消。支持撤销和重做。该操作保留可识别的外部改动、方块实体和容器；涉及重建相邻道路的复杂结构仍需使用常规拆除流程。无法识别与原方块状态完全相同的替换。
- **强制建造**：在编辑器顶部工具栏切换。默认关闭；开启后可放行重叠、净空及部分地形冲突，可能覆盖已有方块。施工前请备份存档并核对预览。
- **隧道中央墙**：在「结构」→「隧道」选择「双向中央墙」，可为有顶板的双向公路设置实体隔墙。

## 可选模组兼容

| 模组 | 支持内容 |
| --- | --- |
| Minecraft Transit Railway | 适配原生车站、站台、接轨和选轨。此前验证过 3.2.2-hotfix-1、3.2.2-hotfix-2、4.0.0、4.0.5。Forge 1.20.1 使用相应主版本及其依赖，不混装 MTR 3.x 与 4.x。 |
| Xaero’s Minimap / World Map | 地图道路采样。 |
| Distant Horizons | 可选远景显示。 |
| Rubidium / Embeddium | 路牌文字渲染适配，包括 Rubidium 0.7.1、Embeddium 0.3.31。两者任选其一，也可均不安装。 |

不安装 MTR 也可以建造车站，通过原木标记轨道节点。

## 从源码构建（Forge 1.20.1）

使用 JDK 17。首次构建需要下载 Forge、Minecraft 和编译依赖。

正式安装包构建：Linux x86-64、Python 3.10 及以上、curl。将 `JAVA_HOME` 指向 JDK 17，在工程根目录执行：

```sh
python3 tools/build_forge.py
```

使用 Gradle Wrapper 8.8 与 ForgeGradle 6.0.54 的开发构建：

```sh
./gradlew clean build
```

Windows 可使用 `gradlew.bat clean build`。若已有相应的 MTR 3、MTR 4、Rubidium 编译依赖，可通过 `-Pmtr3CompileJar=路径`、`-PmtrCompileJar=路径`、`-PvertexWriterCompileJar=路径` 分别指定。

正常构建输出：`build/libs/splineroads-forge-1.20.1-3.2.0.jar`。

## License

Copyright © 2026 ShiraAya. See the [Spline Roads Non-Commercial License](LICENSE) and [third-party notices](THIRD_PARTY_NOTICES.md). Retain attribution and the license when redistributing. Clearly label modified distributions as unofficial. Commercial redistribution requires prior written permission from the original copyright holder.
