package dev.portalix.server;

import art.arcane.portalforge.api.PortalOpening;
import art.arcane.portalforge.api.PortalPlacement;
import dev.portalix.api.PortalEndpoint;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Optics rotates a vertical anchor about its center, then translates it in world coordinates. */
record OpticsOpening(PortalOpening opening, PortalPlacement placement) {
  static OpticsOpening of(PortalEndpoint endpoint, boolean secondary) {
    Vec3 n = endpoint.normal(), up = endpoint.up();
    // A ray entering the first face must emerge from the second. Optics maps its
    // first frame onto its second frame, so the second optical normal points into its support.
    Direction face = Direction.getNearest(n.x, n.y, n.z);
    if (secondary) face = face.getOpposite();
    boolean horizontalPlane = face.getAxis() == Direction.Axis.Y;
    Direction anchorFace = horizontalPlane ? Direction.SOUTH : face;
    // Keep the image just clear of the supporting block's depth surface.
    Vec3 center = endpoint.center().add(n.scale(0.002));
    BlockPos origin = BlockPos.containing(center.x, center.y - .5, center.z);
    Vec3 offset = center.subtract(Vec3.atLowerCornerOf(origin).add(.5, 1, .5));
    float pitch = horizontalPlane ? -90 * face.getStepY() : 0;
    float yaw =
        horizontalPlane
            ? (float) Math.toDegrees(Math.atan2(-up.x, up.z)) + (face == Direction.UP ? 180 : 0)
            : 0;
    return new OpticsOpening(
        new PortalOpening(endpoint.dimension(), origin, anchorFace, 1, 2, endpoint.mount()),
        new PortalPlacement(offset.x, offset.y, offset.z, yaw, pitch, 0));
  }
}
