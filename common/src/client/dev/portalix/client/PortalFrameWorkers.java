package dev.portalix.client;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** CPU work with disjoint inputs. The caller owns the batch again when forEach returns. */
public final class PortalFrameWorkers {
  private static final int MIN_ITEMS_PER_LANE = 4;
  // Leave CPU time for the integrated server, terrain builders and graphics driver.
  private static final int WORKERS = Math.clamp(Runtime.getRuntime().availableProcessors() - 2, 0, 4);
  private static final ExecutorService POOL = Executors.newFixedThreadPool(
      Math.max(1, WORKERS), Thread.ofPlatform().daemon().name("Portalix frame ", 1).factory());

  private PortalFrameWorkers() {}

  public static boolean canSplit(int count) {
    return WORKERS > 0 && count >= 2 * MIN_ITEMS_PER_LANE;
  }

  public static <T> void forEach(List<T> items, Consumer<T> work) {
    // Keep small views inline and share large batches with the calling thread.
    if (!canSplit(items.size())) {
      items.forEach(work);
      return;
    }
    int lanes = Math.min(WORKERS + 1, items.size() / MIN_ITEMS_PER_LANE);
    var tasks = new CompletableFuture<?>[lanes - 1];
    for (int i = 0; i < tasks.length; i++) {
      int lane = i;
      tasks[i] = CompletableFuture.runAsync(() -> runLane(items, work, lane, lanes), POOL);
    }
    try {
      runLane(items, work, lanes - 1, lanes);
    } finally {
      // A failure must not leave a worker mutating a simulation during the next tick.
      CompletableFuture.allOf(tasks).join();
    }
  }

  private static <T> void runLane(List<T> items, Consumer<T> work, int lane, int lanes) {
    for (int i = lane; i < items.size(); i += lanes) work.accept(items.get(i));
  }

  public static void close() {
    POOL.shutdown();
  }
}
