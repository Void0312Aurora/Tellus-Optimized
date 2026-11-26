package com.yucareux.tellus.world.data.osm;

import com.yucareux.tellus.world.data.geo.GeodeticBounds;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.util.Map;
import java.util.Objects;

/** Immutable complete site footprint. Rings use even-odd fill (holes and disjoint
 * exteriors); source tags, rather than names or IDs, describe intended use.
 * VENUE means a facility boundary, never permission to fill it with a pitch. */
public final class OsmSiteFeature {
    public enum Kind { PITCH, TRACK, PARK, GARDEN, GRASS, RECREATION, PLAYGROUND,
        PARKING, PEDESTRIAN, SWIMMING_POOL, VENUE }
    /** Evidence that a footprint is intended as an area, rather than merely a closed line. */
    public enum AreaEvidence {
        EXPLICIT_AREA_TAG,
        GEOJSON_POLYGON,
        MULTIPOLYGON_RELATION,
        CLOSED_WAY_INFERRED;

        public boolean isExplicitArea() {
            return this != CLOSED_WAY_INFERRED;
        }
    }
    private final String id;
    private final Kind kind;
    private final AreaEvidence areaEvidence;
    private final String sport, surface;
    private final int quantity;
    private final double[][] longitudes, latitudes;
    private final Map<String, String> tags;
    private final double minLon, maxLon, minLat, maxLat, originLon, originLat, metersLon, metersLat;
    private final Area footprint;
    private final double areaSquareMeters;

    public OsmSiteFeature(String id, Kind kind, String sport, String surface, int quantity,
        double[][] longitudes, double[][] latitudes, Map<String, String> tags) {
        this(id, kind, AreaEvidence.GEOJSON_POLYGON, sport, surface, quantity, longitudes, latitudes, tags);
    }

    public OsmSiteFeature(String id, Kind kind, AreaEvidence areaEvidence, String sport, String surface, int quantity,
        double[][] longitudes, double[][] latitudes, Map<String, String> tags) {
        this.id = Objects.requireNonNull(id, "id");
        if (id.isBlank()) throw new IllegalArgumentException("Site ID must not be blank");
        this.kind = Objects.requireNonNull(kind, "kind");
        this.areaEvidence = Objects.requireNonNull(areaEvidence, "areaEvidence");
        this.sport = sport == null || sport.isBlank() ? null : sport;
        this.surface = surface == null || surface.isBlank() ? null : surface;
        if (quantity < 0) throw new IllegalArgumentException("Site quantity must be nonnegative (0 means unspecified)");
        this.quantity = quantity;
        this.tags = Map.copyOf(Objects.requireNonNull(tags, "tags"));
        Objects.requireNonNull(longitudes, "longitudes"); Objects.requireNonNull(latitudes, "latitudes");
        if (longitudes.length == 0 || longitudes.length != latitudes.length) throw new IllegalArgumentException("Matching site rings required");
        this.longitudes = new double[longitudes.length][]; this.latitudes = new double[latitudes.length][];
        double west = Double.POSITIVE_INFINITY, east = -Double.MAX_VALUE, south = Double.POSITIVE_INFINITY, north = -Double.MAX_VALUE;
        for (int ring = 0; ring < longitudes.length; ring++) {
            if (longitudes[ring] == null || latitudes[ring] == null || longitudes[ring].length < 3 || longitudes[ring].length != latitudes[ring].length) {
                throw new IllegalArgumentException("Matching site ring vertices required");
            }
            this.longitudes[ring] = longitudes[ring].clone(); this.latitudes[ring] = latitudes[ring].clone();
            for (int i = 0; i < longitudes[ring].length; i++) {
                double lon = longitudes[ring][i], lat = latitudes[ring][i];
                if (!Double.isFinite(lon) || !Double.isFinite(lat) || lon < -180 || lon > 180 || lat < -90 || lat > 90) {
                    throw new IllegalArgumentException("Site coordinates must be finite WGS84");
                }
                west = Math.min(west, lon); east = Math.max(east, lon); south = Math.min(south, lat); north = Math.max(north, lat);
            }
        }
        this.minLon = west; this.maxLon = east; this.minLat = south; this.maxLat = north;
        this.originLon = longitudes[0][0]; this.originLat = (south + north) / 2;
        double phi = Math.toRadians(originLat), e2 = 0.0066943799901413165;
        double factor = 1 - e2 * Math.sin(phi) * Math.sin(phi);
        this.metersLon = Math.PI / 180 * 6378137 / Math.sqrt(factor) * Math.cos(phi);
        this.metersLat = Math.PI / 180 * 6378137 * (1 - e2) / Math.pow(factor, 1.5);
        Path2D.Double path = new Path2D.Double(Path2D.WIND_EVEN_ODD);
        for (int ring = 0; ring < longitudes.length; ring++) {
            for (int i = 0; i < longitudes[ring].length; i++) {
                double x = relativeLon(longitudes[ring][i]) * metersLon, y = (latitudes[ring][i] - originLat) * metersLat;
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            path.closePath();
        }
        this.footprint = new Area(path);
        this.areaSquareMeters = area(this.footprint);
        if (!(areaSquareMeters > 0) || !Double.isFinite(areaSquareMeters)) throw new IllegalArgumentException("Site footprint has no finite positive area");
    }

    public String id() { return id; }
    public Kind kind() { return kind; }
    public AreaEvidence areaEvidence() { return areaEvidence; }
    public boolean explicitArea() { return areaEvidence.isExplicitArea(); }
    public String sport() { return sport; }
    public String surface() { return surface; }
    public int quantity() { return quantity; }
    public Map<String, String> tags() { return tags; }
    public int partCount() { return longitudes.length; }
    public int pointCount(int part) { return longitudes[part].length; }
    public double lonAt(int part, int point) { return longitudes[part][point]; }
    public double latAt(int part, int point) { return latitudes[part][point]; }
    public double minLon() { return minLon; }
    public double maxLon() { return maxLon; }
    public double minLat() { return minLat; }
    public double maxLat() { return maxLat; }
    /** Local WGS84 tangent-plane area; not a surveyed or globally equal-area measure. */
    public double areaSquareMeters() { return areaSquareMeters; }
    public boolean containsLonLat(double lon, double lat) {
        return Double.isFinite(lon) && Double.isFinite(lat)
            && footprint.contains(relativeLon(lon) * metersLon, (lat - originLat) * metersLat);
    }

    /** Exact polygon-vs-query rectangle test, without clipping returned geometry. */
    public boolean intersects(GeodeticBounds bounds) {
        if (bounds.west() > bounds.east()) {
            return intersects(new GeodeticBounds(bounds.south(), bounds.west(), bounds.north(), 180))
                || intersects(new GeodeticBounds(bounds.south(), -180, bounds.north(), bounds.east()));
        }
        double west = relativeLon(bounds.west()), width = bounds.east() - bounds.west();
        double y = (bounds.south() - originLat) * metersLat, h = (bounds.north() - bounds.south()) * metersLat;
        for (int offset = -1; offset <= 1; offset++) {
            double x = (west + offset * 360) * metersLon, w = width * metersLon;
            if (w == 0 || h == 0) {
                if (footprint.contains(x, y) || footprint.intersects(x - 1E-7, y - 1E-7, Math.max(w, 2E-7), Math.max(h, 2E-7))) return true;
            } else if (footprint.intersects(x, y, w, h)) return true;
        }
        return false;
    }

    private double relativeLon(double lon) { return Math.IEEEremainder(lon - originLon, 360); }
    private static double area(Area geometry) {
        double[] xy = new double[6]; double x0 = 0, y0 = 0, x1 = 0, y1 = 0, twice = 0;
        for (PathIterator it = geometry.getPathIterator(null); !it.isDone(); it.next()) {
            int type = it.currentSegment(xy);
            if (type == PathIterator.SEG_MOVETO) { x0 = xy[0]; y0 = xy[1]; x1 = 0; y1 = 0; }
            else if (type == PathIterator.SEG_LINETO) {
                double x = xy[0] - x0, y = xy[1] - y0;
                twice += x1 * y - x * y1; x1 = x; y1 = y;
            }
        }
        return Math.abs(twice) * .5;
    }
}
