package dev.portalix.network;

import static dev.portalix.test.PortalFixtures.*;
import static org.junit.jupiter.api.Assertions.*;

import dev.portalix.item.PortalixVariant;
import dev.portalix.network.carry.*;
import dev.portalix.network.gun.*;
import dev.portalix.network.portal.*;
import dev.portalix.portal.PortalLinkId;
import dev.portalix.portal.PortalViewLimits;
import dev.portalix.portal.traversal.PortalEntityMovement.Crossing;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.PositionMoveRotation;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.joml.Quaternionf;

class PayloadCodecsTest {
  private record Packet<T>(StreamCodec<RegistryFriendlyByteBuf, T> codec, T value) {
    @Override public String toString() { return value.getClass().getSimpleName() + ": " + value; }
  }

  static Stream<Packet<?>> packets() {
    var packets = new ArrayList<Packet<?>>();
    UUID entity = new UUID(Long.MIN_VALUE, Long.MAX_VALUE), owner = new UUID(3, 5);
    Vec3 position = new Vec3(-29_999_999.875, -63.125, 29_999_999.5), velocity = new Vec3(.125, -3.75, 100.5);
    var portals = orientations();
    var link = link(portals.get(0), portals.get(6));
    var reference = PortalLinkId.fromLink(link);
    var crossing = new Crossing(Long.MAX_VALUE, link, position, velocity, new Vec3(1, 2, 3), -179.75f, 89.5f, .375, Vec3.ZERO, 1.62f, 90.25f, -45.125f, .5f);
    long sequence = 128;
    packets.add(new Packet<>(PortalViewDemandPayload.CODEC,
        new PortalViewDemandPayload(List.of(reference), List.of(List.of(reference.inverse()), List.of(reference, reference.inverse())))));
    packets.add(new Packet<>(PortalViewDemandPayload.CODEC, new PortalViewDemandPayload(List.of(), List.of())));
    packets.add(new Packet<>(PortalRecursiveViewDemandPayload.CODEC, new PortalRecursiveViewDemandPayload(
        new PortalCameraViewDemandPayload(new PortalViewDemandPayload(List.of(reference),
            List.of(Collections.nCopies(PortalViewLimits.MAX_VIEW_PATH, reference))), 8, List.of(reference)))));
    packets.add(new Packet<>(PortalViewSettingsPayload.CODEC,
        new PortalViewSettingsPayload(PortalViewLimits.MAX_OWN_RADIUS, PortalViewLimits.MIN_OTHER_RADIUS)));
    packets.add(new Packet<>(PortalViewReadyPayload.CODEC, new PortalViewReadyPayload(sequence, sequence)));
    packets.add(new Packet<>(PortalPickupPayload.CODEC, new PortalPickupPayload(128, 40, 4, position, velocity)));
    packets.add(new Packet<>(ProjectileStatePayload.CODEC, new ProjectileStatePayload(128, entity, sequence, sequence, position, velocity, -179.75f, 89.5f)));
    packets.add(new Packet<>(EntityPortalInitPayload.CODEC, new EntityPortalInitPayload(
        128, entity, sequence, new PositionMoveRotation(position, velocity, -179.75f, 89.5f), true,
        new EntityPortalInitPayload.Rotation(new Quaternionf().rotationXYZ(.31f, -.42f, .53f)))));
    packets.add(new Packet<>(EntityPortalInitPayload.CODEC, new EntityPortalInitPayload(
        128, entity, sequence, new PositionMoveRotation(position, velocity, -179.75f, 89.5f), true,
        new EntityPortalInitPayload.FishingTether(List.of(link, link.inverse()), sequence, List.of(link)))));
    for (boolean flag : new boolean[] {false, true}) {
      packets.add(new Packet<>(CarryGrabPayload.CODEC, new CarryGrabPayload(128, entity, sequence, 1024, owner, sequence, position, velocity, flag ? List.of(reference, reference.inverse()) : List.of())));
      packets.add(new Packet<>(CarryReleasePayload.CODEC, new CarryReleasePayload(128, entity, sequence, position, velocity, flag, sequence)));
      packets.add(new Packet<>(CarryStatePayload.CODEC, new CarryStatePayload(128, entity, sequence, sequence, position, velocity, flag, !flag)));
      packets.add(new Packet<>(PlayerPortalMoveAckPayload.CODEC, new PlayerPortalMoveAckPayload(sequence, flag, .5f, 120L, List.of(link))));
      packets.add(new Packet<>(GunStatePayload.CODEC, new GunStatePayload(1024, owner, flag ? 128 : -1, entity, 127, flag ? 3 : 0, flag)));
    }
    for (int mask = 0; mask < 4; mask++) {
      var state = new PortalStatePayload(owner, sequence, sequence,
          (mask & 1) != 0 ? link.entrance() : null, (mask & 2) != 0 ? link.exit() : null, mask == 0
              ? PortalStatePayload.Effects.NONE : PortalStatePayload.Effects.NORMAL);
      packets.add(new Packet<>(PortalStatePayload.CODEC, state));
      packets.add(new Packet<>(PortalOwnedStatePayload.CODEC, new PortalOwnedStatePayload(state, mask)));
    }
    for (PortalixVariant variant : PortalixVariant.values()) {
      for (var end : GunShotPayload.End.values())
        packets.add(new Packet<>(GunShotPayload.CODEC, new GunShotPayload(128, position, velocity, end, false, new Vec3(0, 0, -1), sequence, 128, sequence, variant)));
      packets.add(new Packet<>(PortalImpactPayload.CODEC, new PortalImpactPayload(sequence, position, velocity, new Vec3(0, 1, 0), false, true, sequence, variant)));
    }
    packets.add(new Packet<>(ProjectilePortalMovePayload.CODEC, new ProjectilePortalMovePayload(128, entity)));
    for (GunCommand command : GunCommand.values()) packets.add(new Packet<>(GunCommandPayload.CODEC, new GunCommandPayload(command)));
    for (GunEventKind event : GunEventKind.values()) packets.add(new Packet<>(GunEventPayload.CODEC, new GunEventPayload(Integer.MAX_VALUE, event)));
    for (Pose pose : Pose.values()) {
      packets.add(new Packet<>(PlayerPortalMovePayload.CODEC, new PlayerPortalMovePayload(Long.MAX_VALUE, 128, entity, MoverType.SELF, position, velocity, Vec3.ZERO, false, position.add(velocity), .5f, -180, 90, 37.5f, -45, true, pose, .75f)));
    }
    for (MoverType mover : MoverType.values()) {
      packets.add(new Packet<>(PlayerPortalMovePayload.CODEC, new PlayerPortalMovePayload(Long.MAX_VALUE, 128, entity, mover, position, velocity, Vec3.ZERO, false, position.add(velocity), .5f, -180, 90, 37.5f, -45, false, Pose.STANDING, .5f)));
    }
    packets.add(new Packet<>(EntityPortalCrossingPayload.CODEC, new EntityPortalCrossingPayload(128, entity, List.of(crossing, crossing), position, velocity, -179.75f, 89.5f, 37.25f, -72.5f, .5f, 54321L)));
    packets.add(new Packet<>(CarryGrabPayload.CODEC, new CarryGrabPayload(128, entity, 1, 1024, owner, 3, position, velocity, Collections.nCopies(64, reference))));
    return packets.stream();
  }

  @ParameterizedTest(name = "{index}: {0}")
  @MethodSource("packets")
  <T> void packetRoundTripRetainsEveryFieldAndConsumesExactlyItsBytes(Packet<T> packet) {
    var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    try {
      packet.codec().encode(buffer, packet.value());
      int bytes = buffer.readableBytes();
      packet.codec().encode(buffer, packet.value());
      assertEquals(packet.value(), packet.codec().decode(buffer));
      assertEquals(bytes, buffer.readerIndex());
      assertEquals(packet.value(), packet.codec().decode(buffer));
      assertEquals(0, buffer.readableBytes());
    } finally {
      buffer.release();
    }
  }

  @Test
  void enumCodecsKeepWireIdsAndRejectUnknownValues() {
    assertProtocolIds(PayloadCodecs.VARIANT, PortalixVariant.values());
    assertProtocolIds(PayloadCodecs.COMMAND, GunCommand.values());
    assertProtocolIds(PayloadCodecs.EVENT, GunEventKind.values());
    assertProtocolIds(PayloadCodecs.PORTAL_EFFECTS, PortalStatePayload.Effects.values());
    assertProtocolIds(PayloadCodecs.SHOT_END, GunShotPayload.End.values());
    assertProtocolIds(PayloadCodecs.MOVER, MoverType.values());
    assertProtocolIds(PayloadCodecs.POSE, new Pose[] {
        Pose.STANDING, Pose.FALL_FLYING, Pose.SLEEPING, Pose.SWIMMING, Pose.SPIN_ATTACK, Pose.CROUCHING,
        Pose.LONG_JUMPING, Pose.DYING, Pose.CROAKING, Pose.USING_TONGUE, Pose.SITTING, Pose.ROARING,
        Pose.SNIFFING, Pose.EMERGING, Pose.DIGGING, Pose.SLIDING, Pose.SHOOTING, Pose.INHALING});
  }

  private static <E extends Enum<E>> void assertProtocolIds(StreamCodec<ByteBuf, E> codec, E[] values) {
    var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    try {
      for (int id = 0; id < values.length; id++) {
        buffer.clear();
        codec.encode(buffer, values[id]);
        assertEquals(id, buffer.readVarInt());
        assertFalse(buffer.isReadable());
        buffer.readerIndex(0);
        assertSame(values[id], codec.decode(buffer));
      }
      for (int invalid : new int[] {-1, values.length}) {
        buffer.clear();
        buffer.writeVarInt(invalid);
        assertThrows(RuntimeException.class, () -> codec.decode(buffer));
      }
    } finally {
      buffer.release();
    }
  }

  @Test
  void portalLinkListsKeepTheProtocolOneCollectionEncoding() {
    var portals = orientations();
    var link = link(portals.get(0), portals.get(6));
    var encoded = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    var expected = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    try {
      for (int count : new int[] {0, 2, 128}) {
        var links = Collections.nCopies(count, link);
        expected.clear();
        encoded.clear();
        expected.writeVarInt(count);
        for (var member : links) PayloadCodecs.writePortalLink(expected, member);
        PayloadCodecs.PORTAL_LINKS.encode(encoded, links);
        assertEquals(expected, encoded);
        assertEquals(links, PayloadCodecs.PORTAL_LINKS.decode(expected));
        assertFalse(expected.isReadable());
      }
    } finally {
      encoded.release();
      expected.release();
    }
  }

  @Test
  void rejectsInvalidGunCommandsAndState() {
    int unknownCommand = GunCommand.values().length;
    for (int invalid : new int[] {-1, unknownCommand, Math.max(127, unknownCommand), Integer.MAX_VALUE}) {
      var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
      try {
        buffer.writeVarInt(invalid);
        assertThrows(RuntimeException.class, () -> GunCommandPayload.CODEC.decode(buffer));
      } finally {
        buffer.release();
      }
    }
    assertThrows(IllegalArgumentException.class, () -> new GunStatePayload(-1, new UUID(1, 2), -1, null, 0, 0, false));
    assertThrows(IllegalArgumentException.class, () -> new GunStatePayload(1, new UUID(1, 2), -1, null, 0, 4, false));
  }

  @Test
  void portalViewsSpanPacketsWithoutTruncationOrExceedingTheServerboundLimit() {
    var link = new PortalLinkId(new UUID(-1, -1), -1, -1, -1);
    var routes = new ArrayList<List<PortalLinkId>>();
    for (int i = 0; i < 2 * PortalViewBatchPayload.ROUTES_PER_PACKET + 1; i++)
      routes.add(Collections.nCopies(PortalViewLimits.MAX_VIEW_PATH, new PortalLinkId(new UUID(0, i), -1, -1, -1)));
    var frame = Collections.nCopies(PortalViewLimits.CAMERA_DEPTH, link);
    var waiting = Collections.nCopies(PortalViewLimits.CAMERA_DEPTH + 1, link);
    for (int count : new int[] {0, 1, 8, 40, 128, 129, 256, routes.size()}) {
      var views = new PortalViewDemandPayload(frame, routes.subList(0, count));
      var packets = new ArrayList<PortalViewBatchPayload>();
      PortalViewBatchPayload.send(new PortalCameraViewDemandPayload(views, 8, waiting), packets::add);
      assertFalse(packets.isEmpty());
      var received = new ArrayList<List<PortalLinkId>>();
      for (int i = 0; i < packets.size(); i++) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
          PortalViewBatchPayload.CODEC.encode(buffer, packets.get(i));
          assertTrue(buffer.readableBytes() <= 32767);
          var decoded = PortalViewBatchPayload.CODEC.decode(buffer);
          assertEquals(i == 0, decoded.first());
          assertEquals(i == packets.size() - 1, decoded.last());
          assertEquals(frame, decoded.demand().views().cameraFrame());
          assertEquals(waiting, decoded.demand().waitingPath());
          received.addAll(decoded.demand().views().routes());
        } finally {
          buffer.release();
        }
      }
      assertEquals(views.routes(), received);
    }
  }

  @Test
  void rejectsInvalidPortalViewSizes() {
    assertThrows(IllegalArgumentException.class, () -> new PortalViewSettingsPayload(33, 8));
    assertThrows(IllegalArgumentException.class, () -> new PortalViewSettingsPayload(4, 1));
    assertThrows(IllegalArgumentException.class, () -> new PortalViewSettingsPayload(3, 8));
    assertThrows(IllegalArgumentException.class, () -> new PortalViewSettingsPayload(8, 17));
    var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    try {
      buffer.writeVarInt(64);
      buffer.writeVarInt(64);
      assertEquals(new PortalViewSettingsPayload(32, 16), PortalViewSettingsPayload.CODEC.decode(buffer));
      for (int[] sizes : List.of(new int[] {PortalViewLimits.CAMERA_DEPTH + 1},
          new int[] {0, PortalViewDemandPayload.LEGACY_MAX_ROUTES + 1}, new int[] {0, 1, PortalViewDemandPayload.LEGACY_MAX_VIEW_PATH + 1})) {
        buffer.clear();
        for (int size : sizes) buffer.writeVarInt(size);
        assertThrows(DecoderException.class, () -> PortalViewDemandPayload.CODEC.decode(buffer), Arrays.toString(sizes));
      }
      for (int[] sizes : List.of(new int[] {-1, 0}, new int[] {0, -1}, new int[] {0, 1, -1}, new int[] {0, 1, 0})) {
        buffer.clear();
        for (int size : sizes) buffer.writeVarInt(size);
        assertThrows(IllegalArgumentException.class, () -> PortalViewDemandPayload.CODEC.decode(buffer),
            Arrays.toString(sizes));
      }
    } finally {
      buffer.release();
    }
  }

  @Test
  void malformedEntityInitializationIsRejected() {
    var rotations = new Quaternionf[] {
        new Quaternionf(0, 0, 0, 0), new Quaternionf(Float.NaN, 0, 0, 1),
        new Quaternionf(0, Float.POSITIVE_INFINITY, 0, 1), new Quaternionf(0, 0, 0, 2)
    };
    for (int index = 0; index <= rotations.length; index++) {
      var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
      try {
        buffer.writeVarInt(128);
        buffer.writeUUID(new UUID(1, 2));
        buffer.writeVarLong(index == rotations.length ? -1 : 0);
        PositionMoveRotation.STREAM_CODEC.encode(buffer, new PositionMoveRotation(
            new Vec3(1, -64, 300), new Vec3(.125, -1.5, 3), 91.5f, -23.25f));
        buffer.writeBoolean(true);
        buffer.writeByte(0);
        buffer.writeQuaternion(index == rotations.length ? new Quaternionf() : rotations[index]);
        assertThrows(IllegalArgumentException.class, () -> EntityPortalInitPayload.CODEC.decode(buffer));
      } finally {
        buffer.release();
      }
    }
  }
}
