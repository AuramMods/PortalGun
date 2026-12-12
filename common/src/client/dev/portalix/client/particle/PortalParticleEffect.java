package dev.portalix.client.particle;

import dev.portalix.api.PortalEndpoint;
import dev.portalix.item.PortalixVariant;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.Vec3;

public final class PortalParticleEffect {
  private record Prepared(Vec3 right, Vec3 up, int stride, List<PortalParticleMesh.Batch> geometry) {}

  private final PortalEndpoint endpoint;
  private final PortalParticleMesh mesh = new PortalParticleMesh();
  private Prepared prepared;
  private final boolean orange;
  private final PortalixVariant variant;
  private final long identity;
  private final SourceParticleSystem edge;
  private SourceParticleSystem closing;
  private double updatedAt;

  public PortalParticleEffect(
      PortalEndpoint endpoint, PortalixVariant variant, boolean orange, long identity, double born, double now) {
    this.endpoint = endpoint;
    this.variant = variant;
    this.orange = orange;
    this.identity = identity;
    edge = new SourceParticleSystem(variant, orange, identity, Math.max(0, now - born));
    updatedAt = now;
  }

  public void advance(double now) {
    if (now <= updatedAt) return;
    prepared = null;
    double elapsed = now - updatedAt;
    edge.advance(elapsed);
    if (closing != null) closing.advance(elapsed);
    updatedAt = now;
  }

  public void close(double now) {
    if (closing != null) return;
    advance(now);
    prepared = null;
    edge.close();
    closing = SourceParticleSystem.closing(variant, orange, identity);
  }

  public boolean prepared(double now, Vec3 right, Vec3 up, int stride) {
    // Translation is applied by the shader. Views with matching axes share local vertices.
    return now <= updatedAt && prepared != null && prepared.stride == stride
        && right.equals(prepared.right) && up.equals(prepared.up);
  }

  public void prepare(double now, Vec3 right, Vec3 up, int stride) {
    advance(now);
    prepared = new Prepared(right, up, stride, mesh.build(this, endpoint, right, up, stride));
  }

  public List<PortalParticleMesh.Batch> geometry() {
    return prepared.geometry;
  }

  public boolean finished() {
    return closing != null
        && edge.collections.stream().allMatch(collection -> collection.particles.isEmpty())
        && closing.collections.stream().allMatch(collection -> collection.particles.isEmpty());
  }

  List<SourceParticleSystem.Collection> collections() {
    if (closing == null) return edge.collections;
    List<SourceParticleSystem.Collection> collections = new ArrayList<>(edge.collections);
    collections.addAll(closing.collections);
    return collections;
  }
}
