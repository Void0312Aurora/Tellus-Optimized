# Cube-Net 当前开发状态

截至 2026-12-27，源码基线 `ab9d623`（统一后的 `main`，Fabric 1.20.1）。本页汇总当前实现、已解决的问题和下一步的实际边界；配置及运行行为以[生成器文档](cube-net-generator.md)和源码为准，历史实测以[验证记录](validation/README.md)为准。本次文档整理没有重跑真实世界或客户端验收。

状态的含义：

- **已解决**：原问题已有修复或已通过实测排除，不因扩展能力或性能仍有后续工作而重新列为缺陷。
- **已实现、待进一步验收**：生产代码已接入，注明已有测试、启用条件和仍需验证的真实场景。
- **尚未实现 / 未验收**：分别表示缺少所需能力，或已有实现但缺少相应实测；历史原生 FULL 不等同于最新版本的视觉验收。

## 望江校区三个主要问题

三个原问题均已解决。详细调查、实测列数据、原生生成记录及历史限制见[望江验收与重生成报告](validation/cube-net-wangjiang-acceptance-20261111/README.md)。

| 原问题 | 状态 | 结论与证据 |
| --- | --- | --- |
| 水面与相邻地面相差 78 格 | **已解决** | 当时 Cube-Net 共用的 Earth 水体解析器误用了 Mercator 自动垂直缩放，而非 64 格区域接缝。调整 Cube-Net 水体解析设置后（`a3f2da6`），两根真实原生列的顶面由 624 / 546 变为 546 / 546，旧 Y=624 处为空气。该处是河流，不能用先前独立的湖泊保护测试（`475531d`）作为这处高差已经修复的证据。 |
| 普通地形看似过于平坦 | **已解决（排除恒高缺陷）** | 7,027 个地理样本中，10 km 范围的 DEM 为 469.1–540.1 m；1,181 / 1,183 个暴露自然地面样本恰好符合 `Y=64+ceil(DEM)`。两条 2 km 剖面高差约 20.0、18.6 m。当时数据实际回退到 z12（当地约 16.4 m 像元），加上成都平原地势和方块量化，可以解释平坦观感。更精细的 DEM 是独立的数据质量改进。 |
| DH 灰块、远处建筑/道路/树木缺失 | **已解决（原缺陷路径隔离）** | 望江同位置 direct/chunk A/B 确认原 direct LOD 只生成地形，native chunk 路径具有原生特征。自 `475531d` 起，生产生成器的 `directLodFeatureSafe()` 返回 false；即使请求 direct 也回退到 native chunk。完整 direct 特征支持及长距离运行性能仍需另行开发、验收。 |

原来的 10 km 存档曾有 1,360,402 / 1,360,402 目标区块为 FULL，但存在旧 `minY=0,height=1024` 竖直截顶风险，并已按用户要求退役。11 月 12 日的 `minY=0,height=1280` 重生成 pilot 有 1,207 / 1,207 FULL、最高地表 Y=1126、零近顶或顶界列；这证明该 pilot 中的高度边界修正，而非最新主线下整个 10 km 地图已重新验收。旧地图、客户端和原始外部报告不是当前 checkout 中的交付物。

## 当前生成能力

下表引用现行源码、已有本地测试结果或明确注明日期的历史原生实测，不将旧测试计数累计为新的验收结果。

| 模块 | 当前实现及已有验证 | 尚需验证或明确限制 |
| --- | --- | --- |
| 多层道路 | `fa1dd48` 实现完整道路 profile、bridge/tunnel、多 Y 路面及稳定冲突规则；`661eb61` 接入生产生成。已有 `CubeNetRoadGenerationTest` 原生区块测试；[11 月 14 日报告](validation/cube-net-road-fix-20261114/README.md) 记录 44 个道路专项通过、16 个独立 checker 场景及真实缓存 16/16 新 FULL。 | 源数据不提供普遍可靠的测绘桥面高程；坡道和短桥采用连续规划。用户原截图立交及完整跨面、真实画面未因上述测试而通过。 |
| 建筑与室内 | 望江原生楼板接地及分层屋顶修复有实测。现行支持 CNBH 栅格足迹采样、BHDSI fallback（见[数据包说明](../README.md#building-heights-native-cnbh-raster-sampling-bhdsi-fallback)）、逐列屋顶、足迹感知室内；`6a9c70e` 补齐 footprint/group 中位地基、楼层别名和重叠部件顺序。已有 `CubeNetBuildingPlanTest`（21 项）及 `CubeNetBuildingInteriorGenerationTest`（8 项）通过记录。 | 1:1 原生室内有同面及可用足迹条件；任意坡地、跨面建筑及真实城区视觉不能由这些回归代替。已生成区块不会因更换 JAR 自动重建。 |
| 场地 | `a3f2da6`、`661eb61` 接入源、规划、整数地表、原生设施和 apron；`3a18ac6` 补齐硬质场地跨块植被写入保护和确定性道路/建筑自动高程锚点。已有 `CubeNetSiteGenerationTest`（11 项）及 `CubeNetSiteProtectionAndAnchorTest`（4 项）通过记录。 | 默认关闭，需 `-Dtellus.sites.enabled=true` 与可用区域 manifest（默认数据路径或 `tellus.sites.manifest` 显式指定）；边界和启用方法见[场地说明](site-integration-plan.md)。真实 DEM、复杂坡地门槛、真实装饰及存档/DH 可视验收未完成；跨 face 单平台求解器尚未实现。 |
| 地表和场地性能 | `b8dacac` 复用 badlands 地形网格及场地区块查询缓存；`5abcc47` 避免非场地列的额外自然地表计算并复用每区块 raw cache。 | 已接入优化，不等同于获得新的实测吞吐、峰值内存或 TPS 提升结论。 |
| 原版结构 | 已接入地表和地下结构的规则、结构查找保护及海底神殿适配。见[结构对接](cube-net-structure-parity.md)及[11 月 10 日原生验证](validation/cube-net-structure-fix-20261110/README.md)。 | 已有历史受控 native server/Mixin 烟测；自然结构生成和实机结构画面仍需专项检查，结构是否存在以当前 1.20.1 registry 为准。 |

## 运行接口与既有对接

- 当前仅构建 `mc1201`。Earth、Cube-Net、Sphere-Face 是不同原生生成器；Cube-Net 的实际单 Level datapack 配置见[生成器文档](cube-net-generator.md)。
- datapack 工具暴露洞穴、地下深度、矿脉、地质石块、道路、建筑、结构等开关；出生点经纬度和陆地/海洋高度倍率也已实现。Earth 的 DEM 裁切字段 `min_altitude` / `max_altitude` 仍非 Cube-Net 字段，维度垂直范围是另一项设置，见[设置边界](cube-net-deferred-settings.md)。
- Overture `subtype=ocean` 是海洋分类权威；未完成或失败查询保留为 `UNKNOWN`，由 `CachingGeodeticOceanAuthority` 有界缓存。道路/场地等要求完整输入的路径各自有预检，不能把所有数据缺失一律当成无特征。
- 实际 loader bootstrap 的原生 pipeline 默认 UNIFIED，保留启动参数 `-Dtellus.worldgen.pipeline=legacy` 回退。原生重启、回退及历史持久化证据见[运行时验收记录](validation/native-runtime-default/README.md)，不是重新运行全量存档测试的声明。
- `/tellus map` 和 `/tellus weather` 已有命令/UI 路径；Cube-Net 实时功能需 JVM opt-in（`tellus.cubeNet.realtimeTime`、`tellus.cubeNet.realtimeWeather`、`tellus.cubeNet.historicalSnow`）。未把这三个属性实现为每世界持久化 datapack 设置；实际天气、历史积雪和传送体验仍取决于源数据、缓存、客户端通信和运行时状态。

## 后续开发与验收边界

- **真实区域验收**：在有真实数据的独立世界复验最新道路、建筑、已启用场地，检查存档重载和画面。保留已关闭的望江三个问题的回归观察，但不将新功能的验收缺失重新计作旧缺陷。
- **DH**：目前 native chunk 路径能够保留特征；高距离长路线的队列、区块释放、峰值 heap/TPS 仍需要测量。历史重生成客户端只取得 900 s、45 样本、最大已用 heap 2.3947 GiB、队列 4096→2640、无生成错误的有限观察，仍有服务器 late tick。feature-complete direct LOD 尚未实现。
- **跨面与渲染**：现有几何、原生回归、普通客户端和特定 Sodium/Iris/DH 组合均有分范围证据。M11 双向逐帧 zero-hold、GeoTP 完整体验、shader-on 完整矩阵与多人等仍须按[验收矩阵](validation/cube-net-acceptance-matrix-20261106/README.md)检查；不得把服务端或单个合成场景 PASS 替代这些门槛。
- **发布**：普通 Push/PR 继续完整构建测试，`dev-build` 只在手动运行 main workflow 且构建通过后发布。依赖的 DH release、[发行权利问题 #19](https://github.com/Void0312Aurora/Tellus-Optimized/issues/19) 尚需在实际发布前处理，详见[开发与发布说明](../README.md#development-builds-and-publication)。
