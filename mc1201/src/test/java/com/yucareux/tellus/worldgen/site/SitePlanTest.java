package com.yucareux.tellus.worldgen.site;

import com.yucareux.tellus.world.data.osm.OsmSiteFeature;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SitePlanTest {
   static final SphereWorldModel MODEL = SphereWorldModel.forWorldScale(1);
   static final CubeNetLayout LAYOUT = CubeNetLayout.standard(MODEL.config().faceBlocks());
   static final CubeNetLayout.Face FACE = CubeNetLayout.Face.POS_Z;
   static final int X = LAYOUT.faceSize() / 2 + 600, Z = LAYOUT.faceSize() / 2 + 400;
   static final SitePlan.Protection CLEAR = (x, z) -> false;
   static final SitePlan.Terrain FLAT = (x, z) -> new SitePlan.Sample(100, false, true);
   static final SitePlan.Terrain SLOPE = (x, z) -> new SitePlan.Sample(100 + Math.floorDiv((int)Math.floor(x) - X, 12), false, true);

   @Test void fullPitchIsOnePlaneAcrossSeveralChunkBoundaries() {
      var plan = create(feature("arbitrary-pitch", OsmSiteFeature.Kind.PITCH, rect(0.25, 0.25, 64.25, 36.25)), SLOPE, CLEAR);
      assertEquals(SitePlan.Fallback.NONE, plan.fallback());
      assertTrue(plan.cells().size() > 16 * 16);
      int y = plan.platformY();
      for (var c : plan.cells()) {
         assertEquals(y, plan.surfaceY(c.x(), c.z()));
         assertTrue(Math.abs(y - plan.naturalY(c.x(), c.z())) <= 8);
      }
      assertTrue(plan.bounds().minX() / 16 != plan.bounds().maxX() / 16);
   }

   @Test void queryOrderAndIdRenamingDoNotChangeHeightsOrMask() {
      var a = create(feature("old-name", OsmSiteFeature.Kind.PITCH, rect(0.25, 0.25, 48.25, 30.25)), SLOPE, CLEAR);
      var b = create(feature("new-unlisted-id", OsmSiteFeature.Kind.PITCH, rect(0.25, 0.25, 48.25, 30.25)), SLOPE, CLEAR);
      for (int i = a.cells().size() - 1; i >= 0; i--) {
         var cell = a.cells().get(i);
         assertEquals(a.contains(cell.x(), cell.z()), b.contains(cell.x(), cell.z()));
         assertEquals(a.surfaceY(cell.x(), cell.z()), b.surfaceY(cell.x(), cell.z()));
      }
   }

   @Test void everyParkLikeKindRetainsNaturalContoursEvenOnSteepTerrain() {
      for (var kind : new OsmSiteFeature.Kind[]{OsmSiteFeature.Kind.PARK, OsmSiteFeature.Kind.GARDEN,
         OsmSiteFeature.Kind.GRASS, OsmSiteFeature.Kind.RECREATION}) {
         var terrain = (SitePlan.Terrain)(x, z) -> new SitePlan.Sample((int)Math.floor(x) - X + 100, false, true);
         var plan = create(feature(kind.name(), kind, rect(0.25, 0.25, 40.25, 30.25)), terrain, CLEAR);
         assertEquals(SitePlan.Fallback.NONE, plan.fallback());
         assertFalse(plan.flattened());
         for (var c : plan.cells()) assertEquals(plan.naturalY(c.x(), c.z()), plan.surfaceY(c.x(), c.z()));
      }
   }

   @Test void allIntendedHardSurfacesUseFlatStrategy() {
      for (var kind : new OsmSiteFeature.Kind[]{OsmSiteFeature.Kind.PITCH,
         OsmSiteFeature.Kind.PARKING, OsmSiteFeature.Kind.PEDESTRIAN, OsmSiteFeature.Kind.PLAYGROUND}) {
         var plan = create(feature(kind.name(), kind, rect(0.25, 0.25, 30.25, 24.25)), SLOPE, CLEAR);
         assertTrue(plan.flattened(), kind.name());
         for (var c : plan.cells()) assertEquals(plan.platformY(), plan.surfaceY(c.x(), c.z()));
      }
   }

   @Test void aClosedTrackWithNoExplicitAreaEvidenceNeverSamplesTerrain() {
      var base = feature("track-line", OsmSiteFeature.Kind.TRACK, rect(.25, .25, 90.25, 48.25));
      var line = withMetadata(base, OsmSiteFeature.AreaEvidence.CLOSED_WAY_INFERRED, Map.of());
      var plan = create(line, (x,z) -> { throw new AssertionError("ambiguous line sampled terrain"); }, CLEAR);
      assertEquals(SitePlan.Fallback.AMBIGUOUS_TRACK_AREA, plan.fallback());
   }

   @Test void anExplicitTrackOuterWithoutAnInfieldNeverInventsAnAnnulus() {
      var plan = create(feature("outer-only", OsmSiteFeature.Kind.TRACK, rect(.25,.25,90.25,48.25)),
         (x,z) -> { throw new AssertionError("unresolved track area sampled terrain"); }, CLEAR);
      assertEquals(SitePlan.Fallback.AMBIGUOUS_TRACK_AREA, plan.fallback());
      assertFalse(plan.flattened());
   }

   @Test void aValidTrackRingDoesNotAdmitASeparateSolidTrackComponent() {
      var track=feature("mixed-track",OsmSiteFeature.Kind.TRACK,
         rect(.25,.25,64.25,48.25),rect(8.25,8.25,56.25,40.25),rect(80.25,.25,100.25,24.25));
      var plan=create(track,(x,z)->{throw new AssertionError("solid component sampled terrain");},CLEAR);
      assertEquals(SitePlan.Fallback.AMBIGUOUS_TRACK_AREA,plan.fallback());
   }

   @Test void indoorSitesAreDeferredBeforeAnyTerrainSampling() {
      var base = feature("indoor", OsmSiteFeature.Kind.PITCH, rect(.25,.25,32.25,24.25));
      var indoor = withMetadata(base, base.areaEvidence(), Map.of("indoor", "yes"));
      var plan = create(indoor, (x,z) -> { throw new AssertionError("indoor site sampled terrain"); }, CLEAR);
      assertEquals(SitePlan.Fallback.INDOOR, plan.fallback());
      assertTrue(plan.cells().isEmpty());
   }

   @Test void courtyardHolesAreNeitherFilledNorTransitioned() {
      var site = feature("courtyard", OsmSiteFeature.Kind.PITCH, rect(0.25, 0.25, 44.25, 36.25), rect(12.25, 10.25, 30.25, 26.25));
      var plan = create(site, SLOPE, CLEAR);
      assertEquals(SitePlan.Fallback.NONE, plan.fallback());
      assertFalse(plan.contains(X + 20, Z + 18));
      assertTrue(plan.protectedAt(X + 20, Z + 18));
      assertEquals(-1, plan.boundaryDistanceAt(X + 20, Z + 18));
      assertFalse(plan.affected(X + 13, Z + 15), "hole edge must not become outside earthworks");
      assertThrows(IllegalArgumentException.class, () -> plan.naturalY(X + 20, Z + 18));
   }

   @Test void concaveAndUnclosedRingsKeepTheirNativeRecesses() {
      double[][] lShape = {{X + .25, Z + .25}, {X + 30.25, Z + .25}, {X + 30.25, Z + 10.25},
         {X + 10.25, Z + 10.25}, {X + 10.25, Z + 30.25}, {X + .25, Z + 30.25}};
      var plan = create(feature("open-L", OsmSiteFeature.Kind.PARK, lShape), FLAT, CLEAR);
      assertEquals(SitePlan.Fallback.NONE, plan.fallback());
      assertTrue(plan.contains(X + 5, Z + 20));
      assertTrue(plan.contains(X + 20, Z + 5));
      assertFalse(plan.contains(X + 20, Z + 20));
   }

   @Test void waterBuildingsAndRoadCellsKeepOriginalElevationAndNoSiteSurface() {
      var terrain = (SitePlan.Terrain)(x, z) -> new SitePlan.Sample((int)Math.floor(x) == X + 10 ? 105 : 100,
         (int)Math.floor(x) == X + 10, true);
      var plan = create(feature("protected", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 30.25, 24.25)), terrain,
         (x, z) -> x == X + 15 || z == Z + 12);
      assertEquals(SitePlan.Fallback.NONE, plan.fallback());
      assertTrue(plan.protectedAt(X + 10, Z + 5));
      assertEquals(105, plan.surfaceY(X + 10, Z + 5));
      assertTrue(plan.protectedAt(X + 15, Z + 5));
      assertTrue(plan.protectedAt(X + 5, Z + 12));
      assertFalse(plan.affected(X + 10, Z + 5));
      assertFalse(plan.affected(X + 15, Z + 5));
   }

   @Test void excessiveInteriorReliefFailsTheEntirePlanInsteadOfPartiallyFlattening() {
      var terrain = (SitePlan.Terrain)(x, z) -> new SitePlan.Sample(x < X + 16 ? 100 : 130, false, true);
      var plan = create(feature("steep", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 32.25, 24.25)), terrain, CLEAR);
      assertEquals(SitePlan.Fallback.CUT_FILL_LIMIT, plan.fallback());
      for (var c : plan.cells()) {
         assertEquals(plan.naturalY(c.x(), c.z()), plan.surfaceY(c.x(), c.z()));
         assertTrue(plan.protectedAt(c.x(), c.z()));
      }
   }

   @Test void outsideTransitionAlsoHonorsMaximumCutFill() {
      var terrain = (SitePlan.Terrain)(x, z) -> new SitePlan.Sample(x < X + 1 ? 150 : 100, false, true);
      var plan = create(feature("cliff-at-edge", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 24.25, 24.25)), terrain, CLEAR);
      assertEquals(SitePlan.Fallback.CUT_FILL_LIMIT, plan.fallback());
   }

   @Test void missingElevationAnywhereRequiredFailsWholeSite() {
      var plan = create(feature("missing", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 24.25, 24.25)),
         (x, z) -> new SitePlan.Sample(100, false, (int)Math.floor(x) != X + 10), CLEAR);
      assertEquals(SitePlan.Fallback.MISSING_ELEVATION, plan.fallback());
      assertFalse(plan.reason().isBlank());
      assertTrue(plan.protectedAt(X + 5, Z + 5));
   }

   @Test void venueAndSwimmingPoolAreExplicitlyUnsupportedWithoutTouchingTerrain() {
      for (var kind : new OsmSiteFeature.Kind[]{OsmSiteFeature.Kind.VENUE, OsmSiteFeature.Kind.SWIMMING_POOL}) {
         var plan = create(feature(kind.name(), kind, rect(.25, .25, 24.25, 24.25)),
            (x, z) -> { throw new AssertionError("unsupported feature sampled terrain"); }, CLEAR);
         assertEquals(SitePlan.Fallback.UNSUPPORTED, plan.fallback());
         assertTrue(plan.cells().isEmpty());
      }
   }

   @Test void wholeAreaLimitPrecedesTerrainSampling() {
      var plan = create(feature("huge", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 1024.25, 1024.25)),
         (x, z) -> { throw new AssertionError("over-area feature sampled terrain"); }, CLEAR);
      assertEquals(SitePlan.Fallback.AREA_LIMIT, plan.fallback());
   }

   @Test void crossFaceIsExplicitlyDowngradedInsteadOfUsingAnEarthGrid() {
      int edge = LAYOUT.faceSize();
      var site = featureOn(FACE, "cross-face", OsmSiteFeature.Kind.PITCH,
         new double[][]{{edge - 10.25, Z + .25}, {edge + 10.25, Z + .25}, {edge + 10.25, Z + 24.25},
            {edge - 10.25, Z + 24.25}, {edge - 10.25, Z + .25}});
      var plan = create(site, (x, z) -> { throw new AssertionError("cross-face sampled terrain"); }, CLEAR);
      assertEquals(SitePlan.Fallback.CROSS_FACE, plan.fallback());
   }

   @Test void anchorsSetTheWholePlaneAndConflictingAnchorsFailExplicitly() {
      var feature = feature("anchors", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 32.25, 24.25));
      var plan = SitePlan.create(feature, MODEL, LAYOUT, FACE, FLAT, CLEAR, 1, 17,
         SitePlan.Settings.defaults(), List.of(new SitePlan.Anchor(X + 4, Z + 4, 104)));
      assertEquals(SitePlan.Fallback.NONE, plan.fallback());
      assertEquals(104, plan.platformY());
      var conflict = SitePlan.create(feature, MODEL, LAYOUT, FACE, FLAT, CLEAR, 1, 17, SitePlan.Settings.defaults(),
         List.of(new SitePlan.Anchor(X + 4, Z + 4, 104), new SitePlan.Anchor(X + 6, Z + 6, 105)));
      assertEquals(SitePlan.Fallback.ANCHOR_CONFLICT, conflict.fallback());
      var excessive = SitePlan.create(feature, MODEL, LAYOUT, FACE, FLAT, CLEAR, 1, 17, SitePlan.Settings.defaults(),
         List.of(new SitePlan.Anchor(X + 4, Z + 4, 130)));
      assertEquals(SitePlan.Fallback.CUT_FILL_LIMIT, excessive.fallback());
   }

   @Test void everyCanonicalFaceUsesAbsoluteNativeCellsNotPlanarNetCoordinates() {
      for (var face : CubeNetLayout.Face.values()) {
         var f = featureOn(face, "face-" + face, OsmSiteFeature.Kind.PITCH, rect(.25, .25, 24.25, 24.25));
         var plan = SitePlan.create(f, MODEL, LAYOUT, face, FLAT, CLEAR, 1, 17);
         assertEquals(SitePlan.Fallback.NONE, plan.fallback(), face.name());
         assertTrue(plan.contains(X + 10, Z + 10));
         for (var c : plan.cells()) assertEquals(face.index(), c.face());
      }
   }

   @Test void allProtectedAndTinyEmptyPlansHaveExplicitReasons() {
      assertEquals(SitePlan.Fallback.NO_USABLE_CELLS,
         create(feature("blocked", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 24.25, 24.25)), FLAT, (x, z) -> true).fallback());
      assertEquals(SitePlan.Fallback.EMPTY_FOOTPRINT,
         create(feature("tiny", OsmSiteFeature.Kind.PITCH, rect(.25, .25, .45, .45)), FLAT, CLEAR).fallback());
   }

   @Test void workIsBoundedAndTerrainSamplingIsLimitedToActualMaskAndOutsideBand() {
      var counter = new AtomicInteger();
      var plan = create(feature("bounded", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 32.25, 24.25)),
         (x, z) -> { counter.incrementAndGet(); return new SitePlan.Sample(100, false, true); }, CLEAR);
      assertEquals(SitePlan.Fallback.NONE, plan.fallback());
      assertTrue(counter.get() <= plan.affectedBounds().area());
      assertFalse(plan.affected(plan.bounds().minX() - 7, Z + 10));
      assertTrue(plan.mask().test(X + 10, Z + 10));
   }

   @Test void invalidSettingsAndModelLayoutMismatchAreRejected() {
      assertThrows(IllegalArgumentException.class, () -> new SitePlan.Settings(0, 8, 6));
      assertThrows(IllegalArgumentException.class, () -> new SitePlan.Settings(1000, -1, 6));
      assertThrows(IllegalArgumentException.class, () -> new SitePlan.Settings(1000, 8, 33));
      var site = feature("invalid", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 24.25, 24.25));
      assertThrows(IllegalArgumentException.class, () -> SitePlan.create(site, MODEL, CubeNetLayout.standard(256), FACE, FLAT, CLEAR, 1, 0));
   }

   @Test void connectedAutoAnchorsAggregateWithoutConflictAndDropOutliers() {
      assertTrue(SitePlan.shouldFlatten(OsmSiteFeature.Kind.PITCH));
      assertFalse(SitePlan.shouldFlatten(OsmSiteFeature.Kind.PARK));
      var pitchA = feature("pitch-a", OsmSiteFeature.Kind.PITCH, rect(0.25, 0.25, 24.25, 20.25));
      var pitchB = feature("pitch-b", OsmSiteFeature.Kind.PARKING, rect(16.25, 0.25, 40.25, 20.25));
      List<SitePlan.Anchor> anchors = SitePlan.resolveConnectedAutoAnchors(
         List.of(pitchA, pitchB), MODEL, LAYOUT, FACE, FLAT, CLEAR, 1.0, 17L, SitePlan.Settings.defaults(),
         usableCells -> List.of(
            new SitePlan.AutoAnchorCandidate(X + 2, Z + 2, 102, 1),
            new SitePlan.AutoAnchorCandidate(X + 18, Z + 2, 104, 1),
            new SitePlan.AutoAnchorCandidate(X + 35, Z + 2, 102, 1)));
      assertEquals(1, anchors.size(), "connected flatten group must emit one canonical anchor");
      assertEquals(102, anchors.get(0).surfaceY());
      var overlay = CubeNetSiteOverlay.plan(List.of(pitchA, pitchB), MODEL, LAYOUT, FACE, FLAT, CLEAR, 1.0, 17L,
         SitePlan.Settings.defaults(), anchors);
      assertEquals(102, overlay.planFor(pitchA).platformY());
      assertEquals(102, overlay.planFor(pitchB).platformY());
      assertEquals(SitePlan.Fallback.NONE, overlay.planFor(pitchA).fallback());

      List<SitePlan.Anchor> extremeDropped = SitePlan.resolveConnectedAutoAnchors(
         List.of(pitchA), MODEL, LAYOUT, FACE, FLAT, CLEAR, 1.0, 17L, SitePlan.Settings.defaults(),
         usableCells -> List.of(new SitePlan.AutoAnchorCandidate(X + 2, Z + 2, 140, 1)));
      assertTrue(extremeDropped.isEmpty(), "out-of-cut-fill outlier must be dropped rather than causing CUT_FILL_LIMIT");
   }

   static OsmSiteFeature withMetadata(OsmSiteFeature base, OsmSiteFeature.AreaEvidence evidence, Map<String,String> tags) {
      double[][] lons = new double[base.partCount()][], lats = new double[base.partCount()][];
      for (int r=0; r<base.partCount(); r++) {
         lons[r]=new double[base.pointCount(r)]; lats[r]=new double[base.pointCount(r)];
         for(int i=0;i<lons[r].length;i++) { lons[r][i]=base.lonAt(r,i); lats[r][i]=base.latAt(r,i); }
      }
      return new OsmSiteFeature(base.id(),base.kind(),evidence,base.sport(),base.surface(),base.quantity(),lons,lats,tags);
   }

   static SitePlan create(OsmSiteFeature feature, SitePlan.Terrain terrain, SitePlan.Protection protection) {
      return SitePlan.create(feature, MODEL, LAYOUT, FACE, terrain, protection, 1, 17);
   }
   static double[][] rect(double x1, double z1, double x2, double z2) {
      return new double[][]{{X+x1,Z+z1},{X+x2,Z+z1},{X+x2,Z+z2},{X+x1,Z+z2},{X+x1,Z+z1}};
   }
   static OsmSiteFeature feature(String id, OsmSiteFeature.Kind kind, double[][]... rings) { return featureOn(FACE, id, kind, rings); }
   static OsmSiteFeature featureOn(CubeNetLayout.Face face, String id, OsmSiteFeature.Kind kind, double[][]... rings) {
      double[][] lons = new double[rings.length][], lats = new double[rings.length][];
      for (int p = 0; p < rings.length; p++) {
         lons[p] = new double[rings[p].length]; lats[p] = new double[rings[p].length];
         for (int i = 0; i < rings[p].length; i++) {
            var geo = MODEL.continuedSurfacePoint(face.index(), rings[p][i][0], rings[p][i][1]);
            lons[p][i] = geo.longitude(); lats[p][i] = geo.latitude();
         }
      }
      return new OsmSiteFeature(id, kind, "soccer", "grass", 0, lons, lats, Map.of("source", "generic-native-fixture"));
   }
}
