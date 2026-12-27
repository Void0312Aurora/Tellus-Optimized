package com.yucareux.tellus.worldgen.site;

import com.yucareux.tellus.world.data.osm.OsmSiteFeature;
import com.yucareux.tellus.worldgen.global.CubeNetFeatureRasterizer.FaceCell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static com.yucareux.tellus.worldgen.site.SitePlanTest.*;
import static org.junit.jupiter.api.Assertions.*;

class CubeNetSiteOverlayTest {
   @Test void nestedTrackAndPitchShareOneWholePlatformEvenAcrossAnInnerGap() {
      var track = feature("track", OsmSiteFeature.Kind.TRACK, rect(.25, .25, 64.25, 48.25), rect(10.25, 10.25, 54.25, 38.25));
      var pitch = feature("pitch", OsmSiteFeature.Kind.PITCH, rect(16.25, 14.25, 48.25, 34.25));
      SitePlan.Terrain terrain = (x, z) -> new SitePlan.Sample(x > X + 16 && x < X + 49 && z > Z + 14 && z < Z + 35 ? 106 : 100, false, true);
      var overlay = overlay(List.of(track, pitch), terrain, CLEAR);
      assertEquals(SitePlan.Fallback.NONE, overlay.planFor(track).fallback());
      assertEquals(SitePlan.Fallback.NONE, overlay.planFor(pitch).fallback());
      assertEquals(overlay.planFor(track).platformY(), overlay.planFor(pitch).platformY());
      for (var p : overlay.plans()) for (var c : p.cells()) assertEquals(p.platformY(), overlay.surfaceY(c.x(), c.z(), -999));
   }

   @Test void aPitchInAConcaveHardAreaRecessIsNotAFalseContainedPlatform() {
      double[][] lShape = {{X+.25,Z+.25},{X+48.25,Z+.25},{X+48.25,Z+8.25},
         {X+8.25,Z+8.25},{X+8.25,Z+48.25},{X+.25,Z+48.25},{X+.25,Z+.25}};
      var track = feature("open-area",OsmSiteFeature.Kind.PARKING,lShape);
      var pitch = feature("separate-pitch",OsmSiteFeature.Kind.PITCH,rect(24.25,24.25,40.25,40.25));
      SitePlan.Terrain terrain=(x,z)->new SitePlan.Sample(x>X+20&&z>Z+20?106:100,false,true);
      var overlay=overlay(List.of(track,pitch),terrain,CLEAR);
      assertEquals(SitePlan.Fallback.NONE,overlay.planFor(track).fallback());
      assertEquals(SitePlan.Fallback.NONE,overlay.planFor(pitch).fallback());
      assertEquals(100,overlay.planFor(track).platformY());
      assertEquals(106,overlay.planFor(pitch).platformY());
   }

   @Test void overlappingPitchWinsSurfaceOwnershipAndInputOrderIsIrrelevant() {
      var track = feature("z-track", OsmSiteFeature.Kind.TRACK, rect(.25, .25, 48.25, 36.25), rect(6.25,6.25,42.25,30.25));
      var pitch = feature("a-pitch", OsmSiteFeature.Kind.PITCH, rect(8.25, 8.25, 40.25, 28.25));
      var a = overlay(List.of(track, pitch), SLOPE, CLEAR);
      var b = overlay(List.of(pitch, track), SLOPE, CLEAR);
      assertEquals(OsmSiteFeature.Kind.PITCH, a.ownerAt(X + 20, Z + 20).feature().kind());
      assertEquals(a.cells(), b.cells());
      for (var c : a.cells()) {
         assertEquals(a.surfaceY(c.x(), c.z(), -1), b.surfaceY(c.x(), c.z(), -1));
         assertEquals(a.ownerAt(c.x(), c.z()).geometryKey(), b.ownerAt(c.x(), c.z()).geometryKey());
      }
   }

   @Test void explicitTrackInfieldReliefIsNeverSampledFlattenedOrWritten() {
      var track = feature("exact-ring", OsmSiteFeature.Kind.TRACK,
         rect(.25,.25,90.25,48.25), rect(8.25,8.25,82.25,40.25));
      SitePlan.Terrain terrain = (x,z) -> {
         if (x>X+9 && x<X+81 && z>Z+9 && z<Z+39) throw new AssertionError("infield sampled");
         return new SitePlan.Sample(x>X+70 ? 104 : 100,false,true);
      };
      var overlay = overlay(List.of(track),terrain,CLEAR);
      var plan=overlay.planFor(track);
      assertEquals(SitePlan.Fallback.NONE,plan.fallback());
      assertTrue(plan.flattened());
      assertTrue(plan.cells().size()>100);
      assertEquals(130,overlay.surfaceY(X+45,Z+24,130));
      assertNull(overlay.earthworkOwnerAt(X+45,Z+24));
      var writes=new AtomicInteger();
      overlay.render((c,y,state)->{
         assertFalse(c.x()>X+9 && c.x()<X+81 && c.z()>Z+9 && c.z()<Z+39,"inner field was modified");
         writes.incrementAndGet();
      },new CubeNetSiteOverlay.Palette<>("air","fill","soil"),0,256);
      assertTrue(writes.get()>0,"ring itself must produce actual earthworks");
   }

   @Test void outsideEarthworksLeaveUnderlyingParkMaterialAndFixturesIndependent() {
      var pitch=feature("pitch",OsmSiteFeature.Kind.PITCH,rect(12.25,12.25,44.25,36.25));
      var park=feature("park",OsmSiteFeature.Kind.PARK,rect(.25,.25,64.25,56.25));
      var anchors=List.of(new SitePlan.Anchor(X+20,Z+20,104));
      var a=CubeNetSiteOverlay.plan(List.of(park,pitch),MODEL,LAYOUT,FACE,FLAT,CLEAR,1,17,SitePlan.Settings.defaults(),anchors);
      var b=CubeNetSiteOverlay.plan(List.of(pitch,park),MODEL,LAYOUT,FACE,FLAT,CLEAR,1,17,SitePlan.Settings.defaults(),anchors);
      int x=X+10,z=Z+20;
      assertEquals(pitch,a.earthworkOwnerAt(x,z).feature());
      assertEquals(park,a.surfaceOwnerAt(x,z).feature());
      assertEquals(ArnisSiteLayout.Material.GRASS,a.surfaceAt(x,z));
      assertTrue(a.surfaceY(x,z,100)>100 && a.surfaceY(x,z,100)<104);
      assertEquals(pitch,a.surfaceOwnerAt(X+20,Z+20).feature());
      assertNull(a.earthworkOwnerAt(X+3,Z+20));
      assertEquals(100,a.surfaceY(X+3,Z+20,100));
      assertEquals(a.surfaceCells(),b.surfaceCells());
      assertEquals(a.fixtures(),b.fixtures());
      for(var c:a.surfaceCells()) {
         assertEquals(a.surfaceAt(c.x(),c.z()),b.surfaceAt(c.x(),c.z()));
         assertEquals(a.surfaceY(c.x(),c.z(),100),b.surfaceY(c.x(),c.z(),100));
      }
   }

   @Test void trackHoleFallsThroughToParkCoverAndProtectedCellsHaveNoContributions() {
      var track=feature("track",OsmSiteFeature.Kind.TRACK,rect(8.25,8.25,72.25,56.25),rect(16.25,16.25,64.25,48.25));
      var park=feature("park",OsmSiteFeature.Kind.PARK,rect(.25,.25,80.25,64.25));
      SitePlan.Protection protectedCell=(x,z)->x==X+10&&z==Z+20;
      var a=overlay(List.of(track,park),SLOPE,protectedCell);
      var b=overlay(List.of(park,track),SLOPE,protectedCell);
      assertEquals(park,a.surfaceOwnerAt(X+40,Z+32).feature());
      assertEquals(ArnisSiteLayout.Material.GRASS,a.surfaceAt(X+40,Z+32));
      assertNull(a.earthworkOwnerAt(X+40,Z+32));
      assertEquals(track,a.surfaceOwnerAt(X+12,Z+25).feature());
      assertNull(a.surfaceAt(X+10,Z+20));
      assertNull(a.earthworkOwnerAt(X+10,Z+20));
      assertEquals(a.surfaceCells(),b.surfaceCells());
      for(var c:a.surfaceCells()) assertEquals(a.surfaceAt(c.x(),c.z()),b.surfaceAt(c.x(),c.z()));
   }

   @Test void anAmbiguousTrackDoesNotForceAValidPitchToFail() {
      var track=feature("outer-only",OsmSiteFeature.Kind.TRACK,rect(.25,.25,64.25,48.25));
      var pitch=feature("valid-pitch",OsmSiteFeature.Kind.PITCH,rect(16.25,14.25,48.25,34.25));
      var overlay=overlay(List.of(track,pitch),FLAT,CLEAR);
      assertEquals(SitePlan.Fallback.AMBIGUOUS_TRACK_AREA,overlay.planFor(track).fallback());
      assertEquals(SitePlan.Fallback.NONE,overlay.planFor(pitch).fallback());
      assertEquals(pitch,overlay.surfaceOwnerAt(X+25,Z+25).feature());
   }

   @Test void excessiveGroupReliefFailsBothTrackAndPitchWithoutPartialEarthworks() {
      var track = feature("track", OsmSiteFeature.Kind.TRACK, rect(.25, .25, 64.25, 48.25), rect(10.25, 10.25, 54.25, 38.25));
      var pitch = feature("pitch", OsmSiteFeature.Kind.PITCH, rect(16.25, 14.25, 48.25, 34.25));
      SitePlan.Terrain terrain = (x, z) -> new SitePlan.Sample(x > X + 16 && x < X + 49 && z > Z + 14 && z < Z + 35 ? 130 : 100, false, true);
      var overlay = overlay(List.of(track, pitch), terrain, CLEAR);
      assertEquals(SitePlan.Fallback.CUT_FILL_LIMIT, overlay.planFor(track).fallback());
      assertEquals(SitePlan.Fallback.CUT_FILL_LIMIT, overlay.planFor(pitch).fallback());
      overlay.render((c, y, s) -> fail("failed group wrote a block"), new CubeNetSiteOverlay.Palette<>("air", "fill", "soil"), 0, 256);
      assertTrue(overlay.cells().isEmpty());
   }

   @Test void rendererCutsThenFillsOnlyBoundedAndUnprotectedColumns() {
      var f = feature("grading", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 48.25, 32.25));
      var overlay = overlay(List.of(f), SLOPE, (x, z) -> x == X + 12);
      var writes = new ArrayList<Write>();
      overlay.render((c, y, s) -> writes.add(new Write(c, y, s)), new CubeNetSiteOverlay.Palette<>("air", "fill", "soil"), 0, 256);
      assertFalse(writes.isEmpty());
      boolean seenSolid = false, cut = false, fill = false;
      var plan = overlay.planFor(f);
      for (var w : writes) {
         if (!w.state().equals("air")) seenSolid = true;
         else { assertFalse(seenSolid, "all excavation must precede fill"); cut = true; }
         if (w.state().equals("fill")) fill = true;
         assertNotEquals(X + 12, w.cell().x());
         assertTrue(plan.affectedBounds().contains(w.cell().x(), w.cell().z()));
         int natural = plan.naturalY(w.cell().x(), w.cell().z()), target = plan.surfaceY(w.cell().x(), w.cell().z());
         assertTrue(Math.abs(target - natural) <= 8);
         assertTrue(w.y() >= Math.min(natural, target) && w.y() <= Math.max(natural, target));
      }
      assertTrue(cut); assertTrue(fill);
   }

   @Test void waterAndProtectionAreNeverWrittenEvenInsideAFlatPlatform() {
      var f = feature("water-safe", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 40.25, 32.25));
      SitePlan.Terrain terrain = (x, z) -> new SitePlan.Sample(100 + Math.floorDiv((int)x - X, 12), (int)x == X + 8, true);
      var overlay = overlay(List.of(f), terrain, (x, z) -> x == X + 12 || z == Z + 10);
      assertNull(overlay.ownerAt(X + 8, Z + 5));
      assertNull(overlay.ownerAt(X + 12, Z + 5));
      overlay.render((c, y, s) -> {
         assertNotEquals(X + 8, c.x()); assertNotEquals(X + 12, c.x()); assertNotEquals(Z + 10, c.z());
      }, new CubeNetSiteOverlay.Palette<>("air", "fill", "soil"), 0, 256);
   }

   @Test void parkOnlyOverlayPreservesNaturalHeightAndDoesNoEarthworks() {
      var park = feature("park", OsmSiteFeature.Kind.PARK, rect(.25, .25, 48.25, 32.25));
      var overlay = overlay(List.of(park), SLOPE, CLEAR);
      assertFalse(overlay.cells().isEmpty());
      for (var c : overlay.cells()) assertEquals((int)SLOPE.sample(c.x()+.5, c.z()+.5).groundY(), overlay.surfaceY(c.x(), c.z(), -1));
      overlay.render((c, y, s) -> fail("natural park was flattened"), new CubeNetSiteOverlay.Palette<>("air", "fill", "soil"), 0, 256);
   }

   @Test void wholeOverlayCanBeRenderedByChunksInAnyOrderWithoutDifferentResults() {
      var f = feature("chunk-order", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 64.25, 48.25));
      var overlay = overlay(List.of(f), SLOPE, CLEAR);
      Map<String, String> expected = new HashMap<>(), forward = new HashMap<>(), backward = new HashMap<>();
      var palette = new CubeNetSiteOverlay.Palette<>("air", "fill", "soil");
      overlay.render((c, y, s) -> expected.put(blockKey(c,y),s), palette, 0, 256);
      List<Long> chunks = overlay.cells().stream().map(c -> ((long)Math.floorDiv(c.x(),16)<<32) ^ (Math.floorDiv(c.z(),16)&0xffffffffL)).distinct().toList();
      for (long key : chunks) renderChunk(overlay, key, palette, forward);
      var reversed = new ArrayList<>(chunks); Collections.reverse(reversed);
      for (long key : reversed) renderChunk(overlay, key, palette, backward);
      assertEquals(expected, forward); assertEquals(expected, backward);
   }

   @Test void buildHeightIsValidatedBeforeTheFirstWrite() {
      var f = feature("height-check", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 48.25, 32.25));
      var overlay = overlay(List.of(f), SLOPE, CLEAR);
      var writes = new AtomicInteger();
      assertThrows(IllegalArgumentException.class, () -> overlay.render((c,y,s)->writes.incrementAndGet(),
         new CubeNetSiteOverlay.Palette<>("air", "fill", "soil"), 0, 102));
      assertEquals(0, writes.get());
   }

   @Test void cacheHitDoesNotResampleTerrainOrProtectionAndDoesNotUseSamplerIdentity() {
      var f = feature("cached", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 32.25, 24.25));
      var cache = new CubeNetSiteOverlay.Cache();
      var counter = new AtomicInteger();
      var a = cache.plan("terrain-and-protection-v1", List.of(f), MODEL, LAYOUT, FACE,
         (x,z)->{counter.incrementAndGet(); return FLAT.sample(x,z);}, CLEAR, 1, 17);
      int samples = counter.get();
      var equivalent = feature("cached", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 32.25, 24.25));
      var b = cache.plan(new String("terrain-and-protection-v1"), List.of(equivalent), MODEL, LAYOUT, FACE,
         (x,z)->{throw new AssertionError("cache hit sampled terrain");},
         (x,z)->{throw new AssertionError("cache hit sampled protection");}, 1, 17);
      assertSame(a,b); assertEquals(samples,counter.get()); assertTrue(samples>0);
   }

   @Test void cacheKeyIncludesFullGeometryTagsSeedAndExplicitEpoch() {
      var a = feature("same-id", OsmSiteFeature.Kind.PITCH, rect(.25, .25, 32.25, 24.25));
      var b = feature("same-id", OsmSiteFeature.Kind.PITCH, rect(4.25, .25, 36.25, 24.25));
      var cache = new CubeNetSiteOverlay.Cache();
      var first = cache.plan("epoch1", List.of(a), MODEL, LAYOUT, FACE, FLAT, CLEAR, 1, 17);
      assertNotSame(first, cache.plan("epoch1", List.of(b), MODEL, LAYOUT, FACE, FLAT, CLEAR, 1, 17));
      assertNotSame(first, cache.plan("epoch1", List.of(a), MODEL, LAYOUT, FACE, FLAT, CLEAR, 1, 18));
      SitePlan.Terrain changed = (x,z)->new SitePlan.Sample(104,false,true);
      var fresh = cache.plan("epoch2", List.of(a), MODEL, LAYOUT, FACE, changed, CLEAR, 1, 17);
      assertNotSame(first,fresh); assertEquals(104,fresh.planFor(a).platformY());
      double[][] lon = {{a.lonAt(0,0),a.lonAt(0,1),a.lonAt(0,2),a.lonAt(0,3),a.lonAt(0,4)}};
      double[][] lat = {{a.latAt(0,0),a.latAt(0,1),a.latAt(0,2),a.latAt(0,3),a.latAt(0,4)}};
      var tagged = new OsmSiteFeature(a.id(),a.kind(),a.sport(),a.surface(),a.quantity(),lon,lat,Map.of("changed-tag","yes"));
      assertNotSame(first, cache.plan("epoch1",List.of(tagged),MODEL,LAYOUT,FACE,FLAT,CLEAR,1,17));
   }

   @Test void cacheInputOrderAndAnchorOrderAreCanonical() {
      var a = feature("a", OsmSiteFeature.Kind.PITCH, rect(.25,.25,24.25,24.25));
      var b = feature("b", OsmSiteFeature.Kind.PITCH, rect(40.25,.25,64.25,24.25));
      var cache = new CubeNetSiteOverlay.Cache();
      var x = new SitePlan.Anchor(X+4,Z+4,102); var y = new SitePlan.Anchor(X+44,Z+4,102);
      var first = cache.plan("epoch",List.of(a,b),MODEL,LAYOUT,FACE,FLAT,CLEAR,1,17,SitePlan.Settings.defaults(),List.of(x,y));
      var second = cache.plan("epoch",List.of(b,a),MODEL,LAYOUT,FACE,(u,v)->{throw new AssertionError("unexpected miss");},
         CLEAR,1,17,SitePlan.Settings.defaults(),List.of(y,x));
      assertSame(first,second);
   }

   @Test void lruAndCellBudgetsRemainBoundedAndOversizedOverlaysAreNotRetained() {
      var a = feature("a",OsmSiteFeature.Kind.PITCH,rect(.25,.25,24.25,24.25));
      var b = feature("b",OsmSiteFeature.Kind.PITCH,rect(.25,.25,24.25,24.25));
      var c = feature("c",OsmSiteFeature.Kind.PITCH,rect(.25,.25,24.25,24.25));
      var cache = new CubeNetSiteOverlay.Cache(2,100_000);
      var first = cache.plan("epoch",List.of(a),MODEL,LAYOUT,FACE,FLAT,CLEAR,1,17);
      cache.plan("epoch",List.of(b),MODEL,LAYOUT,FACE,FLAT,CLEAR,1,17);
      assertSame(first,cache.plan("epoch",List.of(a),MODEL,LAYOUT,FACE,FLAT,CLEAR,1,17));
      cache.plan("epoch",List.of(c),MODEL,LAYOUT,FACE,FLAT,CLEAR,1,17);
      assertEquals(2,cache.size()); assertTrue(cache.retainedCells()<=100_000);
      assertSame(first,cache.plan("epoch",List.of(a),MODEL,LAYOUT,FACE,FLAT,CLEAR,1,17));
      var tiny = new CubeNetSiteOverlay.Cache(2,10);
      tiny.plan("epoch",List.of(a),MODEL,LAYOUT,FACE,FLAT,CLEAR,1,17);
      assertEquals(0,tiny.size()); assertEquals(0,tiny.retainedCells());
      cache.clear(); assertEquals(0,cache.size()); assertEquals(0,cache.retainedCells());
   }

   @Test void clearingDuringAnOutstandingBuildPreventsOldPublication() throws Exception {
      var f = feature("cleared",OsmSiteFeature.Kind.PITCH,rect(.25,.25,24.25,24.25));
      var cache = new CubeNetSiteOverlay.Cache();
      var entered = new CountDownLatch(1); var proceed = new CountDownLatch(1); var first = new AtomicInteger();
      var executor = Executors.newSingleThreadExecutor();
      try {
         var task = executor.submit(()->cache.plan("epoch",List.of(f),MODEL,LAYOUT,FACE,(x,z)->{
            if(first.getAndIncrement()==0) { entered.countDown(); try { if(!proceed.await(5,TimeUnit.SECONDS)) throw new AssertionError("wait timed out"); }
               catch(InterruptedException e){Thread.currentThread().interrupt();throw new AssertionError(e);} }
            return FLAT.sample(x,z);
         },CLEAR,1,17));
         assertTrue(entered.await(5,TimeUnit.SECONDS)); cache.clear(); proceed.countDown();
         assertNotNull(task.get(5,TimeUnit.SECONDS)); assertEquals(0,cache.size());
      } finally { proceed.countDown(); executor.shutdownNow(); assertTrue(executor.awaitTermination(5,TimeUnit.SECONDS)); }
   }

   @Test void featureCountBudgetIsExplicitRatherThanUnboundedNeighborhoodAllocation() {
      List<OsmSiteFeature> features = new ArrayList<>();
      for(int i=0;i<=CubeNetSiteOverlay.MAX_FEATURES;i++) features.add(feature("site-"+i,OsmSiteFeature.Kind.PITCH,rect(.25,.25,24.25,24.25)));
      var overlay=overlay(features,(x,z)->{throw new AssertionError("over-budget neighborhood sampled terrain");},CLEAR);
      assertEquals(features.size(),overlay.plans().size());
      assertTrue(overlay.plans().stream().allMatch(p->p.fallback()==SitePlan.Fallback.AREA_LIMIT));
   }

   @Test void cumulativeCellBudgetDoesNotPublishAnArbitraryPrefixOfSites() {
      List<OsmSiteFeature> sites=new ArrayList<>();
      for(int i=0;i<8;i++) sites.add(feature("budget-"+i,OsmSiteFeature.Kind.PITCH,rect(.25,.25,28.25,28.25)));
      var overlay=CubeNetSiteOverlay.plan(sites,MODEL,LAYOUT,FACE,FLAT,CLEAR,1,17,
         new SitePlan.Settings(2500,8,6),List.of());
      assertEquals(sites.size(),overlay.plans().size());
      assertTrue(overlay.plans().stream().allMatch(p->p.fallback()==SitePlan.Fallback.AREA_LIMIT));
      assertTrue(overlay.cells().isEmpty());
      assertTrue(overlay.surfaceCells().isEmpty());
      assertTrue(overlay.fixtures().isEmpty());
   }

   @Test void merelyAdjacentHardAreasKeepIndependentPlatformHeights() {
      var a=feature("parking",OsmSiteFeature.Kind.PARKING,rect(.25,.25,24.25,24.25));
      var b=feature("square",OsmSiteFeature.Kind.PEDESTRIAN,rect(24.25,.25,48.25,24.25));
      SitePlan.Terrain terrain=(x,z)->new SitePlan.Sample(x<X+24.5?100:106,false,true);
      var composed=overlay(List.of(a,b),terrain,CLEAR);
      assertEquals(SitePlan.Fallback.NONE,composed.planFor(a).fallback());
      assertEquals(SitePlan.Fallback.NONE,composed.planFor(b).fallback());
      assertEquals(100,composed.planFor(a).platformY());
      assertEquals(106,composed.planFor(b).platformY());
   }

   @Test void sourceIdAndNameChangesDoNotSelectDifferentVisibleOverlapWinners() {
      var geometry=feature("geometry",OsmSiteFeature.Kind.PITCH,rect(.25,.25,32.25,24.25));
      var a=recipe(geometry,"a","clay","old-a");
      var b=recipe(geometry,"z","asphalt","old-b");
      var renamedA=recipe(geometry,"z-new","clay","new-a");
      var renamedB=recipe(geometry,"a-new","asphalt","new-b");
      var before=overlay(List.of(a,b),FLAT,CLEAR);
      var after=overlay(List.of(renamedB,renamedA),FLAT,CLEAR);
      assertEquals(before.surfaceCells(),after.surfaceCells());
      for(var c:before.surfaceCells()) {
         assertEquals(before.surfaceAt(c.x(),c.z()),after.surfaceAt(c.x(),c.z()));
         assertEquals(before.surfaceOwnerAt(c.x(),c.z()).arbitrationKey(),after.surfaceOwnerAt(c.x(),c.z()).arbitrationKey());
         assertEquals(before.surfaceY(c.x(),c.z(),100),after.surfaceY(c.x(),c.z(),100));
      }
   }

   @Test @org.junit.jupiter.api.Timeout(15)
   void denseRegionalCoordinateMapsDoNotUseQuadraticImmutableMapConstruction() {
      var park=feature("dense-park",OsmSiteFeature.Kind.PARK,rect(.25,.25,448.25,448.25));
      var composed=overlay(List.of(park),FLAT,CLEAR);
      assertEquals(SitePlan.Fallback.NONE,composed.planFor(park).fallback());
      assertTrue(composed.surfaceCells().size()>190_000);
      assertEquals(ArnisSiteLayout.Material.GRASS,composed.surfaceAt(X+200,Z+200));
      assertThrows(UnsupportedOperationException.class,()->composed.surfaceCells().clear());
   }

   private static OsmSiteFeature recipe(OsmSiteFeature geometry,String id,String surface,String name) {
      double[][] lons=new double[geometry.partCount()][],lats=new double[geometry.partCount()][];
      for(int r=0;r<lons.length;r++) {
         lons[r]=new double[geometry.pointCount(r)];lats[r]=new double[lons[r].length];
         for(int i=0;i<lons[r].length;i++){lons[r][i]=geometry.lonAt(r,i);lats[r][i]=geometry.latAt(r,i);}
      }
      return new OsmSiteFeature(id,geometry.kind(),geometry.areaEvidence(),"unknown",surface,0,lons,lats,Map.of("name",name));
   }

   private static CubeNetSiteOverlay overlay(List<OsmSiteFeature> features,SitePlan.Terrain terrain,SitePlan.Protection protection) {
      return CubeNetSiteOverlay.plan(features,MODEL,LAYOUT,FACE,terrain,protection,1,17);
   }
   private static void renderChunk(CubeNetSiteOverlay overlay,long key,CubeNetSiteOverlay.Palette<String> palette,Map<String,String> output) {
      int x=(int)(key>>32), z=(int)key;
      overlay.render((c,y,s)->{if(Math.floorDiv(c.x(),16)==x&&Math.floorDiv(c.z(),16)==z)output.put(blockKey(c,y),s);},palette,0,256);
   }
   private static String blockKey(FaceCell cell,int y) { return cell.face()+":"+cell.x()+":"+cell.z()+":"+y; }
   private record Write(FaceCell cell,int y,String state) { }
}
