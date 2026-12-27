package com.yucareux.tellus.worldgen.site;

import com.yucareux.tellus.world.data.geo.GeodeticBounds;
import com.yucareux.tellus.world.data.osm.OsmQueryMode;
import com.yucareux.tellus.world.data.osm.OsmSiteFeature;
import com.yucareux.tellus.world.data.osm.TellusOsmSiteSource;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import com.yucareux.tellus.worldgen.global.SphereWorldModel.SphereChunkAddress;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Generator-owned canonical site components. Chunk envelopes only discover
 * candidates: every component is prepared again from a complete feature-owned
 * interaction window before it can choose terrain or materials. The factory
 * must read immutable natural terrain/protection, never this runtime's output.
 * Native writers own epoch checks and final chunk-coordinate ownership.
 */
public final class CubeNetSiteRuntime {
   private final TellusOsmSiteSource source;
   private final SphereWorldModel model;
   private final CubeNetLayout layout;
   private final double worldScale;
   private final long seed;
   private final SitePlan.Settings settings;
   private final InputsFactory factory;
   private final CubeNetSitePreparation.Limits limits;
   private final int maxEntries, maxCells;
   private final Map<ComponentKey, Component> cache = new LinkedHashMap<>(16, .75F, true);
   private final Map<Alias, ComponentKey> aliases = new HashMap<>();
   private final ConcurrentHashMap<SphereChunkAddress, Region> chunkRegions = new ConcurrentHashMap<>();
   private static final int MAX_CHUNK_REGIONS = 4096;
   private long retainedCells, cacheHits, componentsPrepared, failures;

   @FunctionalInterface
   public interface InputsFactory {
      Inputs prepare(CubeNetLayout.Face face, List<OsmSiteFeature> features, List<GeodeticBounds> coverageBounds);
   }

   public record Inputs(SitePlan.Terrain terrain, SitePlan.Protection protection, List<SitePlan.Anchor> anchors) {
      public Inputs {
         Objects.requireNonNull(terrain, "terrain"); Objects.requireNonNull(protection, "protection");
         anchors = List.copyOf(anchors);
      }
   }

   public CubeNetSiteRuntime(TellusOsmSiteSource source, SphereWorldModel model, CubeNetLayout layout,
      double worldScale, long seed, SitePlan.Settings settings, InputsFactory factory) {
      this(source, model, layout, worldScale, seed, settings, factory, CubeNetSitePreparation.Limits.defaults(),
         64, 2_097_152);
   }

   public CubeNetSiteRuntime(TellusOsmSiteSource source, SphereWorldModel model, CubeNetLayout layout,
      double worldScale, long seed, SitePlan.Settings settings, InputsFactory factory,
      CubeNetSitePreparation.Limits limits, int maxEntries, int maxCells) {
      this.source = Objects.requireNonNull(source, "source");
      this.model = Objects.requireNonNull(model, "model"); this.layout = Objects.requireNonNull(layout, "layout");
      this.settings = Objects.requireNonNull(settings, "settings"); this.factory = Objects.requireNonNull(factory, "factory");
      Objects.requireNonNull(limits, "limits");
      if (!(worldScale > 0) || !Double.isFinite(worldScale) || model.config().faceBlocks() != layout.faceSize()
         || Double.compare(model.config().worldScale(), worldScale) != 0 || maxEntries < 1 || maxEntries > 256 || maxCells < 1) {
         throw new IllegalArgumentException("invalid canonical site runtime configuration");
      }
      this.worldScale = worldScale; this.seed = seed; this.maxEntries = maxEntries; this.maxCells = maxCells;
      // The same bounded local-derivative allowance as spherical feature queries:
      // use two nominal metres per native cell, plus a cell for raster adjacency.
      double requiredMargin = Math.max(settings.transitionWidth() * worldScale,
         (settings.transitionWidth() + 1.0) * 2 * model.nominalBlockScaleMeters());
      this.limits = new CubeNetSitePreparation.Limits(Math.max(limits.marginMeters(), requiredMargin),
         limits.maxFeatures(), limits.maxQueryAreaSquareMeters(), limits.maxQueries());
   }

   public CubeNetSitePreparation.Limits limits() { return limits; }

   /** Lock-free chunk-region fast path; serialized preparation prevents duplicate in-flight construction. */
   public Region regionForChunk(SphereChunkAddress address) {
      Objects.requireNonNull(address, "address");
      Region cached = chunkRegions.get(address);
      if (cached != null) return cached;
      return computeRegionForChunk(address);
   }

   private synchronized Region computeRegionForChunk(SphereChunkAddress address) {
      Region cached = chunkRegions.get(address);
      if (cached != null) return cached;
      model.chartForChunk(address); // validates face and physical chunk extent
      CubeNetLayout.Face face = CubeNetLayout.Face.of(address.face());
      if (!source.enabled()) return new Region(face, List.of());
      GeodeticBounds seedBounds = GeodeticBounds.around(model.exactSurfacePoint(address),
         32 * model.nominalBlockScaleMeters() + limits.marginMeters());
      if (seedBounds.west() > seedBounds.east() || seedBounds.east() - seedBounds.west() > 180
         || seedBounds.south() <= -90 || seedBounds.north() >= 90) {
         throw unavailable("UNSUPPORTED_BOUNDS", "chunk discovery crosses the antimeridian or reaches a pole");
      }
      var query = source.sitesForGeoAreaCandidatesWithStatus(seedBounds, OsmQueryMode.NON_BLOCKING);
      if (query.status() == TellusOsmSiteSource.QueryStatus.INCOMPLETE) {
         throw unavailable("INCOMPLETE_COVERAGE", "chunk discovery has incomplete selected-tag source coverage");
      }
      Map<ComponentKey, Component> selected = new LinkedHashMap<>();
      boolean allRetained = true;
      for (OsmSiteFeature candidate : query.features()) {
         Component component = componentFor(face, candidate);
         selected.putIfAbsent(component.key(), component);
         if (!cache.containsKey(component.key())) allRetained = false;
      }
      Region region = new Region(face, selected.values().stream().map(Component::overlay).toList());
      if (allRetained) {
         if (chunkRegions.size() >= MAX_CHUNK_REGIONS) chunkRegions.clear();
         chunkRegions.put(address, region);
      }
      return region;
   }

   public Region regionForCell(int face, int u, int v) {
      CubeNetLayout.Face.of(face);
      if (u < 0 || v < 0 || u >= layout.faceSize() || v >= layout.faceSize()) {
         throw new IllegalArgumentException("site cell is outside its canonical physical face");
      }
      return regionForChunk(new SphereChunkAddress(face, Math.floorDiv(u, 16), Math.floorDiv(v, 16)));
   }

   private Component componentFor(CubeNetLayout.Face face, OsmSiteFeature candidate) {
      Alias alias = new Alias(face, SitePlan.geometryKey(candidate));
      ComponentKey known = aliases.get(alias);
      Component cached = known == null ? null : cache.get(known);
      if (cached != null) { cacheHits++; return cached; }
      GeodeticBounds canonicalSeed = CubeNetSitePreparation.interactionBounds(candidate, limits);
      if (canonicalSeed == null) throw unavailable("UNSUPPORTED_BOUNDS", "whole feature interaction bounds are unsupported: " + candidate.id());
      var snapshot = CubeNetSitePreparation.prepareCandidates(source, canonicalSeed, limits);
      if (!snapshot.readyForPlanning()) {
         // A discovered candidate cannot legitimately disappear into covered-empty.
         throw unavailable(snapshot.status().name(), candidate.id() + ": " + snapshot.reason());
      }
      List<OsmSiteFeature> features = snapshot.features().stream().sorted(Comparator.comparing(SitePlan::geometryKey)).toList();
      ComponentKey key = new ComponentKey(snapshot.sourceRevision(), model.mappingId(), layout.faceSize(), face,
         worldScale, seed, settings, features.stream().map(SitePlan::geometryKey).toList());
      cached = cache.get(key);
      if (cached != null) { cacheHits++; attachAliases(cached); return cached; }
      Inputs inputs = Objects.requireNonNull(factory.prepare(face, features, snapshot.coverageBounds()), "site inputs");
      CubeNetSiteOverlay overlay = CubeNetSiteOverlay.plan(features, model, layout, face, inputs.terrain(),
         inputs.protection(), worldScale, seed, settings, inputs.anchors());
      for (SitePlan plan : overlay.plans()) {
         switch (plan.fallback()) {
            case CROSS_FACE, AREA_LIMIT, MISSING_ELEVATION -> throw unavailable(plan.fallback().name(),
               plan.feature().id() + ": " + plan.reason());
            default -> { /* Intentional layout/earthworks fallbacks remain visible in Region.diagnostics(). */ }
         }
      }
      componentsPrepared++;
      Component created = new Component(key, overlay);
      if (overlay.cellCost() <= maxCells) {
         cache.put(key, created); retainedCells += overlay.cellCost(); attachAliases(created);
         while (cache.size() > maxEntries || retainedCells > maxCells) {
            ComponentKey first = cache.keySet().iterator().next();
            Component removed = cache.remove(first); retainedCells -= removed.overlay().cellCost();
            aliases.entrySet().removeIf(e -> e.getValue().equals(first));
            chunkRegions.clear();
         }
      }
      return created;
   }

   private void attachAliases(Component component) {
      for (String geometry : component.key().geometry()) aliases.put(new Alias(component.key().face(), geometry), component.key());
   }

   private SiteUnavailableException unavailable(String code, String reason) {
      failures++;
      return new SiteUnavailableException(code, source.revision(), reason);
   }

   public synchronized void clear() { cache.clear(); aliases.clear(); chunkRegions.clear(); retainedCells = 0; }
   public synchronized int cachedComponents() { return cache.size(); }
   public synchronized long cachedCells() { return retainedCells; }
   public synchronized Map<String, Long> statistics() {
      return Map.of("cacheHits", cacheHits, "componentsPrepared", componentsPrepared, "failures", failures,
         "cachedComponents", (long)cache.size(), "cachedCells", retainedCells);
   }

   private record Alias(CubeNetLayout.Face face, String geometry) { }
   private record ComponentKey(String revision, String mapping, int faceSize, CubeNetLayout.Face face,
      double worldScale, long seed, SitePlan.Settings settings, List<String> geometry) { }
   private record Component(ComponentKey key, CubeNetSiteOverlay overlay) { }

   public static final class SiteUnavailableException extends IllegalStateException {
      private final String code, sourceRevision;
      private SiteUnavailableException(String code, String sourceRevision, String reason) {
         super(code + " [source=" + sourceRevision + "]: " + reason);
         this.code = code; this.sourceRevision = sourceRevision;
      }
      public String code() { return code; }
      public String sourceRevision() { return sourceRevision; }
   }

   /** Immutable composed model; all material/fixture choices come from Overlay arbitration. */
   public static final class Region {
      private final CubeNetLayout.Face face;
      private final List<CubeNetSiteOverlay> overlays;
      private final Map<Long, List<CubeNetSiteOverlay.Fixture>> fixtures;
      private Region(CubeNetLayout.Face face, List<CubeNetSiteOverlay> overlays) {
         this.face = face; this.overlays = List.copyOf(overlays);
         Map<Long, List<CubeNetSiteOverlay.Fixture>> fixtures = new HashMap<>();
         for (var overlay : overlays) for (var fixture : overlay.fixtures()) {
            if (fixture.cell().face() != face.index()) throw new IllegalArgumentException("foreign-face site fixture");
            fixtures.computeIfAbsent(pack(fixture.cell().x(), fixture.cell().z()), ignored -> new ArrayList<>()).add(fixture);
         }
         fixtures.replaceAll((cell, values) -> List.copyOf(values));
         this.fixtures = java.util.Collections.unmodifiableMap(fixtures);
      }
      public List<CubeNetSiteOverlay> overlays() { return overlays; }
      public void requireVerticalRange(int minY, int maxYExclusive) {
         if (minY >= maxYExclusive) throw new IllegalArgumentException("empty site vertical range");
         for (var overlay : overlays) overlay.requireVerticalRange(minY, maxYExclusive);
      }
      public boolean hasEarthworkAt(int u, int v) {
         for (var overlay : overlays) if (overlay.earthworkOwnerAt(u, v) != null) return true;
         return false;
      }
      public int groundYAt(int u, int v, int naturalY) {
         CubeNetSiteOverlay owner = null;
         for (var overlay : overlays) if (overlay.earthworkOwnerAt(u, v) != null) {
            if (owner != null && owner != overlay) throw conflict("multiple canonical grading components", u, v);
            owner = overlay;
         }
         return owner == null ? naturalY : owner.surfaceY(u, v, naturalY);
      }
      public ArnisSiteLayout.Material surfaceAt(int u, int v) {
         ArnisSiteLayout.Material material = null;
         for (var overlay : overlays) {
            var candidate = overlay.surfaceAt(u, v);
            if (candidate == null) continue;
            if (material != null) throw conflict("multiple canonical material components", u, v);
            material = candidate;
         }
         return material;
      }
      public boolean excludesVegetation(int u, int v) {
         for (var overlay : overlays) {
            SitePlan owner = overlay.surfaceOwnerAt(u, v);
            if (owner == null) continue;
            if (switch (owner.feature().kind()) {
               case PITCH, TRACK, PARKING, PEDESTRIAN, PLAYGROUND -> true;
               default -> false;
            }) return true;
         }
         return false;
      }
      public List<CubeNetSiteOverlay.Fixture> fixturesAt(int u, int v) { return fixtures.getOrDefault(pack(u, v), List.of()); }
      public List<String> diagnostics() {
         return overlays.stream().flatMap(o -> o.plans().stream()).filter(p -> p.fallback() != SitePlan.Fallback.NONE)
            .map(p -> p.feature().id() + ":" + p.fallback() + ":" + p.reason()).toList();
      }
      private SiteUnavailableException conflict(String reason, int u, int v) {
         return new SiteUnavailableException("COMPONENT_OVERLAP", "region", reason + " at " + face + "/" + u + "/" + v);
      }
      private static long pack(int x, int z) { return (long)x << 32 ^ (z & 0xffffffffL); }
   }
}
