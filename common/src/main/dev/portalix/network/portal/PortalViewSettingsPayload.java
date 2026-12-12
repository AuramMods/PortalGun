package dev.portalix.network.portal;

import dev.portalix.PortalixMod;
import dev.portalix.portal.PortalViewLimits;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PortalViewSettingsPayload(int ownRadius, int otherRadius) implements CustomPacketPayload {
  public static final int LEGACY_MIN_RADIUS = 4;
  private static final int LEGACY_MAX_RADIUS = 64;
  public static final Type<PortalViewSettingsPayload> TYPE =
      new Type<>(PortalixMod.id("portal_view_settings"));
  public static final StreamCodec<RegistryFriendlyByteBuf, PortalViewSettingsPayload> CODEC =
      StreamCodec.composite(
          ByteBufCodecs.VAR_INT, PortalViewSettingsPayload::ownRadius,
          ByteBufCodecs.VAR_INT, PortalViewSettingsPayload::otherRadius,
          PortalViewSettingsPayload::decode);

  private static PortalViewSettingsPayload decode(int own, int other) {
    // Older clients could save and send distances up to 64 chunks.
    if (own > LEGACY_MAX_RADIUS || other > LEGACY_MAX_RADIUS)
      throw new IllegalArgumentException("Portal view settings out of range");
    return new PortalViewSettingsPayload(
        Math.min(own, PortalViewLimits.MAX_OWN_RADIUS), Math.min(other, PortalViewLimits.MAX_OTHER_RADIUS));
  }

  public PortalViewSettingsPayload {
    if (ownRadius < PortalViewLimits.MIN_OWN_RADIUS || ownRadius > PortalViewLimits.MAX_OWN_RADIUS
        || otherRadius < PortalViewLimits.MIN_OTHER_RADIUS || otherRadius > PortalViewLimits.MAX_OTHER_RADIUS)
      throw new IllegalArgumentException("Portal view settings out of range");
  }

  @Override
  public Type<? extends CustomPacketPayload> type() {
    return TYPE;
  }
}
