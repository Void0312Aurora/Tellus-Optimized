package com.yucareux.tellus.world.data.osm;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.yucareux.tellus.world.data.geo.GeodeticBounds;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TellusOsmSiteSourceTest {
    @TempDir Path temp;
    private int counter;
    private static final GeodeticBounds ALL = new GeodeticBounds(29, 99, 32, 103);

    @Test void defaultWithoutInstalledPackageIsDisabledAndNeverFetchesNetwork() throws Exception {
        String oldGame = System.getProperty("tellus.gameDir"), oldManifest = System.getProperty(TellusOsmSiteSource.MANIFEST_PROPERTY);
        try {
            System.setProperty("tellus.gameDir", temp.toString()); System.clearProperty(TellusOsmSiteSource.MANIFEST_PROPERTY);
            var source = new TellusOsmSiteSource();
            assertFalse(source.enabled()); assertFalse(source.available());
            var result = source.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.BLOCKING);
            assertTrue(result.features().isEmpty()); assertFalse(result.hadCacheMiss());
            assertEquals(TellusOsmSiteSource.QueryStatus.DISABLED, result.status());
            assertTrue(source.revision().matches("disabled:[0-9a-f]{64}"));
            assertEquals(source.revision(), new TellusOsmSiteSource().revision());
        } finally { restore("tellus.gameDir", oldGame); restore(TellusOsmSiteSource.MANIFEST_PROPERTY, oldManifest); }
    }

    @Test void explicitMissingManifestThrowsInsteadOfPretendingDisabled() {
        assertThrows(TellusOsmSiteSource.SiteSourceException.class, () -> TellusOsmSiteSource.load(temp.resolve("missing.json")));
        String old = System.getProperty(TellusOsmSiteSource.MANIFEST_PROPERTY);
        try {
            System.setProperty(TellusOsmSiteSource.MANIFEST_PROPERTY, temp.resolve("absent.json").toString());
            assertThrows(TellusOsmSiteSource.SiteSourceException.class, TellusOsmSiteSource::loadConfigured);
        } finally { restore(TellusOsmSiteSource.MANIFEST_PROPERTY, old); }
    }

    @Test void unknownIdsAndChangedNamesDoNotChangePurposeOrCoordinates() throws Exception {
        Map<String, Object> a = geo("unlisted-new-id", Map.of("leisure", "pitch", "sport", "soccer", "name", "Not a campus name"), ring(100, 30, 100.01, 30.01));
        Map<String, Object> b = geo("another-arbitrary-id", Map.of("leisure", "pitch", "sport", "soccer", "name", "Changed name"), ring(100, 30, 100.01, 30.01));
        var one = TellusOsmSiteSource.load(manifest(packageOf(collection(a), ALL, true))).sitesForGeoArea(ALL).get(0);
        var two = TellusOsmSiteSource.load(manifest(packageOf(collection(b), ALL, true))).sitesForGeoArea(ALL).get(0);
        assertEquals(one.kind(), two.kind()); assertEquals(one.sport(), two.sport());
        assertEquals(one.areaSquareMeters(), two.areaSquareMeters()); assertEquals(one.lonAt(0, 2), two.lonAt(0, 2));
    }

    @Test void spatialQueryFiltersPolygonsAndRetainsUnclippedFullGeometry() throws Exception {
        var near = geo("near", Map.of("leisure", "garden"), ring(100, 30, 100.01, 30.01));
        var far = geo("far", Map.of("leisure", "park"), ring(102, 31, 102.01, 31.01));
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(near, far), ALL, true)));
        var result = source.sitesForGeoAreaWithStatus(new GeodeticBounds(30.002, 100.002, 30.003, 100.003), OsmQueryMode.NON_BLOCKING);
        assertFalse(result.hadCacheMiss()); assertEquals(1, result.features().size());
        assertEquals(TellusOsmSiteSource.QueryStatus.AVAILABLE, result.status());
        assertEquals("near", result.features().get(0).id()); assertEquals(100.01, result.features().get(0).maxLon());
        assertEquals(30, result.features().get(0).minLat());
    }

    @Test void holeQueryReturnsNoPolygonButCoverageRemainsComplete() throws Exception {
        var f = geo("donut", Map.of("leisure", "park"), ring(100, 30, 100.04, 30.04), ring(100.01, 30.01, 100.03, 30.03));
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(f), ALL, true)));
        var result = source.sitesForGeoAreaWithStatus(new GeodeticBounds(30.015, 100.015, 30.025, 100.025), OsmQueryMode.NON_BLOCKING);
        assertTrue(result.features().isEmpty()); assertFalse(result.hadCacheMiss());
        assertEquals(TellusOsmSiteSource.QueryStatus.COVERED_EMPTY, result.status());
    }

    @Test void bboxCandidatesKeepEnclosingHoleFeatureWithoutChangingExactQueries() throws Exception {
        var donut = geo("donut", Map.of("leisure", "park"), ring(100, 30, 100.04, 30.04), ring(100.01, 30.01, 100.03, 30.03));
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(donut), ALL, true)));
        var bounds = new GeodeticBounds(30.015, 100.015, 30.025, 100.025);
        var exact = source.sitesForGeoAreaWithStatus(bounds, OsmQueryMode.NON_BLOCKING);
        var candidates = source.sitesForGeoAreaCandidatesWithStatus(bounds, OsmQueryMode.NON_BLOCKING);
        assertEquals(TellusOsmSiteSource.QueryStatus.COVERED_EMPTY, exact.status()); assertTrue(exact.features().isEmpty());
        assertEquals(TellusOsmSiteSource.QueryStatus.AVAILABLE, candidates.status()); assertFalse(candidates.hadCacheMiss());
        assertEquals(1, candidates.features().size());
        var whole = candidates.features().get(0);
        assertEquals(2, whole.partCount()); assertEquals(100, whole.minLon()); assertEquals(100.04, whole.maxLon());
        assertFalse(whole.containsLonLat(100.02, 30.02), "candidate geometry still retains its original hole");
        assertThrows(UnsupportedOperationException.class, () -> candidates.features().clear());
    }

    @Test void bboxCandidateQueryRetainsIncompleteCoverageAndNeverClaimsAGapCovered() throws Exception {
        var feature = geo("cross-border", Map.of("leisure", "park"), ring(100, 30, 102, 30.01));
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(feature), new GeodeticBounds(29, 99, 32, 101), true)));
        var bounds = new GeodeticBounds(30, 100.5, 30.01, 101.5);
        var result = source.sitesForGeoAreaCandidatesWithStatus(bounds, OsmQueryMode.BLOCKING);
        assertEquals(TellusOsmSiteSource.QueryStatus.INCOMPLETE, result.status()); assertTrue(result.hadCacheMiss());
        assertEquals(1, result.features().size()); assertEquals(102, result.features().get(0).maxLon());
        assertEquals(TellusOsmSiteSource.QueryStatus.INCOMPLETE, source.sitesForGeoAreaWithStatus(bounds, OsmQueryMode.BLOCKING).status());
    }

    @Test void geoJsonMultipolygonKeepsBothFullOutersAndHole() throws Exception {
        var polygons = List.of(List.of(ring(100, 30, 100.04, 30.04), ring(100.01, 30.01, 100.03, 30.03)), List.<double[][]>of(ring(101, 31, 101.01, 31.01)));
        var f = Map.of("type", "Feature", "id", "multipolygon", "properties", Map.of("source_tags", Map.of("leisure", "park")),
            "geometry", Map.of("type", "MultiPolygon", "coordinates", polygons));
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(f), ALL, true)));
        var feature = source.sitesForGeoArea(ALL).get(0);
        assertEquals(3, feature.partCount()); assertFalse(feature.containsLonLat(100.02, 30.02)); assertTrue(feature.containsLonLat(101.005, 31.005));
        assertEquals(OsmSiteFeature.AreaEvidence.GEOJSON_POLYGON, feature.areaEvidence()); assertTrue(feature.explicitArea());
    }

    @Test void duplicatePackagesAndRenamedDuplicateGeometryAreDeduplicated() throws Exception {
        var one = geo("osm/1", Map.of("leisure", "pitch"), ring(100, 30, 100.01, 30.01));
        var renamed = geo("not-osm-at-all", Map.of("leisure", "pitch", "name", "changed"),
            new double[][]{{100.01, 30.01}, {100.01, 30}, {100, 30}, {100, 30.01}, {100.01, 30.01}});
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(one), ALL, true), packageOf(collection(one, renamed), ALL, true)));
        assertEquals(1, source.sitesForGeoArea(ALL).size());
        assertEquals(1L, source.statistics().get("skipped_duplicate_id"));
        assertEquals(1L, source.statistics().get("skipped_duplicate_geometry"));
    }

    @Test void sameFootprintIndoorAndOutdoorPitchesRemainDistinct() throws Exception {
        double[][] footprint = ring(100, 30, 100.01, 30.01);
        var indoor = geo("indoor", Map.of("leisure", "pitch", "sport", "tennis", "indoor", "yes"), footprint);
        var outdoor = geo("outdoor", Map.of("leisure", "pitch", "sport", "tennis", "indoor", "no"), footprint);
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(indoor, outdoor), ALL, true)));
        var features = source.sitesForGeoArea(ALL);
        assertEquals(2, features.size());
        assertEquals(java.util.Set.of("yes", "no"), features.stream().map(f -> f.tags().get("indoor")).collect(java.util.stream.Collectors.toSet()));
        assertEquals(0L, source.statistics().get("skipped_duplicate_geometry"));
    }

    @Test void sameFootprintDifferentLaneCountsOrWidthsRemainDistinctButRenamingStillDeduplicates() throws Exception {
        double[][] footprint = ring(100, 30, 100.01, 30.01);
        var original = geo("eight-lanes", Map.of("leisure", "track", "lanes", "8", "width", "10", "name", "Original"), footprint);
        var sixLanes = geo("six-lanes", Map.of("leisure", "track", "lanes", "6", "width", "10"), footprint);
        var wider = geo("wider", Map.of("leisure", "track", "lanes", "8", "width", "12"), footprint);
        var renamed = geo("renamed", Map.of("leisure", "track", "lanes", "8", "width", "10", "name", "Changed"), footprint);
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(original, sixLanes, wider, renamed), ALL, true)));
        assertEquals(3, source.sitesForGeoArea(ALL).size());
        assertEquals(1L, source.statistics().get("skipped_duplicate_geometry"));
    }

    @Test void sameFootprintDifferentAreaEvidenceIsNotLostDuringDeduplication() throws Exception {
        double[][] footprint = ring(100, 30, 100.01, 30.01);
        var polygon = geo("geo", Map.of("leisure", "pitch"), footprint);
        var inferred = osmWay(30, "pitch", footprint);
        var explicit = osmWay(31, Map.of("leisure", "pitch", "area", "yes"), footprint);
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(polygon), ALL, true),
            packageOf(Map.of("elements", List.of(inferred, explicit)), ALL, true)));
        var features = source.sitesForGeoArea(ALL);
        assertEquals(3, features.size());
        assertEquals(java.util.Set.of(OsmSiteFeature.AreaEvidence.GEOJSON_POLYGON, OsmSiteFeature.AreaEvidence.CLOSED_WAY_INFERRED,
            OsmSiteFeature.AreaEvidence.EXPLICIT_AREA_TAG), features.stream().map(OsmSiteFeature::areaEvidence).collect(java.util.stream.Collectors.toSet()));
        assertEquals(0L, source.statistics().get("skipped_duplicate_geometry"));
    }

    @Test void overlappingDifferentKindsRemainDistinctForPlanPriority() throws Exception {
        var park = geo("park", Map.of("leisure", "park"), ring(100, 30, 100.01, 30.01));
        var pitch = geo("pitch", Map.of("leisure", "pitch"), ring(100, 30, 100.01, 30.01));
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(park, pitch), ALL, true)));
        assertEquals(2, source.sitesForGeoArea(ALL).size());
    }

    @Test void badPackageHashOrMissingAvailablePackageThrows() throws Exception {
        Map<String, Object> ref = packageOf(collection(geo("id", Map.of("leisure", "pitch"), ring(100, 30, 100.01, 30.01))), ALL, true);
        Path data = temp.resolve((String)ref.get("path")); Files.writeString(data, "{}");
        assertThrows(TellusOsmSiteSource.SiteSourceException.class, () -> TellusOsmSiteSource.load(manifest(ref)));
        Files.delete(data);
        assertThrows(TellusOsmSiteSource.SiteSourceException.class, () -> TellusOsmSiteSource.load(manifest(ref)));
    }

    @Test void missingDeclaredPackageAndCoverageGapAreReportedWithoutNetwork() throws Exception {
        var feature = geo("cross-border", Map.of("leisure", "park"), ring(100, 30, 102, 30.01));
        var valid = packageOf(collection(feature), new GeodeticBounds(29, 99, 32, 101), true);
        var missing = Map.<String, Object>of("id", "declared-gap", "status", "missing", "coverage", List.of(29, 101, 32, 103));
        var source = TellusOsmSiteSource.load(manifest(valid, missing));
        assertTrue(source.available());
        var query = source.sitesForGeoAreaWithStatus(new GeodeticBounds(30, 100.5, 30.01, 101.5), OsmQueryMode.BLOCKING);
        assertTrue(query.hadCacheMiss()); assertEquals(1, query.features().size());
        assertEquals(TellusOsmSiteSource.QueryStatus.INCOMPLETE, query.status());
        assertEquals(102, query.features().get(0).maxLon()); assertEquals(1L, source.statistics().get("packagesMissing"));
    }

    @Test void aLineQueryCannotHideADataGapBehindItsCoveredStartingPoint() throws Exception {
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(), new GeodeticBounds(29, 99, 32, 101), true)));
        assertTrue(source.sitesForGeoAreaWithStatus(new GeodeticBounds(30, 100, 30, 102), OsmQueryMode.NON_BLOCKING).hadCacheMiss());
        assertFalse(source.sitesForGeoAreaWithStatus(new GeodeticBounds(30, 100, 30, 100.5), OsmQueryMode.NON_BLOCKING).hadCacheMiss());
    }

    @Test void adjoiningCompletePackagesCoverAQueryAcrossTheirBoundary() throws Exception {
        var left = packageOf(collection(), new GeodeticBounds(29, 99, 32, 101), true);
        var right = packageOf(collection(), new GeodeticBounds(29, 101, 32, 103), true);
        var source = TellusOsmSiteSource.load(manifest(left, right));
        assertTrue(source.available()); assertFalse(source.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.NON_BLOCKING).hadCacheMiss());
    }

    @Test void incompleteOrRemarkedResponsesDoNotClaimFullCoverage() throws Exception {
        var response = Map.of("elements", List.of(), "remark", "runtime error: timeout");
        var source = TellusOsmSiteSource.load(manifest(packageOf(response, ALL, true)));
        assertTrue(source.enabled()); assertFalse(source.available());
        assertTrue(source.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.NON_BLOCKING).hadCacheMiss());
        assertEquals(1L, source.statistics().get("packagesIncomplete"));
    }

    @Test void noMaterialOrQuantityIsInventedAndVenueIsNotAPitch() throws Exception {
        var pitch = geo("basketball", Map.of("leisure", "pitch", "sport", "basketball", "hoops", "2"), ring(100, 30, 100.01, 30.01));
        var venue = geo("stadium", Map.of("leisure", "stadium"), ring(101, 31, 101.01, 31.01));
        var school = geo("school", Map.of("amenity", "university", "landuse", "education"), ring(100.02, 30.02, 100.03, 30.03));
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(pitch, venue, school), ALL, true)));
        var features = source.sitesForGeoArea(ALL);
        assertEquals(2, features.size());
        var p = features.stream().filter(f -> f.id().equals("basketball")).findFirst().orElseThrow();
        assertNull(p.surface()); assertEquals(0, p.quantity()); assertEquals("2", p.tags().get("hoops"));
        assertEquals(OsmSiteFeature.Kind.VENUE, features.stream().filter(f -> f.id().equals("stadium")).findFirst().orElseThrow().kind());
        assertEquals(1L, source.statistics().get("skipped_unknown_use"));
    }

    @Test void explicitSportSurfaceAndQuantityArePreservedWithoutRenaming() throws Exception {
        var f = geo("raw-tags", Map.of("leisure", "pitch", "sport", "table_tennis", "surface", "asphalt", "quantity", "3"), ring(100, 30, 100.01, 30.01));
        var feature = TellusOsmSiteSource.load(manifest(packageOf(collection(f), ALL, true))).sitesForGeoArea(ALL).get(0);
        assertEquals("table_tennis", feature.sport()); assertEquals("asphalt", feature.surface()); assertEquals(3, feature.quantity());
    }

    @Test void overtureStyleStringSourceTagsRetainSportAndRawPayload() throws Exception {
        String raw = "{\"leisure\":\"pitch\",\"sport\":\"tennis\",\"quantity\":\"2\"}";
        var f = Map.<String, Object>of("type", "Feature", "id", "overture-new-id", "properties", Map.of("source_tags", raw),
            "geometry", Map.of("type", "Polygon", "coordinates", new double[][][]{ring(100, 30, 100.01, 30.01)}));
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(f), ALL, true)));
        var feature = source.sitesForGeoArea(ALL).get(0);
        assertEquals("tennis", feature.sport()); assertEquals(2, feature.quantity());
        assertEquals(raw, feature.tags().get("source_tags")); assertNull(feature.surface());
    }

    @Test void originalOverpassPointsOpenWaysAndUnknownUsesHaveExplicitSkipCounts() throws Exception {
        var closed = osmWay(1, "pitch", ring(100, 30, 100.01, 30.01));
        var open = osmWay(2, "track", new double[][]{{100, 30}, {100.01, 30.01}});
        var unknown = Map.of("type", "way", "id", 3, "tags", Map.of("amenity", "university"), "geometry", osmPoints(ring(101, 31, 101.01, 31.01)));
        var node = Map.of("type", "node", "id", 4, "lon", 100, "lat", 30, "tags", Map.of("leisure", "pitch"));
        var source = TellusOsmSiteSource.load(manifest(packageOf(Map.of("elements", List.of(closed, open, unknown, node)), ALL, true)));
        assertEquals(1, source.sitesForGeoArea(ALL).size());
        assertEquals(OsmSiteFeature.AreaEvidence.CLOSED_WAY_INFERRED, source.sitesForGeoArea(ALL).get(0).areaEvidence());
        assertFalse(source.sitesForGeoArea(ALL).get(0).explicitArea());
        assertEquals(4L, source.statistics().get("rawObjects")); assertEquals(1L, source.statistics().get("skipped_non_area_node"));
        assertEquals(1L, source.statistics().get("skipped_non_area_open_way")); assertEquals(1L, source.statistics().get("skipped_unknown_use"));
    }

    @Test void closedOverpassTrackRequiresExplicitAreaAndKeepsCoverageComplete() throws Exception {
        var ambiguous = osmWay(1, "track", ring(100, 30, 100.01, 30.01));
        var nonArea = osmWay(2, Map.of("leisure", "track", "area", "no"), ring(100.02, 30, 100.03, 30.01));
        var explicit = osmWay(3, Map.of("leisure", "track", "area", "yes"), ring(100.04, 30, 100.05, 30.01));
        var source = TellusOsmSiteSource.load(manifest(packageOf(Map.of("elements", List.of(ambiguous, nonArea, explicit)), ALL, true)));
        var query = source.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.NON_BLOCKING);
        assertEquals(TellusOsmSiteSource.QueryStatus.AVAILABLE, query.status());
        assertFalse(query.hadCacheMiss()); assertEquals(1, query.features().size());
        var track = query.features().get(0);
        assertEquals("way/3", track.id()); assertTrue(track.explicitArea());
        assertEquals(OsmSiteFeature.AreaEvidence.EXPLICIT_AREA_TAG, track.areaEvidence());
        assertEquals(1L, source.statistics().get("skipped_ambiguous_track_line"));
        assertEquals(1L, source.statistics().get("skipped_explicit_area_no"));
        assertEquals(0L, source.statistics().get("packagesIncomplete"));

        var omitted = TellusOsmSiteSource.load(manifest(packageOf(Map.of("elements", List.of(ambiguous, nonArea)), ALL, true)));
        var empty = omitted.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.BLOCKING);
        assertTrue(omitted.available()); assertFalse(empty.hadCacheMiss());
        assertEquals(TellusOsmSiteSource.QueryStatus.COVERED_EMPTY, empty.status());
        assertTrue(empty.features().isEmpty());
    }

    @Test void geoJsonTrackPolygonIsExplicitWithoutAreaTagAndKeepsItsHole() throws Exception {
        var track = geo("geo-track", Map.of("leisure", "track"), ring(100, 30, 100.04, 30.04), ring(100.01, 30.01, 100.03, 30.03));
        var source = TellusOsmSiteSource.load(manifest(packageOf(collection(track), ALL, true)));
        var feature = source.sitesForGeoArea(ALL).get(0);
        assertTrue(feature.explicitArea()); assertEquals(OsmSiteFeature.AreaEvidence.GEOJSON_POLYGON, feature.areaEvidence());
        assertTrue(feature.containsLonLat(100.005, 30.005)); assertFalse(feature.containsLonLat(100.02, 30.02));
        assertEquals(0L, source.statistics().get("skipped_ambiguous_track_line"));
    }

    @Test void nonMultipolygonRelationDoesNotMasqueradeAsAnAreaOrCompleteCoverage() throws Exception {
        var outer = Map.of("type", "way", "role", "outer", "geometry", osmPoints(ring(100, 30, 100.04, 30.04)));
        var relation = Map.of("type", "relation", "id", 17, "tags", Map.of("type", "site", "leisure", "track", "area", "yes"), "members", List.of(outer));
        var source = TellusOsmSiteSource.load(manifest(packageOf(Map.of("elements", List.of(relation)), ALL, true)));
        var query = source.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.BLOCKING);
        assertEquals(TellusOsmSiteSource.QueryStatus.INCOMPLETE, query.status());
        assertTrue(query.hadCacheMiss()); assertTrue(query.features().isEmpty());
        assertTrue(source.enabled()); assertFalse(source.available());
        assertEquals(1L, source.statistics().get("skipped_non_multipolygon_relation"));
        assertEquals(1L, source.statistics().get("packagesIncomplete"));
    }

    @Test void explicitNonAreaRelationIsAnIntentionalSkipRatherThanBrokenCoverage() throws Exception {
        var relation = Map.of("type", "relation", "id", 18, "tags", Map.of("type", "route", "leisure", "track", "area", "no"));
        var source = TellusOsmSiteSource.load(manifest(packageOf(Map.of("elements", List.of(relation)), ALL, true)));
        var query = source.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.NON_BLOCKING);
        assertEquals(TellusOsmSiteSource.QueryStatus.COVERED_EMPTY, query.status());
        assertFalse(query.hadCacheMiss()); assertEquals(1L, source.statistics().get("skipped_explicit_area_no"));
        assertEquals(0L, source.statistics().get("skipped_non_multipolygon_relation"));
    }

    @Test void splitWayRelationMembersAreAssembledAndInnerHoleIsKept() throws Exception {
        var first = Map.of("type", "way", "role", "outer", "geometry", osmPoints(new double[][]{{100, 30}, {100.04, 30}, {100.04, 30.04}}));
        var second = Map.of("type", "way", "role", "outer", "geometry", osmPoints(new double[][]{{100, 30}, {100, 30.04}, {100.04, 30.04}}));
        var inner = Map.of("type", "way", "role", "inner", "geometry", osmPoints(ring(100.01, 30.01, 100.03, 30.03)));
        var relation = Map.of("type", "relation", "id", 1, "tags", Map.of("type", "multipolygon", "leisure", "park"), "members", List.of(first, second, inner));
        var source = TellusOsmSiteSource.load(manifest(packageOf(Map.of("elements", List.of(relation)), ALL, true)));
        var f = source.sitesForGeoArea(ALL).get(0);
        assertEquals(2, f.partCount()); assertFalse(f.containsLonLat(100.02, 30.02)); assertTrue(source.available());
        assertEquals(OsmSiteFeature.AreaEvidence.MULTIPOLYGON_RELATION, f.areaEvidence()); assertTrue(f.explicitArea());
        assertEquals(TellusOsmSiteSource.QueryStatus.AVAILABLE, source.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.BLOCKING).status());
    }

    @Test void multipolygonTrackWithoutAreaTagHasExplicitRingEvidence() throws Exception {
        var outer = Map.of("type", "way", "role", "outer", "geometry", osmPoints(ring(100, 30, 100.04, 30.04)));
        var inner = Map.of("type", "way", "role", "inner", "geometry", osmPoints(ring(100.01, 30.01, 100.03, 30.03)));
        var relation = Map.of("type", "relation", "id", 19, "tags", Map.of("type", "multipolygon", "leisure", "track"), "members", List.of(outer, inner));
        var source = TellusOsmSiteSource.load(manifest(packageOf(Map.of("elements", List.of(relation)), ALL, true)));
        var query = source.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.BLOCKING);
        assertEquals(TellusOsmSiteSource.QueryStatus.AVAILABLE, query.status());
        var feature = query.features().get(0);
        assertEquals(OsmSiteFeature.AreaEvidence.MULTIPOLYGON_RELATION, feature.areaEvidence());
        assertTrue(feature.explicitArea()); assertEquals(2, feature.partCount());
        assertFalse(feature.containsLonLat(100.02, 30.02)); assertTrue(feature.containsLonLat(100.005, 30.005));
        assertEquals(0L, source.statistics().get("skipped_ambiguous_track_line"));
    }

    @Test void unsupportedInnerBoundaryDoesNotBecomeASolidCompletePolygon() throws Exception {
        var outer = Map.of("type", "way", "role", "outer", "geometry", osmPoints(ring(100, 30, 100.04, 30.04)));
        var inner = Map.of("type", "relation", "role", "inner", "ref", 99);
        var relation = Map.of("type", "relation", "id", 20, "tags", Map.of("type", "multipolygon", "leisure", "track"), "members", List.of(outer, inner));
        var source = TellusOsmSiteSource.load(manifest(packageOf(Map.of("elements", List.of(relation)), ALL, true)));
        var query = source.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.NON_BLOCKING);
        assertTrue(query.features().isEmpty()); assertTrue(query.hadCacheMiss());
        assertEquals(TellusOsmSiteSource.QueryStatus.INCOMPLETE, query.status());
        assertEquals(1L, source.statistics().get("skipped_incomplete_relation"));
    }

    @Test void relationMissingGeometryDowngradesCoverageInsteadOfClaimingEmptyLand() throws Exception {
        var member = Map.of("type", "way", "role", "outer", "ref", 999);
        var relation = Map.of("type", "relation", "id", 1, "tags", Map.of("type", "multipolygon", "leisure", "park"), "members", List.of(member));
        var source = TellusOsmSiteSource.load(manifest(packageOf(Map.of("elements", List.of(relation)), ALL, true)));
        assertTrue(source.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.NON_BLOCKING).hadCacheMiss());
        assertEquals(1L, source.statistics().get("skipped_incomplete_relation"));
    }

    @Test void sourceRevisionIsStableAndImmutableForLoadedManifestAndPackageBytes() throws Exception {
        var original = geo("snapshot", Map.of("leisure", "pitch", "sport", "tennis"), ring(100, 30, 100.01, 30.01));
        var ref = packageOf(collection(original), ALL, true);
        Path manifestPath = manifest(ref);
        var source = TellusOsmSiteSource.load(manifestPath);
        String before = source.revision();
        assertTrue(before.matches("sha256:[0-9a-f]{64}"));
        assertEquals(before, TellusOsmSiteSource.load(manifestPath).revision());
        source.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.BLOCKING);
        source.sitesForGeoAreaWithStatus(new GeodeticBounds(0, 0, 1, 1), OsmQueryMode.NON_BLOCKING);
        assertEquals(before, source.revision(), "query statistics are not snapshot content");

        var changed = geo("snapshot", Map.of("leisure", "pitch", "sport", "basketball"), ring(100, 30, 100.02, 30.01));
        byte[] bytes = new Gson().toJson(collection(changed)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(temp.resolve((String)ref.get("path")), bytes);
        var changedRef = new java.util.LinkedHashMap<>(ref);
        changedRef.put("sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        var refreshed = TellusOsmSiteSource.load(manifest(changedRef));
        assertNotEquals(before, refreshed.revision());
        assertEquals("basketball", refreshed.sitesForGeoArea(ALL).get(0).sport());
        assertEquals(before, source.revision(), "existing source remains an immutable loaded snapshot");
        assertEquals("tennis", source.sitesForGeoArea(ALL).get(0).sport());
    }

    @Test void sourceRevisionIncludesManifestBytesCoverageAndMissingPackageDeclarations() throws Exception {
        var ref = packageOf(collection(), ALL, true);
        Path path = manifest(ref);
        var original = TellusOsmSiteSource.load(path);
        Files.writeString(path, Files.readString(path) + "\n");
        assertNotEquals(original.revision(), TellusOsmSiteSource.load(path).revision(), "hash the exact loaded manifest bytes");
        var partial = new java.util.LinkedHashMap<>(ref); partial.put("complete", false);
        var incomplete = TellusOsmSiteSource.load(manifest(partial));
        assertNotEquals(original.revision(), incomplete.revision());
        assertEquals(TellusOsmSiteSource.QueryStatus.INCOMPLETE, incomplete.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.BLOCKING).status());
        var missing = Map.<String, Object>of("id", "declared-gap", "status", "missing", "coverage", List.of(0, 0, 1, 1));
        assertNotEquals(original.revision(), TellusOsmSiteSource.load(manifest(ref, missing)).revision());
        assertEquals(TellusOsmSiteSource.QueryStatus.COVERED_EMPTY, original.sitesForGeoAreaWithStatus(ALL, OsmQueryMode.BLOCKING).status());
    }

    @Test void arbitraryLargeCollectionIsSpatiallyIndexedNotAnIdAllowlist() throws Exception {
        List<Map<String, Object>> features = new ArrayList<>();
        for (int i = 0; i < 200; i++) features.add(geo("never-seen-" + i, Map.of("leisure", "pitch"), ring(100 + i * .01, 30, 100.005 + i * .01, 30.005)));
        var source = TellusOsmSiteSource.load(manifest(packageOf(Map.of("type", "FeatureCollection", "features", features), ALL, true)));
        assertEquals(200, source.sitesForGeoArea(ALL).size());
        assertEquals(1, source.sitesForGeoArea(new GeodeticBounds(30.001, 101.991, 30.002, 101.994)).size());
    }

    private Map<String, Object> packageOf(Object payload, GeodeticBounds bounds, boolean complete) throws Exception {
        Path path = temp.resolve("payload-" + counter++ + ".json"); byte[] bytes = new Gson().toJson(payload).getBytes(java.nio.charset.StandardCharsets.UTF_8); Files.write(path, bytes);
        return Map.of("id", "package-" + counter++, "path", path.getFileName().toString(), "sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
            "coverage", List.of(bounds.south(), bounds.west(), bounds.north(), bounds.east()), "complete", complete);
    }
    @SafeVarargs private final Path manifest(Map<String, Object>... packages) throws Exception {
        Path path = temp.resolve("manifest-" + counter++ + ".json"); Files.writeString(path, new Gson().toJson(Map.of("schemaVersion", 1, "packages", List.of(packages)))); return path;
    }
    @SafeVarargs private static Map<String, Object> collection(Map<String, Object>... features) { return Map.of("type", "FeatureCollection", "features", List.of(features)); }
    private static Map<String, Object> geo(String id, Map<String, String> tags, double[][]... rings) {
        return Map.of("type", "Feature", "id", id, "properties", Map.of("source_tags", tags), "geometry", Map.of("type", "Polygon", "coordinates", rings));
    }
    private static Map<String, Object> osmWay(long id, String leisure, double[][] ring) { return osmWay(id, Map.of("leisure", leisure), ring); }
    private static Map<String, Object> osmWay(long id, Map<String, String> tags, double[][] ring) { return Map.of("type", "way", "id", id, "tags", tags, "geometry", osmPoints(ring)); }
    private static List<Map<String, Double>> osmPoints(double[][] ring) {
        List<Map<String, Double>> points = new ArrayList<>(); for (double[] xy : ring) points.add(Map.of("lon", xy[0], "lat", xy[1])); return points;
    }
    private static double[][] ring(double x0, double y0, double x1, double y1) { return new double[][]{{x0, y0}, {x1, y0}, {x1, y1}, {x0, y1}, {x0, y0}}; }
    private static void restore(String name, String value) { if (value == null) System.clearProperty(name); else System.setProperty(name, value); }
}
