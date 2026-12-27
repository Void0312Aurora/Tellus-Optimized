package com.yucareux.tellus.gps.core;

import com.yucareux.tellus.worldgen.global.CubeNetApronResolver;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import java.util.Optional;

/**
 * Pure, immutable GPS conversion for the server's fixed Cube-Net layout.
 * No Minecraft world or SphereClientState is consulted. Positions are
 * continuous player coordinates: no floor or half-block offset is applied.
 *
 * <p>Geodetic latitude/longitude use Tellus's reference sphere with WGS84-style
 * degree coordinates, not an independent Mercator approximation. A true bearing
 * is clockwise from local geographic north, in [0, 360). Minecraft yaw first
 * becomes a planar tangent, then passes through the face/apron rotation and the
 * differential of the actual sphere mapping.</p>
 *
 * <p>Unresolved net edges, vertices, overlapping/mixed apron chunks and
 * nonfinite inputs produce no fix. At exact geographic poles the coordinates
 * remain valid and bearingDegrees is NaN, because north has no unique
 * direction there. Ordinary near-pole points retain a finite bearing.</p>
 */
public final class GpsCoordinateResolver {
   private static final double POLE_COSINE_EPSILON = 1.0E-12;
   private final SphereWorldModel model;
   private final CubeNetLayout layout;
   private final CubeNetApronResolver apron;

   /**
    * @param faceSize server payload face size, a positive multiple of 16
    * @param apronBlocks server payload apron width, zero or a multiple of 16
    * @throws IllegalArgumentException for invalid/unconfigured layout values
    */
   public GpsCoordinateResolver(int faceSize, int apronBlocks) {
      if (faceSize < 16 || faceSize % 16 != 0) {
         throw new IllegalArgumentException("GPS face size must be a positive multiple of 16");
      }
      if (apronBlocks < 0 || apronBlocks > faceSize || apronBlocks % 16 != 0) {
         throw new IllegalArgumentException("GPS apron width must be zero or a chunk-aligned width within the face");
      }
      double nominalScale = Math.PI * SphereWorldModel.EARTH_RADIUS_METERS * 0.5 / faceSize;
      this.model = new SphereWorldModel(new SphereWorldModel.Config(nominalScale, faceSize, 16, 3, 0.25));
      this.layout = CubeNetLayout.standard(faceSize);
      this.apron = apronBlocks == 0 ? null : new CubeNetApronResolver(this.layout, apronBlocks);
   }

   /** Returns a fix without depending on mutable world, registry or client state. */
   public Optional<Fix> locate(double planarX, double planarZ, float yaw) {
      if (!Double.isFinite(planarX) || !Double.isFinite(planarZ) || !Float.isFinite(yaw)) return Optional.empty();
      try {
         Resolved resolved = resolve(planarX, planarZ).orElse(null);
         if (resolved == null) return Optional.empty();
         CubeNetLayout.FacePoint point = resolved.point();
         SphereWorldModel.GeoPoint geo = this.model.exactSurfacePoint(point.face().index(), point.u(), point.v());
         double latitude = Math.toRadians(geo.latitude());
         if (Math.abs(Math.cos(latitude)) <= POLE_COSINE_EPSILON) {
            return Optional.of(new Fix(geo.latitude(), geo.longitude(), Double.NaN));
         }

         double radians = Math.toRadians(yaw % 360.0);
         double dx = -Math.sin(radians), dz = Math.cos(radians);
         double du, dv;
         if (resolved.transform() != null) {
            CubeNetApronResolver.ChunkProjection transform = resolved.transform();
            du = transform.m00() * dx + transform.m01() * dz;
            dv = transform.m10() * dx + transform.m11() * dz;
         } else {
            CubeNetLayout.FacePlacement placement = this.layout.placement(point.face());
            du = placement.uAxisX() * dx + placement.uAxisZ() * dz;
            dv = placement.vAxisX() * dx + placement.vAxisZ() * dz;
         }
         // Stay in this physical face while differentiating; looking up an
         // adjacent planar point instead could cross a cut into a different
         // chart or an empty net gap. At an edge use the available one-sided
         // derivative, never a fabricated flat-world north.
         double step = Math.min(0.25, this.layout.faceSize() * 1.0E-6);
         double ahead = availableStep(point, du, dv, step);
         double behind = availableStep(point, -du, -dv, step);
         if (!(ahead + behind > 0.0)) return Optional.empty();
         SphereWorldModel.GeoPoint plus = this.model.exactSurfacePoint(point.face().index(),
            clamp(point.u() + du * ahead), clamp(point.v() + dv * ahead));
         SphereWorldModel.GeoPoint minus = this.model.exactSurfacePoint(point.face().index(),
            clamp(point.u() - du * behind), clamp(point.v() - dv * behind));
         double[] tangent = displacement(minus, plus);
         double longitude = Math.toRadians(geo.longitude());
         double sinLon = Math.sin(longitude), cosLon = Math.cos(longitude);
         double east = -sinLon * tangent[0] + cosLon * tangent[2];
         double north = -Math.sin(latitude) * cosLon * tangent[0] + Math.cos(latitude) * tangent[1]
            - Math.sin(latitude) * sinLon * tangent[2];
         if (!(Math.hypot(east, north) > 1.0E-16)) return Optional.empty();
         double bearing = (Math.toDegrees(Math.atan2(east, north)) % 360.0 + 360.0) % 360.0;
         return Optional.of(new Fix(geo.latitude(), geo.longitude(), bearing));
      } catch (IllegalArgumentException invalidOrUnresolvedPosition) {
         return Optional.empty();
      }
   }

   /** Geographic degrees and true bearing; NaN bearing means direction is undefined. */
   public record Fix(double latitude, double longitude, double bearingDegrees) {
      public Fix {
         if (!Double.isFinite(latitude) || latitude < -90.0 || latitude > 90.0
            || !Double.isFinite(longitude) || longitude < -180.0 || longitude > 180.0
            || !Double.isNaN(bearingDegrees)
               && (!Double.isFinite(bearingDegrees) || bearingDegrees < 0.0 || bearingDegrees >= 360.0)) {
            throw new IllegalArgumentException("invalid GPS fix");
         }
      }
   }

   /**
    * Geographic positions do not need a storage owner or an Earth-grid view.
    * In particular, Geo -> face inversion can put an exact integer u a few
    * ulps below that integer; validating floor(inverse(u)) would discard a
    * perfectly valid continuous position. Only apron storage provenance needs
    * the actual block/chunk checks below, without a geographic round trip.
    */
   private Optional<Resolved> resolve(double planarX, double planarZ) {
      try {
         return Optional.of(new Resolved(this.layout.fromPlanar(
            new CubeNetLayout.PlanarPoint(planarX, planarZ)), null));
      } catch (IllegalArgumentException outsideCanonicalInterior) {
         // Only a real, unambiguous native apron may supply another owner.
      }
      if (this.apron == null || planarX < Integer.MIN_VALUE || planarX >= Integer.MAX_VALUE
         || planarZ < Integer.MIN_VALUE || planarZ >= Integer.MAX_VALUE) return Optional.empty();
      CubeNetApronResolver.ApronAddress address = this.apron.resolve(planarX, planarZ).orElse(null);
      if (address == null) return Optional.empty();
      int sourceX = (int)Math.floor(planarX), sourceZ = (int)Math.floor(planarZ);
      int chunkX = Math.floorDiv(sourceX, 16), chunkZ = Math.floorDiv(sourceZ, 16);
      CubeNetApronResolver.ChunkProjection transform = this.apron.resolveChunk(chunkX, chunkZ).orElse(null);
      if (transform == null || address.sourceFace() != transform.sourceFace()
         || address.sourceSide() != transform.sourceSide() || address.targetFace() != transform.targetFace()
         || transform.sourceChunkX() != chunkX || transform.sourceChunkZ() != chunkZ
         || Math.floorDiv(address.blockX(), 16) != transform.targetChunkX()
         || Math.floorDiv(address.blockZ(), 16) != transform.targetChunkZ()) {
         return Optional.empty();
      }
      return Optional.of(new Resolved(new CubeNetLayout.FacePoint(
         address.targetFace(), address.targetU(), address.targetV()), transform));
   }

   private record Resolved(CubeNetLayout.FacePoint point, CubeNetApronResolver.ChunkProjection transform) { }

   private double availableStep(CubeNetLayout.FacePoint point, double du, double dv, double limit) {
      if (du > 0.0) limit = Math.min(limit, (this.layout.faceSize() - point.u()) / du);
      if (du < 0.0) limit = Math.min(limit, -point.u() / du);
      if (dv > 0.0) limit = Math.min(limit, (this.layout.faceSize() - point.v()) / dv);
      if (dv < 0.0) limit = Math.min(limit, -point.v() / dv);
      return Math.max(0.0, limit);
   }

   private double clamp(double coordinate) {
      return Math.max(0.0, Math.min(this.layout.faceSize(), coordinate));
   }

   /** Unit-sphere ECEF uses Tellus's Y-up convention. */
   private static double[] displacement(SphereWorldModel.GeoPoint from, SphereWorldModel.GeoPoint to) {
      double fromLat = Math.toRadians(from.latitude()), toLat = Math.toRadians(to.latitude());
      double fromLon = Math.toRadians(from.longitude()), toLon = Math.toRadians(to.longitude());
      return new double[]{
         Math.cos(toLat) * Math.cos(toLon) - Math.cos(fromLat) * Math.cos(fromLon),
         Math.sin(toLat) - Math.sin(fromLat),
         Math.cos(toLat) * Math.sin(toLon) - Math.cos(fromLat) * Math.sin(fromLon)
      };
   }
}
