package dev.portalix.network.portal;

import dev.portalix.PortalixMod;
import dev.portalix.portal.PortalViewLimits;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PortalRecursiveViewDemandPayload(PortalCameraViewDemandPayload demand) implements CustomPacketPayload {
  public static final Type<PortalRecursiveViewDemandPayload> TYPE =
      new Type<>(PortalixMod.id("portal_recursive_view_demand"));
  public static final StreamCodec<RegistryFriendlyByteBuf, PortalRecursiveViewDemandPayload> CODEC =
      PortalCameraViewDemandPayload.codec(PortalViewDemandPayload.codec(
          PortalViewLimits.MAX_VIEW_PATH, PortalViewDemandPayload.LEGACY_MAX_ROUTES))
          .map(PortalRecursiveViewDemandPayload::new, PortalRecursiveViewDemandPayload::demand);

  @Override
  public Type<PortalRecursiveViewDemandPayload> type() {
    return TYPE;
  }
}
