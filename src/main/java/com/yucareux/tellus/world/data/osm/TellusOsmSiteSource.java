package com.yucareux.tellus.world.data.osm;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellus.platform.TellusPlatform;
import com.yucareux.tellus.world.data.geo.GeodeticBounds;
import java.awt.geom.Area;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;

/** Local spatial site packages, not a list of selected IDs. No chunk query starts
 * network work. Coverage describes complete selected-tag queries, not complete
 * real-world land cover. Returned polygons always retain their full geometry. */
public final class TellusOsmSiteSource {
    public static final String MANIFEST_PROPERTY = "tellus.sites.manifest";
    private static final long MAX_JSON_BYTES = 256L * 1024 * 1024;
    /** Change when parsing/admission semantics change, even for identical source bytes. */
    private static final String REVISION_SCHEMA = "tellus-osm-sites/3";
    private final Path manifestPath;
    private final boolean enabled;
    private final String revision;
    private final Area coverage;
    private final Node index;
    private final Map<String, Long> loadedStatistics;
    private final LongAdder queries = new LongAdder(), misses = new LongAdder(), returned = new LongAdder();

    public TellusOsmSiteSource() { this(configured()); }
    private TellusOsmSiteSource(Configuration configuration) { this(configuration.path, configuration.explicit); }
    private TellusOsmSiteSource(Path manifest, boolean required) {
        this.manifestPath = manifest.toAbsolutePath().normalize();
        Map<String, Long> stats = new LinkedHashMap<>();
        stats.put("packagesLoaded", 0L); stats.put("packagesMissing", 0L); stats.put("packagesIncomplete", 0L);
        stats.put("rawObjects", 0L); stats.put("acceptedFeatures", 0L);
        for (String reason : List.of("non_area_node", "non_area_open_way", "non_area_geometry", "explicit_area_no",
            "ambiguous_track_line", "non_multipolygon_relation", "unknown_use", "invalid_geometry",
            "incomplete_relation", "duplicate_id", "duplicate_geometry")) stats.put("skipped_" + reason, 0L);
        Area completeCoverage = new Area();
        List<OsmSiteFeature> sites = new ArrayList<>();
        MessageDigest revisionDigest = sha256();
        revisionField(revisionDigest, REVISION_SCHEMA.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        boolean installed = Files.exists(this.manifestPath);
        if (!installed && required) throw new SiteSourceException("Configured site manifest is missing: " + this.manifestPath);
        if (installed) {
            try {
                byte[] manifestBytes = bytes(this.manifestPath);
                revisionField(revisionDigest, manifestBytes);
                JsonObject root = JsonParser.parseString(new String(manifestBytes, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                if (root.get("schemaVersion").getAsBigDecimal().intValueExact() != 1) throw new SiteSourceException("Unsupported site manifest schema");
                Set<String> packageIds = new java.util.HashSet<>(), ids = new java.util.HashSet<>(), shapes = new java.util.HashSet<>();
                for (JsonElement e : root.getAsJsonArray("packages")) {
                    JsonObject p = e.getAsJsonObject(); String id = p.get("id").getAsString();
                    if (id.isBlank() || !packageIds.add(id)) throw new SiteSourceException("Invalid/duplicate site package ID: " + id);
                    GeodeticBounds bounds = bounds(p.getAsJsonArray("coverage"));
                    String status = string(p, "status");
                    if ("missing".equals(status)) { increment(stats, "packagesMissing"); continue; }
                    if (status != null && !"available".equals(status)) throw new SiteSourceException("Unknown site package status: " + status);
                    Path relative = Path.of(p.get("path").getAsString());
                    Path path = this.manifestPath.getParent().resolve(relative).normalize();
                    String expected = p.get("sha256").getAsString().toLowerCase(Locale.ROOT);
                    if (relative.isAbsolute() || !path.startsWith(this.manifestPath.getParent()) || !expected.matches("[0-9a-f]{64}")) {
                        throw new SiteSourceException("Site package requires a relative path and SHA256: " + id);
                    }
                    byte[] bytes = bytes(path);
                    byte[] actualDigest = sha256().digest(bytes);
                    if (!HexFormat.of().formatHex(actualDigest).equals(expected)) throw new SiteSourceException("Site package SHA256 mismatch: " + path);
                    revisionField(revisionDigest, id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    revisionField(revisionDigest, actualDigest);
                    JsonObject payload = JsonParser.parseString(new String(bytes, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
                    boolean complete = p.has("complete") && p.get("complete").getAsBoolean() && !payload.has("remark");
                    long invalidBefore = coverageFailures(stats);
                    List<OsmSiteFeature> parsed = parse(payload, stats);
                    if (coverageFailures(stats) > invalidBefore) complete = false;
                    if (complete) completeCoverage.add(rectangles(bounds)); else increment(stats, "packagesIncomplete");
                    increment(stats, "packagesLoaded");
                    for (OsmSiteFeature feature : parsed) {
                        if (!ids.add(feature.id())) { increment(stats, "skipped_duplicate_id"); continue; }
                        if (!shapes.add(geometryKey(feature))) { increment(stats, "skipped_duplicate_geometry"); continue; }
                        sites.add(feature); increment(stats, "acceptedFeatures"); increment(stats, "kind_" + feature.kind().name());
                    }
                }
            } catch (SiteSourceException exception) { throw exception; }
            catch (IOException | RuntimeException exception) { throw new SiteSourceException("Failed to load site manifest: " + this.manifestPath, exception); }
        } else {
            revisionField(revisionDigest, this.manifestPath.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        this.enabled = installed;
        this.revision = (installed ? "sha256:" : "disabled:") + HexFormat.of().formatHex(revisionDigest.digest());
        this.coverage = completeCoverage;
        this.index = sites.isEmpty() ? null : Node.build(new ArrayList<>(sites));
        this.loadedStatistics = Map.copyOf(stats);
    }

    /** Explicit paths are required; missing files are not silently disabled. */
    public static TellusOsmSiteSource load(Path path) { return new TellusOsmSiteSource(Objects.requireNonNull(path, "path"), true); }
    public static TellusOsmSiteSource loadConfigured() { return new TellusOsmSiteSource(configured()); }
    private static Configuration configured() {
        String property = System.getProperty(MANIFEST_PROPERTY);
        if (property != null && !property.isBlank()) return new Configuration(Path.of(property), true);
        String gameOverride = System.getProperty("tellus.gameDir");
        Path game = gameOverride == null || gameOverride.isBlank() ? TellusPlatform.gameDir() : Path.of(gameOverride);
        return new Configuration(game.resolve("tellus/data/sites/manifest.json"), false);
    }
    public boolean enabled() { return enabled; }
    /** A complete installed package may legitimately contain zero site polygons. */
    public boolean available() { return enabled && !coverage.isEmpty(); }
    public Path manifestPath() { return manifestPath; }
    /** Immutable snapshot identity of parsing semantics, manifest configuration and actual loaded package digests. */
    public String revision() { return revision; }

    public SiteQueryResult sitesForGeoAreaWithStatus(GeodeticBounds bounds, OsmQueryMode queryMode) {
        return query(bounds, queryMode, true);
    }
    /**
     * Conservative whole-footprint bbox candidates for interaction closure.
     * A query wholly in a polygon's hole still returns its enclosing feature.
     * This is deliberately not an assertion of polygon-vs-query intersection;
     * original geometry and the same strict coverage status are retained.
     */
    public SiteQueryResult sitesForGeoAreaCandidatesWithStatus(GeodeticBounds bounds, OsmQueryMode queryMode) {
        return query(bounds, queryMode, false);
    }
    private SiteQueryResult query(GeodeticBounds bounds, OsmQueryMode queryMode, boolean exactGeometry) {
        Objects.requireNonNull(bounds, "bounds"); Objects.requireNonNull(queryMode, "queryMode");
        queries.increment();
        if (!enabled) return new SiteQueryResult(List.of(), QueryStatus.DISABLED);
        Area missing = rectangles(bounds); missing.subtract(coverage);
        boolean cacheMiss = !missing.isEmpty();
        if (bounds.south() == bounds.north() && bounds.west() == bounds.east()) {
            double lon = bounds.west(), lat = bounds.south();
            cacheMiss = !(coverage.contains(lon, lat) || coverage.intersects(lon - 1E-12, lat - 1E-12, 2E-12, 2E-12));
        } else if (bounds.south() == bounds.north() || bounds.west() == bounds.east()) {
            // A line can cross a coverage gap even if its first point is covered.
            // Use a tiny conservative strip, never claim a line from one point.
            for (GeodeticBounds window : split(bounds)) {
                double width = window.east() - window.west(), height = window.north() - window.south();
                Area strip = new Area(new Rectangle2D.Double(window.west() - (width == 0 ? 1E-12 : 0),
                    window.south() - (height == 0 ? 1E-12 : 0), Math.max(width, 2E-12), Math.max(height, 2E-12)));
                strip.subtract(coverage);
                cacheMiss |= !strip.isEmpty();
            }
        }
        LinkedHashSet<OsmSiteFeature> found = new LinkedHashSet<>();
        if (index != null) for (GeodeticBounds window : split(bounds)) index.query(window, found);
        List<OsmSiteFeature> result = found.stream().filter(f -> !exactGeometry || f.intersects(bounds))
            .sorted(Comparator.comparing(OsmSiteFeature::id)).toList();
        if (cacheMiss) misses.increment(); returned.add(result.size());
        return new SiteQueryResult(result, cacheMiss ? QueryStatus.INCOMPLETE
            : result.isEmpty() ? QueryStatus.COVERED_EMPTY : QueryStatus.AVAILABLE);
    }
    public List<OsmSiteFeature> sitesForGeoArea(GeodeticBounds bounds) {
        return sitesForGeoAreaWithStatus(bounds, OsmQueryMode.NON_BLOCKING).features();
    }
    public Map<String, Long> statistics() {
        Map<String, Long> stats = new LinkedHashMap<>(loadedStatistics);
        stats.put("queries", queries.sum()); stats.put("queryCacheMisses", misses.sum()); stats.put("featuresReturned", returned.sum());
        return Map.copyOf(stats);
    }
    public enum QueryStatus { DISABLED, COVERED_EMPTY, AVAILABLE, INCOMPLETE }
    public record SiteQueryResult(List<OsmSiteFeature> features, QueryStatus status) {
        public SiteQueryResult {
            features = List.copyOf(features);
            Objects.requireNonNull(status, "status");
        }
        /** Compatibility constructor; source queries use explicit DISABLED status when appropriate. */
        public SiteQueryResult(List<OsmSiteFeature> features, boolean hadCacheMiss) {
            this(features, hadCacheMiss ? QueryStatus.INCOMPLETE
                : features.isEmpty() ? QueryStatus.COVERED_EMPTY : QueryStatus.AVAILABLE);
        }
        public boolean hadCacheMiss() { return status == QueryStatus.INCOMPLETE; }
    }
    public static final class SiteSourceException extends IllegalStateException {
        public SiteSourceException(String message) { super(message); }
        public SiteSourceException(String message, Throwable cause) { super(message, cause); }
    }
    private record Configuration(Path path, boolean explicit) { }

    /** Purpose classification deliberately does not use names, IDs or education areas. */
    public static OsmSiteFeature.Kind classify(Map<String, String> tags) {
        String leisure = normalized(tags.get("leisure")), landuse = normalized(tags.get("landuse"));
        if (leisure != null) {
            switch (leisure) {
                case "pitch": return OsmSiteFeature.Kind.PITCH;
                case "track": return OsmSiteFeature.Kind.TRACK;
                case "park": return OsmSiteFeature.Kind.PARK;
                case "garden": return OsmSiteFeature.Kind.GARDEN;
                case "playground": return OsmSiteFeature.Kind.PLAYGROUND;
                case "swimming_pool": return OsmSiteFeature.Kind.SWIMMING_POOL;
                case "stadium", "sports_centre": return OsmSiteFeature.Kind.VENUE;
                case "recreation_ground", "fitness_station": return OsmSiteFeature.Kind.RECREATION;
                default: break;
            }
        }
        if ("parking".equals(normalized(tags.get("amenity")))) return OsmSiteFeature.Kind.PARKING;
        if ("grass".equals(normalized(tags.get("landcover"))) || "grassland".equals(normalized(tags.get("natural")))
            || Set.of("grass", "meadow", "village_green").contains(landuse == null ? "" : landuse)) return OsmSiteFeature.Kind.GRASS;
        if ("recreation_ground".equals(landuse)) return OsmSiteFeature.Kind.RECREATION;
        if ("flowerbed".equals(landuse)) return OsmSiteFeature.Kind.GARDEN;
        String areaHighway = normalized(tags.get("area:highway"));
        if (("pedestrian".equals(normalized(tags.get("highway"))) && "yes".equals(normalized(tags.get("area"))))
            || Set.of("pedestrian", "footway", "path").contains(areaHighway == null ? "" : areaHighway)
            || "square".equals(normalized(tags.get("place")))) return OsmSiteFeature.Kind.PEDESTRIAN;
        return null;
    }
    private static String normalized(String value) { return value == null ? null : value.trim().toLowerCase(Locale.ROOT); }

    private static List<OsmSiteFeature> parse(JsonObject root, Map<String, Long> stats) {
        List<OsmSiteFeature> result = new ArrayList<>();
        if ("FeatureCollection".equals(string(root, "type"))) {
            for (JsonElement e : root.getAsJsonArray("features")) {
                increment(stats, "rawObjects");
                try {
                    JsonObject f = e.getAsJsonObject(), properties = f.has("properties") && f.get("properties").isJsonObject()
                        ? f.getAsJsonObject("properties") : new JsonObject();
                    Map<String, String> tags = tags(properties.has("source_tags") ? properties.get("source_tags")
                        : properties.has("tags") ? properties.get("tags") : properties);
                    JsonObject geometry = f.getAsJsonObject("geometry");
                    String type = string(geometry, "type");
                    if (!"Polygon".equals(type) && !"MultiPolygon".equals(type)) { increment(stats, "skipped_non_area_geometry"); continue; }
                    List<List<double[]>> rings = new ArrayList<>();
                    if ("Polygon".equals(type)) geoRings(geometry.getAsJsonArray("coordinates"), rings);
                    else for (JsonElement polygon : geometry.getAsJsonArray("coordinates")) geoRings(polygon.getAsJsonArray(), rings);
                    String id = string(f, "id"); if (id == null) id = string(properties, "id");
                    if (id == null) id = "geometry:" + HexFormat.of().formatHex(sha256().digest(geometry.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                    OsmSiteFeature.Kind kind = classify(tags);
                    if (kind == null && properties.has("kind")) {
                        try { kind = OsmSiteFeature.Kind.valueOf(properties.get("kind").getAsString().toUpperCase(Locale.ROOT)); }
                        catch (IllegalArgumentException ignored) { }
                    }
                    add(id, kind, OsmSiteFeature.AreaEvidence.GEOJSON_POLYGON, tags, rings, result, stats);
                } catch (RuntimeException invalid) { increment(stats, "skipped_invalid_geometry"); }
            }
        } else if (root.has("elements")) {
            Map<String, JsonObject> elements = new java.util.HashMap<>();
            for (JsonElement e : root.getAsJsonArray("elements")) { JsonObject o = e.getAsJsonObject(); elements.put(string(o, "type") + "/" + o.get("id").getAsString(), o); }
            for (JsonElement e : root.getAsJsonArray("elements")) {
                increment(stats, "rawObjects");
                try {
                    JsonObject o = e.getAsJsonObject(); String type = string(o, "type"), id = type + "/" + o.get("id").getAsString();
                    Map<String, String> tags = tags(o.get("tags"));
                    if ("node".equals(type)) { increment(stats, "skipped_non_area_node"); continue; }
                    if ("no".equals(normalized(tags.get("area")))) { increment(stats, "skipped_explicit_area_no"); continue; }
                    OsmSiteFeature.Kind kind = classify(tags);
                    OsmSiteFeature.AreaEvidence evidence;
                    List<List<double[]>> rings = new ArrayList<>();
                    if ("way".equals(type)) {
                        List<double[]> ring = osmPoints(o.getAsJsonArray("geometry"));
                        if (!closed(ring)) { increment(stats, "skipped_non_area_open_way"); continue; }
                        boolean explicitArea = "yes".equals(normalized(tags.get("area")));
                        if (kind == OsmSiteFeature.Kind.TRACK && !explicitArea) {
                            // Closed running circuits are normally lines; do not fill their infield.
                            increment(stats, "skipped_ambiguous_track_line"); continue;
                        }
                        evidence = explicitArea ? OsmSiteFeature.AreaEvidence.EXPLICIT_AREA_TAG : OsmSiteFeature.AreaEvidence.CLOSED_WAY_INFERRED;
                        rings.add(ring);
                    } else if ("relation".equals(type)) {
                        if (!"multipolygon".equals(normalized(tags.get("type")))) {
                            increment(stats, "skipped_non_multipolygon_relation"); continue;
                        }
                        if (!relationRings(o, elements, rings)) { increment(stats, "skipped_incomplete_relation"); continue; }
                        evidence = OsmSiteFeature.AreaEvidence.MULTIPOLYGON_RELATION;
                    } else { increment(stats, "skipped_non_area_geometry"); continue; }
                    add(id, kind, evidence, tags, rings, result, stats);
                } catch (RuntimeException invalid) { increment(stats, "skipped_invalid_geometry"); }
            }
        } else throw new SiteSourceException("Site package must be GeoJSON FeatureCollection or Overpass elements");
        return result;
    }
    private static void add(String id, OsmSiteFeature.Kind kind, OsmSiteFeature.AreaEvidence evidence,
        Map<String, String> tags, List<List<double[]>> rings, List<OsmSiteFeature> out, Map<String, Long> stats) {
        if ("no".equals(normalized(tags.get("area")))) { increment(stats, "skipped_explicit_area_no"); return; }
        if (kind == null) { increment(stats, "skipped_unknown_use"); return; }
        double[][] lons = new double[rings.size()][], lats = new double[rings.size()][];
        for (int r = 0; r < rings.size(); r++) {
            lons[r] = new double[rings.get(r).size()]; lats[r] = new double[rings.get(r).size()];
            for (int i = 0; i < lons[r].length; i++) { lons[r][i] = rings.get(r).get(i)[0]; lats[r][i] = rings.get(r).get(i)[1]; }
        }
        int quantity = 0;
        String raw = tags.get("quantity");
        if (raw != null) try { quantity = Math.max(0, Integer.parseInt(raw.trim())); } catch (NumberFormatException ignored) { }
        out.add(new OsmSiteFeature(id, kind, evidence, tags.get("sport"), tags.get("surface"), quantity, lons, lats, tags));
    }
    private static void geoRings(JsonArray polygon, List<List<double[]>> result) {
        for (JsonElement ring : polygon) {
            List<double[]> points = new ArrayList<>();
            for (JsonElement vertex : ring.getAsJsonArray()) { JsonArray xy = vertex.getAsJsonArray(); points.add(new double[]{xy.get(0).getAsDouble(), xy.get(1).getAsDouble()}); }
            if (!closed(points)) throw new IllegalArgumentException("Unclosed GeoJSON polygon ring");
            result.add(points);
        }
    }
    private static List<double[]> osmPoints(JsonArray geometry) {
        List<double[]> result = new ArrayList<>();
        if (geometry == null) return result;
        for (JsonElement e : geometry) { JsonObject p = e.getAsJsonObject(); result.add(new double[]{p.get("lon").getAsDouble(), p.get("lat").getAsDouble()}); }
        return result;
    }
    private static boolean relationRings(JsonObject relation, Map<String, JsonObject> elements, List<List<double[]>> out) {
        if (!relation.has("members")) return false;
        List<List<double[]>> outer = new ArrayList<>(), inner = new ArrayList<>();
        for (JsonElement e : relation.getAsJsonArray("members")) {
            JsonObject member = e.getAsJsonObject();
            String type = string(member, "type"), role = string(member, "role");
            if (!(role == null || role.isBlank() || role.equals("outer") || role.equals("inner"))) continue;
            // Nested or unsupported boundary members are not an excuse to drop a hole.
            if (!"way".equals(type)) return false;
            JsonArray geometry = member.getAsJsonArray("geometry");
            if (geometry == null && member.has("ref")) {
                JsonObject way = elements.get("way/" + member.get("ref").getAsString());
                if (way != null) geometry = way.getAsJsonArray("geometry");
            }
            List<double[]> points = osmPoints(geometry);
            if (points.size() < 2) return false;
            ("inner".equals(role) ? inner : outer).add(points);
        }
        if (outer.isEmpty()) return false;
        return join(outer, out) && join(inner, out);
    }
    private static boolean join(List<List<double[]>> segments, List<List<double[]>> out) {
        while (!segments.isEmpty()) {
            List<double[]> ring = new ArrayList<>(segments.remove(segments.size() - 1));
            while (!same(ring.get(0), ring.get(ring.size() - 1))) {
                boolean appended = false;
                for (int i = 0; i < segments.size(); i++) {
                    List<double[]> next = segments.get(i); double[] end = ring.get(ring.size() - 1);
                    if (same(end, next.get(0))) { ring.addAll(next.subList(1, next.size())); segments.remove(i); appended = true; break; }
                    if (same(end, next.get(next.size() - 1))) {
                        for (int j = next.size() - 2; j >= 0; j--) ring.add(next.get(j));
                        segments.remove(i); appended = true; break;
                    }
                }
                if (!appended) return false;
            }
            if (!closed(ring)) return false;
            out.add(ring);
        }
        return true;
    }
    private static boolean closed(List<double[]> points) { return points.size() >= 4 && same(points.get(0), points.get(points.size() - 1)); }
    private static boolean same(double[] a, double[] b) { return a[0] == b[0] && a[1] == b[1]; }
    private static Map<String, String> tags(JsonElement element) {
        Map<String, String> tags = new LinkedHashMap<>();
        if (element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            String raw = element.getAsString();
            element = JsonParser.parseString(raw);
            tags.put("source_tags", raw);
        }
        if (element != null && element.isJsonObject()) for (var entry : element.getAsJsonObject().entrySet()) {
            if (entry.getValue().isJsonPrimitive()) tags.put(entry.getKey(), entry.getValue().getAsString());
        }
        return tags;
    }
    private static String string(JsonObject object, String key) { return object == null || !object.has(key) || object.get(key).isJsonNull() ? null : object.get(key).getAsString(); }
    private static GeodeticBounds bounds(JsonArray array) {
        if (array == null || array.size() != 4) throw new SiteSourceException("Site coverage must be [south,west,north,east]");
        return new GeodeticBounds(array.get(0).getAsDouble(), array.get(1).getAsDouble(), array.get(2).getAsDouble(), array.get(3).getAsDouble());
    }
    private static List<GeodeticBounds> split(GeodeticBounds b) {
        return b.west() <= b.east() ? List.of(b) : List.of(new GeodeticBounds(b.south(), b.west(), b.north(), 180), new GeodeticBounds(b.south(), -180, b.north(), b.east()));
    }
    private static Area rectangles(GeodeticBounds b) {
        Area result = new Area();
        for (GeodeticBounds w : split(b)) result.add(new Area(new Rectangle2D.Double(w.west(), w.south(), w.east() - w.west(), w.north() - w.south())));
        return result;
    }
    private static long coverageFailures(Map<String, Long> stats) {
        return stats.get("skipped_invalid_geometry") + stats.get("skipped_incomplete_relation")
            + stats.get("skipped_non_multipolygon_relation");
    }
    /** Length framing distinguishes manifest and per-package fields without retaining source bytes. */
    private static void revisionField(MessageDigest digest, byte[] bytes) {
        for (int shift = 56; shift >= 0; shift -= 8) digest.update((byte)((long)bytes.length >>> shift));
        digest.update(bytes);
    }
    private static byte[] bytes(Path p) throws IOException {
        if (!Files.isRegularFile(p) || Files.size(p) > MAX_JSON_BYTES) throw new IOException("Site JSON absent/not regular/exceeds 256 MiB: " + p);
        return Files.readAllBytes(p);
    }
    private static void increment(Map<String, Long> stats, String key) { stats.merge(key, 1L, Long::sum); }
    private static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
    }
    private static String geometryKey(OsmSiteFeature feature) {
        StringBuilder value = new StringBuilder();
        for (String field : new String[]{feature.kind().name(), feature.areaEvidence().name(), feature.sport(), feature.surface(), Integer.toString(feature.quantity())}) {
            identityField(value, field);
        }
        // These tags change admission/layout. Names, source IDs and unrelated
        // descriptive tags intentionally do not prevent geometric deduplication.
        for (String tag : List.of("indoor", "lanes", "width")) {
            identityField(value, tag);
            identityField(value, feature.tags().get(tag));
        }
        List<String> rings = new ArrayList<>();
        for (int r = 0; r < feature.partCount(); r++) {
            List<String> points = new ArrayList<>();
            for (int i = 0; i < feature.pointCount(r); i++) points.add(Double.toHexString(feature.lonAt(r, i)) + "," + Double.toHexString(feature.latAt(r, i)));
            if (points.size() > 1 && points.get(0).equals(points.get(points.size() - 1))) points.remove(points.size() - 1);
            String minimum = points.stream().min(String::compareTo).orElseThrow(), best = null;
            for (int start = 0; start < points.size(); start++) if (points.get(start).equals(minimum)) {
                for (int direction : new int[]{1, -1}) {
                    StringBuilder candidate = new StringBuilder();
                    for (int i = 0; i < points.size(); i++) candidate.append(points.get(Math.floorMod(start + direction * i, points.size()))).append('/');
                    String ring = candidate.toString();
                    if (best == null || ring.compareTo(best) < 0) best = ring;
                }
            }
            rings.add(best);
        }
        rings.sort(String::compareTo);
        for (String ring : rings) value.append(';').append(ring);
        return HexFormat.of().formatHex(sha256().digest(value.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private static void identityField(StringBuilder target, String value) {
        target.append('|');
        if (value == null) target.append("-1:");
        else target.append(value.length()).append(':').append(value);
    }

    /** Immutable median-split geographic BVH, independent of any ID whitelist. */
    private static final class Node {
        final double minX, minY, maxX, maxY;
        final Node left, right;
        final List<OsmSiteFeature> leaf;
        Node(List<OsmSiteFeature> features, Node left, Node right) {
            this.minX = features.stream().mapToDouble(OsmSiteFeature::minLon).min().orElseThrow();
            this.maxX = features.stream().mapToDouble(OsmSiteFeature::maxLon).max().orElseThrow();
            this.minY = features.stream().mapToDouble(OsmSiteFeature::minLat).min().orElseThrow();
            this.maxY = features.stream().mapToDouble(OsmSiteFeature::maxLat).max().orElseThrow();
            this.left = left; this.right = right; this.leaf = left == null ? List.copyOf(features) : List.of();
        }
        static Node build(List<OsmSiteFeature> features) {
            if (features.size() <= 16) return new Node(features, null, null);
            double minX = features.stream().mapToDouble(OsmSiteFeature::minLon).min().orElseThrow(), maxX = features.stream().mapToDouble(OsmSiteFeature::maxLon).max().orElseThrow();
            double minY = features.stream().mapToDouble(OsmSiteFeature::minLat).min().orElseThrow(), maxY = features.stream().mapToDouble(OsmSiteFeature::maxLat).max().orElseThrow();
            boolean longitude = maxX - minX > maxY - minY;
            features.sort(Comparator.comparingDouble(f -> longitude ? (f.minLon() + f.maxLon()) / 2 : (f.minLat() + f.maxLat()) / 2));
            int mid = features.size() / 2;
            return new Node(features, build(new ArrayList<>(features.subList(0, mid))), build(new ArrayList<>(features.subList(mid, features.size()))));
        }
        void query(GeodeticBounds bounds, Set<OsmSiteFeature> out) {
            if (bounds.east() < minX || bounds.west() > maxX || bounds.north() < minY || bounds.south() > maxY) return;
            if (left != null) { left.query(bounds, out); right.query(bounds, out); }
            else for (OsmSiteFeature feature : leaf) if (feature.maxLon() >= bounds.west() && feature.minLon() <= bounds.east() && feature.maxLat() >= bounds.south() && feature.minLat() <= bounds.north()) out.add(feature);
        }
    }
}
