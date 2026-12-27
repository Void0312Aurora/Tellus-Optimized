package com.yucareux.tellus.gps.core;

import com.yucareux.tellus.worldgen.global.CubeNetApronResolver;
import com.yucareux.tellus.worldgen.global.CubeNetLayout;
import com.yucareux.tellus.worldgen.global.SphereWorldModel;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GpsCoordinateResolverTest {
   private static final int SIZE = 1024;
   private static final CubeNetLayout LAYOUT = CubeNetLayout.standard(SIZE);
   private static final SphereWorldModel MODEL = model(SIZE);

   @Test
   void chengduKnownGeographicPointRoundTripsAtThreeWorldScales() {
      for (double scale : new double[]{1.0, 3.0, 1000.0}) {
         SphereWorldModel original = SphereWorldModel.forWorldScale(scale);
         int size = original.config().faceBlocks();
         CubeNetLayout layout = CubeNetLayout.standard(size);
         var point = original.continuousForGeo(new SphereWorldModel.GeoPoint(30.5728, 104.0668, 0));
         var planar = layout.toPlanar(new CubeNetLayout.FacePoint(CubeNetLayout.Face.of(point.face()), point.blockX(), point.blockZ()));
         var fix = new GpsCoordinateResolver(size, 64).locate(planar.x(), planar.z(), 0).orElseThrow();
         assertEquals(30.5728, fix.latitude(), 1.0E-7);
         assertLongitude(104.0668, fix.longitude(), 1.0E-7);
         assertTrue(Double.isFinite(fix.bearingDegrees()));
      }
   }

   @Test
   void everyFaceAtMultipleServerSizesMatchesTheAuthoritativeSphere() {
      for (int size : new int[]{256, 1024, 3_336_192, 10_008_576}) {
         SphereWorldModel model = model(size);
         CubeNetLayout layout = CubeNetLayout.standard(size);
         var resolver = new GpsCoordinateResolver(size, 64);
         for (var face : CubeNetLayout.Face.values()) {
            var point = new CubeNetLayout.FacePoint(face, size * 0.3125 + 0.125, size * 0.6875 + 0.375);
            var planar = layout.toPlanar(point);
            var expected = model.exactSurfacePoint(face.index(), point.u(), point.v());
            var fix = resolver.locate(planar.x(), planar.z(), 137).orElseThrow();
            assertEquals(expected.latitude(), fix.latitude(), 1.0E-7, face.name());
            assertLongitude(expected.longitude(), fix.longitude(), 1.0E-7);
            assertTrue(Double.isFinite(fix.bearingDegrees()));
         }
      }
   }

   @Test
   void minecraftYawIsRotatedIntoTrueCompassAtAnEquatorialFaceCenter() {
      var planar = LAYOUT.toPlanar(new CubeNetLayout.FacePoint(CubeNetLayout.Face.POS_X, SIZE * 0.5, SIZE * 0.5));
      var resolver = new GpsCoordinateResolver(SIZE, 64);
      float[] yaw = {0, 90, 180, 270};
      double[] expected = {270, 0, 90, 180};
      for (int i = 0; i < yaw.length; i++) {
         var fix = resolver.locate(planar.x(), planar.z(), yaw[i]).orElseThrow();
         assertBearing(expected[i], fix.bearingDegrees(), 0.001);
      }
   }

   @Test
   void headingsOnAllFacesMatchAnIndependentSmallForwardGeographicDisplacement() {
      var resolver = new GpsCoordinateResolver(SIZE, 64);
      for (var face : CubeNetLayout.Face.values()) {
         var point = new CubeNetLayout.FacePoint(face, 351.125, 683.375);
         var planar = LAYOUT.toPlanar(point);
         var placement = LAYOUT.placement(face);
         var start = MODEL.exactSurfacePoint(face.index(), point.u(), point.v());
         for (float yaw : new float[]{0, 37, 90, 181, -123}) {
            double radians = Math.toRadians(yaw);
            double dx = -Math.sin(radians), dz = Math.cos(radians);
            double du = placement.uAxisX() * dx + placement.uAxisZ() * dz;
            double dv = placement.vAxisX() * dx + placement.vAxisZ() * dz;
            var ahead = MODEL.exactSurfacePoint(face.index(), point.u() + du * 0.01, point.v() + dv * 0.01);
            var fix = resolver.locate(planar.x(), planar.z(), yaw).orElseThrow();
            assertBearing(initialBearing(start, ahead), fix.bearingDegrees(), 0.02);
         }
      }
   }

   @Test
   void realApronPositionsResolveTheirCanonicalGeographyAndRotatedHeading() {
      var resolver = new GpsCoordinateResolver(SIZE, 64);
      List<ApronFixture> fixtures = apronFixtures();
      assertTrue(fixtures.size() >= 4, "exercise several actual cut strips");
      boolean rotated = false;
      for (var fixture : fixtures) {
         var address = fixture.address();
         var transform = fixture.transform();
         rotated |= transform.m00() != 1 || transform.m01() != 0 || transform.m10() != 0 || transform.m11() != 1;
         var expected = MODEL.exactSurfacePoint(address.targetFace().index(), address.targetU(), address.targetV());
         for (float yaw : new float[]{0, 47, -90}) {
            var fix = resolver.locate(fixture.planar().x(), fixture.planar().z(), yaw).orElseThrow();
            assertEquals(expected.latitude(), fix.latitude(), 1.0E-7);
            assertLongitude(expected.longitude(), fix.longitude(), 1.0E-7);
            double radians = Math.toRadians(yaw), dx = -Math.sin(radians), dz = Math.cos(radians);
            double du = transform.m00() * dx + transform.m01() * dz;
            double dv = transform.m10() * dx + transform.m11() * dz;
            var ahead = MODEL.exactSurfacePoint(address.targetFace().index(),
               address.targetU() + du * 0.01, address.targetV() + dv * 0.01);
            assertBearing(initialBearing(expected, ahead), fix.bearingDegrees(), 0.02);
         }
      }
      assertTrue(rotated, "at least one tested apron must rotate planar directions");
   }

   @Test
   void canonicalAndApronRepresentationsOfTheSamePoseAgreeAfterYawTransport() {
      var resolver = new GpsCoordinateResolver(SIZE, 64);
      for (var fixture : apronFixtures()) {
         var address = fixture.address();
         var transform = fixture.transform();
         var canonical = LAYOUT.toPlanar(new CubeNetLayout.FacePoint(address.targetFace(), address.targetU(), address.targetV()));
         var placement = LAYOUT.placement(address.targetFace());
         float sourceYaw = 23;
         double radians = Math.toRadians(sourceYaw), dx = -Math.sin(radians), dz = Math.cos(radians);
         double du = transform.m00() * dx + transform.m01() * dz;
         double dv = transform.m10() * dx + transform.m11() * dz;
         double targetX = placement.uAxisX() * du + placement.vAxisX() * dv;
         double targetZ = placement.uAxisZ() * du + placement.vAxisZ() * dv;
         float targetYaw = (float)Math.toDegrees(Math.atan2(-targetX, targetZ));
         var proxyFix = resolver.locate(fixture.planar().x(), fixture.planar().z(), sourceYaw).orElseThrow();
         var canonicalFix = resolver.locate(canonical.x(), canonical.z(), targetYaw).orElseThrow();
         assertEquals(canonicalFix.latitude(), proxyFix.latitude(), 1.0E-7);
         assertLongitude(canonicalFix.longitude(), proxyFix.longitude(), 1.0E-7);
         assertBearing(canonicalFix.bearingDegrees(), proxyFix.bearingDegrees(), 0.001);
      }
   }

   @Test
   void zeroApronKeepsCanonicalPositionsAndRejectsCutStripProxies() {
      var resolver = new GpsCoordinateResolver(SIZE, 0);
      var planar = LAYOUT.toPlanar(new CubeNetLayout.FacePoint(CubeNetLayout.Face.POS_X, 351.125, 683.375));
      assertTrue(resolver.locate(planar.x(), planar.z(), 0).isPresent());
      var proxy = apronFixtures().get(0).planar();
      assertTrue(resolver.locate(proxy.x(), proxy.z(), 0).isEmpty());
   }

   @Test
   void normalizedFaceCoordinatesAreScaleInvariant() {
      GpsCoordinateResolver.Fix reference = null;
      for (int size : new int[]{256, 1024, 4096}) {
         var layout = CubeNetLayout.standard(size);
         var planar = layout.toPlanar(new CubeNetLayout.FacePoint(CubeNetLayout.Face.NEG_Z, size * 0.375, size * 0.625));
         var fix = new GpsCoordinateResolver(size, 64).locate(planar.x(), planar.z(), 37).orElseThrow();
         if (reference != null) {
            assertEquals(reference.latitude(), fix.latitude(), 1.0E-7);
            assertLongitude(reference.longitude(), fix.longitude(), 1.0E-7);
            assertBearing(reference.bearingDegrees(), fix.bearingDegrees(), 0.001);
         }
         reference = fix;
      }
   }

   @Test
   void integerGridPositionsOnAllFacesRemainValidWithoutGeographicOwnerRoundTrip() {
      for (int size : new int[]{256, 1024, 4096}) {
         var layout = CubeNetLayout.standard(size);
         var model = model(size);
         for (int apronWidth : new int[]{0, 64}) {
            var resolver = new GpsCoordinateResolver(size, apronWidth);
            for (var face : CubeNetLayout.Face.values()) for (int offset : new int[]{-1, 0, 1}) {
               double u = size * 0.375 + offset, v = size * 0.625 - offset;
               var planar = layout.toPlanar(new CubeNetLayout.FacePoint(face, u, v));
               var fix = resolver.locate(planar.x(), planar.z(), 37).orElseThrow();
               var expected = model.exactSurfacePoint(face.index(), u, v);
               assertEquals(expected.latitude(), fix.latitude(), 1.0E-8, face.name());
               assertLongitude(expected.longitude(), fix.longitude(), 1.0E-8);
               assertTrue(Double.isFinite(fix.bearingDegrees()));
            }
         }
      }
   }

   @Test
   void exactPolesRetainCoordinatesWithUndefinedHeadingAndNearPolesRemainFinite() {
      var resolver = new GpsCoordinateResolver(SIZE, 64);
      for (var face : new CubeNetLayout.Face[]{CubeNetLayout.Face.POS_Y, CubeNetLayout.Face.NEG_Y}) {
         var planar = LAYOUT.toPlanar(new CubeNetLayout.FacePoint(face, SIZE * 0.5, SIZE * 0.5));
         var fix = resolver.locate(planar.x(), planar.z(), 17).orElseThrow();
         assertEquals(face == CubeNetLayout.Face.POS_Y ? 90.0 : -90.0, fix.latitude(), 1.0E-8);
         assertTrue(Double.isFinite(fix.longitude()));
         assertTrue(Double.isNaN(fix.bearingDegrees()));
      }
      for (double latitude : new double[]{89.9, -89.9}) {
         var coordinate = MODEL.continuousForGeo(new SphereWorldModel.GeoPoint(latitude, 123, 0));
         var planar = LAYOUT.toPlanar(new CubeNetLayout.FacePoint(CubeNetLayout.Face.of(coordinate.face()), coordinate.blockX(), coordinate.blockZ()));
         var fix = resolver.locate(planar.x(), planar.z(), 17).orElseThrow();
         assertEquals(latitude, fix.latitude(), 1.0E-7);
         assertTrue(Double.isFinite(fix.bearingDegrees()));
      }
   }

   @Test
   void dateLineDoesNotCreateALongitudeOrHeadingDiscontinuity() {
      var resolver = new GpsCoordinateResolver(SIZE, 64);
      for (double longitude : new double[]{179.9, 180.0, -179.9}) {
         var coordinate = MODEL.continuousForGeo(new SphereWorldModel.GeoPoint(11.25, longitude, 0));
         var planar = LAYOUT.toPlanar(new CubeNetLayout.FacePoint(CubeNetLayout.Face.of(coordinate.face()), coordinate.blockX(), coordinate.blockZ()));
         var fix = resolver.locate(planar.x(), planar.z(), 0).orElseThrow();
         assertEquals(11.25, fix.latitude(), 1.0E-7);
         assertLongitude(longitude, fix.longitude(), 1.0E-7);
         assertTrue(Double.isFinite(fix.bearingDegrees()));
      }
   }

   @Test
   void nonfinitePlayerInputsAndUnmappedNetPointsReturnEmpty() {
      var resolver = new GpsCoordinateResolver(SIZE, 64);
      for (double invalid : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
         assertTrue(resolver.locate(invalid, 0, 0).isEmpty());
         assertTrue(resolver.locate(0, invalid, 0).isEmpty());
      }
      for (float invalid : new float[]{Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
         assertTrue(resolver.locate(500, 500, invalid).isEmpty());
      }
      assertTrue(resolver.locate(SIZE * 20.0, SIZE * 20.0, 0).isEmpty());
      assertTrue(resolver.locate(Double.MAX_VALUE, -Double.MAX_VALUE, 0).isEmpty());
      var corner = LAYOUT.toPlanarUnbounded(new CubeNetLayout.FacePoint(CubeNetLayout.Face.POS_X, -24.25, -24.25));
      assertTrue(resolver.locate(corner.x(), corner.z(), 0).isEmpty());
   }

   @Test
   void invalidLayoutValuesAreRejectedBeforeUse() {
      for (int size : new int[]{0, -16, 15, 17}) {
         assertThrows(IllegalArgumentException.class, () -> new GpsCoordinateResolver(size, 0));
      }
      for (int width : new int[]{-16, 1, 17, SIZE + 16}) {
         assertThrows(IllegalArgumentException.class, () -> new GpsCoordinateResolver(SIZE, width));
      }
   }

   @Test
   void yawWrappingAndOppositeDirectionsHaveConsistentBearings() {
      var resolver = new GpsCoordinateResolver(SIZE, 64);
      var planar = LAYOUT.toPlanar(new CubeNetLayout.FacePoint(CubeNetLayout.Face.POS_Z, 351.125, 683.375));
      double expected = resolver.locate(planar.x(), planar.z(), 37).orElseThrow().bearingDegrees();
      for (float yaw : new float[]{37 - 720, 37 + 360, 37 + 36000}) {
         assertBearing(expected, resolver.locate(planar.x(), planar.z(), yaw).orElseThrow().bearingDegrees(), 0.001);
      }
      assertBearing((expected + 180.0) % 360.0,
         resolver.locate(planar.x(), planar.z(), 217).orElseThrow().bearingDegrees(), 0.001);
   }

   @Test
   void playerFractionalPositionIsPreservedWithoutBlockCenterSnapping() {
      var resolver = new GpsCoordinateResolver(SIZE, 64);
      var first = LAYOUT.toPlanar(new CubeNetLayout.FacePoint(CubeNetLayout.Face.POS_X, 351.125, 683.375));
      var second = LAYOUT.toPlanar(new CubeNetLayout.FacePoint(CubeNetLayout.Face.POS_X, 351.25, 683.375));
      var a = resolver.locate(first.x(), first.z(), 0).orElseThrow();
      var b = resolver.locate(second.x(), second.z(), 0).orElseThrow();
      assertTrue(Math.abs(a.longitude() - b.longitude()) > 1.0E-7);
      var expected = MODEL.exactSurfacePoint(CubeNetLayout.Face.POS_X.index(), 351.125, 683.375);
      assertEquals(expected.latitude(), a.latitude(), 1.0E-8);
      assertLongitude(expected.longitude(), a.longitude(), 1.0E-8);
   }

   @Test
   void nearFaceEdgeUsesTheAvailableSurfaceDerivative() {
      var resolver = new GpsCoordinateResolver(SIZE, 64);
      var point = new CubeNetLayout.FacePoint(CubeNetLayout.Face.POS_X, 0.00001, 683.375);
      var planar = LAYOUT.toPlanar(point);
      var fix = resolver.locate(planar.x(), planar.z(), 0).orElseThrow();
      assertTrue(Double.isFinite(fix.bearingDegrees()));
      assertEquals(MODEL.exactSurfacePoint(point.face().index(), point.u(), point.v()).latitude(), fix.latitude(), 1.0E-7);
   }

   @Test
   void fixAllowsUndefinedHeadingButRejectsInvalidCoordinatesAndInfiniteBearing() {
      assertTrue(Double.isNaN(new GpsCoordinateResolver.Fix(90, 0, Double.NaN).bearingDegrees()));
      assertThrows(IllegalArgumentException.class, () -> new GpsCoordinateResolver.Fix(Double.NaN, 0, 0));
      assertThrows(IllegalArgumentException.class, () -> new GpsCoordinateResolver.Fix(91, 0, 0));
      assertThrows(IllegalArgumentException.class, () -> new GpsCoordinateResolver.Fix(0, 181, 0));
      assertThrows(IllegalArgumentException.class, () -> new GpsCoordinateResolver.Fix(0, 0, 360));
      assertThrows(IllegalArgumentException.class, () -> new GpsCoordinateResolver.Fix(0, 0, Double.POSITIVE_INFINITY));
   }

   private static SphereWorldModel model(int size) {
      return new SphereWorldModel(new SphereWorldModel.Config(
         Math.PI * SphereWorldModel.EARTH_RADIUS_METERS * 0.5 / size, size, 16, 3, 0.25));
   }

   private static List<ApronFixture> apronFixtures() {
      var resolver = new CubeNetApronResolver(LAYOUT, 64);
      List<ApronFixture> result = new ArrayList<>();
      for (var face : CubeNetLayout.Face.values()) for (var side : CubeNetLayout.Side.values()) {
         if (LAYOUT.arePlanarNeighbors(face, side)) continue;
         double edge = SIZE * 0.37 + 0.25;
         double u = side == CubeNetLayout.Side.WEST ? -24.25 : side == CubeNetLayout.Side.EAST ? SIZE + 24.25 : edge;
         double v = side == CubeNetLayout.Side.NORTH ? -24.25 : side == CubeNetLayout.Side.SOUTH ? SIZE + 24.25 : edge;
         var planar = LAYOUT.toPlanarUnbounded(new CubeNetLayout.FacePoint(face, u, v));
         var address = resolver.resolve(planar.x(), planar.z()).orElse(null);
         if (address == null) continue;
         var chunk = resolver.resolveChunk(Math.floorDiv((int)Math.floor(planar.x()), 16),
            Math.floorDiv((int)Math.floor(planar.z()), 16)).orElse(null);
         if (chunk != null) result.add(new ApronFixture(planar, address, chunk));
      }
      assertFalse(result.isEmpty(), "test fixtures must contain real native apron chunks");
      return result;
   }

   private static double initialBearing(SphereWorldModel.GeoPoint from, SphereWorldModel.GeoPoint to) {
      double lat1 = Math.toRadians(from.latitude()), lat2 = Math.toRadians(to.latitude());
      double delta = Math.toRadians(to.longitude() - from.longitude());
      double east = Math.sin(delta) * Math.cos(lat2);
      double north = Math.cos(lat1) * Math.sin(lat2) - Math.sin(lat1) * Math.cos(lat2) * Math.cos(delta);
      return (Math.toDegrees(Math.atan2(east, north)) + 360.0) % 360.0;
   }

   private static void assertBearing(double expected, double actual, double tolerance) {
      assertTrue(Double.isFinite(actual));
      assertEquals(0.0, angularDifference(expected, actual), tolerance, "bearing expected " + expected + " actual " + actual);
   }

   private static void assertLongitude(double expected, double actual, double tolerance) {
      assertEquals(0.0, angularDifference(expected, actual), tolerance);
   }

   private static double angularDifference(double first, double second) {
      return Math.abs(((first - second + 540.0) % 360.0) - 180.0);
   }

   private record ApronFixture(CubeNetLayout.PlanarPoint planar, CubeNetApronResolver.ApronAddress address,
      CubeNetApronResolver.ChunkProjection transform) { }
}
