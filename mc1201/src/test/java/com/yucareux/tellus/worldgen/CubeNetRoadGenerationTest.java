package com.yucareux.tellus.worldgen;

import com.google.gson.Gson;
import com.yucareux.tellus.world.data.osm.RoadClass;
import com.yucareux.tellus.world.data.osm.RoadFeature;
import com.yucareux.tellus.world.data.osm.RoadMode;
import com.yucareux.tellus.world.data.osm.TellusOsmRoadSource;
import com.yucareux.tellus.worldgen.global.CubeNetFeatureRasterizer;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.CubeNetRoadUnavailableException;
import com.yucareux.tellus.worldgen.global.SphereChunkSampler;
import com.yucareux.tellus.worldgen.global.SphereSingularityPolicy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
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
import net.minecraft.world.level.chunk.ChunkStatus;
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
 * Synthetic geographic inputs, real mc1201 ProtoChunk cells and the generator's
 * production road writer. No server, world save, cache or live client is used.
 * The injected native entry shares the private core called by placeCubeNetFeatures;
 * a separate test also enters placeCubeNetRoads with the ordinary terrain sampler.
 * This is block-placement regression evidence, not real-GIS or FULL-save acceptance.
 */
@Timeout(30)
class CubeNetRoadGenerationTest {
    private static final int MIN_Y = 0;
    private static final int MAX_Y = 160;
    private static final int TERRAIN_Y = 80;
    private static final int BASE_DECK = TERRAIN_Y + 1;
    private static final int WIDTH = 32;
    private static final int DEPTH = 16;
    private static final String MARKER = "CUBE_NET_ROAD_NATIVE_V1 ";
    private static final String[] PROPERTIES = {"tellus.gameDir", "tellus.configDir", "tellus.overture.release"};
    private static final String[] PREVIOUS = new String[PROPERTIES.length];
    private static final Map<String, Object> SCENES = new LinkedHashMap<>();
    @TempDir static Path gameDir;
    private static Registry<Biome> registry;
    private static Holder<Biome> plains;

    @BeforeAll
    static void bootstrap() {
        for (int i = 0; i < PROPERTIES.length; i++) PREVIOUS[i] = System.getProperty(PROPERTIES[i]);
        System.setProperty(PROPERTIES[0], gameDir.toString());
        System.setProperty(PROPERTIES[1], gameDir.resolve("config").toString());
        System.setProperty(PROPERTIES[2], "2026-06-17.0");
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var mapped = new MappedRegistry<Biome>(Registries.BIOME, com.mojang.serialization.Lifecycle.stable());
        plains = mapped.register(Biomes.PLAINS,
            VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS).value(),
            com.mojang.serialization.Lifecycle.stable());
        registry = mapped.freeze();
    }

    @AfterAll
    static void exportAndRestore() throws Exception {
        try {
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("schemaVersion", 1);
            report.put("evidence", "mc1201-native-protochunk-blockstates");
            report.put("scope", "synthetic road inputs through the production generator road core; not a world save or real GIS");
            report.put("terrainY", TERRAIN_Y);
            report.put("minY", MIN_Y);
            report.put("maxYExclusive", MAX_Y);
            report.put("width", WIDTH);
            report.put("depth", DEPTH);
            report.put("scenes", SCENES);
            String json = new Gson().toJson(report);
            System.out.println(MARKER + json);
            String directory = System.getProperty("tellus.roadFix.validationOutput");
            if (directory != null && !directory.isBlank()) {
                Path output = Path.of(directory).toAbsolutePath().normalize();
                Path protectedWorld = Path.of("/home/void0312/Workshop/output/tellus-wangjiang-regen-20261112/saves");
                if (output.startsWith(protectedWorld)) throw new IllegalArgumentException("validation output overlaps protected saves");
                Files.createDirectories(output);
                // A fresh report is required; retain earlier evidence rather than silently overwriting it.
                Files.writeString(output.resolve("cube-net-roads-native.json"), json + "\n", StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE_NEW);
            }
        } finally {
            for (int i = 0; i < PROPERTIES.length; i++) {
                if (PREVIOUS[i] == null) System.clearProperty(PROPERTIES[i]);
                else System.setProperty(PROPERTIES[i], PREVIOUS[i]);
            }
        }
    }

    @Test
    void groundAndTwoOverpassesKeepAllDecksMarkingsAndUnobstructedLowerClearance() {
        Fixture f = new Fixture();
        f.draw(f.crossing(), false, false);
        assertCrossing(f);
        f.capture("crossing-forward", "drawCubeNetRoads");
    }

    @Test
    void reversingRoadInputAndAdjacentChunkGenerationLeavesEveryNativeCellEqual() {
        Fixture forward = new Fixture();
        Fixture reversedRoads = new Fixture();
        Fixture reversedChunks = new Fixture();
        Fixture reversedBoth = new Fixture();
        forward.draw(forward.crossing(), false, false);
        reversedRoads.draw(reversedRoads.crossing(), true, false);
        reversedChunks.draw(reversedChunks.crossing(), false, true);
        reversedBoth.draw(reversedBoth.crossing(), true, true);
        assertNativeEqual(forward, reversedRoads);
        assertNativeEqual(forward, reversedChunks);
        assertNativeEqual(forward, reversedBoth);
        assertCrossing(reversedBoth);
        forward.capture("order-reference", "drawCubeNetRoads");
        reversedRoads.capture("order-reversed-roads", "drawCubeNetRoads");
        reversedChunks.capture("order-reversed-chunks", "drawCubeNetRoads");
        reversedBoth.capture("order-reversed-both", "drawCubeNetRoads");
    }

    @Test
    void coldNeighborMissLeavesEveryNativeCellUntouchedAndReadyRetryMatchesCompleteReference() {
        Fixture pristine = new Fixture();
        Fixture retry = new Fixture();
        Fixture reference = new Fixture();
        List<RoadFeature> roads = retry.crossing();
        assertEquals(RoadMode.NORMAL, roads.get(0).mode(), "exercise a planned NORMAL before the first bridge fails");
        retry.capture("cold-before", "drawCubeNetRoads");
        AtomicInteger misses = new AtomicInteger();
        for (ProtoChunk chunk : retry.chunks) {
            assertThrows(CubeNetRoadUnavailableException.class, () -> retry.generator.drawCubeNetRoads(chunk, roads,
                (face, x, z) -> TERRAIN_Y, (latitude, longitude) -> {
                    misses.incrementAndGet();
                    return CubeNetChunkGenerator.requireCubeNetRoadNeighbors(
                        new TellusOsmRoadSource.RoadQueryResult(List.of(), true));
                }));
            // Both complete native chunks, including stone/air and the preceding NORMAL,
            // must remain pristine after each failed native draw. A throws-only check
            // would miss accidental partial writes before the bridge endpoint query.
            assertNativeEqual(pristine, retry);
        }
        assertEquals(2, misses.get(), "each chunk must reach the same production neighbor guard");
        retry.capture("cold-miss-unchanged", "drawCubeNetRoads");

        AtomicInteger readyQueries = new AtomicInteger();
        for (int index = retry.chunks.length - 1; index >= 0; index--) {
            retry.generator.drawCubeNetRoads(retry.chunks[index], roads,
                (face, x, z) -> TERRAIN_Y, (latitude, longitude) -> {
                    readyQueries.incrementAndGet();
                    return CubeNetChunkGenerator.requireCubeNetRoadNeighbors(
                        new TellusOsmRoadSource.RoadQueryResult(roads, false));
                });
        }
        assertTrue(readyQueries.get() >= 4, "retry must actually resolve both bridge endpoints from ready fixture neighbors");
        reference.draw(reference.crossing(), false, false);
        assertNativeEqual(reference, retry);
        assertCrossing(retry);
        retry.capture("cold-ready-retry", "drawCubeNetRoads");
        reference.capture("cold-ready-reference", "drawCubeNetRoads");
    }

    @Test
    void rootRoadAndAreaCoverageMissesLeaveNativeChunksUntouchedAndCompleteRootsDrawCorrectly() {
        Fixture pristine = new Fixture();
        Fixture actual = new Fixture();
        Fixture reference = new Fixture();
        List<RoadFeature> roads = actual.crossing();
        var emptyRoads = new TellusOsmRoadSource.RoadQueryResult(List.of(), false);
        var completeRoads = new TellusOsmRoadSource.RoadQueryResult(roads, false);
        var completeAreas = new TellusOsmRoadSource.RoadAreaQueryResult(List.of(), false);
        var roadRoots = List.of(
            new TellusOsmRoadSource.RoadQueryResult(List.of(), true),
            new TellusOsmRoadSource.RoadQueryResult(roads, true),
            completeRoads);
        var areaRoots = List.of(completeAreas, completeAreas,
            new TellusOsmRoadSource.RoadAreaQueryResult(List.of(), true));
        AtomicInteger nativeDraws = new AtomicInteger();
        for (int scenario = 0; scenario < roadRoots.size(); scenario++) {
            var rootRoads = roadRoots.get(scenario);
            var rootAreas = areaRoots.get(scenario);
            for (ProtoChunk chunk : actual.chunks) {
                assertThrows(CubeNetRoadUnavailableException.class, () -> {
                    CubeNetChunkGenerator.requireCubeNetRoadCoverage(rootRoads, rootAreas);
                    nativeDraws.incrementAndGet();
                    actual.generator.drawCubeNetRoads(chunk, rootRoads.features(),
                        (face, x, z) -> TERRAIN_Y, (latitude, longitude) -> roads);
                });
                assertNativeEqual(pristine, actual);
            }
        }
        assertEquals(0, nativeDraws.get(), "incomplete root queries must fail before native road drawing");

        // Complete empty roots mean genuinely no roads, rather than unavailable data.
        assertDoesNotThrow(() -> CubeNetChunkGenerator.requireCubeNetRoadCoverage(emptyRoads, completeAreas));
        for (ProtoChunk chunk : actual.chunks) {
            actual.generator.drawCubeNetRoads(chunk, emptyRoads.features(),
                (face, x, z) -> TERRAIN_Y, (latitude, longitude) -> List.of());
        }
        assertNativeEqual(pristine, actual);

        for (int index = actual.chunks.length - 1; index >= 0; index--) {
            CubeNetChunkGenerator.requireCubeNetRoadCoverage(completeRoads, completeAreas);
            actual.generator.drawCubeNetRoads(actual.chunks[index], completeRoads.features(),
                (face, x, z) -> TERRAIN_Y, (latitude, longitude) -> roads);
        }
        reference.draw(reference.crossing(), false, false);
        assertNativeEqual(reference, actual);
        assertCrossing(actual);
    }

    @Test
    void sourceOnlyRoadSamplingCanReadExcludedCapWithoutAdmittingTerrainMaterialization() {
        Fixture f = new Fixture();
        var policy = new SphereSingularityPolicy(f.generator.model(), SphereSingularityPolicy.DEFAULT_CONFIG);
        var planar = f.generator.adapter().layout().toPlanar(
            new CubeNetLayout.FacePoint(CubeNetLayout.Face.POS_X, 0.5, 0.5));
        ChunkPos position = new ChunkPos(Math.floorDiv((int)Math.floor(planar.x()), 16),
            Math.floorDiv((int)Math.floor(planar.z()), 16));
        var cap = f.generator.address(position).orElseThrow();
        assertEquals(SphereSingularityPolicy.Status.EXCLUDED, policy.status(cap),
            "the source-only fixture must really lie inside an excluded cap chunk");
        assertFalse(policy.admitsTerrainMaterialization(cap));
        assertThrows(IllegalStateException.class, () -> policy.requireTerrainMaterialization(cap));

        var cache = new HashMap<CubeNetFeatureRasterizer.FaceCell, SphereChunkSampler.SurfaceData>();
        var surface = assertDoesNotThrow(() -> f.generator.roadSurfaceAtFace(0, 0.5, 0.5, cache));
        assertNotNull(surface);
        assertTrue(surface.elevationAvailable());
        assertEquals(16.0, surface.elevationMeters(), "source elevation is raw metres; sea64 makes the native surface Y80");
        assertSame(surface, f.generator.roadSurfaceAtFace(0, 0.5, 0.5, cache), "same source column should reuse its cache entry");
        assertNotNull(f.generator.roadSurfaceAtFace(1, 0.5, 0.5, cache));
        assertEquals(2, cache.size(), "matching x/z on different faces must not alias a source cache entry");
        // Source reads never confer permission to materialize the excluded cap.
        assertThrows(IllegalStateException.class, () -> policy.requireTerrainMaterialization(cap));
    }

    @Test
    void actualProductionRoadEntryIgnoresAnExistingNativeBuildingHeightmap() {
        Fixture clean = new Fixture();
        Fixture building = new Fixture();
        // This column really changes the native chunk heightmap, not a mocked return value.
        for (int y = BASE_DECK + 1; y <= 115; y++) building.set(8, y, 8, Blocks.GOLD_BLOCK.defaultBlockState());
        assertEquals(115, building.chunks[0].getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, 8, 8));
        RoadFeature normal = clean.road(100, RoadMode.NORMAL, 0, "asphalt", -128, 8, 128, 8);
        RoadFeature other = building.road(100, RoadMode.NORMAL, 0, "asphalt", -128, 8, 128, 8);
        // NORMAL does not query endpoint neighbours. null is deliberate: native placement
        // must not need WorldGenLevel.getHeight or any live-world object.
        for (ProtoChunk chunk : clean.chunks) clean.generator.placeCubeNetRoads(null, chunk, List.of(normal));
        for (ProtoChunk chunk : building.chunks) building.generator.placeCubeNetRoads(null, chunk, List.of(other));
        for (int z = 0; z < DEPTH; z++) for (int x = 0; x < WIDTH; x++) {
            assertEquals(clean.at(x, BASE_DECK, z), building.at(x, BASE_DECK, z), "native building moved the road at " + x + "," + z);
        }
        assertTrue(isPavement(building.at(8, BASE_DECK, 8), Blocks.GRAY_CONCRETE.defaultBlockState()));
        assertTrue(building.at(8, 115, 8).is(Blocks.GOLD_BLOCK), "unrelated building blocks must remain");
        clean.capture("production-clean", "placeCubeNetRoads");
        building.capture("production-building", "placeCubeNetRoads");
    }

    @Test
    void aShortBridgeAndNormalApproachesHaveNoAbruptDrop() {
        Fixture f = new Fixture();
        List<RoadFeature> roads = List.of(
            f.road(200, RoadMode.NORMAL, 0, "asphalt", -128, 8, 12, 8),
            f.road(201, RoadMode.BRIDGE, 1, "asphalt", 12, 8, 20, 8),
            f.road(202, RoadMode.NORMAL, 0, "asphalt", 20, 8, 128, 8));
        f.draw(roads, false, false);
        int[] route = assertContinuousRoute(f, 2, 29);
        assertEquals(BASE_DECK, route[12 - 2]);
        assertEquals(BASE_DECK, route[20 - 2]);
        for (int y : route) assertTrue(y >= BASE_DECK && y <= BASE_DECK + 1, "8m bridge cannot fit a six-block jump");
        f.capture("short-bridge", "drawCubeNetRoads");
    }

    @Test
    void adjacentBridgeFeaturesRetainDeckAcrossBothSharedEndpoints() {
        Fixture f = new Fixture();
        List<RoadFeature> roads = List.of(
            f.road(300, RoadMode.BRIDGE, 1, "asphalt", -128, 8, 12, 8),
            f.road(301, RoadMode.BRIDGE, 1, "asphalt", 12, 8, 20, 8),
            f.road(302, RoadMode.BRIDGE, 1, "asphalt", 20, 8, 128, 8));
        f.draw(roads, false, true);
        int[] route = assertContinuousRoute(f, 2, 29);
        for (int y : route) assertEquals(BASE_DECK + 6, y, "connected bridge pieces must not return to terrain");
        f.capture("bridge-chain", "drawCubeNetRoads");
    }

    @Test
    void normalToLongBridgeApproachRisesGraduallyAcrossAChunkBoundary() {
        Fixture f = new Fixture();
        f.draw(List.of(
            f.road(400, RoadMode.NORMAL, 0, "asphalt", -128, 8, 4, 8),
            f.road(401, RoadMode.BRIDGE, 1, "asphalt", 4, 8, 132, 8)), false, false);
        int[] route = assertContinuousRoute(f, 2, 29);
        assertEquals(BASE_DECK, route[4 - 2]);
        assertTrue(route[route.length - 1] > BASE_DECK, "the real native approach must actually rise");
        for (int i = 1; i < route.length; i++) assertTrue(route[i] >= route[i - 1], "flat-terrain bridge approach reversed slope");
        f.capture("normal-bridge-approach", "drawCubeNetRoads");
    }

    @Test
    void tunnelEntryDescendsGraduallyAndTheInteriorIsExcavatedWithARoof() {
        Fixture entry = new Fixture();
        entry.draw(List.of(
            entry.road(500, RoadMode.NORMAL, 0, "asphalt", -128, 8, 4, 8),
            entry.road(501, RoadMode.TUNNEL, 0, "asphalt", 4, 8, 132, 8)), false, false);
        int[] route = assertContinuousRoute(entry, 2, 29);
        assertEquals(BASE_DECK, route[4 - 2]);
        assertTrue(route[route.length - 1] < BASE_DECK, "the tunnel portal must actually descend");
        for (int i = 1; i < route.length; i++) assertTrue(route[i] <= route[i - 1], "flat-terrain tunnel approach reversed slope");
        for (int x = 6; x <= 29; x++) for (int dy = 1; dy <= 5; dy++) {
            assertTrue(entry.at(x, roadY(entry, x, 8) + dy, 8).isAir(), "blocked native tunnel portal");
        }
        Fixture inside = new Fixture();
        inside.draw(List.of(inside.road(510, RoadMode.TUNNEL, 0, "asphalt", -128, 8, 128, 8)), false, false);
        assertEquals(BASE_DECK - 8, roadY(inside, 16, 8));
        for (int dy = 1; dy <= 6; dy++) assertTrue(inside.at(16, BASE_DECK - 8 + dy, 8).isAir());
        assertTrue(inside.at(16, TERRAIN_Y, 8).is(Blocks.STONE), "deep tunnel must retain its actual terrain roof");
        entry.capture("tunnel-entry", "drawCubeNetRoads");
        inside.capture("tunnel-interior", "drawCubeNetRoads");
    }

    private static void assertCrossing(Fixture f) {
        int[] heights = {BASE_DECK, BASE_DECK + 6, BASE_DECK + 12};
        BlockState[] pavement = {Blocks.GRAY_CONCRETE.defaultBlockState(), Blocks.LIGHT_GRAY_CONCRETE.defaultBlockState(), Blocks.OAK_PLANKS.defaultBlockState()};
        for (int i = 0; i < heights.length; i++) {
            assertTrue(isPavement(f.at(16, heights[i], 8), pavement[i]), "missing native deck at Y=" + heights[i]);
            if (i < 2) for (int dy = 1; dy <= 5; dy++) assertTrue(f.at(16, heights[i] + dy, 8).isAir(), "pillar blocks lower road headroom");
            int markings = 0;
            for (int z = 0; z < DEPTH; z++) for (int x = 0; x < WIDTH; x++) {
                if (!f.at(x, heights[i], z).is(Blocks.WHITE_CONCRETE)) continue;
                markings++;
                boolean adjacent = false;
                for (int[] delta : new int[][]{{-1, 0}, {1, 0}, {0, -1}, {0, 1}}) {
                    int nx = x + delta[0], nz = z + delta[1];
                    if (nx >= 0 && nx < WIDTH && nz >= 0 && nz < DEPTH && isPavement(f.at(nx, heights[i], nz), pavement[i])) adjacent = true;
                }
                assertTrue(adjacent, "marking has no same-height deck neighbour");
            }
            assertTrue(markings > 0, "fixture must actually contain markings on each road level");
        }
        int supports = 0;
        for (int z = 0; z < DEPTH; z++) for (int x = 0; x < WIDTH; x++) for (int y = BASE_DECK; y < BASE_DECK + 12; y++) {
            if (f.at(x, y, z).is(Blocks.QUARTZ_PILLAR)) supports++;
            if (f.at(x, y, z).is(Blocks.WHITE_CONCRETE)) assertTrue(Set.of(81, 87, 93).contains(y), "orphan marking at wrong Y");
        }
        assertTrue(supports > 0, "fixture must exercise real bridge supports away from lower roads");
        assertFalse(f.at(16, BASE_DECK + 1, 8).is(Blocks.QUARTZ_PILLAR));
        assertFalse(f.at(16, BASE_DECK + 7, 8).is(Blocks.QUARTZ_PILLAR));
    }

    private static boolean isPavement(BlockState state, BlockState pavement) {
        return state.equals(pavement) || state.is(Blocks.WHITE_CONCRETE);
    }

    private static int roadY(Fixture f, int x, int z) {
        int found = Integer.MIN_VALUE;
        for (int y = MIN_Y; y < MAX_Y; y++) if (isPavement(f.at(x, y, z), Blocks.GRAY_CONCRETE.defaultBlockState())) {
            assertEquals(Integer.MIN_VALUE, found, "one route must have exactly one pavement per column");
            found = y;
        }
        assertNotEquals(Integer.MIN_VALUE, found, "missing native road at " + x + "," + z);
        return found;
    }

    private static int[] assertContinuousRoute(Fixture f, int firstX, int lastX) {
        int[] result = new int[lastX - firstX + 1];
        for (int x = firstX; x <= lastX; x++) {
            result[x - firstX] = roadY(f, x, 8);
            if (x > firstX) assertTrue(Math.abs(result[x - firstX] - result[x - firstX - 1]) <= 1, "native deck jumps at x=" + x);
        }
        return result;
    }

    private static void assertNativeEqual(Fixture expected, Fixture actual) {
        for (int z = 0; z < DEPTH; z++) for (int x = 0; x < WIDTH; x++) for (int y = MIN_Y; y < MAX_Y; y++) {
            assertEquals(expected.at(x, y, z), actual.at(x, y, z), "native cell differs at " + x + "," + y + "," + z);
        }
    }

    private static final class Fixture {
        final CubeNetChunkGenerator generator = new CubeNetChunkGenerator(new FixedBiomeSource(plains), 1.0, 64, MIN_Y, MAX_Y - MIN_Y,
            (point, resolution) -> new SphereChunkSampler.SurfaceData(TERRAIN_Y - 64.0, 30));
        final int originX;
        final int originZ;
        final ProtoChunk[] chunks = new ProtoChunk[2];

        Fixture() {
            var layout = generator.adapter().layout();
            int center = Math.floorDiv(layout.faceSize() / 2, 16) * 16;
            var planar = layout.toPlanar(new CubeNetLayout.FacePoint(CubeNetLayout.Face.POS_Z, center + 0.5, center + 0.5));
            originX = Math.floorDiv((int)Math.floor(planar.x()), 16) * 16;
            originZ = Math.floorDiv((int)Math.floor(planar.z()), 16) * 16;
            for (int index = 0; index < chunks.length; index++) {
                ChunkPos position = new ChunkPos(Math.floorDiv(originX, 16) + index, Math.floorDiv(originZ, 16));
                chunks[index] = new ProtoChunk(position, UpgradeData.EMPTY, LevelHeightAccessor.create(MIN_Y, MAX_Y - MIN_Y), registry, null);
                chunks[index].setStatus(ChunkStatus.BIOMES);
                assertTrue(generator.address(position).isPresent(), "fixture must stay inside an admitted canonical face");
            }
            for (int z = 0; z < DEPTH; z++) for (int x = 0; x < WIDTH; x++) for (int y = MIN_Y; y <= TERRAIN_Y; y++) set(x, y, z, Blocks.STONE.defaultBlockState());
        }

        RoadFeature road(long id, RoadMode mode, int level, String surface, int x1, int z1, int x2, int z2) {
            var a = geo(x1, z1);
            var b = geo(x2, z2);
            return new RoadFeature(id, RoadClass.MAIN, mode, level, "primary", surface, "", 7.0, 2, true,
                new double[]{a.longitude(), b.longitude()}, new double[]{a.latitude(), b.latitude()});
        }

        private com.yucareux.tellus.worldgen.global.SphereWorldModel.GeoPoint geo(int x, int z) {
            var face = generator.adapter().layout().fromPlanar(new CubeNetLayout.PlanarPoint(originX + x + 0.5, originZ + z + 0.5));
            return generator.model().exactSurfacePoint(face.face().index(), face.u(), face.v());
        }

        List<RoadFeature> crossing() {
            return List.of(
                road(10, RoadMode.NORMAL, 0, "asphalt", -128, 8, 128, 8),
                // A same-XYZ conflicting surface also exercises stable arbitration.
                road(11, RoadMode.NORMAL, 0, "concrete", -128, 8, 128, 8),
                road(20, RoadMode.BRIDGE, 1, "concrete", -128, 8, 128, 8),
                road(30, RoadMode.BRIDGE, 2, "wood", 16, -128, 16, 128));
        }

        void draw(List<RoadFeature> source, boolean reverseRoads, boolean reverseChunks) {
            List<RoadFeature> roads = new ArrayList<>(source);
            if (reverseRoads) Collections.reverse(roads);
            for (int ordinal = 0; ordinal < chunks.length; ordinal++) {
                ProtoChunk chunk = chunks[reverseChunks ? chunks.length - ordinal - 1 : ordinal];
                generator.drawCubeNetRoads(chunk, roads, (face, x, z) -> TERRAIN_Y, (latitude, longitude) -> roads);
            }
        }

        BlockState at(int x, int y, int z) {
            return chunks[Math.floorDiv(x, 16)].getBlockState(new BlockPos(originX + x, y, originZ + z));
        }

        void set(int x, int y, int z, BlockState state) {
            chunks[Math.floorDiv(x, 16)].setBlockState(new BlockPos(originX + x, y, originZ + z), state, false);
        }

        void capture(String name, String entry) {
            List<Object> columns = new ArrayList<>();
            for (int z = 0; z < DEPTH; z++) for (int x = 0; x < WIDTH; x++) {
                List<Object> runs = new ArrayList<>();
                int start = MIN_Y;
                String state = blockId(at(x, start, z));
                for (int y = MIN_Y + 1; y <= MAX_Y; y++) {
                    String next = y == MAX_Y ? null : blockId(at(x, y, z));
                    if (!state.equals(next)) {
                        runs.add(List.of(start, y, state));
                        start = y;
                        state = next;
                    }
                }
                columns.add(Map.of("x", x, "z", z, "runs", runs));
            }
            SCENES.put(name, Map.of("entry", "CubeNetChunkGenerator." + entry, "originX", originX, "originZ", originZ,
                "chunks", List.of(List.of(chunks[0].getPos().x, chunks[0].getPos().z), List.of(chunks[1].getPos().x, chunks[1].getPos().z)), "columns", columns));
        }
    }

    private static String blockId(BlockState state) {
        // All fixture blocks have default states. Preserve actual native registry identities.
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }
}
