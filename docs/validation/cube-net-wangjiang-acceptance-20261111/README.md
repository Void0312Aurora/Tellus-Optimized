# Wangjiang acceptance and regeneration — 2026-11-12

> **当前结论（项目维护者确认）：望江的三个主要问题均已解决。** 本页保留 2026-11-11/12 原始调查及实测范围；不是本次文档修订后重新运行游戏所得的报告。当前仅支持 Fabric 1.20.1；现行实现与尚未验收的范围见[项目现行状态](../../cube-net-integration-status.md)，当时完整文字见 [Git 原文 5abcc47](https://github.com/Void0312Aurora/Tellus-Optimized/blob/5abcc4733debe8ba4a7286aada2ff6fae7161d88/docs/validation/cube-net-wangjiang-acceptance-20261111/README.md)。

## 当前结案摘要

| 原问题 | 状态与依据 |
| --- | --- |
| **河流水面高出岸地 78 格** | **已解决。** 同一真实区块的相邻柱由水面 Y=624、岸地 Y=546 修正为 Y=546 / Y=546，原 Y=624 处为空气。原因是误用 Earth 平面的 Mercator 纬度高程修正；[球面水面缩放修复](https://github.com/Void0312Aurora/Tellus-Optimized/commit/a3f2da6ea48b17c7468528db85143f046a234cb3) 禁止该修正并使用单位陆海高度比例。[当前水体设置](../../../mc1201/src/main/java/com/yucareux/tellus/worldgen/TellusWorldgenSources.java) 与相应测试保留。该处判定为 river；独立湖泊保护不是消除这 78 格高差的原因。 |
| **地形看似全平** | **已解决（排除生成缺陷）。** 7,027 样本的 10 km 调查中 DEM 范围 469.1–540.1 m，1,181/1,183 个可观察自然地表柱精确符合源高程转换；中心两条剖面有约 20.0 m / 18.6 m 起伏。这与成都平原、该次 z12 DEM 回退（约 16.4 m 像元）及一格高程量化相符，并非整片恒高。不能据此保证所有地区的小型地貌精度。 |
| **DH 远景灰块、建筑/道路/树木缺失** | **已解决（隔离导致该问题的路径）。** 同一存档 direct/chunk 对照定位至 terrain-only direct LOD 不包含原生装饰和特征。[DH 能力门修复](https://github.com/Void0312Aurora/Tellus-Optimized/commit/475531d331180ed97c4e4860d928efb29841f016) 使 Cube-Net 的 [`directLodFeatureSafe()`](../../../mc1201/src/main/java/com/yucareux/tellus/worldgen/CubeNetChunkGenerator.java) 保持 false，经 [DH 集成](../../../mc1201/src/main/java/com/yucareux/tellus/integration/distant_horizons/DistantHorizonsIntegration.java) 进入 native chunk LOD；仅设置 `tellus.dhCubeNetSeamLod=true` 不能重新启用缺少特征的 direct 路径。不是宣称 direct feature parity 已实现，也不是完整远距稳定性验收。 |

**其他建筑修复（单列）：** 历史真实区块的楼板/基础修复使地板材料从 Y=559 移至 Y=560、紧贴 Y=559 基础；四个实测柱顶由 671、671、671、672 变为 569、652、664、570，恢复预期退台。建筑计划和原生生成接线随后纳入 [6dbe750](https://github.com/Void0312Aurora/Tellus-Optimized/commit/6dbe750a6756323e9d8fee91e92f3c165eb043bb)、[661eb61](https://github.com/Void0312Aurora/Tellus-Optimized/commit/661eb6194e56e1c88e5d94e860bb4c7944ff60dc)；[6a9c70e](https://github.com/Void0312Aurora/Tellus-Optimized/commit/6a9c70ec4e7c1089ef3790730b2e5b4ea8e9cd98) 又处理 4×4 基础中位数、父级轮廓、层高别名及重叠构件顺序。后续实现和受控测试不等于重新验收全部斜坡地基、构件、顶高及整张地图。

**独立验收边界：** 原 1024 高度交付世界已撤销。新 `minY=0,height=1280` 的原生 pilot 记录为 1,207/1,207 FULL，最高地表 Y=1126，无接近或碰到上限的柱；900 秒客户端观察（45 样本）最大 heap 2.3947 GiB，队列 4096→2640，无 generation error，但仍有服务端延迟。它们不是完整 10 km 地图重生成、重新打开客户端、跨面 M11、GeoTP、shader-on、多人或长期远距加载稳定性的通过证据。

## 原始历史报告（2026-11-12）

以下保留原报告的调查、结果、时间及历史状态叙述。其绝对路径指向当时工作区中的外部报告、照片、日志和运行目录，未作为原始文件纳入 Git；旧世界/客户端及交付包部分已经按当时用户要求删除。链接已改为描述性历史路径，不声称当前可打开或恢复。原报告关于“当前”客户端、PID、待完成状态和正在保留旧世界的文字只描述当时相应阶段；以后续结案摘要及日期为准。

## Current status: old delivery retired, fresh regeneration active

The user explicitly requested deletion of the problematic old map and client and regeneration of both. The old production save, acceptance/guard clients, shard/intermediate worlds and delivery ZIPs were stopped and deleted. The earlier preservation constraint has been superseded. Repaired source, the reusable raw input cache and small diagnostic evidence remain. Paths in the historical snapshot below may now refer to intentionally removed world/runtime artifacts; they are not current deliverables.

The new run is tellus-wangjiang-regen-20261112 (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-regen-20261112/README.md`), using fixed seed `-1019275894061980632`, `minY=0,height=1280`, the repaired Tellus MC1.20.1 jar SHA256 `2c45e803725435013b1c6dfd149a3a78787cd7bc26a6e0633a3d302bf4b2a648`, and a fresh DH runtime/database. Native pilot coverage passed1207/1207FULL, maximum surfaceY1126, with zero near-ceiling or ceiling columns. The exact old water discrepancy is now546/546 with air atY624. The rebuilt DH conversion-future cleanup and queue-limit tests passed14/14; the installed MC1.20.1 jar SHA256 is `277a97a442b361eb178907029abf723b48690733a5496b1249e02e6dc0e744cd`.

The first measured client observation completed900seconds with45samples: maximum heap2.3947GiB, generation queue4096→2640 and no generation error. It used DH2threads/radius32, vanilla render6, valid simulationdistance5 and16GiB maxheap. New native generation still produced server late-tick warnings; this is bounded-memory/queue-progress evidence, not a smooth full-map acceptance claim. The lead-controlled supervisor continues a10-minute bounded movement check, then saves/closes the client before starting six native generation shards and independent final QA. Live stage and final reports are linked from the new README. Full canonical-map and reopened-client acceptance remain pending until those stages finish.

## Historical snapshot retained for source of repairs

The remainder records the pre-deletion investigation and its evidence boundaries. Statements about a live production PID, preserved production map, existing runtime or old1024 profile describe that earlier snapshot.

## Scope and acceptance

Map: Sichuan University Wangjiang Campus, WGS84 `30.6335392, 104.0815556`, radius 10 km, `world_scale=1`, dimension `tellus:earth_cube_net`.

Production baseline: delivery commit `b3314694e98143c102f2e8cd9be3d139920d1598`, Tellus 0.8.5, Minecraft 1.20.1, Fabric Loader 0.16.14, Java 17, Sodium 0.5.13, Iris 1.7.6, Indium 1.0.36 and DH 3.3.1-tellus.1. The original acceptance client is kept open in the DH chunk path. Candidate changes are in the acceptance worktree; they have not been installed into this running client or written into the production save.

**Overall delivery status remains `NEEDS_REVIEW_HEIGHT_BOUNDARY`.** The exact 78-block water edge is fixed and verified through native generation. Building floor and per-column roof repairs have native evidence. Cube-Net direct DH LOD is isolated until it carries native features. Full 10 km regeneration and taller-profile acceptance remain open.

## DH feature loss: isolated

The earlier same-save A/B run established:

- Direct LOD: `reopened-world.png` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/startup-acceptance-20261111/reopened-world.png`) shows sparse buildings and broad gray regions; its log reports `path=direct seamAware=true`.
- Chunk LOD: `chunk-path-f3.png` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/startup-acceptance-20261111/chunk-path-f3.png`) shows dense buildings, trees and structures at the same location; the log reports `path=chunk seamAware=false`.
- Direct LOD calls `sampleLodColumn`/`lodLayers`, not native decoration or `sampleFeatures`, and uses a plains biome wrapper. Its missing roads/buildings/trees and different tint are therefore expected from that implementation.

The candidate gates direct LOD on request, generation gate, Cube-Net surface, and feature capability. `CubeNetChunkGenerator.directLodFeatureSafe()` now returns **false in both versions**, including configurations without roads/buildings, because trees and other decoration still lack parity. A direct request falls back to `TellusChunkLodGenerator`/`VANILLA_CHUNKS`. Tests cover the capability gate and an actual MC1.20.1 generator with roads/buildings disabled. This isolates the defective path; it does not implement direct-path feature rendering.

The production acceptance client remains on the existing chunk workaround. Client runtime evidence is retained in `latest.log` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/client-runtime/logs/latest.log`), including Sodium native staging, DH chunk registration, successful Cube-Net login, and the published `POS_Z` unfold chart. Earlier home-command evidence is `home-after-command.png` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/startup-acceptance-20261111/home-after-command.png`).

## Water: exact boundary repaired

The original adjacent columns are `(3619521,-11588686)` and `(3619521,-11588685)`, both inside chunk `(226220,-724293)`. Their original top heights were water `624` and gravel `546`: a **78-block** discontinuity. This is not a 64-region seam.

The decisive cause is **vertical scale mismatch**. Cube-Net terrain uses physical elevation divided by world scale. Its shared Earth-grid water resolver previously inherited planar `automatic_height_scaling=true`, multiplying elevation by the Mercator latitude correction (~1.162 at Wangjiang). Roughly 482 m became ~560 blocks above sea level for water while dry terrain retained 482 blocks. Sea level 64 then produced 624 versus 546. Cube-Net water settings now disable automatic/experimental planar height scaling and explicitly use unit terrestrial/oceanic height scales. Earth planar settings retain their existing behavior. Tests check the same physical elevation at latitudes 0°, Wangjiang, and 60°.

The planner diagnostics classify this exact water cell as **river=true**. The earlier lake guard correctly exempted it, so passing lake fixtures did not demonstrate repair of this edge. Both the old region guard run and the first shared-planner run retained 624/546. Those intermediate results remain recorded; their generation PASS markers establish native generation/persistence only.

Final real-world native results:

| Native X,Z | Production top | Final candidate top | Material | Old Y=624 |
| --- | ---: | ---: | --- | --- |
| 3619521,-11588686 | 624 | 546 | water; Y=543..546 | air |
| 3619521,-11588685 | 546 | 546 | gravel; no water | air |

**Measured top delta: 78 → 0.** Evidence: `native-water-scale-final-columns.json` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/visual-diagnosis-20261112/native-water-scale-final-columns.json`). Final generation report: `water generate.json` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/native-generation-water-scale-final-20261112/tellus/persistence/8a7e3d0e-2f13-4f3e-9f8a-7b5e80af77a1-generate.json`), including actual planner/DEM diagnostics and full native stages.

The independent artificial-lake guard now lives in shared `InlandHydrologyPlanner.Lake.sample`, before sealing/materialized regions/coarse footprints. It requires a known low raw-DEM dry bank outside mapped water and connectivity through the same lake's low wet component. Closed deep basins remain water; rivers/falling water and unknown/sea cells are exempt. Traversal uses world coordinates and four neighbors, with no region boundary or recursive planner sampling. Each search inspects at most 4096 cells, caches at most 16384 per lake, and caches only the queried start result; budget exhaustion preserves water. This is bounded protection, not a proof over arbitrarily large components. Cross-version tests cover query order, positive/negative region boundaries, the old 17-cell chain, real closed basins, coarse footprints, unknown DEM/masks, and bounded work.

## Buildings: floor contact and stepped roof repaired

Original saved block evidence establishes complete low/high building bodies, foundations, slabs and façades: `native-wall-foundation-detail.json` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/visual-diagnosis-20261112/native-wall-foundation-detail.json`). The candidate now shares `BuildingHeightPlan` across versions:

- `floorY = baseY + minHeightBlocks + 1`; the ground-contact foundation ends at `floorY-1`.
- The bottom slab is emitted even when interiors are disabled.
- Positive-min-height parts preserve their intentional elevated interval without a ground foundation.
- `topY` is an upper bound. Each native/apron column stops at its actual blueprint roof/step height; trim, equipment and roof details use that column height. Only flat roof variants receive parapets.

Final native regeneration of chunk `(226305,-724253)` used the real copied high-rise slice and settled building/road details. All four native stages completed without failures and saved FULL NBT matches the materialized chunk. Evidence: `building generate.json` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/native-generation-building-final-20261112/tellus/persistence/ef14f4b2-2a52-4c32-94b2-68fd95ff4410-generate.json`) and `native-building-final-columns.json` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/visual-diagnosis-20261112/native-building-final-columns.json`).

Four measured column tops change `671,671,671,672` → `569,652,664,570`; the former solid outer façade to Y=671 now ends at Y=569, exposing the intended setbacks. Ground-contact floor material moves from Y=559 to Y=560, above foundation Y=559. The final building block/biome/NBT digests match the earlier post-repair run, confirming the subsequent water scale repair did not alter this sample.

Remaining building limits: Cube-Net foundation sampling still uses its centroid rather than Earth's 4×4 median/parent-footprint sampler; large sloped footprints may still have platforms or overcut. Overlapping elevated/ground-contact parts can remain order-sensitive, and apron mirroring depends on owner availability. The tests cover elevated floor semantics and roof geometry; arbitrary sloped and overlapping parts have not received full native/visual parity acceptance.

## Verification and evidence boundary

Final targeted cross-version run: `BUILD SUCCESSFUL`.

| Target | Tests executed successfully | Skipped | Failures/errors |
| --- | ---: | ---: | ---: |
| MC1.20.1 | 86 | 1 | 0 |
| MC1.21.1 | 75 | 1 | 0 |

Each skip is the independent parallel-compute fixture whose pool is disabled in this test configuration. Suites cover water resolver, inland hydrology artifacts/regressions, building height/geometry/material floor, DH compatibility, Cube-Net LOD surface, and worldgen source settings. Exact XML hashes and counts: `final-targeted-tests.json` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/visual-diagnosis-20261112/final-targeted-tests.json`). Static acceptance: **12/12**. Python parity/travel tools: **13 passed, 4 subtests passed**. `git diff --check` passes.

Native probes use MC1.20.1/Fabric Loader 0.16.10/Java17 through Gradle, not the production graphics stack. Both targets were absent on disk before demand load in separate disposable copied worlds; both use `CubeNetChunkGenerator`, `syntheticSampler=false`, native BIOMES/TERRAIN/CARVERS/DECORATION, `minecraft:full`, and `generatedDiskMatchesMaterialized=true`. Target-record removal occurred only in those disposable copies. These reports prove generation, persistence and the measured block corrections. They do not substitute for shader-on, traversal, multiplayer or full-map visual acceptance. Candidate installable jar hashes, source hashes, native report hashes and production integrity are recorded in `final-repair-manifest.json` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/visual-diagnosis-20261112/final-repair-manifest.json`).

## Terrain relief verification — 2026-11-12

The concern that ordinary terrain is nearly constant was checked against the saved ground and the generation-time DEM cache. This is a read-only finite survey, not a continuous proof: 7,027 samples were mapped through the delivered Cube-Net geometry, including 5,025 points on a 250 m grid over the 10 km disk and two 2 km center transects at 2 m spacing. All 1,377 observed cache/world files remained stable and there were no decode errors.

The 10 km disk DEM sample range is **469.1–540.1 m**, with 90% of samples in **482.6–516.5 m**. Exposed natural-ground samples in the saved world span `Y=541..605`; 1,181 of 1,183 (`99.83%`) equal the source conversion `Y=64+ceil(DEM_m)` exactly. The two outliers are moss surfaces at +11/+5 blocks and are retained for review. The centre 2 km east-west and south-north profiles have about **20.0 m** and **18.6 m** relief. At 2 m spacing, adjacent converted DEM heights remain equal for 89.8% and 80.5% of profile steps; the longest same-height runs are about 98 m and 86 m. Thus the flat local appearance is real and expected from Chengdu’s plain, 30 m-class DEM detail, and one-metre block quantization; it is not evidence of an all-area constant-height bug.

The complete higher-resolution cache paths for this area are mostly `.missing`; the survey actually fell back to z12 for all 7,027 points, with roughly 16.4 m tile-pixel spacing at this latitude. The current source therefore cannot represent every small ditch, curb or shallow slope. Native Cube-Net still samples each block independently; local modifications are limited to water beds, shoreline ramps and building footprints. The source-level caveat and all measurements are documented in `terrain-relief-20261112/README.md` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/terrain-relief-20261112/README.md`), with the visual diagnostic `relief-evidence.png` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/terrain-relief-20261112/relief-evidence.png`) and machine-readable `summary.json` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/terrain-relief-20261112/summary.json`). This check does not change the existing `NEEDS_REVIEW_HEIGHT_BOUNDARY` status.

## Loading scope and stability review — 2026-11-12

The direct-path feature omission is isolated: the current client log confirms `generatorMode=FEATURES path=chunk` and successful Cube-Net chunk registration. The candidate source forces `directLodFeatureSafe=false` in both versions, so the terrain-only direct path cannot be selected. The chunk adapter returns `VANILLA_CHUNKS` and calls `level.getChunk(...)`, allowing DH requests outside the player’s immediate chunk radius to use native generated chunks containing buildings, roads and trees. The same-position chunk screenshot shows dense structures beyond the player’s immediate surroundings.

This does **not** yet establish stable long-distance loading. The existing client log later records `OutOfMemoryError: Java heap space` at 11:35:08, after repeated server tick delays. At review time PID 51051 was still present with a 16 GiB maximum heap and about 13.5 GiB used, while the window was paused and DH still showed active world-generation/import work. The full Anvil coverage report proves 1,360,402/1,360,402 target chunks are FULL, but explicitly excludes semantic and visual acceptance. Therefore the precise answer is: **the nearby-only feature-path cause is fixed/isolated, but the end-to-end far-building loading problem is not accepted as fully solved because DH queue throughput, chunk release and heap stability still need an isolated-client route test.** Evidence and next-test requirements are in `loading-status-20261112/README.md` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/loading-status-20261112/README.md`).

Production save: `Wangjiang-Chengdu-10km-1to1` (historical local path: `/home/void0312/Workshop/output/tellus-wangjiang-20261110/fullscale-delivery/saves/Wangjiang-Chengdu-10km-1to1`). Final checked hashes match the pre-probe baseline:

- `level.dat`: `24cd536ab3af47d0927bba00f94da78ffea5946c5adcddd304fd7137375df3f5`
- `r.7069.-22635.mca`: `6ff01eed83809a80d88b2fded109082a72ef7b7e070a970d89d5c7612`
- `r.7070.-22633.mca`: `f947e34bf871b9214439057a5c6b46777dad8d578842a959862145a482cead28`

The original acceptance Java client PID 51051 remains alive. Existing saved terrain and existing DH caches retain their original contents; installing a future candidate alone does not rewrite previously generated chunks.

## Remaining acceptance blockers

The existing delivery reports retain the confirmed vertical clipping risk: `minY=0,height=1024,maxY=1023`, 3455 columns within 16 blocks of the ceiling, and 683 exactly at Y=1023, including building material. A taller profile followed by regeneration and coverage/visual verification is required before high-rise/full-map acceptance. The production save remains preserved as the baseline artifact.

M11 bidirectional walking/sprinting zero-hold evidence, GeoTP, shader-on and the full edge/multiplayer matrix remain open. No new production client visual pass is claimed. The next full-map pass should also check large sloped foundations, elevated/overlapping parts, and renewed DH cache/approach behavior.
