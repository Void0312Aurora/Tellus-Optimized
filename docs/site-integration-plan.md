# Arnis 场地复用与 Tellus 接入

当前唯一活动目标为 Minecraft Fabric 1.20.1。本文是场地数据准备、
配置、原生接线及验收边界的参考。规范化场地 runtime、整数最终地表、
native surface/fixture writer、rotated apron、植被写入保护及自动
高程锚点已经接入，默认关闭。第一、二阶段（2026-11-17）的双版本
统计与 [第二阶段原生接线记录](site-native-phase2.md) 保留为历史证据；
它们不代表本次文档修订有新的构建、部署或真实场景通过。

## 启用与区域数据准备

- 场地启用是独立的 JVM 参数 `-Dtellus.sites.enabled=true`，在构造
  Cube-Net generator 时读取，默认 `false`。不是 datapack settings
  字段，也不会被 `roads` 或 `buildings` 的提前返回关闭。
- 场地包由 `-Dtellus.sites.manifest=/path/to/site-package/manifest.json`
  指定。未指定时尝试游戏目录下的 `tellus/data/sites/manifest.json`；
  默认包缺失表示 source disabled，显式指定的 manifest 缺失则是错误。
- [prepare_site_source.py](../tools/prepare_site_source.py) 在生成世界前
  准备完整区域包。已有原始 Overpass JSON 或 GeoJSON 时，可使用下例
  （先将四个变量设为**该输入真实的查询范围**，顺序为南、西、北、东，
  WGS84 十进制度；输出使用独立的新目录）：

```sh
python3 -B tools/prepare_site_source.py \
  --input /path/to/complete-query.json \
  --bbox "$SOUTH" "$WEST" "$NORTH" "$EAST" \
  --output /path/to/site-package
```

工具保留输入原始字节并生成 `schemaVersion: 1` 的 `manifest.json`，
记录每个区域包的相对路径、SHA-256、覆盖范围和完整性。这里的覆盖是
声明 bbox 内所选标签的完整查询结果，不是全地物/全球数据承诺。不要
将按名称、ID 或圆形截取的样本声明为完整 bbox；不完整输入应标记
`--incomplete`。运行时的场地查询不逐块访问 Overpass，也不补齐
缺少的区域包。

首次试用应创建独立验收世界，并准备同区域的完整道路、建筑、水体和
地形数据。场地包应覆盖预计生成/预生成区块的发现窗口、完整场地足迹及
交互邻域，而不只是测试点；已安装且启用的区域包在覆盖不足时不会自动
回退到自然地形（见下文「源与完整邻域」）。启用场地保护仍需这些来源，
即使道路或建筑最终绘制关闭。
来源在进程内懒加载为不可变快照，改变 manifest、源数据或世界生成
设置时不要将旧缓存/已生成区块当作自动迁移结果；更换包后使用新的
运行进程与验收世界。

## 第一阶段落地记录（2026-11-17）

- `OsmSiteFeature.AreaEvidence` 区分明确面积标签、GeoJSON polygon、multipolygon relation 和闭合 way 推断；Overpass 闭合 TRACK way 缺少 `area=yes` 时记为 `skipped_ambiguous_track_line`，不晋升为面积。
- 本地源提供 `revision()` 与 `DISABLED / COVERED_EMPTY / AVAILABLE / INCOMPLETE` 状态。共享 `TellusWorldgenSources.osmSites()` 懒加载注册；查询不发起网络请求。
- TRACK 首版只支持每个连通部件均有真实内洞的显式环带面。单外圈给出 `AMBIGUOUS_TRACK_AREA`，不猜内场、不采高程、不挖填；室内设施给出 `INDOOR`。有洞环带按原始足迹铺装与找平，内场不进入求解或外侧过渡。
- `ArnisSiteLayout` 不再推断胶囊环或把请求的八道静默缩为四道；当前只绘真实环带边界线，完整分道布局明确延后。球场准入检查整个用到的栅格及保护区，任何关键范围被切断则省略该球场标线与设施、保留合法底面。
- `CubeNetSiteOverlay` 新增 `earthworkOwnerAt / surfaceOwnerAt / surfaceAt / markedAt / surfaceCells / fixtures`。过渡土方不拥有材质，空贡献继续保留下层覆盖，设施只来自最终铺装 owner。邻域累计预算超限时整体给出无写入结果，避免任意前缀通过。仅相邻而不相交的硬质面不再强制共平台。
- [CubeNetSitePreparation](../mc1201/src/main/java/com/yucareux/tellus/worldgen/site/CubeNetSitePreparation.java) 逐完整足迹与交互范围扩展源查询，返回不可变输入快照；覆盖缺口、预算或边界不支持时不暴露可规划的部分列表。`readyForPlanning` **只说明源输入准备完成，不表示可以写 native 区块**。查询预算仍受 seed 窗口影响，后续组件求解和缓存须使用归一化完整组件及版本，不能拿整个 Snapshot 作为几何身份。
- 可选区域审计将原 48 个候选区分为 46 个面积输入与两条源语义跳过；两条记录仍逐项报告，不按生成成功计数。当前测试证据见后续验证记录。


## 结论与当前状态

继续采用 **Arnis 规则的 Java 适配 + Tellus 自有空间数据、整片土方和区块写入**。复用足球/篮球/网球线型、简单门网、车位布局、用途到材质的映射，不引入 Rust WorldEditor、整套世界导出器或捆绑模型。

现行组件已进入活动源码，无需重新搭建原型：

| 组件 | 当前能力 | 运行时缺口 |
|---|---|---|
| [TellusOsmSiteSource](../mc1201/src/main/java/com/yucareux/tellus/world/data/osm/TellusOsmSiteSource.java#L28) | 本地 manifest/SHA256、任意地理 bbox、完整多环足迹、覆盖检查 | 区域扩展、来源刷新生命周期与真实区域验收 |
| [SitePlan](../mc1201/src/main/java/com/yucareux/tellus/worldgen/site/SitePlan.java) | 整片高程、最大挖填量、外侧过渡、保护区与确定性自动锚点 | 真实区域/DEM 与实际道路/建筑门槛一致性验收；更多跑道角色 |
| [CubeNetSiteOverlay](../mc1201/src/main/java/com/yucareux/tellus/worldgen/site/CubeNetSiteOverlay.java#L16) | 连通场地平台、顺序稳定的优先级、有限缓存 | 生产多来源统一热更新 epoch、精确 mask 最小组件 |
| [ArnisSiteLayout](../mc1201/src/main/java/com/yucareux/tellus/worldgen/site/ArnisSiteLayout.java) | 球场、车位、绿地铺装；多场、羽毛球、乒乓球、明确带洞跑道环带 | 更多几何拟合、完整分道和运动设施、真实尺度与区域验收 |

[共享源入口](../mc1201/src/main/java/com/yucareux/tellus/worldgen/TellusWorldgenSources.java) 已懒加载注册场地源。[1.20.1 生成器](../mc1201/src/main/java/com/yucareux/tellus/worldgen/CubeNetChunkGenerator.java) 在 native fill 前应用最终整数地表，装饰阶段恢复铺装及设施，并使用后续接入的植被保护和自动锚点。当前状态是“默认关闭的原生路径已经接线并有合成区块回归；真实 DEM/完整存档/DH 可视验收仍独立”。

已有 [Arnis 适配说明](arnis-site-reuse.md) 记录上游版本、许可证与改动范围。其文档中的几何约束仍须逐项与代码核验；文档宣称不替代运行证据。

## 复用边界

- **保留**：足球/篮球/网球线型，简易球门/球网，4×8 格车位和 5 格通道的初始规则，显式 `surface` 优先、用途默认材质。
- **Tellus 自有**：地理查询、球面投影、完整邻域、土方、道路/建筑/水体协调、原生区块和 apron 写入、DH 同步。
- **改良后保留**：多球场、羽毛球、乒乓球和明确带洞的跑道环带；完整跑道分道仍未实现。这些是 Tellus 新增能力，质量与数据推断应独立标注。
- **后续扩展**：篮球架、照明、围网、长椅、游乐设施。优先复用小型程序化几何；外部模型逐项核验来源与材质，不整包导入。
- **保持独立语义**：学校/体育中心/体育场边界用于组织子设施，默认不铺满；泳池需要挖池、水位和边缘几何规划，另立实现阶段。

## 接线前的实质问题与第一阶段处理

### 1. 明确边界、铺装、土方三种范围

规划使用以下不同的空间语义（名称是说明用的 mask 角色，不表示同名公开 API）：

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

依赖单向流动。`faces` / `roadPointSampler` 保留为无场地的基础采样器；
当前 `naturalSiteColumn(face,u,v)` 只读取基础地形、地标地基与自然岸坡。
场地规划的 Terrain 回调不调用最终地表 getter、已装饰区块高度图或自己。

道路先由基础地形确定高程；道路面、桥梁、建筑足迹、入口与水体作为
保护区/约束输入。自动锚点使用自然地形上的邻接道路/建筑近似，
不是已装饰道路或建筑块的高度反馈。多处候选采用稳定排序及受挖填
预算约束的连接组件锚点，而非互调高度 getter 迭代解决。实际台阶/
坡道协调与真实坡地入口衔接仍需专题实现或验收。

### 源与完整邻域

1. 共享 source 入口现有 `osmSites()` 和不可变来源版本，记录包摘要、覆盖和解析规则版本。运行时查询继续读取已准备的区域包，不在区块线程逐块请求 Overpass。
2. 当前 QueryStatus 为 `DISABLED`、`COVERED_EMPTY`、`AVAILABLE`、`INCOMPLETE`。未安装默认包时 source 为 `DISABLED`；完整覆盖但没有场地为 `COVERED_EMPTY`。查询范围不完整或完全位于覆盖外均为 `INCOMPLETE`，即使没有返回候选场地；`BLOCKING` 也不会补齐本地包。
3. 区块 bbox 只用来找种子场地；再沿完整足迹、过渡带、连通平台与重叠候选扩展到固定点，补齐道路/建筑保护邻域。每个请求同一组件的区块得到同一组输入。
4. 场地功能与区域包均启用时，区块发现窗口为 `INCOMPLETE` 即抛出 `INCOMPLETE_COVERAGE`；跨反经线或达到极点等不支持的发现窗口抛出 `UNSUPPORTED_BOUNDS`。组件扩展的覆盖缺口和超预算也不能产生任意部分写入。当前没有逐世界的覆盖外自然地形回退设置：关闭场地功能或 source 为 `DISABLED` 时不要求场地数据覆盖（无场地叠加）；启用区域包的世界则必须提供完整查询覆盖。
5. 当前组件缓存归属 generator，key 包含场地 source revision、mapping、face/face size、尺度、seed、规划设置和完整 feature 内容；不是 chunk seed 或 Snapshot equality。按 entries/cells 有界，并缓存已保留组件的 chunk region。完整组件准备/发布是受控的，写入前检查 generator 的场地 runtime 实例一致性；尚未实现涵盖 DEM、预加载、水体、道路/建筑各来源统一热更新的 epoch 协议，不能宣称所有源变化都会自动使旧规划失效。

现有源具有任意 bbox 查询能力，但当前安装包仅覆盖已准备的区域。后续扩大范围应继续下载完整区域或接入分块源，并重组完整原始足迹；少量 OSM ID 表不替代数据源。

## 具体实施阶段

| 阶段 | 交付物 | 完成条件 |
|---|---|---|
| P0 语义与规划修正（首轮已实现） | 几何角色、三类 mask、分层仲裁、可用球场准入、来源状态 | 跑道不误填内场；过渡土方不抢占下层材质；保护区不出现残缺设施 |
| P1 共享运行时接入（已接实验路径） | source/输入快照、独立开关、规范化组件与有界缓存 | 同一组件跨区块/查询顺序一致；场地开关不被道路或建筑开关短路 |
| P2 原生生成与 DH 区块路径（部分验证） | 1.20.1 整数地表、铺装/设施 writer、旋转 apron 已接；合成 ProtoChunk 已测；后续补入植被写入 guard 和自动锚点 | 真实 DEM、完整装饰/存档重载及 DH 可视验收继续 |
| P3 设施与数据扩展 | 篮球架/围网/照明、更多区域源、泳池专项规划 | 前述稳定性门槛持续通过；推断与源事实可区分 |

### P1/P2 已落地入口与保留边界

- 现行 generator 的 `siteRuntime` 独立于道路/建筑细节，`naturalSiteColumn` 只读基础地形、地标地基及自然岸坡，不读取场地输出。
- `CubeNetSiteRuntime` 使用完整 feature 的 bbox 候选闭包，保留有洞环带与洞内球场的关联。缓存不采用 chunk seed / Snapshot equality。覆盖和资源问题在写入前失败，unsupported 类型保留 intentional fallback 诊断。
- `SurfaceData.groundTopOverride`、共享 `groundHeight`、materializer 与 production kernel 使用同一整数 Y；`effectiveSiteColumn` 接入 canonical/apron terrain fill、semantic base provider、基础高度/列、地下表面保护、树锚点与 realtime snow。
- Overlay 构造时累计整组件 ground 与 fixture 的竖直极值；`Region.requireVerticalRange` 在 native fill 前验证，不只检查当前 chunk。
- `placeCubeNetSiteSurfaces` / `placeCubeNetSiteDetails` 完成原生 block palette、顶部铺装/标线和相对最终 ground 的设施。设施只写空气或植物，不覆盖已有实体块；道路/建筑/水体与地标保护来自完整来源。
- 场地表面在 fill 后写入，在 vanilla stage 后恢复和清理本列植物，再进行树木与 realtime snow。提交 `3a18ac6` 新增了邻块植被写入 guard 和生产自动高程 anchors，具体边界如下。
- apron 始终使用 canonical target face/U/V，owner 未加载也可生成同一地表/设施；真正跨物理 face 的完整平台保留明确失败，尚未引入多 face 平台求解。
- `directLodFeatureSafe()` 继续保持 `false`，DH 保持真实区块路径；没有声明 direct LOD 设施完整性或真实世界视觉一致。
- 复用代码归属和上游许可证保持；打包产物 LICENSE/NOTICE 可访问性仍需独立发布检查。

### 植被保护与自动高程锚点

- 硬质面不产生 custom-tree anchor；原生 vanilla decoration 及原生树木
  feature 使用 `guardSiteVegetationLevel` 包装的 `WorldGenLevel.setBlock`，
  拒绝在 hard-site 最终地表及以上写入识别为植被的方块。程序化树木
  另有按目标 canonical 列的 placement guard，从相邻那一块长出的树冠
  也受约束。公园等保留自然植被，地下、清理/非植被写入不被一概禁止。
  这不是对任意 mod、运行期玩家编辑或绕过这些入口的所有写入的全局拦截。
- `prepareSiteInputs` 调用 `resolveSiteAutoAnchors`，从完整保护邻域的
  正常地面道路和道路面提取与可用场地四邻接的候选（自然 ground Y
  分别 +1、+0）；桥/隧道不作为同层入口锚点。地面接触建筑通过
  `BuildingHeightPlan` 计算候选门槛的 `floorY-1`，识别出的入口带有
  更高优先级，边缘候选次之。悬空建筑 part 不作为地面入口。
- 每个连接整平组按候选优先级、高程和坐标确定性排序、逐格去重并
  取中间候选，检查整个组的最大挖填预算；不满足时不强行采用此自动
  anchor。建筑锚点当前自然基底来自质心/局部可用足迹中位数，
  不等于实际建筑 writer 的整 footprint/group 4×4 median 地基采样。
  道路锚点同样是自然地形近似，不保证拟合真实桥头/门槛、最终路面
  或任意坡地接缝。真实 DEM、入口衔接、完整装饰/积雪与客户端验收
  仍需单独验证。

`CubeNetSiteProtectionAndAnchorTest` 覆盖合成原生区块正/反序树冠、
vanilla 包装入口、确定性正常道路/建筑锚点和冲突候选/桥梁/极端值；
`SitePlanTest` 覆盖纯规划。它们提供回归范围，不证明所有真实场地
或第三方装饰路径。

## 验收与证据

当前专题入口（不要求外部区域世界或启动 Minecraft 客户端/服务器）：

```sh
./gradlew :mc1201:test \
  --tests 'com.yucareux.tellus.worldgen.CubeNetSite*' \
  --tests 'com.yucareux.tellus.worldgen.site.*' \
  --tests 'com.yucareux.tellus.worldgen.SiteGroundMaterializerTest' \
  --tests '*OsmSite*Test'
```

已有依赖缓存时可加 `--offline`。这些选择覆盖 source/布局/规划/
组件 runtime、整数材质化以及原生 ProtoChunk 场景；不把任何代码
审查当作新运行结果。历史区域审计 `RegionalSiteAuditTest` 还绑定
原 Workshop 本地数据目录，默认跳过，不能在缺少该目录时通过开启
审计属性重现；它也不是标准原生区块测试。

2026-11-17 第一阶段实际执行结果（历史，第二阶段见独立说明和回执）：

| 验证 | 通过 | 跳过 | 失败 |
|---|---:|---:|---:|
| mc1201 定向 Gradle / JUnit | 108 | 2 | 0 |
| mc1211 定向 Gradle / JUnit | 108 | 2 | 0 |
| 独立真实区域源 + 纯规划审计 | 1 | 0 | 0 |

两版跳过项均为默认关闭的外部区域审计和仅在并行填充开启时运行的测试分支。外部区域审计已通过独立任务显式启用：48 个候选中，46 个面积输入产生 39 个可用布局、7 个场馆/泳池 UNSUPPORTED，另两条歧义跑道线在源层逐项记录跳过。

扩大区域测试曾暴露 `Map.copyOf` 对密集 FaceCell 哈希的退化：超时运行的线程栈停在 `ImmutableCollections.MapN.probe`。大坐标表已使用私有、构造后不再修改的 HashMap 只读视图，避免开放寻址构造的聚集。新增 448×448 格回归，两版本实测 0.751s / 0.621s；区域任务修复后约 4s 完成。首次超时运行已取消，不计为成功样本。

完整验证回执（历史本地报告，未纳入 Git：`output/tellus-site-phase1-20261117/verification-receipt.json`） 当时包含源摘要、命令、逐套件数量与边界说明；区域审计（历史本地报告，未纳入 Git：`output/tellus-wangjiang-campus-radius1km-20261115/verification/site-generation-acceptance/regional-phase1-20261117-2006.json`） 当时保留逐候选结果。这些外部路径不是当前仓库保证可用的输入。该阶段没有模组部署、存档重生成或客户端操作。

现有 [RegionalSiteAuditTest](../mc1201/src/test/java/com/yucareux/tellus/worldgen/site/RegionalSiteAuditTest.java) 使用固定 Y=80 和空保护回调，属于纯几何/布局测试。该历史阶段执行过两版本定向 Gradle 测试；真实区域的纯规划审计单独执行和记录。它们均不等同原生区块、真实 DEM 或客户端验收。

第二阶段和后续 guard/anchor 提交已经覆盖部分合成原生验证；仍需
沿以下维度将范围扩展至真实区域和实际运行环境：

1. 源状态、闭合线/面、多环/洞、分离部件、室内场地、无数量/多数量、材质缺失和冲突样例。
2. 独立完整区块顺序、倒序及并发生成；不共享同一预先计算对象也获得一致平台和材质。
3. 六个 face、旋转 apron、源未加载 owner、非 1 世界/垂直尺度；高度 getter 与实体方块顶面一致。
4. 真实 DEM、道路/建筑/水体保护和入口锚点；缺来源/缺 DEM/超预算/缓存失效时不产生半片平台。
5. 原生 ProtoChunk 中真实 blockstate、序列化后重载、设施净空、树和雪、DH 区块路径与近景对照。
6. 望江全区域统计每个候选的原始角色、有效范围、实际铺装/挖填/设施、降级原因；另用独立区域和统一改 ID 样例证明无位置或 ID 特判。

既有参考记载扩大 bbox 包有 129 原始对象、73 个已分类闭合候选，与 1km 圆相交的完整候选 48 个。这些是源查询与候选数量；跑道角色审查会影响最终可生成计数。报告分别列“源候选、几何准入、规划成功、实际写入、明确降级”，不把候选面数当生成成功数。

首个实施里程碑聚焦：**真实场地边界与正确标高、跨区块一致、保护既有道路建筑、原生与 DH 区块结果一致**。更多设施细节排在这一里程碑之后。
