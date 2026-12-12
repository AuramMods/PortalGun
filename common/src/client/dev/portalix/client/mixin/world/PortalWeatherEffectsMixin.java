package dev.portalix.client.mixin.world;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.portalix.client.portal.audio.PortalEffectObservers;
import dev.portalix.portal.PortalLink;
import dev.portalix.portal.audio.PortalSoundPropagation.Observer;
import dev.portalix.portal.geometry.PortalAperture;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ClientLevel.class)
abstract class PortalWeatherEffectsMixin {
  @Shadow private int rainSoundTime;
  @Unique private PortalEffectObservers.Sampling portalix$sampling;
  @Unique private Observer portalix$weatherObserver;
  @Unique private final Map<List<PortalLink>, Integer> portalix$rainTimes = new HashMap<>();

  @WrapOperation(
      method = "tickWeatherEffects",
      at =
          @At(
              value = "INVOKE",
              target = "Lnet/minecraft/client/Camera;position()Lnet/minecraft/world/phys/Vec3;"))
  private Vec3 portalix$weatherOrigin(Camera camera, Operation<Vec3> original) {
    return portalix$weatherObserver == null ? original.call(camera) : portalix$weatherObserver.position();
  }

  @WrapOperation(
      method = "tickWeatherEffects",
      at =
          @At(
              value = "INVOKE",
              target =
                  "Lnet/minecraft/client/multiplayer/ClientLevel;getPrecipitationAt(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/biome/Biome$Precipitation;"))
  private Biome.Precipitation portalix$weatherSample(
      ClientLevel level, BlockPos position, Operation<Biome.Precipitation> original) {
    return portalix$sampling == null || portalix$sampling.owns(portalix$weatherObserver, position)
        ? original.call(level, position)
        : Biome.Precipitation.NONE;
  }

  @WrapOperation(method = "tickWeatherEffects", at = @At(value = "INVOKE", target =
      "Lnet/minecraft/client/multiplayer/ClientLevel;addParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)V"))
  private void portalix$rainParticle(ClientLevel level, ParticleOptions particle,
      double x, double y, double z, double dx, double dy, double dz, Operation<Void> original) {
    if (portalix$weatherObserver == null || portalix$weatherObserver.exit() == null
        || PortalAperture.signedDistance(portalix$weatherObserver.exit(), x, y, z)
            >= -PortalAperture.PLANE_EPSILON)
      original.call(level, particle, x, y, z, dx, dy, dz);
  }

  @WrapMethod(method = "tickWeatherEffects")
  private void portalix$weather(Operation<Void> original) {
    var level = (ClientLevel) (Object) this;
    if (level.getRainLevel(1.0F) <= 0) {
      portalix$rainTimes.clear();
      original.call();
      return;
    }
    var client = Minecraft.getInstance();
    int radius = client.options.weatherRadius().get();
    var listener = client.gameRenderer.mainCamera().position();
    var sampling = PortalEffectObservers.sample(
        level, listener, BlockPos.containing(listener), radius, 10);
    if (sampling == null) {
      portalix$rainTimes.clear();
      original.call();
      return;
    }
    portalix$sampling = sampling;
    portalix$rainTimes.keySet().retainAll(
        sampling.observers().stream().map(Observer::links).collect(Collectors.toSet()));
    int primaryRainTime = rainSoundTime;
    try {
      for (var observer : sampling.observers()) {
        portalix$weatherObserver = observer;
        rainSoundTime = observer.exit() == null
            ? primaryRainTime : portalix$rainTimes.getOrDefault(observer.links(), 0);
        original.call();
        if (observer.exit() == null) primaryRainTime = rainSoundTime;
        else portalix$rainTimes.put(observer.links(), rainSoundTime);
      }
    } finally {
      portalix$weatherObserver = null;
      portalix$sampling = null;
      rainSoundTime = primaryRainTime;
    }
  }
}
