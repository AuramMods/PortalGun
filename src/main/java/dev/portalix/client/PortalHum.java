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
    for (var mark : PortalEndpoints.clientMarks()) {
      if (mark.exit() == null) continue;
      var face = mark.face();
      var live = PortalEndpoints.sample(face, mc.level, mc.getFrameTime());
      if (live != null && audible(mc, live) && !playing.containsKey(face)) {
        var sound = new PortalHum(face);
        sound.tick();
        playing.put(face, sound);
        sounds.play(sound);
      }
    }
  }

  @Override
  public void tick() {
    var game = Minecraft.getInstance();
    var live = PortalEndpoints.sample(source, game.level, game.getFrameTime());
    if (live == null || !audible(game, live) || PortalEndpoints.clientMarks().stream()
        .noneMatch(mark -> mark.exit() != null && source.equals(mark.face()))) {
      stop();
      return;
    }
    x = live.center().x;
    y = live.center().y;
    z = live.center().z;
  }
}
