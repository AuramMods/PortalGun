package dev.portalix.client.portal.scene;

import dev.portalix.api.PortalEndpoint;
import dev.portalix.client.portal.clip.PortalCullPlane;
import java.util.ArrayList;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector4f;

final class PortalScreenVisibility {
  static final Bounds SCREEN = new Bounds(-1, -1, 1, 1);

  // One pair of clip buffers per plan. Only the immutable bounds escape to a view.
  private Polygon polygon = new Polygon();
  private Polygon scratch = new Polygon();
  private final Vector4f plane = new Vector4f();

  Bounds project(
      PortalEndpoint portal, Vec3 cameraPosition, Matrix4fc viewProjection, Bounds parent,
      PortalCullPlane exitPlane) {
    if (parent == null) return null;
    var relative = cameraPosition.subtract(portal.center());
    double distance = relative.dot(portal.normal());
    if (distance < -.15) return null;
    var portalRight = portal.right();
    var normal = portal.normal();
    double inwardW = -normal.x * viewProjection.m03() - normal.y * viewProjection.m13()
        - normal.z * viewProjection.m23();
    if (Math.abs(distance) < .15 && inwardW > 0
        && Math.abs(relative.dot(portalRight)) <= portal.width() / 2
        && Math.abs(relative.dot(portal.up())) <= portal.height() / 2) {
      var eyeOnPortal = cameraPosition.subtract(portal.normal().scale(distance));
      if (exitPlane == null || exitPlane.distance(eyeOnPortal.x, eyeOnPortal.y, eyeOnPortal.z) >= 0)
        return parent;
    }
    polygon.size = 0;
    var rightAxis = portalRight.scale(portal.width() / 2);
    var upAxis = portal.up().scale(portal.height() / 2);
    for (int i = 0; i < 4; i++) {
      var corner =
          portal
              .center()
              .add(i == 0 || i == 3 ? rightAxis.reverse() : rightAxis)
              .add(i < 2 ? upAxis.reverse() : upAxis)
              .subtract(cameraPosition);
      polygon.next().set((float) corner.x, (float) corner.y, (float) corner.z, 1);
    }
    if (exitPlane != null) {
      var relativePlane = exitPlane.relativeTo(cameraPosition);
      if (!clip(plane.set((float) relativePlane.x(), (float) relativePlane.y(),
          (float) relativePlane.z(), (float) relativePlane.offset()), 0)) return null;
    }
    for (int i = 0; i < polygon.size; i++) viewProjection.transform(polygon.vertices.get(i));
    if (!clip(plane.set(0, 0, 0, 1), 1.0e-5F)
        || !clip(plane.set(1, 0, 0, (float) -parent.left), 0)
        || !clip(plane.set(-1, 0, 0, (float) parent.right), 0)
        || !clip(plane.set(0, 1, 0, (float) -parent.bottom), 0)
        || !clip(plane.set(0, -1, 0, (float) parent.top), 0)) return null;
    double left = 1, bottom = 1, right = -1, top = -1;
    for (int i = 0; i < polygon.size; i++) {
      var vertex = polygon.vertices.get(i);
      double x = vertex.x / vertex.w, y = vertex.y / vertex.w;
      left = Math.min(left, x);
      bottom = Math.min(bottom, y);
      right = Math.max(right, x);
      top = Math.max(top, y);
    }
    return new Bounds(left, bottom, right, top);
  }

  private boolean clip(Vector4f plane, float threshold) {
    scratch.size = 0;
    Vector4f before = polygon.vertices.get(polygon.size - 1);
    float a = before.dot(plane) - threshold;
    for (int i = 0; i < polygon.size; i++) {
      var after = polygon.vertices.get(i);
      float b = after.dot(plane) - threshold;
      if ((a >= 0) != (b >= 0)) scratch.next().set(before).lerp(after, a / (a - b));
      if (b >= 0) scratch.next().set(after);
      before = after;
      a = b;
    }
    var previous = polygon;
    polygon = scratch;
    scratch = previous;
    return polygon.size != 0;
  }

  private static final class Polygon {
    final ArrayList<Vector4f> vertices = new ArrayList<>(8);
    int size;

    Vector4f next() {
      if (size == vertices.size()) vertices.add(new Vector4f());
      return vertices.get(size++);
    }
  }

  record Bounds(double left, double bottom, double right, double top) {}
}
