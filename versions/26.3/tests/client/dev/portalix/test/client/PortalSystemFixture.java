package dev.portalix.test.client;

import dev.portalix.portal.PortalViewLimits;
import dev.portalix.api.PortalColor;
import dev.portalix.api.PortalEndpoint;
import dev.portalix.item.ModItems;
import dev.portalix.item.PortalixIdentity;
import dev.portalix.item.PortalixVariant;
import dev.portalix.portal.PortalTopology;
import dev.portalix.portal.geometry.PortalAperture;
import dev.portalix.portal.traversal.EntityPortalState;
import dev.portalix.portal.traversal.PortalPassagePose;
import dev.portalix.portal.traversal.PortalTraversalReadiness;
import dev.portalix.server.portal.GunPortalRegistry;
import dev.portalix.test.mixin.PortalServerEventsAccessor;
import dev.portalix.test.mixin.PortalServerSessionAccessor;
import dev.portalix.test.client.mixin.ServerChunkCacheAccessor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.BlockAndLightGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** An isolated server-owned render laboratory; setup teleports are outside the observed action. */
final class PortalSystemFixture implements PortalFallingViewCase.Fixture {
  record Marker(AABB bounds, FrameCapture.Material material) {}
  record Nested(UUID gun, Arrangement arrangement) {}
  record ClipSentinel(AABB bounds, List<BlockPos> blocks, List<BlockPos> lightProbes, List<BlockPos> lights) {
    boolean ready(BlockAndLightGetter level) {
      return !level.getLightEngine().hasLightWork()
          && blocks.stream().allMatch(position -> level.getBlockState(position).is(Blocks.CONCRETE.pick(DyeColor.MAGENTA)))
          && lights.stream().allMatch(position -> level.getBlockState(position).is(Blocks.SEA_LANTERN))
          && lightProbes.stream().allMatch(position -> level.getBlockState(position).isAir()
              && level.getBrightness(LightLayer.BLOCK, position) >= 12);
    }

    Map<String, Object> lightingState(BlockAndLightGetter level) {
      return Map.of("pendingNativeLightWork", level.getLightEngine().hasLightWork(),
          "sources", lights.stream().map(position -> Map.of("position", position.toString(),
              "state", level.getBlockState(position).toString())).toList(),
          "probes", lightProbes.stream().map(position -> Map.of("position", position.toString(),
              "state", level.getBlockState(position).toString(), "blockLight", level.getBrightness(LightLayer.BLOCK, position))).toList());
    }
  }
  record Arrangement(PortalEndpoint entrance, PortalEndpoint exit, Vec3 feet, Vec3 aim,
                     List<Marker> markers, long generation) {
    Vec3 imagePoint(Vec3 point) { return mapped(point, exit, entrance); }
    Vec3 exitPoint(Vec3 point) { return mapped(point, entrance, exit); }
    AABB imageBounds(AABB box) { return mappedBounds(box, exit, entrance); }
    PortalEndpoint imagePortal(PortalEndpoint portal) {
      Vec3 center = imagePoint(portal.center());
      return new PortalEndpoint(entrance.dimension(), center,
          imagePoint(portal.center().add(portal.normal())).subtract(center),
          imagePoint(portal.center().add(portal.up())).subtract(center), 1, 2);
    }
    AABB exitBounds(AABB box) { return mappedBounds(box, entrance, exit); }
    BlockPos viewRangeProbe(int viewRadius) {
      return BlockPos.containing(exit.center().add(exit.normal().scale((PortalViewLimits.preview(viewRadius) - 1) * 16.0)));
    }
    AABB materialBounds() {
      BlockPos center = BlockPos.containing(exit.center().lerp(markers.getFirst().bounds().getCenter(), .55));
      return new AABB(center.offset(0, -1, 0)).minmax(new AABB(center.offset(1, 1, 0)));
    }
    List<BlockPos> markerLightProbes() {
      Direction face = Direction.getApproximateNearest(exit.normal()).getOpposite();
      return markers.stream().map(marker -> BlockPos.containing(marker.bounds().getCenter()).relative(face)).toList();
    }
    private static AABB mappedBounds(AABB box, PortalEndpoint from, PortalEndpoint to) {
      double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
      double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
      for (int corner = 0; corner < 8; corner++) {
        Vec3 p = mapped(new Vec3((corner & 1) == 0 ? box.minX : box.maxX,
            (corner & 2) == 0 ? box.minY : box.maxY, (corner & 4) == 0 ? box.minZ : box.maxZ), from, to);
        minX = Math.min(minX, p.x); minY = Math.min(minY, p.y); minZ = Math.min(minZ, p.z);
        maxX = Math.max(maxX, p.x); maxY = Math.max(maxY, p.y); maxZ = Math.max(maxZ, p.z);
      }
      return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }
  }

  private final ServerPlayer player;
  private final ServerLevel level;
  private final int originX;
  private final int originZ;
  private final Vec3 previousPosition;
  private final float previousYaw;
  private final float previousPitch;
  private final GameType previousMode;
  private final boolean previousFlying;
  private final float previousPoseScale;
  private final List<ItemStack> inventory = new ArrayList<>();
  private final int previousSlot;
  private final ItemStack previousChest;
  private final ItemStack previousHead;
  private final Map<BlockPos, BlockState> blocks = new LinkedHashMap<>();
  private final Map<BlockPos, BlockState> materialBefore = new LinkedHashMap<>();
  private final List<Entity> entities = new ArrayList<>();
  private final ItemStack gun = new ItemStack(ModItems.gun(PortalixVariant.STANDARD));
  private final UUID gunId = PortalixIdentity.ensure(gun);
  private final List<UUID> additionalGuns = new ArrayList<>();
  private final GunPortalRegistry registry;
  private boolean closed;
  private Arrangement current;

  PortalSystemFixture(ServerPlayer player, int originX, int originZ) {
    this.player = player;
    level = player.level();
    requireServerThread();
    this.originX = originX;
    this.originZ = originZ;
    previousPosition = player.position();
    previousYaw = player.getYRot(); previousPitch = player.getXRot();
    previousMode = player.gameMode(); previousFlying = player.getAbilities().flying;
    previousPoseScale = PortalPassagePose.scale(player);
    previousSlot = player.getInventory().getSelectedSlot();
    previousChest = player.getItemBySlot(EquipmentSlot.CHEST).copy();
    previousHead = player.getItemBySlot(EquipmentSlot.HEAD).copy();
    for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++)
      inventory.add(player.getInventory().getItem(slot).copy());
    var session = PortalServerEventsAccessor.portalix$session();
    if (session == null) throw new IllegalStateException("The integrated server has no mod session");
    registry = ((PortalServerSessionAccessor) (Object) session).portalix$registry();
    for (int x = (originX - 8) >> 4; x <= (originX + 26) >> 4; x++)
      for (int z = (originZ - 8) >> 4; z <= (originZ + 9) >> 4; z++) level.getChunk(x, z);
  }

  UUID gunId() { return gunId; }

  Arrangement prepare(Direction entryFace, Direction exitFace, float exitRoll, double eyeDistance) {
    return prepare(entryFace, exitFace, exitRoll, eyeDistance, 16);
  }

  Arrangement prepare(Direction entryFace, Direction exitFace, float exitRoll, double eyeDistance, int exitOffset) {
    beginArrangement();
    double ceiling = Math.max(102, Math.ceil(100 + player.getEyeHeight() + eyeDistance - PortalAperture.PLANE_EPSILON));
    var entry = endpoint(new Vec3(originX + .5, entryFace == Direction.UP ? 100 : entryFace == Direction.DOWN ? ceiling : 101,
        originZ), entryFace, 0);
    var exit = endpoint(new Vec3(originX + exitOffset + .5, exitFace == Direction.UP ? 100 : exitFace == Direction.DOWN ? 104 : 101,
        originZ), exitFace, exitRoll);
    panel(entry); panel(exit);
    // The broad panel clearance must not remove the walking surface below a wall aperture.
    fill(new BlockPos(originX - 6, 99, originZ - 6), new BlockPos(originX + 22, 99, originZ + 6),
        Blocks.QUARTZ_BLOCK.defaultBlockState());
    if (exitOffset != 16)
      fill(new BlockPos(originX + exitOffset - 6, 99, originZ - 6),
          new BlockPos(originX + exitOffset + 6, 99, originZ + 6), Blocks.QUARTZ_BLOCK.defaultBlockState());
    List<Marker> markers = List.of(marker(exit, -.6, -.5, DyeColor.RED, FrameCapture.Material.RED),
        marker(exit, .6, -.5, DyeColor.LIME, FrameCapture.Material.GREEN),
        marker(exit, 0, .5, DyeColor.BLUE, FrameCapture.Material.BLUE));
    paintPlane(exit.center().add(exit.normal().scale(6)), exit, Blocks.CONCRETE.pick(DyeColor.GRAY).defaultBlockState());
    lightLandmarks(exit, markers);
    if (!registry.apply(player, gunId, PortalColor.BLUE, entry, PortalixVariant.STANDARD, () -> true)
        || !registry.apply(player, gunId, PortalColor.ORANGE, exit, PortalixVariant.STANDARD, () -> true))
      throw new AssertionError("Authored portal surfaces did not pass the real placement validation");
    Vec3 eye = entry.center().add(entry.normal().scale(eyeDistance));
    if (entryFace.getAxis() != Direction.Axis.Y) eye = eye.add(0, player.getEyeHeight() - 1, 0);
    Vec3 feet = eye.add(0, -player.getEyeHeight(), 0);
    if (entryFace.getAxis().isHorizontal())
      block(BlockPos.containing(feet).below(), Blocks.QUARTZ_BLOCK.defaultBlockState());
    Vec3 aim = eye.add(entry.normal().scale(-5));
    teleport(feet, aim);
    // An abilities packet processed before teleporting can cancel flight at the old grounded position.
    player.getAbilities().flying = true;
    player.onUpdateAbilities();
    long generation = PortalTopology.links(level).stream().filter(link -> link.gun().equals(gunId))
        .findFirst().orElseThrow().generation();
    current = new Arrangement(entry, exit, feet, aim, markers, generation);
    return current;
  }

  private void beginArrangement() {
    requireServerThread();
    clearArrangement();
    player.setGameMode(GameType.CREATIVE);
    player.setDeltaMovement(Vec3.ZERO);
    player.setShiftKeyDown(false);
    player.setSprinting(false);
    PortalPassagePose.set(player, 1);
    for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++)
      player.getInventory().setItem(slot, ItemStack.EMPTY);
    player.getInventory().setItem(0, gun.copy());
    player.getInventory().setSelectedSlot(1);
    player.setItemSlot(EquipmentSlot.CHEST, ItemStack.EMPTY);
    player.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
    player.connection.send(new ClientboundSetHeldSlotPacket(1));
  }

  @Override public Optional<Arrangement> prepareFallingView() {
    beginArrangement();
    int x = -4052, z = -2093;
    var entrance = endpoint(new Vec3(x + .5, 72, z), Direction.UP, 0);
    var exit = endpoint(new Vec3(x + .5, 128, z), Direction.DOWN, 0);
    fill(new BlockPos(x - 9, 71, z - 9), new BlockPos(x + 9, 71, z + 9), Blocks.GRASS_BLOCK.defaultBlockState());
    fill(new BlockPos(x, 72, z - 2), new BlockPos(x, 127, z - 2), Blocks.DIRT.defaultBlockState());
    fill(new BlockPos(x, 128, z - 2), new BlockPos(x, 128, z), Blocks.GRASS_BLOCK.defaultBlockState());
    fill(new BlockPos(x, 71, z - 1), new BlockPos(x, 71, z), Blocks.CONCRETE.pick(DyeColor.RED).defaultBlockState());
    if (!registry.apply(player, gunId, PortalColor.BLUE, entrance, PortalixVariant.MONOCHROME, () -> true)
        || !registry.apply(player, gunId, PortalColor.ORANGE, exit, PortalixVariant.MONOCHROME, () -> true))
      throw new AssertionError("The facing floor and ceiling portals failed placement");

    var helmet = new ItemStack(Items.LEATHER_HELMET);
    helmet.set(DataComponents.DYED_COLOR, new DyedItemColor(0x00ffff));
    player.setItemSlot(EquipmentSlot.HEAD, helmet);
    Vec3 feet = new Vec3(-4051.51412, 98.87051, -2093.07670);
    teleport(feet, 3.024389f, 89.99377f);
    player.getAbilities().flying = true;
    player.onUpdateAbilities();
    long generation = PortalTopology.links(level).stream().filter(link -> link.gun().equals(gunId))
        .findFirst().orElseThrow().generation();
    current = new Arrangement(entrance, exit, feet, new Vec3(feet.x, 72, feet.z), List.of(), generation);
    return Optional.of(current);
  }

  record RangeCourse(Arrangement view, AABB near, AABB edge, AABB far, Vec3 referenceFeet) {}

  RangeCourse prepareRangeCourse() {
    var base = prepare(Direction.SOUTH, Direction.SOUTH, 0, 2.0);
    registry.clear(gunId);
    var exit = BlockPos.containing(base.exit().center());
    fill(exit.offset(-4, -3, 3), exit.offset(4, 3, 7), Blocks.AIR.defaultBlockState());
    var near = rangePanel(exit.offset(1, -3, 18), exit.offset(2, 0, 18), DyeColor.LIME);
    var edge = rangePanel(exit.offset(-13, -15, 120), exit.offset(-6, -7, 120), DyeColor.MAGENTA);
    var farMin = exit.offset(-2, -15, 154);
    var farMax = exit.offset(6, -6, 154);
    var far = rangePanel(farMin, farMax, DyeColor.MAGENTA);
    var reference = base.exit().center().add(0, -1, 1.5);
    teleport(reference, reference.add(0, player.getEyeHeight(), 5));
    return new RangeCourse(base, near, edge, far, reference);
  }

  private AABB rangePanel(BlockPos first, BlockPos last, DyeColor color) {
    fill(first, last, Blocks.CONCRETE.pick(color).defaultBlockState());
    // Keep the distant magenta references legible under shader-pack fog and directional lighting.
    if (color == DyeColor.MAGENTA) fill(first.north(), last.north(), Blocks.LIGHT.defaultBlockState());
    fill(new BlockPos(first.getX(), last.getY() + 1, first.getZ() - 1), last.above().north(), Blocks.SEA_LANTERN.defaultBlockState());
    return new AABB(first).minmax(new AABB(last));
  }

  void openRangeCourse() {
    if (!registry.apply(player, gunId, PortalColor.BLUE, current.entrance(), PortalixVariant.STANDARD, () -> true)
        || !registry.apply(player, gunId, PortalColor.ORANGE, current.exit(), PortalixVariant.STANDARD, () -> true))
      throw new AssertionError("Could not reopen the prepared range course");
  }

  Arrangement prepareCompetingViews(int viewRadius) {
    int spacing = viewRadius * 64;
    var visible = prepare(Direction.SOUTH, Direction.SOUTH, 0, 6, spacing);
    block(visible.viewRangeProbe(viewRadius), Blocks.GOLD_BLOCK.defaultBlockState());
    for (int i = 0; i < 4; i++) {
      var entry = endpoint(new Vec3(originX + .5 + (i - 1.5) * 1.5, 101, originZ + 8), Direction.NORTH, 0);
      var exit = endpoint(new Vec3(originX + (i + 2) * spacing + .5, 101, originZ), Direction.SOUTH, 0);
      addPair(entry, exit);
    }
    return visible;
  }

  Arrangement prepareVisibleRow(int viewRadius) {
    var center = prepare(Direction.SOUTH, Direction.SOUTH, 0, 8, viewRadius * 64);
    for (int i = -4; i <= 4; i++) {
      var exit = endpoint(center.exit().center().add(i * 16, 0, 0), Direction.SOUTH, 0);
      if (i != 0) {
        var entry = endpoint(center.entrance().center().add(i * 1.5, 0, 0), Direction.SOUTH, 0);
        addPair(entry, exit);
      }
      var panel = BlockPos.containing(exit.center()).south(2);
      rangePanel(panel.offset(-3, -2, 0), panel.offset(3, 2, 0), i % 2 == 0 ? DyeColor.LIME : DyeColor.RED);
    }
    return center;
  }

  private void addPair(PortalEndpoint entry, PortalEndpoint exit) {
    UUID gun = UUID.randomUUID();
    additionalGuns.add(gun);
    panel(entry); panel(exit);
    if (!registry.apply(player, gun, PortalColor.BLUE, entry, PortalixVariant.STANDARD, () -> true)
        || !registry.apply(player, gun, PortalColor.ORANGE, exit, PortalixVariant.STANDARD, () -> true))
      throw new AssertionError("An additional portal pair failed placement validation");
  }

  void teleport(Vec3 feet, Vec3 aim) {
    Vec3 direction = aim.subtract(feet.add(0, player.getEyeHeight(), 0));
    float yaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
    float pitch = (float) -Math.toDegrees(Math.atan2(direction.y, direction.horizontalDistance()));
    teleport(feet, yaw, pitch);
  }

  void teleport(Vec3 feet, float yaw, float pitch) {
    requireServerThread();
    // Native block packets must precede the position packet, so old walls cannot push the new observer away.
    ((ServerChunkCacheAccessor) (Object) level.getChunkSource()).portalix$broadcastChangedChunks(Profiler.get());
    if (!player.teleportTo(level, feet.x, feet.y, feet.z, Set.of(), yaw, pitch, true))
      throw new AssertionError("Native setup teleport failed");
    player.setDeltaMovement(Vec3.ZERO);
  }

  void releaseFlight() {
    requireServerThread();
    player.getAbilities().flying = false;
    player.onUpdateAbilities();
  }

  void prepareFallingShot(Vec3 start) {
    requireServerThread();
    player.getAbilities().flying = true;
    player.onUpdateAbilities();
    fill(new BlockPos(originX + 14, 100, originZ), new BlockPos(originX + 18, 103, originZ + 24),
        Blocks.AIR.defaultBlockState());
    fill(new BlockPos(originX + 14, 99, originZ), new BlockPos(originX + 18, 99, originZ + 24),
        Blocks.QUARTZ_BLOCK.defaultBlockState());
    player.getInventory().setSelectedSlot(0);
    player.connection.send(new ClientboundSetHeldSlotPacket(0));
    teleport(start, start.add(0, -8, 0));
  }

  void startFallingShot() {
    releaseFlight();
    player.setDeltaMovement(0, -4, 0);
  }

  Arrangement prepareFloorExit() {
    var base = prepare(Direction.UP, Direction.SOUTH, 0, 4);
    var exit = endpoint(base.exit.center().add(0, 3, 0), Direction.SOUTH, 0);
    panel(exit);
    fill(new BlockPos(originX + 13, 99, originZ - 1),
        new BlockPos(originX + 20, 108, originZ - 1), Blocks.STONE.defaultBlockState());
    fill(new BlockPos(originX + 13, 100, originZ),
        new BlockPos(originX + 20, 108, originZ + 96), Blocks.AIR.defaultBlockState());
    fill(new BlockPos(originX + 13, 99, originZ),
        new BlockPos(originX + 20, 99, originZ + 96), Blocks.QUARTZ_BLOCK.defaultBlockState());
    if (!registry.apply(player, gunId, PortalColor.ORANGE, exit, PortalixVariant.STANDARD, () -> true))
      throw new AssertionError("The elevated wall exit failed placement validation");
    Vec3 feet = base.entrance.center().add(0, .1, -.5);
    Vec3 aim = feet.add(0, -2, 0);
    teleport(feet, aim);
    long generation = PortalTopology.links(level).stream().filter(link -> link.gun().equals(gunId))
        .findFirst().orElseThrow().generation();
    current = new Arrangement(base.entrance, exit, feet, aim, List.of(), generation);
    return current;
  }

  void startFloorFall(double speed) {
    releaseFlight();
    player.setDeltaMovement(0, -speed, 0);
  }

  AABB cameraObstacle() {
    requireServerThread();
    var center = BlockPos.containing(current.exit.center().add(current.exit.normal().scale(2.5)));
    var first = center.offset(-1, -1, 0);
    var last = center.offset(1, 2, 0);
    fill(first, last, Blocks.QUARTZ_BLOCK.defaultBlockState());
    var chest = new ItemStack(Items.LEATHER_CHESTPLATE);
    chest.set(DataComponents.DYED_COLOR, new DyedItemColor(0x00ffff));
    player.setItemSlot(EquipmentSlot.CHEST, chest);
    return new AABB(first).minmax(new AABB(last));
  }

  void moveEntrance() {
    requireServerThread();
    var old = current.entrance();
    var moved = new PortalEndpoint(old.dimension(), old.center().add(old.right().scale(2)), old.normal(),
        old.up(), old.width(), old.height());
    if (!registry.apply(player, gunId, PortalColor.BLUE, moved, PortalixVariant.STANDARD, () -> true))
      throw new AssertionError("Could not replace the camera course entrance");
  }

  void clearPortals() { requireServerThread(); registry.clear(gunId); }

  ClipSentinel clipSentinel() {
    requireServerThread();
    var positions = paintPlane(current.exit.center().subtract(current.exit.normal().scale(1.5)), current.exit,
        Blocks.CONCRETE.pick(DyeColor.MAGENTA).defaultBlockState());
    Direction backward = Direction.getApproximateNearest(current.exit.normal()).getOpposite();
    var probes = new ArrayList<BlockPos>();
    var lights = new ArrayList<BlockPos>();
    for (BlockPos position : positions) {
      BlockPos probe = position.relative(backward);
      BlockPos light = probe.relative(backward);
      block(probe, Blocks.AIR.defaultBlockState());
      block(light, Blocks.SEA_LANTERN.defaultBlockState());
      probes.add(probe); lights.add(light);
    }
    AABB bounds = new AABB(positions.getFirst());
    for (BlockPos position : positions) bounds = bounds.minmax(new AABB(position));
    return new ClipSentinel(bounds, positions, List.copyOf(probes), List.copyOf(lights));
  }

  Nested recursivePair(Arrangement parent, int exitOffset) {
    requireServerThread();
    UUID nestedGun = UUID.randomUUID();
    additionalGuns.add(nestedGun);
    for (int x = (originX + exitOffset - 8) >> 4; x <= (originX + exitOffset + 10) >> 4; x++)
      for (int z = (originZ - 8) >> 4; z <= (originZ + 9) >> 4; z++) level.getChunk(x, z);
    var entry = endpoint(parent.exit.center().add(0, 0, 4), Direction.NORTH, 0);
    var exit = endpoint(new Vec3(originX + exitOffset + .5, 101, originZ), Direction.SOUTH, 0);
    panel(entry); panel(exit);
    var markers = List.of(marker(exit, -.6, -.5, DyeColor.CYAN, FrameCapture.Material.CYAN),
        marker(exit, .6, -.5, DyeColor.ORANGE, FrameCapture.Material.ORANGE),
        marker(exit, 0, .5, DyeColor.LIME, FrameCapture.Material.GREEN));
    paintPlane(exit.center().add(exit.normal().scale(6)), exit, Blocks.CONCRETE.pick(DyeColor.GRAY).defaultBlockState());
    lightLandmarks(exit, markers);
    if (!registry.apply(player, nestedGun, PortalColor.BLUE, entry, PortalixVariant.STANDARD, () -> true)
        || !registry.apply(player, nestedGun, PortalColor.ORANGE, exit, PortalixVariant.STANDARD, () -> true))
      throw new AssertionError("The nested portal pair failed placement validation");
    long generation = PortalTopology.links(level).stream().filter(link -> link.gun().equals(nestedGun))
        .findFirst().orElseThrow().generation();
    return new Nested(nestedGun, new Arrangement(entry, exit, current.feet, current.aim, markers, generation));
  }

  void block(BlockPos position, BlockState state) {
    requireServerThread();
    var immutable = position.immutable();
    blocks.putIfAbsent(immutable, level.getBlockState(immutable));
    level.setBlock(immutable, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
  }

  void extendPiston() {
    requireServerThread();
    player.setGameMode(GameType.SURVIVAL);
    var base = new BlockPos(originX, 99, originZ + 1);
    var power = base.east();
    block(base.offset(8, 1, -1), Blocks.FIRE.defaultBlockState());
    block(new BlockPos(originX, 99, originZ - 7), Blocks.AIR.defaultBlockState());
    var honey = base.relative(Direction.NORTH);
    block(honey.west(), Blocks.GLAZED_TERRACOTTA.pick(DyeColor.BLUE).defaultBlockState());
    block(honey.east(), Blocks.GLAZED_TERRACOTTA.pick(DyeColor.BLUE).defaultBlockState());
    block(honey, Blocks.HONEY_BLOCK.defaultBlockState());
    block(base, Blocks.PISTON.defaultBlockState()
        .setValue(net.minecraft.world.level.block.piston.PistonBaseBlock.FACING, Direction.NORTH));
    block(power, Blocks.REDSTONE_BLOCK.defaultBlockState());
    level.updateNeighborsAt(power, Blocks.REDSTONE_BLOCK);
  }

  String pistonState() {
    return level.getBlockState(new BlockPos(originX, 99, originZ + 1)).toString();
  }

  void fill(BlockPos first, BlockPos last, BlockState state) {
    for (var position : BlockPos.betweenClosed(first, last)) block(position, state);
  }

  AABB placeMaterial(BlockState state) {
    requireServerThread();
    AABB bounds = current.materialBounds();
    materialBefore.clear();
    for (BlockPos position : materialPositions(bounds)) {
      materialBefore.put(position.immutable(), level.getBlockState(position));
      block(position, state);
    }
    return bounds;
  }

  void prepareMaterialContainer() {
    requireServerThread();
    AABB bounds = current.materialBounds();
    BlockPos first = BlockPos.containing(bounds.minX, bounds.minY, bounds.minZ);
    BlockPos last = BlockPos.containing(bounds.maxX - .01, bounds.maxY - .01, bounds.maxZ - .01);
    for (BlockPos position : BlockPos.betweenClosed(first.offset(-1, -1, -1), last.offset(1, 1, 1)))
      if (!level.getBlockState(position).is(Blocks.SEA_LANTERN)) block(position, Blocks.BARRIER.defaultBlockState());
    fill(first, last, Blocks.AIR.defaultBlockState());
  }

  void restoreMaterial() {
    requireServerThread();
    materialBefore.forEach(this::block);
  }

  static Iterable<BlockPos> materialPositions(AABB bounds) {
    return BlockPos.betweenClosed(BlockPos.containing(bounds.minX, bounds.minY, bounds.minZ),
        BlockPos.containing(bounds.maxX - .01, bounds.maxY - .01, bounds.maxZ - .01));
  }

  int spawnSliceItem(double depth) {
    requireServerThread();
    Vec3 point = current.exit.center().add(current.exit.normal().scale(depth));
    var item = new ItemEntity(level, point.x, point.y - .125, point.z, new ItemStack(Items.DIAMOND_BLOCK));
    item.setNoGravity(true); item.setNeverPickUp(); item.setUnlimitedLifetime();
    item.setDeltaMovement(Vec3.ZERO);
    if (!level.addFreshEntity(item)) throw new AssertionError("Could not spawn the real clipping actor");
    entities.add(item);
    return item.getId();
  }

  Vec3 moveSliceItem(int id, double depth) {
    requireServerThread();
    Entity item = level.getEntity(id);
    if (item == null || !entities.contains(item)) throw new IllegalStateException("The clipping actor is missing");
    Vec3 point = current.exit.center().add(current.exit.normal().scale(depth)).add(0, -.125, 0);
    item.teleportTo(point.x, point.y, point.z);
    item.setDeltaMovement(Vec3.ZERO);
    return point;
  }

  boolean traversalReady() {
    requireServerThread();
    return PortalTopology.links(level).stream().anyMatch(link -> link.gun().equals(gunId)
        && link.generation() == current.generation
        && link.entrance().endpoint().equals(current.entrance)
        && PortalTraversalReadiness.ready(player, link));
  }

  boolean crossedEntrance() {
    requireServerThread();
    var crossing = EntityPortalState.of(player).lastCrossing();
    return crossing != null && crossing.link().gun().equals(gunId)
        && crossing.link().generation() == current.generation
        && crossing.link().entrance().endpoint().equals(current.entrance)
        && player.position().distanceTo(current.exit.center()) < 5;
  }

  Map<String, Object> diagnostics() {
    requireServerThread();
    var result = new LinkedHashMap<String, Object>();
    result.put("position", player.position().toString());
    result.put("velocity", player.getDeltaMovement().toString());
    result.put("bounds", player.getBoundingBox().toString());
    result.put("flying", player.getAbilities().flying);
    result.put("onGround", player.onGround());
    result.put("poseScale", PortalPassagePose.scale(player));
    result.put("lastCrossing", String.valueOf(EntityPortalState.of(player).lastCrossing()));
    result.put("links", PortalTopology.links(level).stream().filter(link -> link.gun().equals(gunId))
        .map(link -> Map.of("link", link.toString(), "traversalReady", PortalTraversalReadiness.ready(player, link))).toList());
    result.put("blockBelowFeet", level.getBlockState(player.blockPosition().below()).toString());
    if (current != null) result.put("markers", current.markers.stream().map(marker -> {
      var position = BlockPos.containing(marker.bounds.getCenter());
      return Map.of("material", marker.material.name(), "position", position.toString(),
          "bounds", marker.bounds.toString(), "state", level.getBlockState(position).toString());
    }).toList());
    if (current != null) result.put("markerLighting", markerLightingState(level, current));
    if (!materialBefore.isEmpty()) result.put("materialBlocks", materialBefore.entrySet().stream().map(entry ->
        Map.of("position", entry.getKey().toString(), "before", entry.getValue().toString(),
            "actual", level.getBlockState(entry.getKey()).toString())).toList());
    return result;
  }

  private PortalEndpoint endpoint(Vec3 center, Direction face, float roll) {
    if (face.getAxis() == Direction.Axis.X) center = new Vec3(Math.floor(center.x), center.y, center.z);
    Vec3 normal = Vec3.atLowerCornerOf(face.getUnitVec3i());
    double angle = Math.toRadians(roll);
    Vec3 up = face.getAxis().isVertical() ? new Vec3(-Math.sin(angle), 0, Math.cos(angle)) : new Vec3(0, 1, 0);
    return new PortalEndpoint(level.dimension(), center, normal, up, 1, 2);
  }

  private void panel(PortalEndpoint portal) {
    var black = Blocks.CONCRETE.pick(DyeColor.GRAY).defaultBlockState();
    for (double x = -3; x <= 3; x += .25) for (double y = -3; y <= 3; y += .25) {
      Vec3 point = portal.center().subtract(portal.normal().scale(.5))
          .add(portal.right().scale(x)).add(portal.up().scale(y));
      block(BlockPos.containing(point), black);
      block(BlockPos.containing(point.add(portal.normal())), Blocks.AIR.defaultBlockState());
    }
  }

  private Marker marker(PortalEndpoint exit, double horizontal, double vertical,
                        DyeColor color, FrameCapture.Material material) {
    Vec3 point = exit.center().add(exit.normal().scale(5)).add(exit.right().scale(horizontal))
        .add(exit.up().scale(vertical));
    BlockPos pos = BlockPos.containing(point);
    block(pos, Blocks.CONCRETE.pick(color).defaultBlockState());
    return new Marker(new AABB(pos), material);
  }

  private void lightLandmarks(PortalEndpoint exit, List<Marker> markers) {
    for (BlockPos position : markerLightPositions(exit)) block(position, Blocks.SEA_LANTERN.defaultBlockState());
    Direction face = Direction.getApproximateNearest(exit.normal()).getOpposite();
    for (Marker marker : markers) {
      BlockPos probe = BlockPos.containing(marker.bounds().getCenter()).relative(face);
      if (!level.getBlockState(probe).isAir())
        throw new AssertionError("A marker camera-facing light probe is obstructed: " + probe + " " + level.getBlockState(probe));
    }
  }

  private static List<BlockPos> markerLightPositions(PortalEndpoint exit) {
    Vec3 plane = exit.center().add(exit.normal().scale(4));
    return List.of(BlockPos.containing(plane.add(exit.right().scale(-2)).add(exit.up().scale(-2))),
        BlockPos.containing(plane.add(exit.right().scale(-2)).add(exit.up().scale(2))),
        BlockPos.containing(plane.add(exit.right().scale(2)).add(exit.up().scale(-2))),
        BlockPos.containing(plane.add(exit.right().scale(2)).add(exit.up().scale(2))),
        BlockPos.containing(plane.add(exit.up().scale(2))));
  }

  static boolean markerLightingReady(BlockAndLightGetter level, Arrangement scene) {
    return !level.getLightEngine().hasLightWork()
        && markerLightPositions(scene.exit()).stream().allMatch(position -> level.getBlockState(position).is(Blocks.SEA_LANTERN))
        && scene.markerLightProbes().stream().allMatch(position -> level.getBrightness(LightLayer.BLOCK, position) >= 12);
  }

  static Map<String, Object> markerLightingState(BlockAndLightGetter level, Arrangement scene) {
    return Map.of("pendingNativeLightWork", level.getLightEngine().hasLightWork(),
        "sources", markerLightPositions(scene.exit()).stream().map(position -> Map.of(
            "position", position.toString(), "state", level.getBlockState(position).toString())).toList(),
        "probes", scene.markerLightProbes().stream().map(position -> Map.of("position", position.toString(),
            "state", level.getBlockState(position).toString(), "blockLight", level.getBrightness(LightLayer.BLOCK, position))).toList());
  }

  private List<BlockPos> paintPlane(Vec3 center, PortalEndpoint orientation, BlockState state) {
    var positions = new LinkedHashSet<BlockPos>();
    for (double x = -3; x <= 3; x += .25) for (double y = -3; y <= 3; y += .25)
      positions.add(BlockPos.containing(center.add(orientation.right().scale(x)).add(orientation.up().scale(y))));
    positions.forEach(position -> block(position, state));
    return List.copyOf(positions);
  }

  private static Vec3 mapped(Vec3 point, PortalEndpoint from, PortalEndpoint to) {
    Vec3 local = point.subtract(from.center());
    return to.center().subtract(to.right().scale(local.dot(from.right())))
        .add(to.up().scale(local.dot(from.up()))).subtract(to.normal().scale(local.dot(from.normal())));
  }

  private void clearArrangement() {
    registry.clear(gunId);
    for (UUID gun : additionalGuns) registry.clear(gun);
    additionalGuns.clear();
    for (Entity entity : entities) entity.discard();
    entities.clear();
    for (var entry : blocks.entrySet())
      level.setBlock(entry.getKey(), entry.getValue(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    blocks.clear();
    materialBefore.clear();
  }

  private void requireServerThread() {
    if (!level.getServer().isSameThread()) throw new IllegalStateException("Render fixtures belong to the server thread");
  }

  @Override public void close() {
    requireServerThread();
    if (closed) return;
    closed = true;
    try {
      registry.clear(gunId);
      player.teleportTo(level, previousPosition.x, previousPosition.y, previousPosition.z,
          Set.of(), previousYaw, previousPitch, true);
    } finally {
      clearArrangement();
      for (int slot = 0; slot < inventory.size(); slot++) player.getInventory().setItem(slot, inventory.get(slot));
      player.getInventory().setSelectedSlot(previousSlot);
      player.setItemSlot(EquipmentSlot.CHEST, previousChest);
      player.setItemSlot(EquipmentSlot.HEAD, previousHead);
      player.connection.send(new ClientboundSetHeldSlotPacket(previousSlot));
      player.setGameMode(previousMode);
      player.getAbilities().flying = previousFlying;
      player.onUpdateAbilities();
      PortalPassagePose.set(player, previousPoseScale);
    }
  }
}
