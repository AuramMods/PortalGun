package dev.portalix.network;

import dev.portalix.api.PortalEndpoint;
import dev.portalix.server.GunPortals;
import java.util.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.network.PacketDistributor;

/** Small interaction volumes for picking. Optics supplies all scene data separately. */
public record InteractionRoutes(List<GunPortals.Route> routes) {
  private record Sent(
      ChunkPos chunk,
      ResourceKey<Level> level,
      List<GunPortals.Route> revision,
      List<GunPortals.Route> visible) {}

  private static final Map<UUID, Sent> sent = new HashMap<>();
  private static List<GunPortals.Route> client = List.of();

  public static List<GunPortals.Route> client() {
    return client;
  }

  public static void clearClient() {
    client = List.of();
  }

  public static void forget(UUID player) {
    sent.remove(player);
  }

  public static void stop() {
    sent.clear();
  }

  public static void sync(ServerPlayer player, List<GunPortals.Route> routes) {
    var old = sent.get(player.getUUID());
    var chunk = player.chunkPosition();
    if (old != null
        && old.chunk.equals(chunk)
        && old.level == player.level().dimension()
        && old.revision == routes) return;
    var near =
        routes.stream()
            .filter(
                r ->
                    r.from().dimension() == player.level().dimension()
                        && (nearChunk(chunk, r.from().center())
                            || nearChunk(chunk, r.to().center())))
            .toList();
    if (old == null || !old.visible.equals(near))
      GunNetwork.CHANNEL.send(
          PacketDistributor.PLAYER.with(() -> player), new InteractionRoutes(near));
    sent.put(player.getUUID(), new Sent(chunk, player.level().dimension(), routes, near));
  }

  private static boolean nearChunk(ChunkPos chunk, Vec3 p) {
    return Math.abs(p.x - chunk.getMiddleBlockX()) < 48
        && Math.abs(p.z - chunk.getMiddleBlockZ()) < 48;
  }

  void encode(FriendlyByteBuf b) {
    b.writeCollection(
        routes,
        (buf, r) -> {
          write(buf, r.from());
          write(buf, r.to());
        });
  }

  static InteractionRoutes decode(FriendlyByteBuf b) {
    return new InteractionRoutes(b.readList(buf -> new GunPortals.Route(read(buf), read(buf))));
  }

  void receive() {
    client = List.copyOf(routes);
  }

  private static void write(FriendlyByteBuf b, PortalEndpoint e) {
    b.writeResourceLocation(e.dimension().location());
    for (var v : List.of(e.center(), e.normal(), e.up())) {
      b.writeDouble(v.x);
      b.writeDouble(v.y);
      b.writeDouble(v.z);
    }
  }

  private static Vec3 vec(FriendlyByteBuf b) {
    return new Vec3(b.readDouble(), b.readDouble(), b.readDouble());
  }

  private static PortalEndpoint read(FriendlyByteBuf b) {
    return new PortalEndpoint(
        ResourceKey.create(Registries.DIMENSION, b.readResourceLocation()),
        vec(b),
        vec(b),
        vec(b),
        1,
        2);
  }
}
