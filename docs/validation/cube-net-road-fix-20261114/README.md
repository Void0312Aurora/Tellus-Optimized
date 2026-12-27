# Cube-Net 道路修复验证记录（2026-11-14）

> Dated validation or diagnostic record. Original run artifacts, commands and source paths are retained at [5abcc47](https://github.com/Void0312Aurora/Tellus-Optimized/tree/5abcc4733debe8ba4a7286aada2ff6fae7161d88/docs/validation); this is not a fresh pass for the current single-target checkout.

**后续生产接线：** 2026-11-14 是本地修复与独立验证快照，下文的“原客户端/JAR、正式世界未重生成”仅描述当时。多层道路 profile/overlay/cache 随后纳入 [fa1dd48](https://github.com/Void0312Aurora/Tellus-Optimized/commit/fa1dd48c91d3676526f9f88c7514cc844733a5ef)，[661eb61](https://github.com/Void0312Aurora/Tellus-Optimized/commit/661eb6194e56e1c88e5d94e860bb4c7944ff60dc) 接入原生生成器，当前实现见 [CubeNetChunkGenerator](../../../mc1201/src/main/java/com/yucareux/tellus/worldgen/CubeNetChunkGenerator.java)。后续场地锚点见 [3a18ac6](https://github.com/Void0312Aurora/Tellus-Optimized/commit/3a18ac66dfec158e7f0c962c361feeb7cfa00ccb)。已有区块不会因安装新 JAR 而自动重生成；也不重新宣称整个真实地图、所有复杂立交及 seam 已通过验收。

本轮修复本地自定义 Cube-Net 道路绘制规则，覆盖 Minecraft 1.20.1 实现及 mc1211 共用实现。1.20.1 完整构建、原生区块测试、并行测试与 1.21.1 编译均通过。正式 10km 世界没有由本轮操作重生成，正在运行的客户端仍使用原来的 JAR；修复构建单独存放。

## 代码行为

- 地面道路使用原始地理地表采样的 `materializer.height(elevation)+1`，避免读取已被建筑、道路和装饰抬高的可变区块高度图。
- 每条桥隧建立与请求区块无关的完整 feature 高度规划；同一规划同时用于路面和标线。方向归一化与球面里程用于跨面、反向和跨区块一致性。
- 桥的平台段每层相隔 6 格；一格厚桥面间保留 5 格空气。有效同层桥段在真实共同端点相接时继续保持桥高；自由端在 feature 内渐变接地。隧道床面相对地面路面下降 8 格，入口在 feature 内渐变。
- 同一柱保留所有不同 Y 的道路；同一 XYZ 冲突按模式、道路类别及稳定 feature key 决定。整批先开挖，再支撑/填方，最后写路面和标线。桥墩整列检查下层道路及其 5 格净空，发生冲突则跳过该墩。
- 道路区域先铺设，线路和标线后写，避免区域覆盖标线。
- 在任何 decoration kernel stage 开始前完成道路 profile、逐列路面/标线和道路区域地形准备；实际特征写入仍遵循原来的 stage 顺序。
- 根 roads/roadAreas 查询或端点查询标记 `hadCacheMiss` 时抛出明确的 `CubeNetRoadUnavailableException`，不把暂缺数据解释为空道路或临时桥台。已知完全处于 Mercator 向量覆盖域外的查询另行放行；部分跨边界的不完整查询保持明确失败。
- profile 的地理取样直接复用构造器原有的 effective point sampler，仅仅读取 source 数据，不经可玩区域 materialization admission。远端位于排除 cap 不再误拦当前合法区块；实际 cap 区块的生成限制保留。
- 最多 2048 条 LRU profile 注册六个源域：OSM、TERRAIN、NORMALIZED_TERRAIN、PRELOADED_TERRAIN、OPENWATERS、LAND_COVER。清理相关源时失效；命中、构建、发布与批次写块前检查源代际。

覆盖异常向 Minecraft native stage 调用者传播。该实现没有自动重试、整段 DECORATION 回滚或清缓存与写块全程互斥的承诺；代际校验是明确的检查点。

## 验证结果

| 验证 | 结果 |
|---|---|
| 1.20.1 完整 `build` | PASS |
| 常规测试 | 1739 项记录，1728 通过，11 条件跳过，0 失败/错误 |
| 并行区块测试 | 8 项记录，7 通过，1 条件跳过，0 失败/错误 |
| 本轮道路专项 | 44 项全部通过：Profile 19、Cache 15、原生区块 10 |
| 独立 Python native block checker | PASS，16 场景，1,310,720 个实际导出原生单元 |
| 1.21.1 `compileJava` / `compileTestJava` | PASS |
| 真实缓存、新世界 4×4 请求 | PASS，16 个新 FULL，16 个持久化检查点，`syntheticSampler=false` |
| 离线原生存档检查 | 16/16 FULL，0 缺失、0 损坏、0 高度图不一致、0 警告 |

原生测试直接 bootstrap Minecraft 并读写真实 ProtoChunk。覆盖三层道路、路面与标线共高、稳定冲突、桥墩净空、建筑高度图抬高、短桥、同层桥接续、入口坡道、隧道顶板、道路/区块生成顺序、端点缺失恢复、根 roads/areas 缺失、完整空结果，以及 cap source-only 取样。冷缓存失败后比较整批真实区块的全部体素，随后复用同一批区块并反序重试，与一开始拥有完整数据的参考逐体素一致。

独立 checker 读取 Java 导出的原生 blockstate RLE，验证覆盖完整、无缺段/重叠、没有跳过指定测试，并独立核对几何不变量。它不把纯算法输出当成原生方块证据。

真实缓存测试使用独立新目录 `output/tellus-roadfix-native-4x4-20261114`、独立新 world identity 及缓存完整副本，请求区块 `(226109,-724210)` 到 `(226112,-724207)`。该位置来自既有审计的桥端候选点，不认定为用户截图中的立交。它验证真实数据、生产入口及 FULL 存储链路；不替代逐路 GIS/画面验收。

## 重现

```bash
./gradlew :mc1201:build \
  --offline --console=plain --no-daemon --no-parallel --max-workers=4

python3 -B tools/validate_cube_net_roads.py \
  mc1201/build/test-results/test/TEST-com.yucareux.tellus.worldgen.CubeNetRoadGenerationTest.xml

python3 -B tools/validate_cube_net_roads.py --self-test
```

## 构建与证据

最终 Fabric 1.20.1 构建：`Tellus-fabric-1.20.1-0.8.5-roadfix-20261114-final.jar`。

```text
SHA-256 475dd4c0d556fde6b94e4b342bf6961caf3bccec7c74457b2672b852b411443e
原运行包 SHA-256 2c45e803725435013b1c6dfd149a3a78787cd7bc26a6e0633a3d302bf4b2a648
```

当时最终证据保存在外部工作区的 `output/tellus-wangjiang-regen-20261112/client-reports/road-fix-20261114`（原材料未纳入 Git，不能从归档提交直接恢复），包括：release 构建日志、release JUnit XML、独立 checker 结果、完整 source/classes/JAR fingerprint、相对本轮开始前工作树的修复补丁、原有工作树保留检查，以及单独的最终构建。此前已有修改在其原基线上保留；修复补丁按该基线生成，并非把其他未提交工作混成此次修复。

当时真实存档验证保存在外部独立目录的 `pregen/progress.json` 与 `native-full-coverage.json`（历史路径，未纳入 Git）。原正式世界的绑定指纹、生成计划及原客户端安装未替换。

## 明确边界

- 源数据缺少可靠实际桥面高程与负 tunnel layer；当前桥高是明确的渲染规划，不等于测绘桥高。
- 6 格分层适用于桥的平台段。坡道和短 span 会为连续性降低抬升/埋深，不承诺整条 feature 全程有相同净空。
- 上游 link 分类/宽度、稀疏材质数据，以及 raw scoped 属性与 MVT 裁切坐标的已知问题留待数据源阶段处理。
- 本轮没有新增真实 apron/seam 方块验收，也没有完成所有道路、起伏隧道或用户截图立交的画面验收。
- 已生成的正式原生区块保留原有方块。安装新构建后，修复规则用于后续新生成/明确重生成的区块。
