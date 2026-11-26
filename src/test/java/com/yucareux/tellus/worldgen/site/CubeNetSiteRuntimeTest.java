package com.yucareux.tellus.worldgen.site;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.Gson;
import com.yucareux.tellus.world.data.geo.GeodeticBounds;
import com.yucareux.tellus.world.data.osm.TellusOsmSiteSource;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CubeNetSiteRuntimeTest {
   private static final SphereWorldModel MODEL = SphereWorldModel.forWorldScale(1);
   private static final CubeNetLayout LAYOUT = CubeNetLayout.standard(MODEL.config().faceBlocks());
   private static final CubeNetLayout.Face FACE = CubeNetLayout.Face.POS_Z;
   private static final int X = LAYOUT.faceSize() / 2 + 608, Z = LAYOUT.faceSize() / 2 + 400;
   private static final long SEED = 17;
   private static final SitePlan.Settings SETTINGS = SitePlan.Settings.defaults();
   private static final SitePlan.Protection CLEAR = (u,v) -> false;
   private static final SitePlan.Terrain FLAT = (u,v) -> new SitePlan.Sample(0, false, true);
   @TempDir Path temp;
   private int counter;

   @Test void oppositeChunkSeedsAndIndependentRuntimesUseTheSameFullComponentInputsAndGround() throws Exception {
      var source = source(List.of(feature("pitch", "pitch", 0, 0, 80, 36, Map.of("sport", "soccer"))), coverage(1000));
      List<List<GeodeticBounds>> aBounds = new ArrayList<>(), bBounds = new ArrayList<>();
      SitePlan.Terrain slope = (u,v) -> new SitePlan.Sample(Math.floorDiv((int)Math.floor(u) - X, 16), false, true);
      var a = runtime(source, (face, features, bounds) -> { aBounds.add(bounds); return new CubeNetSiteRuntime.Inputs(slope, CLEAR, List.of()); });
      var b = runtime(source, (face, features, bounds) -> { bBounds.add(bounds); return new CubeNetSiteRuntime.Inputs(slope, CLEAR, List.of()); });
      var left = a.regionForChunk(chunk(X + 2, Z + 2));
      var right = b.regionForChunk(chunk(X + 77, Z + 2));
      assertEquals(aBounds, bBounds, "canonical feature interaction windows, not requesting chunk envelopes");
      assertEquals(1, aBounds.size());
      assertEquals(1, left.overlays().size()); assertEquals(1, right.overlays().size());
      for (int z = Z + 2; z < Z + 34; z++) for (int x = X + 2; x < X + 78; x++) {
         assertEquals(left.groundYAt(x,z,-99), right.groundYAt(x,z,-99));
         assertEquals(left.surfaceAt(x,z), right.surfaceAt(x,z));
      }
      assertTrue(left.excludesVegetation(X + 20,Z + 20));
      assertThrows(UnsupportedOperationException.class, () -> left.overlays().clear());
   }

   @Test void aHoledEnclosingAreaDoesNotGiveInnerPitchDifferentComponentsAtOppositeEnds() throws Exception {
      double[][] outer=geoRing(FACE,new double[][]{{X-60.25,Z-60.25},{X+160.25,Z-60.25},{X+160.25,Z+100.25},{X-60.25,Z+100.25},{X-60.25,Z-60.25}});
      double[][] hole=geoRing(FACE,new double[][]{{X-32.25,Z-40.25},{X+120.25,Z-40.25},{X+120.25,Z+80.25},{X-32.25,Z+80.25},{X-32.25,Z-40.25}});
      var enclosure=Map.<String,Object>of("type","Feature","id","0-enclosure","properties",Map.of("source_tags",Map.of("leisure","park")),
         "geometry",Map.of("type","Polygon","coordinates",new double[][][]{outer,hole}));
      var source=source(List.of(enclosure,feature("1-pitch","pitch",0,0,80,30,Map.of("sport","soccer"))),coverage(1000));
      List<List<String>> aInputs=new ArrayList<>(),bInputs=new ArrayList<>();
      var a=runtime(source,(f,s,b)->{aInputs.add(s.stream().map(v->v.id()).sorted().toList());return new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of());});
      var b=runtime(source,(f,s,w)->{bInputs.add(s.stream().map(v->v.id()).sorted().toList());return new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of());});
      var left=a.regionForCell(FACE.index(),X+2,Z+2);
      var right=b.regionForCell(FACE.index(),X+77,Z+2);
      var outerRegion=b.regionForCell(FACE.index(),X-50,Z+8);
      assertEquals(aInputs,bInputs,"enclosing holes must not make component membership depend on which end was queried");
      assertEquals(List.of(List.of("0-enclosure","1-pitch")),aInputs);
      assertEquals(1,left.overlays().size());assertEquals(1,right.overlays().size());assertEquals(1,outerRegion.overlays().size());
      assertSame(right.overlays().get(0),outerRegion.overlays().get(0));
      assertEquals(left.groundYAt(X+20,Z+10,99),right.groundYAt(X+20,Z+10,99));
      assertEquals(left.surfaceAt(X+20,Z+10),right.surfaceAt(X+20,Z+10));
   }

   @Test void explicitTrackHoleAndInnerPitchShareOneCanonicalOverlayFromEitherRegion() throws Exception {
      double[][] outer=geoRing(FACE,new double[][]{{X-35.25,Z-35.25},{X+115.25,Z-35.25},{X+115.25,Z+65.25},{X-35.25,Z+65.25},{X-35.25,Z-35.25}});
      double[][] hole=geoRing(FACE,new double[][]{{X-25.25,Z-25.25},{X+105.25,Z-25.25},{X+105.25,Z+55.25},{X-25.25,Z+55.25},{X-25.25,Z-25.25}});
      var track=Map.<String,Object>of("type","Feature","id","track","properties",Map.of("source_tags",Map.of("leisure","track","sport","running")),
         "geometry",Map.of("type","Polygon","coordinates",new double[][][]{outer,hole}));
      var source=source(List.of(track,feature("pitch","pitch",0,0,80,30,Map.of("sport","soccer"))),coverage(1000));
      List<List<GeodeticBounds>> insideBounds=new ArrayList<>(),outsideBounds=new ArrayList<>();
      var inside=runtime(source,(f,s,b)->{assertEquals(2,s.size());insideBounds.add(b);return new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of());});
      var outside=runtime(source,(f,s,b)->{assertEquals(2,s.size());outsideBounds.add(b);return new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of());});
      var pitchRegion=inside.regionForCell(FACE.index(),X+40,Z+10);
      var trackRegion=outside.regionForCell(FACE.index(),X-30,Z+10);
      assertEquals(insideBounds,outsideBounds);assertEquals(1,pitchRegion.overlays().size());assertEquals(1,trackRegion.overlays().size());
      assertTrue(pitchRegion.diagnostics().isEmpty(),pitchRegion.diagnostics().toString());
      var plans=pitchRegion.overlays().get(0).plans();assertEquals(2,plans.size());
      assertTrue(plans.stream().allMatch(SitePlan::flattened));assertEquals(plans.get(0).platformY(),plans.get(1).platformY());
      assertEquals(pitchRegion.surfaceAt(X+40,Z+10),trackRegion.surfaceAt(X+40,Z+10));
      assertEquals(pitchRegion.groundYAt(X+40,Z+10,100),trackRegion.groundYAt(X+40,Z+10,100));
      assertEquals(1,inside.regionForCell(FACE.index(),X-30,Z+10).overlays().size());
   }

   @Test void intersectingSitesAndOverlappingTransitionsArePreparedAsOneCanonicalComponent() throws Exception {
      var source = source(List.of(feature("left", "pitch", 0,0,32,24, Map.of("sport","tennis")),
         feature("overlap", "park", 20,8,55,36, Map.of()),
         feature("adjacent", "parking", 56,8,76,32, Map.of())), coverage(1000));
      AtomicInteger calls = new AtomicInteger();
      var runtime = runtime(source, (face, features, bounds) -> {
         assertEquals(3, features.size()); calls.incrementAndGet();
         return new CubeNetSiteRuntime.Inputs(FLAT, CLEAR, List.of());
      });
      var a = runtime.regionForCell(FACE.index(),X+2,Z+2);
      var b = runtime.regionForCell(FACE.index(),X+70,Z+10);
      assertEquals(1,calls.get()); assertSame(a.overlays().get(0),b.overlays().get(0));
      assertEquals(3,a.overlays().get(0).plans().size());
      assertEquals(1,runtime.cachedComponents());
   }

   @Test void disconnectedCandidatesInOneChunkHaveIndependentComponentBudgets() throws Exception {
      var source = source(List.of(feature("left", "park", -28,-2,-23,3,Map.of()),
         feature("right", "park", 23,-2,28,3,Map.of())),coverage(1000));
      var limits = new CubeNetSitePreparation.Limits(0,1,100_000,4);
      var runtime = new CubeNetSiteRuntime(source,MODEL,LAYOUT,1,SEED,new SitePlan.Settings(128,8,0),
         (face,features,bounds) -> { assertEquals(1,features.size()); return new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of()); },
         limits,16,1_048_576);
      var region = runtime.regionForChunk(chunk(X,Z));
      assertEquals(2,region.overlays().size(), "maxFeatures=1 belongs to each canonical component, not chunk discovery");
      assertEquals(2,runtime.cachedComponents());
      assertNotNull(region.surfaceAt(X-26,Z)); assertNotNull(region.surfaceAt(X+25,Z));
   }

   @Test void zeroGroundIsARealOverrideAndProtectionStillWins() throws Exception {
      var source=source(List.of(feature("court","pitch",0,0,48,30,Map.of("sport","tennis"))),coverage(1000));
      var runtime=runtime(source,(face,features,bounds)->new CubeNetSiteRuntime.Inputs(FLAT,(u,v)->u==X+10,
         List.of(new SitePlan.Anchor(X+3,Z+3,0))));
      var region=runtime.regionForCell(FACE.index(),X+5,Z+5);
      assertEquals(0,region.groundYAt(X+5,Z+5,55));
      assertDoesNotThrow(() -> region.requireVerticalRange(-1, 4));
      assertThrows(IllegalStateException.class, () -> region.requireVerticalRange(1, 8));
      assertEquals(55,region.groundYAt(X+10,Z+5,55));
      assertNull(region.surfaceAt(X+10,Z+5)); assertFalse(region.excludesVegetation(X+10,Z+5));
      assertTrue(region.fixturesAt(X+10,Z+5).isEmpty());
      for(var overlay:region.overlays()) for(var fixture:overlay.fixtures()) {
         assertNotEquals(X+10,fixture.cell().x());
         assertEquals(overlay.fixtures().stream().filter(f->f.cell().equals(fixture.cell())).toList(),
            region.fixturesAt(fixture.cell().x(),fixture.cell().z()));
      }
   }

   @Test void aLaterComponentCoverageGapThrowsWithoutPlanningOrCachingPartialFeatures() throws Exception {
      var source=source(List.of(feature("long-pitch","pitch",0,0,240,30,Map.of("sport","soccer"))),coverage(100));
      AtomicInteger calls=new AtomicInteger();
      var runtime=runtime(source,(face,features,bounds)->{calls.incrementAndGet();return new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of());});
      var failure=assertThrows(CubeNetSiteRuntime.SiteUnavailableException.class,()->runtime.regionForCell(FACE.index(),X+2,Z+2));
      assertEquals("INCOMPLETE_COVERAGE",failure.code()); assertEquals(source.revision(),failure.sourceRevision());
      assertEquals(0,calls.get()); assertEquals(0,runtime.cachedComponents());
      assertEquals(1L,runtime.statistics().get("failures"));
   }

   @Test void componentBudgetFailuresAreTheSameAtEitherEndOfTheFeature() throws Exception {
      var source=source(List.of(feature("long","pitch",0,0,80,30,Map.of("sport","soccer"))),coverage(1000));
      var limits=new CubeNetSitePreparation.Limits(6,256,100,1024);
      var a=new CubeNetSiteRuntime(source,MODEL,LAYOUT,1,SEED,SETTINGS,(f,s,b)->{throw new AssertionError("budget failure planned terrain");},limits,16,1_048_576);
      var b=new CubeNetSiteRuntime(source,MODEL,LAYOUT,1,SEED,SETTINGS,(f,s,w)->{throw new AssertionError("budget failure planned terrain");},limits,16,1_048_576);
      var left=assertThrows(CubeNetSiteRuntime.SiteUnavailableException.class,()->a.regionForCell(FACE.index(),X+2,Z+2));
      var right=assertThrows(CubeNetSiteRuntime.SiteUnavailableException.class,()->b.regionForCell(FACE.index(),X+77,Z+2));
      assertEquals("AREA_LIMIT",left.code()); assertEquals(left.code(),right.code());
      assertEquals(0,a.cachedComponents()); assertEquals(0,b.cachedComponents());
   }

   @Test void cacheHitSamplesNothingAndClearRebuildsWithTheSameResult() throws Exception {
      var source=source(List.of(feature("cached","pitch",0,0,48,30,Map.of("sport","soccer"))),coverage(1000));
      AtomicInteger calls=new AtomicInteger(), samples=new AtomicInteger();
      var runtime=runtime(source,(face,features,bounds)->{calls.incrementAndGet();return new CubeNetSiteRuntime.Inputs((u,v)->{samples.incrementAndGet();return FLAT.sample(u,v);},CLEAR,List.of());});
      var original=runtime.regionForCell(FACE.index(),X+2,Z+2);
      int first=samples.get();
      var cached=runtime.regionForCell(FACE.index(),X+40,Z+2);
      assertSame(original.overlays().get(0),cached.overlays().get(0)); assertEquals(first,samples.get()); assertEquals(1,calls.get());
      assertTrue(runtime.cachedCells()>0); runtime.clear(); assertEquals(0,runtime.cachedComponents()); assertEquals(0,runtime.cachedCells());
      var rebuilt=runtime.regionForCell(FACE.index(),X+40,Z+2);
      assertNotSame(original.overlays().get(0),rebuilt.overlays().get(0)); assertEquals(2,calls.get());
      assertEquals(original.groundYAt(X+10,Z+10,99),rebuilt.groundYAt(X+10,Z+10,99));
      assertEquals(original.surfaceAt(X+10,Z+10),rebuilt.surfaceAt(X+10,Z+10));
   }

   @Test void cacheEntryAndCellBudgetsAreBounded() throws Exception {
      var source=source(List.of(feature("a","park",0,0,10,10,Map.of()),feature("b","park",250,0,260,10,Map.of())),coverage(1000));
      var runtime=new CubeNetSiteRuntime(source,MODEL,LAYOUT,1,SEED,SETTINGS,(f,s,b)->new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of()),
         CubeNetSitePreparation.Limits.defaults(),1,10_000);
      runtime.regionForCell(FACE.index(),X+2,Z+2); runtime.regionForCell(FACE.index(),X+252,Z+2);
      assertEquals(1,runtime.cachedComponents()); assertTrue(runtime.cachedCells()<=10_000);
      var uncached=new CubeNetSiteRuntime(source,MODEL,LAYOUT,1,SEED,SETTINGS,(f,s,b)->new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of()),
         CubeNetSitePreparation.Limits.defaults(),1,1);
      assertFalse(uncached.regionForCell(FACE.index(),X+2,Z+2).overlays().isEmpty()); assertEquals(0,uncached.cachedCells());
   }

   @Test void intentionalAllFallbackComponentsRemainVisibleWithoutAnySurfaceWrites() throws Exception {
      var source=source(List.of(feature("venue","stadium",0,0,24,24,Map.of()),feature("pool","swimming_pool",2,2,12,12,Map.of())),coverage(1000));
      var runtime=runtime(source,(f,s,b)->new CubeNetSiteRuntime.Inputs((u,v)->{throw new AssertionError("unsupported site sampled terrain");},CLEAR,List.of()));
      var region=runtime.regionForCell(FACE.index(),X+4,Z+4);
      assertEquals(1,region.overlays().size());assertEquals(2,region.diagnostics().size());
      assertTrue(region.diagnostics().stream().allMatch(s->s.contains("UNSUPPORTED")));
      assertEquals(123,region.groundYAt(X+4,Z+4,123));assertNull(region.surfaceAt(X+4,Z+4));
      assertTrue(region.fixturesAt(X+4,Z+4).isEmpty());assertFalse(region.excludesVegetation(X+4,Z+4));
      assertDoesNotThrow(()->region.requireVerticalRange(-64,320));
   }

   @Test void disabledAndCoveredEmptySourcesHaveEmptyRegionsWithoutFactoryCalls() throws Exception {
      String game=System.getProperty("tellus.gameDir"),manifest=System.getProperty(TellusOsmSiteSource.MANIFEST_PROPERTY);
      TellusOsmSiteSource disabled;
      try {
         System.setProperty("tellus.gameDir",temp.resolve("disabled").toString());System.clearProperty(TellusOsmSiteSource.MANIFEST_PROPERTY);
         disabled=new TellusOsmSiteSource();
      } finally {restore("tellus.gameDir",game);restore(TellusOsmSiteSource.MANIFEST_PROPERTY,manifest);}
      for(var source:List.of(disabled,source(List.of(),coverage(1000)))) {
         var runtime=runtime(source,(f,s,b)->{throw new AssertionError("empty runtime prepared inputs");});
         var region=runtime.regionForCell(FACE.index(),X,Z);
         assertTrue(region.overlays().isEmpty()); assertEquals(0,region.groundYAt(X,Z,0));assertNull(region.surfaceAt(X,Z));
         assertFalse(region.excludesVegetation(X,Z));assertTrue(region.fixturesAt(X,Z).isEmpty());
      }
   }

   @Test void physicalMarginAdaptsToScaleAndInvalidAddressesAreRejected() throws Exception {
      var source=source(List.of(),coverage(1000));
      var runtime=runtime(source,(f,s,b)->new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of()));
      assertTrue(runtime.limits().marginMeters()>=SETTINGS.transitionWidth());
      assertTrue(runtime.limits().marginMeters()>CubeNetSitePreparation.Limits.defaults().marginMeters());
      assertThrows(IllegalArgumentException.class,()->runtime.regionForCell(FACE.index(),-1,Z));
      assertThrows(IllegalArgumentException.class,()->new CubeNetSiteRuntime(source,MODEL,LAYOUT,2,SEED,SETTINGS,(f,s,b)->new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of())));
      var model=SphereWorldModel.forWorldScale(4);var layout=CubeNetLayout.standard(model.config().faceBlocks());
      var scaled=new CubeNetSiteRuntime(source,model,layout,4,SEED,SETTINGS,(f,s,b)->new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of()));
      assertTrue(scaled.limits().marginMeters()>=SETTINGS.transitionWidth()*4);
   }

   @Test void parkVegetationIsPreservedByPurposeEvenWithAnExplicitHardSurface() throws Exception {
      var source=source(List.of(feature("park","park",0,0,24,24,Map.of("surface","asphalt"))),coverage(1000));
      var region=runtime(source,(f,s,b)->new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of())).regionForCell(FACE.index(),X+2,Z+2);
      assertEquals(ArnisSiteLayout.Material.GRAY_CONCRETE,region.surfaceAt(X+2,Z+2));
      assertFalse(region.excludesVegetation(X+2,Z+2));
   }

   @Test void antimeridianDiscoveryFailsExplicitlyBeforeInputPreparation() throws Exception {
      var source=source(List.of(),new GeodeticBounds(-89,-180,89,180));
      var runtime=runtime(source,(f,s,b)->{throw new AssertionError("wrapped source prepared inputs");});
      var dateline = MODEL.chunkForGeo(new SphereWorldModel.GeoPoint(0, 180, 0));
      var failure=assertThrows(CubeNetSiteRuntime.SiteUnavailableException.class,
         ()->runtime.regionForChunk(dateline));
      assertEquals("UNSUPPORTED_BOUNDS",failure.code());assertEquals(0,runtime.cachedComponents());
   }

   @Test void simultaneousRequestsPrepareOneOverlayForTheSameComponent() throws Exception {
      var source=source(List.of(feature("shared","pitch",0,0,80,30,Map.of("sport","soccer"))),coverage(1000));
      AtomicInteger calls=new AtomicInteger();
      var runtime=runtime(source,(f,s,b)->{calls.incrementAndGet();return new CubeNetSiteRuntime.Inputs(FLAT,CLEAR,List.of());});
      var executor=java.util.concurrent.Executors.newFixedThreadPool(2);
      try {
         var left=executor.submit(()->runtime.regionForCell(FACE.index(),X+2,Z+2));
         var right=executor.submit(()->runtime.regionForCell(FACE.index(),X+77,Z+2));
         assertSame(left.get(10,java.util.concurrent.TimeUnit.SECONDS).overlays().get(0),right.get(10,java.util.concurrent.TimeUnit.SECONDS).overlays().get(0));
         assertEquals(1,calls.get());
      } finally {executor.shutdownNow();}
   }

   @Test void unsupportedCrossFaceComponentIsNeverIndependentlyAveraged() throws Exception {
      int edge=LAYOUT.faceSize();
      double[][] ring=geoRing(FACE,new double[][]{{edge-8.25,Z+.25},{edge+8.25,Z+.25},{edge+8.25,Z+24.25},{edge-8.25,Z+24.25},{edge-8.25,Z+.25}});
      var point=MODEL.continuedSurfacePoint(FACE.index(),edge-4,Z+8);
      var source=source(List.of(geoFeature("cross-face","pitch",ring,Map.of("sport","soccer"))),GeodeticBounds.around(point,1000));
      var runtime=runtime(source,(f,s,b)->new CubeNetSiteRuntime.Inputs((u,v)->{throw new AssertionError("cross-face terrain was sampled");},CLEAR,List.of()));
      var exception=assertThrows(CubeNetSiteRuntime.SiteUnavailableException.class,()->runtime.regionForCell(FACE.index(),edge-4,Z+8));
      assertEquals("CROSS_FACE",exception.code());assertEquals(0,runtime.cachedComponents());
   }

   private CubeNetSiteRuntime runtime(TellusOsmSiteSource source,CubeNetSiteRuntime.InputsFactory factory) {
      return new CubeNetSiteRuntime(source,MODEL,LAYOUT,1,SEED,SETTINGS,factory);
   }
   private static SphereWorldModel.SphereChunkAddress chunk(int x,int z) {return new SphereWorldModel.SphereChunkAddress(FACE.index(),Math.floorDiv(x,16),Math.floorDiv(z,16));}
   private static GeodeticBounds coverage(double radius) {return GeodeticBounds.around(MODEL.exactSurfacePoint(FACE.index(),X+8,Z+8),radius);}
   private TellusOsmSiteSource source(List<Map<String,Object>> features,GeodeticBounds coverage) throws Exception {
      Path payload=temp.resolve("source-"+counter+++".json");byte[] bytes=new Gson().toJson(Map.of("type","FeatureCollection","features",features)).getBytes(java.nio.charset.StandardCharsets.UTF_8);Files.write(payload,bytes);
      var item=Map.of("id","whole-query","path",payload.getFileName().toString(),"sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),
         "coverage",List.of(coverage.south(),coverage.west(),coverage.north(),coverage.east()),"complete",true);
      Path manifest=temp.resolve("manifest-"+counter+++".json");Files.writeString(manifest,new Gson().toJson(Map.of("schemaVersion",1,"packages",List.of(item))));
      return TellusOsmSiteSource.load(manifest);
   }
   private static Map<String,Object> feature(String id,String leisure,double x1,double z1,double x2,double z2,Map<String,String> tags) {
      return geoFeature(id,leisure,geoRing(FACE,new double[][]{{X+x1+.25,Z+z1+.25},{X+x2+.25,Z+z1+.25},{X+x2+.25,Z+z2+.25},{X+x1+.25,Z+z2+.25},{X+x1+.25,Z+z1+.25}}),tags);
   }
   private static Map<String,Object> geoFeature(String id,String leisure,double[][] ring,Map<String,String> extra) {
      var tags=new java.util.HashMap<>(extra);
      if ("parking".equals(leisure)) tags.put("amenity", "parking"); else tags.put("leisure",leisure);
      return Map.of("type","Feature","id",id,"properties",Map.of("source_tags",tags),"geometry",Map.of("type","Polygon","coordinates",new double[][][]{ring}));
   }
   private static double[][] geoRing(CubeNetLayout.Face face,double[][] nativeRing) {
      double[][] points=new double[nativeRing.length][2];
      for(int i=0;i<points.length;i++){var point=MODEL.continuedSurfacePoint(face.index(),nativeRing[i][0],nativeRing[i][1]);points[i]=new double[]{point.longitude(),point.latitude()};}
      return points;
   }
   private static void restore(String key,String value){if(value==null)System.clearProperty(key);else System.setProperty(key,value);}
}
