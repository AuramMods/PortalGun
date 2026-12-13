package dev.portalix.server;

import art.arcane.portalforge.api.*;
import dev.portalix.api.PortalEndpoint;
import dev.portalix.item.PortalixVariant;
import dev.portalix.portal.placement.BlockPortalPlacement;
import dev.portalix.portal.placement.PortalSurface;
import java.util.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.Vec3;

/** The gun owns placement and item identity. Optics owns and synchronizes the two linked views. */
public final class GunPortals extends SavedData {
  private record End(PortalEndpoint face, int color, PortalSurface.Footprint support) {
    End(PortalEndpoint face, int color) {
      this(face, color, PortalSurface.placementFootprint(face));
    }

    CompoundTag save() {
      var tag = new CompoundTag();
      tag.putString("dimension", face.dimension().location().toString());
      putVec(tag, "center", face.center());
      putVec(tag, "normal", face.normal());
      putVec(tag, "up", face.up());
      tag.putInt("color", color);
      return tag;
    }

    static End read(CompoundTag tag) {
      return new End(
          new PortalEndpoint(
              ResourceKey.create(
                  Registries.DIMENSION, new ResourceLocation(tag.getString("dimension"))),
              vec(tag, "center"),
              vec(tag, "normal"),
              vec(tag, "up"),
              1,
              2),
          tag.getInt("color"));
    }
  }

  private record Pair(End blue, End orange, UUID opticsId) {}

  private final Map<UUID, Pair> guns = new HashMap<>();
  private boolean editing;
  private List<Route> routes = List.of();

  public record Route(PortalEndpoint from, PortalEndpoint to) {
    public Vec3 vector(Vec3 v) {
      return to.right()
          .scale(-v.dot(from.right()))
          .add(to.up().scale(v.dot(from.up())))
          .add(to.normal().scale(-v.dot(from.normal())));
    }

    public Vec3 point(Vec3 p) {
      return to.center().add(vector(p.subtract(from.center())));
    }
  }

  public List<Route> routes() {
    return routes;
  }

  public static GunPortals get(MinecraftServer server) {
    return server
        .overworld()
        .getDataStorage()
        .computeIfAbsent(GunPortals::load, GunPortals::new, "portalix_guns");
  }

  public List<PortalEndpoint> obstacles(UUID gun, boolean orange) {
    var result = new ArrayList<PortalEndpoint>();
    guns.forEach(
        (key, pair) -> {
          if (pair.blue != null && (!key.equals(gun) || orange)) result.add(pair.blue.face);
          if (pair.orange != null && (!key.equals(gun) || !orange)) result.add(pair.orange.face);
        });
    return result;
  }

  public void place(
      MinecraftServer server,
      UUID gun,
      boolean secondary,
      PortalEndpoint face,
      PortalixVariant variant) {
    var end = new End(face, variant.particleColor(secondary));
    var api = OpticsPortalsApi.portals(server);
    var old = guns.getOrDefault(gun, new Pair(null, null, null));
    var linked = old.opticsId == null ? null : api.find(old.opticsId).orElse(null);
    if (old.opticsId != null && linked == null) old = new Pair(null, null, null);
    End blue = secondary ? old.blue : end, orange = secondary ? end : old.orange;
    UUID id = old.opticsId;
    editing = true;
    try {
      boolean sameWorld =
          blue != null && orange != null && blue.face.dimension().equals(orange.face.dimension());
      if (!sameWorld && linked != null) {
        api.remove(id);
        id = null;
      } else if (linked != null) {
        var pose = OpticsOpening.of(face, secondary);
        api.move(
            secondary ? linked.second().id() : linked.first().id(),
            pose.opening(),
            pose.placement());
      } else if (sameWorld) {
        var a = OpticsOpening.of(blue.face, false);
        var b = OpticsOpening.of(orange.face, true);
        var pair = api.link(a.opening(), b.opening(), PortalShape.FULL, PortalEdge.WISPY);
        try {
          // Optics 0.1.15 requires a fully open coarse cell. Its outline mask preserves the 1x2
          // oval.
          var style = api.renderStyle(pair.first().id()).style();
          var mask = new PortalOutline.Texture(dev.portalix.PortalixMod.id("gun"));
          api.setPairRenderStyle(
              pair.first().id(), style.withOutline(style.outline().withMask(mask)));
          api.place(pair.first().id(), a.placement());
          api.place(pair.second().id(), b.placement());
          id = pair.first().id();
        } catch (RuntimeException ex) {
          api.remove(pair.first().id());
          throw ex;
        }
      }
      guns.put(gun, new Pair(blue, orange, id));
      changed();
    } finally {
      editing = false;
    }
  }

  public void clear(MinecraftServer server, UUID gun) {
    invalidate(server, gun, true, true);
  }

  private void invalidate(MinecraftServer server, UUID gun, boolean blue, boolean orange) {
    var old = guns.get(gun);
    if (old == null) return;
    editing = true;
    try {
      if (old.opticsId != null) OpticsPortalsApi.portals(server).remove(old.opticsId);
      var next = new Pair(blue ? null : old.blue, orange ? null : old.orange, null);
      if (next.blue == null && next.orange == null) guns.remove(gun);
      else guns.put(gun, next);
      changed();
    } finally {
      editing = false;
    }
  }

  void externallyRemoved(UUID id) {
    if (!editing && guns.values().removeIf(pair -> id.equals(pair.opticsId))) changed();
  }

  void externallyMoved(PortalEvent.Changed event) {
    if (editing) return;
    var before = event.previous();
    var after = event.pair();
    boolean blue = !before.first().equals(after.first());
    boolean orange = !Objects.equals(before.second(), after.second());
    if (!blue && !orange) return;
    // A gun endpoint belongs to the surface it was shot onto. An external re-anchor
    // releases that color and leaves the opposite gun marker available for the next shot.
    for (var e : guns.entrySet()) {
      if (before.first().id().equals(e.getValue().opticsId)) {
        invalidate(event.server(), e.getKey(), blue, orange);
        return;
      }
    }
  }

  void reconcile(MinecraftServer server) {
    var api = OpticsPortalsApi.portals(server);
    if (guns.values().removeIf(p -> p.opticsId != null && api.find(p.opticsId).isEmpty()))
      changed();
  }

  void tick(MinecraftServer server) {
    for (var entry : List.copyOf(guns.entrySet())) {
      var key = entry.getKey();
      var pair = entry.getValue();
      if (server.getTickCount() % 5 == 0) {
        boolean badBlue = invalid(server, pair.blue), badOrange = invalid(server, pair.orange);
        if (badBlue || badOrange) {
          invalidate(server, key, badBlue, badOrange);
          continue;
        }
      }
      if (server.getTickCount() % 4 == 0) {
        marker(server, pair.blue, pair.opticsId == null);
        marker(server, pair.orange, pair.opticsId == null);
      }
    }
  }

  private static boolean invalid(MinecraftServer server, End end) {
    return end != null && !BlockPortalPlacement.isValid(server, end.face, end.support);
  }

  private static void marker(MinecraftServer server, End end, boolean unpaired) {
    if (end == null) return;
    var face = end.face;
    var level = server.getLevel(face.dimension());
    if (level == null || !level.hasChunkAt(net.minecraft.core.BlockPos.containing(face.center())))
      return;
    // Only gun-color feedback. The destination image is drawn entirely by Optics.
    var dust = PortalServerEvents.dust(end.color);
    int points = unpaired ? 12 : 2;
    for (int i = 0; i < points; i++) {
      double t = (level.getGameTime() % 64) * Math.PI / 32 + i * 2 * Math.PI / points;
      Vec3 p =
          face.center()
              .add(face.normal().scale(.025))
              .add(face.right().scale(.5 * Math.cos(t)))
              .add(face.up().scale(Math.sin(t)));
      level.sendParticles(dust, p.x, p.y, p.z, 1, 0, 0, 0, 0);
    }
  }

  private void changed() {
    rebuildRoutes();
    setDirty();
  }

  private void rebuildRoutes() {
    var result = new ArrayList<Route>();
    for (var p : guns.values())
      if (p.opticsId != null) {
        result.add(new Route(p.blue.face, p.orange.face));
        result.add(new Route(p.orange.face, p.blue.face));
      }
    routes = List.copyOf(result);
  }

  public int mask(UUID gun) {
    var p = guns.get(gun);
    return p == null ? 0 : (p.blue == null ? 0 : 1) | (p.orange == null ? 0 : 2);
  }

  @Override
  public CompoundTag save(CompoundTag root) {
    var entries = new ListTag();
    guns.forEach(
        (id, p) -> {
          var t = new CompoundTag();
          t.putUUID("gun", id);
          if (p.blue != null) t.put("blue", p.blue.save());
          if (p.orange != null) t.put("orange", p.orange.save());
          if (p.opticsId != null) t.putUUID("optics", p.opticsId);
          entries.add(t);
        });
    root.put("guns", entries);
    return root;
  }

  static GunPortals load(CompoundTag root) {
    var data = new GunPortals();
    for (var element : root.getList("guns", Tag.TAG_COMPOUND)) {
      var t = (CompoundTag) element;
      data.guns.put(
          t.getUUID("gun"),
          new Pair(
              t.contains("blue") ? End.read(t.getCompound("blue")) : null,
              t.contains("orange") ? End.read(t.getCompound("orange")) : null,
              t.hasUUID("optics") ? t.getUUID("optics") : null));
    }
    data.rebuildRoutes();
    return data;
  }

  private static void putVec(CompoundTag t, String key, Vec3 v) {
    var list = new ListTag();
    for (double d : new double[] {v.x, v.y, v.z}) list.add(DoubleTag.valueOf(d));
    t.put(key, list);
  }

  private static Vec3 vec(CompoundTag t, String key) {
    var list = t.getList(key, Tag.TAG_DOUBLE);
    return new Vec3(list.getDouble(0), list.getDouble(1), list.getDouble(2));
  }
}
