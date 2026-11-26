package com.yucareux.tellus.worldgen.site;

import com.yucareux.tellus.world.data.geo.GeodeticBounds;
import com.yucareux.tellus.world.data.osm.OsmQueryMode;
import com.yucareux.tellus.world.data.osm.OsmSiteFeature;
import com.yucareux.tellus.world.data.osm.TellusOsmSiteSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Prepares complete immutable source inputs, not a native writer or a height
 * solver. A chunk-sized query only seeds the search. Each discovered feature's
 * complete bounds and interaction margin are checked until no candidate remains.
 * No failure exposes a partial feature list as a complete source input.
 * Success is not permission to write: the seed-dependent query budget belongs
 * to source preparation, not the canonical component's planning admission.
 * A downstream planner must normalize the complete feature component, perform
 * its own component-wide budget/epoch checks, and share that decision with all
 * of the component's requesting chunks before any native write.
 */
public final class CubeNetSitePreparation {
   private static final double MIN_CURVATURE_RADIUS_METERS = 6_335_439.0;
   private static final double MAX_RADIUS_METERS = 6_399_594.0;
   private static final Comparator<GeodeticBounds> BOUNDS_ORDER = Comparator
      .comparingDouble(GeodeticBounds::south).thenComparingDouble(GeodeticBounds::west)
      .thenComparingDouble(GeodeticBounds::north).thenComparingDouble(GeodeticBounds::east);

   private CubeNetSitePreparation() { }

   public enum Status {
      READY, COVERED_EMPTY, DISABLED, INCOMPLETE_COVERAGE, FEATURE_LIMIT,
      AREA_LIMIT, EXPANSION_LIMIT, UNSUPPORTED_BOUNDS, SOURCE_CHANGED
   }

   /**
    * marginMeters is one site's maximum transition/interaction radius. Queries
    * expand by twice this distance to include another site's overlapping band.
    * Area is a conservative sum of unique query rectangles, not footprint area.
    */
   public record Limits(double marginMeters, int maxFeatures, double maxQueryAreaSquareMeters, int maxQueries) {
      public Limits {
         if (!Double.isFinite(marginMeters) || marginMeters < 0 || marginMeters > 100_000
            || maxFeatures < 1 || maxFeatures > 4096
            || !Double.isFinite(maxQueryAreaSquareMeters) || maxQueryAreaSquareMeters <= 0
            || maxQueries < 1 || maxQueries > 16_384) {
            throw new IllegalArgumentException("invalid site preparation limits");
         }
      }
      public static Limits defaults() { return new Limits(6, 256, 64_000_000, 1024); }
   }

   /**
    * features contains full, uncut geometry and is populated only for READY.
    * coverageBounds contains only windows whose complete selected-tag coverage
    * was verified. queriedBounds also includes an attempted incomplete window.
    * Neither list asserts that the envelope between disjoint windows is covered.
    * Source identity has no wall-clock/day component; replacing the source
    * requires preparing a new snapshot and a new downstream planning epoch.
    * This record is NOT a canonical component plan or cache identity. Its query
    * windows and area include the caller's seed, so different seeds may produce
    * different diagnostics or admission states for the same feature component.
    * Record equality, coverageBounds, queriedBounds and query-area totals must
    * not choose a component's geometry identity or native-write decision.
    * Downstream identity/admission must instead normalize the full feature
    * geometry/metadata set together with the source and planning-context epoch.
    */
   public record Snapshot(String sourceRevision, Status status, List<OsmSiteFeature> features,
      List<GeodeticBounds> coverageBounds, List<GeodeticBounds> queriedBounds,
      double queriedAreaUpperBoundSquareMeters, String reason) {
      public Snapshot {
         Objects.requireNonNull(sourceRevision, "sourceRevision");
         Objects.requireNonNull(status, "status");
         Objects.requireNonNull(reason, "reason");
         features = List.copyOf(features);
         coverageBounds = List.copyOf(coverageBounds);
         queriedBounds = List.copyOf(queriedBounds);
         if (sourceRevision.isBlank() || reason.isBlank() || !Double.isFinite(queriedAreaUpperBoundSquareMeters)
            || queriedAreaUpperBoundSquareMeters < 0 || status != Status.READY && !features.isEmpty()
            || status == Status.READY && features.isEmpty()) {
            throw new IllegalArgumentException("invalid site preparation snapshot");
         }
      }
      /** Source-input readiness only; never a native-write or canonical-plan admission gate. */
      public boolean readyForPlanning() { return status == Status.READY; }
   }

   public static Snapshot prepare(TellusOsmSiteSource source, GeodeticBounds seedBounds, Limits limits) {
      return prepare(source, seedBounds, limits, false);
   }

   /**
    * Bbox-only candidate closure also sees enclosing holed areas from inside
    * their holes. Runtime uses it for both discovery and canonical preparation;
    * the ordinary prepare method retains its precise polygon-query semantics.
    */
   public static Snapshot prepareCandidates(TellusOsmSiteSource source, GeodeticBounds seedBounds, Limits limits) {
      return prepare(source, seedBounds, limits, true);
   }

   private static Snapshot prepare(TellusOsmSiteSource source, GeodeticBounds seedBounds, Limits limits, boolean candidates) {
      Objects.requireNonNull(source, "source");
      Objects.requireNonNull(seedBounds, "seedBounds");
      Objects.requireNonNull(limits, "limits");
      String revision = source.revision();
      Work work = new Work(source, revision);
      if (!source.enabled()) return work.finish(Status.DISABLED, "site source is disabled");
      if (!supported(seedBounds)) return work.finish(Status.UNSUPPORTED_BOUNDS,
         "seed crosses the antimeridian, spans over half the globe, or reaches a pole");
      Set<GeodeticBounds> pending = new TreeSet<>(BOUNDS_ORDER);
      pending.add(seedBounds);
      while (!pending.isEmpty()) {
         GeodeticBounds query = pending.iterator().next();
         pending.remove(query);
         if (work.queried.contains(query)) continue;
         if (work.queried.size() >= limits.maxQueries()) return work.finish(Status.EXPANSION_LIMIT,
            "whole-neighborhood query budget exceeded");
         double area = areaUpperBoundSquareMeters(query);
         if (area > limits.maxQueryAreaSquareMeters() - work.area) return work.finish(Status.AREA_LIMIT,
            "whole-neighborhood query rectangle area budget exceeded");
         work.area += area;
         work.queried.add(query);
         var result = candidates ? source.sitesForGeoAreaCandidatesWithStatus(query, OsmQueryMode.NON_BLOCKING)
            : source.sitesForGeoAreaWithStatus(query, OsmQueryMode.NON_BLOCKING);
         if (result.hadCacheMiss()) return work.finish(Status.INCOMPLETE_COVERAGE,
            "a seed or complete-feature interaction window lacks complete source coverage");
         work.covered.add(query);
         for (OsmSiteFeature feature : result.features()) {
            if (work.features.putIfAbsent(feature.id(), feature) != null) continue;
            if (work.features.size() > limits.maxFeatures()) return work.finish(Status.FEATURE_LIMIT,
               "whole-neighborhood feature budget exceeded");
            GeodeticBounds expanded = interactionBounds(feature, limits);
            if (expanded == null) return work.finish(Status.UNSUPPORTED_BOUNDS,
               "a complete feature or its interaction margin crosses the antimeridian or reaches a pole");
            if (!work.queried.contains(expanded)) pending.add(expanded);
         }
      }
      return work.finish(work.features.isEmpty() ? Status.COVERED_EMPTY : Status.READY,
         work.features.isEmpty() ? "complete source coverage contains no site candidates"
            : "complete feature interaction closure prepared without clipping source geometry");
   }

   /**
    * Canonical seed for one whole feature, independent of the requesting chunk.
    * Null explicitly means the complete interaction window is unsupported.
    */
   public static GeodeticBounds interactionBounds(OsmSiteFeature feature, Limits limits) {
      Objects.requireNonNull(feature, "feature"); Objects.requireNonNull(limits, "limits");
      return expanded(feature, limits.marginMeters() * 2);
   }

   private static boolean supported(GeodeticBounds bounds) {
      return bounds.west() <= bounds.east() && bounds.east() - bounds.west() <= 180
         && bounds.south() > -90 && bounds.north() < 90;
   }

   private static GeodeticBounds expanded(OsmSiteFeature feature, double marginMeters) {
      var original = new GeodeticBounds(feature.minLat(), feature.minLon(), feature.maxLat(), feature.maxLon());
      if (!supported(original)) return null;
      double angle = marginMeters / MIN_CURVATURE_RADIUS_METERS;
      double latitudeMargin = Math.toDegrees(angle);
      double south = original.south() - latitudeMargin, north = original.north() + latitudeMargin;
      if (south <= -90 || north >= 90) return null;
      double maxLatitude = Math.toRadians(Math.max(Math.abs(original.south()), Math.abs(original.north())));
      double sine = Math.sin(angle) / Math.cos(maxLatitude);
      if (sine >= 1) return null;
      double longitudeMargin = Math.toDegrees(Math.asin(sine));
      double west = original.west() - longitudeMargin, east = original.east() + longitudeMargin;
      if (west < -180 || east > 180 || east - west > 180) return null;
      return new GeodeticBounds(south, west, north, east);
   }

   /** The largest WGS84 curvature radius gives a conservative spherical bound. */
   private static double areaUpperBoundSquareMeters(GeodeticBounds bounds) {
      return MAX_RADIUS_METERS * MAX_RADIUS_METERS * Math.toRadians(bounds.east() - bounds.west())
         * (Math.sin(Math.toRadians(bounds.north())) - Math.sin(Math.toRadians(bounds.south())));
   }

   private static final class Work {
      final TellusOsmSiteSource source;
      final String revision;
      final Map<String, OsmSiteFeature> features = new TreeMap<>();
      final Set<GeodeticBounds> queried = new LinkedHashSet<>();
      final Set<GeodeticBounds> covered = new TreeSet<>(BOUNDS_ORDER);
      double area;
      Work(TellusOsmSiteSource source, String revision) { this.source = source; this.revision = revision; }
      Snapshot finish(Status status, String reason) {
         if (!revision.equals(source.revision())) {
            status = Status.SOURCE_CHANGED;
            reason = "site source revision changed during neighborhood preparation";
         }
         List<OsmSiteFeature> ready = status == Status.READY ? List.copyOf(features.values()) : List.of();
         List<GeodeticBounds> queries = new ArrayList<>(queried);
         queries.sort(BOUNDS_ORDER);
         return new Snapshot(revision, status, ready, List.copyOf(covered), queries, area, reason);
      }
   }
}
