package com.yucareux.tellus.world.data.osm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TellusBuildingHeightOverridesTest {
   @TempDir
   Path tempDir;

   @Test
   void choosesCnbhBeforeBhdsIEvenWhenCoverageIsPartial() throws Exception {
      Path path = this.tempDir.resolve("height-overrides.json");
      Files.writeString(path, """
         {
           "schemaVersion": 1,
           "primarySource": "CNBH-10m",
           "fallbackSource": "BHDSI",
           "entries": {
             "campus-a": {"cnbhMeters": 14.5, "cnbhCoverage": 0.42, "bhdsiMeters": 22.0}
           }
         }
         """);

      TellusBuildingHeightOverrides overrides = TellusBuildingHeightOverrides.load(path);
      OsmBuildingFeature feature = feature("campus-a", 10L);
      TellusBuildingHeightOverrides.Resolved resolved = overrides.resolve(feature);

      assertEquals(14.5, resolved.heightMeters(), 1.0E-9);
      assertEquals("CNBH", resolved.source());
      assertEquals(0.42, resolved.cnbhCoverage(), 1.0E-9);
   }

   @Test
   void fallsBackToBhdsiOnlyWhenCnbhAggregateIsEmpty() throws Exception {
      Path path = this.tempDir.resolve("height-overrides.json");
      Files.writeString(path, """
         {"entries": {
           "campus-b": {"cnbhMeters": null, "bhdsiMeters": 18.0},
           "campus-c": {"cnbhMeters": 0, "bhdsiMeters": -1},
           "feature:12": {"cnbhMeters": 16.0}
         }}
         """);

      TellusBuildingHeightOverrides overrides = TellusBuildingHeightOverrides.load(path);

      TellusBuildingHeightOverrides.Resolved fallback = overrides.resolve(feature("campus-b", 11L));
      assertEquals(18.0, fallback.heightMeters(), 1.0E-9);
      assertEquals("BHDSI_fallback", fallback.source());
      assertNull(overrides.resolve(feature("campus-c", 13L)));
      assertEquals(16.0, overrides.resolve(feature("missing", 12L)).heightMeters(), 1.0E-9);
   }

   @Test
   void copiedFeatureCarriesSelectedSource() {
      OsmBuildingFeature feature = feature("campus-a", 20L);
      OsmBuildingFeature resolved = feature.withHeightMeters(21.0, "BHDSI_fallback");

      assertEquals(21.0, resolved.heightMeters(), 1.0E-9);
      assertEquals("BHDSI_fallback", resolved.heightSource());
      assertEquals("OVERTURE", feature.heightSource());
   }

   private static OsmBuildingFeature feature(String buildingId, long featureId) {
      OsmBuildingMetadata metadata = new OsmBuildingMetadata(
         "building", null, "education", null, 2,
         null, null, null, null, null
      );
      return new OsmBuildingFeature(
         OsmBuildingKind.FOOTPRINT,
         featureId,
         buildingId,
         false,
         metadata,
         6.0,
         0.0,
         new double[][]{{104.0, 104.001, 104.001, 104.0, 104.0}},
         new double[][]{{30.6, 30.6, 30.601, 30.601, 30.6}}
      );
   }
}
