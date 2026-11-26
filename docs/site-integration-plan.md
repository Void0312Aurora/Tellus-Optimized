# Arnis 场地复用与 Tellus 接入设计

审查日期：2026-11-17。目标版本：Minecraft 1.20.1 与共享 1.21.1 Cube-Net 路径。

本文记录第一阶段历史与第二阶段实际接线。现已加入默认关闭的规范化场地 runtime、整数最终地表、两版 native surface/fixture writer 与 rotated apron 路径；部署和存档保持不动。第二阶段的实际实现、合成原生证据与剩余边界见 [原生接线说明](site-native-phase2.md)，下文第一阶段统计仍保留为历史证据。

## 第一阶段落地（2026-11-17）

- `OsmSiteFeature.AreaEvidence` 区分明确面积标签、GeoJSON polygon、multipolygon relation 和闭合 way 推断；Overpass 闭合 TRACK way 缺少 `area=yes` 时记为 `skipped_ambiguous_track_line`，不晋升为面积。
- 本地源提供 `revision()` 与 `DISABLED / COVERED_EMPTY / AVAILABLE / INCOMPLETE` 状态。共享 `TellusWorldgenSources.osmSites()` 懒加载注册；查询不发起网络请求。
- TRACK 首版只支持每个连通部件均有真实内洞的显式环带面。单外圈给出 `AMBIGUOUS_TRACK_AREA`，不猜内场、不采高程、不挖填；室内设施给出 `INDOOR`。有洞环带按原始足迹铺装与找平，内场不进入求解或外侧过渡。
- `ArnisSiteLayout` 不再推断胶囊环或把请求的八道静默缩为四道；当前只绘真实环带边界线，完整分道布局明确延后。球场准入检查整个用到的栅格及保护区，任何关键范围被切断则省略该球场标线与设施、保留合法底面。
- `CubeNetSiteOverlay` 新增 `earthworkOwnerAt / surfaceOwnerAt / surfaceAt / markedAt / surfaceCells / fixtures`。过渡土方不拥有材质，空贡献继续保留下层覆盖，设施只来自最终铺装 owner。邻域累计预算超限时整体给出无写入结果，避免任意前缀通过。仅相邻而不相交的硬质面不再强制共平台。
- [CubeNetSitePreparation](../src/main/java/com/yucareux/tellus/worldgen/site/CubeNetSitePreparation.java) 逐完整足迹与交互范围扩展源查询，返回不可变输入快照；覆盖缺口、预算或边界不支持时不暴露可规划的部分列表。`readyForPlanning` **只说明源输入准备完成，不表示可以写 native 区块**。查询预算仍受 seed 窗口影响，后续组件求解和缓存须使用归一化完整组件及版本，不能拿整个 Snapshot 作为几何身份。
- 可选区域审计将原 48 个候选区分为 46 个面积输入与两条源语义跳过；两条记录仍逐项报告，不按生成成功计数。当前测试证据见后续验证记录。


## 结论与当前状态

继续采用 **Arnis 规则的 Java 适配 + Tellus 自有空间数据、整片土方和区块写入**。复用足球/篮球/网球线型、简单门网、车位布局、用途到材质的映射，不引入 Rust WorldEditor、整套世界导出器或捆绑模型。

现场已经存在未提交的场地原型，不需要重新从零搭建：

| 组件 | 当前能力 | 运行时缺口 |
|---|---|---|
| [TellusOsmSiteSource](../src/main/java/com/yucareux/tellus/world/data/osm/TellusOsmSiteSource.java#L28) | 本地 manifest/SHA256、任意地理 bbox、完整多环足迹、覆盖检查 | 区域扩展、来源刷新生命周期与真实区域验收 |
| [SitePlan](../src/main/java/com/yucareux/tellus/worldgen/site/SitePlan.java#L18) | 整片高程、最大挖填量、外侧过渡、保护区与锚点 | 真实区域/DEM 验收、自动道路/入口 anchors、更多跑道角色 |
| [CubeNetSiteOverlay](../src/main/java/com/yucareux/tellus/worldgen/site/CubeNetSiteOverlay.java#L16) | 连通场地平台、顺序稳定的优先级、有限缓存 | 生产多来源统一热更新 epoch、精确 mask 最小组件 |
| [ArnisSiteLayout](../src/main/java/com/yucareux/tellus/worldgen/site/ArnisSiteLayout.java#L20) | 球场、车位、绿地铺装；多场、羽毛球、乒乓球、跑道扩展 | 更多几何拟合、运动设施、真实尺度与区域验收 |

[共享源入口](../src/main/java/com/yucareux/tellus/worldgen/TellusWorldgenSources.java) 已懒加载注册场地源。[1.20.1 生成器](../mc1201/src/main/java/com/yucareux/tellus/worldgen/CubeNetChunkGenerator.java) 与 [1.21.1 生成器](../shared/mc1211/src/main/java/com/yucareux/tellus/worldgen/CubeNetChunkGenerator.java) 现以独立的 `tellus.sites.enabled` 开关接入；默认关闭，不被 roads/buildings 的提前返回短路。Native fill 前应用最终整数地表，装饰核心恢复铺装及设施；当前状态为“可测试的原生实验路径已接线，真实 DEM/存档/DH 可视验收另行进行”。

已有 [Arnis 适配说明](arnis-site-reuse.md) 记录上游版本、许可证与改动范围。其文档中的几何约束仍须逐项与代码核验；文档宣称不替代运行证据。

## 复用边界

- **保留**：足球/篮球/网球线型，简易球门/球网，4×8 格车位和 5 格通道的初始规则，显式 `surface` 优先、用途默认材质。
- **Tellus 自有**：地理查询、球面投影、完整邻域、土方、道路/建筑/水体协调、原生区块和 apron 写入、DH 同步。
- **改良后保留**：多球场、羽毛球、乒乓球和跑道扩展。这些是 Tellus 新增能力，质量与数据推断应独立标注。
- **后续扩展**：篮球架、照明、围网、长椅、游乐设施。优先复用小型程序化几何；外部模型逐项核验来源与材质，不整包导入。
- **保持独立语义**：学校/体育中心/体育场边界用于组织子设施，默认不铺满；泳池需要挖池、水位和边缘几何规划，另立实现阶段。

## 接线前的实质问题与第一阶段处理

### 1. 明确边界、铺装、土方三种范围

拟议的几何契约应分别表达：

- `boundaryMask`：源记录的用途边界。
- `surfaceMask`：实际铺装、标线所在范围。
- `gradingMask`：参与整平的范围。
- `transitionMask`：有限外侧土方衔接。
- `protectedMask`：道路、建筑、地标、水体等受保护部分。

原源解析曾把闭合 way 接受为面，两条本地跑道标签也存在这种歧义。第一阶段已补面积证据并跳过歧义 track way；后续中心线支持应依据明确宽度构造带状足迹，并记录推断依据。

原跑道布局的外框胶囊环、2–6 格厚度和最多四道推断已移除。当前仅处理带真实内洞的环带面并描边；外圈不明的候选明确降级，内场不进入土方。后续精确分道与仅有中心线的跑道仍待专项实现。

### 2. 土方、铺装、设施分别决策

原 Overlay 将原面与外侧土方过渡共用 owner，容易压住下层材质。第一阶段现已拆分土方、实际铺装和设施查询。

当前查询为 `earthworkOwnerAt`、`surfaceOwnerAt`、`surfaceAt` 和 `fixtures`。没有表面贡献的候选不会掩盖下层。重叠可见决胜使用用途、具体范围和内容键，不让源 ID、名称或遍历顺序选择显示结果；缓存仍保留完整来源身份。

### 3. 从可用几何拟合球场

原网格的 9×9、65% 准入已替换为完整使用栅格检查，覆盖线宽及保护掩膜；被道路、洞或保护区切断的候选不再计作完整球场。

后续仍需先拆连通部件、扣除保护区，再改进朝向和场地矩形拟合；完整关键边线、门网位置和尺度均满足才计为一块可用球场。分离部件不共用跨空隙外框。显式 `quantity` 优先；缺数量时按尺度及几何推断并记录依据，避免把大网球区撑成一块巨型球场。室内球场由建筑/室内链路接管，避免仅省略线条却继续在室外整平铺地。

## 运行时数据与依赖

```mermaid
flowchart TD
  S[不可变场地源快照] --> N[完整场地组件与冲突邻域]
  R[基础地形与自然岸坡] --> D[道路高程 / 保护足迹 / 入口锚点]
  R --> P[整片场地高程规划]
  D --> P
  N --> P
  P --> E[最终地表高度与土方]
  P --> L[铺装 / 标线 / 设施布局]
  E --> V[原生区块 / 高度查询 / 植被与雪]
  L --> V
  V --> A[apron 映射与镜像]
  V --> H[DH 真实区块路径]
```

依赖单向流动。现有 `faces` / `roadPointSampler` 保留为无场地的基础采样器；拟议 `sampleNaturalSiteColumn(face,u,v)` 只读取基础地形与约定的自然调整。场地规划的 Terrain 回调不调用最终地表 getter、已装饰区块高度图或自己。

道路先由基础地形确定高程；道路面、桥梁、建筑基底、入口与水体作为保护区/约束输入。首版维持已验证道路与建筑高程权威，场地边缘向其衔接。多入口高差冲突时明确降级或规划台阶/坡道；后者属于后续能力，不通过互调高度 getter 迭代解决。

### 源与完整邻域

1. 共享 source 入口现有 `osmSites()` 和不可变来源版本，记录包摘要、覆盖和解析规则版本。运行时查询继续读取已准备的区域包，不在区块线程逐块请求 Overpass。
2. 明确区分 `DISABLED`、`COVERED_EMPTY`、`AVAILABLE`、`INCOMPLETE/NOT_COVERED`。当前已提供明确 QueryStatus，`BLOCKING` 仍不会补齐缺少的本地包。
3. 区块 bbox 只用来找种子场地；再沿完整足迹、过渡带、连通平台与重叠候选扩展到固定点，补齐道路/建筑保护邻域。每个请求同一组件的区块得到同一组输入。
4. 范围缺口及超预算按完整组件处理，避免把首次访问顺序决定的前几个面写入。覆盖外自然地形策略固化在世界配置中。
5. 缓存归属生成器/世界，key 纳入来源、DEM/预加载、水体、道路/建筑、种子、投影、尺度及规划规则版本。缓存清理后，旧异步结果在写入前再次核验 epoch。

现有源具有任意 bbox 查询能力，但当前安装包仅覆盖已准备的区域。后续扩大范围应继续下载完整区域或接入分块源，并重组完整原始足迹；少量 OSM ID 表不替代数据源。

## 具体实施阶段

| 阶段 | 交付物 | 完成条件 |
|---|---|---|
| P0 语义与规划修正（首轮已实现） | 几何角色、三类 mask、分层仲裁、可用球场准入、来源状态 | 跑道不误填内场；过渡土方不抢占下层材质；保护区不出现残缺设施 |
| P1 共享运行时接入（已接实验路径） | source/输入快照、独立开关、规范化组件与有界缓存 | 同一组件跨区块/查询顺序一致；场地开关不被道路或建筑开关短路 |
| P2 原生生成与 DH 区块路径（部分验证） | 整数地表、铺装/设施 writer、两版与旋转 apron 已接；合成 ProtoChunk 已测 | 真实 DEM、完整装饰/存档重载及 DH 可视验收继续 |
| P3 设施与数据扩展 | 篮球架/围网/照明、更多区域源、泳池专项规划 | 前述稳定性门槛持续通过；推断与源事实可区分 |

### P1/P2 已落地入口与保留边界

- 两版 generator 的 `siteRuntime` 独立于道路/建筑细节，`naturalSiteColumn` 只读基础地形、地标地基及自然岸坡，不读取场地输出。
- `CubeNetSiteRuntime` 使用完整 feature 的 bbox 候选闭包，保留有洞环带与洞内球场的关联。缓存不采用 chunk seed / Snapshot equality。覆盖和资源问题在写入前失败，unsupported 类型保留 intentional fallback 诊断。
- `SurfaceData.groundTopOverride`、共享 `groundHeight`、materializer 与 production kernel 使用同一整数 Y；`effectiveSiteColumn` 接入 canonical/apron terrain fill、两版 semantic base provider、基础高度/列、地下表面保护、树锚点与 realtime snow。
- Overlay 构造时累计整组件 ground 与 fixture 的竖直极值；`Region.requireVerticalRange` 在 native fill 前验证，不只检查当前 chunk。
- `placeCubeNetSiteSurfaces` / `placeCubeNetSiteDetails` 完成 version-specific block palette、顶部铺装/标线和相对最终 ground 的设施。设施只写空气或植物，不覆盖已有实体块；道路/建筑/水体与地标保护来自完整来源。
- 场地表面在 fill 后写入，在 vanilla stage 后恢复和清理本列植物，再进行 custom trees 与 realtime snow。邻块未来树冠的全局写入 guard、真实积雪回放仍待完成。
- apron 始终使用 canonical target face/U/V，owner 未加载也可生成同一地表/设施；真正跨物理 face 的完整平台保留明确失败，尚未引入多 face 平台求解。
- `directLodFeatureSafe()` 继续保持 `false`，DH 保持真实区块路径；没有声明 direct LOD 设施完整性或真实世界视觉一致。
- 复用代码归属和上游许可证保持；打包产物 LICENSE/NOTICE 可访问性仍需独立发布检查。

## 验收与证据

2026-11-17 第一阶段实际执行结果（历史，第二阶段见独立说明和回执）：

| 验证 | 通过 | 跳过 | 失败 |
|---|---:|---:|---:|
| mc1201 定向 Gradle / JUnit | 108 | 2 | 0 |
| mc1211 定向 Gradle / JUnit | 108 | 2 | 0 |
| 独立真实区域源 + 纯规划审计 | 1 | 0 | 0 |

两版跳过项均为默认关闭的外部区域审计和仅在并行填充开启时运行的测试分支。外部区域审计已通过独立任务显式启用：48 个候选中，46 个面积输入产生 39 个可用布局、7 个场馆/泳池 UNSUPPORTED，另两条歧义跑道线在源层逐项记录跳过。

扩大区域测试曾暴露 `Map.copyOf` 对密集 FaceCell 哈希的退化：超时运行的线程栈停在 `ImmutableCollections.MapN.probe`。大坐标表已使用私有、构造后不再修改的 HashMap 只读视图，避免开放寻址构造的聚集。新增 448×448 格回归，两版本实测 0.751s / 0.621s；区域任务修复后约 4s 完成。首次超时运行已取消，不计为成功样本。

[完整验证回执](../../../output/tellus-site-phase1-20261117/verification-receipt.json) 包含源摘要、命令、逐套件数量与边界说明；[区域审计](../../../output/tellus-wangjiang-campus-radius1km-20261115/verification/site-generation-acceptance/regional-phase1-20261117-2006.json) 保留逐候选结果。没有模组部署、存档重生成或客户端操作。

现有 [RegionalSiteAuditTest](../src/test/java/com/yucareux/tellus/worldgen/site/RegionalSiteAuditTest.java#L43) 使用固定 Y=80 和空保护回调，属于纯几何/布局测试。本轮已执行两版本定向 Gradle 测试；真实区域的纯规划审计单独执行和记录。它们均不等同原生区块、真实 DEM 或客户端验收。

第二阶段新增合成 native 验证后，以下完整验收目标仍需逐项扩大：

1. 源状态、闭合线/面、多环/洞、分离部件、室内场地、无数量/多数量、材质缺失和冲突样例。
2. 独立完整区块顺序、倒序及并发生成；不共享同一预先计算对象也获得一致平台和材质。
3. 六个 face、旋转 apron、源未加载 owner、非 1 世界/垂直尺度；高度 getter 与实体方块顶面一致。
4. 真实 DEM、道路/建筑/水体保护和入口锚点；缺来源/缺 DEM/超预算/缓存失效时不产生半片平台。
5. 原生 ProtoChunk 中真实 blockstate、序列化后重载、设施净空、树和雪、DH 区块路径与近景对照。
6. 望江全区域统计每个候选的原始角色、有效范围、实际铺装/挖填/设施、降级原因；另用独立区域和统一改 ID 样例证明无位置或 ID 特判。

既有参考记载扩大 bbox 包有 129 原始对象、73 个已分类闭合候选，与 1km 圆相交的完整候选 48 个。这些是源查询与候选数量；跑道角色审查会影响最终可生成计数。报告分别列“源候选、几何准入、规划成功、实际写入、明确降级”，不把候选面数当生成成功数。

首个实施里程碑聚焦：**真实场地边界与正确标高、跨区块一致、保护既有道路建筑、原生与 DH 区块结果一致**。更多设施细节排在这一里程碑之后。
