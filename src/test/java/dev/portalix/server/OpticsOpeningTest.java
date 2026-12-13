package dev.portalix.server;

import static org.junit.jupiter.api.Assertions.*;

import dev.portalix.api.PortalEndpoint;
import dev.portalix.portal.placement.PortalSurface;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class OpticsOpeningTest {
  @SuppressWarnings("unchecked")
  private static final net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> WORLD =
      org.mockito.Mockito.mock(net.minecraft.resources.ResourceKey.class);

  @ParameterizedTest
  @EnumSource(Direction.class)
  void preservesCenterNormalAndUpInOpticsPose(Direction face) {
    var n = PortalSurface.vector(face);
    for (boolean secondary : new boolean[] {false, true}) {
      for (int yaw : new int[] {-160, -45, 0, 85, 180}) {
        var up = PortalSurface.up(face, yaw);
        var center = new Vec3(-5.72, 86.25, 4.4);
        var anchor = OpticsOpening.of(new PortalEndpoint(WORLD, center, n, up, 1, 2), secondary);
        var place = anchor.placement();
        var opening = anchor.opening();
        var origin = Vec3.atLowerCornerOf(opening.origin());
        var result = origin.add(.5, 1, .5).add(place.x(), place.y(), place.z());
        assertEquals(0, result.distanceTo(center.add(n.scale(.002))), 1e-8);
        // Optics uses the horizontal edge UP x facing for pitch, then the world Y axis for yaw.
        Vec3 facing = PortalSurface.vector(opening.facing());
        var axis = new org.joml.Vector3d(facing.z, 0, -facing.x);
        var rotation =
            new org.joml.Quaterniond()
                .rotateY(Math.toRadians(-place.yaw()))
                .rotateAxis(Math.toRadians(place.pitch()), axis);
        var actualN = rotation.transform(new org.joml.Vector3d(facing.x, 0, facing.z));
        var actualUp = rotation.transform(new org.joml.Vector3d(0, 1, 0));
        assertEquals(
            0,
            new Vec3(actualN.x, actualN.y, actualN.z).distanceTo(secondary ? n.scale(-1) : n),
            1e-6);
        assertEquals(0, new Vec3(actualUp.x, actualUp.y, actualUp.z).distanceTo(up), 1e-6);
      }
    }
  }
}
