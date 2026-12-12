package dev.portalix.client.portal.scene;

import dev.portalix.api.PortalEndpoint;
import dev.portalix.client.portal.clip.PortalCullPlane;
import dev.portalix.portal.PortalLink;
import dev.portalix.portal.PortalViewLimits;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.jspecify.annotations.Nullable;

final class PortalScenePlanner {
  private final PortalScreenVisibility visibility = new PortalScreenVisibility();
  private final ResourceKey<Level> dimension;
  private final ToIntFunction<PortalLink> previewRadius;
  private final Vec3 rootOrigin;
  private final @Nullable PortalLink cameraView;
  private final BiFunction<Vec3, Double, List<PortalLink>> links;
  private final double range;
  private final Matrix4fc projection;
  private final Matrix4f viewEffects;
  private final double rangeSquared;
  private final Predicate<PortalEndpoint> primaryVisible;

  private PortalScenePlanner(
      ResourceKey<Level> dimension, Quaternionfc rootOrientation, Matrix4fc projection,
      Matrix4fc modelView, BiFunction<Vec3, Double, List<PortalLink>> links, double range,
      Predicate<PortalEndpoint> primaryVisible,
      Vec3 rootOrigin, @Nullable PortalLink cameraView, ToIntFunction<PortalLink> previewRadius) {
    this.dimension = dimension;
    this.previewRadius = previewRadius;
    this.cameraView = cameraView;
    this.rootOrigin = rootOrigin;
    this.links = links;
    this.range = range;
    this.projection = projection;
    viewEffects = new Matrix4f(modelView).rotate(rootOrientation);
    rangeSquared = range * range;
    this.primaryVisible = primaryVisible;
  }

  static List<View> plan(
      ResourceKey<Level> dimension, Vec3 rootPosition, Quaternionfc rootOrientation, Matrix4fc projection,
      Matrix4fc modelView, BiFunction<Vec3, Double, List<PortalLink>> links, double range,
      Predicate<PortalEndpoint> primaryVisible, int recursionDepth,
      Vec3 rootOrigin, @Nullable PortalLink cameraView, ToIntFunction<PortalLink> previewRadius) {
    return new PortalScenePlanner(dimension, rootOrientation, projection, modelView, links, range,
        primaryVisible, rootOrigin, cameraView, previewRadius)
        .plan(rootPosition, rootOrientation, modelView, recursionDepth);
  }

  private List<View> plan(Vec3 rootPosition, Quaternionfc rootOrientation, Matrix4fc modelView, int recursionDepth) {
    var views = new ArrayList<View>();
    var parents = new ArrayList<View>();
    collectViews(List.of(), rootPosition, rootOrientation, modelView, PortalScreenVisibility.SCREEN, parents, views);
    views.addAll(0, parents);
    var childView = new Matrix4f();
    for (int depth = 1; depth <= recursionDepth && !parents.isEmpty(); depth++) {
      var children = new ArrayList<View>();
      for (var parent : parents) {
        childView.rotation(new Quaternionf(parent.orientation()).conjugate()).mulLocal(viewEffects);
        collectViews(parent.path(), parent.position(), parent.orientation(),
            childView, parent.bounds(), children, views);
      }
      views.addAll(0, children);
      parents = children;
    }
    return views;
  }

  private void collectViews(
      List<PortalLink> path, Vec3 parentPosition, Quaternionfc parentOrientation, Matrix4fc modelView,
      PortalScreenVisibility.Bounds parentBounds, List<View> visible, List<View> hidden) {
    var origin = path.isEmpty() ? rootOrigin : PortalViewLimits.origin(path.getLast().exit().endpoint());
    var viewThrough = path.isEmpty() ? cameraView : path.getLast();
    int radius = viewThrough == null ? 0 : previewRadius.applyAsInt(viewThrough);
    var candidates = links.apply(origin, viewThrough == null ? range : radius * 16.0);
    if (candidates.isEmpty()) return;
    var exitPlane = path.isEmpty() ? null : PortalCullPlane.of(path.getLast().exit().endpoint());
    var viewProjection = new Matrix4f(projection).mul(modelView);
    for (var link : candidates) {
      var entrance = link.entrance().endpoint();
      if (!entrance.dimension().equals(dimension)
          || !link.exit().endpoint().dimension().equals(dimension)) continue;
      if (!path.isEmpty() && path.getLast().exit().equals(link.entrance())) continue;
      if (viewThrough == null) {
        if (parentPosition.distanceToSqr(entrance.center()) > rangeSquared) continue;
      } else if (!PortalViewLimits.containsEntrance(origin, entrance, radius)) continue;
      var bounds = visibility.project(entrance, parentPosition, viewProjection, parentBounds, exitPlane);
      if (bounds != null && path.isEmpty() && !primaryVisible.test(entrance)) bounds = null;
      if (!path.isEmpty() && bounds == null) continue;
      var child = new ArrayList<>(path);
      child.add(link);
      var transform = link.transform();
      var view = new View(List.copyOf(child), bounds, transform.point(parentPosition),
          transform.rotation().mul(parentOrientation));
      if (bounds == null) hidden.add(view);
      else visible.add(view);
    }
  }

  record View(
      List<PortalLink> path, PortalScreenVisibility.Bounds bounds, Vec3 position,
      Quaternionf orientation) {
    PortalLink link() {
      return path.getLast();
    }
  }
}
