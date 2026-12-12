package dev.portalix.client.portal;

import dev.portalix.api.PortalEndpoint;
import dev.portalix.api.PortalInstance;
import dev.portalix.client.PortalFrameWorkers;
import dev.portalix.client.compat.minecraft.GuiAccess;
import dev.portalix.client.compat.minecraft.MinecraftRenderAccess;
import dev.portalix.client.gun.sound.SoundVoiceLimiter;
import dev.portalix.client.particle.PortalParticleEffect;
import dev.portalix.client.portal.render.PortalOpeningAnimation;
import dev.portalix.client.portal.scene.PortalSceneManager;
import dev.portalix.client.render.ParticleView;
import dev.portalix.gun.GunPermissions;
import dev.portalix.item.PortalixIdentity;
import dev.portalix.network.portal.PortalOwnedStatePayload;
import dev.portalix.network.portal.PortalStatePayload;
import dev.portalix.network.portal.PortalStatePayload.Effects;
import dev.portalix.portal.PortalLink;
import dev.portalix.portal.PortalTopology;
import dev.portalix.sound.GunSounds;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

public final class ClientPortalRegistry {
  private record Key(UUID gun, boolean orange) {}

  private final Map<Key, PortalVisual> portals = new HashMap<>();
  private final Map<UUID, PortalOwnedStatePayload> states = new HashMap<>();
  private long revision = -1;
  private final List<PortalVisual> closing = new ArrayList<>();
  private final Minecraft client = Minecraft.getInstance();
  private final SoundVoiceLimiter responses = new SoundVoiceLimiter(client);

  public boolean hidesBlockOutline(BlockHitResult hit) {
    if (client.level == null) return false;
    for (PortalVisual portal : portals.values()) {
      if (!portal.endpoint.dimension().equals(client.level.dimension())) continue;
      if (portal.footprint.contains(hit.getBlockPos())) return true;
    }
    return false;
  }

  public double time() {
    return client.level == null
        ? 0
        : (client.level.getGameTime() + client.getDeltaTracker().getGameTimeDeltaPartialTick(false))
            / 20.0;
  }

  public void applySnapshot(PortalStatePayload state) {
    applySnapshot(new PortalOwnedStatePayload(state, 0));
  }

  public void applySnapshot(PortalOwnedStatePayload snapshot) {
    var state = snapshot.state();
    if (client.level == null || state.revision() <= revision) return;
    var oldSnapshot = states.get(state.gun());
    var previous = oldSnapshot == null ? null : oldSnapshot.state();
    boolean wasLinked = previous != null && previous.blue() != null && previous.orange() != null;
    boolean linked = state.blue() != null && state.orange() != null;
    if (state.blue() == null && state.orange() == null) states.remove(state.gun());
    else states.put(state.gun(), snapshot);
    boolean linkChanged = wasLinked != linked || linked
        && (!state.blue().equals(previous.blue()) || !state.orange().equals(previous.orange()));
    if (linkChanged) {
      PortalTopology.updateLinks(
          client.level,
          states.values().stream()
              .map(PortalOwnedStatePayload::state)
              .flatMap(pair -> PortalTopology.linkPair(pair.gun(), pair.blue(), pair.orange()).stream())
              .filter(link -> link.entrance().endpoint().dimension().equals(client.level.dimension()))
              .toList());
      if (wasLinked) client.level.entitiesForRendering().forEach(ClientPortalMovement::portalsRetired);
    }
    revision = state.revision();
    double now = time();
    update(
        new Key(state.gun(), false),
        state.blue(),
        state.serverTick(),
        linkChanged,
        state.effects(),
        now);
    update(
        new Key(state.gun(), true),
        state.orange(),
        state.serverTick(),
        linkChanged,
        state.effects(),
        now);
  }

  public List<PortalLink> links() {
    return PortalTopology.links(client.level);
  }

  public boolean ownsEntrance(PortalLink link) {
    var snapshot = states.get(link.gun());
    if (snapshot == null) return false;
    var state = snapshot.state();
    return ((snapshot.ownedMask() & 1) != 0 && link.entrance().equals(state.blue()))
        || ((snapshot.ownedMask() & 2) != 0 && link.entrance().equals(state.orange()));
  }

  public int activeMask(UUID gun) {
    var snapshot = states.get(gun);
    if (snapshot == null) return 0;
    var state = snapshot.state();
    return (state.blue() == null ? 0 : 1) | (state.orange() == null ? 0 : 2);
  }

  public boolean secondaryActive(UUID gun) {
    var snapshot = states.get(gun);
    if (snapshot == null) return false;
    var state = snapshot.state();
    return state.orange() != null
        && (state.blue() == null || state.orange().identity() > state.blue().identity());
  }

  private void update(
      Key key,
      PortalInstance member,
      long serverTick,
      boolean linkChanged,
      Effects effects,
      double now) {
    PortalVisual old = portals.get(key);
    if (old != null && member != null && old.identity == member.identity()) {
      if (linkChanged) old.unlink(now);
      return;
    }
    if (old != null) {
      if (effects != Effects.NONE) {
        old.close(now);
        closing.add(old);
        GunSounds close = old.orange ? GunSounds.PORTAL_CLOSE_ORANGE : GunSounds.PORTAL_CLOSE_BLUE;
        if (member == null) close = GunSounds.PORTAL_FIZZLE;
        play(close, old.endpoint);
      }
      old.stopAmbient();
      portals.remove(key);
    }
    if (member == null || !member.endpoint().dimension().equals(client.level.dimension())) return;
    double age = Math.max(0, serverTick - member.bornTick()) / 20.0;
    PortalVisual visual = new PortalVisual(client, member, key.orange(), now - age, now);
    portals.put(key, visual);
    if (effects == Effects.NORMAL && age < PortalOpeningAnimation.OPEN_SECONDS) {
      SoundInstance opening =
          play(
              key.orange() ? GunSounds.PORTAL_OPEN_ORANGE : GunSounds.PORTAL_OPEN_BLUE,
              member.endpoint());
      if (opening != null) play(GunSounds.PORTAL_OPEN_LAYER, member.endpoint());
    }
  }

  private SoundInstance play(GunSounds sound, PortalEndpoint endpoint) {
    return responses.play(sound, null, endpoint.center());
  }

  public void tick() {
    double now = time();
    Vec3 camera = MinecraftRenderAccess.camera(client).position();
    var simulations = new ArrayList<PortalParticleEffect>(portals.size() + closing.size());
    for (var portal : portals.values()) simulations.add(portal.particles);
    for (var portal : closing) simulations.add(portal.particles);
    PortalFrameWorkers.forEach(simulations, effect -> effect.advance(now));
    for (PortalVisual portal : portals.values()) {
      boolean ready =
          links().stream()
              .anyMatch(
                  link ->
                      link.entrance().identity() == portal.identity
                          && PortalSceneManager.hasRenderedView(link));
      portal.tick(now, ready, camera);
    }
    closing.removeIf(portal -> portal.particles.finished());
    responses.tick();
  }

  public void submit(ParticleView view, SubmitNodeCollector collector) {
    double now = time();
    UUID heldGun = null;
    if (!GuiAccess.hidden(client) && GunPermissions.canUse(client.player))
      heldGun = PortalixIdentity.get(client.player.getMainHandItem());
    var collection = collector.order(-1);
    var markers = heldGun == null ? null : collector.order(Integer.MIN_VALUE);
    var visible = new ArrayList<PortalVisual>();
    for (var entry : portals.entrySet()) {
      var portal = entry.getValue();
      if (portal.visible(view, entry.getKey().gun().equals(heldGun) ? markers : null))
        visible.add(portal);
    }
    for (var portal : closing) if (portal.visible(view, null)) visible.add(portal);
    if (visible.isEmpty()) return;

    var quality = client.options.particles().get();
    int stride = quality == ParticleStatus.ALL ? 1 : quality == ParticleStatus.DECREASED ? 2 : 8;
    var right = view.right();
    var up = view.up();
    var pending = new ArrayList<PortalParticleEffect>();
    for (var portal : visible)
      if (!portal.particles.prepared(now, right, up, stride)) pending.add(portal.particles);
    PortalFrameWorkers.forEach(pending, effect -> effect.prepare(now, right, up, stride));
    for (var portal : visible) portal.submit(now, view.position(), collection);
  }

  public void stopAmbient() {
    for (PortalVisual portal : portals.values()) portal.stopAmbient();
  }

  public void clear() {
    stopAmbient();
    portals.clear();
    states.clear();
    closing.clear();
    revision = -1;
    responses.clear();
  }
}
