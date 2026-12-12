package dev.portalix.client.portal.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

final class PortalFrameTerrainBudgetTest {
  @Test
  void plannedDestinationsShareOneWorkerAllowanceEvenBeforeTheirRenderersExist() {
    long frame = 8_000_000;
    PortalFrameTerrainBudget.planViews(null, 0, List.of());
    assertEquals(frame, PortalFrameTerrainBudget.deferredWorkerTime(frame));
    try {
      PortalFrameTerrainBudget.planViews(null, 1, List.of());
      assertEquals(frame / 2, PortalFrameTerrainBudget.deferredWorkerTime(frame));
      PortalFrameTerrainBudget.planViews(null, 9, List.of());
      assertEquals(frame / 2, PortalFrameTerrainBudget.deferredWorkerTime(frame));
      assertEquals(frame, PortalFrameTerrainBudget.deferredWorkerTime(frame * 2));
    } finally {
      PortalFrameTerrainBudget.planViews(null, 0, List.of());
      PortalFrameTerrainBudget.release(null);
    }
    assertEquals(frame, PortalFrameTerrainBudget.deferredWorkerTime(frame));
  }
}
