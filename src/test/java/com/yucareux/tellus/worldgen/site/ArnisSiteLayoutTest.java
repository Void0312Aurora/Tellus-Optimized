package com.yucareux.tellus.worldgen.site;

import com.yucareux.tellus.world.data.osm.OsmSiteFeature;
import com.yucareux.tellus.world.data.osm.OsmSiteFeature.Kind;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** Pure geometry/material tests: no Minecraft Blocks or live terrain/server. */
class ArnisSiteLayoutTest {
    private static final SphereWorldModel MODEL = SphereWorldModel.forWorldScale(1);
    private static final CubeNetLayout LAYOUT = CubeNetLayout.standard(MODEL.config().faceBlocks());
    private static final CubeNetLayout.Face FACE = CubeNetLayout.Face.POS_Z;
    private static final int X = LAYOUT.faceSize() / 2 + 100;
    private static final int Z = LAYOUT.faceSize() / 2 + 100;
    private static final SitePlan.Protection CLEAR = (x, z) -> false;

    @Test void rotatedSoccerUsesWholeFaceLongestBoundaryAxisOnEveryFace() {
        for (var face : CubeNetLayout.Face.values()) {
            var feature = feature(face, Kind.PITCH, "soccer", null, 1, Map.of(), rotated(60, 30, Math.PI / 6));
            var plan = plan(face, feature, CLEAR);
            var layout = ArnisSiteLayout.create(plan, 19);
            assertEquals(1, layout.statistics().get("courtsDrawn"));
            assertTrue(layout.statistics().get("markedCells") > 80);
            assertFalse(layout.placements().isEmpty());
            long diagonalHalfway = plan.cells().stream().filter(p -> {
                double u = (p.x() - X) * Math.cos(Math.PI / 6) + (p.z() - Z) * Math.sin(Math.PI / 6);
                double v = -(p.x() - X) * Math.sin(Math.PI / 6) + (p.z() - Z) * Math.cos(Math.PI / 6);
                return Math.abs(u) < .4 && Math.abs(v) > 6 && Math.abs(v) < 12 && layout.markedAt(p.x(), p.z());
            }).count();
            assertTrue(diagonalHalfway >= 5, face.name());
            assertClipped(plan, layout);
        }
    }

    @Test void concaveFootprintAndHoleClipEveryMarkAndFacility() {
        double[][] concave = {{X, Z}, {X + 60, Z}, {X + 60, Z + 25}, {X + 38, Z + 25},
            {X + 38, Z + 50}, {X, Z + 50}, {X, Z}};
        var f = feature(FACE, Kind.PITCH, "soccer", null, 1, Map.of(), concave,
            rectangle(X + 5, Z + 5, X + 13, Z + 13));
        var plan = plan(FACE, f, CLEAR);
        var layout = ArnisSiteLayout.create(plan, 21);
        assertEquals(0, layout.statistics().get("courtsDrawn"));
        assertEquals(0, layout.statistics().get("markedCells"));
        assertTrue(layout.supported(), "valid remaining cover is still usable");
        assertNull(layout.surfaceAt(X + 8, Z + 8));
        assertNull(layout.surfaceAt(X + 50, Z + 40));
        assertClipped(plan, layout);
    }

    @Test void smallUnknownAndUntaggedPitchesNeverInventSpecializedMarkings() {
        var tiny = plan(FACE, feature(FACE, Kind.PITCH, "soccer", null, 1, Map.of(), rectangle(X, Z, X + 7, Z + 5)), CLEAR);
        var small = ArnisSiteLayout.create(tiny, 3);
        assertEquals(0, small.statistics().get("courtsDrawn"));
        assertEquals(0, small.statistics().get("markedCells"));
        assertTrue(small.placements().isEmpty());
        for (String sport : new String[]{null, "unrecognized_sport", "multi", "netball"}) {
            var plan = plan(FACE, feature(FACE, Kind.PITCH, sport, null, 0, Map.of(), rectangle(X, Z, X + 50, Z + 30)), CLEAR);
            var layout = ArnisSiteLayout.create(plan, 3);
            assertTrue(layout.supported());
            assertEquals(0, layout.statistics().get("markedCells"));
            assertTrue(layout.placements().isEmpty());
            assertTrue(layout.reasons().stream().anyMatch(s -> s.contains("NO_INVENTED_MARKINGS")));
        }
    }

    @Test void explicitQuantityFourCreatesFourCourtsRatherThanOneGiantCourt() {
        var p = plan(FACE, feature(FACE, Kind.PITCH, "tennis", null, 4, Map.of(), rectangle(X, Z, X + 90, Z + 60)), CLEAR);
        var layout = ArnisSiteLayout.create(p, 7);
        assertEquals(4, layout.statistics().get("courtsRequested"));
        assertEquals(4, layout.statistics().get("courtsDrawn"));
        assertEquals(0, layout.statistics().get("courtsOmitted"));
        assertTrue(layout.reasons().stream().anyMatch(s -> s.startsWith("QUANTITY_GRID_INFERRED:")));
        assertTrue(layout.placements().size() > 12);
        assertClipped(p, layout);
        var tooSmall = plan(FACE, feature(FACE, Kind.PITCH, "tennis", null, 4, Map.of(), rectangle(X, Z, X + 20, Z + 12)), CLEAR);
        var limited = ArnisSiteLayout.create(tooSmall, 7);
        assertEquals(0, limited.statistics().get("courtsDrawn"));
        assertTrue(limited.reasons().contains("QUANTITY_NO_FIT_SURFACE_ONLY"));
    }

    @Test void explicitSurfaceWinsAndUnknownSurfaceHasAnObservableCategoryDefault() {
        for (var entry : Map.of("grass", ArnisSiteLayout.Material.GRASS, "dirt", ArnisSiteLayout.Material.DIRT,
            "tartan", ArnisSiteLayout.Material.RED_TERRACOTTA, "asphalt", ArnisSiteLayout.Material.GRAY_CONCRETE,
            "artificial_turf", ArnisSiteLayout.Material.GREEN_WOOL).entrySet()) {
            var p = plan(FACE, feature(FACE, Kind.PITCH, null, entry.getKey(), 0, Map.of(), rectangle(X, Z, X + 40, Z + 25)), CLEAR);
            assertEquals(entry.getValue(), ArnisSiteLayout.create(p, 5).surfaceAt(X + 10, Z + 10));
        }
        var p = plan(FACE, feature(FACE, Kind.PITCH, null, "unmapped", 0, Map.of(), rectangle(X, Z, X + 40, Z + 25)), CLEAR);
        var layout = ArnisSiteLayout.create(p, 5);
        assertEquals(ArnisSiteLayout.Material.GREEN_TERRACOTTA, layout.surfaceAt(X + 10, Z + 10));
        assertTrue(layout.reasons().contains("UNKNOWN_SURFACE_CATEGORY_DEFAULT:unmapped"));
    }

    @Test void roadWaterAndBuildingProtectionSuppressSurfaceLinesAndAboveGroundProps() {
        var p = plan(FACE, feature(FACE, Kind.PITCH, "tennis", null, 2, Map.of(), rectangle(X, Z, X + 60, Z + 40)),
            (x, z) -> x >= X + 20 && x <= X + 25 || z == Z + 12);
        var layout = ArnisSiteLayout.create(p, 8);
        for (var cell : p.cells()) if (p.protectedAt(cell.x(), cell.z())) {
            assertNull(layout.surfaceAt(cell.x(), cell.z()));
            assertFalse(layout.markedAt(cell.x(), cell.z()));
        }
        assertTrue(layout.statistics().get("protectedCells") > 0);
        assertClipped(p, layout);
    }

    @Test void exactTrackAreaKeepsItsSourceInfieldAndDoesNotInventOrTruncateLanes() {
        var p = plan(FACE, feature(FACE, Kind.TRACK, "running", "tartan", 0, Map.of("lanes", "8"),
            rectangle(X, Z, X + 90, Z + 48), rectangle(X+8,Z+8,X+82,Z+40)), CLEAR);
        var layout = ArnisSiteLayout.create(p, 9);
        assertEquals(SitePlan.Fallback.NONE,p.fallback());
        assertNull(layout.surfaceAt(X + 45, Z + 24));
        assertFalse(layout.markedAt(X + 45, Z + 24));
        assertEquals(p.cells().size(),layout.statistics().get("surfaceCells"));
        assertTrue(layout.statistics().get("markedCells") > 0);
        assertEquals(0,layout.statistics().get("trackLanes"));
        assertTrue(layout.reasons().contains("TRACK_EXACT_AREA_PRESERVES_SOURCE_INFIELD"));
        assertTrue(layout.reasons().contains("TRACK_BOUNDARY_LINES_ONLY_LANE_LAYOUT_DEFERRED:8"));
        assertClipped(p, layout);
    }

    @Test void aProtectedStripRejectsTheWholeCourtInsteadOfDrawingBrokenLinesAndNets() {
        var p=plan(FACE,feature(FACE,Kind.PITCH,"tennis",null,1,Map.of(),rectangle(X,Z,X+60,Z+30)),
            (x,z)->x==X+30);
        var layout=ArnisSiteLayout.create(p,19);
        assertTrue(layout.supported());
        assertEquals(0,layout.statistics().get("courtsDrawn"));
        assertEquals(0,layout.statistics().get("markedCells"));
        assertTrue(layout.placements().isEmpty());
        assertTrue(layout.reasons().stream().anyMatch(r->r.startsWith("COURT_UNUSABLE_FOOTPRINT_OR_PROTECTION:")));
    }

    @Test void badmintonAndTableTennisAreExplicitTellUsAdditionsWithClippedNetsAndTables() {
        var badminton = plan(FACE, feature(FACE, Kind.PITCH, "badminton", null, 1, Map.of(), rectangle(X, Z, X + 28, Z + 16)), CLEAR);
        var b = ArnisSiteLayout.create(badminton, 22);
        assertTrue(b.reasons().contains("TELLUS_ADDED_BADMINTON"));
        assertTrue(b.statistics().get("markedCells") > 0);
        assertFalse(b.placements().isEmpty());
        assertClipped(badminton, b);
        var table = plan(FACE, feature(FACE, Kind.PITCH, "table_tennis", null, 4, Map.of(), rectangle(X, Z, X + 28, Z + 16)), CLEAR);
        var t = ArnisSiteLayout.create(table, 22);
        assertEquals(4, t.statistics().get("courtsDrawn"));
        assertTrue(t.reasons().contains("TELLUS_ADDED_TABLE_TENNIS"));
        assertEquals(36, t.placements().stream().filter(p -> p.material() == ArnisSiteLayout.Material.BLUE_CONCRETE).count());
        assertEquals(0, t.statistics().get("markedCells"));
        assertClipped(table, t);
    }

    @Test void parksAreSparseTreeFreeAndStableAcrossSeedQueryAndFeatureOrder() {
        var f = feature(FACE, Kind.PARK, null, null, 0, Map.of(), rectangle(X, Z, X + 180, Z + 120));
        var p = plan(FACE, f, (x, z) -> x == X + 30);
        var a = ArnisSiteLayout.create(p, 50);
        var b = ArnisSiteLayout.create(plan(FACE, f, (x, z) -> x == X + 30), 50);
        assertFalse(a.placements().isEmpty());
        assertTrue(a.placements().size() <= 128);
        assertEquals(a.placements(), b.placements());
        assertEquals(a.statistics(), b.statistics());
        assertNotEquals(a.placements(), ArnisSiteLayout.create(p, 51).placements());
        for (var prop : a.placements()) assertTrue(List.of(ArnisSiteLayout.Material.DANDELION,
            ArnisSiteLayout.Material.POPPY, ArnisSiteLayout.Material.FERN, ArnisSiteLayout.Material.SHORT_GRASS).contains(prop.material()));
        var cells = p.cells();
        for (int i = cells.size() - 1; i >= 0; i--) {
            var cell = cells.get(i);
            assertEquals(a.surfaceAt(cell.x(), cell.z()), b.surfaceAt(cell.x(), cell.z()));
        }
        assertClipped(p, a);
    }

    @Test void arbitrarySourceIdRenameDoesNotChangeAnySurfaceOrPlant() {
        var original = feature(FACE, Kind.GARDEN, null, null, 0, Map.of(), rectangle(X, Z, X + 180, Z + 120));
        double[][] lons = new double[original.partCount()][], lats = new double[original.partCount()][];
        for (int i = 0; i < original.partCount(); i++) {
            lons[i] = new double[original.pointCount(i)]; lats[i] = new double[original.pointCount(i)];
            for (int j = 0; j < original.pointCount(i); j++) {
                lons[i][j] = original.lonAt(i, j); lats[i][j] = original.latAt(i, j);
            }
        }
        var alias = new OsmSiteFeature("arbitrary-unlisted-site-alias", original.kind(), original.sport(),
            original.surface(), original.quantity(), lons, lats, original.tags());
        var a = ArnisSiteLayout.create(plan(FACE, original, CLEAR), 90);
        var b = ArnisSiteLayout.create(plan(FACE, alias, CLEAR), 90);
        assertEquals(a.placements(), b.placements());
        assertEquals(a.statistics(), b.statistics());
        assertEquals(a.reasons(), b.reasons());
    }

    @Test void parkingHasAislesAndVenueOrPlanFallbackNeverPaintsAnEntireCampus() {
        var p = plan(FACE, feature(FACE, Kind.PARKING, null, null, 0, Map.of(), rectangle(X, Z, X + 60, Z + 40)), CLEAR);
        var parking = ArnisSiteLayout.create(p, 30);
        assertTrue(parking.statistics().get("markedCells") > 0);
        assertTrue(parking.statistics().get("surfaceCells") > parking.statistics().get("markedCells") * 2);
        assertTrue(parking.placements().isEmpty());
        assertClipped(p, parking);
        var venue = plan(FACE, feature(FACE, Kind.VENUE, null, "concrete", 0, Map.of("landuse", "education"), rectangle(X, Z, X + 100, Z + 80)), CLEAR);
        var v = ArnisSiteLayout.create(venue, 30);
        assertFalse(v.supported()); assertTrue(v.placements().isEmpty()); assertNull(v.surfaceAt(X + 10, Z + 10));
        var missing = SitePlan.create(p.feature(), MODEL, LAYOUT, FACE, (x, z) -> new SitePlan.Sample(0, false, false), CLEAR, 1, 30);
        assertNotEquals(SitePlan.Fallback.NONE, missing.fallback());
        var m = ArnisSiteLayout.create(missing, 30);
        assertFalse(m.supported()); assertTrue(m.placements().isEmpty());
    }

    private static void assertClipped(SitePlan plan, ArnisSiteLayout layout) {
        var bounds = plan.bounds();
        for (int z = bounds.minZ() - 2; z <= bounds.maxZ() + 2; z++) for (int x = bounds.minX() - 2; x <= bounds.maxX() + 2; x++) {
            if (!plan.contains(x, z) || plan.protectedAt(x, z)) {
                assertNull(layout.surfaceAt(x, z), x + "," + z);
                assertFalse(layout.markedAt(x, z));
            }
        }
        for (var prop : layout.placements()) {
            assertTrue(plan.contains(prop.x(), prop.z()));
            assertFalse(plan.protectedAt(prop.x(), prop.z()));
            assertTrue(prop.dy() >= 1 && prop.dy() <= 2);
            assertNotNull(prop.material());
        }
    }
    private static SitePlan plan(CubeNetLayout.Face face, OsmSiteFeature feature, SitePlan.Protection protection) {
        return SitePlan.create(feature, MODEL, LAYOUT, face, (x, z) -> new SitePlan.Sample(100, false, true), protection, 1, 17);
    }
    private static double[][] rectangle(double minX, double minZ, double maxX, double maxZ) {
        return new double[][]{{minX, minZ}, {maxX, minZ}, {maxX, maxZ}, {minX, maxZ}, {minX, minZ}};
    }
    private static double[][] rotated(double length, double width, double angle) {
        var points = rectangle(-length / 2, -width / 2, length / 2, width / 2);
        for (var p : points) {
            double x = p[0], z = p[1];
            p[0] = X + .25 + x * Math.cos(angle) - z * Math.sin(angle);
            p[1] = Z + .25 + x * Math.sin(angle) + z * Math.cos(angle);
        }
        return points;
    }
    private static OsmSiteFeature feature(CubeNetLayout.Face face, Kind kind, String sport, String surface,
        int quantity, Map<String, String> tags, double[][]... rings) {
        double[][] lon = new double[rings.length][], lat = new double[rings.length][];
        for (int i = 0; i < rings.length; i++) {
            lon[i] = new double[rings[i].length]; lat[i] = new double[rings[i].length];
            for (int j = 0; j < rings[i].length; j++) {
                var geo = MODEL.continuedSurfacePoint(face.index(), rings[i][j][0], rings[i][j][1]);
                lon[i][j] = geo.longitude(); lat[i][j] = geo.latitude();
            }
        }
        return new OsmSiteFeature("pure-site", kind, sport, surface, quantity, lon, lat, tags);
    }
}
