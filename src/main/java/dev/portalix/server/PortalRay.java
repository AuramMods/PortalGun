package dev.portalix.server;

import art.arcane.portalforge.api.PortalShips;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;

/**
 * Physical interaction ray, measured along both legs of the journey. The first real obstruction
 * ends it.
 */
public record PortalRay(HitResult hit, Vec3 direction, double distance, boolean crossed) {
  public Vec3 worldHit(Entity actor) {
    return hit instanceof BlockHitResult block ? PortalShips.hitPoint(actor.level(), block, 1) : hit.getLocation();
  }

  public static boolean near(List<GunPortals.Route> routes, Entity actor, Vec3 eye, double reach) {
    double range = reach + 1.2;
    for (var r : routes)
      if (r.from().dimension() == actor.level().dimension()
          && r.from().center().distanceToSqr(eye) <= range * range) return true;
    return false;
  }

  public static PortalRay cast(
      Entity actor,
      Vec3 start,
      Vec3 direction,
      double reach,
      List<GunPortals.Route> routes,
      Predicate<Entity> target) {
    var level = actor.level();
    double travelled = 0;
    for (int hop = 0; ; hop++) {
      Vec3 end = start.add(direction.scale(reach - travelled));
      var block =
          level.clip(
              new ClipContext(
                  start, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, actor));
      HitResult hit = block;
      var endPoint = PortalShips.hitPoint(level, block, 1);
      double nearest = start.distanceTo(endPoint);
      for (var entity :
          level.getEntities(actor, new AABB(start, endPoint).inflate(1), target)) {
        var box = entity.getBoundingBox().inflate(entity.getPickRadius());
        var pos = box.contains(start) ? start : box.clip(start, end).orElse(null);
        if (pos != null && start.distanceTo(pos) < nearest) {
          hit = new EntityHitResult(entity, pos);
          nearest = start.distanceTo(pos);
        }
      }
      GunPortals.Route first = null;
      Vec3 point = null;
      double seam = nearest + .00001;
      for (var route : routes) {
        var from = route.from();
        if (from.dimension() != level.dimension()) continue;
        double speed = direction.dot(from.normal());
        if (speed >= -1e-7) continue;
        double t = from.center().subtract(start).dot(from.normal()) / speed;
        if (t < 0 || t >= seam) continue;
        var p = start.add(direction.scale(t));
        if (GunTraversal.inside(from, p)) {
          first = route;
          point = p;
          seam = t;
        }
      }
      if (first == null || hop >= 4)
        return new PortalRay(hit, direction, travelled + nearest, hop > 0);
      start = first.point(point).add(first.to().normal().scale(.001));
      direction = first.vector(direction);
      travelled += seam;
    }
  }
}
