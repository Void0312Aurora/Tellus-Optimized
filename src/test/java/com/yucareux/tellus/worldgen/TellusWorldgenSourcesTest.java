package com.yucareux.tellus.worldgen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class TellusWorldgenSourcesTest {
   @org.junit.jupiter.api.io.TempDir static java.nio.file.Path directory;
   private static String previousGameDir;
   private static String previousConfigDir;

   @org.junit.jupiter.api.BeforeAll static void configurePlatform() {
      previousGameDir = System.getProperty("tellus.gameDir");
      previousConfigDir = System.getProperty("tellus.configDir");
      System.setProperty("tellus.gameDir", directory.toString());
      System.setProperty("tellus.configDir", directory.resolve("config").toString());
      net.minecraft.SharedConstants.tryDetectVersion();
      net.minecraft.server.Bootstrap.bootStrap();
   }

   @org.junit.jupiter.api.AfterAll static void restorePlatform() {
      if (previousGameDir == null) System.clearProperty("tellus.gameDir");
      else System.setProperty("tellus.gameDir", previousGameDir);
      if (previousConfigDir == null) System.clearProperty("tellus.configDir");
      else System.setProperty("tellus.configDir", previousConfigDir);
   }

   @Test
   void syntheticSphericalSamplerIsExplicitAndDeterministic() {
      String previous = System.getProperty("tellus.sphere.syntheticSampler");
      try {
         System.setProperty("tellus.sphere.syntheticSampler", "true");
         var sampler = TellusWorldgenSources.sphericalSampler(
            com.yucareux.tellus.worldgen.global.SphereWorldModel.forWorldScale(1.0));
         var dry = sampler.samplePoint(new com.yucareux.tellus.worldgen.global.SphereWorldModel.GeoPoint(0.0, 0.0, 0.0));
         var wet = sampler.samplePoint(new com.yucareux.tellus.worldgen.global.SphereWorldModel.GeoPoint(-60.0, 0.0, 0.0));
         assertEquals(dry, sampler.samplePoint(new com.yucareux.tellus.worldgen.global.SphereWorldModel.GeoPoint(0.0, 0.0, 0.0)));
         assertEquals(30, dry.coverClass());
         assertFalse(dry.waterAvailable());
         assertEquals(80, wet.coverClass());
         assertTrue(wet.waterAvailable());
         assertEquals(0.0, wet.waterSurfaceMeters());
      } finally {
         if (previous == null) System.clearProperty("tellus.sphere.syntheticSampler");
         else System.setProperty("tellus.sphere.syntheticSampler", previous);
      }
   }

   @Test
   void cubeNetWaterSettingsFollowWorldScaleAndSeaLevel() {
      EarthGeneratorSettings settings = TellusWorldgenSources.cubeNetWaterSettings(1.0, 37);

      assertEquals(1.0, settings.worldScale());
      assertEquals(37, settings.effectiveHeightOffset());
      assertEquals(EarthGeneratorSettings.DEFAULT.demSelection(), settings.demSelection());
      assertFalse(settings.automaticHeightScaling());
      assertFalse(settings.experimentalIncreaseHeight());
      assertEquals(1.0, settings.effectiveTerrestrialHeightScale());
      assertEquals(1.0, settings.effectiveOceanicHeightScale());
      // The same 482 m DEM must be 482 blocks above Cube-Net sea level at
      // Wangjiang and every latitude; planar Mercator scaling made it ~560.
      for (double latitude : new double[]{0.0, 30.629164615, 60.0}) {
         double z = EarthProjection.latToBlockZ(latitude, settings.worldScale());
         assertEquals(519, TerrainHeightTransform.blockOffset(482.0, z,
            settings.effectiveVerticalWorldScale(), settings.effectiveTerrestrialHeightScale(),
            settings.effectiveOceanicHeightScale(), settings.experimentalIncreaseHeight(),
            settings.automaticHeightScaling()) + settings.effectiveHeightOffset());
      }
   }

   @Test
   void optionalSitePackagesAreLazyAndRepeatedAccessUsesOneSnapshot() {
      String key = com.yucareux.tellus.world.data.osm.TellusOsmSiteSource.MANIFEST_PROPERTY;
      String previous = System.getProperty(key);
      try {
         System.setProperty(key, directory.resolve("missing-optional-site-manifest.json").toString());
         assertTrue(TellusWorldgenSources.osmRoads() != null,
            "unrelated source access must not initialize the optional site package");
         System.clearProperty(key);
         var sites = TellusWorldgenSources.osmSites();
         assertTrue(sites == TellusWorldgenSources.osmSites());
         assertFalse(sites.revision().isBlank());
      } finally {
         if (previous == null) System.clearProperty(key); else System.setProperty(key, previous);
      }
   }

   @Test
   void chunkComputeSubmissionCompletesWhenParallelFillIsDisabled() {
      assumeTrue(!Boolean.parseBoolean(System.getProperty("tellus.chunkgen.parallelSolidSections", "false")));
      CompletableFuture<Void> result = TellusWorldgenSources.submitChunkComputeTask(() -> {
      });
      result.join();
      assertTrue(result.isDone());
   }

   @Test
   void failedChunkComputeTaskCompletesExceptionally() {
      IllegalStateException expected = new IllegalStateException("expected task failure");
      CompletableFuture<Void> result = TellusWorldgenSources.submitChunkComputeTask(() -> { throw expected; });
      CompletionException error = assertThrows(CompletionException.class, result::join);
      assertTrue(error.getCause() == expected);
   }

   @Test
   void enabledChunkComputePoolRunsIndependentTasksConcurrently() throws Exception {
      assumeTrue(Boolean.parseBoolean(System.getProperty("tellus.chunkgen.parallelSolidSections", "false")));
      Set<String> workerNames = ConcurrentHashMap.newKeySet();
      CountDownLatch twoTasksStarted = new CountDownLatch(2);
      CountDownLatch release = new CountDownLatch(1);
      CompletableFuture<?>[] tasks = IntStream.range(0, 8)
         .mapToObj(ignored -> TellusWorldgenSources.submitChunkComputeTask(() -> {
            workerNames.add(Thread.currentThread().getName());
            twoTasksStarted.countDown();
            try {
               assertTrue(release.await(5L, TimeUnit.SECONDS));
            } catch (InterruptedException error) {
               Thread.currentThread().interrupt();
               throw new AssertionError(error);
            }
         }))
         .toArray(CompletableFuture[]::new);

      try {
         assertTrue(twoTasksStarted.await(5L, TimeUnit.SECONDS));
      } finally {
         release.countDown();
      }

      CompletableFuture.allOf(tasks).join();
      assertTrue(workerNames.size() >= 2, "at least two workers must execute overlapping tasks");
      assertTrue(workerNames.stream().allMatch(name -> name.startsWith("tellus-chunkgen-")),
         "the enabled pool should own the chunk-compute tasks");
   }
}
