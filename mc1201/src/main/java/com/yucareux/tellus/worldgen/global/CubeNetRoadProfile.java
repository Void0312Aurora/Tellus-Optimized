package com.yucareux.tellus.worldgen.global;

import com.yucareux.tellus.world.data.osm.RoadFeature;
import com.yucareux.tellus.world.data.osm.RoadMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Immutable, chunk-independent road deck heights, expressed as block surface Y.
 *
 * <p>A terrain sampler must read the original DEM, never a mutable world heightmap.
 * Build once for a complete feature and reuse the same instance for pavement and
 * markings. NORMAL pavement is one block above the DEM, matching the original
 * isolated Cube-Net pavement convention. Bridge/tunnel widths share a sampled
 * centreline profile; their lateral columns never independently follow terrain.</p>
 *
 * <p>Only actual feature endpoints within a small geodetic tolerance connect.
 * An interior crossing is not a junction. Same-mode, same-level continuations
 * share an elevated/buried endpoint anchor instead of restarting a ramp on every
 * source feature. Exposed ends ramp to the ordinary road surface inside this
 * feature. Endpoint discovery is exactly two local queries, with no recursive
 * graph walk. Query results must include complete nearby features, independently
 * of the current chunk. A caller detecting incomplete source data should not
 * persist that plan in a long-lived cache.</p>
 *
 * <p>Heights are an inferred visual policy, not surveyed bridge elevations.
 * RoadFeature has already discarded negative layers and carries no precise deck
 * height. At least six-block layer spacing leaves five air blocks above a
 * one-block lower deck on flat ground. Short spans taper their rise/depth to preserve endpoint
 * continuity; steep endpoint terrain can necessarily exceed the nominal 1:8
 * grade. Terrain between samples and terrain beside the centreline can still
 * intersect a deck: cutting/filling, tunnel headroom and pillars belong to the
 * materializer, not this planner.</p>
 */
public final class CubeNetRoadProfile {
   public static final int BRIDGE_LEVEL_HEIGHT = 6;
   public static final int TUNNEL_DEPTH = 8;
   public static final double MAX_GRADE = 1.0 / 8.0;
   private static final double SAMPLE_SPACING = 4.0;
   private static final int SAMPLE_BUDGET = 4096;
   private static final double EPSILON = 1.0E-9;

   @FunctionalInterface
   public interface TerrainSampler {
      int surfaceY(int face, double faceX, double faceZ);
   }

   @FunctionalInterface
   public interface EndpointRoads {
      List<RoadFeature> roadsAt(double latitude, double longitude);
   }

   private final SphereWorldModel model;
   private final boolean normal;
   private final double radiusBlocks;
   private final SegmentIndex index;

   private CubeNetRoadProfile(SphereWorldModel model, boolean normal, double radiusBlocks, SegmentIndex index) {
      this.model = model;
      this.normal = normal;
      this.radiusBlocks = radiusBlocks;
      this.index = index;
   }

   /**
    * Plans O(V + S + E) data and builds an O(S log-squared S) spatial index.
    * V is feature vertex count, S is at most V + 4096 centreline samples, and E
    * is the two local endpoint result sets. No world/chunk state is retained.
    * worldScale is metres per block, as in SphereWorldModel.Config.
    */
   public static CubeNetRoadProfile create(
      SphereWorldModel model, CubeNetLayout layout, RoadFeature road, double worldScale,
      TerrainSampler terrain, EndpointRoads neighbors
   ) {
      Objects.requireNonNull(model, "model");
      Objects.requireNonNull(layout, "layout");
      Objects.requireNonNull(road, "road");
      Objects.requireNonNull(terrain, "terrain");
      Objects.requireNonNull(neighbors, "neighbors");
      if (!(worldScale > 0.0) || !Double.isFinite(worldScale)) throw new IllegalArgumentException("worldScale");
      if (layout.faceSize() != model.config().faceBlocks()) throw new IllegalArgumentException("layout/model face size");
      double radius = SphereWorldModel.EARTH_RADIUS_METERS / model.nominalBlockScaleMeters();
      if (road.mode() == RoadMode.NORMAL) return new CubeNetRoadProfile(model, true, radius, null);

      Geo[] vertices = canonicalVertices(road);
      double[] lengths = new double[vertices.length - 1];
      double totalLength = 0.0;
      for (int i = 0; i < lengths.length; i++) {
         lengths[i] = distance(vertices[i], vertices[i + 1]) / model.nominalBlockScaleMeters();
         totalLength += lengths[i];
      }
      double spacing = Math.max(SAMPLE_SPACING, totalLength / SAMPLE_BUDGET);
      List<Sample> samples = new ArrayList<>();
      double station = 0.0;
      for (int i = 0; i < lengths.length; i++) {
         int steps = Math.max(1, (int)Math.ceil(lengths[i] / spacing));
         for (int j = i == 0 ? 0 : 1; j <= steps; j++) {
            double t = j / (double)steps;
            Geo point = interpolate(vertices[i], vertices[i + 1], t);
            samples.add(new Sample(vector(point, radius), station + lengths[i] * t,
               surface(model, layout, terrain, point) + 1.0));
         }
         station += lengths[i];
      }
      double rise = road.mode() == RoadMode.BRIDGE
         ? Math.max(BRIDGE_LEVEL_HEIGHT, Math.ceil(BRIDGE_LEVEL_HEIGHT / worldScale)) * effectiveLevel(road)
         : Math.max(TUNNEL_DEPTH, Math.ceil(TUNNEL_DEPTH / worldScale));
      double sign = road.mode() == RoadMode.BRIDGE ? 1.0 : -1.0;
      // A sub-block tolerance must never join distinct roads just because a
      // small-scale world collapses their projected cells onto the same block.
      double toleranceMeters = Math.min(1.0, model.nominalBlockScaleMeters() * 0.25);
      boolean closed = totalLength > EPSILON && distance(vertices[0], vertices[vertices.length - 1]) <= toleranceMeters;
      double first = endpointHeight(model, layout, road, terrain, neighbors, vertices[0], rise, sign, toleranceMeters, closed);
      double last = endpointHeight(model, layout, road, terrain, neighbors, vertices[vertices.length - 1], rise, sign, toleranceMeters, closed);
      double[] heights = planHeights(samples, totalLength, first, last, rise, sign);
      Segment[] segments = new Segment[samples.size() - 1];
      for (int i = 0; i < segments.length; i++) {
         segments[i] = new Segment(samples.get(i).position(), samples.get(i + 1).position(),
            heights[i], heights[i + 1], i);
      }
      return new CubeNetRoadProfile(model, false, radius, new SegmentIndex(segments));
   }

   /**
    * O(log S) average indexed lookup, with no road query or terrain resampling.
    * localTerrainSurfaceY must be raw DEM even after roads/buildings were placed.
    * Use exactly this result for both pavement and lane markings.
    */
   public int deckY(CubeNetFeatureRasterizer.FaceCell cell, int localTerrainSurfaceY) {
      Objects.requireNonNull(cell, "cell");
      if (this.normal) return rounded(localTerrainSurfaceY + 1.0);
      SphereWorldModel.GeoPoint point = this.model.exactSurfacePoint(cell.face(), cell.x() + 0.5, cell.z() + 0.5);
      return rounded(this.index.height(vector(new Geo(point.latitude(), point.longitude()), this.radiusBlocks)));
   }

   private static double[] planHeights(List<Sample> samples, double length,
      double first, double last, double rise, double sign) {
      double[] heights = new double[samples.size()];
      double start = sign * first;
      double end = sign * last;
      double grade = Math.max(MAX_GRADE, Math.abs(end - start) / Math.max(EPSILON, length));
      for (int i = 0; i < heights.length; i++) heights[i] = sign * samples.get(i).surfaceY() + rise;
      // The least grade-bounded majorant of the sampled clearance requirements.
      // Negating tunnel Y reuses the same envelope for a buried profile.
      for (int i = 1; i < heights.length; i++) {
         heights[i] = Math.max(heights[i], heights[i - 1]
            - grade * (samples.get(i).station() - samples.get(i - 1).station()));
      }
      for (int i = heights.length - 2; i >= 0; i--) {
         heights[i] = Math.max(heights[i], heights[i + 1]
            - grade * (samples.get(i + 1).station() - samples.get(i).station()));
      }
      for (int i = 0; i < heights.length; i++) {
         double station = samples.get(i).station();
         double ceiling = Math.min(start + grade * station, end + grade * (length - station));
         double floor = Math.max(start - grade * station, end - grade * (length - station));
         heights[i] = sign * Math.max(floor, Math.min(ceiling, heights[i]));
      }
      heights[0] = first;
      heights[heights.length - 1] = last;
      return heights;
   }

   private static double endpointHeight(SphereWorldModel model, CubeNetLayout layout, RoadFeature road,
      TerrainSampler terrain, EndpointRoads neighbors, Geo endpoint, double rise, double sign,
      double toleranceMeters, boolean closed) {
      boolean connected = closed;
      Geo anchor = endpoint;
      List<RoadFeature> nearby = Objects.requireNonNull(neighbors.roadsAt(endpoint.latitude(), endpoint.longitude()), "endpoint roads");
      for (RoadFeature other : nearby) {
         if (other == null || other.mode() != road.mode()
            || road.mode() == RoadMode.BRIDGE && effectiveLevel(other) != effectiveLevel(road)
            || sameGeometry(road, other)) continue;
         for (int index : new int[]{0, other.pointCount() - 1}) {
            Geo candidate = geo(other, index);
            if (distance(endpoint, candidate) <= toleranceMeters) {
               connected = true;
               if (compare(candidate, anchor) < 0) anchor = candidate;
            }
         }
      }
      return surface(model, layout, terrain, anchor) + 1.0 + (connected ? sign * rise : 0.0);
   }

   private static boolean sameGeometry(RoadFeature first, RoadFeature second) {
      if (first == second) return true;
      if (first.wayId() != second.wayId() || first.pointCount() != second.pointCount()) return false;
      boolean forward = true, reverse = true;
      for (int i = 0; i < first.pointCount() && (forward || reverse); i++) {
         forward &= compare(geo(first, i), geo(second, i)) == 0;
         reverse &= compare(geo(first, i), geo(second, second.pointCount() - 1 - i)) == 0;
      }
      return forward || reverse;
   }

   private static int effectiveLevel(RoadFeature road) { return Math.max(1, road.bridgeLevel()); }

   private static int surface(SphereWorldModel model, CubeNetLayout layout, TerrainSampler terrain, Geo point) {
      var projected = CubeNetFeatureProjector.project(model, layout, point.latitude(), point.longitude()).orElseThrow(
         () -> new IllegalArgumentException("road vertex outside cube-net model"));
      return terrain.surfaceY(projected.face(), projected.faceX(), projected.faceZ());
   }

   private static Geo[] canonicalVertices(RoadFeature road) {
      boolean reverse = false;
      for (int i = 0; i < road.pointCount(); i++) {
         int order = compare(geo(road, i), geo(road, road.pointCount() - 1 - i));
         if (order != 0) { reverse = order > 0; break; }
      }
      Geo[] vertices = new Geo[road.pointCount()];
      for (int i = 0; i < vertices.length; i++) vertices[i] = geo(road, reverse ? vertices.length - i - 1 : i);
      return vertices;
   }

   private static Geo geo(RoadFeature road, int index) {
      double latitude = road.latAt(index), longitude = road.lonAt(index);
      if (!Double.isFinite(latitude) || Math.abs(latitude) > 90.0 || !Double.isFinite(longitude)) {
         throw new IllegalArgumentException("non-geodetic road vertex");
      }
      longitude = longitude % 360.0;
      if (longitude >= 180.0) longitude -= 360.0;
      if (longitude < -180.0) longitude += 360.0;
      return new Geo(latitude == 0.0 ? 0.0 : latitude, longitude == 0.0 ? 0.0 : longitude);
   }

   private static int compare(Geo first, Geo second) {
      int latitude = Double.compare(first.latitude(), second.latitude());
      return latitude != 0 ? latitude : Double.compare(first.longitude(), second.longitude());
   }

   private static Geo interpolate(Geo first, Geo second, double t) {
      double delta = second.longitude() - first.longitude();
      if (delta > 180.0) delta -= 360.0;
      if (delta < -180.0) delta += 360.0;
      return new Geo(first.latitude() + (second.latitude() - first.latitude()) * t, first.longitude() + delta * t);
   }

   private static double distance(Geo first, Geo second) {
      double dLat = Math.toRadians(second.latitude() - first.latitude());
      double dLon = Math.toRadians(second.longitude() - first.longitude());
      double h = Math.sin(dLat * 0.5) * Math.sin(dLat * 0.5)
         + Math.cos(Math.toRadians(first.latitude())) * Math.cos(Math.toRadians(second.latitude()))
         * Math.sin(dLon * 0.5) * Math.sin(dLon * 0.5);
      return 2.0 * SphereWorldModel.EARTH_RADIUS_METERS * Math.asin(Math.sqrt(Math.max(0.0, Math.min(1.0, h))));
   }

   private static Vector vector(Geo point, double radius) {
      double latitude = Math.toRadians(point.latitude()), longitude = Math.toRadians(point.longitude());
      double horizontal = radius * Math.cos(latitude);
      return new Vector(horizontal * Math.cos(longitude), radius * Math.sin(latitude), horizontal * Math.sin(longitude));
   }

   private static int rounded(double value) {
      if (value >= Integer.MAX_VALUE) return Integer.MAX_VALUE;
      if (value <= Integer.MIN_VALUE) return Integer.MIN_VALUE;
      return (int)Math.round(value);
   }

   private record Geo(double latitude, double longitude) { }
   private record Vector(double x, double y, double z) {
      double component(int axis) { return axis == 0 ? x : axis == 1 ? y : z; }
   }
   private record Sample(Vector position, double station, double surfaceY) { }

   private static final class Segment {
      final Vector first, last;
      final double firstY, lastY;
      final int order;
      Segment(Vector first, Vector last, double firstY, double lastY, int order) {
         this.first = first; this.last = last; this.firstY = firstY; this.lastY = lastY; this.order = order;
      }
      double middle(int axis) { return (first.component(axis) + last.component(axis)) * 0.5; }
   }

   /** ECEF bounds cannot bridge a planar cube-net gap or the date line. */
   private static final class SegmentIndex {
      final Segment[] segments;
      final Node root;
      SegmentIndex(Segment[] segments) {
         this.segments = segments;
         this.root = build(0, segments.length);
      }
      Node build(int from, int to) {
         double[] low = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
         double[] high = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
         for (int i = from; i < to; i++) for (int axis = 0; axis < 3; axis++) {
            low[axis] = Math.min(low[axis], Math.min(segments[i].first.component(axis), segments[i].last.component(axis)));
            high[axis] = Math.max(high[axis], Math.max(segments[i].first.component(axis), segments[i].last.component(axis)));
         }
         if (to - from <= 8) return new Node(low, high, from, to, null, null);
         int axis = 0;
         if (high[1] - low[1] > high[axis] - low[axis]) axis = 1;
         if (high[2] - low[2] > high[axis] - low[axis]) axis = 2;
         final int splitAxis = axis;
         Arrays.sort(segments, from, to, Comparator.comparingDouble((Segment segment) -> segment.middle(splitAxis))
            .thenComparingInt(segment -> segment.order));
         int middle = (from + to) >>> 1;
         return new Node(low, high, from, to, build(from, middle), build(middle, to));
      }
      double height(Vector point) {
         Nearest nearest = new Nearest();
         search(root, point, nearest);
         return nearest.height;
      }
      void search(Node node, Vector point, Nearest nearest) {
         if (node.distanceSquared(point) > nearest.distanceSquared + EPSILON) return;
         if (node.left == null) {
            for (int i = node.from; i < node.to; i++) {
               Segment segment = segments[i];
               double dx = segment.last.x() - segment.first.x(), dy = segment.last.y() - segment.first.y();
               double dz = segment.last.z() - segment.first.z();
               double px = point.x() - segment.first.x(), py = point.y() - segment.first.y(), pz = point.z() - segment.first.z();
               double lengthSquared = dx * dx + dy * dy + dz * dz;
               double t = lengthSquared <= EPSILON ? 0.0
                  : Math.max(0.0, Math.min(1.0, (px * dx + py * dy + pz * dz) / lengthSquared));
               double ex = px - dx * t, ey = py - dy * t, ez = pz - dz * t;
               double distanceSquared = ex * ex + ey * ey + ez * ez;
               if (distanceSquared < nearest.distanceSquared - EPSILON
                  || Math.abs(distanceSquared - nearest.distanceSquared) <= EPSILON && segment.order < nearest.order) {
                  nearest.distanceSquared = distanceSquared;
                  nearest.order = segment.order;
                  nearest.height = segment.firstY + (segment.lastY - segment.firstY) * t;
               }
            }
            return;
         }
         Node first = node.left, second = node.right;
         if (first.distanceSquared(point) > second.distanceSquared(point)) { first = node.right; second = node.left; }
         search(first, point, nearest);
         search(second, point, nearest);
      }
   }

   private static final class Nearest {
      double distanceSquared = Double.POSITIVE_INFINITY;
      double height;
      int order = Integer.MAX_VALUE;
   }

   private static final class Node {
      final double[] low, high;
      final int from, to;
      final Node left, right;
      Node(double[] low, double[] high, int from, int to, Node left, Node right) {
         this.low = low; this.high = high; this.from = from; this.to = to; this.left = left; this.right = right;
      }
      double distanceSquared(Vector point) {
         double result = 0.0;
         for (int axis = 0; axis < 3; axis++) {
            double value = point.component(axis);
            double delta = Math.max(0.0, Math.max(low[axis] - value, value - high[axis]));
            result += delta * delta;
         }
         return result;
      }
   }
}
