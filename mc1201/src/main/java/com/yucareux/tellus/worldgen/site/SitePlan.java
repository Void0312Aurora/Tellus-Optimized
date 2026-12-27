package com.yucareux.tellus.worldgen.site;

import com.yucareux.tellus.world.data.osm.OsmSiteFeature;
import com.yucareux.tellus.worldgen.ScanlinePolygonRasterizer;
import com.yucareux.tellus.worldgen.global.CubeNetFeatureProjector;
import com.yucareux.tellus.worldgen.global.CubeNetFeatureRasterizer.FaceCell;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiPredicate;
import java.util.function.Function;

/** Immutable whole-feature native face-U/V earthworks, never a chunk-local height average. */
public final class SitePlan {
   private final Draft draft;
   private final int platformY;
   private final Fallback fallback;
   private final String reason;

   private SitePlan(Draft draft, int platformY, Fallback fallback, String reason) {
      this.draft = draft;
      this.platformY = platformY;
      this.fallback = fallback;
      this.reason = reason;
   }

   public static SitePlan create(OsmSiteFeature feature, SphereWorldModel model, CubeNetLayout layout,
      CubeNetLayout.Face face, Terrain terrain, Protection protection, double worldScale, long seed) {
      return create(feature, model, layout, face, terrain, protection, worldScale, seed, Settings.defaults(), List.of());
   }

   public static SitePlan create(OsmSiteFeature feature, SphereWorldModel model, CubeNetLayout layout,
      CubeNetLayout.Face face, Terrain terrain, Protection protection, double worldScale, long seed,
      Settings settings, List<Anchor> anchors) {
      Draft draft = collect(feature, model, layout, face, terrain, protection, worldScale, seed, settings);
      return planGroup(List.of(draft), anchors).get(0);
   }

   public OsmSiteFeature feature() { return draft.feature; }
   public CubeNetLayout.Face face() { return draft.face; }
   /** Inclusive bounds of the original footprint. */
   public Bounds bounds() { return draft.bounds; }
   /** Inclusive bounding box of footprint and finite outside transition. */
   public Bounds affectedBounds() { return draft.work; }
   public BiPredicate<Integer, Integer> mask() { return this::contains; }
   public List<FaceCell> cells() { return draft.cells; }
   public boolean contains(int x, int z) { int i = draft.index(x, z); return i >= 0 && draft.mask[i]; }
   public boolean protectedAt(int x, int z) {
      int i = draft.index(x, z);
      return fallback != Fallback.NONE || i < 0 || !draft.required(i) || draft.protectedCells[i];
   }
   public int naturalY(int x, int z) {
      int i = draft.index(x, z);
      if (i < 0 || !draft.required(i) || !draft.available[i]) throw new IllegalArgumentException("site elevation is unavailable at cell");
      return draft.natural[i];
   }
   public int surfaceY(int x, int z) {
      int natural = naturalY(x, z), i = draft.index(x, z);
      if (fallback != Fallback.NONE || draft.protectedCells[i] || !draft.flat) return natural;
      return draft.mask[i] ? platformY : transitionY(draft.natural[i], platformY, draft.outside[i], draft.settings.transitionWidth());
   }
   public int boundaryDistanceAt(int x, int z) {
      int i = draft.index(x, z); return i < 0 || !draft.mask[i] ? -1 : draft.inside[i];
   }
   public Fallback fallback() { return fallback; }
   public String reason() { return reason; }
   public boolean flattened() { return draft.flat && fallback == Fallback.NONE; }
   public int platformY() { return platformY; }
   /** Stable canonical identity includes full source geometry and metadata, not just an OSM id. */
   public String geometryKey() { return draft.key; }
    /** Content-only stable tie-breaker; names and source IDs never choose visible output. */
    public String arbitrationKey() { return draft.arbitrationKey; }

   @FunctionalInterface public interface Terrain { Sample sample(double faceX, double faceZ); }
   @FunctionalInterface public interface Protection { boolean test(int faceX, int faceZ); }
   public record Sample(int groundY, boolean water, boolean available) { }
   /** An injected road/entrance tie-in at an occupied native cell. */
   public record Anchor(int faceX, int faceZ, int surfaceY) { }
   /** Candidate edge tie-in collected before connected-component aggregation. */
   public record AutoAnchorCandidate(int faceX, int faceZ, int surfaceY, int priority) { }
   public record Settings(int maxArea, int maxCutFill, int transitionWidth) {
      public Settings {
         if (maxArea < 1 || maxArea > 1_048_576 || maxCutFill < 0 || maxCutFill > 64
            || transitionWidth < 0 || transitionWidth > 32) throw new IllegalArgumentException("invalid site planning limits");
      }
      public static Settings defaults() { return new Settings(262_144, 8, 6); }
   }
   public record Bounds(int minX, int maxX, int minZ, int maxZ) {
      public Bounds { if (minX > maxX || minZ > maxZ) throw new IllegalArgumentException("empty site bounds"); }
      public long area() { return ((long)maxX - minX + 1) * ((long)maxZ - minZ + 1); }
      boolean contains(int x, int z) { return x >= minX && x <= maxX && z >= minZ && z <= maxZ; }
   }
   public enum Fallback {
      NONE, UNSUPPORTED, INDOOR, AMBIGUOUS_TRACK_AREA, CROSS_FACE, AREA_LIMIT, EMPTY_FOOTPRINT, MISSING_ELEVATION,
      CUT_FILL_LIMIT, ANCHOR_CONFLICT, NO_USABLE_CELLS
   }

   static Draft collect(OsmSiteFeature feature, SphereWorldModel model, CubeNetLayout layout,
      CubeNetLayout.Face face, Terrain terrain, Protection protection, double scale, long seed, Settings settings) {
      Objects.requireNonNull(feature, "feature"); Objects.requireNonNull(model, "model"); Objects.requireNonNull(layout, "layout");
      Objects.requireNonNull(face, "face"); Objects.requireNonNull(terrain, "terrain"); Objects.requireNonNull(protection, "protection");
      Objects.requireNonNull(settings, "settings");
      if (!(scale > 0) || !Double.isFinite(scale) || model.config().faceBlocks() != layout.faceSize()) {
         throw new IllegalArgumentException("invalid site scale or model/layout mismatch");
      }
      Draft d = new Draft(feature, face, settings, geometryKey(feature));
       if ("yes".equalsIgnoreCase(feature.tags().get("indoor"))) {
          return d.fail(Fallback.INDOOR, "indoor site belongs to building interior generation");
       }
       if (feature.kind() == OsmSiteFeature.Kind.TRACK && !feature.explicitArea()) {
          return d.fail(Fallback.AMBIGUOUS_TRACK_AREA, "closed track line is not an explicit area");
       }
      if (feature.kind() == OsmSiteFeature.Kind.VENUE || feature.kind() == OsmSiteFeature.Kind.SWIMMING_POOL) {
         return d.fail(Fallback.UNSUPPORTED, "venue/pool geometry is recorded but not filled");
      }
      double[][] xs = new double[feature.partCount()][], zs = new double[feature.partCount()][];
      double minX = Double.POSITIVE_INFINITY, minZ = minX, maxX = Double.NEGATIVE_INFINITY, maxZ = maxX;
      for (int ring = 0; ring < xs.length; ring++) {
         int count = feature.pointCount(ring);
         boolean close = feature.lonAt(ring, 0) != feature.lonAt(ring, count - 1)
            || feature.latAt(ring, 0) != feature.latAt(ring, count - 1);
         xs[ring] = new double[count + (close ? 1 : 0)]; zs[ring] = new double[xs[ring].length];
         for (int j = 0; j < count; j++) {
            var p = CubeNetFeatureProjector.project(model, layout, feature.latAt(ring, j), feature.lonAt(ring, j)).orElse(null);
            if (p == null || p.face() != face.index()) return d.fail(Fallback.CROSS_FACE, "whole site has no single canonical face chart");
            xs[ring][j] = p.faceX(); zs[ring][j] = p.faceZ();
            minX = Math.min(minX, p.faceX()); maxX = Math.max(maxX, p.faceX());
            minZ = Math.min(minZ, p.faceZ()); maxZ = Math.max(maxZ, p.faceZ());
         }
         if (close) { xs[ring][count] = xs[ring][0]; zs[ring][count] = zs[ring][0]; }
      }
      if (!Double.isFinite(minX)) return d.fail(Fallback.EMPTY_FOOTPRINT, "no native footprint vertices");
      Bounds scan = new Bounds(Math.max(0, (int)Math.floor(minX) - 1), Math.min(layout.faceSize() - 1, (int)Math.ceil(maxX) + 1),
         Math.max(0, (int)Math.floor(minZ) - 1), Math.min(layout.faceSize() - 1, (int)Math.ceil(maxZ) + 1));
      d.bounds = scan;
      if (scan.area() > settings.maxArea()) return d.fail(Fallback.AREA_LIMIT, "whole native bounding rectangle exceeds cell budget");
      List<FaceCell> cells = new ArrayList<>();
      ScanlinePolygonRasterizer.fill(xs, zs, scan.minX(), scan.minZ(), scan.maxX(), scan.maxZ(),
         (x, z) -> cells.add(new FaceCell(face.index(), x, z)));
      if (cells.isEmpty()) return d.fail(Fallback.EMPTY_FOOTPRINT, "native raster has no cells");
      int loX = Integer.MAX_VALUE, hiX = Integer.MIN_VALUE, loZ = loX, hiZ = hiX;
      for (var c : cells) { loX = Math.min(loX, c.x()); hiX = Math.max(hiX, c.x()); loZ = Math.min(loZ, c.z()); hiZ = Math.max(hiZ, c.z()); }
      d.bounds = new Bounds(loX, hiX, loZ, hiZ);
      int pad = d.flat ? settings.transitionWidth() : 0;
      d.work = new Bounds(Math.max(0, loX - pad), Math.min(layout.faceSize() - 1, hiX + pad),
         Math.max(0, loZ - pad), Math.min(layout.faceSize() - 1, hiZ + pad));
      if (d.work.area() > settings.maxArea()) return d.fail(Fallback.AREA_LIMIT, "footprint plus bounded transition exceeds cell budget");
      d.allocate();
      d.cells = List.copyOf(cells);
      for (var c : cells) d.mask[d.index(c.x(), c.z())] = true;
      distances(d);
       if (feature.kind() == OsmSiteFeature.Kind.TRACK && !d.hasOnlyRingComponents()) {
          return d.fail(Fallback.AMBIGUOUS_TRACK_AREA, "track area has no explicit raster infield hole; no inferred annulus or earthworks");
       }
      int usable = 0;
      for (int i = 0; i < d.mask.length; i++) if (d.required(i)) {
         int x = d.x(i), z = d.z(i);
         Sample sample = terrain.sample(x + 0.5, z + 0.5);
         d.available[i] = sample != null && sample.available();
         d.natural[i] = sample == null ? 0 : sample.groundY();
         d.protectedCells[i] = protection.test(x, z) || sample != null && sample.water();
         d.water[i] = sample != null && sample.water();
         if (d.mask[i] && d.available[i] && !d.protectedCells[i]) usable++;
      }
      for (int i = 0; i < d.mask.length; i++) if (d.required(i) && !d.available[i]) {
         return d.fail(Fallback.MISSING_ELEVATION, "required whole-site or transition elevation is unavailable");
      }
      if (usable == 0) return d.fail(Fallback.NO_USABLE_CELLS, "all occupied cells are protected or water");
      return d;
   }

   static List<SitePlan> planGroup(List<Draft> drafts, List<Anchor> anchors) {
      if (drafts.stream().anyMatch(d -> d.failure != Fallback.NONE)) {
         Fallback failure = drafts.stream().filter(d -> d.failure != Fallback.NONE).findFirst().orElseThrow().failure;
         return failedGroup(drafts, failure, "connected platform member has fallback " + failure);
      }
      boolean flat = drafts.stream().anyMatch(d -> d.flat);
      if (!flat) return drafts.stream().map(d -> new SitePlan(d, 0, Fallback.NONE, "natural topography retained")).toList();
      List<Integer> heights = new ArrayList<>();
      long low = Integer.MIN_VALUE, high = Integer.MAX_VALUE;
      for (Draft d : drafts) for (int i = 0; i < d.mask.length; i++) if (d.mask[i] && !d.protectedCells[i]) {
         int y = d.natural[i]; heights.add(y);
         low = Math.max(low, (long)y - d.settings.maxCutFill());
         high = Math.min(high, (long)y + d.settings.maxCutFill());
      }
      if (heights.isEmpty()) return failedGroup(drafts, Fallback.NO_USABLE_CELLS, "no usable platform samples");
      if (low > high) return failedGroup(drafts, Fallback.CUT_FILL_LIMIT, "no whole-platform height satisfies every cut/fill bound");
      Integer forced = null;
      for (Anchor anchor : Objects.requireNonNull(anchors, "anchors")) for (Draft d : drafts) if (d.contains(anchor.faceX(), anchor.faceZ())) {
         if (forced != null && forced.intValue() != anchor.surfaceY()) {
            return failedGroup(drafts, Fallback.ANCHOR_CONFLICT, "road/entrance anchors disagree on a flat platform height");
         }
         forced = anchor.surfaceY();
      }
      heights.sort(Integer::compareTo);
      long y = forced == null ? Math.max(low, Math.min(high, heights.get((heights.size() - 1) / 2))) : forced.longValue();
      if (y < low || y > high) return failedGroup(drafts, Fallback.CUT_FILL_LIMIT, "anchor exceeds whole-platform cut/fill feasibility");
      for (Draft d : drafts) for (int i = 0; i < d.mask.length; i++) if (d.required(i) && !d.protectedCells[i]) {
         int target = d.mask[i] ? (int)y : transitionY(d.natural[i], (int)y, d.outside[i], d.settings.transitionWidth());
         if (Math.abs((long)target - d.natural[i]) > d.settings.maxCutFill()) {
            return failedGroup(drafts, Fallback.CUT_FILL_LIMIT, "bounded outside transition would exceed maximum earthworks");
         }
      }
      int target = (int)y;
      return drafts.stream().map(d -> new SitePlan(d, target, Fallback.NONE, "whole platform solved from immutable terrain")).toList();
   }

   static List<SitePlan> failedGroup(List<Draft> drafts, Fallback fallback, String reason) {
      return drafts.stream().map(d -> new SitePlan(d, 0, fallback, d.failure == Fallback.NONE ? reason : d.reason)).toList();
   }
   static int transitionY(int natural, int target, int distance, int width) {
      if (distance <= 0 || width == 0) return natural;
      double weight = (width + 1.0 - distance) / (width + 1.0);
      return (int)Math.round(natural + ((double)target - natural) * Math.max(0.0, weight));
   }
   boolean affected(int x, int z) { int i = draft.index(x, z); return i >= 0 && draft.required(i) && !protectedAt(x, z); }
   int outsideDistance(int x, int z) { int i = draft.index(x, z); return i < 0 ? -1 : draft.outside[i]; }
   int sampleCost() { return draft.mask.length; }
   Draft snapshot() { return draft; }

   public static boolean shouldFlatten(OsmSiteFeature.Kind kind) {
      return flattenKind(Objects.requireNonNull(kind, "kind"));
   }

   /**
    * Deterministically resolves at most one conflict-free anchor per connected flatten
    * component without overriding explicit anchor validation in {@link #planGroup}.
    */
   public static List<Anchor> resolveConnectedAutoAnchors(
      List<OsmSiteFeature> features, SphereWorldModel model, CubeNetLayout layout,
      CubeNetLayout.Face face, Terrain terrain, Protection protection, double worldScale,
      long seed, Settings settings, Function<List<FaceCell>, List<AutoAnchorCandidate>> candidateResolver
   ) {
      Objects.requireNonNull(features, "features");
      Objects.requireNonNull(candidateResolver, "candidateResolver");
      TreeMap<String, OsmSiteFeature> ordered = new TreeMap<>();
      for (OsmSiteFeature feature : features) ordered.putIfAbsent(geometryKey(feature), feature);
      if (ordered.size() > CubeNetSiteOverlay.MAX_FEATURES) return List.of();
      List<Draft> flatDrafts = new ArrayList<>();
      long totalCost = 0, budget = settings.maxArea() * 4L;
      for (OsmSiteFeature feature : ordered.values()) {
         Draft draft = collect(feature, model, layout, face, terrain, protection, worldScale, seed, settings);
         totalCost += draft.mask.length;
         if (totalCost > budget) return List.of();
         if (draft.failure == Fallback.NONE && draft.flat && draft.mask.length > 0) flatDrafts.add(draft);
      }
      if (flatDrafts.isEmpty()) return List.of();
      int[] parents = new int[flatDrafts.size()];
      for (int i = 0; i < parents.length; i++) parents[i] = i;
      for (int i = 0; i < flatDrafts.size(); i++) for (int j = i + 1; j < flatDrafts.size(); j++) {
         if (connectedFlatDrafts(flatDrafts.get(i), flatDrafts.get(j))) {
            parents[findRoot(parents, j)] = findRoot(parents, i);
         }
      }
      Map<Integer, List<Draft>> groups = new TreeMap<>();
      for (int i = 0; i < flatDrafts.size(); i++) {
         groups.computeIfAbsent(findRoot(parents, i), ignored -> new ArrayList<>()).add(flatDrafts.get(i));
      }
      List<Anchor> result = new ArrayList<>();
      for (List<Draft> group : groups.values()) {
         long minX = Long.MAX_VALUE, maxX = Long.MIN_VALUE, minZ = minX, maxZ = maxX;
         for (Draft d : group) {
            minX = Math.min(minX, d.work.minX()); maxX = Math.max(maxX, d.work.maxX());
            minZ = Math.min(minZ, d.work.minZ()); maxZ = Math.max(maxZ, d.work.maxZ());
         }
         if (group.size() > 1 && (maxX - minX + 1) * (maxZ - minZ + 1) > settings.maxArea()) continue;
         long low = Integer.MIN_VALUE, high = Integer.MAX_VALUE;
         List<FaceCell> usableCells = new ArrayList<>();
         Set<Long> usablePacked = new HashSet<>();
         for (Draft d : group) for (int i = 0; i < d.mask.length; i++) if (d.mask[i] && !d.protectedCells[i]) {
            int y = d.natural[i];
            low = Math.max(low, (long)y - d.settings.maxCutFill());
            high = Math.min(high, (long)y + d.settings.maxCutFill());
            int x = d.x(i), z = d.z(i);
            usableCells.add(new FaceCell(face.index(), x, z));
            usablePacked.add(packCell(x, z));
         }
         if (usableCells.isEmpty() || low > high) continue;
         List<AutoAnchorCandidate> raw = candidateResolver.apply(List.copyOf(usableCells));
         if (raw == null || raw.isEmpty()) continue;
         Map<Long, AutoAnchorCandidate> byCell = new HashMap<>();
         for (AutoAnchorCandidate candidate : raw) {
            long key = packCell(candidate.faceX(), candidate.faceZ());
            if (!usablePacked.contains(key)) continue;
            AutoAnchorCandidate existing = byCell.get(key);
            if (existing == null || compareAutoCandidate(candidate, existing) < 0) byCell.put(key, candidate);
         }
         if (byCell.isEmpty()) continue;
         List<AutoAnchorCandidate> sorted = new ArrayList<>(byCell.values());
         sorted.sort(SitePlan::compareAutoCandidate);
         AutoAnchorCandidate median = sorted.get((sorted.size() - 1) / 2);
         int resolvedY = median.surfaceY();
         if (resolvedY < low || resolvedY > high || !satisfiesCutFill(group, resolvedY)) continue;
         result.add(new Anchor(median.faceX(), median.faceZ(), resolvedY));
      }
      return List.copyOf(result);
   }

   private static int compareAutoCandidate(AutoAnchorCandidate a, AutoAnchorCandidate b) {
      int priority = Integer.compare(a.priority(), b.priority());
      if (priority != 0) return priority;
      int surface = Integer.compare(a.surfaceY(), b.surfaceY());
      if (surface != 0) return surface;
      int x = Integer.compare(a.faceX(), b.faceX());
      return x != 0 ? x : Integer.compare(a.faceZ(), b.faceZ());
   }

   private static boolean satisfiesCutFill(List<Draft> group, int targetY) {
      for (Draft d : group) for (int i = 0; i < d.mask.length; i++) if (d.required(i) && !d.protectedCells[i]) {
         int target = d.mask[i] ? targetY : transitionY(d.natural[i], targetY, d.outside[i], d.settings.transitionWidth());
         if (Math.abs((long)target - d.natural[i]) > d.settings.maxCutFill()) return false;
      }
      return true;
   }

   private static int findRoot(int[] parents, int i) {
      while (parents[i] != i) { parents[i] = parents[parents[i]]; i = parents[i]; }
      return i;
   }

   private static boolean connectedFlatDrafts(Draft a, Draft b) {
      if (!a.flat || !b.flat || a.failure != Fallback.NONE || b.failure != Fallback.NONE
         || a.mask.length == 0 || b.mask.length == 0) return false;
      Bounds x = a.bounds, y = b.bounds;
      boolean trackPitch = a.feature.kind() == OsmSiteFeature.Kind.TRACK && b.feature.kind() == OsmSiteFeature.Kind.PITCH
         || b.feature.kind() == OsmSiteFeature.Kind.TRACK && a.feature.kind() == OsmSiteFeature.Kind.PITCH;
      if (trackPitch && (enclosesBounds(x, y) && enclosedByDraft(a, b) || enclosesBounds(y, x) && enclosedByDraft(b, a))) {
         return true;
      }
      if ((long)x.maxX() + 1 < y.minX() || (long)y.maxX() + 1 < x.minX()
         || (long)x.maxZ() + 1 < y.minZ() || (long)y.maxZ() + 1 < x.minZ()) return false;
      Draft smaller = a.cells.size() <= b.cells.size() ? a : b, other = smaller == a ? b : a;
      for (FaceCell c : smaller.cells) if (other.contains(c.x(), c.z())) return true;
      return false;
   }

   private static boolean enclosedByDraft(Draft outer, Draft inner) {
      for (FaceCell c : inner.cells) {
         int i = outer.index(c.x(), c.z());
         if (i < 0 || !outer.enclosed[i]) return false;
      }
      return !inner.cells.isEmpty();
   }

   private static boolean enclosesBounds(Bounds a, Bounds b) {
      return a.minX() <= b.minX() && a.maxX() >= b.maxX() && a.minZ() <= b.minZ() && a.maxZ() >= b.maxZ();
   }

   private static long packCell(int x, int z) {
      return (long)x << 32 ^ (z & 0xffffffffL);
   }

   static boolean flattenKind(OsmSiteFeature.Kind kind) {
      return switch (kind) { case PITCH, TRACK, PARKING, PEDESTRIAN, PLAYGROUND -> true; default -> false; };
   }

   private static void distances(Draft d) {
      ArrayDeque<Integer> queue = new ArrayDeque<>();
      for (int i = 0; i < d.mask.length; i++) if (d.mask[i]) {
         d.inside[i] = Integer.MAX_VALUE;
         for (int next : d.neighbors(i)) if (next < 0 || !d.mask[next]) { d.inside[i] = 0; queue.add(i); break; }
      }
      while (!queue.isEmpty()) {
         int i = queue.removeFirst();
         for (int n : d.neighbors(i)) if (n >= 0 && d.mask[n] && d.inside[n] > d.inside[i] + 1) {
            d.inside[n] = d.inside[i] + 1; queue.add(n);
         }
      }
      // Outside means flood-reachable from the expanded box boundary: courtyard
      // holes never become earthworks merely because they are close to an edge.
      boolean[] exterior = new boolean[d.mask.length];
      for (int i = 0; i < d.mask.length; i++) if (!d.mask[i]
         && (d.x(i) == d.work.minX() || d.x(i) == d.work.maxX() || d.z(i) == d.work.minZ() || d.z(i) == d.work.maxZ())) {
         exterior[i] = true; queue.add(i);
      }
      while (!queue.isEmpty()) {
         int i = queue.removeFirst();
         for (int n : d.neighbors(i)) if (n >= 0 && !d.mask[n] && !exterior[n]) { exterior[n] = true; queue.add(n); }
      }
      for (int i = 0; i < exterior.length; i++) d.enclosed[i] = !exterior[i];
      if (!d.flat || d.settings.transitionWidth() == 0) return;
      for (int i = 0; i < d.mask.length; i++) if (exterior[i]) {
         for (int n : d.neighbors(i)) if (n >= 0 && d.mask[n]) { d.outside[i] = 1; queue.add(i); break; }
      }
      while (!queue.isEmpty()) {
         int i = queue.removeFirst();
         if (d.outside[i] >= d.settings.transitionWidth()) continue;
         for (int n : d.neighbors(i)) if (n >= 0 && exterior[n] && d.outside[n] < 0) {
            d.outside[n] = d.outside[i] + 1; queue.add(n);
         }
      }
   }

   static String arbitrationKey(OsmSiteFeature f) {
      StringBuilder key=new StringBuilder();
      for(String value:new String[]{f.kind().name(),f.areaEvidence().name(),f.sport(),f.surface(),
         Integer.toString(f.quantity()),f.tags().get("indoor"),f.tags().get("lanes"),f.tags().get("width")}) {
         if(value==null) key.append("|-1:"); else key.append('|').append(value.length()).append(':').append(value);
      }
      for(int r=0;r<f.partCount();r++) {
         key.append("|ring:").append(f.pointCount(r));
         for(int i=0;i<f.pointCount(r);i++) key.append('|').append(Double.toHexString(f.lonAt(r,i)))
            .append(',').append(Double.toHexString(f.latAt(r,i)));
      }
      return key.toString();
   }

   static String geometryKey(OsmSiteFeature f) {
      StringBuilder b = new StringBuilder();
      for (String field : new String[]{f.id(), f.kind().name(), f.areaEvidence().name(), f.sport(), f.surface(), Integer.toString(f.quantity())}) {
         if (field == null) b.append("|-1:"); else b.append('|').append(field.length()).append(':').append(field);
      }
      b.append("|tags:").append(f.tags().size());
      for (Map.Entry<String, String> tag : new TreeMap<>(f.tags()).entrySet()) {
         b.append('|').append(tag.getKey().length()).append(':').append(tag.getKey()).append('=').append(tag.getValue().length()).append(':').append(tag.getValue());
      }
      for (int p = 0; p < f.partCount(); p++) {
         b.append("|ring:").append(f.pointCount(p));
         for (int i = 0; i < f.pointCount(p); i++) b.append('|').append(Double.toHexString(f.lonAt(p, i))).append(',').append(Double.toHexString(f.latAt(p, i)));
      }
      return b.toString();
   }

   static final class Draft {
      final OsmSiteFeature feature; final CubeNetLayout.Face face; final Settings settings; final boolean flat; final String key, arbitrationKey;
      Bounds bounds = new Bounds(0, 0, 0, 0), work = bounds;
      int width = 1;
      boolean[] mask = new boolean[0], enclosed = new boolean[0], protectedCells = new boolean[0], available = new boolean[0], water = new boolean[0];
      int[] natural = new int[0], inside = new int[0], outside = new int[0];
      List<FaceCell> cells = List.of();
      Fallback failure = Fallback.NONE; String reason = "";
      Draft(OsmSiteFeature feature, CubeNetLayout.Face face, Settings settings, String key) {
         this.feature = feature; this.face = face; this.settings = settings; this.key = key; this.arbitrationKey = arbitrationKey(feature); this.flat = flattenKind(feature.kind());
      }
      Draft fail(Fallback failure, String reason) { this.failure = failure; this.reason = reason; return this; }
      void allocate() {
         width = work.maxX() - work.minX() + 1; int area = Math.toIntExact(work.area());
         mask = new boolean[area]; enclosed = new boolean[area]; protectedCells = new boolean[area]; available = new boolean[area]; water = new boolean[area];
         natural = new int[area]; inside = new int[area]; outside = new int[area]; Arrays.fill(inside, -1); Arrays.fill(outside, -1);
      }
      int index(int x, int z) { return mask.length == 0 || !work.contains(x, z) ? -1 : (z - work.minZ()) * width + x - work.minX(); }
      int x(int i) { return work.minX() + i % width; } int z(int i) { return work.minZ() + i / width; }
      boolean required(int i) { return mask[i] || outside[i] > 0; }
      boolean hasOnlyRingComponents() {
          boolean[] visited = new boolean[mask.length];
          ArrayDeque<Integer> queue = new ArrayDeque<>();
          for (int i = 0; i < mask.length; i++) if (mask[i] && !visited[i]) {
             boolean bordersInfield = false;
             visited[i] = true; queue.add(i);
             while (!queue.isEmpty()) {
                int cell = queue.removeFirst();
                for (int n : neighbors(cell)) if (n >= 0) {
                   if (!mask[n] && enclosed[n]) bordersInfield = true;
                   if (mask[n] && !visited[n]) { visited[n] = true; queue.add(n); }
                }
             }
             if (!bordersInfield) return false;
          }
          return !cells.isEmpty();
       }
       boolean contains(int x, int z) { int i = index(x, z); return i >= 0 && mask[i]; }
      int[] neighbors(int i) { return new int[]{i % width == 0 ? -1 : i - 1, i % width == width - 1 ? -1 : i + 1,
         i < width ? -1 : i - width, i + width >= mask.length ? -1 : i + width}; }
   }
}
