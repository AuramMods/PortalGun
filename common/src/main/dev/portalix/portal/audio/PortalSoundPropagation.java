package dev.portalix.portal.audio;

import com.google.common.base.Suppliers;
import dev.portalix.api.PortalEndpoint;
import dev.portalix.portal.PortalLink;
import dev.portalix.portal.PortalRoutes;
import dev.portalix.portal.geometry.PortalAperture;
import dev.portalix.portal.geometry.PortalTransform;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public final class PortalSoundPropagation {
  private static final double SURFACE_OFFSET = 1e-4;

  private PortalSoundPropagation() {}

  public static Routes prepare(List<PortalLink> links) {
    var openings = new ArrayList<AcousticLink>(links.size());
    for (var link : links) {
      var opening = Opening.aperture(link);
      var transform = link.transform();
      var bounds = opening.bounds();
      openings.add(new AcousticLink(link, opening, transform, bounds, transform.bounds(bounds)));
    }
    var routes = new ArrayList<Route>();
    for (var first : openings) {
      var inverse = first.link.inverse();
      var inverseTransform = first.transform.inverse();
      var exit = first.link.exit().endpoint();
      routes.add(new Route(List.of(first.link), first.opening, null, first.transform, null,
          first.entranceBounds, first.exitBounds, 0));
      for (var second : openings) {
        if (PortalRoutes.sameIdentity(first.link, second.link)
            || PortalRoutes.sameIdentity(inverse, second.link)) continue;
        var entrance = second.link.entrance().endpoint();
        var outgoing = first.opening.clip(
            inverseTransform.point(entrance.center()), inverseTransform.vector(entrance.normal()));
        if (outgoing == null) continue;
        var incoming = second.opening.clip(exit.center(), exit.normal());
        if (incoming != null)
          routes.add(new Route(
              List.of(first.link, second.link), outgoing, incoming, first.transform, second.transform,
              first.entranceBounds, second.exitBounds, distance(first.exitBounds, second.entranceBounds)));
      }
    }
    return new Routes(List.copyOf(routes));
  }

  private static double distance(AABB first, AABB second) {
    double x = Math.max(0, Math.max(first.minX - second.maxX, second.minX - first.maxX));
    double y = Math.max(0, Math.max(first.minY - second.maxY, second.minY - first.maxY));
    double z = Math.max(0, Math.max(first.minZ - second.maxZ, second.minZ - first.maxZ));
    return Math.sqrt(x * x + y * y + z * z);
  }

  private record AcousticLink(PortalLink link, Opening opening, PortalTransform transform,
      AABB entranceBounds, AABB exitBounds) {}

  public static final class Routes {
    private final List<Route> routes;
    private final Supplier<RouteIndex> index;

    private Routes(List<Route> routes) {
      this.routes = routes;
      index = Suppliers.memoize(() -> RouteIndex.build(routes, 0, routes.size()));
    }

    private record Center(BlockPos position, PortalEndpoint exit) {}

    public List<Observer> effectObservers(Vec3 listener, double range, BlockPos primary) {
      var accepted = new HashSet<Center>();
      var observers = new ArrayList<Observer>();
      for (var route : routes) {
        var exit = route.links.getLast().exit().endpoint();
        Vec3 emitter = outward(exit, exit.center());
        if (!route.frontFacing(listener, emitter)) continue;
        var opening = route.second == null ? route.first : route.second;
        double radius = Math.hypot(opening.halfWidth, opening.halfHeight);
        Vec3 image = route.image(emitter);
        if (listener.distanceTo(image) - radius > range) continue;
        Vec3 position = route.firstTransform.point(listener);
        if (route.secondTransform != null) position = route.secondTransform.point(position);
        var block = BlockPos.containing(position);
        if (block.equals(primary)) continue;
        var center = new Center(block, exit);
        // Keep the first reachable route for weather and particles. A shorter route to
        // this block can still succeed when an earlier one bends around a distant rim.
        if (accepted.contains(center)) continue;
        if (route.bends(listener, emitter, image).distance - radius > range) continue;
        accepted.add(center);
        observers.add(new Observer(route.links, position, exit));
      }
      return List.copyOf(observers);
    }

    public double delayDistanceSquared(Vec3 listener, Vec3 emitter) {
      return distanceSquared(listener, emitter, Double.NEGATIVE_INFINITY);
    }

    public boolean withinDistance(Vec3 listener, Vec3 emitter, double range) {
      double limit = range * range;
      return distanceSquared(listener, emitter, limit) <= limit;
    }

    public boolean closerThan(Vec3 listener, Vec3 emitter, double range) {
      double limit = range * range;
      return range > 0 && distanceSquared(listener, emitter, Math.nextDown(limit)) < limit;
    }

    private double distanceSquared(Vec3 listener, Vec3 emitter, double stopAtSquared) {
      double distance = listener.distanceTo(emitter);
      double squared = distance * distance;
      if (squared <= stopAtSquared) return squared;
      // Keep the same tie-breaking as the gain-based delay search.
      double bestGain = delayGain(distance);
      for (var route : routes) {
        if (!route.frontFacing(listener, emitter)) continue;
        Vec3 image = route.image(emitter);
        if (delayGain(listener.distanceTo(image)) <= bestGain) continue;
        double candidate = route.bends(listener, emitter, image).distance;
        double gain = delayGain(candidate);
        if (gain > bestGain) {
          bestGain = gain;
          squared = candidate * candidate;
          if (squared <= stopAtSquared) return squared;
        }
      }
      return squared;
    }

    private static double delayGain(double distance) {
      return 1 / (1 + distance);
    }

    public Path findPath(
        Vec3 listener,
        Vec3 emitter,
        DoubleUnaryOperator distanceGain,
        double sourceRadius,
        Transmission transmission) {
      return beginSearch(listener, emitter, distanceGain, sourceRadius, transmission).resolve(transmission);
    }

    public int size() {
      return routes.size();
    }

    public PathSearch beginSearch(
        Vec3 listener, Vec3 emitter, DoubleUnaryOperator distanceGain, double sourceRadius,
        Transmission transmission) {
      double distance = listener.distanceTo(emitter);
      double directGain = Math.max(0, distanceGain.applyAsDouble(distance));
      double directTransmission = directGain > 0 ? transmission.gain(listener, emitter, sourceRadius) : 1;
      var direct = new Path(List.of(), emitter, directGain, directTransmission, distance);
      return new PathSearch(this, listener, emitter, distanceGain, sourceRadius, direct);
    }
  }

  public static final class PathSearch {
    private final Routes topology;
    private final Vec3 listener;
    private final Vec3 emitter;
    private final DoubleUnaryOperator distanceGain;
    private final double sourceRadius;
    private final double directGain;
    private final double farGain;
    private Path best;
    private BitSet candidates;

    private PathSearch(Routes topology, Vec3 listener, Vec3 emitter, DoubleUnaryOperator distanceGain,
        double sourceRadius, Path direct) {
      this.topology = topology;
      this.listener = listener;
      this.emitter = emitter;
      this.distanceGain = distanceGain;
      this.sourceRadius = sourceRadius;
      best = direct;
      directGain = direct.gain();
      // Source's low-gain tail can fall below its far-distance floor.
      farGain = topology.routes.isEmpty() ? 0 : Math.max(0, distanceGain.applyAsDouble(Double.POSITIVE_INFINITY));
    }

    /**
     * Reuse only the read-only candidate bits. Equal attenuation functions must represent
     * the same immutable curve. World transmission is still evaluated by resolve.
     */
    public boolean reuseScreen(@Nullable PathSearch previous) {
      if (previous == null || previous.candidates == null || topology != previous.topology
          || directGain != previous.directGain || !listener.equals(previous.listener)
          || !emitter.equals(previous.emitter) || !distanceGain.equals(previous.distanceGain)) return false;
      candidates = previous.candidates;
      return true;
    }

    /** Optional worker phase. Only the direct gain and immutable acoustic geometry are needed. */
    public void screen() {
      candidates = new BitSet();
      if (!topology.routes.isEmpty()) visit(topology.index.get(), null);
    }

    public Path resolve(Transmission transmission) {
      if (topology.routes.isEmpty()) return best;
      if (candidates == null) {
        visit(topology.index.get(), transmission);
      } else {
        // The direct path was a lower bound. Recheck against the current winner in route
        // order to preserve exact ties and avoid tracing losing paths through the world.
        for (int i = candidates.nextSetBit(0); i >= 0; i = candidates.nextSetBit(i + 1)) {
          var route = topology.routes.get(i);
          var image = route.image(emitter);
          if (competitive(listener.distanceTo(image))) consider(route, image, transmission);
        }
      }
      return best;
    }

    private boolean competitive(double distance) {
      return Math.max(farGain, distanceGain.applyAsDouble(distance)) > best.gain();
    }

    private boolean competitive(AABB entrance, double middle, AABB exit) {
      return competitive(Math.sqrt(entrance.distanceToSqr(listener))
          + middle + Math.sqrt(exit.distanceToSqr(emitter)));
    }

    private void consider(Route route, Vec3 image, Transmission transmission) {
      // Different openings can map the emitter to the same image. Bound each physical
      // segment separately before solving the bends, using the current winning gain.
      if (!competitive(route.entranceBounds, route.middleDistance, route.exitBounds)) return;
      var path = route.path(listener, emitter, image, distanceGain, sourceRadius, transmission, best.gain());
      if (path != null) best = path;
    }

    private void visit(RouteIndex index, @Nullable Transmission transmission) {
      if (!competitive(index.entranceBounds, index.middleDistance, index.exitBounds)) return;
      if (index.left != null) {
        visit(index.left, transmission);
        visit(index.right, transmission);
        return;
      }
      for (int i = index.from; i < index.to; i++) {
        var route = topology.routes.get(i);
        if (!route.frontFacing(listener, emitter)) continue;
        if (transmission == null) {
          if (competitive(route.imageDistance(listener, emitter))) candidates.set(i);
        } else {
          Vec3 image = route.image(emitter);
          if (competitive(listener.distanceTo(image))) consider(route, image, transmission);
        }
      }
    }
  }

  private static final class RouteIndex {
    private final int from;
    private final int to;
    private final AABB entranceBounds;
    private final AABB exitBounds;
    private final double middleDistance;
    private final RouteIndex left;
    private final RouteIndex right;

    private RouteIndex(int from, int to, AABB entranceBounds, AABB exitBounds,
        double middleDistance, RouteIndex left, RouteIndex right) {
      this.from = from;
      this.to = to;
      this.entranceBounds = entranceBounds;
      this.exitBounds = exitBounds;
      this.middleDistance = middleDistance;
      this.left = left;
      this.right = right;
    }

    static RouteIndex build(List<Route> routes, int from, int to) {
      if (to - from > 8) {
        int middle = (from + to) >>> 1;
        var left = build(routes, from, middle);
        var right = build(routes, middle, to);
        return new RouteIndex(from, to, left.entranceBounds.minmax(right.entranceBounds),
            left.exitBounds.minmax(right.exitBounds), Math.min(left.middleDistance, right.middleDistance),
            left, right);
      }
      var first = routes.get(from);
      var entrances = first.entranceBounds;
      var exits = first.exitBounds;
      double shortest = first.middleDistance;
      for (int i = from + 1; i < to; i++) {
        var route = routes.get(i);
        entrances = entrances.minmax(route.entranceBounds);
        exits = exits.minmax(route.exitBounds);
        shortest = Math.min(shortest, route.middleDistance);
      }
      return new RouteIndex(from, to, entrances, exits, shortest, null, null);
    }
  }

  private record Route(
      List<PortalLink> links,
      Opening first,
      Opening second,
      PortalTransform firstTransform,
      PortalTransform secondTransform,
      AABB entranceBounds,
      AABB exitBounds,
      double middleDistance) {
    boolean frontFacing(Vec3 listener, Vec3 emitter) {
      return PortalAperture.signedDistance(first.portal, listener) >= -PortalAperture.PLANE_EPSILON
          && PortalAperture.signedDistance(links.getLast().exit().endpoint(), emitter)
              >= -PortalAperture.PLANE_EPSILON;
    }

    Vec3 image(Vec3 emitter) {
      return firstTransform.inversePoint(
          secondTransform == null ? emitter : secondTransform.inversePoint(emitter));
    }

    double imageDistance(Vec3 listener, Vec3 emitter) {
      return listener.distanceTo(image(emitter));
    }

    Bends bends(Vec3 listener, Vec3 emitter, Vec3 image) {
      Vec3 firstPoint = first.shortestPoint(listener, image);
      Vec3 firstExit = firstTransform.point(firstPoint);
      Vec3 secondPoint = null;
      if (second != null) {
        Vec3 lastImage = secondTransform.inversePoint(emitter);
        secondPoint = second.shortestPoint(firstExit, lastImage);
        double previousLength = Double.POSITIVE_INFINITY;
        // Each update minimizes one bend of the convex path through the two openings.
        for (int pass = 0; pass < 32; pass++) {
          firstPoint = first.shortestPoint(listener, firstTransform.inversePoint(secondPoint));
          firstExit = firstTransform.point(firstPoint);
          secondPoint = second.shortestPoint(firstExit, lastImage);
          double length = listener.distanceTo(firstPoint)
              + firstExit.distanceTo(secondPoint)
              + secondPoint.distanceTo(lastImage);
          if (previousLength - length <= 1e-8) break;
          previousLength = length;
        }
      }
      double distance = listener.distanceTo(firstPoint);
      Vec3 lastExit = firstExit;
      if (secondPoint != null) {
        distance += firstExit.distanceTo(secondPoint);
        lastExit = secondTransform.point(secondPoint);
      }
      distance += lastExit.distanceTo(emitter);
      return new Bends(firstPoint, firstExit, secondPoint, lastExit, distance);
    }

    Path path(
        Vec3 listener,
        Vec3 emitter,
        Vec3 image,
        DoubleUnaryOperator distanceGain,
        double sourceRadius,
        Transmission transmission,
        double bestGain) {
      var bends = bends(listener, emitter, image);
      double attenuation = Math.max(0, distanceGain.applyAsDouble(bends.distance));
      if (attenuation <= bestGain) return null;
      double gain = transmission.gain(listener, outward(first.portal, bends.firstPoint), 0);
      if (attenuation * gain <= bestGain) return null;
      if (bends.secondPoint != null) {
        gain *= transmission.gain(
            outward(links.getFirst().exit().endpoint(), bends.firstExit),
            outward(second.portal, bends.secondPoint), 0);
        if (attenuation * gain <= bestGain) return null;
      }
      gain *= transmission.gain(
          outward(links.getLast().exit().endpoint(), bends.lastExit), emitter, sourceRadius);
      if (!(attenuation * gain > bestGain)) return null;
      Vec3 direction = bends.firstPoint.subtract(listener);
      if (direction.lengthSqr() < 1e-12)
        direction = (bends.secondPoint == null ? image : firstTransform.inversePoint(bends.secondPoint))
            .subtract(listener);
      if (direction.lengthSqr() < 1e-12) direction = first.portal.normal().scale(-1);
      Vec3 position = listener.add(direction.normalize().scale(bends.distance));
      return new Path(links, position, attenuation, gain, bends.distance);
    }
  }

  private record Bends(Vec3 firstPoint, Vec3 firstExit, Vec3 secondPoint, Vec3 lastExit, double distance) {}

  private record Opening(
      PortalEndpoint portal, List<Vec3> vertices, BoundaryClip clipping,
      double halfWidth, double halfHeight, boolean hasArea) {
    AABB bounds() {
      Vec3 right = portal.right().scale(halfWidth), up = portal.up().scale(halfHeight);
      Vec3 center = portal.center();
      double x = Math.abs(right.x) + Math.abs(up.x);
      double y = Math.abs(right.y) + Math.abs(up.y);
      double z = Math.abs(right.z) + Math.abs(up.z);
      return new AABB(center.x - x, center.y - y, center.z - z,
          center.x + x, center.y + y, center.z + z).inflate(PortalAperture.PLANE_EPSILON);
    }

    static Opening aperture(PortalLink link) {
      var portal = link.entrance().endpoint();
      var aperture = PortalAperture.limitingAperture(link);
      if (aperture.normal().y == 1) {
        return new Opening(portal, List.of(), null,
            PortalAperture.passageHalfWidth(aperture), PortalAperture.passageHalfHeight(aperture), true);
      }
      Vec3 right = portal.right().scale(portal.width() / 2);
      Vec3 up = portal.up().scale(portal.height() / 2);
      Vec3 center = portal.center();
      var vertices = List.of(
          center.subtract(right).subtract(up), center.add(right).subtract(up),
          center.add(right).add(up), center.subtract(right).add(up));
      return new Opening(portal, vertices, null, portal.width() / 2, portal.height() / 2,
          hasArea(portal, vertices));
    }

    Opening clip(Vec3 center, Vec3 normal) {
      if (vertices.isEmpty()) {
        double a = portal.right().dot(normal) * halfWidth;
        double b = portal.up().dot(normal) * halfHeight;
        double distance = portal.center().subtract(center).dot(normal);
        double extent = Math.hypot(a, b);
        if (distance >= extent) return this;
        if (distance <= -extent) return null;
        double x = -distance * a / (extent * extent);
        double y = -distance * b / (extent * extent);
        double halfChord = Math.sqrt(Math.max(0, 1 - distance * distance / (extent * extent)));
        Vec3 midpoint = portal.center().add(portal.right().scale(x * halfWidth))
            .add(portal.up().scale(y * halfHeight));
        Vec3 offset = portal.right().scale(-b * halfWidth * halfChord / extent)
            .add(portal.up().scale(a * halfHeight * halfChord / extent));
        return new Opening(portal, vertices,
            new BoundaryClip(center, normal, midpoint.subtract(offset), midpoint.add(offset)),
            halfWidth, halfHeight, true);
      }
      boolean allRetained = true, allDiscarded = true;
      for (var vertex : vertices) {
        double distance = planeDistance(vertex, center, normal);
        allRetained &= distance >= 0;
        allDiscarded &= distance < 0;
        if (!allRetained && !allDiscarded) break;
      }
      if (allRetained) return hasArea ? this : null;
      if (allDiscarded) return null;

      var clipped = new ArrayList<Vec3>(vertices.size() + 1);
      Vec3 previous = vertices.getLast();
      double previousDistance = planeDistance(previous, center, normal);
      for (var vertex : vertices) {
        double distance = planeDistance(vertex, center, normal);
        if ((previousDistance < 0) != (distance < 0))
          clipped.add(previous.lerp(vertex, previousDistance / (previousDistance - distance)));
        if (distance >= 0) clipped.add(vertex);
        previous = vertex;
        previousDistance = distance;
      }
      return hasArea(portal, clipped)
          ? new Opening(portal, List.copyOf(clipped), null, halfWidth, halfHeight, true) : null;
    }

    private static double planeDistance(Vec3 vertex, Vec3 point, Vec3 normal) {
      return (vertex.x - point.x) * normal.x + (vertex.y - point.y) * normal.y
          + (vertex.z - point.z) * normal.z;
    }

    private static boolean hasArea(PortalEndpoint portal, List<Vec3> vertices) {
      if (vertices.isEmpty()) return false;
      double area = 0;
      var previous = vertices.getLast();
      for (var vertex : vertices) {
        area += previous.subtract(portal.center()).cross(vertex.subtract(portal.center()))
            .dot(portal.normal());
        previous = vertex;
      }
      return !(area <= 1e-12);
    }

    Vec3 shortestPoint(Vec3 from, Vec3 to) {
      double firstDistance = Math.abs(PortalAperture.signedDistance(portal, from));
      double secondDistance = Math.abs(PortalAperture.signedDistance(portal, to));
      double sum = firstDistance + secondDistance;
      Vec3 point = from.lerp(to, sum > 0 ? firstDistance / sum : .5);
      point = point.subtract(portal.normal().scale(PortalAperture.signedDistance(portal, point)));
      if (vertices.isEmpty()) {
        Vec3 candidate = ellipsePoint(from, to, point);
        return clipping == null || candidate.subtract(clipping.center).dot(clipping.normal) >= 0
            ? candidate : shortestOnEdge(from, to, clipping.first, clipping.last);
      }
      boolean inside = true;
      Vec3 previous = vertices.getLast();
      for (var vertex : vertices) {
        if (vertex.subtract(previous).cross(point.subtract(previous)).dot(portal.normal()) < -1e-10) {
          inside = false;
          break;
        }
        previous = vertex;
      }
      if (inside) return point;
      Vec3 best = null;
      double shortest = Double.POSITIVE_INFINITY;
      previous = vertices.getLast();
      for (var vertex : vertices) {
        if (previous.distanceToSqr(vertex) > 0) {
          Vec3 candidate = shortestOnEdge(from, to, previous, vertex);
          double distance = from.distanceTo(candidate) + candidate.distanceTo(to);
          if (distance < shortest) {
            best = candidate;
            shortest = distance;
          }
        }
        previous = vertex;
      }
      return best;
    }

    private Vec3 ellipsePoint(Vec3 from, Vec3 to, Vec3 planeMinimum) {
      Vec3 rightAxis = portal.right(), upAxis = portal.up();
      Vec3 relative = planeMinimum.subtract(portal.center());
      double x = relative.dot(rightAxis) / halfWidth;
      double y = relative.dot(upAxis) / halfHeight;
      double radius = Math.hypot(x, y);
      if (radius <= 1) return planeMinimum;
      Vec3 a = from.subtract(portal.center()), b = to.subtract(portal.center());
      double ax = a.dot(rightAxis), ay = a.dot(upAxis), az = a.dot(portal.normal());
      double bx = b.dot(rightAxis), by = b.dot(upAxis), bz = b.dot(portal.normal());
      DoubleUnaryOperator length = theta -> {
        double dx = halfWidth * Math.cos(theta), dy = halfHeight * Math.sin(theta);
        return Math.sqrt((dx - ax) * (dx - ax) + (dy - ay) * (dy - ay) + az * az)
            + Math.sqrt((dx - bx) * (dx - bx) + (dy - by) * (dy - by) + bz * bz);
      };
      double angle = Math.atan2(y, x);
      double span = Math.acos(1 / radius);
      double left = angle - span, right = angle + span;
      double ratio = (Math.sqrt(5) - 1) / 2;
      double first = right - (right - left) * ratio;
      double second = left + (right - left) * ratio;
      double firstLength = length.applyAsDouble(first);
      double secondLength = length.applyAsDouble(second);
      // Convexity restricts the minimum to the arc visible from the plane minimum.
      for (int pass = 0; pass < 48 && right - left > 1e-9; pass++) {
        if (firstLength <= secondLength) {
          right = second;
          second = first;
          secondLength = firstLength;
          first = right - (right - left) * ratio;
          firstLength = length.applyAsDouble(first);
        } else {
          left = first;
          first = second;
          firstLength = secondLength;
          second = left + (right - left) * ratio;
          secondLength = length.applyAsDouble(second);
        }
      }
      double theta = (left + right) / 2;
      return portal.center().add(rightAxis.scale(halfWidth * Math.cos(theta)))
          .add(upAxis.scale(halfHeight * Math.sin(theta)));
    }

    private static Vec3 shortestOnEdge(Vec3 from, Vec3 to, Vec3 first, Vec3 last) {
      Vec3 edge = last.subtract(first);
      double length = edge.length();
      if (length == 0) return first;
      Vec3 axis = edge.scale(1 / length);
      Vec3 a = from.subtract(first), b = to.subtract(first);
      double x = a.dot(axis), y = b.dot(axis);
      double h = a.subtract(axis.scale(x)).length();
      double k = b.subtract(axis.scale(y)).length();
      double along = h + k > 0 ? (k * x + h * y) / (h + k) : (x + y) / 2;
      return first.add(axis.scale(Math.clamp(along, 0, length)));
    }
  }

  private record BoundaryClip(Vec3 center, Vec3 normal, Vec3 first, Vec3 last) {}

  private static Vec3 outward(PortalEndpoint portal, Vec3 point) {
    return point.add(portal.normal().scale(SURFACE_OFFSET));
  }

  @FunctionalInterface
  public interface Transmission {
    /** Fraction of the sound remaining after crossing the segment, from zero to one. */
    double gain(Vec3 start, Vec3 end, double sourceRadius);
  }

  public record Path(
      List<PortalLink> links, Vec3 position, double distanceGain, double transmission, double distance) {
    public double gain() {
      return distanceGain * transmission;
    }
  }

  public record Observer(List<PortalLink> links, Vec3 position, PortalEndpoint exit) {}
}
