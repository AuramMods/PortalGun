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
  // Stretch the unit circle to both axes of the one-by-two surface. The default
  // contain fit would leave less than half of either Optics traversal cell covered.
  private static final PortalShape APERTURE = PortalShape.circle().fit(PortalShape.Fit.STRETCH);
  private static final PortalEdge EDGE = PortalEdge.wispy(.13f, .85f);
  private static final PortalOutline.Texture LEGACY_MASK =
      new PortalOutline.Texture(dev.portalix.PortalixMod.id("gun"));

  public record Mark(
      PortalEndpoint face, int color, @javax.annotation.Nullable PortalEndpoint exit) {}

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
  private List<Mark> marks = List.of();

  public List<Mark> marks() {
    return marks;
  }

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
        var pair = api.link(a.opening(), b.opening(), APERTURE, EDGE);
        try {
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
    boolean removed = false;
    // Upgrade the saved 1.3.2 gun styles in place. The old bitmap clipped the
    // ellipse before Optics could apply its procedural edge to it.
    for (var it = guns.values().iterator(); it.hasNext(); ) {
      var gun = it.next();
      if (gun.opticsId == null) continue;
      var pair = api.find(gun.opticsId).orElse(null);
      if (pair == null) {
        it.remove();
        removed = true;
        continue;
      }
      var a = api.renderStyle(pair.first().id()).style();
      var b = api.renderStyle(pair.second().id()).style();
      if (!a.outline().mask().equals(LEGACY_MASK) && !b.outline().mask().equals(LEGACY_MASK))
        continue;
      if (pair.shape().isFull()) api.setShape(gun.opticsId, APERTURE);
      if (pair.edge().equals(PortalEdge.WISPY)) api.setEdge(gun.opticsId, EDGE);
      for (var end : List.of(pair.first(), pair.second())) {
        var style = api.renderStyle(end.id()).style();
        if (style.outline().mask().equals(LEGACY_MASK))
          api.setRenderStyle(
              end.id(), style.withOutline(style.outline().withMask(PortalOutline.Full.INSTANCE)));
      }
    }
    if (removed) changed();
  }

  void tick(MinecraftServer server) {
    if (server.getTickCount() % 5 != 0) return;
    for (var entry : List.copyOf(guns.entrySet())) {
      var pair = entry.getValue();
      boolean badBlue = invalid(server, pair.blue), badOrange = invalid(server, pair.orange);
      if (badBlue || badOrange) invalidate(server, entry.getKey(), badBlue, badOrange);
    }
  }

  private static boolean invalid(MinecraftServer server, End end) {
    return end != null && !BlockPortalPlacement.isValid(server, end.face, end.support);
  }

  private void changed() {
    rebuildEndpoints();
    setDirty();
  }

  private void rebuildEndpoints() {
    var endpoints = new ArrayList<Mark>();
    for (var p : guns.values()) {
      if (p.blue != null)
        endpoints.add(
            new Mark(p.blue.face, p.blue.color, p.opticsId == null ? null : p.orange.face));
      if (p.orange != null)
        endpoints.add(
            new Mark(p.orange.face, p.orange.color, p.opticsId == null ? null : p.blue.face));
    }
    marks = List.copyOf(endpoints);
    routes = routesFor(marks);
  }

  public static List<Route> routesFor(List<Mark> marks) {
    return marks.stream().filter(m -> m.exit != null).map(m -> new Route(m.face, m.exit)).toList();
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
    data.rebuildEndpoints();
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
