package dev.portalix.client.portal.audio;

import dev.portalix.client.PortalFrameWorkers;
import dev.portalix.client.gun.sound.SourcePositionalSound;
import dev.portalix.portal.PortalLink;
import dev.portalix.portal.PortalTopology;
import dev.portalix.portal.audio.PortalSoundPropagation;
import dev.portalix.portal.audio.PortalSoundPropagation.PathSearch;
import dev.portalix.sound.SourceSoundAttenuation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Supplier;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

public final class PortalAudioRouter {
  private static Supplier<PortalSoundPropagation.Routes> routes = () -> PortalTopology.soundRoutes(null);
  // Only the preceding channel update is eligible for reuse. Never retain a world trace.
  private static Map<SoundInstance, PathSearch> previous = Map.of();
  private static Vec3 listener = Vec3.ZERO;
  private static PortalSoundPropagation.Transmission transmission = (start, end, radius) -> 1;

  private PortalAudioRouter() {}

  public static void configure(
      Supplier<PortalSoundPropagation.Routes> supplier,
      PortalSoundPropagation.Transmission segmentTransmission) {
    previous = Map.of();
    routes = supplier;
    transmission = segmentTransmission;
  }

  public static void reset() {
    previous = Map.of();
    listener = Vec3.ZERO;
  }

  public static boolean positional(SoundInstance sound) {
    return sound instanceof SourcePositionalSound
        || sound.getSource() != SoundSource.MUSIC
            && !sound.isRelative()
            && sound.getAttenuation() == SoundInstance.Attenuation.LINEAR;
  }

  public static double delayDistanceSquared(Vec3 listener, Vec3 emitter) {
    return routes.get().delayDistanceSquared(listener, emitter);
  }

  public static boolean withinDistance(Vec3 listener, Vec3 emitter, double range) {
    return routes.get().withinDistance(listener, emitter, range);
  }

  public static Playback playback(SoundInstance sound) {
    return playback(sound, transmission);
  }

  public static Playback playback(
      SoundInstance sound, PortalSoundPropagation.Transmission segmentTransmission) {
    var emitter = new Vec3(sound.getX(), sound.getY(), sound.getZ());
    if (sound.isRelative()) {
      return new Playback(List.of(), emitter, 1, 1, true);
    }
    return playback(search(routes.get(), sound, emitter, segmentTransmission).resolve(segmentTransmission));
  }

  public static Map<SoundInstance, Playback> updates(
      Collection<SoundInstance> sounds, PortalSoundPropagation.Transmission transmission) {
    var updates = new IdentityHashMap<SoundInstance, Playback>();
    var sources = new ArrayList<SoundInstance>();
    for (var sound : sounds) {
      if (!positional(sound)) continue;
      if (sound.isRelative()) updates.put(sound, playback(sound, transmission));
      else sources.add(sound);
    }
    var last = previous;
    previous = Map.of();
    if (sources.isEmpty()) return updates;

    var topology = routes.get();
    // With only a few routes the serial search can prune as it traces.
    if (!PortalFrameWorkers.canSplit(sources.size()) || topology.size() < 64) {
      for (var sound : sources) updates.put(sound, playback(sound, transmission));
      return updates;
    }
    var searches = new IdentityHashMap<SoundInstance, PathSearch>(sources.size());
    var pending = new ArrayList<PathSearch>();
    for (var sound : sources) {
      var emitter = new Vec3(sound.getX(), sound.getY(), sound.getZ());
      var search = search(topology, sound, emitter, transmission);
      if (!search.reuseScreen(last.get(sound))) pending.add(search);
      searches.put(sound, search);
    }
    PortalFrameWorkers.forEach(pending, PathSearch::screen);
    for (var sound : sources)
      updates.put(sound, playback(searches.get(sound).resolve(transmission)));
    previous = searches;
    return updates;
  }

  private record SourceGain(int level) implements DoubleUnaryOperator {
    @Override
    public double applyAsDouble(double distance) {
      return SourceSoundAttenuation.gain(level, distance);
    }
  }

  private record LinearGain(double range) implements DoubleUnaryOperator {
    @Override
    public double applyAsDouble(double distance) {
      return Math.max(0, 1 - distance / range);
    }
  }

  private static PathSearch search(
      PortalSoundPropagation.Routes topology, SoundInstance sound, Vec3 emitter,
      PortalSoundPropagation.Transmission transmission) {
    DoubleUnaryOperator gain;
    int soundLevel;
    if (sound instanceof SourcePositionalSound imported) {
      soundLevel = imported.portalSoundLevel();
      gain = new SourceGain(soundLevel);
    } else {
      soundLevel = 75;
      double range = Math.max(1, sound.getVolume()) * sound.getSound().getAttenuationDistance();
      gain = new LinearGain(range);
    }
    return topology.beginSearch(listener, emitter, gain, SourceSoundAttenuation.occlusionRadius(soundLevel),
        transmission);
  }

  private static Playback playback(PortalSoundPropagation.Path best) {
    return new Playback(best.links(), best.position(), best.distanceGain(), best.transmission(), false);
  }

  public static Vec3 subtitlePosition(SoundInstance sound) {
    var playback = playback(sound);
    return playback.relative() ? listener : playback.position();
  }

  public static void updateListener(Vec3 listener) {
    PortalAudioRouter.listener = listener;
  }

  public static List<PortalSoundPropagation.Observer> effectObservers(
      Vec3 listener, double range, BlockPos primary) {
    return routes.get().effectObservers(listener, range, primary);
  }

  public record Playback(
      List<PortalLink> route, Vec3 position, double gain, double occlusion, boolean relative) {}
}
