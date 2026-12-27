package com.yucareux.tellus.worldgen;

import static org.junit.jupiter.api.Assertions.*;

import com.yucareux.tellus.worldgen.decision.DecisionStatus;
import com.yucareux.tellus.worldgen.decision.TellusGenerationContext;
import com.yucareux.tellus.worldgen.decision.TellusSphericalDecisionKernel;
import com.yucareux.tellus.worldgen.global.SphereChunkSampler;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import com.yucareux.tellus.worldgen.global.TellusCoordinateContextFactory;
import com.yucareux.tellus.worldgen.sample.SampleStatus;
import com.yucareux.tellus.worldgen.sample.SamplingPurpose;
import com.yucareux.tellus.worldgen.sample.SamplingResolution;
import com.yucareux.tellus.worldgen.sample.TellusCoverSample;
import com.yucareux.tellus.worldgen.sample.TellusElevationSample;
import com.yucareux.tellus.worldgen.sample.TellusSample;
import com.yucareux.tellus.worldgen.sample.TellusSampleProvenance;
import com.yucareux.tellus.worldgen.sample.TellusSampleRequest;
import com.yucareux.tellus.worldgen.sample.TellusSphericalSurfaceSnapshot;
import com.yucareux.tellus.worldgen.sample.TellusWaterSample;
import java.util.Optional;
import net.minecraft.world.level.block.Blocks;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class SiteGroundMaterializerTest {
   @BeforeAll static void bootstrap() {
      net.minecraft.SharedConstants.tryDetectVersion();
      net.minecraft.server.Bootstrap.bootStrap();
   }

   @Test void materializerAndProductionKernelShareExactFinalYAtNonUnitScales() {
      var materializer = new SphereTerrainMaterializer(7, 64, true, 1.7, .3, 42);
      var model = SphereWorldModel.forWorldScale(7);
      var coordinate = TellusCoordinateContextFactory.fromSphericalBlock(model,
         new SphereWorldModel.SphereBlockAddress(0, 32, 48));
      var generation = new TellusGenerationContext(42, 7, 64, -64, 320);
      var kernel = new TellusSphericalDecisionKernel(new TellusSphericalDecisionKernel.Settings(true, 1.7, .3));
      for (int y : new int[]{0, -31, 137}) {
         var data = new SphereChunkSampler.SurfaceData(23.125, 30).withGroundTopY(y);
         var request = TellusSampleRequest.fromContext(coordinate, SamplingPurpose.TERRAIN_COLUMN,
            SamplingResolution.exact(7), generation.geometry(), 42);
         var sample = new TellusSample(request, SampleStatus.AVAILABLE,
            new TellusElevationSample(SampleStatus.AVAILABLE, data.elevationMeters()),
            new TellusCoverSample(SampleStatus.AVAILABLE, 30, 30), TellusWaterSample.dry(),
            TellusSampleProvenance.snapshot("integer-ground-fixture", "v1", false, "no source reads"),
            Optional.empty(), Optional.of(TellusSphericalSurfaceSnapshot.resolved(data, CubeNetSurfacePolicy.Decision.DEFAULT)));
         var decision = kernel.decide(generation, coordinate, sample);
         var plan = materializer.plan(data, -64, 320);
         assertEquals(DecisionStatus.AVAILABLE, decision.status());
         assertEquals(y, materializer.height(data));
         assertEquals(y, plan.surfaceY());
         assertEquals(y, decision.terrainY().orElseThrow());
         assertEquals(y, plan.waterY());
         assertEquals(Blocks.GRASS_BLOCK.defaultBlockState(), plan.stateAt(y, -64));
         assertEquals(Blocks.AIR.defaultBlockState(), plan.stateAt(y + 1, -64));
      }
      assertEquals(70, materializer.height(23.125), "old physical-elevation API remains unchanged");
   }

   @Test void waterAndReplacementSurfaceRetainTheirOwnHeightsAndExactStateSpans() {
      var materializer = new SphereTerrainMaterializer(7, 64, true, 1.7, .3, 42);
      var data = new SphereChunkSampler.SurfaceData(-20, 80, 12,
         SphereChunkSampler.SurfaceData.WaterKind.INLAND).withGroundTopY(-16);
      var original = materializer.plan(data, -64, 320);
      var changed = original.withSurface(Blocks.RED_TERRACOTTA.defaultBlockState(), Blocks.GRAY_CONCRETE.defaultBlockState());
      assertEquals(-16, changed.surfaceY());
      assertEquals(materializer.height(12), changed.waterY());
      assertEquals(original.surfaceDepth(), changed.surfaceDepth());
      assertSame(original.strata(), changed.strata());
      assertEquals(Blocks.RED_TERRACOTTA.defaultBlockState(), changed.stateAt(-16, -64));
      assertEquals(Blocks.GRAY_CONCRETE.defaultBlockState(), changed.stateAt(-17, -64));
      assertEquals(Blocks.WATER.defaultBlockState(), changed.stateAt(-15, -64));
      assertEquals(original.stateAt(-21, -64), changed.stateAt(-21, -64));
      assertEquals(Blocks.BEDROCK.defaultBlockState(), changed.stateAt(-64, -64));
      for (int y = -64; y < 320; y++) {
         int sampleY = y;
         var layer = materializer.lodLayers(changed, -64, 320).stream()
            .filter(l -> sampleY >= l.bottom() && sampleY < l.top()).findFirst().orElseThrow();
         assertEquals(changed.stateAt(y, -64), layer.state(), "LOD/native state mismatch at " + y);
      }
   }

   @Test void legacyRawPlansAndVerticalRangePreflightRemainUnchanged() {
      var materializer = new SphereTerrainMaterializer(7, 64, true, 1.7, .3, 42);
      var raw = new SphereChunkSampler.SurfaceData(-23.125, 30);
      assertEquals(materializer.height(raw.elevationMeters()), materializer.height(raw));
      assertEquals(materializer.height(raw), materializer.plan(raw, -64, 320).surfaceY());
      for (int y : new int[]{-64, Integer.MIN_VALUE, 320, Integer.MAX_VALUE})
         assertThrows(IllegalStateException.class, () -> materializer.plan(raw.withGroundTopY(y), -64, 320));
      assertThrows(IllegalStateException.class, () -> materializer.plan(
         new SphereChunkSampler.SurfaceData(Double.NaN, 30).withGroundTopY(0), -64, 320));
   }
}
