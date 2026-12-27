package com.yucareux.tellus.world.data.osm;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellus.platform.TellusPlatform;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BiFunction;
import java.util.zip.GZIPInputStream;

/**
 * Offline, geometry-based building heights. No building-ID allowlist, network,
 * Minecraft registration or Tellus logger is involved in {@link #load(Path)}.
 *
 * <p>CNBH positive pixels are aggregated by footprint-intersection weighted
 * median. Only an entirely empty CNBH aggregate permits the BHDSI weighted
 * mode. Missing/corrupt listed blocks are errors, never empty data. Same-source
 * overlapping datasets use manifest-order positive coverage: later datasets
 * may fill holes, but do not count any previously covered area again.</p>
 */
public final class TellusBuildingHeightRasterSource {
    public static final String MANIFEST_PROPERTY = "tellus.buildings.heightRasterManifest";
    public static final int BLOCK_SIZE = 256;
    private static final int BLOCK_BYTES = BLOCK_SIZE * BLOCK_SIZE * Float.BYTES;
    private static final int BLOCK_CACHE_LIMIT = 128; // 32 MiB decoded float arrays.
    private static final int GEOMETRY_CACHE_LIMIT = 65_536;
    private static final long MAX_SAMPLE_CELLS = 1_048_576;
    private static final long MAX_MANIFEST_BYTES = 64L * 1024 * 1024;
    private static final double AREA_EPSILON = 1.0E-12;

    private final Path manifestPath;
    private final List<Dataset> datasets;
    private final LinkedHashMap<String, Cached> geometries = new LinkedHashMap<>(16, 0.75F, true);
    private final LinkedHashMap<Block, float[]> blocks = new LinkedHashMap<>(16, 0.75F, true);
    private final LongAdder requests = new LongAdder();
    private final LongAdder geometryHits = new LongAdder();
    private final LongAdder uniqueResolved = new LongAdder();
    private final LongAdder cnbhResolved = new LongAdder();
    private final LongAdder bhdsiResolved = new LongAdder();
    private final LongAdder emptyResolved = new LongAdder();
    private final LongAdder blockLoads = new LongAdder();

    private TellusBuildingHeightRasterSource(Path path, List<Dataset> datasets) {
        this.manifestPath = path;
        this.datasets = List.copyOf(datasets);
    }

    public static TellusBuildingHeightRasterSource loadConfigured() {
        String configured = System.getProperty(MANIFEST_PROPERTY);
        Path path = configured == null || configured.isBlank()
            ? TellusPlatform.gameDir().resolve("tellus/data/building-heights/rasters/manifest.json")
            : Path.of(configured);
        return load(path);
    }

    /** Absent manifest disables this source. Existing invalid manifests fail explicitly. */
    public static TellusBuildingHeightRasterSource load(Path path) {
        Path absolute = Objects.requireNonNull(path, "path").toAbsolutePath().normalize();
        if (!Files.exists(absolute)) return new TellusBuildingHeightRasterSource(absolute, List.of());
        try {
            if (!Files.isRegularFile(absolute) || Files.size(absolute) > MAX_MANIFEST_BYTES) {
                throw new HeightRasterException("Height raster manifest is not a regular file or exceeds 64 MiB: " + absolute);
            }
            JsonObject root;
            try (var reader = Files.newBufferedReader(absolute)) {
                root = JsonParser.parseReader(reader).getAsJsonObject();
            }
            if (integer(root, "schemaVersion") != 1 || integer(root, "blockSize") != BLOCK_SIZE
                || !"float32-le-gzip".equals(root.get("encoding").getAsString())) {
                throw new HeightRasterException("Unsupported height raster schema/blockSize/encoding: " + absolute);
            }
            List<Dataset> datasets = new ArrayList<>();
            var ids = new java.util.HashSet<String>();
            for (JsonElement element : root.getAsJsonArray("datasets")) {
                JsonObject object = element.getAsJsonObject();
                String id = object.get("id").getAsString();
                String source = object.get("source").getAsString();
                if (id.isBlank() || !ids.add(id) || !(source.equals("CNBH") || source.equals("BHDSI"))) {
                    throw new HeightRasterException("Invalid/duplicate raster dataset id or source: " + id);
                }
                int width = integer(object, "width"), height = integer(object, "height");
                if (width <= 0 || height <= 0) throw new HeightRasterException("Invalid raster dimensions: " + id);
                JsonArray transform = object.getAsJsonArray("transform");
                if (transform.size() != 6) throw new HeightRasterException("Affine transform needs six values: " + id);
                double[] affine = new double[6];
                for (int i = 0; i < affine.length; i++) {
                    affine[i] = transform.get(i).getAsDouble();
                    if (!Double.isFinite(affine[i])) throw new HeightRasterException("Nonfinite affine transform: " + id);
                }
                if (!(affine[0] > 0) || !(affine[4] < 0) || affine[1] != 0 || affine[3] != 0
                    || !Double.isFinite(affine[2] + affine[0] * width)
                    || !Double.isFinite(affine[5] + affine[4] * height)) {
                    throw new HeightRasterException("Raster requires an unrotated north-up transform, a>0 and e<0: " + id);
                }
                Projection projection = Projection.parse(object.get("crs").getAsString());
                Map<Long, Block> blocks = new java.util.HashMap<>();
                for (var entry : object.getAsJsonObject("blocks").entrySet()) {
                    String[] coordinates = entry.getKey().split("/", -1);
                    if (coordinates.length != 2) throw new HeightRasterException("Invalid block key: " + entry.getKey());
                    int by = Integer.parseInt(coordinates[0]), bx = Integer.parseInt(coordinates[1]);
                    if (by < 0 || bx < 0 || by > (height - 1) / BLOCK_SIZE || bx > (width - 1) / BLOCK_SIZE) {
                        throw new HeightRasterException("Block outside raster: " + entry.getKey());
                    }
                    JsonObject ref = entry.getValue().getAsJsonObject();
                    Path relative = Path.of(ref.get("path").getAsString());
                    Path blockPath = absolute.getParent().resolve(relative).normalize();
                    String hash = ref.get("sha256").getAsString().toLowerCase(java.util.Locale.ROOT);
                    if (relative.isAbsolute() || !blockPath.startsWith(absolute.getParent()) || !hash.matches("[0-9a-f]{64}")) {
                        throw new HeightRasterException("Block requires a manifest-relative path and SHA256: " + entry.getKey());
                    }
                    if (blocks.put(pack(by, bx), new Block(blockPath, hash)) != null) {
                        throw new HeightRasterException("Aliased duplicate block key: " + entry.getKey());
                    }
                }
                datasets.add(new Dataset(id, source, width, height, affine, projection, Map.copyOf(blocks)));
            }
            return new TellusBuildingHeightRasterSource(absolute, datasets);
        } catch (HeightRasterException exception) {
            throw exception;
        } catch (IOException | RuntimeException exception) {
            throw new HeightRasterException("Failed to load height raster manifest: " + absolute, exception);
        }
    }

    public boolean enabled() { return !this.datasets.isEmpty(); }
    public Path manifestPath() { return this.manifestPath; }

    /** Returns null only for disabled or genuinely empty CNBH and BHDSI footprints. */
    public Resolved resolve(OsmBuildingFeature feature) {
        Objects.requireNonNull(feature, "feature");
        this.requests.increment();
        if (!enabled()) return null;
        String key = geometryKey(feature);
        synchronized (this.geometries) {
            Cached cached = this.geometries.get(key);
            if (cached != null) {
                this.geometryHits.increment();
                return cached.resolved();
            }
        }
        LocalFrame frame = new LocalFrame(feature);
        Area footprint = frame.footprint(feature);
        double totalArea = area(footprint);
        Resolved resolved = null;
        if (totalArea > AREA_EPSILON) {
            Budget budget = new Budget();
            Aggregate cnbh = aggregate("CNBH", footprint, frame, budget);
            if (!cnbh.weights.isEmpty()) {
                resolved = new Resolved(cnbh.median(), "CNBH", Math.min(1.0, cnbh.coveredArea / totalArea));
            } else {
                Aggregate bhdsi = aggregate("BHDSI", footprint, frame, budget);
                if (!bhdsi.weights.isEmpty()) resolved = new Resolved(bhdsi.mode(), "BHDSI_fallback", 0.0);
            }
        }
        synchronized (this.geometries) {
            Cached concurrent = this.geometries.get(key);
            if (concurrent != null) return concurrent.resolved();
            this.geometries.put(key, new Cached(resolved));
            trim(this.geometries, GEOMETRY_CACHE_LIMIT);
            this.uniqueResolved.increment();
            counted(resolved);
        }
        return resolved;
    }

    private Resolved counted(Resolved resolved) {
        if (resolved == null) this.emptyResolved.increment();
        else if (resolved.source().equals("CNBH")) this.cnbhResolved.increment();
        else this.bhdsiResolved.increment();
        return resolved;
    }

    public Stats stats() {
        int geometryCount, blockCount;
        synchronized (this.geometries) { geometryCount = this.geometries.size(); }
        synchronized (this.blocks) { blockCount = this.blocks.size(); }
        return new Stats(this.requests.sum(), this.geometryHits.sum(), this.uniqueResolved.sum(), this.cnbhResolved.sum(), this.bhdsiResolved.sum(),
            this.emptyResolved.sum(), this.blockLoads.sum(), geometryCount, blockCount, (long)blockCount * BLOCK_BYTES);
    }

    /** Geometry computations since source creation (cache hits are not new resolutions).
     * Evicted geometries count again if recomputed; the counter deliberately does not
     * retain an unbounded global history beyond the 65,536-entry geometry cache. */
    public Map<String, Long> statistics() {
        Stats s = stats();
        return Map.of("uniqueResolved", s.uniqueResolved(), "CNBH", s.cnbhResolved(),
            "BHDSI_fallback", s.bhdsiFallback(), "empty", s.emptyResolved(),
            "requests", s.requests(), "geometryCacheHits", s.geometryCacheHits(),
            "blockLoads", s.blockLoads(), "cachedGeometries", (long)s.cachedGeometries(),
            "cachedBlocks", (long)s.cachedBlocks(), "blockCacheBytes", s.blockCacheBytes());
    }

    private Aggregate aggregate(String source, Area footprint, LocalFrame frame, Budget budget) {
        Aggregate result = new Aggregate();
        Area claimed = new Area();
        for (Dataset dataset : this.datasets) {
            if (!dataset.source.equals(source) || !dataset.geographicBounds.intersects(frame.lonBounds)) continue;
            Area remaining = new Area(footprint);
            remaining.subtract(claimed);
            if (remaining.isEmpty()) break;
            Area nativeFootprint = map(remaining, (x, y) -> dataset.toPixel(frame.lon(x), frame.lat(y)));
            nativeFootprint.intersect(new Area(new Rectangle2D.Double(0, 0, dataset.width, dataset.height)));
            if (nativeFootprint.isEmpty()) continue;
            Rectangle2D bounds = nativeFootprint.getBounds2D();
            int minCol = Math.max(0, (int)Math.floor(bounds.getMinX()));
            int minRow = Math.max(0, (int)Math.floor(bounds.getMinY()));
            int maxCol = Math.min(dataset.width - 1, (int)Math.ceil(bounds.getMaxX()) - 1);
            int maxRow = Math.min(dataset.height - 1, (int)Math.ceil(bounds.getMaxY()) - 1);
            long cells = ((long)maxCol - minCol + 1) * ((long)maxRow - minRow + 1);
            budget.add(cells, dataset.id);
            Path2D.Double validNative = new Path2D.Double(Path2D.WIND_NON_ZERO);
            boolean any = false;
            for (int by = minRow / BLOCK_SIZE; by <= maxRow / BLOCK_SIZE; by++) {
                for (int bx = minCol / BLOCK_SIZE; bx <= maxCol / BLOCK_SIZE; bx++) {
                    Block reference = dataset.blocks.get(pack(by, bx));
                    if (reference == null) continue; // An omitted block is explicitly empty.
                    int r0 = Math.max(minRow, by * BLOCK_SIZE), r1 = Math.min(maxRow, by * BLOCK_SIZE + BLOCK_SIZE - 1);
                    int c0 = Math.max(minCol, bx * BLOCK_SIZE), c1 = Math.min(maxCol, bx * BLOCK_SIZE + BLOCK_SIZE - 1);
                    if (!nativeFootprint.intersects(c0, r0, (double)c1 - c0 + 1, (double)r1 - r0 + 1)) continue;
                    float[] values = block(reference);
                    for (int row = r0; row <= r1; row++) {
                        for (int col = c0; col <= c1; col++) {
                            float value = values[(row % BLOCK_SIZE) * BLOCK_SIZE + col % BLOCK_SIZE];
                            if (!(value > 0) || !Float.isFinite(value) || !nativeFootprint.intersects(col, row, 1, 1)) continue;
                            Area clipped = new Area(new Rectangle2D.Double(col, row, 1, 1));
                            clipped.intersect(nativeFootprint);
                            Area local = map(clipped, (x, y) -> {
                                double[] geo = dataset.fromPixel(x, y);
                                return frame.local(geo[0], geo[1]);
                            });
                            // Re-intersect in the shared metric frame, including previous
                            // coverage, to suppress projection-roundtrip boundary slivers.
                            local.intersect(remaining);
                            double weight = area(local);
                            if (weight <= AREA_EPSILON) continue;
                            result.weights.merge((double)value, weight, Double::sum);
                            result.coveredArea += weight;
                            validNative.append(clipped, false);
                            any = true;
                        }
                    }
                }
            }
            if (any) {
                Area newlyClaimed = map(new Area(validNative), (x, y) -> {
                    double[] geo = dataset.fromPixel(x, y);
                    return frame.local(geo[0], geo[1]);
                });
                newlyClaimed.intersect(remaining);
                claimed.add(newlyClaimed);
            }
        }
        return result;
    }

    private float[] block(Block reference) {
        synchronized (this.blocks) {
            float[] cached = this.blocks.get(reference);
            if (cached != null) return cached;
            try {
                long size = Files.size(reference.path);
                if (size < 1 || size > BLOCK_BYTES * 2L) throw new IOException("Compressed block size outside bounded format");
                byte[] compressed = Files.readAllBytes(reference.path);
                if (!HexFormat.of().formatHex(sha256().digest(compressed)).equals(reference.sha256)) {
                    throw new IOException("Compressed block SHA256 mismatch");
                }
                byte[] raw;
                try (InputStream gzip = new GZIPInputStream(new java.io.ByteArrayInputStream(compressed))) {
                    raw = gzip.readNBytes(BLOCK_BYTES + 1);
                    if (raw.length != BLOCK_BYTES || gzip.read() != -1) throw new IOException("Decoded block must be exactly " + BLOCK_BYTES + " bytes");
                }
                float[] values = new float[BLOCK_SIZE * BLOCK_SIZE];
                ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(values);
                this.blocks.put(reference, values);
                trim(this.blocks, BLOCK_CACHE_LIMIT);
                this.blockLoads.increment();
                return values;
            } catch (IOException | RuntimeException exception) {
                throw new HeightRasterException("Unreadable/corrupt listed height raster block: " + reference.path, exception);
            }
        }
    }

    private static int integer(JsonObject object, String key) {
        // Gson getAsInt alone would silently truncate 1.5 / overflowing dimensions.
        return object.get(key).getAsBigDecimal().intValueExact();
    }

    private static long pack(int row, int col) { return ((long)row << 32) | (col & 0xffffffffL); }
    private static <K, V> void trim(LinkedHashMap<K, V> map, int limit) {
        while (map.size() > limit) map.remove(map.keySet().iterator().next());
    }
    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException exception) { throw new AssertionError(exception); }
    }

    private static String geometryKey(OsmBuildingFeature feature) {
        MessageDigest digest = sha256();
        ByteBuffer buffer = ByteBuffer.allocate(16);
        buffer.putInt(feature.partCount()); digest.update(buffer.array(), 0, 4);
        for (int part = 0; part < feature.partCount(); part++) {
            buffer.clear(); buffer.putInt(feature.pointCount(part)); digest.update(buffer.array(), 0, 4);
            for (int i = 0; i < feature.pointCount(part); i++) {
                double lon = feature.lonAt(part, i), lat = feature.latAt(part, i);
                if (!Double.isFinite(lon) || !Double.isFinite(lat) || lon < -180 || lon > 180 || lat <= -90 || lat >= 90) {
                    throw new HeightRasterException("Height raster footprint has nonfinite/out-of-range WGS84 coordinates");
                }
                buffer.clear(); buffer.putDouble(lon); buffer.putDouble(lat); digest.update(buffer.array());
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** Maps linear Area segments; all inputs here are polygonal, never curves. */
    private static Area map(Area input, BiFunction<Double, Double, double[]> transform) {
        Path2D.Double output = new Path2D.Double(Path2D.WIND_NON_ZERO);
        double[] coordinates = new double[6];
        for (PathIterator iterator = input.getPathIterator(null); !iterator.isDone(); iterator.next()) {
            int type = iterator.currentSegment(coordinates);
            if (type == PathIterator.SEG_CLOSE) output.closePath();
            else {
                if (type != PathIterator.SEG_MOVETO && type != PathIterator.SEG_LINETO) throw new HeightRasterException("Unexpected curved footprint");
                double[] point = transform.apply(coordinates[0], coordinates[1]);
                if (!Double.isFinite(point[0]) || !Double.isFinite(point[1])) throw new HeightRasterException("Nonfinite projected height raster footprint");
                if (type == PathIterator.SEG_MOVETO) output.moveTo(point[0], point[1]);
                else output.lineTo(point[0], point[1]);
            }
        }
        return new Area(output);
    }

    /** Signed ring sums retain holes, with a per-ring origin to avoid cancellation. */
    private static double area(Area geometry) {
        double[] xy = new double[6];
        double startX = 0, startY = 0, lastX = 0, lastY = 0, signed = 0;
        for (PathIterator it = geometry.getPathIterator(null); !it.isDone(); it.next()) {
            int type = it.currentSegment(xy);
            if (type == PathIterator.SEG_MOVETO) { startX = xy[0]; startY = xy[1]; lastX = 0; lastY = 0; }
            else if (type == PathIterator.SEG_LINETO) {
                double x = xy[0] - startX, y = xy[1] - startY;
                signed += lastX * y - x * lastY;
                lastX = x; lastY = y;
            }
        }
        return Math.abs(signed) * 0.5;
    }

    public record Resolved(double heightMeters, String source, Double cnbhCoverage) { }
    public record Stats(long requests, long geometryCacheHits, long uniqueResolved, long cnbhResolved, long bhdsiFallback,
                        long emptyResolved, long blockLoads, int cachedGeometries, int cachedBlocks, long blockCacheBytes) { }
    public static final class HeightRasterException extends IllegalStateException {
        public HeightRasterException(String message) { super(message); }
        public HeightRasterException(String message, Throwable cause) { super(message, cause); }
    }
    private record Cached(Resolved resolved) { }
    private record Block(Path path, String sha256) { }
    private static final class Budget {
        long cells;
        void add(long additional, String id) {
            if (additional < 0 || additional > MAX_SAMPLE_CELLS - cells) {
                throw new HeightRasterException("Height raster sampling budget exceeded (" + MAX_SAMPLE_CELLS + " cells), dataset=" + id);
            }
            cells += additional;
        }
    }
    private static final class Aggregate {
        final TreeMap<Double, Double> weights = new TreeMap<>();
        double coveredArea;
        double median() {
            double half = weights.values().stream().mapToDouble(Double::doubleValue).sum() / 2, cumulative = 0;
            for (var entry : weights.entrySet()) { cumulative += entry.getValue(); if (cumulative >= half) return entry.getKey(); }
            return weights.lastKey();
        }
        double mode() {
            double best = -1, height = 0;
            for (var entry : weights.entrySet()) if (entry.getValue() > best) { best = entry.getValue(); height = entry.getKey(); }
            return height;
        }
    }
    private static final class Dataset {
        final String id, source;
        final int width, height;
        final double[] affine;
        final Projection projection;
        final Map<Long, Block> blocks;
        final Rectangle2D geographicBounds;
        Dataset(String id, String source, int width, int height, double[] affine, Projection projection, Map<Long, Block> blocks) {
            this.id = id; this.source = source; this.width = width; this.height = height;
            this.affine = affine; this.projection = projection; this.blocks = blocks;
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
            // Densified envelope is only a broad-phase filter, padded generously.
            for (int i = 0; i <= 32; i++) for (int side = 0; side < 4; side++) {
                double t = i / 32.0;
                double[] geo = fromPixel(side < 2 ? width * t : side == 2 ? 0 : width,
                    side >= 2 ? height * t : side == 0 ? 0 : height);
                minX = Math.min(minX, geo[0]); maxX = Math.max(maxX, geo[0]); minY = Math.min(minY, geo[1]); maxY = Math.max(maxY, geo[1]);
            }
            this.geographicBounds = new Rectangle2D.Double(minX - .01, minY - .01, maxX - minX + .02, maxY - minY + .02);
        }
        double[] toPixel(double lon, double lat) {
            double[] point = projection.forward(lon, lat);
            return new double[]{(point[0] - affine[2]) / affine[0], (point[1] - affine[5]) / affine[4]};
        }
        double[] fromPixel(double col, double row) { return projection.inverse(affine[0] * col + affine[2], affine[4] * row + affine[5]); }
    }

    private static final class LocalFrame {
        final double originLon, originLat, metersLon, metersLat;
        final Rectangle2D lonBounds;
        LocalFrame(OsmBuildingFeature feature) {
            originLon = (feature.minLon() + feature.maxLon()) / 2;
            originLat = (feature.minLat() + feature.maxLat()) / 2;
            if (feature.maxLon() - feature.minLon() > 180) throw new HeightRasterException("Antimeridian-spanning height footprint requires split geometry");
            double latitude = Math.toRadians(originLat), e2 = 0.0066943799901413165;
            double factor = 1 - e2 * Math.sin(latitude) * Math.sin(latitude);
            metersLon = Math.PI / 180 * 6378137 / Math.sqrt(factor) * Math.cos(latitude);
            metersLat = Math.PI / 180 * 6378137 * (1 - e2) / Math.pow(factor, 1.5);
            lonBounds = new Rectangle2D.Double(feature.minLon(), feature.minLat(), feature.maxLon() - feature.minLon(), feature.maxLat() - feature.minLat());
        }
        double lon(double x) { return originLon + x / metersLon; }
        double lat(double y) { return originLat + y / metersLat; }
        double[] local(double lon, double lat) { return new double[]{(lon - originLon) * metersLon, (lat - originLat) * metersLat}; }
        Area footprint(OsmBuildingFeature feature) {
            Path2D.Double path = new Path2D.Double(Path2D.WIND_EVEN_ODD);
            for (int part = 0; part < feature.partCount(); part++) {
                for (int i = 0; i < feature.pointCount(part); i++) {
                    double[] point = local(feature.lonAt(part, i), feature.latAt(part, i));
                    if (i == 0) path.moveTo(point[0], point[1]); else path.lineTo(point[0], point[1]);
                }
                path.closePath();
            }
            return new Area(path);
        }
    }

    /** WGS84 / Snyder transverse Mercator, with no external projection dependency. */
    static final class Projection {
        private static final double A = 6378137.0, E2 = 0.0066943799901413165, EP2 = E2 / (1 - E2), K0 = .9996;
        final int zone;
        final boolean south;
        private Projection(int zone, boolean south) { this.zone = zone; this.south = south; }
        static Projection parse(String crs) {
            if ("EPSG:4326".equals(crs)) return new Projection(0, false);
            if (crs != null && crs.matches("EPSG:(326|327)[0-9]{2}")) {
                int code = Integer.parseInt(crs.substring(5)), zone = code % 100;
                if (zone >= 1 && zone <= 60) return new Projection(zone, code / 100 == 327);
            }
            throw new HeightRasterException("Unsupported height raster CRS: " + crs);
        }
        double[] forward(double lon, double lat) {
            if (zone == 0) return new double[]{lon, lat};
            double phi = Math.toRadians(lat), lambda = Math.toRadians(lon), central = Math.toRadians(zone * 6 - 183);
            double sin = Math.sin(phi), cos = Math.cos(phi), tan = Math.tan(phi);
            double n = A / Math.sqrt(1 - E2 * sin * sin), t = tan * tan, c = EP2 * cos * cos;
            double aa = cos * Math.IEEEremainder(lambda - central, 2 * Math.PI);
            double m = A * ((1 - E2 / 4 - 3 * E2 * E2 / 64 - 5 * E2 * E2 * E2 / 256) * phi
                - (3 * E2 / 8 + 3 * E2 * E2 / 32 + 45 * E2 * E2 * E2 / 1024) * Math.sin(2 * phi)
                + (15 * E2 * E2 / 256 + 45 * E2 * E2 * E2 / 1024) * Math.sin(4 * phi)
                - 35 * E2 * E2 * E2 / 3072 * Math.sin(6 * phi));
            double x = 500000 + K0 * n * (aa + (1 - t + c) * Math.pow(aa, 3) / 6
                + (5 - 18 * t + t * t + 72 * c - 58 * EP2) * Math.pow(aa, 5) / 120);
            double y = K0 * (m + n * tan * (aa * aa / 2 + (5 - t + 9 * c + 4 * c * c) * Math.pow(aa, 4) / 24
                + (61 - 58 * t + t * t + 600 * c - 330 * EP2) * Math.pow(aa, 6) / 720));
            return new double[]{x, y + (south ? 10000000 : 0)};
        }
        double[] inverse(double x, double y) {
            if (zone == 0) return new double[]{x, y};
            double m = (y - (south ? 10000000 : 0)) / K0;
            double mu = m / (A * (1 - E2 / 4 - 3 * E2 * E2 / 64 - 5 * E2 * E2 * E2 / 256));
            double e1 = (1 - Math.sqrt(1 - E2)) / (1 + Math.sqrt(1 - E2));
            double phi = mu + (3 * e1 / 2 - 27 * Math.pow(e1, 3) / 32) * Math.sin(2 * mu)
                + (21 * e1 * e1 / 16 - 55 * Math.pow(e1, 4) / 32) * Math.sin(4 * mu)
                + 151 * Math.pow(e1, 3) / 96 * Math.sin(6 * mu) + 1097 * Math.pow(e1, 4) / 512 * Math.sin(8 * mu);
            double sin = Math.sin(phi), cos = Math.cos(phi), tan = Math.tan(phi);
            double n = A / Math.sqrt(1 - E2 * sin * sin), r = A * (1 - E2) / Math.pow(1 - E2 * sin * sin, 1.5);
            double t = tan * tan, c = EP2 * cos * cos, d = (x - 500000) / (n * K0);
            double lat = phi - n * tan / r * (d * d / 2 - (5 + 3 * t + 10 * c - 4 * c * c - 9 * EP2) * Math.pow(d, 4) / 24
                + (61 + 90 * t + 298 * c + 45 * t * t - 252 * EP2 - 3 * c * c) * Math.pow(d, 6) / 720);
            double lon = Math.toRadians(zone * 6 - 183) + (d - (1 + 2 * t + c) * Math.pow(d, 3) / 6
                + (5 - 2 * c + 28 * t - 3 * c * c + 8 * EP2 + 24 * t * t) * Math.pow(d, 5) / 120) / cos;
            double longitude = Math.toDegrees(lon), latitude = Math.toDegrees(lat);
            // Refine the inverse against the forward Snyder series. This avoids
            // sub-millimetre edge slivers when geometry crosses many datasets.
            for (int i = 0; i < 3; i++) {
                double[] point = forward(longitude, latitude);
                double dx = x - point[0], dy = y - point[1];
                if (Math.max(Math.abs(dx), Math.abs(dy)) < 1.0E-8) break;
                double step = 1.0E-5;
                double[] east = forward(longitude + step, latitude), north = forward(longitude, latitude + step);
                double xx = (east[0] - point[0]) / step, xy = (north[0] - point[0]) / step;
                double yx = (east[1] - point[1]) / step, yy = (north[1] - point[1]) / step;
                double determinant = xx * yy - xy * yx;
                longitude += (dx * yy - xy * dy) / determinant;
                latitude += (xx * dy - dx * yx) / determinant;
            }
            return new double[]{longitude, latitude};
        }
    }
}
