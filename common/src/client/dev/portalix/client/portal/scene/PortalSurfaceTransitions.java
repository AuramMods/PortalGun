package dev.portalix.client.portal.scene;

import dev.portalix.api.PortalEndpoint;
import dev.portalix.client.portal.render.PortalOpeningAnimation;
import dev.portalix.portal.PortalLink;
import dev.portalix.portal.PortalRoutes;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class PortalSurfaceTransitions {
  record Surface(List<PortalLink> parent, PortalEndpoint entrance) {}

  private static final class Transition {
    final PortalOpeningAnimation animation = new PortalOpeningAnimation(0, false);
    long lastFrame;
  }

  private Map<Surface, Transition> transitions = new HashMap<>();

  void beginFrame(long frame) {
    transitions.values().removeIf(transition -> transition.lastFrame < frame - 1);
  }

  float unlinkedOpacity(List<PortalLink> parent, PortalEndpoint entrance, boolean hasImage,
      int recursionDepth, long frame, double time) {
    var key = new Surface(parent, entrance);
    if (!hasImage && parent.size() > recursionDepth) {
      var boundary = transitions.computeIfAbsent(key, ignored -> new Transition());
      boundary.lastFrame = frame;
      boundary.animation.link(false, time);
      return 1;
    }
    var transition = transitions.get(key);
    if (!hasImage) {
      if (transition != null) transition.lastFrame = frame;
      return 1;
    }
    if (transition == null) return 0;
    transition.lastFrame = frame;
    transition.animation.link(true, time);
    float opacity = transition.animation.unlinkedOpacity(time);
    if (opacity == 0) transitions.remove(key);
    return opacity;
  }

  void changeCameraSpace(PortalLink crossing) {
    if (transitions.isEmpty()) return;
    var rebased = new HashMap<Surface, Transition>();
    transitions.forEach((surface, transition) ->
        rebased.put(new Surface(PortalRoutes.afterCrossing(surface.parent, crossing), surface.entrance), transition));
    transitions = rebased;
  }

  void clear() {
    transitions.clear();
  }
}
