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
      NetworkRegistry.newSimpleChannel(PortalixMod.id("gun"), () -> "1", "1"::equals, "1"::equals);

  public static void register() {
    CHANNEL
        .messageBuilder(InteractionRoutes.class, 1, NetworkDirection.PLAY_TO_CLIENT)
        .encoder(InteractionRoutes::encode)
        .decoder(InteractionRoutes::decode)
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
