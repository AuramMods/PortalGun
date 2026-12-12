package dev.portalix.network.portal;

import dev.portalix.PortalixMod;
import dev.portalix.portal.PortalViewLimits;
import java.util.function.Consumer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PortalViewBatchPayload(PortalCameraViewDemandPayload demand, boolean first, boolean last)
    implements CustomPacketPayload {
  // 128 four-link routes plus both camera paths fit in 32 KiB even at 46 bytes per link.
  public static final int ROUTES_PER_PACKET = 128;
  public static final Type<PortalViewBatchPayload> TYPE = new Type<>(PortalixMod.id("portal_view_batch"));
  public static final StreamCodec<RegistryFriendlyByteBuf, PortalViewBatchPayload> CODEC =
      StreamCodec.composite(
          PortalCameraViewDemandPayload.codec(PortalViewDemandPayload.codec(
              PortalViewLimits.MAX_VIEW_PATH, ROUTES_PER_PACKET)), PortalViewBatchPayload::demand,
          ByteBufCodecs.BOOL, PortalViewBatchPayload::first,
          ByteBufCodecs.BOOL, PortalViewBatchPayload::last,
          PortalViewBatchPayload::new);

  public static void send(PortalCameraViewDemandPayload demand, Consumer<PortalViewBatchPayload> send) {
    var views = demand.views();
    var routes = views.routes();
    if (routes.size() <= ROUTES_PER_PACKET) {
      send.accept(new PortalViewBatchPayload(demand, true, true));
      return;
    }
    for (int start = 0; start < routes.size(); start += ROUTES_PER_PACKET) {
      int end = Math.min(start + ROUTES_PER_PACKET, routes.size());
      var page = new PortalViewDemandPayload(views.cameraFrame(), routes.subList(start, end));
      var part = new PortalCameraViewDemandPayload(page, demand.detachedDistance(), demand.waitingPath());
      send.accept(new PortalViewBatchPayload(part, start == 0, end == routes.size()));
    }
  }

  @Override
  public Type<PortalViewBatchPayload> type() {
    return TYPE;
  }
}
