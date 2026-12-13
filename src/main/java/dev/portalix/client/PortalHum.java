package dev.portalix.client;

import dev.portalix.GunClientConfig;
import dev.portalix.api.PortalEndpoint;
import dev.portalix.item.ModItems;
import dev.portalix.network.PortalEndpoints;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundSource;

final class PortalHum extends AbstractTickableSoundInstance {
  private static final Map<PortalEndpoint, PortalHum> playing = new HashMap<>();
  private final PortalEndpoint source;

  private PortalHum(PortalEndpoint source) {
    super(
        ModItems.sound("portal_ambient"), SoundSource.BLOCKS, SoundInstance.createUnseededRandom());
    this.source = source;
    looping = true;
    volume = .04f;
    x = source.center().x;
    y = source.center().y;
    z = source.center().z;
  }

  private static boolean audible(Minecraft mc, PortalEndpoint source) {
    return mc.player != null
        && source.dimension() == mc.player.level().dimension()
        && mc.player.distanceToSqr(source.center()) < 16 * 16
        && GunClientConfig.AMBIENT.get();
  }

  static void update(Minecraft mc) {
    if (mc.player == null || mc.player.tickCount % 10 != 0) return;
    var sounds = mc.getSoundManager();
    playing.values().removeIf(sound -> !sounds.isActive(sound));
    for (var route : PortalEndpoints.clientRoutes()) {
      var face = route.from();
      if (audible(mc, face) && !playing.containsKey(face)) {
        var sound = new PortalHum(face);
        playing.put(face, sound);
        sounds.play(sound);
      }
    }
  }

  @Override
  public void tick() {
    if (!audible(Minecraft.getInstance(), source)
        || PortalEndpoints.clientRoutes().stream().noneMatch(r -> source.equals(r.from()))) stop();
  }
}
