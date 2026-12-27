package com.yucareux.tellus.world.data.osm;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/**
 * Opt-in external-asset audit of EVERY regional Overture footprint, not eight named examples.
 * Python independently reconstructs whole raw-MVT footprints and samples the original GeoTIFFs.
 * This test directly calls the actual runtime source for every geometry, twice with unrelated IDs.
 * No Minecraft bootstrap, registry, Tellus logger, network, deployment or world write is involved.
 *
 * <p>Enable with -Dtellus.heightRaster.audit=true. Optional properties:
 * tellus.heightRaster.auditReference, tellus.heightRaster.auditManifest,
 * tellus.heightRaster.auditOutput (fresh JSON inside the assigned audit output subtree).
 */
@EnabledIfSystemProperty(named = "tellus.heightRaster.audit", matches = "true")
class BuildingHeightRegionalRuntimeAuditTest {
    private static final Path ROOT = Path.of("/home/void0312/Workshop/output/tellus-wangjiang-campus-radius1km-20261115");
    private static final Path AUDIT = ROOT.resolve("verification/height-raster-regional-audit");
    private static final String STADIUM = "62ffb211-17b5-4efb-9d05-b7d508ed3db9";
    private static final double COVERAGE_TOLERANCE = 1.0E-5;

    @Test
    @Timeout(240)
    void allRegionalFootprintsMatchOriginalRasterReferenceIncludingCompletelyUnknownIds() throws Exception {
        Path referencePath = configured("tellus.heightRaster.auditReference", AUDIT.resolve("reference.json"));
        Path manifest = configured("tellus.heightRaster.auditManifest", ROOT.resolve("client/game/tellus/data/building-heights/rasters/manifest.json"));
        Path output = configured("tellus.heightRaster.auditOutput", AUDIT.resolve("java-runtime-audit.json"));
        assertTrue(output.startsWith(AUDIT.toAbsolutePath().normalize()), "audit report must stay inside assigned output subtree");
        assertFalse(Files.exists(output), "fresh audit report required; set tellus.heightRaster.auditOutput for reruns");
        assertTrue(Files.isRegularFile(referencePath), "run tools/audit_building_height_region.py first");
        assertTrue(Files.isRegularFile(manifest), "converted complete raster manifest required");
        JsonObject reference;
        try (var reader = Files.newBufferedReader(referencePath)) {
            reference = JsonParser.parseReader(reader).getAsJsonObject();
        }
        JsonArray buildings = reference.getAsJsonArray("buildings");
        JsonObject summary = reference.getAsJsonObject("summary");
        assertEquals(summary.get("regionalWholeFootprintRecords").getAsInt(), buildings.size());
        assertTrue(buildings.size() >= 1000, "the full region population, not an eight-building allowlist, is required");
        assertTrue(summary.get("geojsonOvertureRecords").getAsInt() >= 1000);
        var source = TellusBuildingHeightRasterSource.load(manifest);
        var unknownIdSource = TellusBuildingHeightRasterSource.load(manifest);
        assertTrue(source.enabled());
        assertEquals(manifest, source.manifestPath());
        Map<String, Integer> expectedCounts = new TreeMap<>();
        for (var entry : summary.getAsJsonObject("sourceCounts").entrySet()) expectedCounts.put(entry.getKey(), entry.getValue().getAsInt());
        Map<String, Integer> actualCounts = new TreeMap<>(), unknownCounts = new TreeMap<>();
        List<Map<String, Object>> records = new ArrayList<>(), mismatches = new ArrayList<>();
        Map<String, Object> stadium = null;
        double maximumCoverageDifference = 0;
        int ordinal = 0;
        for (JsonElement element : buildings) {
            JsonObject row = element.getAsJsonObject();
            String id = row.get("buildingId").getAsString();
            String layer = row.get("layer").getAsString();
            String expectedSource = row.get("source").getAsString();
            double expectedHeight = row.get("heightMeters").getAsDouble();
            double expectedCoverage = row.get("cnbhCoverage").getAsDouble();
            OsmBuildingFeature feature = feature(row, id, ++ordinal);
            OsmBuildingFeature unlisted = feature(row, "regional-audit-unknown:" + layer + ":" + id, -ordinal);
            Map<String, Object> record = new LinkedHashMap<>();
            record.put("buildingId", id); record.put("layer", layer);
            record.put("name", row.has("name") && !row.get("name").isJsonNull() ? row.get("name").getAsString() : null);
            record.put("expectedSource", expectedSource); record.put("expectedHeightMeters", expectedHeight);
            record.put("expectedCnbhCoverage", expectedCoverage);
            try {
                var actual = source.resolve(feature);
                // Separate source/cache ensures every geometry is first seen with an unknown identity.
                var renamed = unknownIdSource.resolve(unlisted);
                String actualSource = actual == null ? "OVERTURE" : actual.source();
                String renamedSource = renamed == null ? "OVERTURE" : renamed.source();
                actualCounts.merge(actualSource, 1, Integer::sum);
                unknownCounts.merge(renamedSource, 1, Integer::sum);
                record.put("actualJavaSource", actualSource);
                record.put("unknownIdJavaSource", renamedSource);
                record.put("actualJavaHeightMeters", actual == null ? feature.heightMeters() : actual.heightMeters());
                record.put("actualJavaCnbhCoverage", actual == null ? 0.0 : actual.cnbhCoverage());
                List<String> failures = new ArrayList<>();
                if (!expectedSource.equals(actualSource)) failures.add("source differs");
                if (!actualSource.equals(renamedSource)) failures.add("renaming building ID changed source");
                if (expectedSource.equals("OVERTURE")) {
                    if (actual != null || renamed != null) failures.add("both-empty footprints must resolve null");
                    if (Double.compare(expectedHeight, feature.heightMeters()) != 0) failures.add("original Overture height was not retained");
                } else {
                    if (actual == null || renamed == null) failures.add("positive footprint unexpectedly empty");
                    else {
                        if (Float.floatToIntBits((float)expectedHeight) != Float.floatToIntBits((float)actual.heightMeters())) failures.add("selected float32 height differs");
                        if (Double.compare(actual.heightMeters(), renamed.heightMeters()) != 0) failures.add("renaming building ID changed selected height");
                        double difference = Math.abs(expectedCoverage - actual.cnbhCoverage());
                        maximumCoverageDifference = Math.max(maximumCoverageDifference, difference);
                        record.put("coverageDifference", difference);
                        if (difference > COVERAGE_TOLERANCE) failures.add("CNBH coverage differs beyond 1e-5");
                        if (Double.compare(actual.cnbhCoverage(), renamed.cnbhCoverage()) != 0) failures.add("renaming building ID changed coverage");
                        if (expectedCoverage > 0 && !actual.source().equals("CNBH")) failures.add("partial positive CNBH incorrectly fell back");
                    }
                }
                record.put("mismatches", failures);
                if (!failures.isEmpty()) mismatches.add(record);
            } catch (RuntimeException exception) {
                actualCounts.merge("ERROR", 1, Integer::sum);
                record.put("exception", exception.toString());
                mismatches.add(record);
            }
            records.add(record);
            if (id.equals(STADIUM)) stadium = record;
        }
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("status", mismatches.isEmpty() && expectedCounts.equals(actualCounts) && expectedCounts.equals(unknownCounts) ? "PASS" : "FAIL");
        report.put("createdAt", Instant.now().toString()); report.put("scope", "all whole-footprint regional records; original and unrelated identities through actual Java raster source");
        report.put("reference", referencePath.toString()); report.put("referenceSha256", sha256(referencePath));
        report.put("manifest", manifest.toString()); report.put("manifestSha256", sha256(manifest));
        report.put("regionalBuildingsCalled", buildings.size()); report.put("unknownIdentityBuildingsCalled", buildings.size());
        report.put("expectedSourceCounts", expectedCounts); report.put("actualJavaCounts", actualCounts); report.put("unknownIdActualJavaCounts", unknownCounts);
        report.put("coverageAbsoluteTolerance", COVERAGE_TOLERANCE); report.put("maximumCoverageDifference", maximumCoverageDifference);
        report.put("medianModeComparison", "selected float32 bits must be identical to original-raster Python reference");
        report.put("stadium", stadium); report.put("mismatchCount", mismatches.size()); report.put("mismatches", mismatches); report.put("buildings", records);
        Files.createDirectories(output.getParent());
        assertTrue(output.getParent().toRealPath().startsWith(AUDIT.toRealPath()), "output parent resolves outside audit subtree");
        Files.writeString(output, new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(report) + "\n", StandardOpenOption.CREATE_NEW);
        System.out.println("BUILDING_HEIGHT_REGIONAL_RUNTIME_AUDIT " + output + " actualJavaCounts=" + actualCounts + " mismatches=" + mismatches.size());
        assertNotNull(stadium, "the体育馆 regression must be present in full-region audit");
        assertEquals("CNBH", stadium.get("actualJavaSource"));
        assertEquals(12.555804, ((Number)stadium.get("actualJavaHeightMeters")).doubleValue(), 1.0E-6);
        assertEquals(0.992138, ((Number)stadium.get("actualJavaCnbhCoverage")).doubleValue(), 2.0E-5);
        assertEquals(expectedCounts, actualCounts, "all-region runtime source populations differ");
        assertEquals(expectedCounts, unknownCounts, "unlisted identities must yield the same full-region source populations");
        assertTrue(mismatches.isEmpty(), () -> "regional raster mismatches: " + mismatches.stream().limit(15).toList() + "; full report " + output);
    }

    private static Path configured(String property, Path fallback) {
        return Path.of(System.getProperty(property, fallback.toString())).toAbsolutePath().normalize();
    }

    private static String sha256(Path path) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }

    private static OsmBuildingFeature feature(JsonObject row, String id, long featureId) {
        JsonObject geometry = row.getAsJsonObject("footprint");
        JsonArray coordinates = geometry.getAsJsonArray("coordinates");
        List<JsonArray> rings = new ArrayList<>();
        switch (geometry.get("type").getAsString()) {
            case "Polygon" -> { for (var ring : coordinates) rings.add(ring.getAsJsonArray()); }
            case "MultiPolygon" -> { for (var polygon : coordinates) for (var ring : polygon.getAsJsonArray()) rings.add(ring.getAsJsonArray()); }
            default -> throw new IllegalArgumentException("polygonal complete footprint required");
        }
        double[][] longitudes = new double[rings.size()][], latitudes = new double[rings.size()][];
        for (int ring = 0; ring < rings.size(); ring++) {
            longitudes[ring] = new double[rings.get(ring).size()];
            latitudes[ring] = new double[longitudes[ring].length];
            for (int i = 0; i < longitudes[ring].length; i++) {
                JsonArray point = rings.get(ring).get(i).getAsJsonArray();
                longitudes[ring][i] = point.get(0).getAsDouble(); latitudes[ring][i] = point.get(1).getAsDouble();
            }
        }
        var metadata = new OsmBuildingMetadata("building", null, null, null, 1, null, null, null, null, null);
        return new OsmBuildingFeature(row.get("layer").getAsString().equals("building_part") ? OsmBuildingKind.PART : OsmBuildingKind.FOOTPRINT,
            featureId, id, false, metadata, row.get("originalOvertureHeightMeters").getAsDouble(),
            row.get("originalMinHeightMeters").getAsDouble(), longitudes, latitudes);
    }
}
