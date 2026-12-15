package dev.portalix.mixin;

import dev.portalix.network.PortalEndpoints;
import dev.portalix.server.PortalRay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.*;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class PortalPicking {
  @Inject(
      method = {"pick(F)V", "m_109087_(F)V"},
      at = @At("RETURN"),
      remap = false)
  private void portalix$pick(float partial, CallbackInfo ci) {
    var mc = Minecraft.getInstance();
    var player = mc.player;
    var routes = PortalEndpoints.clientRoutes();
    if (player == null || mc.getCameraEntity() != player || routes.isEmpty()) return;
    var eye = player.getEyePosition(partial);
    var look = player.getViewVector(partial);
    double reach = Math.max(player.getBlockReach(), player.getEntityReach());
    if (!PortalRay.near(routes, player, eye, reach)) return;
    var result =
        PortalRay.cast(player, eye, look, reach, routes, e -> !e.isSpectator() && e.isPickable());
    if (!result.crossed()) return;
    var hit = result.hit();
    if (result.distance()
        > (hit instanceof EntityHitResult ? player.getEntityReach() : player.getBlockReach())) {
      var pos = result.worldHit(player);
      hit =
          BlockHitResult.miss(
              pos, Direction.getNearest(look.x, look.y, look.z), BlockPos.containing(pos));
    }
    mc.hitResult = hit;
    mc.crosshairPickEntity = hit instanceof EntityHitResult entity ? entity.getEntity() : null;
  }
}
