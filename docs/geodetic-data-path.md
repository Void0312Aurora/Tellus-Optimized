# Geodetic data path

The spherical world kernel owns the spherical Minecraft geometry. Direct
geodetic data queries accept a `SphereWorldModel.GeoPoint` with latitude,
longitude, and elevation; they do not require conversion to a projected
Minecraft block coordinate.

`TellusElevationSource` now exposes geodetic overloads for terrain and resolved
terrain sampling. They select a source zoom from the physical metres-per-block
scale, then pass the point directly to `WebMercatorTileMath`. Web Mercator is
used only to address the Mapterhorn/OpenWaters raster services. Tile pixels are
bilinearly sampled across tile boundaries, wrapping the x index at the
antimeridian. Blocking, local-cache-only, and memory-only lookups share this
sampling logic and preserve the existing provider fallback decisions. Missing
or unsupported samples remain unavailable (`NaN`), rather than becoming sea
level.

`TellusLandCoverSource` has matching geodetic entry points for the categorical
WorldCover/Overture path. Its visual transition noise uses a continuous
three-dimensional Earth-centred field derived from the geodetic point. This
avoids a longitude seam and retains variation in both surface directions at
the equator; it does not use the legacy `EarthProjection` block conversion.

`TellusOsmBuildingSource`, `TellusOsmRoadSource`, and `TellusOsmWaterSource`
accept `GeodeticBounds`. Date-line-crossing bounds split into two source-query
windows; returned geometry and metadata stay in their original geodetic form.
The readers reuse their existing tile caches and query modes. Road centerlines
and road-area overlays have separate geodetic queries in
`TellusOsmRoadSource` (`roadsForGeoAreaWithStatus` and
`roadAreasForGeoAreaWithStatus`).

`SphereChunkSampler` joins the geometry and readers. One terrain request samples
the 256 block centers of one addressed chunk through its chart's truncated map.
Vector queries use a conservative spherical cap around that chunk. The shared
source factory is `TellusWorldgenSources.sphericalSampler(model)`; no world-wide
pre-generation is required.

The block-coordinate overloads remain the compatibility path for the
`tellus:earth` generator. They still use `EarthProjection`, so existing worlds
are not silently switched to spherical coordinates. The Fabric 1.20.1
[Sphere-Face prototype](sphere-face-generator.md) calls the sampler through
`SphereFaceChunkGenerator` and materializes terrain blocks and heightmaps.
It remains terrain-only, with bounded six-dimension player routing rather
than seamless spherical physics/rendering. The separate
[Cube-Net generator](cube-net-generator.md) uses the shared spherical sources
with its own hydrology, feature, canonical-owner and apron paths. Its
`CubeNetInlandWaterResolver` deliberately adapts geographic points to the
existing Earth-grid water solver; that compatibility adapter does not change
spherical coordinate ownership.

`TellusLandMaskSource` also accepts geodetic points. Sea-level water requires
known ocean membership rather than inferring it from cover class 80 or a
bathymetry sample. Unknown masks and unresolved inland water levels do not
invent an ocean surface.

The normalized elevation cache is not used by geodetic overloads. Its key space
is currently projected block coordinates; enabling it for spherical points
would alias distinct locations. A later cache-key migration must use a face,
chart, or canonical latitude/longitude key before that optimization is enabled
on the new path. The projected downsample grid is also excluded; geodetic
samples select the source zoom directly instead.

Spherical geometry is valid at the poles, but the current Web-Mercator DEM and
OSM services cover only approximately +/-85.05 degrees latitude. WorldCover
has its own narrower coverage limits. Clipping a source query never makes its
unsupported portion complete; new polar datasets are still needed for actual
global content.

## Validation

The sole current Fabric 1.20.1 target can be verified with the real Minecraft
APIs:

```sh
./gradlew :mc1201:check
```

The following counts are from the earlier terrain-prototype experiment, not
a result from the current checkout. Its Fabric 1.20.1 build completed with 619 passing tests and
two skips in the default test JVM, plus five passing tests and one skip in the
parallel-fill JVM: 624 passed, three skipped, 627 total, and zero failures.
Two skips select the opposite executor configuration; the third is the opt-in
official WorldCover HTTP-range test.

The focused tests cover five geographical coordinates, scale=1 agreement with
the legacy interior DEM interpolation, date-line interpolation and vector
queries, bathymetry/fallback selection, polar missing-data status, chunk query
envelopes at face edges, sub-metre chart round trips, and continuous cover noise.
Raster and vector fixtures are synthetic cached data, and the chunk field is
analytic. These tests verify coordinate/data behavior, not real scenery quality
or gameplay. The face generator adds tests against real Minecraft `ProtoChunk`
blocks and a separate real DEM server smoke test. Other Minecraft targets,
cross-face movement, and global curvature rendering were outside that
data-path experiment. See the generator guides for their separate runtime evidence.
