package com.yucareux.tellus.worldgen.global;

import com.yucareux.tellus.cache.TellusCacheDomain;
import com.yucareux.tellus.cache.TellusCacheHandle;
import com.yucareux.tellus.cache.TellusCacheRegistry;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Bounded, thread-safe LRU for road plans and their six source generations.
 *
 * <p>The generator should retain this cache strongly: TellusCacheRegistry keeps
 * weak handle references. Related registry clears eagerly release all entries;
 * generation checks also reject stale hits and plans built across a clear. The
 * factory executes outside the cache monitor, so source loading or a registry
 * clear never waits behind an entire road-plan build. Concurrent builders may
 * duplicate work, but only a current plan is published.</p>
 *
 * <p>Capture one generation for the complete road overlay batch. Pass it to every
 * getOrCreate, then call requireCurrent immediately before committing blocks.
 * A failed check means that batch's geometry must not be committed; this class
 * neither writes blocks nor schedules an automatic retry. The final check is a
 * validation point, not a lock against future registry changes during writes.</p>
 */
public final class CubeNetRoadProfileCache implements TellusCacheHandle {
   public static final int MAX_ENTRIES = 2048;

   /**
    * Immutable epoch for OSM and the authoritative effective terrain pipeline,
    * including open-water bathymetry and land-cover-dependent hydrology/coasts.
    */
   public record Generation(long osm, long terrain, long normalizedTerrain, long preloadedTerrain,
      long openwaters, long landCover) { }

   private record Entry(Generation generation, CubeNetRoadProfile profile) { }

   private final int maxEntries;
   private final Map<String, Entry> entries = new LinkedHashMap<>(16, 0.75F, true);

   public CubeNetRoadProfileCache(int maxEntries) {
      if (maxEntries < 1) throw new IllegalArgumentException("maxEntries must be positive");
      this.maxEntries = Math.min(MAX_ENTRIES, maxEntries);
      TellusCacheRegistry.register(this);
   }

   /** Captures the source epoch to use for every plan in one overlay batch. */
   public Generation generation() {
      Generation captured = currentGeneration();
      requireCurrent(captured);
      return captured;
   }

   /**
    * Returns a current cached plan or builds one without holding the LRU lock.
    * A thrown factory exception or a source-generation change publishes no plan.
    */
   public CubeNetRoadProfile getOrCreate(String key, Generation expected, Supplier<CubeNetRoadProfile> factory) {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(expected, "expected");
      Objects.requireNonNull(factory, "factory");
      requireCurrent(expected);
      synchronized (this.entries) {
         requireCurrent(expected);
         Entry cached = this.entries.get(key);
         if (cached != null && cached.generation().equals(expected)) {
            requireCurrent(expected);
            return cached.profile();
         }
         if (cached != null) this.entries.remove(key);
      }

      requireCurrent(expected);
      CubeNetRoadProfile built;
      try {
         built = factory.get();
      } catch (RuntimeException failure) {
         Generation current = currentGeneration();
         if (!current.equals(expected)) throw changed(expected, current, failure);
         throw failure;
      }
      requireCurrent(expected);
      if (built == null) {
         throw new CubeNetRoadUnavailableException("Road profile builder returned no plan; road geometry must not be committed");
      }
      synchronized (this.entries) {
         requireCurrent(expected);
         Entry winner = this.entries.get(key);
         if (winner != null && winner.generation().equals(expected)) {
            requireCurrent(expected);
            return winner.profile();
         }
         Entry published = new Entry(expected, built);
         this.entries.put(key, published);
         while (this.entries.size() > this.maxEntries) {
            this.entries.remove(this.entries.keySet().iterator().next());
         }
         // A registry clear advances its epoch before acquiring this monitor.
         // Check again after put, removing our publication if that race occurred.
         try {
            requireCurrent(expected);
         } catch (CubeNetRoadUnavailableException changed) {
            if (this.entries.get(key) == published) this.entries.remove(key);
            throw changed;
         }
         return built;
      }
   }

   /** Rejects a stale batch even when all of its individual plans were hits. */
   public void requireCurrent(Generation expected) {
      Objects.requireNonNull(expected, "expected");
      Generation current = currentGeneration();
      if (!current.equals(expected)) throw changed(expected, current, null);
   }

   @Override
   public TellusCacheDomain cacheDomain() {
      return TellusCacheDomain.OSM;
   }

   @Override
   public boolean matchesCacheDomain(TellusCacheDomain domain) {
      return domain == TellusCacheDomain.OSM || domain == TellusCacheDomain.TERRAIN
         || domain == TellusCacheDomain.NORMALIZED_TERRAIN || domain == TellusCacheDomain.PRELOADED_TERRAIN
         || domain == TellusCacheDomain.OPENWATERS || domain == TellusCacheDomain.LAND_COVER;
   }

   @Override
   public void clearCache() {
      synchronized (this.entries) {
         this.entries.clear();
      }
   }

   private static Generation currentGeneration() {
      return new Generation(TellusCacheRegistry.generation(TellusCacheDomain.OSM),
         TellusCacheRegistry.generation(TellusCacheDomain.TERRAIN),
         TellusCacheRegistry.generation(TellusCacheDomain.NORMALIZED_TERRAIN),
         TellusCacheRegistry.generation(TellusCacheDomain.PRELOADED_TERRAIN),
         TellusCacheRegistry.generation(TellusCacheDomain.OPENWATERS),
         TellusCacheRegistry.generation(TellusCacheDomain.LAND_COVER));
   }

   private static CubeNetRoadUnavailableException changed(Generation expected, Generation current, Throwable cause) {
      return new CubeNetRoadUnavailableException("Road input generations changed from " + expected + " to " + current
         + "; road geometry must not be committed", cause);
   }
}
