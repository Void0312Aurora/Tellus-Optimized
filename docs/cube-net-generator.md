# Cube-Net generator (Fabric 1.20.1)

Fabric 1.20.1 registers `tellus:cube_net` as a single-Level alternative to the
six-dimension `tellus:sphere_face` setup. The Level keeps ordinary Minecraft
`ChunkPos` storage and uses one fixed planar cube-net view. The terrain sampler
still addresses the six canonical faces internally.

This is the current configuration and generation reference for the single
supported game target, Fabric 1.20.1. The [integration status](cube-net-integration-status.md)
summarizes the implementation, and the [validation index](validation/README.md)
separates dated evidence from current acceptance requirements.

## Create a test datapack

The helper writes a new dimension and refuses to overwrite a non-empty output
directory:

```sh
python3 tools/create_cube_net_datapack.py \
  --output /path/to/test-world/datapacks/cube-net \
  --world tellus:earth --scale 1 --min-y -2032 --height 4064
```

Restart the server after installing the pack. The dimension id is
`tellus:earth_cube_net`. The Python helper defaults to the 1.20.1 pack format;
its retained `--minecraft-version 1.21.1` option only changes pack metadata and
does not make that version a supported game target. The in-game writer is also
available from the server command (permission level 2):

```text
/tellus cube_net datapack <name> <scale> <sea_level>
```

`<name>` may be `namespace:path` (a bare name uses the `tellus` namespace). The
command writes a `tellus-cube-net-…` directory under the world datapacks
directory, using the qualified name with colon/slash replaced by underscores,
and refuses existing non-empty output. Restart the world/server to load the
dimension. The command takes only name, scale and configured sea level: it
uses the fixed section-aligned range `min_y=-2032`, `height=4064` and a
five-chunk apron. It serializes `CubeNetBiomeSource.Settings.DEFAULT` with the
explicit legacy settings fields; newer optional settings may be omitted and
decode to their defaults. Use the Python helper for explicit settings,
custom height ranges or different apron widths.

The Cube-Net surface sampler checks terrain preload packages before live source
sampling. Face-local coordinates are resolved by `SphereWorldModel` to a
geodetic point, then projected to the preload package's Earth block grid using
`longitudeToBlockX` and `latToBlockZ` at the Cube-Net world scale. This is not a
face-local planar projection. The mapping is accepted only within the Web
Mercator latitude limit (`|latitude| <= 85.05112878`); polar-cap points are
cache misses and continue through the spherical source path. A package whose
settings fingerprint or resolution does not match is also a miss.

The following is the generator object inside the dimension JSON. It uses the
same conformal mapping and vertical-range protocol as the face generator:

```json
{
  "type": "tellus:cube_net",
  "geometry_version": 3,
  "mapping": "rancic-ccam30-double-v1",
  "excluded_radius_meters": 300000.0,
  "transition_width_meters": 50000.0,
  "biome_source": {
    "world_scale": 1.0,
    "apron_chunks": 5,
    "fallback": {"biome": "minecraft:plains"},
    "settings": {
      "random_biomes": false,
      "cave_generation": true,
      "deep_dark": false,
      "underground_depth": 256
    }
  },
  "world_scale": 1.0,
  "sea_level": 64,
  "min_y": -2032,
  "height": 4064,
  "experimental_apron_chunks": 5,
  "river_lake_shoreline_blend": 5,
  "ocean_shoreline_blend": 5,
  "shoreline_blend_cliff_limit": true
}
```

When editing a geodetic biome-source JSON by hand, keep its world scale,
singularity-policy values and apron width consistent with the generator
object (`apron_chunks` in the biome source, `experimental_apron_chunks` in the
generator). The writers configure both together; the geometry version and
mapping identify the canonical lattice and should not be changed as ordinary
visual settings.

## 世界设置（`biome_source.settings` 字段）

下表为 `tools/create_cube_net_datapack.py` 的 CLI 默认值及对应
`CubeNetBiomeSource.Settings.CODEC` 字段。默认使用地理生物群系源；
`--fixed-plains` 是最小兼容世界模式，输出固定 plains biome source，
不包含以下 `settings` 对象。因此 `--fixed-plains --no-roads --no-buildings`
不会写入这两个开关；需要关闭该兼容世界的道路/建筑默认路径时，
在游戏 JVM 启动参数中使用（进程级默认值，而非逐世界 JSON 配置）
`-Dtellus.cubeNet.roads=false -Dtellus.cubeNet.buildings=false`。
显式设置优先于源码默认值；部分省略字段的
Codec 默认值取决于启动时的 JVM 属性，不应把表中 Python 工具默认值视为
运行时强制覆盖。

| CLI 参数 | JSON 字段 | CLI 默认值 | 作用 |
| --- | --- | ---: | --- |
| `--caves` / `--no-caves` | `cave_generation` | `true` | Cube-Net 球面洞穴采样与洞穴生物群系路径 |
| `--deep-dark` / `--no-deep-dark` | `deep_dark` | `false` | Deep Dark/sculk 相关生成 |
| `--underground-depth N` | `underground_depth` | `256` | 地下壳、洞穴与地下采样深度（`64..512`） |
| `--ore-veins` / `--no-ore-veins` | `ore_veins` | `true` | Cube-Net 自有矿脉采样 |
| `--geological-stone-patches` / `--no-geological-stone-patches` | `geological_stone_patches` | `true` | Cube-Net 地质石块斑块采样 |
| `--caves-reach-surface` / `--no-caves-reach-surface` | `caves_reach_surface` | `false` | 洞穴是否允许接近/连到地表 |
| `--roads` / `--no-roads` | `roads` | `true` | 道路与道路相关投影 |
| `--buildings` / `--no-buildings` | `buildings` | `true` | 地理建筑及关联生成路径 |
| `--lake-freezing` / `--no-lake-freezing` | `lake_freezing` | `true` | Tellus inland lakes may freeze/thaw; shared geodetic toggle is honored by mixins. |
| `--lava-pools` / `--no-lava-pools` | `lava_pools` | `false` | Retain vanilla lava-pool placed features in Cube-Net biome generation. |
| `--geodes` / `--no-geodes` | `geodes` | `false` | Retain vanilla geode placed features in Cube-Net biome generation. |
| `--enable-water` / `--no-enable-water` | `enable_water` | `true` | Classify and write sampled water columns; disabling leaves terrain dry. |
| `--teleport-progress` / `--no-teleport-progress` | `teleport_progress` | `true` | GeoTP progress bar preference for this world. |
| `--height-offset N` | `height_offset` | `64` | 移动有效海平面与地形基线，见下方公式 |
| `--spawn-latitude N` | `spawn_latitude` | `27.9881` | 初始出生纬度（有限值，-90..90） |
| `--spawn-longitude N` | `spawn_longitude` | `86.925` | 初始出生经度（有限值，-180..180） |
| `--terrestrial-height-scale N` | `terrestrial_height_scale` | `1.0` | 正高程相对有效海平面的倍率（正有限值） |
| `--oceanic-height-scale N` | `oceanic_height_scale` | `1.0` | 负高程相对有效海平面的倍率（正有限值） |
| `--custom-trees` / `--no-custom-trees` | `custom_trees` | `true` | 程序化冠高树木；关闭后使用原生 biome tree feature |
| `--huge-red-mushrooms` / `--no-huge-red-mushrooms` | `huge_red_mushrooms` | `false` | 原生树木 feature 选择是否保留巨大红蘑菇 |
| `--climate-based-built-up-terrain` / `--no-climate-based-built-up-terrain` | `climate_based_built_up_terrain` | `false` | 已建设用地按区域生物群系选择地表覆盖 |
| `--structures` / `--no-structures` | 全部 `add_*` | `false` | 一键启用/关闭原版结构；逐项参数可覆盖 |
| `--add-strongholds` / `--no-add-strongholds` | `add_strongholds` | `false` | 要塞 |
| `--add-villages` / `--no-add-villages` | `add_villages` | `false` | 村庄 |
| `--add-mineshafts` / `--no-add-mineshafts` | `add_mineshafts` | `false` | 废弃矿井 |
| `--add-ocean-monuments` / `--no-add-ocean-monuments` | `add_ocean_monuments` | `false` | 海洋 monument |
| `--add-woodland-mansions` / `--no-add-woodland-mansions` | `add_woodland_mansions` | `false` | 林地府邸 |
| `--add-desert-temples` / `--no-add-desert-temples` | `add_desert_temples` | `false` | 沙漠神殿 |
| `--add-jungle-temples` / `--no-add-jungle-temples` | `add_jungle_temples` | `false` | 丛林神庙 |
| `--add-pillager-outposts` / `--no-add-pillager-outposts` | `add_pillager_outposts` | `false` | 掠夺者前哨 |
| `--add-ruined-portals` / `--no-add-ruined-portals` | `add_ruined_portals` | `false` | 废弃传送门 |
| `--add-shipwrecks` / `--no-add-shipwrecks` | `add_shipwrecks` | `false` | 沉船 |
| `--add-ocean-ruins` / `--no-add-ocean-ruins` | `add_ocean_ruins` | `false` | 海底废墟 |
| `--add-buried-treasure` / `--no-add-buried-treasure` | `add_buried_treasure` | `false` | 埋藏的宝藏 |
| `--add-igloos` / `--no-add-igloos` | `add_igloos` | `false` | 雪屋 |
| `--add-witch-huts` / `--no-add-witch-huts` | `add_witch_huts` | `false` | 女巫小屋 |
| `--add-ancient-cities` / `--no-add-ancient-cities` | `add_ancient_cities` | `false` | 远古城市 |
| `--add-trial-chambers` / `--no-add-trial-chambers` | `add_trial_chambers` | `false` | 试炼密室兼容开关；原版 1.20.1 没有此结构集 |
| `--add-trail-ruins` / `--no-add-trail-ruins` | `add_trail_ruins` | `false` | Trail Ruins；原版 1.20.1 已有此结构集 |
| `--add-abandoned-camps` / `--no-add-abandoned-camps` | `add_abandoned_camps` | `false` | Abandoned Camps；仅当对应结构已注册时生效 |

随机生物群系另有 Codec 字段 `random_biomes`、`random_biome_density`、
`random_biome_seed`、`random_biome_ids`；Python 工具默认写入
`false`、`0.12`、`0`、空列表，没有对应 CLI 开关。手工配置时以
`CubeNetBiomeSource.Settings` 的校验和默认值为准。

有效海平面为 **配置的 `sea_level` + `height_offset` − 64**。Codec
保存原始配置海平面，而不是已加 offset 的有效海平面，避免保存/重启时
重复叠加。高度倍率只缩放 DEM 高程相对有效海平面的距离，不改变球面映射、
世界尺度或维度的垂直区间。配置的出生经纬度由
`getInitialSpawnPosition` 经 geodetic `surfacePosition` 查询，在使用该
生成器的维度初始出生点路径中生效。

当前未提供 Earth 语义的 `min_altitude` / `max_altitude` 高程裁切。
维度类型与生成器的 `min_y`、`height` 必须一致、按 section 对齐，区间
位于 [-2032, 2032)。手工调整高度配置时还需使有效海平面和地形/水体
落在实际维度范围内。越界列会在材质化预检中报错；生成器自身的 Codec
校验不等于手工 JSON 与维度类型的交叉校验。详见
[世界设置边界](cube-net-deferred-settings.md)。


```sh
python3 tools/create_cube_net_datapack.py \
  --output /path/to/test-world/datapacks/cube-net \
  --no-buildings --no-caves --ore-veins
```

`CubeNetChunkGenerator` 从地理 biome settings 读取这些值，缺少 Cube-Net
biome source 时走相应的默认配置。部分旧 `tellus.cubeNet.*` JVM 属性影响
默认值，但不覆盖明确写入的 JSON 字段。`TellusBiomeGenerationSettings`
按实际设置过滤原版洞穴/峡谷、Deep Dark、熔岩泉/池、晶洞等；
`freeze_top_layer` / `snow_and_freeze` 会被过滤，结冰/积雪由相应的
运行时路径负责。Cube-Net 自有 `ore_veins`、
`geological_stone_patches` 开关仅控制额外球面采样，普通原版矿石和石块
斑块仍保留，不能将这两个开关解释为关闭全部矿石/地质生成。树木使用
规范面的 owner anchor；程序化与原生 biome tree feature 的选择、红蘑菇
过滤及气候建设用地规则可由 `CubeNetTravelTerrainSettingsTest` 回归验证。

### 海陆权威与实时系统

海陆分类使用 Overture `subtype=ocean` 面状要素：完整查询且点落在海洋多边形内
才是海洋；完整查询但没有包含海洋多边形时按陆地处理；未完成、失败或异常时为
`UNKNOWN`，沿用现有地形/陆地掩膜回退，不阻塞地形线程。Cube-Net 通过
`CachingGeodeticOceanAuthority` 对按地理分辨率量化的查询做有界缓存；已知结果
默认缓存 10 分钟，`UNKNOWN` 默认缓存 60 秒，最多 8192 项。

Cube-Net 的实时系统属性是显式 opt-in：

* `-Dtellus.cubeNet.realtimeTime=true`：无 Earth generator settings 的 Cube-Net
  世界启用实时本地时间；
* `-Dtellus.cubeNet.realtimeWeather=true`：启用 Open-Meteo 天气轮询与客户端天气
  状态；
* `-Dtellus.cubeNet.historicalSnow=true`：启用历史温度/降雪网格与积雪处理。

这些属性只作为 Cube-Net 无 Earth 设置时的回退；实时管理器仍按玩家地理锚点、缓存
刷新周期和天气/积雪状态运行。`/tellus map`（GeoTP）负责地图传送 UI；
`/tellus weather` 当前显示所在位置的 Tellus 天气/时间状态，且需要已加载的
实时数据才能反映其变化。它们不会把上述三个 JVM 属性写入 datapack，也不是生成器
settings 字段。

The spherical source maps
canonical water through the available ocean climate sample and applies the same
Tellus ESA + Köppen classification used by `EarthBiomeSource`, including random
biome patches when enabled, badlands promotion, snow biome shape,
sunflower/flower/cherry/dappled variants, and cave biome selection. Suspected
water-like land-cover columns also make a geodetic, non-blocking OSM water query;
a mapped inland feature gets the vanilla river biome, while an ocean hint reuses
the ocean climate path. This path applies canonical terrain and water levels
through Tellus's existing inland hydrology and OpenWaters adapters. The
generator also runs registry biome decoration settings on canonical chunks and
mirrors the finished result into apron chunks.

`CubeNetRuntime` enables same-Level routing only when exactly one loaded Level
uses this generator. The five edges that touch directly in the planar net use
ordinary movement. The other seven physical face pairs preload the target area,
transform horizontal velocity and yaw, probe the translated bounding box, then
complete the move. A corner crossing is held because cube vertices are outside
the ordinary face policy.

The canonical terrain path carries Tellus's offline GLiM/Macrostrat
geology result into `StrataPolicy`: native columns, spherical terrain LOD
samples and derived apron columns reuse the geodetic rock profile. Ocean columns reuse the
OpenWaters bathymetry lookup through a spherical adapter; a missing bathymetry
sample keeps the existing DEM floor and never invents ocean membership. The
Macrostrat overlay is opt-in, while the bundled GLiM lookup remains offline.
The same path now attaches Tellus's geodetic slope neighbourhood to each
canonical surface. `MountainSurfaceRules`, `SurfaceMaterialDepthPolicy` and
`DeepslateSlopePolicy` choose the surface palette and depth from that canonical
input; native columns and distant-horizon LOD reuse the same decision. When
slope coverage is unavailable, the previous cover-class palette and three-block
surface fallback remain in force. Reuse of terrain rules does not imply
that a direct DH data point contains all native decoration: Cube-Net's
`directLodFeatureSafe()` returns `false`, so the feature-complete generation
path uses actual chunks.
Canonical land-cover tree anchors reuse Tellus's ETH canopy-height sample
and procedural tree generator by default, or native biome tree features
when `custom_trees` is disabled. Only the owning face chunk decorates an anchor;
apron chunks do not own trees. The canonical chunk path reuses Tellus's
 underground and OSM feature rules, while vanilla structure starts are admitted
 only for canonical chunks. Cube-Net caves, ore veins and geological stone
 patches use `CubeNetSphericalCaveSampler`: each block is converted to the exact
 canonical `GeoPoint`, sampled in an ECEF-like spherical field with radial
 underground depth, and then written to the owning Minecraft chunk. Equivalent
 points on adjacent faces therefore use the same cave field without a planar
 chunk seed or a lower-face owner rule. The sampler retains Tellus's surface
 cover, water/flood guard, underground floor, base-stone replacement and
 geological burial policies. Apron chunks build the same canonical owner in a
 temporary chunk and seam-rotate its complete vertical state into the derived
view, so they do not run a second noise field. Its deterministic multi-scale
field uses the current world seed and physical ECEF-like coordinates, while
the Tellus replacement rules retain the same cave, ore, flood and geological
burial policies. It therefore avoids a planar `ChunkPos` seed for the
spherical field while keeping one field across all faces on this target. The AIR
carving step remains the only admitted carving step. Face-corner chunks are
intentionally isolated by the final Cube-Net materialization policy: cells
touching two cut seams lie outside the ordinary face chart and remain empty.
This is a topology rule, not incomplete cave generation or a discontinuity in
the spherical cave field.

### Roads and buildings

Geodetic OSM queries and the canonical projector preserve face-local coordinates
and their planar positions. Road segments are sampled and split at ownership
changes; polygonal buildings are rasterized against their geodetic footprint,
never over the unused planar gap. Native and rotated apron writers use the
same canonical projection. An apron may prepare features for its canonical
target when the owner is not loaded; it is not a second geographic owner.

**Roads.** The native path prepares its dependencies before the decoration
stages write features. Normal road pavement starts at the sampled natural
terrain surface plus one block, not at a mutable heightmap raised by earlier
roads/buildings. `CubeNetRoadProfile` uses a whole-feature, direction-normalized
geographic plan for bridges and tunnels, shared by pavement and lane markings.
At 1:1, bridge platform layers are six blocks apart (five air blocks above
a one-block lower deck); tunnel decks are planned eight blocks below ordinary
road level, with up to six interior blocks excavated. Endpoint continuity and
the nominal 1:8 grade planning limit taper short spans or join compatible
neighboring features; the grade allowance can increase to meet endpoint
heights. Neither that grade nor platform clearance is guaranteed at every
point of a slope.
`CubeNetRoadOverlay` preserves separate road elevations in a column, resolves
same-position conflicts deterministically, and excavates before placing supports,
fill, pavement and markings; supports must not occupy the lower road clearance.
Polygonal road areas are written before lines and markings.

For enabled roads, incomplete root roads/areas or endpoint coverage, missing
necessary elevation data and stale road-profile dependencies are explicit
failures, not successful empty roads. Wholly out-of-domain Mercator vector
queries are handled separately from partially covered queries. The bounded
profile cache checks source generations; this is not an automatic retry or
whole-decoration rollback guarantee. Source-only profile sampling of a remote
excluded cap does not admit terrain generation there. The bridge/tunnel
heights are procedural, not measured surveyed deck elevations.
The [road validation record](validation/cube-net-road-fix-20261114/README.md)
documents the native ProtoChunk regression, independent
`tools/validate_cube_net_roads.py` checker, bounded historical real-data FULL
chunk run, and their limitations. Real cut-seam roads and complete visual/GIS
coverage are not inferred from those tests.

**Buildings.** The production path uses
`CubeNetBuildingPlan.sampleFoundationHeight`: sample a 4×4 grid within the
whole footprint/group, fall back to boundary/centroid samples if necessary,
and take a median of available distinct cells. Building parts sharing a
building identity use the appropriate parent/part reference geometry rather
than independent chunk-local foundations. Ground-contact foundations are
prepared once per cell, and overlapping bodies/details are ordered and clipped
below higher parts, including in rotated apron writes. The source parser
prefers explicit heights; fallback floor aliases include `num_floors`,
`floors`, `building_levels`, `building:levels` and `level`, with
`min_height` or minimum-floor aliases for raised parts. CNBH raster heights
remain authoritative where applicable, with BHDSI fallback provenance.

At exactly 1:1 scale the eligible single-face building uses native-face floor
plans, doors, stairs, furnishings and neighborhood-aware details. Courtyards
keep their actual holes. Buildings crossing physical faces, suspended parts,
unsupported profiles or oversized/empty masks use the explicit exterior
fallback rather than inventing inter-face interiors or doorways. Other world
scales use the exterior blueprint path. Existing Arnis facade/material rules
and the one-cell boundary halo are retained; they do not replace the
canonical raster or native-facing door/stair coordinates. Missing required
building-neighborhood coverage is an explicit error, not a fabricated complete
entrance plan. See `CubeNetBuildingPlanTest`,
`TellusOsmBuildingSourceTest` and `CubeNetBuildingInteriorGenerationTest` for
model/parser and native voxel regressions. The optional export of a full-height
world and walking-route fixture is distinct from those ordinary synthetic tests.

The feature path also places mapped road amenities and street lights through a
geodetic infrastructure query, and projects Tellus landmark meshes onto the
owning face. Overture sand polygons feed the shared spherical surface policy
through a non-blocking cache lookup. Dynamic historical/weather snow is applied
from the geographic point mapped by each canonical face column; apron views
receive it through the owner mirror. Lush-cave axolotl decoration uses the same
canonical-owner rule and never runs in a derived apron view.
Mapped inland rivers reuse the hydrology planner's flow levels and
falling-water curtains after spherical materialization, including derived
apron views.
Shoreline columns now reuse the Earth generator's configurable river/lake and
ocean bank-ramp settings through the same seam-aware planar lookup. Canonical
surface material decisions also reuse Earth's cover-driven palette, climate
groups, shoreline classification and four-neighbour convexity; badlands biomes
write Tellus's plateau and coloured terracotta band palette before the apron
mirror. The three shoreline fields in the generator object are optional;
omitting them keeps the Earth defaults. Exterior building offsets can cross
the seam table and retain their face orientation; a displacement reaching a
cube vertex through two edges is deliberately omitted because that point has
no unique face-local continuation.
Mapped traffic signals, bus stops, benches, recycling points and bicycle racks
use the corresponding multi-block point layouts; each point remains owned by
the canonical chunk and an occupied block is never replaced.

### Opt-in sites

Prepared regional OSM site packages, a complete-component earthwork plan and
native surface/fixture writers are wired into Cube-Net independently of its
roads/buildings toggles. They are **disabled by default**; see
[site configuration and current implementation](site-integration-plan.md)
for the manifest, JVM enable switch, coverage requirements, protected
roads/buildings/water, automatic elevation anchors, vegetation guards, rotated
apron behavior and the still-open real-DEM/save/visual acceptance gates.

### Structures and derived views

Vanilla structure starts and references are likewise created only on canonical
chunks; apron views do not create duplicate starts. When the canonical owner is
inside the active worldgen region, its complete block state (including structure
pieces) is seam-rotated into the apron. If that owner is outside the region,
the derived view remains unchanged until the owner can be synchronized safely.
The [structure parity reference](cube-net-structure-parity.md) distinguishes
native placement policies, available 1.20.1 structure registries and the
remaining natural structure acceptance work.

Cut-edge apron chunks are generated as derived native `LevelChunk` instances
from canonical face columns; transition-buffer chunks use the same ordinary sampler, while the
final corner-isolation policy leaves excluded corner chunks empty. The existing
datapack helper for the six-face runtime still creates `tellus:sphere_face`
dimensions. A server mixin prevents derived chunks from being serialized, and
ordinary `Level#setBlock` writes in an apron are forwarded to the canonical
target chunk with the inverse quarter-turn before the loaded apron cache is
refreshed. Historical live probes cover chest and sign NBT synchronization, chest
restart persistence, two-way fluid propagation, a moving-arrow rebase, a
non-player boat/passenger-tree rebase, and loaded proxy/owner redstone
neighbor updates. A bounded local non-player leash-bundle path and one restart
persistence check are verified. Player-mounted boats also have bounded live
evidence, while broader block entities and general neighbor behavior remain
open before this is a complete storage contract. In the October 2026
acceptance series, the original-height synthetic fixture exercised a
saved-chunk cold reload and elevated walk/sprint routes in both directions
on the ordinary Fabric client. A follow-up repaired saved-edit
apron recovery by loading edited owners asynchronously and waiting for the
overlay before staging chunk packets. Repaired walk/sprint and mounted routes
completed in both directions. A ready-chart pause bug was then found and
fixed on both server and client: a live chart survived 138 seconds from ready
to commit without repeating the earlier terrain gap. Real first-generation
terrain also had bounded ordinary-interior evidence at scale 1. Real terrain
loading at cut seams and exact zero-hold continuity remain separate
acceptance work. Later renderer-specific changes and observations are
recorded in the [acceptance matrix](validation/cube-net-acceptance-matrix-20261106/README.md)
and [client acceptance record](cube-net-client-acceptance.md). These are
bounded historical results, not a fresh gameplay run after every source change.

For staged-client traversal, set `--apron-chunks` when creating a new test pack;
the helper defaults to 5 chunks.
At the current 24-block handoff threshold the required width is
`3 + max(effective render distance, server simulation distance)` chunks,
including the far edge of the threshold chunk and a neighbor halo. The
effective render distance is the smaller of the advertised client distance and
the server view distance. The runtime rejects staging if the world's configured
apron is narrower. For example, client view 4 and simulation distance 4 require
7 apron chunks; an 8-chunk test band supplies a small margin. The old default
of 2 was a bounded generator fixture and did not support this complete-view
gate. The supported width is 0..35 chunks; view/simulation distance 32 requires
35 chunks. The final corner/overlap isolation policy is part of the topology;
full-height compilation cost still needs separate acceptance.

## Configure the apron before creating a test world

The apron width is a fixed world-generation setting. Choose it manually when
creating the datapack; the runtime does not resize it when player or server
distances change. The default of **5 chunks only admits effective render
distance 2 and server simulation distance 2**. The helper's default is a
minimal test fixture, not a preset for ordinary higher distances.

At the current 24-block rebase threshold, use:

```text
effective view = min(client requested view, server view-distance)
required apron = 3 + max(effective view, server simulation-distance)
```

All distances in this calculation are in chunks. Examples:

| Client view | Server view | Server simulation | Minimum apron |
|---:|---:|---:|---:|
| 2 | 2 | 2 | 5 |
| 4 | 4 | 4 | 7 |
| 12 | 4 | 6 | 9 |
| 32 | 32 | 32 | 35 |

For a new world with server `view-distance=4`, `simulation-distance=4`, and
client view at most 4:

```sh
python3 tools/create_cube_net_datapack.py \
  --output /path/to/new-test-world/datapacks/cube-net \
  --world tellus:earth --scale 1 --min-y -2032 --height 4064 \
  --apron-chunks 7
```

If the configured apron is too narrow, staging returns `-1` before starting
the destination preload. The player receives the required width, the world's
current width and a `--apron-chunks` example. Lower the effective view and
simulation distances to fit the existing world, or create a new test world with
the required width. Changing generator settings in an already-generated save
is not an accepted migration path.

The `CubeNetViewCoverageTest` regression calls this same runtime admission and
diagnostic path: view/simulation 4 with width 5 is rejected with a width-7
diagnostic; width 7 admits a data radius of 5 without a warning. It also checks
the default 2/2 fixture, server view caps, simulation distance above the view,
and the representable 32/32 case at width 35. These are configuration-gate
checks; they do not establish a full client crossing at each distance.

Representable width is separate from measured throughput. High-distance TPS,
handoff completion time and peak heap remain unverified and are tracked by
[the existing performance follow-up](https://github.com/Void0312Aurora/Tellus-Optimized/issues/21).
The 64 MiB load budget is an estimate, not a hard cap on JVM heap use. Native
Sodium staging, specifically supported renderer versions, DH paths and shader
combinations have separate acceptance gates; see the
[acceptance matrix](validation/cube-net-acceptance-matrix-20261106/README.md),
including the still-open M11 frame-by-frame zero-hold requirement.

## Automated checks and historical runtime evidence

The focused Java tests cover the Cube-Net codec, native apron resolution,
canonical block lookup, water columns, rotated column order on all six
faces and native feature regressions:

```sh
./gradlew :mc1201:test --tests 'com.yucareux.tellus.worldgen.CubeNet*'
python3 -B tools/check_cube_net_acceptance.py
```

Use `--offline` for Gradle only when its required dependencies are already
cached. The full project build is `./gradlew :mc1201:build`; neither command
substitutes for real client traversal, saved-world or GIS acceptance. The
Python check verifies source contracts rather than running Minecraft.

A historical development server run with the synthetic sampler exercised
all 24 directed face edges, 14 exact cut-edge starts, three-by-three FULL-chunk
preload around each target, velocity/yaw/pitch and fall-distance preservation,
and a blocked landing rollback.
The result was `passed: true`; that server-only run used a packet sink and does
not establish client rendering acceptance. Later ordinary-renderer client
results and the unverified third-party renderer combinations are recorded in
[the client acceptance record](cube-net-client-acceptance.md).
