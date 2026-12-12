package dev.portalix.client.portal.audio;

import dev.portalix.client.portal.audio.PortalEffectObservers.BlockAnimation;
import dev.portalix.portal.audio.PortalSoundPropagation.Observer;
import dev.portalix.portal.geometry.PortalAperture;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class EffectGrid {
  private static final int VANILLA_DRAWS = 667;
  private static final double DISTANCE_SQUARED_EPSILON = 1e-9;

  private final Long2ObjectOpenHashMap<Cell> cells = new Long2ObjectOpenHashMap<>();
  private final int horizontal;
  private final int vertical;
  private final int size;

  static EffectGrid animation(List<Observer> observers, BlockPos primary, int radius) {
    return new EffectGrid(observers, primary, radius - 1, radius - 1, radius / 2);
  }

  EffectGrid(List<Observer> observers, BlockPos primary, int horizontal, int vertical, int size) {
    this.horizontal = horizontal;
    this.vertical = vertical;
    this.size = size;
    for (var observer : observers) {
      var origin = observer.exit() == null ? primary : BlockPos.containing(observer.position());
      add(new Region(observer, origin));
    }
    for (var cell : cells.values()) cell.prune(size, horizontal, vertical);
  }

  private void add(Region region) {
    var origin = region.origin;
    int x0 = origin.getX() - horizontal, x1 = origin.getX() + horizontal;
    int y0 = origin.getY() - vertical, y1 = origin.getY() + vertical;
    int z0 = origin.getZ() - horizontal, z1 = origin.getZ() + horizontal;
    var exit = region.observer.exit();
    var n = exit == null ? Vec3.ZERO : exit.normal();
    if (!region.inFront((n.x > 0 ? x1 : x0) + .5, (n.y > 0 ? y1 : y0) + .5,
        (n.z > 0 ? z1 : z0) + .5)) return;
    int lastX = Math.floorDiv(x1, size), lastY = Math.floorDiv(y1, size), lastZ = Math.floorDiv(z1, size);
    for (int x = Math.floorDiv(x0, size); x <= lastX; x++) {
      double px = extreme(x * size, x0, x1, n.x);
      for (int y = Math.floorDiv(y0, size); y <= lastY; y++) {
        double py = extreme(y * size, y0, y1, n.y);
        for (int z = Math.floorDiv(z0, size); z <= lastZ; z++) {
          if (!region.inFront(px, py, extreme(z * size, z0, z1, n.z))) continue;
          long key = BlockPos.asLong(x, y, z);
          var cell = cells.get(key);
          if (cell == null) {
            cell = new Cell(x * size, y * size, z * size);
            cells.put(key, cell);
          }
          cell.regions.add(region);
        }
      }
    }
  }

  // Farthest block center along the exit normal inside both the cell and the sample range.
  private double extreme(int start, int min, int max, double normal) {
    return (normal > 0 ? Math.min(start + size - 1, max) : Math.max(start, min)) + .5;
  }

  private int peakWeight(Cell cell, int radius) {
    int peak = 0;
    for (int i = 0; i < cell.regions.size(); i++) {
      var region = cell.regions.get(i);
      if (region.observer.exit() == null) continue;
      var origin = region.origin;
      int weight = region.weight(Math.clamp(origin.getX(), cell.x, cell.x + size - 1),
          Math.clamp(origin.getY(), cell.y, cell.y + size - 1),
          Math.clamp(origin.getZ(), cell.z, cell.z + size - 1), radius);
      peak = Math.max(peak, weight);
    }
    return peak;
  }

  @Nullable Observer owner(BlockPos pos) {
    var cell = cells.get(BlockPos.asLong(Math.floorDiv(pos.getX(), size),
        Math.floorDiv(pos.getY(), size), Math.floorDiv(pos.getZ(), size)));
    if (cell == null) return null;
    var region = cell.nearest(pos.getX(), pos.getY(), pos.getZ(), horizontal, vertical);
    return region == null ? null : region.observer;
  }

  void animateRemote(RandomSource random, BlockAnimation animation) {
    int radius = horizontal + 1;
    int volume = size * size * size;
    double denominator = Math.pow(radius, 6);
    for (var cell : cells.values()) {
      int peak = peakWeight(cell, radius);
      if (peak == 0) continue;
      // nextInt(r) - nextInt(r) gives each offset weight r - |offset|, out of r².
      // Propose uniformly at the cell's maximum weight, then thin to the owner's weight.
      double logMiss = Math.log1p(-peak * (double) volume / denominator);
      for (int trial = 0; trial < VANILLA_DRAWS; trial++) {
        // Skip runs of failed Bernoulli trials without visiting all 667 vanilla draws.
        double missed = Math.log1p(-random.nextDouble()) / logMiss;
        if (missed >= VANILLA_DRAWS - trial) break;
        trial += (int) missed;
        int offset = random.nextInt(volume);
        int x = cell.x + offset % size;
        int y = cell.y + offset / size % size;
        int z = cell.z + offset / (size * size);
        var region = cell.nearest(x, y, z, horizontal, vertical);
        if (region == null || region.observer.exit() == null) continue;
        if (random.nextInt(peak) < region.weight(x, y, z, radius))
          animation.tick(region.observer, x, y, z);
      }
    }
  }

  private record Region(Observer observer, BlockPos origin) {
    int weight(int x, int y, int z, int radius) {
      return (radius - Math.abs(x - origin.getX())) * (radius - Math.abs(y - origin.getY()))
          * (radius - Math.abs(z - origin.getZ()));
    }

    boolean covers(double x, double y, double z, double half, int horizontal, int vertical) {
      if (Math.abs(x - .5 - origin.getX()) + half > horizontal
          || Math.abs(y - .5 - origin.getY()) + half > vertical
          || Math.abs(z - .5 - origin.getZ()) + half > horizontal) return false;
      if (observer.exit() == null) return true;
      var n = observer.exit().normal();
      return inFront(x - Math.copySign(half, n.x), y - Math.copySign(half, n.y),
          z - Math.copySign(half, n.z));
    }

    boolean inFront(double x, double y, double z) {
      return observer.exit() == null || PortalAperture.signedDistance(observer.exit(), x, y, z)
          >= -PortalAperture.PLANE_EPSILON;
    }
  }

  private static final class Cell {
    final int x, y, z;
    final ArrayList<Region> regions = new ArrayList<>();

    Cell(int x, int y, int z) {
      this.x = x;
      this.y = y;
      this.z = z;
    }

    // Only an observer eligible at every block in the cell can disqualify another one outright.
    void prune(int size, int horizontal, int vertical) {
      if (regions.size() < 2) return;
      double cx = x + size * .5, cy = y + size * .5, cz = z + size * .5;
      double half = (size - 1) * .5;
      Vec3 reference = null;
      double best = Double.POSITIVE_INFINITY;
      for (int i = 0; i < regions.size(); i++) {
        var region = regions.get(i);
        var position = region.observer.position();
        double distance = position.distanceToSqr(cx, cy, cz);
        if (distance >= best || !region.covers(cx, cy, cz, half, horizontal, vertical)) continue;
        best = distance;
        reference = position;
      }
      if (reference == null) return;
      // Squared distance differences are affine. Test the corner most favorable to each challenger.
      int kept = 0;
      for (int i = 0; i < regions.size(); i++) {
        var region = regions.get(i);
        var p = region.observer.position();
        double px = cx + Math.copySign(half, p.x - reference.x);
        double py = cy + Math.copySign(half, p.y - reference.y);
        double pz = cz + Math.copySign(half, p.z - reference.z);
        if (p.distanceToSqr(px, py, pz) <= reference.distanceToSqr(px, py, pz) + DISTANCE_SQUARED_EPSILON)
          regions.set(kept++, region);
      }
      if (kept < regions.size()) regions.subList(kept, regions.size()).clear();
    }

    @Nullable Region nearest(int x, int y, int z, int horizontal, int vertical) {
      Region owner = null;
      double best = Double.POSITIVE_INFINITY;
      for (int i = 0; i < regions.size(); i++) {
        var region = regions.get(i);
        var origin = region.origin;
        if (Math.abs(x - origin.getX()) > horizontal || Math.abs(y - origin.getY()) > vertical
            || Math.abs(z - origin.getZ()) > horizontal) continue;
        double distance = region.observer.position().distanceToSqr(x + .5, y + .5, z + .5);
        if (distance < best && region.inFront(x + .5, y + .5, z + .5)) {
          best = distance;
          owner = region;
        }
      }
      return owner;
    }
  }
}
