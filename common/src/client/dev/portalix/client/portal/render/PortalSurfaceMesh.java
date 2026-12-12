package dev.portalix.client.portal.render;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.portalix.api.PortalEndpoint;
import dev.portalix.client.particle.PortalParticleMesh;
import dev.portalix.portal.geometry.PortalAperture;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;

public final class PortalSurfaceMesh {
  public static final float UV_SCALE = PortalAperture.SURFACE_UV_SCALE;

  public static final float WIDTH = 1;
  public static final float HEIGHT = 2;
  public static final float SOURCE_X = WIDTH / 64;
  public static final float SOURCE_Y = HEIGHT / 112;
  public static final float NORMAL_OFFSET = .25F * SOURCE_X;

  private static final Vector4fc[] PLANES = {
      new Vector4f(0, 0, 0, 1),
      new Vector4f(1, 0, 0, 1), new Vector4f(-1, 0, 0, 1),
      new Vector4f(0, 1, 0, 1), new Vector4f(0, -1, 0, 1)
  };

  // Scratch belongs to one submit group. Basis and visible batches are consumed
  // immediately, but older renderers can defer writing a polygon until the draw.
  private final Matrix4f basis = new Matrix4f();
  private final Matrix4f particleClip = new Matrix4f();
  private final List<PortalParticleMesh.Batch> visible = new ArrayList<>();
  private final List<Vertex> corners = new ArrayList<>();
  private final List<Vertex> scratch = new ArrayList<>();

  PortalSurfaceMesh() {}

  public record Vertex(Vec3 point, float u, float v) {}

  Matrix4fc basis(PortalEndpoint portal) {
    Vec3 right = portal.right(), up = portal.up(), normal = portal.normal();
    return basis.identity()
        .setColumn(0, new Vector4f((float) right.x, (float) right.y, (float) right.z, 0))
        .setColumn(1, new Vector4f((float) up.x, (float) up.y, (float) up.z, 0))
        .setColumn(2, new Vector4f((float) normal.x, (float) normal.y, (float) normal.z, 0));
  }

  static Vector4f surfaceColor(PortalEndpoint portal, Vec3 camera, int rgb) {
    double clearance = camera.subtract(portal.center()).dot(portal.normal());
    // Bias along the viewing ray to stay in front of the wall at grazing angles.
    float depthScale = (float) Math.max(.5, 1 - NORMAL_OFFSET / clearance);
    return new Vector4f(
        (rgb >> 16 & 255) / 255.0F, (rgb >> 8 & 255) / 255.0F, (rgb & 255) / 255.0F, depthScale);
  }

  static Matrix4f surfaceTextureTransform(
      Matrix4fc basis, Vector4fc sceneUv, boolean tintedRim, boolean zeroToOneDepth) {
    return new Matrix4f(basis)
        .scale(SOURCE_X, SOURCE_Y, SOURCE_X)
        .setColumn(2, sceneUv == null ? new Vector4f(1, 1, 0, 0) : sceneUv)
        .m30(sceneUv == null ? 0 : 1)
        .m31(tintedRim ? 1 : 0)
        .m32(zeroToOneDepth ? 1 : 0)
        .m33(UV_SCALE);
  }

  List<PortalParticleMesh.Batch> visibleParticles(
      List<PortalParticleMesh.Batch> batches, Matrix4fc viewProjection, Matrix4fc basis,
      Vec3 center, float opening) {
    // Match portal_particle.vsh in the actual cropped viewport. Only test the four side
    // planes, independent of depth convention. Pad clip space for float roundoff at edges.
    var clip = particleClip.set(viewProjection)
        .translate((float) center.x, (float) center.y, (float) center.z)
        .mul(basis).scale(PortalOpeningAnimation.apertureScale(opening));
    clip.m02(0).m12(0).m22(0).m32(0).m33(clip.m33() + 1e-4F * (1 + Math.abs(clip.m33())));
    visible.clear();
    for (int i = 0; i < batches.size(); i++) {
      var batch = batches.get(i);
      if (batch.extent().visible(clip)) visible.add(batch);
    }
    return visible;
  }

  static Matrix4f particleTextureTransform(
      Matrix4fc basis, Vec3 plane, float opening, boolean active, boolean zeroToOneDepth) {
    return new Matrix4f(basis)
        .m03(zeroToOneDepth ? 1 : 0)
        .m13(UV_SCALE)
        .m23(active ? 1 : 0)
        .setColumn(3, new Vector4f(
            (float) plane.x, (float) plane.y, (float) plane.z,
            PortalOpeningAnimation.apertureScale(opening)));
  }

  static void write(List<Vertex> polygon, VertexConsumer builder) {
    var first = polygon.getFirst();
    for (int i = 1; i + 1 < polygon.size(); i++) {
      writeVertex(first, builder);
      writeVertex(polygon.get(i), builder);
      writeVertex(polygon.get(i + 1), builder);
    }
  }

  private static void writeVertex(Vertex vertex, VertexConsumer builder) {
    builder
        .addVertex((float) vertex.point.x, (float) vertex.point.y, (float) vertex.point.z)
        .setColor(-1)
        .setUv(vertex.u, vertex.v);
  }

  static boolean insideAperture(List<Vertex> polygon, float opening) {
    // Perspective-correct UVs stay in the convex hull of the clipped vertices.
    float radius = PortalOpeningAnimation.apertureScale(opening) - 1e-4F;
    if (radius <= 0) return false;
    for (var vertex : polygon) {
      float x = (2 * vertex.u() - 1) * UV_SCALE;
      float y = (2 * vertex.v() - 1) * UV_SCALE;
      if (x * x + y * y >= radius * radius) return false;
    }
    return true;
  }

  List<Vertex> mesh(PortalEndpoint portal, Vec3 camera, Matrix4fc projection) {
    var polygon = corners;
    var clipped = scratch;
    polygon.clear();
    for (int index = 0; index < 4; index++) polygon.add(corner(portal, camera, index));
    var point = new Vector4f();
    for (var plane : PLANES) {
      if (polygon.isEmpty()) return List.of();
      clipped.clear();
      var before = polygon.getLast();
      double a = distance(before.point, projection, point, plane);
      for (int i = 0; i < polygon.size(); i++) {
        var after = polygon.get(i);
        double b = distance(after.point, projection, point, plane);
        if ((a >= 0) != (b >= 0)) {
          double t = a / (a - b);
          clipped.add(
              new Vertex(
                  before.point.lerp(after.point, t),
                  (float) (before.u + (after.u - before.u) * t),
                  (float) (before.v + (after.v - before.v) * t)));
        }
        if (b >= 0) clipped.add(after);
        before = after;
        a = b;
      }
      var previous = polygon;
      polygon = clipped;
      clipped = previous;
    }
    return List.copyOf(polygon);
  }

  private static float distance(Vec3 point, Matrix4fc projection, Vector4f temp, Vector4fc plane) {
    return projection.transform(temp.set((float) point.x, (float) point.y, (float) point.z, 1)).dot(plane);
  }

  static Vertex corner(PortalEndpoint portal, Vec3 origin, int index) {
    float u = index == 0 || index == 3 ? 0 : 1;
    float v = index < 2 ? 0 : 1;
    return new Vertex(point(portal, u, v).subtract(origin), u, v);
  }

  public static Vec3 point(PortalEndpoint portal, float u, float v) {
    return portal
        .center()
        .add(portal.right().scale((u - .5) * portal.width()))
        .add(portal.up().scale((.5 - v) * portal.height()));
  }
}
