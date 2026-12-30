# Spline Roads 3.2.0 · Fabric 1.21.1

Minecraft Java 1.21.1 / Fabric Loader 0.16.14 及以上 / Fabric API 0.116.1 及以上 / Java 21

## 新增与扩展

- **城市规划与建筑**：扩充建筑库和街区规划功能。通过矩形或多边形划定区域，自动规划街区、内部道路和建筑，也可独立放置及编辑建筑。建筑库共 685 款，涵盖住宅、商业、办公、工业、学校、景点、游乐设施、加油站、充电站及服务区等。
- **岸堤、港口与滨水步道**：新增沿岸规划，根据水位与地坪生成港区设施及内部道路，并接入既有路网。道路铺装沿弯道连续延伸，港口入口与外部道路平顺衔接。
- **Michi 道标工坊**：内置 118 个模板，可编辑牌面、预览、直接放置或导出模型。
- **匝道俯视编辑**：在匝道工具中按 **M** 进入俯视模式，查看和调整匝道路线。
- **操作指南与多语言**：新增 55 个操作流程、95 个演示分支。编辑器支持简体中文、繁体中文、英语、日语和韩语。创造模式按 **P** 打开编辑器，悬停工具并按 **F1** 查看帮助。

## 道路编辑改进

感谢 LexFreez 在 [#14](https://github.com/ShiraAya/Spline-Roads-Release/issues/14) 提出的建议。

- **端点继承横截面**：从既有道路开放端点续画时，可自动继承车道、人行道、应急车道及路侧设施等配置。仍可关闭继承、切换预设或手动编辑横截面。
- **平滑纵坡**：直线、圆弧和自由曲线均可采用平滑纵坡，在保留控制点标高的同时改善坡段衔接。
- **强制拆除**：当普通拆除因外部方块修改或区块未加载受阻时，可在「选择」中预览并确认强制拆除。保留可识别的外部改动、方块实体及容器，支持取消、撤销与重做。需要重建相邻道路的复杂结构仍使用常规拆除流程。

## 其他改进

- 改进近地道路及匝道的边界衔接，避免护栏外出现不必要的坑洞，同时保留有实际高差的边坡。
- 改进双向道路开放端续接、人行道尖角、明挖隧道挡墙壁灯和铁路隧道照明。
- 修正断开连接时的区块清理，避免在错误的线程释放区块票。

## 可选模组兼容

- Distant Horizons 3.3.3：补充远景道路绘制，适配 Iris 1.8.14-beta.1 的地形着色器接口。
- Xaero 小地图、世界地图：支持地面、高架和地下道路采样，并适配 Sodium 0.8.15。
- MTR 4.1.0-beta.2（Fabric 1.21.1）：支持原生站台与接轨。未安装兼容的 MTR 时，可独立建站，使用原木标记轨道节点。

## 安装

安装与游戏版本匹配的 Fabric API。将 `splineroads-fabric-1.21.1-3.2.0.jar` 放入 `mods` 文件夹，每个实例只保留一个 SR 版本。升级前建议备份世界、道路与建筑预设；客户端和服务端使用相同版本。

SHA-256: `360b059493d392a1f4596ad844e4b86ed46f7c0c00baa4b0ddbcdeb1614de1e3`

## English

Minecraft Java 1.21.1 / Fabric Loader 0.16.14 or later / Fabric API 0.116.1 or later / Java 21

### New and expanded features

- **Urban planning and buildings:** Expanded the building library and district planning tools. Draw a rectangular or polygonal area to generate districts, internal streets and buildings automatically, or place and edit buildings independently. The library contains 685 designs, including residential, commercial, office and industrial buildings, schools, landmarks, amusement facilities, fuel stations, EV charging stations and service areas.
- **Seawalls, ports and waterfront promenades:** Plan waterfront areas according to water and ground levels, generate port facilities and internal roads, and connect them to existing streets. Paving follows curved roads continuously, and entrances transition smoothly to connecting roads.
- **Michi sign workshop:** Choose from 118 templates, edit signs, preview them, place them directly or export their models.
- **Overhead ramp editing:** Press **M** in the ramp tool to view and adjust ramp routes in an overhead view.
- **Operation guide and localization:** Added 55 workflows with 95 demonstration branches. The editor supports Simplified Chinese, Traditional Chinese, English, Japanese and Korean. Press **P** in Creative mode to open the editor, then hover over a tool and press **F1** for help.

### Road editing improvements

Thanks to LexFreez for the suggestions in [#14](https://github.com/ShiraAya/Spline-Roads-Release/issues/14).

- **Cross-section inheritance:** Extend an open road endpoint to inherit lanes, sidewalks, emergency lanes and roadside features. You can disable inheritance, select another preset or edit the section manually.
- **Smooth grades:** Straight lines, arcs and freeform curves support smooth vertical profiles, preserving control-point elevations while improving grade transitions.
- **Force removal:** When external block changes or unloaded chunks prevent normal removal, preview and confirm force removal in the selection tool. It preserves detectable external edits, block entities and containers and supports cancellation, undo and redo. Complex structures that require rebuilding adjacent roads still use the normal removal workflow.

### Other improvements

- Improved terrain-edge transitions for roads and ramps near ground level, preventing unnecessary pits beside guardrails while retaining slopes where there is a genuine elevation difference.
- Improved extensions at open two-way road ends, sharp sidewalk corners, retaining-wall lights in open-cut tunnels and railway tunnel lighting.
- Fixed chunk-ticket cleanup on disconnect to avoid releasing tickets from the wrong thread.

### Optional integrations

- Distant Horizons 3.3.3: Added distant road rendering and adapted the terrain shader interface for Iris 1.8.14-beta.1.
- Xaero's Minimap and World Map: Supports surface, elevated and underground road sampling, with Sodium 0.8.15 integration.
- MTR 4.1.0-beta.2 for Fabric 1.21.1: Supports native platforms and track connections. Without a compatible MTR version, standalone stations remain available and logs mark track nodes.

### Installation

Install Fabric API for your game version. Place `splineroads-fabric-1.21.1-3.2.0.jar` in the `mods` folder, with only one SR version per instance. Back up worlds and road/building presets before updating. Use the same version on the client and server.

---

# Spline Roads 3.1.1 · Fabric 1.21.1 Beta

## 中文

- 修复 P 编辑器快速跨区移动后立即退出世界时，区块卸载可能卡在保存阶段的问题。
- 接入 Xaero 小地图与世界地图。地面道路深灰，高架浅灰，地下土黄。
- 新增按世界保存的强制建造开关，默认关闭。切换后需重新预览。修正施工、撤销、重做与异步任务的模式校验。
- 修复隧道洞口墙脚缺块，加入可选双向中央隔墙，更新桥墩模型和设施文字排版，修复路牌正面文字不显示。
- 改进弯道自由匝道接入、自动立交与道路预设管理。支持 MTR 4.1.0-beta.2 对应接口。未安装兼容 MTR 时，独立车站用原木标记轨道节点。

## English

- Fixed a world-save stall after quickly moving the editor camera across distant chunks and immediately leaving the world.
- Xaero’s Minimap and World Map show streets in dark gray, elevated roads in light gray, and underground roads in ochre.
- Added a world-wide force-build setting, off by default. Preview again after switching modes. Updated construction, undo, redo and queued-job validation.
- Fixed missing terrain at tunnel portals, added optional center walls in two-way tunnels, and revised bridge piers and sign lettering. Fixed missing text on sign faces.
- Updated curved ramp connections, automatic interchanges and road presets. Targets MTR 4.1.0-beta.2. Standalone stations use log markers when compatible MTR support is unavailable.
