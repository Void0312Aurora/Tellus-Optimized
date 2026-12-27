# Cube-Net 世界设置的实现与边界

本文保留 T2 曾暂缓的三类 Earth 世界设置的设计理由及当前实现。活动目标为 Fabric 1.20.1；出生经纬度与高度倍率已经实现，DEM 高程裁切仍不支持。完整参数及默认值见[生成器配置](cube-net-generator.md)。

## spawn_latitude / spawn_longitude

- **归属**：出生点使用 `CubeNetChunkGenerator.surfacePosition(LevelHeightAccessor, latitude, longitude)`，复用 `CubeNetFeatureProjector`、canonical face terrain sample 和 `SphereTerrainMaterializer` 的地表 Y，而不是把经纬度直接视作展平坐标。
- **现行实现**（历史提交 `dc8aa53`）：`CubeNetBiomeSource.Settings` 支持 `spawn_latitude` / `spawn_longitude`（Codec 可选字段，默认 27.9881 / 86.925），`CubeNetChunkGenerator#getInitialSpawnPosition` 调用该 surface lookup；初始出生点 mixin 同时识别 Cube-Net。Java writer 和 [Python 工具](../tools/create_cube_net_datapack.py) 均输出字段。Settings 构造器与工具校验纬度 `[-90,90]`、经度 `[-180,180]` 且要求有限值。
- **限制**：出生点只在 Cube-Net generator 被用于该维度初始 spawn 时生效；无可用地形采样时明确抛出/返回空结果，由调用方处理，不伪造平面坐标。
- **验证**：`CubeNetChunkGeneratorTest` 覆盖默认经纬度到 `surfacePosition` 的委托；`CubeNetDatapackWriterTest` 覆盖字段输出；离线 Cube-Net 测试命令见文末。

## terrestrial_height_scale / oceanic_height_scale

- **归属**：Cube-Net 的物理高程到块 Y 映射复用 `TellusSphericalColumnRules` 与 `SphereTerrainMaterializer.height(double elevationMeters)`；倍率围绕有效海平面作用，不改变球面采样。
- **现行实现**（历史提交 `152e1fe`）：`CubeNetBiomeSource.Settings` 支持两个正的有限倍率（默认均为 `1.0`），生成器传入 `SphereTerrainMaterializer`。正高程使用 terrestrial 倍率，负高程使用 oceanic 倍率，随后按正值 `ceil`、负值 `floor` 规则换算块坐标。有效海平面为配置 `sea_level + height_offset - 64`，倍率不再额外移动海平面；保存 Codec 使用配置的 `sea_level`，不是有效值。Java writer 和 Python 工具（含 `--terrestrial-height-scale`、`--oceanic-height-scale`）支持这两个字段。
- **限制**：倍率改变的是 DEM 高程相对海平面的垂直表现，不是世界半径、球面经纬度映射或 datapack 的 dimension height；倍率过大导致超出维度垂直区间时，材质化预检明确报错。
- **验证**：`SphereTerrainMaterializerTest` 验证 worldScale=1、seaLevel=0 时 `100m × 2.0 = 200`、`-100m × 0.5 = -50`，以及倍率 `1.0` 与旧公式一致；writer 测试验证两个字段输出。

## min_altitude / max_altitude

- **仍不支持**：两项是 EarthGeneratorSettings 的 DEM 高程裁切语义，不是 Cube-Net 的可用垂直区间。Cube-Net 的 datapack `dimension_type`（`min_y`、`height`、对应的 `logical_height`）与生成器的 `min_y` / `height` 必须相容。
- **现行实现**：Java writer 使用固定的 section-aligned `min_y=-2032`、`height=4064`；Python writer 在写盘前校验 `min_y`、`height` 对齐及范围，并要求配置的 `sea_level` 在区间内。生成器 Codec/构造器检查自身垂直范围，实际材质化检查地表及水面 Y。手工 JSON 仍应主动保持维度类型与生成器一致，并考虑 offset 后的有效海平面；不能依赖生成器构造器自动核对整个 dimension type。
- **限制**：需要调整可用垂直区间时，使用 Python 工具同步生成 dimension type 和 generator 范围；改变维度高度不等于裁切 DEM，对超出可用空间的实际地形不能静默截断。本设置页不承诺已有存档的高度范围迁移或 Earth altitude 裁切。
- **验证**：Python writer 范围校验、Java 构造与材质化范围检查，以及 Codec/高度映射测试覆盖这些约束，未宣称所有真实 DEM 都适配任意倍率与高度区间。

## 当前自动化验证命令

```sh
./gradlew :mc1201:test --tests 'com.yucareux.tellus.worldgen.CubeNet*' \
  --tests 'com.yucareux.tellus.worldgen.SphereTerrainMaterializerTest'
```

Windows 使用 `gradlew.bat`；已有完整依赖缓存时可加 `--offline`。这些
测试不启动 Minecraft 客户端/服务器，结果以实际运行输出为准。
