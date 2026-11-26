package com.yucareux.tellus.world.data.osm;

import com.google.gson.Gson;
import io.github.sebasbaumh.mapbox.vectortile.VectorTile.Tile;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HexFormat;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TellusOsmBuildingSourceTest {
   private static final List<Integer> SQUARE_GEOMETRY = List.of(
      9, 200, 200,
      26, 200, 0, 0, 200, 199, 0,
      15
   );

   @TempDir
   Path tempDir;

   private String previousGameDir;
   private String previousManifest;

   @BeforeEach
   void saveProperties() {
      this.previousGameDir = System.getProperty("tellus.gameDir");
      this.previousManifest = System.getProperty(TellusBuildingHeightRasterSource.MANIFEST_PROPERTY);
      System.setProperty("tellus.gameDir", this.tempDir.toString());
      System.clearProperty(TellusBuildingHeightRasterSource.MANIFEST_PROPERTY);
   }

   @AfterEach
   void restoreProperties() {
      restoreProperty("tellus.gameDir", this.previousGameDir);
      restoreProperty(TellusBuildingHeightRasterSource.MANIFEST_PROPERTY, this.previousManifest);
   }

   @Test
   void footprintHeightFallsBackAcrossLevelAliasesInExactOrder() {
      TellusOsmBuildingSource source = new TellusOsmBuildingSource();

      OsmBuildingFeature fromBuildingLevels = parseSingle(source, "building", Map.of("building:levels", "5"));
      assertEquals(16.0, fromBuildingLevels.heightMeters(), 1.0E-9);
      assertEquals(5, fromBuildingLevels.metadata().floorCount());

      OsmBuildingFeature fromUnderscoreLevels = parseSingle(source, "building", Map.of("building_levels", "4", "building:levels", "9", "level", "8"));
      assertEquals(12.8, fromUnderscoreLevels.heightMeters(), 1.0E-9);

      OsmBuildingFeature fromFloors = parseSingle(source, "building", Map.of("floors", "3", "building_levels", "7", "building:levels", "9"));
      assertEquals(9.6, fromFloors.heightMeters(), 1.0E-9);

      OsmBuildingFeature fromNumFloors = parseSingle(source, "building", Map.of("num_floors", "6", "floors", "3", "building:levels", "9"));
      assertEquals(19.2, fromNumFloors.heightMeters(), 1.0E-9);

      OsmBuildingFeature fromLevel = parseSingle(source, "building", Map.of("level", "2"));
      assertEquals(6.4, fromLevel.heightMeters(), 1.0E-9);

      OsmBuildingFeature fallback = parseSingle(source, "building", Map.of("building:levels", "0", "level", "-1"));
      assertEquals(6.0, fallback.heightMeters(), 1.0E-9);
   }

   @Test
   void partHeightAndMinHeightFallBackAcrossLevelAliases() {
      TellusOsmBuildingSource source = new TellusOsmBuildingSource();

      OsmBuildingFeature partLevels = parseSingle(source, "building_part",
         Map.of("building_id", "b-1", "building:levels", "4", "building:min_level", "1"));
      assertEquals(OsmBuildingKind.PART, partLevels.kind());
      assertEquals(12.8, partLevels.heightMeters(), 1.0E-9);
      assertEquals(3.2, partLevels.minHeightMeters(), 1.0E-9);

      OsmBuildingFeature partMinLevelPriority = parseSingle(source, "building_part",
         Map.of("building_id", "b-2", "building:levels", "5", "min_level", "2", "building:min_level", "1"));
      assertEquals(16.0, partMinLevelPriority.heightMeters(), 1.0E-9);
      assertEquals(6.4, partMinLevelPriority.minHeightMeters(), 1.0E-9);

      OsmBuildingFeature partMinFloorPriority = parseSingle(source, "building_part",
         Map.of("building_id", "b-3", "floors", "4", "min_floor", "1.5", "min_level", "3"));
      assertEquals(12.8, partMinFloorPriority.heightMeters(), 1.0E-9);
      assertEquals(4.8, partMinFloorPriority.minHeightMeters(), 1.0E-9);

      OsmBuildingFeature partFallback = parseSingle(source, "building_part", Map.of("building_id", "b-4"));
      assertEquals(4.0, partFallback.heightMeters(), 1.0E-9);
      assertEquals(0.0, partFallback.minHeightMeters(), 1.0E-9);
   }

   @Test
   void explicitHeightAndMinHeightTakePriorityOverLevelAliases() {
      TellusOsmBuildingSource source = new TellusOsmBuildingSource();

      OsmBuildingFeature explicitFootprint = parseSingle(source, "building",
         Map.of("height", "25.5", "num_floors", "2", "building:levels", "3"));
      assertEquals(25.5, explicitFootprint.heightMeters(), 1.0E-9);

      OsmBuildingFeature invalidHeightFallsBack = parseSingle(source, "building",
         Map.of("height", "-4", "building:levels", "3"));
      assertEquals(9.6, invalidHeightFallsBack.heightMeters(), 1.0E-9);

      OsmBuildingFeature explicitMinHeight = parseSingle(source, "building_part",
         Map.of("height", "18.0", "min_height", "5.0", "min_floor", "1", "building:min_level", "2"));
      assertEquals(18.0, explicitMinHeight.heightMeters(), 1.0E-9);
      assertEquals(5.0, explicitMinHeight.minHeightMeters(), 1.0E-9);
   }

   @Test
   void heightRasterOverrideRemainsAuthoritativeAfterLevelAliasParsing() throws Exception {
      Path manifest = writeCnbhManifestCoveringTile14(8192, 8192, 24.0f);
      System.setProperty(TellusBuildingHeightRasterSource.MANIFEST_PROPERTY, manifest.toString());
      TellusOsmBuildingSource source = new TellusOsmBuildingSource();

      OsmBuildingTile parsed = parseTile(source, "building", Map.of("building:levels", "3"));
      List<OsmBuildingFeature> features = new ArrayList<>(parsed.features());
      assertEquals(1, features.size());
      assertEquals(9.6, features.get(0).heightMeters(), 1.0E-9);

      source.applyHeightRasters(features);
      assertEquals(24.0, features.get(0).heightMeters(), 1.0E-9);
      assertEquals("CNBH", features.get(0).heightSource());
   }

   private static OsmBuildingFeature parseSingle(
      TellusOsmBuildingSource source, String layerName, Map<String, Object> tags
   ) {
      OsmBuildingTile tile = parseTile(source, layerName, tags);
      assertEquals(1, tile.features().size());
      return tile.features().get(0);
   }

   private static OsmBuildingTile parseTile(
      TellusOsmBuildingSource source, String layerName, Map<String, Object> tags
   ) {
      Tile.Layer.Builder layer = Tile.Layer.newBuilder()
         .setName(layerName)
         .setVersion(2)
         .setExtent(4096);
      Tile.Feature.Builder feature = Tile.Feature.newBuilder()
         .setId(42L)
         .setType(Tile.GeomType.POLYGON)
         .addAllGeometry(SQUARE_GEOMETRY);
      int idx = 0;
      for (Map.Entry<String, Object> entry : tags.entrySet()) {
         layer.addKeys(entry.getKey());
         layer.addValues(toValue(entry.getValue()));
         feature.addTags(idx);
         feature.addTags(idx);
         idx++;
      }
      layer.addFeatures(feature);
      byte[] payload = Tile.newBuilder().addLayers(layer).build().toByteArray();
      return source.parseVectorTile(payload, 14, 8192, 8192);
   }

   private static Tile.Value toValue(Object value) {
      if (value instanceof Number n) {
         return Tile.Value.newBuilder().setDoubleValue(n.doubleValue()).build();
      }
      return Tile.Value.newBuilder().setStringValue(String.valueOf(value)).build();
   }

   private Path writeCnbhManifestCoveringTile14(int tileX, int tileY, float heightMeters) throws Exception {
      double n = 1 << 14;
      double west = tileX / n * 360.0 - 180.0;
      double east = (tileX + 1) / n * 360.0 - 180.0;
      double north = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1.0 - 2.0 * tileY / n))));
      double south = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1.0 - 2.0 * (tileY + 1) / n))));
      double stepLon = (east - west) / 16.0;
      double stepLat = (north - south) / 16.0;

      float[] grid = new float[256 * 256];
      Arrays.fill(grid, Float.NaN);
      for (int r = 0; r < 16; r++) {
         for (int c = 0; c < 16; c++) {
            grid[r * 256 + c] = heightMeters;
         }
      }
      ByteBuffer raw = ByteBuffer.allocate(256 * 256 * 4).order(ByteOrder.LITTLE_ENDIAN);
      raw.asFloatBuffer().put(grid);
      ByteArrayOutputStream gzipOut = new ByteArrayOutputStream();
      try (GZIPOutputStream gzip = new GZIPOutputStream(gzipOut)) {
         gzip.write(raw.array());
      }
      byte[] compressed = gzipOut.toByteArray();
      Path blockPath = this.tempDir.resolve("cnbh-0-0.f32.gz");
      Files.write(blockPath, compressed);
      String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(compressed));

      Map<String, Object> dataset = new LinkedHashMap<>();
      dataset.put("id", "cnbh-test");
      dataset.put("source", "CNBH");
      dataset.put("crs", "EPSG:4326");
      dataset.put("width", 16);
      dataset.put("height", 16);
      dataset.put("transform", new double[]{stepLon, 0.0, west, 0.0, -stepLat, north});
      dataset.put("blocks", Map.of("0/0", Map.of("path", blockPath.getFileName().toString(), "sha256", sha)));

      Path manifest = this.tempDir.resolve("cnbh-manifest.json");
      Files.writeString(manifest, new Gson().toJson(Map.of(
         "schemaVersion", 1,
         "blockSize", 256,
         "encoding", "float32-le-gzip",
         "datasets", List.of(dataset)
      )));
      return manifest;
   }

   private static void restoreProperty(String key, String value) {
      if (value == null) System.clearProperty(key);
      else System.setProperty(key, value);
   }
}
