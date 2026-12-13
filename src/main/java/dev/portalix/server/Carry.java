package dev.portalix.server;

import dev.portalix.PortalixMod;
import dev.portalix.item.PortalixItem;
import java.util.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.*;

final class Carry {
  private static final TagKey<EntityType<?>> ALLOWED =
      TagKey.create(Registries.ENTITY_TYPE, PortalixMod.id("carryable"));
  private static final TagKey<EntityType<?>> DENIED =
      TagKey.create(Registries.ENTITY_TYPE, PortalixMod.id("carry_blacklist"));

  private record Hold(UUID gun, Entity entity) {}

  private static final Map<UUID, Hold> held = new HashMap<>();

  static boolean holding(ServerPlayer player, UUID gun) {
    var hold = held.get(player.getUUID());
    return hold != null && hold.gun.equals(gun);
  }

  static void toggle(ServerPlayer player) {
    if (release(player, false) || !player.mayBuild()) return;
    var ray = aim(player, 2, true);
    if (ray.hit() instanceof EntityHitResult hit
        && hit.getEntity().getType().is(ALLOWED)
        && !hit.getEntity().getType().is(DENIED)
        && !hit.getEntity().isVehicle()
        && !hit.getEntity().isPassenger()
        && held.values().stream().noneMatch(h -> h.entity == hit.getEntity())) {
      held.put(
          player.getUUID(),
          new Hold(PortalixItem.identity(player.getMainHandItem()), hit.getEntity()));
      PortalServerEvents.sound(player.serverLevel(), player.position(), "hold_intro");
    } else PortalServerEvents.sound(player.serverLevel(), player.position(), "grab_failed");
  }

  private static PortalRay aim(ServerPlayer p, double length, boolean entities) {
    return PortalRay.cast(
        p,
        p.getEyePosition(),
        p.getLookAngle(),
        length,
        GunPortals.get(p.server).routes(),
        e -> entities && e.isAlive() && !e.isSpectator());
  }

  static void tick(MinecraftServer server) {
    var it = held.entrySet().iterator();
    while (it.hasNext()) {
      var entry = it.next();
      var p = server.getPlayerList().getPlayer(entry.getKey());
      var e = entry.getValue().entity;
      if (!PortalServerEvents.permitted(p)
          || !p.mayBuild()
          || !PortalixMod.isPortalix(p.getMainHandItem())
          || !PortalixItem.identity(p.getMainHandItem()).equals(entry.getValue().gun)
          || e.level() != p.level()
          || !e.isAlive()) {
        it.remove();
        continue;
      }
      var goal = aim(p, 2.125, false);
      var delta = goal.hit().getLocation().subtract(e.getBoundingBox().getCenter());
      if (delta.lengthSqr() > 25) {
        it.remove();
        continue;
      }
      e.setDeltaMovement(delta.scale(.65));
      if (server.getTickCount() % 77 == 0)
        PortalServerEvents.sound(p.serverLevel(), p.position(), "hold");
      e.hurtMarked = true;
      e.fallDistance = 0;
      if (e instanceof ItemEntity item) item.setPickUpDelay(10);
    }
  }

  static boolean release(ServerPlayer p, boolean throwing) {
    var hold = held.remove(p.getUUID());
    if (hold == null) return false;
    if (throwing) {
      hold.entity.setDeltaMovement(
          aim(p, 2.125, false).direction().scale(1.25).add(p.getDeltaMovement()));
      hold.entity.hurtMarked = true;
    }
    PortalServerEvents.sound(p.serverLevel(), p.position(), "release");
    return true;
  }

  static void drop(UUID player) {
    held.remove(player);
  }

  static void clear() {
    held.clear();
  }
}
