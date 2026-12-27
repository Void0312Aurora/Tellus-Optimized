# Tellus

Tellus recreates real-world terrain in Minecraft by generating Earth-scale landscapes from geographic data. This fork focuses on Minecraft 1.20.1 with Fabric, with realistic elevation, biome placement, and climate-driven time and weather that make the world feel like a playable map of our planet.

![Tellus header image](images/Header%20image.png)

Inspired by Gegy's Terrarium: https://modrinth.com/mod/terrarium

Survival note: Some survival features are still missing (including certain structures and biomes). While a survival world is possible, upcoming updates may break those worlds; for now Tellus is better suited for testing and exploration than long-term survival.

Internet & data note: Tellus requires an active internet connection and will not work offline. It downloads terrain, land cover, climate, and weather data on demand; expect ongoing data usage that varies with how much of the world you explore.

### Building heights: native CNBH raster sampling, BHDSI fallback

With a native raster pack configured, the shared building source samples **every queried building footprint by geographic position**. It does not require a list of building IDs. Install a pack at `tellus/data/building-heights/rasters/manifest.json` inside the game directory, or select one with `-Dtellus.buildings.heightRasterManifest=/absolute/path/to/rasters/manifest.json`. The planar generator, Cube-Net generator, terrain preview and supported Distant Horizons generation paths consume the same height-resolved features.

Prepare a pack from any number of original local source GeoTIFFs:

```bash
python3 tools/prepare_building_height_rasters.py \
  --cnbh /data/CNBH10m_X105Y31.tif \
  --bhdsi /data/bhdsi-label-1.tif \
  --bhdsi /data/bhdsi-label-2.tif \
  --output /game/tellus/data/building-heights/rasters
```

The converter preserves the original projection, grid and pixel values, splitting them into bounded 256×256 gzip-compressed float32 blocks. It does not resample pixels or precompute a building whitelist. Each dataset records its source-file identity, extent, affine transform, CRS and per-block SHA-256. WGS84 geographic and WGS84 UTM rasters are supported. Installing one source tile covers that tile's geographic extent, not all China; add the relevant source files for other regions. Missing source coverage remains explicit.

For each footprint, CNBH uses the intersection-area-weighted median of finite positive native pixels. Any positive aggregate is retained even with partial coverage; it is never blended with BHDSI. Only when the entire CNBH footprint is empty does the sampler query BHDSI at that footprint, using the intersection-area-weighted mode of its floor-derived labels. If both sources are empty, the existing Overture height is preserved. Holes, concave outlines, cross-block footprints and adjacent source tiles are handled geometrically. Declared blocks that are missing, corrupt, or have a wrong hash raise an error rather than silently becoming CNBH-empty. The raster block and geometry-result caches are bounded and thread-safe.

Selected features expose `heightSource` as `CNBH` or `BHDSI_fallback`; CNBH features retain `heightCoverage`. `TellusOsmBuildingSource.buildingHeightSourceStatistics()` reports actual footprint resolution counts, not manifest entry counts. The old local `height-overrides.json` eight-building demonstration is **not the active generation data source**. Its legacy `tools/build_height_override_index.py` and override tests remain for historical regression; the demonstration data itself is not included in the checkout. Source caches are not rewritten by sampling. Existing generated world blocks still require regeneration to adopt changed heights.

Server support note: Tellus must be installed on the server, but is not required on clients. Official server support is not available yet; for now you should create the world in singleplayer first, then move that world to the server (with Tellus installed) so new chunks generate with Tellus. Cube-Net’s enhanced client-side staging and seam rendering require Tellus on the client.

*Note: generative AI was used during the creation of this mod.*

## Supported target and development

This branch builds **Minecraft Java Edition 1.20.1 with Fabric** (`mc1201`). Use JDK 25 to launch Gradle, as in CI; the Minecraft runtime and the compiled mod use Java 17 (Gradle can provision the Java 17 toolchain). The upstream multi-loader and later-version builds are not supported by this checkout; their original results remain historical records.

From the repository root:

```sh
./gradlew :mc1201:build
./gradlew :mc1201:check
```

`./gradlew build` also builds the single active module. Source sets are the standard `mc1201/src/main`, `mc1201/src/client` and `mc1201/src/test`; Fabric's separate client sources remain distinct from server-safe code.

Start with the [documentation index](docs/README.md) for the current generator, architecture, research and validation records, or the [Cube-Net development status](docs/cube-net-integration-status.md) for completed fixes and remaining acceptance work. [Tellus GPS](addons/tellus-gps/README.md) has its own build and usage instructions.

### Development builds and publication

Pushes and pull requests run the full Gradle build and tests. The [Gradle build workflow](.github/workflows/gradle.yml) publishes the `dev-build` prerelease only when started manually (`workflow_dispatch`) on `main` and the build succeeds. Dispatching it on another branch only builds and tests.

Before dispatching a publication, resolve the binary-distribution issue tracked in [#19](https://github.com/Void0312Aurora/Tellus-Optimized/issues/19) (see [third-party notices](THIRD_PARTY_NOTICES.md)) and ensure the repository's `distant-horizons-3.3.4-tellus.1` release contains the matching DH jars. The workflow downloads those jars before removing the previous `dev-build`; it does not build the DH fork. At mainline consolidation the required DH release was missing. An ordinary successful CI run is not publication or distribution clearance.

## Features

- Earth-scale terrain generated from geographic elevation data
- Highly customizable terrain generation (scale, height limits, and more)
- Built-in terrain preview screen for visualizing settings before world creation
- Biomes placed to match real-world climate regions
- Real-world bedrock on cliffs and mountain faces, drawn as strata that follow the world scale
- OSM roads, buildings, and map features generated with Arnis-derived logic
- Optional CNBH-10m building heights with BHDSI fallback provenance
- Real-time inspired weather and time systems (optional)
- Distant Horizons integration for long-distance terrain rendering
- In-game map teleport UI for choosing real-world locations

Houses use coordinated facades, framed windows, entrance canopies, and pitched roofs with enclosed attic space. High rises have a wider podium, aligned window bays, and upper setbacks that preserve usable floors. At 1:1 world scale, suitable building interiors use footprint-aware rooms, clear door approaches, furnished living and work areas, and continuous stairs with landings, guardrails, and floor openings. Very small multi-storey footprints use a ladder when a complete staircase cannot fit. Cube-Net has additional footprint/face constraints on native interior generation (see the [generator guide](docs/cube-net-generator.md)). These changes apply to newly generated chunks; existing buildings are not rebuilt automatically.

Entrances are selected on the rasterized footprint and must connect to the main interior. Doorways favor accessible street-facing walls, keep clear of neighboring buildings and enclosed courtyards, and reserve a passage through recessed or angled facades. Trim, furniture and stairs stay out of that passage. Small landings and steps connect the threshold to uneven outside ground. At 1:1 scale, all chunks of a building use the same foundation samples to keep floor heights aligned.

Street lighting uses steel poles, flat cantilever arms, and white light fixtures. Pedestrian streets get compact post lights; local streets use a regular row along one verge; collectors use alternating sides; wide boulevards use opposite pairs. Motorways and rural paths only receive mapped lights. Pole positions follow the complete road geometry, stay outside travel lanes and junction approaches, and remain consistent across chunk boundaries. Mapped lights take priority over generated ones. Whole fixtures are checked for ground support, water, buildings, and walking clearance before placement. Individual lamps are omitted above 1:8 scale; Distant Horizons uses the same layout at its finest detail levels. Existing generated chunks retain their previous lights.

## Cube-Net datapack generator

The single-Level Cube-Net test dimension can be generated with
[`tools/create_cube_net_datapack.py`](tools/create_cube_net_datapack.py). Its
world-setting flags and current integration boundaries are documented in
[`docs/cube-net-generator.md`](docs/cube-net-generator.md) and
[`docs/cube-net-integration-status.md`](docs/cube-net-integration-status.md).


Tellus includes code derived from Arnis.

Copyright (c) 2022-2026 Louis Erbkamm (louis-e)

Licensed under the Apache License, Version 2.0.

Source: https://github.com/louis-e/arnis

## Distant Horizons Integration

Tellus integrates with Distant Horizons (DH) 3.3 or later using API 7.1 or newer. With a compatible DH installed, Tellus can register a world-generation override for Earth and Cube-Net worlds, so distant terrain is built using Tellus data and settings instead of generic vanilla sampling.

- **Earth / Fast mode**: Tellus normally provides a custom LOD generator that samples its elevation, land-cover, climate, and water data directly to build distant terrain quickly and consistently with your world settings.
- **Earth / Detailed mode**: Tellus normally requests native chunks for far terrain, which is more accurate but significantly heavier on performance. The actual path also depends on DH's generation mode and extended-height compatibility.
- **Cube-Net**: Tellus uses native chunk generation for distant features. Its direct LOD path previously omitted roads, buildings and trees and produced gray regions. The feature-capability gate is now closed, so even `-Dtellus.dhCubeNetSeamLod=true` falls back to the chunk adapter; it does not enable a feature-complete fast renderer. DH's pre-existing-only mode skips the generation override. See the [Wangjiang findings](docs/validation/cube-net-wangjiang-acceptance-20261111/README.md).

Because Tellus worlds are Earth-scale, DH is strongly recommended and is almost essential for comfortable exploration and long-distance views.

The current integration and release workflow target the `3.3.4-tellus.1` DH fork for Fabric 1.20.1. The Tellus-specific availability extension enables managed downloads; a compatible stock DH without it uses the legacy download path and cannot be assumed to support Tellus's extended height range. See the [DH build and compatibility notes](compat/distant-horizons/README.md). The [3.3.1 integration report](docs/distant-horizons-3.3.1.md) preserves earlier fork behavior and tests, not a fresh 3.3.4 compatibility result.

## Commands

- `/tellus map`: Opens the GeoTP map UI (requires gamemaster permissions).
- `/tellus weather`: Shows local Tellus weather and time information at your current position.
- `/tellus config weather enable_realtime_time <true|false>`: Overrides the real-time time setting on the server (requires gamemaster permissions).
- `/tellus config weather enable_realtime_weather <true|false>`: Overrides the real-time weather setting on the server (requires gamemaster permissions).
- `/tellus config teleport_progress <true|false>`: Overrides the Teleport Progress setting on the server until it restarts (requires gamemaster permissions).

Cube-Net and Sphere-Face dimension setup and runtime commands are documented in the [Cube-Net guide](docs/cube-net-generator.md) and [Sphere-Face guide](docs/sphere-face-generator.md).

<details>
  <summary>Settings</summary>

These options describe the planar Earth "Customize World Generation" screen. The Cube-Net datapack uses its own [settings and CLI](docs/cube-net-generator.md) rather than inheriting this entire configuration screen.

![Tellus config screen](images/Config%20screen.png)

### World Settings
- **World Scale**: Controls the real-world meters represented by one block at the equator. Mercator's latitude distortion is accounted for automatically. Lower values create more detailed, larger worlds; higher values compress distances and features. Current limits are 1:1m to 1:1km per block.
- **Automatic Height Scaling**: Enabled by default. Applies the local Mercator latitude correction so terrain keeps the same true scale vertically and horizontally; disable it to use the configured height multiplier uniformly.
- **Increase Height**: Enables the experimental range Y=-640..10447. With Automatic Height Scaling enabled, sea level stays at Y=0, Mercator height correction is exact through about 51.3° latitude at 1:1 scale, and deep oceans compress toward 384 blocks. With it disabled, Everest reaches Y=10240, sea level moves to Y=1392, and oceans can compress toward 1520 blocks while retaining up to 512 blocks of underground terrain. Earlier Increase Height worlds use an incompatible coordinate profile. Unavailable while Sable (Create Aeronautics) is installed, because Sable stores its sub-levels outside the coordinate range this option supports; existing Increase Height worlds will not load until Sable is removed.
- **Terrestrial Height Scale**: Additional multiplier for elevation above sea level, applied after the automatic Mercator latitude correction. Higher values produce taller mountains and landforms.
- **Oceanic Height Scale**: Additional multiplier for elevation below sea level, applied after the automatic Mercator latitude correction. Higher values deepen oceans and trenches.
- **Height Offset**: Shifts all terrain up or down by a fixed number of blocks. Use this to raise or lower the entire world.
- **Max Altitude**: Upper world limit in blocks. Set to Automatic to let Tellus compute a safe cap based on your scale settings.
- **Min Altitude**: Lower world limit in blocks. Set to Automatic to let Tellus compute a safe floor based on your scale settings.
- **Teleport Progress**: On by default, also in worlds created before the setting existed. When you teleport with the GeoTP map, a chat message says the destination is being prepared and a progress bar shows at the top of the screen until you arrive. The bar is an estimate, because Tellus cannot tell in advance how much terrain data a destination needs.
- **Water**: Uses Overture Maps `subtype=ocean` surface polygons as the sole ocean and coastline authority. Physical sea and ocean labels do not generate water. Rivers and lakes retain their own Overture feature kinds, and ocean floors use OpenWaters bathymetry with a corrective coastal safety ramp.

### OpenStreetMap Features
- **Roads / Buildings**: Enable mapped roads and building generation.
- **Climate-Based Built-up Terrain**: Uses the Köppen-resolved biome surface for urban land-cover areas rather than the default gravel or stone.

### Ecological Settings
- **Random Biomes**: Configure the available biome choices and random biome density.
- **Custom Trees**: Uses data-driven tree shapes and canopy heights. Disable it to use Minecraft's default trees.
- **Huge Red Mushrooms**: Allows huge red mushrooms in new terrain.
- **Tree Density / Aquatic Vegetation**: These two future controls remain locked in the configuration UI.

### Geological Settings
The cave and underground generation system is still work in progress, so expect changes here.
- **Cave Generation**: Projects modern Overworld cave density throughout the configured terrain shell, with supplemental tunnels and ravines.
- **Ore Distribution**: Generates mineable ores and raw ore blocks independently from decorative host-rock patches.
- **Geological Stone Patches**: Optionally generates buried granite, diorite, andesite, and tuff patches. This is disabled by default.
- **Lava Pools**: Enables underground lava pools.
- **Underground Depth**: Controls how far the terrain shell, caves, ores, cave biomes, and underground structures extend below the local surface.

Tellus reads the live `minecraft:overworld` noise settings, so compatible data packs and mods that replace the Overworld density router can influence its modern cave field. Mods that add biome-registered custom carvers are not currently supported by the Tellus surface-relative carver runner.

Worlds created with earlier 0.8.1 builds keep their already-generated chunks unchanged. Newly generated chunks use the corrected full-depth underground rules, so underground seams may be visible at old chunk borders.

### Structure Settings
This section lets you toggle vanilla structures and world features on or off, such as villages, temples, monuments, ruins, and underground features like Deep Dark and amethyst geodes. Some inherited switches refer to structures not registered in stock Minecraft 1.20.1 (for example, trial chambers). A switch does not add a missing structure set or establish gameplay acceptance. Explorer maps from chests and cartographers are left out, because finding their targets would load real-world terrain for tens of kilometres on the server thread and freeze the game; shipwreck and ocean ruin treasure maps are unchanged. For Cube-Net-specific rules and evidence see [structure parity](docs/cube-net-structure-parity.md).


### Real-Time Settings
- **Real-Time Time**: Syncs the in-game day/night cycle to real-world time based on your in-game location, so sunrise and sunset match that location's local clock.
- **Real-Time Weather**: Pulls live weather conditions for your location and mirrors them in-game (rain, thunder, or snow) instead of Minecraft's default weather rolls.
- **Historical Snow Coverage** (work in progress): Intended to track recent temperature and snowfall data. The Earth configuration UI currently keeps this control disabled.
- **Lake Freezing**: On by default, also in worlds created before the setting existed. Mapped lakes, ponds and reservoirs freeze from the shore inward when the real-world air temperature is at or below 0 °C and the last three days averaged at or below 0 °C. Their ice melts back to water when it is above 0 °C and the last three days averaged above 0 °C; in between, a lake keeps its ice or open water. Rivers, streams, canals and the sea never freeze. It uses the Open-Meteo temperature that Tellus reads even when Real-Time Weather is off. Turn it off and no water freezes in Tellus worlds; ice that has already formed stays until light melts it, as in vanilla.

### Compatibility Settings
- **Distant Horizons Render Mode**: For planar Earth worlds, Fast normally uses Tellus's direct LOD generator; Detailed requests native chunk generation at greater cost. Cube-Net instead uses the native-chunk adapter regardless of a direct request until direct feature parity is established (see [Distant Horizons integration](#distant-horizons-integration)).
- **Coming Soon**: Additional compatibility options are work in progress and currently unavailable.

### Cache
- **OSM data**: Cached map, road, and water tiles used by Tellus map and OSM features. Deleting will force re-downloads as needed.
- **ESA WorldCover land cover**: Official 10 m categorical COG pixels and internal overview levels, fetched and cached by compressed byte range for biome and vegetation lookups.
- **ETH canopy height**: On-demand 10 m canopy-height tiles used to keep procedural tree dimensions at a real-world 1:1 vertical scale.
- **Koppen climate**: Cached climate raster used for biome climate classification.
- **Mapterhorn terrain**: Cached elevation and source-coverage tiles used for terrain height sampling.
- **OpenWaters bathymetry**: Cached bathymetry tiles used for ocean and underwater terrain.
- **NOAA OISST v2.1**: Cached sea-surface temperature and sea-ice blocks used for ocean climate.
- **Preloaded terrain**: Terrain areas prepared with Preload Terrain. Deleting removes them; preload the area again to restore fast generation.
- **Macrostrat geology**: Cached geologic map tiles that give rock faces their local rock.
- **Total**: Combined size of all Tellus caches (read-only).
- **Delete cache / Delete all cache**: Removes cached data to free disk space; data will be re-downloaded or rebuilt as needed.
</details>

<details>
  <summary>Data Sources</summary>

### ESA WorldCover land cover
- ESA WorldCover 2021 v200 is sampled at its native approximately 10 m resolution for close terrain. Its built-in 20–640 m COG overviews are selected for larger world scales and LOD requests.
- Tellus requests only the compressed TIFF blocks needed for the explored area and stores them in a bounded local cache; it does not download complete 3° source files.
- The decoded memory cache defaults to 64 MiB and the compressed disk cache to 512 MiB. Override them with `tellus.worldcover.memoryCacheMb` and `tellus.worldcover.diskCacheMb`; mirrors can use `tellus.worldcover.baseUrl`.
- © ESA WorldCover project 2021 / Contains modified Copernicus Sentinel data (2021) processed by ESA WorldCover consortium.
- ESA WorldCover license: CC BY 4.0.
- Overture Maps base-theme land cover remains an availability and out-of-coverage fallback. © Overture Maps Foundation; base-theme license: ODbL.
- https://esa-worldcover.org/en/data-access
- https://docs.overturemaps.org/attribution/
- In-game processing: the primary COG is fetched with HTTP byte ranges and sampled directly; Overture fallback vectors use PMTiles byte ranges and a compact raster cache.

### ETH Global Canopy Height 2020
- The active Minecraft 1.20.1 Fabric target uses the 10 m global canopy-top-height product by Lang et al. for procedural tree dimensions when Custom Trees is enabled.
- Only official ArcGIS Living Atlas LERC tiles intersecting explored terrain are requested. Native level 13 remains in use through common full-detail scales such as 1:30; coarser overview levels are selected for larger preview/LOD requests.
- Tree height remains one block per metre regardless of the horizontal world scale. ESA tree cover gates placement, while the ESA + Köppen + RESOLVE biome result selects the growth form and Minecraft log/leaf palette.
- Newly generated custom trees and bushes use vanilla leaf decay: leaves stay while supported by nearby logs, including branches, and decay after that support is removed. Foliage without a valid support path is omitted during generation.
- Existing chunks keep any persistent leaves generated by older builds. These are not automatically converted because they cannot be reliably distinguished from player-placed leaves; changing the Custom Trees setting does not repair existing foliage.
- RESOLVE biome, realm, ecoregion ID, and ecoregion name select regional growth forms without changing the global dataset. In addition to the calibrated coast-redwood mix, tropical pine-oak forests use open high pine crowns with broadleaf companions; Mediterranean regions use sclerophyll woodland forms; Australasian woodland uses sparse eucalypt crowns and multi-stemmed mallee where named by RESOLVE; and the Icelandic/Scandinavian birch ecoregions use low, wind-shaped birch instead of spruce.
- Distant Horizons reuses the full-detail nine-block tree anchors, regional profile, ETH-derived height, crown dimensions, and material palette. This keeps distant canopies stable when their full chunks load while retaining a cheaper column representation for LOD generation.
- Raw tile storage is bounded to 256 MiB by default and decoded memory storage to 64 tiles. Override them with `tellus.canopyHeight.diskCacheMiB` and `tellus.canopyHeight.memoryTiles`.
- The official service is the default; a compatible mirror can later be selected with `tellus.canopyHeight.serviceUrl` without changing tree-generation code.
- Dataset: Lang, N., Schindler, K., and Wegner, J. D. (2022), ETH_GlobalCanopyHeight_10m_2020_version1, ETH Zurich. License: CC BY 4.0.
- https://doi.org/10.3929/ethz-b-000609802
- https://www.arcgis.com/home/item.html?id=2a3dfb00c2c6425f85bd70da420d58eb

### Overture Maps water
- Overture Maps base-theme water features provide inland-water geometry and definitive `subtype=ocean` coastline polygons. Physical labels (`subtype=physical`, including named seas, oceans, and bays) are excluded because their polygons can cover islands; waterfall point markers remain available for terrain protection.
- Ocean classification does not use Mapterhorn elevation, land-mask state, or an elevation-at-or-below-zero heuristic.
- Complete empty vector tiles are valid dry coverage. Pending or failed coverage is kept non-cacheable so temporary source failures cannot become permanent dry seams.
- https://docs.overturemaps.org/attribution/

### Koppen-Geiger climate classification
- Source: Beck, H.E., Zimmermann, N.E., McVicar, T.R., et al. (2018).
- Present and future Koppen-Geiger climate classification maps at 1-km resolution (Scientific Data).
- License: CC BY 4.0
- https://creativecommons.org/licenses/by/4.0/
- Publication DOI:
- https://doi.org/10.1038/sdata.2018.214
- In-game processing: reprojected and resampled to match the world grid, cached for fast lookup.

### GLiM rock classes
- Steep faces, bare mountain ground and the mountain body under them use the local rock class of the Global Lithological Map (GLiM): granite, limestone, basalt, sandstone, schist and the rest of its 16 classes. Before this, steep faces turned to deepslate everywhere.
- Source: OpenLandMap lithology class map at 250 m (Hengl, 2018), derived from the USGS global ecological land units and GLiM (Hartmann and Moosdorf, 2012).
- https://doi.org/10.5281/zenodo.1464846
- License: CC BY-SA 4.0 for the bundled derived lookup only.
- In-game processing: bundled as a 60-arc-second (about 1.85 km) lookup, so it needs no network access; a smooth warp bends the cell borders. Layered rock is cut into beds along real height, so a bed sits at the same real height at every world scale. Beds thinner than one block are left out, so coarse scales show one rock per slope. Sediment in deserts uses red-bed colours.
- Newly generated chunks use the new rock. Existing chunks keep their deepslate faces, so seams can show at old chunk borders.

### Macrostrat geologic maps
- Where a local, state or national geologic map exists, rock faces use its map unit instead of the GLiM class: the Grand Canyon shows its formations in order, the Lauterbrunnen cliffs their Jurassic limestone. Coverage is best in the United States, Canada, Switzerland, Spain, Great Britain and New Zealand; elsewhere, including the Himalaya, the Andes, Norway and Japan, GLiM fills in.
- Source: Macrostrat, which merges more than 800 published geologic maps. Peters, S.E., Husson, J.M., and Czaplewski, J. (2018), "Macrostrat: a platform for geological data integration and deep-time Earth crust research", Geochemistry, Geophysics, Geosystems, 19.
- https://macrostrat.org/
- License: CC BY 4.0. Each map unit comes from a source map listed by Macrostrat at https://macrostrat.org/maps.
- In-game processing: `carto` vector tiles are fetched only when a rock face first needs them, at a zoom chosen from the world scale (zoom 14 at 1:1, zoom 12 at 1:30, zoom 7 at 1:1000), cached on disk and read into a grid of map units. Each unit's rock, colour and "Minor" words choose its strata blocks, and a unit of two rocks interbeds them. Continental and world maps, buried-basement maps, loose cover such as alluvium or till, ice and water fall back to GLiM, as do scales coarser than about 1:1200 and far LODs.
- Set `tellus.macrostrat.enabled=false` to use GLiM only. Newly generated chunks use the map rock; chunks generated while Macrostrat was unreachable keep GLiM rock.

### Mapterhorn terrain DEM
- Source: Mapterhorn global terrain tiles.
- Website: https://mapterhorn.com/
- In-game processing: sampled as Terrarium elevation tiles, with zoom selected from player scale and cached locally for reuse.

### OpenWaters Seascape bathymetry
- Source: OpenWaters Seascape bathymetry raster DEM tiles.
- Project: https://github.com/openwatersio/seascape
- Tiles: https://tiles.openwaters.io/seascape/
- License: CC BY 4.0 for the published tile compilation.
- In-game processing: Overture `subtype=ocean` surface polygons define ocean membership independently of either elevation source. OpenWaters Terrarium pixels are bilinearly sampled at a zoom selected for the requested world/LOD resolution. Negative elevations are scaled by the oceanic height scale; zero or positive samples remain ocean and are clamped to a one-block minimum depth. Deterministic fallback bathymetry is used only when OpenWaters is unavailable.
- Coastal safety: naturally shallow OpenWaters profiles are preserved. Abrupt, invalid, or missing profiles receive a smooth one-block-to-raw-depth ramp over 512 blocks by default. Configure it with `tellus.water.oceanFloorTransitionBlocks` (`0..2048`); DH inherits this unless `tellus.dhWaterOceanFloorTransitionBlocks` is supplied. The 512-block Overture coastline macro-tile cache defaults to 32 entries and can be set with `tellus.oceanCoastCacheTiles` (`4..256`).
- DH renders the raw profiled ocean floor by default so deep-water variation remains continuous. Legacy logarithmic depth compression is opt-in through `tellus.dhWaterOceanDepthCompressionEnabled=true` and no longer uses a fixed maximum-depth plateau.
- When raw bathymetry is deeper than the dimension permits, Tellus now fits it monotonically into the available vertical range instead of clamping every sample to the same bottom Y. Ocean floors reserve eight solid support blocks above the world minimum, configurable with `tellus.water.oceanFloorSupportBlocks` (`2..32`).
- Compatibility: the serialized `ocean_shoreline_blend` setting is retained but is a no-op for oceans. River/lake shoreline blending is unchanged.

### Open-Meteo (weather)
- Weather data provided by Open-Meteo.com.
- https://open-meteo.com/
- License: CC BY 4.0
- https://creativecommons.org/licenses/by/4.0/
- Credit: "Weather data by Open-Meteo.com".
- https://doi.org/10.5281/ZENODO.7970649
</details>
