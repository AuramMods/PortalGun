package dev.portalix.client.particle;

import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.portalix.PortalixMod;
import dev.portalix.api.PortalEndpoint;
import dev.portalix.client.particle.SourceParticleProgram.Renderer;
import dev.portalix.client.portal.render.PortalSurfaceMesh;
import dev.portalix.resource.ModAssetLoader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4fc;
import org.joml.Vector3f;

public final class PortalParticleMesh {
  private static final Map<String, Material> MATERIALS = materials();

  private record Material(
      Identifier texture, int width, int orientation, boolean additive, boolean refract) {}

  private static Map<String, Material> materials() {
    var definitions = ModAssetLoader.json("/assets/portalix/portals/materials.json");
    Map<String, Material> materials = new HashMap<>();
    definitions
        .asMap()
        .forEach(
            (name, value) -> {
              var material = value.getAsJsonObject();
              materials.put(
                  name,
                  new Material(
                      PortalixMod.id("textures/portals/" + material.get("texture").getAsString() + ".png"),
                      material.get("textureWidth").getAsInt(),
                      material.get("orientation").getAsInt(),
                      material.get("additive").getAsBoolean(),
                      material.get("refract").getAsBoolean()));
            });
    return Map.copyOf(materials);
  }

  public record Vertex(float x, float y, float z, float u, float v, int color) {}

  public record Extent(float x, float y, float z) {
    static Extent of(List<Vertex> vertices) {
      float x = 0, y = 0, z = 0;
      for (var vertex : vertices) {
        x = Math.max(x, Math.abs(vertex.x));
        y = Math.max(y, Math.abs(vertex.y));
        z = Math.max(z, Math.abs(vertex.z));
      }
      return new Extent(x, y, z);
    }

    public boolean visible(Matrix4fc clip) {
      return clip.testAab(-x, -y, -z, x, y, z);
    }
  }

  public record Batch(
      Identifier texture,
      boolean refract,
      boolean additive,
      List<Vertex> vertices,
      Extent extent,
      Object persistentKey) {
    public void write(VertexConsumer builder) {
      for (var vertex : vertices)
        builder
            .addVertex(vertex.x, vertex.y, vertex.z)
            .setColor(vertex.color)
            .setUv(vertex.u, vertex.v)
            .setOverlay(0)
            .setLight(0)
            .setNormal(0, 0, 1);
    }
  }

  private record Cached(long revision, Vector3f right, Vector3f up, int stride, Batch batch) {}

  private final Map<SourceParticleSystem.Collection, Cached> cache = new IdentityHashMap<>();

  List<Batch> build(
      PortalParticleEffect effect,
      PortalEndpoint endpoint,
      Vec3 cameraRight,
      Vec3 cameraUp,
      int stride) {
    List<Batch> result = new ArrayList<>();
    var collections = effect.collections();
    cache.keySet().retainAll(collections);
    Vector3f right = local(cameraRight, endpoint), up = local(cameraUp, endpoint);
    for (var collection : collections) {
      if (collection.particles.isEmpty()) continue;
      Renderer renderer = collection.program.renderer;
      boolean rope = renderer instanceof Renderer.Rope;
      Cached cached = cache.get(collection);
      if (cached != null
          && cached.revision == collection.simulation.revision()
          && (rope
              || cached.stride == stride && cached.right.equals(right) && cached.up.equals(up))) {
        if (cached.batch != null) result.add(cached.batch);
        continue;
      }
      List<Vertex> vertices = new ArrayList<>();
      String materialName = collection.program.material;
      Material material = MATERIALS.get(materialName);
      if (material == null)
        throw new IllegalStateException("Unported portal material: " + materialName);
      switch (renderer) {
        case Renderer.Rope parameters -> rope(collection, parameters, material, vertices);
        case Renderer.Sprites ignored -> {
          var x = new Vector3f();
          var y = new Vector3f();
          var offset = new Vector3f();
          var bottom = new Vector3f();
          var top = new Vector3f();
          for (int index = 0; index < collection.particles.size(); index += stride) {
            var p = collection.particles.get(index);
            float cos = (float) Math.cos(p.rotation), sin = (float) Math.sin(p.rotation);
            x.set(right).mul(cos).add(offset.set(up).mul(sin));
            y.set(up).mul(cos).sub(offset.set(right).mul(sin)).mul(p.radius);
            quad(vertices, bottom.set(p.position).sub(y), top.set(p.position).add(y), x, p);
          }
        }
        case Renderer.Trail parameters -> {
          var normal = new Vector3f(right).cross(up);
          var velocity = new Vector3f();
          var side = new Vector3f();
          var start = new Vector3f();
          for (int index = 0; index < collection.particles.size(); index += stride) {
            var p = collection.particles.get(index);
            velocity.set(p.position).sub(p.previous).mul(60);
            float speed = velocity.length();
            if (speed == 0) continue;
            float length =
                Math.min(parameters.maxLength(), speed)
                    * Math.clamp(
                        (collection.time - p.born)
                            / parameters.fadeInTime(),
                        0,
                        1);
            side.set(velocity).cross(normal);
            if (side.lengthSquared() == 0) continue;
            side.normalize();
            quad(vertices, start.set(p.position).sub(velocity.mul(length / speed)), p.position, side, p);
          }
        }
      }
      Batch batch =
          vertices.isEmpty()
              ? null
              : new Batch(
                  material.texture,
                  material.refract,
                  material.additive,
                  List.copyOf(vertices),
                  Extent.of(vertices),
                  rope ? collection : null);
      cache.put(collection, new Cached(collection.simulation.revision(), right, up, stride, batch));
      if (batch != null) result.add(batch);
    }
    return List.copyOf(result);
  }

  private static Vector3f local(Vec3 vector, PortalEndpoint portal) {

    return new Vector3f(
        (float) vector.dot(portal.right()),
        (float) vector.dot(portal.up()),
        (float) vector.dot(portal.normal()));
  }

  private static void rope(
      SourceParticleSystem.Collection collection,
      Renderer.Rope parameters,
      Material material,
      List<Vertex> vertices) {
    if (material.orientation != 3)
      throw new IllegalStateException(
          "Unsupported portal spline orientation " + material.orientation);
    var particles = collection.particles;
    if (particles.size() < 2) return;
    int subdivisions = parameters.subdivisions();
    float offset = parameters.textureOffset();
    float scroll =
        (float)
            ((collection.timeline() * parameters.scrollRate() + offset + offset / material.width)
                % 1);
    for (int i = 0; i + 1 < particles.size(); i++) {
      var b = control(particles.get(i));
      var c = control(particles.get(i + 1));
      var a = i > 0 ? control(particles.get(i - 1)) : extrapolate(b, c);
      var d = i + 2 < particles.size() ? control(particles.get(i + 2)) : extrapolate(c, b);
      float advance =
          b.position().distance(c.position()) * parameters.texelSize() / subdivisions;
      var sample = SourcePortalRibbon.evaluate(a, b, c, d, 0);
      int tint = color(sample.color(), sample.alpha());
      for (int step = 1; step <= subdivisions; step++) {
        float previousScroll = scroll;
        scroll += advance;
        float t = (float) step / subdivisions;
        var next = SourcePortalRibbon.evaluate(a, b, c, d, t);
        int nextTint = color(next.color(), next.alpha());
        vertices.add(ribbonVertex(sample.left(), 1, previousScroll, tint));
        vertices.add(ribbonVertex(sample.right(), 0, previousScroll, tint));
        vertices.add(ribbonVertex(next.right(), 0, scroll, nextTint));
        vertices.add(ribbonVertex(next.left(), 1, scroll, nextTint));
        sample = next;
        tint = nextTint;
      }
    }
  }

  private static Vertex ribbonVertex(Vector3f point, float u, float v, int color) {
    return new Vertex(
        point.x * PortalSurfaceMesh.SOURCE_X,
        point.y * PortalSurfaceMesh.SOURCE_Y,
        point.z * PortalSurfaceMesh.SOURCE_X,
        u, v, color);
  }

  private static SourcePortalRibbon.Control control(SourceParticleSystem.Particle particle) {
    return new SourcePortalRibbon.Control(
        particle.position,
        particle.radius,
        particle.normal,
        particle.rgb,
        particle.alpha * particle.alpha2);
  }

  private static SourcePortalRibbon.Control extrapolate(
      SourcePortalRibbon.Control b, SourcePortalRibbon.Control c) {
    return new SourcePortalRibbon.Control(
        new Vector3f(b.position()).mul(2).sub(c.position()),
        2 * b.radius() - c.radius(),
        b.normal(),
        b.color(),
        b.alpha());
  }

  private static int color(Vector3f rgb, float alpha) {
    return Math.clamp(Math.round(alpha * 255), 0, 255) << 24
        | Math.clamp(Math.round(rgb.x * 255), 0, 255) << 16
        | Math.clamp(Math.round(rgb.y * 255), 0, 255) << 8
        | Math.clamp(Math.round(rgb.z * 255), 0, 255);
  }

  private static void quad(
      List<Vertex> out, Vector3f a, Vector3f b, Vector3f side, SourceParticleSystem.Particle particle) {
    float radius = particle.radius;
    int tint = color(SourceParticleColor.linearColor(particle.rgb),
        SourceParticleColor.packedAlpha(particle.alpha * particle.alpha2));
    out.add(vertex(a, side, -radius, 0, 0, tint));
    out.add(vertex(a, side, radius, 0, 1, tint));
    out.add(vertex(b, side, radius, 1, 1, tint));
    out.add(vertex(b, side, -radius, 1, 0, tint));
  }

  private static Vertex vertex(Vector3f point, Vector3f side, float offset, float u, float v, int tint) {
    return new Vertex(
        (point.x + side.x * offset) * PortalSurfaceMesh.SOURCE_X,
        (point.y + side.y * offset) * PortalSurfaceMesh.SOURCE_Y,
        (point.z + side.z * offset) * PortalSurfaceMesh.SOURCE_X,
        u, v, tint);
  }
}
