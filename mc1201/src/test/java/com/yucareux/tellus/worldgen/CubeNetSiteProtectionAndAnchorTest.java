package com.yucareux.tellus.worldgen;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.Lifecycle;
import com.yucareux.tellus.integration.distant_horizons.managed.ManagedTerrainNetworkPolicy;
import com.yucareux.tellus.world.data.osm.OsmBuildingFeature;
import com.yucareux.tellus.world.data.osm.OsmBuildingKind;
import com.yucareux.tellus.world.data.osm.OsmBuildingMetadata;
import com.yucareux.tellus.world.data.osm.OsmSiteFeature;
import com.yucareux.tellus.world.data.osm.RoadClass;
import com.yucareux.tellus.world.data.osm.RoadFeature;
import com.yucareux.tellus.world.data.osm.RoadMode;
import com.yucareux.tellus.world.data.osm.TellusOsmSiteSource;
import com.yucareux.tellus.worldgen.building.BuildingHeightPlan;
import com.yucareux.tellus.worldgen.building.BuildingProfile;
import com.yucareux.tellus.worldgen.building.TellusBuildingProfiles;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereChunkSampler;
import com.yucareux.tellus.worldgen.global.SphereSingularityPolicy;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime;
import com.yucareux.tellus.worldgen.site.SitePlan;
import com.yucareux.tellus.worldgen.tree.TellusProceduralTreeGenerator;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Native ProtoChunk tests for Task B1 (hard-site vegetation write guard across chunk borders)
 * and Task B3 (automatic road-deck & building-threshold elevation anchors in prepareSiteInputs).
 */
@Timeout(60)
class CubeNetSiteProtectionAndAnchorTest {
   private static final int MIN_Y = 0;
   private static final int HEIGHT = 160;
   private static final int SEA_LEVEL = 64;
   private static final int NATURAL_Y = 80;
   private static final String[] PROPERTY_NAMES = {
      "tellus.gameDir", "tellus.configDir", "tellus.overture.release", "tellus.sites.manifest"
   };
   private static final String[] PREVIOUS = new String[PROPERTY_NAMES.length];
   @TempDir static Path gameDir;
   @TempDir Path tempDir;
   private static net.minecraft.core.HolderLookup.RegistryLookup<Biome> biomeLookup;
   private static Registry<Biome> biomeRegistry;
   private static Holder<Biome> forest;
   private int sourceSeq;

   @BeforeAll
   static void bootstrap() {
      for (int i = 0; i < PROPERTY_NAMES.length; i++) PREVIOUS[i] = System.getProperty(PROPERTY_NAMES[i]);
      System.setProperty("tellus.gameDir", gameDir.toString());
      System.setProperty("tellus.configDir", gameDir.resolve("config").toString());
      System.setProperty("tellus.overture.release", "2026-06-17.0");
      System.clearProperty("tellus.sites.manifest");
      SharedConstants.tryDetectVersion();
      Bootstrap.bootStrap();
      biomeLookup = VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME);
      var mapped = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
      biomeLookup.listElements().forEach(ref -> mapped.register(ref.key(), ref.value(), Lifecycle.stable()));
      forest = mapped.getHolderOrThrow(Biomes.FOREST);
      biomeRegistry = mapped.freeze();
   }

   @AfterAll
   static void restoreProperties() {
      for (int i = 0; i < PROPERTY_NAMES.length; i++) {
         if (PREVIOUS[i] == null) System.clearProperty(PROPERTY_NAMES[i]);
         else System.setProperty(PROPERTY_NAMES[i], PREVIOUS[i]);
      }
   }

   @Test
   void neighborChunkProceduralTreeCanopyIsBlockedOverHardSiteInBothChunkOrders() throws Exception {
      SphereWorldModel model = SphereWorldModel.forWorldScale(1.0);
      CubeNetLayout layout = CubeNetLayout.standard(model.config().faceBlocks());
      int u0 = Math.floorDiv(layout.faceSize() / 2, 16) * 16 + 512;
      int v0 = Math.floorDiv(layout.faceSize() / 2, 16) * 16 + 512;
      // Pitch sits inside [u0+18, u0+46] x [v0+18, v0+46] (chunks (1,1)..(2,2)).
      // Find a deterministic procedural tree anchor in neighbor chunk (cx=0, cz=1) within 2 blocks of u0+18.
      long faceSeed = 0L ^ (long)CubeNetLayout.Face.POS_Z.index() * 0x9E3779B97F4A7C15L;
      int cellSize = TellusProceduralTreeGenerator.PLACEMENT_CELL_SIZE;
      int treeU = -1, treeV = -1;
      for (int cz = Math.floorDiv(v0 + 18, cellSize); cz <= Math.floorDiv(v0 + 44, cellSize); cz++) {
         for (int cx = Math.floorDiv(u0, cellSize) - 1; cx <= Math.floorDiv(u0 + 17, cellSize); cx++) {
            var anchor = TellusProceduralTreeGenerator.anchorForCell(cx, cz, faceSeed);
            if (anchor.worldX() >= u0 + 14 && anchor.worldX() <= u0 + 15
               && anchor.worldZ() >= v0 + 20 && anchor.worldZ() <= v0 + 42) {
               treeU = anchor.worldX();
               treeV = anchor.worldZ();
               break;
            }
         }
         if (treeU >= 0) break;
      }
      assertTrue(treeU >= 0, "expected a deterministic procedural tree anchor adjacent to the pitch border");

      double minU = u0 + 18.25, maxU = u0 + 46.25;
      double minV = v0 + 18.25, maxV = v0 + 46.25;
      TellusOsmSiteSource siteSource = writeSiteSource(model, CubeNetLayout.Face.POS_Z,
         List.of(siteGeoJson("hard-pitch", "pitch", Map.of("sport", "soccer", "surface", "clay"),
            model, CubeNetLayout.Face.POS_Z, minU, minV, maxU, maxV)),
         u0 - 256, v0 - 256, u0 + 256, v0 + 256);

      try (var ignored = ManagedTerrainNetworkPolicy.cacheOnly()) {
         TreeScene forward = runTreeScene(siteSource, model, layout, u0, v0, treeU, treeV, false);
         TreeScene reverse = runTreeScene(siteSource, model, layout, u0, v0, treeU, treeV, true);

         // Verify tree placed outside the pitch (trunk and leaves exist outside).
         int outsideLogs = 0, outsideLeaves = 0;
         for (int y = NATURAL_Y + 1; y < MIN_Y + HEIGHT; y++) {
            for (int v = v0; v < v0 + 64; v++) for (int u = u0; u < u0 + 18; u++) {
               BlockState s = forward.at(u, y, v);
               if (isLog(s)) outsideLogs++;
               if (s.getBlock() instanceof LeavesBlock) outsideLeaves++;
            }
         }
         assertTrue(outsideLogs > 0, "neighbor-chunk tree trunk outside hard site must be placed");
         assertTrue(outsideLeaves > 0, "neighbor-chunk tree leaves outside hard site must survive");

         // Verify ZERO vegetation blocks were written above the hard site (inside [u0+19..u0+45] x [v0+19..v0+45]).
         for (int v = v0 + 19; v <= v0 + 45; v++) for (int u = u0 + 19; u <= u0 + 45; u++) {
            for (int y = NATURAL_Y + 1; y < MIN_Y + HEIGHT; y++) {
               BlockState state = forward.at(u, y, v);
               assertFalse(isVegetation(state),
                  "overhanging tree vegetation leaked onto hard site at u=" + u + ",y=" + y + ",v=" + v + ": " + state);
            }
         }

         // Forward and reverse chunk generation order must match block-for-block.
         for (int idx = 0; idx < forward.chunks.length; idx++) {
            ProtoChunk a = forward.chunks[idx];
            ProtoChunk b = reverse.chunks[idx];
            ChunkPos pos = a.getPos();
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) for (int y = MIN_Y; y < MIN_Y + HEIGHT; y++) {
               BlockPos bp = new BlockPos(pos.getMinBlockX() + x, y, pos.getMinBlockZ() + z);
               assertEquals(a.getBlockState(bp), b.getBlockState(bp),
                  "chunk-order mismatch at " + bp);
            }
         }
      }
   }

   @Test
   void vanillaWrapperBlocksFoliageOnHardSitePermitsParkCanopyAndPreservesUndergroundAndCleanup() throws Exception {
      SphereWorldModel model = SphereWorldModel.forWorldScale(1.0);
      CubeNetLayout layout = CubeNetLayout.standard(model.config().faceBlocks());
      int u0 = Math.floorDiv(layout.faceSize() / 2, 16) * 16 + 512;
      int v0 = Math.floorDiv(layout.faceSize() / 2, 16) * 16 + 512;
      var pitchJson = siteGeoJson("pitch", "pitch", Map.of("sport", "soccer", "surface", "clay"),
         model, CubeNetLayout.Face.POS_Z, u0 + 2.25, v0 + 2.25, u0 + 14.25, v0 + 14.25);
      var parkJson = siteGeoJson("park", "park", Map.of(),
         model, CubeNetLayout.Face.POS_Z, u0 + 18.25, v0 + 2.25, u0 + 30.25, v0 + 14.25);
      TellusOsmSiteSource siteSource = writeSiteSource(model, CubeNetLayout.Face.POS_Z,
         List.of(pitchJson, parkJson), u0 - 256, v0 - 256, u0 + 256, v0 + 256);

      try (var ignored = ManagedTerrainNetworkPolicy.cacheOnly()) {
         CubeNetChunkGenerator generator = createGenerator(true,
            (point, res) -> new SphereChunkSampler.SurfaceData(NATURAL_Y - SEA_LEVEL, MountainSurfaceRules.ESA_TREE_COVER));
         CubeNetSiteRuntime runtime = new CubeNetSiteRuntime(siteSource, model, layout, 1.0, 0L, SitePlan.Settings.defaults(),
            (face, features, cov) -> new CubeNetSiteRuntime.Inputs(
               (u, v) -> new SitePlan.Sample(NATURAL_Y, false, true), (u, v) -> false, List.of()));
         generator.setSiteRuntimeForTesting(runtime);

         Map<ChunkPos, ProtoChunk> chunkMap = new LinkedHashMap<>();
         for (int cx = 0; cx < 2; cx++) {
            ChunkPos pos = chunkPosForFace(layout, CubeNetLayout.Face.POS_Z, u0 + cx * 16, v0);
            ProtoChunk chunk = new ProtoChunk(pos, UpgradeData.EMPTY, LevelHeightAccessor.create(MIN_Y, HEIGHT), biomeRegistry, null);
            chunk.setStatus(ChunkStatus.BIOMES);
            generator.fillFromNoise(Runnable::run, null, null, null, chunk).join();
            chunkMap.put(pos, chunk);
         }

         WorldGenLevel rawLevel = multiChunkLevel(chunkMap);
         Method guardMethod = CubeNetChunkGenerator.class.getDeclaredMethod("guardSiteVegetationLevel", WorldGenLevel.class);
         guardMethod.setAccessible(true);
         WorldGenLevel guarded = (WorldGenLevel)guardMethod.invoke(generator, rawLevel);

         BlockPos pitchCenter = worldPos(layout, CubeNetLayout.Face.POS_Z, u0 + 8, NATURAL_Y + 1, v0 + 8);
         BlockPos pitchHighLeaf = worldPos(layout, CubeNetLayout.Face.POS_Z, u0 + 8, NATURAL_Y + 40, v0 + 8);
         BlockPos pitchUnderground = worldPos(layout, CubeNetLayout.Face.POS_Z, u0 + 8, NATURAL_Y - 12, v0 + 8);
         BlockPos parkCenter = worldPos(layout, CubeNetLayout.Face.POS_Z, u0 + 24, NATURAL_Y + 1, v0 + 8);

         // Hard site blocks vegetation at y >= surfaceY.
         assertFalse(guarded.setBlock(pitchCenter, Blocks.OAK_LOG.defaultBlockState(), 2));
         assertFalse(guarded.setBlock(pitchCenter.above(), Blocks.OAK_LEAVES.defaultBlockState(), 2));
         assertFalse(guarded.setBlock(pitchCenter, Blocks.GRASS.defaultBlockState(), 2));
         assertFalse(guarded.setBlock(pitchCenter, Blocks.VINE.defaultBlockState(), 2));
         assertFalse(guarded.setBlock(pitchCenter, Blocks.BAMBOO.defaultBlockState(), 2));
         assertFalse(guarded.setBlock(pitchCenter, Blocks.SUGAR_CANE.defaultBlockState(), 2));
         assertFalse(guarded.setBlock(pitchCenter, Blocks.MOSS_CARPET.defaultBlockState(), 2));
         assertFalse(guarded.setBlock(pitchCenter, Blocks.PINK_PETALS.defaultBlockState(), 2));
         assertFalse(guarded.setBlock(pitchCenter, Blocks.SEAGRASS.defaultBlockState(), 2));
         assertTrue(rawLevel.getBlockState(pitchCenter).isAir());

         // Underground cave vegetation below siteSurfaceY is NOT blocked.
         assertTrue(guarded.setBlock(pitchUnderground, Blocks.GLOW_LICHEN.defaultBlockState(), 2));
         assertTrue(rawLevel.getBlockState(pitchUnderground).is(Blocks.GLOW_LICHEN));

         // Park site allows vegetation/canopy.
         assertTrue(guarded.setBlock(parkCenter, Blocks.OAK_LOG.defaultBlockState(), 2));
         assertTrue(guarded.setBlock(parkCenter.above(), Blocks.OAK_LEAVES.defaultBlockState(), 2));
         assertTrue(guarded.setBlock(parkCenter.above(2), Blocks.POPPY.defaultBlockState(), 2));
         assertTrue(rawLevel.getBlockState(parkCenter).is(Blocks.OAK_LOG));
         assertTrue(rawLevel.getBlockState(parkCenter.above()).is(Blocks.OAK_LEAVES));

         // placeCubeNetSiteDetails clears stray high canopy up to surfaceY + 48 on hard site, while leaving park intact.
         rawLevel.setBlock(pitchHighLeaf, Blocks.OAK_LEAVES.defaultBlockState(), 2);
         for (ProtoChunk chunk : chunkMap.values()) generator.placeCubeNetSiteDetails(chunk);
         assertTrue(rawLevel.getBlockState(pitchHighLeaf).isAir(), "hard site cleanup must clear canopy up to surfaceY+48");
         assertTrue(rawLevel.getBlockState(parkCenter.above()).is(Blocks.OAK_LEAVES), "park leaves must remain untouched");
      }
   }

   @Test
   void prepareSiteInputsDerivesDeterministicRoadAndBuildingAnchorsWithoutCycle() throws Exception {
      SphereWorldModel model = SphereWorldModel.forWorldScale(1.0);
      CubeNetLayout layout = CubeNetLayout.standard(model.config().faceBlocks());
      int u0 = Math.floorDiv(layout.faceSize() / 2, 16) * 16 + 512;
      int v0 = Math.floorDiv(layout.faceSize() / 2, 16) * 16 + 512;

      // Terrain slopes upward on the east side: u < u0+29 -> 80, u >= u0+29 -> 83.
      // Road at u0+31.5 with width=2m rasterizes to u0+31..u0+32, directly adjacent to pitch [u0+4..u0+30].
      SphereChunkSampler.PointSampler sampler = (point, res) -> {
         var block = model.blockForGeo(point);
         int rawY = block.blockX() >= u0 + 29 ? 83 : 80;
         return new SphereChunkSampler.SurfaceData(rawY - SEA_LEVEL, 30);
      };

      var pitchSource = writeSiteSource(model, CubeNetLayout.Face.POS_Z,
         List.of(siteGeoJson("road-pitch", "pitch", Map.of("sport", "soccer", "surface", "clay"),
            model, CubeNetLayout.Face.POS_Z, u0 + 4.25, v0 + 4.25, u0 + 30.25, v0 + 24.25)),
         u0 - 256, v0 - 256, u0 + 256, v0 + 256);
      RoadFeature normalRoad = roadOnFace(model, CubeNetLayout.Face.POS_Z, 1001L, RoadMode.NORMAL, 0,
         u0 + 31.5, v0 + 2.5, u0 + 31.5, v0 + 26.5);

      try (var ignored = ManagedTerrainNetworkPolicy.cacheOnly()) {
         CubeNetChunkGenerator forwardGen = createGenerator(false, sampler);
         CubeNetChunkGenerator reverseGen = createGenerator(false, sampler);
         // Production prepareSiteInputs invoked inside CubeNetSiteRuntime without calling siteRuntime().
         CubeNetSiteRuntime forwardRuntime = new CubeNetSiteRuntime(pitchSource, model, layout, 1.0, 0L, SitePlan.Settings.defaults(),
            (face, features, cov) -> forwardGen.prepareSiteInputs(face, features, List.of(), List.of(normalRoad), List.of(), List.of()));
         CubeNetSiteRuntime reverseRuntime = new CubeNetSiteRuntime(pitchSource, model, layout, 1.0, 0L, SitePlan.Settings.defaults(),
            (face, features, cov) -> reverseGen.prepareSiteInputs(face, features, List.of(), List.of(normalRoad), List.of(), List.of()));
         forwardGen.setSiteRuntimeForTesting(forwardRuntime);
         reverseGen.setSiteRuntimeForTesting(reverseRuntime);

         List<ChunkPos> positions = List.of(
            chunkPosForFace(layout, CubeNetLayout.Face.POS_Z, u0, v0),
            chunkPosForFace(layout, CubeNetLayout.Face.POS_Z, u0 + 16, v0),
            chunkPosForFace(layout, CubeNetLayout.Face.POS_Z, u0, v0 + 16),
            chunkPosForFace(layout, CubeNetLayout.Face.POS_Z, u0 + 16, v0 + 16)
         );
         Map<ChunkPos, ProtoChunk> forwardChunks = fillChunks(forwardGen, positions, false);
         Map<ChunkPos, ProtoChunk> reverseChunks = fillChunks(reverseGen, positions, true);

         var region = forwardRuntime.regionForCell(CubeNetLayout.Face.POS_Z.index(), u0 + 10, v0 + 10);
         assertEquals(1, region.overlays().size());
         SitePlan plan = region.overlays().get(0).plans().get(0);
         assertEquals(SitePlan.Fallback.NONE, plan.fallback());
         assertEquals(84, plan.platformY(), "site must align to adjacent NORMAL road deck Y = 83 + 1");
         assertChunksEqual(forwardChunks, reverseChunks);

         // Building-threshold anchor test: pedestrian occupies [u0+4..u0+29]; ground-contact building at [u0+30..u0+39] (rawGroundY=83 -> floorY=84 -> threshold ground=83).
         OsmBuildingFeature building = buildingOnFace(model, CubeNetLayout.Face.POS_Z, 2001L,
            u0 + 30.25, v0 + 6.25, u0 + 40.25, v0 + 22.25);
         var pedestrianSource = writeSiteSource(model, CubeNetLayout.Face.POS_Z,
            List.of(siteGeoJson("plaza", "pedestrian", Map.of(),
               model, CubeNetLayout.Face.POS_Z, u0 + 4.25, v0 + 4.25, u0 + 30.25, v0 + 24.25)),
            u0 - 256, v0 - 256, u0 + 256, v0 + 256);
         CubeNetChunkGenerator bldgGen = createGenerator(false, sampler);
         CubeNetSiteRuntime bldgRuntime = new CubeNetSiteRuntime(pedestrianSource, model, layout, 1.0, 0L, SitePlan.Settings.defaults(),
            (face, features, cov) -> bldgGen.prepareSiteInputs(face, features, List.of(building), List.of(), List.of(), List.of()));
         bldgGen.setSiteRuntimeForTesting(bldgRuntime);
         var bldgRegion = bldgRuntime.regionForCell(CubeNetLayout.Face.POS_Z.index(), u0 + 10, v0 + 10);
         assertEquals(1, bldgRegion.overlays().size());
         SitePlan bldgPlan = bldgRegion.overlays().get(0).plans().get(0);
         assertEquals(SitePlan.Fallback.NONE, bldgPlan.fallback());
         BuildingProfile profile = TellusBuildingProfiles.resolveProfile(building, 1.0, null, true);
         int expectedFloorY = BuildingHeightPlan.forBuilding(83, building, profile, 1.0).floorY();
         assertEquals(expectedFloorY - 1, bldgPlan.platformY(), "pedestrian site must align to building threshold floorY - 1");
      }
   }

   @Test
   void prepareSiteInputsAggregatesConflictingEdgesAndIgnoresBridgesAndExtremeOutliers() throws Exception {
      SphereWorldModel model = SphereWorldModel.forWorldScale(1.0);
      CubeNetLayout layout = CubeNetLayout.standard(model.config().faceBlocks());
      int u0 = Math.floorDiv(layout.faceSize() / 2, 16) * 16 + 512;
      int v0 = Math.floorDiv(layout.faceSize() / 2, 16) * 16 + 512;

      // West road terrain = 81 (deck=82, raster u0+2..u0+5), East road terrain = 83 (deck=84, raster u0+28..u0+31), middle = 80.
      SphereChunkSampler.PointSampler multiEdgeSampler = (point, res) -> {
         var block = model.blockForGeo(point);
         int y = block.blockX() <= u0 + 5 ? 81 : block.blockX() >= u0 + 28 ? 83 : 80;
         return new SphereChunkSampler.SurfaceData(y - SEA_LEVEL, 30);
      };
      var siteSource = writeSiteSource(model, CubeNetLayout.Face.POS_Z,
         List.of(siteGeoJson("multi-edge-pitch", "pitch", Map.of("sport", "soccer", "surface", "clay"),
            model, CubeNetLayout.Face.POS_Z, u0 + 5.25, v0 + 5.25, u0 + 27.25, v0 + 25.25)),
         u0 - 256, v0 - 256, u0 + 256, v0 + 256);

      RoadFeature westRoad = roadOnFace(model, CubeNetLayout.Face.POS_Z, 3001L, RoadMode.NORMAL, 0,
         u0 + 3.5, v0 + 4.5, u0 + 3.5, v0 + 26.5);
      RoadFeature eastRoad = roadOnFace(model, CubeNetLayout.Face.POS_Z, 3002L, RoadMode.NORMAL, 0,
         u0 + 29.5, v0 + 4.5, u0 + 29.5, v0 + 26.5);
      RoadFeature bridgeOverpass = roadOnFace(model, CubeNetLayout.Face.POS_Z, 3003L, RoadMode.BRIDGE, 1,
         u0 + 16.5, v0 + 2.5, u0 + 16.5, v0 + 28.5);

      try (var ignored = ManagedTerrainNetworkPolicy.cacheOnly()) {
         CubeNetChunkGenerator gen = createGenerator(false, multiEdgeSampler);
         CubeNetSiteRuntime runtime = new CubeNetSiteRuntime(siteSource, model, layout, 1.0, 0L, SitePlan.Settings.defaults(),
            (face, features, cov) -> gen.prepareSiteInputs(face, features, List.of(), List.of(westRoad, eastRoad, bridgeOverpass), List.of(), List.of()));
         var region = runtime.regionForCell(CubeNetLayout.Face.POS_Z.index(), u0 + 10, v0 + 10);
         SitePlan plan = region.overlays().get(0).plans().get(0);
         assertEquals(SitePlan.Fallback.NONE, plan.fallback(), "conflicting multi-edge roads + bridge must not trigger ANCHOR_CONFLICT");
         assertTrue(plan.platformY() >= 82 && plan.platformY() <= 84,
            "platform must resolve within normal road elevations, ignoring bridge: got " + plan.platformY());

         // Extreme steep outlier NORMAL road beyond cut/fill limit: natural pitch = 80, protected road cells along [u0+3..u0+4, v0+6..v0+24] at 105 (deck = 106).
         RoadFeature outlierRoad = roadOnFace(model, CubeNetLayout.Face.POS_Z, 3004L, RoadMode.NORMAL, 0,
            u0 + 4.0, v0 + 4.5, u0 + 4.0, v0 + 26.5);
         SphereChunkSampler.PointSampler outlierSampler = (point, res) -> {
            var block = model.blockForGeo(point);
            boolean onRoadRidge = block.blockX() >= u0 + 3 && block.blockX() <= u0 + 4
               && block.blockZ() >= v0 + 6 && block.blockZ() <= v0 + 24;
            int y = onRoadRidge ? 105 : 80;
            return new SphereChunkSampler.SurfaceData(y - SEA_LEVEL, 30);
         };
         CubeNetChunkGenerator outlierGen = createGenerator(false, outlierSampler);
         CubeNetSiteRuntime outlierRuntime = new CubeNetSiteRuntime(siteSource, model, layout, 1.0, 0L, SitePlan.Settings.defaults(),
            (face, features, cov) -> outlierGen.prepareSiteInputs(face, features, List.of(), List.of(outlierRoad), List.of(), List.of()));
         var outlierRegion = outlierRuntime.regionForCell(CubeNetLayout.Face.POS_Z.index(), u0 + 10, v0 + 10);
         SitePlan outlierPlan = outlierRegion.overlays().get(0).plans().get(0);
         assertEquals(SitePlan.Fallback.NONE, outlierPlan.fallback(), "extreme outlier road must not cause CUT_FILL_LIMIT");
         assertEquals(80, outlierPlan.platformY(), "site must fall back to natural median grading when auto-anchor exceeds cut/fill");
      }
   }

   private TreeScene runTreeScene(TellusOsmSiteSource siteSource, SphereWorldModel model, CubeNetLayout layout,
      int u0, int v0, int treeU, int treeV, boolean reversed) throws Exception {
      SphereChunkSampler.PointSampler sampler = (point, res) -> {
         var block = model.blockForGeo(point);
         int cover = block.blockX() == treeU && block.blockZ() == treeV ? MountainSurfaceRules.ESA_TREE_COVER : 30;
         return new SphereChunkSampler.SurfaceData(NATURAL_Y - SEA_LEVEL, cover);
      };
      CubeNetChunkGenerator generator = createGenerator(true, sampler);
      CubeNetSiteRuntime runtime = new CubeNetSiteRuntime(siteSource, model, layout, 1.0, 0L, SitePlan.Settings.defaults(),
         (face, features, cov) -> new CubeNetSiteRuntime.Inputs(
            (u, v) -> new SitePlan.Sample(NATURAL_Y, false, true), (u, v) -> false, List.of()));
      generator.setSiteRuntimeForTesting(runtime);

      Map<ChunkPos, ProtoChunk> chunkMap = new LinkedHashMap<>();
      ProtoChunk[] ordered = new ProtoChunk[16];
      int i = 0;
      for (int cz = 0; cz < 4; cz++) for (int cx = 0; cx < 4; cx++) {
         ChunkPos pos = chunkPosForFace(layout, CubeNetLayout.Face.POS_Z, u0 + cx * 16, v0 + cz * 16);
         ProtoChunk chunk = new ProtoChunk(pos, UpgradeData.EMPTY, LevelHeightAccessor.create(MIN_Y, HEIGHT), biomeRegistry, null);
         chunk.setStatus(ChunkStatus.BIOMES);
         chunkMap.put(pos, chunk);
         ordered[i++] = chunk;
      }

      Method placeTrees = CubeNetChunkGenerator.class.getDeclaredMethod("placeCubeNetTrees", WorldGenLevel.class, ChunkAccess.class);
      placeTrees.setAccessible(true);
      for (int k = 0; k < ordered.length; k++) {
         ProtoChunk chunk = ordered[reversed ? ordered.length - 1 - k : k];
         generator.fillFromNoise(Runnable::run, null, null, null, chunk).join();
      }
      for (int k = 0; k < ordered.length; k++) {
         ProtoChunk chunk = ordered[reversed ? ordered.length - 1 - k : k];
         generator.placeCubeNetSiteDetails(chunk);
         placeTrees.invoke(generator, regionLevel(chunkMap, chunk.getPos()), chunk);
      }
      return new TreeScene(layout, ordered, chunkMap);
   }

   private static CubeNetChunkGenerator createGenerator(boolean customTrees, SphereChunkSampler.PointSampler sampler) throws Exception {
      JsonObject json = CubeNetBiomeSource.Settings.CODEC.encodeStart(JsonOps.INSTANCE, CubeNetBiomeSource.Settings.DEFAULT)
         .result().orElseThrow().getAsJsonObject();
      json.addProperty("random_biomes", false);
      json.addProperty("cave_generation", false);
      json.addProperty("deep_dark", false);
      json.addProperty("buildings", false);
      json.addProperty("roads", false);
      json.addProperty("custom_trees", customTrees);
      CubeNetBiomeSource.Settings settings = CubeNetBiomeSource.Settings.CODEC.parse(JsonOps.INSTANCE, json).result().orElseThrow();
      FixedBiomeSource fallback = new FixedBiomeSource(forest);
      CubeNetBiomeSource biomeSource = new CubeNetBiomeSource(biomeLookup, 1.0, 1,
         SphereSingularityPolicy.DEFAULT_CONFIG, fallback,
         (p, r) -> new SphereChunkSampler.SurfaceData(NATURAL_Y - SEA_LEVEL, MountainSurfaceRules.ESA_TREE_COVER),
         (p, r, w) -> new CubeNetBiomeSource.ClimateData("Cfa", null),
         (p, s) -> CubeNetBiomeSource.WaterData.dry(), settings);
      Constructor<CubeNetChunkGenerator> ctor = CubeNetChunkGenerator.class.getDeclaredConstructor(
         net.minecraft.world.level.biome.BiomeSource.class, FixedBiomeSource.class, double.class, int.class, int.class, int.class,
         SphereSingularityPolicy.Config.class, SphereChunkSampler.PointSampler.class, int.class, int.class, int.class, boolean.class);
      ctor.setAccessible(true);
      return ctor.newInstance(biomeSource, fallback, 1.0, SEA_LEVEL, MIN_Y, HEIGHT,
         SphereSingularityPolicy.DEFAULT_CONFIG, sampler, 1, 1, 1, false);
   }

   private static Map<ChunkPos, ProtoChunk> fillChunks(CubeNetChunkGenerator generator, List<ChunkPos> positions, boolean reversed) {
      Map<ChunkPos, ProtoChunk> map = new LinkedHashMap<>();
      for (int i = 0; i < positions.size(); i++) {
         ChunkPos pos = positions.get(reversed ? positions.size() - 1 - i : i);
         ProtoChunk chunk = new ProtoChunk(pos, UpgradeData.EMPTY, LevelHeightAccessor.create(MIN_Y, HEIGHT), biomeRegistry, null);
         chunk.setStatus(ChunkStatus.BIOMES);
         generator.fillFromNoise(Runnable::run, null, null, null, chunk).join();
         generator.placeCubeNetSiteDetails(chunk);
         map.put(pos, chunk);
      }
      return map;
   }

   private static void assertChunksEqual(Map<ChunkPos, ProtoChunk> aMap, Map<ChunkPos, ProtoChunk> bMap) {
      assertEquals(aMap.keySet(), bMap.keySet());
      for (ChunkPos pos : aMap.keySet()) {
         ProtoChunk a = aMap.get(pos), b = bMap.get(pos);
         for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) for (int y = MIN_Y; y < MIN_Y + HEIGHT; y++) {
            BlockPos bp = new BlockPos(pos.getMinBlockX() + x, y, pos.getMinBlockZ() + z);
            assertEquals(a.getBlockState(bp), b.getBlockState(bp), "chunk mismatch at " + bp);
         }
      }
   }

   private static WorldGenLevel multiChunkLevel(Map<ChunkPos, ProtoChunk> chunks) {
      return regionLevel(chunks, null);
   }

   private static WorldGenLevel regionLevel(Map<ChunkPos, ProtoChunk> chunks, ChunkPos center) {
      return (WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(), new Class<?>[]{WorldGenLevel.class},
         (proxy, method, args) -> {
            return switch (method.getName()) {
               case "getBlockState" -> {
                  BlockPos p = (BlockPos)args[0];
                  ProtoChunk c = chunks.get(new ChunkPos(p));
                  yield c != null ? c.getBlockState(p) : Blocks.AIR.defaultBlockState();
               }
               case "setBlock" -> {
                  BlockPos p = (BlockPos)args[0];
                  BlockState s = (BlockState)args[1];
                  if (p.getY() < MIN_Y || p.getY() >= MIN_Y + HEIGHT) yield false;
                  ChunkPos cp = new ChunkPos(p);
                  if (center != null && (Math.abs(cp.x - center.x) > 1 || Math.abs(cp.z - center.z) > 1)) yield false;
                  ProtoChunk c = chunks.get(cp);
                  if (c == null) yield false;
                  c.setBlockState(p, s, false);
                  yield true;
               }
               case "ensureCanWrite" -> {
                  BlockPos p = (BlockPos)args[0];
                  ChunkPos cp = new ChunkPos(p);
                  yield chunks.containsKey(cp) && (center == null || Math.abs(cp.x - center.x) <= 1 && Math.abs(cp.z - center.z) <= 1);
               }
               case "getBiome" -> forest;
               case "getMinBuildHeight", "getMinY" -> MIN_Y;
               case "getMaxBuildHeight", "getMaxY" -> MIN_Y + HEIGHT;
               case "getHeight" -> MIN_Y + HEIGHT;
               case "isInsideBuildHeight" -> {
                  BlockPos p = (BlockPos)args[0];
                  yield p.getY() >= MIN_Y && p.getY() < MIN_Y + HEIGHT;
               }
               case "isOutsideBuildHeight" -> {
                  BlockPos p = (BlockPos)args[0];
                  yield p.getY() < MIN_Y || p.getY() >= MIN_Y + HEIGHT;
               }
               case "toString" -> "CubeNetSiteProtectionAndAnchorTest.WorldGenLevel";
               case "hashCode" -> System.identityHashCode(proxy);
               case "equals" -> proxy == args[0];
               default -> throw new UnsupportedOperationException(method.toString());
            };
         });
   }

   private static ChunkPos chunkPosForFace(CubeNetLayout layout, CubeNetLayout.Face face, int u, int v) {
      var planar = layout.toPlanar(new CubeNetLayout.FacePoint(face, u + 0.5, v + 0.5));
      return new ChunkPos(Math.floorDiv((int)Math.floor(planar.x()), 16), Math.floorDiv((int)Math.floor(planar.z()), 16));
   }

   private static BlockPos worldPos(CubeNetLayout layout, CubeNetLayout.Face face, int u, int y, int v) {
      var planar = layout.toPlanar(new CubeNetLayout.FacePoint(face, u + 0.5, v + 0.5));
      return new BlockPos((int)Math.floor(planar.x()), y, (int)Math.floor(planar.z()));
   }

   private static boolean isLog(BlockState state) {
      return state.is(Blocks.OAK_LOG) || state.is(Blocks.BIRCH_LOG) || state.is(Blocks.SPRUCE_LOG) || state.is(Blocks.DARK_OAK_LOG);
   }

   private static boolean isVegetation(BlockState state) {
      return isLog(state) || state.getBlock() instanceof LeavesBlock || state.getBlock() instanceof BushBlock;
   }

   private static RoadFeature roadOnFace(SphereWorldModel model, CubeNetLayout.Face face, long wayId, RoadMode mode,
      int bridgeLevel, double u1, double v1, double u2, double v2) {
      var p1 = model.exactSurfacePoint(face.index(), u1, v1);
      var p2 = model.exactSurfacePoint(face.index(), u2, v2);
      return new RoadFeature(wayId, RoadClass.NORMAL, mode, bridgeLevel, "residential", null, null, 2.0,
         new double[]{p1.longitude(), p2.longitude()}, new double[]{p1.latitude(), p2.latitude()});
   }

   private static OsmBuildingFeature buildingOnFace(SphereWorldModel model, CubeNetLayout.Face face, long id,
      double minU, double minV, double maxU, double maxV) {
      double[][] corners = {{minU, minV}, {maxU, minV}, {maxU, maxV}, {minU, maxV}, {minU, minV}};
      double[] lons = new double[5], lats = new double[5];
      for (int i = 0; i < 5; i++) {
         var geo = model.exactSurfacePoint(face.index(), corners[i][0], corners[i][1]);
         lons[i] = geo.longitude();
         lats[i] = geo.latitude();
      }
      var metadata = new OsmBuildingMetadata("residential", "house", null, null, 1, null, null, null, null, null);
      return new OsmBuildingFeature(OsmBuildingKind.FOOTPRINT, id, null, false, metadata,
         6.0, 0.0, new double[][]{lons}, new double[][]{lats});
   }

   private static Map<String, Object> siteGeoJson(String id, String leisureOrAmenity, Map<String, String> extraTags,
      SphereWorldModel model, CubeNetLayout.Face face, double minU, double minV, double maxU, double maxV) {
      List<List<Double>> ring = new ArrayList<>();
      for (double[] corner : new double[][]{{minU, minV}, {maxU, minV}, {maxU, maxV}, {minU, maxV}, {minU, minV}}) {
         var geo = model.exactSurfacePoint(face.index(), corner[0], corner[1]);
         ring.add(List.of(geo.longitude(), geo.latitude()));
      }
      Map<String, String> tags = new LinkedHashMap<>();
      if ("parking".equals(leisureOrAmenity)) tags.put("amenity", "parking");
      else if ("pedestrian".equals(leisureOrAmenity)) {
         tags.put("highway", "pedestrian");
         tags.put("area", "yes");
      } else tags.put("leisure", leisureOrAmenity);
      tags.putAll(extraTags);
      return Map.of("type", "Feature", "id", id, "properties", Map.of("source_tags", tags),
         "geometry", Map.of("type", "Polygon", "coordinates", List.of(ring)));
   }

   private TellusOsmSiteSource writeSiteSource(SphereWorldModel model, CubeNetLayout.Face face,
      List<Map<String, Object>> features, int minU, int minV, int maxU, int maxV) throws Exception {
      Path dir = tempDir.resolve("site-pack-" + sourceSeq++);
      Files.createDirectories(dir);
      byte[] payload = new Gson().toJson(Map.of("type", "FeatureCollection", "features", features))
         .getBytes(StandardCharsets.UTF_8);
      Files.write(dir.resolve("sites.geojson"), payload);
      double south = Double.POSITIVE_INFINITY, west = south;
      double north = Double.NEGATIVE_INFINITY, east = north;
      for (int u : new int[]{minU, maxU}) for (int v : new int[]{minV, maxV}) {
         var geo = model.exactSurfacePoint(face.index(), u, v);
         south = Math.min(south, geo.latitude()); north = Math.max(north, geo.latitude());
         west = Math.min(west, geo.longitude()); east = Math.max(east, geo.longitude());
      }
      var pack = Map.of("id", "site-pack", "path", "sites.geojson", "status", "available", "complete", true,
         "coverage", List.of(south, west, north, east),
         "sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload)));
      Files.writeString(dir.resolve("manifest.json"), new Gson().toJson(Map.of("schemaVersion", 1, "packages", List.of(pack))));
      return TellusOsmSiteSource.load(dir.resolve("manifest.json"));
   }

   private record TreeScene(CubeNetLayout layout, ProtoChunk[] chunks, Map<ChunkPos, ProtoChunk> chunkMap) {
      BlockState at(int u, int y, int v) {
         BlockPos bp = worldPos(layout, CubeNetLayout.Face.POS_Z, u, y, v);
         return chunkMap.get(new ChunkPos(bp)).getBlockState(bp);
      }
   }
}
