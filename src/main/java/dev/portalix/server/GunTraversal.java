package dev.portalix.server;

import art.arcane.portalforge.api.PortalTraverseEvent;
import dev.portalix.PortalixMod;
import dev.portalix.api.PortalEndpoint;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.*;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.eventbus.api.*;
import net.minecraftforge.fml.common.Mod;

/**
 * Handles physical contact with backed apertures. Free-standing Optics portals keep their native
 * traversal.
 */
@Mod.EventBusSubscriber(modid = PortalixMod.ID)
public final class GunTraversal {
  private static final Map<UUID, Integer> crossed = new HashMap<>();

  private record PlayerPosition(ServerLevel level, Vec3 position) {}

  private static final Map<UUID, PlayerPosition> previous = new HashMap<>();

  static boolean justCrossed(ServerPlayer player) {
    return crossed.containsKey(player.getUUID());
  }

  static void clear() {
    crossed.clear();
    previous.clear();
  }

  static void forget(UUID id) {
    crossed.remove(id);
    previous.remove(id);
  }

  @SubscribeEvent(priority = EventPriority.LOWEST)
  public static void opticsCross(PortalTraverseEvent event) {
    var player = event.player();
    crossed.put(player.getUUID(), player.server.getTickCount());
  }

  static void tick(MinecraftServer server, List<GunPortals.Route> routes) {
    int tick = server.getTickCount();
    crossed.values().removeIf(last -> tick - last >= 5);
    if (routes.isEmpty()) {
      previous.clear();
      return;
    }
    for (var route : routes) {
      var from = route.from();
      var level = server.getLevel(from.dimension());
      if (level == null || !level.hasChunkAt(BlockPos.containing(from.center()))) continue;
      var nearby = AABB.ofSize(from.center(), 4, 5, 4);
      for (var entity :
          level.getEntities(
              (Entity) null, nearby, e -> e.isAlive() && !e.isPassenger() && !e.isSpectator())) {
        if (crossed.containsKey(entity.getUUID())) continue;
        var box = entity.getBoundingBox();
        Vec3 center = box.getCenter();
        Vec3 delta = entity.position().subtract(entity.xo, entity.yo, entity.zo);
        // Vanilla resets xo in the server player tick after accepting the movement packet.
        // Sample consecutive authoritative positions so walking into a flush wall retains its
        // approach speed.
        if (entity instanceof ServerPlayer p) {
          var last = previous.get(p.getUUID());
          if (last != null && last.level == level) {
            Vec3 movement = p.position().subtract(last.position);
            if (movement.lengthSqr() < 16) delta = movement;
          }
        }
        double radius = radius(box, from.normal());
        double depth = center.subtract(from.center()).dot(from.normal());
        if (depth < -.01 || depth > radius + .013) continue;
        double inward = delta.dot(from.normal());
        if (inward >= -1e-6
            && entity.getDeltaMovement().dot(from.normal()) >= -1e-6
            && !(from.normal().y > .9 && entity.onGround())) continue;
        Vec3 contact = center.subtract(from.normal().scale(depth));
        if (inside(from, contact) && fits(box, from)) {
          var motion = entity.getDeltaMovement();
          // Collision may already have removed the component into the supporting surface.
          if (motion.dot(from.normal()) > inward)
            motion = motion.add(from.normal().scale(inward - motion.dot(from.normal())));
          transfer(level, route, entity, contact, motion);
        }
      }
    }
    for (var player : server.getPlayerList().getPlayers())
      previous.put(player.getUUID(), new PlayerPosition(player.serverLevel(), player.position()));
  }

  @SubscribeEvent
  public static void projectile(ProjectileImpactEvent event) {
    Projectile entity = event.getProjectile();
    if (!(entity.level() instanceof ServerLevel level)
        || !(event.getRayTraceResult() instanceof BlockHitResult hit)) return;
    var point = art.arcane.portalforge.api.PortalShips.hitPoint(level, hit, 1);
    for (var route : GunPortals.get(level.getServer()).routes(level.getServer())) {
      var from = route.from();
      if (from.dimension() == level.dimension()
          && entity.getDeltaMovement().dot(from.normal()) < 0
          && Math.abs(point.subtract(from.center()).dot(from.normal())) < .02
          && inside(from, point)
          && transfer(level, route, entity, point, entity.getDeltaMovement())) {
        event.setCanceled(true);
        return;
      }
    }
  }

  private static double radius(AABB box, Vec3 axis) {
    return .5
        * (Math.abs(axis.x) * box.getXsize()
            + Math.abs(axis.y) * box.getYsize()
            + Math.abs(axis.z) * box.getZsize());
  }

  static boolean inside(PortalEndpoint face, Vec3 point) {
    var offset = point.subtract(face.center());
    double x = offset.dot(face.right()) * 2 / face.width(),
        y = offset.dot(face.up()) * 2 / face.height();
    return x * x + y * y < 1.00001;
  }

  private static boolean fits(AABB box, PortalEndpoint face) {
    return radius(box, face.right()) <= face.width() / 2 + .01
        && radius(box, face.up()) <= face.height() / 2 + .01;
  }

  private static boolean transfer(
      ServerLevel level, GunPortals.Route route, Entity entity, Vec3 contact, Vec3 velocity) {
    if (crossed.containsKey(entity.getUUID())) return false;
    var box = entity.getBoundingBox();
    var to = route.to();
    if (!fits(box, to)) return false;
    Vec3 desired = route.point(contact).add(to.normal().scale(radius(box, to.normal()) + .025));
    var shift = desired.subtract(box.getCenter());
    var arrival = box.move(shift);
    if (!level.getWorldBorder().isWithinBounds(arrival) || !level.noCollision(entity, arrival))
      return false;
    Vec3 feet = entity.position().add(shift);
    var look = route.vector(entity.getLookAngle());
    float yaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
        pitch = (float) Math.toDegrees(-Math.asin(Math.max(-1, Math.min(1, look.y))));
    if (!entity.teleportTo(level, feet.x, feet.y, feet.z, Set.of(), yaw, pitch)) return false;
    entity.setDeltaMovement(route.vector(velocity));
    entity.hurtMarked = true;
    entity.fallDistance = 0;
    entity
        .getSelfAndPassengers()
        .forEach(e -> crossed.put(e.getUUID(), level.getServer().getTickCount()));
    if (entity instanceof ServerPlayer player)
      player.connection.send(new ClientboundSetEntityMotionPacket(player));
    PortalServerEvents.sound(level, contact, "portal_enter");
    PortalServerEvents.sound(level, desired, "portal_exit");
    return true;
  }
}
