package com.yucareux.tellus.worldgen;

import com.google.common.base.Preconditions;
import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.datafixers.util.Either;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.yucareux.tellus.world.data.canopy.TellusCanopyHeightSource;
import com.yucareux.tellus.worldgen.tree.TellusProceduralTreeGenerator;
import com.yucareux.tellus.worldgen.global.CubeNetAddressAdapter;
import com.yucareux.tellus.worldgen.global.CubeNetApronResolver;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.CubeNetSeamTransform;
import com.yucareux.tellus.worldgen.global.CubeNetRemoteProjection;
import com.yucareux.tellus.worldgen.global.SphereChunkSampler;
import com.yucareux.tellus.worldgen.global.SphereColumnContext;
import com.yucareux.tellus.worldgen.global.SphereSingularityPolicy;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import com.yucareux.tellus.worldgen.global.CubeNetFeatureRasterizer;
import com.yucareux.tellus.worldgen.global.CubeNetRoadProfile;
import com.yucareux.tellus.worldgen.global.CubeNetRoadOverlay;
import com.yucareux.tellus.worldgen.global.CubeNetRoadProfileCache;
import com.yucareux.tellus.worldgen.global.CubeNetRoadUnavailableException;
import com.yucareux.tellus.world.data.osm.OsmBuildingFeature;
import com.yucareux.tellus.world.data.osm.OsmStreetLightFeature;
import com.yucareux.tellus.world.data.osm.RoadFeature;
import com.yucareux.tellus.world.data.osm.RoadAreaFeature;
import com.yucareux.tellus.world.data.osm.RoadClass;
import com.yucareux.tellus.world.data.osm.RoadMode;
import com.yucareux.tellus.world.data.osm.RoadPointKind;
import com.yucareux.tellus.world.data.osm.RoadSurfaceStyle;
import com.yucareux.tellus.world.data.osm.TellusOsmInfrastructureSource;
import com.yucareux.tellus.world.data.geo.GeodeticBounds;
import com.yucareux.tellus.worldgen.building.BuildingProfile;
import com.yucareux.tellus.worldgen.building.BuildingBlueprint;
import com.yucareux.tellus.worldgen.building.BuildingHeightPlan;
import com.yucareux.tellus.worldgen.building.CubeNetBuildingPlan;
import com.yucareux.tellus.worldgen.building.BuildingFloorPlan;
import com.yucareux.tellus.worldgen.building.TellusBuildingMaterials;
import com.yucareux.tellus.worldgen.building.TellusBuildingBlueprints;
import com.yucareux.tellus.worldgen.building.TellusBuildingInteriors;
import com.yucareux.tellus.worldgen.building.TellusBuildingProfiles;
import com.yucareux.tellus.worldgen.building.TellusBuildingFacade;
import com.yucareux.tellus.worldgen.arnis.ArnisBuildingRules;
import com.yucareux.tellus.worldgen.caves.CubeNetSphericalCaveSampler;
import com.yucareux.tellus.worldgen.caves.CubeNetSphericalCaveField;
import com.yucareux.tellus.worldgen.road.StreetLightModel;
import com.yucareux.tellus.worldgen.road.StreetLightPlanner;
import com.yucareux.tellus.worldgen.global.CubeNetFeatureProjector;
import com.yucareux.tellus.worldgen.landmark.LandmarkPlacement;
import com.yucareux.tellus.worldgen.landmark.TellusLandmarks;
import com.yucareux.tellus.world.realtime.TellusRealtimeState;
import com.yucareux.tellus.compat.MinecraftVersionCompat;
import com.yucareux.tellus.worldgen.UndergroundStructureExclusion;
import com.yucareux.tellus.world.data.osm.OsmQueryMode;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.Optional;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.IntBinaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.animal.axolotl.Axolotl;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.pieces.PiecesContainer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

/**
 * One Level backed by a planar cube-net view. The six face samplers remain the
 * authority for terrain; ordinary planar chunks and derived cut-edge apron
 * chunks both read canonical face columns. Movement ownership is handled by
 * CubeNetRuntime.
 */
public final class CubeNetChunkGenerator extends ChunkGenerator implements CubeNetLodSurface, WaterSourceConversionGuard, TellusGeodeticPosition,
   com.yucareux.tellus.worldgen.runtime.TellusNativeProductionOwner {
   private final com.yucareux.tellus.worldgen.runtime.TellusNativeProductionPipeline production =
      new com.yucareux.tellus.worldgen.runtime.TellusNativeProductionPipeline("cube-net");
   @Override public com.yucareux.tellus.worldgen.runtime.TellusNativeProductionPipeline nativeProductionPipeline() { return production; }
   @Override public com.yucareux.tellus.worldgen.runtime.TellusGeneratorRuntime createNativeRuntimeAdapter() {
      return com.yucareux.tellus.worldgen.runtime.TellusMinecraft1201RuntimeFactories.create(this).orElseThrow();
   }
   /** Explicit opt-in bridge; default generation never invokes this entrypoint. */
   private final com.yucareux.tellus.worldgen.caves.CubeNetNativeUndergroundStage nativeUndergroundStage = new com.yucareux.tellus.worldgen.caves.CubeNetNativeUndergroundStage();

   public com.yucareux.tellus.worldgen.caves.CubeNetNativeUndergroundStage.Preparation prepareNativeUnderground(
      boolean enabled, net.minecraft.world.level.chunk.ProtoChunk chunk,
      net.minecraft.world.level.StructureManager structures,
      net.minecraft.core.Registry<net.minecraft.world.level.biome.Biome> biomes, long seed) {
      return prepareNativeUnderground(enabled, chunk, structures, biomes, seed,
         com.yucareux.tellus.worldgen.sample.SamplingResolution.exact(1), this.singularityConfig);
   }

   /**
    * Explicit opt-in capture; all target/config/profile guards precede source sampling.
    * Caller must quiesce native engine writers and source mutations. The later bridge
    * lease protects publication participants, not this source/target acquisition interval.
    */
   public com.yucareux.tellus.worldgen.caves.CubeNetNativeUndergroundStage.Preparation prepareNativeUnderground(
      boolean enabled, net.minecraft.world.level.chunk.ProtoChunk chunk,
      net.minecraft.world.level.StructureManager structures,
      net.minecraft.core.Registry<net.minecraft.world.level.biome.Biome> biomes, long seed,
      com.yucareux.tellus.worldgen.sample.SamplingResolution resolution,
      com.yucareux.tellus.worldgen.global.SphereSingularityPolicy.Config config) {
      if (!enabled || resolution == null || config == null)
         return nativeUndergroundStage.invalidPreparation("native underground disabled or missing resolution/config");
      if (!this.cubeNetCaves && !this.cubeNetOreVeins && !this.cubeNetGeologicalStonePatches)
         return nativeUndergroundStage.invalidPreparation("native underground features are disabled");
      if (resolution.kind() == com.yucareux.tellus.worldgen.sample.SamplingResolution.Kind.NON_BLOCKING)
         return nativeUndergroundStage.queuedPreparation("nonblocking native underground capture remains target/source cold");
      if (chunk == null || biomes == null || !config.equals(this.singularityConfig))
         return nativeUndergroundStage.invalidPreparation("native underground target/registry/config differs from generator");
      if (!this.nativeUndergroundSeedBound(seed))
         return nativeUndergroundStage.invalidPreparation("native underground generator/materializer seed is not bound");
      int minY = getMinY(), maxY = getMinY() + getGenDepth();
      try {
         Math.subtractExact(minY, this.seaLevel);
         Math.subtractExact(maxY - 1, this.seaLevel);
         var address = this.address(chunk.getPos()).orElse(null);
         if (address == null) return nativeUndergroundStage.invalidPreparation("native underground target is not canonical");
         com.yucareux.tellus.worldgen.caves.CubeNetNativeUndergroundStage.validateTargetForCapture(
            chunk, this.model, address, chunk.getPos().x, chunk.getPos().z, minY, maxY, config);
         var columns = undergroundColumns(chunk.getPos(), address);
         if (!this.nativeUndergroundSeedBound(seed))
            return nativeUndergroundStage.invalidPreparation("native underground seed changed during column capture");
         int[] halo = this.cubeNetGeologicalStonePatches
            ? captureUndergroundSurfaceHalo(chunk.getPos(), columns.surfaceSampler()) : null;
         if (!this.nativeUndergroundSeedBound(seed))
            return nativeUndergroundStage.invalidPreparation("native underground seed changed during halo capture");
         var exclusions = undergroundStructureExclusions(structures, chunk.getPos()).stream().map(b ->
            new com.yucareux.tellus.worldgen.caves.UndergroundStagePlan.Exclusion(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ(), b.carvingMargin(), b.blocksFeaturePlacement())).toList();
         var generation = new com.yucareux.tellus.worldgen.decision.TellusGenerationContext(seed, worldScale(), getSeaLevel(), getMinY(), getMinY() + getGenDepth());
         var flags = new com.yucareux.tellus.worldgen.caves.UndergroundStagePlan.Flags(cubeNetCaves, cubeNetCavesReachSurface, cubeNetOreVeins, cubeNetGeologicalStonePatches);
         if (!flags.anyEnabled()) return nativeUndergroundStage.invalidPreparation("native underground features are disabled");
         var request = new com.yucareux.tellus.worldgen.caves.UndergroundStagePlan.Request(generation, model, address, chunk.getPos().x, chunk.getPos().z, columns.surfaceY(), columns.floodGuardY(), columns.generationFloorY(), exclusions, halo, flags, "cube-generator-native-v2", resolution);
         if (!this.nativeUndergroundSeedBound(seed))
            return nativeUndergroundStage.invalidPreparation("native underground seed changed before detached preparation");
         var result = nativeUndergroundStage.prepare(true, chunk, request, biomes, config);
         if (!this.nativeUndergroundSeedBound(seed))
            return nativeUndergroundStage.invalidPreparation("native underground seed changed during detached preparation");
         return result;
      } catch (RuntimeException failure) {
         return nativeUndergroundStage.invalidPreparation("native underground capture failed: " + failure.getClass().getName());
      }
   }

   public com.yucareux.tellus.worldgen.caves.CubeNetNativeUndergroundStage.Preparation prepareNativeUnderground(
      boolean enabled, net.minecraft.world.level.chunk.ProtoChunk chunk,
      net.minecraft.world.level.StructureManager structures,
      net.minecraft.core.Registry<net.minecraft.world.level.biome.Biome> biomes, long seed,
      com.yucareux.tellus.worldgen.sample.SamplingResolution resolution) {
      return prepareNativeUnderground(enabled, chunk, structures, biomes, seed, resolution, this.singularityConfig);
   }

   private boolean nativeUndergroundSeedBound(long seed) {
      return this.worldSeed == seed && this.materializer.worldSeed() == seed;
   }

   private int[] captureUndergroundSurfaceHalo(ChunkPos pos, java.util.function.IntBinaryOperator sampler) {
      int[] halo = new int[400];
      for (int z = 0; z < 20; z++) for (int x = 0; x < 20; x++)
         halo[z * 20 + x] = sampler.applyAsInt(Math.addExact(pos.getMinBlockX(), x - 2), Math.addExact(pos.getMinBlockZ(), z - 2));
      return halo;
   }

   public com.yucareux.tellus.worldgen.caves.CubeNetNativeUndergroundStage.Preparation prepareNativeUnderground(
      boolean enabled, net.minecraft.world.level.chunk.ProtoChunk chunk,
      com.yucareux.tellus.worldgen.caves.UndergroundStagePlan.Request request,
      net.minecraft.core.Registry<net.minecraft.world.level.biome.Biome> biomes) {
      return prepareNativeUnderground(enabled, chunk, request, biomes, this.singularityConfig);
   }

   public com.yucareux.tellus.worldgen.caves.CubeNetNativeUndergroundStage.Preparation prepareNativeUnderground(
      boolean enabled, net.minecraft.world.level.chunk.ProtoChunk chunk,
      com.yucareux.tellus.worldgen.caves.UndergroundStagePlan.Request request,
      net.minecraft.core.Registry<net.minecraft.world.level.biome.Biome> biomes,
      com.yucareux.tellus.worldgen.global.SphereSingularityPolicy.Config config) {
      if (!enabled || request == null || config == null)
         return nativeUndergroundStage.invalidPreparation("native underground disabled or missing request/config");
      if (!this.cubeNetCaves && !this.cubeNetOreVeins && !this.cubeNetGeologicalStonePatches)
         return nativeUndergroundStage.invalidPreparation("native underground features are disabled");
      if (request.resolution().kind() == com.yucareux.tellus.worldgen.sample.SamplingResolution.Kind.NON_BLOCKING)
         return nativeUndergroundStage.queuedPreparation("nonblocking native underground preparation remains target cold");
      var generation = request.generation();
      var flags = new com.yucareux.tellus.worldgen.caves.UndergroundStagePlan.Flags(
         this.cubeNetCaves, this.cubeNetCavesReachSurface, this.cubeNetOreVeins, this.cubeNetGeologicalStonePatches);
      if (!config.equals(this.singularityConfig) || !request.model().config().equals(this.model.config())
         || !flags.equals(request.flags()) || !nativeUndergroundSeedBound(generation.worldSeed())
         || Double.compare(generation.worldScale(), worldScale()) != 0 || generation.seaLevel() != getSeaLevel()
         || generation.minY() != getMinY() || generation.maxYExclusive() != this.maxY())
         return nativeUndergroundStage.invalidPreparation("native underground request differs from generator profile/seed/config");
      var result = nativeUndergroundStage.prepare(true, chunk, request, biomes, config);
      return nativeUndergroundSeedBound(generation.worldSeed()) ? result
         : nativeUndergroundStage.invalidPreparation("native underground seed changed during detached preparation");
   }

   public com.yucareux.tellus.worldgen.caves.CubeNetUndergroundStageAdapter.ReplayResult replayNativeUnderground(
      boolean enabled, net.minecraft.world.level.chunk.ChunkAccess target,
      com.yucareux.tellus.worldgen.caves.CubeNetNativeUndergroundStage.Prepared prepared) {
      if (!enabled || prepared == null) return nativeUndergroundStage.replay(false, target, prepared);
      var generation = prepared.plan().request().generation();
      if (!nativeUndergroundSeedBound(generation.worldSeed())
         || Double.compare(generation.worldScale(), this.worldScale()) != 0
         || generation.seaLevel() != this.seaLevel || generation.minY() != this.minY
         || generation.maxYExclusive() != this.maxY())
         return nativeUndergroundStage.replay(false, target, prepared);
      return nativeUndergroundStage.replay(true, target, prepared, this.singularityConfig);
   }
   public static final int GEOMETRY_VERSION = 3;
   private static final float AXOLOTL_CHUNK_CHANCE = 0.55F;
   private static final float AXOLOTL_POND_CHANCE = 0.68F;
   private static final int MAX_AXOLOTLS_PER_CHUNK = 2;
   private static final int CUBE_NET_SHORELINE_MIN_CLIFF = 3;
   private static final BlockState CUBE_NET_ROAD_POINT_BASE = Blocks.STONE_BRICK_WALL.defaultBlockState();
   private static final BlockState CUBE_NET_ROAD_SIGNAL_POLE = Blocks.IRON_BARS.defaultBlockState();
   private static final BlockState CUBE_NET_ROAD_SIGNAL_HEAD = TellusBlockReferences.woolState("BLACK");
   private static final BlockState CUBE_NET_ROAD_SIGNAL_RED = TellusBlockReferences.concreteState("RED");
   private static final BlockState CUBE_NET_ROAD_SIGNAL_YELLOW = TellusBlockReferences.concreteState("YELLOW");
   private static final BlockState CUBE_NET_ROAD_SIGNAL_GREEN = TellusBlockReferences.concreteState("LIME");
   private static final BlockState CUBE_NET_ROAD_BUS_SIGN = TellusBlockReferences.woolState("BLUE");
   private static final BlockState CUBE_NET_ROAD_BUS_PANEL = TellusBlockReferences.woolState("WHITE");
   private static final BlockState CUBE_NET_ROAD_WASTE_BIN = Blocks.CAULDRON.defaultBlockState();
   private static final BlockState CUBE_NET_ROAD_RECYCLING_BIN = TellusBlockReferences.concreteState("GREEN");
   private static final BlockState CUBE_NET_ROAD_BICYCLE_RACK = Blocks.IRON_BARS.defaultBlockState();
   private static final BlockState CUBE_NET_ROAD_FOUNTAIN = Blocks.WATER_CAULDRON.defaultBlockState();
   private static final BlockState CUBE_NET_ROAD_BOLLARD = Blocks.COBBLESTONE_WALL.defaultBlockState();
   private static final Codec<BiomeSource> BIOME_SOURCE_CODEC = Codec.either(
      FixedBiomeSource.CODEC,
      CubeNetBiomeSource.CODEC.codec()
   ).xmap(
      either -> either.map(source -> (BiomeSource)source, source -> (BiomeSource)source),
      source -> source instanceof FixedBiomeSource fixed
         ? Either.left(fixed)
         : Either.right((CubeNetBiomeSource)source)
   );
   public static final Codec<CubeNetChunkGenerator> CODEC = RecordCodecBuilder.create(instance -> instance.group(
      Codec.intRange(GEOMETRY_VERSION, GEOMETRY_VERSION).fieldOf("geometry_version").forGetter(generator -> GEOMETRY_VERSION),
      Codec.STRING.fieldOf("mapping").forGetter(generator -> generator.model().mappingId()),
      Codec.DOUBLE.optionalFieldOf("excluded_radius_meters",
         SphereSingularityPolicy.DEFAULT_CONFIG.excludedRadiusMeters())
         .forGetter(generator -> generator.singularityConfig().excludedRadiusMeters()),
      Codec.DOUBLE.optionalFieldOf("transition_width_meters",
         SphereSingularityPolicy.DEFAULT_CONFIG.transitionWidthMeters())
         .forGetter(generator -> generator.singularityConfig().transitionWidthMeters()),
      BIOME_SOURCE_CODEC.fieldOf("biome_source").forGetter(ChunkGenerator::getBiomeSource),
      Codec.DOUBLE.fieldOf("world_scale").forGetter(CubeNetChunkGenerator::worldScale),
       Codec.INT.fieldOf("sea_level").forGetter(generator -> generator.configuredSeaLevel),
      Codec.intRange(-2032, 2016).fieldOf("min_y").forGetter(CubeNetChunkGenerator::getMinY),
      Codec.intRange(16, 4064).fieldOf("height").forGetter(CubeNetChunkGenerator::getGenDepth),
      Codec.intRange(0, 35).optionalFieldOf("experimental_apron_chunks", CubeNetViewCoverage.DEFAULT_APRON_CHUNKS)
         .forGetter(generator -> generator.apronWidthChunks),
      Codec.intRange(0, 256).optionalFieldOf("river_lake_shoreline_blend",
         EarthGeneratorSettings.DEFAULT.riverLakeShorelineBlend())
         .forGetter(generator -> generator.inlandShorelineRadius),
      Codec.intRange(0, 256).optionalFieldOf("ocean_shoreline_blend",
         EarthGeneratorSettings.DEFAULT.oceanShorelineBlend())
         .forGetter(generator -> generator.oceanShorelineRadius),
      Codec.BOOL.optionalFieldOf("shoreline_blend_cliff_limit",
         EarthGeneratorSettings.DEFAULT.shorelineBlendCliffLimit())
         .forGetter(generator -> generator.shorelineBlendCliffLimit)
    ).apply(instance, (version, mapping, excludedRadius, transitionWidth, biome, scale, sea, min, height,
       apronChunks, inlandShorelineRadius, oceanShorelineRadius, shorelineBlendCliffLimit) -> {
      if (!SphereWorldModel.MAPPING_ID.equals(mapping)) {
         throw new IllegalArgumentException("unsupported spherical mapping: " + mapping);
      }
      SphereSingularityPolicy.Config singularityConfig =
         new SphereSingularityPolicy.Config(excludedRadius, transitionWidth);
      if (biome instanceof CubeNetBiomeSource spherical
         && (Double.compare(spherical.worldScale(), scale) != 0
            || spherical.apronChunks() != apronChunks
            || !spherical.singularityConfig().equals(singularityConfig))) {
         throw new IllegalArgumentException("cube-net biome source does not match generator geometry");
      }
      FixedBiomeSource faceBiome = biome instanceof CubeNetBiomeSource spherical
         ? spherical.fallback()
         : (FixedBiomeSource)biome;
      return new CubeNetChunkGenerator(biome, faceBiome, scale, sea, min, height,
         singularityConfig, null, apronChunks, inlandShorelineRadius,
          oceanShorelineRadius, shorelineBlendCliffLimit);

   }));

    // Persist the constructor input, not the effective level with heightOffset
    // already applied. The legacy decoder and on-disk field schema stay unchanged.
    private final int configuredSeaLevel;
    private final int seaLevel;
   private final int minY;
   private final int height;
   private final SphereWorldModel model;
   private final CubeNetAddressAdapter adapter;
   private final CubeNetRemoteProjection remoteProjection;
   private final CubeNetApronResolver apronResolver;
   private final int apronWidthChunks;
   private final SphereFaceChunkGenerator[] faces;
   private final SphereTerrainMaterializer materializer;
   private final CubeNetInlandWaterResolver inlandWaterResolver;
   private final TellusLandmarks landmarks;
   private volatile long worldSeed;
   private final CubeNetSphericalCaveSampler cubeNetSphericalCaveSampler = new CubeNetSphericalCaveSampler();
   private volatile long sphericalCaveSeed = Long.MIN_VALUE;
   private volatile CubeNetSphericalCaveField sphericalCaveField;
   private final TellusStructurePolicy structurePolicy;
   private final boolean cubeNetCaves;
   private final boolean cubeNetOreVeins;
   private final boolean cubeNetGeologicalStonePatches;
   private final boolean cubeNetCavesReachSurface;
   private final int cubeNetUndergroundDepth;
   private final boolean cubeNetRoads;
   private final CubeNetRoadProfileCache roadProfiles = new CubeNetRoadProfileCache(2048);
   // Per-generator, bounded plans: every requesting chunk sees the whole same building.
   private final Map<CubeNetBuildingPlanKey, PreparedCubeNetBuilding> buildingPlans =
      new java.util.LinkedHashMap<>(16, 0.75F, true);
   private int buildingPlanCells;

   private final SphereChunkSampler.PointSampler roadPointSampler;
   private final boolean cubeNetBuildings;
   private final boolean cubeNetLakeFreezing;
   private final boolean cubeNetEnableWater;
   private final boolean cubeNetTeleportProgress;
   private final int cubeNetHeightOffset;
   private final double cubeNetTerrestrialHeightScale;
   private final double cubeNetOceanicHeightScale;
   private final boolean cubeNetCustomTrees;
   private final boolean cubeNetHugeRedMushrooms;
   private final boolean cubeNetClimateBasedBuiltUpTerrain;
   private static final boolean CUBE_NET_CAVES_DEFAULT = Boolean.parseBoolean(
      System.getProperty("tellus.cubeNet.caves", "true")
   );
   private static final boolean CUBE_NET_ORE_VEINS_DEFAULT = Boolean.parseBoolean(
      System.getProperty("tellus.cubeNet.oreVeins", "true")
   );
   private static final boolean CUBE_NET_GEOLOGICAL_STONE_DEFAULT = Boolean.parseBoolean(
      System.getProperty("tellus.cubeNet.geologicalStonePatches", "true")
   );
   private static final boolean CUBE_NET_CAVES_REACH_SURFACE_DEFAULT = Boolean.parseBoolean(
      System.getProperty("tellus.cubeNet.cavesReachSurface", "false")
   );
   private static final int CUBE_NET_UNDERGROUND_DEPTH_DEFAULT = Integer.getInteger(
      "tellus.cubeNet.undergroundDepth", 256
   );
   private static final boolean CUBE_NET_ROADS_DEFAULT = Boolean.parseBoolean(
      System.getProperty("tellus.cubeNet.roads", "true")
   );
   private static final boolean CUBE_NET_BUILDINGS_DEFAULT = Boolean.parseBoolean(
      System.getProperty("tellus.cubeNet.buildings", "true")
   );
   private static boolean resolveCaveGeneration(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().caveGeneration() : CUBE_NET_CAVES_DEFAULT;
   }

   private static boolean resolveOreVeins(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().oreVeins() : CUBE_NET_ORE_VEINS_DEFAULT;
   }

   private static boolean resolveGeologicalStonePatches(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().geologicalStonePatches() : CUBE_NET_GEOLOGICAL_STONE_DEFAULT;
   }

   private static boolean resolveCavesReachSurface(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().cavesReachSurface() : CUBE_NET_CAVES_REACH_SURFACE_DEFAULT;
   }

   private static int resolveUndergroundDepth(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().undergroundDepth() : CUBE_NET_UNDERGROUND_DEPTH_DEFAULT;
   }

   private static boolean resolveRoads(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().roads() : CUBE_NET_ROADS_DEFAULT;
   }

   private static boolean resolveBuildings(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().buildings() : CUBE_NET_BUILDINGS_DEFAULT;
   }

   private static boolean resolveLakeFreezing(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().lakeFreezing() : EarthGeneratorSettings.DEFAULT.lakeFreezing();
   }

   private static boolean resolveLavaPools(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().lavaPools() : EarthGeneratorSettings.DEFAULT.lavaPools();
   }

   private static boolean resolveGeodes(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().geodes() : EarthGeneratorSettings.DEFAULT.geodes();
   }

   private static boolean resolveEnableWater(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().enableWater() : EarthGeneratorSettings.DEFAULT.enableWater();
   }

   private static boolean resolveTeleportProgress(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().teleportProgress() : EarthGeneratorSettings.DEFAULT.teleportProgress();
   }

   private static int resolveHeightOffset(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().heightOffset() : EarthGeneratorSettings.DEFAULT.heightOffset();
   }

   private static double resolveTerrestrialHeightScale(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().terrestrialHeightScale() : EarthGeneratorSettings.DEFAULT.terrestrialHeightScale();
   }

   private static double resolveOceanicHeightScale(BiomeSource biomeSource) {
      return biomeSource instanceof CubeNetBiomeSource cubeNet
         ? cubeNet.settings().oceanicHeightScale() : EarthGeneratorSettings.DEFAULT.oceanicHeightScale();
   }

   private static TellusBiomeGenerationSettings.Settings cubeNetGenerationSettings(BiomeSource biomeSource) {
      boolean deepDark = biomeSource instanceof CubeNetBiomeSource cubeNetBiomeSource
         && cubeNetBiomeSource.settings().deepDark();
      // Vanilla ores and stone patches stay enabled: Cube-Net's own sampler only
      // adds copper/iron veins and granite/tuff, so filtering them would remove
      // most ore and rock types. The custom switches control only that sampler.
      return new TellusBiomeGenerationSettings.Settings(
         resolveCaveGeneration(biomeSource),
         true,
         true,
         resolveLavaPools(biomeSource),
         resolveGeodes(biomeSource),
         deepDark,
         false
      );
   }

   private final SphereSingularityPolicy.Config singularityConfig;
   private final SphereSingularityPolicy singularityPolicy;
   private final int inlandShorelineRadius;
   private final int oceanShorelineRadius;
   private final boolean shorelineBlendCliffLimit;

   public CubeNetChunkGenerator(FixedBiomeSource biome, double scale, int seaLevel, int minY, int height) {
      this((BiomeSource)biome, biome, scale, seaLevel, minY, height,
         SphereSingularityPolicy.DEFAULT_CONFIG, CubeNetViewCoverage.DEFAULT_APRON_CHUNKS);
   }

   CubeNetChunkGenerator(FixedBiomeSource biome, double scale, int seaLevel, int minY, int height,
      SphereChunkSampler.PointSampler pointSampler) {
      this((BiomeSource)biome, biome, scale, seaLevel, minY, height,
         SphereSingularityPolicy.DEFAULT_CONFIG, pointSampler, CubeNetViewCoverage.DEFAULT_APRON_CHUNKS);
   }

   CubeNetChunkGenerator(FixedBiomeSource biome, double scale, int seaLevel, int minY, int height,
      SphereChunkSampler.PointSampler pointSampler, int apronChunks) {
      this((BiomeSource)biome, biome, scale, seaLevel, minY, height,
         SphereSingularityPolicy.DEFAULT_CONFIG, pointSampler, apronChunks);
   }

   private CubeNetChunkGenerator(BiomeSource biome, FixedBiomeSource faceBiome, double scale, int seaLevel, int minY, int height,
      SphereSingularityPolicy.Config singularityConfig, int apronChunks) {
      this(biome, faceBiome, scale, seaLevel, minY, height, singularityConfig, null, apronChunks,
         EarthGeneratorSettings.DEFAULT.riverLakeShorelineBlend(),
         EarthGeneratorSettings.DEFAULT.oceanShorelineBlend(),
         EarthGeneratorSettings.DEFAULT.shorelineBlendCliffLimit());
   }

   private CubeNetChunkGenerator(BiomeSource biome, FixedBiomeSource faceBiome, double scale, int seaLevel, int minY, int height,
      SphereSingularityPolicy.Config singularityConfig, SphereChunkSampler.PointSampler pointSampler, int apronChunks) {
      this(biome, faceBiome, scale, seaLevel, minY, height, singularityConfig, pointSampler, apronChunks,
         EarthGeneratorSettings.DEFAULT.riverLakeShorelineBlend(),
         EarthGeneratorSettings.DEFAULT.oceanShorelineBlend(),
         EarthGeneratorSettings.DEFAULT.shorelineBlendCliffLimit());
   }

   private CubeNetChunkGenerator(BiomeSource biome, FixedBiomeSource faceBiome, double scale, int seaLevel, int minY, int height,
      SphereSingularityPolicy.Config singularityConfig, SphereChunkSampler.PointSampler pointSampler, int apronChunks,
      int inlandShorelineRadius, int oceanShorelineRadius, boolean shorelineBlendCliffLimit) {
      super(biome, holder -> TellusBiomeGenerationSettings.forBiome(holder, cubeNetGenerationSettings(biome)));
      this.structurePolicy = biome instanceof CubeNetBiomeSource cubeNet
          ? new TellusStructurePolicy(cubeNet.settings().structureToggles())
          : new TellusStructurePolicy(EarthGeneratorSettings.DEFAULT);
       this.cubeNetCaves = resolveCaveGeneration(biome);
      this.cubeNetOreVeins = resolveOreVeins(biome);
      this.cubeNetGeologicalStonePatches = resolveGeologicalStonePatches(biome);
      this.cubeNetCavesReachSurface = resolveCavesReachSurface(biome);
      this.cubeNetUndergroundDepth = resolveUndergroundDepth(biome);
      this.cubeNetRoads = resolveRoads(biome);
      this.cubeNetBuildings = resolveBuildings(biome);
      this.cubeNetLakeFreezing = resolveLakeFreezing(biome);
      this.cubeNetEnableWater = resolveEnableWater(biome);
      this.cubeNetTeleportProgress = resolveTeleportProgress(biome);
      this.cubeNetHeightOffset = resolveHeightOffset(biome);
      this.cubeNetTerrestrialHeightScale = resolveTerrestrialHeightScale(biome);
      this.cubeNetOceanicHeightScale = resolveOceanicHeightScale(biome);
      var travelSettings = biome instanceof CubeNetBiomeSource cubeNet ? cubeNet.settings() : CubeNetBiomeSource.Settings.DEFAULT;
      this.cubeNetCustomTrees = travelSettings.customTrees();
      this.cubeNetHugeRedMushrooms = travelSettings.hugeRedMushrooms();
      this.cubeNetClimateBasedBuiltUpTerrain = travelSettings.climateBasedBuiltUpTerrain();

      Preconditions.checkArgument(minY % 16 == 0 && height % 16 == 0 && height >= 16
         && minY >= -2032 && (long)minY + height <= 2032,
         "vertical range must be section-aligned within [-2032, 2032)");
       this.configuredSeaLevel = seaLevel;
       this.seaLevel = seaLevel + this.cubeNetHeightOffset - EarthGeneratorSettings.DEFAULT.heightOffset();
      this.minY = minY;
      this.height = height;
      this.model = SphereWorldModel.forWorldScale(scale);
      this.adapter = new CubeNetAddressAdapter(this.model);
      Preconditions.checkArgument(apronChunks >= 0 && apronChunks <= 35
         && apronChunks * 16 <= this.model.config().faceBlocks(), "apron width exceeds supported face size");
      this.apronWidthChunks = apronChunks;
      this.inlandShorelineRadius = inlandShorelineRadius;
      this.oceanShorelineRadius = oceanShorelineRadius;
      this.shorelineBlendCliffLimit = shorelineBlendCliffLimit;
      this.remoteProjection = new CubeNetRemoteProjection(this.adapter.layout(), apronChunks * 16.0);
      this.apronResolver = new CubeNetApronResolver(this.adapter.layout(), Math.max(16, apronChunks * 16));
      this.materializer = new SphereTerrainMaterializer(scale, this.seaLevel, this.cubeNetEnableWater,
         this.cubeNetTerrestrialHeightScale, this.cubeNetOceanicHeightScale, 0L);
      this.landmarks = TellusLandmarks.create(
         scale, this.cubeNetBuildings, this::surfaceYAtEarthCoordinate,
         (elevation, blockZ) -> this.materializer.height(elevation));
      this.singularityConfig = singularityConfig;
      this.singularityPolicy = new SphereSingularityPolicy(this.model, singularityConfig);
      TellusWorldgenSources.CubeNetSurfaceSampler surfaceSampler = pointSampler == null
         ? TellusWorldgenSources.cubeNetSurfaceSampler(this.model, this.seaLevel) : null;
      SphereChunkSampler.PointSampler effectivePointSampler = surfaceSampler == null
         ? pointSampler : surfaceSampler.pointSampler();
      this.roadPointSampler = Objects.requireNonNull(effectivePointSampler, "road point sampler");
      this.inlandWaterResolver = surfaceSampler == null ? null : surfaceSampler.inlandWater();
      this.faces = new SphereFaceChunkGenerator[CubeNetLayout.FACE_COUNT];
      for (CubeNetLayout.Face face : CubeNetLayout.Face.values()) {
         this.faces[face.index()] = new SphereFaceChunkGenerator(faceBiome, face.index(), scale, this.seaLevel, minY, height,
            effectivePointSampler, singularityConfig);
      }
   }

   /** Explicit opt-in vertical biome volume planner; no default lifecycle hook. */
   public com.yucareux.tellus.worldgen.decision.TellusBiomeVolumePlanner semanticBiomeVolumePlanner() {
      return com.yucareux.tellus.worldgen.decision.TellusBiomeVolumePlanner.fromResolver(request -> {
         var generation = request.generation();
         Runnable validateProfile = () -> {
            if (generation.worldSeed() != this.worldSeed || generation.seaLevel() != this.seaLevel
               || Double.compare(generation.worldScale(), this.worldScale()) != 0
               || generation.minY() != this.minY || generation.maxYExclusive() != this.maxY()
               || this.worldSeed != this.materializer.worldSeed()) {
               throw new IllegalArgumentException("Cube-Net biome volume differs from active generator profile/seed");
            }
         };
         validateProfile.run();
         for (var context : request.columns()) this.semanticBasePosition(context.targetCoordinate());
         net.minecraft.world.level.biome.BiomeResolver source = this.biomeSource instanceof CubeNetBiomeSource cubeNet
            ? cubeNet.semanticVolumeResolver()
            : (x, y, z, sampler) -> this.biomeSource.getNoiseBiome(x, y, z, sampler);
         return (context, quartX, quartY, quartZ) -> {
            validateProfile.run();
            var biome = source.getNoiseBiome(quartX, quartY, quartZ, Climate.empty());
            return biome.unwrapKey().map(key -> new com.yucareux.tellus.worldgen.decision.BiomeDecision(
               key.location().toString(), true)).orElseGet(com.yucareux.tellus.worldgen.decision.BiomeDecision::unknown);
         };
      }, this.model);
   }

   /** Explicit native base stage: POST_GROUND_ADJUSTMENT_PRE_INLAND_FLOW_BADLANDS. */
   public com.yucareux.tellus.worldgen.sample.TellusSphericalSampleProvider semanticBaseSampleProvider() {
      return com.yucareux.tellus.worldgen.sample.TellusSphericalSampleProvider.forCubeNetNativeSnapshots(request -> {
         if (Double.compare(request.geometry().worldScale(), this.worldScale()) != 0
            || request.cacheKey().worldSeed() != this.worldSeed
            || this.worldSeed != this.materializer.worldSeed()) {
            throw new IllegalArgumentException("native Cube-Net base sample differs from generator scale/seed");
         }
         var position = this.semanticBasePosition(request.coordinate());
         var owner = (com.yucareux.tellus.worldgen.global.CubeNetCanonicalOwnerView)request.coordinate().owner();
         var column = this.faces[owner.block().face()].terrainGrid(owner.chunk()).column(
            (int)Math.floorMod(owner.block().blockX(), 16L), (int)Math.floorMod(owner.block().blockZ(), 16L));
         column = this.applyCubeNetLandmarkGround(List.of(column)).get(0);
         if (this.inlandWaterResolver != null) {
            column = this.applyCubeNetShorelineBankRampColumn(position.x(), position.z(), column, new HashMap<>());
         }
         column = this.effectiveSiteColumn(column);
         var surface = this.inlandWaterResolver == null
            ? CubeNetSurfacePolicy.resolve(column.point(), column.data(), this.worldScale(), this.worldSeed)
            : this.resolveCubeNetSurfaceDecision(column.context(), new HashMap<>());
         return com.yucareux.tellus.worldgen.sample.TellusSphericalSurfaceSnapshot.resolvedNativeColumn(column, surface);
      });
   }

   /** Explicit base-column decision; later flowing-water properties and badlands bands remain external. */
   public com.yucareux.tellus.worldgen.decision.TellusSphericalDecisionKernel semanticBaseColumnKernel() {
      var settings = new com.yucareux.tellus.worldgen.decision.TellusSphericalDecisionKernel.Settings(
         this.cubeNetEnableWater, this.cubeNetTerrestrialHeightScale, this.cubeNetOceanicHeightScale);
      return new com.yucareux.tellus.worldgen.decision.TellusSphericalDecisionKernel(settings,
         (generation, coordinate, sample, terrainY) -> {
            if (Double.compare(generation.worldScale(), this.worldScale()) != 0
               || generation.seaLevel() != this.seaLevel || generation.minY() != this.minY
               || generation.maxYExclusive() != this.maxY() || generation.worldSeed() != this.worldSeed
               || this.worldSeed != this.materializer.worldSeed()) {
               throw new IllegalArgumentException("native Cube-Net base kernel differs from generator profile/seed");
            }
            var position = this.semanticBasePosition(coordinate);
            if (this.biomeSource instanceof CubeNetBiomeSource cubeNet) {
               var owner = (com.yucareux.tellus.worldgen.global.CubeNetCanonicalOwnerView)coordinate.owner();
               var center = com.yucareux.tellus.worldgen.global.TellusCoordinateContextFactory.fromCubeNetCanonical(
                  this.model, this.adapter.layout(), this.adapter.facePoint(owner.block()));
               return cubeNet.semanticColumnBiome(generation, center, terrainY);
            }
            var biome = this.biomeSource.getNoiseBiome(QuartPos.fromBlock(position.x()), QuartPos.fromBlock(terrainY),
               QuartPos.fromBlock(position.z()), Climate.empty());
            return biome.unwrapKey().map(key -> new com.yucareux.tellus.worldgen.decision.BiomeDecision(
               key.location().toString(), true)).orElseGet(com.yucareux.tellus.worldgen.decision.BiomeDecision::unknown);
         });
   }

   private com.yucareux.tellus.worldgen.write.CanonicalColumnPosition semanticBasePosition(
      com.yucareux.tellus.worldgen.global.TellusCoordinateContext coordinate
   ) {
      Objects.requireNonNull(coordinate, "coordinate");
      if (!(coordinate.owner() instanceof com.yucareux.tellus.worldgen.global.CubeNetCanonicalOwnerView owner)) {
         throw new IllegalArgumentException("native Cube-Net base requires canonical Cube-Net ownership");
      }
      this.model.chartForBlock(owner.block().face(), owner.block().blockX(), owner.block().blockZ());
      if (!this.model.blockForGeo(coordinate.geo()).equals(owner.block())) {
         throw new IllegalArgumentException("native Cube-Net base owner does not match geographic point");
      }
      var generation = new com.yucareux.tellus.worldgen.decision.TellusGenerationContext(
         this.worldSeed, this.worldScale(), this.seaLevel, this.minY, this.maxY());
      var position = com.yucareux.tellus.worldgen.write.CanonicalColumnPosition.resolve(
         com.yucareux.tellus.worldgen.write.WriteContext.canonical(coordinate, generation, "cube-native-base"), this.model);
      if (!this.address(new ChunkPos(Math.floorDiv(position.x(), 16), Math.floorDiv(position.z(), 16)))
         .filter(owner.chunk()::equals).isPresent()) {
         throw new IllegalArgumentException("native Cube-Net base planar chunk does not match canonical owner");
      }
      BlockAddress block = this.resolveBlock(position.x(), position.z()).orElseThrow(
         () -> new IllegalArgumentException("native Cube-Net base planar block is not materializable"));
      if (block.address().face() != owner.block().face() || block.x() != owner.block().blockX()
         || block.z() != owner.block().blockZ()) {
         throw new IllegalArgumentException("native Cube-Net base planar block does not match canonical owner");
      }
      this.singularityPolicy.requireTerrainMaterialization(owner.chunk());
      return position;
   }

   /** Explicit final-ground badlands overlay; flowing-water state properties remain external. */
   public com.yucareux.tellus.worldgen.feature.TellusFeaturePlanner semanticBadlandsFeaturePlanner() {
      return (generation, coordinate, column, sample) -> {
         Objects.requireNonNull(generation, "generation");
         Objects.requireNonNull(coordinate, "coordinate");
         Objects.requireNonNull(column, "column");
         Objects.requireNonNull(sample, "sample");
         if (!coordinate.equals(column.coordinate()) || !coordinate.equals(sample.request().coordinate())
            || !generation.geometry().equals(sample.request().geometry())
            || generation.worldSeed() != sample.request().cacheKey().worldSeed()) {
            throw new IllegalArgumentException("native Cube-Net badlands inputs do not share an identity");
         }
         if (sample.request().nonBlocking()
            || sample.status() == com.yucareux.tellus.worldgen.sample.SampleStatus.QUEUED
            || column.status() == com.yucareux.tellus.worldgen.decision.DecisionStatus.QUEUED) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.queued("native Cube-Net badlands input queued");
         }
         if (!sample.complete() || column.status() != com.yucareux.tellus.worldgen.decision.DecisionStatus.AVAILABLE) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.unknown("complete native Cube-Net badlands inputs required");
         }
         if (Double.compare(generation.worldScale(), this.worldScale()) != 0
            || generation.seaLevel() != this.seaLevel || generation.minY() != this.minY
            || generation.maxYExclusive() != this.maxY() || generation.worldSeed() != this.worldSeed
            || this.worldSeed != this.materializer.worldSeed()) {
            throw new IllegalArgumentException("native Cube-Net badlands planner differs from generator profile/seed");
         }
         var position = this.semanticBasePosition(coordinate);
         var badlands = this.badlandsPredicate();
         if (badlands == null) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.empty("native fixed-source badlands stage is empty");
         }
         var surface = this.finalSurfaceDataAtPlanar(position.x(), position.z(), new HashMap<>());
         if (surface == null || !surface.elevationAvailable()) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.unknown("native badlands final elevation is unavailable");
         }
         if (surface.waterAvailable()) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.empty("native badlands excludes water columns");
         }
         int surfaceY = this.materializer.height(surface);
         if (!badlands.test(position.x(), surfaceY, position.z())) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.empty("native final column is not a badlands biome");
         }
         var owner = (com.yucareux.tellus.worldgen.global.CubeNetCanonicalOwnerView)coordinate.owner();
         var point = this.model.exactSurfacePoint(owner.block().face(), owner.block().blockX() + 0.5,
            owner.block().blockZ() + 0.5);
         int materialX = coordinateForEarth(EarthProjection.longitudeToBlockX(point.longitude(), this.worldScale()));
         int materialZ = coordinateForEarth(EarthProjection.latToBlockZ(point.latitude(), this.worldScale()));
         var cells = com.yucareux.tellus.worldgen.decision.TellusCubeBadlandsDecisionKernel.resolve(this.minY, surfaceY,
            this.worldScale(), surface.neighbourhood().relief(), surface.neighbourhood().gradient().slopeDegrees(),
            materialX, materialZ);
         List<com.yucareux.tellus.worldgen.feature.FeaturePlacement> placements = new ArrayList<>(cells.size());
         for (var cell : cells) {
            if (cell.y() < generation.minY() || cell.y() >= generation.maxYExclusive()) {
               return com.yucareux.tellus.worldgen.feature.FeaturePlan.unknown("native badlands overlay exceeds generation bounds");
            }
            placements.add(com.yucareux.tellus.worldgen.feature.FeaturePlacement.canonical(
               com.yucareux.tellus.worldgen.feature.FeatureKind.CUSTOM, "tellus:cube-badlands:" + cell.y(), coordinate,
               com.yucareux.tellus.worldgen.feature.PlacementOperation.SET,
               com.yucareux.tellus.worldgen.feature.PlacementConflictPolicy.OWNER_ONLY, cell.material(),
               0, cell.y(), 0, 1, Map.of("stage", "POST_INLAND_FLOW_BADLANDS")));
         }
         return placements.isEmpty()
            ? com.yucareux.tellus.worldgen.feature.FeaturePlan.empty("native badlands overlay is empty")
            : new com.yucareux.tellus.worldgen.feature.FeaturePlan(
               com.yucareux.tellus.worldgen.feature.FeaturePlanStatus.AVAILABLE, placements, List.of());
      };
   }

   /** Explicit raw-native inland flow, including exact WATER level and required post-processing. */
   public com.yucareux.tellus.worldgen.feature.TellusFeaturePlanner semanticInlandFlowFeaturePlanner() {
      return (generation, coordinate, column, sample) -> {
         Objects.requireNonNull(generation, "generation");
         Objects.requireNonNull(coordinate, "coordinate");
         Objects.requireNonNull(column, "column");
         Objects.requireNonNull(sample, "sample");
         if (!coordinate.equals(column.coordinate()) || !coordinate.equals(sample.request().coordinate())
            || !generation.geometry().equals(sample.request().geometry())
            || generation.worldSeed() != sample.request().cacheKey().worldSeed()) {
            throw new IllegalArgumentException("native Cube-Net inland-flow inputs do not share an identity");
         }
         if (sample.request().nonBlocking()
            || sample.status() == com.yucareux.tellus.worldgen.sample.SampleStatus.QUEUED
            || column.status() == com.yucareux.tellus.worldgen.decision.DecisionStatus.QUEUED) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.queued("native Cube-Net inland-flow input queued");
         }
         if (!sample.complete() || column.status() != com.yucareux.tellus.worldgen.decision.DecisionStatus.AVAILABLE) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.unknown("complete native Cube-Net inland-flow inputs required");
         }
         if (Double.compare(generation.worldScale(), this.worldScale()) != 0
            || generation.seaLevel() != this.seaLevel || generation.minY() != this.minY
            || generation.maxYExclusive() != this.maxY() || generation.worldSeed() != this.worldSeed
            || this.worldSeed != this.materializer.worldSeed()) {
            throw new IllegalArgumentException("native Cube-Net inland-flow planner differs from generator profile/seed");
         }
         this.semanticBasePosition(coordinate);
         if (this.inlandWaterResolver == null) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.empty("native inland-flow resolver is absent");
         }
         var owner = (com.yucareux.tellus.worldgen.global.CubeNetCanonicalOwnerView)coordinate.owner();
         var point = this.model.exactSurfacePoint(owner.block().face(), owner.block().blockX() + 0.5,
            owner.block().blockZ() + 0.5);
         var surface = this.faces[owner.block().face()].terrainPoint(owner.block(), 1).data();
         if (surface == null || !surface.elevationAvailable()) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.unknown("native inland-flow raw elevation is unavailable");
         }
         if (!surface.inlandWater()) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.empty("native raw column has no inland water");
         }
         var flow = this.inlandWaterResolver.sample(point, surface);
         if (!flow.hasWater() || flow.flowLevel() <= 0) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.empty("native inland-flow column has no positive flow level");
         }
         int waterY = this.materializer.height(surface.waterSurfaceMeters());
         int terrainY = flow.falling() ? this.materializer.height(flow.terrainSurfaceMeters()) : 0;
         var resolved = com.yucareux.tellus.worldgen.decision.TellusCubeInlandFlowDecisionKernel.resolve(
            this.minY, this.maxY(), flow.hasWater(), flow.flowLevel(), flow.falling(), waterY, terrainY);
         if (resolved.isEmpty()) {
            return com.yucareux.tellus.worldgen.feature.FeaturePlan.empty("native inland-flow band is outside build bounds");
         }
         var band = resolved.orElseThrow();
         int height = Math.addExact(Math.subtractExact(band.topY(), band.bottomY()), 1);
         return com.yucareux.tellus.worldgen.feature.FeaturePlan.available(
            com.yucareux.tellus.worldgen.feature.FeaturePlacement.canonicalFlow(
               coordinate, "tellus:cube-inland-flow", band.bottomY(), height, band.level()));
      };
   }

   public SphereWorldModel model() { return this.model; }
   public CubeNetAddressAdapter adapter() { return this.adapter; }
   public CubeNetApronResolver apronResolver() { return this.apronResolver; }
   public boolean nativeApronEnabled() { return this.apronWidthChunks > 0; }
   public int apronWidthChunks() { return this.apronWidthChunks; }
   public double worldScale() {
      return this.model.config().worldScale();
   }

   @Override
   public double latitudeFromBlock(double blockZ) {
       return this.latitudeFromBlock(0.0, blockZ);
    }

   @Override
   public double longitudeFromBlock(double blockX) {
       return this.longitudeFromBlock(blockX, 0.0);
    }

   @Override
   public double latitudeFromBlock(double blockX, double blockZ) {
       return this.geodeticPointFromBlock(blockX, blockZ).latitude();
    }

   @Override
   public double longitudeFromBlock(double blockX, double blockZ) {
       return this.geodeticPointFromBlock(blockX, blockZ).longitude();
    }

    @Override
    public int heightOffset() {
       return this.cubeNetHeightOffset;
    }

    @Override
    public boolean lakeFreezing() {
       return this.cubeNetLakeFreezing;
    }

    @Override
    public boolean enableWater() {
       return this.cubeNetEnableWater;
    }

    @Override
    public boolean teleportProgress() {
       return this.cubeNetTeleportProgress;
    }

    @Override
    public boolean lavaPools() {
       return resolveLavaPools(this.biomeSource);
    }

    @Override
    public boolean geodes() {
       return resolveGeodes(this.biomeSource);
    }

    @Override
    public int seaLevel() {
       return this.seaLevel;
    }

    @Override
    public Optional<BlockPos> surfacePosition(LevelHeightAccessor heightAccessor, double latitude, double longitude) {
       if (heightAccessor == null || !Double.isFinite(latitude) || !Double.isFinite(longitude)) {
          return Optional.empty();
       }
       CubeNetFeatureProjector.Projection projection = CubeNetFeatureProjector.project(
          this.model, this.adapter.layout(), latitude, longitude).orElse(null);
       if (projection == null) return Optional.empty();
       int planarX = (int)Math.floor(projection.planarX());
       int planarZ = (int)Math.floor(projection.planarZ());
       BlockAddress block = this.resolveBlock(planarX, planarZ).orElse(null);
       if (block == null || block.address().face() != projection.face()) return Optional.empty();
       int faceBlocks = this.model.config().faceBlocks();
       if (block.x() < 0 || block.z() < 0 || block.x() >= faceBlocks || block.z() >= faceBlocks) {
          return Optional.empty();
       }
       SphereChunkSampler.SurfaceData surface = this.faces[block.address().face()].terrainPoint(
          new SphereWorldModel.SphereBlockAddress(block.address().face(), block.x(), block.z()), 1).data();
       if (surface == null || !surface.elevationAvailable()) return Optional.empty();
       SphereTerrainMaterializer.ColumnPlan plan;
       try {
          plan = this.materializer.plan(surface, this.minY, this.maxY());
       } catch (RuntimeException error) {
          return Optional.empty();
       }
       int minY = MinecraftVersionCompat.minY(heightAccessor);
       int maxY = MinecraftVersionCompat.maxY(heightAccessor) - 1;
       if (minY > maxY) return Optional.empty();
       int targetY = Math.max(minY, Math.min(maxY, plan.topY() + 1));
       return Optional.of(new BlockPos(planarX, targetY, planarZ));
    }

    public BlockPos getInitialSpawnPosition(LevelHeightAccessor heightAccessor) {
       CubeNetBiomeSource cubeNet = this.biomeSource instanceof CubeNetBiomeSource source ? source : null;
       double latitude = cubeNet == null ? EarthGeneratorSettings.DEFAULT.spawnLatitude() : cubeNet.settings().spawnLatitude();
       double longitude = cubeNet == null ? EarthGeneratorSettings.DEFAULT.spawnLongitude() : cubeNet.settings().spawnLongitude();
       return this.surfacePosition(heightAccessor, latitude, longitude)
          .orElseThrow(() -> new IllegalStateException("Cube-Net initial spawn surface is unavailable at lat="
             + latitude + ", lon=" + longitude));
    }

    private SphereWorldModel.GeoPoint geodeticPointFromBlock(double blockX, double blockZ) {
       if (!Double.isFinite(blockX) || !Double.isFinite(blockZ)) {
          throw new IllegalArgumentException("block coordinates must be finite");
       }
       int x = (int)Math.floor(blockX);
       int z = (int)Math.floor(blockZ);
       BlockAddress block = this.resolveBlock(x, z).orElse(null);
       if (block != null) {
          return this.model.exactSurfacePoint(block.address().face(), block.x() + 0.5, block.z() + 0.5);
       }
       CubeNetLayout.FacePoint point = this.adapter.layout().fromPlanar(
          new CubeNetLayout.PlanarPoint(blockX + 0.5, blockZ + 0.5));
       return this.model.exactSurfacePoint(point.face().index(), point.u(), point.v());
    }
   @Override
   public boolean isLakeWater(double blockX, double blockZ) {
      if (this.inlandWaterResolver == null || !Double.isFinite(blockX) || !Double.isFinite(blockZ)) return false;
      int worldX = (int)Math.floor(blockX);
      int worldZ = (int)Math.floor(blockZ);
      ChunkPos chunkPos = new ChunkPos(Math.floorDiv(worldX, 16), Math.floorDiv(worldZ, 16));
      SphereWorldModel.SphereChunkAddress owner = this.address(chunkPos)
         .filter(this.singularityPolicy::admitsTerrainMaterialization).orElse(null);
      if (owner == null) return false;
      BlockAddress block = this.resolveBlock(worldX, worldZ).orElse(null);
      if (block == null || block.address().face() != owner.face()) return false;
      SphereChunkSampler.SurfaceData surface = this.faces[owner.face()].terrainPoint(
         new SphereWorldModel.SphereBlockAddress(owner.face(), block.x(), block.z()), 1).data();
      if (surface == null || !surface.elevationAvailable() || surface.oceanWater()) return false;
      SphereWorldModel.GeoPoint point = this.model.exactSurfacePoint(
         owner.face(), block.x() + 0.5, block.z() + 0.5);
      CubeNetInlandWaterResolver.Sample sample = this.inlandWaterResolver.sample(point, surface);
      // Flowing reaches and falling curtains are rivers/waterfalls, not frozen lakes.
      return sample.hasWater() && !sample.ocean() && sample.flowLevel() <= 0 && !sample.falling();
   }

   @Override public int minY() { return this.minY; }
   @Override public int maxY() { return this.minY + this.height; }
   SphereSingularityPolicy.Config singularityConfig() { return this.singularityConfig; }

   @Override
   public boolean shouldSuppressWaterSourceConversion(int blockX, int blockY, int blockZ) {
      if (this.inlandWaterResolver == null) return false;
      BlockAddress block = this.resolveBlock(blockX, blockZ).orElse(null);
      if (block == null) return false;
      SphereWorldModel.GeoPoint point = this.model.exactSurfacePoint(
         block.address().face(), block.x() + 0.5, block.z() + 0.5);
      return this.inlandWaterResolver.shouldSuppressWaterSourceConversion(point, blockY);
   }

   @Override
   public ChunkGeneratorStructureState createState(
      HolderLookup<StructureSet> structureSets, RandomState randomState, long seed
   ) {
      this.worldSeed = seed;
      if (this.nativeSitesConfigured) this.nativeSites = null;
      this.materializer.setWorldSeed(seed);
      for (SphereFaceChunkGenerator face : this.faces) face.setWorldSeed(seed);
       HolderLookup<StructureSet> filtered = new FilteredStructureLookup(structureSets, this.structurePolicy::enabledSet);
       return ChunkGeneratorStructureState.createForNormal(randomState, seed, this.biomeSource, filtered);
   }

   boolean admitsOrdinaryMaterialization(SphereWorldModel.SphereChunkAddress address) {
      return this.singularityPolicy.admitsOrdinaryMaterialization(address);
   }

   boolean admitsOrdinaryFacePoint(CubeNetLayout.FacePoint point) {
      double offset = this.model.config().faceBlocks() * 0.5;
      return this.singularityPolicy.admitsOrdinaryEnginePoint(
         point.face().index(), point.u() - offset, point.v() - offset);
   }

   /** Cheap distance gate before searching for the nearby visual boundary. */
   boolean nearOrdinaryBoundary(double x, double z, double searchRadiusBlocks) {
      try {
         var point = this.adapter.layout().fromPlanar(new CubeNetLayout.PlanarPoint(x, z));
         double offset = this.model.config().faceBlocks() * 0.5;
         var classification = this.singularityPolicy.classifyEnginePoint(
            point.face().index(), point.u() - offset, point.v() - offset);
         // Twice the nominal scale leaves room for the conformal map's local scale.
         return classification.status() == SphereSingularityPolicy.Status.ORDINARY
            && classification.nearestCornerDistanceMeters() - this.singularityConfig.transitionLimitMeters()
               <= (searchRadiusBlocks * 2.0 + 48.0) * this.model.nominalBlockScaleMeters();
      } catch (IllegalArgumentException ignored) {
         return false;
      }
   }

   /** Matches the existing native movement gate, including its chunk allowance. */
   boolean admitsBoundaryHintPoint(double x, double z) {
      if (!this.admitsOrdinaryPlanarPoint(x, z)) return false;
      if (!this.nativeApronEnabled()) return true;
      var address = this.address(new ChunkPos((int)Math.floor(x / 16.0), (int)Math.floor(z / 16.0)));
      return address.isEmpty() || this.admitsOrdinaryMaterialization(address.get());
   }

   boolean admitsOrdinaryPlanarPoint(double x, double z) {
      try {
         return admitsOrdinaryFacePoint(this.adapter.layout().fromPlanar(
            new CubeNetLayout.PlanarPoint(x, z)));
      } catch (IllegalArgumentException ignored) {
         var projection = this.apronResolver.resolve(x, z).orElse(null);
         return projection != null && admitsOrdinaryMaterialization(
            new SphereWorldModel.SphereChunkAddress(projection.targetFace().index(),
               Math.floorDiv(projection.blockX(), 16), Math.floorDiv(projection.blockZ(), 16)));
      }
   }

   // Experimental, opt-in native sites. A generator owns one immutable source/terrain epoch.
   private final boolean nativeSitesConfigured = Boolean.getBoolean("tellus.sites.enabled");
   private volatile com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime nativeSites;

   void setSiteRuntimeForTesting(com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime runtime) {
      this.nativeSites = Objects.requireNonNull(runtime, "runtime");
   }

   private com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime siteRuntime() {
      var result = this.nativeSites;
      if (result != null || !this.nativeSitesConfigured) return result;
      synchronized (this) {
         result = this.nativeSites;
         if (result == null) {
            result = new com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime(
               TellusWorldgenSources.osmSites(), this.model, this.adapter.layout(), this.worldScale(), this.worldSeed,
               com.yucareux.tellus.worldgen.site.SitePlan.Settings.defaults(), this::prepareSiteInputs);
            this.nativeSites = result;
         }
      }
      return result;
   }

   /** Only raw, natural adjustments; this method must never call siteRuntime or final-height getters. */
   private SphereChunkSampler.Column naturalSiteColumn(int face, long u, long v) {
      return this.naturalSiteColumn(face, u, v, new HashMap<>());
   }

   private SphereChunkSampler.Column naturalSiteColumn(
      int face, long u, long v, Map<Long, SphereChunkSampler.SurfaceData> rawCache
   ) {
      var column = this.faces[face].terrainPoint(new SphereWorldModel.SphereBlockAddress(face, u, v), 1);
      column = this.applyCubeNetLandmarkGround(List.of(column)).get(0);
      if (this.inlandWaterResolver != null) {
         var planar = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(CubeNetLayout.Face.of(face), u + .5, v + .5));
         column = this.applyCubeNetShorelineBankRampColumn((int)Math.floor(planar.x()), (int)Math.floor(planar.z()), column, rawCache);
      }
      return column;
   }

   /** Freeze complete protection dependencies before any component is allowed to write. */
   private com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime.Inputs prepareSiteInputs(
      CubeNetLayout.Face face, List<com.yucareux.tellus.world.data.osm.OsmSiteFeature> features,
      List<com.yucareux.tellus.world.data.geo.GeodeticBounds> coverage
   ) {
      java.util.Set<OsmBuildingFeature> buildings = new java.util.LinkedHashSet<>();
      java.util.Set<RoadFeature> roads = new java.util.LinkedHashSet<>();
      java.util.Set<RoadAreaFeature> areas = new java.util.LinkedHashSet<>();
      java.util.Set<com.yucareux.tellus.world.data.osm.OsmWaterFeature> waters = new java.util.LinkedHashSet<>();
      for (var bounds : coverage) {
         var b = TellusWorldgenSources.osmBuildings().buildingsForGeoAreaWithStatus(bounds, OsmQueryMode.BLOCKING);
         var r = TellusWorldgenSources.osmRoads().roadsForGeoAreaWithStatus(bounds, OsmQueryMode.BLOCKING);
         var a = TellusWorldgenSources.osmRoads().roadAreasForGeoAreaWithStatus(bounds, OsmQueryMode.BLOCKING);
         var w = TellusWorldgenSources.osmWater().waterForGeoAreaWithStatus(bounds, this.worldScale(), OsmQueryMode.BLOCKING);
         if (b.hadCacheMiss() || r.hadCacheMiss() || a.hadCacheMiss() || w.hadCacheMiss())
            throw new IllegalStateException("complete site road/building/water protection is unavailable");
         buildings.addAll(b.features()); roads.addAll(r.features()); areas.addAll(a.features()); waters.addAll(w.features());
      }
      return this.prepareSiteInputs(face, features, buildings, roads, areas, waters);
   }

   com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime.Inputs prepareSiteInputs(
      CubeNetLayout.Face face,
      List<com.yucareux.tellus.world.data.osm.OsmSiteFeature> features,
      java.util.Collection<OsmBuildingFeature> buildings,
      java.util.Collection<RoadFeature> roads,
      java.util.Collection<RoadAreaFeature> areas,
      java.util.Collection<com.yucareux.tellus.world.data.osm.OsmWaterFeature> waters
   ) {
      var settings = com.yucareux.tellus.worldgen.site.SitePlan.Settings.defaults();
      int minU = Integer.MAX_VALUE, minV = Integer.MAX_VALUE, maxU = Integer.MIN_VALUE, maxV = Integer.MIN_VALUE;
      for (var feature : features) for (int r = 0; r < feature.partCount(); r++) for (int i = 0; i < feature.pointCount(r); i++) {
         var p = CubeNetFeatureProjector.project(this.model, this.adapter.layout(), feature.latAt(r, i), feature.lonAt(r, i)).orElseThrow();
         if (p.face() != face.index()) throw new IllegalStateException("cross-face site protection needs a unified chart");
         minU = Math.min(minU, (int)Math.floor(p.faceX())); maxU = Math.max(maxU, (int)Math.ceil(p.faceX()));
         minV = Math.min(minV, (int)Math.floor(p.faceZ())); maxV = Math.max(maxV, (int)Math.ceil(p.faceZ()));
      }
      int pad = settings.transitionWidth() + 2;
      minU = Math.max(0, minU - pad); minV = Math.max(0, minV - pad);
      maxU = Math.min(this.adapter.layout().faceSize() - 1, maxU + pad);
      maxV = Math.min(this.adapter.layout().faceSize() - 1, maxV + pad);
      if (!features.isEmpty() && ((long)maxU - minU + 1) * ((long)maxV - minV + 1) > 4L * settings.maxArea())
         throw new IllegalStateException("complete native site protection exceeds component budget");
      java.util.Set<CubeNetFeatureRasterizer.FaceCell> protectedCells = new java.util.HashSet<>();
      Map<OsmBuildingFeature, List<CubeNetFeatureRasterizer.FaceCell>> buildingCells = new java.util.LinkedHashMap<>();
      Map<RoadFeature, List<CubeNetFeatureRasterizer.FaceCell>> normalRoadCells = new java.util.LinkedHashMap<>();
      Map<RoadAreaFeature, List<CubeNetFeatureRasterizer.FaceCell>> areaCells = new java.util.LinkedHashMap<>();
      if (!features.isEmpty()) {
         for (var b : buildings) {
            var cells = CubeNetFeatureRasterizer.buildingCells(this.model, this.adapter.layout(), b, face, minU, minV, maxU, maxV);
            protectedCells.addAll(cells);
            if (!cells.isEmpty()) buildingCells.put(b, cells);
         }
         for (var r : roads) {
            var cells = CubeNetFeatureRasterizer.roadCells(this.model, this.adapter.layout(), r, face, minU, minV, maxU, maxV, this.worldScale());
            protectedCells.addAll(cells);
            if (r.mode() == RoadMode.NORMAL && !cells.isEmpty()) normalRoadCells.put(r, cells);
         }
         for (var a : areas) {
            var cells = CubeNetFeatureRasterizer.roadAreaCells(this.model, this.adapter.layout(), a, face, minU, minV, maxU, maxV);
            protectedCells.addAll(cells);
            if (!cells.isEmpty()) areaCells.put(a, cells);
         }
      }
      Map<Long, SphereChunkSampler.Column> natural = new HashMap<>();
      Map<Long, SphereChunkSampler.SurfaceData> rawCache = new HashMap<>();
      com.yucareux.tellus.worldgen.site.SitePlan.Terrain terrain = (u, v) -> {
         int x = (int)Math.floor(u), z = (int)Math.floor(v);
         var column = natural.computeIfAbsent(ChunkPos.asLong(x,z), ignored -> this.naturalSiteColumn(face.index(), x, z, rawCache));
         var data = column.data();
         boolean water = data.waterAvailable();
         for (var body : waters) if (!body.lineGeometry() && !body.pointGeometry()
            && body.containsLonLat(column.point().longitude(), column.point().latitude())) { water = true; break; }
         return new com.yucareux.tellus.worldgen.site.SitePlan.Sample(data.elevationAvailable() ? this.materializer.height(data) : 0, water, data.elevationAvailable());
      };
      com.yucareux.tellus.worldgen.site.SitePlan.Protection protection = (u,v) -> {
         if (protectedCells.contains(new CubeNetFeatureRasterizer.FaceCell(face.index(),u,v))) return true;
         var p = this.model.exactSurfacePoint(face.index(), u+.5, v+.5);
         int x = coordinateForEarth(EarthProjection.longitudeToBlockX(p.longitude(), this.worldScale()));
         int z = coordinateForEarth(EarthProjection.latToBlockZ(p.latitude(), this.worldScale()));
         for (var landmark : this.landmarks.placements()) if (landmark.insideBase(x,z,2)) return true;
         return false;
      };
      List<com.yucareux.tellus.worldgen.site.SitePlan.Anchor> anchors = this.resolveSiteAutoAnchors(
         face, features, settings, terrain, protection, buildingCells, normalRoadCells, areaCells, roads, buildings);
      return new com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime.Inputs(terrain, protection, anchors);
   }

   private List<com.yucareux.tellus.worldgen.site.SitePlan.Anchor> resolveSiteAutoAnchors(
      CubeNetLayout.Face face,
      List<com.yucareux.tellus.world.data.osm.OsmSiteFeature> features,
      com.yucareux.tellus.worldgen.site.SitePlan.Settings settings,
      com.yucareux.tellus.worldgen.site.SitePlan.Terrain terrain,
      com.yucareux.tellus.worldgen.site.SitePlan.Protection protection,
      Map<OsmBuildingFeature, List<CubeNetFeatureRasterizer.FaceCell>> buildingCells,
      Map<RoadFeature, List<CubeNetFeatureRasterizer.FaceCell>> normalRoadCells,
      Map<RoadAreaFeature, List<CubeNetFeatureRasterizer.FaceCell>> areaCells,
      java.util.Collection<RoadFeature> allRoads,
      java.util.Collection<OsmBuildingFeature> allBuildings
   ) {
      if (features.isEmpty() || (buildingCells.isEmpty() && normalRoadCells.isEmpty() && areaCells.isEmpty())) {
         return List.of();
      }
      boolean anyFlat = false;
      for (var feature : features) {
         if (com.yucareux.tellus.worldgen.site.SitePlan.shouldFlatten(feature.kind())) { anyFlat = true; break; }
      }
      if (!anyFlat) return List.of();
      List<RoadFeature> sortedRoads = allRoads.stream()
         .sorted(java.util.Comparator.comparingLong(RoadFeature::wayId)).toList();
      List<OsmBuildingFeature> sortedBuildings = allBuildings.stream()
         .sorted(java.util.Comparator.comparingLong(OsmBuildingFeature::featureId)).toList();
      Map<OsmBuildingFeature, Optional<ResolvedBuildingThreshold>> buildingThresholds = new HashMap<>();
      return com.yucareux.tellus.worldgen.site.SitePlan.resolveConnectedAutoAnchors(
         features, this.model, this.adapter.layout(), face, terrain, protection, this.worldScale(), this.worldSeed, settings,
         usableCells -> this.collectGroupAutoAnchorCandidates(
            face, usableCells, terrain, buildingCells, normalRoadCells, areaCells,
            sortedRoads, sortedBuildings, buildingThresholds));
   }

   private List<com.yucareux.tellus.worldgen.site.SitePlan.AutoAnchorCandidate> collectGroupAutoAnchorCandidates(
      CubeNetLayout.Face face,
      List<CubeNetFeatureRasterizer.FaceCell> usableCells,
      com.yucareux.tellus.worldgen.site.SitePlan.Terrain terrain,
      Map<OsmBuildingFeature, List<CubeNetFeatureRasterizer.FaceCell>> buildingCells,
      Map<RoadFeature, List<CubeNetFeatureRasterizer.FaceCell>> normalRoadCells,
      Map<RoadAreaFeature, List<CubeNetFeatureRasterizer.FaceCell>> areaCells,
      List<RoadFeature> sortedRoads,
      List<OsmBuildingFeature> sortedBuildings,
      Map<OsmBuildingFeature, Optional<ResolvedBuildingThreshold>> buildingThresholds
   ) {
      java.util.Set<Long> usableSet = new java.util.HashSet<>(usableCells.size() * 2 + 1);
      for (var cell : usableCells) usableSet.add(packFaceCell(cell.x(), cell.z()));
      List<com.yucareux.tellus.worldgen.site.SitePlan.AutoAnchorCandidate> candidates = new ArrayList<>();
      for (var rCells : normalRoadCells.values()) {
         this.addRoadDeckAnchorCandidates(rCells, usableSet, terrain, 1, 1, candidates);
      }
      for (var aCells : areaCells.values()) {
         this.addRoadDeckAnchorCandidates(aCells, usableSet, terrain, 0, 1, candidates);
      }
      for (var entry : buildingCells.entrySet()) {
         List<CubeNetFeatureRasterizer.FaceCell> bCells = entry.getValue();
         if (!hasAdjacentFaceCell(bCells, usableSet)) continue;
         ResolvedBuildingThreshold threshold = buildingThresholds.computeIfAbsent(entry.getKey(),
            building -> this.resolveBuildingThreshold(face, building, bCells, terrain, sortedRoads, sortedBuildings)).orElse(null);
         if (threshold == null) continue;
         for (var cell : bCells) {
            boolean entrance = threshold.blueprint() != null && threshold.blueprint().isEntranceCell(cell.x(), cell.z());
            int priority = entrance ? 0 : 2;
            addAdjacentAutoCandidates(cell.x(), cell.z(), threshold.thresholdGroundY(), priority, usableSet, candidates);
         }
      }
      return candidates;
   }

   private void addRoadDeckAnchorCandidates(
      List<CubeNetFeatureRasterizer.FaceCell> cells,
      java.util.Set<Long> usableSet,
      com.yucareux.tellus.worldgen.site.SitePlan.Terrain terrain,
      int deckOffset,
      int priority,
      List<com.yucareux.tellus.worldgen.site.SitePlan.AutoAnchorCandidate> out
   ) {
      for (var cell : cells) {
         if (!hasAdjacentFaceCell(cell.x(), cell.z(), usableSet)) continue;
         var sample = terrain.sample(cell.x() + 0.5, cell.z() + 0.5);
         if (!sample.available() || sample.water()) continue;
         addAdjacentAutoCandidates(cell.x(), cell.z(), sample.groundY() + deckOffset, priority, usableSet, out);
      }
   }

   private Optional<ResolvedBuildingThreshold> resolveBuildingThreshold(
      CubeNetLayout.Face face,
      OsmBuildingFeature building,
      List<CubeNetFeatureRasterizer.FaceCell> bCells,
      com.yucareux.tellus.worldgen.site.SitePlan.Terrain terrain,
      List<RoadFeature> sortedRoads,
      List<OsmBuildingFeature> sortedBuildings
   ) {
      if (building.kind() == com.yucareux.tellus.world.data.osm.OsmBuildingKind.PART
         && TellusBuildingProfiles.minHeightBlocks(building, this.worldScale()) > 0) {
         return Optional.empty();
      }
      Integer rawGroundY = this.buildingNaturalGroundY(face, building, bCells, terrain);
      if (rawGroundY == null) return Optional.empty();
      BuildingProfile profile = TellusBuildingProfiles.resolveProfile(
         building, this.worldScale(), null, this.nativeBuildingGrid());
      BuildingHeightPlan heightPlan = BuildingHeightPlan.forBuilding(rawGroundY, building, profile, this.worldScale());
      BuildingBlueprint blueprint = null;
      if (this.nativeBuildingGrid()
         && CubeNetBuildingPlan.needsNeighborhood(this.model, this.adapter.layout(), building, face, profile)) {
         blueprint = CubeNetBuildingPlan.create(
            this.model, this.adapter.layout(), "cube-net:" + building.featureId(), building, face, profile,
            this.worldSeed, heightPlan.baseY(), heightPlan.floorY(), heightPlan.roofBaseY(), heightPlan.topY(),
            sortedRoads, sortedBuildings).blueprint();
      }
      return Optional.of(new ResolvedBuildingThreshold(heightPlan.floorY() - 1, blueprint));
   }

   private Integer buildingNaturalGroundY(
      CubeNetLayout.Face face,
      OsmBuildingFeature building,
      List<CubeNetFeatureRasterizer.FaceCell> bCells,
      com.yucareux.tellus.worldgen.site.SitePlan.Terrain terrain
   ) {
      var centroid = CubeNetFeatureProjector.project(
         this.model, this.adapter.layout(), building.centroidLat(), building.centroidLon()).orElse(null);
      int faceSize = this.adapter.layout().faceSize();
      if (centroid != null && centroid.face() == face.index()) {
         int cx = (int)Math.floor(centroid.faceX());
         int cz = (int)Math.floor(centroid.faceZ());
         if (cx >= 0 && cz >= 0 && cx < faceSize && cz < faceSize) {
            var sample = terrain.sample(cx + 0.5, cz + 0.5);
            if (sample.available()) return sample.groundY();
         }
      }
      List<Integer> ys = new ArrayList<>();
      for (var cell : bCells) {
         var sample = terrain.sample(cell.x() + 0.5, cell.z() + 0.5);
         if (sample.available()) ys.add(sample.groundY());
      }
      if (ys.isEmpty()) return null;
      ys.sort(Integer::compareTo);
      return ys.get((ys.size() - 1) / 2);
   }

   private static boolean hasAdjacentFaceCell(List<CubeNetFeatureRasterizer.FaceCell> cells, java.util.Set<Long> usableSet) {
      for (var cell : cells) {
         if (hasAdjacentFaceCell(cell.x(), cell.z(), usableSet)) return true;
      }
      return false;
   }

   private static boolean hasAdjacentFaceCell(int x, int z, java.util.Set<Long> usableSet) {
      return usableSet.contains(packFaceCell(x - 1, z))
         || usableSet.contains(packFaceCell(x + 1, z))
         || usableSet.contains(packFaceCell(x, z - 1))
         || usableSet.contains(packFaceCell(x, z + 1));
   }

   private static void addAdjacentAutoCandidates(
      int x, int z, int surfaceY, int priority, java.util.Set<Long> usableSet,
      List<com.yucareux.tellus.worldgen.site.SitePlan.AutoAnchorCandidate> out
   ) {
      int[][] offsets = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
      for (int[] offset : offsets) {
         int nx = x + offset[0], nz = z + offset[1];
         if (usableSet.contains(packFaceCell(nx, nz))) {
            out.add(new com.yucareux.tellus.worldgen.site.SitePlan.AutoAnchorCandidate(nx, nz, surfaceY, priority));
         }
      }
   }

   private record ResolvedBuildingThreshold(int thresholdGroundY, BuildingBlueprint blueprint) { }

   private SphereChunkSampler.Column effectiveSiteColumn(SphereChunkSampler.Column column) {
      var runtime = this.siteRuntime();
      if (runtime == null) return column;
      int u = Math.toIntExact(column.address().blockX()), v = Math.toIntExact(column.address().blockZ());
      return this.effectiveSiteColumn(column, runtime.regionForCell(column.address().face(), u, v));
   }

   private SphereChunkSampler.Column effectiveSiteColumn(SphereChunkSampler.Column column,
      com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime.Region region) {
      int u = Math.toIntExact(column.address().blockX()), v = Math.toIntExact(column.address().blockZ());
      region.requireVerticalRange(this.minY, this.maxY());
      int natural = this.materializer.height(column.data());
      int target = region.groundYAt(u,v,natural);
      if (column.data().waterAvailable()) return column;
      return target == natural ? column : column.withData(column.data().withGroundTopY(target));
   }

   private List<SphereChunkSampler.Column> applyCubeNetSiteGround(List<SphereChunkSampler.Column> columns) {
      if (this.siteRuntime() == null) return columns;
      List<SphereChunkSampler.Column> result = new ArrayList<>(columns.size());
      Map<SphereWorldModel.SphereChunkAddress,com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime.Region> regions = new HashMap<>();
      var runtime = this.siteRuntime();
      for (var column : columns) {
         var a = column.address();
         var owner = new SphereWorldModel.SphereChunkAddress(a.face(), Math.floorDiv(a.blockX(),16), Math.floorDiv(a.blockZ(),16));
         var region = regions.computeIfAbsent(owner,runtime::regionForChunk);
         result.add(this.effectiveSiteColumn(column,region));
      }
      if (runtime != this.siteRuntime()) throw new IllegalStateException("site epoch changed during terrain preparation");
      return List.copyOf(result);
   }

   private SphereTerrainMaterializer.ColumnPlan siteColumnPlan(SphereChunkSampler.Column column, int min, int max) {
      var runtime = this.siteRuntime();
      if (runtime == null) return this.materializer.plan(column.context(), min, max);
      var result = this.materializer.plan(column.context(), min, max,
         this.inlandWaterResolver == null ? null : c -> this.resolveCubeNetSurfaceDecision(c, new HashMap<>()));
      if (column.data().waterAvailable()) return result;
      var region = runtime.regionForCell(column.address().face(), Math.toIntExact(column.address().blockX()), Math.toIntExact(column.address().blockZ()));
      region.requireVerticalRange(min,max);
      var material = region.surfaceAt(Math.toIntExact(column.address().blockX()), Math.toIntExact(column.address().blockZ()));
      return material == null ? result : result.withSurface(siteMaterial(material), result.filler());
   }

   /** Shared by terrain fill and decoration. It never performs a second earthwork pass. */
   private void placeCubeNetSiteSurfaces(ChunkAccess chunk, boolean fixtures, boolean removeVegetation) {
      this.placeCubeNetSiteSurfaces(chunk, fixtures, removeVegetation, null);
   }

   private void placeCubeNetSiteSurfaces(
      ChunkAccess chunk, boolean fixtures, boolean removeVegetation, SphereChunkSampler.TerrainGrid preparedGrid
   ) {
      var runtime = this.siteRuntime();
      if (runtime == null) return;
      // Resolve/preflight all owners before the first native write.
      List<NativeSiteCell> planned = new ArrayList<>();
      Map<SphereWorldModel.SphereChunkAddress,com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime.Region> regions = new HashMap<>();
      Map<Long, SphereChunkSampler.SurfaceData> rawCache = preparedGrid == null ? new HashMap<>() : null;
      for (int z=0;z<16;z++) for (int x=0;x<16;x++) {
         int wx=chunk.getPos().getMinBlockX()+x,wz=chunk.getPos().getMinBlockZ()+z;
         var block=this.resolveBlock(wx,wz).orElse(null);
         if(block==null) continue;
         var owner=new SphereWorldModel.SphereChunkAddress(block.address().face(),Math.floorDiv(block.x(),16),Math.floorDiv(block.z(),16));
         var region=regions.computeIfAbsent(owner,runtime::regionForChunk);
         region.requireVerticalRange(this.minY,this.maxY());
         var material=region.surfaceAt(block.x(),block.z());
         if(material==null) continue;
         var natural=preparedGrid != null ? preparedGrid.column(x, z)
            : this.naturalSiteColumn(block.address().face(), block.x(), block.z(), rawCache);
         if(natural.data().waterAvailable()) continue;
         int y=preparedGrid != null ? this.materializer.height(natural.data())
            : region.groundYAt(block.x(),block.z(),this.materializer.height(natural.data()));
         planned.add(new NativeSiteCell(wx,wz,y,material,region.excludesVegetation(block.x(),block.z()),
            fixtures?region.fixturesAt(block.x(),block.z()):List.of()));
      }
      if (runtime != this.siteRuntime()) throw new IllegalStateException("site epoch changed before native surface writes");
      for(var cell:planned) {
         MinecraftVersionCompat.setBlockState(chunk,new BlockPos(cell.x(),cell.y(),cell.z()),siteMaterial(cell.material()));
         if(removeVegetation&&cell.hard()) {
            int worldSurface = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, cell.x() & 15, cell.z() & 15);
            int top = Math.min(this.maxY() - 1, Math.min(chunk.getMaxBuildHeight() - 1, Math.max(worldSurface, cell.y() + 48)));
            for(int y=cell.y()+1;y<=top;y++) {
               BlockPos pos=new BlockPos(cell.x(),y,cell.z());
               if(siteVegetation(chunk.getBlockState(pos))) MinecraftVersionCompat.setBlockState(chunk,pos,Blocks.AIR.defaultBlockState());
            }
         }
         for(var fixture:cell.fixtures()) {
            BlockPos pos=new BlockPos(cell.x(),cell.y()+fixture.dy(),cell.z());
            BlockState old=chunk.getBlockState(pos);
            if(old.isAir()||siteVegetation(old)) MinecraftVersionCompat.setBlockState(chunk,pos,siteMaterial(fixture.material()));
         }
      }
      if(!planned.isEmpty()) chunk.setUnsaved(true);
   }

   void placeCubeNetSiteDetails(ChunkAccess chunk) { this.placeCubeNetSiteSurfaces(chunk,true,true); }

   private boolean siteExcludesVegetation(int face,int u,int v) {
      var runtime=this.siteRuntime();
      return runtime!=null&&runtime.regionForCell(face,u,v).excludesVegetation(u,v);
   }

   private WorldGenLevel guardSiteVegetationLevel(WorldGenLevel level) {
      var runtime = this.siteRuntime();
      if (runtime == null) return level;
      Map<SphereWorldModel.SphereChunkAddress, com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime.Region> regions = new HashMap<>();
      Map<CubeNetFeatureRasterizer.FaceCell, Integer> surfaceYs = new HashMap<>();
      Map<Long, SphereChunkSampler.SurfaceData> rawCache = new HashMap<>();
      return (WorldGenLevel)java.lang.reflect.Proxy.newProxyInstance(
         WorldGenLevel.class.getClassLoader(),
         new Class<?>[]{WorldGenLevel.class},
         (proxy, method, args) -> {
            if ("setBlock".equals(method.getName()) && args != null && args.length >= 2
               && args[0] instanceof BlockPos pos && args[1] instanceof BlockState state
               && siteVegetation(state)
               && this.isSiteVegetationBlockedAt(runtime, pos, regions, surfaceYs, rawCache)) {
               return false;
            }
            try {
               return method.invoke(level, args);
            } catch (java.lang.reflect.InvocationTargetException error) {
               throw error.getCause();
            }
         });
   }

   private boolean isSiteVegetationBlockedAt(
      com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime runtime,
      BlockPos pos,
      Map<SphereWorldModel.SphereChunkAddress, com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime.Region> regions,
      Map<CubeNetFeatureRasterizer.FaceCell, Integer> surfaceYs,
      Map<Long, SphereChunkSampler.SurfaceData> rawCache
   ) {
      BlockAddress block = this.resolveBlock(pos.getX(), pos.getZ()).orElse(null);
      if (block == null) return false;
      int face = block.address().face();
      int u = block.x();
      int v = block.z();
      var owner = new SphereWorldModel.SphereChunkAddress(face, Math.floorDiv(u, 16), Math.floorDiv(v, 16));
      var region = regions.computeIfAbsent(owner, runtime::regionForChunk);
      if (!region.excludesVegetation(u, v)) return false;
      var cell = new CubeNetFeatureRasterizer.FaceCell(face, u, v);
      int surfaceY = surfaceYs.computeIfAbsent(cell, ignored -> {
         var natural = this.naturalSiteColumn(face, u, v, rawCache);
         return region.groundYAt(u, v, this.materializer.height(natural.data()));
      });
      return pos.getY() >= surfaceY;
   }

   private static final java.util.Set<net.minecraft.world.level.block.Block> SITE_VEGETATION_BLOCKS = java.util.Set.of(
      Blocks.OAK_LOG, Blocks.SPRUCE_LOG, Blocks.BIRCH_LOG, Blocks.JUNGLE_LOG,
      Blocks.ACACIA_LOG, Blocks.DARK_OAK_LOG, Blocks.MANGROVE_LOG, Blocks.CHERRY_LOG,
      Blocks.CRIMSON_STEM, Blocks.WARPED_STEM,
      Blocks.OAK_WOOD, Blocks.SPRUCE_WOOD, Blocks.BIRCH_WOOD, Blocks.JUNGLE_WOOD,
      Blocks.ACACIA_WOOD, Blocks.DARK_OAK_WOOD, Blocks.MANGROVE_WOOD, Blocks.CHERRY_WOOD,
      Blocks.CRIMSON_HYPHAE, Blocks.WARPED_HYPHAE,
      Blocks.STRIPPED_OAK_LOG, Blocks.STRIPPED_SPRUCE_LOG, Blocks.STRIPPED_BIRCH_LOG, Blocks.STRIPPED_JUNGLE_LOG,
      Blocks.STRIPPED_ACACIA_LOG, Blocks.STRIPPED_DARK_OAK_LOG, Blocks.STRIPPED_MANGROVE_LOG, Blocks.STRIPPED_CHERRY_LOG,
      Blocks.STRIPPED_OAK_WOOD, Blocks.STRIPPED_SPRUCE_WOOD, Blocks.STRIPPED_BIRCH_WOOD, Blocks.STRIPPED_JUNGLE_WOOD,
      Blocks.STRIPPED_ACACIA_WOOD, Blocks.STRIPPED_DARK_OAK_WOOD, Blocks.STRIPPED_MANGROVE_WOOD, Blocks.STRIPPED_CHERRY_WOOD,
      Blocks.MOSS_CARPET, Blocks.BEE_NEST, Blocks.PUMPKIN, Blocks.MELON
   );

   private static boolean siteVegetation(BlockState state) {
      if (state.isAir()) return false;
      net.minecraft.world.level.block.Block block = state.getBlock();
      return state.is(net.minecraft.tags.BlockTags.LOGS)
         || state.is(net.minecraft.tags.BlockTags.LEAVES)
         || state.is(net.minecraft.tags.BlockTags.FLOWERS)
         || state.is(net.minecraft.tags.BlockTags.SAPLINGS)
         || SITE_VEGETATION_BLOCKS.contains(block)
         || block instanceof net.minecraft.world.level.block.LeavesBlock
         || block instanceof net.minecraft.world.level.block.BushBlock
         || block instanceof net.minecraft.world.level.block.VineBlock
         || block instanceof net.minecraft.world.level.block.BambooStalkBlock
         || block instanceof net.minecraft.world.level.block.BambooSaplingBlock
         || block instanceof net.minecraft.world.level.block.SugarCaneBlock
         || block instanceof net.minecraft.world.level.block.MossBlock
         || block instanceof net.minecraft.world.level.block.HugeMushroomBlock
         || block instanceof net.minecraft.world.level.block.CactusBlock
         || block instanceof net.minecraft.world.level.block.MangroveRootsBlock
         || block instanceof net.minecraft.world.level.block.HangingRootsBlock
         || block instanceof net.minecraft.world.level.block.GrowingPlantBlock
         || block instanceof net.minecraft.world.level.block.GlowLichenBlock
         || block instanceof net.minecraft.world.level.block.BigDripleafBlock
         || block instanceof net.minecraft.world.level.block.BigDripleafStemBlock
         || block instanceof net.minecraft.world.level.block.SporeBlossomBlock
         || block instanceof net.minecraft.world.level.block.CocoaBlock;
   }

   private record NativeSiteCell(int x,int z,int y,com.yucareux.tellus.worldgen.site.ArnisSiteLayout.Material material,
      boolean hard,List<com.yucareux.tellus.worldgen.site.CubeNetSiteOverlay.Fixture> fixtures) { }

   private static BlockState siteMaterial(com.yucareux.tellus.worldgen.site.ArnisSiteLayout.Material material) {
      return switch(material) {
         case GRASS -> Blocks.GRASS_BLOCK.defaultBlockState(); case DIRT -> Blocks.DIRT.defaultBlockState();
         case GRAY_CONCRETE -> Blocks.GRAY_CONCRETE.defaultBlockState(); case GREEN_TERRACOTTA -> Blocks.GREEN_TERRACOTTA.defaultBlockState();
         case RED_TERRACOTTA -> Blocks.RED_TERRACOTTA.defaultBlockState(); case BLUE_CONCRETE -> Blocks.BLUE_CONCRETE.defaultBlockState();
         case WHITE_CONCRETE -> Blocks.WHITE_CONCRETE.defaultBlockState(); case IRON_BARS -> Blocks.IRON_BARS.defaultBlockState();
         case GREEN_WOOL -> Blocks.GREEN_WOOL.defaultBlockState(); case SAND -> Blocks.SAND.defaultBlockState();
         case GRAVEL -> Blocks.GRAVEL.defaultBlockState(); case CLAY -> Blocks.CLAY.defaultBlockState();
         case COBBLESTONE -> Blocks.COBBLESTONE.defaultBlockState(); case STONE -> Blocks.STONE.defaultBlockState();
         case PACKED_ICE -> Blocks.PACKED_ICE.defaultBlockState(); case BRICKS -> Blocks.BRICKS.defaultBlockState();
         case OAK_PLANKS -> Blocks.OAK_PLANKS.defaultBlockState(); case WATER -> Blocks.WATER.defaultBlockState();
         case FERN -> Blocks.FERN.defaultBlockState(); case SHORT_GRASS -> Blocks.GRASS.defaultBlockState();
         case DANDELION -> Blocks.DANDELION.defaultBlockState(); case POPPY -> Blocks.POPPY.defaultBlockState();
      };
   }

   public Optional<SphereWorldModel.SphereChunkAddress> address(ChunkPos pos) {
      return this.adapter.chunkAddress(pos.x, pos.z);
   }

   /**
    * Fetches OSM geometry in geodetic form for a canonical chunk. Callers that
    * rasterize the result must project every vertex with
    * {@code CubeNetFeatureProjector}; no global longitude/latitude plane is
    * valid near a cube-face seam.
    */
   public Optional<SphereChunkSampler.FeatureData> sampleFeatures(
      ChunkPos pos, double marginMeters, OsmQueryMode mode
   ) {
      Objects.requireNonNull(pos, "pos");
      Objects.requireNonNull(mode, "mode");
      SphereWorldModel.SphereChunkAddress address = this.address(pos)
         .filter(this.singularityPolicy::admitsTerrainMaterialization).orElse(null);
      if (address == null) return Optional.empty();
      return Optional.of(this.faces[address.face()].sampleFeatures(address, marginMeters, mode));
   }

   /** Surface preview independent of native chunk persistence, bounded by the configured apron. */
   @Override
   public Optional<List<CubeNetLodSurface.Layer>> sampleLodColumn(long minBlockX, long minBlockZ, int cellSize) {
      if (cellSize < 1 || Integer.bitCount(cellSize) != 1) throw new IllegalArgumentException("cellSize");
      if (cellSize > 1 && !this.remoteProjection.isUniformArea(minBlockX, minBlockZ, cellSize)) {
         return Optional.empty();
      }
      double x = minBlockX + (cellSize >> 1) + 0.5;
      double z = minBlockZ + (cellSize >> 1) + 0.5;
      var resolved = this.remoteProjection.resolve(x, z).orElse(null);
      if (resolved == null) return Optional.empty();
      var point = resolved.point();
      long blockX = (long)Math.floor(point.u());
      long blockZ = (long)Math.floor(point.v());
      var address = new SphereWorldModel.SphereChunkAddress(point.face().index(),
         Math.floorDiv(blockX, 16L), Math.floorDiv(blockZ, 16L));
      if (!this.singularityPolicy.admitsTerrainMaterialization(address)) return Optional.empty();
      // The fine path shares the exact cached columns used by native chunk
      // filling. Coarse LODs sample only their representative point.
      var column = cellSize == 1
         ? this.faces[address.face()].terrainGrid(address).column((int)(blockX & 15), (int)(blockZ & 15))
         : this.faces[address.face()].terrainPoint(new SphereWorldModel.SphereBlockAddress(
            address.face(), blockX, blockZ), cellSize);
      // Missing elevation and unsupported vertical ranges must fail the
      // future, never turn into a successful all-air DH cache entry.
      var runtime = this.siteRuntime();
      if (runtime != null && runtime.regionForCell(address.face(), Math.toIntExact(blockX), Math.toIntExact(blockZ))
         .hasEarthworkAt(Math.toIntExact(blockX), Math.toIntExact(blockZ))) {
         column = this.effectiveSiteColumn(this.naturalSiteColumn(address.face(), blockX, blockZ));
      }
      var plan = this.siteColumnPlan(column, this.minY, this.maxY());
      return Optional.of(this.materializer.lodLayers(plan, this.minY, this.maxY()));
   }

   /** Direct DH data points omit native decoration; use chunk generation until feature parity exists. */
   @Override
   public boolean directLodFeatureSafe() {
      return false;
   }

   @Override
   public boolean isUniformArea(long minX, long minZ, long width) {
      if (!this.remoteProjection.isUniformArea(minX, minZ, width)) {
         // DH's finest request is still one 16x16 block tile. It may straddle
         // two ordinary net charts, which is safe when every column has a
         // canonical/apron owner. Only split larger requests; otherwise a
         // legal chart boundary would remain WAIT forever.
         if (width > 16L) return false;
         for (int z = 0; z < width; z++) for (int x = 0; x < width; x++) {
            var resolved = this.remoteProjection.resolve(minX + x + 0.5, minZ + z + 0.5).orElse(null);
            if (resolved == null || !this.admitsTerrainSample(resolved)) return false;
         }
         return true;
      }
      // A chart can still contain one of the excluded cubed-sphere corner caps.
      // DH asks this method before allocating a coarse tile; if the cap is not
      // checked here, buildLod reaches an empty column and fails the whole tile.
      for (double dz : new double[]{0.5, width * 0.5, width - 0.5}) {
         for (double dx : new double[]{0.5, width * 0.5, width - 0.5}) {
            var resolved = this.remoteProjection.resolve(minX + dx, minZ + dz).orElse(null);
            if (resolved == null) return false;
            var point = resolved.point();
            long blockX = (long)Math.floor(point.u());
            long blockZ = (long)Math.floor(point.v());
            var address = new SphereWorldModel.SphereChunkAddress(point.face().index(),
               Math.floorDiv(blockX, 16L), Math.floorDiv(blockZ, 16L));
            if (!this.singularityPolicy.admitsTerrainMaterialization(address)) return false;
         }
      }
      return true;
   }

   private boolean admitsTerrainSample(CubeNetRemoteProjection.ResolvedPoint resolved) {
      var point = resolved.point();
      long blockX = (long)Math.floor(point.u());
      long blockZ = (long)Math.floor(point.v());
      var address = new SphereWorldModel.SphereChunkAddress(point.face().index(),
         Math.floorDiv(blockX, 16L), Math.floorDiv(blockZ, 16L));
      return this.singularityPolicy.admitsTerrainMaterialization(address);
   }

   public Optional<CubeNetLayout.Face> faceAt(double x, double z) {
      try {
         return Optional.of(this.adapter.layout().fromPlanar(new CubeNetLayout.PlanarPoint(x, z)).face());
      } catch (IllegalArgumentException ignored) {
         return Optional.empty();
      }
   }

   @Override
   protected Codec<? extends ChunkGenerator> codec() { return CODEC; }

   @Override
   public CompletableFuture<ChunkAccess> createBiomes(
      Executor executor, RandomState random, Blender blender, StructureManager structures, ChunkAccess chunk
   ) {
      return CompletableFuture.completedFuture(production.run(
         com.yucareux.tellus.worldgen.runtime.TellusNativeProductionPipeline.Stage.BIOMES, chunk, "cube native biome volume", lease -> {
            chunk.fillBiomesFromNoise(this.biomeSource, Climate.empty()); return chunk;
         }));
   }

   @Override
   public CompletableFuture<ChunkAccess> fillFromNoise(
      Executor executor, Blender blender, RandomState random, StructureManager structures, ChunkAccess chunk
   ) {
      Optional<SphereWorldModel.SphereChunkAddress> materializable = this.address(chunk.getPos())
         .filter(this.singularityPolicy::admitsTerrainMaterialization);
      if (materializable.isPresent()) {
         return CompletableFuture.supplyAsync(() -> {
            this.fillFromCanonical(chunk, materializable.get());
            return chunk;
         }, executor);
      }
      // Do not overwrite excluded canonical chunks with a derived view.
      if (!this.nativeApronEnabled() || this.address(chunk.getPos()).isPresent()) {
         return CompletableFuture.completedFuture(chunk);
      }
      Optional<CubeNetApronResolver.ChunkProjection> projection = this.apronProjection(chunk.getPos());
      return projection
         .map(candidate -> CompletableFuture.supplyAsync(() -> production.run(
            com.yucareux.tellus.worldgen.runtime.TellusNativeProductionPipeline.Stage.TERRAIN, chunk, "derived apron native view", lease -> {
            SphereWorldModel.SphereChunkAddress targetAddress = new SphereWorldModel.SphereChunkAddress(
               candidate.targetFace().index(), candidate.targetChunkX(), candidate.targetChunkZ());
            var canonical = this.faces[targetAddress.face()].terrainGrid(targetAddress);
            List<SphereChunkSampler.Column> columns = new ArrayList<>(256);
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
               columns.add(canonical.column(candidate.targetBlockX(x, z) & 15, candidate.targetBlockZ(x, z) & 15));
            }
            columns = this.applyCubeNetLandmarkGround(columns);
            columns = this.inlandWaterResolver == null ? columns : this.applyCubeNetShorelineBankRamp(chunk, columns);
             columns = this.applyCubeNetSiteGround(columns);
             this.materializer.fill(chunk, new SphereChunkSampler.TerrainGrid(targetAddress, columns),
                this.inlandWaterResolver == null ? null : this.cubeNetSurfaceDecisionResolver(chunk));
             this.placeCubeNetSiteSurfaces(chunk, false, false);
            this.applyCubeNetInlandFlow(chunk);
            return chunk;
         }), executor))
         .orElseGet(() -> CompletableFuture.completedFuture(chunk));
   }

   public Optional<CubeNetApronResolver.ChunkProjection> apronProjection(ChunkPos pos) {
      if (!this.nativeApronEnabled() || this.address(pos).isPresent()) return Optional.empty();
      return this.apronResolver.resolveChunk(pos.x, pos.z)
         .filter(candidate -> this.singularityPolicy.admitsTerrainMaterialization(
            new SphereWorldModel.SphereChunkAddress(candidate.targetFace().index(),
               candidate.targetChunkX(), candidate.targetChunkZ())));
   }

   private void fillFromCanonical(ChunkAccess chunk, SphereWorldModel.SphereChunkAddress address) {
      production.run(com.yucareux.tellus.worldgen.runtime.TellusNativeProductionPipeline.Stage.TERRAIN, chunk,
         "cube native-grid provider -> spherical kernel -> shared chunk writer; native flow/badlands", lease -> {
         var canonical = this.faces[address.face()].terrainGrid(address);
         List<SphereChunkSampler.Column> columns = new ArrayList<>(256);
         var face = CubeNetLayout.Face.of(address.face());
         for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            // Chunk origins and all face offsets are section aligned. The
            // inverse basis therefore also determines the local cell order;
            // floorMod handles reflected axes (cell 0 maps to cell 15).
            double[] local = this.adapter.layout().localVector(face, x + 0.5, z + 0.5);
            columns.add(canonical.column(Math.floorMod((int)Math.floor(local[0]), 16),
               Math.floorMod((int)Math.floor(local[1]), 16)));
         }
         columns = this.applyCubeNetLandmarkGround(columns);
         columns = this.inlandWaterResolver == null ? columns : this.applyCubeNetShorelineBankRamp(chunk, columns);
          var adjusted = new SphereChunkSampler.TerrainGrid(address, this.applyCubeNetSiteGround(columns));
         var resolver = this.inlandWaterResolver == null ? null : this.cubeNetSurfaceDecisionResolver(chunk);
         if (production.enabled()) TellusNativeSphericalTerrainStage.fill(chunk, this.model, this.adapter.layout(), adjusted,
            new com.yucareux.tellus.worldgen.decision.TellusGenerationContext(this.worldSeed, this.worldScale(), this.seaLevel, this.minY, this.maxY()),
            new com.yucareux.tellus.worldgen.decision.TellusSphericalDecisionKernel.Settings(this.cubeNetEnableWater,
               this.cubeNetTerrestrialHeightScale, this.cubeNetOceanicHeightScale), resolver == null ? null : resolver::resolve,
            new com.yucareux.tellus.worldgen.write.TellusMinecraft1201SemanticMapper(), lease);
         else this.materializer.fill(chunk, adjusted, resolver);
         this.applyCubeNetInlandFlow(chunk);
         this.applyCubeNetBadlandsBands(chunk, adjusted);
         this.placeCubeNetSiteSurfaces(chunk, false, false, adjusted);
         return null;
      });
   }

   /**
    * Resolves the same cover, climate and shoreline palette used by Earth for
    * a canonical spherical column. The resolver is scoped to one fill so all
    * neighbour water lookups stay deterministic and face-local caches are not
    * shared between chunk generation tasks.
    */
   private SphereTerrainMaterializer.SurfaceDecisionResolver cubeNetSurfaceDecisionResolver(ChunkAccess chunk) {
      Map<Long, SphereChunkSampler.SurfaceData> cache = new HashMap<>();
      return column -> this.resolveCubeNetSurfaceDecision(column, cache);
   }

   private CubeNetSurfacePolicy.Decision resolveCubeNetSurfaceDecision(
      SphereColumnContext column, Map<Long, SphereChunkSampler.SurfaceData> cache
   ) {
      if (!(this.biomeSource instanceof CubeNetBiomeSource)) {
         return CubeNetSurfacePolicy.resolve(column.point(), column.surface(), this.worldScale(), this.worldSeed);
      }
      SphereWorldModel.GeoPoint point = column.point();
      SphereChunkSampler.SurfaceData surface = column.surface();
      CubeNetLayout.Face face = CubeNetLayout.Face.of(column.address().face());
      CubeNetLayout.PlanarPoint planar = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(
         face, column.address().blockX() + 0.5, column.address().blockZ() + 0.5));
      int worldX = (int)Math.floor(planar.x());
      int worldZ = (int)Math.floor(planar.z());
      int surfaceY = this.materializer.height(surface);
      Holder<Biome> biome = this.biomeSource.getNoiseBiome(
         QuartPos.fromBlock(worldX), QuartPos.fromBlock(surfaceY), QuartPos.fromBlock(worldZ), Climate.empty());
      double earthX = EarthProjection.longitudeToBlockX(point.longitude(), this.worldScale());
      double earthZ = EarthProjection.latToBlockZ(point.latitude(), this.worldScale());
      int earthBlockX = coordinateForEarth(earthX);
      int earthBlockZ = coordinateForEarth(earthZ);
      int visualCover = surface.coverClass();
      try {
         visualCover = TellusWorldgenSources.landCover().sampleVisualCoverClass(earthBlockX, earthBlockZ, this.worldScale());
      } catch (RuntimeException ignored) {
         // Cache misses retain the canonical raw cover, matching the source's
         // non-blocking fallback used by the biome source.
      }
      visualCover = CubeNetTravelTerrainRules.surfaceCover(surface.coverClass(), visualCover, biome,
         this.cubeNetClimateBasedBuiltUpTerrain);
      byte climateGroup = cubeNetClimateGroupForBiome(biome);
      int heightAboveSea = surfaceY - this.seaLevel;
      int slopeDiff = finite(surface.neighbourhood().gradient().slopeDegrees())
         ? Math.max(0, Math.min(8, (int)Math.round(surface.neighbourhood().gradient().slopeDegrees() / 9.0))) : 0;
      int convexity = cubeNetConvexity(worldX, worldZ, surfaceY, cache);
      CubeNetSurfacePolicy.Shoreline shoreline = this.cubeNetShoreline(
         worldX, worldZ, surface, cache);
      CubeNetSurfacePolicy.BiomeSurface biomeSurface = cubeNetBiomeSurface(biome);
      int zoneHeight = MountainElevationZones.zoneHeight(heightAboveSea,
         MountainElevationZones.band(point.latitude(), this.worldScale(), 1.0, 1.0, false, false));
      return CubeNetSurfacePolicy.resolveEarthEquivalent(point, surface, this.worldScale(), this.worldSeed,
         visualCover, climateGroup, zoneHeight, slopeDiff, convexity, shoreline, biomeSurface,
         earthBlockX, earthBlockZ);
   }

   private CubeNetSurfacePolicy.Shoreline cubeNetShoreline(
      int worldX, int worldZ, SphereChunkSampler.SurfaceData surface,
      Map<Long, SphereChunkSampler.SurfaceData> cache
   ) {
      if (surface.waterAvailable()) return CubeNetSurfacePolicy.Shoreline.NONE;
      int maxRadius = Math.max(this.inlandShorelineRadius, this.oceanShorelineRadius);
      int best = Integer.MAX_VALUE;
      boolean inland = false;
      for (int dz = -maxRadius; dz <= maxRadius; dz++) for (int dx = -maxRadius; dx <= maxRadius; dx++) {
         if (dx == 0 && dz == 0) continue;
         int distance = Math.max(Math.abs(dx), Math.abs(dz));
         if (distance > maxRadius) continue;
         SphereChunkSampler.SurfaceData neighbour = this.surfaceDataAtPlanar(worldX + dx, worldZ + dz, cache);
         if (neighbour == null || !neighbour.waterAvailable()) continue;
         int radius = neighbour.inlandWater() ? this.inlandShorelineRadius : this.oceanShorelineRadius;
         if (distance <= radius && distance < best) {
            best = distance;
            inland = neighbour.inlandWater();
         }
      }
      return best == Integer.MAX_VALUE ? CubeNetSurfacePolicy.Shoreline.NONE
         : new CubeNetSurfacePolicy.Shoreline(
            inland ? MountainSurfaceRules.ShorelineKind.INLAND : MountainSurfaceRules.ShorelineKind.OCEAN, best);
   }

   private int cubeNetConvexity(int worldX, int worldZ, int surfaceY,
      Map<Long, SphereChunkSampler.SurfaceData> cache) {
      int sum = 0;
      int count = 0;
      int step = TerrainSlopePolicy.SAMPLE_RADIUS_BLOCKS;
      for (int[] offset : new int[][]{{step, 0}, {-step, 0}, {0, step}, {0, -step}}) {
         SphereChunkSampler.SurfaceData neighbour = this.surfaceDataAtPlanar(
            worldX + offset[0], worldZ + offset[1], cache);
         if (neighbour == null || !neighbour.elevationAvailable()) continue;
         sum += this.materializer.height(neighbour);
         count++;
      }
      return count == 4 ? Math.max(-8, Math.min(8, sum / 4 - surfaceY)) : 0;
   }

   private static byte cubeNetClimateGroupForBiome(Holder<Biome> biome) {
      if (biome.is(Biomes.MANGROVE_SWAMP) || biome.is(BiomeTags.IS_JUNGLE) || biome.is(BiomeTags.IS_SAVANNA)) return 1;
      if (biome.is(Biomes.DESERT) || biome.is(BiomeTags.IS_BADLANDS)) return 2;
      if (biome.is(Biomes.FROZEN_PEAKS) || biome.is(Biomes.SNOWY_PLAINS)
         || biome.is(Biomes.SNOWY_SLOPES) || biome.is(Biomes.ICE_SPIKES)) return 5;
      if (biome.is(BiomeTags.IS_TAIGA) || biome.is(Biomes.GROVE)
         || biome.is(Biomes.JAGGED_PEAKS) || biome.is(Biomes.WINDSWEPT_GRAVELLY_HILLS)) return 4;
      return (byte)(!biome.is(BiomeTags.IS_OCEAN) && !biome.is(BiomeTags.IS_RIVER) ? 3 : 0);
   }

   private static CubeNetSurfacePolicy.BiomeSurface cubeNetBiomeSurface(Holder<Biome> biome) {
      if (biome.is(BiomeTags.IS_OCEAN)) return CubeNetSurfacePolicy.BiomeSurface.OCEAN;
      if (biome.is(BiomeTags.IS_RIVER)) return CubeNetSurfacePolicy.BiomeSurface.RIVER;
      if (biome.is(Biomes.MUSHROOM_FIELDS)) return CubeNetSurfacePolicy.BiomeSurface.MUSHROOM;
      if (biome.is(Biomes.BEACH)) return CubeNetSurfacePolicy.BiomeSurface.BEACH;
      if (biome.is(Biomes.SNOWY_BEACH)) return CubeNetSurfacePolicy.BiomeSurface.SNOWY_BEACH;
      if (biome.is(Biomes.STONY_SHORE)) return CubeNetSurfacePolicy.BiomeSurface.STONY_SHORE;
      if (biome.is(BiomeTags.IS_BADLANDS)) return CubeNetSurfacePolicy.BiomeSurface.BADLANDS;
      if (biome.is(Biomes.DESERT)) return CubeNetSurfacePolicy.BiomeSurface.DESERT;
      if (biome.is(Biomes.MANGROVE_SWAMP)) return CubeNetSurfacePolicy.BiomeSurface.MANGROVE;
      if (biome.is(Biomes.SWAMP)) return CubeNetSurfacePolicy.BiomeSurface.SWAMP;
      if (biome.is(Biomes.STONY_PEAKS)) return CubeNetSurfacePolicy.BiomeSurface.STONY_PEAKS;
      if (biome.is(Biomes.WINDSWEPT_GRAVELLY_HILLS)) return CubeNetSurfacePolicy.BiomeSurface.GRAVELLY;
      return CubeNetSurfacePolicy.BiomeSurface.DEFAULT;
   }

   private static boolean finite(double value) { return Double.isFinite(value); }

   /** Applies Earth landmark flattening to canonical columns before materialization. */
   private List<SphereChunkSampler.Column> applyCubeNetLandmarkGround(List<SphereChunkSampler.Column> columns) {
      List<LandmarkPlacement> placements = this.landmarks.placements();
      if (placements.isEmpty()) return columns;
      List<SphereChunkSampler.Column> adjusted = null;
      for (int index = 0; index < columns.size(); index++) {
         SphereChunkSampler.Column column = columns.get(index);
         SphereWorldModel.GeoPoint point = column.point();
         int earthX = coordinateForEarth(EarthProjection.longitudeToBlockX(point.longitude(), this.worldScale()));
         int earthZ = coordinateForEarth(EarthProjection.latToBlockZ(point.latitude(), this.worldScale()));
         int flattened = Integer.MIN_VALUE;
         for (LandmarkPlacement landmark : placements) {
            int candidate = landmark.flattenedSurface(earthX, earthZ);
            if (candidate != Integer.MIN_VALUE) {
               flattened = candidate;
               break;
            }
         }
         if (flattened == Integer.MIN_VALUE) continue;
         if (adjusted == null) adjusted = new ArrayList<>(columns);
         double elevation = (flattened - this.seaLevel) * this.worldScale();
         adjusted.set(index, column.withData(column.data().withoutWater().withElevation(elevation)));
      }
      return adjusted == null ? columns : List.copyOf(adjusted);
   }

   private void applyCubeNetInlandFlow(ChunkAccess chunk) {
      if (this.inlandWaterResolver == null) return;
      for (int localZ = 0; localZ < 16; localZ++) for (int localX = 0; localX < 16; localX++) {
         int worldX = chunk.getPos().getMinBlockX() + localX;
         int worldZ = chunk.getPos().getMinBlockZ() + localZ;
         BlockAddress block = this.resolveBlock(worldX, worldZ).orElse(null);
         if (block == null) continue;
         SphereWorldModel.GeoPoint point = this.model.exactSurfacePoint(
            block.address().face(), block.x() + 0.5, block.z() + 0.5);
         SphereChunkSampler.SurfaceData surface = this.faces[block.address().face()].terrainPoint(
            new SphereWorldModel.SphereBlockAddress(block.address().face(), block.x(), block.z()), 1).data();
         if (surface == null || !surface.inlandWater()) continue;
         CubeNetInlandWaterResolver.Sample flow = this.inlandWaterResolver.sample(point, surface);
         if (!flow.hasWater() || flow.flowLevel() <= 0) continue;
         int waterY = this.materializer.height(surface.waterSurfaceMeters());
         int terrainY = flow.falling() ? this.materializer.height(flow.terrainSurfaceMeters()) : 0;
         var resolved = com.yucareux.tellus.worldgen.decision.TellusCubeInlandFlowDecisionKernel.resolve(
            this.minY, this.maxY(), flow.hasWater(), flow.flowLevel(), flow.falling(), waterY, terrainY);
         if (resolved.isEmpty()) continue;
         var band = resolved.orElseThrow();
         BlockState state = Blocks.WATER.defaultBlockState().setValue(
            net.minecraft.world.level.block.LiquidBlock.LEVEL, band.level());
         for (int y = band.bottomY(); y <= band.topY(); y++) {
            BlockPos pos = new BlockPos(worldX, y, worldZ);
            MinecraftVersionCompat.setBlockState(chunk, pos, state);
            if (chunk instanceof ProtoChunk proto) MinecraftVersionCompat.markPosForPostProcessing(proto, pos);
         }
      }
   }

   private List<SphereChunkSampler.Column> applyCubeNetShorelineBankRamp(
      ChunkAccess chunk, List<SphereChunkSampler.Column> columns
   ) {
      if (!this.shorelineBlendCliffLimit
         || Math.max(this.inlandShorelineRadius, this.oceanShorelineRadius) <= 0) {
         return columns;
      }
      Map<Long, SphereChunkSampler.SurfaceData> cache = new HashMap<>();
      List<SphereChunkSampler.Column> adjusted = new ArrayList<>(columns);
      int minX = chunk.getPos().getMinBlockX();
      int minZ = chunk.getPos().getMinBlockZ();
      for (int localZ = 0; localZ < 16; localZ++) for (int localX = 0; localX < 16; localX++) {
         int index = localZ * 16 + localX;
         adjusted.set(index, this.applyCubeNetShorelineBankRampColumn(
            minX + localX, minZ + localZ, columns.get(index), cache));
      }
      return List.copyOf(adjusted);
   }

   private SphereChunkSampler.Column applyCubeNetShorelineBankRampColumn(
      int worldX, int worldZ, SphereChunkSampler.Column column,
      Map<Long, SphereChunkSampler.SurfaceData> cache
   ) {
      if (!this.shorelineBlendCliffLimit
         || Math.max(this.inlandShorelineRadius, this.oceanShorelineRadius) <= 0) {
         return column;
      }
      SphereChunkSampler.SurfaceData surface = column.data();
      if (!surface.elevationAvailable() || surface.waterAvailable()) return column;
      BlockAddress resolved = this.resolveBlock(worldX, worldZ).orElse(null);
      if (resolved != null) {
         SphereWorldModel.GeoPoint point = this.model.exactSurfacePoint(
            resolved.address().face(), resolved.x() + 0.5, resolved.z() + 0.5);
         if (this.inlandWaterResolver != null && this.inlandWaterResolver.isInlandBank(point)) return column;
      }
      int terrainY = this.materializer.height(surface);
      int allowedY = Integer.MAX_VALUE;
      int searchRadius = Math.max(this.inlandShorelineRadius, this.oceanShorelineRadius);
      for (int dz = -searchRadius; dz <= searchRadius; dz++) {
         for (int dx = -searchRadius; dx <= searchRadius; dx++) {
            if (dx == 0 && dz == 0) continue;
            int distance = Math.max(Math.abs(dx), Math.abs(dz));
            if (distance > searchRadius) continue;
            SphereChunkSampler.SurfaceData neighbour = this.surfaceDataAtPlanar(
               worldX + dx, worldZ + dz, cache);
            if (neighbour == null || !neighbour.waterAvailable()) continue;
            int radius = neighbour.inlandWater()
               ? this.inlandShorelineRadius : this.oceanShorelineRadius;
            if (distance > radius) continue;
            int waterY = this.materializer.height(neighbour.waterSurfaceMeters());
            allowedY = Math.min(allowedY, waterY + distance);
         }
      }
      if (allowedY == Integer.MAX_VALUE || terrainY - allowedY < CUBE_NET_SHORELINE_MIN_CLIFF
         || terrainY <= allowedY) return column;
      int rampedY = Math.max(this.minY + 1, allowedY);
      double elevation = (rampedY - this.seaLevel) * this.worldScale();
      return new SphereChunkSampler.Column(column.address(), column.point(), surface.withElevation(elevation));
   }

   @FunctionalInterface
   interface BadlandsColumnPredicate {
      boolean test(int worldX, int surfaceY, int worldZ);
   }

   private BadlandsColumnPredicate badlandsPredicateOverrideForTesting;

   /** Changes only biome admission; tests still execute the production band kernel and writer. */
   void setBadlandsPredicateForTesting(BadlandsColumnPredicate predicate) {
      this.badlandsPredicateOverrideForTesting = Objects.requireNonNull(predicate, "predicate");
   }

   private BadlandsColumnPredicate badlandsPredicate() {
      if (this.badlandsPredicateOverrideForTesting != null) return this.badlandsPredicateOverrideForTesting;
      if (!(this.biomeSource instanceof CubeNetBiomeSource)) return null;
      return (x, y, z) -> this.biomeSource.getNoiseBiome(
         QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z), Climate.empty()).is(BiomeTags.IS_BADLANDS);
   }

   /** Applies Tellus's layered badlands cliff material to canonical columns. */
   private void applyCubeNetBadlandsBands(ChunkAccess chunk) {
      this.applyCubeNetBadlandsBands(chunk, null);
   }

   private void applyCubeNetBadlandsBands(ChunkAccess chunk, SphereChunkSampler.TerrainGrid preparedGrid) {
      var badlands = this.badlandsPredicate();
      if (badlands == null) return;
      Map<Long, SphereChunkSampler.SurfaceData> cache = new HashMap<>();
      Map<Long, Boolean> quartBadlandsCache = this.badlandsPredicateOverrideForTesting == null ? new HashMap<>() : null;
      BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
      boolean changed = false;
      for (int localZ = 0; localZ < 16; localZ++) for (int localX = 0; localX < 16; localX++) {
         int worldX = chunk.getPos().getMinBlockX() + localX;
         int worldZ = chunk.getPos().getMinBlockZ() + localZ;
         if (preparedGrid != null && quartBadlandsCache != null) {
            SphereChunkSampler.SurfaceData approx = preparedGrid.column(localX, localZ).data();
            if (approx == null || !approx.elevationAvailable() || approx.waterAvailable()) continue;
            int approxY = this.materializer.height(approx);
            if (!this.isBadlandsColumn(badlands, quartBadlandsCache, worldX, approxY, worldZ)) continue;
         }
         SphereChunkSampler.SurfaceData surface = this.finalSurfaceDataAtPlanar(worldX, worldZ, cache);
         if (surface == null || !surface.elevationAvailable() || surface.waterAvailable()) continue;
         int surfaceY = this.materializer.height(surface);
         if (!this.isBadlandsColumn(badlands, quartBadlandsCache, worldX, surfaceY, worldZ)) continue;
         BlockAddress resolved = this.resolveBlock(worldX, worldZ).orElse(null);
         int materialX = worldX;
         int materialZ = worldZ;
         if (resolved != null) {
            SphereWorldModel.GeoPoint point = this.model.exactSurfacePoint(
               resolved.address().face(), resolved.x() + 0.5, resolved.z() + 0.5);
            materialX = coordinateForEarth(EarthProjection.longitudeToBlockX(point.longitude(), this.worldScale()));
            materialZ = coordinateForEarth(EarthProjection.latToBlockZ(point.latitude(), this.worldScale()));
         }
         var cells = com.yucareux.tellus.worldgen.decision.TellusCubeBadlandsDecisionKernel.resolve(
            this.minY, surfaceY, this.worldScale(), surface.neighbourhood().relief(),
            surface.neighbourhood().gradient().slopeDegrees(), materialX, materialZ);
         for (var cell : cells) {
            cursor.set(worldX, cell.y(), worldZ);
            MinecraftVersionCompat.setBlockState(chunk, cursor,
               com.yucareux.tellus.worldgen.write.TellusNativeSemanticMaterials.state(cell.material()));
         }
         changed |= !cells.isEmpty();
      }
      if (changed) chunk.setUnsaved(true);
   }

   private boolean isBadlandsColumn(
      BadlandsColumnPredicate badlands, Map<Long, Boolean> quartCache, int worldX, int surfaceY, int worldZ
   ) {
      if (quartCache == null) return badlands.test(worldX, surfaceY, worldZ);
      int qx = QuartPos.fromBlock(worldX);
      int qy = QuartPos.fromBlock(surfaceY);
      int qz = QuartPos.fromBlock(worldZ);
      long key = ((long)(qx & 0x3FFFFF) << 42) | ((long)(qz & 0x3FFFFF) << 20) | (qy & 0xFFFFFL);
      Boolean cached = quartCache.get(key);
      if (cached != null) return cached;
      boolean result = badlands.test(worldX, surfaceY, worldZ);
      quartCache.put(key, result);
      return result;
   }

   private BlockState cubeNetBadlandsBand(int worldX, int worldZ, int y) {
      return switch (BadlandsTerrainPolicy.bandMaterialIndex(worldX, worldZ, y)) {
         case BadlandsTerrainPolicy.ORANGE_TERRACOTTA -> TellusBlockReferences.terracottaState("ORANGE");
         case BadlandsTerrainPolicy.YELLOW_TERRACOTTA -> TellusBlockReferences.terracottaState("YELLOW");
         case BadlandsTerrainPolicy.BROWN_TERRACOTTA -> TellusBlockReferences.terracottaState("BROWN");
         case BadlandsTerrainPolicy.RED_TERRACOTTA -> TellusBlockReferences.terracottaState("RED");
         case BadlandsTerrainPolicy.LIGHT_GRAY_TERRACOTTA -> TellusBlockReferences.terracottaState("LIGHT_GRAY");
         case BadlandsTerrainPolicy.WHITE_TERRACOTTA -> TellusBlockReferences.terracottaState("WHITE");
         default -> Blocks.TERRACOTTA.defaultBlockState();
      };
   }

   private BlockState cubeNetBadlandsPlateauTop(int worldX, int worldZ) {
      return switch (BadlandsTerrainPolicy.plateauMaterialIndex(worldX, worldZ)) {
         case BadlandsTerrainPolicy.PLATEAU_TERRACOTTA,
            BadlandsTerrainPolicy.PLATEAU_BROWN_TERRACOTTA -> Blocks.TERRACOTTA.defaultBlockState();
         case BadlandsTerrainPolicy.PLATEAU_COARSE_DIRT -> Blocks.COARSE_DIRT.defaultBlockState();
         default -> Blocks.RED_SAND.defaultBlockState();
      };
   }

   @Override
   public int getBaseHeight(int x, int z, Heightmap.Types type, LevelHeightAccessor accessor, RandomState random) {
      var runtime = this.siteRuntime();
      if (runtime != null) {
         var block = this.resolveBlock(x,z).orElse(null);
         if (block == null) return accessor.getMinBuildHeight();
         var region = runtime.regionForCell(block.address().face(), block.x(), block.z());
         if (region.hasEarthworkAt(block.x(), block.z()) || region.surfaceAt(block.x(), block.z()) != null) {
            var column = this.effectiveSiteColumn(this.naturalSiteColumn(block.address().face(), block.x(), block.z()), region);
            var plan = this.siteColumnPlan(column, accessor.getMinBuildHeight(), accessor.getMaxBuildHeight());
            for (int y=plan.topY();y>=accessor.getMinBuildHeight();y--)
               if (type.isOpaque().test(plan.stateAt(y,accessor.getMinBuildHeight()))) return y+1;
            return accessor.getMinBuildHeight();
         }
      }
      return this.resolveBlock(x, z).map(block -> this.faces[block.address().face()].getBaseHeightAt(
         block.address(), block.x(), block.z(), type, accessor)).orElse(accessor.getMinBuildHeight());
   }

   @Override
   public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor accessor, RandomState random) {
      var runtime = this.siteRuntime();
      if (runtime != null) {
         var block = this.resolveBlock(x,z).orElse(null);
         if (block == null) {
            BlockState[] states = new BlockState[accessor.getHeight()];
            Arrays.fill(states,Blocks.AIR.defaultBlockState());
            return new NoiseColumn(accessor.getMinBuildHeight(),states);
         }
         var region = runtime.regionForCell(block.address().face(), block.x(), block.z());
         if (region.hasEarthworkAt(block.x(), block.z()) || region.surfaceAt(block.x(), block.z()) != null) {
            BlockState[] states = new BlockState[accessor.getHeight()];
            Arrays.fill(states,Blocks.AIR.defaultBlockState());
            var column = this.effectiveSiteColumn(this.naturalSiteColumn(block.address().face(), block.x(), block.z()), region);
            var plan = this.siteColumnPlan(column, accessor.getMinBuildHeight(), accessor.getMaxBuildHeight());
            for(int i=0;i<states.length;i++) states[i]=plan.stateAt(accessor.getMinBuildHeight()+i,accessor.getMinBuildHeight());
            return new NoiseColumn(accessor.getMinBuildHeight(),states);
         }
      }
      return this.resolveBlock(x, z).map(block -> this.faces[block.address().face()].getBaseColumnAt(
         block.address(), block.x(), block.z(), accessor)).orElseGet(() -> {
            BlockState[] states = new BlockState[accessor.getHeight()];
            Arrays.fill(states, Blocks.AIR.defaultBlockState());
            return new NoiseColumn(accessor.getMinBuildHeight(), states);
         });
   }

   @Override public int getGenDepth() { return this.height; }
   @Override public int getSeaLevel() { return this.seaLevel; }
   @Override public int getMinY() { return this.minY; }
   @Override public void buildSurface(WorldGenRegion level, StructureManager structures, RandomState random, ChunkAccess chunk) { }
   @Override public void applyCarvers(WorldGenRegion level, long seed, RandomState random, BiomeManager biomes,
      StructureManager structures, ChunkAccess chunk, GenerationStep.Carving step) {
      if (step != GenerationStep.Carving.AIR) return;
      production.run(com.yucareux.tellus.worldgen.runtime.TellusNativeProductionPipeline.Stage.CARVERS, chunk,
         "cube native spherical cave/ore/geology kernel and apron projection", lease -> {
            this.applyNativeCarvers(level, seed, random, biomes, structures, chunk); return null;
         });
   }
   private void applyNativeCarvers(WorldGenRegion level, long seed, RandomState random, BiomeManager biomes,
      StructureManager structures, ChunkAccess chunk) {
      if (!this.cubeNetCaves && !this.cubeNetOreVeins && !this.cubeNetGeologicalStonePatches) return;
      SphereWorldModel.SphereChunkAddress address = this.address(chunk.getPos())
         .filter(this.singularityPolicy::admitsTerrainMaterialization).orElse(null);
      if (address == null) {
         this.applyCarversToApron(level, seed, random, structures, chunk);
         return;
      }
      this.applySphericalCarvers(chunk, address, seed, random, structures);
   }

   private void applySphericalCarvers(
      ChunkAccess chunk, SphereWorldModel.SphereChunkAddress address, long seed,
      RandomState random, StructureManager structures
   ) {
      UndergroundColumns columns = this.undergroundColumns(chunk.getPos(), address);
      this.cubeNetSphericalCaveSampler.apply(
         this.model,
         address,
         this.sphericalCaveField(seed),
         chunk,
         this.minY,
         this.seaLevel,
         this.cubeNetCaves,
         this.cubeNetCavesReachSurface,
         this.cubeNetOreVeins,
         this.cubeNetGeologicalStonePatches,
         columns.surfaceY(),
         columns.surfaceSampler(),
         columns.floodGuardY(),
         columns.generationFloorY(),
         this.undergroundStructureExclusions(structures, chunk.getPos()),
         (written, pos, state, fluid) -> {
            MinecraftVersionCompat.setBlockState(written, pos, state);
            if (fluid && written instanceof ProtoChunk proto) {
               MinecraftVersionCompat.markPosForPostProcessing(proto, pos);
            }
         }
      );
   }

   private CubeNetSphericalCaveField sphericalCaveField(long seed) {
      CubeNetSphericalCaveField cached = this.sphericalCaveField;
      if (cached != null && this.sphericalCaveSeed == seed) return cached;
      synchronized (this) {
         cached = this.sphericalCaveField;
         if (cached == null || this.sphericalCaveSeed != seed) {
            cached = new CubeNetSphericalCaveField(seed);
            this.sphericalCaveField = cached;
            this.sphericalCaveSeed = seed;
         }
         return cached;
      }
   }

   private List<UndergroundStructureExclusion.Box> undergroundStructureExclusions(
      StructureManager structures, ChunkPos pos
   ) {
      if (structures == null) return List.of();
      List<UndergroundStructureExclusion.Box> exclusions = new ArrayList<>();
      Map<Long, Integer> surfaces = new HashMap<>();
      Map<Long, SphereChunkSampler.SurfaceData> columns = new HashMap<>();
      for (StructureStart start : WorldgenApi.structureStarts(structures, pos,
         structure -> UndergroundStructureExclusion.protectsProjectedCarving(structure.terrainAdaptation()))) {
         if (start == null || !start.isValid()) continue;
         BoundingBox bounds = start.getBoundingBox();
         int x = bounds.minX() + (bounds.maxX() - bounds.minX()) / 2;
         int z = bounds.minZ() + (bounds.maxZ() - bounds.minZ()) / 2;
         if (!UndergroundStructureExclusion.isUnderground(bounds.maxY(),
            this.surfaceYAtPlanar(x, z, surfaces, columns))) continue;
         var adjustment = start.getStructure().terrainAdaptation();
         int margin = UndergroundStructureProtection.usesBoundedCavernEnvelope(adjustment)
            ? UndergroundStructureProtection.CAVERN_PIECE_CARVER_MARGIN
            : UndergroundStructureExclusion.CARVER_MARGIN;
         for (StructurePiece piece : start.getPieces()) {
            BoundingBox b = piece.getBoundingBox();
            var box = new UndergroundStructureExclusion.Box(b.minX(), b.minY(), b.minZ(),
               b.maxX(), b.maxY(), b.maxZ(), margin,
               UndergroundStructureExclusion.protectsFeaturePlacement(adjustment));
            if (box.intersectsHorizontal(pos.getMinBlockX(), pos.getMinBlockZ(),
               pos.getMaxBlockX(), pos.getMaxBlockZ(), margin)) exclusions.add(box);
         }
      }
      return List.copyOf(exclusions);
   }

   /** Physical-face halo: guard policies do not depend on whether an apron view is enabled. */
   UndergroundColumns undergroundColumns(ChunkPos pos, SphereWorldModel.SphereChunkAddress address) {
      Map<Long, Integer> surfaceCache = new HashMap<>();
      Map<SphereWorldModel.SphereBlockAddress, SphereChunkSampler.SurfaceData> columnCache = new HashMap<>();
      var face = CubeNetLayout.Face.of(address.face());
      var placement = this.adapter.layout().placement(face);
      int chunkMinX = pos.getMinBlockX();
      int chunkMinZ = pos.getMinBlockZ();
      java.util.function.BiFunction<Integer, Integer, SphereChunkSampler.SurfaceData> sample = (x, z) -> {
         double dx = x - chunkMinX - 7.5;
         double dz = z - chunkMinZ - 7.5;
         return this.undergroundSurfaceData(face,
            address.blockX() + 8.0 + placement.uAxisX() * dx + placement.uAxisZ() * dz,
            address.blockZ() + 8.0 + placement.vAxisX() * dx + placement.vAxisZ() * dz, columnCache);
      };
      IntBinaryOperator surfaceSampler = (x, z) -> surfaceCache.computeIfAbsent(ChunkPos.asLong(x, z), key -> {
         var data = sample.apply(x, z);
         return data == null ? this.minY : this.materializer.plan(data, this.minY, this.maxY()).surfaceY();
      });
      int[] surfaceYByColumn = new int[256];
      int[] floodGuardYByColumn = new int[256];
      int[] generationFloorYByColumn = new int[256];
      Arrays.fill(floodGuardYByColumn, Integer.MAX_VALUE);
      for (int localZ = 0; localZ < 16; localZ++) {
         for (int localX = 0; localX < 16; localX++) {
            int index = (localZ << 4) | localX;
            int worldX = chunkMinX + localX;
            int worldZ = chunkMinZ + localZ;
            int surfaceY = surfaceSampler.applyAsInt(worldX, worldZ);
            surfaceYByColumn[index] = surfaceY;
            generationFloorYByColumn[index] = CubeNetUndergroundPolicy.generationFloorY(
               surfaceY, this.cubeNetUndergroundDepth, this.minY
            );
            for (int dz = -CubeNetUndergroundPolicy.WATER_HALO; dz <= CubeNetUndergroundPolicy.WATER_HALO; dz++) {
               for (int dx = -CubeNetUndergroundPolicy.WATER_HALO; dx <= CubeNetUndergroundPolicy.WATER_HALO; dx++) {
                  SphereChunkSampler.SurfaceData water = sample.apply(worldX + dx, worldZ + dz);
                  if (water == null || !water.waterAvailable()) continue;
                  int waterY = this.materializer.height(water.waterSurfaceMeters());
                  int waterFloorY = this.materializer.height(water);
                  int guardY = CubeNetUndergroundPolicy.floodGuardY(waterFloorY, waterY, water.oceanWater());
                  floodGuardYByColumn[index] = Math.min(floodGuardYByColumn[index], guardY);
               }
            }
         }
      }
      return new UndergroundColumns(surfaceYByColumn, floodGuardYByColumn, generationFloorYByColumn, surfaceSampler);
   }

   private SphereChunkSampler.SurfaceData undergroundSurfaceData(
      CubeNetLayout.Face face, double u, double v,
      Map<SphereWorldModel.SphereBlockAddress, SphereChunkSampler.SurfaceData> cache
   ) {
      double size = this.adapter.layout().faceSize();
      boolean outsideU = u < 0.0 || u >= size;
      boolean outsideV = v < 0.0 || v >= size;
      if (outsideU && outsideV) return null; // Existing vertex quarantine.
      if (outsideU || outsideV) {
         CubeNetLayout.Side side = outsideU
            ? u < 0.0 ? CubeNetLayout.Side.WEST : CubeNetLayout.Side.EAST
            : v < 0.0 ? CubeNetLayout.Side.NORTH : CubeNetLayout.Side.SOUTH;
         double penetration = outsideU ? u < 0.0 ? -u : u-size : v < 0.0 ? -v : v-size;
         var target = this.adapter.layout().mapAcross(face, side, outsideU ? v : u, penetration);
         face = target.face();
         u = target.u();
         v = target.v();
      }
      var block = new SphereWorldModel.SphereBlockAddress(face.index(), (long)Math.floor(u), (long)Math.floor(v));
      var runtime = this.siteRuntime();
      return cache.computeIfAbsent(block, key -> {
         if (runtime != null && runtime.regionForCell(key.face(), Math.toIntExact(key.blockX()), Math.toIntExact(key.blockZ()))
            .hasEarthworkAt(Math.toIntExact(key.blockX()), Math.toIntExact(key.blockZ()))) {
            return this.effectiveSiteColumn(this.naturalSiteColumn(key.face(), key.blockX(), key.blockZ())).data();
         }
         return this.faces[key.face()].terrainPoint(key, 1).data();
      });
   }

   record UndergroundColumns(int[] surfaceY, int[] floodGuardY, int[] generationFloorY, IntBinaryOperator surfaceSampler) { }

   /** Samples the canonical spherical owner, then mirrors every Y into the apron view. */
   private void applyCarversToApron(
      WorldGenRegion level, long seed, RandomState random, StructureManager structures, ChunkAccess apron
   ) {
      CubeNetApronResolver.ChunkProjection projection = this.apronProjection(apron.getPos()).orElse(null);
      if (projection == null) return;
      ChunkPos ownerPos = CubeNetApronChunkSync.canonicalChunkPosition(this.adapter.layout(), projection);
      this.applyCarversToApron(level.registryAccess().registryOrThrow(Registries.BIOME), seed, random,
         level.hasChunk(ownerPos.x, ownerPos.z) ? structures : null, apron, projection);
   }

   void applyCarversToApron(
      Registry<net.minecraft.world.level.biome.Biome> biomeRegistry, long seed, RandomState random,
      StructureManager structures, ChunkAccess apron, CubeNetApronResolver.ChunkProjection projection
   ) {
      SphereWorldModel.SphereChunkAddress ownerAddress = new SphereWorldModel.SphereChunkAddress(
         projection.targetFace().index(), projection.targetChunkX(), projection.targetChunkZ());
      ChunkPos ownerPos = CubeNetApronChunkSync.canonicalChunkPosition(this.adapter.layout(), projection);
      ProtoChunk owner = new ProtoChunk(ownerPos, UpgradeData.EMPTY,
         apron.getHeightAccessorForGeneration(), biomeRegistry, null);
      this.fillFromCanonical(owner, ownerAddress);
      this.applySphericalCarvers(owner, ownerAddress, seed, random, structures);

      CubeNetLayout.Seam seam = this.adapter.layout().seam(projection.sourceFace(), projection.sourceSide());
      net.minecraft.world.level.block.Rotation rotation = CubeNetApronChunkSync.rotation(
         new CubeNetSeamTransform(this.adapter.layout(), seam)
            .targetToSourceClockwiseQuarterTurns().orElseThrow());
      BlockPos.MutableBlockPos sourcePos = new BlockPos.MutableBlockPos();
      BlockPos.MutableBlockPos targetPos = new BlockPos.MutableBlockPos();
      for (int localZ = 0; localZ < 16; localZ++) for (int localX = 0; localX < 16; localX++) {
         int targetX = projection.targetBlockX(localX, localZ);
         int targetZ = projection.targetBlockZ(localX, localZ);
         CubeNetLayout.PlanarPoint ownerPoint = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(
            projection.targetFace(), targetX + 0.5, targetZ + 0.5));
         int ownerX = (int)Math.floor(ownerPoint.x());
         int ownerZ = (int)Math.floor(ownerPoint.z());
         for (int y = this.minY; y < this.maxY(); y++) {
            sourcePos.set(ownerX, y, ownerZ);
            BlockState state = owner.getBlockState(sourcePos).rotate(rotation);
            int targetXWorld = apron.getPos().getMinBlockX() + localX;
            int targetZWorld = apron.getPos().getMinBlockZ() + localZ;
            targetPos.set(targetXWorld, y, targetZWorld);
            MinecraftVersionCompat.setBlockState(apron, targetPos, state);
            if (apron instanceof ProtoChunk proto && !state.getFluidState().isEmpty()) {
               MinecraftVersionCompat.markPosForPostProcessing(proto, targetPos);
            }
         }
      }
   }
   @Override public void applyBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structures) {
      production.run(com.yucareux.tellus.worldgen.runtime.TellusNativeProductionPipeline.Stage.DECORATION, chunk,
         "cube ordered owner decoration/shared snow sink/apron mirror", lease -> {
            this.applyNativeBiomeDecoration(level, chunk, structures); return null;
         });
   }
   private void applyNativeBiomeDecoration(WorldGenLevel level, ChunkAccess chunk, StructureManager structures) {
      // Only canonical chunks own decoration. Aprons receive the complete
      // decorated owner view below, which keeps vanilla features, Tellus
      // features and structures on one spherical owner.
       boolean canonical = this.address(chunk.getPos()).filter(this.singularityPolicy::admitsTerrainMaterialization).isPresent();
       Runnable cubeFeatures = this.prepareCubeNetFeatures(level, chunk);
       for (var stage : com.yucareux.tellus.worldgen.decision.TellusDecorationDecisionKernel.cube(canonical)) {
          switch (stage) {
             case VANILLA -> {
                 super.applyBiomeDecoration(this.guardSiteVegetationLevel(level), chunk, structures);
                 this.placeCubeNetSiteDetails(chunk);
              }
             case AXOLOTLS -> this.spawnCubeNetAxolotls(level, chunk);
             case TREES -> this.placeCubeNetTrees(level, chunk);
             case REALTIME_SNOW -> this.applyRealtimeSnowCover(level, chunk);
             case CUBE_FEATURES -> {
                 if (!canonical) this.placeCubeNetSiteDetails(chunk);
                 cubeFeatures.run();
              }
             case MIRROR_CANONICAL_VIEW -> this.mirrorCanonicalStructureView(level, chunk);
             default -> throw new IllegalStateException("unexpected Cube decoration stage: " + stage);
          }
       }
   }
   @Override public void spawnOriginalMobs(WorldGenRegion level) {
      ChunkPos center = level.getCenter();
      WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(RandomSupport.generateUniqueSeed()));
      random.setDecorationSeed(level.getSeed(), center.getMinBlockX(), center.getMinBlockZ());
      WorldgenApi.spawnMobs(level, center, random);
   }
       @Override
    public Pair<BlockPos, Holder<Structure>> findNearestMapStructure(ServerLevel level, HolderSet<Structure> structures,
       BlockPos position, int searchRadius, boolean skipKnownStructures) {
       if (skipKnownStructures) return null;
       boolean ancientCityQuery = this.structurePolicy.enabled("ancient_city")
          && structures.stream().anyMatch(holder -> holder.unwrapKey().map(MinecraftVersionCompat::keyPath)
             .filter("ancient_city"::equals).isPresent());
       CubeNetBiomeSource source = this.biomeSource instanceof CubeNetBiomeSource value ? value : null;
       if (!ancientCityQuery || source == null || !source.settings().caveGeneration() || !source.settings().deepDark()) {
          return super.findNearestMapStructure(level, structures, position, searchRadius, false);
       }
       source.beginStructureBiomeQueries();
       try {
          return super.findNearestMapStructure(level, structures, position, searchRadius, false);
       } finally {
          source.endStructureBiomeQueries();
       }
    }
@Override public void createStructures(RegistryAccess registry, ChunkGeneratorStructureState state,
      StructureManager structures, ChunkAccess chunk, StructureTemplateManager templates) {
      // Structures have one canonical owner. Aprons receive the owner's block
      // projection later and never create a second start at the seam view.
      if (this.address(chunk.getPos()).filter(this.singularityPolicy::admitsTerrainMaterialization).isPresent()) {
         super.createStructures(registry, state, structures, chunk, templates);
         this.filterCubeNetSurfaceStructureStarts(registry, chunk);
         this.filterCubeNetOsmCollisions(registry, chunk);
         this.retargetCubeNetUndergroundStarts(registry, chunk);
      }
   }
   @Override public void createReferences(WorldGenLevel level, StructureManager structures, ChunkAccess chunk) {
      if (this.address(chunk.getPos()).filter(this.singularityPolicy::admitsTerrainMaterialization).isPresent()) {
         super.createReferences(level, structures, chunk);
      }
   }

   private void retargetCubeNetUndergroundStarts(RegistryAccess registryAccess, ChunkAccess chunk) {
      Map<Long, SphereChunkSampler.SurfaceData> cache = new HashMap<>();
      int min = MinecraftVersionCompat.minY(chunk), max = min + chunk.getHeight() - 1;
      CubeNetNativeStructureAdapter.adapt(registryAccess,chunk,min,max,this.seaLevel,this.cubeNetEnableWater,
         this.worldScale(),this.worldSeed,(x,z) -> {
            var surface = this.surfaceDataAtPlanar(x,z,cache);
            if (surface == null || !surface.elevationAvailable()) return null;
            int terrain = Mth.clamp(this.materializer.height(surface),min,max);
            int water = this.cubeNetEnableWater && surface.waterAvailable()
               ? Mth.clamp(this.materializer.height(surface.waterSurfaceMeters()),min,max) : terrain;
            return new CubeNetNativeStructureAdapter.Column(terrain,water,surface.oceanWater());
         }, (x,z) -> {
            BlockAddress block = this.resolveBlock(x,z).orElse(null);
            return block == null ? null : this.model.exactSurfacePoint(block.address().face(),block.x()+0.5,block.z()+0.5);
         });
   }

   private void filterCubeNetOsmCollisions(RegistryAccess registryAccess, ChunkAccess chunk) {
      if (!this.cubeNetRoads && !this.cubeNetBuildings) return;
      SphereWorldModel.SphereChunkAddress address = this.address(chunk.getPos())
         .filter(this.singularityPolicy::admitsTerrainMaterialization).orElse(null);
      if (address == null) return;
      Registry<Structure> registry = MinecraftVersionCompat.registry(registryAccess, Registries.STRUCTURE);
      double marginMeters = 96.0;
      boolean hasCandidate = false;
      for (var entry : chunk.getAllStarts().entrySet()) {
         StructureStart start = entry.getValue();
         if (start == null || !start.isValid() || !cubeNetOsmCollisionStructure(registry, entry.getKey())) continue;
         hasCandidate = true;
         BoundingBox box = start.getBoundingBox();
         marginMeters = Math.max(marginMeters, CubeNetStructureCollision.queryMarginMeters(
            chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ(),
            new CubeNetStructureCollision.Rectangle(box.minX(), box.minZ(), box.maxX(), box.maxZ()), this.worldScale()));
       }
       if (!hasCandidate) return;
       var queryBounds = SphereChunkSampler.featureBounds(this.model,address,marginMeters);
       // NON_BLOCKING alone does not bound synchronous tile-key allocation.
       SphereChunkSampler.FeatureData data = CubeNetStructureCollision.boundedFeatures(queryBounds,
          this.cubeNetBuildings,this.cubeNetRoads,TellusWorldgenSources.osmBuildings(),TellusWorldgenSources.osmRoads());
      for (var entry : new ArrayList<>(chunk.getAllStarts().entrySet())) {
         StructureStart start = entry.getValue();
         if (start == null || !start.isValid() || !cubeNetOsmCollisionStructure(registry, entry.getKey())) continue;
         BoundingBox box = start.getBoundingBox();
         if (this.cubeNetStructureCollides(box, data, address)) {
            chunk.setStartForStructure(entry.getKey(), StructureStart.INVALID_START);
         }
      }
   }

   private boolean cubeNetOsmCollisionStructure(Registry<Structure> registry, Structure structure) {
      String path = MinecraftVersionCompat.registryKeyPath(registry, structure);
      if (path == null) return false;
      return path.startsWith("village") || VanillaStructurePlacement.isWoodlandMansionPath(path)
         || path.equals("desert_pyramid") || path.equals("desert_temple")
         || path.equals("jungle_pyramid") || path.equals("jungle_temple")
         || path.equals("pillager_outpost") || path.equals("igloo") || path.equals("swamp_hut")
         || path.equals("witch_hut") || path.startsWith("ruined_portal") || path.startsWith("trail_ruins")
         || VanillaStructurePlacement.isAbandonedCampPath(path);
   }

   private boolean cubeNetStructureCollides(BoundingBox box, SphereChunkSampler.FeatureData data,
      SphereWorldModel.SphereChunkAddress address) {
      return CubeNetStructureCollision.collides(this.model, this.adapter.layout(),
         new CubeNetStructureCollision.Rectangle(box.minX(), box.minZ(), box.maxX(), box.maxZ()),
         data, this.cubeNetRoads, this.cubeNetBuildings,
         !this.cubeNetBuildings || this.landmarks.placements().isEmpty() ? null
            : (x, z) -> !this.landmarks.intersecting(x, z, x, z).isEmpty());
   }

   private void filterCubeNetSurfaceStructureStarts(RegistryAccess registryAccess, ChunkAccess chunk) {
      Registry<Structure> registry = MinecraftVersionCompat.registry(registryAccess, Registries.STRUCTURE);
      Map<Long, SphereChunkSampler.SurfaceData> cache = new HashMap<>();
      for (var entry : new ArrayList<>(chunk.getAllStarts().entrySet())) {
         StructureStart start = entry.getValue();
         if (start == null || !start.isValid()) continue;
         String path = MinecraftVersionCompat.registryKeyPath(registry, entry.getKey());
         if (path == null) continue;
         BoundingBox box = start.getBoundingBox();
         boolean invalid = false;
         if (path.startsWith("village")) {
            invalid = this.structureStartTooSteep(box, 4, 4, 6, cache)
               || CubeNetStructurePlacement.footprintTouchesWater(
                  box.minX() - 2, box.maxX() + 2, box.minZ() - 2, box.maxZ() + 2, 8,
                  (x, z) -> this.structureWaterColumn(x, z, cache));
         } else if (VanillaStructurePlacement.isWoodlandMansionPath(path)) {
            invalid = this.structureStartTooSteep(box, 8, 6, 8, cache);
         } else if (VanillaStructurePlacement.isAbandonedCampPath(path)) {
            // Path-based discovery also guards versions without an abandoned-camp registry entry.
            invalid = !this.abandonedCampSiteUsable(start, cache);
         }
         if (invalid) chunk.setStartForStructure(entry.getKey(), StructureStart.INVALID_START);
      }
   }

   private boolean structureStartTooSteep(BoundingBox box, int margin, int step, int maxDelta,
      Map<Long, SphereChunkSampler.SurfaceData> cache) {
      return CubeNetStructurePlacement.surfaceTooSteep(
         box.minX() - margin, box.maxX() + margin, box.minZ() - margin, box.maxZ() + margin, step, maxDelta,
         (x, z) -> this.structureSurfaceY(x, z, cache));
   }

   private int structureSurfaceY(int x, int z, Map<Long, SphereChunkSampler.SurfaceData> cache) {
      SphereChunkSampler.SurfaceData surface = this.finalSurfaceDataAtPlanar(x, z, cache);
      return surface == null || !surface.elevationAvailable() ? this.minY : this.materializer.height(surface);
   }

   private boolean structureWaterColumn(int x, int z, Map<Long, SphereChunkSampler.SurfaceData> cache) {
      SphereChunkSampler.SurfaceData surface = this.surfaceDataAtPlanar(x, z, cache);
      return this.cubeNetEnableWater && surface != null && surface.waterAvailable()
         && this.materializer.height(surface.waterSurfaceMeters()) > this.materializer.height(surface);
   }

   private boolean abandonedCampSiteUsable(StructureStart start, Map<Long, SphereChunkSampler.SurfaceData> cache) {
      if (start.getPieces().isEmpty()) return false;
      int floorY = start.getPieces().get(0).getBoundingBox().minY();
      for (StructurePiece piece : start.getPieces()) {
         BoundingBox box = piece.getBoundingBox();
         for (int z = box.minZ(); z <= box.maxZ(); z++) {
            for (int x = box.minX(); x <= box.maxX(); x++) {
               if (this.structureWaterColumn(x, z, cache)
                  || !VanillaStructurePlacement.supportsRigidFloor(this.structureSurfaceY(x, z, cache), floorY)) return false;
            }
         }
      }
      return true;
   }

   private int surfaceYAtPlanar(
      int worldX,
      int worldZ,
      Map<Long, Integer> surfaceCache,
      Map<Long, SphereChunkSampler.SurfaceData> columnCache
   ) {
      long key = ChunkPos.asLong(worldX, worldZ);
      Integer cached = surfaceCache.get(key);
      if (cached != null) return cached;
      SphereChunkSampler.SurfaceData surface = null;
      var runtime = this.siteRuntime();
      if (runtime != null) {
         var block = this.resolveBlock(worldX, worldZ).orElse(null);
         if (block != null && runtime.regionForCell(block.address().face(), block.x(), block.z()).hasEarthworkAt(block.x(), block.z())) {
            surface = this.effectiveSiteColumn(this.naturalSiteColumn(block.address().face(), block.x(), block.z(), columnCache)).data();
         }
      }
      if (surface == null) surface = this.surfaceDataAtPlanar(worldX, worldZ, columnCache);
      int result = surface == null ? this.minY : this.materializer.plan(
         surface, this.minY, this.maxY()).surfaceY();
      surfaceCache.put(key, result);
      return result;
   }

   /** Final natural/site ground for consumers, never used by the raw site dependency graph. */
   private SphereChunkSampler.SurfaceData finalSurfaceDataAtPlanar(
      int worldX, int worldZ, Map<Long, SphereChunkSampler.SurfaceData> rawCache
   ) {
      var runtime = this.siteRuntime();
      if (runtime == null) return this.surfaceDataAtPlanar(worldX, worldZ, rawCache);
      var block = this.resolveBlock(worldX, worldZ).orElse(null);
      if (block == null) return null;
      if (!runtime.regionForCell(block.address().face(), block.x(), block.z()).hasEarthworkAt(block.x(), block.z())) {
         return this.surfaceDataAtPlanar(worldX, worldZ, rawCache);
      }
      return this.effectiveSiteColumn(this.naturalSiteColumn(
         block.address().face(), block.x(), block.z(), rawCache)).data();
   }

   private SphereChunkSampler.SurfaceData surfaceDataAtPlanar(
      int worldX,
      int worldZ,
      Map<Long, SphereChunkSampler.SurfaceData> cache
   ) {
      long key = ChunkPos.asLong(worldX, worldZ);
      SphereChunkSampler.SurfaceData cached = cache.get(key);
      if (cached != null) return cached;
      SphereChunkSampler.SurfaceData result = this.resolveBlock(worldX, worldZ)
         .map(block -> {
            SphereWorldModel.SphereBlockAddress address = new SphereWorldModel.SphereBlockAddress(
               block.address().face(), block.x(), block.z());
            return this.faces[address.face()].terrainPoint(address, 1).data();
         })
         .orElse(null);
      if (result != null) cache.put(key, result);
      return result;
   }

   /** Resolve road dependencies before native decoration starts writing this chunk. */
   private Runnable prepareCubeNetFeatures(WorldGenLevel level, ChunkAccess chunk) {
      if (!this.cubeNetRoads && !this.cubeNetBuildings) return () -> { };
      SphereWorldModel.SphereChunkAddress address = this.address(chunk.getPos())
         .filter(this.singularityPolicy::admitsTerrainMaterialization).orElse(null);
      CubeNetApronResolver.ChunkProjection apron = address == null ? this.apronProjection(chunk.getPos()).orElse(null) : null;
      if (address == null && apron == null) return () -> { };
      ChunkPos queryPos = address == null
         ? CubeNetApronChunkSync.canonicalChunkPosition(this.adapter.layout(), apron)
         : chunk.getPos();
      SphereWorldModel.SphereChunkAddress queryAddress = address == null
         ? new SphereWorldModel.SphereChunkAddress(apron.targetFace().index(), apron.targetChunkX(), apron.targetChunkZ())
         : address;
      CubeNetRoadProfileCache.Generation roadGeneration = this.roadProfiles.generation();
      SphereChunkSampler.FeatureData data = this.sampleFeatures(
         queryPos, 96.0, this.cubeNetRoads ? OsmQueryMode.BLOCKING : OsmQueryMode.NON_BLOCKING).orElse(null);
      if (data == null) return () -> {
         if (apron == null && this.cubeNetBuildings) this.placeCubeNetLandmarks(level, chunk, queryAddress);
      };
      if (this.cubeNetRoads && !SphereChunkSampler.featureBounds(this.model, queryAddress, 96.0).mercatorWindows().isEmpty()) {
         requireCubeNetRoadCoverage(data.roads(), data.roadAreas());
      }
      CubeNetLayout.Face face = CubeNetLayout.Face.of(queryAddress.face());
      int minX = Math.toIntExact(queryAddress.blockX());
      int minZ = Math.toIntExact(queryAddress.blockZ());
      int maxX = minX + 15;
      int maxZ = minZ + 15;
      Map<Long, Integer> featureSurfaceCache = new HashMap<>();
      Map<Long, SphereChunkSampler.SurfaceData> featureColumnCache = new HashMap<>();
      Runnable roadOverlay = this.cubeNetRoads
         ? this.prepareCubeNetRoads(chunk, data.roads().features(), roadGeneration) : () -> { };
      Map<RoadAreaFeature, List<CubeNetFeatureRasterizer.FaceCell>> roadAreas = new java.util.LinkedHashMap<>();
      if (this.cubeNetRoads) {
         // Validate every area column as well; no late missing DEM may occur
         // after the line profiles were already accepted.
         for (RoadAreaFeature area : data.roadAreas().features()) {
            var cells = CubeNetFeatureRasterizer.roadAreaCells(
               this.model, this.adapter.layout(), area, face, minX, minZ, maxX, maxZ);
            roadAreas.put(area, cells);
            for (var cell : cells) {
               var planar = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(
                  CubeNetLayout.Face.of(cell.face()), cell.x() + 0.5, cell.z() + 0.5));
               var surface = this.surfaceDataAtPlanar(safeIntFloor(planar.x()), safeIntFloor(planar.z()), featureColumnCache);
               if (surface == null || !surface.elevationAvailable()) {
                  throw new CubeNetRoadUnavailableException("Cube-Net road area elevation is unavailable for feature=" + area.featureId());
               }
            }
         }
         this.roadProfiles.requireCurrent(roadGeneration);
      }
      List<PreparedCubeNetBuildingEntry> preparedBuildings = new ArrayList<>();
      if (this.cubeNetBuildings) {
         // Resolve the full neighborhood and plan before any road/building writes.
         for (OsmBuildingFeature building : data.buildings().features()) {
            if (this.clippedCubeNetBuildingCells(building, face, minX - 1, minZ - 1, maxX + 1, maxZ + 1).isEmpty()) continue;
            BuildingProfile profile = TellusBuildingProfiles.resolveProfile(building, this.worldScale(), null,
               this.nativeBuildingGrid());
            boolean needsPlanNeighborhood = this.nativeBuildingGrid()
               && CubeNetBuildingPlan.needsNeighborhood(this.model, this.adapter.layout(), building, face, profile);
            boolean needsFoundationGroup = building.kind() == com.yucareux.tellus.world.data.osm.OsmBuildingKind.PART
               && building.buildingId() != null && !building.buildingId().isBlank();
            CubeNetBuildingNeighborhood neighborhood = needsPlanNeighborhood
               ? this.cubeNetBuildingNeighborhood(building)
               : needsFoundationGroup
                  ? this.cubeNetBuildingGroupNeighborhood(building)
                  : new CubeNetBuildingNeighborhood(List.of(), List.of());
            List<OsmBuildingFeature> foundationCandidates = needsFoundationGroup
               ? CubeNetBuildingPlan.mergeUniqueBuildings(data.buildings().features(), neighborhood.buildings())
               : List.of();
            java.util.OptionalInt groundY = CubeNetBuildingPlan.sampleFoundationHeight(
               this.model, this.adapter.layout(), building, foundationCandidates,
               (planarX, planarZ) -> this.surfaceYAtPlanar(planarX, planarZ, featureSurfaceCache, featureColumnCache));
            if (groundY.isEmpty()) continue;
            preparedBuildings.add(new PreparedCubeNetBuildingEntry(
               building,
               this.prepareCubeNetBuildingPlan(building, face, groundY.getAsInt(),
                  neighborhood.roads(), neighborhood.buildings())));
         }
      }
      return () -> {
         if (this.cubeNetRoads) this.roadProfiles.requireCurrent(roadGeneration);
         if (apron == null && this.cubeNetBuildings) this.placeCubeNetLandmarks(level, chunk, queryAddress);
         if (this.cubeNetRoads) {
            // Areas establish the ground finish; resolved lines own their
            // decks and markings afterwards.
            for (var area : roadAreas.entrySet()) {
               for (var cell : area.getValue()) {
                  if (apron == null) this.placeCubeNetRoadArea(level, chunk, area.getKey(), cell,
                     featureSurfaceCache, featureColumnCache);
                  else this.placeCubeNetApronRoadArea(level, chunk, apron, area.getKey(), cell,
                     featureSurfaceCache, featureColumnCache);
               }
            }
            roadOverlay.run();
         }
         if (this.cubeNetBuildings) {
            this.placeCubeNetBuildings(level, chunk, apron, face, minX, minZ, maxX, maxZ, preparedBuildings);
         }
         if (apron == null && this.worldScale() <= StreetLightPlanner.MAX_SCALE && !data.roads().features().isEmpty()) {
            this.placeCubeNetStreetLights(level, chunk, queryAddress, data.roads().features());
         }
      };
   }

   private void placeCubeNetLandmarks(WorldGenLevel level, ChunkAccess chunk,
      SphereWorldModel.SphereChunkAddress queryAddress) {
      SphereWorldModel.GeoPoint center = this.model.exactSurfacePoint(queryAddress);
      double chunkRadius = 24.0 * this.worldScale();
      for (LandmarkPlacement landmark : this.landmarks.placements()) {
         if (surfaceDistanceMeters(center.latitude(), center.longitude(), landmark.latitude(), landmark.longitude())
            > landmark.radiusMeters() + chunkRadius) continue;
         CubeNetLayout.Face face = CubeNetLayout.Face.of(queryAddress.face());
         int minX = Math.toIntExact(queryAddress.blockX());
         int minZ = Math.toIntExact(queryAddress.blockZ());
         for (int z = minZ; z <= minZ + 15; z++) for (int x = minX; x <= minX + 15; x++) {
            SphereWorldModel.GeoPoint point = this.model.exactSurfacePoint(face.index(), x + 0.5, z + 0.5);
            int earthX = coordinateForEarth(EarthProjection.longitudeToBlockX(point.longitude(), this.worldScale()));
            int earthZ = coordinateForEarth(EarthProjection.latToBlockZ(point.latitude(), this.worldScale()));
            CubeNetFeatureRasterizer.FaceCell cell = new CubeNetFeatureRasterizer.FaceCell(face.index(), x, z);
            landmark.columnSpans(earthX, earthZ, this.minY, this.maxY() - 1,
               (bottomY, topY, state) -> {
                  for (int y = bottomY; y <= topY; y++) this.placeFeatureBlock(level, chunk, cell, state, y);
               });
         }
      }
   }

   private int surfaceYAtEarthCoordinate(int earthX, int earthZ) {
      double longitude = EarthProjection.blockXToLongitude(earthX, this.worldScale());
      double latitude = EarthProjection.blockZToLat(earthZ, this.worldScale());
      CubeNetFeatureProjector.Projection projection = CubeNetFeatureProjector.project(
         this.model, this.adapter.layout(), latitude, longitude).orElse(null);
      if (projection == null) return this.seaLevel;
      return this.surfaceYAtPlanar((int)Math.floor(projection.planarX()), (int)Math.floor(projection.planarZ()),
         new HashMap<>(), new HashMap<>());
   }

   private static double surfaceDistanceMeters(double latitudeA, double longitudeA,
      double latitudeB, double longitudeB) {
      double latA = Math.toRadians(latitudeA), latB = Math.toRadians(latitudeB);
      double deltaLat = latB - latA;
      double deltaLon = Math.toRadians(longitudeB - longitudeA);
      double h = Math.sin(deltaLat * 0.5) * Math.sin(deltaLat * 0.5)
         + Math.cos(latA) * Math.cos(latB) * Math.sin(deltaLon * 0.5) * Math.sin(deltaLon * 0.5);
      return 2.0 * SphereWorldModel.EARTH_RADIUS_METERS * Math.asin(Math.sqrt(Math.min(1.0, Math.max(0.0, h))));
   }

   private void placeCubeNetRoadArea(WorldGenLevel level, ChunkAccess chunk,
      RoadAreaFeature area,
      CubeNetFeatureRasterizer.FaceCell cell, Map<Long, Integer> surfaceCache,
      Map<Long, SphereChunkSampler.SurfaceData> columnCache) {
      CubeNetLayout.PlanarPoint point = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(
         CubeNetLayout.Face.of(cell.face()), cell.x() + 0.5, cell.z() + 0.5));
      int worldX = (int)Math.floor(point.x());
      int worldZ = (int)Math.floor(point.z());
      SphereChunkSampler.SurfaceData surface = this.surfaceDataAtPlanar(worldX, worldZ, columnCache);
      if (surface == null || surface.waterAvailable() && surface.waterSurfaceMeters() > surface.elevationMeters()) return;
      int surfaceY = this.materializer.height(surface);
      this.placeFeatureBlock(level, chunk, cell, this.cubeNetRoadAreaState(area, cell.x(), cell.z()), surfaceY);
   }

   private void placeCubeNetApronRoadArea(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron,
      RoadAreaFeature area,
      CubeNetFeatureRasterizer.FaceCell cell, Map<Long, Integer> surfaceCache,
      Map<Long, SphereChunkSampler.SurfaceData> columnCache) {
      int[] local = this.sourceLocalForTarget(apron, cell.x(), cell.z());
      if (local == null) return;
      CubeNetLayout.PlanarPoint point = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(
         CubeNetLayout.Face.of(cell.face()), cell.x() + 0.5, cell.z() + 0.5));
      int pointX = (int)Math.floor(point.x());
      int pointZ = (int)Math.floor(point.z());
      SphereChunkSampler.SurfaceData surface = this.surfaceDataAtPlanar(pointX, pointZ, columnCache);
      if (surface == null || surface.waterAvailable() && surface.waterSurfaceMeters() > surface.elevationMeters()) return;
      int surfaceY = this.materializer.height(surface);
      this.placeApronFeatureBlock(level, chunk, apron, cell,
         this.cubeNetRoadAreaState(area, cell.x(), cell.z()), surfaceY, local);
   }

   private void placeCubeNetStreetLights(
      WorldGenLevel level, ChunkAccess chunk, SphereWorldModel.SphereChunkAddress queryAddress,
      List<RoadFeature> sourceRoads
   ) {
      SphereWorldModel.GeoPoint center = this.model.exactSurfacePoint(queryAddress);
      GeodeticBounds bounds = GeodeticBounds.around(center, 160.0);
      TellusOsmInfrastructureSource.StreetLightQueryResult pointQuery =
         TellusWorldgenSources.osmInfrastructure().roadPointsForGeoAreaWithStatus(bounds, OsmQueryMode.NON_BLOCKING);
      if (pointQuery.features().isEmpty() && sourceRoads.stream().noneMatch(this::roadCanBeLit)) return;

      // Planner coordinates are a local Earth projection.  Normalize every
      // feature around the chunk longitude so a date-line road remains short.
      List<RoadFeature> roads = new ArrayList<>(sourceRoads.size());
      for (RoadFeature road : sourceRoads) roads.add(this.normalizeRoadForLongitude(road, center.longitude()));
      List<OsmStreetLightFeature> points = new ArrayList<>(pointQuery.features().size());
      for (OsmStreetLightFeature point : pointQuery.features()) {
         points.add(new OsmStreetLightFeature(point.featureId(),
            this.normalizeLongitude(point.longitude(), center.longitude()), point.latitude(), point.kind()));
      }
      this.placeCubeNetInfrastructurePoints(level, chunk, points, roads);
      double centerX = EarthProjection.longitudeToBlockX(center.longitude(), this.worldScale());
      double centerZ = EarthProjection.latToBlockZ(center.latitude(), this.worldScale());
      if (!Double.isFinite(centerX) || !Double.isFinite(centerZ)) return;
      int minX = safeIntFloor(centerX - 192.0);
      int minZ = safeIntFloor(centerZ - 192.0);
      int maxX = safeIntFloor(centerX + 192.0);
      int maxZ = safeIntFloor(centerZ + 192.0);
      int factor = this.worldScale() <= 1.0 ? 2 : 1;
      List<StreetLightPlanner.Lamp> lamps = StreetLightPlanner.plan(
         roads, points, this.worldScale(), 8 * factor, 5 * factor, 3 * factor,
         minX, minZ, maxX, maxZ);
      for (StreetLightPlanner.Lamp lamp : lamps) {
         this.placeProjectedLamp(level, chunk, lamp, center.longitude());
      }
   }

   private void placeCubeNetInfrastructurePoints(WorldGenLevel level, ChunkAccess chunk,
      List<OsmStreetLightFeature> points, List<RoadFeature> roads) {
      Map<Long, SphereChunkSampler.SurfaceData> surfaceCache = new HashMap<>();
      for (OsmStreetLightFeature point : points) {
         if (point.kind() == null || point.kind() == RoadPointKind.STREET_LIGHT) continue;
         CubeNetFeatureProjector.Projection projection = CubeNetFeatureProjector.project(
            this.model, this.adapter.layout(), point.latitude(), point.longitude()).orElse(null);
         if (projection == null || !this.chunkOwnsPlanarPoint(chunk, projection.planarX(), projection.planarZ())) continue;
         int worldX = (int)Math.floor(projection.planarX());
         int worldZ = (int)Math.floor(projection.planarZ());
         SphereChunkSampler.SurfaceData surface = this.surfaceDataAtPlanar(worldX, worldZ, surfaceCache);
         if (surface == null || surface.waterAvailable() && surface.waterSurfaceMeters() > surface.elevationMeters()) continue;
         int surfaceY = this.materializer.height(surface);
         Direction facing = this.infrastructureFacing(projection, point.featureId(), roads);
         switch (point.kind()) {
            case TRAFFIC_SIGNAL -> this.placeCubeNetTrafficSignal(level, chunk, worldX, worldZ, surfaceY, facing);
            case BUS_STOP -> this.placeCubeNetBusStop(level, chunk, worldX, worldZ, surfaceY, facing);
            case CROSSING -> this.placeCubeNetInfrastructureBlock(level, chunk, worldX, worldZ, surfaceY + 1,
               Blocks.WHITE_CARPET.defaultBlockState());
            case BENCH -> this.placeCubeNetBench(level, chunk, worldX, worldZ, surfaceY + 1, facing);
            case WASTE_BASKET -> this.placeCubeNetInfrastructureBlock(level, chunk, worldX, worldZ, surfaceY + 1, CUBE_NET_ROAD_WASTE_BIN);
            case RECYCLING -> this.placeCubeNetInfrastructureBlock(level, chunk, worldX, worldZ, surfaceY + 1, CUBE_NET_ROAD_RECYCLING_BIN);
            case BICYCLE_PARKING -> this.placeCubeNetDoubleBlock(level, chunk, worldX, worldZ, surfaceY + 1,
               facing, CUBE_NET_ROAD_BICYCLE_RACK);
            case FOUNTAIN -> this.placeCubeNetInfrastructureBlock(level, chunk, worldX, worldZ, surfaceY + 1, CUBE_NET_ROAD_FOUNTAIN);
            case BOLLARD -> this.placeCubeNetInfrastructureBlock(level, chunk, worldX, worldZ, surfaceY + 1, CUBE_NET_ROAD_BOLLARD);
            default -> { }
         }
      }
   }

   private Direction infrastructureFacing(CubeNetFeatureProjector.Projection projection,
      long featureId, List<RoadFeature> roads) {
      double bestDistance = Double.POSITIVE_INFINITY;
      double bestDx = 0.0;
      double bestDz = 0.0;
      for (RoadFeature road : roads) {
         for (int index = 1; index < road.pointCount(); index++) {
            CubeNetFeatureProjector.Projection start = CubeNetFeatureProjector.project(
               this.model, this.adapter.layout(), road.latAt(index - 1), road.lonAt(index - 1)).orElse(null);
            CubeNetFeatureProjector.Projection end = CubeNetFeatureProjector.project(
               this.model, this.adapter.layout(), road.latAt(index), road.lonAt(index)).orElse(null);
            if (start == null || end == null || start.face() != projection.face() || end.face() != projection.face()) continue;
            double dx = end.faceX() - start.faceX();
            double dz = end.faceZ() - start.faceZ();
            double lengthSq = dx * dx + dz * dz;
            if (lengthSq <= 1.0E-8) continue;
            double t = Math.max(0.0, Math.min(1.0,
               ((projection.faceX() - start.faceX()) * dx + (projection.faceZ() - start.faceZ()) * dz) / lengthSq));
            double nearestX = start.faceX() + t * dx;
            double nearestZ = start.faceZ() + t * dz;
            double distance = Math.hypot(projection.faceX() - nearestX, projection.faceZ() - nearestZ);
            if (distance < bestDistance) {
               bestDistance = distance;
               bestDx = dx;
               bestDz = dz;
            }
         }
      }
      if (Double.isFinite(bestDistance)) {
         if (Math.abs(bestDx) >= Math.abs(bestDz)) return bestDx >= 0.0 ? Direction.EAST : Direction.WEST;
         return bestDz >= 0.0 ? Direction.SOUTH : Direction.NORTH;
      }
      // Isolated infrastructure points still need a deterministic face-local orientation.
      boolean xAxis = Math.floorMod(featureId, 2L) == 0L;
      boolean positive = Math.floorMod(featureId, 4L) < 2L;
      if (xAxis) return positive ? Direction.EAST : Direction.WEST;
      return positive ? Direction.SOUTH : Direction.NORTH;
   }

   private void placeCubeNetTrafficSignal(WorldGenLevel level, ChunkAccess chunk,
      int x, int z, int baseY, Direction facing) {
      if (!this.placeCubeNetInfrastructureBlock(level, chunk, x, z, baseY + 1, CUBE_NET_ROAD_POINT_BASE)) return;
      for (int y = baseY + 2; y <= baseY + 5; y++) {
         this.placeCubeNetInfrastructureBlock(level, chunk, x, z, y, CUBE_NET_ROAD_SIGNAL_POLE);
      }
      this.placeCubeNetInfrastructureBlock(level, chunk, x, z, baseY + 6, CUBE_NET_ROAD_SIGNAL_HEAD);
      int headX = x + facing.getStepX();
      int headZ = z + facing.getStepZ();
      this.placeCubeNetInfrastructureBlock(level, chunk, headX, headZ, baseY + 4, CUBE_NET_ROAD_SIGNAL_GREEN);
      this.placeCubeNetInfrastructureBlock(level, chunk, headX, headZ, baseY + 5, CUBE_NET_ROAD_SIGNAL_YELLOW);
      this.placeCubeNetInfrastructureBlock(level, chunk, headX, headZ, baseY + 6, CUBE_NET_ROAD_SIGNAL_RED);
   }

   private void placeCubeNetBusStop(WorldGenLevel level, ChunkAccess chunk,
      int x, int z, int baseY, Direction facing) {
      if (!this.placeCubeNetInfrastructureBlock(level, chunk, x, z, baseY + 1, CUBE_NET_ROAD_POINT_BASE)) return;
      this.placeCubeNetInfrastructureBlock(level, chunk, x, z, baseY + 2, CUBE_NET_ROAD_SIGNAL_POLE);
      this.placeCubeNetInfrastructureBlock(level, chunk, x, z, baseY + 3, CUBE_NET_ROAD_SIGNAL_POLE);
      this.placeCubeNetInfrastructureBlock(level, chunk, x, z, baseY + 4, CUBE_NET_ROAD_BUS_SIGN);
      this.placeCubeNetInfrastructureBlock(level, chunk, x + facing.getStepX(), z + facing.getStepZ(), baseY + 4,
         CUBE_NET_ROAD_BUS_PANEL);
   }

   private void placeCubeNetBench(WorldGenLevel level, ChunkAccess chunk,
      int x, int z, int y, Direction facing) {
      BlockState bench = Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
      this.placeCubeNetInfrastructureBlock(level, chunk, x, z, y, bench);
      Direction along = facing.getClockWise();
      this.placeCubeNetInfrastructureBlock(level, chunk, x + along.getStepX(), z + along.getStepZ(), y, bench);
   }

   private void placeCubeNetDoubleBlock(WorldGenLevel level, ChunkAccess chunk,
      int x, int z, int y, Direction facing, BlockState state) {
      this.placeCubeNetInfrastructureBlock(level, chunk, x, z, y, state);
      Direction along = facing.getClockWise();
      this.placeCubeNetInfrastructureBlock(level, chunk, x + along.getStepX(), z + along.getStepZ(), y, state);
   }

   private boolean placeCubeNetInfrastructureBlock(WorldGenLevel level, ChunkAccess chunk,
      int x, int z, int y, BlockState state) {
      if (x < chunk.getPos().getMinBlockX() || x > chunk.getPos().getMaxBlockX()
         || z < chunk.getPos().getMinBlockZ() || z > chunk.getPos().getMaxBlockZ()
         || y < this.minY || y >= this.maxY()) return false;
      BlockPos target = new BlockPos(x, y, z);
      if (!level.getBlockState(target).isAir()) return false;
      level.setBlock(target, state, 2);
      return true;
   }

   private boolean roadCanBeLit(RoadFeature road) {
      return road.mode() == RoadMode.NORMAL && road.roadClass() != RoadClass.DIRT;
   }

   private void placeProjectedLamp(WorldGenLevel level, ChunkAccess chunk,
      StreetLightPlanner.Lamp lamp, double centerLongitude) {
      double longitude = this.normalizeLongitude(
         EarthProjection.blockXToLongitude(lamp.worldX(), this.worldScale()), centerLongitude);
      double latitude = EarthProjection.blockZToLat(lamp.worldZ(), this.worldScale());
      CubeNetFeatureProjector.Projection projection = CubeNetFeatureProjector.project(
         this.model, this.adapter.layout(), latitude, longitude).orElse(null);
      if (projection == null || !this.chunkOwnsPlanarPoint(chunk, projection.planarX(), projection.planarZ())) return;
      int worldX = (int)Math.floor(projection.planarX());
      int worldZ = (int)Math.floor(projection.planarZ());
      SphereChunkSampler.SurfaceData surface = this.surfaceDataAtPlanar(worldX, worldZ, new HashMap<>());
      if (surface == null || surface.waterAvailable() && surface.waterSurfaceMeters() > surface.elevationMeters()) return;
      int baseY = this.materializer.height(surface);
      for (StreetLightModel.Part part : StreetLightModel.parts(lamp, baseY)) {
         double partLon = this.normalizeLongitude(
            EarthProjection.blockXToLongitude(part.position().getX(), this.worldScale()), centerLongitude);
         double partLat = EarthProjection.blockZToLat(part.position().getZ(), this.worldScale());
         CubeNetFeatureProjector.Projection partProjection = CubeNetFeatureProjector.project(
            this.model, this.adapter.layout(), partLat, partLon).orElse(null);
         if (partProjection == null || !this.chunkOwnsPlanarPoint(chunk, partProjection.planarX(), partProjection.planarZ())) continue;
         BlockPos target = new BlockPos((int)Math.floor(partProjection.planarX()), part.position().getY(),
            (int)Math.floor(partProjection.planarZ()));
         if (target.getY() >= this.minY && target.getY() < this.maxY()
            && level.getBlockState(target).isAir()) {
            level.setBlock(target, part.state(), 2);
         }
      }
   }

   private boolean chunkOwnsPlanarPoint(ChunkAccess chunk, double x, double z) {
      return Math.floorDiv((int)Math.floor(x), 16) == chunk.getPos().x
         && Math.floorDiv((int)Math.floor(z), 16) == chunk.getPos().z;
   }

   private RoadFeature normalizeRoadForLongitude(RoadFeature road, double centerLongitude) {
      double[] longitudes = road.longitudes();
      for (int i = 0; i < longitudes.length; i++) longitudes[i] = this.normalizeLongitude(longitudes[i], centerLongitude);
      return new RoadFeature(road.wayId(), road.roadClass(), road.mode(), road.bridgeLevel(), road.highwayTag(),
         road.roadSurface(), road.subclass(), road.widthMeters(), road.lanes(), road.laneMarkings(),
         longitudes, road.latitudes());
   }

   private double normalizeLongitude(double longitude, double centerLongitude) {
      if (!Double.isFinite(longitude) || !Double.isFinite(centerLongitude)) return longitude;
      double normalized = longitude;
      while (normalized - centerLongitude > 180.0) normalized -= 360.0;
      while (normalized - centerLongitude < -180.0) normalized += 360.0;
      return normalized;
   }

   private static int safeIntFloor(double value) {
      if (value <= Integer.MIN_VALUE) return Integer.MIN_VALUE;
      if (value >= Integer.MAX_VALUE) return Integer.MAX_VALUE;
      return (int)Math.floor(value);
   }

   /** Production entry: immutable terrain and fixed endpoint queries feed the native writer. */
   void placeCubeNetRoads(WorldGenLevel level, ChunkAccess chunk, List<RoadFeature> roads) {
      this.prepareCubeNetRoads(chunk, roads, this.roadProfiles.generation()).run();
   }

   private Runnable prepareCubeNetRoads(ChunkAccess chunk, List<RoadFeature> roads,
      CubeNetRoadProfileCache.Generation generation) {
      Map<CubeNetFeatureRasterizer.FaceCell, SphereChunkSampler.SurfaceData> columns = new HashMap<>();
      CubeNetRoadProfile.TerrainSampler terrain = (face, x, z) -> {
         SphereChunkSampler.SurfaceData surface = this.roadSurfaceAtFace(face, x, z, columns);
         if (surface == null || !surface.elevationAvailable()) {
            throw new CubeNetRoadUnavailableException("Cube-Net road elevation is unavailable at face="
               + face + ", x=" + x + ", z=" + z);
         }
         return this.materializer.height(surface);
      };
      CubeNetRoadProfile.EndpointRoads endpoints = (latitude, longitude) -> {
         // The same geographical cap is queried regardless of the requesting
         // chunk. Its partial result must never become a temporary abutment.
         var bounds = GeodeticBounds.around(new SphereWorldModel.GeoPoint(latitude, longitude, 0.0),
            Math.max(4.0, this.worldScale() * 4.0));
         var result = TellusWorldgenSources.osmRoads().roadsForGeoAreaWithStatus(bounds, OsmQueryMode.BLOCKING);
         return requireCubeNetRoadNeighbors(result);
      };
      java.util.function.Function<RoadFeature, CubeNetRoadProfile> profiles = road -> {
         try {
            return this.roadProfiles.getOrCreate(cubeNetRoadProfileKey(road), generation,
               () -> CubeNetRoadProfile.create(this.model, this.adapter.layout(), road,
                  this.worldScale(), terrain, endpoints));
         } catch (RuntimeException error) {
            throw new CubeNetRoadUnavailableException("Cube-Net road profile is not ready for way="
               + road.wayId() + ", mode=" + road.mode(), error);
         }
      };
      return this.rasterizeCubeNetRoads(chunk, roads, terrain, profiles, cell -> {
         var surface = this.roadSurfaceAtFace(cell.face(), cell.x() + 0.5, cell.z() + 0.5, columns);
         return surface != null && (!this.cubeNetEnableWater || !surface.waterAvailable()
            || surface.waterSurfaceMeters() <= surface.elevationMeters());
      }, () -> this.roadProfiles.requireCurrent(generation));
   }

   static void requireCubeNetRoadCoverage(
      com.yucareux.tellus.world.data.osm.TellusOsmRoadSource.RoadQueryResult roads,
      com.yucareux.tellus.world.data.osm.TellusOsmRoadSource.RoadAreaQueryResult areas) {
      Objects.requireNonNull(roads, "root road result");
      Objects.requireNonNull(areas, "root road area result");
      if (roads.hadCacheMiss() || areas.hadCacheMiss()) {
         throw new CubeNetRoadUnavailableException("Cube-Net root road/area coverage is not ready; no road overlay was written");
      }
   }

   static List<RoadFeature> requireCubeNetRoadNeighbors(
      com.yucareux.tellus.world.data.osm.TellusOsmRoadSource.RoadQueryResult result) {
      Objects.requireNonNull(result, "road endpoint result");
      if (result.hadCacheMiss()) {
         // Propagate to the native stage caller. Skipping this road while still
         // completing the chunk would permanently save incomplete geometry.
         throw new CubeNetRoadUnavailableException("Cube-Net road endpoint coverage is not ready; no road overlay was written");
      }
      return result.features();
   }

   /** Isolated native fixture: the production rasterizer and block writer with injected sources. */
   void drawCubeNetRoads(ChunkAccess chunk, List<RoadFeature> roads,
      CubeNetRoadProfile.TerrainSampler terrain, CubeNetRoadProfile.EndpointRoads endpoints) {
      this.rasterizeCubeNetRoads(chunk, roads, terrain,
         road -> CubeNetRoadProfile.create(this.model, this.adapter.layout(), road,
            this.worldScale(), terrain, endpoints), cell -> true, () -> { }).run();
   }

   /** Collect every profile and column before returning a bounded block-write operation. */
   private Runnable rasterizeCubeNetRoads(ChunkAccess chunk, List<RoadFeature> roads,
      CubeNetRoadProfile.TerrainSampler terrain,
      java.util.function.Function<RoadFeature, CubeNetRoadProfile> profiles,
      java.util.function.Predicate<CubeNetFeatureRasterizer.FaceCell> dryGround,
      Runnable requireReady) {
      if (roads.isEmpty()) return requireReady;
      SphereWorldModel.SphereChunkAddress address = this.address(chunk.getPos())
         .filter(this.singularityPolicy::admitsTerrainMaterialization).orElse(null);
      CubeNetApronResolver.ChunkProjection apron = address == null
         ? this.apronProjection(chunk.getPos()).orElse(null) : null;
      if (address == null && apron == null) return requireReady;
      CubeNetLayout.Face face = address == null ? apron.targetFace() : CubeNetLayout.Face.of(address.face());
      int minX = address == null ? Math.multiplyExact(apron.targetChunkX(), 16) : Math.toIntExact(address.blockX());
      int minZ = address == null ? Math.multiplyExact(apron.targetChunkZ(), 16) : Math.toIntExact(address.blockZ());
      CubeNetRoadOverlay<BlockState> overlay = new CubeNetRoadOverlay<>();
      for (RoadFeature road : roads) {
         List<CubeNetFeatureRasterizer.FaceCell> cells = CubeNetFeatureRasterizer.roadCells(
            this.model, this.adapter.layout(), road, face, minX, minZ, minX + 15, minZ + 15, this.worldScale());
         if (cells.isEmpty()) continue;
         CubeNetRoadProfile profile = profiles.apply(road);
         var markings = new java.util.HashSet<>(CubeNetFeatureRasterizer.roadMarkingCells(
            this.model, this.adapter.layout(), road, face, minX, minZ, minX + 15, minZ + 15, this.worldScale()));
         for (var cell : cells) {
            if (road.mode() == RoadMode.NORMAL && !dryGround.test(cell)) continue;
            int terrainY = terrain.surfaceY(cell.face(), cell.x() + 0.5, cell.z() + 0.5);
            int deckY = profile.deckY(cell, terrainY);
            overlay.add(cell, road, terrainY, deckY, this.cubeNetRoadState(road, cell.x(), cell.z()), markings.contains(cell));
         }
      }
      requireReady.run();
      return () -> {
         requireReady.run();
         BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
         overlay.render((cell, y, state) -> {
            int worldX;
            int worldZ;
            if (apron == null) {
               var planar = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(
                  CubeNetLayout.Face.of(cell.face()), cell.x() + 0.5, cell.z() + 0.5));
               worldX = safeIntFloor(planar.x());
               worldZ = safeIntFloor(planar.z());
            } else {
               int[] local = this.sourceLocalForTarget(apron, cell.x(), cell.z());
               if (local == null) return;
               worldX = chunk.getPos().getMinBlockX() + local[0];
               worldZ = chunk.getPos().getMinBlockZ() + local[1];
            }
            if ((worldX >> 4) != chunk.getPos().x || (worldZ >> 4) != chunk.getPos().z) return;
            cursor.set(worldX, y, worldZ);
            MinecraftVersionCompat.setBlockState(chunk, cursor, state);
         }, new CubeNetRoadOverlay.Palette<>(Blocks.AIR.defaultBlockState(), Blocks.QUARTZ_PILLAR.defaultBlockState(),
            Blocks.STONE.defaultBlockState(), TellusBlockReferences.concreteState("WHITE")), this.minY, this.maxY());
      };
   }

   /** Read geographic source data, including non-playable caps, without materializing those caps. */
   SphereChunkSampler.SurfaceData roadSurfaceAtFace(int face, double x, double z,
      Map<CubeNetFeatureRasterizer.FaceCell, SphereChunkSampler.SurfaceData> columns) {
      int edge = this.model.config().faceBlocks();
      int cellX = Math.max(0, Math.min(edge - 1, safeIntFloor(x)));
      int cellZ = Math.max(0, Math.min(edge - 1, safeIntFloor(z)));
      var key = new CubeNetFeatureRasterizer.FaceCell(face, cellX, cellZ);
      SphereChunkSampler.SurfaceData cached = columns.get(key);
      if (cached != null) return cached;
      var point = this.model.surfacePoint(new SphereWorldModel.SphereBlockAddress(face, cellX, cellZ));
      try {
         var surface = this.roadPointSampler.sample(point, this.worldScale());
         if (surface == null || !surface.elevationAvailable()) {
            throw new CubeNetRoadUnavailableException("Cube-Net road DEM is unavailable at lat="
               + point.latitude() + ", lon=" + point.longitude());
         }
         columns.put(key, surface);
         return surface;
      } catch (CubeNetRoadUnavailableException error) {
         throw error;
      } catch (RuntimeException error) {
         throw new CubeNetRoadUnavailableException("Cube-Net road source sampling failed at lat="
            + point.latitude() + ", lon=" + point.longitude(), error);
      }
   }

   private static String cubeNetRoadProfileKey(RoadFeature road) {
      StringBuilder key = new StringBuilder().append(road.wayId()).append('|').append(road.mode())
         .append('|').append(road.bridgeLevel());
      for (int i = 0; i < road.pointCount(); i++) {
         key.append('|').append(Double.toHexString(road.lonAt(i))).append(',')
            .append(Double.toHexString(road.latAt(i)));
      }
      return key.toString();
   }

   /** Mirrors the already-generated owner when the worldgen region contains it. */
   private void mirrorCanonicalStructureView(WorldGenLevel level, ChunkAccess chunk) {
      if (!(level instanceof WorldGenRegion region) || this.address(chunk.getPos()).isPresent()) return;
      CubeNetApronResolver.ChunkProjection projection = this.apronProjection(chunk.getPos()).orElse(null);
      if (projection == null) return;
      ChunkPos ownerPos = CubeNetApronChunkSync.canonicalChunkPosition(this.adapter.layout(), projection);
      if (!region.hasChunk(ownerPos.x, ownerPos.z)) return;
      ChunkAccess owner = region.getChunk(ownerPos.x, ownerPos.z);
      CubeNetLayout.Seam seam = this.adapter.layout().seam(projection.sourceFace(), projection.sourceSide());
      net.minecraft.world.level.block.Rotation rotation = CubeNetApronChunkSync.rotation(
         new CubeNetSeamTransform(this.adapter.layout(), seam)
            .targetToSourceClockwiseQuarterTurns().orElseThrow());
      BlockPos.MutableBlockPos sourcePos = new BlockPos.MutableBlockPos();
      BlockPos.MutableBlockPos targetPos = new BlockPos.MutableBlockPos();
      for (int localZ = 0; localZ < 16; localZ++) for (int localX = 0; localX < 16; localX++) {
         int targetX = projection.targetBlockX(localX, localZ);
         int targetZ = projection.targetBlockZ(localX, localZ);
         CubeNetLayout.PlanarPoint ownerPoint = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(
            projection.targetFace(), targetX + 0.5, targetZ + 0.5));
         int ownerX = (int)Math.floor(ownerPoint.x());
         int ownerZ = (int)Math.floor(ownerPoint.z());
         for (int y = this.minY; y < this.maxY(); y++) {
            sourcePos.set(ownerX, y, ownerZ);
            targetPos.set(chunk.getPos().getMinBlockX() + localX, y,
               chunk.getPos().getMinBlockZ() + localZ);
            BlockState state = owner.getBlockState(sourcePos).rotate(rotation);
            MinecraftVersionCompat.setBlockState(chunk, targetPos, state);
            if (chunk instanceof ProtoChunk proto && !state.getFluidState().isEmpty()) {
               MinecraftVersionCompat.markPosForPostProcessing(proto, targetPos);
            }
         }
      }
   }

   private List<CubeNetFeatureRasterizer.FaceCell> clippedCubeNetBuildingCells(OsmBuildingFeature building,
      CubeNetLayout.Face face, int minX, int minZ, int maxX, int maxZ) {
      int last = this.adapter.layout().faceSize() - 1;
      return CubeNetFeatureRasterizer.buildingCells(this.model, this.adapter.layout(), building, face,
         Math.max(0, minX), Math.max(0, minZ), Math.min(last, maxX), Math.min(last, maxZ));
   }

   private boolean nativeBuildingGrid() {
      return Double.compare(this.worldScale(), 1.0) == 0;
   }

   private int[] buildingCoordinates(CubeNetFeatureRasterizer.FaceCell cell) {
      return this.nativeBuildingGrid() ? new int[]{cell.x(), cell.z()} : this.earthCoordinates(cell);
   }

   private record CubeNetBuildingNeighborhood(List<RoadFeature> roads, List<OsmBuildingFeature> buildings) { }
   private record CubeNetBuildingPlanKey(OsmBuildingFeature building, CubeNetLayout.Face face, int groundY, long seed,
      List<RoadFeature> roads, List<OsmBuildingFeature> neighbors) { }
   private record PreparedCubeNetBuilding(BuildingHeightPlan heightPlan, BuildingBlueprint blueprint,
      TellusBuildingInteriors interior, TellusBuildingMaterials.BuildingMaterialPalette palette) { }

   private record PreparedCubeNetBuildingEntry(OsmBuildingFeature building, PreparedCubeNetBuilding prepared) { }
   private record PlacedCubeNetBuilding(
      OsmBuildingFeature building,
      PreparedCubeNetBuilding prepared,
      boolean groundContact,
      List<CubeNetFeatureRasterizer.FaceCell> cells,
      java.util.Set<Long> occupied,
      boolean[] gridOccupied
   ) {
      int floorY() { return this.prepared.heightPlan().floorY(); }
      int topY() { return this.prepared.heightPlan().topY(); }
   }

   @FunctionalInterface
   private interface OverlyingFloorLookup {
      int floorYAt(int cellFace, int x, int z);
   }

   private GeodeticBounds cubeNetBuildingNeighborhoodBounds(OsmBuildingFeature building) {
      var center = new SphereWorldModel.GeoPoint(building.centroidLat(), building.centroidLon(), 0.0);
      double radius = 0.0;
      for (int ring = 0; ring < building.partCount(); ring++) {
         for (int point = 0; point < building.pointCount(ring); point++) {
            radius = Math.max(radius, surfaceDistanceMeters(center.latitude(), center.longitude(),
               building.latAt(ring, point), building.lonAt(ring, point)));
         }
      }
      // A building-centered cap is identical for every requesting chunk. The padding
      // includes the doorway approach and nearby roads; it is never a chunk-local list.
      return GeodeticBounds.around(center, radius + 24.0 * this.worldScale());
   }

   private CubeNetBuildingNeighborhood cubeNetBuildingNeighborhood(OsmBuildingFeature building) {
      var bounds = this.cubeNetBuildingNeighborhoodBounds(building);
      var roads = TellusWorldgenSources.osmRoads().roadsForGeoAreaWithStatus(bounds, OsmQueryMode.BLOCKING);
      var buildings = TellusWorldgenSources.osmBuildings().buildingsForGeoAreaWithStatus(bounds, OsmQueryMode.BLOCKING);
      if (roads.hadCacheMiss() || buildings.hadCacheMiss()) {
         throw new IllegalStateException("Cube-Net building neighborhood is incomplete for feature=" + building.featureId());
      }
      return new CubeNetBuildingNeighborhood(List.copyOf(roads.features()), List.copyOf(buildings.features()));
   }

   private CubeNetBuildingNeighborhood cubeNetBuildingGroupNeighborhood(OsmBuildingFeature building) {
      if (!TellusWorldgenSources.osmBuildings().available()) {
         return new CubeNetBuildingNeighborhood(List.of(), List.of());
      }
      var bounds = this.cubeNetBuildingNeighborhoodBounds(building);
      var buildings = TellusWorldgenSources.osmBuildings().buildingsForGeoAreaWithStatus(bounds, OsmQueryMode.BLOCKING);
      if (buildings.hadCacheMiss()) {
         throw new IllegalStateException("Cube-Net building neighborhood is incomplete for feature=" + building.featureId());
      }
      return new CubeNetBuildingNeighborhood(List.of(), List.copyOf(buildings.features()));
   }

   private PreparedCubeNetBuilding prepareCubeNetBuildingPlan(OsmBuildingFeature building,
      CubeNetLayout.Face face, int groundY, List<RoadFeature> roads, List<OsmBuildingFeature> neighbors) {
      var key = new CubeNetBuildingPlanKey(building, face, groundY, this.worldSeed, List.copyOf(roads), List.copyOf(neighbors));
      synchronized (this.buildingPlans) {
         var cached = this.buildingPlans.get(key);
         if (cached != null) return cached;
      }
      BuildingProfile profile = TellusBuildingProfiles.resolveProfile(building, this.worldScale(), null,
         this.nativeBuildingGrid());
      BuildingHeightPlan height = BuildingHeightPlan.forBuilding(groundY, building, profile, this.worldScale());
      BuildingBlueprint blueprint;
      BuildingFloorPlan floorPlan;
      if (this.nativeBuildingGrid()) {
         var plan = CubeNetBuildingPlan.create(this.model, this.adapter.layout(), "cube-net:" + building.featureId(),
            building, face, profile, key.seed(), height.baseY(), height.floorY(), height.roofBaseY(), height.topY(),
            key.roads(), key.neighbors());
         blueprint = plan.blueprint();
         floorPlan = plan.floorPlan();
      } else {
         blueprint = TellusBuildingBlueprints.createExterior("cube-net:" + building.featureId(), building, profile,
            key.seed(), height.baseY(), height.floorY(), height.roofBaseY(), height.topY(), this.worldScale());
         floorPlan = BuildingFloorPlan.create(blueprint, building, this.worldScale());
      }
      var prepared = new PreparedCubeNetBuilding(height, blueprint, new TellusBuildingInteriors(floorPlan),
         TellusBuildingMaterials.resolvePalette(blueprint));
      synchronized (this.buildingPlans) {
         var existing = this.buildingPlans.get(key);
         if (existing != null) return existing;
         this.buildingPlans.put(key, prepared);
         this.buildingPlanCells += buildingPlanCellCost(prepared);
         while (this.buildingPlans.size() > 16 || this.buildingPlanCells > 262144) {
            var oldest = this.buildingPlans.keySet().iterator().next();
            this.buildingPlanCells -= buildingPlanCellCost(this.buildingPlans.remove(oldest));
         }
      }
      return prepared;
   }

   private static int buildingPlanCellCost(PreparedCubeNetBuilding prepared) {
      return (int)Math.min(65536L, Math.max(0L,
         (long)prepared.blueprint().width() * prepared.blueprint().depth()));
   }

   /** Native fixture entry: production planning and writers, with explicit complete data and terrain. */
   void drawCubeNetBuildings(WorldGenLevel level, ChunkAccess chunk, List<OsmBuildingFeature> buildings,
      List<RoadFeature> roads, int groundY) {
      var address = this.address(chunk.getPos()).filter(this.singularityPolicy::admitsTerrainMaterialization).orElse(null);
      var apron = address == null ? this.apronProjection(chunk.getPos()).orElse(null) : null;
      if (address == null && apron == null) return;
      var face = address == null ? apron.targetFace() : CubeNetLayout.Face.of(address.face());
      int minX = address == null ? apron.targetChunkX() * 16 : Math.toIntExact(address.blockX());
      int minZ = address == null ? apron.targetChunkZ() * 16 : Math.toIntExact(address.blockZ());
      List<PreparedCubeNetBuildingEntry> entries = new ArrayList<>(buildings.size());
      for (var building : buildings) {
         var prepared = this.prepareCubeNetBuildingPlan(building, face, groundY, roads, buildings);
         entries.add(new PreparedCubeNetBuildingEntry(building, prepared));
      }
      this.placeCubeNetBuildings(level, chunk, apron, face, minX, minZ, minX + 15, minZ + 15, entries);
   }

   private void placeCubeNetBuildings(
      WorldGenLevel level,
      ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron,
      CubeNetLayout.Face face,
      int minX,
      int minZ,
      int maxX,
      int maxZ,
      List<PreparedCubeNetBuildingEntry> entries
   ) {
      if (entries.isEmpty()) return;
      List<PlacedCubeNetBuilding> placed = new ArrayList<>(entries.size());
      for (PreparedCubeNetBuildingEntry entry : entries) {
         List<CubeNetFeatureRasterizer.FaceCell> cells = this.clippedCubeNetBuildingCells(
            entry.building(), face, minX - 1, minZ - 1, maxX + 1, maxZ + 1);
         if (cells.isEmpty()) continue;
         boolean groundContact = entry.building().kind() != com.yucareux.tellus.world.data.osm.OsmBuildingKind.PART
            || TellusBuildingProfiles.minHeightBlocks(entry.building(), this.worldScale()) <= 0;
         java.util.Set<Long> occupied = new java.util.HashSet<>();
         boolean[] gridOccupied = new boolean[18 * 18];
         for (CubeNetFeatureRasterizer.FaceCell cell : cells) {
            occupied.add(packFaceCell(cell.x(), cell.z()));
            int gx = cell.x() - (minX - 1);
            int gz = cell.z() - (minZ - 1);
            if (gx >= 0 && gx < 18 && gz >= 0 && gz < 18) {
               gridOccupied[gz * 18 + gx] = true;
            }
         }
         placed.add(new PlacedCubeNetBuilding(
            entry.building(), entry.prepared(), groundContact, cells, occupied, gridOccupied));
      }
      if (placed.isEmpty()) return;
      placed.sort((a, b) -> {
         int cmp = Boolean.compare(!a.groundContact(), !b.groundContact());
         if (cmp != 0) return cmp;
         cmp = Integer.compare(a.floorY(), b.floorY());
         if (cmp != 0) return cmp;
         cmp = Integer.compare(a.topY(), b.topY());
         if (cmp != 0) return cmp;
         cmp = Integer.compare(a.building().kind().ordinal(), b.building().kind().ordinal());
         if (cmp != 0) return cmp;
         return CubeNetBuildingPlan.compareBuildingIdentity(a.building(), b.building());
      });
      // Pass 1 (canonical chunks only): compute per-cell minimum ground-contact floorY
      // and prepare foundation once per cell so later buildings never erase earlier bodies.
      if (apron == null) {
         int[] minFoundationFloorY = new int[256];
         Arrays.fill(minFoundationFloorY, Integer.MAX_VALUE);
         for (PlacedCubeNetBuilding item : placed) {
            if (!item.groundContact()) continue;
            int floorY = item.floorY();
            for (CubeNetFeatureRasterizer.FaceCell cell : item.cells()) {
               if (cell.x() < minX || cell.x() > maxX || cell.z() < minZ || cell.z() > maxZ) continue;
               int idx = (cell.z() - minZ) * 16 + (cell.x() - minX);
               if (floorY < minFoundationFloorY[idx]) minFoundationFloorY[idx] = floorY;
            }
         }
         for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
               int floorY = minFoundationFloorY[(z - minZ) * 16 + (x - minX)];
               if (floorY != Integer.MAX_VALUE) {
                  this.prepareCubeNetBuildingFoundationCell(level, chunk,
                     new CubeNetFeatureRasterizer.FaceCell(face.index(), x, z), floorY);
               }
            }
         }
      }
      // Pass 2 (canonical & apron): place bodies in deterministic order while capping lower columns
      // and exterior/roof details below any higher-floorY overlapping building part.
      for (int index = 0; index < placed.size(); index++) {
         PlacedCubeNetBuilding current = placed.get(index);
         int currentIndex = index;
         OverlyingFloorLookup overlyingLookup = (cellFace, cx, cz) -> lowestOverlyingFloorY(
            placed, currentIndex, face.index(), minX, minZ, cellFace, cx, cz);
         if (apron == null) {
            this.placeCubeNetBuilding(level, chunk, current.building(), face, minX, minZ, maxX, maxZ,
               current.prepared(), current.cells(), current.occupied(), overlyingLookup);
         } else {
            this.placeCubeNetApronBuilding(level, chunk, apron, current.building(), face, minX, minZ, maxX, maxZ,
               current.prepared(), current.cells(), current.occupied(), overlyingLookup);
         }
      }
   }

   private static int lowestOverlyingFloorY(
      List<PlacedCubeNetBuilding> placed,
      int currentIndex,
      int chunkFace,
      int minX,
      int minZ,
      int cellFace,
      int cx,
      int cz
   ) {
      if (cellFace != chunkFace) return Integer.MAX_VALUE;
      int gx = cx - (minX - 1);
      int gz = cz - (minZ - 1);
      if (gx < 0 || gx >= 18 || gz < 0 || gz >= 18) return Integer.MAX_VALUE;
      int currentFloorY = placed.get(currentIndex).floorY();
      int gridIdx = gz * 18 + gx;
      int lowest = Integer.MAX_VALUE;
      for (int i = 0; i < placed.size(); i++) {
         if (i == currentIndex) continue;
         PlacedCubeNetBuilding other = placed.get(i);
         if (other.floorY() > currentFloorY && other.gridOccupied()[gridIdx]) {
            lowest = Math.min(lowest, other.floorY());
         }
      }
      return lowest;
   }

   private static boolean canPlaceExteriorDetailY(
      int y, boolean columnCapped, int cappedColumnTopY, int targetOverlyingFloorY
   ) {
      return y < targetOverlyingFloorY && (!columnCapped || y <= cappedColumnTopY);
   }

   /** A fixture can set the same seed normally supplied by createState, without booting a server. */
   CubeNetChunkGenerator withWorldSeed(long seed) {
      if (this.worldSeed != seed) {
         synchronized (this.buildingPlans) {
            this.buildingPlans.clear();
            this.buildingPlanCells = 0;
         }
      }
      this.worldSeed = seed;
      return this;
   }

   private net.minecraft.world.level.block.Rotation buildingFaceRotation(int face) {
      var axes = this.adapter.layout().placement(CubeNetLayout.Face.of(face));
      if (axes.uAxisX() == 1) return net.minecraft.world.level.block.Rotation.NONE;
      if (axes.uAxisZ() == 1) return net.minecraft.world.level.block.Rotation.CLOCKWISE_90;
      if (axes.uAxisX() == -1) return net.minecraft.world.level.block.Rotation.CLOCKWISE_180;
      return net.minecraft.world.level.block.Rotation.COUNTERCLOCKWISE_90;
   }

   private BlockState buildingState(CubeNetFeatureRasterizer.FaceCell cell, BlockState state) {
      return this.nativeBuildingGrid() ? state.rotate(this.buildingFaceRotation(cell.face())) : state;
   }

   private void placeCubeNetBuildingBlock(WorldGenLevel level, ChunkAccess chunk,
      CubeNetFeatureRasterizer.FaceCell cell, BlockState state, int y) {
      this.placeFeatureBlock(level, chunk, cell, this.buildingState(cell, state), y);
   }

   private void placeCubeNetBuildingDecorationBlock(WorldGenLevel level, ChunkAccess chunk,
      CubeNetFeatureRasterizer.FaceCell cell, BlockState state, int y) {
      this.placeCubeNetDecorationBlock(level, chunk, cell, this.buildingState(cell, state), y);
   }

   private void placeCubeNetApronBuildingBlock(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron, CubeNetFeatureRasterizer.FaceCell cell,
      BlockState state, int y, int[] local) {
      BlockState canonical = this.buildingState(cell, state);
      if (this.nativeBuildingGrid()) {
         var seam = this.adapter.layout().seam(apron.sourceFace(), apron.sourceSide());
         canonical = canonical.rotate(CubeNetApronChunkSync.rotation(new CubeNetSeamTransform(this.adapter.layout(), seam)
            .targetToSourceClockwiseQuarterTurns().orElseThrow()));
      }
      this.placeApronFeatureBlock(level, chunk, apron, cell, canonical, y, local);
   }

   private void placeCubeNetApronBuildingDecorationBlock(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron, CubeNetFeatureRasterizer.FaceCell cell,
      BlockState state, int y, int[] local) {
      if (y < this.minY || y >= this.maxY()) return;
      BlockPos pos = new BlockPos(chunk.getPos().getMinBlockX() + local[0], y,
         chunk.getPos().getMinBlockZ() + local[1]);
      if (level.isEmptyBlock(pos)) {
         this.placeCubeNetApronBuildingBlock(level, chunk, apron, cell, state, y, local);
      }
   }

   private void placeGuardedCubeNetBuildingDecorationBlock(WorldGenLevel level, ChunkAccess chunk,
      CubeNetFeatureRasterizer.FaceCell cell, BlockState state, int y,
      boolean columnCapped, int cappedColumnTopY, int targetOverlyingFloorY) {
      if (canPlaceExteriorDetailY(y, columnCapped, cappedColumnTopY, targetOverlyingFloorY)) {
         this.placeCubeNetBuildingDecorationBlock(level, chunk, cell, state, y);
      }
   }

   private void placeGuardedCubeNetApronBuildingBlock(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron, CubeNetFeatureRasterizer.FaceCell cell,
      BlockState state, int y, int[] local,
      boolean columnCapped, int cappedColumnTopY, int targetOverlyingFloorY) {
      if (canPlaceExteriorDetailY(y, columnCapped, cappedColumnTopY, targetOverlyingFloorY)) {
         this.placeCubeNetApronBuildingDecorationBlock(level, chunk, apron, cell, state, y, local);
      }
   }

   private void placeCubeNetApronBuilding(
      WorldGenLevel level, ChunkAccess chunk, CubeNetApronResolver.ChunkProjection apron,
      OsmBuildingFeature building, CubeNetLayout.Face face, int minX, int minZ, int maxX, int maxZ,
      PreparedCubeNetBuilding prepared, List<CubeNetFeatureRasterizer.FaceCell> cells,
      java.util.Set<Long> occupied, OverlyingFloorLookup overlyingLookup
   ) {
      if (cells.isEmpty()) return;
      BuildingHeightPlan heightPlan = prepared.heightPlan();
      BuildingBlueprint blueprint = prepared.blueprint();
      TellusBuildingInteriors interior = prepared.interior();
      TellusBuildingMaterials.BuildingMaterialPalette palette = prepared.palette();
      for (var cell : cells) {
         if (cell.x() < minX || cell.x() > maxX || cell.z() < minZ || cell.z() > maxZ) continue;
         boolean boundary = !this.cubeNetBuildingOccupies(cell, -1, 0, occupied, building)
            || !this.cubeNetBuildingOccupies(cell, 1, 0, occupied, building)
            || !this.cubeNetBuildingOccupies(cell, 0, -1, occupied, building)
            || !this.cubeNetBuildingOccupies(cell, 0, 1, occupied, building);
         int[] local = this.sourceLocalForTarget(apron, cell);
         if (local == null) continue;
         int[] earth = this.buildingCoordinates(cell);
         int sampledBoundaryDistance = interior.plan().boundaryDistanceAt(earth[0], earth[1]);
         int boundaryDistance = sampledBoundaryDistance < 0 ? (boundary ? 0 : 2) : sampledBoundaryDistance;
         int rawColumnTopY = blueprint.columnTopY(earth[0], earth[1], boundaryDistance, boundary);
         int overlyingFloorY = overlyingLookup.floorYAt(cell.face(), cell.x(), cell.z());
         int columnTopY = com.yucareux.tellus.worldgen.building.BuildingPlacementSupport.capLowerColumnTopY(
            heightPlan.floorY(), rawColumnTopY, overlyingFloorY);
         boolean columnCapped = columnTopY < rawColumnTopY;
         for (int y = heightPlan.floorY(); y <= Math.min(heightPlan.topY(), columnTopY); y++) {
            int floorIndex = blueprint.floorIndexAtY(y);
            BlockState state = BuildingHeightPlan.selectFloorOrAbove(
               y, blueprint.floorY(), palette.floor(), blockY -> blockY >= blueprint.roofBaseY(boundaryDistance)
                  ? TellusBuildingMaterials.resolveLodRoofBlock(blueprint, palette, boundaryDistance, earth[0], earth[1])
                  : blueprint.interiorsEnabled()
                     ? interior.blockAt(palette, boundaryDistance, earth[0], earth[1], floorIndex, blockY)
                     : boundary
                        ? TellusBuildingMaterials.resolveLodFacadeBlock(blueprint, palette, boundaryDistance,
                           earth[0], earth[1], floorIndex)
                        : Blocks.AIR.defaultBlockState());
            this.placeCubeNetApronBuildingBlock(level, chunk, apron, cell, state, y, local);
         }
         if (columnTopY >= heightPlan.floorY()) {
            this.placeCubeNetApronBuildingExteriorDetails(level, chunk, apron, cell, building, occupied, blueprint, palette,
               boundaryDistance, earth[0], earth[1], columnCapped, columnTopY, overlyingLookup);
         }
         if (!columnCapped && columnTopY >= heightPlan.floorY()) {
            this.placeCubeNetRoofDetail(level, chunk, apron, cell, local, blueprint, palette,
               boundaryDistance, earth[0], earth[1], rawColumnTopY + 1, overlyingFloorY);
         }
      }
   }

   private void placeCubeNetApronBuildingExteriorDetails(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron, CubeNetFeatureRasterizer.FaceCell cell,
      OsmBuildingFeature building,
      java.util.Set<Long> occupied, BuildingBlueprint blueprint,
      TellusBuildingMaterials.BuildingMaterialPalette palette, int boundaryDistance,
      int earthX, int earthZ, boolean columnCapped, int cappedColumnTopY, OverlyingFloorLookup overlyingLookup) {
      Direction facing = this.nativeBuildingGrid() && blueprint.isEntranceCell(earthX, earthZ)
         ? blueprint.entranceFacing() : this.cubeNetFacadeFacing(cell, occupied, building);
      if (facing == null) return;
      CubeNetFeatureRasterizer.FaceCell outside = this.offsetFaceCell(
         cell, facing.getStepX(), facing.getStepZ());
      if (outside == null) return;
      int cellOverlyingFloorY = overlyingLookup.floorYAt(cell.face(), cell.x(), cell.z());
      if (blueprint.isEntranceCell(earthX, earthZ) && this.worldScale() <= 1.0) {
         int doorLowerY = blueprint.floorY() + 1;
         int[] doorLocal = this.sourceLocalForTarget(apron, cell);
         if (doorLocal != null
            && canPlaceExteriorDetailY(doorLowerY, columnCapped, cappedColumnTopY, cellOverlyingFloorY)
            && canPlaceExteriorDetailY(doorLowerY + 1, columnCapped, cappedColumnTopY, cellOverlyingFloorY)) {
            this.placeCubeNetApronEntranceDoor(level, chunk, apron, cell,
               blueprint.entranceFacing(), doorLowerY, doorLocal);
         }
      }
      int[] local = this.sourceLocalForTarget(apron, outside);
      if (local == null) return;
      int outsideOverlyingFloorY = overlyingLookup.floorYAt(outside.face(), outside.x(), outside.z());
      Direction blockFacing = this.transportFaceDirection(cell, facing);
      int highestFloor = blueprint.highestActiveFloor(boundaryDistance);
      for (int floorIndex = 0; floorIndex <= highestFloor; floorIndex++) {
         if (!blueprint.isFacadeCell(boundaryDistance, floorIndex)) continue;
         int floorBottom = blueprint.floorBottomY(floorIndex);
         int floorTop = blueprint.floorTopY(floorIndex);
         ArnisBuildingRules.ResidentialDecoration residential = ArnisBuildingRules.residentialWindowDecoration(
            blueprint, boundaryDistance, earthX, earthZ, floorIndex, floorBottom, floorTop);
         if (floorIndex == 0 && blueprint.nearEntranceApproach(earthX, earthZ)
            && blueprint.isEntranceCell(earthX, earthZ)) {
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.slab(), floorBottom + 3, local,
               columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            continue;
         }
         this.placeCubeNetApronFacadeDepth(level, chunk, apron, outside, blueprint, palette,
            earthX, earthZ, floorIndex, floorBottom, floorTop, local,
            columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
         if (TellusBuildingFacade.shouldPlaceAwning(blueprint, boundaryDistance, earthX, earthZ, floorIndex)) {
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.awning(), floorBottom + 3, local,
               columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
         }
         int detailY = Math.min(floorTop, floorBottom + 2);
         if (TellusBuildingFacade.shouldPlaceBalcony(blueprint, boundaryDistance, earthX, earthZ, floorIndex, floorBottom, floorTop)
            || residential == ArnisBuildingRules.ResidentialDecoration.BALCONY) {
            this.placeCubeNetApronBalcony(level, chunk, apron, cell, palette, detailY, facing,
               columnCapped, cappedColumnTopY, overlyingLookup);
         } else if (TellusBuildingFacade.shouldPlaceFireEscape(blueprint, boundaryDistance, earthX, earthZ, floorIndex)) {
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.railing(), floorBottom + 1, local,
               columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.railing(), floorBottom + 2, local,
               columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
         } else if (residential == ArnisBuildingRules.ResidentialDecoration.WINDOW_SILL) {
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.slab(), detailY, local,
               columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.planter(), detailY + 1, local,
               columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
         }
         if (ArnisBuildingRules.shouldPlaceResidentialShutter(
            blueprint, boundaryDistance, earthX, earthZ, floorIndex, floorBottom, floorTop)) {
            BlockState shutter = Blocks.OAK_TRAPDOOR.defaultBlockState()
               .setValue(BlockStateProperties.HORIZONTAL_FACING, blockFacing)
               .setValue(BlockStateProperties.OPEN, Boolean.FALSE);
            for (int y = floorBottom + 1; y <= floorTop; y++) {
               if (y > blueprint.floorY() + 1 && ArnisBuildingRules.floorRow(y, blueprint.floorY()) != 0) {
                  this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, shutter, y, local,
                     columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
               }
            }
         }
      }
      int roofTop = blueprint.columnTopY(earthX, earthZ, boundaryDistance, true);
      if (!columnCapped && roofTop < cellOverlyingFloorY) {
         if (roofTop >= blueprint.roofBaseY(boundaryDistance)
            && blueprint.isFacadeCell(boundaryDistance, highestFloor)) {
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.trim(), roofTop, local,
               false, Integer.MAX_VALUE, outsideOverlyingFloorY);
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.slab(), roofTop + 1, local,
               false, Integer.MAX_VALUE, outsideOverlyingFloorY);
         }
         if (roofTop >= blueprint.roofBaseY(boundaryDistance)) {
            this.placeCubeNetApronRooftopEquipment(level, chunk, apron, cell, blueprint,
               boundaryDistance, earthX, earthZ, roofTop, local, cellOverlyingFloorY);
         }
      }
   }

   private void placeCubeNetApronEntranceDoor(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron, CubeNetFeatureRasterizer.FaceCell cell,
      Direction facing, int lowerY, int[] local) {
      if (lowerY < this.minY || lowerY + 1 >= this.maxY()) return;
      BlockState lower = Blocks.OAK_DOOR.defaultBlockState()
         .setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
         .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER);
      BlockState upper = lower.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
      this.placeCubeNetApronBuildingBlock(level, chunk, apron, cell, lower, lowerY, local);
      this.placeCubeNetApronBuildingBlock(level, chunk, apron, cell, upper, lowerY + 1, local);
   }

   private void placeCubeNetApronRooftopEquipment(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron, CubeNetFeatureRasterizer.FaceCell cell,
      BuildingBlueprint blueprint,
      int boundaryDistance, int earthX, int earthZ, int roofTop, int[] local, int cellOverlyingFloorY) {
      if (blueprint.isFacadeCell(boundaryDistance, blueprint.highestActiveFloor(boundaryDistance))) return;
      switch (ArnisBuildingRules.rooftopEquipmentAt(blueprint, boundaryDistance, earthX, earthZ)) {
         case HVAC -> {
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell, Blocks.IRON_BLOCK.defaultBlockState(), roofTop + 1, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell, Blocks.SMOOTH_STONE_SLAB.defaultBlockState(), roofTop + 2, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
         }
         case SOLAR_PANEL -> this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell,
            Blocks.DAYLIGHT_DETECTOR.defaultBlockState(), roofTop + 1, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
         case ANTENNA -> {
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell, Blocks.IRON_BARS.defaultBlockState(), roofTop + 1, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell, Blocks.IRON_BARS.defaultBlockState(), roofTop + 2, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell, TellusBlockReferences.lightningRodState(), roofTop + 3, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
         }
         case WATER_TANK -> {
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell, Blocks.BARREL.defaultBlockState(), roofTop + 1, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell, Blocks.CAULDRON.defaultBlockState(), roofTop + 2, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
         }
         case VENT_STACK -> {
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell, Blocks.COBBLESTONE_WALL.defaultBlockState(), roofTop + 1, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell, Blocks.COBBLESTONE_WALL.defaultBlockState(), roofTop + 2, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
         }
         case ROOF_ACCESS -> {
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell, Blocks.STONE_BRICKS.defaultBlockState(), roofTop + 1, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell, Blocks.STONE_BRICKS.defaultBlockState(), roofTop + 2, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, cell, Blocks.STONE_BRICK_SLAB.defaultBlockState(), roofTop + 3, local, false, Integer.MAX_VALUE, cellOverlyingFloorY);
         }
         case NONE -> {
         }
      }
   }

   private void placeCubeNetBuilding(
      WorldGenLevel level, ChunkAccess chunk, OsmBuildingFeature building, CubeNetLayout.Face face,
      int minX, int minZ, int maxX, int maxZ, PreparedCubeNetBuilding prepared,
      List<CubeNetFeatureRasterizer.FaceCell> cells, java.util.Set<Long> occupied,
      OverlyingFloorLookup overlyingLookup
   ) {
      if (cells.isEmpty()) return;
      BuildingHeightPlan heightPlan = prepared.heightPlan();
      BuildingBlueprint blueprint = prepared.blueprint();
      TellusBuildingInteriors interior = prepared.interior();
      TellusBuildingMaterials.BuildingMaterialPalette palette = prepared.palette();
      for (CubeNetFeatureRasterizer.FaceCell cell : cells) {
         if (cell.x() < minX || cell.x() > maxX || cell.z() < minZ || cell.z() > maxZ) continue;
         boolean boundary = !this.cubeNetBuildingOccupies(cell, -1, 0, occupied, building)
            || !this.cubeNetBuildingOccupies(cell, 1, 0, occupied, building)
            || !this.cubeNetBuildingOccupies(cell, 0, -1, occupied, building)
            || !this.cubeNetBuildingOccupies(cell, 0, 1, occupied, building);
         int[] earth = this.buildingCoordinates(cell);
         int sampledBoundaryDistance = interior.plan().boundaryDistanceAt(earth[0], earth[1]);
         int boundaryDistance = sampledBoundaryDistance < 0 ? (boundary ? 0 : 2) : sampledBoundaryDistance;
         int rawColumnTopY = blueprint.columnTopY(earth[0], earth[1], boundaryDistance, boundary);
         int overlyingFloorY = overlyingLookup.floorYAt(cell.face(), cell.x(), cell.z());
         int columnTopY = com.yucareux.tellus.worldgen.building.BuildingPlacementSupport.capLowerColumnTopY(
            heightPlan.floorY(), rawColumnTopY, overlyingFloorY);
         boolean columnCapped = columnTopY < rawColumnTopY;
         for (int y = heightPlan.floorY(); y <= Math.min(heightPlan.topY(), columnTopY); y++) {
            int floorIndex = blueprint.floorIndexAtY(y);
            BlockState state = BuildingHeightPlan.selectFloorOrAbove(
               y, blueprint.floorY(), palette.floor(), blockY -> blockY >= blueprint.roofBaseY(boundaryDistance)
                  ? TellusBuildingMaterials.resolveLodRoofBlock(blueprint, palette, boundaryDistance, earth[0], earth[1])
                  : blueprint.interiorsEnabled()
                     ? interior.blockAt(palette, boundaryDistance, earth[0], earth[1], floorIndex, blockY)
                     : boundary
                        ? TellusBuildingMaterials.resolveLodFacadeBlock(blueprint, palette, boundaryDistance,
                           earth[0], earth[1], floorIndex)
                        : Blocks.AIR.defaultBlockState());
            this.placeCubeNetBuildingBlock(level, chunk, cell, state, y);
         }
         if (columnTopY >= heightPlan.floorY()) {
            this.placeCubeNetBuildingExteriorDetails(level, chunk, building, cell, occupied, blueprint, palette,
               boundaryDistance, earth[0], earth[1], columnCapped, columnTopY, overlyingLookup);
         }
         if (!columnCapped && columnTopY >= heightPlan.floorY()) {
            this.placeCubeNetRoofDetail(level, chunk, cell, blueprint, palette,
               boundaryDistance, earth[0], earth[1], rawColumnTopY + 1, overlyingFloorY);
         }
      }
      if (!this.nativeBuildingGrid()) this.placeCubeNetSeamBuildingExteriorDetails(level, chunk, building, face,
         minX, minZ, maxX, maxZ, blueprint, palette, interior, overlyingLookup);
   }

   /**
    * A source-face facade can project its outside block into a different
    * canonical face. The source chunk intentionally cannot write that block;
    * resolve it again from the target face so normal chunk ownership is kept.
    */
   private void placeCubeNetSeamBuildingExteriorDetails(WorldGenLevel level, ChunkAccess chunk,
      OsmBuildingFeature building, CubeNetLayout.Face targetFace,
      int minX, int minZ, int maxX, int maxZ, BuildingBlueprint blueprint,
      TellusBuildingMaterials.BuildingMaterialPalette palette, TellusBuildingInteriors interior,
      OverlyingFloorLookup overlyingLookup) {
      int faceSize = this.adapter.layout().faceSize();
      int fromX = Math.max(0, minX), toX = Math.min(faceSize - 1, maxX);
      int fromZ = Math.max(0, minZ), toZ = Math.min(faceSize - 1, maxZ);
      java.util.Set<String> emitted = new java.util.HashSet<>();
      for (int z = fromZ; z <= toZ; z++) for (int x = fromX; x <= toX; x++) {
         boolean edgeX = x == 0 || x == faceSize - 1;
         boolean edgeZ = z == 0 || z == faceSize - 1;
         if (!edgeX && !edgeZ || edgeX && edgeZ) continue;
         CubeNetFeatureRasterizer.FaceCell target = new CubeNetFeatureRasterizer.FaceCell(
            targetFace.index(), x, z);
         for (CubeNetLayout.Side targetSide : CubeNetLayout.Side.values()) {
            if ((targetSide == CubeNetLayout.Side.WEST || targetSide == CubeNetLayout.Side.EAST) != edgeX) continue;
            double edge = targetSide == CubeNetLayout.Side.WEST || targetSide == CubeNetLayout.Side.EAST
               ? z + 0.5 : x + 0.5;
            CubeNetLayout.FacePoint sourcePoint = this.adapter.layout().mapAcross(
               targetFace, targetSide, edge, 0.5);
            CubeNetFeatureRasterizer.FaceCell source = new CubeNetFeatureRasterizer.FaceCell(
               sourcePoint.face().index(), (int)Math.floor(sourcePoint.u()), (int)Math.floor(sourcePoint.v()));
            List<CubeNetFeatureRasterizer.FaceCell> sourceCells = CubeNetFeatureRasterizer.buildingCells(
               this.model, this.adapter.layout(), building, sourcePoint.face(), source.x() - 1,
               source.z() - 1, source.x() + 1, source.z() + 1);
            if (!sourceCells.contains(source)) continue;
            java.util.Set<Long> occupied = new java.util.HashSet<>();
            for (CubeNetFeatureRasterizer.FaceCell cell : sourceCells) {
               occupied.add(packFaceCell(cell.x(), cell.z()));
            }
            Direction facing = this.cubeNetFacadeFacing(source, occupied, building);
            if (facing == null) continue;
            CubeNetFeatureRasterizer.FaceCell projected = this.offsetFaceCell(
               source, facing.getStepX(), facing.getStepZ());
            if (projected == null || projected.face() != target.face()
               || projected.x() != target.x() || projected.z() != target.z()) continue;
            String key = source.face() + ":" + source.x() + ":" + source.z() + ":" + facing;
            if (!emitted.add(key)) continue;
            int[] earth = this.buildingCoordinates(source);
            int boundaryDistance = interior.plan().boundaryDistanceAt(earth[0], earth[1]);
            if (boundaryDistance < 0) boundaryDistance = 0;
            this.placeCubeNetBuildingExteriorDetails(level, chunk, building, source, occupied,
               blueprint, palette, boundaryDistance, earth[0], earth[1], false, Integer.MAX_VALUE, overlyingLookup);
         }
      }
   }

   /**
    * Reuses Earth's flat building foundation contract on the canonical face.
    * Buildings use one blueprint floor height, so the terrain inside the
    * footprint is raised or cleared to that floor before the body is written.
    * Apron chunks mirror this owner result and never perform a second edit.
    */
   private void prepareCubeNetBuildingFoundationCell(WorldGenLevel level, ChunkAccess chunk,
      CubeNetFeatureRasterizer.FaceCell cell, int groundY) {
      CubeNetLayout.PlanarPoint point = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(
         CubeNetLayout.Face.of(cell.face()), cell.x() + 0.5, cell.z() + 0.5));
      int worldX = (int)Math.floor(point.x());
      int worldZ = (int)Math.floor(point.z());
      if (Math.floorDiv(worldX, 16) != chunk.getPos().x || Math.floorDiv(worldZ, 16) != chunk.getPos().z) return;
      int currentSurface = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, worldX, worldZ) - 1;
      if (currentSurface < groundY - 1) {
         for (int y = currentSurface + 1; y < groundY; y++) {
            this.placeCubeNetBuildingBlock(level, chunk, cell, Blocks.STONE.defaultBlockState(), y);
         }
      } else if (currentSurface > groundY - 1) {
         for (int y = groundY; y <= currentSurface; y++) {
            this.placeCubeNetBuildingBlock(level, chunk, cell, Blocks.AIR.defaultBlockState(), y);
         }
      }
   }

   private void placeCubeNetBuildingExteriorDetails(WorldGenLevel level, ChunkAccess chunk,
      OsmBuildingFeature building, CubeNetFeatureRasterizer.FaceCell cell, java.util.Set<Long> occupied,
      BuildingBlueprint blueprint, TellusBuildingMaterials.BuildingMaterialPalette palette,
      int boundaryDistance, int earthX, int earthZ,
      boolean columnCapped, int cappedColumnTopY, OverlyingFloorLookup overlyingLookup) {
      Direction facing = this.nativeBuildingGrid() && blueprint.isEntranceCell(earthX, earthZ)
         ? blueprint.entranceFacing() : this.cubeNetFacadeFacing(cell, occupied, building);
      if (facing == null) return;
      CubeNetFeatureRasterizer.FaceCell outside = this.offsetFaceCell(
         cell, facing.getStepX(), facing.getStepZ());
      if (outside == null) return;
      int cellOverlyingFloorY = overlyingLookup.floorYAt(cell.face(), cell.x(), cell.z());
      int outsideOverlyingFloorY = overlyingLookup.floorYAt(outside.face(), outside.x(), outside.z());
      Direction blockFacing = this.transportFaceDirection(cell, facing);
      int highestFloor = blueprint.highestActiveFloor(boundaryDistance);
      for (int floorIndex = 0; floorIndex <= highestFloor; floorIndex++) {
         if (!blueprint.isFacadeCell(boundaryDistance, floorIndex)) continue;
         int floorBottom = blueprint.floorBottomY(floorIndex);
         int floorTop = blueprint.floorTopY(floorIndex);
         ArnisBuildingRules.ResidentialDecoration residential = ArnisBuildingRules.residentialWindowDecoration(
            blueprint, boundaryDistance, earthX, earthZ, floorIndex, floorBottom, floorTop);
         if (floorIndex == 0 && blueprint.isEntranceCell(earthX, earthZ) && this.worldScale() <= 1.0) {
            int doorLowerY = blueprint.floorY() + 1;
            if (canPlaceExteriorDetailY(doorLowerY, columnCapped, cappedColumnTopY, cellOverlyingFloorY)
               && canPlaceExteriorDetailY(doorLowerY + 1, columnCapped, cappedColumnTopY, cellOverlyingFloorY)) {
               this.placeCubeNetEntranceDoor(level, chunk, cell, blueprint.entranceFacing(), doorLowerY);
            }
         }
         if (floorIndex == 0 && blueprint.nearEntranceApproach(earthX, earthZ)
            && blueprint.isEntranceCell(earthX, earthZ)) {
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.slab(), floorBottom + 3,
               columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            continue;
         }
         this.placeCubeNetFacadeDepth(level, chunk, outside, blueprint, palette,
            earthX, earthZ, floorIndex, floorBottom, floorTop,
            columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
         if (TellusBuildingFacade.shouldPlaceAwning(blueprint, boundaryDistance, earthX, earthZ, floorIndex)) {
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.awning(), floorBottom + 3,
               columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
         }
         if (TellusBuildingFacade.shouldPlaceBalcony(blueprint, boundaryDistance, earthX, earthZ, floorIndex, floorBottom, floorTop)
            || residential == ArnisBuildingRules.ResidentialDecoration.BALCONY) {
            this.placeCubeNetBalcony(level, chunk, cell, palette, Math.min(floorTop, floorBottom + 2), facing,
               blockFacing, blueprint.blueprintSeed(), earthX, earthZ, floorIndex,
               columnCapped, cappedColumnTopY, overlyingLookup);
         } else if (TellusBuildingFacade.shouldPlaceFireEscape(blueprint, boundaryDistance, earthX, earthZ, floorIndex)) {
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.railing(), floorBottom + 1,
               columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.railing(), floorBottom + 2,
               columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
         } else if (residential == ArnisBuildingRules.ResidentialDecoration.WINDOW_SILL) {
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.slab(), Math.min(floorTop, floorBottom + 2),
               columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.planter(), Math.min(floorTop, floorBottom + 2) + 1,
               columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
         }
         if (ArnisBuildingRules.shouldPlaceResidentialShutter(
            blueprint, boundaryDistance, earthX, earthZ, floorIndex, floorBottom, floorTop)) {
            BlockState shutter = Blocks.OAK_TRAPDOOR.defaultBlockState()
               .setValue(BlockStateProperties.HORIZONTAL_FACING, blockFacing)
               .setValue(BlockStateProperties.OPEN, Boolean.FALSE);
            for (int y = floorBottom + 1; y <= floorTop; y++) {
               if (y > blueprint.floorY() + 1 && ArnisBuildingRules.floorRow(y, blueprint.floorY()) != 0) {
                  this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, shutter, y,
                     columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
               }
            }
         }
      }
      int roofTop = blueprint.columnTopY(earthX, earthZ, boundaryDistance, true);
      if (!columnCapped && roofTop < cellOverlyingFloorY) {
         if (roofTop >= blueprint.roofBaseY(boundaryDistance)
            && blueprint.isFacadeCell(boundaryDistance, highestFloor)) {
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.trim(), roofTop,
               false, Integer.MAX_VALUE, outsideOverlyingFloorY);
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.slab(), roofTop + 1,
               false, Integer.MAX_VALUE, outsideOverlyingFloorY);
         }
         if (roofTop >= blueprint.roofBaseY(boundaryDistance)) {
            this.placeCubeNetRooftopEquipment(level, chunk, cell, blueprint,
               boundaryDistance, earthX, earthZ, roofTop, cellOverlyingFloorY);
         }
      }
   }

   private void placeCubeNetEntranceDoor(WorldGenLevel level, ChunkAccess chunk,
      CubeNetFeatureRasterizer.FaceCell cell, Direction facing, int lowerY) {
      if (lowerY < this.minY || lowerY + 1 >= this.maxY()) return;
      BlockState lower = Blocks.OAK_DOOR.defaultBlockState()
         .setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
         .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.LOWER);
      BlockState upper = lower.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
      this.placeCubeNetBuildingBlock(level, chunk, cell, lower, lowerY);
      this.placeCubeNetBuildingBlock(level, chunk, cell, upper, lowerY + 1);
   }

   private void placeCubeNetRooftopEquipment(WorldGenLevel level, ChunkAccess chunk,
      CubeNetFeatureRasterizer.FaceCell cell, BuildingBlueprint blueprint,
      int boundaryDistance,
      int earthX, int earthZ, int roofTop, int cellOverlyingFloorY) {
      if (!blueprint.isFacadeCell(boundaryDistance, blueprint.highestActiveFloor(boundaryDistance))) {
         switch (ArnisBuildingRules.rooftopEquipmentAt(blueprint, boundaryDistance, earthX, earthZ)) {
            case HVAC -> {
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell, Blocks.IRON_BLOCK.defaultBlockState(), roofTop + 1, false, Integer.MAX_VALUE, cellOverlyingFloorY);
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell, Blocks.SMOOTH_STONE_SLAB.defaultBlockState(), roofTop + 2, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            }
            case SOLAR_PANEL -> this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell,
               Blocks.DAYLIGHT_DETECTOR.defaultBlockState(), roofTop + 1, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            case ANTENNA -> {
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell, Blocks.IRON_BARS.defaultBlockState(), roofTop + 1, false, Integer.MAX_VALUE, cellOverlyingFloorY);
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell, Blocks.IRON_BARS.defaultBlockState(), roofTop + 2, false, Integer.MAX_VALUE, cellOverlyingFloorY);
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell, TellusBlockReferences.lightningRodState(), roofTop + 3, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            }
            case WATER_TANK -> {
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell, Blocks.BARREL.defaultBlockState(), roofTop + 1, false, Integer.MAX_VALUE, cellOverlyingFloorY);
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell, Blocks.CAULDRON.defaultBlockState(), roofTop + 2, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            }
            case VENT_STACK -> {
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell, Blocks.COBBLESTONE_WALL.defaultBlockState(), roofTop + 1, false, Integer.MAX_VALUE, cellOverlyingFloorY);
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell, Blocks.COBBLESTONE_WALL.defaultBlockState(), roofTop + 2, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            }
            case ROOF_ACCESS -> {
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell, Blocks.STONE_BRICKS.defaultBlockState(), roofTop + 1, false, Integer.MAX_VALUE, cellOverlyingFloorY);
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell, Blocks.STONE_BRICKS.defaultBlockState(), roofTop + 2, false, Integer.MAX_VALUE, cellOverlyingFloorY);
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, cell, Blocks.STONE_BRICK_SLAB.defaultBlockState(), roofTop + 3, false, Integer.MAX_VALUE, cellOverlyingFloorY);
            }
            case NONE -> {
            }
         }
      }
   }

   private void placeCubeNetFacadeDepth(WorldGenLevel level, ChunkAccess chunk,
      CubeNetFeatureRasterizer.FaceCell outside, BuildingBlueprint blueprint,
      TellusBuildingMaterials.BuildingMaterialPalette palette, int earthX, int earthZ,
      int floorIndex, int floorBottom, int floorTop,
      boolean columnCapped, int cappedColumnTopY, int outsideOverlyingFloorY) {
      if (floorTop <= floorBottom) return;
      int bay = ArnisBuildingRules.facadeBay(blueprint, earthX, earthZ);
      BlockState lower = palette.accent();
      switch (blueprint.style().wallDepthStyle()) {
         case SUBTLE_PILASTERS -> { if (bay != 3) return; }
         case MODERN_PILLARS, INSTITUTIONAL_BANDS -> {
            if (bay == 3) {
               // Continue with the full pilaster below.
            } else if (bay < 3) {
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, lower, floorBottom + 1, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.trim(), floorTop, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
               return;
            } else return;
         }
         case INDUSTRIAL_BEAMS, GLASS_CURTAIN -> {
            if (!ArnisBuildingRules.isFacadeCorner(blueprint, earthX, earthZ, floorIndex)) return;
         }
         case HISTORIC_ORNATE -> {
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, lower, floorBottom + 1, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            if (bay == 0 || bay == 2) {
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.trim(), Math.max(floorBottom + 2, floorTop - 1), columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            }
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.trim(), floorTop + 1, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            return;
         }
         case RELIGIOUS_BUTTRESS -> {
            if (bay != 0) {
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.trim(), floorTop + 1, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
               return;
            }
         }
         case SKYSCRAPER_FINS -> {
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, lower, floorBottom + 1, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            if (bay != 3) {
               this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, palette.trim(), floorTop, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
               return;
            }
         }
         case NONE -> { return; }
      }
      for (int y = floorBottom + 1; y <= floorTop; y++) {
         this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, outside, y == floorTop ? palette.accent() : lower, y,
            columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
      }
   }

   private void placeCubeNetBalcony(WorldGenLevel level, ChunkAccess chunk,
      CubeNetFeatureRasterizer.FaceCell cell, TellusBuildingMaterials.BuildingMaterialPalette palette,
      int balconyY, Direction facing, Direction blockFacing,
      long blueprintSeed, int earthX, int earthZ, int floorIndex,
      boolean columnCapped, int cappedColumnTopY, OverlyingFloorLookup overlyingLookup) {
      Direction tangent = facing.getClockWise();
      for (int offset = -1; offset <= 1; offset++) {
         for (int depth = 1; depth <= 2; depth++) {
            CubeNetFeatureRasterizer.FaceCell target = this.offsetFaceCell(cell,
               facing.getStepX() * depth + tangent.getStepX() * offset,
               facing.getStepZ() * depth + tangent.getStepZ() * offset);
            if (target != null) this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, target, palette.slab(), balconyY,
               columnCapped, cappedColumnTopY, overlyingLookup.floorYAt(target.face(), target.x(), target.z()));
         }
      }
      for (int offset = -1; offset <= 1; offset++) {
         CubeNetFeatureRasterizer.FaceCell target = this.offsetFaceCell(cell,
            facing.getStepX() * 3 + tangent.getStepX() * offset,
            facing.getStepZ() * 3 + tangent.getStepZ() * offset);
         if (target != null) this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, target, palette.railing(), balconyY + 1,
            columnCapped, cappedColumnTopY, overlyingLookup.floorYAt(target.face(), target.x(), target.z()));
      }
      for (int depth = 1; depth <= 2; depth++) {
         CubeNetFeatureRasterizer.FaceCell left = this.offsetFaceCell(cell,
            facing.getStepX() * depth - tangent.getStepX() * 2,
            facing.getStepZ() * depth - tangent.getStepZ() * 2);
         CubeNetFeatureRasterizer.FaceCell right = this.offsetFaceCell(cell,
            facing.getStepX() * depth + tangent.getStepX() * 2,
            facing.getStepZ() * depth + tangent.getStepZ() * 2);
         if (left != null) this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, left, palette.railing(), balconyY + 1,
            columnCapped, cappedColumnTopY, overlyingLookup.floorYAt(left.face(), left.x(), left.z()));
         if (right != null) this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, right, palette.railing(), balconyY + 1,
            columnCapped, cappedColumnTopY, overlyingLookup.floorYAt(right.face(), right.x(), right.z()));
      }
      int roll = Math.floorMod((int)(blueprintSeed ^ (long)earthX * 341873128712L
         ^ (long)earthZ * 132897987541L ^ (long)floorIndex * 31L), 100);
      CubeNetFeatureRasterizer.FaceCell furniture = this.offsetFaceCell(cell,
         facing.getStepX() + tangent.getStepX() * (roll < 50 ? -1 : 1),
         facing.getStepZ() + tangent.getStepZ() * (roll < 50 ? -1 : 1));
      if (furniture != null) {
         int furnitureOverlying = overlyingLookup.floorYAt(furniture.face(), furniture.x(), furniture.z());
         if (roll < 30) {
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, furniture, Blocks.CAULDRON.defaultBlockState(), balconyY + 1,
               columnCapped, cappedColumnTopY, furnitureOverlying);
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, furniture, Blocks.OAK_LEAVES.defaultBlockState(), balconyY + 2,
               columnCapped, cappedColumnTopY, furnitureOverlying);
         } else if (roll < 55) {
            this.placeGuardedCubeNetBuildingDecorationBlock(level, chunk, furniture,
               Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, blockFacing.getOpposite()), balconyY + 1,
               columnCapped, cappedColumnTopY, furnitureOverlying);
         }
      }
   }

   private void placeCubeNetApronBalcony(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron, CubeNetFeatureRasterizer.FaceCell cell,
      TellusBuildingMaterials.BuildingMaterialPalette palette, int balconyY, Direction facing,
      boolean columnCapped, int cappedColumnTopY, OverlyingFloorLookup overlyingLookup) {
      Direction tangent = facing.getClockWise();
      for (int offset = -1; offset <= 1; offset++) {
         for (int depth = 1; depth <= 2; depth++) {
            this.placeCubeNetApronBalconyCell(level, chunk, apron, cell,
               facing.getStepX() * depth + tangent.getStepX() * offset,
               facing.getStepZ() * depth + tangent.getStepZ() * offset,
               palette.slab(), balconyY, columnCapped, cappedColumnTopY, overlyingLookup);
         }
      }
      for (int offset = -1; offset <= 1; offset++) {
         this.placeCubeNetApronBalconyCell(level, chunk, apron, cell,
            facing.getStepX() * 3 + tangent.getStepX() * offset,
            facing.getStepZ() * 3 + tangent.getStepZ() * offset,
            palette.railing(), balconyY + 1, columnCapped, cappedColumnTopY, overlyingLookup);
      }
      for (int depth = 1; depth <= 2; depth++) {
         this.placeCubeNetApronBalconyCell(level, chunk, apron, cell,
            facing.getStepX() * depth - tangent.getStepX() * 2,
            facing.getStepZ() * depth - tangent.getStepZ() * 2,
            palette.railing(), balconyY + 1, columnCapped, cappedColumnTopY, overlyingLookup);
         this.placeCubeNetApronBalconyCell(level, chunk, apron, cell,
            facing.getStepX() * depth + tangent.getStepX() * 2,
            facing.getStepZ() * depth + tangent.getStepZ() * 2,
            palette.railing(), balconyY + 1, columnCapped, cappedColumnTopY, overlyingLookup);
      }
   }

   private void placeCubeNetApronBalconyCell(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron, CubeNetFeatureRasterizer.FaceCell origin,
      int dx, int dz, BlockState state, int y,
      boolean columnCapped, int cappedColumnTopY, OverlyingFloorLookup overlyingLookup) {
      CubeNetFeatureRasterizer.FaceCell target = this.offsetFaceCell(origin, dx, dz);
      if (target == null) return;
      int[] local = this.sourceLocalForTarget(apron, target);
      if (local != null) {
         this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, target, state, y, local,
            columnCapped, cappedColumnTopY, overlyingLookup.floorYAt(target.face(), target.x(), target.z()));
      }
   }

   private CubeNetFeatureRasterizer.FaceCell offsetFaceCell(
      CubeNetFeatureRasterizer.FaceCell cell, int dx, int dz
   ) {
      int faceSize = this.adapter.layout().faceSize();
      CubeNetLayout.Face face = CubeNetLayout.Face.of(cell.face());
      double u = cell.x() + 0.5 + dx;
      double v = cell.z() + 0.5 + dz;
      CubeNetLayout layout = this.adapter.layout();
      for (int step = 0; step < CubeNetLayout.FACE_COUNT; step++) {
         if (u >= 0.0 && u < faceSize && v >= 0.0 && v < faceSize) {
            return new CubeNetFeatureRasterizer.FaceCell(face.index(),
               (int)Math.floor(u), (int)Math.floor(v));
         }
         boolean outsideU = u < 0.0 || u >= faceSize;
         boolean outsideV = v < 0.0 || v >= faceSize;
         // A displacement that reaches two edges at once lands on a cube
         // vertex. There is no unique tangent continuation at that point.
         if (outsideU && outsideV) return null;
         if (outsideU) {
            CubeNetLayout.Side side = u < 0.0 ? CubeNetLayout.Side.WEST : CubeNetLayout.Side.EAST;
            double penetration = u < 0.0 ? -u : u - faceSize;
            CubeNetLayout.FacePoint mapped = layout.mapAcross(face, side, v, penetration);
            face = mapped.face();
            u = mapped.u();
            v = mapped.v();
         } else {
            CubeNetLayout.Side side = v < 0.0 ? CubeNetLayout.Side.NORTH : CubeNetLayout.Side.SOUTH;
            double penetration = v < 0.0 ? -v : v - faceSize;
            CubeNetLayout.FacePoint mapped = layout.mapAcross(face, side, u, penetration);
            face = mapped.face();
            u = mapped.u();
            v = mapped.v();
         }
      }
      return null;
   }

   private void placeCubeNetApronFacadeDepth(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron, CubeNetFeatureRasterizer.FaceCell outside,
      BuildingBlueprint blueprint, TellusBuildingMaterials.BuildingMaterialPalette palette,
      int earthX, int earthZ, int floorIndex, int floorBottom, int floorTop, int[] local,
      boolean columnCapped, int cappedColumnTopY, int outsideOverlyingFloorY) {
      if (floorTop <= floorBottom) return;
      int bay = ArnisBuildingRules.facadeBay(blueprint, earthX, earthZ);
      BlockState lower = palette.accent();
      switch (blueprint.style().wallDepthStyle()) {
         case SUBTLE_PILASTERS -> { if (bay != 3) return; }
         case MODERN_PILLARS, INSTITUTIONAL_BANDS -> {
            if (bay == 3) {
               // Continue with the full pilaster below.
            } else if (bay < 3) {
               this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, lower, floorBottom + 1, local, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
               this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.trim(), floorTop, local, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
               return;
            } else return;
         }
         case INDUSTRIAL_BEAMS, GLASS_CURTAIN -> {
            if (!ArnisBuildingRules.isFacadeCorner(blueprint, earthX, earthZ, floorIndex)) return;
         }
         case HISTORIC_ORNATE -> {
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, lower, floorBottom + 1, local, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            if (bay == 0 || bay == 2) {
               this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.trim(), Math.max(floorBottom + 2, floorTop - 1), local, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            }
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.trim(), floorTop + 1, local, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            return;
         }
         case RELIGIOUS_BUTTRESS -> {
            if (bay != 0) {
               this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.trim(), floorTop + 1, local, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
               return;
            }
         }
         case SKYSCRAPER_FINS -> {
            this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, lower, floorBottom + 1, local, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
            if (bay != 3) {
               this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside, palette.trim(), floorTop, local, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
               return;
            }
         }
         case NONE -> { return; }
      }
      for (int y = floorBottom + 1; y <= floorTop; y++) {
         this.placeGuardedCubeNetApronBuildingBlock(level, chunk, apron, outside,
            y == floorTop ? palette.accent() : lower, y, local, columnCapped, cappedColumnTopY, outsideOverlyingFloorY);
      }
   }

   private Direction cubeNetFacadeFacing(CubeNetFeatureRasterizer.FaceCell cell,
      java.util.Set<Long> occupied, OsmBuildingFeature building) {
      if (!this.cubeNetBuildingOccupies(cell, -1, 0, occupied, building)) return Direction.WEST;
      if (!this.cubeNetBuildingOccupies(cell, 1, 0, occupied, building)) return Direction.EAST;
      if (!this.cubeNetBuildingOccupies(cell, 0, -1, occupied, building)) return Direction.NORTH;
      if (!this.cubeNetBuildingOccupies(cell, 0, 1, occupied, building)) return Direction.SOUTH;
      return null;
   }

   private boolean cubeNetBuildingOccupies(CubeNetFeatureRasterizer.FaceCell cell,
      int dx, int dz, java.util.Set<Long> occupied, OsmBuildingFeature building) {
      CubeNetFeatureRasterizer.FaceCell neighbor = this.offsetFaceCell(cell, dx, dz);
      if (neighbor == null) return false;
      if (neighbor.face() == cell.face()) return occupied.contains(packFaceCell(neighbor.x(), neighbor.z()));
      SphereWorldModel.GeoPoint point = this.model.exactSurfacePoint(
         neighbor.face(), neighbor.x() + 0.5, neighbor.z() + 0.5);
      return building.containsLonLat(point.longitude(), point.latitude());
   }

   private Direction transportFaceDirection(CubeNetFeatureRasterizer.FaceCell cell, Direction direction) {
      CubeNetLayout.Face face = CubeNetLayout.Face.of(cell.face());
      int faceSize = this.adapter.layout().faceSize();
      CubeNetLayout.Side side = null;
      if (direction == Direction.WEST && cell.x() == 0) side = CubeNetLayout.Side.WEST;
      else if (direction == Direction.EAST && cell.x() == faceSize - 1) side = CubeNetLayout.Side.EAST;
      else if (direction == Direction.NORTH && cell.z() == 0) side = CubeNetLayout.Side.NORTH;
      else if (direction == Direction.SOUTH && cell.z() == faceSize - 1) side = CubeNetLayout.Side.SOUTH;
      if (side == null) return direction;
      double[] transported = this.adapter.layout().transportVector(face, side,
         direction.getStepX(), direction.getStepZ());
      if (Math.abs(transported[0]) >= Math.abs(transported[1])) {
         return transported[0] < 0.0 ? Direction.WEST : Direction.EAST;
      }
      return transported[1] < 0.0 ? Direction.NORTH : Direction.SOUTH;
   }

   private void placeCubeNetDecorationBlock(WorldGenLevel level, ChunkAccess chunk,
      CubeNetFeatureRasterizer.FaceCell cell, BlockState state, int y) {
      CubeNetLayout.PlanarPoint point = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(
         CubeNetLayout.Face.of(cell.face()), cell.x() + 0.5, cell.z() + 0.5));
      int worldX = (int)Math.floor(point.x());
      int worldZ = (int)Math.floor(point.z());
      if (Math.floorDiv(worldX, 16) != chunk.getPos().x || Math.floorDiv(worldZ, 16) != chunk.getPos().z
         || y < this.minY || y >= this.maxY()) return;
      BlockPos pos = new BlockPos(worldX, y, worldZ);
      if (level.isEmptyBlock(pos)) level.setBlock(pos, state, 2);
   }

   private void placeCubeNetRoofDetail(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron, CubeNetFeatureRasterizer.FaceCell cell, int[] local,
      BuildingBlueprint blueprint, TellusBuildingMaterials.BuildingMaterialPalette palette,
      int boundaryDistance, int earthX, int earthZ, int detailBaseY, int maxExclusiveY) {
      BlockState detail = TellusBuildingMaterials.resolveLodRoofDetailBlock(
         blueprint, palette, boundaryDistance, earthX, earthZ);
      if (detail == null) return;
      int height = TellusBuildingMaterials.resolveLodRoofDetailHeight(blueprint, boundaryDistance, earthX, earthZ);
      for (int dy = 0; dy < Math.max(1, height); dy++) {
         int y = detailBaseY + dy;
         if (y >= maxExclusiveY) break;
         this.placeCubeNetApronBuildingBlock(level, chunk, apron, cell, detail, y, local);
      }
   }

   private void placeCubeNetRoofDetail(WorldGenLevel level, ChunkAccess chunk,
      CubeNetFeatureRasterizer.FaceCell cell, BuildingBlueprint blueprint,
      TellusBuildingMaterials.BuildingMaterialPalette palette, int boundaryDistance,
      int earthX, int earthZ, int detailBaseY, int maxExclusiveY) {
      BlockState detail = TellusBuildingMaterials.resolveLodRoofDetailBlock(
         blueprint, palette, boundaryDistance, earthX, earthZ);
      if (detail == null) return;
      int height = TellusBuildingMaterials.resolveLodRoofDetailHeight(blueprint, boundaryDistance, earthX, earthZ);
      for (int dy = 0; dy < Math.max(1, height); dy++) {
         int y = detailBaseY + dy;
         if (y >= maxExclusiveY) break;
         this.placeCubeNetBuildingBlock(level, chunk, cell, detail, y);
      }
   }

   private void placeFeatureBlock(WorldGenLevel level, ChunkAccess chunk,
      CubeNetFeatureRasterizer.FaceCell cell, BlockState state) {
      CubeNetLayout.PlanarPoint point = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(
         CubeNetLayout.Face.of(cell.face()), cell.x() + 0.5, cell.z() + 0.5));
      int worldX = (int)Math.floor(point.x());
      int worldZ = (int)Math.floor(point.z());
      int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, worldX, worldZ) - 1;
      this.placeFeatureBlock(level, chunk, cell, state, y + 1);
   }

   private void placeFeatureBlock(WorldGenLevel level, ChunkAccess chunk,
      CubeNetFeatureRasterizer.FaceCell cell, BlockState state, int y) {
      CubeNetLayout.PlanarPoint point = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(
         CubeNetLayout.Face.of(cell.face()), cell.x() + 0.5, cell.z() + 0.5));
      int worldX = (int)Math.floor(point.x());
      int worldZ = (int)Math.floor(point.z());
      if (Math.floorDiv(worldX, 16) != chunk.getPos().x || Math.floorDiv(worldZ, 16) != chunk.getPos().z
         || y < this.minY || y >= this.maxY()) return;
      BlockPos pos = new BlockPos(worldX, y, worldZ);
      level.setBlock(pos, state, 2);
   }

   private void placeApronFeatureBlock(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron, CubeNetFeatureRasterizer.FaceCell cell, BlockState state) {
      int[] local = this.sourceLocalForTarget(apron, cell.x(), cell.z());
      if (local == null) return;
      int worldX = chunk.getPos().getMinBlockX() + local[0];
      int worldZ = chunk.getPos().getMinBlockZ() + local[1];
      int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, worldX, worldZ) - 1;
      this.placeApronFeatureBlock(level, chunk, apron, cell, state, y + 1, local);
   }

   private void placeApronFeatureBlock(WorldGenLevel level, ChunkAccess chunk,
      CubeNetApronResolver.ChunkProjection apron, CubeNetFeatureRasterizer.FaceCell cell,
      BlockState state, int y, int[] local) {
      if (y < this.minY || y >= this.maxY()) return;
      BlockPos pos = new BlockPos(chunk.getPos().getMinBlockX() + local[0], y,
         chunk.getPos().getMinBlockZ() + local[1]);
      level.setBlock(pos, state, 2);
   }

   private int[] sourceLocalForTarget(CubeNetApronResolver.ChunkProjection apron, int targetX, int targetZ) {
      for (int localZ = 0; localZ < 16; localZ++) for (int localX = 0; localX < 16; localX++) {
         if (apron.targetBlockX(localX, localZ) == targetX && apron.targetBlockZ(localX, localZ) == targetZ) {
            return new int[]{localX, localZ};
         }
      }
      return null;
   }

   private int[] sourceLocalForTarget(CubeNetApronResolver.ChunkProjection apron,
      CubeNetFeatureRasterizer.FaceCell target) {
      if (target.face() != apron.targetFace().index()) return null;
      return this.sourceLocalForTarget(apron, target.x(), target.z());
   }

   private BlockState cubeNetRoadState(RoadFeature road, int x, int z) {
      return switch (RoadSurfaceStyle.surfaceStyleId(road, x, z)) {
         case RoadSurfaceStyle.STYLE_PAVED_LIGHT, RoadSurfaceStyle.STYLE_CONCRETE -> TellusBlockReferences.concreteState("LIGHT_GRAY");
         case RoadSurfaceStyle.STYLE_PAVED_SMOOTH, RoadSurfaceStyle.STYLE_PEDESTRIAN -> Blocks.SMOOTH_STONE.defaultBlockState();
         case RoadSurfaceStyle.STYLE_GRAVEL -> Blocks.GRAVEL.defaultBlockState();
         case RoadSurfaceStyle.STYLE_DIRT -> Blocks.DIRT_PATH.defaultBlockState();
         case RoadSurfaceStyle.STYLE_COBBLESTONE -> Blocks.COBBLESTONE.defaultBlockState();
         case RoadSurfaceStyle.STYLE_STONE_PAVERS -> Blocks.STONE_BRICKS.defaultBlockState();
         case RoadSurfaceStyle.STYLE_BRICK -> Blocks.BRICKS.defaultBlockState();
         case RoadSurfaceStyle.STYLE_SAND -> Blocks.SANDSTONE.defaultBlockState();
         case RoadSurfaceStyle.STYLE_WOOD -> Blocks.OAK_PLANKS.defaultBlockState();
         default -> switch (road.roadClass()) {
            case MAIN -> TellusBlockReferences.concreteState("GRAY");
            case NORMAL -> Blocks.SMOOTH_STONE.defaultBlockState();
            case DIRT -> Blocks.DIRT_PATH.defaultBlockState();
         };
      };
   }

   private BlockState cubeNetRoadAreaState(RoadAreaFeature area, int x, int z) {
      return switch (RoadSurfaceStyle.surfaceStyleId(
         area.roadClass(), area.highwayTag(), area.roadSurface(), area.subclass(), x, z)) {
         case RoadSurfaceStyle.STYLE_PAVED_LIGHT, RoadSurfaceStyle.STYLE_CONCRETE ->
            TellusBlockReferences.concreteState("LIGHT_GRAY");
         case RoadSurfaceStyle.STYLE_PAVED_SMOOTH, RoadSurfaceStyle.STYLE_PEDESTRIAN ->
            Blocks.SMOOTH_STONE.defaultBlockState();
         case RoadSurfaceStyle.STYLE_GRAVEL -> Blocks.GRAVEL.defaultBlockState();
         case RoadSurfaceStyle.STYLE_DIRT -> Blocks.DIRT_PATH.defaultBlockState();
         case RoadSurfaceStyle.STYLE_COBBLESTONE -> Blocks.COBBLESTONE.defaultBlockState();
         case RoadSurfaceStyle.STYLE_STONE_PAVERS -> Blocks.STONE_BRICKS.defaultBlockState();
         case RoadSurfaceStyle.STYLE_BRICK -> Blocks.BRICKS.defaultBlockState();
         case RoadSurfaceStyle.STYLE_SAND -> Blocks.SANDSTONE.defaultBlockState();
         case RoadSurfaceStyle.STYLE_WOOD -> Blocks.OAK_PLANKS.defaultBlockState();
         default -> switch (area.roadClass()) {
            case MAIN -> TellusBlockReferences.concreteState("GRAY");
            case NORMAL -> Blocks.SMOOTH_STONE.defaultBlockState();
            case DIRT -> Blocks.DIRT_PATH.defaultBlockState();
         };
      };
   }

   private static long packFaceCell(int x, int z) {
      return (long)x << 32 ^ (z & 0xffffffffL);
   }

   private int[] earthCoordinates(CubeNetFeatureRasterizer.FaceCell cell) {
      SphereWorldModel.GeoPoint point = this.model.exactSurfacePoint(
         cell.face(), cell.x() + 0.5, cell.z() + 0.5);
      return new int[]{
         coordinateForEarth(EarthProjection.longitudeToBlockX(point.longitude(), this.worldScale())),
         coordinateForEarth(EarthProjection.latToBlockZ(point.latitude(), this.worldScale()))
      };
   }

   private static int coordinateForEarth(double coordinate) {
      if (!Double.isFinite(coordinate)) return 0;
      if (coordinate <= Integer.MIN_VALUE) return Integer.MIN_VALUE;
      if (coordinate >= Integer.MAX_VALUE) return Integer.MAX_VALUE;
      return (int)Math.floor(coordinate);
   }

   /**
    * Reuses Tellus's canopy-height and procedural-tree rules at canonical face
    * anchors. Apron chunks are derived views and never own decoration, so a
    * tree cannot be written twice at a cut edge.
    */
   private void placeCubeNetTrees(WorldGenLevel level, ChunkAccess chunk) {
      if (!(this.biomeSource instanceof CubeNetBiomeSource)) return;
      SphereWorldModel.SphereChunkAddress address = this.address(chunk.getPos())
         .filter(this.singularityPolicy::admitsTerrainMaterialization).orElse(null);
      if (address == null) return;
      int face = address.face();
      int cellSize = CubeNetTravelTerrainRules.treeCellSize(this.cubeNetCustomTrees);
      int minFaceX = Math.toIntExact(address.blockX());
      int minFaceZ = Math.toIntExact(address.blockZ());
      int maxFaceX = minFaceX + 15;
      int maxFaceZ = minFaceZ + 15;
      int minCellX = Math.floorDiv(minFaceX, cellSize) - 1;
      int maxCellX = Math.floorDiv(maxFaceX, cellSize) + 1;
      int minCellZ = Math.floorDiv(minFaceZ, cellSize) - 1;
      int maxCellZ = Math.floorDiv(maxFaceZ, cellSize) + 1;
      SphereChunkSampler.TerrainGrid grid = this.faces[face].terrainGrid(address);
      TellusCanopyHeightSource canopy = TellusWorldgenSources.canopyHeight();
      var siteRuntime = this.siteRuntime();
      Map<SphereWorldModel.SphereChunkAddress, com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime.Region> siteRegions =
         siteRuntime != null ? new HashMap<>() : null;
      WorldGenLevel guardedTreeLevel = siteRuntime != null ? this.guardSiteVegetationLevel(level) : level;
      java.util.function.BiPredicate<Integer, Integer> treeColumnGuard = siteRuntime == null ? null : (worldX, worldZ) -> {
         BlockAddress block = this.resolveBlock(worldX, worldZ).orElse(null);
         if (block == null) return true;
         var owner = new SphereWorldModel.SphereChunkAddress(
            block.address().face(), Math.floorDiv(block.x(), 16), Math.floorDiv(block.z(), 16));
         return !siteRegions.computeIfAbsent(owner, siteRuntime::regionForChunk).excludesVegetation(block.x(), block.z());
      };
      for (int cellX = minCellX; cellX <= maxCellX; cellX++) {
         for (int cellZ = minCellZ; cellZ <= maxCellZ; cellZ++) {
            TellusProceduralTreeGenerator.TreeAnchor anchor = CubeNetTravelTerrainRules.treeAnchor(
               cellX, cellZ, this.worldSeed ^ (long)face * 0x9E3779B97F4A7C15L, this.cubeNetCustomTrees
            );
            int faceX = anchor.worldX();
            int faceZ = anchor.worldZ();
            if (faceX < minFaceX || faceX > maxFaceX || faceZ < minFaceZ || faceZ > maxFaceZ) continue;
            CubeNetLayout.PlanarPoint planar = this.adapter.layout().toPlanar(new CubeNetLayout.FacePoint(
               CubeNetLayout.Face.of(face), faceX + 0.5, faceZ + 0.5));
            int worldX = (int)Math.floor(planar.x());
            int worldZ = (int)Math.floor(planar.z());
            if (Math.floorDiv(worldX, 16) != chunk.getPos().x || Math.floorDiv(worldZ, 16) != chunk.getPos().z) continue;
            if (this.siteExcludesVegetation(face,faceX,faceZ)) continue;
             SphereChunkSampler.Column column = grid.column(Math.floorMod(faceX, 16), Math.floorMod(faceZ, 16));
             if (siteRuntime != null && siteRuntime.regionForCell(face, faceX, faceZ).hasEarthworkAt(faceX, faceZ)) {
                column = this.effectiveSiteColumn(this.naturalSiteColumn(face, faceX, faceZ));
             }
            SphereChunkSampler.SurfaceData surface = column.data();
            if (surface.coverClass() != MountainSurfaceRules.ESA_TREE_COVER
               || surface.waterAvailable() || !surface.elevationAvailable()) continue;
            SphereTerrainMaterializer.ColumnPlan plan = this.materializer.plan(
               column.context(), this.minY, this.maxY()
            );
            if (plan.surfaceY() < this.seaLevel) continue;
            BlockPos ground = new BlockPos(worldX, plan.surfaceY(), worldZ);
            if (!level.getBlockState(ground).is(Blocks.GRASS_BLOCK)
               && !level.getBlockState(ground).is(Blocks.DIRT)
               && !level.getBlockState(ground).is(Blocks.MUD)) continue;
            if (this.hasNearbyTree(level, ground)) continue;
            Holder<Biome> biome = level.getBiome(ground.above());
            if (biome.is(Biomes.MANGROVE_SWAMP)) continue; // Retained native biome features already own mangroves.
            var features = CubeNetTravelTerrainRules.treeFeatures(biome, this.cubeNetHugeRedMushrooms);
            if (features.isEmpty()) continue;
            if (this.cubeNetCustomTrees) {
               TellusCanopyHeightSource.CanopySample sample = canopy.sampleCanopy(
                  column.point(), this.worldScale(), this.worldScale());
               if (treeColumnGuard != null) {
                  TellusProceduralTreeGenerator.place(level, ground, biome, sample, anchor.seed(), treeColumnGuard);
               } else {
                  TellusProceduralTreeGenerator.place(level, ground, biome, sample, anchor.seed());
               }
            } else {
               RandomSource random = RandomSource.create(anchor.seed());
               features.get(random.nextInt(features.size())).place(guardedTreeLevel, this, random, ground.above());
            }
         }
      }
   }

   private boolean hasNearbyTree(WorldGenLevel level, BlockPos ground) {
      for (int y = 1; y <= 12; y++) for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
         BlockState state = level.getBlockState(ground.offset(dx, y, dz));
         if (state.is(net.minecraft.tags.BlockTags.LOGS) || state.is(net.minecraft.tags.BlockTags.LEAVES)) return true;
      }
      return false;
   }

   private void spawnCubeNetAxolotls(WorldGenLevel level, ChunkAccess chunk) {
      ServerLevel serverLevel = level.getLevel();
      if (!serverLevel.getServer().isSameThread()) return;
      SphereWorldModel.SphereChunkAddress owner = this.address(chunk.getPos())
         .filter(this.singularityPolicy::admitsTerrainMaterialization).orElse(null);
      if (owner == null) return;
      long seed = ChunkPos.asLong(chunk.getPos().x, chunk.getPos().z)
         ^ this.worldSeed ^ (long)owner.face() * 0x9E3779B97F4A7C15L ^ 8943931030581793800L;
      RandomSource random = RandomSource.create(seed);
      if (random.nextFloat() > AXOLOTL_CHUNK_CHANCE) return;
      int chunkMinX = chunk.getPos().getMinBlockX();
      int chunkMinZ = chunk.getPos().getMinBlockZ();
      int minY = this.minY + 4;
      int spawned = 0;
      int attempts = 6 + random.nextInt(6);
      BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
      for (int attempt = 0; attempt < attempts; attempt++) {
         int worldX = chunkMinX + random.nextInt(16);
         int worldZ = chunkMinZ + random.nextInt(16);
         int surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, worldX, worldZ);
         int maxY = Math.min(surface - 4, this.seaLevel - 1);
         if (maxY <= minY) continue;
         for (int y = maxY; y >= minY; y--) {
            cursor.set(worldX, y, worldZ);
            if (!level.getBlockState(cursor).getFluidState().is(Fluids.WATER)) continue;
            cursor.set(worldX, y - 1, worldZ);
            if (!level.getBlockState(cursor).is(Blocks.CLAY)) continue;
            cursor.set(worldX, y + 1, worldZ);
            if (!level.getBlockState(cursor).isAir()) continue;
            cursor.set(worldX, y, worldZ);
            if (level.getBiome(cursor).is(Biomes.LUSH_CAVES) && random.nextFloat() <= AXOLOTL_POND_CHANCE) {
               Axolotl axolotl = MinecraftVersionCompat.createAxolotl(serverLevel, cursor.immutable());
               if (axolotl == null) return;
               axolotl.setPersistenceRequired();
               MinecraftVersionCompat.snapTo(axolotl, worldX + 0.5, y + 0.1, worldZ + 0.5,
                  random.nextFloat() * 360.0F, 0.0F);
               if (serverLevel.addFreshEntity(axolotl)) spawned++;
            }
            break;
         }
         if (spawned >= MAX_AXOLOTLS_PER_CHUNK) return;
      }
   }

   /** Applies Tellus's dynamic snow state in geographic coordinates on the canonical face. */
   @Override
   public void applyRealtimeSnowCover(WorldGenLevel level, ChunkAccess chunk) {
      if (!TellusRealtimeState.isHistoricalSnowEnabled()
         && !(TellusRealtimeState.isWeatherEnabled()
            && TellusRealtimeState.precipitationMode() == TellusRealtimeState.PrecipitationMode.SNOW)) {
         return;
      }
      SphereWorldModel.SphereChunkAddress owner = this.address(chunk.getPos())
         .filter(this.singularityPolicy::admitsTerrainMaterialization).orElse(null);
      if (owner == null) return;
      CubeNetLayout.Face face = CubeNetLayout.Face.of(owner.face());
      var runtime = this.siteRuntime();
      Map<Long, SphereChunkSampler.SurfaceData> rawCache = runtime == null ? null : new HashMap<>();
      for (int localX = 0; localX < 16; localX++) {
         for (int localZ = 0; localZ < 16; localZ++) {
            int worldX = chunk.getPos().getMinBlockX() + localX;
            int worldZ = chunk.getPos().getMinBlockZ() + localZ;
            BlockAddress block = this.resolveBlock(worldX, worldZ).orElse(null);
            if (block == null || block.address().face() != face.index()) continue;
            SphereChunkSampler.SurfaceData surface;
            if (runtime != null && runtime.regionForCell(face.index(), block.x(), block.z()).hasEarthworkAt(block.x(), block.z())) {
               surface = this.effectiveSiteColumn(this.naturalSiteColumn(face.index(), block.x(), block.z(), rawCache)).data();
            } else {
               surface = this.faces[face.index()].terrainPoint(
                  new SphereWorldModel.SphereBlockAddress(face.index(), block.x(), block.z()), 1).data();
            }
            if (surface == null || !surface.elevationAvailable() || surface.waterAvailable()) continue;
            SphereWorldModel.GeoPoint point = this.model.exactSurfacePoint(
               face.index(), block.x() + 0.5, block.z() + 0.5);
            double slope = surface.neighbourhood().gradient().slopeDegrees();
            int earthX = coordinateForEarth(EarthProjection.longitudeToBlockX(point.longitude(), this.worldScale()));
            int earthZ = coordinateForEarth(EarthProjection.latToBlockZ(point.latitude(), this.worldScale()));
            if (!TellusRealtimeState.shouldApplySnow(earthX, earthZ)
               || !SnowSlopePolicy.shouldCover(earthX, earthZ, slope)) continue;
            int surfaceY = this.materializer.height(surface);
             BlockPos ground = new BlockPos(worldX, surfaceY, worldZ);
             com.yucareux.tellus.worldgen.feature.TellusNativeRealtimeSnowPlacement.place(level, ground, 2);
         }
      }
   }

   @Override
   public void addDebugScreenInfo(List<String> info, RandomState random, BlockPos pos) {
      info.add("Tellus cube-net");
      this.faceAt(pos.getX() + 0.5, pos.getZ() + 0.5).ifPresent(face -> info.add("Tellus face: " + face));
   }

   private Optional<BlockAddress> resolveBlock(int x, int z) {
      int chunkX = Math.floorDiv(x, 16), chunkZ = Math.floorDiv(z, 16);
      Optional<SphereWorldModel.SphereChunkAddress> address = this.address(new ChunkPos(chunkX, chunkZ));
      if (address.isPresent() && this.singularityPolicy.admitsTerrainMaterialization(address.get())) try {
         CubeNetLayout.FacePoint point = this.adapter.layout().fromPlanar(
            new CubeNetLayout.PlanarPoint(x + 0.5, z + 0.5));
         SphereWorldModel.SphereChunkAddress resolved = address.get();
         if (point.face().index() != resolved.face()) return Optional.empty();
         return Optional.of(new BlockAddress(resolved, (int)Math.floor(point.u()), (int)Math.floor(point.v())));
      } catch (IllegalArgumentException ignored) {
         // Fall through to the derived seam apron below.
      }
      if (address.isPresent()) return Optional.empty();
      var apron = this.apronProjection(new ChunkPos(chunkX, chunkZ)).orElse(null);
      if (apron == null) return Optional.empty();
      int targetX = apron.targetBlockX(x & 15, z & 15);
      int targetZ = apron.targetBlockZ(x & 15, z & 15);
      SphereWorldModel.SphereChunkAddress resolved = new SphereWorldModel.SphereChunkAddress(
         apron.targetFace().index(), apron.targetChunkX(), apron.targetChunkZ());
      return Optional.of(new BlockAddress(resolved, targetX, targetZ));
   }

   private record BlockAddress(SphereWorldModel.SphereChunkAddress address, int x, int z) { }
}
