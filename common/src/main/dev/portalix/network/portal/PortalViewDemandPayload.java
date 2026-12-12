package dev.portalix.network.portal;

import dev.portalix.PortalixMod;
import dev.portalix.network.PayloadCodecs;
import dev.portalix.portal.PortalLinkId;
import dev.portalix.portal.PortalViewLimits;
import java.util.List;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PortalViewDemandPayload(List<PortalLinkId> cameraFrame, List<List<PortalLinkId>> routes)
    implements CustomPacketPayload {
  public static final int LEGACY_MAX_ROUTES = 8;
  public static final int LEGACY_MAX_VIEW_PATH = 2;
  public static final Type<PortalViewDemandPayload> TYPE =
      new Type<>(PortalixMod.id("portal_view_demand"));
  public static final StreamCodec<RegistryFriendlyByteBuf, PortalViewDemandPayload> CODEC =
      codec(LEGACY_MAX_VIEW_PATH, LEGACY_MAX_ROUTES);

  static StreamCodec<RegistryFriendlyByteBuf, PortalViewDemandPayload> codec(int maxViewPath, int maxRoutes) {
    return StreamCodec.composite(
        PayloadCodecs.LINK_ID.apply(ByteBufCodecs.list(PortalViewLimits.CAMERA_DEPTH)),
        PortalViewDemandPayload::cameraFrame,
        PayloadCodecs.LINK_ID.apply(ByteBufCodecs.list(maxViewPath))
            .apply(ByteBufCodecs.list(maxRoutes)),
        PortalViewDemandPayload::routes,
        PortalViewDemandPayload::new);
  }

  public PortalViewDemandPayload {
    if (cameraFrame.size() > PortalViewLimits.CAMERA_DEPTH)
      throw new IllegalArgumentException("Invalid camera frame depth");
    cameraFrame = List.copyOf(cameraFrame);
    routes = routes.stream().map(route -> {
      if (route.isEmpty() || route.size() > PortalViewLimits.MAX_VIEW_PATH)
        throw new IllegalArgumentException("Invalid portal view depth");
      return List.copyOf(route);
    }).toList();
  }

  @Override
  public Type<PortalViewDemandPayload> type() {
    return TYPE;
  }
}
