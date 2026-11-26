package com.yucareux.tellus.worldgen.site;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.yucareux.tellus.world.data.geo.GeodeticBounds;
import com.yucareux.tellus.world.data.osm.TellusOsmSiteSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CubeNetSitePreparationTest {
   @TempDir Path temp;
   private int counter;
   private static final GeodeticBounds COVERAGE = new GeodeticBounds(-.001, -.001, .001, .001);
   private static final GeodeticBounds LEFT_SEED = new GeodeticBounds(.00002, .00002, .00008, .00008);
   private static final GeodeticBounds RIGHT_SEED = new GeodeticBounds(.00002, .00032, .00008, .00038);

   @Test void chainedInteractionClosureIsCompleteFromEitherEndAndRetainsWholeFootprints() throws Exception {
      var source = chain(COVERAGE);
      var left = prepare(source, LEFT_SEED, CubeNetSitePreparation.Limits.defaults());
      var right = prepare(source, RIGHT_SEED, CubeNetSitePreparation.Limits.defaults());
      assertEquals(CubeNetSitePreparation.Status.READY, left.status());
      assertEquals(CubeNetSitePreparation.Status.READY, right.status());
      assertTrue(left.readyForPlanning());
      assertEquals(List.of("a", "b", "c"), left.features().stream().map(f -> f.id()).toList());
      assertEquals(left.features().stream().map(f -> f.id()).toList(), right.features().stream().map(f -> f.id()).toList());
      assertEquals(source.revision(), left.sourceRevision());
      assertEquals(left.sourceRevision(), right.sourceRevision());
      assertEquals(0, left.features().get(0).minLon());
      assertEquals(.0001, left.features().get(0).maxLon(), 1E-15);
      assertEquals(.0004, left.features().get(2).maxLon(), 1E-15);
      for (var feature : left.features()) assertTrue(left.coverageBounds().stream().anyMatch(bounds ->
         bounds.west() < feature.minLon() && bounds.east() > feature.maxLon()
            && bounds.south() < feature.minLat() && bounds.north() > feature.maxLat()),
         "complete feature plus interaction margin must have verified source coverage");
      assertEquals(left.queriedBounds().size(), left.coverageBounds().size());
      assertThrows(UnsupportedOperationException.class, () -> left.features().clear());
      assertThrows(UnsupportedOperationException.class, () -> left.coverageBounds().clear());
      assertThrows(UnsupportedOperationException.class, () -> left.queriedBounds().clear());
   }

   @Test void differentSeedShapesDoNotBecomeAComponentGeometryOrCacheIdentity() throws Exception {
      var source = chain(COVERAGE);
      var tight = prepare(source, LEFT_SEED, CubeNetSitePreparation.Limits.defaults());
      var wide = prepare(source, new GeodeticBounds(-.0002, -.0002, .0003, .0006),
         CubeNetSitePreparation.Limits.defaults());
      assertTrue(tight.readyForPlanning()); assertTrue(wide.readyForPlanning());
      assertEquals(tight.sourceRevision(), wide.sourceRevision());
      assertEquals(List.of("a", "b", "c"), tight.features().stream().map(f -> f.id()).toList());
      assertEquals(tight.features(), wide.features(),
         "the same complete immutable source features survive either seed shape");
      assertNotEquals(tight.queriedBounds(), wide.queriedBounds());
      assertNotEquals(tight.coverageBounds(), wide.coverageBounds());
      assertTrue(tight.queriedAreaUpperBoundSquareMeters() < wide.queriedAreaUpperBoundSquareMeters());
      assertNotEquals(tight, wide, "Snapshot equality is intentionally not component/cache identity");
      // Query admission is caller-local. A later planner must normalize its own
      // component budget before deciding if any requesting chunk may write.
      double between = (tight.queriedAreaUpperBoundSquareMeters() + wide.queriedAreaUpperBoundSquareMeters()) / 2;
      var budgeted = new CubeNetSitePreparation.Limits(6, 256, between, 1024);
      assertEquals(CubeNetSitePreparation.Status.READY, prepare(source, LEFT_SEED, budgeted).status());
      assertFailure(CubeNetSitePreparation.Status.AREA_LIMIT,
         prepare(source, new GeodeticBounds(-.0002, -.0002, .0003, .0006), budgeted));
   }

   @Test void aCoverageGapDiscoveredAfterTheSeedNeverPublishesAPartialReadyList() throws Exception {
      var source = chain(new GeodeticBounds(-.001, -.001, .001, .00022));
      var result = prepare(source, LEFT_SEED, CubeNetSitePreparation.Limits.defaults());
      assertEquals(CubeNetSitePreparation.Status.INCOMPLETE_COVERAGE, result.status());
      assertFalse(result.readyForPlanning());
      assertTrue(result.features().isEmpty());
      assertFalse(result.coverageBounds().isEmpty(), "the covered seed was checked before a later gap");
      assertTrue(result.queriedBounds().size() > result.coverageBounds().size());
      assertFalse(result.reason().isBlank());
   }

   @Test void disabledSourceAndCompletelyCoveredEmptyAreaHaveDifferentStates() throws Exception {
      String game = System.getProperty("tellus.gameDir"), manifest = System.getProperty(TellusOsmSiteSource.MANIFEST_PROPERTY);
      TellusOsmSiteSource disabled;
      try {
         System.setProperty("tellus.gameDir", temp.resolve("no-installed-package").toString());
         System.clearProperty(TellusOsmSiteSource.MANIFEST_PROPERTY);
         disabled = new TellusOsmSiteSource();
      } finally {
         restore("tellus.gameDir", game); restore(TellusOsmSiteSource.MANIFEST_PROPERTY, manifest);
      }
      var absent = prepare(disabled, LEFT_SEED, CubeNetSitePreparation.Limits.defaults());
      var empty = prepare(source(COVERAGE, List.of()), LEFT_SEED, CubeNetSitePreparation.Limits.defaults());
      assertEquals(CubeNetSitePreparation.Status.DISABLED, absent.status());
      assertTrue(absent.queriedBounds().isEmpty());
      assertEquals(CubeNetSitePreparation.Status.COVERED_EMPTY, empty.status());
      assertEquals(List.of(LEFT_SEED), empty.coverageBounds());
      assertTrue(absent.features().isEmpty()); assertTrue(empty.features().isEmpty());
      assertFalse(absent.readyForPlanning()); assertFalse(empty.readyForPlanning());
   }

   @Test void featureAreaAndExpansionBudgetsReturnExplicitFailuresWithoutPartialFeatures() throws Exception {
      var source = chain(COVERAGE);
      var featureLimit = prepare(source, LEFT_SEED, new CubeNetSitePreparation.Limits(6, 2, 64_000_000, 1024));
      assertFailure(CubeNetSitePreparation.Status.FEATURE_LIMIT, featureLimit);
      var areaLimit = prepare(source, LEFT_SEED, new CubeNetSitePreparation.Limits(6, 256, 1, 1024));
      assertFailure(CubeNetSitePreparation.Status.AREA_LIMIT, areaLimit);
      assertTrue(areaLimit.queriedBounds().isEmpty(), "area budget is checked before querying");
      var queryLimit = prepare(source, LEFT_SEED, new CubeNetSitePreparation.Limits(6, 256, 64_000_000, 1));
      assertFailure(CubeNetSitePreparation.Status.EXPANSION_LIMIT, queryLimit);
      assertEquals(1, queryLimit.queriedBounds().size());
      for (var result : List.of(featureLimit, areaLimit, queryLimit))
         assertTrue(result.queriedAreaUpperBoundSquareMeters() <= 64_000_000);
   }

   @Test void overlappingTransitionBandsAreIncludedEvenWhenTheirFootprintsAreFurtherThanOneMargin() throws Exception {
      // About 8.9m separates the footprints: each site's 6m band can overlap.
      var source = source(COVERAGE, List.of(feature("left", 0, 0, .0001, .0001, Map.of()),
         feature("right", .00018, 0, .00028, .0001, Map.of())));
      var result = prepare(source, LEFT_SEED, CubeNetSitePreparation.Limits.defaults());
      assertEquals(CubeNetSitePreparation.Status.READY, result.status());
      assertEquals(List.of("left", "right"), result.features().stream().map(f -> f.id()).toList());
   }

   @Test void unsupportedWrappedOrPolarBoundsFailBeforeTreatingAWorldSpanningRectangleAsLocal() throws Exception {
      var source = chain(COVERAGE);
      for (var bounds : List.of(new GeodeticBounds(-1, 179, 1, -179),
         new GeodeticBounds(-1, -170, 1, 170), new GeodeticBounds(89, 0, 90, 1))) {
         var result = prepare(source, bounds, CubeNetSitePreparation.Limits.defaults());
         assertFailure(CubeNetSitePreparation.Status.UNSUPPORTED_BOUNDS, result);
         assertTrue(result.queriedBounds().isEmpty());
      }
      var dateline = source(new GeodeticBounds(-1, -180, 1, 180),
         List.of(feature("crossing", 179.9999, 0, -179.9999, .0001, Map.of())));
      var wrappedFeature = prepare(dateline, new GeodeticBounds(.00002, 179.99988, .00008, 179.99998),
         CubeNetSitePreparation.Limits.defaults());
      assertFailure(CubeNetSitePreparation.Status.UNSUPPORTED_BOUNDS, wrappedFeature);
      assertEquals(1, wrappedFeature.queriedBounds().size());
   }

   @Test void revisionIsSourceContentIdentityAndIsForwardedAcrossRepeatedQueriesAndReloads() throws Exception {
      var original = chain(COVERAGE);
      String revision = original.revision();
      var first = prepare(original, LEFT_SEED, CubeNetSitePreparation.Limits.defaults());
      var reloaded = source(COVERAGE, List.of(feature("a", 0, 0, .0001, .0001, Map.of("changed", "payload"))));
      var next = prepare(reloaded, LEFT_SEED, CubeNetSitePreparation.Limits.defaults());
      assertEquals(revision, first.sourceRevision());
      assertEquals(revision, prepare(original, LEFT_SEED, CubeNetSitePreparation.Limits.defaults()).sourceRevision());
      assertEquals(reloaded.revision(), next.sourceRevision());
      assertNotEquals(first.sourceRevision(), next.sourceRevision());
   }

   @Test void invalidLimitsAndManuallyConstructedPartialSnapshotsAreRejected() {
      assertThrows(IllegalArgumentException.class, () -> new CubeNetSitePreparation.Limits(-1, 256, 1000, 10));
      assertThrows(IllegalArgumentException.class, () -> new CubeNetSitePreparation.Limits(6, 0, 1000, 10));
      assertThrows(IllegalArgumentException.class, () -> new CubeNetSitePreparation.Limits(6, 256, Double.NaN, 10));
      assertThrows(IllegalArgumentException.class, () -> new CubeNetSitePreparation.Limits(6, 256, 1000, 0));
      assertThrows(IllegalArgumentException.class, () -> new CubeNetSitePreparation.Snapshot("revision",
         CubeNetSitePreparation.Status.READY, List.of(), List.of(), List.of(), 0, "empty READY is invalid"));
   }

   private static CubeNetSitePreparation.Snapshot prepare(TellusOsmSiteSource source, GeodeticBounds seed,
      CubeNetSitePreparation.Limits limits) { return CubeNetSitePreparation.prepare(source, seed, limits); }
   private static void assertFailure(CubeNetSitePreparation.Status status, CubeNetSitePreparation.Snapshot result) {
      assertEquals(status, result.status()); assertFalse(result.readyForPlanning());
      assertTrue(result.features().isEmpty()); assertFalse(result.reason().isBlank());
   }
   private TellusOsmSiteSource chain(GeodeticBounds coverage) throws Exception {
      return source(coverage, List.of(feature("a", 0, 0, .0001, .0001, Map.of()),
         feature("b", .00015, 0, .00025, .0001, Map.of()), feature("c", .00030, 0, .00040, .0001, Map.of())));
   }
   private TellusOsmSiteSource source(GeodeticBounds coverage, List<Map<String, Object>> features) throws Exception {
      Path payload = temp.resolve("payload-" + counter++ + ".json");
      byte[] bytes = new Gson().toJson(Map.of("type", "FeatureCollection", "features", features))
         .getBytes(java.nio.charset.StandardCharsets.UTF_8);
      Files.write(payload, bytes);
      var item = Map.of("id", "whole-query", "path", payload.getFileName().toString(),
         "sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
         "coverage", List.of(coverage.south(), coverage.west(), coverage.north(), coverage.east()), "complete", true);
      Path manifest = temp.resolve("manifest-" + counter++ + ".json");
      Files.writeString(manifest, new Gson().toJson(Map.of("schemaVersion", 1, "packages", List.of(item))));
      return TellusOsmSiteSource.load(manifest);
   }
   private static Map<String, Object> feature(String id, double west, double south, double east, double north,
      Map<String, String> extraTags) {
      var tags = new java.util.HashMap<>(extraTags); tags.put("leisure", "park");
      double[][] ring = {{west, south}, {east, south}, {east, north}, {west, north}, {west, south}};
      return Map.of("type", "Feature", "id", id, "properties", Map.of("source_tags", tags),
         "geometry", Map.of("type", "Polygon", "coordinates", new double[][][]{ring}));
   }
   private static void restore(String key, String value) {
      if (value == null) System.clearProperty(key); else System.setProperty(key, value);
   }
}
