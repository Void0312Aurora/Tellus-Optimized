package com.yucareux.tellus.worldgen.global;

import com.yucareux.tellus.world.data.osm.RoadClass;
import com.yucareux.tellus.world.data.osm.RoadFeature;
import com.yucareux.tellus.world.data.osm.RoadMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Plans a complete road overlay before changing any blocks. Each physical deck
 * is retained, including roads below bridges. Conflicts at the same XYZ have a
 * stable winner, independent of source/iteration order. Terrain heights passed
 * here must come from the immutable terrain sampler, never a decorated chunk's
 * heightmap.
 */
public final class CubeNetRoadOverlay<T> {
   public static final int ROAD_HEADROOM = 5;
   public static final int TUNNEL_INTERIOR_HEIGHT = 6;

   private final Map<CubeNetFeatureRasterizer.FaceCell, NavigableMap<Integer, Candidate<T>>> columns = new HashMap<>();
   private final Map<RoadFeature, String> roadKeys = new IdentityHashMap<>();

   public void add(CubeNetFeatureRasterizer.FaceCell cell, RoadFeature road,
      int terrainSurfaceY, int deckY, T pavement, boolean marking) {
      Objects.requireNonNull(cell, "cell");
      Objects.requireNonNull(road, "road");
      Objects.requireNonNull(pavement, "pavement");
      String key = this.roadKeys.computeIfAbsent(road, CubeNetRoadOverlay::roadKey);
      Candidate<T> incoming = new Candidate<>(road, key, terrainSurfaceY, deckY, pavement, marking);
      NavigableMap<Integer, Candidate<T>> decks = this.columns.computeIfAbsent(cell, ignored -> new TreeMap<>());
      Candidate<T> previous = decks.get(deckY);
      if (previous == null || preferred(incoming, previous)) {
         decks.put(deckY, incoming);
      } else if (previous.key().equals(key) && marking && !previous.marking()) {
         decks.put(deckY, new Candidate<>(previous.road(), key, previous.terrainY(),
            previous.deckY(), previous.pavement(), true));
      }
   }

   /** All excavation precedes support/fill, and every deck is laid down last. */
   public void render(Writer<T> writer, Palette<T> palette, int minY, int maxYExclusive) {
      Objects.requireNonNull(writer, "writer");
      Objects.requireNonNull(palette, "palette");
      if (minY >= maxYExclusive) throw new IllegalArgumentException("empty build height");
      List<CubeNetFeatureRasterizer.FaceCell> cells = new ArrayList<>(this.columns.keySet());
      cells.sort(Comparator.comparingInt(CubeNetFeatureRasterizer.FaceCell::face)
         .thenComparingInt(CubeNetFeatureRasterizer.FaceCell::x)
         .thenComparingInt(CubeNetFeatureRasterizer.FaceCell::z));

      // Excavate only the required road interior. A crossing deck is protected
      // even when the input contains contradictory or incomplete layer data.
      for (var cell : cells) {
         var decks = this.columns.get(cell);
         for (var candidate : decks.values()) {
            if (!inBuildHeight(candidate.deckY(), minY, maxYExclusive)) continue;
            boolean tunnel = candidate.road().mode() == RoadMode.TUNNEL;
            boolean terrainCut = candidate.road().mode() != RoadMode.TUNNEL
               && candidate.deckY() < candidate.terrainY();
            if (!tunnel && !terrainCut) continue;
            int upper = Math.min(maxYExclusive - 1, candidate.deckY() + TUNNEL_INTERIOR_HEIGHT);
            if (!tunnel) upper = Math.min(upper, candidate.terrainY());
            for (int y = Math.max(minY, candidate.deckY() + 1); y <= upper; y++) {
               if (!decks.containsKey(y)) writer.set(cell, y, palette.air());
            }
         }
      }

      for (var cell : cells) {
         var decks = this.columns.get(cell);
         for (var candidate : decks.values()) {
            if (!inBuildHeight(candidate.deckY(), minY, maxYExclusive)
               || candidate.deckY() <= candidate.terrainY() + 1) continue;
            boolean bridge = candidate.road().mode() == RoadMode.BRIDGE;
            boolean approach = candidate.road().mode() == RoadMode.NORMAL;
            if (!bridge && !approach) continue;
            if (bridge && (Math.floorMod(cell.x(), 8) != 0 || Math.floorMod(cell.z(), 8) != 0)) continue;
            int lower = Math.max(minY, candidate.terrainY() + 1);
            int upper = Math.min(maxYExclusive - 1, candidate.deckY() - 1);
            // Skip the whole pillar/embankment column rather than leaving a
            // dangling partial pillar inside the lower carriageway's clearance.
            if (blocksLowerRoad(decks, candidate, lower, upper)) continue;
            T fill = bridge ? palette.support() : palette.embankment();
            for (int y = lower; y <= upper; y++) writer.set(cell, y, fill);
         }
      }

      for (var cell : cells) {
         for (var candidate : this.columns.get(cell).values()) {
            if (inBuildHeight(candidate.deckY(), minY, maxYExclusive)) {
               writer.set(cell, candidate.deckY(), candidate.marking() ? palette.marking() : candidate.pavement());
            }
         }
      }
   }

   private static <T> boolean blocksLowerRoad(NavigableMap<Integer, Candidate<T>> decks,
      Candidate<T> upperRoad, int fillMin, int fillMax) {
      for (Candidate<T> lower : decks.headMap(upperRoad.deckY(), false).values()) {
         int clearanceTop = lower.deckY() + ROAD_HEADROOM;
         if (lower.deckY() <= fillMax && clearanceTop >= fillMin) return true;
      }
      return false;
   }

   private static boolean inBuildHeight(int y, int minY, int maxYExclusive) {
      return y >= minY && y < maxYExclusive;
   }

   private static boolean preferred(Candidate<?> incoming, Candidate<?> previous) {
      int mode = Integer.compare(incoming.road().mode().priority(), previous.road().mode().priority());
      if (mode != 0) return mode > 0;
      int kind = Integer.compare(classPriority(incoming.road().roadClass()), classPriority(previous.road().roadClass()));
      if (kind != 0) return kind > 0;
      return incoming.key().compareTo(previous.key()) < 0;
   }

   private static int classPriority(RoadClass roadClass) {
      return switch (roadClass) {
         case MAIN -> 3;
         case NORMAL -> 2;
         case DIRT -> 1;
      };
   }

   private static String roadKey(RoadFeature road) {
      StringBuilder key = new StringBuilder().append(road.wayId()).append('|')
         .append(road.mode()).append('|').append(road.bridgeLevel()).append('|')
         .append(road.roadClass()).append('|').append(road.highwayTag()).append('|')
         .append(road.roadSurface()).append('|').append(road.subclass()).append('|')
         .append(road.widthMeters()).append('|').append(road.lanes()).append('|')
         .append(road.laneMarkings());
      // Include geometry: one source way can contain several independently
      // styled/scoped pieces and must not be identified by wayId alone.
      for (int i = 0; i < road.pointCount(); i++) {
         key.append('|').append(Double.toHexString(road.lonAt(i))).append(',')
            .append(Double.toHexString(road.latAt(i)));
      }
      return key.toString();
   }

   @FunctionalInterface
   public interface Writer<T> {
      void set(CubeNetFeatureRasterizer.FaceCell cell, int y, T state);
   }

   public record Palette<T>(T air, T support, T embankment, T marking) {
      public Palette {
         Objects.requireNonNull(air, "air");
         Objects.requireNonNull(support, "support");
         Objects.requireNonNull(embankment, "embankment");
         Objects.requireNonNull(marking, "marking");
      }
   }

   private record Candidate<T>(RoadFeature road, String key, int terrainY,
      int deckY, T pavement, boolean marking) { }
}
