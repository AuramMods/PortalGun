package dev.portalix.client.portal.scene;

import static dev.portalix.test.ClientPortalFixtures.endpoint;
import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.portalix.client.portal.scene.PortalParticleViews.View;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

class PortalParticleViewsTest {
  @Test
  void publishedViewsKeepOnlyTheNearestEligibleDistanceUntilReplaced() {
    var views = new PortalParticleViews();
    var frame = new ArrayList<View>();
    frame.add(new View(endpoint(Vec3.ZERO, Direction.SOUTH), new Vec3(0, 0, -2)));
    frame.add(new View(endpoint(Vec3.ZERO, Direction.NORTH), new Vec3(0, 0, 1)));
    views.publish(frame);
    frame.clear();
    assertEquals(9, views.distanceSquared(100, 0, 0, 1));
    assertEquals(4, views.distanceSquared(4, 0, 0, 1));
    assertEquals(1, views.distanceSquared(100, 0, 0, 0));
    views.clear();
    assertEquals(100, views.distanceSquared(100, 0, 0, 1));
  }

  @Test
  void concurrentParticleQueriesNeverCombineTwoFrames() throws Exception {
    var views = new PortalParticleViews();
    var exit = endpoint(Vec3.ZERO, Direction.SOUTH);
    var near = new View(exit, new Vec3(0, 0, -1));
    var far = new View(exit, new Vec3(0, 0, -9));
    var first = List.of(near, far);
    var second = List.of(far, far, near);
    views.publish(first);
    var ready = new CountDownLatch(2);
    try (var workers = Executors.newFixedThreadPool(2)) {
      var queries = new ArrayList<Future<?>>();
      for (int i = 0; i < 2; i++) {
        queries.add(workers.submit(() -> {
          ready.countDown();
          for (int j = 0; j < 50_000; j++)
            assertEquals(4, views.distanceSquared(400, 0, 0, 1));
        }));
      }
      ready.await();
      for (int i = 0; i < 50_000; i++) views.publish((i & 1) == 0 ? second : first);
      for (var query : queries) query.get();
    }
  }
}
