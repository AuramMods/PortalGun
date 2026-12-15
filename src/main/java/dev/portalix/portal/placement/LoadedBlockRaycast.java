package dev.portalix.portal.placement;

import art.arcane.portalforge.api.PortalShips;
import dev.portalix.portal.placement.BlockPortalPlacement.ShotTrace;
import javax.annotation.Nullable;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class LoadedBlockRaycast implements BlockGetter {
  private final ServerLevel level;

  LoadedBlockRaycast(ServerLevel level) {
    this.level = level;
  }

  boolean inWater(Vec3 point) {
    var pos = BlockPos.containing(point);
    var state = getBlockState(pos);
    var fluid = state.getFluidState();
    if (!fluid.is(FluidTags.WATER) || point.y >= pos.getY() + fluid.getHeight(this, pos))
      return false;
    var local = point.subtract(pos.getX(), pos.getY(), pos.getZ());
    return state.getCollisionShape(this, pos).toAabbs().stream()
        .noneMatch(box -> box.contains(local));
  }

  ShotTrace cast(ServerPlayer owner, Vec3 start, Vec3 end, boolean stopAtWater) {
    var nearest = castGrid(owner, start, end, stopAtWater, null);
    for (var ship : PortalShips.intersecting(level, new AABB(start, end).inflate(.001))) {
      var frame = ship.current();
      var hit = castGrid(owner, ship.storage(frame.local(start)), ship.storage(frame.local(end)),
          stopAtWater, ship);
      if (hit.kind() == BlockPortalPlacement.End.MISS) continue;
      var grid = hit.hit();
      var local = ship.local(grid.getLocation());
      var world = frame.world(local);
      if (world.distanceToSqr(start) >= nearest.hit().getLocation().distanceToSqr(start)) continue;
      var forward = frame.localVector(PortalSurface.up(Direction.UP, owner.getYRot()));
      float yaw = (float) Math.toDegrees(Math.atan2(-forward.x, forward.z));
      nearest = new ShotTrace(new BlockHitResult(world, grid.getDirection(), grid.getBlockPos(),
          grid.isInside()), hit.kind(), ship.mount(grid.getBlockPos()), local, yaw);
    }
    return nearest;
  }

  private ShotTrace castGrid(ServerPlayer owner, Vec3 start, Vec3 end, boolean stopAtWater,
      PortalShips.Ship ship) {
    var context =
        new ClipContext(start, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, owner);
    return BlockGetter.traverseBlocks(
        start,
        end,
        context,
        (ray, pos) -> {
          if (ship != null && !BlockPortalPlacement.owns(level, ship, pos)) return null;
          var chunk = chunkAt(pos);
          if (chunk == null) {
            if (ship != null) return null;
            AABB cell = new AABB(pos);
            Vec3 boundary = cell.contains(start) ? start : cell.clip(start, end).orElse(end);
            return miss(start, boundary);
          }
          BlockState state = chunk.getBlockState(pos);
          var blockHit =
              state.isAir()
                      || BlockPortalPlacement.isRail(state)
                      || BlockPortalPlacement.clearable(state, this, pos)
                  ? null
                  : clipWithInteractionOverride(
                      start, end, pos, ray.getBlockShape(state, this, pos), state);
          if (stopAtWater) {
            var fluid = state.getFluidState();
            if (fluid.is(FluidTags.WATER)) {
              var waterHit = fluid.getShape(this, pos).clip(start, end, pos);
              if (waterHit != null
                  && (blockHit == null
                      || waterHit.getLocation().distanceToSqr(start)
                          < blockHit.getLocation().distanceToSqr(start)))
                return new ShotTrace(waterHit, BlockPortalPlacement.End.WATER);
            }
          }
          return blockHit == null ? null : new ShotTrace(blockHit, BlockPortalPlacement.End.BLOCK);
        },
        ray -> miss(start, end));
  }

  private static ShotTrace miss(Vec3 start, Vec3 end) {
    return new ShotTrace(
        BlockHitResult.miss(
            end,
            Direction.getNearest(start.x - end.x, start.y - end.y, start.z - end.z),
            BlockPos.containing(end)),
        BlockPortalPlacement.End.MISS);
  }

  @Nullable
  LevelChunk chunkAt(BlockPos pos) {
    return level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
  }

  @Nullable
  BlockState residentState(BlockPos pos) {
    var chunk = chunkAt(pos);
    if (chunk == null) return null;
    return level.isOutsideBuildHeight(pos)
        ? Blocks.VOID_AIR.defaultBlockState()
        : chunk.getBlockState(pos);
  }

  @Override
  public BlockState getBlockState(BlockPos pos) {
    var chunk = chunkAt(pos);
    return chunk == null ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(pos);
  }

  @Override
  public FluidState getFluidState(BlockPos pos) {
    return getBlockState(pos).getFluidState();
  }

  @Override
  public BlockEntity getBlockEntity(BlockPos pos) {
    var chunk = chunkAt(pos);
    return chunk == null ? null : chunk.getBlockEntity(pos);
  }

  @Override
  public int getHeight() {
    return level.getHeight();
  }

  @Override
  public int getMinBuildHeight() {
    return level.getMinBuildHeight();
  }
}
