package dev.portalix.server;

import static org.junit.jupiter.api.Assertions.*;

import art.arcane.portalforge.api.PortalFrame;
import art.arcane.portalforge.api.PortalMount;
import dev.portalix.api.PortalEndpoint;
import dev.portalix.portal.placement.PortalSurface;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.junit.jupiter.api.Test;

class MountedGunTest {
  @SuppressWarnings("unchecked")
  private final ResourceKey<Level> world = org.mockito.Mockito.mock(ResourceKey.class);
  private final PortalEndpoint fixed = new PortalEndpoint(world, new Vec3(.5, 1, 1),
      new Vec3(0, 0, 1), new Vec3(0, 1, 0), 1, 2);
  private final PortalEndpoint first = fixed.mounted(new PortalMount(UUID.randomUUID(), BlockPos.ZERO));
  private final PortalEndpoint second = fixed.mounted(new PortalMount(UUID.randomUUID(), BlockPos.ZERO));

  @Test
  void identicalLocalCellsOnDifferentShipsAreIndependent() {
    assertFalse(PortalSurface.overlapsPortal(first, fixed));
    assertFalse(PortalSurface.overlapsPortal(first, second));
    assertTrue(PortalSurface.overlapsPortal(first, first));
    assertEquals(2, PortalSurface.placementFootprint(first).blocks().size());
    assertEquals(first.mount(), OpticsOpening.of(first, false).opening().mount());
    assertEquals(second.mount(), OpticsOpening.of(second, true).opening().mount());
  }

  @Test
  void independentBankingShipsConserveRelativeMotionAndSuspendWhenMissing() {
    var entry = new PortalFrame(new Vec3(100, 20, 30), new Quaterniond().rotationXYZ(.4, .2, -.1),
        Vec3.ZERO, new Vec3(.5, .2, 0), new Vec3(.1, 0, .03));
    var exit = new PortalFrame(new Vec3(-4000, 200, 32), new Quaterniond().rotationXYZ(-.1, .3, -.2),
        new Vec3(2, 0, -1), new Vec3(-1, .1, 0), new Vec3(0, -.1, .1));
    var route = new GunPortals.Route(first, second);
    assertNull(route.sample(entry, null, entry));
    assertNull(route.sample(null, exit, null));
    var live = route.sample(entry, exit, entry);
    var center = live.from().center();
    assertEquals(0, exit.world(second.center()).distanceTo(live.point(center)), 1e-8);
    assertEquals(0, exit.velocityAt(live.to().center()).distanceTo(live.velocity(center,
        entry.velocityAt(center))), 1e-8);
    var reverse = new GunPortals.Route(second, first).sample(exit, entry, exit);
    var offset = center.add(.21, .13, .07);
    var motion = new Vec3(.27, -.1, 1.3);
    assertEquals(0, reverse.point(live.point(offset)).distanceTo(offset), 1e-8);
    assertEquals(0, reverse.velocity(live.point(offset), live.velocity(offset, motion)).distanceTo(motion), 1e-8);
  }
}
