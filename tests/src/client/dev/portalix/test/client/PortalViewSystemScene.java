package dev.portalix.test.client;

import dev.portalix.api.PortalEndpoint;

import dev.portalix.client.compat.minecraft.GuiAccess;
import dev.portalix.client.compat.minecraft.MinecraftRenderAccess;
import dev.portalix.compat.minecraft.ChunkPositions;
import dev.portalix.test.TestContent;
import net.minecraft.world.level.chunk.LevelChunk;
import dev.portalix.portal.traversal.EntityPortalState;
import dev.portalix.portal.PortalViewLimits;
import dev.portalix.portal.PortalViewTransition;
import static dev.portalix.test.client.ClientAssertions.check;

import com.google.gson.GsonBuilder;
import dev.portalix.client.ModResourceReload;
import dev.portalix.client.portal.scene.PortalSceneManager;
import dev.portalix.portal.PortalTopology;
import dev.portalix.portal.PortalLink;
import dev.portalix.portal.geometry.PortalAperture;
import dev.portalix.portal.query.PlayerPortalVisibility;
import dev.portalix.world.chunk.ChunkDeliveryAccess;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class PortalViewSystemScene implements ClientSystemScene {
  private enum Kind { SUPPORT_DEPTH, RESIDENT_RANGE, ORIENTATION, OCCLUSION, GLASS, WATER, ENTITY, PARALLAX_PARTICLES, RECURSION, REPEATING_FLOOR, REPEATING_VERTICAL, DISTANT, VISIBLE_ROW, VIEW_BUDGET }
  private enum Phase { SETUP, READY, ACTION, NEXT, DONE }
  private record Case(String id, Kind kind, Direction entry, Direction exit, float roll) {}
  private record ChromaChange(double meanChange, int increasedPixels, int samples) {
    double increasedFraction() { return (double) increasedPixels / samples; }
  }
  private static final Case PARTICLES = effect("parallax-and-native-particles", Kind.PARALLAX_PARTICLES);
  private static final List<Case> CASES = List.of(
      effect("nine-visible-destinations", Kind.VISIBLE_ROW),
      effect("repeating-floor-from-above", Kind.REPEATING_FLOOR),
      effect("oblique-coplanar-support", Kind.SUPPORT_DEPTH),
      effect("resident-terrain-range", Kind.RESIDENT_RANGE),
      orientation("south-wall", Direction.SOUTH, Direction.SOUTH, 0),
      orientation("floor-rolled-forty-five", Direction.SOUTH, Direction.UP, 45),
      orientation("ceiling-rolled-forty-five", Direction.SOUTH, Direction.DOWN, 45),
      effect("opaque-remote-occlusion", Kind.OCCLUSION), effect("transparent-remote-glass", Kind.GLASS),
      effect("transparent-remote-water", Kind.WATER), effect("entity-front-straddle-and-behind-plane", Kind.ENTITY),
      PARTICLES,
      effect("second-level-recursive-scene", Kind.RECURSION),
      effect("exit-beyond-preview-distance", Kind.DISTANT),
      effect("visible-distant-view-under-hidden-competition", Kind.VIEW_BUDGET),
      effect("repeating-floor-vertical", Kind.REPEATING_VERTICAL));

  private final Minecraft client;
  private final ScenarioFrames frames;
  private final List<Case> cases;
  private final AsyncParticleObservation asyncParticles;
  private final ScenarioInput input;
  private final CameraType previousPerspective;
  private final int previousFov;
  private final boolean previousHidden;
  private final float previousTickRate;
  private final List<String> passed = new ArrayList<>();
  private final List<SkippedCase> skipped = new ArrayList<>();
  private final List<Map<String, Object>> proof = new ArrayList<>();
  private PortalSystemFixture fixture;
  private PortalSystemFixture.Arrangement scene;
  private PortalSystemFixture.Nested nested;
  private PortalSystemFixture.Nested boundary;
  private PortalViewStability stability;
  private PortalFallingViewCase fallingView;
  private boolean longFall;
  private double staticChroma;
  private final LinkedHashMap<Long, Double> crossingChroma = new LinkedHashMap<>();
  private PortalSystemFixture.ClipSentinel sentinel;
  private PortalViewParallaxCase parallax;
  private PortalSystemFixture.RangeCourse rangeCourse;
  private PortalViewRangeCase rangeCase;
  private PortalLink sourceLink;
  private CompletableFuture<PortalSystemFixture.Arrangement> setup;
  private CompletableFuture<AABB> blocker;
  private CompletableFuture<Void> mutation;
  private CompletableFuture<Integer> spawn;
  private CompletableFuture<Vec3> actorMove;
  private CompletableFuture<PortalSystemFixture.Nested> nestedSetup;
  private CompletableFuture<Void> diagnostics;
  private CompletableFuture<Boolean> previewObservation;
  private record ArrivalSample(long tick, int distance, boolean delayed, boolean loadedFar, boolean deliveredFar) {}
  private CompletableFuture<ArrivalSample> arrivalObservation;
  private long firstDelayedTick = -1;
  private boolean nativeViewRestored;
  private CompletableFuture<FrameCapture.Frame> capture;
  private CompletableFuture<FrameCapture.Frame> settlingSample;
  private FrameCapture.Frame settlingAnchor;
  private FrameCapture.Frame baseline;
  private FrameCapture.Frame materialRed;
  private FrameCapture.Frame materialWhite;
  private FrameCapture.Frame materialRestored;
  private FrameCapture.Frame opaqueRed;
  private final Map<String, Object> transmissions = new LinkedHashMap<>();
  private Phase phase = Phase.SETUP;
  private int index;
  private int age;
  private int action;
  private int stableTicks;
  private long previousCrossingId;
  private LevelChunk retainedColumn;
  private int departureFrames;
  private int destinationFrames;
  private long firstServerCrossing = -1;
  private int actorId = -1;
  private Vec3 actorExpected;
  private AABB actorBounds;
  private AABB obstacle;
  private Vec3 capturedPlayer;
  private long mutationFrame;
  private BlockState material;
  private PortalTerrainUploadProbe uploads;
  private final Map<BlockPos, BlockState> materialBefore = new LinkedHashMap<>();
  private final Map<BlockPos, BlockState> expectedMaterial = new LinkedHashMap<>();
  private Map<String, Object> capturedState;

  PortalViewSystemScene(Minecraft client, ScenarioFrames frames) {
    this(client, frames, null);
  }

  PortalViewSystemScene(Minecraft client, ScenarioFrames frames, AsyncParticleObservation asyncParticles) {
    this.asyncParticles = asyncParticles;
    cases = asyncParticles == null ? CASES : List.of(PARTICLES);
    check(ModResourceReload.bundledPortalShaders(),
        "The stock portal-view fixture did not load the bundled portal shaders");
    if ("oit".equals(RegressionTransparency.current(client)))
      check(ModResourceReload.bundledPortalRefraction(),
          "The stock OIT fixture did not load the bundled refraction shaders");
    this.client = client; this.frames = frames;
    input = new ScenarioInput(client);
    previousPerspective = client.options.getCameraType(); previousFov = client.options.fov().get();
    previousHidden = GuiAccess.hidden(client);
    previousTickRate = client.level.tickRateManager().tickrate();
  }

  @Override public List<String> passed() { return List.copyOf(passed); }
  @Override public List<SkippedCase> skipped() { return List.copyOf(skipped); }

  @Override public boolean tick() {
    try {
      return advance();
    } catch (RuntimeException | Error failure) {
      failureDiagnostics(failure);
      throw failure;
    }
  }

  private boolean advance() {
    if (phase == Phase.DONE) return true;
    check(++age < 700, "Portal view case timed out: " + spec().id + "/" + phase + "/" + action);
    RegressionGraphics.showCaption(client, Component.literal("Portal view system: " + spec().id));
    switch (phase) {
      case SETUP -> {
        if (!frames.pause()) return false;
        int viewRadius = client.options.getEffectiveRenderDistance();
        if (viewRadius < 12 && (spec().kind == Kind.RESIDENT_RANGE || spec().kind == Kind.DISTANT)) {
          skipped.add(new SkippedCase("portal_views/" + spec().id,
              "Effective render distance is " + viewRadius + " chunks. This case requires at least 12."));
          index++;
          age = 0;
          return false;
        }
        input.stop();
        if (!GuiAccess.hidden(client)) RegressionGraphics.toggleHud(client);
        if (setup == null) {
          client.options.setCameraType(CameraType.FIRST_PERSON); client.options.fov().set(70);
          var owner = client.player.getUUID();
          var server = client.getSingleplayerServer();
          boolean temporal = spec().kind == Kind.RESIDENT_RANGE || spec().kind == Kind.RECURSION;
          float tickRate = temporal ? Math.min(ScenarioFrames.TEMPORAL_TICK_RATE, previousTickRate) : previousTickRate;
          setup = server.submit(() -> {
            // Give short visibility transitions enough presented frames on software renderers.
            if (server.tickRateManager().tickrate() != tickRate) server.tickRateManager().setTickRate(tickRate);
            if (fixture == null) fixture = new PortalSystemFixture(server.getPlayerList().getPlayer(owner), 512, 64);
            if (spec().kind == Kind.RESIDENT_RANGE) {
              rangeCourse = fixture.prepareRangeCourse();
              return rangeCourse.view();
            }
            if (spec().kind == Kind.VISIBLE_ROW) return fixture.prepareVisibleRow(viewRadius);
            if (spec().kind == Kind.SUPPORT_DEPTH) return prepareSupportDepth();
            if (spec().kind == Kind.REPEATING_VERTICAL) {
              var prepared = fixture.prepareFallingView();
              if (prepared.isPresent()) { longFall = true; return prepared.get(); }
            }
            if (spec().kind == Kind.REPEATING_FLOOR || spec().kind == Kind.REPEATING_VERTICAL)
              return prepareRepeatingFloor(spec().kind == Kind.REPEATING_VERTICAL);
            var arrangement = spec().kind == Kind.VIEW_BUDGET ? fixture.prepareCompetingViews(viewRadius)
                : spec().kind == Kind.DISTANT ? fixture.prepare(Direction.SOUTH, Direction.SOUTH, 0,
                    Math.min(viewRadius - 1, PortalViewLimits.preview(viewRadius) + 2) * 16, viewRadius * 64)
                : fixture.prepare(spec().entry, spec().exit, spec().roll, 2.8);
            if (spec().kind == Kind.ORIENTATION) sentinel = fixture.clipSentinel();
            if (spec().kind == Kind.WATER) fixture.prepareMaterialContainer();
            if (spec().kind == Kind.PARALLAX_PARTICLES) fixture.releaseFlight();
            return arrangement;
          });
        }
        if (!setup.isDone()) return false;
        scene = setup.join(); setup = null;
        if (longFall) fallingView = new PortalFallingViewCase(client, frames, fixture, scene);
        if (spec().kind == Kind.RESIDENT_RANGE) {
          rangeCase = new PortalViewRangeCase(client, frames, fixture, rangeCourse);
          next(Phase.ACTION);
        } else next(Phase.READY);
      }
      case READY -> {
        sourceLink = PortalTopology.links(client.level).stream().filter(link -> link.gun().equals(fixture.gunId())
            && link.generation() == scene.generation() && link.entrance().endpoint().equals(scene.entrance()))
            .findFirst().orElse(null);
        boolean ready = client.player.position().distanceTo(scene.feet()) < .12
            && GuiAccess.hidden(client) && RegressionGraphics.renderedHudHidden(client)
            && client.levelRenderer.hasRenderedAllSections()
            && (fallingView != null || PortalSystemFixture.markerLightingReady(client.level, scene))
            && sourceLink != null && PortalSceneManager.hasRenderedView(sourceLink)
            && PortalOpeningReadiness.fullyOpen(sourceLink) && PortalViewTerrainReadiness.complete(sourceLink);
        if (sentinel != null) ready &= sentinel.ready(client.level);
        if (spec().kind == Kind.VIEW_BUDGET) ready &= viewRangeLoaded();
        stableTicks = ready ? stableTicks + 1 : 0;
        if (stableTicks < 8) return false;
        frames.monitor(true); next(Phase.ACTION);
      }
      case ACTION -> {
        switch (spec().kind) {
          case SUPPORT_DEPTH -> supportDepth();
          case RESIDENT_RANGE -> {
            if (rangeCase.tick()) { proof.add(rangeCase.verifyAndReport()); next(Phase.NEXT); }
          }
          case ORIENTATION -> {
            if (image("oriented-and-clipped", () -> true, frame -> {
              PortalSceneAssertions.landmarks(frame, scene);
              capturedState.put("clipping", clippingProof(frame));
            })) next(Phase.NEXT);
          }
          case OCCLUSION, GLASS, WATER -> material();
          case ENTITY -> entity();
          case PARALLAX_PARTICLES -> {
            if (parallax == null) parallax = new PortalViewParallaxCase(client, frames, scene, sourceLink, asyncParticles);
            if (parallax.tick()) { proof.addAll(parallax.proof()); next(Phase.NEXT); }
          }
          case RECURSION -> recursion();
          case REPEATING_FLOOR, REPEATING_VERTICAL -> {
            if (action == 0 && image("downward-recursion", () -> true, frame -> {
              if (fallingView != null) fallingView.checkCamera(frame);
              else if (spec().kind == Kind.REPEATING_VERTICAL) {
                check(Math.abs(frame.cameraPitch() - 90) < .001 && Math.abs(frame.cameraYaw() - 3.165) < .001,
                    "Expected the recorded vertical camera pose, got " + frame.cameraPitch() + "/" + frame.cameraYaw());
              }
              var inner = scene.imagePortal(scene.entrance());
              var region = PortalSceneAssertions.aperture(frame, inner, .05);
              var inside = PortalSceneAssertions.pixels(frame, region, pixel -> true, scene.entrance(), inner);
              check(inside.samples() >= 100, "The repeated floor entrance must be visible from above");
            })) {
              // Only the deepest blue portal produces cyan inside the repeated floor opening.
              if (fallingView == null)
                observeStability(FrameCapture.Material.CYAN, scene.entrance(), scene.imagePortal(scene.entrance()));
              action = 1;
            }
            if (action == 1) {
              if (fallingView == null) {
                if (checkedStability()) next(Phase.NEXT);
              } else if (fallingView.tick()) {
                proof.add(fallingView.report());
                fallingView.close();
                fallingView = null;
                longFall = false;
                next(Phase.NEXT);
              }
            }
          }
          case DISTANT -> {
            var eye = scene.exitPoint(client.player.getEyePosition());
            var virtual = ChunkPositions.containing(BlockPos.containing(eye));
            check(client.level.getChunkSource().getChunk(ChunkPositions.x(virtual), ChunkPositions.z(virtual), ChunkStatus.FULL, false) == null,
                "A distant virtual eye requested terrain behind the exit");
            next(Phase.NEXT);
          }
          case VISIBLE_ROW -> {
            if (image("all-open", this::rowRendered, this::checkRow)) next(Phase.NEXT);
          }
          case VIEW_BUDGET -> viewBudget();
        }
      }
      case NEXT -> {
        if (!frames.pause()) return false;
        if (parallax != null) { parallax.close(); parallax = null; }
        if (uploads != null) { uploads.close(); uploads = null; }
        passed.add((asyncParticles == null ? "portal_views" : asyncParticles.sceneId()) + "/" + spec().id);
        if (++index == cases.size()) {
          writeProof(); phase = Phase.DONE; return true;
        }
        action = 0; stableTicks = 0; actorId = -1; actorBounds = null; nested = null; baseline = null; obstacle = null;
        sentinel = null;
        materialRed = null; materialWhite = null; materialRestored = null; opaqueRed = null;
        sourceLink = null; capturedState = null;
        previewObservation = null;
        materialBefore.clear(); expectedMaterial.clear();
        next(Phase.SETUP);
      }
      default -> {}
    }
    return phase == Phase.DONE;
  }

  private PortalSystemFixture.Arrangement prepareRepeatingFloor(boolean vertical) {
    var base = fixture.prepare(Direction.UP, Direction.DOWN, 0, 2.2, 0);
    var center = base.entrance().center();
    var feet = base.feet().add(.06, 0, vertical ? .45 : .8);
    var aim = vertical ? new Vec3(feet.x, center.y, feet.z) : center.add(0, 0, .2);
    if (vertical) fixture.teleport(feet, 3.165f, 90);
    else fixture.teleport(feet, aim);
    return new PortalSystemFixture.Arrangement(base.entrance(), base.exit(), feet, aim, base.markers(), base.generation());
  }

  private void observeStability(FrameCapture.Material landmark, PortalEndpoint... surfaces) {
    stability = new PortalViewStability(spec().id, frames.directory(), landmark, surfaces);
    frames.setTerrainCheck(() -> stability::observe);
  }

  private boolean checkedStability() {
    if (!stability.sampled() || !frames.pause()) return false;
    frames.setTerrainCheck(null);
    proof.add(stability.verify());
    stability = null;
    frames.monitor(true);
    return true;
  }

  private PortalSystemFixture.Arrangement prepareSupportDepth() {
    // Keep the observer and foreground block out of the destination image.
    var arrangement = fixture.prepare(Direction.SOUTH, Direction.SOUTH, 0, .454);
    var portal = arrangement.entrance();
    var lower = BlockPos.containing(portal.center().subtract(portal.normal().scale(.5)).subtract(portal.up().scale(.5)));
    var wall = TestContent.concrete(DyeColor.MAGENTA).defaultBlockState();
    fixture.block(lower, wall);
    fixture.block(lower.above(), wall);
    fixture.block(foregroundBlock(portal), TestContent.concrete(DyeColor.CYAN).defaultBlockState());
    // Just below a Sodium camera rounding boundary, where the wall is drawn closer.
    var eye = portal.center().add(portal.normal().scale(.4539717))
        .add(portal.right().scale(-.37)).add(portal.up().scale(.62));
    var feet = new Vec3(eye.x, arrangement.feet().y, eye.z);
    var aim = eye.subtract(portal.normal()).add(portal.right().scale(.98)).subtract(portal.up().scale(.24));
    fixture.teleport(feet, aim);
    return new PortalSystemFixture.Arrangement(portal, arrangement.exit(), feet, aim,
        arrangement.markers(), arrangement.generation());
  }

  private static BlockPos foregroundBlock(PortalEndpoint portal) {
    return BlockPos.containing(portal.center().add(portal.normal().scale(1.5)).add(portal.up().scale(.5)));
  }

  private void supportDepth() {
    var portal = scene.entrance();
    var block = foregroundBlock(portal);
    var foreground = TestContent.concrete(DyeColor.CYAN).defaultBlockState();
    if (action == 0) {
      if (!image("wall-hidden", () -> true, frame -> {
        var aperture = PortalSceneAssertions.aperture(frame, portal, .05);
        IntPredicate wall = rgb -> FrameCapture.Material.MAGENTA.test(rgb)
            && (rgb >> 16 & 255) >= 85 && (rgb & 255) >= 85;
        var image = new FrameCapture.Region(0, 0, frame.width(), frame.height());
        check(frame.statistics(image, wall).matched() > 200, "The magenta support test wall is not visible");
        var pixels = PortalSceneAssertions.pixels(frame, aperture, wall, portal);
        proof.add(Map.of("case", spec().id, "supportPixels", pixels.matched(), "aperturePixels", pixels.samples()));
        check(pixels.samples() > 2_000 && pixels.fraction() < .001,
            "The coplanar support wall intruded into the aperture: " + pixels.matched() + "/" + pixels.samples());
      })) return;
      var position = portal.center().add(portal.normal().scale(2.5));
      var feet = new Vec3(position.x, scene.feet().y, position.z);
      var next = new PortalSystemFixture.Arrangement(portal, scene.exit(), feet, portal.center(),
          scene.markers(), scene.generation());
      setup = client.getSingleplayerServer().submit(() -> {
        fixture.teleport(next.feet(), next.aim());
        return next;
      });
      action = 1;
    }
    if (action == 1) {
      if (!setup.isDone()) return;
      scene = setup.join(); setup = null; action = 2;
    }
    if (image("foreground-preserved", () -> client.player.position().distanceTo(scene.feet()) < .12
        && client.level.getBlockState(block).equals(foreground)
        && client.levelRenderer.hasRenderedAllSections(), frame -> {
          var aperture = PortalSceneAssertions.aperture(frame, portal, .05);
          var pixels = PortalSceneAssertions.pixels(frame, aperture, FrameCapture.Material.CYAN, portal);
          check(pixels.fraction() > .2, "The portal drew through the real foreground block: " + pixels);
        })) next(Phase.NEXT);
  }

  private void material() {
    if (action >= 5) { transmission(); return; }
    if (action == 0) {
      obstacle = scene.materialBounds();
      if (!image("clear", () -> true, frame -> {
        PortalSceneAssertions.landmarks(frame, scene); baseline = frame;
        for (BlockPos position : PortalSystemFixture.materialPositions(obstacle))
          materialBefore.put(position.immutable(), client.level.getBlockState(position));
      })) return;
      material = switch (spec().kind) {
        case GLASS -> Blocks.GLASS.defaultBlockState();
        case WATER -> Blocks.WATER.defaultBlockState();
        default -> Blocks.QUARTZ_BLOCK.defaultBlockState();
      };
      materialBefore.keySet().forEach(position -> expectedMaterial.put(position, material));
      uploads = PortalTerrainUploadProbe.watchingSettledTerrain(obstacle);
      blocker = client.getSingleplayerServer().submit(() -> fixture.placeMaterial(material));
      action = 1;
    }
    if (action == 1) {
      if (!blocker.isDone()) return;
      obstacle = blocker.join(); blocker = null; action = 2;
    }
    if (action == 2) {
      if (!image("material", this::materialReady, frame -> {
        sameCamera(frame, baseline);
        if (spec().kind == Kind.OCCLUSION) {
          var red = PortalSceneAssertions.intersection(frame.project(scene.imageBounds(scene.markers().getFirst().bounds())).orElseThrow(),
              PortalSceneAssertions.aperture(frame, scene.entrance(), .05));
          var before = PortalSceneAssertions.pixels(baseline, red, FrameCapture.Material.RED, scene.entrance());
          var after = PortalSceneAssertions.pixels(frame, red, FrameCapture.Material.RED, scene.entrance());
          check(before.matched() >= 8 && after.matched() < before.matched() * .1,
              "A real opaque remote block failed to occlude its authored red landmark");
        } else materialRed = frame;
        var green = PortalSceneAssertions.intersection(frame.project(scene.imageBounds(scene.markers().get(1).bounds())).orElseThrow(),
            PortalSceneAssertions.aperture(frame, scene.entrance(), .05));
        PortalSceneAssertions.sprite(frame, green, FrameCapture.Material.GREEN, 8, scene.entrance());
        var changed = PortalSceneAssertions.intersection(frame.project(scene.imageBounds(obstacle)).orElseThrow(),
            PortalSceneAssertions.aperture(frame, scene.entrance(), .05));
        check(frame.difference(baseline, changed, 8).changedPixels() > 12,
            "The main portal image did not include its real remote material update");
      })) return;
      if (spec().kind != Kind.OCCLUSION) { changeMarker(DyeColor.WHITE, 5); return; }
      uploads.close();
      expectedMaterial.clear(); expectedMaterial.putAll(materialBefore);
      uploads = PortalTerrainUploadProbe.watchingSettledTerrain(obstacle);
      mutation = client.getSingleplayerServer().submit(() -> fixture.restoreMaterial());
      action = 3;
    }
    if (action == 3) {
      if (!mutation.isDone()) return;
      mutation.join(); mutation = null; action = 4;
    }
    if (action == 4 && image("restored", this::materialReady, frame -> PortalSceneAssertions.landmarks(frame, scene)))
      next(Phase.NEXT);
  }

  private void transmission() {
    switch (action) {
      case 5, 7, 11 -> {
        if (!mutation.isDone()) return;
        mutation.join(); mutation = null; action++;
      }
      case 6 -> {
        if (!image("marker-white", this::materialReady, frame -> {
          sameCamera(frame, materialRed); materialWhite = frame;
        })) return;
        changeMarker(DyeColor.RED, 7);
      }
      case 8 -> {
        if (!image("marker-restored", this::materialReady, frame -> {
          sameCamera(frame, materialRed); materialRestored = frame;
        })) return;
        uploads.close();
        material = Blocks.QUARTZ_BLOCK.defaultBlockState();
        materialBefore.keySet().forEach(position -> expectedMaterial.put(position, material));
        uploads = PortalTerrainUploadProbe.watchingSettledTerrain(obstacle);
        blocker = client.getSingleplayerServer().submit(() -> fixture.placeMaterial(material));
        action = 9;
      }
      case 9 -> {
        if (!blocker.isDone()) return;
        obstacle = blocker.join(); blocker = null; action = 10;
      }
      case 10 -> {
        if (!image("opaque-red", this::materialReady, frame -> {
          sameCamera(frame, materialRed); opaqueRed = frame;
        })) return;
        changeMarker(DyeColor.WHITE, 11);
      }
      case 12 -> {
        if (image("opaque-white", this::materialReady, this::assertTransmission)) next(Phase.NEXT);
      }
      default -> throw new IllegalStateException("Unknown transparent-material action " + action);
    }
  }

  private void changeMarker(DyeColor color, int nextAction) {
    uploads.close();
    var marker = scene.markers().getFirst().bounds();
    var position = BlockPos.containing(marker.getCenter());
    var state = TestContent.concrete(color).defaultBlockState();
    expectedMaterial.put(position, state);
    uploads = PortalTerrainUploadProbe.watchingSettledTerrain(marker);
    mutation = client.getSingleplayerServer().submit(() -> fixture.block(position, state));
    action = nextAction;
  }

  private void assertTransmission(FrameCapture.Frame opaqueWhite) {
    sameCamera(opaqueWhite, materialRed);
    var marker = markerInterior(opaqueWhite, 0);
    var control = markerInterior(opaqueWhite, 1);
    var signal = PortalSceneAssertions.difference(materialWhite, materialRed, marker, 8, scene.entrance());
    var repeated = PortalSceneAssertions.difference(materialWhite, materialRestored, marker, 8, scene.entrance());
    var animation = PortalSceneAssertions.difference(materialRestored, materialRed, marker, 8, scene.entrance());
    var materialControl = PortalSceneAssertions.difference(materialWhite, materialRed, control, 8, scene.entrance());
    var restoredControl = PortalSceneAssertions.difference(materialRestored, materialRed, control, 8, scene.entrance());
    var occluded = PortalSceneAssertions.difference(opaqueWhite, opaqueRed, marker, 8, scene.entrance());
    var opaqueControl = PortalSceneAssertions.difference(opaqueWhite, opaqueRed, control, 8, scene.entrance());
    double redControlChroma = chromaChange(materialRed, materialWhite, control, 0).meanChange();
    double restoredControlChroma = chromaChange(materialRestored, materialWhite, control, 0).meanChange();
    double opaqueControlChroma = chromaChange(opaqueRed, opaqueWhite, control, 0).meanChange();
    var redChroma = chromaChange(materialRed, materialWhite, marker, redControlChroma);
    var restoredChroma = chromaChange(materialRestored, materialWhite, marker, restoredControlChroma);
    var opaqueChroma = chromaChange(opaqueRed, opaqueWhite, marker, opaqueControlChroma);
    double contrast = Math.min(redChroma.meanChange(), restoredChroma.meanChange());
    double redRestorationDrift = Math.abs(chromaChange(materialRed, materialRestored, marker,
        redControlChroma - restoredControlChroma).meanChange());
    double controlDrift = Math.max(Math.abs(redControlChroma - restoredControlChroma),
        Math.max(Math.abs(opaqueControlChroma), Math.max(Math.abs(redControlChroma), Math.abs(restoredControlChroma))));
    var details = new LinkedHashMap<String, Object>();
    details.putAll(Map.of("markerRegion", marker, "controlRegion", control,
        "redToWhite", signal, "restoredRedToWhite", repeated, "redRestoration", animation,
        "materialControl", materialControl, "restoredControl", restoredControl,
        "opaqueRedToWhite", occluded, "opaqueControl", opaqueControl,
        "frames", Map.of("materialRed", materialRed.id(), "materialWhite", materialWhite.id(),
            "materialRestored", materialRestored.id(), "opaqueRed", opaqueRed.id(), "opaqueWhite", opaqueWhite.id())));
    details.put("redNeutralChroma", Map.of("redToWhite", redChroma,
        "restoredRedToWhite", restoredChroma, "opaqueRedToWhite", opaqueChroma,
        "redRestorationDrift", redRestorationDrift, "controlDrift", controlDrift,
        "redControl", redControlChroma, "restoredControl", restoredControlChroma,
        "opaqueControl", opaqueControlChroma));
    transmissions.put(spec().id, details);
    check(signal.changedPixels() >= 12 && repeated.changedPixels() >= 12
        && Math.min(signal.changedFraction(), repeated.changedFraction()) > .08
        && redChroma.increasedPixels() >= 12 && restoredChroma.increasedPixels() >= 12
        && Math.min(redChroma.increasedFraction(), restoredChroma.increasedFraction()) > .08
        && contrast > redRestorationDrift && contrast > Math.max(3, controlDrift * 3 + 1),
        "The object behind " + spec().id + " has no repeatable contribution beyond material animation/control noise: " + details);
    check(Math.abs(opaqueChroma.meanChange()) <= Math.max(2, contrast * .15)
        && occluded.meanChannelDifference() <= Math.max(2,
            Math.min(signal.meanChannelDifference(), repeated.meanChannelDifference()) * .15),
        "The same hidden-object mutation leaked through the native opaque control: " + details);
  }

  private ChromaChange chromaChange(FrameCapture.Frame current, FrameCapture.Frame before,
                                    FrameCapture.Region region, double controlChange) {
    var mask = PortalSceneAssertions.coreMask(current, region, scene.entrance());
    double sum = 0;
    int samples = 0, increased = 0;
    for (int y = region.y(); y < region.y() + region.height(); y++) {
      for (int x = region.x(); x < region.x() + region.width(); x++) {
        if (!mask[(y - region.y()) * region.width() + x - region.x()]) continue;
        double change = redNeutralChroma(current.pixel(x, y)) - redNeutralChroma(before.pixel(x, y)) - controlChange;
        sum += change;
        if (change > 3) increased++;
        samples++;
      }
    }
    check(samples > 0, "The transparent-material chromatic observation misses the portal clear core: " + region);
    return new ChromaChange(sum / samples, increased, samples);
  }

  private static double redNeutralChroma(int pixel) {
    int red = pixel >> 16 & 255, green = pixel >> 8 & 255;
    return 255.0 * (red - green) / Math.max(1, red + green);
  }

  private FrameCapture.Region markerInterior(FrameCapture.Frame frame, int index) {
    var bounds = scene.markers().get(index).bounds().deflate(.15);
    var projected = frame.project(scene.imageBounds(bounds)).orElseThrow(() ->
        new AssertionError("The transparent-material control marker projects outside the main window"));
    return PortalSceneAssertions.intersection(projected, PortalSceneAssertions.aperture(frame, scene.entrance(), .05));
  }

  private boolean materialReady() {
    return uploads.complete(sourceLink) && client.levelRenderer.hasRenderedAllSections()
        && PortalViewTerrainReadiness.complete(sourceLink)
        && expectedMaterial.entrySet().stream().allMatch(entry -> client.level.getBlockState(entry.getKey()).equals(entry.getValue()));
  }

  private void entity() {
    if (action == 0) {
      if (!image("empty", () -> true, frame -> baseline = frame)) return;
      spawn = client.getSingleplayerServer().submit(() -> fixture.spawnSliceItem(.4)); action = 1;
    }
    if (action == 1) {
      if (!spawn.isDone()) return;
      actorId = spawn.join(); spawn = null;
      actorExpected = scene.exit().center().add(scene.exit().normal().scale(.4)).add(0, -.125, 0);
      action = 2;
    }
    if (action == 2) {
      if (!image("front", this::actorReady, frame -> {
        var region = actorRegion(frame);
        PortalSceneAssertions.sprite(frame, region, FrameCapture.Material.CYAN, 8, scene.entrance());
        check(frame.difference(baseline, region, 20).changedPixels() > 12,
            "The newly tracked actor is absent from the real portal image");
      })) return;
      actorMove = client.getSingleplayerServer().submit(() -> fixture.moveSliceItem(actorId, 0)); action = 3;
    }
    if (action == 3) {
      if (!actorMove.isDone()) return;
      actorExpected = actorMove.join(); actorMove = null; action = 4;
    }
    if (action == 4) {
      if (!image("straddling", this::actorReady, frame -> {
        var region = actorRegion(frame);
        PortalSceneAssertions.sprite(frame, region, FrameCapture.Material.CYAN, 5, scene.entrance());
      })) return;
      actorMove = client.getSingleplayerServer().submit(() -> fixture.moveSliceItem(actorId, -2)); action = 5;
    }
    if (action == 5) {
      if (!actorMove.isDone()) return;
      actorExpected = actorMove.join(); actorMove = null; action = 6;
    }
    if (action == 6 && image("behind-plane", this::actorReady, frame -> {
      var region = actorRegion(frame);
      check(PortalSceneAssertions.pixels(frame, region, FrameCapture.Material.CYAN, scene.entrance()).matched() <= 2,
          "An entity behind the destination clip plane leaked into the portal aperture");
      PortalSceneAssertions.landmarks(frame, scene);
    })) next(Phase.NEXT);
  }

  private boolean actorReady() {
    Entity actor = client.level.getEntity(actorId);
    if (actor == null || actor.position().distanceTo(actorExpected) > .08) return false;
    // The ground model and maximum item bob extend above the collision box.
    actorBounds = actor.getBoundingBox().inflate(.2).expandTowards(0, 1.0 / 16, 0);
    return true;
  }

  private FrameCapture.Region actorRegion(FrameCapture.Frame frame) {
    return PortalSceneAssertions.intersection(frame.project(scene.imageBounds(actorBounds)).orElseThrow(),
        PortalSceneAssertions.aperture(frame, scene.entrance(), .05));
  }

  private void recursion() {
    if (action == 0) {
      if (!image("single-level", () -> true, frame -> PortalSceneAssertions.landmarks(frame, scene))) return;
      mutationFrame = frames.submittedFrames();
      nestedSetup = client.getSingleplayerServer().submit(() -> fixture.recursivePair(scene, 32)); action = 1;
    }
    if (action == 1) {
      if (!nestedSetup.isDone()) return;
      nested = nestedSetup.join(); nestedSetup = null; action = 2;
    }
    if (action == 2 && image("second-level", () -> frames.submittedFrames() >= mutationFrame + 2
        && client.levelRenderer.hasRenderedAllSections()
        && PortalSystemFixture.markerLightingReady(client.level, nested.arrangement())
        && PortalTopology.links(client.level).stream().anyMatch(link -> link.gun().equals(nested.gun())
            && link.generation() == nested.arrangement().generation() && PortalSceneManager.hasRenderedView(link)
            && PortalOpeningReadiness.fullyOpen(link) && PortalViewTerrainReadiness.complete(link)), frame -> {
      var aperture = PortalSceneAssertions.aperture(frame, scene.entrance(), .05);
      for (var marker : nested.arrangement().markers()) {
        AABB twiceMapped = scene.imageBounds(nested.arrangement().imageBounds(marker.bounds()));
        var region = PortalSceneAssertions.intersection(frame.project(twiceMapped).orElseThrow(), aperture);
        PortalSceneAssertions.sprite(frame, region, marker.material(), 5, scene.entrance(),
            scene.imagePortal(nested.arrangement().entrance()));
      }
    })) {
      observeStability(FrameCapture.Material.GREEN, scene.entrance(), scene.imagePortal(nested.arrangement().entrance()));
      action = 3;
    }
    if (action == 3 && checkedStability()) {
      nestedSetup = client.getSingleplayerServer().submit(() -> fixture.recursivePair(nested.arrangement(), 48));
      action = 4;
    }
    if (action == 4 && nestedSetup.isDone()) {
      boundary = nestedSetup.join();
      nestedSetup = null;
      mutationFrame = client.level.getGameTime();
      action = 5;
    }
    if (action == 5 && image("recursion-boundary", () -> client.level.getGameTime() > mutationFrame + 25
        && PortalTopology.links(client.level).stream().anyMatch(link -> link.gun().equals(boundary.gun())),
        frame -> {
          staticChroma = boundaryChroma(frame, false);
          check(staticChroma < -8, "Missing blue unlinked surface at the recursion boundary: " + staticChroma);
        })) {
      var last = EntityPortalState.of(client.player).lastCrossing();
      previousCrossingId = last == null ? -1 : last.eventId();
      frames.setTerrainCheck(() -> frame -> {
        if (frame.cameraPosition().distanceToSqr(scene.exit().center())
            < frame.cameraPosition().distanceToSqr(scene.entrance().center()))
          crossingChroma.put(frame.id(), boundaryChroma(frame, true));
      });
      input.forward(true);
      action = 6;
    }
    if (action == 6) {
      var last = EntityPortalState.of(client.player).lastCrossing();
      if (last == null || last.eventId() == previousCrossingId) return;
      check(last.link().equals(sourceLink), "Camera crossed a different portal");
      input.stop();
      mutationFrame = client.level.getGameTime();
      action = 7;
    }
    if (action == 7 && client.level.getGameTime() > mutationFrame + 30 && !crossingChroma.isEmpty()
        && crossingChroma.lastEntry().getValue() > 8 && frames.pause()) {
      double open = crossingChroma.lastEntry().getValue();
      double span = open - staticChroma;
      check(crossingChroma.values().stream().anyMatch(value -> value > staticChroma + .2 * span && value < open - .2 * span),
          "The last portal jumped from blue static to its green destination without an intermediate frame: "
              + staticChroma + " -> " + crossingChroma);
      frames.setTerrainCheck(null);
      proof.add(Map.of("case", spec().id, "boundaryGreenMinusBlue", staticChroma,
          "afterCrossingGreenMinusBlue", List.copyOf(crossingChroma.values())));
      next(Phase.NEXT);
    }
  }

  private double boundaryChroma(FrameCapture.Frame frame, boolean crossed) {
    var last = boundary.arrangement();
    var green = last.markers().stream().filter(marker -> marker.material() == FrameCapture.Material.GREEN)
        .findFirst().orElseThrow();
    var bounds = nested.arrangement().imageBounds(last.imageBounds(green.bounds().deflate(.35)));
    var region = frame.project(crossed ? bounds : scene.imageBounds(bounds)).orElseThrow();
    long sum = 0;
    for (int y = region.y(); y < region.y() + region.height(); y++)
      for (int x = region.x(); x < region.x() + region.width(); x++) {
        int pixel = frame.pixel(x, y);
        sum += ((pixel >> 8) & 255) - (pixel & 255);
      }
    return (double) sum / region.area();
  }

  private List<PortalLink> visibleRow() {
    return PortalTopology.links(client.level).stream()
        .filter(link -> link.entrance().endpoint().center().distanceToSqr(scene.entrance().center()) < 49)
        .toList();
  }

  private boolean rowRendered() {
    var row = visibleRow();
    if (row.size() != 9) return false;
    check(row.stream().map(link -> PortalViewLimits.frontColumn(link.exit().endpoint())).distinct().count() == 9,
        "Expected nine different exit columns");
    return row.stream().allMatch(link -> PortalOpeningReadiness.fullyOpen(link)
        && PortalViewTerrainReadiness.complete(link) && PortalSceneManager.portalImage(link.entrance().endpoint()) != null);
  }

  private void checkRow(FrameCapture.Frame frame) {
    var row = visibleRow();
    check(row.size() == 9, "The portal row changed before capture");
    for (var link : row) {
      var entrance = link.entrance().endpoint();
      int index = (int) Math.round((entrance.center().x - scene.entrance().center().x) / 1.5);
      var color = index % 2 == 0 ? FrameCapture.Material.GREEN : FrameCapture.Material.RED;
      var aperture = PortalSceneAssertions.aperture(frame, entrance, .05);
      PortalSceneAssertions.sprite(frame, aperture, color, 8, entrance);
    }
  }

  private boolean viewRangeLoaded() {
    var position = scene.viewRangeProbe(client.options.getEffectiveRenderDistance());
    var chunk = client.level.getChunkSource().getChunk(position.getX() >> 4, position.getZ() >> 4, ChunkStatus.FULL, false);
    return chunk != null && chunk.getBlockState(position).is(Blocks.GOLD_BLOCK);
  }

  private void viewBudget() {
    int radius = client.options.getEffectiveRenderDistance();
    if (action == 0) {
      var eye = MinecraftRenderAccess.camera(client).position();
      check(eye.distanceTo(scene.entrance().center()) > 4, "The visible view must be outside arrival prefetch range");
      var hidden = PortalTopology.links(client.level).stream()
          .filter(link -> !link.gun().equals(fixture.gunId()) && eye.distanceTo(link.entrance().endpoint().center()) < 4).toList();
      check(hidden.size() == 4, "Four nearby hidden views must compete for the loading budget");
      var destination = ChunkPositions.containing(BlockPos.containing(scene.exit().center()));
      var primary = client.player.chunkPosition();
      check(Math.max(Math.abs(ChunkPositions.x(destination) - ChunkPositions.x(primary)), Math.abs(ChunkPositions.z(destination) - ChunkPositions.z(primary))) > radius * 2,
          "The observed destination overlaps the native primary view");
      for (var link : hidden) {
        check(link.entrance().endpoint().center().subtract(eye).dot(scene.entrance().normal()) > 0,
            "A competing entrance must remain behind the actual camera");
        var other = ChunkPositions.containing(BlockPos.containing(link.exit().endpoint().center()));
        check(Math.max(Math.abs(ChunkPositions.x(destination) - ChunkPositions.x(other)), Math.abs(ChunkPositions.z(destination) - ChunkPositions.z(other))) > radius * 2,
            "A competing view must not load the observed destination");
      }
      if (previewObservation == null) {
        var server = client.getSingleplayerServer();
        var owner = client.player.getUUID();
        var probe = scene.viewRangeProbe(radius);
        previewObservation = server.submit(() -> {
          var player = server.getPlayerList().getPlayer(owner);
          firstServerCrossing = EntityPortalState.of(player).crossingSequence();
          var outer = BlockPos.containing(scene.exit().center().add(scene.exit().normal().scale(
              (PortalViewLimits.preview(radius) + 3) * 16.0)));
          return !PlayerPortalVisibility.of(player).contains(outer.getX() >> 4, outer.getZ() >> 4)
              && PlayerPortalVisibility.of(player).contains(probe.getX() >> 4, probe.getZ() >> 4)
              && !player.getChunkTrackingView().contains(probe.getX() >> 4, probe.getZ() >> 4);
        });
      }
      if (!previewObservation.isDone()) return;
      check(previewObservation.join(), "The server must observe the far target chunk exclusively through the visible portal");
    }
    var departure = ChunkPositions.containing(BlockPos.containing(scene.entrance().center()));
    int probeX = ChunkPositions.x(departure) + Math.min(radius - 1, 11);
    if (action == 0) {
      if (!image("preview-loaded", this::viewRangeLoaded, frame -> PortalSceneAssertions.landmarks(frame, scene))) return;
      retainedColumn = client.level.getChunkSource().getChunk(probeX, ChunkPositions.z(departure), ChunkStatus.FULL, false);
      check(retainedColumn != null, "The departure landmark must be loaded before the first crossing");
      var last = EntityPortalState.of(client.player).lastCrossing();
      previousCrossingId = last == null ? -1 : last.eventId();
      frames.setTerrainCheck(() -> this::checkTraversalFrame);
      input.forward(true);
      action = 1;
    }
    if (action == 1) {
      check(client.level.getChunkSource().getChunk(probeX, ChunkPositions.z(departure), ChunkStatus.FULL, false) == retainedColumn,
          "Traversal unloaded the departure landmark");
      var last = EntityPortalState.of(client.player).lastCrossing();
      if (last == null || last.eventId() == previousCrossingId) return;
      check(last.link().equals(sourceLink), "Traversal crossed the wrong portal");
      input.stop();
      action = 2;
      age = 0;
    }
    var destination = ChunkPositions.containing(BlockPos.containing(scene.exit().center()));
    if (!nativeViewRestored && !verifyArrival(destination, radius)) return;
    if (client.level.getChunkSource().getChunk(ChunkPositions.x(destination) + Math.max(1, radius - 1),
        ChunkPositions.z(destination), ChunkStatus.FULL, false) == null) return;
    if (probeX - ChunkPositions.x(departure) > PortalViewLimits.preview(radius) + 1
        && client.level.getChunkSource().getChunk(probeX, ChunkPositions.z(departure), ChunkStatus.FULL, false) != null) return;
    frames.setTerrainCheck(null);
    check(departureFrames > 0 && destinationFrames > 0, "No terrain samples on both sides of the portal crossing");
    proof.add(Map.of("case", spec().id, "sourceFramesWithLandmarks", departureFrames,
        "destinationFramesWithLandmarks", destinationFrames));
    next(Phase.NEXT);
  }

  private void checkTraversalFrame(FrameCapture.Frame frame) {
    var eye = frame.cameraPosition();
    boolean destination = eye.distanceToSqr(scene.exit().center()) < eye.distanceToSqr(scene.entrance().center());
    if (destination && eye.subtract(scene.exit().center()).dot(scene.exit().normal()) > 2) return;
    int visible = 0;
    for (var marker : scene.markers()) {
      var bounds = destination ? marker.bounds() : scene.imageBounds(marker.bounds());
      var area = frame.project(bounds);
      if (area.isEmpty()) continue;
      if (frame.statistics(area.get(), marker.material()).matched() >= 3) visible++;
    }
    check(visible >= 2, "Near exit terrain disappeared in presented frame " + frame.id()
        + ", physical camera " + eye + ", destination=" + destination + ", visible markers=" + visible);
    if (destination) destinationFrames++;
    else departureFrames++;
  }

  private boolean verifyArrival(ChunkPos destination, int radius) {
    if (arrivalObservation == null) {
      var server = client.getSingleplayerServer();
      var owner = client.player.getUUID();
      arrivalObservation = server.submit(() -> {
        var player = server.getPlayerList().getPlayer(owner);
        if (!(player.getChunkTrackingView() instanceof ChunkTrackingView.Positioned view)
            || Math.abs(ChunkPositions.x(view.center()) - ChunkPositions.x(destination)) > 2
            || Math.abs(ChunkPositions.z(view.center()) - ChunkPositions.z(destination)) > 2) return null;
        if (EntityPortalState.of(player).crossingSequence() <= firstServerCrossing) return null;
        long tick = player.level().getGameTime();
        long far = ChunkPositions.pack(ChunkPositions.x(destination) + radius - 1, ChunkPositions.z(destination));
        var sender = (ChunkDeliveryAccess) player.connection.chunkSender;
        return new ArrivalSample(tick, view.viewDistance(), PlayerPortalVisibility.of(player).delayingLoading(tick),
            player.level().getChunkSource().getChunkNow(ChunkPos.getX(far), ChunkPos.getZ(far)) != null,
            sender.portalix$delivered(player.level(), far));
      });
    }
    if (!arrivalObservation.isDone()) return false;
    var sample = arrivalObservation.join();
    arrivalObservation = null;
    if (sample == null) return false;
    if (sample.delayed) {
      if (firstDelayedTick < 0) firstDelayedTick = sample.tick;
      check(sample.distance == PortalViewLimits.preview(radius), "Native tracking expanded during the hold");
      if (radius >= 16) {
        check(!sample.loadedFar, "The server loaded a cold outer column during the hold");
        check(!sample.deliveredFar, "A cold outer column arrived during the hold");
      }
      return false;
    }
    if (sample.distance != radius) return false;
    check(firstDelayedTick >= 0 && sample.tick - firstDelayedTick >= PortalViewTransition.LOAD_DELAY_TICKS - 5,
        "The crossing did not start the loading delay");
    proof.add(Map.of("case", spec().id, "observedHoldTicks", sample.tick - firstDelayedTick,
        "nativeDistanceAfterHold", sample.distance));
    nativeViewRestored = true;
    return true;
  }

  private boolean image(String suffix, BooleanSupplier condition, Consumer<FrameCapture.Frame> assertion) {
    if (capture == null && (spec().kind == Kind.GLASS || spec().kind == Kind.WATER)
        && !settledMaterial(condition)) return false;
    return captureImage(suffix, () -> condition.getAsBoolean() && PortalViewTerrainReadiness.complete(sourceLink), assertion);
  }

  private boolean captureImage(String suffix, BooleanSupplier condition, Consumer<FrameCapture.Frame> assertion) {
    if (capture == null) {
      settlingAnchor = null;
      capture = frames.reservedCheckpoint(name(suffix), () -> {
        if (!GuiAccess.hidden(client) || !RegressionGraphics.renderedHudHidden(client)) return false;
        if (sentinel != null && !sentinel.ready(client.level)) return false;
        if (!condition.getAsBoolean()) return false;
        capturedPlayer = client.player.position(); capturedState = clientState(); return true;
      });
      return false;
    }
    if (!capture.isDone()) return false;
    var frame = capture.join(); capture = null;
    capturedState.put("frame", frame.metadata());
    PortalSceneAssertions.projection(frame);
    check(capturedPlayer.distanceTo(scene.feet()) < .12, "A stationary portal-view fixture moved its observer");
    assertion.accept(frame);
    var entry = new LinkedHashMap<String, Object>(frame.metadata());
    entry.put("case", spec().id); entry.put("checkpoint", name(suffix));
    entry.put("entrance", scene.entrance().toString()); entry.put("exit", scene.exit().toString());
    entry.put("generation", scene.generation());
    entry.put("hudHidden", capturedState.get("hudHidden"));
    entry.put("renderedHudHidden", capturedState.get("renderedHudHidden"));
    if (capturedState.containsKey("clipping")) {
      entry.put("clipping", capturedState.get("clipping"));
      entry.put("sentinelBlocks", capturedState.get("sentinelBlocks"));
      entry.put("sentinelLighting", capturedState.get("sentinelLighting"));
    }
    entry.put("portalTerrain", capturedState.get("portalTerrain")); entry.put("markerBlocks", capturedState.get("markers"));
    if (capturedState.containsKey("materialBlocks")) {
      entry.put("materialBlocks", capturedState.get("materialBlocks"));
      entry.put("terrainUploads", capturedState.get("terrainUploads"));
    }
    if (actorBounds != null) entry.put("actorBounds", actorBounds.toString());
    proof.add(entry);
    return true;
  }

  private boolean settledMaterial(BooleanSupplier ready) {
    if (!ready.getAsBoolean()) {
      settlingAnchor = null;
      return false;
    }
    if (settlingSample == null) {
      if (FrameCapture.canCapture()) settlingSample = FrameCapture.captureSample(client);
      return false;
    }
    if (!settlingSample.isDone()) return false;
    var sample = settlingSample.join();
    settlingSample = null;
    if (settlingAnchor == null) {
      settlingAnchor = sample;
      return false;
    }
    sameCamera(sample, settlingAnchor);
    // Shader history, exposure and translucent reflections may still change after the meshes finish.
    for (int marker = 0; marker < 2; marker++) {
      var change = chromaChange(sample, settlingAnchor, markerInterior(sample, marker), 0);
      if (Math.abs(change.meanChange()) > 1) {
        settlingAnchor = sample;
        return false;
      }
    }
    return sample.playerTick() - settlingAnchor.playerTick() >= 3;
  }

  private Map<String, Object> clientState() {
    var state = new LinkedHashMap<String, Object>();
    state.put("player", client.player.position().toString());
    state.put("camera", MinecraftRenderAccess.camera(client).position().toString());
    state.put("hudHidden", GuiAccess.hidden(client));
    state.put("renderedHudHidden", RegressionGraphics.renderedHudHidden(client));
    state.put("velocity", client.player.getDeltaMovement().toString());
    state.put("flying", client.player.getAbilities().flying);
    state.put("nativeButtons", Map.of("forward", client.options.keyUp.isDown(), "backward", client.options.keyDown.isDown(),
        "left", client.options.keyLeft.isDown(), "right", client.options.keyRight.isDown(),
        "jump", client.options.keyJump.isDown(), "sneak", client.options.keyShift.isDown()));
    state.put("mainTerrainReady", client.levelRenderer.hasRenderedAllSections());
    if (scene != null) {
      state.put("entrance", scene.entrance().toString()); state.put("exit", scene.exit().toString());
      state.put("generation", scene.generation());
      state.put("authoredPlayer", scene.feet().toString());
      state.put("observerPositionError", client.player.position().subtract(scene.feet()).toString());
      state.put("markers", scene.markers().stream().map(marker -> {
        var position = BlockPos.containing(marker.bounds().getCenter());
        return Map.of("material", marker.material().name(), "position", position.toString(),
            "bounds", marker.bounds().toString(), "state", client.level.getBlockState(position).toString());
      }).toList());
    }
    if (sourceLink != null) state.put("portalTerrain", PortalViewTerrainReadiness.diagnostics(sourceLink, scene.markers()));
    if (scene != null && spec().kind == Kind.VIEW_BUDGET) {
      var probe = scene.viewRangeProbe(client.options.getEffectiveRenderDistance());
      state.put("viewRangeProbe", Map.of("position", probe.toString(), "loaded", viewRangeLoaded()));
    }
    if (sentinel != null) {
      state.put("sentinelBlocks", sentinel.blocks().stream().map(position ->
          Map.of("position", position.toString(), "state", client.level.getBlockState(position).toString())).toList());
      state.put("sentinelLighting", sentinel.lightingState(client.level));
    }
    if (obstacle != null) {
      state.put("materialBounds", obstacle.toString());
      state.put("materialBlocks", expectedMaterial.entrySet().stream().map(entry -> Map.of(
          "position", entry.getKey().toString(), "expected", entry.getValue().toString(),
          "actual", client.level.getBlockState(entry.getKey()).toString())).toList());
      if (uploads != null) state.put("terrainUploads", uploads.diagnostics());
    }
    return state;
  }

  private void failureDiagnostics(Throwable failure) {
    if (diagnostics != null) return;
    var state = new LinkedHashMap<String, Object>();
    state.put("failure", failure.toString()); state.put("case", spec().id);
    if (!transmissions.isEmpty()) state.put("transmissions", transmissions);
    state.put("phase", phase.name()); state.put("action", action);
    if (rangeCase != null) state.put("range", rangeCase.state());
    if (capturedState != null) state.put("beforeBlit", capturedState);
    state.put("currentClient", clientState());
    diagnostics = client.getSingleplayerServer().submit(() -> {
      if (fixture != null) state.put("server", fixture.diagnostics());
      try {
        Files.createDirectories(frames.directory());
        Files.writeString(frames.directory().resolve("portal-views-failure.json"),
            new GsonBuilder().setPrettyPrinting().create().toJson(state));
      } catch (IOException writeFailure) { throw new UncheckedIOException(writeFailure); }
    });
  }

  private static void sameCamera(FrameCapture.Frame current, FrameCapture.Frame previous) {
    check(current.cameraPosition().distanceTo(previous.cameraPosition()) < .002
        && Math.abs(current.cameraPitch() - previous.cameraPitch()) < .05
        && Math.abs(current.cameraYaw() - previous.cameraYaw()) < .05, "Remote material comparison changed the actual camera");
  }

  private Map<String, Object> clippingProof(FrameCapture.Frame frame) {
    Vec3 virtualEye = scene.exitPoint(frame.cameraPosition());
    Vec3 normal = scene.exit().normal();
    double eyeDepth = virtualEye.subtract(scene.exit().center()).dot(normal);
    double minimumDepth = Double.POSITIVE_INFINITY, maximumDepth = Double.NEGATIVE_INFINITY;
    AABB bounds = sentinel.bounds();
    for (int corner = 0; corner < 8; corner++) {
      Vec3 point = new Vec3((corner & 1) == 0 ? bounds.minX : bounds.maxX,
          (corner & 2) == 0 ? bounds.minY : bounds.maxY, (corner & 4) == 0 ? bounds.minZ : bounds.maxZ);
      double depth = point.subtract(scene.exit().center()).dot(normal);
      minimumDepth = Math.min(minimumDepth, depth); maximumDepth = Math.max(maximumDepth, depth);
    }
    check(eyeDepth + PortalAperture.PLANE_EPSILON < minimumDepth && maximumDepth < -PortalAperture.PLANE_EPSILON,
        "The clipping sentinel is not wholly between the virtual camera and exit plane: " + eyeDepth
            + " / " + minimumDepth + ".." + maximumDepth);
    var projected = frame.project(scene.imageBounds(bounds)).orElseThrow(
        () -> new AssertionError("The actual clipping sentinel is behind the observing camera"));
    var core = PortalSceneAssertions.aperture(frame, scene.entrance(), .2);
    check(PortalSceneAssertions.intersection(projected, core).equals(core),
        "The real clipping sentinel does not cover the observed portal core without clipping");
    // The antialiased red/blue marker edge can also match the broad magenta signature.
    var sentinelColor = FrameCapture.Material.MAGENTA
        .and(FrameCapture.Material.RED.or(FrameCapture.Material.BLUE).negate());
    var pixels = PortalSceneAssertions.pixels(frame, core, sentinelColor, scene.entrance());
    check(pixels.fraction() <= .005, "The exit clip plane leaked native magenta blocks into the world image: " + pixels);
    return Map.of("virtualEye", virtualEye, "eyeDepth", eyeDepth, "sentinelBounds", bounds,
        "minimumDepth", minimumDepth, "maximumDepth", maximumDepth, "projectedRegion", projected,
        "apertureRegion", core, "clearCoreSamples", pixels.samples(), "magentaPixels", pixels.matched(),
        "maximumMagentaFraction", .005);
  }

  private void writeProof() {
    try {
      Files.writeString(frames.directory().resolve("portal-views-proof.json"), new GsonBuilder().setPrettyPrinting()
          .create().toJson(Map.of("cases", passed, "skipped", skipped, "frames", proof, "transmissions", transmissions)));
    } catch (IOException failure) { throw new UncheckedIOException(failure); }
  }

  @Override public CompletableFuture<Void> cleanup() {
    frames.setTerrainCheck(null);
    if (fallingView != null) fallingView.close();
    input.stop(); client.options.fov().set(previousFov); client.options.setCameraType(previousPerspective);
    if (GuiAccess.hidden(client) != previousHidden) RegressionGraphics.toggleHud(client);
    if (parallax != null) parallax.close();
    if (uploads != null) uploads.close();
    CompletableFuture<Void> pending = CompletableFuture.allOf(Stream.of(setup, blocker, mutation, spawn, actorMove, nestedSetup, diagnostics, settlingSample, previewObservation, arrivalObservation)
        .filter(Objects::nonNull).toArray(CompletableFuture<?>[]::new));
    var server = client.getSingleplayerServer();
    return pending.handle((ignored, failure) -> null).thenCompose(ignored -> server.submit(() -> {
      if (server.tickRateManager().tickrate() != previousTickRate) server.tickRateManager().setTickRate(previousTickRate);
      if (fixture != null) fixture.close();
    }));
  }

  private Case spec() { return cases.get(index); }
  private String name(String suffix) { return "view-" + spec().id + "-" + suffix; }
  private void next(Phase value) { input.stop(); phase = value; age = 0; }
  private static Case orientation(String id, Direction entry, Direction exit, float roll) {
    return new Case(id, Kind.ORIENTATION, entry, exit, roll);
  }
  private static Case effect(String id, Kind kind) {
    return new Case(id, kind, Direction.SOUTH, Direction.SOUTH, 0);
  }
}
