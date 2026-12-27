package com.yucareux.tellus.worldgen.building;

import com.yucareux.tellus.world.data.osm.OsmBuildingFeature;
import java.util.function.IntFunction;

/**
 * Shared vertical plan for Cube-Net building rasterization.
 *
 * <p>The sampled foundation is kept separate from the finished floor: OSM
 * min_height raises the floor above the foundation, while the profile still
 * gets enough room for its declared storeys and roof.</p>
 */
public record BuildingHeightPlan(int baseY, int floorY, int roofBaseY, int topY) {
   public static BuildingHeightPlan forBuilding(
      int baseY, OsmBuildingFeature feature, BuildingProfile profile, double worldScale
   ) {
      return of(
         baseY,
         TellusBuildingProfiles.minHeightBlocks(feature, worldScale),
         TellusBuildingProfiles.heightBlocks(feature, worldScale),
         profile.floorCount(),
         profile.storeyHeightBlocks(),
         profile.parapetHeight(),
         profile.roofRise()
      );
   }

   static BuildingHeightPlan of(
      int baseY, int minHeightBlocks, int heightBlocks, int floorCount,
      int storeyHeightBlocks, int parapetHeight, int roofRise
   ) {
      int minHeight = Math.max(0, minHeightBlocks);
      int nominalHeight = Math.max(3, heightBlocks);
      int floor = baseY + minHeight + 1;
      int profileRoof = floor + Math.max(1, floorCount) * Math.max(1, storeyHeightBlocks);
      int roof = Math.max(baseY + nominalHeight, profileRoof);
      int top = roof + Math.max(0, Math.max(parapetHeight, roofRise));
      return new BuildingHeightPlan(baseY, floor, roof, Math.max(roof, top));
   }

   public static <T> T selectFloorOrAbove(
      int y, int floorY, T floorState, IntFunction<T> aboveState
   ) {
      return y == floorY ? floorState : aboveState.apply(y);
   }

   public int heightAboveFloor() {
      return this.topY - this.floorY;
   }
}
