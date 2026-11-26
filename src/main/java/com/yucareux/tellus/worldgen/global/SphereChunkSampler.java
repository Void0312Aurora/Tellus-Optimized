package com.yucareux.tellus.worldgen.global;

import com.yucareux.tellus.world.data.cover.TellusLandCoverSource;
import com.yucareux.tellus.world.data.elevation.TellusElevationSource;
import com.yucareux.tellus.world.data.geology.Lithology;
import com.yucareux.tellus.world.data.geology.MapUnit;
import com.yucareux.tellus.world.data.geology.SphericalGeologySource;
import com.yucareux.tellus.world.data.mask.TellusLandMaskSource;
import com.yucareux.tellus.world.data.geo.GeodeticBounds;
import com.yucareux.tellus.world.data.osm.OsmQueryMode;
import com.yucareux.tellus.world.data.osm.TellusOsmBuildingSource;
import com.yucareux.tellus.world.data.osm.TellusOsmRoadSource;
import com.yucareux.tellus.world.data.osm.TellusOsmWaterSource;
import com.yucareux.tellus.worldgen.GeodeticOceanAuthority;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Demand-driven spherical chunk data sampling, before Minecraft block filling.
 * No projected Minecraft coordinates enter the external data readers.
 */
public final class SphereChunkSampler {
   private final SphereWorldModel model;
   private final PointSampler sampler;

   public SphereChunkSampler(SphereWorldModel model, PointSampler sampler) {
      this.model = Objects.requireNonNull(model, "model");
      this.sampler = Objects.requireNonNull(sampler, "sampler");
   }

   public static SphereChunkSampler fromSources(
      SphereWorldModel model, TellusElevationSource elevation, TellusLandCoverSource cover
   ) {
      return fromSources(model, elevation, cover, null);
   }

   public static SphereChunkSampler fromSources(
      SphereWorldModel model, TellusElevationSource elevation, TellusLandCoverSource cover, TellusLandMaskSource landMask
   ) {
      return fromSources(model, elevation, cover, landMask, null);
   }

   public static SphereChunkSampler fromSources(
      SphereWorldModel model,
      TellusElevationSource elevation,
      TellusLandCoverSource cover,
      TellusLandMaskSource landMask,
      SphericalGeologySource geology
   ) {
      Objects.requireNonNull(elevation, "elevation");
      Objects.requireNonNull(cover, "cover");
      return new SphereChunkSampler(model, (point, resolutionMeters) -> {
         int coverClass = cover.sampleCoverClass(point, model.config().worldScale(), resolutionMeters);
         var mask = landMask == null ? TellusLandMaskSource.LandMaskSample.unknown()
            : landMask.sampleLandMask(point, model.config().worldScale());
         boolean ocean = mask.known() && !mask.land() && (coverClass == 0 || coverClass == 80);
         TellusElevationSource.ResolvedElevationSample sample = elevation.sampleResolvedPreviewElevationMeters(
            point, model.config().worldScale(), ocean || (!mask.known() && coverClass == 80), resolutionMeters
         );
         // Neither cover=80 nor a bathymetry sample proves ocean membership.
         double waterSurface = ocean && !sample.mapterhornLandOverride()
            && sample.elevationMeters() < 0.0 ? 0.0 : Double.NaN;
         SurfaceData.GeologyData geologyData = geology == null ? null
            : SurfaceData.GeologyData.from(geology.sample(point, model.config().worldScale(), resolutionMeters));
         return new SurfaceData(sample.elevationMeters(), coverClass, waterSurface,
            ocean && Double.isFinite(waterSurface) ? SurfaceData.WaterKind.OCEAN : SurfaceData.WaterKind.NONE,
            geologyData);
      });
   }

   public static SphereChunkSampler fromSources(
      SphereWorldModel model,
      TellusElevationSource elevation,
      TellusLandCoverSource cover,
      TellusLandMaskSource landMask,
      SphericalGeologySource geology,
      GeodeticOceanAuthority oceanAuthority
   ) {
      return fromSourcesWithOceanAuthority(model, elevation, cover, landMask, geology, oceanAuthority);
   }

   /**
    * Builds the geographic sampler with an optional geodetic ocean authority.
    * The authority is queried before the legacy mask/DEM decision; UNKNOWN
    * preserves that decision exactly.
    */
   public static SphereChunkSampler fromSourcesWithOceanAuthority(
      SphereWorldModel model,
      TellusElevationSource elevation,
      TellusLandCoverSource cover,
      TellusLandMaskSource landMask,
      SphericalGeologySource geology,
      GeodeticOceanAuthority oceanAuthority
   ) {
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(elevation, "elevation");
      Objects.requireNonNull(cover, "cover");
      return new SphereChunkSampler(model, (point, resolutionMeters) -> {
         int coverClass = cover.sampleCoverClass(point, model.config().worldScale(), resolutionMeters);
         var mask = landMask == null ? TellusLandMaskSource.LandMaskSample.unknown()
            : landMask.sampleLandMask(point, model.config().worldScale());
         GeodeticOceanAuthority.Classification authority = GeodeticOceanAuthority.Classification.UNKNOWN;
         if (oceanAuthority != null) {
            try {
               authority = Objects.requireNonNullElse(
                  oceanAuthority.classify(point, model.config().worldScale(), resolutionMeters),
                  GeodeticOceanAuthority.Classification.UNKNOWN);
            } catch (RuntimeException unavailable) {
               // An authority failure is equivalent to an unresolved cache miss.
               authority = GeodeticOceanAuthority.Classification.UNKNOWN;
            }
         }
         boolean ocean = isOceanAuthorityResult(authority, mask, coverClass);
         TellusElevationSource.ResolvedElevationSample sample = elevation.sampleResolvedPreviewElevationMeters(
            point, model.config().worldScale(), ocean || (!mask.known() && coverClass == 80), resolutionMeters
         );
         // Neither cover=80 nor a bathymetry sample proves ocean membership.
         double waterSurface = ocean && !sample.mapterhornLandOverride()
            && sample.elevationMeters() < 0.0 ? 0.0 : Double.NaN;
         SurfaceData.GeologyData geologyData = geology == null ? null
            : SurfaceData.GeologyData.from(geology.sample(point, model.config().worldScale(), resolutionMeters));
         return new SurfaceData(sample.elevationMeters(), coverClass, waterSurface,
            ocean && Double.isFinite(waterSurface) ? SurfaceData.WaterKind.OCEAN : SurfaceData.WaterKind.NONE,
            geologyData);
      });
   }

   public static boolean isOceanAuthorityResult(
      GeodeticOceanAuthority.Classification authority,
      TellusLandMaskSource.LandMaskSample landMask,
      int coverClass
   ) {
      Objects.requireNonNull(authority, "authority");
      boolean fallbackOcean = landMask != null && landMask.known() && !landMask.land()
         && (coverClass == 0 || coverClass == 80);
      return authority == GeodeticOceanAuthority.Classification.OCEAN
         || authority == GeodeticOceanAuthority.Classification.UNKNOWN && fallbackOcean;
   }

   /** Samples exactly 16 by 16 block centers, in z-major order. */
   public TerrainGrid sampleTerrain(SphereWorldModel.SphereChunkAddress address) {
      var chart = this.model.prepareChart(this.model.chartForChunk(address));
      List<Column> columns = new ArrayList<>(256);
      for (int z = 0; z < 16; z++) {
         for (int x = 0; x < 16; x++) {
            SphereWorldModel.GeoPoint point = this.model.surfacePoint(chart, new SphereWorldModel.SphereBlockAddress(
               address.face(), address.blockX() + x, address.blockZ() + z
            ));
            SurfaceData data = Objects.requireNonNull(
               this.sampler.sample(point, this.model.config().worldScale()), "surfaceData"
            );
            columns.add(new Column(new SphereWorldModel.SphereBlockAddress(
               address.face(), address.blockX() + x, address.blockZ() + z), point, data));
         }
      }
      return new TerrainGrid(address, columns);
   }

   public SurfaceData samplePoint(SphereWorldModel.GeoPoint point) {
      return this.samplePoint(point, this.model.config().worldScale());
   }

   /** A distant LOD cell may use a coarser source resolution than a native block. */
   public SurfaceData samplePoint(SphereWorldModel.GeoPoint point, double resolutionMeters) {
      if (!(resolutionMeters > 0.0) || !Double.isFinite(resolutionMeters)) {
         throw new IllegalArgumentException("resolutionMeters");
      }
      return Objects.requireNonNull(this.sampler.sample(Objects.requireNonNull(point, "point"),
         resolutionMeters), "surfaceData");
   }

   /**
    * Conservative spherical cap covering this chunk and its feature margin.
    * The active face mapping has a bounded local derivative; Manhattan
    * distance from the center to a corner is 16 block units.
    */
   public GeodeticBounds featureBounds(SphereWorldModel.SphereChunkAddress address, double marginMeters) {
      return featureBounds(this.model,address,marginMeters);
   }

   /** Same exact query envelope, available for admission before any source enumerates tiles. */
   public static GeodeticBounds featureBounds(SphereWorldModel model, SphereWorldModel.SphereChunkAddress address, double marginMeters) {
      model.chartForChunk(address);
      if (!(marginMeters >= 0.0) || !Double.isFinite(marginMeters)) {
         throw new IllegalArgumentException("marginMeters must be finite and non-negative");
      }
      return GeodeticBounds.around(
         model.exactSurfacePoint(address), 32.0 * model.nominalBlockScaleMeters() + marginMeters
      );
   }

   /** Fetches vector geometry in geodetic form for the Cube-Net feature rasterizer. */
   public FeatureData sampleFeatures(
      SphereWorldModel.SphereChunkAddress address, double marginMeters, OsmQueryMode mode,
      TellusOsmBuildingSource buildings, TellusOsmRoadSource roads, TellusOsmWaterSource water
   ) {
      GeodeticBounds bounds = this.featureBounds(address, marginMeters);
      return new FeatureData(
         buildings.buildingsForGeoAreaWithStatus(bounds, mode),
         roads.roadsForGeoAreaWithStatus(bounds, mode),
         water.waterForGeoAreaWithStatus(bounds, this.model.config().worldScale(), mode),
         roads.roadAreasForGeoAreaWithStatus(bounds, mode)
      );
   }

   @FunctionalInterface
   public interface PointSampler {
      SurfaceData sample(SphereWorldModel.GeoPoint point, double resolutionMeters);
   }

   public record SurfaceData(
      double elevationMeters,
      int coverClass,
      double waterSurfaceMeters,
      WaterKind waterKind,
      GeologyData geology,
      com.yucareux.tellus.worldgen.TerrainSlopePolicy.Neighbourhood neighbourhood,
      Integer groundTopOverride
   ) {
      /** Legacy raw-source constructor: no integer ground-top adjustment. */
      public SurfaceData(double elevationMeters, int coverClass, double waterSurfaceMeters,
         WaterKind waterKind, GeologyData geology,
         com.yucareux.tellus.worldgen.TerrainSlopePolicy.Neighbourhood neighbourhood) {
         this(elevationMeters, coverClass, waterSurfaceMeters, waterKind, geology, neighbourhood, null);
      }
      public SurfaceData(double elevationMeters, int coverClass) {
         this(elevationMeters, coverClass, Double.NaN, WaterKind.NONE, null,
            com.yucareux.tellus.worldgen.TerrainSlopePolicy.Neighbourhood.MISSING);
      }
      public SurfaceData(double elevationMeters, int coverClass, double waterSurfaceMeters) {
         this(elevationMeters, coverClass, waterSurfaceMeters,
            Double.isFinite(waterSurfaceMeters) ? WaterKind.OCEAN : WaterKind.NONE, null,
            com.yucareux.tellus.worldgen.TerrainSlopePolicy.Neighbourhood.MISSING);
      }
      public SurfaceData(double elevationMeters, int coverClass, double waterSurfaceMeters, WaterKind waterKind) {
         this(elevationMeters, coverClass, waterSurfaceMeters, waterKind, null,
            com.yucareux.tellus.worldgen.TerrainSlopePolicy.Neighbourhood.MISSING);
      }
      public SurfaceData(double elevationMeters, int coverClass, double waterSurfaceMeters,
         WaterKind waterKind, GeologyData geology) {
         this(elevationMeters, coverClass, waterSurfaceMeters, waterKind, geology,
            com.yucareux.tellus.worldgen.TerrainSlopePolicy.Neighbourhood.MISSING);
      }
      public SurfaceData {
         Objects.requireNonNull(waterKind, "waterKind");
         Objects.requireNonNull(neighbourhood, "neighbourhood");
         if (!Double.isNaN(waterSurfaceMeters)
            && (!Double.isFinite(waterSurfaceMeters) || !Double.isFinite(elevationMeters)
               || waterSurfaceMeters < elevationMeters)) {
            throw new IllegalArgumentException("water surface requires finite terrain at or below it");
         }
      }
      /** Final solid ground-top block Y; raw elevation/water metadata stays unchanged. */
      public SurfaceData withGroundTopY(int groundTopY) {
         return new SurfaceData(this.elevationMeters, this.coverClass, this.waterSurfaceMeters,
            this.waterKind, this.geology, this.neighbourhood, groundTopY);
      }
      public SurfaceData withNeighbourhood(
         com.yucareux.tellus.worldgen.TerrainSlopePolicy.Neighbourhood value
      ) {
         return new SurfaceData(this.elevationMeters, this.coverClass, this.waterSurfaceMeters,
            this.waterKind, this.geology, Objects.requireNonNull(value, "neighbourhood"), this.groundTopOverride);
      }
      public SurfaceData withElevation(double value) {
         return new SurfaceData(value, this.coverClass, this.waterSurfaceMeters,
            this.waterKind, this.geology, this.neighbourhood, this.groundTopOverride);
      }
      /** Returns this column as dry terrain while retaining its land-cover and geology metadata. */
      public SurfaceData withoutWater() {
         return new SurfaceData(this.elevationMeters, this.coverClass, Double.NaN,
            WaterKind.NONE, this.geology, this.neighbourhood, this.groundTopOverride);
      }
      public boolean elevationAvailable() { return Double.isFinite(this.elevationMeters); }
      public boolean waterAvailable() { return Double.isFinite(this.waterSurfaceMeters); }
      public boolean oceanWater() { return this.waterAvailable() && this.waterKind == WaterKind.OCEAN; }
      public boolean inlandWater() { return this.waterAvailable() && this.waterKind == WaterKind.INLAND; }

      public record GeologyData(Lithology lithology, MapUnit mapUnit) {
         public GeologyData {
            Objects.requireNonNull(lithology, "lithology");
         }

         static GeologyData from(SphericalGeologySource.Sample sample) {
            return sample == null || !sample.available() ? null : new GeologyData(sample.lithology(), sample.mapUnit());
         }
      }

      public enum WaterKind {
         NONE,
         OCEAN,
         INLAND
      }
   }

   public record Column(SphereWorldModel.SphereBlockAddress address,
      SphereWorldModel.GeoPoint point, SurfaceData data) {
      public Column {
         Objects.requireNonNull(address, "address");
         Objects.requireNonNull(point, "point");
         Objects.requireNonNull(data, "data");
      }

      public SphereColumnContext context() {
         return new SphereColumnContext(this.address, this.point, this.data);
      }

      public Column withData(SurfaceData value) {
         return new Column(this.address, this.point, Objects.requireNonNull(value, "data"));
      }
   }

   public record TerrainGrid(SphereWorldModel.SphereChunkAddress address, List<Column> columns) {
      public TerrainGrid {
         Objects.requireNonNull(address, "address");
         columns = List.copyOf(columns);
         if (columns.size() != 256) throw new IllegalArgumentException("a terrain grid needs exactly 256 columns");
      }
      public Column column(int x, int z) {
         if (x < 0 || x >= 16 || z < 0 || z >= 16) throw new IndexOutOfBoundsException();
         return this.columns.get(z * 16 + x);
      }
   }

   public record FeatureData(
      TellusOsmBuildingSource.BuildingQueryResult buildings,
      TellusOsmRoadSource.RoadQueryResult roads,
      TellusOsmWaterSource.WaterQueryResult water,
      TellusOsmRoadSource.RoadAreaQueryResult roadAreas
   ) {
      public FeatureData(
         TellusOsmBuildingSource.BuildingQueryResult buildings,
         TellusOsmRoadSource.RoadQueryResult roads,
         TellusOsmWaterSource.WaterQueryResult water
      ) {
         this(buildings, roads, water, new TellusOsmRoadSource.RoadAreaQueryResult(List.of(), false));
      }
   }
}
