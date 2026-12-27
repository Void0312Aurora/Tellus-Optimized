package com.yucareux.tellus.worldgen.site;

import static org.junit.jupiter.api.Assertions.*;

import com.yucareux.tellus.worldgen.CubeNetSurfacePolicy;
import com.yucareux.tellus.worldgen.TerrainSlopePolicy;
import com.yucareux.tellus.worldgen.decision.DecisionStatus;
import com.yucareux.tellus.worldgen.decision.TellusGenerationContext;
import com.yucareux.tellus.worldgen.decision.TellusSphericalColumnRules;
import com.yucareux.tellus.worldgen.decision.TellusSphericalDecisionKernel;
import com.yucareux.tellus.worldgen.global.CubeNetCanonicalOwnerView;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereChunkSampler;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import com.yucareux.tellus.worldgen.global.TellusCoordinateContextFactory;
import com.yucareux.tellus.worldgen.sample.SamplingPurpose;
import com.yucareux.tellus.worldgen.sample.SamplingResolution;
import com.yucareux.tellus.worldgen.sample.TellusSampleRequest;
import com.yucareux.tellus.worldgen.sample.TellusSphericalSampleProvider;
import com.yucareux.tellus.worldgen.sample.TellusSphericalSurfaceSnapshot;
import java.util.List;
import org.junit.jupiter.api.Test;

class SiteGroundOverrideTest {
   private static final double SCALE = 7;
   private static final SphereWorldModel MODEL = SphereWorldModel.forWorldScale(SCALE);
   private static final CubeNetLayout LAYOUT = CubeNetLayout.standard(MODEL.config().faceBlocks());
   private static final TellusGenerationContext GENERATION = new TellusGenerationContext(42, SCALE, 64, -64, 320);
   private static final TellusSphericalDecisionKernel.Settings SETTINGS =
      new TellusSphericalDecisionKernel.Settings(true, 1.7, .3);

   @Test void legacyConstructorsRetainRawHeightsAndDoNotCreateAnOverride() {
      var missing = TerrainSlopePolicy.Neighbourhood.MISSING;
      for (var data : List.of(new SphereChunkSampler.SurfaceData(23.125, 30),
         new SphereChunkSampler.SurfaceData(23.125, 30, Double.NaN),
         new SphereChunkSampler.SurfaceData(23.125, 30, Double.NaN, SphereChunkSampler.SurfaceData.WaterKind.NONE),
         new SphereChunkSampler.SurfaceData(23.125, 30, Double.NaN, SphereChunkSampler.SurfaceData.WaterKind.NONE, null),
         new SphereChunkSampler.SurfaceData(23.125, 30, Double.NaN, SphereChunkSampler.SurfaceData.WaterKind.NONE, null, missing))) {
         assertNull(data.groundTopOverride());
         assertEquals(TellusSphericalColumnRules.height(23.125, SCALE, 64, 1.7, .3), ground(data));
      }
   }

   @Test void zeroAndNegativeFinalYAreExactAndNeverRescaledOrRoundedAgain() {
      for (double elevation : new double[]{23.125, -23.125}) for (int y : new int[]{0, -31, 137}) {
         var raw = new SphereChunkSampler.SurfaceData(elevation, 30);
         var adjusted = raw.withGroundTopY(y);
         assertEquals(y, adjusted.groundTopOverride());
         assertEquals(y, ground(adjusted));
         assertNull(raw.groundTopOverride());
         assertEquals(elevation, adjusted.elevationMeters());
         assertNotEquals(y, ground(raw));
      }
   }

   @Test void copyOperationsKeepTheFinalGroundTopAndAllUnrelatedMetadata() {
      var raw = new SphereChunkSampler.SurfaceData(20, 30, 30, SphereChunkSampler.SurfaceData.WaterKind.INLAND);
      var adjusted = raw.withGroundTopY(0);
      var neighbourhood = new TerrainSlopePolicy.Neighbourhood(
         new TerrainSlopePolicy.Gradient(20, 50, 1, .5), 12);
      var copied = adjusted.withNeighbourhood(neighbourhood).withElevation(19).withoutWater();
      assertEquals(0, copied.groundTopOverride());
      assertEquals(0, ground(copied));
      assertSame(neighbourhood, copied.neighbourhood());
      assertEquals(19, copied.elevationMeters()); assertEquals(30, copied.coverClass());
      assertFalse(copied.waterAvailable());
      assertEquals(SphereChunkSampler.SurfaceData.WaterKind.NONE, copied.waterKind());
      assertEquals(-9, copied.withGroundTopY(-9).groundTopOverride());
      assertEquals(30, adjusted.waterSurfaceMeters());
      assertTrue(adjusted.inlandWater());
      assertNotEquals(raw, adjusted, "integer adjusted columns are distinct snapshot values");
   }

   @Test void snapshotAndInjectedSamplerTranslationKeepTheSameOverriddenSurface() {
      var data = new SphereChunkSampler.SurfaceData(23.125, 30).withGroundTopY(-17);
      assertSame(data, TellusSphericalSurfaceSnapshot.raw(data).surface());
      assertSame(data, TellusSphericalSurfaceSnapshot.resolved(data, CubeNetSurfacePolicy.Decision.DEFAULT).surface());
      var coordinate = TellusCoordinateContextFactory.fromSphericalBlock(MODEL,
         new SphereWorldModel.SphereBlockAddress(0, 32, 48));
      var request = TellusSampleRequest.fromContext(coordinate, SamplingPurpose.TERRAIN_COLUMN,
         SamplingResolution.exact(SCALE), GENERATION.geometry(), 42);
      var provider = TellusSphericalSampleProvider.forSphereFace(new SphereChunkSampler(MODEL, (p, r) -> data));
      var mapped = provider.sample(request);
      assertSame(data, mapped.sphericalSurface().orElseThrow().surface());
      assertEquals(-17, mapped.sphericalSurface().orElseThrow().surface().groundTopOverride());
      assertEquals(23.125, mapped.elevation().metres(), "physical source elevation is not inverse-transformed");
   }

   @Test void nativeCubeSnapshotProviderAndProductionKernelUseTheExactIntegerHeight() {
      for (int target : new int[]{0, -31, 137}) {
         var data = new SphereChunkSampler.SurfaceData(23.125, 30).withGroundTopY(target);
         var sample = nativeCubeSample(data);
         assertSame(data, sample.sphericalSurface().orElseThrow().surface());
         assertEquals(target, sample.sphericalSurface().orElseThrow().nativeColumn().orElseThrow().data().groundTopOverride());
         var result = new TellusSphericalDecisionKernel(SETTINGS).decide(GENERATION,
            sample.request().coordinate(), sample);
         assertEquals(DecisionStatus.AVAILABLE, result.status());
         assertEquals(target, result.terrainY().orElseThrow());
         assertEquals(com.yucareux.tellus.worldgen.decision.WaterDecision.Kind.NONE, result.water().kind());
      }
   }

   @Test void waterHeightStillUsesPhysicalMetresWhileOnlySolidGroundIsOverridden() {
      var data = new SphereChunkSampler.SurfaceData(-20, 80, 12,
         SphereChunkSampler.SurfaceData.WaterKind.INLAND).withGroundTopY(-16);
      var sample = nativeCubeSample(data);
      var result = new TellusSphericalDecisionKernel(SETTINGS).decide(GENERATION,
         sample.request().coordinate(), sample);
      assertEquals(DecisionStatus.AVAILABLE, result.status());
      assertEquals(-16, result.terrainY().orElseThrow());
      assertEquals(TellusSphericalColumnRules.height(12, SCALE, 64, 1.7, .3),
         result.water().surfaceY().orElseThrow());
   }

   @Test void finalYStillHonorsSemanticVerticalAdmissionAndDoesNotHideMissingSources() {
      for (int target : new int[]{-64, Integer.MIN_VALUE, 320, Integer.MAX_VALUE}) {
         var sample = nativeCubeSample(new SphereChunkSampler.SurfaceData(23.125, 30).withGroundTopY(target));
         assertEquals(DecisionStatus.UNKNOWN, new TellusSphericalDecisionKernel(SETTINGS)
            .decide(GENERATION, sample.request().coordinate(), sample).status());
      }
      var unavailable = nativeCubeSample(new SphereChunkSampler.SurfaceData(Double.NaN, 30).withGroundTopY(0));
      assertEquals(DecisionStatus.UNKNOWN, new TellusSphericalDecisionKernel(SETTINGS)
         .decide(GENERATION, unavailable.request().coordinate(), unavailable).status());
   }

   private static int ground(SphereChunkSampler.SurfaceData data) {
      return TellusSphericalColumnRules.groundHeight(data, SCALE, 64, 1.7, .3);
   }
   private static com.yucareux.tellus.worldgen.sample.TellusSample nativeCubeSample(SphereChunkSampler.SurfaceData data) {
      var coordinate = TellusCoordinateContextFactory.fromCubeNetCanonical(MODEL, LAYOUT,
         new CubeNetLayout.FacePoint(CubeNetLayout.Face.POS_Z, 32.5, 48.5));
      var owner = (CubeNetCanonicalOwnerView)coordinate.owner();
      var column = new SphereChunkSampler.Column(owner.block(), coordinate.geo(), data);
      var provider = TellusSphericalSampleProvider.forCubeNetNativeSnapshots(request ->
         TellusSphericalSurfaceSnapshot.resolvedNativeColumn(column, CubeNetSurfacePolicy.Decision.DEFAULT));
      var request = TellusSampleRequest.fromContext(coordinate, SamplingPurpose.TERRAIN_COLUMN,
         SamplingResolution.exact(SCALE), GENERATION.geometry(), 42);
      return provider.sample(request);
   }
}
