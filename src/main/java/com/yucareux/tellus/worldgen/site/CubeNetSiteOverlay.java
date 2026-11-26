package com.yucareux.tellus.worldgen.site;

import com.yucareux.tellus.world.data.osm.OsmSiteFeature;
import com.yucareux.tellus.worldgen.global.CubeNetFeatureRasterizer.FaceCell;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Full-neighborhood grading/arbitration before any chunk writes. Call with the
 * same complete sites and immutable terrain/protection in every requesting
 * chunk. Connected flat sites, including a track's enclosed pitch, share one
 * platform; parks retain natural contours. Layout/material code is independent.
 */
public final class CubeNetSiteOverlay {
   public static final int MAX_FEATURES = 256;
   private static final Comparator<FaceCell> CELL_ORDER = Comparator.comparingInt(FaceCell::face)
      .thenComparingInt(FaceCell::z).thenComparingInt(FaceCell::x);
   private final CubeNetLayout.Face face;
   private final List<SitePlan> plans;
   private final Map<String, SitePlan> byGeometry;
   private final Map<FaceCell, Candidate> columns;
   private final List<FaceCell> cells;
   private final int cellCost;
   private final Map<FaceCell, Surface> surfaces;
   private final List<FaceCell> surfaceCells;
   private final List<Fixture> fixtures;
   private final long minimumPlannedY, maximumPlannedY;

   private CubeNetSiteOverlay(CubeNetLayout.Face face, List<SitePlan> plans, long seed) {
      this.face = face;
      this.plans = List.copyOf(plans);
      Map<String, SitePlan> byKey = new HashMap<>();
      Map<FaceCell, Candidate> columns = new HashMap<>();
      long cost = 0;
      for (SitePlan plan : plans) {
         byKey.put(plan.geometryKey(), plan); cost += plan.sampleCost();
         if (plan.fallback() != SitePlan.Fallback.NONE) continue;
         SitePlan.Draft d = plan.snapshot();
         for (int i = 0; i < d.mask.length; i++) if (plan.affected(d.x(i), d.z(i))) {
            int x = d.x(i), z = d.z(i);
            FaceCell cell = new FaceCell(face.index(), x, z);
            Candidate incoming = new Candidate(plan, plan.surfaceY(x, z), plan.naturalY(x, z),
               (plan.flattened() ? plan.contains(x, z) ? 400 : 200 : 100) + priority(plan.feature().kind()),
               plan.contains(x, z) ? 0 : plan.outsideDistance(x, z));
            Candidate old = columns.get(cell);
            if (old == null || preferred(incoming, old)) columns.put(cell, incoming);
         }
      }
      this.byGeometry = Map.copyOf(byKey);
      // Coordinate-record hashes form dense bands. Map.copyOf's open-addressed
      // MapN table becomes quadratic for regional rasters. This private builder
      // is never mutated after construction; retain the HashMap's collision handling.
      this.columns = Collections.unmodifiableMap(columns);
      this.cells = columns.keySet().stream().sorted(CELL_ORDER).toList();
      // Material candidates only contribute on their real footprint. Outside
      // earthworks do not steal cover, and null layouts leave lower layers visible.
      Map<FaceCell, Surface> surfaceMap = new HashMap<>();
      Map<SitePlan, ArnisSiteLayout> layouts = new LinkedHashMap<>();
      for (SitePlan plan : plans) {
         if (plan.fallback() != SitePlan.Fallback.NONE) continue;
         ArnisSiteLayout layout = ArnisSiteLayout.create(plan, seed);
         layouts.put(plan, layout);
         for (FaceCell cell : plan.cells()) {
            ArnisSiteLayout.Material material = layout.surfaceAt(cell.x(), cell.z());
            if (material == null) continue;
            Surface incoming = new Surface(plan, material, layout.markedAt(cell.x(), cell.z()));
            Surface old = surfaceMap.get(cell);
            if (old == null || preferredSurface(incoming, old)) surfaceMap.put(cell, incoming);
         }
      }
      this.surfaces = Collections.unmodifiableMap(surfaceMap);
      this.surfaceCells = surfaceMap.keySet().stream().sorted(CELL_ORDER).toList();
      List<Fixture> selected = new ArrayList<>();
      for (var entry : layouts.entrySet()) for (var prop : entry.getValue().placements()) {
         FaceCell cell = new FaceCell(face.index(), prop.x(), prop.z());
         Surface owner = surfaceMap.get(cell);
         if (owner != null && owner.plan() == entry.getKey()) {
            selected.add(new Fixture(cell, prop.dy(), prop.material()));
         }
      }
      selected.sort(Comparator.comparing(Fixture::cell, CELL_ORDER).thenComparingInt(Fixture::dy)
         .thenComparing(f -> f.material().name()));
      this.fixtures = List.copyOf(selected);
      long lowest = Long.MAX_VALUE, highest = Long.MIN_VALUE;
      for (Candidate column : columns.values()) {
         lowest = Math.min(lowest, column.targetY()); highest = Math.max(highest, column.targetY());
      }
      for (Fixture fixture : selected) {
         Candidate ground = columns.get(fixture.cell());
         if (ground == null) throw new IllegalStateException("site fixture has no composed ground");
         highest = Math.max(highest, (long)ground.targetY() + fixture.dy());
      }
      this.minimumPlannedY = lowest; this.maximumPlannedY = highest;
      this.cellCost = (int)Math.min(Integer.MAX_VALUE, cost + cells.size() + surfaceMap.size() + fixtures.size());
   }

   public static CubeNetSiteOverlay plan(List<OsmSiteFeature> features, SphereWorldModel model, CubeNetLayout layout,
      CubeNetLayout.Face face, SitePlan.Terrain terrain, SitePlan.Protection protection, double worldScale, long seed) {
      return plan(features, model, layout, face, terrain, protection, worldScale, seed, SitePlan.Settings.defaults(), List.of());
   }

   public static CubeNetSiteOverlay plan(List<OsmSiteFeature> features, SphereWorldModel model, CubeNetLayout layout,
      CubeNetLayout.Face face, SitePlan.Terrain terrain, SitePlan.Protection protection, double worldScale, long seed,
      SitePlan.Settings settings, List<SitePlan.Anchor> anchors) {
      Objects.requireNonNull(features, "features"); Objects.requireNonNull(anchors, "anchors");
      Objects.requireNonNull(model, "model"); Objects.requireNonNull(layout, "layout"); Objects.requireNonNull(face, "face");
      Objects.requireNonNull(terrain, "terrain"); Objects.requireNonNull(protection, "protection"); Objects.requireNonNull(settings, "settings");
      if (!(worldScale > 0) || !Double.isFinite(worldScale) || model.config().faceBlocks() != layout.faceSize()) {
         throw new IllegalArgumentException("invalid site scale or model/layout mismatch");
      }
      TreeMap<String, OsmSiteFeature> ordered = new TreeMap<>();
      for (var feature : features) ordered.putIfAbsent(SitePlan.geometryKey(feature), feature);
      List<SitePlan.Draft> drafts = new ArrayList<>();
      long cost = 0, budget = settings.maxArea() * 4L;
      boolean exhausted = ordered.size() > MAX_FEATURES;
      for (var entry : ordered.entrySet()) {
         SitePlan.Draft draft;
         if (exhausted) {
            draft = new SitePlan.Draft(entry.getValue(), face, settings, entry.getKey())
               .fail(SitePlan.Fallback.AREA_LIMIT, "whole-neighborhood feature/cell budget exceeded");
         } else {
            draft = SitePlan.collect(entry.getValue(), model, layout, face, terrain, protection, worldScale, seed, settings);
            cost += draft.mask.length;
            if (cost > budget) {
               exhausted = true;
               draft = new SitePlan.Draft(entry.getValue(), face, settings, entry.getKey())
                  .fail(SitePlan.Fallback.AREA_LIMIT, "whole-neighborhood cell budget exceeded");
            }
         }
         drafts.add(draft);
      }
      if (exhausted) {
         // Do not publish whichever prefix happened to fit before the budget.
         // A source ID/order must not select the subset that permanently grades terrain.
         drafts.clear();
         for (var entry : ordered.entrySet()) drafts.add(new SitePlan.Draft(entry.getValue(), face, settings, entry.getKey())
            .fail(SitePlan.Fallback.AREA_LIMIT, "whole-neighborhood feature/cell budget exceeded; no partial plan"));
      }
      int[] parents = new int[drafts.size()];
      for (int i = 0; i < parents.length; i++) parents[i] = i;
      for (int i = 0; i < drafts.size(); i++) for (int j = i + 1; j < drafts.size(); j++) {
         if (connected(drafts.get(i), drafts.get(j))) parents[root(parents, j)] = root(parents, i);
      }
      Map<Integer, List<SitePlan.Draft>> groups = new TreeMap<>();
      for (int i = 0; i < drafts.size(); i++) groups.computeIfAbsent(root(parents, i), ignored -> new ArrayList<>()).add(drafts.get(i));
      List<SitePlan> plans = new ArrayList<>();
      for (var group : groups.values()) {
         long minX = Long.MAX_VALUE, maxX = Long.MIN_VALUE, minZ = minX, maxZ = maxX;
         for (var d : group) {
            minX = Math.min(minX, d.work.minX()); maxX = Math.max(maxX, d.work.maxX());
            minZ = Math.min(minZ, d.work.minZ()); maxZ = Math.max(maxZ, d.work.maxZ());
         }
         if (group.size() > 1 && (maxX - minX + 1) * (maxZ - minZ + 1) > settings.maxArea()) {
            plans.addAll(SitePlan.failedGroup(group, SitePlan.Fallback.AREA_LIMIT, "connected whole-platform bounds exceed budget"));
         } else plans.addAll(SitePlan.planGroup(group, anchors));
      }
      plans.sort(Comparator.comparing(SitePlan::geometryKey));
      return new CubeNetSiteOverlay(face, plans, seed);
   }

   public List<SitePlan> plans() { return plans; }
   public SitePlan planFor(OsmSiteFeature feature) { return byGeometry.get(SitePlan.geometryKey(feature)); }
   /** May return a transition owner outside that owner's original mask. */
   public SitePlan ownerAt(int x, int z) {
      Candidate c = columns.get(new FaceCell(face.index(), x, z)); return c == null ? null : c.plan();
   }
   public int surfaceY(int x, int z, int naturalY) {
      Candidate c = columns.get(new FaceCell(face.index(), x, z)); return c == null ? naturalY : c.targetY();
   }
   public List<FaceCell> cells() { return cells; }
   public int cellCost() { return cellCost; }
   /** Validate the complete immutable component, not only a requesting chunk. */
   public void requireVerticalRange(int minY, int maxYExclusive) {
      if (minY >= maxYExclusive) throw new IllegalArgumentException("empty site vertical range");
      if (!columns.isEmpty() && (minimumPlannedY <= minY || maximumPlannedY >= maxYExclusive))
         throw new IllegalStateException("whole site needs Y range [" + minimumPlannedY + "," + maximumPlannedY
            + "] but native range is [" + ((long)minY + 1) + "," + ((long)maxYExclusive - 1) + "]");
   }

   /** Grading ownership only; natural green cover is not an earthwork. */
   public SitePlan earthworkOwnerAt(int x, int z) {
      SitePlan owner = ownerAt(x, z);
      return owner != null && owner.flattened() ? owner : null;
   }
   public SitePlan surfaceOwnerAt(int x, int z) {
      Surface surface = surfaces.get(new FaceCell(face.index(), x, z));
      return surface == null ? null : surface.plan();
   }
   public ArnisSiteLayout.Material surfaceAt(int x, int z) {
      Surface surface = surfaces.get(new FaceCell(face.index(), x, z));
      return surface == null ? null : surface.material();
   }
   public boolean markedAt(int x, int z) {
      Surface surface = surfaces.get(new FaceCell(face.index(), x, z));
      return surface != null && surface.marked();
   }
   public List<FaceCell> surfaceCells() { return surfaceCells; }
   public List<Fixture> fixtures() { return fixtures; }
   /** dy is measured from the final composed ground-top, including outside grading. */
   public record Fixture(FaceCell cell, int dy, ArnisSiteLayout.Material material) { }
   private record Surface(SitePlan plan, ArnisSiteLayout.Material material, boolean marked) { }
   private static boolean preferredSurface(Surface a, Surface b) {
      int priority = Integer.compare(priority(a.plan().feature().kind()), priority(b.plan().feature().kind()));
      if (priority != 0) return priority > 0;
      int specificity = Integer.compare(a.plan().cells().size(), b.plan().cells().size());
      if (specificity != 0) return specificity < 0;
      return a.plan().arbitrationKey().compareTo(b.plan().arbitrationKey()) < 0;
   }

   /**
    * Terrain-only earthworks: excavate, fill, then establish soil on changed
    * columns. Specific sport markings/surfaces/fixtures belong to the Layout
    * caller, at the returned surface. All build-height checks precede writes.
    */
   public <T> void render(Writer<T> writer, Palette<T> palette, int minY, int maxYExclusive) {
      Objects.requireNonNull(writer, "writer"); Objects.requireNonNull(palette, "palette");
      if (minY >= maxYExclusive) throw new IllegalArgumentException("empty site build height");
      for (var c : columns.values()) if (c.naturalY() < minY || c.naturalY() >= maxYExclusive
         || c.targetY() < minY || c.targetY() >= maxYExclusive) throw new IllegalArgumentException("whole site exceeds build height");
      for (var cell : cells) {
         Candidate c = columns.get(cell);
         for (int y = c.targetY() + 1; y <= c.naturalY() && c.targetY() < c.naturalY(); y++) writer.set(cell, y, palette.air());
      }
      for (var cell : cells) {
         Candidate c = columns.get(cell);
         for (int y = c.naturalY() + 1; y <= c.targetY() && c.targetY() > c.naturalY(); y++) writer.set(cell, y, palette.fill());
         if (c.targetY() != c.naturalY()) writer.set(cell, c.targetY(), palette.surface());
      }
   }

   @FunctionalInterface public interface Writer<T> { void set(FaceCell cell, int y, T state); }
   public record Palette<T>(T air, T fill, T surface) {
      public Palette { Objects.requireNonNull(air, "air"); Objects.requireNonNull(fill, "fill"); Objects.requireNonNull(surface, "surface"); }
   }
   private record Candidate(SitePlan plan, int targetY, int naturalY, int priority, int outsideDistance) { }
   private static boolean preferred(Candidate a, Candidate b) {
      if (a.priority() != b.priority()) return a.priority() > b.priority();
      if (a.outsideDistance() != b.outsideDistance()) return a.outsideDistance() < b.outsideDistance();
      return a.plan().arbitrationKey().compareTo(b.plan().arbitrationKey()) < 0;
   }
   private static int priority(OsmSiteFeature.Kind kind) {
      return switch (kind) { case PITCH -> 9; case TRACK -> 8; case PLAYGROUND -> 7; case PARKING -> 6; case PEDESTRIAN -> 5;
         case GARDEN -> 4; case PARK -> 3; case GRASS -> 2; case RECREATION -> 1; default -> 0; };
   }
   private static int root(int[] parents, int i) { while (parents[i] != i) { parents[i] = parents[parents[i]]; i = parents[i]; } return i; }
   private static boolean connected(SitePlan.Draft a, SitePlan.Draft b) {
      if (!a.flat || !b.flat || a.failure != SitePlan.Fallback.NONE || b.failure != SitePlan.Fallback.NONE
         || a.mask.length == 0 || b.mask.length == 0) return false;
      var x = a.bounds; var y = b.bounds;
      boolean trackPitch = a.feature.kind() == OsmSiteFeature.Kind.TRACK && b.feature.kind() == OsmSiteFeature.Kind.PITCH
         || b.feature.kind() == OsmSiteFeature.Kind.TRACK && a.feature.kind() == OsmSiteFeature.Kind.PITCH;
      if (trackPitch && (encloses(x, y) && enclosedBy(a, b) || encloses(y, x) && enclosedBy(b, a))) return true;
      if ((long)x.maxX() + 1 < y.minX() || (long)y.maxX() + 1 < x.minX()
         || (long)x.maxZ() + 1 < y.minZ() || (long)y.maxZ() + 1 < x.minZ()) return false;
      SitePlan.Draft smaller = a.cells.size() <= b.cells.size() ? a : b, other = smaller == a ? b : a;
      for (var c : smaller.cells) if (other.contains(c.x(), c.z())) return true;
      return false;
   }
   private static boolean enclosedBy(SitePlan.Draft outer, SitePlan.Draft inner) {
      for (var c : inner.cells) {
         int i = outer.index(c.x(), c.z());
         if (i < 0 || !outer.enclosed[i]) return false;
      }
      return !inner.cells.isEmpty();
   }
   private static boolean encloses(SitePlan.Bounds a, SitePlan.Bounds b) {
      return a.minX() <= b.minX() && a.maxX() >= b.maxX() && a.minZ() <= b.minZ() && a.maxZ() >= b.maxZ();
   }

   /**
    * Explicit generator/world-owned LRU. The caller's immutable value epoch must
    * cover DEM, water, protection masks and source coverage. A cache hit does no
    * terrain/protection sampling. Never use a per-chunk sampler's object identity
    * as the epoch, and never keep this cache in a static cross-world field.
    */
   public static final class Cache {
      private final int maxEntries, maxCells;
      private final Map<Key, CubeNetSiteOverlay> entries = new LinkedHashMap<>(16, 0.75F, true);
      private long retainedCells, generation;
      public Cache() { this(16, 1_048_576); }
      public Cache(int maxEntries, int maxCells) {
         if (maxEntries < 1 || maxCells < 1) throw new IllegalArgumentException("invalid site cache limits");
         this.maxEntries = Math.min(64, maxEntries); this.maxCells = Math.min(4_194_304, maxCells);
      }
      public CubeNetSiteOverlay plan(Object contextEpoch, List<OsmSiteFeature> features, SphereWorldModel model,
         CubeNetLayout layout, CubeNetLayout.Face face, SitePlan.Terrain terrain, SitePlan.Protection protection,
         double scale, long seed) {
         return plan(contextEpoch, features, model, layout, face, terrain, protection, scale, seed, SitePlan.Settings.defaults(), List.of());
      }
      public CubeNetSiteOverlay plan(Object contextEpoch, List<OsmSiteFeature> features, SphereWorldModel model,
         CubeNetLayout layout, CubeNetLayout.Face face, SitePlan.Terrain terrain, SitePlan.Protection protection,
         double scale, long seed, SitePlan.Settings settings, List<SitePlan.Anchor> anchors) {
         Objects.requireNonNull(contextEpoch, "contextEpoch");
         if (!(scale > 0) || !Double.isFinite(scale) || model.config().faceBlocks() != layout.faceSize()) {
            throw new IllegalArgumentException("invalid cached site scale or model/layout mismatch");
         }
         List<String> geometry = features.stream().map(SitePlan::geometryKey).distinct().sorted().toList();
         List<SitePlan.Anchor> ties = anchors.stream().distinct().sorted(Comparator.comparingInt(SitePlan.Anchor::faceX)
            .thenComparingInt(SitePlan.Anchor::faceZ).thenComparingInt(SitePlan.Anchor::surfaceY)).toList();
         Key key = new Key(contextEpoch, geometry, model.mappingId(), layout.faceSize(), face, scale, seed, settings, ties);
         long revision;
         synchronized (this) {
            CubeNetSiteOverlay cached = entries.get(key); if (cached != null) return cached;
            revision = generation;
         }
         CubeNetSiteOverlay created = CubeNetSiteOverlay.plan(features, model, layout, face, terrain, protection, scale, seed, settings, ties);
         if (created.cellCost() > maxCells) return created;
         synchronized (this) {
            if (revision != generation) return created;
            CubeNetSiteOverlay existing = entries.get(key); if (existing != null) return existing;
            entries.put(key, created); retainedCells += created.cellCost();
            while (entries.size() > maxEntries || retainedCells > maxCells) {
               var first = entries.keySet().iterator().next(); retainedCells -= entries.remove(first).cellCost();
            }
         }
         return created;
      }
      public synchronized int size() { return entries.size(); }
      public synchronized long retainedCells() { return retainedCells; }
      public synchronized void clear() { generation++; entries.clear(); retainedCells = 0; }
      private record Key(Object epoch, List<String> geometry, String mapping, int size, CubeNetLayout.Face face,
         double scale, long seed, SitePlan.Settings settings, List<SitePlan.Anchor> anchors) { }
   }
}
