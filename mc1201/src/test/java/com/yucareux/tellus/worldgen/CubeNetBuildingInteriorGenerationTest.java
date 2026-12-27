package com.yucareux.tellus.worldgen;

import com.yucareux.tellus.world.data.osm.*;
import com.yucareux.tellus.worldgen.building.*;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereChunkSampler;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import com.google.gson.GsonBuilder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.nbt.StringTag;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.levelgen.Heightmap;
import java.util.*;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

/** Synthetic source geometry, production planner/renderer, real native chunk states.
 * Ordinary execution is in memory and does not write a world or start a server.
 */
@Timeout(120)
class CubeNetBuildingInteriorGenerationTest {
    private static final int WIDTH = 64;
    private static final long SEED = -1019275894061980632L;
    private static final String[] PROPERTIES = {"tellus.gameDir", "tellus.configDir", "tellus.overture.release"};
    private static final String[] PREVIOUS = new String[3];
    private static Registry<Biome> biomes;
    private static Holder<Biome> plains;
    private static final Map<String, Object> REPORTS = new LinkedHashMap<>();
    private static final Path OUTPUT_ROOT = Path.of("/home/void0312/Workshop/output/tellus-interiors-fix-20261115/native");
    private static final Path TEMPLATE = Path.of("/home/void0312/Workshop/output/tellus-gps-20261114/validation/game/saves/GPS-Smoke");
    @TempDir static Path temporary;

    @BeforeAll static void bootstrap() {
        for (int i = 0; i < 3; i++) PREVIOUS[i] = System.getProperty(PROPERTIES[i]);
        System.setProperty(PROPERTIES[0], temporary.toString());
        System.setProperty(PROPERTIES[1], temporary.resolve("config").toString());
        System.setProperty(PROPERTIES[2], "2026-06-17.0");
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var registry = new MappedRegistry<Biome>(Registries.BIOME, com.mojang.serialization.Lifecycle.stable());
        plains = registry.register(Biomes.PLAINS,
            VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS).value(),
            com.mojang.serialization.Lifecycle.stable());
        biomes = registry.freeze();
    }

    @AfterAll static void restoreProperties() {
        for (int i = 0; i < 3; i++) {
            if (PREVIOUS[i] == null) System.clearProperty(PROPERTIES[i]);
            else System.setProperty(PROPERTIES[i], PREVIOUS[i]);
        }
    }

    @Test void actualDoorHalvesAndStairDirectionsUseTheNativeBasisOnEveryFace() {
        for (var face : CubeNetLayout.Face.values()) {
            Fixture f = new Fixture(face, null);
            var house = f.house(101, 16.25, 18.25, 44.25, 42.25);
            var roads = List.of(f.road(1, 2.25, 8.25, 61.25, 8.25));
            f.draw(List.of(house), roads, false);
            var plan = f.plan(house, roads, List.of(house));
            assertBuildingStates(f, plan);
            REPORTS.put("house-" + face.name(), walkablePaths(f, plan));
        }
    }

    @Test void reverseChunkAndFeatureOrderPreservesEveryNativeVoxel() {
        for (var face : List.of(CubeNetLayout.Face.POS_Z, CubeNetLayout.Face.POS_X)) {
            Fixture a = new Fixture(face, null), b = new Fixture(face, null);
            var buildings = List.of(a.house(201, 4.25, 18.25, 28.25, 42.25), a.house(202, 36.25, 18.25, 60.25, 42.25));
            var roads = List.of(a.road(2, 1.25, 8.25, 62.25, 8.25));
            a.draw(buildings, roads, false);
            var reversed = new ArrayList<>(buildings);
            Collections.reverse(reversed);
            b.draw(reversed, roads, true);
            for (var pos : a.chunks.keySet()) for (int y = 0; y < a.height; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                var p = new BlockPos(pos.getMinBlockX() + x, y, pos.getMinBlockZ() + z);
                assertEquals(a.at(p), b.at(p), "native order mismatch " + p);
            }
        }
    }

    @Test void courtyardLeavesItsActualHoleEmptyAboveTheGround() {
        Fixture f = new Fixture(CubeNetLayout.Face.POS_X, null);
        var building = f.building(301,
            new double[]{12.25,14.25,52.25,14.25,52.25,50.25,12.25,50.25,12.25,14.25},
            new double[]{26.25,26.25,26.25,38.25,38.25,38.25,38.25,26.25,26.25,26.25});
        var roads = List.of(f.road(3, 2.25, 5.25, 61.25, 5.25));
        f.draw(List.of(building), roads, true);
        var plan = f.plan(building, roads, List.of(building));
        assertBuildingStates(f, plan);
        REPORTS.put("courtyard", walkablePaths(f, plan));
        for (int v = f.v0 + 28; v <= f.v0 + 36; v++) for (int u = f.u0 + 28; u <= f.u0 + 36; u++) {
            assertFalse(plan.occupied(u, v));
            assertTrue(f.atFace(u, f.ground, v).is(Blocks.STONE));
            for (int y = f.ground + 1; y <= plan.blueprint().topY(); y++)
                assertTrue(f.atFace(u, y, v).isAir(), "courtyard filled at " + u + "," + y + "," + v);
        }
    }

    private static void assertBuildingStates(Fixture f, CubeNetBuildingPlan plan) {
        assertEquals(CubeNetBuildingPlan.Fallback.NONE, plan.fallback());
        var b = plan.blueprint();
        assertTrue(b.interiorsEnabled() && b.floorCount() >= 2);
        assertDoor(f, f.world(b.entranceWorldX(), b.floorY() + 1, b.entranceWorldZ()), f.direction(b.entranceFacing()));
        var floorPlan = plan.floorPlan();
        var stairs = floorPlan.stairs();
        assertNotNull(stairs);
        assertFalse(stairs.ladder());
        int stairCount = 0, doorCount = 0;
        for (int floor = 0; floor < b.floorCount(); floor++) {
            var layer = floorPlan.floor(floor);
            for (int i = 0; i < layer.doors().length; i++) if (layer.doors()[i] != null) {
                assertDoor(f, f.world(floorPlan.worldX(i), b.floorBottomY(floor) + 1, floorPlan.worldZ(i)), f.direction(layer.doors()[i]));
                doorCount++;
            }
            if (floor == b.floorCount() - 1) continue;
            for (int v = plan.bounds().minZ(); v <= plan.bounds().maxZ(); v++) for (int u = plan.bounds().minX(); u <= plan.bounds().maxX(); u++) {
                int step = stairs.step(u, v);
                if (step < 0) continue;
                var p = f.world(u, b.floorBottomY(floor) + step + 1, v);
                var state = f.at(p);
                assertInstanceOf(StairBlock.class, state.getBlock(), "missing stair " + p);
                assertEquals(f.direction(stairs.facing()), state.getValue(BlockStateProperties.HORIZONTAL_FACING));
                assertTrue(fits(f, p.above()), "native stair headroom blocked " + p);
                stairCount++;
            }
        }
        assertTrue(stairCount > 0 && doorCount > 0);
    }

    private static void assertDoor(Fixture f, BlockPos p, Direction facing) {
        var lower = f.at(p); var upper = f.at(p.above());
        assertInstanceOf(DoorBlock.class, lower.getBlock(), "missing lower door " + p);
        assertSame(lower.getBlock(), upper.getBlock(), "missing upper door " + p.above());
        assertEquals(DoubleBlockHalf.LOWER, lower.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF));
        assertEquals(DoubleBlockHalf.UPPER, upper.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF));
        assertEquals(facing, lower.getValue(BlockStateProperties.HORIZONTAL_FACING));
        assertEquals(facing, upper.getValue(BlockStateProperties.HORIZONTAL_FACING));
        assertTrue(fits(f, p), "opened native door blocks body");
    }

    private static boolean fits(Fixture f, BlockPos feet) {
        var player = new AABB(feet.getX() + 0.2, feet.getY(), feet.getZ() + 0.2, feet.getX() + 0.8, feet.getY() + 1.8, feet.getZ() + 0.8);
        for (int dy = 0; dy <= 1; dy++) {
            var p = feet.above(dy); var state = f.at(p);
            if (state.getBlock() instanceof DoorBlock) state = state.setValue(BlockStateProperties.OPEN, true);
            for (var box : state.getCollisionShape(EmptyBlockGetter.INSTANCE, p).toAabbs())
                if (box.move(p.getX(), p.getY(), p.getZ()).intersects(player)) return false;
        }
        return true;
    }

    @Test void rotatedApronPreservesDoorsAndAllActualNativeStates() {
        Fixture probe = new Fixture(CubeNetLayout.Face.POS_Z, null);
        var layout = probe.layout();
        CubeNetLayout.Seam selected = null;
        for (var source : CubeNetLayout.Face.values()) for (var side : CubeNetLayout.Side.values()) {
            var seam = layout.seam(source, side);
            if (layout.arePlanarNeighbors(source, side)) continue;
            var east = layout.localVector(seam.target(), 1, 0);
            var moved = layout.transportVector(seam.target(), seam.targetSide(), east[0], east[1]);
            var vector = layout.planarVector(source, moved[0], moved[1]);
            if ((int)vector[0] != 1 || (int)vector[1] != 0) selected = seam;
        }
        assertNotNull(selected);
        Fixture f = new Fixture(selected.target(), selected.targetSide());
        for (int v = f.v0; v < f.v0 + WIDTH; v++) for (int u = f.u0; u < f.u0 + WIDTH; u++) {
            var owner = f.world(u, 0, v);
            for (var p : f.generator.apronResolver().resolveCanonicalBlock(owner.getX() + 0.5, owner.getZ() + 0.5))
                f.addChunk(new ChunkPos(p.sourceBlockX() >> 4, p.sourceBlockZ() >> 4));
        }
        assertTrue(f.chunks.size() > 16);
        var house = f.house(401, 16.25, 18.25, 44.25, 42.25);
        var roads = List.of(f.road(4, 2.25, 8.25, 61.25, 8.25));
        f.draw(List.of(house), roads, true);
        assertBuildingStates(f, f.plan(house, roads, List.of(house)));
        int doors = 0, stairs = 0, columns = 0;
        for (int v = f.v0; v < f.v0 + WIDTH; v++) for (int u = f.u0; u < f.u0 + WIDTH; u++) {
            var owner = f.world(u, 0, v);
            for (var p : f.generator.apronResolver().resolveCanonicalBlock(owner.getX() + 0.5, owner.getZ() + 0.5)) {
                var seam = layout.seam(p.sourceFace(), p.sourceSide());
                var east = layout.localVector(f.face, 1, 0);
                var moved = layout.transportVector(f.face, seam.targetSide(), east[0], east[1]);
                var vector = layout.planarVector(p.sourceFace(), moved[0], moved[1]);
                Rotation rotation = rotation((int)vector[0], (int)vector[1]);
                for (int y = 0; y < f.height; y++) {
                    var state = f.atFace(u, y, v);
                    var target = new BlockPos(p.sourceBlockX(), y, p.sourceBlockZ());
                    assertEquals(state.rotate(rotation), f.at(target), "apron state/cell differs at " + target);
                    if (state.getBlock() instanceof DoorBlock) doors++;
                    if (state.getBlock() instanceof StairBlock) stairs++;
                }
                columns++;
            }
        }
        assertTrue(columns > 256 && doors >= 2 && stairs > 0);
        REPORTS.put("rotated-apron", Map.of("columns", columns, "doorHalves", doors, "stairs", stairs));
    }

    @Test void physicalFaceCrossingUsesExteriorFallbackAtTheExactFaceEdge() {
        Fixture f = new Fixture(CubeNetLayout.Face.POS_Z, CubeNetLayout.Side.WEST);
        double[] ring = {-12.25,18.25,12.25,18.25,12.25,42.25,-12.25,42.25,-12.25,18.25};
        double[] lons = new double[5], lats = new double[5];
        for (int i = 0; i < 5; i++) {
            double u = ring[2*i], v = f.v0 + ring[2*i+1];
            var cell = u < 0 ? f.layout().mapAcross(f.face, CubeNetLayout.Side.WEST, v, -u)
                : new CubeNetLayout.FacePoint(f.face, u, v);
            var geo = f.generator.model().exactSurfacePoint(cell.face().index(), cell.u(), cell.v());
            lons[i] = geo.longitude(); lats[i] = geo.latitude();
        }
        var building = new OsmBuildingFeature(OsmBuildingKind.FOOTPRINT, 601, "cross-face-native", false,
            new OsmBuildingMetadata("house", null, null, null, 3, null, null, null, null, null), 12, 0,
            new double[][]{lons}, new double[][]{lats});
        var plan = f.plan(building, List.of(), List.of(building));
        assertEquals(CubeNetBuildingPlan.Fallback.CROSS_FACE, plan.fallback());
        assertEquals(0, plan.blueprint().entranceWidth());
        assertDoesNotThrow(() -> f.draw(List.of(building), List.of(), true));
        int walls = 0;
        for (int v = f.v0; v < f.v0 + WIDTH; v++) for (int u = 0; u < WIDTH; u++) {
            var state = f.atFace(u, plan.blueprint().floorY() + 1, v);
            if (!state.isAir()) walls++;
            assertFalse(state.getBlock() instanceof DoorBlock, "cross-face exterior fallback gained a door");
        }
        assertTrue(walls > 16, "edge chunk must contain real exterior wall blocks");
        REPORTS.put("cross-face-edge", Map.of("fallback", plan.fallback().name(), "wallCells", walls));
    }

    @Test void overlappingGroundAndElevatedPartsPreserveExactVoxelsInBothOrdersOnCanonicalAndApron() {
        Fixture probe = new Fixture(CubeNetLayout.Face.POS_Z, null);
        var layout = probe.layout();
        CubeNetLayout.Seam selected = null;
        for (var source : CubeNetLayout.Face.values()) for (var side : CubeNetLayout.Side.values()) {
            var seam = layout.seam(source, side);
            if (layout.arePlanarNeighbors(source, side)) continue;
            var east = layout.localVector(seam.target(), 1, 0);
            var moved = layout.transportVector(seam.target(), seam.targetSide(), east[0], east[1]);
            var vector = layout.planarVector(source, moved[0], moved[1]);
            if ((int)vector[0] != 1 || (int)vector[1] != 0) selected = seam;
        }
        assertNotNull(selected);

        // Canonical face check + rotated apron check in a single seam fixture (which holds both canonical and apron chunks).
        Fixture forward = new Fixture(selected.target(), selected.targetSide());
        Fixture reversed = new Fixture(selected.target(), selected.targetSide());
        Fixture soloElevated = new Fixture(selected.target(), selected.targetSide());
        for (Fixture f : List.of(forward, reversed, soloElevated)) {
            for (int v = f.v0; v < f.v0 + WIDTH; v++) for (int u = f.u0; u < f.u0 + WIDTH; u++) {
                var owner = f.world(u, 0, v);
                for (var p : f.generator.apronResolver().resolveCanonicalBlock(owner.getX() + 0.5, owner.getZ() + 0.5))
                    f.addChunk(new ChunkPos(p.sourceBlockX() >> 4, p.sourceBlockZ() >> 4));
            }
        }

        // Ground-contact lower part overlaps with elevated upper part crossing its boundary.
        var lowerPart = forward.part(701, "overlap-group", 12.0, 0.0, 14.25, 18.25, 36.25, 42.25);
        var elevatedPart = forward.part(702, "overlap-group", 16.0, 6.4, 26.25, 22.25, 44.25, 38.25);
        var roads = List.of(forward.road(7, 2.25, 8.25, 61.25, 8.25));

        forward.draw(List.of(lowerPart, elevatedPart), roads, false);
        reversed.draw(List.of(elevatedPart, lowerPart), roads, true);
        soloElevated.draw(List.of(elevatedPart), roads, false);

        // 1. Canonical and rotated apron chunks must be voxel-identical regardless of input feature/chunk order.
        for (var pos : forward.chunks.keySet()) {
            for (int y = 0; y < forward.height; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                var p = new BlockPos(pos.getMinBlockX() + x, y, pos.getMinBlockZ() + z);
                assertEquals(forward.at(p), reversed.at(p), "overlap order mismatch at " + p);
            }
        }

        // 2. Elevated part voxels must be completely intact (neither cleared by foundation nor overwritten by lower roof/trim).
        var elevatedProfile = TellusBuildingProfiles.resolveProfile(elevatedPart, 1, null, true);
        var elevatedHeight = BuildingHeightPlan.forBuilding(forward.ground, elevatedPart, elevatedProfile, 1);
        for (int v = forward.v0 + 23; v <= forward.v0 + 37; v++) {
            for (int u = forward.u0 + 27; u <= forward.u0 + 37; u++) {
                assertFalse(forward.atFace(u, elevatedHeight.floorY(), v).isAir(),
                    "elevated floor missing at " + u + "," + elevatedHeight.floorY() + "," + v);
                for (int y = elevatedHeight.floorY(); y <= elevatedHeight.topY() + 3; y++) {
                    assertEquals(soloElevated.atFace(u, y, v), forward.atFace(u, y, v),
                        "lower building overwrote elevated part at " + u + "," + y + "," + v);
                }
            }
        }

        // 3. Lower part sits cleanly below elevatedFloorY in overlap region.
        assertFalse(forward.atFace(forward.u0 + 30, forward.ground + 1, forward.v0 + 30).isAir());

        // 4. Rotated apron chunks match rotated canonical voxels across the entire seam band.
        int apronColumns = 0;
        for (int v = forward.v0; v < forward.v0 + WIDTH; v++) for (int u = forward.u0; u < forward.u0 + WIDTH; u++) {
            var owner = forward.world(u, 0, v);
            for (var p : forward.generator.apronResolver().resolveCanonicalBlock(owner.getX() + 0.5, owner.getZ() + 0.5)) {
                var seam = layout.seam(p.sourceFace(), p.sourceSide());
                var east = layout.localVector(forward.face, 1, 0);
                var moved = layout.transportVector(forward.face, seam.targetSide(), east[0], east[1]);
                var vector = layout.planarVector(p.sourceFace(), moved[0], moved[1]);
                Rotation rotation = rotation((int)vector[0], (int)vector[1]);
                for (int y = 0; y < forward.height; y++) {
                    var state = forward.atFace(u, y, v);
                    var target = new BlockPos(p.sourceBlockX(), y, p.sourceBlockZ());
                    assertEquals(state.rotate(rotation), forward.at(target),
                        "apron overlap state differs at " + target);
                }
                apronColumns++;
            }
        }
        assertTrue(apronColumns > 256);
    }

    @Test void nullIdOverlappingBuildingsWithDifferentFloorHeightsAreOrderInvariant() {
        Fixture a = new Fixture(CubeNetLayout.Face.POS_X, null);
        Fixture b = new Fixture(CubeNetLayout.Face.POS_X, null);
        var lower = a.part(0L, null, 12.0, 0.0, 16.25, 18.25, 36.25, 38.25);
        var upper = a.part(0L, null, 12.0, 3.2, 22.25, 22.25, 42.25, 42.25);
        a.draw(List.of(lower, upper), List.of(), false);
        b.draw(List.of(upper, lower), List.of(), true);
        for (var pos : a.chunks.keySet()) {
            for (int y = 0; y < a.height; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                var p = new BlockPos(pos.getMinBlockX() + x, y, pos.getMinBlockZ() + z);
                assertEquals(a.at(p), b.at(p), "null-id overlap order mismatch " + p);
            }
        }
    }

    private static Rotation rotation(int x, int z) {
        if (x == 1 && z == 0) return Rotation.NONE;
        if (x == 0 && z == 1) return Rotation.CLOCKWISE_90;
        if (x == -1 && z == 0) return Rotation.CLOCKWISE_180;
        if (x == 0 && z == -1) return Rotation.COUNTERCLOCKWISE_90;
        throw new IllegalArgumentException("not a quarter-turn basis");
    }

    private static Map<String, Object> walkablePaths(Fixture f, CubeNetBuildingPlan plan) {
        var b = plan.blueprint();
        var outward = f.direction(b.entranceFacing());
        var door = f.world(b.entranceWorldX(), b.floorY() + 1, b.entranceWorldZ());
        var start = new BlockPos(door.getX(), f.ground + 1, door.getZ()).relative(outward, 7);
        assertTrue(fits(f, start), "street start lacks player headroom");
        Map<BlockPos, BlockPos> parent = new LinkedHashMap<>();
        var queue = new ArrayDeque<BlockPos>(); parent.put(start, null); queue.add(start);
        while (!queue.isEmpty()) {
            var from = queue.removeFirst();
            for (var d : Direction.Plane.HORIZONTAL) for (int dy = -1; dy <= 1; dy++) {
                var to = from.relative(d).above(dy);
                if (to.getY() < f.ground + 1 || to.getY() > b.roofBaseY() || !f.canonical.contains(new ChunkPos(to)) || parent.containsKey(to)) continue;
                if (!fits(f, to) || !supported(f, to)) continue;
                if (dy > 0 && !fits(f, from.above()) || dy < 0 && !fits(f, to.above())) continue;
                parent.put(to, from); queue.add(to);
            }
        }
        assertTrue(parent.containsKey(door), "native street cannot reach entry " + door);
        var floors = plan.floorPlan(); var stairs = floors.stairs();
        List<Object> paths = new ArrayList<>();
        for (int floor = 0; floor < b.floorCount(); floor++) {
            int feetY = b.floorBottomY(floor) + 1;
            var layer = floors.floor(floor);
            for (int i = 0; i < layer.doors().length; i++) if (layer.doors()[i] != null)
                assertTrue(parent.containsKey(f.world(floors.worldX(i), feetY, floors.worldZ(i))), "unreachable room door floor=" + floor);
            for (var room : layer.rooms()) {
                boolean reached = false;
                for (int i = 0; i < layer.roomIds().length; i++)
                    if (layer.roomIds()[i] == room.id() && layer.canFurnish(i) && parent.containsKey(f.world(floors.worldX(i), feetY, floors.worldZ(i)))) { reached = true; break; }
                assertTrue(reached, "unreachable native room floor=" + floor + " id=" + room.id());
            }
            BlockPos landing = null;
            for (var p : parent.keySet()) if (p.getY() == feetY) {
                var uv = f.layout().fromPlanar(new CubeNetLayout.PlanarPoint(p.getX() + 0.5, p.getZ() + 0.5));
                if (uv.face() == f.face && plan.occupied((int)Math.floor(uv.u()), (int)Math.floor(uv.v()))
                    && stairs.contains((int)Math.floor(uv.u()), (int)Math.floor(uv.v()))) { landing = p; break; }
            }
            assertNotNull(landing, "unreachable native stair landing floor=" + floor);
            var route = route(parent, landing);
            List<Object> centers = new ArrayList<>(), doorOrder = new ArrayList<>();
            for (var p : route) {
                centers.add(List.of(p.getX() + 0.5, (double)p.getY(), p.getZ() + 0.5));
                if (f.at(p).getBlock() instanceof DoorBlock) doorOrder.add(xyz(p));
            }
            paths.add(Map.of("floor", floor, "floorY", feetY - 1, "landing", xyz(landing), "feetCenters", centers,
                "rightClickDoorOrder", doorOrder, "headroomAtVertices", 1.8, "playerWidth", 0.6));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("face", f.face.name()); result.put("seed", SEED); result.put("groundY", f.ground); result.put("height", f.height);
        result.put("arrival", Map.of("x", start.getX() + 0.5, "y", start.getY(), "z", start.getZ() + 0.5,
            "yaw", Math.toDegrees(Math.atan2(outward.getStepX(), -outward.getStepZ())), "pitch", 0));
        result.put("doorLower", xyz(door)); result.put("doorState", f.at(door).toString());
        result.put("reachableVertices", parent.size()); result.put("storeys", paths);
        return result;
    }

    private static boolean supported(Fixture f, BlockPos feet) {
        var state = f.at(feet.below());
        if (state.getBlock() instanceof DoorBlock) return false;
        return state.getCollisionShape(EmptyBlockGetter.INSTANCE, feet.below()).toAabbs().stream().anyMatch(
            box -> box.maxY >= 0.999 && box.minX <= 0.5 && box.maxX >= 0.5 && box.minZ <= 0.5 && box.maxZ >= 0.5);
    }
    private static List<BlockPos> route(Map<BlockPos, BlockPos> parent, BlockPos target) {
        List<BlockPos> result = new ArrayList<>();
        for (var p = target; p != null; p = parent.get(p)) result.add(p);
        Collections.reverse(result); return result;
    }
    private static List<Integer> xyz(BlockPos p) { return List.of(p.getX(), p.getY(), p.getZ()); }

    @Test void explicitPropertyExportsAnIndependentFullHeightWorldAndRealWalkingRoutes() throws Exception {
        String requested = System.getProperty("tellus.interiorFix.validationOutput");
        if (requested == null || requested.isBlank()) return;
        Path output = Path.of(requested).toAbsolutePath().normalize();
        if (!OUTPUT_ROOT.equals(output.getParent()) || Files.exists(output))
            throw new IllegalArgumentException("fresh direct child of native output root required");
        Files.createDirectories(OUTPUT_ROOT);
        if (!OUTPUT_ROOT.toRealPath().equals(OUTPUT_ROOT)) throw new IllegalArgumentException("native root symlink");
        var probe = new Fixture(CubeNetLayout.Face.POS_Z, null);
        var point = probe.layout().fromPlanar(new CubeNetLayout.PlanarPoint(3617744.5, -11587359.5));
        assertEquals(CubeNetLayout.Face.POS_Z, point.face());
        Fixture f = new Fixture(point.face(), null, 584, 1280, new int[]{(int)Math.floor(point.u()), (int)Math.floor(point.v())});
        var house = f.house(501, 16.25, 18.25, 44.25, 42.25);
        var roads = List.of(f.road(5, 2.25, 8.25, 61.25, 8.25));
        f.draw(List.of(house), roads, false);
        var plan = f.plan(house, roads, List.of(house));
        assertBuildingStates(f, plan);
        var navigation = walkablePaths(f, plan);
        CompoundTag baseline = NbtIo.readCompressed(TEMPLATE.resolve("level.dat").toFile());
        assertEquals(3465, baseline.getCompound("Data").getInt("DataVersion"));
        assertEquals(SEED, baseline.getCompound("Data").getCompound("WorldGenSettings").getLong("seed"));
        Files.createDirectory(output);
        Path world = output.resolve("room-sample-world");
        copyTemplate(world);
        Path regions = world.resolve("dimensions/tellus/earth_cube_net/region");
        Map<Path, RegionFile> opened = new LinkedHashMap<>();
        List<Object> targets = new ArrayList<>();
        StringBuilder csv = new StringBuilder("chunkX,chunkZ,status,dataVersion,minY,height\n");
        try {
            for (var chunkPos : f.canonical) {
                assertTrue(chunkPos.x >= 226109 && chunkPos.x <= 226112 && chunkPos.z >= -724210 && chunkPos.z <= -724207);
                Path path = regions.resolve("r." + (chunkPos.x >> 5) + "." + (chunkPos.z >> 5) + ".mca");
                RegionFile region = opened.get(path);
                if (region == null) { region = new RegionFile(path, regions, true); opened.put(path, region); }
                var expected = nativeChunkNbt(f.chunks.get(chunkPos), f.height);
                try (var out = region.getChunkDataOutputStream(chunkPos)) { NbtIo.write(expected, (java.io.DataOutput)out); }
                region.flush();
                try (var in = region.getChunkDataInputStream(chunkPos)) {
                    assertNotNull(in); assertEquals(expected, NbtIo.read((java.io.DataInput)in), "native MCA readback differs");
                }
                targets.add(List.of(chunkPos.x, chunkPos.z));
                csv.append(chunkPos.x).append(',').append(chunkPos.z).append(",minecraft:full,3465,0,1280\n");
            }
        } finally { for (var region : opened.values()) region.close(); }
        for (String kind : List.of("poi", "entities")) {
            Path directory = world.resolve("dimensions/tellus/earth_cube_net").resolve(kind);
            for (String name : List.of("r.7065.-22632.mca", "r.7066.-22632.mca")) {
                Path file = directory.resolve(name);
                if (!Files.isRegularFile(file)) continue;
                try (var region = new RegionFile(file, directory, true)) {
                    for (var pos : f.canonical) if ((pos.x >> 5) == Integer.parseInt(name.split("\\.")[1])
                        && (pos.z >> 5) == Integer.parseInt(name.split("\\.")[2])) region.clear(pos);
                }
            }
        }
        var report = new LinkedHashMap<String, Object>();
        report.put("scope", "production building renderer redrawn into native ProtoChunks; stamped FULL fixture, runtime reopen and walking acceptance pending");
        report.put("world", world.toString()); report.put("templateReadOnly", TEMPLATE.toString());
        report.put("dimension", "tellus:earth_cube_net"); report.put("dimensionType", "tellus:earth_surface");
        report.put("seed", SEED); report.put("minY", 0); report.put("height", f.height); report.put("groundY", f.ground);
        report.put("targetChunks", targets); report.put("sourceBaselineSlots", 961);
        report.put("nativeMcaReadback", "all 16 tags equal encoded native states, properties and heightmaps");
        report.put("navigation", navigation); report.put("unitScenes", REPORTS);
        report.put("sourceLevelDatSha256", sha256(TEMPLATE.resolve("level.dat")));
        report.put("copiedLevelDatSha256", sha256(world.resolve("level.dat")));
        assertEquals(report.get("sourceLevelDatSha256"), report.get("copiedLevelDatSha256"));
        Files.writeString(output.resolve("chunks.csv"), csv, StandardOpenOption.CREATE_NEW);
        Files.writeString(output.resolve("interiors-native.json"), new GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n", StandardOpenOption.CREATE_NEW);
        System.out.println("CUBE_NET_BUILDING_INTERIOR_NATIVE_WORLD " + world);
    }

    private static void copyTemplate(Path destination) throws Exception {
        Files.createDirectory(destination);
        try (var paths = Files.walk(TEMPLATE)) {
            for (var source : paths.toList()) {
                if (Files.isSymbolicLink(source)) throw new IllegalArgumentException("template symlink");
                var relative = TEMPLATE.relativize(source);
                if (relative.toString().equals("session.lock")) continue;
                Path target = destination.resolve(relative);
                if (Files.isDirectory(source)) Files.createDirectories(target);
                else Files.copy(source, target, StandardCopyOption.COPY_ATTRIBUTES);
            }
        }
    }

    private static String sha256(Path path) throws Exception {
        return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
    }

    private static CompoundTag nativeChunkNbt(ProtoChunk chunk, int height) {
        var root = new CompoundTag();
        root.putInt("DataVersion", 3465); root.putInt("xPos", chunk.getPos().x); root.putInt("yPos", 0); root.putInt("zPos", chunk.getPos().z);
        root.putString("Status", "minecraft:full"); root.putLong("LastUpdate", 0); root.putLong("InhabitedTime", 0);
        root.putBoolean("isLightOn", false); root.put("block_ticks", new ListTag()); root.put("fluid_ticks", new ListTag());
        var sections = new ListTag(); var post = new ListTag(); var entities = new ListTag();
        for (int section = 0; section < height / 16; section++) {
            var tag = new CompoundTag(); tag.putByte("Y", (byte)section);
            Map<BlockState, Integer> palette = new LinkedHashMap<>(); int[] indices = new int[4096];
            for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) {
                var pos = new BlockPos(chunk.getPos().getMinBlockX() + x, section * 16 + y, chunk.getPos().getMinBlockZ() + z);
                var state = chunk.getBlockState(pos);
                indices[y * 256 + z * 16 + x] = palette.computeIfAbsent(state, ignored -> palette.size());
                if (state.getBlock() instanceof EntityBlock provider) {
                    var entity = provider.newBlockEntity(pos, state); if (entity != null) entities.add(entity.saveWithFullMetadata());
                }
            }
            var states = new CompoundTag(); var names = new ListTag();
            for (var state : palette.keySet()) names.add(NbtUtils.writeBlockState(state));
            states.put("palette", names);
            if (palette.size() > 1) states.putLongArray("data", new SimpleBitStorage(Math.max(4, 32 - Integer.numberOfLeadingZeros(palette.size() - 1)), 4096, indices).getRaw());
            tag.put("block_states", states);
            var biome = new CompoundTag(); var biomeNames = new ListTag(); biomeNames.add(StringTag.valueOf("minecraft:plains"));
            biome.put("palette", biomeNames); tag.put("biomes", biome); sections.add(tag); post.add(new ListTag());
        }
        root.put("sections", sections); root.put("PostProcessing", post); root.put("block_entities", entities);
        var structures = new CompoundTag(); structures.put("starts", new CompoundTag()); structures.put("References", new CompoundTag()); root.put("structures", structures);
        var types = EnumSet.of(Heightmap.Types.WORLD_SURFACE, Heightmap.Types.OCEAN_FLOOR, Heightmap.Types.MOTION_BLOCKING, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES);
        Heightmap.primeHeightmaps(chunk, types);
        var heights = new CompoundTag(); int bits = 32 - Integer.numberOfLeadingZeros(height);
        for (var type : types) {
            int[] values = new int[256];
            for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++) values[z * 16 + x] = chunk.getHeight(type, x, z) + 1;
            heights.putLongArray(type.getSerializationKey(), new SimpleBitStorage(bits, 256, values).getRaw());
        }
        root.put("Heightmaps", heights); return root;
    }

    private static final class Fixture {
        final CubeNetChunkGenerator generator;
        final CubeNetLayout.Face face;
        final int u0, v0, ground, height;
        final Map<ChunkPos, ProtoChunk> chunks = new LinkedHashMap<>();
        final Set<ChunkPos> canonical = new LinkedHashSet<>();
        final WorldGenLevel level;
        ProtoChunk writing;
        long writes;
        Fixture(CubeNetLayout.Face face, CubeNetLayout.Side edge) { this(face, edge, 80, 256, null); }
        Fixture(CubeNetLayout.Face face, CubeNetLayout.Side edge, int ground, int height, int[] origin) {
            this.face = face; this.ground = ground; this.height = height;
            generator = new CubeNetChunkGenerator(new FixedBiomeSource(plains), 1.0, 64, 0, height,
                (point, resolution) -> new SphereChunkSampler.SurfaceData(ground - 64.0, 30)).withWorldSeed(SEED);
            int center = Math.floorDiv(layout().faceSize() / 2, 16) * 16;
            u0 = origin != null ? origin[0] : edge == CubeNetLayout.Side.WEST ? 0 : edge == CubeNetLayout.Side.EAST ? layout().faceSize() - WIDTH : center - 32;
            v0 = origin != null ? origin[1] : edge == CubeNetLayout.Side.NORTH ? 0 : edge == CubeNetLayout.Side.SOUTH ? layout().faceSize() - WIDTH : center - 32;
            for (int v = v0; v < v0 + WIDTH; v += 16) for (int u = u0; u < u0 + WIDTH; u += 16) canonical.add(new ChunkPos(world(u, 0, v)));
            for (var p : canonical) addChunk(p);
            assertEquals(16, canonical.size());
            level = (WorldGenLevel)Proxy.newProxyInstance(WorldGenLevel.class.getClassLoader(), new Class<?>[]{WorldGenLevel.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "setBlock" -> {
                        var p = (BlockPos)args[0]; assertNotNull(writing);
                        assertEquals(writing.getPos(), new ChunkPos(p), "write outside current native chunk");
                        assertTrue(p.getY() >= 0 && p.getY() < height);
                        writing.setBlockState(p, (BlockState)args[1], false); writes++; yield true;
                    }
                    case "getBlockState" -> at((BlockPos)args[0]);
                    case "getFluidState" -> at((BlockPos)args[0]).getFluidState();
                    case "isEmptyBlock" -> at((BlockPos)args[0]).isAir();
                    case "getHeight" -> args == null || args.length == 0 ? height : ground + 1;
                    case "getMinBuildHeight", "getMinSection" -> 0;
                    case "getMaxBuildHeight" -> height;
                    case "getSeed" -> SEED;
                    case "hasChunk" -> chunks.containsKey(new ChunkPos((int)args[0], (int)args[1]));
                    case "hasChunkAt" -> chunks.containsKey(new ChunkPos((BlockPos)args[0]));
                    case "getChunk" -> chunks.get(new ChunkPos((int)args[0], (int)args[1]));
                    case "getChunkAt" -> chunks.get(new ChunkPos((BlockPos)args[0]));
                    case "toString" -> "NativeInterior[" + face + "]";
                    default -> throw new UnsupportedOperationException("unexpected world dependency " + method.getName());
                });
        }
        CubeNetLayout layout() { return generator.adapter().layout(); }
        void addChunk(ChunkPos p) {
            if (chunks.containsKey(p)) return;
            var c = new ProtoChunk(p, UpgradeData.EMPTY, LevelHeightAccessor.create(0, height), biomes, null);
            c.setStatus(ChunkStatus.BIOMES);
            for (int y = 0; y <= ground; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
                c.setBlockState(new BlockPos(p.getMinBlockX() + x, y, p.getMinBlockZ() + z), Blocks.STONE.defaultBlockState(), false);
            chunks.put(p, c);
        }
        BlockPos world(int u, int y, int v) {
            var p = layout().toPlanar(new CubeNetLayout.FacePoint(face, u + 0.5, v + 0.5));
            return new BlockPos((int)Math.floor(p.x()), y, (int)Math.floor(p.z()));
        }
        Direction direction(Direction d) {
            var p = layout().planarVector(face, d.getStepX(), d.getStepZ());
            return Direction.fromDelta((int)p[0], 0, (int)p[1]);
        }
        BlockState atFace(int u, int y, int v) { return at(world(u, y, v)); }
        BlockState at(BlockPos p) { var c = chunks.get(new ChunkPos(p)); return c == null ? Blocks.BARRIER.defaultBlockState() : c.getBlockState(p); }
        OsmBuildingFeature house(long id, double x, double z, double maxX, double maxZ) { return building(id, new double[]{x,z,maxX,z,maxX,maxZ,x,maxZ,x,z}); }
        OsmBuildingFeature part(long id, String buildingId, double heightMeters, double minHeightMeters,
            double x, double z, double maxX, double maxZ) {
            double[] ring = new double[]{x,z,maxX,z,maxX,maxZ,x,maxZ,x,z};
            double[][] lons = new double[1][ring.length / 2], lats = new double[1][ring.length / 2];
            for (int i = 0; i < lons[0].length; i++) {
                var p = generator.model().exactSurfacePoint(face.index(), u0 + ring[2*i], v0 + ring[2*i+1]);
                lons[0][i] = p.longitude(); lats[0][i] = p.latitude();
            }
            return new OsmBuildingFeature(OsmBuildingKind.PART, id, buildingId, false,
                new OsmBuildingMetadata("house", null, null, null, 3, null, null, null, null, null),
                heightMeters, minHeightMeters, lons, lats);
        }
        OsmBuildingFeature building(long id, double[]... rings) {
            double[][] lons = new double[rings.length][], lats = new double[rings.length][];
            for (int r = 0; r < rings.length; r++) {
                lons[r] = new double[rings[r].length / 2]; lats[r] = new double[lons[r].length];
                for (int i = 0; i < lons[r].length; i++) {
                    var p = generator.model().exactSurfacePoint(face.index(), u0 + rings[r][2*i], v0 + rings[r][2*i+1]);
                    lons[r][i] = p.longitude(); lats[r][i] = p.latitude();
                }
            }
            return new OsmBuildingFeature(OsmBuildingKind.FOOTPRINT, id, "interior-native-" + id, false,
                new OsmBuildingMetadata("house", null, null, null, 3, null, null, null, null, null), 12, 0, lons, lats);
        }
        RoadFeature road(long id, double u1, double v1, double u2, double v2) {
            var a = generator.model().exactSurfacePoint(face.index(), u0 + u1, v0 + v1);
            var b = generator.model().exactSurfacePoint(face.index(), u0 + u2, v0 + v2);
            return new RoadFeature(id, RoadClass.NORMAL, RoadMode.NORMAL, 0, "residential", new double[]{a.longitude(), b.longitude()}, new double[]{a.latitude(), b.latitude()});
        }
        CubeNetBuildingPlan plan(OsmBuildingFeature f, List<RoadFeature> roads, List<OsmBuildingFeature> neighbors) {
            var p = TellusBuildingProfiles.resolveProfile(f, 1, null, true);
            var h = BuildingHeightPlan.forBuilding(ground, f, p, 1);
            assertTrue(h.topY() + 3 < height, () -> "fixture height clips production plan: face=" + face
                + " centroidLatitude=" + f.centroidLat() + " projectedHeight=" + TellusBuildingProfiles.heightBlocks(f, 1)
                + " floorCount=" + p.floorCount() + " roofRise=" + p.roofRise() + " topY=" + h.topY() + " fixtureHeight=" + height);
            System.out.println("NATIVE_BUILDING_HEIGHT face=" + face + " latitude=" + f.centroidLat()
                + " floorCount=" + p.floorCount() + " topY=" + h.topY() + " fixtureHeight=" + height);
            return CubeNetBuildingPlan.create(generator.model(), layout(), "cube-net:" + f.featureId(), f, face, p, SEED,
                h.baseY(), h.floorY(), h.roofBaseY(), h.topY(), roads, neighbors);
        }
        void draw(List<OsmBuildingFeature> buildings, List<RoadFeature> roads, boolean reverse) {
            var order = new ArrayList<>(chunks.values()); if (reverse) Collections.reverse(order);
            for (var c : order) {
                Map<ChunkPos, Long> before = new LinkedHashMap<>();
                for (var other : chunks.values()) if (other != c) before.put(other.getPos(), fingerprint(other));
                writing = c;
                try { generator.drawCubeNetBuildings(level, c, buildings, roads, ground); } finally { writing = null; }
                for (var e : before.entrySet()) assertEquals(e.getValue().longValue(), fingerprint(chunks.get(e.getKey())), "another native chunk changed");
            }
            assertTrue(writes > 0, "no native building writes");
        }
    }
    private static long fingerprint(ProtoChunk c) {
        long h = 0xcbf29ce484222325L;
        for (var section : c.getSections()) {
            var first = section.getBlockState(0, 0, 0);
            if (!section.maybeHas(state -> state != first)) {
                h = (h ^ Block.getId(first) ^ 0x7f000000L) * 0x100000001b3L;
                continue;
            }
            for (int y = 0; y < 16; y++) for (int z = 0; z < 16; z++) for (int x = 0; x < 16; x++)
                h = (h ^ Block.getId(section.getBlockState(x, y, z))) * 0x100000001b3L;
        }
        return h;
    }
}
