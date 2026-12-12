package dev.portalix.client.mixin.world;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import dev.portalix.client.compat.minecraft.MinecraftRenderAccess;
import dev.portalix.client.portal.audio.PortalEffectObservers;
import dev.portalix.client.portal.scene.PortalSceneManager;
import dev.portalix.client.render.ParticleViewDistance;
import dev.portalix.portal.audio.PortalSoundPropagation.Observer;
import dev.portalix.portal.geometry.PortalAperture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientLevel.class)
abstract class PortalClientWorldEffectsMixin {
  @Shadow protected abstract Block getMarkerParticleTarget();

  // Weather and unrelated particle spawns may run concurrently with a remote block tick.
  @Unique private final ThreadLocal<PortalEffectObservers.Animation> portalix$animation = new ThreadLocal<>();
  @Unique private final ThreadLocal<Observer> portalix$observer = new ThreadLocal<>();

  @ModifyExpressionValue(
      method = "doAddParticle",
      at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/Vec3;distanceToSqr(DDD)D"))
  private double portalix$particleDistance(
      double distance, @Local(argsOnly = true, ordinal = 0) double x,
      @Local(argsOnly = true, ordinal = 1) double y,
      @Local(argsOnly = true, ordinal = 2) double z) {
    return PortalSceneManager.particleDistance(distance, x, y, z);
  }

  @WrapOperation(
      method = "doAddParticle",
      at =
          @At(
              value = "INVOKE",
              target =
                  "Lnet/minecraft/client/particle/ParticleEngine;createParticle(Lnet/minecraft/core/particles/ParticleOptions;DDDDDD)Lnet/minecraft/client/particle/Particle;"))
  private Particle portalix$particleRange(
      ParticleEngine engine,
      ParticleOptions options,
      double x,
      double y,
      double z,
      double dx,
      double dy,
      double dz,
      Operation<Particle> original,
      @Local(argsOnly = true, ordinal = 0) boolean overrideLimiter) {
    var observer = portalix$observer.get();
    if (observer != null
        && PortalAperture.signedDistance(observer.exit(), x, y, z)
            < -PortalAperture.PLANE_EPSILON) return null;
    Particle particle = original.call(engine, options, x, y, z, dx, dy, dz);
    if (particle != null)
      ((ParticleViewDistance) particle).portalix$viewDistanceSquared(
          overrideLimiter ? Double.POSITIVE_INFINITY : 1024.0);
    return particle;
  }

  @WrapMethod(method = "animateTick")
  private void portalix$animate(int x, int y, int z, Operation<Void> original) {
    var level = (ClientLevel) (Object) this;
    var camera = MinecraftRenderAccess.camera(Minecraft.getInstance());
    var animation = PortalEffectObservers.animation(level, camera.position(), new BlockPos(x, y, z));
    if (animation == null) {
      original.call(x, y, z);
      return;
    }
    portalix$animation.set(animation);
    try {
      original.call(x, y, z);
    } finally {
      portalix$animation.remove();
    }
    var marker = getMarkerParticleTarget();
    var pos = new BlockPos.MutableBlockPos();
    var random = RandomSource.create();
    try {
      animation.animateRemote(level.getRandom(), (observer, bx, by, bz) -> {
        portalix$observer.set(observer);
        // A radius of one keeps vanilla's block, fluid and ambient effects at the chosen position.
        level.doAnimateTick(bx, by, bz, 1, random, marker, pos);
      });
    } finally {
      portalix$observer.remove();
    }
  }

  @Inject(
      method = "doAnimateTick",
      at =
          @At(
              value = "INVOKE",
              target =
                  "Lnet/minecraft/client/multiplayer/ClientLevel;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"),
      cancellable = true)
  private void portalix$localBlockTick(
      int x,
      int y,
      int z,
      int radius,
      RandomSource random,
      Block marker,
      BlockPos.MutableBlockPos pos,
      CallbackInfo callback) {
    var animation = portalix$animation.get();
    if (animation != null && !animation.ownsLocal(pos, radius)) callback.cancel();
  }
}
