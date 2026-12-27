package com.yucareux.tellus.worldgen.global;

import com.yucareux.tellus.world.data.osm.RoadClass;
import com.yucareux.tellus.world.data.osm.RoadFeature;
import com.yucareux.tellus.world.data.osm.RoadMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CubeNetRoadProfileTest {
   private static final double SCALE = 1.0;
   private static final SphereWorldModel MODEL = SphereWorldModel.forWorldScale(SCALE);
   private static final CubeNetLayout LAYOUT = CubeNetLayout.standard(MODEL.config().faceBlocks());
   private static final int FACE = CubeNetLayout.Face.POS_X.index();
   private static final int ORIGIN = LAYOUT.faceSize() / 2;
   private static final CubeNetRoadProfile.TerrainSampler FLAT = (face, x, z) -> 64;
   private static final CubeNetRoadProfile.EndpointRoads NONE = (latitude, longitude) -> List.of();

   @Test
   void normalUsesRawDemPlusOneWithoutReadingWorldOrPlanningTerrain() {
      RoadFeature road = road(1, RoadMode.NORMAL, 0, 0, 0, 128, 0);
      CubeNetRoadProfile profile = CubeNetRoadProfile.create(MODEL, LAYOUT, road, SCALE,
         (face, x, z) -> { throw new AssertionError("NORMAL must not sample terrain"); },
         (latitude, longitude) -> { throw new AssertionError("NORMAL must not query endpoints"); });
      assertEquals(65, profile.deckY(cell(0, 0), 64));
      assertEquals(101, profile.deckY(cell(64, 0), 100));
      assertEquals(65, profile.deckY(cell(0, 0), 64), "previous placement must not raise the next pass");
      assertEquals(Integer.MAX_VALUE, profile.deckY(cell(0, 0), Integer.MAX_VALUE));
   }

   @Test
   void pavementAndActualMarkingCellsUseExactlyTheSameDeckHeight() {
      for (RoadMode mode : RoadMode.values()) {
         RoadFeature road = road(2, mode, 1, 0, 0, 256, 0);
         CubeNetRoadProfile profile = plan(road, List.of(road));
         Map<CubeNetFeatureRasterizer.FaceCell, Integer> pavement = new HashMap<>();
         for (var value : CubeNetFeatureRasterizer.roadCells(MODEL, LAYOUT, road,
            CubeNetLayout.Face.of(FACE), ORIGIN, ORIGIN - 5, ORIGIN + 256, ORIGIN + 5, SCALE)) {
            pavement.put(value, profile.deckY(value, 64));
         }
         var marks = CubeNetFeatureRasterizer.roadMarkingCells(MODEL, LAYOUT, road,
            CubeNetLayout.Face.of(FACE), ORIGIN, ORIGIN - 5, ORIGIN + 256, ORIGIN + 5, SCALE);
         assertFalse(marks.isEmpty(), mode.name());
         for (var mark : marks) {
            assertTrue(pavement.containsKey(mark), "every marking cell belongs to the pavement footprint");
            assertEquals(pavement.get(mark).intValue(), profile.deckY(mark, 64), "marking replaces pavement at its Y");
            if (mark.x() >= ORIGIN + 100 && mark.x() <= ORIGIN + 156) {
               int expected = switch (mode) { case NORMAL -> 65; case BRIDGE -> 71; case TUNNEL -> 57; };
               assertEquals(expected, profile.deckY(mark, 64));
            }
         }
      }
   }

   @Test
   void flatLongBridgeHasGentleApproachesJoiningNormalRoads() {
      RoadFeature bridge = road(3, RoadMode.BRIDGE, 1, 0, 0, 256, 0);
      RoadFeature before = road(4, RoadMode.NORMAL, 0, -128, 0, 0, 0);
      RoadFeature after = road(5, RoadMode.NORMAL, 0, 256, 0, 384, 0);
      List<RoadFeature> roads = List.of(bridge, before, after);
      CubeNetRoadProfile profile = plan(bridge, roads);
      assertEquals(65, profile.deckY(cell(0, 0), 64));
      assertEquals(65, profile.deckY(cell(256, 0), 64));
      assertEquals(71, profile.deckY(cell(128, 0), 64));
      assertEquals(plan(before, roads).deckY(cell(0, 0), 64), profile.deckY(cell(0, 0), 64));
      assertEquals(plan(after, roads).deckY(cell(256, 0), 64), profile.deckY(cell(256, 0), 64));
      assertGrade(profile, 0, 256);
   }

   @Test
   void shortIsolatedSpanTapersRatherThanProducingAnAbruptSixBlockStep() {
      CubeNetRoadProfile profile = plan(road(6, RoadMode.BRIDGE, 1, 0, 0, 8, 0), List.of());
      assertEquals(65, profile.deckY(cell(0, 0), 64));
      assertEquals(65, profile.deckY(cell(8, 0), 64));
      assertTrue(profile.deckY(cell(4, 0), 64) <= 66);
      assertGrade(profile, 0, 8);
   }

   @Test
   void consecutiveBridgeFeaturesDoNotRepeatedlyDropToGround() {
      RoadFeature first = road(10, RoadMode.BRIDGE, 1, -128, 0, 0, 0);
      RoadFeature middle = road(11, RoadMode.BRIDGE, 1, 0, 0, 8, 0);
      RoadFeature last = road(12, RoadMode.BRIDGE, 1, 8, 0, 136, 0);
      List<RoadFeature> roads = List.of(first, middle, last);
      CubeNetRoadProfile a = plan(first, roads), b = plan(middle, roads), c = plan(last, roads);
      assertEquals(71, a.deckY(cell(0, 0), 64));
      assertEquals(a.deckY(cell(0, 0), 64), b.deckY(cell(0, 0), 64));
      for (int x = 0; x <= 8; x++) assertEquals(71, b.deckY(cell(x, 0), 64));
      assertEquals(b.deckY(cell(8, 0), 64), c.deckY(cell(8, 0), 64));
      assertEquals(65, a.deckY(cell(-128, 0), 64));
      assertEquals(65, c.deckY(cell(136, 0), 64));
   }

   @Test
   void splitFeaturesWithTheSameWayIdStillConnect() {
      RoadFeature first = road(20, RoadMode.BRIDGE, 1, -128, 0, 0, 0);
      RoadFeature second = road(20, RoadMode.BRIDGE, 1, 0, 0, 128, 0);
      var roads = List.of(first, second);
      assertEquals(71, plan(first, roads).deckY(cell(0, 0), 64));
      assertEquals(71, plan(second, roads).deckY(cell(0, 0), 64));
   }

   @Test
   void layersHaveSixBlockSpacingWithoutTheOldTenBlockCap() {
      RoadFeature one = road(30, RoadMode.BRIDGE, 1, 0, 0, 1024, 0);
      RoadFeature two = road(31, RoadMode.BRIDGE, 2, 0, 0, 1024, 0);
      RoadFeature four = road(32, RoadMode.BRIDGE, 4, 0, 0, 1024, 0);
      List<RoadFeature> roads = List.of(one, two, four);
      int y1 = plan(one, roads).deckY(cell(512, 0), 64);
      int y2 = plan(two, roads).deckY(cell(512, 0), 64);
      int y4 = plan(four, roads).deckY(cell(512, 0), 64);
      assertEquals(71, y1);
      assertEquals(CubeNetRoadProfile.BRIDGE_LEVEL_HEIGHT, y2 - y1);
      assertTrue(y2 - y1 - 1 >= 5, "air clearance above the lower one-block deck");
      assertEquals(89, y4);
      assertEquals(65, plan(one, roads).deckY(cell(0, 0), 64), "different layers are not a continuation");
   }

   @Test
   void defaultBridgeLayerZeroUsesTheFirstVisibleLayer() {
      RoadFeature zero = road(33, RoadMode.BRIDGE, 0, 0, 0, 256, 0);
      assertEquals(71, plan(zero, List.of()).deckY(cell(128, 0), 64));
   }

   @Test
   void bridgeWidthUsesOneCentrelineInsteadOfFollowingEachLateralDemColumn() {
      RoadFeature road = road(40, RoadMode.BRIDGE, 1, 0, 0, 256, 0);
      CubeNetRoadProfile profile = CubeNetRoadProfile.create(MODEL, LAYOUT, road, SCALE,
         (face, x, z) -> 64 + (int)Math.round((z - ORIGIN - 0.5) * 4.0), NONE);
      for (int z = -3; z <= 3; z++) assertEquals(71, profile.deckY(cell(128, z), 64 + z * 4));
      assertEquals(71, profile.deckY(cell(128, 0), 200), "later writes or lateral height must not move deck");
   }

   @Test
   void sampledHillIsHandledByAContinuousLongitudinalGradeEnvelope() {
      RoadFeature road = road(41, RoadMode.BRIDGE, 1, 0, 0, 512, 0);
      CubeNetRoadProfile profile = CubeNetRoadProfile.create(MODEL, LAYOUT, road, SCALE,
         (face, x, z) -> Math.abs(x - ORIGIN - 256.5) < 8.0 ? 72 : 64, NONE);
      assertEquals(65, profile.deckY(cell(0, 0), 64));
      assertEquals(79, profile.deckY(cell(256, 0), 72));
      assertEquals(65, profile.deckY(cell(512, 0), 64));
      assertGrade(profile, 0, 512);
   }

   @Test
   void tunnelHasPortalsAndContinuousBuriedConnections() {
      RoadFeature isolated = road(50, RoadMode.TUNNEL, 0, 0, 0, 256, 0);
      CubeNetRoadProfile alone = plan(isolated, List.of(isolated));
      assertEquals(65, alone.deckY(cell(0, 0), 64));
      assertEquals(57, alone.deckY(cell(128, 0), 64));
      assertEquals(65, alone.deckY(cell(256, 0), 64));
      assertGrade(alone, 0, 256);
      RoadFeature next = road(51, RoadMode.TUNNEL, 0, 256, 0, 512, 0);
      var roads = List.of(isolated, next);
      assertEquals(57, plan(isolated, roads).deckY(cell(256, 0), 64));
      assertEquals(57, plan(next, roads).deckY(cell(256, 0), 64));
   }

   @Test
   void anInteriorCrossingIsNotAnEndpointConnection() {
      RoadFeature bridge = road(60, RoadMode.BRIDGE, 1, 0, 0, 256, 0);
      RoadFeature crossing = road(61, RoadMode.BRIDGE, 1, 0, -128, 0, 128);
      CubeNetRoadProfile profile = plan(bridge, List.of(bridge, crossing));
      assertEquals(65, profile.deckY(cell(0, 0), 64));
      assertEquals(71, profile.deckY(cell(128, 0), 64));
   }

   @Test
   void nearbyButGeometricallySeparateEndpointsDoNotConnect() {
      RoadFeature bridge = road(62, RoadMode.BRIDGE, 1, 0, 0, 256, 0);
      RoadFeature separate = road(63, RoadMode.BRIDGE, 1, -128, 2, 0, 2);
      assertEquals(65, plan(bridge, List.of(bridge, separate)).deckY(cell(0, 0), 64));
   }

   @Test
   void plansAreIndependentOfChunkRangesGenerationOrderAndSubsequentQueries() {
      RoadFeature bridge = road(70, RoadMode.BRIDGE, 1, 0, 0, 256, 0);
      AtomicInteger samples = new AtomicInteger(), queries = new AtomicInteger();
      CubeNetRoadProfile profile = CubeNetRoadProfile.create(MODEL, LAYOUT, bridge, SCALE,
         (face, x, z) -> { samples.incrementAndGet(); return 64; },
         (latitude, longitude) -> { queries.incrementAndGet(); return List.of(bridge); });
      int plannedSamples = samples.get();
      List<CubeNetFeatureRasterizer.FaceCell> all = new ArrayList<>();
      for (int min = 0; min < 256; min += 16) {
         all.addAll(CubeNetFeatureRasterizer.roadCells(MODEL, LAYOUT, bridge, CubeNetLayout.Face.of(FACE),
            ORIGIN + min, ORIGIN - 4, ORIGIN + min + 15, ORIGIN + 4, SCALE));
      }
      assertFalse(all.isEmpty());
      int[] expected = all.stream().mapToInt(value -> profile.deckY(value, 64)).toArray();
      Collections.reverse(all);
      CubeNetRoadProfile recreated = plan(bridge, List.of(bridge));
      for (int i = 0; i < all.size(); i++) {
         assertEquals(expected[expected.length - i - 1], profile.deckY(all.get(i), 999));
         assertEquals(profile.deckY(all.get(i), 64), recreated.deckY(all.get(i), 64));
      }
      assertEquals(plannedSamples, samples.get(), "deck lookups must not resample the DEM");
      assertEquals(2, queries.get(), "no per-cell query or recursive neighbor expansion");
      assertTrue(plannedSamples < 100, "four-block centreline sampling, not full width sampling");
   }

   @Test
   void crossingACutFaceSeamDoesNotUseTheHugePlanarGapAsStation() {
      RoadFeature road = new RoadFeature(80, RoadClass.NORMAL, RoadMode.BRIDGE, 1, "primary",
         new double[]{44.998, 45.002}, new double[]{0.0, 0.0});
      var west = CubeNetFeatureProjector.project(MODEL, LAYOUT, 0.0, 44.99999).orElseThrow();
      var east = CubeNetFeatureProjector.project(MODEL, LAYOUT, 0.0, 45.00001).orElseThrow();
      assertNotEquals(west.face(), east.face());
      assertTrue(Math.hypot(west.planarX() - east.planarX(), west.planarZ() - east.planarZ()) > LAYOUT.faceSize() * 0.5);
      CubeNetRoadProfile profile = plan(road, List.of(road));
      assertEquals(71, profile.deckY(cell(west), 64));
      assertEquals(71, profile.deckY(cell(east), 64));
      CubeNetRoadProfile reversed = plan(reverse(road), List.of(road));
      assertEquals(profile.deckY(cell(west), 64), reversed.deckY(cell(west), 64));
      assertEquals(profile.deckY(cell(east), 64), reversed.deckY(cell(east), 64));
   }

   @Test
   void dateLineGeometryUsesTheShortGeodeticArc() {
      RoadFeature road = new RoadFeature(81, RoadClass.NORMAL, RoadMode.BRIDGE, 1, "primary",
         new double[]{179.998, -179.998}, new double[]{0.0, 0.0});
      CubeNetRoadProfile profile = plan(road, List.of());
      var center = CubeNetFeatureProjector.project(MODEL, LAYOUT, 0.0, 180.0).orElseThrow();
      assertEquals(71, profile.deckY(cell(center), 64));
      assertEquals(71, plan(reverse(road), List.of()).deckY(cell(center), 64));
   }

   @Test
   void reversingAllInputDirectionsAndNeighborOrderPreservesTheProfile() {
      for (RoadMode mode : new RoadMode[]{RoadMode.BRIDGE, RoadMode.TUNNEL}) {
         RoadFeature road = road(90, mode, 1, 0, 0, 256, 0);
         RoadFeature before = road(91, mode, 1, -128, 0, 0, 0);
         RoadFeature after = road(92, RoadMode.NORMAL, 0, 256, 0, 384, 0);
         CubeNetRoadProfile original = plan(road, List.of(before, road, after));
         CubeNetRoadProfile reversed = plan(reverse(road), List.of(reverse(after), reverse(road), reverse(before)));
         for (int x = 0; x <= 256; x++) assertEquals(original.deckY(cell(x, 0), 64), reversed.deckY(cell(x, 0), 64));
      }
   }

   @Test
   void closedBridgeDoesNotInventAGroundLevelBreakAtItsDuplicateEndpoint() {
      var first = geo(0, 0);
      var second = geo(128, 0);
      var third = geo(128, 128);
      RoadFeature loop = new RoadFeature(100, RoadClass.NORMAL, RoadMode.BRIDGE, 1, "primary",
         new double[]{first.longitude(), second.longitude(), third.longitude(), first.longitude()},
         new double[]{first.latitude(), second.latitude(), third.latitude(), first.latitude()});
      assertEquals(71, plan(loop, List.of(loop)).deckY(cell(0, 0), 64));
   }

   @Test
   void extremeLayerValuesSaturateSafelyAndInvalidScaleIsRejected() {
      RoadFeature road = road(101, RoadMode.BRIDGE, Integer.MAX_VALUE, 0, 0, 128, 0);
      RoadFeature continuation = road(102, RoadMode.BRIDGE, Integer.MAX_VALUE, 128, 0, 256, 0);
      assertEquals(Integer.MAX_VALUE, plan(road, List.of(road, continuation)).deckY(cell(128, 0), 64));
      assertThrows(IllegalArgumentException.class,
         () -> CubeNetRoadProfile.create(MODEL, LAYOUT, road, Double.NaN, FLAT, NONE));
   }

   private static void assertGrade(CubeNetRoadProfile profile, int start, int end) {
      int previous = profile.deckY(cell(start, 0), 64);
      for (int x = start + 1; x <= end; x++) {
         int current = profile.deckY(cell(x, 0), 64);
         assertTrue(Math.abs(current - previous) <= 1, "one-cell step at " + x + ": " + previous + " -> " + current);
         previous = current;
      }
   }

   private static CubeNetRoadProfile plan(RoadFeature road, List<RoadFeature> neighbors) {
      return CubeNetRoadProfile.create(MODEL, LAYOUT, road, SCALE, FLAT, (latitude, longitude) -> neighbors);
   }

   private static RoadFeature road(long id, RoadMode mode, int layer, int x1, int z1, int x2, int z2) {
      var start = geo(x1, z1);
      var end = geo(x2, z2);
      return new RoadFeature(id, RoadClass.MAIN, mode, layer, "primary", null, null, 8.0,
         new double[]{start.longitude(), end.longitude()}, new double[]{start.latitude(), end.latitude()});
   }

   private static SphereWorldModel.GeoPoint geo(int x, int z) {
      return MODEL.exactSurfacePoint(FACE, ORIGIN + x + 0.5, ORIGIN + z + 0.5);
   }

   private static CubeNetFeatureRasterizer.FaceCell cell(int x, int z) {
      return new CubeNetFeatureRasterizer.FaceCell(FACE, ORIGIN + x, ORIGIN + z);
   }

   private static CubeNetFeatureRasterizer.FaceCell cell(CubeNetFeatureProjector.Projection point) {
      return new CubeNetFeatureRasterizer.FaceCell(point.face(), (int)Math.floor(point.faceX()), (int)Math.floor(point.faceZ()));
   }

   private static RoadFeature reverse(RoadFeature road) {
      double[] latitudes = new double[road.pointCount()], longitudes = new double[road.pointCount()];
      for (int i = 0; i < road.pointCount(); i++) {
         latitudes[i] = road.latAt(road.pointCount() - 1 - i);
         longitudes[i] = road.lonAt(road.pointCount() - 1 - i);
      }
      return new RoadFeature(road.wayId(), road.roadClass(), road.mode(), road.bridgeLevel(), road.highwayTag(),
         road.roadSurface(), road.subclass(), road.widthMeters(), road.lanes(), road.laneMarkings(), longitudes, latitudes);
   }
}
