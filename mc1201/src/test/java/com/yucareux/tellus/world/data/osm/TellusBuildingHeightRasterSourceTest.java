package com.yucareux.tellus.world.data.osm;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TellusBuildingHeightRasterSourceTest {
    @TempDir Path temp;
    private int files;
    // Exact binary angular step makes analytic equal-area/tie fixtures reproducible.
    private static final double STEP = 1.0 / 1024;
    private static final OsmBuildingMetadata METADATA = new OsmBuildingMetadata(
        "building", null, "education", null, 6, null, null, null, null, null);

    @Test void absentManifestDisablesWithoutInitializingMinecraftOrTellus() {
        Path missing = temp.resolve("missing.json");
        var source = TellusBuildingHeightRasterSource.load(missing);
        assertFalse(source.enabled());
        assertEquals(missing.toAbsolutePath(), source.manifestPath());
        assertNull(source.resolve(rect(grid("empty", "CNBH", 2, 2), 912345, 0, 0, 1, 1)));
        assertEquals(0, source.stats().uniqueResolved());
    }

    @Test void configuredExplicitPathDoesNotNeedGamePlatform() throws Exception {
        Spec spec = grid("arbitrary", "CNBH", 1, 1);
        put(spec, 0, 0, 19);
        Path manifest = manifest(spec);
        String previous = System.getProperty(TellusBuildingHeightRasterSource.MANIFEST_PROPERTY);
        try {
            System.setProperty(TellusBuildingHeightRasterSource.MANIFEST_PROPERTY, manifest.toString());
            assertEquals(19, TellusBuildingHeightRasterSource.loadConfigured().resolve(rect(spec, 8765, 0, 0, 1, 1)).heightMeters());
        } finally {
            if (previous == null) System.clearProperty(TellusBuildingHeightRasterSource.MANIFEST_PROPERTY);
            else System.setProperty(TellusBuildingHeightRasterSource.MANIFEST_PROPERTY, previous);
        }
    }

    @Test void arbitraryUnknownIdsResolveAndCacheByGeometryNotId() throws Exception {
        Spec spec = grid("not-eight-buildings", "CNBH", 2, 1);
        put(spec, 0, 0, 11); put(spec, 0, 1, 29);
        var source = TellusBuildingHeightRasterSource.load(manifest(spec));
        var a = rect(spec, 100, 0, 0, 1, 1);
        assertEquals(11, source.resolve(a).heightMeters());
        assertEquals(11, source.resolve(rect(spec, -887766, 0, 0, 1, 1)).heightMeters());
        assertEquals(29, source.resolve(rect(spec, 100, 1, 0, 2, 1)).heightMeters());
        assertEquals(3, source.stats().requests());
        assertEquals(2, source.stats().uniqueResolved());
        assertEquals(2, source.stats().cnbhResolved());
        assertEquals(1, source.stats().geometryCacheHits());
        assertEquals(1, source.stats().blockLoads());
    }

    @Test void partialCnbhWinsWithoutReadingEvenABrokenBhdsiBlock() throws Exception {
        Spec c = grid("c", "CNBH", 2, 2), b = grid("b", "BHDSI", 2, 2);
        put(c, 0, 0, 12);
        b.refs.put("0/0", Map.of("path", "missing-bhdsi.f32.gz", "sha256", "a".repeat(64)));
        var result = TellusBuildingHeightRasterSource.load(manifest(c, b)).resolve(rect(c, 99, 0, 0, 2, 2));
        assertEquals("CNBH", result.source()); assertEquals(12, result.heightMeters());
        assertEquals(.25, result.cnbhCoverage(), 1E-9);
    }

    @Test void genuinelyEmptyBothSourcesReturnsNullAndCachesTheEmptyGeometry() throws Exception {
        Spec c = grid("c", "CNBH", 2, 2), b = grid("b", "BHDSI", 2, 2);
        var source = TellusBuildingHeightRasterSource.load(manifest(c, b));
        assertTrue(source.enabled());
        assertNull(source.resolve(rect(c, 1, 0, 0, 1, 1)));
        assertNull(source.resolve(rect(c, 2, 0, 0, 1, 1)));
        assertEquals(1, source.stats().uniqueResolved()); assertEquals(1, source.stats().emptyResolved());
        assertEquals(0, source.stats().blockLoads());
    }

    @Test void emptyCnbhFallsBackToAreaWeightedBhdsiMode() throws Exception {
        Spec c = grid("c", "CNBH", 3, 1), b = grid("b", "BHDSI", 3, 1);
        put(b, 0, 0, 18); put(b, 0, 1, 21); put(b, 0, 2, 21);
        var result = TellusBuildingHeightRasterSource.load(manifest(c, b)).resolve(rect(c, 42, .1, 0, 2.3, 1));
        assertEquals("BHDSI_fallback", result.source()); assertEquals(21, result.heightMeters());
        assertEquals(0, result.cnbhCoverage());
    }

    @Test void bhdsiModeWeightsAreaRatherThanPixelCounts() throws Exception {
        Spec b = grid("b", "BHDSI", 3, 1);
        put(b, 0, 0, 18); put(b, 0, 1, 21); put(b, 0, 2, 21);
        // Two tiny 21m intersections and one full 18m cell.
        var feature = polygon(b, 6, new double[][]{{0, 0}, {1.125, 0}, {1.125, .125},
            {2.125, .125}, {2.125, .25}, {1, .25}, {1, 1}, {0, 1}, {0, 0}});
        assertEquals(18, TellusBuildingHeightRasterSource.load(manifest(b)).resolve(feature).heightMeters());
    }

    @Test void weightedMedianUsesIntersectionAreasNotAnUnweightedMedian() throws Exception {
        Spec c = grid("c", "CNBH", 4, 1);
        for (int col = 0; col < 4; col++) put(c, 0, col, (col + 1) * 10);
        var result = TellusBuildingHeightRasterSource.load(manifest(c)).resolve(rect(c, 1234567, .9, 0, 3.05, 1));
        assertEquals(20, result.heightMeters()); assertEquals(1, result.cnbhCoverage(), 1E-9);
    }

    @Test void exactHalfWeightedMedianChoosesLowerValue() throws Exception {
        Spec c = grid("c", "CNBH", 2, 1); put(c, 0, 0, 10); put(c, 0, 1, 20);
        assertEquals(10, TellusBuildingHeightRasterSource.load(manifest(c)).resolve(rect(c, 3, 0, 0, 2, 1)).heightMeters());
    }

    @Test void equalAreaBhdsiModeTieChoosesLowerValue() throws Exception {
        Spec b = grid("b", "BHDSI", 2, 1); put(b, 0, 0, 20); put(b, 0, 1, 10);
        assertEquals(10, TellusBuildingHeightRasterSource.load(manifest(b)).resolve(rect(b, 3, 0, 0, 2, 1)).heightMeters());
    }

    @Test void holesUseEvenOddFillIndependentOfRingWinding() throws Exception {
        Spec c = grid("c", "CNBH", 3, 3);
        for (int r = 0; r < 3; r++) for (int col = 0; col < 3; col++) put(c, r, col, 10);
        put(c, 1, 1, 99);
        var feature = polygon(c, 3, rectangle(0, 0, 3, 3), rectangle(1, 1, 2, 2));
        var result = TellusBuildingHeightRasterSource.load(manifest(c)).resolve(feature);
        assertEquals(10, result.heightMeters()); assertEquals(1, result.cnbhCoverage(), 1E-9);
        Spec onlyHole = grid("hole-only", "CNBH", 3, 3); put(onlyHole, 1, 1, 99);
        assertNull(TellusBuildingHeightRasterSource.load(manifest(onlyHole)).resolve(feature));
    }

    @Test void concaveFootprintDoesNotSampleItsBoundingBoxNotch() throws Exception {
        Spec c = grid("c", "CNBH", 3, 3);
        for (int r = 0; r < 3; r++) for (int col = 0; col < 3; col++) put(c, r, col, r == 0 || col == 0 ? 17 : 99);
        var feature = polygon(c, 3, new double[][]{{0, 0}, {3, 0}, {3, 1}, {1, 1}, {1, 3}, {0, 3}, {0, 0}});
        var result = TellusBuildingHeightRasterSource.load(manifest(c)).resolve(feature);
        assertEquals(17, result.heightMeters()); assertEquals(1, result.cnbhCoverage(), 1E-9);
    }

    @Test void disconnectedFootprintComponentsBothContribute() throws Exception {
        Spec c = grid("c", "CNBH", 4, 1); put(c, 0, 0, 12); put(c, 0, 3, 28);
        var result = TellusBuildingHeightRasterSource.load(manifest(c)).resolve(
            polygon(c, 55, rectangle(0, 0, .5, 1), rectangle(3, 0, 4, 1)));
        assertEquals(28, result.heightMeters()); assertEquals(1, result.cnbhCoverage(), 1E-9);
    }

    @Test void footprintCrossesBlock256Boundary() throws Exception {
        Spec c = grid("c", "CNBH", 258, 1); put(c, 0, 255, 12); put(c, 0, 256, 24);
        var source = TellusBuildingHeightRasterSource.load(manifest(c));
        var result = source.resolve(rect(c, 99, 255.25, 0, 256.5, 1));
        assertEquals(12, result.heightMeters()); assertEquals(1, result.cnbhCoverage(), 1E-9);
        assertEquals(2, source.stats().cachedBlocks());
    }

    @Test void outOfRasterEdgeAndPaddingAreNotSampled() throws Exception {
        Spec c = grid("c", "CNBH", 257, 1); put(c, 0, 256, 18);
        float[] block = c.values.get("0/1"); block[1] = 99; // Bad padding is outside dimensions and must not contribute.
        var result = TellusBuildingHeightRasterSource.load(manifest(c)).resolve(rect(c, 1, 256, 0, 258, 1));
        assertEquals(18, result.heightMeters()); assertEquals(.5, result.cnbhCoverage(), 1E-9);
    }

    @Test void nanInfinityZeroAndNegativeNeverBecomePositiveHeight() throws Exception {
        Spec c = grid("c", "CNBH", 5, 1), b = grid("b", "BHDSI", 5, 1);
        put(c, 0, 0, Float.NaN); put(c, 0, 1, Float.POSITIVE_INFINITY); put(c, 0, 2, 0);
        put(c, 0, 3, -2); put(c, 0, 4, Float.NEGATIVE_INFINITY);
        for (int col = 0; col < 5; col++) put(b, 0, col, 23);
        var result = TellusBuildingHeightRasterSource.load(manifest(c, b)).resolve(rect(c, 333, 0, 0, 5, 1));
        assertEquals(23, result.heightMeters()); assertEquals("BHDSI_fallback", result.source());
    }

    @Test void overlappingDatasetsOnlyFillPreviouslyEmptyPositiveArea() throws Exception {
        Spec a = grid("a", "CNBH", 2, 1), b = grid("b", "CNBH", 2, 1);
        put(a, 0, 0, 12); put(b, 0, 0, 99); put(b, 0, 1, 24);
        var result = TellusBuildingHeightRasterSource.load(manifest(a, b)).resolve(rect(a, 9, 0, 0, 1.9, 1));
        assertEquals(12, result.heightMeters()); assertEquals(1, result.cnbhCoverage(), 1E-9);
    }

    @Test void touchingBhdsiDatasetsCombineWeightedModeAcrossTheirEdge() throws Exception {
        Spec a = grid("left", "BHDSI", 1, 1), b = grid("right", "BHDSI", 1, 1);
        b.affine[2] += STEP; put(a, 0, 0, 15); put(b, 0, 0, 27);
        var result = TellusBuildingHeightRasterSource.load(manifest(a, b)).resolve(rect(a, 12, .5, 0, 2, 1));
        assertEquals(27, result.heightMeters()); assertEquals("BHDSI_fallback", result.source());
    }

    @Test void listedMissingBlockIsAnErrorNotBhdsiFallback() throws Exception {
        Spec c = grid("c", "CNBH", 1, 1), b = grid("b", "BHDSI", 1, 1); put(b, 0, 0, 25);
        c.refs.put("0/0", Map.of("path", "missing.f32.gz", "sha256", "0".repeat(64)));
        var source = TellusBuildingHeightRasterSource.load(manifest(c, b));
        var failure = assertThrows(TellusBuildingHeightRasterSource.HeightRasterException.class,
            () -> source.resolve(rect(c, 1, 0, 0, 1, 1)));
        assertTrue(failure.getMessage().contains("listed")); assertEquals(0, source.stats().bhdsiFallback());
        assertEquals(0, source.stats().cachedGeometries());
    }

    @Test void compressedShaMismatchIsAnErrorEvenWhenFallbackExists() throws Exception {
        Spec c = grid("c", "CNBH", 1, 1); put(c, 0, 0, 19); Path p = manifest(c);
        Path block = temp.resolve((String)c.refs.get("0/0").get("path"));
        Files.write(block, new byte[]{1, 2, 3});
        assertThrows(TellusBuildingHeightRasterSource.HeightRasterException.class,
            () -> TellusBuildingHeightRasterSource.load(p).resolve(rect(c, 1, 0, 0, 1, 1)));
    }

    @Test void gzipDecodedLengthIsStrictAndCorruptionIsNotEmptyData() throws Exception {
        for (int bytes : new int[]{7, 256 * 256 * 4 + 1}) {
            Spec c = grid("c" + bytes, "CNBH", 1, 1);
            byte[] compressed = gzip(new byte[bytes]);
            Path block = temp.resolve("wrong-size-" + bytes + ".gz"); Files.write(block, compressed);
            c.refs.put("0/0", Map.of("path", block.getFileName().toString(), "sha256", hash(compressed)));
            var source = TellusBuildingHeightRasterSource.load(manifest(c));
            assertThrows(TellusBuildingHeightRasterSource.HeightRasterException.class, () -> source.resolve(rect(c, bytes, 0, 0, 1, 1)));
        }
    }

    @Test void malformedGzipWithCorrectHashStillThrows() throws Exception {
        Spec c = grid("c", "CNBH", 1, 1); byte[] bytes = {1, 2, 3, 4};
        Path p = temp.resolve("not-gzip.gz"); Files.write(p, bytes);
        c.refs.put("0/0", Map.of("path", p.getFileName().toString(), "sha256", hash(bytes)));
        var source = TellusBuildingHeightRasterSource.load(manifest(c));
        assertThrows(TellusBuildingHeightRasterSource.HeightRasterException.class, () -> source.resolve(rect(c, 1, 0, 0, 1, 1)));
    }

    @Test void schemaRotationCrsAndEscapingPathsAreRejected() throws Exception {
        Spec rotated = grid("rotated", "CNBH", 2, 2); rotated.affine[1] = .1;
        assertThrows(TellusBuildingHeightRasterSource.HeightRasterException.class, () -> TellusBuildingHeightRasterSource.load(manifest(rotated)));
        Spec unknown = grid("bad-crs", "CNBH", 2, 2); unknown.crs = "EPSG:3857";
        assertThrows(TellusBuildingHeightRasterSource.HeightRasterException.class, () -> TellusBuildingHeightRasterSource.load(manifest(unknown)));
        Spec escape = grid("escape", "CNBH", 2, 2); escape.refs.put("0/0", Map.of("path", "../outside.gz", "sha256", "0".repeat(64)));
        assertThrows(TellusBuildingHeightRasterSource.HeightRasterException.class, () -> TellusBuildingHeightRasterSource.load(manifest(escape)));
        Path fractional = temp.resolve("fractional.json");
        Files.writeString(fractional, "{\"schemaVersion\":1.5,\"blockSize\":256,\"encoding\":\"float32-le-gzip\",\"datasets\":[]}");
        assertThrows(TellusBuildingHeightRasterSource.HeightRasterException.class, () -> TellusBuildingHeightRasterSource.load(fractional));
    }

    @Test void excessivePixelBudgetThrowsRatherThanSilentlyFallingBack() throws Exception {
        Spec c = grid("large", "CNBH", 2048, 2048), b = grid("b", "BHDSI", 1, 1); put(b, 0, 0, 25);
        var source = TellusBuildingHeightRasterSource.load(manifest(c, b));
        var exception = assertThrows(TellusBuildingHeightRasterSource.HeightRasterException.class,
            () -> source.resolve(rect(c, 19, 0, 0, 2048, 2048)));
        assertTrue(exception.getMessage().contains("budget")); assertEquals(0, source.stats().bhdsiFallback());
    }

    @Test void concurrentQueriesShareBoundedBlockCacheAndUniqueGeometryCounters() throws Exception {
        Spec c = grid("c", "CNBH", 1, 1); put(c, 0, 0, 16);
        var source = TellusBuildingHeightRasterSource.load(manifest(c));
        var pool = Executors.newFixedThreadPool(8);
        try {
            List<java.util.concurrent.Callable<Double>> queries = new ArrayList<>();
            for (int i = 0; i < 100; i++) { final int id = i; queries.add(() -> source.resolve(rect(c, id, 0, 0, 1, 1)).heightMeters()); }
            for (var future : pool.invokeAll(queries)) assertEquals(16, future.get());
        } finally { pool.shutdownNow(); }
        assertEquals(100, source.stats().requests()); assertEquals(1, source.stats().uniqueResolved());
        assertEquals(1, source.stats().cnbhResolved()); assertEquals(1, source.stats().blockLoads());
        assertTrue(source.stats().blockCacheBytes() <= 32L * 1024 * 1024);
    }

    @Test void decodedCacheEvictsBeyond128BlocksAndRemainsAt32MiB() throws Exception {
        Spec c = grid("many-blocks", "CNBH", 129 * 256, 1);
        for (int i = 0; i < 129; i++) put(c, 0, i * 256, 14);
        var source = TellusBuildingHeightRasterSource.load(manifest(c));
        for (int i = 0; i < 129; i++) {
            assertEquals(14, source.resolve(rect(c, i, i * 256, 0, i * 256 + 1, 1)).heightMeters());
        }
        assertEquals(129, source.stats().blockLoads());
        assertEquals(128, source.stats().cachedBlocks());
        assertEquals(32L * 1024 * 1024, source.stats().blockCacheBytes());
        assertEquals(129L, source.statistics().get("uniqueResolved"));
        assertEquals(129L, source.statistics().get("CNBH"));
    }

    @Test void aMissingSecondCnbhBlockThrowsEvenAfterPositivePartialCoverage() throws Exception {
        Spec c = grid("c", "CNBH", 258, 1); put(c, 0, 255, 18);
        c.refs.put("0/1", Map.of("path", "missing-second.gz", "sha256", "0".repeat(64)));
        var source = TellusBuildingHeightRasterSource.load(manifest(c));
        assertThrows(TellusBuildingHeightRasterSource.HeightRasterException.class,
            () -> source.resolve(rect(c, 9, 255.5, 0, 256.5, 1)));
        assertEquals(0, source.stats().uniqueResolved());
    }

    @Test void snyderUtmMatchesIndependentPyprojNorthSouthAndZoneLimits() {
        // Generated independently using pyproj 3.8.0 / WGS84, not this implementation.
        double[][] references = {
            {32648, 104.0815556, 30.6335392, 411984.40024675534, 3389349.4965444454},
            {32756, 151.2093, -33.8688, 334368.63364809693, 6250948.345385009},
            {32601, -177, 25, 500000, 2764947.7474783645},
            {32660, 177, 25, 500000.00000000256, 2764947.7474783645},
            {32701, -177, -25, 500000, 7235052.252521636},
            {32760, 177, -25, 500000.00000000256, 7235052.252521636},
            {32648, 102, 30, 210590.3467635325, 3322575.9043847634}
        };
        for (double[] expected : references) {
            var projection = TellusBuildingHeightRasterSource.Projection.parse("EPSG:" + (int)expected[0]);
            double[] point = projection.forward(expected[1], expected[2]);
            assertEquals(expected[3], point[0], .002, Arrays.toString(expected));
            assertEquals(expected[4], point[1], .002, Arrays.toString(expected));
            double[] inverse = projection.inverse(expected[3], expected[4]);
            assertEquals(expected[1], inverse[0], 3E-8); assertEquals(expected[2], inverse[1], 3E-8);
        }
    }

    @Test void utmNativeRasterResolvesAnUnknownWangjiangFootprint() throws Exception {
        Spec c = grid("full-native-utm", "CNBH", 19290, 22210);
        c.crs = "EPSG:32648"; c.affine = new double[]{10, 0, 403550, 0, -10, 3540880};
        for (int r = 15152; r <= 15154; r++) for (int col = 842; col <= 845; col++) put(c, r, col, 17.25f);
        var feature = rect(c, -876543210L, 843.125, 15153.125, 844.875, 15154.875);
        var result = TellusBuildingHeightRasterSource.load(manifest(c)).resolve(feature);
        assertEquals(17.25, result.heightMeters()); assertEquals("CNBH", result.source());
        // Native-grid and geographic-footprint straight edges differ by tiny
        // projection chord areas; allow one ppm, still 10x tighter than the
        // whole-region reference tolerance (1e-5).
        assertEquals(1, result.cnbhCoverage(), 1E-6);
    }

    private Spec grid(String id, String source, int width, int height) {
        return new Spec(id, source, width, height, new double[]{STEP, 0, 100, 0, -STEP, 31});
    }
    private static final class Spec {
        final String id, source; final int width, height;
        String crs = "EPSG:4326"; double[] affine;
        final Map<String, float[]> values = new HashMap<>();
        final Map<String, Map<String, Object>> refs = new LinkedHashMap<>();
        Spec(String id, String source, int width, int height, double[] affine) {
            this.id = id; this.source = source; this.width = width; this.height = height; this.affine = affine;
        }
    }
    private static void put(Spec spec, int row, int col, float value) {
        String key = row / 256 + "/" + col / 256;
        float[] data = spec.values.computeIfAbsent(key, k -> { float[] a = new float[65536]; Arrays.fill(a, Float.NaN); return a; });
        data[(row % 256) * 256 + col % 256] = value;
    }
    private Path manifest(Spec... specs) throws Exception {
        List<Map<String, Object>> datasets = new ArrayList<>();
        for (Spec s : specs) {
            for (var entry : s.values.entrySet()) {
                ByteBuffer raw = ByteBuffer.allocate(256 * 256 * 4).order(ByteOrder.LITTLE_ENDIAN);
                raw.asFloatBuffer().put(entry.getValue());
                byte[] compressed = gzip(raw.array());
                Path path = temp.resolve("block-" + files++ + ".f32.gz"); Files.write(path, compressed);
                s.refs.put(entry.getKey(), Map.of("path", path.getFileName().toString(), "sha256", hash(compressed)));
            }
            datasets.add(Map.of("id", s.id, "source", s.source, "crs", s.crs, "width", s.width, "height", s.height,
                "transform", s.affine, "blocks", s.refs));
        }
        Path path = temp.resolve("manifest-" + files++ + ".json");
        Files.writeString(path, new Gson().toJson(Map.of("schemaVersion", 1, "blockSize", 256, "encoding", "float32-le-gzip", "datasets", datasets)));
        return path;
    }
    private static byte[] gzip(byte[] raw) throws Exception {
        var out = new ByteArrayOutputStream();
        try (var gzip = new GZIPOutputStream(out)) { gzip.write(raw); }
        return out.toByteArray();
    }
    private static String hash(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    private static double[][] rectangle(double x0, double y0, double x1, double y1) {
        return new double[][]{{x0, y0}, {x1, y0}, {x1, y1}, {x0, y1}, {x0, y0}};
    }
    private static OsmBuildingFeature rect(Spec spec, long id, double x0, double y0, double x1, double y1) {
        return polygon(spec, id, rectangle(x0, y0, x1, y1));
    }
    private static OsmBuildingFeature polygon(Spec spec, long id, double[][]... rings) {
        var projection = TellusBuildingHeightRasterSource.Projection.parse(spec.crs);
        double[][] lons = new double[rings.length][], lats = new double[rings.length][];
        for (int ring = 0; ring < rings.length; ring++) {
            lons[ring] = new double[rings[ring].length]; lats[ring] = new double[rings[ring].length];
            for (int i = 0; i < rings[ring].length; i++) {
                double[] geo = projection.inverse(spec.affine[0] * rings[ring][i][0] + spec.affine[2],
                    spec.affine[4] * rings[ring][i][1] + spec.affine[5]);
                lons[ring][i] = geo[0]; lats[ring][i] = geo[1];
            }
        }
        return new OsmBuildingFeature(OsmBuildingKind.FOOTPRINT, id, "unknown:" + id, false, METADATA, 6, 0, lons, lats);
    }
}
