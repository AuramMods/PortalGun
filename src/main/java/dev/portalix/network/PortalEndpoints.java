package dev.portalix.network;

import art.arcane.portalforge.api.PortalMount;
import art.arcane.portalforge.api.PortalShips;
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
    if (client.stream().noneMatch(route -> route.from().mount() != null || route.to().mount() != null)) return client;
    return GunPortals.routesFor(renderedMarks());
  }

  public static List<GunPortals.Mark> renderedMarks() {
    var game = net.minecraft.client.Minecraft.getInstance();
    if (game.level == null) return List.of();
    var result = new ArrayList<GunPortals.Mark>();
    for (var mark : clientMarks) {
      var face = sample(mark.face(), game.level, game.getFrameTime());
      if (face == null) continue;
      var exit = mark.exit() == null ? null : sample(mark.exit(), game.level, game.getFrameTime());
      result.add(new GunPortals.Mark(face, mark.color(), exit));
    }
    return result;
  }

  public static PortalEndpoint sample(PortalEndpoint face, Level level, float time) {
    if (face.mount() == null) return face;
    if (level == null || !face.dimension().equals(level.dimension())) return null;
    var ship = PortalShips.get(level, face.mount().vessel());
    if (ship == null) return null;
    var frame = level.isClientSide ? PortalShips.render(level, ship.id(), time) : ship.current();
    return frame == null ? null : face.world(frame);
  }

  private static boolean mounted(GunPortals.Mark mark) {
    return mark.face().mount() != null || mark.exit() != null && mark.exit().mount() != null;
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
        && old.revision == marks && (player.tickCount % 4 != 0 || marks.stream().noneMatch(PortalEndpoints::mounted))) return;
    boolean ships = GunNetwork.SHIPS.isRemotePresent(player.connection.connection);
    var near =
        marks.stream()
            .filter(mark -> {
              if (mark.face().dimension() != player.level().dimension() || !ships && mounted(mark)) return false;
              var face = sample(mark.face(), player.level(), 1);
              var exit = mark.exit() == null ? null : sample(mark.exit(), player.level(), 1);
              return face != null && (nearChunk(chunk, face.center(), distance)
                  || exit != null && nearChunk(chunk, exit.center(), 3));
            })
            .toList();
    if (old == null || !old.visible.equals(near))
      (ships ? GunNetwork.SHIPS : GunNetwork.CHANNEL).send(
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

  void encodeShips(FriendlyByteBuf buffer) {
    encode(buffer);
    for (var mark : marks) {
      writeMount(buffer, mark.face());
      if (mark.exit() != null) writeMount(buffer, mark.exit());
    }
  }

  private static void writeMount(FriendlyByteBuf buffer, PortalEndpoint face) {
    buffer.writeNullable(face.mount(), (output, mount) -> {
      output.writeUUID(mount.vessel());
      output.writeBlockPos(mount.support());
    });
  }

  private static PortalEndpoint readMount(FriendlyByteBuf buffer, PortalEndpoint face) {
    return face.mounted(buffer.readNullable(input -> new PortalMount(input.readUUID(), input.readBlockPos())));
  }

  static PortalEndpoints decodeShips(FriendlyByteBuf buffer) {
    return new PortalEndpoints(decode(buffer).marks().stream().map(mark -> new GunPortals.Mark(
        readMount(buffer, mark.face()), mark.color(), mark.exit() == null ? null : readMount(buffer, mark.exit()))).toList());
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
