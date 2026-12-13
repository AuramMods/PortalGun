package dev.portalix.network;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import dev.portalix.api.PortalEndpoint;
import dev.portalix.server.GunPortals;
import java.util.List;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PortalEndpointsTest {
  @AfterEach
  void disconnect() {
    PortalEndpoints.clearClient();
  }

  @Test
  void showsEitherUnlinkedColorAndReplacesMarksOnLinkAndReset() {
    @SuppressWarnings("unchecked")
    ResourceKey<Level> world = mock(ResourceKey.class);
    var a =
        new PortalEndpoint(world, new Vec3(3, 64, 4), new Vec3(0, 0, -1), new Vec3(0, 1, 0), 1, 2);
    var b =
        new PortalEndpoint(world, new Vec3(6, 68, 8), new Vec3(0, 1, 0), new Vec3(-1, 0, 0), 1, 2);
    for (var single :
        List.of(new GunPortals.Mark(a, 0x003CFF, null), new GunPortals.Mark(b, 0xE94E02, null))) {
      new PortalEndpoints(List.of(single)).receive();
      assertEquals(List.of(single), PortalEndpoints.clientMarks());
      assertTrue(PortalEndpoints.clientRoutes().isEmpty());
    }
    var pair = List.of(new GunPortals.Mark(a, 0x003CFF, b), new GunPortals.Mark(b, 0xE94E02, a));
    new PortalEndpoints(pair).receive();
    assertEquals(pair, PortalEndpoints.clientMarks());
    assertEquals(
        List.of(new GunPortals.Route(a, b), new GunPortals.Route(b, a)),
        PortalEndpoints.clientRoutes());
    new PortalEndpoints(List.of()).receive();
    assertTrue(PortalEndpoints.clientMarks().isEmpty());
    assertTrue(PortalEndpoints.clientRoutes().isEmpty());
  }
}
