# Blockbench 设施夹具

在 Blockbench 桌面版 5.0.7 打开开发者控制台，执行本目录的 `export.js`。脚本在 Java Block/Item、Bedrock 和 Generic 三种工程中分别创建基座、双腿、横梁和带父组的灯头，再调用各格式的实际导出器。将返回对象的 `java.json`、`bedrock.json` 和 `free.native` 分别保存为这里的两份 `fixture.json` 和 `灯架.bbmodel`。PNG 来自同一返回对象中 `png` 的 data URL。Blockbench 会生成新的 UUID。

灯头的骨骼在 Generic / Bedrock 工程内绕 (6,16,0) 的 Z 轴旋转 30°。Java 导出的组支持名称，夹具用未旋转的组，防止误把编辑器分组信息当成 Java 方块模型的骨骼旋转。Bedrock 导出会把原骨名 `[Light]dengpao` 清理为 `Lightdengpao`，仍保留父子关系和旋转。原生 Generic 文件保留完整前缀。

专用服务器的 `runGameTestServer -PcustomFacilityServer -PsiteOnly -PsiteRunDir=customFacilityServer` 在测试工作目录安装夹具，验证导入、模型身份、碰撞、选取、禁转和普通路口。客户端的 `runClient -PcustomFacilitySmoke=edit -PfacilityTestDir=run/QA` 需要 Linux 桌面、xdotool 与 15.26.1 测试存档 `SR-Facility-Legacy`。旧档内的设施和四组环岛由 `CustomFacilityLegacyScene.build` 在 15.26.1 生成。第一次运行前，该实例的 `sr_facilities` 应为空；测试本身进入设施菜单并安装文件夹、两种 ZIP 和内嵌/相邻贴图的原生工程。改成 `reopen` 在同一实例重开。对存档副本损坏原灯架文件并放入同名 ZIP 后，`missing` 验证原对象的选择和移除。

### 复现 16.1 的部件数量回归

在本目录执行 `python3 many_parts.py /path/to/test-instance/sr_facilities`。生成器沿用上面 5.0.7 工程的原生立方体、贴图和骨骼数据，生成两个确定性的 Generic 工程。打开它们可在 Blockbench 确认分别有 257 和 1,000 个部件。第 257 件在栅格外侧，1,000 件工程的最后一件在另一侧。两个标记都属于带 `[Light]` 前缀的组。

先按上节跑过 `edit` 并保留其世界，复制到独立测试实例，将测试生成的损坏样本移出该副本的 `sr_facilities`，加入上述两项。以 `-PcustomFacilitySmoke=many-place` 和 `-PcustomFacilitySmoke=many-reopen` 依次启动客户端，保留同一 `-PfacilityTestDir`。两阶段会输出 `MANY` 耗时、截图和通过结果。最初的 Freeform 16 对相同两份工程均提示“模型超过 256 个方块”。专用服务器 GameTest 另用紧凑 Bedrock 几何核对全部 5,000 个碰撞分块及最末端单独探针。

### 五层楼梯与旋转碰撞

执行 `python3 walk_fixture.py /path/to/test-instance/sr_facilities` 生成五层薄踏步测试楼 Walk-5。在上述专用服务器命令中添加 `-PfacilityWalkFile=/path/to/test-instance/sr_facilities/Walk-5`，会在 0°、15° 和 45° 分别从街面穿门，沿折返楼梯走到五楼，再沿原路返回。每层核对站立玩家脚底的实际高度。使用 `-PcustomFacilitySmoke=building-walk` 在同一套旧档的独立客户端副本里，通过设施菜单以 15° 放置，用原版前进键实际行走。客户端截图写入实例的 `screenshots` 目录，最终状态写入 `facility-building-walk.txt`。
