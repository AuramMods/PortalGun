package dev.portalix.server;

import art.arcane.portalforge.api.PortalEvent;
import dev.portalix.PortalixMod;
import dev.portalix.gun.GunFireTiming;
import dev.portalix.gun.GunMuzzle;
import dev.portalix.item.*;
import dev.portalix.network.GunNetwork.Action;
import dev.portalix.network.PortalEndpoints;
import dev.portalix.portal.placement.BlockPortalPlacement;
import dev.portalix.portal.placement.PortalSurface;
import java.util.*;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.*;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.*;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

@Mod.EventBusSubscriber(modid = PortalixMod.ID)
public final class PortalServerEvents {
  private record Shot(
      UUID player,
      UUID gun,
      PortalixVariant variant,
      ServerLevel level,
      float yaw,
      BlockPortalPlacement.ShotTrace trace,
      Vec3 start,
      int startTick,
      int duration,
      boolean secondary) {}

  private static final List<Shot> shots = new ArrayList<>();
  private static final Map<UUID, Integer> cooldowns = new HashMap<>();
  private static final Map<UUID, Integer> grabCooldowns = new HashMap<>();
  private static GunAccess access;

  static GunAccess gunAccess(MinecraftServer server) {
    return access;
  }

  static void gunAccessChanged(MinecraftServer server) {
    shots.removeIf(s -> !permitted(server.getPlayerList().getPlayer(s.player)));
  }

  @SubscribeEvent
  public static void start(ServerStartingEvent e) {
    access = new GunAccess(e.getServer().getWorldPath(LevelResource.ROOT));
    var portals = GunPortals.get(e.getServer());
    portals.reconcile(e.getServer());
    art.arcane.portalforge.PortalBoarding.backedBy(e.getServer(), portals::owns);
  }

  @SubscribeEvent
  public static void stop(ServerStoppedEvent e) {
    art.arcane.portalforge.PortalBoarding.backedBy(e.getServer(), null);
    access = null;
    shots.clear();
    cooldowns.clear();
    grabCooldowns.clear();
    PortalEndpoints.stop();
    Carry.clear();
    GunTraversal.clear();
  }

  @SubscribeEvent
  public static void logout(PlayerEvent.PlayerLoggedOutEvent e) {
    cooldowns.remove(e.getEntity().getUUID());
    grabCooldowns.remove(e.getEntity().getUUID());
    shots.removeIf(s -> s.player.equals(e.getEntity().getUUID()));
    PortalEndpoints.forget(e.getEntity().getUUID());
    GunTraversal.forget(e.getEntity().getUUID());
    Carry.drop(e.getEntity().getUUID());
  }

  @SubscribeEvent
  public static void commands(RegisterCommandsEvent e) {
    GunAccessCommands.register(e.getDispatcher());
  }

  @SubscribeEvent
  public static void loot(LootTableLoadEvent e) {
    if (e.getName().equals(BuiltInLootTables.ABANDONED_MINESHAFT))
      e.getTable().addPool(PortalLoot.aiModulePool().name("portalix_ai_module").build());
  }

  @SubscribeEvent
  public static void shipRemoved(art.arcane.portalforge.api.PortalShipRemoved event) {
    GunPortals.get(event.level().getServer()).removed(event);
  }

  @SubscribeEvent
  public static void moved(art.arcane.portalforge.api.PortalShipMove event) {
    GunPortals.get(event.level().getServer()).moved(event);
  }

  @SubscribeEvent
  public static void removed(PortalEvent.Removed e) {
    GunPortals.get(e.server()).externallyRemoved(e.pair().first().id());
  }

  @SubscribeEvent
  public static void changed(PortalEvent.Changed e) {
    GunPortals.get(e.server()).externallyMoved(e);
  }

  static boolean permitted(ServerPlayer player) {
    return player != null
        && player.isAlive()
        && !player.isSpectator()
        && access != null
        && access.allows(player);
  }

  public static void act(ServerPlayer player, Action cmd) {
    var stack = player.getMainHandItem();
    if (!PortalixMod.isPortalix(stack) || !player.isAlive() || player.isSpectator()) return;
    if (!permitted(player)) {
      player.displayClientMessage(Component.translatable("message.portalix.access.denied"), true);
      return;
    }
    int now = player.server.getTickCount();
    UUID gun = PortalixItem.identity(stack);
    if (cmd == Action.RESET) {
      if (!GunTraversal.justCrossed(player) && !stack.getOrCreateTag().contains("drying_since"))
        reset(player, gun, false);
      return;
    }
    var cooldown = cmd == Action.GRAB ? grabCooldowns : cooldowns;
    if (now < cooldown.getOrDefault(player.getUUID(), 0)) return;
    cooldown.put(player.getUUID(), now + GunFireTiming.ACTION_COOLDOWN_TICKS);
    updateMoisture(player, stack, true);
    var tag = stack.getOrCreateTag();
    if (tag.contains("drying_since")) {
      if (cmd != Action.GRAB)
        sound(
            player.serverLevel(),
            player.position(),
            cmd == Action.SECONDARY ? "wet_fire_orange" : "wet_fire_blue");
      else if (tag.getLong("drying_since") >= 0)
        sound(player.serverLevel(), player.position(), "grab_failed");
      return;
    }
    if (cmd == Action.GRAB) {
      Carry.toggle(player);
      return;
    }
    boolean secondary = cmd == Action.SECONDARY;
    if (Carry.release(player, !secondary)) return;
    var level = player.serverLevel();
    var eye = player.getEyePosition();
    var start = GunMuzzle.position(player);
    var end =
        eye.add(
            player.getLookAngle().scale(14.4 * player.server.getPlayerList().getViewDistance()));
    var trace = BlockPortalPlacement.trace(player, eye, start, end);
    shots.add(
        new Shot(
            player.getUUID(),
            gun,
            PortalixVariant.of(stack),
            level,
            player.getYRot(),
            trace,
            start,
            now,
            GunFireTiming.shotTravelTicks(start.distanceTo(trace.hit().getLocation())),
            secondary));
    sound(level, player.position(), secondary ? "fire_orange" : "fire_blue");
  }

  public static void updateMoisture(ServerPlayer player, ItemStack stack, boolean selected) {
    var tag = stack.getOrCreateTag();
    long time = player.level().getGameTime();
    if (selected) {
      var gun = PortalixItem.identity(stack);
      if (Carry.holding(player, gun)) tag.putBoolean("carrying", true);
      else tag.remove("carrying");
      int mask = GunPortals.get(player.server).mask(gun);
      if (mask != tag.getInt("portal_mask")) tag.putInt("portal_mask", mask);
    } else tag.remove("carrying");
    boolean wet =
        selected
            ? BlockPortalPlacement.inWater(player.serverLevel(), GunMuzzle.position(player))
            : player.isInWater() && tag.contains("drying_since");
    if (wet) {
      if (!tag.contains("drying_since") || tag.getLong("drying_since") != -1) {
        tag.putLong("drying_since", -1);
        if (selected && permitted(player)) reset(player, PortalixItem.identity(stack), true);
      }
    } else if (tag.contains("drying_since")) {
      long since = tag.getLong("drying_since");
      if (since < 0) tag.putLong("drying_since", time);
      else if (time - since >= 200) {
        tag.remove("drying_since");
        tag.remove("last_warning");
      } else if (selected
          && time - since >= 40
          && (time - since) % 20 == 0
          && player.level().getGameTime() != tag.getLong("last_warning")) {
        sound(player.serverLevel(), player.position(), "drying_warning");
        tag.putLong("last_warning", time);
      }
    }
  }

  private static void reset(ServerPlayer player, UUID gun, boolean submerged) {
    shots.removeIf(s -> s.gun.equals(gun));
    Carry.release(player, false);
    var portals = GunPortals.get(player.server);
    if (portals.mask(gun) != 0)
      sound(
          player.serverLevel(),
          player.position(),
          submerged ? "wet_portal_fizzle" : "portal_fizzle");
    portals.clear(player.server, gun);
  }

  @SubscribeEvent
  public static void tick(TickEvent.ServerTickEvent e) {
    if (e.phase != TickEvent.Phase.END) return;
    var server = e.getServer();
    var portals = GunPortals.get(server);
    for (var it = shots.iterator(); it.hasNext(); ) {
      var shot = it.next();
      var player = server.getPlayerList().getPlayer(shot.player);
      if (!permitted(player) || player.level() != shot.level) {
        it.remove();
        continue;
      }
      int age = server.getTickCount() - shot.startTick;
      var impact = shot.trace.impact(shot.level);
      if (impact == null) {
        it.remove();
        continue;
      }
      var point = shot.start.lerp(impact, Math.min(1, (double) age / shot.duration));
      var dust = dust(shot.variant.particleColor(shot.secondary));
      shot.level.sendParticles(dust, point.x, point.y, point.z, 4, .03, .03, .03, 0);
      if (age < shot.duration) continue;
      it.remove();
      if (shot.trace.kind() != BlockPortalPlacement.End.BLOCK) continue;
      var face =
          BlockPortalPlacement.find(
              player, shot.trace, shot.yaw, portals.obstacles(shot.gun, shot.secondary));
      boolean placed;
      try {
        placed =
            face.isPresent()
                && BlockPortalPlacement.place(
                    player,
                    face.get(),
                    PortalSurface.placementFootprint(face.get()),
                    () ->
                        permitted(player)
                            && portals.obstacles(shot.gun, shot.secondary).stream()
                                .noneMatch(o -> PortalSurface.overlapsPortal(face.get(), o)),
                    () ->
                        portals.place(server, shot.gun, shot.secondary, face.get(), shot.variant));
      } catch (IllegalArgumentException rejectedOpening) {
        // The Optics service can reject a block-aligned anchor at a dimension or world-border
        // limit.
        com.mojang.logging.LogUtils.getLogger()
            .debug("Optics declined gun portal at {}", impact, rejectedOpening);
        placed = false;
      }
      sound(
          shot.level,
          impact,
          placed ? shot.secondary ? "portal_open_orange" : "portal_open_blue" : "invalid_surface");
    }
    portals.tick(server);
    GunTraversal.tick(server, portals.routes(server));
    Carry.tick(server);
    for (var p : server.getPlayerList().getPlayers()) PortalEndpoints.sync(p, portals.marks());
  }

  static DustParticleOptions dust(int rgb) {
    return new DustParticleOptions(
        new Vector3f((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f, (rgb & 255) / 255f), .65f);
  }

  static void sound(ServerLevel level, Vec3 pos, String key) {
    level.playSound(null, pos.x, pos.y, pos.z, ModItems.sound(key), SoundSource.PLAYERS, .8f, 1);
  }
}
