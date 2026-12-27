package com.yucareux.tellus.worldgen.global;

/**
 * Road dependencies are not ready or changed during planning. The affected road
 * geometry must not be committed. This exception does not schedule a retry.
 */
public final class CubeNetRoadUnavailableException extends RuntimeException {
   public CubeNetRoadUnavailableException(String message) {
      super(message);
   }

   public CubeNetRoadUnavailableException(String message, Throwable cause) {
      super(message, cause);
   }
}
