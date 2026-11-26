package com.yucareux.tellus.world.data.osm;

import static org.junit.jupiter.api.Assertions.*;

import com.yucareux.tellus.world.data.geo.GeodeticBounds;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OsmSiteFeatureTest {
    @Test void arbitraryIdentityAndNameDoNotDetermineSportOrSurface() {
        var a = feature("new-unlisted-0123", new double[][]{ringX(100, 100.001)}, new double[][]{ringY(30, 30.001)}, Map.of("name", "Unknown field"));
        assertEquals(OsmSiteFeature.Kind.PITCH, a.kind());
        assertNull(a.sport()); assertNull(a.surface()); assertEquals(0, a.quantity());
        assertTrue(a.containsLonLat(100.0005, 30.0005));
    }

    @Test void holesAndDisjointPartsUseEvenOddFillRegardlessOfWinding() {
        var f = feature("multi", new double[][]{ringX(100, 100.004), ringX(100.001, 100.003), ringX(100.005, 100.006)},
            new double[][]{ringY(30, 30.004), ringY(30.001, 30.003), ringY(30, 30.001)}, Map.of());
        assertTrue(f.containsLonLat(100.0005, 30.0005));
        assertFalse(f.containsLonLat(100.002, 30.002));
        assertTrue(f.containsLonLat(100.0055, 30.0005));
        assertEquals(3, f.partCount()); assertEquals(5, f.pointCount(0));
        assertFalse(f.intersects(new GeodeticBounds(30.0012, 100.0012, 30.0028, 100.0028)));
        assertTrue(f.intersects(new GeodeticBounds(30.0002, 100.0002, 30.0003, 100.0003)));
    }

    @Test void geometryAndTagsAreDefensivelyCopied() {
        double[][] x = {ringX(100, 100.001)}, y = {ringY(30, 30.001)};
        Map<String, String> tags = new HashMap<>(); tags.put("leisure", "pitch");
        var f = new OsmSiteFeature("unknown", OsmSiteFeature.Kind.PITCH, "tennis", "clay", 2, x, y, tags);
        x[0][0] = 0; y[0][0] = 0; tags.put("surface", "invented");
        assertEquals(100, f.lonAt(0, 0)); assertEquals(30, f.latAt(0, 0));
        assertEquals("clay", f.surface()); assertEquals(2, f.quantity()); assertFalse(f.tags().containsKey("surface"));
        assertThrows(UnsupportedOperationException.class, () -> f.tags().put("x", "y"));
    }

    @Test void areaAccountsForHoleRatherThanBoundingBox() {
        var outer = feature("outer", new double[][]{ringX(100, 100.004)}, new double[][]{ringY(30, 30.004)}, Map.of());
        var hole = feature("hole", new double[][]{ringX(100, 100.004), ringX(100.001, 100.003)},
            new double[][]{ringY(30, 30.004), ringY(30.001, 30.003)}, Map.of());
        assertEquals(.75, hole.areaSquareMeters() / outer.areaSquareMeters(), 1E-9);
    }

    @Test void antimeridianPolygonCanBeQueriedOnEitherSide() {
        var f = feature("dateline", new double[][]{{179.99, -179.99, -179.99, 179.99, 179.99}},
            new double[][]{ringY(10, 10.01)}, Map.of());
        assertTrue(f.containsLonLat(179.995, 10.005));
        assertTrue(f.containsLonLat(-179.995, 10.005));
        assertFalse(f.containsLonLat(0, 10.005));
        assertTrue(f.intersects(new GeodeticBounds(10.001, 179.992, 10.009, -179.992)));
    }

    @Test void invalidOrDegenerateCoordinatesAreNotSilentlyAccepted() {
        assertThrows(IllegalArgumentException.class, () -> feature("bad", new double[][]{{100, Double.NaN, 100}}, new double[][]{{30, 30, 30}}, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> feature("flat", new double[][]{{100, 100, 100}}, new double[][]{{30, 30, 30}}, Map.of()));
    }

    static OsmSiteFeature feature(String id, double[][] x, double[][] y, Map<String, String> tags) {
        return new OsmSiteFeature(id, OsmSiteFeature.Kind.PITCH, null, null, 0, x, y, tags);
    }
    static double[] ringX(double min, double max) { return new double[]{min, max, max, min, min}; }
    static double[] ringY(double min, double max) { return new double[]{min, min, max, max, min}; }
}
