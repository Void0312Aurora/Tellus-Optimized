# Cube-Net 场地原生接线：第二阶段

> 本页保留当时第二阶段接线及双版本验证结果。当前工作树仅构建 Fabric 1.20.1；1.21.1 为历史记录。

本阶段在第一阶段 source / SitePlan / ArnisSiteLayout / Overlay 基础上，增加默认关闭的原生路径。它不是区域真实 DEM、持久化存档或 DH 可视验收完成声明。

## 启用边界

- JVM 参数 `-Dtellus.sites.enabled=true` 在构造 Cube-Net generator 时采样；默认 `false`。
- 场地包仍由 `tellus.sites.manifest` 指定，source 自身的 disabled / incomplete 语义不变。
- 开关、source 包、地形来源、缩放和世界 seed 应在 generator 生命周期内固定。更新这些输入应建立新的规划 epoch / 新 generator，不能把已有区块当作自动迁移结果。
- 本轮没有安装模组、启动客户端、写入已有世界或重生成存档。第一次实际启用应在单独的验收世界进行。

## 规划与组件

`CubeNetSiteRuntime` 由 generator 持有。区块查询只发现候选；每个候选都从完整 feature 的交互 bounds 重新闭包，取得完整组件与严格 coverage，再调用 immutable terrain / protection factory。

原先精确多边形查询存在单向闭包：外环 bbox 可以发现洞内球场，而球场窗口可能完全处于外环洞内。新增明确的 `sitesForGeoAreaCandidatesWithStatus` bbox 候选入口和 `prepareCandidates`，保留普通 source 查询的精确几何语义。此路径的组件是保守 bbox 组件，不是精确 mask 的最小连通分量。

缓存 identity 使用完整 feature 内容、source revision、face、settings、world scale 与 seed；不把 chunk seed、诊断 query bounds 或 source Snapshot record equality 当作 identity。组件缓存按 entries / cells 有界。同一组件并发准备只发布一个完整 Overlay；失败不缓存成自然地形成功结果。一个 chunk 碰到多个组件时，各组件独立使用预算，不重新施加 chunk 前缀预算。

覆盖缺失、规划缺高程、资源预算、跨 face / 不支持 bounds 等路径保持明确失败或原有 intentional fallback 诊断。未接入跨 face 的单平台求解器。

## 原生地表与写入

- `SphereChunkSampler.SurfaceData.groundTopOverride` 是 nullable 整数 ground-top；旧 2–6 参数构造器与原始物理高程 API 保留。
- `TellusSphericalColumnRules.groundHeight`、production kernel 和两版 materializer 使用相同整数覆盖；不通过浮点高程反算，水位仍使用原物理高程换算。
- 所有列先完成组件准备与完整组件竖直范围检查，再进入 native terrain fill。竖直范围包含整个组件的最终 ground 与 fixture dy，而非只检查当前区块。
- canonical 与 rotated apron 从同一完整组件取得最终 ground。native writer 只写所属 native chunk 的坐标；apron 不依赖加载 canonical owner 才获得平台与设施。
- 顶面调色与 fixture 分离于土方。`getBaseHeight`、`getBaseColumn`、地下地表保护、树锚点和 realtime snow 的地面高度接入最终整数列。
- 原始道路 profile / grading 采样仍读自然地形，不递归读取场地结果。普通路径在开关关闭时保持既有行为。

## 保护及装饰范围

生产 inputs factory 对完整组件的 coverage 窗口验证 roads、road areas、buildings 与 water 来源。道路/建筑/道路面栅格、原始水列/水面与 landmark 基座保持保护；依赖不齐时，在 terrain fill 前失败，不先写半个场地。保护使用不可变原始来源，不依赖装饰过的 heightmap。

硬质场地的 custom-tree 锚点被排除；公园保留自然植被语义。原生场地表面在 terrain fill 后写入，在 vanilla decoration 后恢复，并清除该列既有植物；设施在 realtime snow 前放置，已有非植物占位不被 fixture 覆盖。

尚需独立验收的边界：

1. 邻块后续树冠/vanilla feature 向硬质场地的跨块写入尚无全局植被写入 guard；当前 anchor 排除和本块清理不等价于所有装饰顺序下的冠幅裁剪证明。
2. 当前生产保护保留道路和入口，不提供真实道路 deck / 建筑门槛 anchor 自动求解。纯 runtime 支持显式 anchors，原生合成测试使用它固定 oracle 平台高度。
3. realtime snow 接入最终高度，但尚未做真实天气/积雪/植被装饰回放验收；源 DEM neighbourhood slope 仍是原始坡度信息。
4. default factory 的完整保护 bbox 有资源上限；大型复杂组件不应被当作成功但缺失场地的区块缓存。
5. `directLodFeatureSafe()` 保持 `false`。DH 继续 true-chunk 路径，未声称 direct LOD 已包含设施或与真实世界视觉一致。

## 验证层次

- 纯模型：Source、Preparation、Runtime、SitePlan、Layout、Overlay 与整数覆盖测试。
- 原生合成：真实 manifest/GeoJSON → Source → Runtime → 两版 generator → 真 ProtoChunk。场景覆盖完整跨块平台、标线/球网、保护列、倒序生成、最终高度查询、覆盖缺口写入前失败、设施占位与无 owner 的旋转 apron。
- 既有回归：道路、建筑、LOD、原始 materializer 与 kernel parity。
- 本阶段最终命令、JUnit XML 统计、源码摘要与边界以 第二阶段验证回执（历史本地报告，未纳入 Git：`output/tellus-site-phase2-20261117/verification-receipt.json`） 为准（相对 Workshop）；正文不把 parse-only 或隔离编译表述为 native 执行通过。两版另有显式 legacy/unified 实际生产路径逐方块一致性测试，并检查 unified TERRAIN stage 的执行记录。

后续优先在隔离验收世界使用真实场地包与 DEM，进行源顺序/区块顺序、完整 vanilla 装饰、存档重载及 DH true-chunk 可视对比，再决定是否扩大默认启用范围。

## 实际执行结果（2026-11-17）

| 定向 Gradle / JUnit | 通过 | 预期跳过 | 失败/错误 |
|---|---:|---:|---:|
| mc1201 | 374 | 2 | 0 |
| mc1211 | 151 | 2 | 0 |

两版各 11 个场地原生测试全部通过，使用真实 ProtoChunk；另有两版各 3 个整数高度 materializer 测试。完整命令、逐套件数据、22 份源码/测试构建前后 SHA256 一致性与原始 JUnit XML 已归档。构建为 offline 定向回归，不是全仓所有测试。

显式 legacy/unified 原生回归同时检查生产 TERRAIN stage 执行记录。最后审查还发现并修复 badlands 后处理/semantic planner 仍按 raw DEM 高度回写的遗漏，以及 structureSurfaceY 预检高度；新增 natural Y90 切至平台 Y84 的两路径回归，断言实际多层条带写入、平台以上为空，并检查关闭场地时保留 raw Y90。这些测试使用显式 biome 判据准入，但运行生产 band kernel/循环和 native writer，不替代真实坏地区域验收。
