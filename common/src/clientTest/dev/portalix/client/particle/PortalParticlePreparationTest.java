package dev.portalix.client.particle;

import static dev.portalix.test.ClientPortalFixtures.endpoint;
import static org.junit.jupiter.api.Assertions.*;

import dev.portalix.client.PortalFrameWorkers;
import dev.portalix.item.PortalixVariant;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class PortalParticlePreparationTest {
  private static PortalParticleEffect simulation(int seed) {
    return new PortalParticleEffect(endpoint(Vec3.ZERO, Direction.SOUTH), PortalixVariant.STANDARD,
        seed % 2 == 0, seed, 0, 0);
  }

  @Test
  void translatedViewsReuseGeometryUntilPoseQualityTimeOrLifetimeChanges() {
    var effect = simulation(1);
    var right = new Vec3(1, 0, 0);
    var up = new Vec3(0, 1, 0);
    effect.prepare(.5, right, up, 1);
    assertTrue(effect.prepared(.5, right, up, 1));
    assertFalse(effect.prepared(.5, right.reverse(), up, 1));
    assertFalse(effect.prepared(.5, right, up, 2));
    assertFalse(effect.prepared(.51, right, up, 1));
    effect.advance(.6);
    assertFalse(effect.prepared(.5, right, up, 1));
    effect.prepare(.6, right, up, 1);
    effect.close(.6);
    assertFalse(effect.prepared(.6, right, up, 1));
  }

  @Test
  void parallelOpeningMotionAndClosureMatchSerialVertices() {
    var serial = new ArrayList<PortalParticleEffect>();
    var parallel = new ArrayList<PortalParticleEffect>();
    for (int i = 0; i < 21; i++) {
      serial.add(simulation(i));
      parallel.add(simulation(i));
    }
    Set<Thread> threads = ConcurrentHashMap.newKeySet();
    for (double time : new double[] {.12, .5, .99, 1, 1.08, 1.4}) {
      var right = time < .5 ? new Vec3(1, 0, 0) : new Vec3(0, 0, 1);
      var up = new Vec3(0, 1, 0);
      if (time == 1) {
        serial.forEach(effect -> effect.close(time));
        parallel.forEach(effect -> effect.close(time));
      }
      int stride = time < 1 ? 1 : 2;
      serial.forEach(sim -> sim.prepare(time, right, up, stride));
      PortalFrameWorkers.forEach(parallel, sim -> {
        threads.add(Thread.currentThread());
        sim.prepare(time, right, up, stride);
      });
      for (int i = 0; i < serial.size(); i++) {
        var expected = serial.get(i).geometry();
        var actual = parallel.get(i).geometry();
        if (time == .99) assertFalse(actual.isEmpty());
        assertEquals(expected.size(), actual.size());
        for (int j = 0; j < expected.size(); j++) {
          var a = expected.get(j);
          var b = actual.get(j);
          assertEquals(a.texture(), b.texture());
          assertEquals(a.vertices(), b.vertices());
          assertEquals(a.extent(), b.extent());
          assertEquals(a.persistentKey() == null, b.persistentKey() == null);
        }
      }
    }
    if (PortalFrameWorkers.canSplit(parallel.size())) assertTrue(threads.size() > 1);
  }
}
