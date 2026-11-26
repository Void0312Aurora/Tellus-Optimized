package com.yucareux.tellus.integration.distant_horizons;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DistantHorizonsCubeNetCompatibilityTest {
   @Test
   void recognizesOnlyTellusCubeNetGenerator() {
      assertTrue(DistantHorizonsGeneratorSupport.isCubeNetGeneratorClassName(
         "com.yucareux.tellus.worldgen.CubeNetChunkGenerator"
      ));
      assertFalse(DistantHorizonsGeneratorSupport.isCubeNetGeneratorClassName(
         "net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator"
      ));
      assertFalse(DistantHorizonsGeneratorSupport.isCubeNetGeneratorClassName(
         "com.yucareux.tellus.worldgen.CubeNetChunkGenerator$Proxy"
      ));
   }

   @Test
   void defaultsToFeatureCompleteChunkPath() {
      // The direct path is never selected implicitly: Cube-Net feature data is
      // emitted by vanilla chunks, not by the terrain-only DH data-point API.
      assertFalse(DistantHorizonsGeneratorSupport.shouldUseCubeNetDirectLod(false, true, true, true));
   }

   @Test
   void directPathRequiresExplicitOptInAndAllCapabilities() {
      assertTrue(DistantHorizonsGeneratorSupport.shouldUseCubeNetDirectLod(true, true, true, true));
      assertFalse(DistantHorizonsGeneratorSupport.shouldUseCubeNetDirectLod(true, false, true, true));
      assertFalse(DistantHorizonsGeneratorSupport.shouldUseCubeNetDirectLod(true, true, false, true));
      assertFalse(DistantHorizonsGeneratorSupport.shouldUseCubeNetDirectLod(true, true, true, false));
      assertFalse(DistantHorizonsGeneratorSupport.shouldUseCubeNetDirectLod(false, false, false, false));
   }
}
