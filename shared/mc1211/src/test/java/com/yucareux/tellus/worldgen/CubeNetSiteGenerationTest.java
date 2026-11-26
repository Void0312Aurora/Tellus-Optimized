package com.yucareux.tellus.worldgen;

import com.google.gson.Gson;
import com.yucareux.tellus.world.data.osm.TellusOsmSiteSource;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereChunkSampler;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import com.yucareux.tellus.worldgen.site.CubeNetSiteRuntime;
import com.yucareux.tellus.worldgen.site.SitePlan;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.Heightmap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Synthetic geographic source and immutable elevation/protection inputs, real
 * Minecraft 1.21.1 ProtoChunk storage and the production Cube-Net site runtime.
 * No map-based substitute renderer is used: fillFromNoise writes the terrain and
 * surface; placeCubeNetSiteDetails enters the core also used by decoration.
 * This is native placement regression evidence, not real-DEM, saved-world,
 * client, vegetation-decoration, or DH visual acceptance.
 */
@Timeout(45)
class CubeNetSiteGenerationTest {
    private static final int MIN_Y = 0;
    private static final int HEIGHT = 160;
    private static final int SEA_LEVEL = 64;
    private static final int NATURAL_Y = 80;
    private static final int PLATFORM_Y = 84;
    private static final int WIDTH = 64;
    private static final int DEPTH = 32;
    private static final String[] PROPERTY_NAMES = {
        "tellus.gameDir", "tellus.configDir", "tellus.overture.release", "tellus.sites.manifest"
    };
    private static final String[] PREVIOUS = new String[PROPERTY_NAMES.length];
    @TempDir static Path gameDir;
    @TempDir Path sourceDirectory;
    private static Registry<Biome> registry;
    private static Holder<Biome> plains;
    private int fixtureOrdinal;

    @BeforeAll
    static void bootstrap() {
        for (int i = 0; i < PROPERTY_NAMES.length; i++) PREVIOUS[i] = System.getProperty(PROPERTY_NAMES[i]);
        System.setProperty("tellus.gameDir", gameDir.toString());
        System.setProperty("tellus.configDir", gameDir.resolve("config").toString());
        System.setProperty("tellus.overture.release", "2026-06-17.0");
        System.clearProperty("tellus.sites.manifest");
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var mapped = new MappedRegistry<Biome>(Registries.BIOME, com.mojang.serialization.Lifecycle.stable());
        plains = mapped.register(Biomes.PLAINS,
            VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS).value(),
            net.minecraft.core.RegistrationInfo.BUILT_IN);
        registry = mapped.freeze();
    }

    @AfterAll
    static void restoreProperties() {
        for (int i = 0; i < PROPERTY_NAMES.length; i++) {
            if (PREVIOUS[i] == null) System.clearProperty(PROPERTY_NAMES[i]);
            else System.setProperty(PROPERTY_NAMES[i], PREVIOUS[i]);
        }
    }

    @Test
    void unifiedProductionTerrainUsesExactlyTheSameIntegerGroundAndNativeStatesAsLegacy() throws Exception {
        String property = com.yucareux.tellus.worldgen.runtime.TellusNativeProductionPipeline.MODE_PROPERTY;
        String previous = System.getProperty(property);
        try {
            System.setProperty(property, "legacy");
            Fixture legacy = new Fixture(true, true, false, false);
            assertFalse(legacy.generator.nativeProductionPipeline().enabled());
            legacy.generate(false, true);
            System.setProperty(property, "unified");
            Fixture unified = new Fixture(true, true, false, false);
            assertTrue(unified.generator.nativeProductionPipeline().enabled());
            unified.generate(true, true);
            assertNativeEqual(legacy, unified);
            for (ProtoChunk chunk : unified.chunks) {
                var observation = unified.generator.nativeProductionPipeline().observation(chunk.getPos());
                assertTrue(observation.stages().contains("TERRAIN"), "actual unified native stage must run");
                assertTrue(observation.failures().isEmpty());
            }
        } finally {
            if (previous == null) System.clearProperty(property); else System.setProperty(property, previous);
        }
    }

    @Test
    void fullSourceFootprintGradesAndPaintsAcrossEightRealChunksAndPlacesTheTennisNet() throws Exception {
        Fixture fixture = new Fixture(true, false, false, false);
        fixture.generate(false, false);
        assertEquals(8, fixture.chunks.length);
        assertTrue(fixture.inputPreparations.get() > 0, "the production runtime must prepare the actual package");
        int clay = 0;
        int lines = 0;
        for (int z = 2; z < DEPTH - 2; z++) for (int x = 2; x < WIDTH - 2; x++) {
            BlockState top = fixture.at(x, PLATFORM_Y, z);
            assertTrue(top.is(Blocks.CLAY) || top.is(Blocks.WHITE_CONCRETE), "missing composed top at " + x + "," + z);
            if (top.is(Blocks.CLAY)) clay++;
            if (top.is(Blocks.WHITE_CONCRETE)) lines++;
            assertFalse(fixture.at(x, NATURAL_Y + 2, z).isAir(), "raised site has an unfilled foundation");
        }
        assertTrue(clay > 500, "exercise real surface blocks, not only markings");
        assertTrue(lines > 30, "exercise the specialized tennis markings");
        for (int seam : new int[]{15, 16, 31, 32, 47, 48}) {
            assertTrue(fixture.at(seam, PLATFORM_Y, 8).is(Blocks.CLAY)
                || fixture.at(seam, PLATFORM_Y, 8).is(Blocks.WHITE_CONCRETE), "chunk seam lost platform at x=" + seam);
        }
        fixture.details(false);
        assertTrue(fixture.count(Blocks.IRON_BARS.defaultBlockState(), PLATFORM_Y + 1) > 5,
            "the production details core must place a native net above the same platform");
        assertEquals(0, fixture.count(Blocks.IRON_BARS.defaultBlockState(), NATURAL_Y + 1),
            "facilities must not remain at the old natural terrain height");
    }

    @Test
    void independentGeneratorsAndRuntimesProduceIdenticalNativeCellsInReverseChunkOrder() throws Exception {
        Fixture forward = new Fixture(true, true, false, false);
        Fixture reverse = new Fixture(true, true, false, false);
        assertNotSame(forward.generator, reverse.generator);
        assertNotSame(forward.runtime, reverse.runtime);
        forward.generate(false, true);
        reverse.generate(true, true);
        assertTrue(forward.inputPreparations.get() > 0);
        assertTrue(reverse.inputPreparations.get() > 0);
        assertNativeEqual(forward, reverse);
        for (int x : new int[]{2, 17, 33, 50, 61}) {
            assertTrue(forward.at(x, PLATFORM_Y, 8).is(Blocks.CLAY)
                || forward.at(x, PLATFORM_Y, 8).is(Blocks.WHITE_CONCRETE), "slope was not graded across the full feature");
        }
    }

    @Test
    void protectedNativeColumnsRetainRawTerrainAndDetailsNeverWriteThoseColumns() throws Exception {
        Fixture protectedSite = new Fixture(true, false, true, false);
        Fixture natural = new Fixture(false, false, false, false);
        protectedSite.generate(false, false);
        natural.generate(false, false);
        for (int z = 0; z < DEPTH; z++) for (int x = 0; x < WIDTH; x++) {
            if (!protectedSite.protectedRelative(x, z)) continue;
            for (int y = MIN_Y; y < MIN_Y + HEIGHT; y++) {
                assertEquals(natural.at(x, y, z), protectedSite.at(x, y, z),
                    "site fill changed protected native column " + x + "," + y + "," + z);
            }
        }
        assertTrue(protectedSite.at(30, PLATFORM_Y, 16).is(Blocks.CLAY), "unprotected site must still be generated");
        protectedSite.forbidProtectedDetailWrites = true;
        protectedSite.details(false);
        assertEquals(0, protectedSite.protectedDetailWrites.get());
        assertTrue(protectedSite.detailWrites.get() > 0, "the details core must execute, not silently skip the fixture");
        for (int z = 3; z < 8; z++) for (int x = 4; x < 9; x++) {
            for (int y = MIN_Y; y < MIN_Y + HEIGHT; y++) {
                assertEquals(natural.at(x, y, z), protectedSite.at(x, y, z), "details modified a protected column");
            }
        }
    }

    @Test
    void baseHeightAndBaseColumnAgreeWithTheRaisedNativeGroundBeforeDecoration() throws Exception {
        Fixture fixture = new Fixture(true, true, false, false);
        fixture.generate(false, false);
        for (int x : new int[]{3, 15, 16, 31, 32, 47, 48, 60}) for (int z : new int[]{4, 15, 16, 27}) {
            BlockPos position = fixture.position(x, PLATFORM_Y, z);
            GuardedProtoChunk chunk = fixture.chunkAt(x, z);
            assertEquals(PLATFORM_Y + 1, fixture.generator.getBaseHeight(position.getX(), position.getZ(),
                Heightmap.Types.WORLD_SURFACE_WG, chunk, null));
            var column = fixture.generator.getBaseColumn(position.getX(), position.getZ(), chunk, null);
            assertEquals(fixture.at(x, PLATFORM_Y, z), column.getBlock(PLATFORM_Y));
            assertTrue(column.getBlock(PLATFORM_Y + 1).isAir());
            assertEquals(PLATFORM_Y, chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG,
                position.getX() & 15, position.getZ() & 15));
        }
    }

    @Test
    void incompleteSelectedTagCoverageFailsBeforeAnyNativeTerrainOrDetailWrites() throws Exception {
        Fixture fixture = new Fixture(true, false, false, true);
        for (GuardedProtoChunk chunk : fixture.chunks) {
            RuntimeException failure = assertThrows(RuntimeException.class,
                () -> fixture.generator.fillFromNoise(Runnable::run, null, null, null, chunk).join());
            Throwable root = failure;
            while (root instanceof CompletionException && root.getCause() != null) root = root.getCause();
            var unavailable = assertInstanceOf(CubeNetSiteRuntime.SiteUnavailableException.class, root);
            assertEquals("INCOMPLETE_COVERAGE", unavailable.code());
            assertAllAir(chunk);
        }
        assertEquals(0, fixture.inputPreparations.get(), "coverage failure must precede injected terrain preparation");
        assertEquals(0, fixture.detailWrites.get());
    }

    @Test
    void nativeFixtureNetRespectsExistingAboveGroundBlockClearance() throws Exception {
        Fixture fixture = new Fixture(true, false, false, false);
        fixture.generate(false, false);
        var region = fixture.runtime.regionForCell(CubeNetLayout.Face.POS_Z.index(), fixture.u0 + 32, fixture.v0 + 16);
        var props = region.overlays().stream().flatMap(o -> o.fixtures().stream()).toList();
        assertTrue(props.size() > 5, "fixture must have a real production tennis-net layout");
        var blocked = props.get(0);
        int x = blocked.cell().x() - fixture.u0;
        int z = blocked.cell().z() - fixture.v0;
        int y = PLATFORM_Y + blocked.dy();
        fixture.chunkAt(x, z).setBlockState(fixture.position(x, y, z), Blocks.GOLD_BLOCK.defaultBlockState(), false);
        fixture.details(false);
        assertTrue(fixture.at(x, y, z).is(Blocks.GOLD_BLOCK), "net replaced an existing above-ground native block");
        assertTrue(fixture.count(Blocks.IRON_BARS.defaultBlockState(), PLATFORM_Y + 1) > 0,
            "unblocked native net cells must still be written");
    }

    @Test
    void siteRuntimeDoesNotClaimDirectLodFeatureCompleteness() throws Exception {
        Fixture fixture = new Fixture(true, false, false, false);
        fixture.generate(false, true);
        assertFalse(fixture.generator.directLodFeatureSafe(),
            "native synthetic placement is not evidence that direct DH contains all features");
    }

    @Test
    void rotatedApronGeneratesTheSameSiteColumnsAndNetWithoutALoadedCanonicalOwner() throws Exception {
        CubeNetChunkGenerator probe = flatGenerator();
        RotatedApron selected = findRotatedApron(probe);
        var projection = selected.projection();
        var model = probe.model();
        var layout = probe.adapter().layout();
        int centerU = projection.targetChunkX() * 16 + 8;
        int centerV = projection.targetChunkZ() * 16 + 8;
        double minU = centerU - 32.25, maxU = centerU + 31.75;
        double minV = centerV - 16.25, maxV = centerV + 15.75;
        assertTrue(minU > 0 && minV > 0 && maxU < layout.faceSize() && maxV < layout.faceSize(),
            "the complete site must remain inside its one canonical physical face");
        var coverage = com.yucareux.tellus.world.data.geo.GeodeticBounds.around(
            model.exactSurfacePoint(projection.targetFace().index(), centerU, centerV), 1000);
        assertTrue(coverage.west() < coverage.east(), "avoid an unrelated antimeridian admission case");
        TellusOsmSiteSource source = sourceForApron(model, projection.targetFace(), minU, minV, maxU, maxV,
            List.of(coverage.south(), coverage.west(), coverage.north(), coverage.east()));
        AtomicInteger apronInputs = new AtomicInteger();
        AtomicInteger canonicalInputs = new AtomicInteger();
        CubeNetSiteRuntime apronRuntime = runtimeForApron(source, model, layout, projection.targetFace(),
            centerU, centerV, apronInputs);
        CubeNetSiteRuntime canonicalRuntime = runtimeForApron(source, model, layout, projection.targetFace(),
            centerU, centerV, canonicalInputs);
        assertNotSame(apronRuntime, canonicalRuntime);
        CubeNetChunkGenerator apronGenerator = flatGenerator();
        apronGenerator.setSiteRuntimeForTesting(apronRuntime);
        assertTrue(apronGenerator.address(selected.position()).isEmpty(), "this must be a derived view, not an ordinary face");
        var apron = nativeChunk(selected.position());

        // No WorldGenLevel, WorldGenRegion or canonical ProtoChunk exists here.
        // A native apron site therefore has to use its own canonical input plan,
        // not a copy from a loaded owner or the decorator's final mirror pass.
        apronGenerator.fillFromNoise(Runnable::run, null, null, null, apron).join();
        apronGenerator.placeCubeNetSiteDetails(apron);
        assertTrue(apronInputs.get() > 0, "apron must independently prepare its canonical source component");
        assertEquals(0, canonicalInputs.get(), "the canonical runtime must not be consulted while rendering the apron");

        CubeNetChunkGenerator canonicalGenerator = flatGenerator();
        canonicalGenerator.setSiteRuntimeForTesting(canonicalRuntime);
        var canonicalCenter = layout.toPlanar(new CubeNetLayout.FacePoint(projection.targetFace(), centerU, centerV));
        var canonicalPos = new ChunkPos(Math.floorDiv((int)Math.floor(canonicalCenter.x()), 16),
            Math.floorDiv((int)Math.floor(canonicalCenter.z()), 16));
        assertNotEquals(selected.position(), canonicalPos);
        var canonicalAddress = canonicalGenerator.address(canonicalPos).orElseThrow();
        assertEquals(projection.targetFace().index(), canonicalAddress.face());
        assertEquals(projection.targetChunkX(), canonicalAddress.chunkX());
        assertEquals(projection.targetChunkZ(), canonicalAddress.chunkZ());
        var canonical = nativeChunk(canonicalPos);
        canonicalGenerator.fillFromNoise(Runnable::run, null, null, null, canonical).join();
        canonicalGenerator.placeCubeNetSiteDetails(canonical);
        assertTrue(canonicalInputs.get() > 0);
        int topCells = 0, markedCells = 0, netCells = 0;
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
            int u = projection.targetBlockX(x, z);
            int v = projection.targetBlockZ(x, z);
            var mapped = layout.toPlanar(new CubeNetLayout.FacePoint(projection.targetFace(), u + .5, v + .5));
            int canonicalX = (int)Math.floor(mapped.x());
            int canonicalZ = (int)Math.floor(mapped.z());
            assertEquals(canonicalPos.x, Math.floorDiv(canonicalX, 16));
            assertEquals(canonicalPos.z, Math.floorDiv(canonicalZ, 16));
            for (int y = MIN_Y; y < MIN_Y + HEIGHT; y++) {
                var nativeApron = apron.getBlockState(new BlockPos(selected.position().getMinBlockX() + x, y,
                    selected.position().getMinBlockZ() + z));
                var nativeCanonical = canonical.getBlockState(new BlockPos(canonicalX, y, canonicalZ));
                if (!nativeApron.equals(nativeCanonical)) fail("rotated native column differs at apron " + x + "," + y + "," + z
                    + " -> " + projection.targetFace() + "/" + u + "," + v + ": " + nativeApron + " vs " + nativeCanonical);
            }
            BlockState top = apron.getBlockState(new BlockPos(selected.position().getMinBlockX() + x, PLATFORM_Y,
                selected.position().getMinBlockZ() + z));
            if (top.is(Blocks.CLAY) || top.is(Blocks.WHITE_CONCRETE)) topCells++;
            if (top.is(Blocks.WHITE_CONCRETE)) markedCells++;
            if (apron.getBlockState(new BlockPos(selected.position().getMinBlockX() + x, PLATFORM_Y + 1,
                selected.position().getMinBlockZ() + z)).is(Blocks.IRON_BARS)) netCells++;
        }
        assertEquals(256, topCells, "comparison must exercise a complete site platform, not two unchanged air/terrain chunks");
        assertTrue(markedCells > 0, "the rotated view must carry actual white line geometry");
        assertTrue(netCells > 5, "the selected apron chunk must contain native above-ground facilities");
        assertFalse(apronGenerator.directLodFeatureSafe());
    }

    @Test
    void cutSiteBadlandsWritesRealBandsWithoutRestoringTheOldHigherGroundInEitherPipeline() throws Exception {
        String property = com.yucareux.tellus.worldgen.runtime.TellusNativeProductionPipeline.MODE_PROPERTY;
        String previous = System.getProperty(property);
        Fixture legacy = null;
        try {
            for (String mode : new String[]{"legacy", "unified"}) {
                System.setProperty(property, mode);
                var neighbourhood = new TerrainSlopePolicy.Neighbourhood(
                    new TerrainSlopePolicy.Gradient(26, 48, 1, 0), 24);
                Fixture fixture = new Fixture(true, false, false, false, 90, PLATFORM_Y, neighbourhood);
                AtomicInteger admitted = new AtomicInteger();
                fixture.observeBadlandsWrites = true;
                fixture.generator.setBadlandsPredicateForTesting((x, y, z) -> {
                    admitted.incrementAndGet();
                    return true; // Only explicit biome admission is injected; native band code/writes are unchanged.
                });
                fixture.generate(mode.equals("unified"), false);
                assertEquals(WIDTH * DEPTH, admitted.get(), "every native column must actually enter the band core");
                assertTrue(fixture.observedBadlandsWrites.get() > WIDTH * DEPTH,
                    "high-relief fixture must write multi-block native bands, not pass through an empty stage");
                for (int z = 2; z < DEPTH - 2; z++) for (int x = 2; x < WIDTH - 2; x++) {
                    assertTrue(fixture.at(x, PLATFORM_Y, z).is(Blocks.CLAY)
                        || fixture.at(x, PLATFORM_Y, z).is(Blocks.WHITE_CONCRETE));
                    assertTrue(isBadlandsBandState(fixture.at(x, PLATFORM_Y - 4, z)),
                        "a band below the site filler must survive the actual production post-pass");
                    for (int y = PLATFORM_Y + 1; y < MIN_Y + HEIGHT; y++)
                        assertTrue(fixture.at(x, y, z).isAir(), "badlands restored old cut terrain at " + x + "," + y + "," + z);
                }
                assertBadlandsSemanticAndStructureHeight(fixture, 12, 12, PLATFORM_Y);
                if (legacy == null) legacy = fixture; else assertNativeEqual(legacy, fixture);
            }
        } finally {
            if (previous == null) System.clearProperty(property); else System.setProperty(property, previous);
        }
    }

    @Test
    void badlandsWithoutSitesKeepsItsRawGroundHeightAndStillWritesBands() throws Exception {
        String key = "tellus.sites.enabled";
        String previous = System.getProperty(key);
        try {
            System.setProperty(key, "false");
            var neighbourhood = new TerrainSlopePolicy.Neighbourhood(
                new TerrainSlopePolicy.Gradient(26, 48, 1, 0), 24);
            Fixture fixture = new Fixture(false, false, false, false, 90, PLATFORM_Y, neighbourhood);
            fixture.observeBadlandsWrites = true;
            fixture.generator.setBadlandsPredicateForTesting((x, y, z) -> true);
            fixture.generate(false, false);
            assertTrue(fixture.observedBadlandsWrites.get() > WIDTH * DEPTH);
            assertTrue(isBadlandsBandState(fixture.at(12, 90, 12)));
            assertTrue(fixture.at(12, 91, 12).isAir());
            assertBadlandsSemanticAndStructureHeight(fixture, 12, 12, 90);
        } finally {
            if (previous == null) System.clearProperty(key); else System.setProperty(key, previous);
        }
    }

    private static void assertBadlandsSemanticAndStructureHeight(Fixture fixture, int x, int z, int expectedY) throws Exception {
        var coordinate = com.yucareux.tellus.worldgen.global.TellusCoordinateContextFactory.fromCubeNetCanonical(
            fixture.model, fixture.layout, new CubeNetLayout.FacePoint(CubeNetLayout.Face.POS_Z,
                fixture.u0 + x + .5, fixture.v0 + z + .5));
        var generation = new com.yucareux.tellus.worldgen.decision.TellusGenerationContext(
            0, 1, SEA_LEVEL, MIN_Y, MIN_Y + HEIGHT);
        var request = com.yucareux.tellus.worldgen.sample.TellusSampleRequest.fromContext(coordinate,
            com.yucareux.tellus.worldgen.sample.SamplingPurpose.TERRAIN_COLUMN,
            com.yucareux.tellus.worldgen.sample.SamplingResolution.exact(1), generation.geometry(), 0);
        var sample = fixture.generator.semanticBaseSampleProvider().sample(request);
        var column = fixture.generator.semanticBaseColumnKernel().decide(generation, coordinate, sample);
        assertEquals(expectedY, column.terrainY().orElseThrow());
        var bands = fixture.generator.semanticBadlandsFeaturePlanner().plan(generation, coordinate, column, sample);
        assertEquals(com.yucareux.tellus.worldgen.feature.FeaturePlanStatus.AVAILABLE, bands.status());
        assertTrue(bands.placements().size() > 3, "semantic path must produce actual deep band placements");
        assertEquals(expectedY, bands.placements().stream().mapToInt(p -> p.offsetY() + p.height() - 1).max().orElseThrow());
        assertTrue(bands.placements().stream().allMatch(p -> p.offsetY() + p.height() - 1 <= expectedY));
        var structure = CubeNetChunkGenerator.class.getDeclaredMethod("structureSurfaceY", int.class, int.class, Map.class);
        structure.setAccessible(true);
        BlockPos position = fixture.position(x, expectedY, z);
        assertEquals(expectedY, structure.invoke(fixture.generator, position.getX(), position.getZ(), new java.util.HashMap<>()));
    }

    private static boolean isBadlandsBandState(BlockState state) {
        return state.is(Blocks.TERRACOTTA) || state.is(Blocks.ORANGE_TERRACOTTA) || state.is(Blocks.YELLOW_TERRACOTTA)
            || state.is(Blocks.BROWN_TERRACOTTA) || state.is(Blocks.RED_TERRACOTTA)
            || state.is(Blocks.LIGHT_GRAY_TERRACOTTA) || state.is(Blocks.WHITE_TERRACOTTA);
    }

    private static CubeNetChunkGenerator flatGenerator() {
        return new CubeNetChunkGenerator(new FixedBiomeSource(plains), 1.0, SEA_LEVEL, MIN_Y, HEIGHT,
            (point, resolution) -> new SphereChunkSampler.SurfaceData(NATURAL_Y - SEA_LEVEL, 30));
    }

    private static GuardedProtoChunk nativeChunk(ChunkPos position) {
        GuardedProtoChunk chunk = new GuardedProtoChunk(position, null);
        chunk.setPersistedStatus(ChunkStatus.BIOMES);
        return chunk;
    }

    private static RotatedApron findRotatedApron(CubeNetChunkGenerator generator) {
        var layout = generator.adapter().layout();
        double edge = Math.floorDiv(layout.faceSize() / 2, 16) * 16 + 8.0;
        for (var face : CubeNetLayout.Face.values()) for (var side : CubeNetLayout.Side.values()) {
            if (layout.arePlanarNeighbors(face, side)) continue;
            double u = switch (side) {
                case WEST -> -40;
                case EAST -> layout.faceSize() + 40;
                case NORTH, SOUTH -> edge;
            };
            double v = switch (side) {
                case NORTH -> -40;
                case SOUTH -> layout.faceSize() + 40;
                case WEST, EAST -> edge;
            };
            var planar = layout.toPlanarUnbounded(new CubeNetLayout.FacePoint(face, u, v));
            var position = new ChunkPos(Math.floorDiv((int)Math.floor(planar.x()), 16),
                Math.floorDiv((int)Math.floor(planar.z()), 16));
            var projection = generator.apronProjection(position).orElse(null);
            if (projection == null || projection.targetFace() != CubeNetLayout.Face.POS_X
                && projection.targetFace() != CubeNetLayout.Face.POS_Z) continue;
            var target = layout.placement(projection.targetFace());
            int dxFromZ = target.uAxisX() * projection.m01() + target.vAxisX() * projection.m11();
            int dzFromX = target.uAxisZ() * projection.m00() + target.vAxisZ() * projection.m10();
            if (Math.abs(dxFromZ) == 1 && Math.abs(dzFromX) == 1) return new RotatedApron(position, projection);
        }
        throw new AssertionError("no admitted axis-swapped cut apron with a non-polar/non-antimeridian target was found");
    }

    private static CubeNetSiteRuntime runtimeForApron(TellusOsmSiteSource source, SphereWorldModel model,
        CubeNetLayout layout, CubeNetLayout.Face target, int centerU, int centerV, AtomicInteger calls) {
        return new CubeNetSiteRuntime(source, model, layout, 1.0, 0, SitePlan.Settings.defaults(),
            (face, fullFeatures, coverage) -> {
                calls.incrementAndGet();
                assertEquals(target, face);
                assertEquals(1, fullFeatures.size());
                assertFalse(coverage.isEmpty());
                return new CubeNetSiteRuntime.Inputs((u, v) -> new SitePlan.Sample(NATURAL_Y, false, true),
                    (u, v) -> false, List.of(new SitePlan.Anchor(centerU, centerV, PLATFORM_Y)));
            });
    }

    private TellusOsmSiteSource sourceForApron(SphereWorldModel model, CubeNetLayout.Face face,
        double minU, double minV, double maxU, double maxV, List<Double> coverage) throws Exception {
        Path directory = sourceDirectory.resolve("apron-fixture-" + fixtureOrdinal++);
        Files.createDirectories(directory);
        List<List<Double>> ring = new ArrayList<>();
        for (double[] point : new double[][]{{minU,minV},{maxU,minV},{maxU,maxV},{minU,maxV},{minU,minV}}) {
            var geo = model.exactSurfacePoint(face.index(), point[0], point[1]);
            ring.add(List.of(geo.longitude(), geo.latitude()));
        }
        var feature = Map.of("type", "Feature", "id", "unlisted-native-apron-tennis",
            "properties", Map.of("source_tags", Map.of("leisure", "pitch", "sport", "tennis", "surface", "clay", "quantity", "1")),
            "geometry", Map.of("type", "Polygon", "coordinates", List.of(ring)));
        byte[] payload = new Gson().toJson(Map.of("type", "FeatureCollection", "features", List.of(feature)))
            .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(directory.resolve("sites.geojson"), payload);
        var pack = Map.of("id", "native-apron-package", "path", "sites.geojson", "status", "available", "complete", true,
            "coverage", coverage, "sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload)));
        Files.writeString(directory.resolve("manifest.json"), new Gson().toJson(Map.of("schemaVersion", 1, "packages", List.of(pack))));
        return TellusOsmSiteSource.load(directory.resolve("manifest.json"));
    }

    private record RotatedApron(ChunkPos position,
        com.yucareux.tellus.worldgen.global.CubeNetApronResolver.ChunkProjection projection) { }

    private static void assertNativeEqual(Fixture expected, Fixture actual) {
        for (int z = 0; z < DEPTH; z++) for (int x = 0; x < WIDTH; x++) for (int y = MIN_Y; y < MIN_Y + HEIGHT; y++) {
            BlockState a = expected.at(x, y, z);
            BlockState b = actual.at(x, y, z);
            if (!a.equals(b)) fail("independent native output differs at " + x + "," + y + "," + z + ": " + a + " vs " + b);
        }
    }

    private static void assertAllAir(ProtoChunk chunk) {
        ChunkPos pos = chunk.getPos();
        for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) for (int y = MIN_Y; y < MIN_Y + HEIGHT; y++) {
            assertTrue(chunk.getBlockState(new BlockPos(pos.getMinBlockX() + x, y, pos.getMinBlockZ() + z)).isAir(),
                "incomplete source left a partially written native chunk");
        }
    }

    private final class Fixture {
        final SphereWorldModel model = SphereWorldModel.forWorldScale(1.0);
        final CubeNetLayout layout = CubeNetLayout.standard(model.config().faceBlocks());
        final int u0 = Math.floorDiv(layout.faceSize() / 2, 16) * 16 + 512;
        final int v0 = Math.floorDiv(layout.faceSize() / 2, 16) * 16 + 512;
        final int originX;
        final int originZ;
        final boolean sloped;
        final boolean protectedColumns;
        final int naturalBaseY;
        final int platformY;
        final CubeNetChunkGenerator generator;
        final CubeNetSiteRuntime runtime;
        final GuardedProtoChunk[] chunks = new GuardedProtoChunk[8];
        final AtomicInteger inputPreparations = new AtomicInteger();
        final AtomicInteger detailWrites = new AtomicInteger();
        final AtomicInteger protectedDetailWrites = new AtomicInteger();
        final AtomicInteger observedBadlandsWrites = new AtomicInteger();
        boolean observeBadlandsWrites;
        boolean writingDetails;
        boolean forbidProtectedDetailWrites;

        Fixture(boolean injectRuntime, boolean sloped, boolean protectedColumns, boolean incompleteCoverage) throws Exception {
            this(injectRuntime, sloped, protectedColumns, incompleteCoverage, NATURAL_Y, PLATFORM_Y, TerrainSlopePolicy.Neighbourhood.MISSING);
        }

        Fixture(boolean injectRuntime, boolean sloped, boolean protectedColumns, boolean incompleteCoverage,
            int naturalBaseY, int platformY, TerrainSlopePolicy.Neighbourhood neighbourhood) throws Exception {
            this.sloped = sloped;
            this.protectedColumns = protectedColumns;
            this.naturalBaseY = naturalBaseY;
            this.platformY = platformY;
            generator = new CubeNetChunkGenerator(new FixedBiomeSource(plains), 1.0, SEA_LEVEL, MIN_Y, HEIGHT,
                (point, resolution) -> {
                    var cell = model.blockForGeo(point);
                    return new SphereChunkSampler.SurfaceData(naturalY((int)cell.blockX()) - SEA_LEVEL, 30).withNeighbourhood(neighbourhood);
                });
            assertEquals(1.0, generator.worldScale());
            var origin = layout.toPlanar(new CubeNetLayout.FacePoint(CubeNetLayout.Face.POS_Z, u0 + .5, v0 + .5));
            originX = Math.floorDiv((int)Math.floor(origin.x()), 16) * 16;
            originZ = Math.floorDiv((int)Math.floor(origin.z()), 16) * 16;
            TellusOsmSiteSource source = source(incompleteCoverage);
            runtime = new CubeNetSiteRuntime(source, model, layout, 1.0, 0, SitePlan.Settings.defaults(),
                (face, fullFeatures, coverageBounds) -> {
                    inputPreparations.incrementAndGet();
                    assertEquals(CubeNetLayout.Face.POS_Z, face);
                    assertEquals(1, fullFeatures.size());
                    assertFalse(coverageBounds.isEmpty());
                    return new CubeNetSiteRuntime.Inputs(
                        (u, v) -> new SitePlan.Sample(naturalY((int)Math.floor(u)), false, true),
                        (u, v) -> protectedRelative(u - u0, v - v0),
                        List.of(new SitePlan.Anchor(u0 + 12, v0 + 12, this.platformY)));
                });
            if (injectRuntime) generator.setSiteRuntimeForTesting(runtime);
            for (int cz = 0; cz < 2; cz++) for (int cx = 0; cx < 4; cx++) {
                int index = cz * 4 + cx;
                var pos = new ChunkPos(Math.floorDiv(originX, 16) + cx, Math.floorDiv(originZ, 16) + cz);
                chunks[index] = new GuardedProtoChunk(pos, this);
                chunks[index].setPersistedStatus(ChunkStatus.BIOMES);
                var address = generator.address(pos).orElseThrow();
                assertEquals(CubeNetLayout.Face.POS_Z.index(), address.face());
            }
        }

        int naturalY(int u) {
            return this.naturalBaseY + (sloped ? Math.floorDiv(u - u0, 16) : 0);
        }

        boolean protectedRelative(int x, int z) {
            return protectedColumns && x >= 4 && x < 9 && z >= 3 && z < 8;
        }

        void generate(boolean reversed, boolean details) {
            for (int i = 0; i < chunks.length; i++) {
                GuardedProtoChunk chunk = chunks[reversed ? chunks.length - i - 1 : i];
                assertSame(chunk, generator.fillFromNoise(Runnable::run, null, null, null, chunk).join());
            }
            if (details) details(reversed);
        }

        void details(boolean reversed) {
            writingDetails = true;
            try {
                for (int i = 0; i < chunks.length; i++) generator.placeCubeNetSiteDetails(chunks[reversed ? chunks.length - i - 1 : i]);
            } finally {
                writingDetails = false;
            }
        }

        GuardedProtoChunk chunkAt(int x, int z) { return chunks[Math.floorDiv(z, 16) * 4 + Math.floorDiv(x, 16)]; }
        BlockPos position(int x, int y, int z) { return new BlockPos(originX + x, y, originZ + z); }
        BlockState at(int x, int y, int z) { return chunkAt(x, z).getBlockState(position(x, y, z)); }

        int count(BlockState state, int y) {
            int count = 0;
            for (int z = 0; z < DEPTH; z++) for (int x = 0; x < WIDTH; x++) if (at(x, y, z).equals(state)) count++;
            return count;
        }

        TellusOsmSiteSource source(boolean incomplete) throws Exception {
            Path dir = sourceDirectory.resolve("fixture-" + fixtureOrdinal++);
            Files.createDirectories(dir);
            List<List<Double>> ring = new ArrayList<>();
            for (double[] corner : new double[][]{{-.25, -.25}, {63.75, -.25}, {63.75, 31.75}, {-.25, 31.75}, {-.25, -.25}}) {
                var geo = model.exactSurfacePoint(CubeNetLayout.Face.POS_Z.index(), u0 + corner[0], v0 + corner[1]);
                ring.add(List.of(geo.longitude(), geo.latitude()));
            }
            Map<String, Object> feature = Map.of("type", "Feature", "id", "unlisted-native-tennis",
                "properties", Map.of("source_tags", Map.of("leisure", "pitch", "sport", "tennis", "surface", "clay", "quantity", "1")),
                "geometry", Map.of("type", "Polygon", "coordinates", List.of(ring)));
            byte[] payload = new Gson().toJson(Map.of("type", "FeatureCollection", "features", List.of(feature)))
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            Files.write(dir.resolve("sites.geojson"), payload);
            List<Double> coverage = coverage(incomplete ? 0 : -512, incomplete ? 0 : -512,
                incomplete ? WIDTH : WIDTH + 512, incomplete ? DEPTH : DEPTH + 512);
            var pack = Map.of("id", "native-site-package", "path", "sites.geojson", "status", "available", "complete", true,
                "coverage", coverage, "sha256", HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload)));
            Files.writeString(dir.resolve("manifest.json"), new Gson().toJson(Map.of("schemaVersion", 1, "packages", List.of(pack))));
            return TellusOsmSiteSource.load(dir.resolve("manifest.json"));
        }

        List<Double> coverage(int minU, int minV, int maxU, int maxV) {
            double south = Double.POSITIVE_INFINITY, west = south;
            double north = Double.NEGATIVE_INFINITY, east = north;
            for (int du : new int[]{minU, maxU}) for (int dv : new int[]{minV, maxV}) {
                var geo = model.exactSurfacePoint(CubeNetLayout.Face.POS_Z.index(), u0 + du, v0 + dv);
                south = Math.min(south, geo.latitude()); north = Math.max(north, geo.latitude());
                west = Math.min(west, geo.longitude()); east = Math.max(east, geo.longitude());
            }
            return List.of(south, west, north, east);
        }
    }

    /** Detect wrong-chunk writes instead of allowing ProtoChunk's coordinate masking. */
    private static final class GuardedProtoChunk extends ProtoChunk {
        private final Fixture fixture;
        GuardedProtoChunk(ChunkPos position, Fixture fixture) {
            super(position, UpgradeData.EMPTY, LevelHeightAccessor.create(MIN_Y, HEIGHT), registry, null);
            this.fixture = fixture;
        }

        @Override
        public BlockState setBlockState(BlockPos position, BlockState state, boolean moved) {
            assertEquals(getPos().x, Math.floorDiv(position.getX(), 16), "writer crossed native chunk X ownership");
            assertEquals(getPos().z, Math.floorDiv(position.getZ(), 16), "writer crossed native chunk Z ownership");
            if (fixture != null) {
                if (fixture.observeBadlandsWrites && isBadlandsBandState(state)) fixture.observedBadlandsWrites.incrementAndGet();
                if (fixture.writingDetails) {
                    fixture.detailWrites.incrementAndGet();
                    if (fixture.protectedRelative(position.getX() - fixture.originX, position.getZ() - fixture.originZ)) {
                        fixture.protectedDetailWrites.incrementAndGet();
                        assertFalse(fixture.forbidProtectedDetailWrites, "site details attempted to write a protected native column");
                    }
                }
            }
            return super.setBlockState(position, state, moved);
        }
    }
}
