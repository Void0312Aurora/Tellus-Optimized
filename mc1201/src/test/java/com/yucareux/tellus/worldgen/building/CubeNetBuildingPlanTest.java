package com.yucareux.tellus.worldgen.building;

import com.yucareux.tellus.world.data.osm.OsmBuildingFeature;
import com.yucareux.tellus.world.data.osm.OsmBuildingKind;
import com.yucareux.tellus.world.data.osm.OsmBuildingMetadata;
import com.yucareux.tellus.world.data.osm.RoadClass;
import com.yucareux.tellus.world.data.osm.RoadFeature;
import com.yucareux.tellus.world.data.osm.RoadMode;
import com.yucareux.tellus.worldgen.global.CubeNetFeatureProjector;
import com.yucareux.tellus.worldgen.global.CubeNetFeatureRasterizer;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CubeNetBuildingPlanTest {
   private static final SphereWorldModel MODEL = SphereWorldModel.forWorldScale(1.0);
   private static final CubeNetLayout LAYOUT = CubeNetLayout.standard(MODEL.config().faceBlocks());
   private static final int U = LAYOUT.faceSize() / 2 + 64;
   private static final int V = LAYOUT.faceSize() / 2 + 48;
   private static final BuildingProfile HOUSE = new BuildingProfile(BuildingProfile.Archetype.HOUSE,
      BuildingProfile.RoofProfile.GABLED_X, BuildingProfile.ClimateFamily.TEMPERATE, 2, 4, true, 0, 3, 0, 0, 4);

   @Test
   void wholeNativeMaskMatchesAuthoritativeRasterizerOnAllSixRotatedFaces() {
      for (var face : CubeNetLayout.Face.values()) {
         var feature = building(face, 1, false, 0, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25));
         var plan = create(face, feature, HOUSE, List.of(), List.of());
         assertEquals(CubeNetBuildingPlan.Fallback.NONE, plan.fallback(), face.name());
         var bounds = plan.bounds();
         Set<Long> expected = new HashSet<>();
         for (var cell : CubeNetFeatureRasterizer.buildingCells(MODEL, LAYOUT, feature, face,
            U - 3, V - 3, U + 32, V + 28)) expected.add(key(cell.x(), cell.z()));
         assertFalse(expected.isEmpty());
         int actualCount = 0;
         for (int z = V - 3; z <= V + 28; z++) for (int x = U - 3; x <= U + 32; x++) {
            assertEquals(expected.contains(key(x, z)), plan.occupied(x, z), face + " native " + x + "," + z);
            if (plan.occupied(x, z)) {
               actualCount++;
               assertTrue(x >= bounds.minX() && x <= bounds.maxX() && z >= bounds.minZ() && z <= bounds.maxZ());
               assertTrue(plan.floorPlan().boundaryDistanceAt(x, z) >= 0);
            }
         }
         assertEquals(expected.size(), actualCount);
         assertEquals(bounds.minX(), plan.blueprint().minWorldX());
         assertEquals(bounds.maxZ(), plan.blueprint().maxWorldZ());
      }
   }

   @Test
   void twoStoreyHouseHasAnActualNativeEntranceAndCompleteStairwell() {
      var face = CubeNetLayout.Face.POS_Z;
      var feature = building(face, 2, false, 0, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25));
      var plan = create(face, feature, HOUSE, List.of(), List.of());
      var bp = plan.blueprint();
      assertEquals(1, bp.entranceWidth());
      assertTrue(plan.occupied(bp.entranceWorldX(), bp.entranceWorldZ()));
      assertTrue(plan.floorPlan().isEntrancePassage(bp.entranceWorldX(), bp.entranceWorldZ()));
      var stairs = plan.floorPlan().stairs();
      assertNotNull(stairs);
      for (int z = stairs.minZ(); z <= stairs.minZ() + HOUSE.storeyHeightBlocks() + 2; z++) {
         for (int x = stairs.minX(); x <= stairs.minX() + HOUSE.storeyHeightBlocks() + 2; x++) {
            if (stairs.contains(x, z)) {
               assertTrue(plan.occupied(x, z));
               assertTrue(plan.floorPlan().boundaryDistanceAt(x, z) > 0);
            }
         }
      }
      assertFalse(plan.floorPlan().floor(0).rooms().isEmpty());
   }

   @Test
   void normalRoadInNativePositiveVSelectsASouthFacingEntrance() {
      for (var face : new CubeNetLayout.Face[]{CubeNetLayout.Face.POS_Z, CubeNetLayout.Face.POS_X}) {
         var feature = building(face, 3, false, 0, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25));
         var road = road(face, 1, RoadMode.NORMAL, U - 10, V + 33, U + 40, V + 33);
         var plan = create(face, feature, HOUSE, List.of(road), List.of());
         assertEquals(Direction.SOUTH, plan.blueprint().entranceFacing());
         assertEquals(plan.bounds().maxZ(), plan.blueprint().entranceWorldZ());
      }
   }

   @Test
   void completeNativeNeighborMaskPreventsABlockedStreetSideEntrance() {
      var face = CubeNetLayout.Face.POS_Z;
      var feature = building(face, 4, false, 0, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25));
      var road = road(face, 1, RoadMode.NORMAL, U - 10, V + 33, U + 40, V + 33);
      var neighbor = building(face, 5, false, 0, rectangle(U - 10.25, V + 25.25, U + 40.25, V + 32.25));
      var plan = create(face, feature, HOUSE, List.of(road), List.of(neighbor));
      var bp = plan.blueprint();
      assertEquals(1, bp.entranceWidth());
      assertNotEquals(Direction.SOUTH, bp.entranceFacing());
      Set<Long> blocked = new HashSet<>();
      for (var cell : CubeNetFeatureRasterizer.buildingCells(MODEL, LAYOUT, neighbor, face,
         U - 20, V - 10, U + 50, V + 50)) {
         for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++) blocked.add(key(cell.x() + dx, cell.z() + dz));
      }
      for (int step = 1; step <= BuildingEntranceLayout.APPROACH_LENGTH; step++) {
         assertFalse(blocked.contains(key(bp.entranceWorldX() + bp.entranceFacing().getStepX() * step,
            bp.entranceWorldZ() + bp.entranceFacing().getStepZ() * step)));
      }
   }

   @Test
   void courtyardHoleAndDoorwayUseOneNativeRasterWithoutAnInteriorCourtyardExit() {
      var face = CubeNetLayout.Face.NEG_Z;
      var feature = building(face, 6, false, 0,
         rectangle(U + 0.25, V + 0.25, U + 44.25, V + 40.25),
         rectangle(U + 15.25, V + 14.25, U + 29.25, V + 26.25));
      var plan = create(face, feature, HOUSE, List.of(), List.of());
      assertFalse(plan.occupied(U + 22, V + 20));
      assertEquals(-1, plan.floorPlan().boundaryDistanceAt(U + 22, V + 20));
      var bp = plan.blueprint();
      assertEquals(1, bp.entranceWidth());
      assertTrue(bp.entranceWorldX() == plan.bounds().minX() || bp.entranceWorldX() == plan.bounds().maxX()
         || bp.entranceWorldZ() == plan.bounds().minZ() || bp.entranceWorldZ() == plan.bounds().maxZ());
   }

   @Test
   void repeatedPlansUseCompleteCurrentNeighborhoodInsteadOfAStaticMixedWorldCache() {
      var face = CubeNetLayout.Face.POS_Z;
      var feature = building(face, 7, false, 0, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25));
      var south = road(face, 11, RoadMode.NORMAL, U - 10, V + 33, U + 40, V + 33);
      var north = road(face, 12, RoadMode.NORMAL, U - 10, V - 9, U + 40, V - 9);
      var a = create(face, feature, HOUSE, List.of(south), List.of());
      var b = create(face, feature, HOUSE, List.of(north), List.of());
      var again = create(face, feature, HOUSE, List.of(south), List.of());
      assertEquals(Direction.SOUTH, a.blueprint().entranceFacing());
      assertEquals(Direction.NORTH, b.blueprint().entranceFacing());
      assertEquals(a.blueprint(), again.blueprint());
      assertEquals(a.floorPlan().stairs(), again.floorPlan().stairs());
   }

   @Test
   void bridgeAndTunnelCenterlinesDoNotActAsGroundLevelEntrances() {
      var face = CubeNetLayout.Face.POS_X;
      var feature = building(face, 8, false, 0, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25));
      var expected = create(face, feature, HOUSE, List.of(), List.of());
      var elevatedRoads = List.of(road(face, 1, RoadMode.BRIDGE, U - 10, V + 33, U + 40, V + 33),
         road(face, 2, RoadMode.TUNNEL, U - 10, V - 9, U + 40, V - 9));
      assertEquals(expected.blueprint(), create(face, feature, HOUSE, elevatedRoads, List.of()).blueprint());
   }

   @Test
   void exteriorOnlyProfileRetainsItsOriginalNoInteriorChoice() {
      var face = CubeNetLayout.Face.POS_Z;
      var feature = building(face, 9, false, 0, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25));
      var profile = new BuildingProfile(HOUSE.archetype(), HOUSE.roofProfile(), HOUSE.climateFamily(), 2, 4, false, 0, 3, 0, 0, 4);
      var plan = create(face, feature, profile, List.of(), List.of());
      assertEquals(CubeNetBuildingPlan.Fallback.EXTERIOR_PROFILE, plan.fallback());
      assertFalse(plan.blueprint().interiorsEnabled());
      assertEquals(0, plan.blueprint().entranceWidth());
      assertNull(plan.floorPlan().stairs());
   }

   @Test
   void suspendedPartsRemainExteriorOnlyWithoutAGroundDoor() {
      var face = CubeNetLayout.Face.POS_Z;
      var feature = building(face, 10, false, 6, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25));
      var plan = create(face, feature, HOUSE, List.of(), List.of());
      assertEquals(CubeNetBuildingPlan.Fallback.ELEVATED, plan.fallback());
      assertEquals(0, plan.blueprint().entranceWidth());
      assertNull(plan.floorPlan().stairs());
      assertEquals(-1, plan.floorPlan().boundaryDistanceAt(U + 14, V + 12));
   }

   @Test
   void overAreaBuildingsHaveAnExplicitBoundedExteriorFallback() {
      var face = CubeNetLayout.Face.POS_Z;
      var feature = building(face, 11, false, 0, rectangle(U + 0.25, V + 0.25, U + 1024.25, V + 1024.25));
      var plan = create(face, feature, HOUSE, List.of(), List.of());
      assertEquals(CubeNetBuildingPlan.Fallback.AREA_LIMIT, plan.fallback());
      assertTrue(plan.bounds().area() > CubeNetBuildingPlan.MAX_PLAN_AREA);
      assertEquals(0, plan.blueprint().entranceWidth());
      assertNull(plan.floorPlan().stairs());
      assertFalse(plan.occupied(U + 100, V + 100));
   }

   @Test
   void crossFaceBuildingsHaveAnExplicitNonScanningExteriorFallback() {
      var face = CubeNetLayout.Face.POS_Z;
      int edge = LAYOUT.faceSize();
      var feature = building(face, 12, false, 0, rectangle(edge - 12.25, V + 0.25, edge + 12.25, V + 24.25));
      var plan = create(face, feature, HOUSE, List.of(), List.of());
      assertEquals(CubeNetBuildingPlan.Fallback.CROSS_FACE, plan.fallback());
      assertEquals(0, plan.blueprint().entranceWidth());
      assertNull(plan.floorPlan().stairs());
   }

   @Test
   void subCellFootprintIsExplicitlyEmptyInsteadOfCreatingAFloatingDoor() {
      var face = CubeNetLayout.Face.POS_Z;
      var feature = building(face, 13, false, 0, rectangle(U + 0.25, V + 0.25, U + 0.45, V + 0.45));
      var plan = create(face, feature, HOUSE, List.of(), List.of());
      assertEquals(CubeNetBuildingPlan.Fallback.EMPTY_FOOTPRINT, plan.fallback());
      assertEquals(0, plan.blueprint().entranceWidth());
   }

   @Test
   void additiveBlueprintGridApiPreservesLegacySeedStyleAndHeightBehavior() {
      var face = CubeNetLayout.Face.POS_Z;
      var feature = building(face, 14, false, 0, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25));
      var legacy = TellusBuildingBlueprints.createExterior("building-14", feature, HOUSE, 17, 80, 81, 89, 92, 1.0);
      var grid = TellusBuildingBlueprints.createInGrid("building-14", feature, HOUSE, 17, 80, 81, 89, 92,
         legacy.minWorldX(), legacy.maxWorldX(), legacy.minWorldZ(), legacy.maxWorldZ(), null);
      assertEquals(legacy, grid);
   }

   @Test
   void projectedEntranceApiRejectsOverlargeWorkBeforeCallingTheFootprint() {
      assertNull(BuildingEntranceLayout.chooseProjected(0, 100_000, 0, 100_000,
         (x, z) -> { throw new AssertionError("overlarge grid was sampled"); }, List.of(), (x, z) -> false));
   }

   @Test
   void mismatchedServerModelAndLayoutAreRejected() {
      var face = CubeNetLayout.Face.POS_Z;
      var feature = building(face, 15, false, 0, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25));
      assertThrows(IllegalArgumentException.class, () -> CubeNetBuildingPlan.create(MODEL, CubeNetLayout.standard(256),
         "building-15", feature, face, HOUSE, 17, 80, 81, 89, 92, List.of(), List.of()));
   }

   @Test
   void neighborhoodEligibilityAcceptsOrdinaryNativeBuildingsOnAllFaces() {
      for (var face : CubeNetLayout.Face.values()) {
         var feature = building(face, 20, false, 0, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25));
         assertTrue(CubeNetBuildingPlan.needsNeighborhood(MODEL, LAYOUT, feature, face, HOUSE));
         assertEquals(CubeNetBuildingPlan.Fallback.NONE, create(face, feature, HOUSE, List.of(), List.of()).fallback());
      }
   }

   @Test
   void neighborhoodEligibilityRejectsEveryKnownInitialFallbackWithoutChangingFactoryResults() {
      var face = CubeNetLayout.Face.POS_Z;
      var normal = building(face, 21, false, 0, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25));
      var disabled = new BuildingProfile(HOUSE.archetype(), HOUSE.roofProfile(), HOUSE.climateFamily(), 2, 4, false, 0, 3, 0, 0, 4);
      assertNoNeighborhood(normal, face, disabled, CubeNetBuildingPlan.Fallback.EXTERIOR_PROFILE);
      for (var category : new BuildingProfile.BuildingCategory[]{BuildingProfile.BuildingCategory.GARAGE,
         BuildingProfile.BuildingCategory.SHED, BuildingProfile.BuildingCategory.GREENHOUSE}) {
         var exterior = new BuildingProfile(HOUSE.archetype(), category, HOUSE.roofProfile(), HOUSE.climateFamily(),
            2, 4, true, 0, 3, 0, 0, 4);
         assertNoNeighborhood(normal, face, exterior, CubeNetBuildingPlan.Fallback.EXTERIOR_PROFILE);
      }
      assertNoNeighborhood(building(face, 22, false, 6, rectangle(U + 0.25, V + 0.25, U + 28.25, V + 24.25)),
         face, HOUSE, CubeNetBuildingPlan.Fallback.ELEVATED);
      assertNoNeighborhood(building(face, 23, false, 0, rectangle(U + 0.25, V + 0.25, U + 1024.25, V + 1024.25)),
         face, HOUSE, CubeNetBuildingPlan.Fallback.AREA_LIMIT);
      int edge = LAYOUT.faceSize();
      assertNoNeighborhood(building(face, 24, false, 0, rectangle(edge - 12.25, V + 0.25, edge + 12.25, V + 24.25)),
         face, HOUSE, CubeNetBuildingPlan.Fallback.CROSS_FACE);
   }

   @Test
   void neighborhoodEligibilityIsConservativeBeforeRasterEmptinessIsKnown() {
      var face = CubeNetLayout.Face.POS_Z;
      var tiny = building(face, 25, false, 0, rectangle(U + 0.25, V + 0.25, U + 0.45, V + 0.45));
      assertTrue(CubeNetBuildingPlan.needsNeighborhood(MODEL, LAYOUT, tiny, face, HOUSE));
      assertEquals(CubeNetBuildingPlan.Fallback.EMPTY_FOOTPRINT, create(face, tiny, HOUSE, List.of(), List.of()).fallback());
      assertThrows(IllegalArgumentException.class,
         () -> CubeNetBuildingPlan.needsNeighborhood(MODEL, CubeNetLayout.standard(256), tiny, face, HOUSE));
   }

   @Test
   void foundationSamplingUsesFourByFourMedianInsteadOfCentroidOutlier() {
      var face = CubeNetLayout.Face.POS_Z;
      var feature = building(face, 30, false, 0, rectangle(U + 0.25, V + 0.25, U + 24.25, V + 24.25));
      var centroid = CubeNetFeatureProjector.project(MODEL, LAYOUT, feature.centroidLat(), feature.centroidLon()).orElseThrow();
      int centroidPlanarX = (int)Math.floor(centroid.planarX());
      int centroidPlanarZ = (int)Math.floor(centroid.planarZ());
      var origin = LAYOUT.toPlanar(new CubeNetLayout.FacePoint(face, U + 0.5, V + 0.5));
      int baseX = (int)Math.floor(origin.x());

      OptionalInt sampled = CubeNetBuildingPlan.sampleFoundationHeight(MODEL, LAYOUT, feature, List.of(), (px, pz) -> {
         if (px == centroidPlanarX && pz == centroidPlanarZ) return 200;
         return 80 + Math.max(0, (px - baseX) / 4);
      });
      assertTrue(sampled.isPresent());
      assertTrue(sampled.getAsInt() >= 80 && sampled.getAsInt() <= 86,
         "expected 4x4 interior median on slope instead of centroid outlier 200, got " + sampled.getAsInt());
   }

   @Test
   void multiPartFoundationSamplingMatchesParentFootprintAndOmitsParentConsistently() {
      var face = CubeNetLayout.Face.POS_Z;
      String group = "shared-campus-block";
      var parent = buildingWithKind(face, OsmBuildingKind.FOOTPRINT, 100, group, true, 0,
         rectangle(U + 0.25, V + 0.25, U + 32.25, V + 24.25));
      var groundLeft = buildingWithKind(face, OsmBuildingKind.PART, 101, group, false, 0,
         rectangle(U + 0.25, V + 0.25, U + 16.25, V + 24.25));
      var groundRight = buildingWithKind(face, OsmBuildingKind.PART, 102, group, false, 0,
         rectangle(U + 16.25, V + 0.25, U + 32.25, V + 24.25));
      var elevatedBridge = buildingWithKind(face, OsmBuildingKind.PART, 103, group, false, 6.4,
         rectangle(U + 24.25, V + 8.25, U + 32.25, V + 16.25));

      var origin = LAYOUT.toPlanar(new CubeNetLayout.FacePoint(face, U + 0.5, V + 0.5));
      int baseX = (int)Math.floor(origin.x());
      java.util.function.IntBinaryOperator slope = (px, pz) -> 80 + Math.max(0, px - baseX);

      // With parent FOOTPRINT present: all parts match parent foundation height regardless of order.
      List<OsmBuildingFeature> withParent = List.of(elevatedBridge, groundRight, parent, groundLeft);
      List<OsmBuildingFeature> withParentRev = List.of(groundLeft, parent, groundRight, elevatedBridge);
      int parentHeight = CubeNetBuildingPlan.sampleFoundationHeight(MODEL, LAYOUT, parent, List.of(), slope).orElseThrow();
      assertEquals(parentHeight, CubeNetBuildingPlan.sampleFoundationHeight(MODEL, LAYOUT, groundLeft, withParent, slope).orElseThrow());
      assertEquals(parentHeight, CubeNetBuildingPlan.sampleFoundationHeight(MODEL, LAYOUT, elevatedBridge, withParent, slope).orElseThrow());
      assertEquals(parentHeight, CubeNetBuildingPlan.sampleFoundationHeight(MODEL, LAYOUT, elevatedBridge, withParentRev, slope).orElseThrow());

      // With parent FOOTPRINT omitted: ground-contact parts form the shared reference group (elevated excluded).
      List<OsmBuildingFeature> withoutParent = List.of(elevatedBridge, groundRight, groundLeft);
      List<OsmBuildingFeature> withoutParentRev = List.of(groundLeft, groundRight, elevatedBridge);
      int expectedGroundGroup = CubeNetBuildingPlan.sampleFoundationHeight(MODEL, LAYOUT, groundLeft, withoutParent, slope).orElseThrow();
      assertEquals(expectedGroundGroup, CubeNetBuildingPlan.sampleFoundationHeight(MODEL, LAYOUT, groundRight, withoutParentRev, slope).orElseThrow());
      assertEquals(expectedGroundGroup, CubeNetBuildingPlan.sampleFoundationHeight(MODEL, LAYOUT, elevatedBridge, withoutParent, slope).orElseThrow());
      assertEquals(expectedGroundGroup, CubeNetBuildingPlan.sampleFoundationHeight(MODEL, LAYOUT, elevatedBridge, withoutParentRev, slope).orElseThrow());

      // When all parts are elevated: union of all parts is used deterministically.
      var elevatedLeft = buildingWithKind(face, OsmBuildingKind.PART, 201, "all-elevated", false, 4.0,
         rectangle(U + 0.25, V + 0.25, U + 12.25, V + 12.25));
      var elevatedRight = buildingWithKind(face, OsmBuildingKind.PART, 202, "all-elevated", false, 8.0,
         rectangle(U + 20.25, V + 0.25, U + 32.25, V + 12.25));
      int allElevA = CubeNetBuildingPlan.sampleFoundationHeight(MODEL, LAYOUT, elevatedLeft, List.of(elevatedRight), slope).orElseThrow();
      int allElevB = CubeNetBuildingPlan.sampleFoundationHeight(MODEL, LAYOUT, elevatedRight, List.of(elevatedLeft), slope).orElseThrow();
      assertEquals(allElevA, allElevB);
   }

   @Test
   void thinDiagonalFootprintFallsBackToExteriorRingVerticesInsteadOfMissingAllGridPoints() {
      var face = CubeNetLayout.Face.POS_Z;
      // Thin L-shaped ribbon hugging the minU and minV edges (0.05 wide):
      // all 16 4x4 interior grid points lie strictly outside the polygon, triggering vertex fallback.
      double[][] thinL = new double[][]{
         {U + 0.25, V + 0.25},
         {U + 20.25, V + 0.25},
         {U + 20.25, V + 0.30},
         {U + 0.30, V + 0.30},
         {U + 0.30, V + 10.25},
         {U + 0.25, V + 10.25},
         {U + 0.25, V + 0.25}
      };
      var thin = building(face, 150, false, 0, thinL);
      var origin = LAYOUT.toPlanar(new CubeNetLayout.FacePoint(face, U + 0.5, V + 0.5));
      int baseX = (int)Math.floor(origin.x());
      int baseZ = (int)Math.floor(origin.z());

      OptionalInt sampled = CubeNetBuildingPlan.sampleFoundationHeight(MODEL, LAYOUT, thin, List.of(),
         (px, pz) -> 90 + (px - baseX) + (pz - baseZ));
      assertTrue(sampled.isPresent());
      assertEquals(100, sampled.getAsInt());
   }

   private static void assertNoNeighborhood(OsmBuildingFeature feature, CubeNetLayout.Face face,
      BuildingProfile profile, CubeNetBuildingPlan.Fallback expected) {
      assertFalse(CubeNetBuildingPlan.needsNeighborhood(MODEL, LAYOUT, feature, face, profile));
      assertEquals(expected, create(face, feature, profile, List.of(), List.of()).fallback());
   }

   private static CubeNetBuildingPlan create(CubeNetLayout.Face face, OsmBuildingFeature feature, BuildingProfile profile,
      List<RoadFeature> roads, List<OsmBuildingFeature> neighbors) {
      return CubeNetBuildingPlan.create(MODEL, LAYOUT, "building-" + feature.featureId(), feature, face, profile, 17,
         80, 81, 89, 92, roads, neighbors);
   }

   private static double[][] rectangle(double minX, double minZ, double maxX, double maxZ) {
      return new double[][]{{minX, minZ}, {maxX, minZ}, {maxX, maxZ}, {minX, maxZ}, {minX, minZ}};
   }

   private static OsmBuildingFeature building(CubeNetLayout.Face face, long id, boolean hasParts, double minHeight, double[][]... rings) {
      return buildingWithKind(face, minHeight > 0 ? OsmBuildingKind.PART : OsmBuildingKind.FOOTPRINT,
         id, "building-" + id, hasParts, minHeight, rings);
   }

   private static OsmBuildingFeature buildingWithKind(CubeNetLayout.Face face, OsmBuildingKind kind,
      long id, String buildingId, boolean hasParts, double minHeight, double[][]... rings) {
      double[][] lons = new double[rings.length][], lats = new double[rings.length][];
      for (int ring = 0; ring < rings.length; ring++) {
         lons[ring] = new double[rings[ring].length]; lats[ring] = new double[rings[ring].length];
         for (int point = 0; point < rings[ring].length; point++) {
            var geo = MODEL.continuedSurfacePoint(face.index(), rings[ring][point][0], rings[ring][point][1]);
            lons[ring][point] = geo.longitude(); lats[ring][point] = geo.latitude();
         }
      }
      return new OsmBuildingFeature(kind, id, buildingId, hasParts,
         new OsmBuildingMetadata("house", null, null, "native-test", 2, "gabled", null, null, null, null),
         11, minHeight, lons, lats);
   }

   private static RoadFeature road(CubeNetLayout.Face face, long id, RoadMode mode, double x1, double z1, double x2, double z2) {
      var a = MODEL.exactSurfacePoint(face.index(), x1, z1);
      var b = MODEL.exactSurfacePoint(face.index(), x2, z2);
      return new RoadFeature(id, RoadClass.NORMAL, mode, mode == RoadMode.BRIDGE ? 1 : 0, "residential",
         new double[]{a.longitude(), b.longitude()}, new double[]{a.latitude(), b.latitude()});
   }

   private static long key(int x, int z) { return ((long)x << 32) ^ (z & 0xffffffffL); }
}
