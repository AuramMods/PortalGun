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
      if (face.mount() != null) face.mount().save(tag);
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
              2, PortalMount.load(tag)),
          tag.getInt("color"));
    }
  }

  private record Pair(End blue, End orange, UUID opticsId) {}

  private final Map<UUID, Pair> guns = new HashMap<>();
  private final Set<UUID> linked = new HashSet<>();

  boolean owns(UUID id) {
    return linked.contains(id);
  }
  private boolean editing;
  private List<Route> routes = List.of();
  private List<Mark> marks = List.of();

  public List<Mark> marks() {
    return marks;
  }

  public record Route(PortalEndpoint from, PortalEndpoint to, PortalFrame entry,
      PortalFrame exit, PortalFrame previous) {
    public Route(PortalEndpoint from, PortalEndpoint to) {
      this(from, to, null, null, null);
    }

    public Route sample(PortalFrame source, PortalFrame target, PortalFrame last) {
      if (from.mount() != null && source == null || to.mount() != null && target == null) return null;
      return new Route(source == null ? from : from.world(source), target == null ? to : to.world(target),
          source, target, last);
    }

    Vec3 velocity(Vec3 contact, Vec3 motion) {
      var result = vector(entry == null ? motion : motion.subtract(entry.velocityAt(contact)));
      return exit == null ? result : result.add(exit.velocityAt(point(contact)));
    }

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

  public List<Route> routes(MinecraftServer server) {
    if (routes.stream().noneMatch(route -> route.from.mount() != null || route.to.mount() != null)) return routes;
    var live = new ArrayList<Route>();
    for (var route : routes) {
      var level = server.getLevel(route.from.dimension());
      if (level == null) continue;
      var source = route.from.mount() == null ? null : PortalShips.get(level, route.from.mount().vessel());
      var target = route.to.mount() == null ? null : PortalShips.get(level, route.to.mount().vessel());
      var sample = route.sample(source == null ? null : source.current(), target == null ? null : target.current(),
          source == null ? null : source.previous());
      if (sample != null) live.add(sample);
    }
    return live;
  }

  private static End remap(PortalShipMove event, End end) {
    if (end == null || !event.level().dimension().equals(end.face.dimension())) return end;
    var face = end.face;
    var old = face.mount() == null ? null : PortalShips.get(event.level(), face.mount().vessel());
    if (face.mount() != null && old == null) return end;
    var blocks = end.support.blocks();
    if (old != null) blocks = blocks.stream().map(old::storage).toList();
    if (blocks.stream().noneMatch(event::moved)) return end;
    if (!blocks.stream().allMatch(event::moved)) return null;
    var support = blocks.get(0);
    var destination = event.destination(support);
    var ship = PortalShips.containing(event.level(), destination);
    if (ship == null && PortalShips.inStorage(event.level(), destination)) return null;
    var center = event.point(support, old == null ? face.center() : old.storage(face.center()));
    var moved = new PortalEndpoint(face.dimension(), ship == null ? center : ship.local(center),
        event.vector(face.normal()), event.vector(face.up()), face.width(), face.height(),
        ship == null ? null : ship.mount(destination));
    return new End(moved, end.color);
  }

  void moved(PortalShipMove event) {
    var server = event.level().getServer();
    var api = OpticsPortalsApi.portals(server);
    for (var entry : List.copyOf(guns.entrySet())) {
      var pair = entry.getValue();
      if (pair.opticsId != null) event.handled(pair.opticsId);
      var blue = remap(event, pair.blue);
      var orange = remap(event, pair.orange);
      if (blue == pair.blue && orange == pair.orange) continue;
      editing = true;
      try {
        var linked = pair.opticsId == null ? null : api.find(pair.opticsId).orElse(null);
        if (linked != null && (blue == null || orange == null)) {
          api.remove(pair.opticsId);
          linked = null;
        }
        if (linked != null) {
          if (blue != pair.blue) {
            var next = OpticsOpening.of(blue.face, false);
            api.move(linked.first().id(), next.opening(), next.placement());
          }
          if (orange != pair.orange) {
            var next = OpticsOpening.of(orange.face, true);
            api.move(linked.second().id(), next.opening(), next.placement());
          }
        }
        if (blue == null && orange == null) guns.remove(entry.getKey());
        else guns.put(entry.getKey(), new Pair(blue, orange, linked == null ? null : pair.opticsId));
        changed();
      } catch (IllegalArgumentException invalid) {
        invalidate(server, entry.getKey(), blue != pair.blue, orange != pair.orange);
      } finally {
        editing = false;
      }
    }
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

  void removed(PortalShipRemoved event) {
    for (var entry : List.copyOf(guns.entrySet())) {
      var pair = entry.getValue();
      boolean blue = onShip(pair.blue, event.vessel());
      boolean orange = onShip(pair.orange, event.vessel());
      if (blue || orange) invalidate(event.level().getServer(), entry.getKey(), blue, orange);
    }
  }

  private static boolean onShip(End end, UUID id) {
    return end != null && end.face.mount() != null && end.face.mount().vessel().equals(id);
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
    linked.clear();
    for (var p : guns.values()) {
      if (p.opticsId != null) linked.add(p.opticsId);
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
