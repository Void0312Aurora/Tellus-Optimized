package com.yucareux.tellus.worldgen.global;

import com.yucareux.tellus.cache.TellusCacheDomain;
import com.yucareux.tellus.cache.TellusCacheRegistry;
import com.yucareux.tellus.world.data.osm.RoadClass;
import com.yucareux.tellus.world.data.osm.RoadFeature;
import com.yucareux.tellus.world.data.osm.RoadMode;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CubeNetRoadProfileCacheTest {
   private static final TellusCacheDomain[] RELATED = {
      TellusCacheDomain.OSM, TellusCacheDomain.TERRAIN,
      TellusCacheDomain.NORMALIZED_TERRAIN, TellusCacheDomain.PRELOADED_TERRAIN,
      TellusCacheDomain.OPENWATERS, TellusCacheDomain.LAND_COVER
   };
   private static final TellusCacheDomain[] UNRELATED = {
      TellusCacheDomain.CANOPY_HEIGHT, TellusCacheDomain.KOPPEN,
      TellusCacheDomain.OISST, TellusCacheDomain.GEOLOGY
   };
   private static final SphereWorldModel MODEL = SphereWorldModel.forWorldScale(1000.0);
   private static final CubeNetLayout LAYOUT = CubeNetLayout.standard(MODEL.config().faceBlocks());
   private static final CubeNetRoadProfile FIRST = profile(1);
   private static final CubeNetRoadProfile SECOND = profile(2);
   private static final CubeNetRoadProfile THIRD = profile(3);

   @Test
   void repeatedHitBuildsOnceAndReturnsTheSamePlan() {
      var cache = new CubeNetRoadProfileCache(2);
      var generation = cache.generation();
      AtomicInteger builds = new AtomicInteger();
      assertSame(FIRST, cache.getOrCreate("road", generation, () -> { builds.incrementAndGet(); return FIRST; }));
      assertSame(FIRST, cache.getOrCreate("road", generation, () -> { builds.incrementAndGet(); return SECOND; }));
      assertEquals(1, builds.get());
      cache.requireCurrent(generation);
   }

   @Test
   void generationContainsAllSixRegistryCounters() {
      var cache = new CubeNetRoadProfileCache(2);
      var generation = cache.generation();
      assertEquals(TellusCacheRegistry.generation(TellusCacheDomain.OSM), generation.osm());
      assertEquals(TellusCacheRegistry.generation(TellusCacheDomain.TERRAIN), generation.terrain());
      assertEquals(TellusCacheRegistry.generation(TellusCacheDomain.NORMALIZED_TERRAIN), generation.normalizedTerrain());
      assertEquals(TellusCacheRegistry.generation(TellusCacheDomain.PRELOADED_TERRAIN), generation.preloadedTerrain());
      assertEquals(TellusCacheRegistry.generation(TellusCacheDomain.OPENWATERS), generation.openwaters());
      assertEquals(TellusCacheRegistry.generation(TellusCacheDomain.LAND_COVER), generation.landCover());
   }

   @Test
   void lruEvictsTheLeastRecentlyAccessedEntry() {
      var cache = new CubeNetRoadProfileCache(2);
      var generation = cache.generation();
      cache.getOrCreate("first", generation, () -> FIRST);
      cache.getOrCreate("second", generation, () -> SECOND);
      assertSame(FIRST, cache.getOrCreate("first", generation, () -> { throw new AssertionError("cached"); }));
      cache.getOrCreate("third", generation, () -> THIRD);
      assertSame(FIRST, cache.getOrCreate("first", generation, () -> { throw new AssertionError("recent hit must survive"); }));
      assertSame(THIRD, cache.getOrCreate("second", generation, () -> THIRD), "least-recent second entry was evicted");
   }

   @Test
   void capacityIsClampedTo2048AndRejectsNonpositiveLimits() {
      assertThrows(IllegalArgumentException.class, () -> new CubeNetRoadProfileCache(0));
      assertThrows(IllegalArgumentException.class, () -> new CubeNetRoadProfileCache(-1));
      var cache = new CubeNetRoadProfileCache(Integer.MAX_VALUE);
      var generation = cache.generation();
      for (int i = 0; i <= CubeNetRoadProfileCache.MAX_ENTRIES; i++) {
         cache.getOrCreate("road-" + i, generation, () -> FIRST);
      }
      assertSame(SECOND, cache.getOrCreate("road-0", generation, () -> SECOND), "hard maximum must evict entry zero");
   }

   @Test
   void everyRelatedDomainClearRejectsOldHitsAndBuildsFreshPlans() {
      for (TellusCacheDomain domain : RELATED) {
         var cache = new CubeNetRoadProfileCache(2);
         var old = cache.generation();
         cache.getOrCreate("road", old, () -> FIRST);
         TellusCacheRegistry.clear(domain);
         var current = cache.generation();
         assertNotEquals(old, current, domain.name());
         assertThrows(CubeNetRoadUnavailableException.class, () -> cache.requireCurrent(old), domain.name());
         assertThrows(CubeNetRoadUnavailableException.class,
            () -> cache.getOrCreate("road", old, () -> { throw new AssertionError("stale hit must not call factory"); }));
         assertSame(SECOND, cache.getOrCreate("road", current, () -> SECOND), domain.name());
      }
   }

   @Test
   void unrelatedDomainClearsPreserveTheEpochAndCachedPlan() {
      var cache = new CubeNetRoadProfileCache(2);
      var generation = cache.generation();
      cache.getOrCreate("road", generation, () -> FIRST);
      for (TellusCacheDomain domain : UNRELATED) {
         assertFalse(cache.matchesCacheDomain(domain));
         TellusCacheRegistry.clear(domain);
         assertEquals(generation, cache.generation(), domain.name());
         assertSame(FIRST, cache.getOrCreate("road", generation,
            () -> { throw new AssertionError("unrelated clear must preserve cached profile"); }));
      }
   }

   @Test
   void explicitHandleClearEagerlyDropsEntriesEvenWhenEpochIsUnchanged() {
      var cache = new CubeNetRoadProfileCache(2);
      var generation = cache.generation();
      cache.getOrCreate("road", generation, () -> FIRST);
      cache.clearCache();
      assertEquals(generation, cache.generation());
      assertSame(SECOND, cache.getOrCreate("road", generation, () -> SECOND));
      assertEquals(TellusCacheDomain.OSM, cache.cacheDomain());
      for (TellusCacheDomain domain : RELATED) assertTrue(cache.matchesCacheDomain(domain));
      assertFalse(cache.matchesCacheDomain(null));
      for (TellusCacheDomain domain : UNRELATED) assertFalse(cache.matchesCacheDomain(domain));
   }

   @Test
   void clearAllRejectsTheOldBatchAndDropsCachedProfiles() {
      var cache = new CubeNetRoadProfileCache(2);
      var generation = cache.generation();
      cache.getOrCreate("road", generation, () -> FIRST);
      TellusCacheRegistry.clearAll();
      assertThrows(CubeNetRoadUnavailableException.class, () -> cache.requireCurrent(generation));
      assertSame(SECOND, cache.getOrCreate("road", cache.generation(), () -> SECOND));
   }

   @Test
   void staleMissIsRejectedBeforeInvokingTheFactory() {
      var cache = new CubeNetRoadProfileCache(2);
      var generation = cache.generation();
      TellusCacheRegistry.clear(TellusCacheDomain.OSM);
      AtomicInteger builds = new AtomicInteger();
      assertThrows(CubeNetRoadUnavailableException.class,
         () -> cache.getOrCreate("missing", generation, () -> { builds.incrementAndGet(); return FIRST; }));
      assertEquals(0, builds.get());
   }

   @Test
   void everyRelatedClearDuringBuildRejectsTheResultInsteadOfCachingIt() {
      for (TellusCacheDomain domain : RELATED) {
         var cache = new CubeNetRoadProfileCache(2);
         var generation = cache.generation();
         AtomicInteger builds = new AtomicInteger();
         assertThrows(CubeNetRoadUnavailableException.class, () -> cache.getOrCreate("road", generation, () -> {
            builds.incrementAndGet();
            TellusCacheRegistry.clear(domain);
            return FIRST;
         }));
         assertSame(SECOND, cache.getOrCreate("road", cache.generation(), () -> { builds.incrementAndGet(); return SECOND; }));
         assertEquals(2, builds.get(), domain.name());
      }
   }

   @Test
   void registryClearCanFinishWhileAFactoryIsBlockedOnAnotherThread() throws Exception {
      var cache = new CubeNetRoadProfileCache(2);
      var generation = cache.generation();
      CountDownLatch started = new CountDownLatch(1), release = new CountDownLatch(1);
      ExecutorService workers = Executors.newFixedThreadPool(2);
      try {
         Future<CubeNetRoadProfile> building = workers.submit(() -> cache.getOrCreate("road", generation, () -> {
            started.countDown();
            await(release);
            return FIRST;
         }));
         assertTrue(started.await(5, TimeUnit.SECONDS));
         Future<?> clearing = workers.submit(() -> TellusCacheRegistry.clear(TellusCacheDomain.TERRAIN));
         clearing.get(5, TimeUnit.SECONDS);
         release.countDown();
         ExecutionException failure = assertThrows(ExecutionException.class, () -> building.get(5, TimeUnit.SECONDS));
         assertTrue(failure.getCause() instanceof CubeNetRoadUnavailableException);
         assertSame(SECOND, cache.getOrCreate("road", cache.generation(), () -> SECOND));
      } finally {
         release.countDown();
         workers.shutdownNow();
         assertTrue(workers.awaitTermination(5, TimeUnit.SECONDS));
      }
   }

   @Test
   void concurrentBuildersReturnTheSamePublishedWinner() throws Exception {
      var cache = new CubeNetRoadProfileCache(2);
      var generation = cache.generation();
      CountDownLatch started = new CountDownLatch(2), release = new CountDownLatch(1);
      ExecutorService workers = Executors.newFixedThreadPool(2);
      try {
         Future<CubeNetRoadProfile> first = workers.submit(() -> cache.getOrCreate("road", generation, () -> {
            started.countDown(); await(release); return FIRST;
         }));
         Future<CubeNetRoadProfile> second = workers.submit(() -> cache.getOrCreate("road", generation, () -> {
            started.countDown(); await(release); return SECOND;
         }));
         assertTrue(started.await(5, TimeUnit.SECONDS));
         release.countDown();
         CubeNetRoadProfile winner = first.get(5, TimeUnit.SECONDS);
         assertSame(winner, second.get(5, TimeUnit.SECONDS));
         assertSame(winner, cache.getOrCreate("road", generation, () -> { throw new AssertionError("winner is cached"); }));
      } finally {
         release.countDown();
         workers.shutdownNow();
         assertTrue(workers.awaitTermination(5, TimeUnit.SECONDS));
      }
   }

   @Test
   void failedOrMissingFactoryResultsNeverPoisonTheCache() {
      var cache = new CubeNetRoadProfileCache(2);
      var generation = cache.generation();
      var unavailable = new CubeNetRoadUnavailableException("Endpoint roads are not ready");
      assertSame(unavailable, assertThrows(CubeNetRoadUnavailableException.class,
         () -> cache.getOrCreate("road", generation, () -> { throw unavailable; })));
      var failure = new IllegalStateException("DEM sampling failed");
      assertSame(failure, assertThrows(IllegalStateException.class,
         () -> cache.getOrCreate("road", generation, () -> { throw failure; })));
      assertThrows(CubeNetRoadUnavailableException.class, () -> cache.getOrCreate("road", generation, () -> null));
      assertSame(FIRST, cache.getOrCreate("road", generation, () -> FIRST));
   }

   @Test
   void generationChangeDuringFactoryFailureRetainsTheCause() {
      var cache = new CubeNetRoadProfileCache(2);
      var generation = cache.generation();
      var cause = new IllegalStateException("DEM disappeared");
      CubeNetRoadUnavailableException failure = assertThrows(CubeNetRoadUnavailableException.class,
         () -> cache.getOrCreate("road", generation, () -> {
            TellusCacheRegistry.clear(TellusCacheDomain.NORMALIZED_TERRAIN);
            throw cause;
         }));
      assertSame(cause, failure.getCause());
      assertSame(SECOND, cache.getOrCreate("road", cache.generation(), () -> SECOND));
   }

   @Test
   void finalBatchEpochCheckRejectsAnOverlayPreparedEntirelyFromHits() {
      var cache = new CubeNetRoadProfileCache(2);
      var batch = cache.generation();
      cache.getOrCreate("first", batch, () -> FIRST);
      cache.getOrCreate("second", batch, () -> SECOND);
      assertSame(FIRST, cache.getOrCreate("first", batch, () -> { throw new AssertionError("hit expected"); }));
      assertSame(SECOND, cache.getOrCreate("second", batch, () -> { throw new AssertionError("hit expected"); }));
      cache.requireCurrent(batch);
      TellusCacheRegistry.clear(TellusCacheDomain.PRELOADED_TERRAIN);
      assertThrows(CubeNetRoadUnavailableException.class, () -> cache.requireCurrent(batch));
   }

   private static void await(CountDownLatch latch) {
      try {
         if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("test factory was not released");
      } catch (InterruptedException interrupted) {
         Thread.currentThread().interrupt();
         throw new AssertionError("test factory interrupted", interrupted);
      }
   }

   private static CubeNetRoadProfile profile(long id) {
      RoadFeature road = new RoadFeature(id, RoadClass.NORMAL, RoadMode.NORMAL, 0, "residential",
         new double[]{0.0, 0.001}, new double[]{0.0, 0.0});
      return CubeNetRoadProfile.create(MODEL, LAYOUT, road, 1000.0,
         (face, x, z) -> 64, (latitude, longitude) -> List.of());
   }
}
