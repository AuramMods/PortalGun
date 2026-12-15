package dev.portalix.server;

import art.arcane.portalforge.api.PortalTraverseEvent;
import art.arcane.portalforge.api.PortalSweep;
import art.arcane.portalforge.PortalBoarding;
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
      var nearby = AABB.ofSize(from.center(), 8, 8, 8);
      if (route.previous() != null) {
        var local = route.entry().local(from.center());
        var old = route.previous().world(local);
        var cosine = Math.abs(route.previous().rotation().dot(route.entry().rotation()));
        nearby = nearby.minmax(AABB.ofSize(old, 8, 8, 8)).inflate(
            local.distanceTo(route.entry().pivot()) * Math.max(0, 1 - cosine)
                + route.entry().pivot().distanceTo(route.previous().pivot()));
      }
      var candidates = level.getEntities((Entity) null, nearby, GunTraversal::eligible);
      for (var player : level.players()) {
        var last = previous.get(player.getUUID());
        if (last != null && last.level == level && eligible(player)
            && sweptPast(nearby, player.getBoundingBox(), player.position().subtract(last.position)))
          candidates.add(player);
      }
      for (var entity : candidates) {
        if (crossed.containsKey(entity.getUUID()) || PortalBoarding.cooling(entity)) continue;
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
            if (movement.lengthSqr() >= 1024) continue;
            delta = movement;
          }
        }
        var hit = contact(route, box, center.subtract(delta), PortalBoarding.velocity(entity), entity.onGround());
        if (hit != null) transfer(level, route, entity, hit.point(), hit.motion());
      }
    }
    for (var player : server.getPlayerList().getPlayers())
      previous.put(player.getUUID(), new PlayerPosition(player.serverLevel(), player.position()));
  }

  private static boolean eligible(Entity entity) {
    return entity.isAlive() && !entity.isPassenger() && !entity.isSpectator();
  }

  static boolean sweptPast(AABB nearby, AABB current, Vec3 movement) {
    return !current.intersects(nearby) && movement.lengthSqr() < 1024
        && current.expandTowards(movement.reverse()).intersects(nearby);
  }

  record Contact(Vec3 point, Vec3 motion) {}

  static Contact contact(GunPortals.Route route, AABB box, Vec3 start, Vec3 motion, boolean grounded) {
    var face = route.from();
    var normal = face.normal();
    var path = new PortalSweep(route.previous(), route.entry(), start, box.getCenter());
    var last = path.at(0);
    double extent = radius(box, normal);
    for (int step = 1; step <= path.steps(); step++) {
      var next = path.at(step);
      double before = last.subtract(face.center()).dot(normal);
      double after = next.subtract(face.center()).dot(normal);
      if (before >= -.01 && after <= extent + .013 && after <= before + 1e-6) {
        double fraction = before <= extent || before == after ? 0 : Math.min(1, (before - extent) / (before - after));
        var center = last.lerp(next, fraction);
        var point = center.subtract(normal.scale(center.subtract(face.center()).dot(normal)));
        var surface = route.entry() == null ? Vec3.ZERO : route.entry().velocityAt(point);
        double speed = motion.subtract(surface).dot(normal);
        double inward = (after - before) * path.steps();
        if ((Math.min(speed, inward) < -1e-6 || normal.y > .9 && grounded)
            && fits(box, face, point)) {
          return new Contact(point, motion.add(normal.scale(Math.min(0, inward - speed))));
        }
      }
      last = next;
    }
    return null;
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
          && entity.getDeltaMovement().subtract(route.entry() == null ? Vec3.ZERO : route.entry().velocityAt(point)).dot(from.normal()) < 0
          && Math.abs(point.subtract(from.center()).dot(from.normal())) < .02
          && fits(entity.getBoundingBox(), from, point)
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

  private static boolean fits(AABB box, PortalEndpoint face, Vec3 point) {
    var offset = point.subtract(face.center());
    return inside(face, point)
        && Math.abs(offset.dot(face.right())) + radius(box, face.right()) <= face.width() / 2 + .013
        && Math.abs(offset.dot(face.up())) + radius(box, face.up()) <= face.height() / 2 + .013;
  }

  private static boolean transfer(
      ServerLevel level, GunPortals.Route route, Entity entity, Vec3 contact, Vec3 velocity) {
    if (crossed.containsKey(entity.getUUID()) || PortalBoarding.cooling(entity)) return false;
    var box = entity.getBoundingBox();
    var to = route.to();
    if (!fits(box, to, route.point(contact))) return false;
    Vec3 desired = route.point(contact).add(to.normal().scale(radius(box, to.normal()) + .025));
    var shift = desired.subtract(box.getCenter());
    var arrival = box.move(shift);
    if (!PortalBoarding.clear(entity, level, arrival, to.mount())) return false;
    Vec3 feet = entity.position().add(shift);
    var look = route.vector(entity.getLookAngle());
    float yaw = (float) Math.toDegrees(Math.atan2(-look.x, look.z)),
        pitch = (float) Math.toDegrees(-Math.asin(Math.max(-1, Math.min(1, look.y))));
    if (!entity.teleportTo(level, feet.x, feet.y, feet.z, Set.of(), yaw, pitch)) return false;
    PortalBoarding.arrive(entity, route.velocity(contact, velocity), to.mount());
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
