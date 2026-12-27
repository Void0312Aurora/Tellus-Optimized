package com.yucareux.tellus.worldgen.building;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Player-sized navigation over real blockAt states, independently of passage booleans. */
class BuildingInteriorAccessibilityTest {
   @BeforeAll
   static void bootstrap() {
      assumeFalse(BuildingInteriorAccessibilityTest.class.getClassLoader().getResource("net/minecraftforge/fml/ModList.class") != null,
         "Forge's raw JUnit bootstrap lacks ModLauncher; real block states are exercised on Fabric");
      SharedConstants.tryDetectVersion();
      Bootstrap.bootStrap();
   }

   @Test
   void anEntranceInASmallerInteriorComponentKeepsVerticalAccessOnThatSide() {
      BuildingBlueprint blueprint = blueprint(25, 11, 3, 4, Direction.WEST, false);
      // The one-cell neck is facade, so the two *interiors* are disconnected.
      // The public API permits an entrance on the smaller component even if a
      // production entrance chooser normally prefers the larger component.
      BiPredicate<Integer, Integer> dumbbell = (x, z) -> x <= 6 || x >= 12 || z == 5;
      Scene scene = sample(blueprint, dumbbell);
      assertNotNull(scene.plan().stairs());
      assertTrue(scene.plan().stairs().ladder(), "the entrance wing cannot fit a full flight clear of its doorway");
      assertTrue(scene.plan().stairs().minX() < 7, "a central stair in the other wing is unreachable");
      assertAccessible(scene);
      assertBackedLadder(scene);
   }

   @Test
   void threeBlockStoreysUseALadderInsteadOfStackingFlightsWithOneBlockHeadroom() {
      Scene scene = sample(blueprint(16, 14, 4, 3, Direction.NORTH, false), (x, z) -> true);
      assertNotNull(scene.plan().stairs());
      assertTrue(scene.plan().stairs().ladder());
      assertAccessible(scene);
      assertBackedLadder(scene);
   }

   @Test
   void aSingleThreeBlockFlightUsesALadderToClearTheEntryLanding() {
      Scene scene = sample(blueprint(16, 14, 2, 3, Direction.NORTH, false), (x, z) -> true);
      assertNotNull(scene.plan().stairs());
      assertTrue(scene.plan().stairs().ladder(), "the entry landing obstructs the head even with no second flight");
      assertAccessible(scene);
      assertBackedLadder(scene);
   }

   @Test
   void realStairFlightsDoorsAndFurnishedRoomsAreReachableForEveryEntranceDirection() {
      for (Direction entrance : Direction.Plane.HORIZONTAL) {
         Scene scene = sample(blueprint(20, 18, 4, 4, entrance, false), (x, z) -> true);
         assertNotNull(scene.plan().stairs());
         assertFalse(scene.plan().stairs().ladder());
         assertTrue(scene.plan().floor(1).rooms().size() >= 2);
         assertFalse(scene.interior().fixtures(1).isEmpty(), "exercise furnished upper rooms");
         assertAccessible(scene);
      }
   }

   @Test
   void aSmallBackedLadderHasUsableFloorOpeningsForEveryEntranceDirection() {
      for (Direction entrance : Direction.Plane.HORIZONTAL) {
         Scene scene = sample(blueprint(5, 5, 3, 4, entrance, false), (x, z) -> true);
         assertNotNull(scene.plan().stairs());
         assertTrue(scene.plan().stairs().ladder());
         assertAccessible(scene);
         assertBackedLadder(scene);
      }
   }

   @Test
   void setbackRoomsConnectToTheSurvivingCoreWhenTheGroundFloorNeckCloses() {
      BuildingBlueprint blueprint = blueprint(35, 19, 16, 4, Direction.WEST, true);
      BiPredicate<Integer, Integer> dumbbell = (x, z) -> x <= 9 || x >= 15 || z >= 8 && z <= 10;
      Scene scene = sample(blueprint, dumbbell);
      assertNotNull(scene.plan().stairs());
      assertTrue(scene.plan().stairs().minX() >= 15, "the crown-sized core fits in the larger wing");
      assertTrue(blueprint.setbackForFloor(4) > 0);
      assertAccessible(scene);
   }

   @Test
   void courtyardAngledAndLShapedMasksKeepRealPlayerAccess() {
      for (BiPredicate<Integer, Integer> footprint : List.<BiPredicate<Integer, Integer>>of(
         (x, z) -> x < 12 || z < 12,
         (x, z) -> !(x >= 9 && x <= 15 && z >= 9 && z <= 15),
         (x, z) -> x + z >= 8 && x + z < 43)) {
         Scene scene = sample(blueprint(25, 25, 3, 4, Direction.NORTH, false), footprint);
         assertNotNull(scene.plan().stairs());
         assertAccessible(scene);
      }
   }

   private static BuildingBlueprint blueprint(int width, int depth, int floors, int storeyHeight,
      Direction entrance, boolean tower) {
      BuildingBlueprint original = BuildingFloorPlanTest.blueprint(width, depth, floors, entrance, tower, 0, 0);
      BuildingProfile p = original.profile();
      BuildingProfile profile = new BuildingProfile(p.archetype(), p.category(), p.roofProfile(), p.climateFamily(),
         floors, storeyHeight, p.interiorsEnabled(), p.parapetHeight(), p.roofRise(),
         p.setbackEveryFloors(), p.maxSetback(), p.windowSpacing());
      int roof = original.floorY() + floors * storeyHeight;
      return new BuildingBlueprint(original.groupId(), original.blueprintSeed(), profile, null,
         original.baseY(), original.floorY(), roof, roof + profile.roofRise(),
         original.minWorldX(), original.maxWorldX(), original.minWorldZ(), original.maxWorldZ(),
         original.entranceWorldX(), original.entranceWorldZ(), original.entranceFacing(), original.entranceWidth());
   }

   private static Scene sample(BuildingBlueprint blueprint, BiPredicate<Integer, Integer> footprint) {
      BuildingFloorPlan plan = BuildingFloorPlan.create(blueprint, footprint);
      TellusBuildingInteriors interior = new TellusBuildingInteriors(plan);
      var palette = TellusBuildingMaterials.resolvePalette(blueprint);
      Map<BlockPos, BlockState> blocks = new HashMap<>();
      for (int z = blueprint.minWorldZ(); z <= blueprint.maxWorldZ(); z++) {
         for (int x = blueprint.minWorldX(); x <= blueprint.maxWorldX(); x++) {
            int boundary = plan.boundaryDistanceAt(x, z);
            if (boundary < 0) continue;
            for (int floor = 0; floor < blueprint.floorCount(); floor++) {
               if (!blueprint.isActiveOnFloor(boundary, floor)) continue;
               for (int y = blueprint.floorBottomY(floor); y <= blueprint.floorTopY(floor); y++) {
                  blocks.put(new BlockPos(x, y, z), interior.blockAt(palette, boundary, x, z, floor, y));
               }
            }
            blocks.put(new BlockPos(x, blueprint.roofBaseY(boundary), z), palette.roof());
         }
      }
      // The caller places the exterior door after blockAt carves its passage.
      for (int dy = 1; dy <= 2; dy++) {
         blocks.put(new BlockPos(blueprint.entranceWorldX(), blueprint.floorY() + dy, blueprint.entranceWorldZ()),
            Blocks.OAK_DOOR.defaultBlockState()
               .setValue(BlockStateProperties.HORIZONTAL_FACING, blueprint.entranceFacing())
               .setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, dy == 1 ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER));
      }
      return new Scene(plan, interior, blocks);
   }

   private static void assertAccessible(Scene scene) {
      BuildingFloorPlan plan = scene.plan();
      BuildingBlueprint blueprint = plan.blueprint();
      BlockPos entrance = new BlockPos(blueprint.entranceWorldX(), blueprint.floorY() + 1, blueprint.entranceWorldZ());
      assertTrue(fits(scene, entrance), "the open exterior door must fit a 0.6 x 1.8 player");
      assertTrue(supported(scene, entrance));
      if (plan.stairs() != null && !plan.stairs().ladder()) {
         for (int floor = 0; floor < blueprint.floorCount() - 1; floor++) assertWalkableFlight(scene, floor);
      }
      Set<BlockPos> reached = new HashSet<>();
      ArrayDeque<BlockPos> queue = new ArrayDeque<>();
      reached.add(entrance);
      queue.add(entrance);
      while (!queue.isEmpty()) {
         BlockPos from = queue.removeFirst();
         for (Direction direction : Direction.Plane.HORIZONTAL) {
            for (int dy = -1; dy <= 1; dy++) {
               BlockPos to = from.relative(direction).above(dy);
               if (!admitted(scene, to) || reached.contains(to) || !fits(scene, to)) continue;
               if (!supported(scene, to) && !ladder(scene, to)) continue;
               // Individual flights are checked continuously below, including
               // their half-height treads and the swept player footprint.
               reached.add(to);
               queue.add(to);
            }
         }
         for (int dy : new int[]{-1, 1}) {
            BlockPos to = from.above(dy);
            if ((ladder(scene, from) || ladder(scene, to)) && admitted(scene, to)
               && fits(scene, to) && reached.add(to)) queue.add(to);
         }
      }
      for (int floorIndex = 0; floorIndex < blueprint.floorCount(); floorIndex++) {
         int feetY = blueprint.floorBottomY(floorIndex) + 1;
         assertTrue(reached.stream().anyMatch(p -> p.getY() == feetY),
            "No physical vertical route to storey " + floorIndex + " " + blueprint.entranceFacing());
         var floor = plan.floor(floorIndex);
         for (int i = 0; i < floor.doors().length; i++) {
            if (floor.doors()[i] != null) {
               BlockPos door = new BlockPos(plan.worldX(i), feetY, plan.worldZ(i));
               assertTrue(reached.contains(door), "Unreachable real room door " + door
                  + BuildingFloorPlanTest.describe(plan, floorIndex));
            }
         }
         for (var room : floor.rooms()) {
            BlockPos center = new BlockPos(room.minX() + room.width() / 2, feetY, room.minZ() + room.depth() / 2);
            assertTrue(reached.contains(center), "Furniture or a wall blocks the reserved room center " + center);
         }
         for (int index : scene.interior().fixtures(floorIndex).keySet()) {
            assertFalse(floor.passage()[index], "fixture occupies circulation");
            assertFalse(plan.stairs() != null && plan.stairs().contains(plan.worldX(index), plan.worldZ(index)));
         }
      }
   }

   private static void assertWalkableFlight(Scene scene, int floor) {
      var stairs = scene.plan().stairs();
      BuildingBlueprint blueprint = scene.plan().blueprint();
      double feet = blueprint.floorBottomY(floor) + 1.0;
      // A Minecraft stair has two half-height treads. Sampling at 0.1 blocks
      // follows those actual surfaces with a 0.6-wide footprint; it does not
      // demand an artificial full-block jump at the old cell centre.
      for (int sample = 0; sample <= (stairs.height() + 1) * 10; sample++) {
         double along = sample / 10.0;
         double centerX = stairs.minX() + 0.5 + (stairs.alongX() ? along : 0.0);
         double centerZ = stairs.minZ() + 0.5 + (stairs.alongX() ? 0.0 : along);
         double support = supportHeight(scene, centerX, centerZ, feet);
         assertTrue(Double.isFinite(support), "No physical tread at " + centerX + "," + centerZ);
         assertTrue(Math.abs(support - feet) <= 0.600001, "Tread requires a full-block jump");
         feet = support;
         assertNull(firstCollision(scene, centerX, feet, centerZ),
            "Player collides while walking half-treads on storey " + floor
               + " center=" + centerX + "," + centerZ + " feet=" + feet);
      }
      assertEquals(blueprint.floorBottomY(floor + 1) + 1.0, feet, 1.0E-6,
         "flight must end at the real upper-floor walking surface");
   }

   private static double supportHeight(Scene scene, double centerX, double centerZ, double feet) {
      double highest = Double.NEGATIVE_INFINITY;
      for (int z = (int)Math.floor(centerZ - 0.3); z <= (int)Math.floor(centerZ + 0.3); z++) {
         for (int x = (int)Math.floor(centerX - 0.3); x <= (int)Math.floor(centerX + 0.3); x++) {
            for (int y = (int)Math.floor(feet) - 1; y <= (int)Math.floor(feet + 0.6); y++) {
               BlockPos pos = new BlockPos(x, y, z);
               BlockState state = state(scene, pos);
               if (state.getBlock() instanceof DoorBlock || state.is(Blocks.LADDER)) continue;
               for (AABB box : state.getCollisionShape(EmptyBlockGetter.INSTANCE, pos).toAabbs()) {
                  double top = y + box.maxY;
                  if (top <= feet + 0.600001 && top >= feet - 0.600001
                     && x + box.maxX > centerX - 0.3 + 1.0E-7 && x + box.minX < centerX + 0.3 - 1.0E-7
                     && z + box.maxZ > centerZ - 0.3 + 1.0E-7 && z + box.minZ < centerZ + 0.3 - 1.0E-7) {
                     highest = Math.max(highest, top);
                  }
               }
            }
         }
      }
      return highest;
   }

   private static void assertBackedLadder(Scene scene) {
      var stairs = scene.plan().stairs();
      assertTrue(stairs.ladder());
      BuildingBlueprint blueprint = scene.plan().blueprint();
      for (int y = blueprint.floorY() + 1; y < blueprint.roofBaseY(); y++) {
         BlockPos pos = new BlockPos(stairs.minX() + 1, y, stairs.minZ());
         BlockState state = state(scene, pos);
         assertTrue(state.is(Blocks.LADDER), "ladder opening was sealed at " + pos);
         assertEquals(Direction.EAST, state.getValue(BlockStateProperties.HORIZONTAL_FACING));
         assertTrue(state(scene, pos.west()).isFaceSturdy(EmptyBlockGetter.INSTANCE, pos.west(), Direction.EAST),
            "ladder has no stable west backing at " + pos);
      }
   }

   private static boolean admitted(Scene scene, BlockPos feet) {
      BuildingBlueprint blueprint = scene.plan().blueprint();
      if (feet.getY() <= blueprint.floorY() || feet.getY() >= blueprint.roofBaseY() - 1) return false;
      int boundary = scene.plan().boundaryDistanceAt(feet.getX(), feet.getZ());
      return blueprint.isActiveOnFloor(boundary, blueprint.floorIndexAtY(feet.getY()));
   }

   private static boolean fits(Scene scene, BlockPos feet) {
      return fits(scene, feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
   }

   private static boolean fits(Scene scene, double centerX, double feet, double centerZ) {
      return firstCollision(scene, centerX, feet, centerZ) == null;
   }

   private static Collision firstCollision(Scene scene, double centerX, double feet, double centerZ) {
      AABB player = new AABB(centerX - 0.3, feet, centerZ - 0.3, centerX + 0.3, feet + 1.8, centerZ + 0.3);
      for (int z = (int)Math.floor(player.minZ); z <= (int)Math.floor(player.maxZ); z++) {
         for (int x = (int)Math.floor(player.minX); x <= (int)Math.floor(player.maxX); x++) {
            for (int y = (int)Math.floor(player.minY); y <= (int)Math.floor(player.maxY); y++) {
               BlockPos pos = new BlockPos(x, y, z);
               BlockState state = state(scene, pos);
               if (state.getBlock() instanceof DoorBlock) state = state.setValue(BlockStateProperties.OPEN, true);
               for (AABB box : state.getCollisionShape(EmptyBlockGetter.INSTANCE, pos).toAabbs()) {
                  AABB worldBox = box.move(x, y, z);
                  if (worldBox.intersects(player)) return new Collision(pos, state, worldBox, player);
               }
            }
         }
      }
      return null;
   }

   private record Collision(BlockPos block, BlockState state, AABB shape, AABB player) { }

   private static boolean supported(Scene scene, BlockPos feet) {
      BlockPos below = feet.below();
      BlockState state = state(scene, below);
      if (state.getBlock() instanceof DoorBlock || state.is(Blocks.LADDER)) return false;
      for (AABB box : state.getCollisionShape(EmptyBlockGetter.INSTANCE, below).toAabbs()) {
         if (box.maxY >= 1.0 && box.maxX > 0.2 && box.minX < 0.8 && box.maxZ > 0.2 && box.minZ < 0.8) return true;
      }
      return false;
   }

   private static boolean ladder(Scene scene, BlockPos feet) {
      return state(scene, feet).is(Blocks.LADDER);
   }

   private static BlockState state(Scene scene, BlockPos pos) {
      return scene.blocks().getOrDefault(pos, Blocks.AIR.defaultBlockState());
   }

   private record Scene(BuildingFloorPlan plan, TellusBuildingInteriors interior, Map<BlockPos, BlockState> blocks) { }
}
