package dev.portalix.server;

import dev.portalix.network.PortalEndpoints;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.*;
import net.minecraftforge.common.extensions.IForgePlayer;

/**
 * Extend Forge's inherited reach checks with a server-validated ray through a linked gun portal.
 */
public interface GunPortalReach extends IForgePlayer {
  private HitResult gunPortalTarget(double reach) {
    var player = (Player) (Object) this;
    var routes =
        player instanceof ServerPlayer sp
            ? GunPortals.get(sp.server).routes(sp.server)
            : PortalEndpoints.clientRoutes();
    var eye = player.getEyePosition();
    if (!PortalRay.near(routes, player, eye, reach)) return null;
    var ray =
        PortalRay.cast(
            player,
            eye,
            player.getLookAngle(),
            reach,
            routes,
            e -> !e.isSpectator() && e.isPickable());
    return ray.crossed() ? ray.hit() : null;
  }

  private boolean throughPortal(BlockPos pos) {
    return gunPortalTarget(getBlockReach()) instanceof BlockHitResult hit
        && hit.getType() == HitResult.Type.BLOCK
        && pos.equals(hit.getBlockPos());
  }

  private boolean throughPortal(Entity entity) {
    return gunPortalTarget(getEntityReach()) instanceof EntityHitResult hit
        && hit.getEntity() == entity;
  }

  @Override
  default boolean canReach(BlockPos pos, double pad) {
    return IForgePlayer.super.canReach(pos, pad) || throughPortal(pos);
  }

  @Override
  default boolean canReachRaw(BlockPos pos, double pad) {
    return IForgePlayer.super.canReachRaw(pos, pad) || throughPortal(pos);
  }

  @Override
  default boolean canReach(Entity e, double pad) {
    return IForgePlayer.super.canReach(e, pad) || throughPortal(e);
  }

  @Override
  default boolean canReachRaw(Entity e, double pad) {
    return IForgePlayer.super.canReachRaw(e, pad) || throughPortal(e);
  }
}
