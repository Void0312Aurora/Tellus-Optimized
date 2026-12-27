package com.yucareux.tellus.worldgen.site;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yucareux.tellus.world.data.geo.GeodeticBounds;
import com.yucareux.tellus.world.data.osm.OsmQueryMode;
import com.yucareux.tellus.world.data.osm.OsmSiteFeature;
import com.yucareux.tellus.world.data.osm.TellusOsmSiteSource;
import com.yucareux.tellus.worldgen.global.CubeNetFeatureProjector;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

/** All raw-bbox source objects and all ground-circle sites, never a runtime ID allowlist.
 * Disabled by default: external data is read only under -Dtellus.site.audit=true.
 * No registry bootstrap, deployment, world write, client input or network is involved.
 */
@EnabledIfSystemProperty(named = "tellus.site.audit", matches = "true")
public class RegionalSiteAuditTest {
    public static final Path ROOT = Path.of("/home/void0312/Workshop/output/tellus-wangjiang-campus-radius1km-20261115");
    public static final Path OUTPUT = ROOT.resolve("verification/site-generation-acceptance");
    public static final long SEED = -1019275894061980632L;
    public record Input(JsonObject reference, List<OsmSiteFeature> sites, List<OsmSiteFeature> unknownSites,
                        TellusOsmSiteSource source, List<Map<String,Object>> sourceOmissions) { }

    @Test @Timeout(240)
    void everyRegionalSiteKeepsCompleteGeometryAndProducesExplicitLayoutOrFallback() throws Exception {
        Input input = readAndAssertSource();
        var model = SphereWorldModel.forWorldScale(1);
        var layout = CubeNetLayout.standard(model.config().faceBlocks());
        var first = input.sites().get(0);
        var address = CubeNetFeatureProjector.project(model, layout, first.latAt(0, 0), first.lonAt(0, 0)).orElseThrow();
        var face = CubeNetLayout.Face.values()[address.face()];
        SitePlan.Terrain terrain = (u, v) -> new SitePlan.Sample(80, false, true);
        SitePlan.Protection protection = (u, v) -> false;
        var overlay = CubeNetSiteOverlay.plan(input.sites(), model, layout, face, terrain, protection, 1, SEED);
        assertEquals(input.sites().size(), overlay.plans().size(), "every admitted source record has a plan");
        assertEquals(48, input.sites().size()+input.sourceOmissions().size(), "source omissions remain visible in all 48 candidates");
        Map<String, Integer> kinds = new TreeMap<>(), fallbackCounts = new TreeMap<>(), materialCounts = new TreeMap<>(), reasonCounts = new TreeMap<>();
        List<Object> records = new ArrayList<>();
        int drawn = 0, materialless = 0;
        for (int ordinal = 0; ordinal < input.sites().size(); ordinal++) {
            var feature = input.sites().get(ordinal);
            var plan = overlay.planFor(feature);
            assertNotNull(plan);
            var arnis = ArnisSiteLayout.create(plan, SEED);
            kinds.merge(feature.kind().name(), 1, Integer::sum);
            fallbackCounts.merge(plan.fallback().name(), 1, Integer::sum);
            assertFalse(plan.reason().isBlank(), "a fallback/result must explain its whole-site decision");
            for (String reason : arnis.reasons()) reasonCounts.merge(reason, 1, Integer::sum);
            Map<String, Integer> materials = new TreeMap<>();
            int surfaces = 0, marked = 0, intentionalNull = 0;
            for (var cell : plan.cells()) {
                var material = arnis.surfaceAt(cell.x(), cell.z());
                if (material != null) {
                    assertTrue(plan.contains(cell.x(), cell.z()) && !plan.protectedAt(cell.x(), cell.z()));
                    materials.merge(material.name(), 1, Integer::sum); surfaces++;
                } else intentionalNull++;
                if (arnis.markedAt(cell.x(), cell.z())) {
                    assertEquals(ArnisSiteLayout.Material.WHITE_CONCRETE, material); marked++;
                }
            }
            for (var prop : arnis.placements()) {
                assertTrue(plan.contains(prop.x(), prop.z()), "facility escaped original site mask");
                assertFalse(plan.protectedAt(prop.x(), prop.z()));
                assertTrue(prop.dy() == 1 || prop.dy() == 2, "unexpected facility vertical extent");
                assertNotNull(prop.material());
            }
            assertEquals(surfaces, arnis.statistics().get("surfaceCells").intValue());
            assertEquals(marked, arnis.statistics().get("markedCells").intValue());
            if (plan.fallback() != SitePlan.Fallback.NONE) {
                assertEquals(0, surfaces); assertTrue(arnis.placements().isEmpty());
                assertFalse(arnis.reasons().isEmpty(), "unsupported is not silently counted as rendered");
            } else if (arnis.supported()) drawn++;
            else { materialless++; assertFalse(arnis.reasons().isEmpty(), "missing surface requires an explicit reason"); }
            if (feature.kind() == OsmSiteFeature.Kind.VENUE || feature.kind() == OsmSiteFeature.Kind.SWIMMING_POOL) {
                assertEquals(SitePlan.Fallback.UNSUPPORTED, plan.fallback(), "first version explicitly defers venues/pools");
                assertEquals(0, surfaces);
            }
            var standalone = SitePlan.create(feature, model, layout, face, terrain, protection, 1, SEED);
            var renamed = SitePlan.create(input.unknownSites().get(ordinal), model, layout, face, terrain, protection, 1, SEED);
            assertEquals(standalone.fallback(), renamed.fallback());
            assertEquals(standalone.cells(), renamed.cells(), "changing OSM identity changed the footprint");
            var a = ArnisSiteLayout.create(standalone, SEED);
            var b = ArnisSiteLayout.create(renamed, SEED);
            for (var cell : standalone.cells()) {
                assertEquals(standalone.surfaceY(cell.x(), cell.z()), renamed.surfaceY(cell.x(), cell.z()));
                assertEquals(a.surfaceAt(cell.x(), cell.z()), b.surfaceAt(cell.x(), cell.z()), "ID-only change altered material");
                assertEquals(a.markedAt(cell.x(), cell.z()), b.markedAt(cell.x(), cell.z()));
            }
            assertEquals(a.placements(), b.placements(), "geometry and seed, not an allowlisted ID, determine facilities");
            materials.forEach((key, count) -> materialCounts.merge(key, count, Integer::sum));
            var record = new LinkedHashMap<String, Object>();
            record.put("id", feature.id()); record.put("kind", feature.kind().name()); record.put("sport", feature.sport());
            record.put("sourceSurface", feature.surface()); record.put("quantity", feature.quantity()); record.put("vertices", points(feature));
            record.put("fallback", plan.fallback().name()); record.put("planReason", plan.reason());
            record.put("layoutReasons", arnis.reasons()); record.put("layoutStatistics", arnis.statistics());
            record.put("surfaceCells", surfaces); record.put("markedCells", marked); record.put("nullSurfaceCells", intentionalNull);
            record.put("materials", materials); record.put("placements", arnis.placements().size());
            record.put("renderStatus", plan.fallback() != SitePlan.Fallback.NONE ? "EXPLICIT_PLAN_FALLBACK" : arnis.supported() ? "LAYOUT_AVAILABLE" : "EXPLICIT_LAYOUT_OMISSION");
            records.add(record);
        }
        assertEquals(input.sites().size(), kinds.values().stream().mapToInt(Integer::intValue).sum());
        assertTrue(drawn > 0, "a report of only skipped sites is not an acceptance pass");
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("status", "SOURCE_AND_PURE_PLANNING_PASS_NATIVE_CHECK_SEPARATE"); report.put("createdAt", Instant.now().toString());
        report.put("scope", "whole bbox 129 raw objects, 71 admitted area features and 2 ambiguous closed track lines; all 48 ground-circle candidates accounted, no ID whitelist");
        report.put("referenceSummary", input.reference().getAsJsonObject("summary")); report.put("sourceStatistics", input.source().statistics());
        report.put("regionalQueryHadCacheMiss", false); report.put("outsideCoverageProbeExpectedCacheMiss", true);
        report.put("sourceOmissions", input.sourceOmissions()); report.put("originalRegionalCandidates", 48);
        report.put("admittedRegionalAreas", input.sites().size());
        report.put("regionalKindCounts", kinds); report.put("fallbackCounts", fallbackCounts); report.put("drawnLayouts", drawn);
        report.put("materiallessLayoutsWithExplicitReasons", materialless); report.put("materialCellCounts", materialCounts);
        report.put("allLayoutReasons", reasonCounts); report.put("records", records);
        report.put("limitations", List.of("VENUE/SWIMMING_POOL explicitly unsupported in this first version, not painted-site passes", "Terrain is injected; runtime DEM/OSM and native rendered blocks require separate checks"));
        writeReport("tellus.site.auditRegionalOutput", "regional-runtime-audit.json", report);
    }

    /** Shared opt-in reference loader for the native test; source loading itself never uses these IDs. */
    public static Input readAndAssertSource() throws Exception {
        Path referencePath = configured("tellus.site.auditReference", OUTPUT.resolve("source-reference.json"));
        JsonObject reference;
        try (var reader = Files.newBufferedReader(referencePath)) { reference = JsonParser.parseReader(reader).getAsJsonObject(); }
        Path manifest = configured("tellus.site.auditManifest", ROOT.resolve("verification/site-source-integration/assets/manifest.json"));
        JsonObject manifestJson;
        try (var reader = Files.newBufferedReader(manifest)) { manifestJson = JsonParser.parseReader(reader).getAsJsonObject(); }
        String rawSha256 = reference.getAsJsonObject("rawSource").get("sha256").getAsString();
        boolean originalWholeQueryPackaged = false;
        for (var element : manifestJson.getAsJsonArray("packages")) {
            var item = element.getAsJsonObject();
            if (item.has("sha256") && rawSha256.equals(item.get("sha256").getAsString())) originalWholeQueryPackaged = true;
        }
        assertTrue(originalWholeQueryPackaged, "runtime package must include original whole-bbox source bytes, not only selected audit IDs");
        var source = TellusOsmSiteSource.load(manifest);
        assertTrue(source.enabled() && source.available());
        var boundsArray = reference.getAsJsonArray("sourceQueryBoundsSouthWestNorthEast");
        var bounds = new GeodeticBounds(boundsArray.get(0).getAsDouble(), boundsArray.get(1).getAsDouble(), boundsArray.get(2).getAsDouble(), boundsArray.get(3).getAsDouble());
        var result = source.sitesForGeoAreaWithStatus(bounds, OsmQueryMode.NON_BLOCKING);
        assertFalse(result.hadCacheMiss(), "selected-tag query coverage must be complete");
        assertEquals(71, result.features().size(), "all admitted expanded-bbox areas are loaded, not an audit ID list");
        assertEquals(2L,source.statistics().get("skipped_ambiguous_track_line").longValue());
        assertEquals(129L, source.statistics().get("rawObjects").longValue());
        assertEquals(55L, source.statistics().get("skipped_non_area_node").longValue());
        assertEquals(1L, source.statistics().get("skipped_non_area_open_way").longValue());
        assertTrue(source.sitesForGeoAreaWithStatus(new GeodeticBounds(0, 0, 0.01, 0.01), OsmQueryMode.NON_BLOCKING).hadCacheMiss());
        Path aliasPath = Path.of(reference.getAsJsonObject("unknownIdentityFixture").get("manifest").getAsString());
        long offset = reference.getAsJsonObject("unknownIdentityFixture").get("idOffset").getAsLong();
        var renamedSource = TellusOsmSiteSource.load(aliasPath);
        var renamedQuery = renamedSource.sitesForGeoAreaWithStatus(bounds, OsmQueryMode.NON_BLOCKING);
        assertFalse(renamedQuery.hadCacheMiss()); assertEquals(result.features().size(), renamedQuery.features().size());
        var originalById = result.features().stream().collect(Collectors.toMap(OsmSiteFeature::id, Function.identity()));
        var renamedById = renamedQuery.features().stream().collect(Collectors.toMap(OsmSiteFeature::id, Function.identity()));
        List<OsmSiteFeature> originals = new ArrayList<>(), renamed = new ArrayList<>();
        List<Map<String,Object>> omissions=new ArrayList<>();
        for (var element : reference.getAsJsonArray("regional")) {
            var expected = element.getAsJsonObject();
            String prefix = expected.get("osmType").getAsString() + "/";
            long id = expected.get("osmId").getAsLong();
            var feature = originalById.get(prefix + id); var alias = renamedById.get(prefix + (id + offset));
            if (feature == null) {
                assertNull(alias,"ID renaming must not change source admission");
                assertEquals("TRACK",expected.get("kind").getAsString());
                assertFalse(expected.getAsJsonObject("tags").has("area"),"only explicitly ambiguous track lines may be omitted");
                omissions.add(Map.of("id",prefix+id,"status","SOURCE_OMISSION","reason","AMBIGUOUS_CLOSED_TRACK_LINE"));
                continue;
            }
            assertNotNull(alias, "unknown ID was dropped by source");
            assertEquals(feature.areaEvidence(),alias.areaEvidence());
            assertEquals(expected.get("kind").getAsString(), feature.kind().name());
            assertEquals(feature.kind(), alias.kind()); assertEquals(feature.sport(), alias.sport());
            assertEquals(feature.surface(), alias.surface()); assertEquals(feature.quantity(), alias.quantity()); assertEquals(feature.tags(), alias.tags());
            var rings = expected.getAsJsonObject("footprint").getAsJsonArray("coordinates");
            assertEquals(rings.size(), feature.partCount()); assertEquals(feature.partCount(), alias.partCount());
            for (int ring = 0; ring < rings.size(); ring++) {
                JsonArray points = rings.get(ring).getAsJsonArray(); assertEquals(points.size(), feature.pointCount(ring));
                for (int i = 0; i < points.size(); i++) {
                    var p = points.get(i).getAsJsonArray();
                    assertEquals(p.get(0).getAsDouble(), feature.lonAt(ring, i), 1E-10, "source geometry was clipped/changed");
                    assertEquals(p.get(1).getAsDouble(), feature.latAt(ring, i), 1E-10);
                    assertEquals(feature.lonAt(ring, i), alias.lonAt(ring, i)); assertEquals(feature.latAt(ring, i), alias.latAt(ring, i));
                }
            }
            originals.add(feature); renamed.add(alias);
        }
        assertEquals(46, originals.size());
        assertEquals(2,omissions.size());
        return new Input(reference, List.copyOf(originals), List.copyOf(renamed), source,List.copyOf(omissions));
    }

    public static void writeReport(String property, String defaultName, Object report) throws Exception {
        Path output = configured(property, OUTPUT.resolve(defaultName));
        assertTrue(output.startsWith(OUTPUT.toAbsolutePath().normalize()));
        assertFalse(Files.exists(output), "use a fresh explicit audit report path for reruns");
        Files.createDirectories(output.getParent()); assertTrue(output.getParent().toRealPath().startsWith(OUTPUT.toRealPath()));
        Files.writeString(output, new GsonBuilder().setPrettyPrinting().serializeNulls().create().toJson(report) + "\n", StandardOpenOption.CREATE_NEW);
        System.out.println("SITE_REGIONAL_AUDIT " + output);
    }
    private static Path configured(String property, Path fallback) { return Path.of(System.getProperty(property, fallback.toString())).toAbsolutePath().normalize(); }
    private static int points(OsmSiteFeature f) { int count = 0; for (int p = 0; p < f.partCount(); p++) count += f.pointCount(p); return count; }
}
