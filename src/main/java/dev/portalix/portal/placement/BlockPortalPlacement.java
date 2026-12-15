package dev.portalix.portal.placement;

import art.arcane.portalforge.api.PortalMount;
import art.arcane.portalforge.api.PortalShips;
import dev.portalix.PortalixMod;
import dev.portalix.api.PortalEndpoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.BaseFireBlock;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.BigDripleafBlock;
import net.minecraft.world.level.block.BigDripleafStemBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.GrowingPlantBlock;
import net.minecraft.world.level.block.HangingRootsBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.SporeBlossomBlock;
import net.minecraft.world.level.block.SugarCaneBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeHooks;

public final class BlockPortalPlacement {
  private static final TagKey<Block> SUPPORT_BLACKLIST =
      TagKey.create(Registries.BLOCK, PortalixMod.id("portal_support_blacklist"));
  private static final TagKey<Block> CLEARABLE =
      TagKey.create(Registries.BLOCK, PortalixMod.id("portal_clearable"));
  private static final TagKey<Block> CLEARANCE_BLACKLIST =
      TagKey.create(Registries.BLOCK, PortalixMod.id("portal_clearance_blacklist"));
  private static final int CLEARANCE_UPDATE_FLAGS =
      Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;

  private BlockPortalPlacement() {}

  public enum End {
    BLOCK,
    WATER,
    MISS
  }

  public record ShotTrace(BlockHitResult hit, BlockPortalPlacement.End kind, PortalMount mount,
      Vec3 local, float localYaw) {
    public ShotTrace(BlockHitResult hit, BlockPortalPlacement.End kind) {
      this(hit, kind, null, null, 0);
    }

    public Vec3 impact(ServerLevel level) {
      if (mount == null) return hit.getLocation();
      var ship = PortalShips.get(level, mount.vessel());
      return ship == null ? null : ship.current().world(local);
    }
  }

  public static Vec3 clipMuzzle(ServerPlayer player, Vec3 eye, Vec3 tip) {
    // Include a tip exactly on a face and sample the medium on the player's side.
    double margin = 1.0E-6;
    var world = new LoadedBlockRaycast(player.serverLevel());
    var hit =
        world.clip(
            new ClipContext(
                eye,
                tip.lerp(eye, -margin),
                ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE,
                player));
    if (hit.getType() == HitResult.Type.MISS) return tip;
    return hit.isInside() ? eye : hit.getLocation().lerp(eye, margin);
  }

  public static boolean inWater(ServerLevel level, Vec3 point) {
    return new LoadedBlockRaycast(level).inWater(point);
  }

  public static ShotTrace trace(ServerPlayer owner, Vec3 eye, Vec3 muzzle, Vec3 end) {
    var world = new LoadedBlockRaycast(owner.serverLevel());
    var aim = world.cast(owner, eye, end, false);
    var flight = world.cast(owner, muzzle, aim.hit().getLocation(), true);
    // Shape clipping excludes the endpoint itself, which can be the aimed-at face.
    return flight.kind() == BlockPortalPlacement.End.MISS
            && flight.hit().getLocation().equals(aim.hit().getLocation())
        ? aim
        : flight;
  }

  public static Optional<PortalEndpoint> find(
      ServerPlayer owner, BlockHitResult hit, float yaw, List<PortalEndpoint> occupied) {
    return find(owner, new ShotTrace(hit, End.BLOCK), yaw, occupied);
  }

  static boolean owns(ServerLevel level, PortalShips.Ship ship, BlockPos pos) {
    var owner = PortalShips.containing(level, pos);
    return owner != null && owner.id().equals(ship.id());
  }

  public static Optional<PortalEndpoint> find(
      ServerPlayer owner, ShotTrace trace, float yaw, List<PortalEndpoint> occupied) {
    ServerLevel level = owner.serverLevel();
    var mount = trace.mount();
    var ship = mount == null ? null : PortalShips.get(level, mount.vessel());
    if (mount != null && ship == null) return Optional.empty();
    var hit = ship == null ? trace.hit() : new BlockHitResult(trace.local(), trace.hit().getDirection(),
        mount.support(), trace.hit().isInside());
    if (hit.getType() != HitResult.Type.BLOCK || hit.isInside()) return Optional.empty();
    var face = hit.getDirection();
    var normal = PortalSurface.vector(face);
    var hitPos = hit.getBlockPos();
    double depth = hit.getLocation().subtract(Vec3.atCenterOf(hitPos)).dot(normal);
    if (Math.abs(depth - .5) > PortalSurface.EPSILON) return Optional.empty();
    var world = new LoadedBlockRaycast(level);
    var storage = ship == null ? hitPos : ship.storage(hitPos);
    if (ship == null && PortalShips.inStorage(level, storage) || !support(level, world, storage, face))
      return Optional.empty();
    var desired =
        new PortalEndpoint(
            level.dimension(),
            hit.getLocation(),
            normal,
            PortalSurface.up(face, mount == null ? yaw : trace.localYaw()),
            PortalSurface.WIDTH,
            PortalSurface.HEIGHT);
    var availability = new HashMap<BlockPos, Boolean>();
    return PortalPlacementSolver.findPlacement(
        desired,
        occupied.stream().filter(desired.mounted(mount)::sameGrid).map(other -> other.mounted(null)).toList(),
        pos ->
            availability.computeIfAbsent(
                pos.immutable(), cell -> {
                  var back = ship == null ? cell : ship.storage(cell);
                  return (ship == null || owns(level, ship, back) && owns(level, ship, back.relative(face)))
                      && clearanceState(owner, level, world, back, face) != null;
                })).map(result -> {
                  if (ship == null) return result;
                  var cells = PortalSurface.placementFootprint(result).blocks();
                  return result.mounted(new PortalMount(ship.id(), cells.get(0)));
                });
  }

  private static boolean withinPortalBounds(ServerLevel level, BlockPos pos) {
    if (PortalShips.inStorage(level, pos)) {
      var ship = PortalShips.containing(level, pos);
      if (ship == null) return false;
      pos = BlockPos.containing(ship.current().world(Vec3.atCenterOf(ship.local(pos))));
    }
    if (level.isOutsideBuildHeight(pos) || !level.getWorldBorder().isWithinBounds(pos))
      return false;
    // The Nether allows building above its bedrock ceiling.
    var dimension = level.dimensionType();
    return !dimension.hasCeiling()
        || pos.getY() < level.getMinBuildHeight() + dimension.logicalHeight();
  }

  private static boolean support(
      ServerLevel level, LoadedBlockRaycast world, BlockPos pos, Direction face) {
    if (!withinPortalBounds(level, pos)) return false;
    var state = world.residentState(pos);
    return state != null && supportsPortal(state, world, pos, face);
  }

  private static boolean supportsPortal(
      BlockState state, BlockGetter level, BlockPos pos, Direction face) {
    return state.getFluidState().isEmpty()
        && Block.isShapeFullBlock(state.getFaceOcclusionShape(level, pos, face))
        && !state.is(SUPPORT_BLACKLIST)
        && Block.isFaceFull(state.getCollisionShape(level, pos), face)
        && Block.isFaceFull(state.getShape(level, pos), face);
  }

  private static boolean leaves(BlockState state) {
    return state.getBlock() instanceof LeavesBlock || state.is(BlockTags.LEAVES);
  }

  static boolean isRail(BlockState state) {
    return state.getBlock() instanceof BaseRailBlock || state.is(BlockTags.RAILS);
  }

  private static boolean canRemain(
      BlockState state, BlockGetter level, BlockPos pos, Direction face) {
    return state.isAir()
        || face.getAxis().isHorizontal() && isRail(state)
        || face != Direction.UP
            && clearable(state, level, pos)
            && state.getCollisionShape(level, pos).isEmpty();
  }

  static boolean clearable(BlockState state, BlockGetter level, BlockPos pos) {
    if (state.isAir()
        || isRail(state)
        || leaves(state)
        || state.is(CLEARANCE_BLACKLIST)
        || !state.getFluidState().isEmpty()
        || state.hasBlockEntity()
        || state.getDestroySpeed(level, pos) < 0) return false;
    Block block = state.getBlock();
    if (block instanceof SnowLayerBlock)
      return state.getValue(SnowLayerBlock.LAYERS) < SnowLayerBlock.MAX_HEIGHT;

    // Class-based defaults also cover blocks supplied by mods that inherit these plant types.
    return state.is(CLEARABLE)
        || block instanceof BushBlock
        || block instanceof GrowingPlantBlock
        || block instanceof VineBlock
        || block instanceof HangingRootsBlock
        || block instanceof BigDripleafBlock
        || block instanceof BigDripleafStemBlock
        || block instanceof SporeBlossomBlock
        || block instanceof SugarCaneBlock
        || state.is(Blocks.MOSS_CARPET);
  }

  private static @Nullable BlockState clearanceState(
      ServerPlayer owner,
      ServerLevel level,
      LoadedBlockRaycast world,
      BlockPos pos,
      Direction face) {
    BlockPos front = pos.relative(face);
    if (!canInstallInLevel(owner, level) || !withinPortalBounds(level, front)) return null;
    if (!owner.mayInteract(level, pos)
        || !level.mayInteract(owner, pos)
        || !owner.mayInteract(level, front)
        || !level.mayInteract(owner, front)) return null;
    // Inspect both cells after permission hooks, which may change the world.
    if (!support(level, world, pos, face)) return null;
    var state = world.residentState(front);
    if (state == null) return null;
    if (canRemain(state, world, front, face)) return state;
    return face == Direction.UP
            && owner.mayBuild()
            && owner.gameMode.getGameModeForPlayer() != GameType.ADVENTURE
            && clearable(state, world, front)
        ? state
        : null;
  }

  public static boolean isValid(
      MinecraftServer server, PortalEndpoint endpoint, PortalSurface.Footprint footprint) {
    ServerLevel level = server.getLevel(endpoint.dimension());
    if (level == null) return endpoint.mount() != null;
    if (endpoint.mount() != null) {
      var ship = PortalShips.get(level, endpoint.mount().vessel());
      if (ship == null) return true;
      footprint = storage(ship, footprint);
    }
    var world = new LoadedBlockRaycast(level);
    var face = footprint.face();
    for (BlockPos pos : footprint.blocks()) {
      BlockPos front = pos.relative(face);
      if (endpoint.mount() == null && (!withinPortalBounds(level, pos) || !withinPortalBounds(level, front))) return false;
      var support = world.chunkAt(pos);
      if (support != null && !supportsPortal(support.getBlockState(pos), world, pos, face))
        return false;
      int x = front.getX() >> 4;
      int z = front.getZ() >> 4;
      var clearance = x == pos.getX() >> 4 && z == pos.getZ() >> 4 ? support : world.chunkAt(front);
      if (clearance != null && !canRemain(clearance.getBlockState(front), world, front, face))
        return false;
    }
    return true;
  }

  private static PortalSurface.Footprint storage(PortalShips.Ship ship, PortalSurface.Footprint footprint) {
    return new PortalSurface.Footprint(footprint.face(), footprint.blocks().stream().map(ship::storage).toList());
  }

  public static boolean place(
      ServerPlayer owner,
      PortalEndpoint endpoint,
      PortalSurface.Footprint footprint,
      BooleanSupplier stillApplicable,
      Runnable install) {
    ServerLevel level = owner.serverLevel().getServer().getLevel(endpoint.dimension());
    if (level == null || level != owner.serverLevel()) return false;
    if (endpoint.mount() != null) {
      var ship = PortalShips.get(level, endpoint.mount().vessel());
      if (ship == null) return false;
      footprint = storage(ship, footprint);
      for (var pos : footprint.blocks())
        if (!owns(level, ship, pos) || !owns(level, ship, pos.relative(footprint.face()))) return false;
    }
    var world = new LoadedBlockRaycast(level);
    var face = footprint.face();
    var clearing = new ArrayList<Clearance>();
    for (BlockPos pos : footprint.blocks()) {
      var state = clearanceState(owner, level, world, pos, face);
      if (state == null) return false;
      if (face == Direction.UP && !state.isAir())
        clearing.add(new Clearance(pos.relative(face), state));
    }
    if (clearing.isEmpty()) {
      if (!stillApplicable.getAsBoolean() || !canInstall(owner, level, world, footprint))
        return false;
      install.run();
      return true;
    }
    for (var entry : clearing) {
      if (!entry.canClear(level, world, owner, face)) return false;
      if (ForgeHooks.onBlockBreakEvent(
              level, owner.gameMode.getGameModeForPlayer(), owner, entry.pos())
          < 0) return false;
    }
    var pending = new ArrayList<Clearance>(clearing.size());
    for (var pos : footprint.blocks()) {
      var state = clearanceState(owner, level, world, pos, face);
      if (state == null) return false;
      if (state.isAir()) continue;
      var entry = new Clearance(pos.relative(face), state);
      if (!clearing.contains(entry)) return false;
      pending.add(entry);
    }
    var air = Blocks.AIR.defaultBlockState();
    var cleared = new LinkedHashMap<Clearance, List<ItemStack>>();
    GameType gameMode = owner.gameMode.getGameModeForPlayer();
    boolean infiniteMaterials = owner.getAbilities().instabuild;
    boolean committed = false;
    try {
      for (var entry : pending) {
        var pos = entry.pos();
        if (!entry.canClear(level, world, owner, face)
            || !canCommitClearance(owner, gameMode, infiniteMaterials)) return false;
        // Evaluate loot before replacing this block. Paired plants see their other half only once.
        var drops =
            infiniteMaterials
                ? List.<ItemStack>of()
                : Block.getDrops(entry.state(), level, pos, null, owner, ItemStack.EMPTY);
        if (!entry.canClear(level, world, owner, face)
            || !canCommitClearance(owner, gameMode, infiniteMaterials)
            || !level.setBlock(pos, air, CLEARANCE_UPDATE_FLAGS)) return false;
        cleared.put(entry, drops);
      }
      if (!canPlaceCleared(owner, level, world, footprint)
          || !cleared.isEmpty() && !canCommitClearance(owner, gameMode, infiniteMaterials)
          || !stillApplicable.getAsBoolean()
          || !canInstall(owner, level, world, footprint)) return false;
      for (var entry : cleared.keySet()) if (world.residentState(entry.pos()) != air) return false;
      install.run();
      committed = true;
    } finally {
      if (!committed)
        for (var entry : reversed(cleared)) {
          if (world.residentState(entry.pos()) != air) continue;
          level.setBlock(entry.pos(), entry.state(), CLEARANCE_UPDATE_FLAGS);
        }
    }
    cleared.forEach((entry, drops) -> entry.publish(level, owner, air, !infiniteMaterials, drops));
    return true;
  }

  private static boolean canCommitClearance(
      ServerPlayer owner, GameType mode, boolean infiniteMaterials) {
    return owner.gameMode.getGameModeForPlayer() == mode
        && owner.getAbilities().instabuild == infiniteMaterials
        && owner.mayBuild();
  }

  private static boolean canInstallInLevel(ServerPlayer owner, ServerLevel level) {
    return owner.serverLevel() == level && owner.isAlive() && !owner.isSpectator();
  }

  private static boolean canInstall(
      ServerPlayer owner,
      ServerLevel level,
      LoadedBlockRaycast world,
      PortalSurface.Footprint footprint) {
    if (!canInstallInLevel(owner, level)) return false;
    var face = footprint.face();
    for (var pos : footprint.blocks()) {
      var front = pos.relative(face);
      if (!withinPortalBounds(level, front) || !support(level, world, pos, face)) return false;
      var state = world.residentState(front);
      if (state == null || !canRemain(state, world, front, face)) return false;
    }
    return true;
  }

  private static boolean canPlaceCleared(
      ServerPlayer owner,
      ServerLevel level,
      LoadedBlockRaycast world,
      PortalSurface.Footprint footprint) {
    var face = footprint.face();
    for (var pos : footprint.blocks()) {
      var state = clearanceState(owner, level, world, pos, face);
      if (state == null || !state.isAir()) return false;
    }
    return true;
  }

  private static List<Clearance> reversed(Map<Clearance, List<ItemStack>> cleared) {
    var result = new ArrayList<>(cleared.keySet());
    java.util.Collections.reverse(result);
    return result;
  }

  private record Clearance(BlockPos pos, BlockState state) {
    boolean canClear(
        ServerLevel level, LoadedBlockRaycast world, ServerPlayer owner, Direction face) {
      return clearanceState(owner, level, world, pos.relative(face.getOpposite()), face) == state;
    }

    void publish(
        ServerLevel level,
        ServerPlayer owner,
        BlockState air,
        boolean collectDrops,
        List<ItemStack> drops) {
      if (!(state.getBlock() instanceof BaseFireBlock))
        level.levelEvent(2001, pos, Block.getId(state));
      if (collectDrops) drops.forEach(stack -> Block.popResource(level, pos, stack));

      level.updateNeighborsAt(pos, state.getBlock());
      int depth = Block.UPDATE_LIMIT - 1;
      state.updateIndirectNeighbourShapes(level, pos, Block.UPDATE_CLIENTS, depth);
      air.updateNeighbourShapes(level, pos, Block.UPDATE_CLIENTS, depth);
      air.updateIndirectNeighbourShapes(level, pos, Block.UPDATE_CLIENTS, depth);
      level.gameEvent(GameEvent.BLOCK_DESTROY, pos, GameEvent.Context.of(owner, state));
    }
  }
}
