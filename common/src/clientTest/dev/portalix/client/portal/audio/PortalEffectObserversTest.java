package dev.portalix.client.portal.audio;

import static dev.portalix.test.ClientPortalFixtures.endpoint;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.portalix.api.PortalEndpoint;
import dev.portalix.portal.audio.PortalSoundPropagation.Observer;
import dev.portalix.portal.geometry.PortalAperture;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.BiPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class PortalEffectObserversTest {
  @Test
  void samplingPartitionsReachableBlocksWithOneStableFrontSideOwner() {
    var primary = new BlockPos(-17, 5, -33);
    var local = new Observer(List.of(), new Vec3(-19.8, 6.2, -34.6), null);
    var overlap = new ArrayList<Observer>();
    overlap.add(local);
    for (var direction : Direction.values()) {
      var normal = Vec3.atLowerCornerOf(direction.getUnitVec3i());
      var center = Vec3.atCenterOf(primary).add(normal.scale(3));
      overlap.add(new Observer(List.of(), center.add(normal.scale(2)), endpoint(center, direction)));
    }
    // Coincident centers must still use input order, including the primary observer first.
    overlap.add(new Observer(List.of(), local.position(), endpoint(Vec3.atCenterOf(primary), Direction.WEST)));
    var islands = List.of(local,
        new Observer(List.of(), new Vec3(1000.3, 8.8, -2000.2), endpoint(new Vec3(1000, 5, -2000), Direction.UP)),
        new Observer(List.of(), new Vec3(-1000.4, -8.8, 2000.6), endpoint(new Vec3(-1000, -5, 2000), Direction.DOWN)));
    for (var observers : List.of(List.of(local), List.copyOf(overlap), islands)) {
      // Animation uses nextInt(r)-nextInt(r); weather uses nextInt(2r+1)-r.
      var far = EffectGrid.animation(observers, primary, 32);
      var near = EffectGrid.animation(observers, primary, 16);
      verify(observers, primary, 31, 31, (observer, sample) -> far.owner(sample) == observer);
      verify(observers, primary, 15, 15, (observer, sample) -> near.owner(sample) == observer);
      var weather = new PortalEffectObservers.Sampling(observers, primary, 4, 10);
      verify(observers, primary, 4, 10, weather::owns);
    }
  }

  @Test
  void denseCellsMatchAnExhaustiveSearchWithObliqueAndPartiallyCoveredExits() {
    var random = RandomSource.create(397100);
    var primary = new BlockPos(-8, 63, 16);
    var eye = Vec3.atCenterOf(primary);
    var observers = new ArrayList<Observer>();
    observers.add(new Observer(List.of(), eye, null));
    var dimension = endpoint(eye, Direction.NORTH).dimension();
    for (int i = 0; i < 320; i++) {
      var position = eye.add(random.nextDouble() * 32 - 16, random.nextDouble() * 8 - 4,
          random.nextDouble() * 32 - 16);
      var normal = new Vec3(random.nextDouble() - .5, random.nextDouble() - .5,
          random.nextDouble() - .5).normalize();
      var exit = new PortalEndpoint(dimension, position.add(normal.scale(random.nextDouble() * 18)),
          normal, new Vec3(0, 1, 0), 1, 2);
      observers.add(new Observer(List.of(), position, exit));
    }
    for (int radius : new int[] {16, 32}) {
      var grid = EffectGrid.animation(observers, primary, radius);
      for (int i = 0; i < 4096; i++) {
        var sample = primary.offset(random.nextInt(96) - 48, random.nextInt(72) - 36,
            random.nextInt(96) - 48);
        assertSame(nearest(observers, primary, sample, radius - 1, radius - 1), grid.owner(sample));
      }
    }
  }

  @Test
  void remoteDrawsPreserveVanillaFrequencyAcrossCellBoundariesAndOverlappingOrigins() {
    var primary = new BlockPos(-12, 0, 0);
    var local = new Observer(List.of(), Vec3.atCenterOf(primary), null);
    var left = new Observer(List.of(), new Vec3(-2.5, .5, .5), endpoint(new Vec3(-5, 0, 0), Direction.EAST));
    var right = new Observer(List.of(), new Vec3(8.5, .5, .5), endpoint(new Vec3(17, 0, 0), Direction.WEST));
    var isolated = new Observer(List.of(), new Vec3(90.5, .5, .5), endpoint(new Vec3(89, 0, 0), Direction.EAST));
    var observers = List.of(local, left, right, isolated);
    var random = RandomSource.create(20975);
    int ticks = 512;
    for (int radius : new int[] {16, 32}) {
      var grid = EffectGrid.animation(observers, primary, radius);
      int[] counts = new int[160];
      for (int tick = 0; tick < ticks; tick++) {
        grid.animateRemote(random, (owner, x, y, z) -> {
          assertTrue(Math.abs(y) < radius && Math.abs(z) < radius);
          assertSame(grid.owner(new BlockPos(x, y, z)), owner);
          counts[x + 32]++;
        });
      }
      // All centers have the same y and z. Summing the vanilla weights over both axes leaves
      // the triangular distribution on x, clipped to the winning observer's side of its exit.
      for (int i = 0; i < counts.length; i++) {
        int x = i - 32;
        var owner = nearest(observers, primary, new BlockPos(x, 0, 0), radius - 1, radius - 1);
        double expected = 0;
        if (owner != null && owner != local) {
          int offset = x - BlockPos.containing(owner.position()).getX();
          expected = ticks * 667.0 * (radius - Math.abs(offset)) / (radius * radius);
        }
        assertEquals(expected, counts[i], 6 * Math.sqrt(expected), "x=" + x + ", radius=" + radius);
      }
    }
  }

  private static void verify(List<Observer> observers, BlockPos primary,
      int horizontal, int vertical, BiPredicate<Observer, BlockPos> owns) {
    var samples = new HashSet<BlockPos>();
    for (var observer : observers) {
      var origin = observer.exit() == null ? primary : BlockPos.containing(observer.position());
      for (int x : offsets(horizontal))
        for (int y : offsets(vertical))
          for (int z : offsets(horizontal)) samples.add(origin.offset(x, y, z));
    }
    for (var sample : samples) {
      var owner = nearest(observers, primary, sample, horizontal, vertical);
      int owners = 0;
      for (var observer : observers) {
        boolean owned = owns.test(observer, sample);
        assertEquals(owner == observer, owned, "sampling ownership at " + sample);
        if (owned) owners++;
      }
      assertEquals(owner == null ? 0 : 1, owners);
    }
  }

  private static Observer nearest(List<Observer> observers, BlockPos primary, BlockPos sample,
      int horizontal, int vertical) {
    var point = Vec3.atCenterOf(sample);
    Observer owner = null;
    double nearest = Double.POSITIVE_INFINITY;
    for (var candidate : observers) {
      var origin = candidate.exit() == null ? primary : BlockPos.containing(candidate.position());
      if (Math.abs(sample.getX() - origin.getX()) > horizontal
          || Math.abs(sample.getY() - origin.getY()) > vertical
          || Math.abs(sample.getZ() - origin.getZ()) > horizontal) continue;
      var exit = candidate.exit();
      if (exit != null && point.subtract(exit.center()).dot(exit.normal()) < -PortalAperture.PLANE_EPSILON)
        continue;
      double distance = candidate.position().distanceToSqr(point);
      if (distance < nearest) {
        owner = candidate;
        nearest = distance;
      }
    }
    return owner;
  }

  private static int[] offsets(int radius) {
    return new int[] {-radius - 1, -radius, -radius + 1, 0, radius - 1, radius, radius + 1};
  }
}
