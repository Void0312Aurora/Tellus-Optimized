package com.yucareux.tellus.worldgen.building;

import com.yucareux.tellus.world.data.osm.OsmBuildingFeature;
import com.yucareux.tellus.world.data.osm.OsmBuildingKind;
import com.yucareux.tellus.world.data.osm.OsmBuildingMetadata;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildingHeightPlanTest {
   @Test
   void featurePlanUsesScaledMinHeight() {
      OsmBuildingFeature feature = new OsmBuildingFeature(
         OsmBuildingKind.PART, 11L, "part-11", false,
         new OsmBuildingMetadata(null, "office", "office", null, 2, null, null, null, null, null, null, null, null, null, null, null, null, 0, 0),
         32.0, 8.0,
         new double[][]{{2.0, 2.0003, 2.0003, 2.0, 2.0}},
         new double[][]{{30.0, 30.0, 30.0003, 30.0003, 30.0}}
      );
      BuildingProfile profile = TellusBuildingProfiles.resolveProfile(feature, 1.0, null, true);
      BuildingHeightPlan plan = BuildingHeightPlan.forBuilding(500, feature, profile, 1.0);

      assertEquals(500, plan.baseY());
      assertTrue(plan.floorY() > plan.baseY());
      assertEquals(500 + TellusBuildingProfiles.minHeightBlocks(feature, 1.0) + 1, plan.floorY());
      assertTrue(plan.roofBaseY() >= plan.floorY() + profile.floorCount() * profile.storeyHeightBlocks());
      assertTrue(plan.topY() >= plan.roofBaseY());
   }

   @Test
   void raisesFloorAboveFoundationForMinHeight() {
      BuildingHeightPlan plan = BuildingHeightPlan.of(100, 12, 40, 4, 4, 1, 2);

      assertEquals(100, plan.baseY());
      assertEquals(113, plan.floorY());
      assertEquals(140, plan.roofBaseY());
      assertEquals(142, plan.topY());
   }

   @Test
   void profileStoreysPreventRoofFromCuttingThroughFloors() {
      BuildingHeightPlan plan = BuildingHeightPlan.of(100, 0, 3, 5, 4, 0, 0);

      assertEquals(101, plan.floorY());
      assertEquals(121, plan.roofBaseY());
      assertTrue(plan.topY() >= plan.roofBaseY());
   }


   @Test
   void columnTopTracksRoofShapeAndBoundaryParapet() {
      BuildingProfile pitched = new BuildingProfile(
         BuildingProfile.Archetype.GENERIC, BuildingProfile.BuildingCategory.GENERIC,
         BuildingProfile.RoofProfile.GABLED_X, BuildingProfile.ClimateFamily.TEMPERATE,
         3, 4, false, 2, 4, 0, 0, 6);
      BuildingBlueprint gabled = new BuildingBlueprint(
         "gabled", 1L, pitched, null, 100, 101, 113, 117,
         0, 8, 0, 8, 4, 0, net.minecraft.core.Direction.NORTH, 1);

      int eave = gabled.columnTopY(4, 0, 0, false);
      int ridge = gabled.columnTopY(4, 4, 0, false);
      assertTrue(ridge > eave);
      assertEquals(gabled.roofTopY(4, 4, 0), ridge);
      assertEquals(ridge, gabled.columnTopY(4, 4, 0, true),
         "pitched roofs do not receive a flat parapet");

      BuildingProfile flatProfile = new BuildingProfile(
         BuildingProfile.Archetype.GENERIC, BuildingProfile.BuildingCategory.GENERIC,
         BuildingProfile.RoofProfile.FLAT_PARAPET, BuildingProfile.ClimateFamily.TEMPERATE,
         3, 4, false, 2, 0, 0, 0, 6);
      BuildingBlueprint flat = new BuildingBlueprint(
         "flat", 2L, flatProfile, null, 100, 101, 113, 115,
         0, 8, 0, 8, 4, 0, net.minecraft.core.Direction.NORTH, 1);
      assertEquals(flat.roofTopY(4, 4, 0), flat.columnTopY(4, 4, 0, false));
      assertEquals(flat.columnTopY(4, 4, 0, false) + 2, flat.columnTopY(4, 4, 0, true));
   }

   @Test
   void roofRiseAndParapetExtendTopWithoutTiltingFloor() {
      BuildingHeightPlan plan = BuildingHeightPlan.of(40, 2, 20, 2, 4, 3, 6);

      assertEquals(43, plan.floorY());
      assertEquals(60, plan.roofBaseY());
      assertEquals(66, plan.topY());
      assertEquals(23, plan.heightAboveFloor());
   }

   @Test
   void nonInteriorProfileStillHasDedicatedFloorLevel() {
      net.minecraft.SharedConstants.tryDetectVersion();
      net.minecraft.server.Bootstrap.bootStrap();
      BuildingProfile profile = new BuildingProfile(
         BuildingProfile.Archetype.GENERIC, BuildingProfile.BuildingCategory.GENERIC,
         BuildingProfile.RoofProfile.FLAT, BuildingProfile.ClimateFamily.TEMPERATE,
         2, 4, false, 0, 0, 0, 0, 6);
      BuildingBlueprint blueprint = new BuildingBlueprint(
         "non-interior", 3L, profile, null, 100, 113, 121, 121,
         0, 8, 0, 8, 4, 0, net.minecraft.core.Direction.NORTH, 1);
      var palette = TellusBuildingMaterials.resolvePalette(blueprint);
      assertTrue(!profile.interiorsEnabled());
      assertEquals(palette.floor(), BuildingHeightPlan.selectFloorOrAbove(
         blueprint.floorY(), blueprint.floorY(), palette.floor(), y -> net.minecraft.world.level.block.Blocks.AIR.defaultBlockState()));
      assertEquals(net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), BuildingHeightPlan.selectFloorOrAbove(
         blueprint.floorY() + 1, blueprint.floorY(), palette.floor(), y -> net.minecraft.world.level.block.Blocks.AIR.defaultBlockState()));
   }
}
