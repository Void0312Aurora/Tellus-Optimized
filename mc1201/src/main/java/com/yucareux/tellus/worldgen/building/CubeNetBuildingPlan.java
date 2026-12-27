package com.yucareux.tellus.worldgen.building;

import com.yucareux.tellus.world.data.osm.OsmBuildingFeature;
import com.yucareux.tellus.world.data.osm.OsmBuildingKind;
import com.yucareux.tellus.world.data.osm.RoadFeature;
import com.yucareux.tellus.world.data.osm.RoadMode;
import com.yucareux.tellus.worldgen.global.CubeNetFeatureProjector;
import com.yucareux.tellus.worldgen.global.CubeNetFeatureRasterizer;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.IntBinaryOperator;

/**
 * Whole-building plan in canonical face U/V cells, shared by all chunks and
 * apron copies of that building. The rasterizer's native coverage is the only
 * footprint authority; EarthProjection is never an intermediate grid.
 * No static cache retains worlds or caller-supplied geographic neighborhoods.
 */
public final class CubeNetBuildingPlan {
   public static final int MAX_PLAN_AREA = 65_536;
   public static final int NEIGHBOR_PADDING = BuildingEntranceLayout.APPROACH_LENGTH + 2;
   private final BuildingBlueprint blueprint;
   private final BuildingFloorPlan floorPlan;
   private final Bounds bounds;
   private final Mask footprint;
   private final Fallback fallback;

   private CubeNetBuildingPlan(BuildingBlueprint blueprint, Mask footprint, Fallback fallback) {
      this.blueprint = blueprint;
      this.floorPlan = BuildingFloorPlan.create(blueprint, footprint::at);
      this.bounds = new Bounds(blueprint.minWorldX(), blueprint.maxWorldX(), blueprint.minWorldZ(), blueprint.maxWorldZ());
      this.footprint = footprint;
      this.fallback = fallback;
   }

   /**
    * Vertex-only eligibility check before any blocking neighborhood query.
    * True means potentially plannable; an empty raster is still detected by
    * create. This method allocates no footprint and constructs no floor plan.
    */
   public static boolean needsNeighborhood(SphereWorldModel model, CubeNetLayout layout,
      OsmBuildingFeature feature, CubeNetLayout.Face face, BuildingProfile profile) {
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(layout, "layout");
      Objects.requireNonNull(feature, "feature");
      Objects.requireNonNull(face, "face");
      Objects.requireNonNull(profile, "profile");
      if (model.config().faceBlocks() != layout.faceSize()) throw new IllegalArgumentException("model/layout face size mismatch");
      return initialFallback(bounds(model, layout, feature, face), feature, profile) == Fallback.NONE;
   }

   private static Fallback initialFallback(Geometry geometry, OsmBuildingFeature feature, BuildingProfile profile) {
      return geometry.crossFace() ? Fallback.CROSS_FACE
         : !profile.interiorsEnabled() || exteriorCategory(profile.category()) ? Fallback.EXTERIOR_PROFILE
         : feature.minHeightMeters() > 0 ? Fallback.ELEVATED
         : geometry.bounds().area() > MAX_PLAN_AREA ? Fallback.AREA_LIMIT : Fallback.NONE;
   }

   /** All inputs are for the whole building, including complete geographic road/neighbor lists. */
   public static CubeNetBuildingPlan create(
      SphereWorldModel model, CubeNetLayout layout, String groupId, OsmBuildingFeature feature,
      CubeNetLayout.Face face, BuildingProfile profile, long worldSeed,
      int baseY, int floorY, int roofBaseY, int topY,
      List<RoadFeature> roads, List<OsmBuildingFeature> neighbors
   ) {
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(layout, "layout");
      Objects.requireNonNull(groupId, "groupId");
      Objects.requireNonNull(feature, "feature");
      Objects.requireNonNull(face, "face");
      Objects.requireNonNull(profile, "profile");
      if (model.config().faceBlocks() != layout.faceSize()) throw new IllegalArgumentException("model/layout face size mismatch");
      Geometry geometry = bounds(model, layout, feature, face);
      Bounds bounds = geometry.bounds();
      Fallback fallback = initialFallback(geometry, feature, profile);
      Mask footprint = Mask.empty();
      BuildingEntranceLayout.Placement entrance = null;
      if (fallback == Fallback.NONE) {
         List<CubeNetFeatureRasterizer.FaceCell> cells = CubeNetFeatureRasterizer.buildingCells(model, layout,
            feature, face, bounds.minX(), bounds.minZ(), bounds.maxX(), bounds.maxZ());
         if (cells.isEmpty()) {
            fallback = Fallback.EMPTY_FOOTPRINT;
         } else {
            bounds = occupiedBounds(cells);
            footprint = new Mask(bounds);
            for (var cell : cells) footprint.set(cell.x(), cell.z());
            Mask blocked = new Mask(bounds.expand(NEIGHBOR_PADDING));
            for (OsmBuildingFeature neighbor : neighbors == null ? List.<OsmBuildingFeature>of() : neighbors) {
               if (neighbor.featureId() == feature.featureId() || neighbor.minHeightMeters() > 0) continue;
               if (neighbor.hasParts() && feature.buildingId() != null && feature.buildingId().equals(neighbor.buildingId())) continue;
               for (var cell : CubeNetFeatureRasterizer.buildingCells(model, layout, neighbor, face,
                  Math.max(0, blocked.bounds.minX()), Math.max(0, blocked.bounds.minZ()),
                  Math.min(layout.faceSize() - 1, blocked.bounds.maxX()), Math.min(layout.faceSize() - 1, blocked.bounds.maxZ()))) {
                  blocked.set(cell.x(), cell.z());
               }
            }
            entrance = BuildingEntranceLayout.chooseProjected(bounds.minX(), bounds.maxX(), bounds.minZ(), bounds.maxZ(),
               footprint::at, projectedRoads(model, layout, face, roads),
               (x, z) -> x < 0 || z < 0 || x >= layout.faceSize() || z >= layout.faceSize() || blockedNear(blocked, x, z));
         }
      }
      BuildingBlueprint blueprint = TellusBuildingBlueprints.createInGrid(groupId, feature, profile, worldSeed,
         baseY, floorY, roofBaseY, topY, bounds.minX(), bounds.maxX(), bounds.minZ(), bounds.maxZ(), entrance);
      return new CubeNetBuildingPlan(blueprint, footprint, fallback);
   }

   public static OptionalInt sampleFoundationHeight(
      SphereWorldModel model,
      CubeNetLayout layout,
      OsmBuildingFeature building,
      List<OsmBuildingFeature> candidateFeatures,
      IntBinaryOperator planarSurfaceY
   ) {
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(layout, "layout");
      Objects.requireNonNull(building, "building");
      Objects.requireNonNull(planarSurfaceY, "planarSurfaceY");
      if (model.config().faceBlocks() != layout.faceSize()) throw new IllegalArgumentException("model/layout face size mismatch");
      List<OsmBuildingFeature> refs = resolveFoundationReferenceFeatures(building, candidateFeatures);
      double minLat = Double.POSITIVE_INFINITY, maxLat = Double.NEGATIVE_INFINITY;
      double minLon = Double.POSITIVE_INFINITY, maxLon = Double.NEGATIVE_INFINITY;
      for (OsmBuildingFeature ref : refs) {
         minLat = Math.min(minLat, ref.minLat());
         maxLat = Math.max(maxLat, ref.maxLat());
         minLon = Math.min(minLon, ref.minLon());
         maxLon = Math.max(maxLon, ref.maxLon());
      }
      List<Integer> samples = new ArrayList<>();
      Set<Long> seenPlanarCells = new HashSet<>();
      for (int row = 0; row < 4; row++) {
         double lat = minLat + (maxLat - minLat) * (row + 0.5) / 4.0;
         for (int col = 0; col < 4; col++) {
            double lon = minLon + (maxLon - minLon) * (col + 0.5) / 4.0;
            if (anyContainsLonLat(refs, lon, lat)) {
               sampleProjectedPlanarCell(model, layout, lat, lon, seenPlanarCells, samples, planarSurfaceY);
            }
         }
      }
      if (samples.isEmpty()) {
         for (OsmBuildingFeature ref : refs) {
            int points = ref.pointCount(0);
            for (int i = 0; i < points; i++) {
               sampleProjectedPlanarCell(model, layout, ref.latAt(0, i), ref.lonAt(0, i),
                  seenPlanarCells, samples, planarSurfaceY);
            }
         }
      }
      if (samples.isEmpty()) {
         sampleProjectedPlanarCell(model, layout, building.centroidLat(), building.centroidLon(),
            seenPlanarCells, samples, planarSurfaceY);
      }
      if (samples.isEmpty()) {
         return OptionalInt.empty();
      }
      samples.sort(Integer::compare);
      return OptionalInt.of(samples.get(samples.size() / 2));
   }

   public static List<OsmBuildingFeature> resolveFoundationReferenceFeatures(
      OsmBuildingFeature building,
      List<OsmBuildingFeature> candidateFeatures
   ) {
      Objects.requireNonNull(building, "building");
      String buildingId = building.buildingId();
      if (building.kind() != OsmBuildingKind.PART || buildingId == null || buildingId.isBlank()) {
         return List.of(building);
      }
      List<OsmBuildingFeature> group = new ArrayList<>();
      group.add(building);
      if (candidateFeatures != null) {
         for (OsmBuildingFeature candidate : candidateFeatures) {
            if (candidate != null && buildingId.equals(candidate.buildingId())) {
               group.add(candidate);
            }
         }
      }
      List<OsmBuildingFeature> unique = deduplicateSorted(group);
      OsmBuildingFeature footprint = null;
      List<OsmBuildingFeature> groundParts = new ArrayList<>();
      List<OsmBuildingFeature> allParts = new ArrayList<>();
      for (OsmBuildingFeature member : unique) {
         if (member.kind() == OsmBuildingKind.FOOTPRINT) {
            if (footprint == null || member.featureId() < footprint.featureId()) {
               footprint = member;
            }
         } else if (member.kind() == OsmBuildingKind.PART) {
            allParts.add(member);
            if (member.minHeightMeters() <= 0.0) {
               groundParts.add(member);
            }
         }
      }
      if (footprint != null) {
         return List.of(footprint);
      }
      if (!groundParts.isEmpty()) {
         return List.copyOf(groundParts);
      }
      return allParts.isEmpty() ? List.of(building) : List.copyOf(allParts);
   }

   public static List<OsmBuildingFeature> mergeUniqueBuildings(
      List<OsmBuildingFeature> primary,
      List<OsmBuildingFeature> secondary
   ) {
      List<OsmBuildingFeature> combined = new ArrayList<>();
      if (primary != null) {
         for (OsmBuildingFeature feature : primary) {
            if (feature != null) combined.add(feature);
         }
      }
      if (secondary != null) {
         for (OsmBuildingFeature feature : secondary) {
            if (feature != null) combined.add(feature);
         }
      }
      return deduplicateSorted(combined);
   }

   public static int compareBuildingIdentity(OsmBuildingFeature a, OsmBuildingFeature b) {
      if (a == b) return 0;
      int cmp = Long.compare(a.featureId(), b.featureId());
      if (cmp != 0) return cmp;
      cmp = Comparator.<String>nullsFirst(String::compareTo).compare(a.buildingId(), b.buildingId());
      if (cmp != 0) return cmp;
      cmp = Double.compare(a.minHeightMeters(), b.minHeightMeters());
      if (cmp != 0) return cmp;
      cmp = Double.compare(a.heightMeters(), b.heightMeters());
      if (cmp != 0) return cmp;
      cmp = Double.compare(a.minLat(), b.minLat());
      if (cmp != 0) return cmp;
      cmp = Double.compare(a.maxLat(), b.maxLat());
      if (cmp != 0) return cmp;
      cmp = Double.compare(a.minLon(), b.minLon());
      if (cmp != 0) return cmp;
      cmp = Double.compare(a.maxLon(), b.maxLon());
      if (cmp != 0) return cmp;
      cmp = Double.compare(a.centroidLat(), b.centroidLat());
      if (cmp != 0) return cmp;
      cmp = Double.compare(a.centroidLon(), b.centroidLon());
      if (cmp != 0) return cmp;
      cmp = Integer.compare(a.partCount(), b.partCount());
      if (cmp != 0) return cmp;
      for (int part = 0; part < a.partCount(); part++) {
         cmp = Integer.compare(a.pointCount(part), b.pointCount(part));
         if (cmp != 0) return cmp;
         for (int i = 0; i < a.pointCount(part); i++) {
            cmp = Double.compare(a.latAt(part, i), b.latAt(part, i));
            if (cmp != 0) return cmp;
            cmp = Double.compare(a.lonAt(part, i), b.lonAt(part, i));
            if (cmp != 0) return cmp;
         }
      }
      return 0;
   }

   private static List<OsmBuildingFeature> deduplicateSorted(List<OsmBuildingFeature> input) {
      if (input.isEmpty()) return List.of();
      List<OsmBuildingFeature> sorted = new ArrayList<>(input);
      sorted.sort((a, b) -> {
         int cmp = Integer.compare(a.kind().ordinal(), b.kind().ordinal());
         return cmp != 0 ? cmp : compareBuildingIdentity(a, b);
      });
      List<OsmBuildingFeature> unique = new ArrayList<>(sorted.size());
      OsmBuildingFeature prev = null;
      for (OsmBuildingFeature current : sorted) {
         if (prev == null || current.kind() != prev.kind() || compareBuildingIdentity(prev, current) != 0) {
            unique.add(current);
            prev = current;
         }
      }
      return List.copyOf(unique);
   }

   private static boolean anyContainsLonLat(List<OsmBuildingFeature> features, double lon, double lat) {
      for (OsmBuildingFeature feature : features) {
         if (feature.containsLonLat(lon, lat)) return true;
      }
      return false;
   }

   private static void sampleProjectedPlanarCell(
      SphereWorldModel model,
      CubeNetLayout layout,
      double lat,
      double lon,
      Set<Long> seenPlanarCells,
      List<Integer> samples,
      IntBinaryOperator planarSurfaceY
   ) {
      var projected = CubeNetFeatureProjector.project(model, layout, lat, lon).orElse(null);
      if (projected == null) return;
      int planarX = (int)Math.floor(projected.planarX());
      int planarZ = (int)Math.floor(projected.planarZ());
      long key = ((long)planarX << 32) ^ (planarZ & 0xffffffffL);
      if (seenPlanarCells.add(key)) {
         samples.add(planarSurfaceY.applyAsInt(planarX, planarZ));
      }
   }

   public BuildingBlueprint blueprint() { return this.blueprint; }
   public BuildingFloorPlan floorPlan() { return this.floorPlan; }
   public Bounds bounds() { return this.bounds; }
   public boolean occupied(int u, int v) { return this.footprint.at(u, v); }
   public Fallback fallback() { return this.fallback; }

   public enum Fallback { NONE, EXTERIOR_PROFILE, ELEVATED, AREA_LIMIT, EMPTY_FOOTPRINT, CROSS_FACE }

   /** Inclusive native face-cell bounds, not planar global or Earth coordinates. */
   public record Bounds(int minX, int maxX, int minZ, int maxZ) {
      public Bounds {
         if (minX > maxX || minZ > maxZ) throw new IllegalArgumentException("empty native bounds");
      }
      public long area() { return ((long)maxX - minX + 1) * ((long)maxZ - minZ + 1); }
      public Bounds expand(int margin) { return new Bounds(minX - margin, maxX + margin, minZ - margin, maxZ + margin); }
   }

   private static boolean exteriorCategory(BuildingProfile.BuildingCategory category) {
      return category == BuildingProfile.BuildingCategory.GARAGE || category == BuildingProfile.BuildingCategory.SHED
         || category == BuildingProfile.BuildingCategory.GREENHOUSE;
   }

   private static Geometry bounds(SphereWorldModel model, CubeNetLayout layout, OsmBuildingFeature feature, CubeNetLayout.Face face) {
      double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
      double minZ = Double.POSITIVE_INFINITY, maxZ = Double.NEGATIVE_INFINITY;
      boolean crossFace = false;
      for (int ring = 0; ring < feature.partCount(); ring++) for (int i = 0; i < feature.pointCount(ring); i++) {
         var point = CubeNetFeatureProjector.project(model, layout, feature.latAt(ring, i), feature.lonAt(ring, i))
            .orElseThrow(() -> new IllegalArgumentException("invalid native building vertex"));
         if (point.face() != face.index()) { crossFace = true; continue; }
         minX = Math.min(minX, point.faceX()); maxX = Math.max(maxX, point.faceX());
         minZ = Math.min(minZ, point.faceZ()); maxZ = Math.max(maxZ, point.faceZ());
      }
      // Cross-face geometries have no whole-building rectangular chart here.
      // Keep explicit exterior-only semantics rather than selecting an entrance
      // into an incomplete fragment or scanning an entire Earth-sized face.
      if (crossFace) return new Geometry(new Bounds(0, layout.faceSize() - 1, 0, layout.faceSize() - 1), true);
      if (!Double.isFinite(minX)) return new Geometry(new Bounds(0, 0, 0, 0), false);
      return new Geometry(new Bounds(Math.max(0, (int)Math.floor(minX) - 1),
         Math.min(layout.faceSize() - 1, (int)Math.ceil(maxX) + 1),
         Math.max(0, (int)Math.floor(minZ) - 1), Math.min(layout.faceSize() - 1, (int)Math.ceil(maxZ) + 1)), false);
   }

   private static Bounds occupiedBounds(List<CubeNetFeatureRasterizer.FaceCell> cells) {
      int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
      for (var cell : cells) {
         minX = Math.min(minX, cell.x()); maxX = Math.max(maxX, cell.x());
         minZ = Math.min(minZ, cell.z()); maxZ = Math.max(maxZ, cell.z());
      }
      return new Bounds(minX, maxX, minZ, maxZ);
   }

   private static boolean blockedNear(Mask blocked, int x, int z) {
      for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) if (blocked.at(x + dx, z + dz)) return true;
      return false;
   }

   private static List<BuildingEntranceLayout.GridSegment> projectedRoads(
      SphereWorldModel model, CubeNetLayout layout, CubeNetLayout.Face face, List<RoadFeature> roads
   ) {
      List<BuildingEntranceLayout.GridSegment> segments = new ArrayList<>();
      for (RoadFeature road : roads == null ? List.<RoadFeature>of() : roads) {
         if (road.mode() != RoadMode.NORMAL) continue;
         for (int i = 1; i < road.pointCount(); i++) {
            double lat1 = road.latAt(i - 1), lon1 = road.lonAt(i - 1), deltaLat = road.latAt(i) - lat1;
            double deltaLon = Math.IEEEremainder(road.lonAt(i) - lon1, 360.0);
            int steps = Math.max(8, Math.min(128, (int)Math.ceil(Math.max(Math.abs(deltaLat), Math.abs(deltaLon)) * 2)));
            var previous = CubeNetFeatureProjector.project(model, layout, lat1, lon1).orElse(null);
            for (int step = 1; step <= steps; step++) {
               double t = (double)step / steps;
               var current = CubeNetFeatureProjector.project(model, layout, lat1 + deltaLat * t, lon1 + deltaLon * t).orElse(null);
               if (previous != null && current != null && previous.face() == face.index() && current.face() == face.index()) {
                  segments.add(new BuildingEntranceLayout.GridSegment(previous.faceX(), previous.faceZ(), current.faceX(), current.faceZ()));
               }
               previous = current;
            }
         }
      }
      return List.copyOf(segments);
   }

   private record Geometry(Bounds bounds, boolean crossFace) { }

   private static final class Mask {
      private final Bounds bounds;
      private final int width;
      private final boolean[] cells;
      private Mask(Bounds bounds) {
         this.bounds = bounds;
         this.width = bounds.maxX() - bounds.minX() + 1;
         this.cells = new boolean[Math.toIntExact(bounds.area())];
      }
      private Mask() { this.bounds = new Bounds(0, 0, 0, 0); this.width = 1; this.cells = new boolean[0]; }
      static Mask empty() { return new Mask(); }
      boolean at(int x, int z) {
         if (cells.length == 0 || x < bounds.minX() || x > bounds.maxX() || z < bounds.minZ() || z > bounds.maxZ()) return false;
         return cells[(z - bounds.minZ()) * width + x - bounds.minX()];
      }
      void set(int x, int z) {
         if (x >= bounds.minX() && x <= bounds.maxX() && z >= bounds.minZ() && z <= bounds.maxZ()) {
            cells[(z - bounds.minZ()) * width + x - bounds.minX()] = true;
         }
      }
   }
}
