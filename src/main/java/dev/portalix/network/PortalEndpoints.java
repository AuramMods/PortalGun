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

/** Nearby gun endpoints, including unlinked marks. Only linked endpoints supply picking routes. */
public record PortalEndpoints(List<GunPortals.Mark> marks) {
  private record Sent(
      ChunkPos chunk,
      ResourceKey<Level> level,
      int viewDistance,
      List<GunPortals.Mark> revision,
      List<GunPortals.Mark> visible) {}

  private static final Map<UUID, Sent> sent = new HashMap<>();
  private static List<GunPortals.Route> client = List.of();

  private static List<GunPortals.Mark> clientMarks = List.of();

  public static List<GunPortals.Mark> clientMarks() {
    return clientMarks;
  }

  public static List<GunPortals.Route> clientRoutes() {
    return client;
  }

  public static void clearClient() {
    client = List.of();
    clientMarks = List.of();
  }

  public static void forget(UUID player) {
    sent.remove(player);
  }

  public static void stop() {
    sent.clear();
  }

  public static void sync(ServerPlayer player, List<GunPortals.Mark> marks) {
    var old = sent.get(player.getUUID());
    var chunk = player.chunkPosition();
    int distance = player.server.getPlayerList().getViewDistance();
    if (old != null
        && old.chunk.equals(chunk)
        && old.level == player.level().dimension()
        && old.viewDistance == distance
        && old.revision == marks) return;
    var near =
        marks.stream()
            .filter(
                r ->
                    r.face().dimension() == player.level().dimension()
                        && (nearChunk(chunk, r.face().center(), distance)
                            || (r.exit() != null && nearChunk(chunk, r.exit().center(), 3))))
            .toList();
    if (old == null || !old.visible.equals(near))
      GunNetwork.CHANNEL.send(
          PacketDistributor.PLAYER.with(() -> player), new PortalEndpoints(near));
    sent.put(player.getUUID(), new Sent(chunk, player.level().dimension(), distance, marks, near));
  }

  private static boolean nearChunk(ChunkPos chunk, Vec3 p, int radius) {
    return Math.abs(p.x - chunk.getMiddleBlockX()) <= radius * 16 + 8
        && Math.abs(p.z - chunk.getMiddleBlockZ()) <= radius * 16 + 8;
  }

  void encode(FriendlyByteBuf b) {
    b.writeCollection(
        marks,
        (buf, r) -> {
          write(buf, r.face());
          buf.writeInt(r.color());
          buf.writeNullable(r.exit(), PortalEndpoints::write);
        });
  }

  static PortalEndpoints decode(FriendlyByteBuf b) {
    return new PortalEndpoints(
        b.readList(
            buf ->
                new GunPortals.Mark(
                    read(buf), buf.readInt(), buf.readNullable(PortalEndpoints::read))));
  }

  void receive() {
    clientMarks = List.copyOf(marks);
    client = GunPortals.routesFor(clientMarks);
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
