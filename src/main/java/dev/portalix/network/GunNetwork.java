package dev.portalix.network;

import dev.portalix.PortalixMod;
import dev.portalix.server.PortalServerEvents;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.simple.SimpleChannel;

public final class GunNetwork {
  public enum Action {
    PRIMARY,
    SECONDARY,
    RESET,
    GRAB
  }

  static final SimpleChannel CHANNEL =
      NetworkRegistry.newSimpleChannel(PortalixMod.id("gun"), () -> "2", "2"::equals, "2"::equals);
  static final SimpleChannel SHIPS = NetworkRegistry.ChannelBuilder.named(PortalixMod.id("ship_marks"))
      .networkProtocolVersion(() -> "1").clientAcceptedVersions(NetworkRegistry.acceptMissingOr("1"))
      .serverAcceptedVersions(NetworkRegistry.acceptMissingOr("1")).simpleChannel();

  public static void register() {
    SHIPS.messageBuilder(PortalEndpoints.class, 0, NetworkDirection.PLAY_TO_CLIENT)
        .encoder(PortalEndpoints::encodeShips)
        .decoder(PortalEndpoints::decodeShips)
        .consumerMainThread((msg, ctx) -> {
          msg.receive();
          ctx.get().setPacketHandled(true);
        }).add();
    CHANNEL
        .messageBuilder(PortalEndpoints.class, 1, NetworkDirection.PLAY_TO_CLIENT)
        .encoder(PortalEndpoints::encode)
        .decoder(PortalEndpoints::decode)
        .consumerMainThread(
            (msg, ctx) -> {
              msg.receive();
              ctx.get().setPacketHandled(true);
            })
        .add();
    CHANNEL
        .messageBuilder(Action.class, 0, NetworkDirection.PLAY_TO_SERVER)
        .encoder((action, buf) -> buf.writeEnum(action))
        .decoder(buf -> buf.readEnum(Action.class))
        .consumerMainThread(
            (action, ctx) -> {
              var sender = ctx.get().getSender();
              if (sender != null) PortalServerEvents.act(sender, action);
              ctx.get().setPacketHandled(true);
            })
        .add();
  }

  public static void send(Action action) {
    CHANNEL.sendToServer(action);
  }
}
