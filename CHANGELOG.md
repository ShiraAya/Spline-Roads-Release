# Spline Roads 3.2.0 · NeoForge 1.21.1

Minecraft Java 1.21.1 / NeoForge 21.1.268 及以上的 21.1.x 版本 / Java 21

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
- 修正新版客户端对 macOS 触控板横向滚动的处理，避免无效滚动误触发列表或视角变动。

## 可选模组兼容

MTR 4.1.0-beta.1 或 beta.2（NeoForge 1.21.1）支持原生站台与接轨，二选一安装。未安装 MTR 时仍可独立建站，并使用原木标记轨道节点。

## 安装

将 `splineroads-neoforge-1.21.1-3.2.0.jar` 放入 `mods` 文件夹，每个实例只保留一个 SR 版本。升级前建议备份世界、道路与建筑预设；客户端和服务端使用相同版本。

SHA-256: `dc988c56552a9888250c349e8d22e32c45338efcb7f101e9c2a61029510ab46e`

## English

Minecraft Java 1.21.1 / NeoForge 21.1.268 or a newer 21.1.x version / Java 21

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
- Fixed horizontal trackpad scroll handling on macOS to avoid unintended list or camera movement from invalid scroll input.

### Optional integrations

MTR 4.1.0-beta.1 or beta.2 for NeoForge 1.21.1 supports native platforms and track connections. Install only one of these versions. Without MTR, standalone stations remain available and logs mark track nodes.

### Installation

Place `splineroads-neoforge-1.21.1-3.2.0.jar` in the `mods` folder, with only one SR version per instance. Back up worlds and road/building presets before updating. Use the same version on the client and server.

---

# Spline Roads 3.1.1 · NeoForge 1.21.1 Beta

## 中文

- 新增世界级强制建造开关，默认关闭。切换后须重新预览，修复重叠施工的任务确认、事务恢复和历史操作。
- 修正隧道缺块，新增可选的双向中央墙。重做桥墩，修复设施文字、自动立交和自由匝道接入。
- 道路库新增预设搜索、收藏和最近使用，自定义道路可按文件管理。
- 适配 MTR 4.1.0-beta.1 和 beta.2。无可用 MTR 时保留独立车站和原木标记。

## English

- Added a world-wide force-build setting, off by default. Changing it requires a fresh preview. Fixed job confirmation, transaction recovery and undo/redo for overlapping builds.
- Fixed gaps in tunnels and added an optional divider for two-way tunnels. Reworked bridge piers and corrected sign text, automatic interchanges and free-form ramp connections.
- Added search, favorites, recent presets and file-based storage for custom roads.
- Added support for MTR 4.1.0-beta.1 alongside beta.2. Standalone stations keep log markers when no supported MTR build is present.
