package dev.portalix.client.portal.audio;

import dev.portalix.api.PortalEndpoint;
import dev.portalix.portal.PortalTopology;
import dev.portalix.portal.audio.PortalSoundPropagation.Observer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public final class PortalEffectObservers {
  private static final int NEAR_RADIUS = 16;
  private static final int FAR_RADIUS = 32;

  private record Center(BlockPos position, PortalEndpoint exit) {}

  private PortalEffectObservers() {}

  public static @Nullable Animation animation(ClientLevel level, Vec3 listener, BlockPos primary) {
    var observers = collect(level, listener, primary, FAR_RADIUS - 1, FAR_RADIUS - 1);
    return observers.isEmpty() ? null : new Animation(observers, primary);
  }

  public static @Nullable Sampling sample(
      ClientLevel level, Vec3 listener, BlockPos primary, int horizontalRadius, int verticalRadius) {
    var observers = collect(level, listener, primary, horizontalRadius, verticalRadius);
    return observers.isEmpty() ? null
        : new Sampling(observers, primary, horizontalRadius, verticalRadius);
  }

  private static List<Observer> collect(
      ClientLevel level, Vec3 listener, BlockPos primary, int horizontalRadius, int verticalRadius) {
    if (PortalTopology.links(level).isEmpty()) return List.of();
    double horizontal = horizontalRadius + 1.0;
    double vertical = verticalRadius + 1.0;
    double range = Math.sqrt(2 * horizontal * horizontal + vertical * vertical);
    var remote = PortalAudioRouter.observers(listener, range);
    if (remote.isEmpty()) return List.of();
    var observers = new ArrayList<Observer>();
    observers.add(new Observer(List.of(), listener, null));
    var centers = new HashSet<Center>();
    for (var observer : remote) {
      var exit = BlockPos.containing(observer.exit().center());
      var position = BlockPos.containing(observer.position());
      if (!position.equals(primary)
          && level.getChunkSource().hasChunk(exit.getX() >> 4, exit.getZ() >> 4)
          && centers.add(new Center(position, observer.exit())))
        observers.add(observer);
    }
    return observers.size() == 1 ? List.of() : List.copyOf(observers);
  }

  public static final class Sampling {
    private final List<Observer> observers;
    private final EffectGrid grid;

    Sampling(List<Observer> observers, BlockPos primary, int horizontal, int vertical) {
      this.observers = observers;
      grid = new EffectGrid(observers, primary, horizontal, vertical, 8);
    }

    public List<Observer> observers() {
      return observers;
    }

    public boolean owns(Observer observer, BlockPos sample) {
      return grid.owner(sample) == observer;
    }
  }

  @FunctionalInterface
  public interface BlockAnimation {
    void tick(Observer observer, int x, int y, int z);
  }

  public static final class Animation {
    private final EffectGrid near;
    private final EffectGrid far;

    Animation(List<Observer> observers, BlockPos primary) {
      near = EffectGrid.animation(observers, primary, NEAR_RADIUS);
      far = EffectGrid.animation(observers, primary, FAR_RADIUS);
    }

    public boolean ownsLocal(BlockPos sample, int radius) {
      var owner = (radius == NEAR_RADIUS ? near : far).owner(sample);
      return owner != null && owner.exit() == null;
    }

    public void animateRemote(RandomSource random, BlockAnimation animation) {
      near.animateRemote(random, animation);
      far.animateRemote(random, animation);
    }
  }
}
