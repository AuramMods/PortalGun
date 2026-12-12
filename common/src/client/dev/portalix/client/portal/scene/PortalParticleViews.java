package dev.portalix.client.portal.scene;

import dev.portalix.api.PortalEndpoint;
import dev.portalix.portal.geometry.PortalAperture;
import java.util.List;
import net.minecraft.world.phys.Vec3;

final class PortalParticleViews {
  record View(PortalEndpoint exit, Vec3 eye) {}

  // AsyncParticles can query distances while the render thread reuses scenes for other paths.
  private volatile List<View> views = List.of();

  void publish(List<View> frame) {
    views = List.copyOf(frame);
  }

  void clear() {
    views = List.of();
  }

  double distanceSquared(double distance, double x, double y, double z) {
    var frame = views;
    for (int i = 0; i < frame.size(); i++) {
      var view = frame.get(i);
      if (PortalAperture.signedDistance(view.exit(), x, y, z) >= -PortalAperture.PLANE_EPSILON)
        distance = Math.min(distance, view.eye().distanceToSqr(x, y, z));
    }
    return distance;
  }
}
