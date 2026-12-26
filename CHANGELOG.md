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
