package com.yucareux.tellus.world.data.osm;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellus.platform.TellusPlatform;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Optional CNBH-first height overrides for Overture building features.
 *
 * The index is intentionally a separate generated artifact: the mod does not
 * ship the 11 GB national raster set. A preprocessing job creates a compact
 * JSON index keyed by Overture building_id (or feature:<id>), with CNBH as the
 * primary value and BHDSI as the fallback value.
 */
public final class TellusBuildingHeightOverrides {
   private static final String PROPERTY = "tellus.buildings.heightOverrides";
   private static final String DEFAULT_FILE = "tellus/data/building-heights/height-overrides.json";
   private static final Logger LOGGER = Logger.getLogger(TellusBuildingHeightOverrides.class.getName());
   private final Path path;
   private final Map<String, Entry> entries;

   private TellusBuildingHeightOverrides(Path path, Map<String, Entry> entries) {
      this.path = path;
      this.entries = entries;
   }

   public static TellusBuildingHeightOverrides loadConfigured() {
      String configured = System.getProperty(PROPERTY);
      Path path = configured == null || configured.isBlank()
         ? TellusPlatform.gameDir().resolve(DEFAULT_FILE)
         : Path.of(configured);
      return load(path);
   }

   public static TellusBuildingHeightOverrides load(Path path) {
      if (path == null || !Files.isRegularFile(path)) {
         return new TellusBuildingHeightOverrides(path, Map.of());
      }

      try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
         JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
         JsonElement entriesElement = root.get("entries");
         if (entriesElement == null || !entriesElement.isJsonObject()) {
            throw new IOException("missing object field 'entries'");
         }

         Map<String, Entry> parsed = new HashMap<>();
         for (Map.Entry<String, JsonElement> item : entriesElement.getAsJsonObject().entrySet()) {
            if (!item.getValue().isJsonObject()) {
               continue;
            }
            JsonObject value = item.getValue().getAsJsonObject();
            Double cnbh = finitePositive(value, "cnbhMeters");
            Double cnbhCoverage = finiteFraction(value, "cnbhCoverage");
            Double bhdsi = finitePositive(value, "bhdsiMeters");
            if (cnbh != null || bhdsi != null) {
               parsed.put(item.getKey(), new Entry(cnbh, cnbhCoverage, bhdsi));
            }
         }
         LOGGER.info(() -> "Loaded " + parsed.size() + " building height overrides from " + path + " (CNBH primary, BHDSI fallback)");
         return new TellusBuildingHeightOverrides(path, Collections.unmodifiableMap(parsed));
      } catch (Exception error) {
         LOGGER.log(Level.WARNING, "Ignoring invalid building height override index " + path, error);
         return new TellusBuildingHeightOverrides(path, Map.of());
      }
   }

   public boolean enabled() {
      return !this.entries.isEmpty();
   }

   public Path path() {
      return this.path;
   }

   public Resolved resolve(OsmBuildingFeature feature) {
      Entry entry = null;
      if (feature.buildingId() != null) {
         entry = this.entries.get(feature.buildingId());
      }
      if (entry == null) {
         entry = this.entries.get("feature:" + feature.featureId());
      }
      if (entry == null) {
         entry = this.entries.get(Long.toString(feature.featureId()));
      }
      if (entry == null) {
         return null;
      }
      if (entry.cnbhMeters() != null) {
         return new Resolved(entry.cnbhMeters(), "CNBH", entry.cnbhCoverage());
      }
      if (entry.bhdsiMeters() != null) {
         return new Resolved(entry.bhdsiMeters(), "BHDSI_fallback", null);
      }
      return null;
   }

   private static Double finiteFraction(JsonObject object, String name) {
      JsonElement element = object.get(name);
      if (element == null || element.isJsonNull() || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
         return null;
      }
      double value = element.getAsDouble();
      return Double.isFinite(value) && value >= 0.0 && value <= 1.0 ? value : null;
   }

   private static Double finitePositive(JsonObject object, String name) {
      JsonElement element = object.get(name);
      if (element == null || element.isJsonNull() || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
         return null;
      }
      double value = element.getAsDouble();
      return Double.isFinite(value) && value > 0.0 ? value : null;
   }

   public record Resolved(double heightMeters, String source, Double cnbhCoverage) {
   }

   private record Entry(Double cnbhMeters, Double cnbhCoverage, Double bhdsiMeters) {
   }
}
