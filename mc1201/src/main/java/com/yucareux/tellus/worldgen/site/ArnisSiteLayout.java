/*
 * Portions adapted from Arnis, Copyright (c) 2022-2026 Louis Erbkamm (louis-e).
 * Licensed under the Apache License, Version 2.0:
 * https://www.apache.org/licenses/LICENSE-2.0
 * Upstream c96872e0fa21573402d1b731ea87f796e8caa1d2; see docs/arnis-site-reuse.md.
 * Modified for Tellus: immutable native-face masks, protection, quantity-aware
 * courts, deterministic plants, badminton/table-tennis and annular tracks.
 */
package com.yucareux.tellus.worldgen.site;

import com.yucareux.tellus.world.data.osm.OsmSiteFeature;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/** Pure planar layout. Coordinates are canonical face U/V, never chunk-local. */
public final class ArnisSiteLayout {
    public enum Material {
        GRASS, DIRT, GRAY_CONCRETE, GREEN_TERRACOTTA, RED_TERRACOTTA,
        BLUE_CONCRETE, WHITE_CONCRETE, IRON_BARS, GREEN_WOOL, SAND, GRAVEL,
        CLAY, COBBLESTONE, STONE, PACKED_ICE, BRICKS, OAK_PLANKS, WATER,
        FERN, SHORT_GRASS, DANDELION, POPPY
    }

    /** dy is relative to SitePlan's ground-top Y, so above-ground props start at 1. */
    public record Placement(int x, int z, int dy, Material material) { }
    private enum Sport { SOCCER, BASKETBALL, TENNIS, BADMINTON, TABLE_TENNIS }
    private record Point(double x, double z) { }
    private record Frame(double cx, double cz, double ux, double uz,
                         double uMin, double uMax, double vMin, double vMax) {
        double u(int x, int z) { return (x - cx) * ux + (z - cz) * uz; }
        double v(int x, int z) { return -(x - cx) * uz + (z - cz) * ux; }
        Point point(double u, double v) { return new Point(cx + u * ux - v * uz, cz + u * uz + v * ux); }
        double length() { return uMax - uMin; }
        double width() { return vMax - vMin; }
    }
    private record Court(double u, double v, double a, double b, boolean swapped) {
        double localU(double pu, double pv) { return swapped ? pv - v : pu - u; }
        double localV(double pu, double pv) { return swapped ? pu - u : pv - v; }
    }

    private final SitePlan plan;
    private final Material base;
    private final Sport sport;
    private final Frame frame;
    private final List<Court> courts;
    private final List<Placement> placements;
    private final List<String> reasons;
    private final Map<String, Integer> statistics;
    private final boolean track;
    private final boolean parkingLines;
    private final int trackLanes;

    public static ArnisSiteLayout create(SitePlan plan, long seed) {
        return new ArnisSiteLayout(Objects.requireNonNull(plan, "plan"), seed);
    }

    private ArnisSiteLayout(SitePlan plan, long seed) {
        this.plan = plan;
        var notes = new ArrayList<String>();
        var feature = plan.feature();
        boolean usable = plan.fallback() == SitePlan.Fallback.NONE && !plan.cells().isEmpty();
        boolean venue = feature.kind() == OsmSiteFeature.Kind.VENUE;
        if (!usable) notes.add("PLAN_FALLBACK:" + plan.fallback() + ":" + plan.reason());
        if (venue) notes.add("VENUE_BOUNDARY_ONLY_NO_BLANKET_PAVING");
        Material explicit = explicitSurface(feature.surface());
        if (feature.surface() != null && !feature.surface().isBlank() && explicit == null)
            notes.add("UNKNOWN_SURFACE_CATEGORY_DEFAULT:" + feature.surface());
        this.base = usable && !venue ? (explicit != null ? explicit : defaultSurface(feature.kind())) : null;
        boolean needsFrame = usable && switch (feature.kind()) {
            case PITCH, PARKING -> true;
            default -> false;
        };
        this.frame = needsFrame ? frame(plan) : null;
        this.sport = feature.kind() == OsmSiteFeature.Kind.PITCH ? sport(feature.sport()) : null;
        this.track = base != null && feature.kind() == OsmSiteFeature.Kind.TRACK;
        this.trackLanes = 0;
        if (feature.kind() == OsmSiteFeature.Kind.TRACK)
            notes.add(track ? "TRACK_EXACT_AREA_PRESERVES_SOURCE_INFIELD" : "TRACK_UNAVAILABLE_SURFACE_OMITTED");
        if (track) notes.add("TRACK_BOUNDARY_LINES_ONLY_LANE_LAYOUT_DEFERRED:" + integer(feature.tags().get("lanes"), 0));
        this.parkingLines = base != null && feature.kind() == OsmSiteFeature.Kind.PARKING
            && frame != null && frame.length() >= 8 && frame.width() >= 13;
        if (feature.kind() == OsmSiteFeature.Kind.PARKING)
            notes.add(parkingLines ? "ARNIS_PARKING_4_BY_8_WITH_5_BLOCK_AISLE_NO_CARS" : "PARKING_TOO_SMALL_LINES_OMITTED");
        this.courts = buildCourts(notes);
        if (feature.kind() == OsmSiteFeature.Kind.PLAYGROUND) notes.add("PLAYGROUND_COVER_ONLY_NO_BUNDLED_STRUCTURES");
        if (feature.kind() == OsmSiteFeature.Kind.SWIMMING_POOL)
            notes.add(base == null ? "POOL_DEFERRED_BY_PLAN_NO_EXCAVATION_OR_WATER" : "POOL_SURFACE_ONLY_NO_EXCAVATION");
        if (sport == Sport.BASKETBALL) notes.add("BASKETBALL_MARKINGS_ONLY_NO_HOOPS");
        if (isGreen(feature.kind())) notes.add("ARNIS_GREEN_COVER_SPARSE_PLANTS_NO_DUPLICATE_TREES");
        var props = new LinkedHashMap<String, Placement>();
        for (var court : courts) addSportProps(court, props);
        if (base == Material.GRASS && isGreen(feature.kind())) addPlants(seed, props);
        this.placements = props.values().stream().sorted(Comparator.comparingInt(Placement::x)
            .thenComparingInt(Placement::z).thenComparingInt(Placement::dy).thenComparing(p -> p.material().name())).toList();
        int surfaces = 0, marked = 0, protectedCells = 0;
        for (var cell : plan.cells()) {
            if (plan.protectedAt(cell.x(), cell.z())) protectedCells++;
            if (surfaceAt(cell.x(), cell.z()) != null) surfaces++;
            if (markedAt(cell.x(), cell.z())) marked++;
        }
        var stats = new LinkedHashMap<String, Integer>();
        stats.put("surfaceCells", surfaces); stats.put("markedCells", marked);
        stats.put("placements", placements.size()); stats.put("protectedCells", protectedCells);
        stats.put("courtsRequested", feature.kind() == OsmSiteFeature.Kind.PITCH ? Math.max(1, feature.quantity()) : 0);
        stats.put("courtsDrawn", courts.size());
        stats.put("courtsOmitted", Math.max(0, stats.get("courtsRequested") - courts.size()));
        stats.put("trackLanes", trackLanes);
        stats.put("trackLanesRequested", track ? integer(feature.tags().get("lanes"), 0) : 0);
        stats.put("supported", surfaces > 0 ? 1 : 0);
        if (surfaces > 0 && notes.isEmpty()) notes.add("SUPPORTED");
        this.reasons = List.copyOf(notes);
        this.statistics = Map.copyOf(stats);
    }

    public Material surfaceAt(int x, int z) {
        if (base == null || !allowed(x, z)) return null;
        return markedAt(x, z) ? Material.WHITE_CONCRETE : base;
    }

    public boolean markedAt(int x, int z) {
        if (base == null || !allowed(x, z)) return false;
        if (track) return plan.boundaryDistanceAt(x, z) == 0;
        if (parkingLines) {
            double u = mod(frame.u(x, z) - frame.uMin, 4);
            double v = mod(frame.v(x, z) - frame.vMin, 13);
            return (v <= 8.4 && (u <= .4 || u >= 3.6)) || v <= .4 || Math.abs(v - 8) <= .4;
        }
        if (frame == null || sport == null || sport == Sport.TABLE_TENNIS) return false;
        double pu = frame.u(x, z), pv = frame.v(x, z);
        for (var court : courts) {
            double u = court.localU(pu, pv), v = court.localV(pu, pv);
            double a = court.a, b = court.b;
            if (Math.abs(u) > a + .6 || Math.abs(v) > b + .6) continue;
            if (line(Math.abs(u) - a) || line(Math.abs(v) - b)) return true;
            double radius = Math.hypot(u, v);
            boolean marked = switch (sport) {
                case SOCCER -> {
                    double circle = clamp(b * .3, 3, 9), depth = Math.min(a * .22, 12), half = Math.min(b * .65, 15);
                    yield line(u) || line(radius - circle)
                        || line(Math.abs(u) - (a - depth)) && Math.abs(v) <= half
                        || line(Math.abs(v) - half) && Math.abs(u) >= a - depth;
                }
                case BASKETBALL -> {
                    double circle = clamp(b * .25, 2, 5), depth = Math.min(a * .28, 9), half = Math.min(b * .35, 4);
                    double free = a - depth, du = Math.abs(u) - free;
                    yield line(u) || line(radius - circle) || line(du) && Math.abs(v) <= half
                        || line(Math.abs(v) - half) && Math.abs(u) >= free
                        || line(Math.hypot(du, v) - circle) && Math.abs(u) <= free;
                }
                case TENNIS -> line(u) || line(Math.abs(v) - b * .75)
                    || line(Math.abs(u) - a * .54) && Math.abs(v) <= b * .75
                    || line(v) && Math.abs(u) <= a * .54;
                // Tellus addition: rectangular service boxes, never a generic centre circle.
                case BADMINTON -> line(u) || line(Math.abs(u) - a * .295)
                    || line(Math.abs(u) - Math.max(a * .7, a - .76))
                    || line(Math.abs(v) - b * .84)
                    || line(v) && Math.abs(u) >= a * .295;
                case TABLE_TENNIS -> false;
            };
            if (marked) return true;
        }
        return false;
    }

    public List<Placement> placements() { return placements; }
    public List<String> reasons() { return reasons; }
    public Map<String, Integer> statistics() { return statistics; }
    public boolean supported() { return statistics.get("supported") != 0; }

    private List<Court> buildCourts(List<String> notes) {
        if (base == null || plan.feature().kind() != OsmSiteFeature.Kind.PITCH) return List.of();
        if ("yes".equalsIgnoreCase(plan.feature().tags().get("indoor"))) {
            notes.add("INDOOR_PITCH_MARKINGS_OMITTED"); return List.of();
        }
        if (sport == null) {
            notes.add(plan.feature().sport() == null || plan.feature().sport().isBlank()
                ? "UNTAGGED_SPORT_NO_INVENTED_MARKINGS" : "UNSUPPORTED_SPORT_NO_INVENTED_MARKINGS:" + plan.feature().sport());
            return List.of();
        }
        if (sport == Sport.BADMINTON || sport == Sport.TABLE_TENNIS) notes.add("TELLUS_ADDED_" + sport);
        int requested = Math.max(1, plan.feature().quantity());
        if (plan.feature().quantity() <= 0) notes.add("QUANTITY_UNSPECIFIED_INFERRED_ONE");
        if (requested > 64) { notes.add("QUANTITY_LIMIT_SURFACE_ONLY"); return List.of(); }
        if (frame == null || plan.cells().size() < 40) { notes.add("PITCH_TOO_SMALL_SURFACE_ONLY"); return List.of(); }
        double target = switch (sport) { case SOCCER -> 1.6; case BASKETBALL -> 1.85; case TENNIS -> 2.2; case BADMINTON -> 2.18; case TABLE_TENNIS -> 1.8; };
        int bestCols = 0, bestRows = 0;
        double best = Double.POSITIVE_INFINITY;
        for (int cols = 1; cols <= requested; cols++) {
            int rows = (requested + cols - 1) / cols;
            double w = (frame.length() - 2 - 2 * (cols - 1)) / cols;
            double h = (frame.width() - 2 - 2 * (rows - 1)) / rows;
            double a = Math.max(w, h) / 2, b = Math.min(w, h) / 2;
            double minA = sport == Sport.TABLE_TENNIS ? 2 : 6;
            double minB = sport == Sport.TABLE_TENNIS ? 1.5 : sport == Sport.BADMINTON ? 3 : 4;
            if (a < minA || b < minB) continue;
            double score = Math.abs(Math.log((a / b) / target)) + (cols * rows - requested) * .1;
            if (score < best) { best = score; bestCols = cols; bestRows = rows; }
        }
        if (bestCols == 0) {
            notes.add(requested > 1 ? "QUANTITY_NO_FIT_SURFACE_ONLY" : "PITCH_TOO_SMALL_SURFACE_ONLY");
            return List.of();
        }
        if (requested > 1) notes.add("QUANTITY_GRID_INFERRED:" + bestCols + "x" + bestRows);
        double w = (frame.length() - 2 - 2 * (bestCols - 1)) / bestCols;
        double h = (frame.width() - 2 - 2 * (bestRows - 1)) / bestRows;
        var result = new ArrayList<Court>();
        for (int i = 0; i < requested; i++) {
            double u = frame.uMin + 1 + w / 2 + (i % bestCols) * (w + 2);
            double v = frame.vMin + 1 + h / 2 + (i / bestCols) * (h + 2);
            var court = new Court(u, v, Math.max(w, h) / 2, Math.min(w, h) / 2, h > w);
            if (courtFits(court)) result.add(court);
            else notes.add("COURT_UNUSABLE_FOOTPRINT_OR_PROTECTION:" + i);
        }
        return List.copyOf(result);
    }

    /** Admit complete raster courts, not a percentage that can hide a road or hole. */
    private boolean courtFits(Court court) {
        double halfU = court.swapped ? court.b : court.a;
        double halfV = court.swapped ? court.a : court.b;
        double minX = Double.POSITIVE_INFINITY, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxZ = maxX;
        for (int su : new int[]{-1, 1}) for (int sv : new int[]{-1, 1}) {
            Point p = frame.point(court.u + su * (halfU + .6), court.v + sv * (halfV + .6));
            minX = Math.min(minX, p.x); maxX = Math.max(maxX, p.x);
            minZ = Math.min(minZ, p.z); maxZ = Math.max(maxZ, p.z);
        }
        boolean occupied = false;
        for (int z = (int)Math.floor(minZ); z <= (int)Math.ceil(maxZ); z++) {
            for (int x = (int)Math.floor(minX); x <= (int)Math.ceil(maxX); x++) {
                double u = court.localU(frame.u(x, z), frame.v(x, z));
                double v = court.localV(frame.u(x, z), frame.v(x, z));
                if (Math.abs(u) > court.a + .6 || Math.abs(v) > court.b + .6) continue;
                occupied = true;
                if (!allowed(x, z)) return false;
            }
        }
        return occupied;
    }

    private void addSportProps(Court court, Map<String, Placement> props) {
        if (sport == Sport.SOCCER && court.a >= 10 && court.b >= 5) {
            for (int end : new int[]{-1, 1}) for (int v = -2; v <= 2; v++) {
                place(court, end * (court.a - .5), v, 2, Material.IRON_BARS, props);
                if (Math.abs(v) == 2) place(court, end * (court.a - .5), v, 1, Material.IRON_BARS, props);
            }
        } else if (sport == Sport.TENNIS || sport == Sport.BADMINTON) {
            int half = (int)(court.b * .8);
            for (int v = -half; v <= half; v++) place(court, 0, v, 1, Material.IRON_BARS, props);
        } else if (sport == Sport.TABLE_TENNIS) {
            for (int u = -1; u <= 1; u++) for (int v = -1; v <= 1; v++)
                place(court, u, v, 1, Material.BLUE_CONCRETE, props);
            for (int v = -1; v <= 1; v++) place(court, 0, v, 2, Material.IRON_BARS, props);
        }
    }

    private void place(Court court, double u, double v, int dy, Material material, Map<String, Placement> props) {
        var p = frame.point(court.u + (court.swapped ? v : u), court.v + (court.swapped ? u : v));
        int x = round(p.x), z = round(p.z);
        if (allowed(x, z)) props.put(x + ":" + z + ":" + dy, new Placement(x, z, dy, material));
    }

    private void addPlants(long seed, Map<String, Placement> props) {
        record Candidate(int x, int z, long rank) { }
        var selected = new ArrayList<Candidate>();
        long geometry = 0;
        for (var cell : plan.cells()) geometry += mix(((long)cell.x() << 32) ^ (cell.z() & 0xffffffffL));
        long salt = mix(seed ^ geometry ^ plan.feature().kind().name().hashCode());
        for (var cell : plan.cells()) {
            int x = cell.x(), z = cell.z();
            long rank = mix(salt ^ ((long)x << 32) ^ (z & 0xffffffffL));
            if ((rank & 1023) >= 4 || !allowed(x, z) || plan.boundaryDistanceAt(x, z) < 2) continue;
            boolean clear = true;
            for (int dz = -1; dz <= 1; dz++) for (int dx = -1; dx <= 1; dx++)
                if (!allowed(x + dx, z + dz)) clear = false;
            if (clear) selected.add(new Candidate(x, z, rank));
        }
        selected.sort(Comparator.comparingLong(Candidate::rank).thenComparingInt(Candidate::x).thenComparingInt(Candidate::z));
        for (var cell : selected.subList(0, Math.min(128, selected.size()))) {
            Material plant = switch ((int)(cell.rank & 3)) {
                case 0 -> Material.DANDELION; case 1 -> Material.POPPY; case 2 -> Material.FERN; default -> Material.SHORT_GRASS;
            };
            props.put(cell.x + ":" + cell.z + ":1", new Placement(cell.x, cell.z, 1, plant));
        }
    }

    private boolean allowed(int x, int z) { return plan.contains(x, z) && !plan.protectedAt(x, z); }
    private static Frame frame(SitePlan plan) {
        var points = new ArrayList<Point>();
        for (var cell : plan.cells()) {
            int x = cell.x(), z = cell.z();
            if (!plan.contains(x - 1, z) || !plan.contains(x + 1, z) || !plan.contains(x, z - 1) || !plan.contains(x, z + 1))
                points.add(new Point(x, z));
        }
        points.sort(Comparator.comparingDouble(Point::x).thenComparingDouble(Point::z));
        if (points.size() < 3) return null;
        var hull = new ArrayList<Point>();
        for (var p : points) {
            while (hull.size() >= 2 && cross(hull.get(hull.size() - 2), hull.get(hull.size() - 1), p) <= 0) hull.remove(hull.size() - 1);
            hull.add(p);
        }
        int lower = hull.size();
        for (int i = points.size() - 2; i >= 0; i--) {
            var p = points.get(i);
            while (hull.size() > lower && cross(hull.get(hull.size() - 2), hull.get(hull.size() - 1), p) <= 0) hull.remove(hull.size() - 1);
            hull.add(p);
        }
        double best = 0, ux = 1, uz = 0;
        for (int i = 1; i < hull.size(); i++) {
            double dx = hull.get(i).x - hull.get(i - 1).x, dz = hull.get(i).z - hull.get(i - 1).z;
            double length = dx * dx + dz * dz;
            if (length > best) { best = length; ux = dx / Math.sqrt(length); uz = dz / Math.sqrt(length); }
        }
        if (best < 1) return null;
        if (ux < 0 || ux == 0 && uz < 0) { ux = -ux; uz = -uz; }
        var bounds = plan.bounds();
        double cx = bounds.minX() / 2.0 + bounds.maxX() / 2.0;
        double cz = bounds.minZ() / 2.0 + bounds.maxZ() / 2.0;
        var frame = extents(plan, cx, cz, ux, uz);
        if (frame.width() > frame.length()) frame = extents(plan, cx, cz, -uz, ux);
        return frame;
    }

    private static Frame extents(SitePlan plan, double cx, double cz, double ux, double uz) {
        double uMin = Double.POSITIVE_INFINITY, uMax = -uMin, vMin = uMin, vMax = -uMin;
        for (var cell : plan.cells()) {
            double u = (cell.x() - cx) * ux + (cell.z() - cz) * uz;
            double v = -(cell.x() - cx) * uz + (cell.z() - cz) * ux;
            uMin = Math.min(uMin, u); uMax = Math.max(uMax, u); vMin = Math.min(vMin, v); vMax = Math.max(vMax, v);
        }
        return new Frame(cx, cz, ux, uz, uMin, uMax, vMin, vMax);
    }
    private static double cross(Point a, Point b, Point c) { return (b.x - a.x) * (c.z - a.z) - (b.z - a.z) * (c.x - a.x); }
    private static boolean line(double value) { return Math.abs(value) <= .6; }
    private static double clamp(double value, double low, double high) { return Math.min(high, Math.max(low, value)); }
    private static double mod(double value, double divisor) { return value - Math.floor(value / divisor) * divisor; }
    private static int round(double value) { return (int)Math.round(value); }
    private static int integer(String value, int fallback) {
        try { return Math.max(1, Integer.parseInt(value)); } catch (NumberFormatException | NullPointerException ignored) { return fallback; }
    }
    private static long mix(long value) {
        value = (value ^ value >>> 30) * 0xbf58476d1ce4e5b9L;
        value = (value ^ value >>> 27) * 0x94d049bb133111ebL;
        return value ^ value >>> 31;
    }
    private static boolean isGreen(OsmSiteFeature.Kind kind) {
        return switch (kind) { case PARK, GARDEN, GRASS, RECREATION -> true; default -> false; };
    }
    private static Sport sport(String value) {
        if (value == null) return null;
        for (var token : value.toLowerCase(Locale.ROOT).split(";")) {
            var result = switch (token.trim()) {
                case "soccer", "football" -> Sport.SOCCER;
                case "basketball" -> Sport.BASKETBALL;
                case "tennis", "paddle_tennis", "padel" -> Sport.TENNIS;
                case "badminton" -> Sport.BADMINTON;
                case "table_tennis" -> Sport.TABLE_TENNIS;
                default -> null;
            };
            if (result != null) return result;
        }
        return null;
    }
    private static Material defaultSurface(OsmSiteFeature.Kind kind) {
        return switch (kind) {
            case PITCH, PLAYGROUND -> Material.GREEN_TERRACOTTA;
            case TRACK -> Material.RED_TERRACOTTA;
            case PARK, GARDEN, GRASS, RECREATION -> Material.GRASS;
            case PARKING, PEDESTRIAN -> Material.GRAY_CONCRETE;
            case SWIMMING_POOL -> Material.WATER;
            case VENUE -> null;
        };
    }
    private static Material explicitSurface(String value) {
        if (value == null) return null;
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "grass", "grass_paver" -> Material.GRASS;
            case "artificial_turf" -> Material.GREEN_WOOL;
            case "clay" -> Material.CLAY;
            case "tartan", "rubber" -> Material.RED_TERRACOTTA;
            case "dirt", "ground", "earth", "soil", "unpaved" -> Material.DIRT;
            case "sand" -> Material.SAND;
            case "gravel", "fine_gravel", "compacted" -> Material.GRAVEL;
            case "asphalt", "paved", "concrete", "cement", "chipseal", "bitmac", "paving_stones", "sett", "concrete:plates", "concrete:lanes" -> Material.GRAY_CONCRETE;
            case "cobblestone", "pebblestone", "unhewn_cobblestone", "stepping_stones" -> Material.COBBLESTONE;
            case "stone", "rock" -> Material.STONE;
            case "ice" -> Material.PACKED_ICE;
            case "brick", "bricks" -> Material.BRICKS;
            case "wood" -> Material.OAK_PLANKS;
            default -> null;
        };
    }
}
