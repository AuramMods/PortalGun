package dev.portalix.client.portal.scene;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.portalix.api.PortalEndpoint;
import dev.portalix.client.ClientNetworking;
import dev.portalix.client.PortalixClient;
import dev.portalix.client.compat.PortalTerrainBackend;
import dev.portalix.client.compat.iris.IrisPortalScene;
import dev.portalix.client.compat.iris.IrisShaders;
import dev.portalix.client.compat.minecraft.MinecraftRenderAccess;
import dev.portalix.client.compat.minecraft.MinecraftSceneRenderer;
import dev.portalix.client.compat.minecraft.VanillaSceneTerrain;
import dev.portalix.client.config.PortalixClientSettings;
import dev.portalix.client.portal.PortalMousePicking;
import dev.portalix.client.portal.camera.PortalCameraController;
import dev.portalix.client.portal.clip.PortalTerrainWindow;
import dev.portalix.client.portal.entity.PortalEntityScenes;
import dev.portalix.client.portal.render.PortalSurfaceRenderer;
import dev.portalix.client.portal.terrain.PortalFrameTerrainBudget;
import dev.portalix.client.portal.terrain.PortalOcclusionOpenings;
import dev.portalix.client.portal.terrain.PortalViewIndicesAccess;
import dev.portalix.network.portal.PortalCameraViewDemandPayload;
import dev.portalix.network.portal.PortalRecursiveViewDemandPayload;
import dev.portalix.network.portal.PortalViewDemandPayload;
import dev.portalix.portal.PortalLink;
import dev.portalix.portal.PortalLinkId;
import dev.portalix.portal.PortalRoutes;
import dev.portalix.portal.PortalTopology;
import dev.portalix.portal.PortalViewLimits;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Predicate;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MappableRingBuffer;
import net.minecraft.client.renderer.PostPass;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Quaternionfc;
import org.joml.Vector4f;

@SuppressWarnings("try")
public final class PortalSceneManager {
  private static final int INITIAL_VIEW_CAPACITY = 2;
  private static final int IDLE_VIEW_CAPACITY = 4;
  private static final ArrayDeque<PortalRenderScene> PREPARED_SCENES = new ArrayDeque<>();
  private static final Map<List<PortalLink>, PortalRenderScene> SCENES = new HashMap<>();
  private static final PortalParticleViews PARTICLE_VIEWS = new PortalParticleViews();
  private static final PortalSurfaceTransitions SURFACE_TRANSITIONS = new PortalSurfaceTransitions();
  private static final List<PortalRenderScene> RENDER_ORDER = new ArrayList<>();
  private static final List<PortalRenderScene> IDLE_SCENES = new ArrayList<>();
  private static List<PortalScenePlanner.View> plannedViews = List.of();
  private static ClientLevel level;
  private static volatile ConcurrentLinkedQueue<SectionRenderDispatcher.RenderSection> terrainUpdates;
  private static volatile ConcurrentLinkedQueue<CompiledSectionMesh> terrainReleases;
  private static PortalRenderScene activeScene;
  private static Camera primaryCamera;
  private static final TerrainWorkCameras NO_TERRAIN_WORK_CAMERAS = new TerrainWorkCameras(new Vec3[0]);
  private static volatile TerrainWorkCameras terrainWorkCameras = NO_TERRAIN_WORK_CAMERAS;
  private static final Matrix4f renderProjection = new Matrix4f();

  private record ViewDemand(List<PortalLink> frame, List<List<PortalLink>> routes,
      int detachedDistance, List<PortalLink> waitingPath) {
    boolean matches(ViewDemand other) {
      return other != null && frame.equals(other.frame)
          && detachedDistance == other.detachedDistance && waitingPath.equals(other.waitingPath)
          && routes.size() == other.routes.size() && routes.containsAll(other.routes);
    }

    PortalViewDemandPayload payload() {
      return new PortalViewDemandPayload(frame.stream().map(PortalLinkId::fromLink).toList(),
          routes.stream().map(route -> route.stream().map(PortalLinkId::fromLink).toList()).toList());
    }

    PortalCameraViewDemandPayload cameraPayload() {
      return new PortalCameraViewDemandPayload(payload(), detachedDistance,
          waitingPath.stream().map(PortalLinkId::fromLink).toList());
    }
  }

  private static ViewDemand sentViews;

  private static PortalLink remoteView() {
    if (activeScene != null) return activeScene.link();
    var frame = cameraFrame();
    return frame.isEmpty() ? null : frame.getLast();
  }

  public static Vec3 terrainOrigin(Vec3 eye) {
    var view = remoteView();
    if (view == null) return eye;
    return PortalViewLimits.origin(view.exit().endpoint());
  }

  public static boolean limitedTerrain() {
    int limit = Minecraft.getInstance().options.getEffectiveRenderDistance();
    return remoteView() != null || PortalViewHorizon.terrainRadius(null, limit) < limit;
  }

  public static int terrainRadius() {
    int limit = Minecraft.getInstance().options.getEffectiveRenderDistance();
    return terrainRadius(activeScene, limit);
  }

  static int terrainRadius(PortalRenderScene scene, int limit) {
    return PortalViewHorizon.terrainRadius(terrainView(scene), limit);
  }

  private static PortalLink terrainView(PortalRenderScene scene) {
    var frame = cameraFrame();
    if (scene == null) return frame.isEmpty() ? null : frame.getLast();
    if (frame.isEmpty()) return scene.link();
    // The eye can cross ahead of the body. Looking back through the inverse portal sees the body side.
    int remaining = frame.size();
    for (var link : scene.path) {
      if (remaining == 0 || !PortalRoutes.areInverse(frame.get(remaining - 1), link)) return scene.link();
      remaining--;
    }
    return remaining == 0 ? null : frame.get(remaining - 1);
  }

  public static double fogRadius(int limit) {
    return PortalViewHorizon.fogRadius(terrainView(activeScene), limit);
  }

  public static void positionTerrainFog(FogData fog, Vec3 eye, double radius) {
    var origin = terrainOrigin(eye);
    double offset = Math.max(Math.hypot(origin.x - eye.x, origin.z - eye.z), Math.abs(origin.y - eye.y));
    // Minecraft measured these from the virtual eye. Visible terrain starts at the exit.
    double scale = radius / Math.ceil(radius);
    fog.renderDistanceStart = (float) (fog.renderDistanceStart * scale + offset);
    fog.renderDistanceEnd = (float) (fog.renderDistanceEnd * scale + offset);
  }

  public static FogData viewFog() {
    if (activeScene != null) return PortalSceneFrame.sceneState(activeScene).fogData;
    var primary = PortalSceneFrame.primaryState();
    if (primary == null || remoteView() == null && !PortalViewHorizon.transitioning()) return null;
    return primary.fogData;
  }

  public static void invalidateViewDemand() {
    sentViews = null;
  }

  private static List<PortalLink> cameraFrame() {
    var view = PortalCameraController.currentView();
    return view == null ? List.of() : view.spacePath();
  }

  private static void requestViews() {
    boolean recursiveDemand = ClientNetworking.canServerReceive(PortalRecursiveViewDemandPayload.TYPE);
    boolean cameraDemand = recursiveDemand || ClientNetworking.canServerReceive(PortalCameraViewDemandPayload.TYPE);
    var requested = new ViewDemand(cameraFrame(),
        plannedViews.stream().filter(view -> view.bounds() != null)
            .filter(view -> recursiveDemand || view.path().size() <= PortalViewDemandPayload.LEGACY_MAX_VIEW_PATH)
            .sorted(Comparator.comparingInt(view -> view.path().size()))
            .map(PortalScenePlanner.View::path).toList(),
        cameraDemand ? PortalCameraController.requestedBoom() : 0,
        cameraDemand ? PortalCameraController.waitingPath() : List.of());
    // Send with the movement that produced this rendered frame, before another client tick advances it.
    if (!requested.matches(sentViews)
        && (cameraDemand || ClientNetworking.canServerReceive(PortalViewDemandPayload.TYPE))) {
      if (recursiveDemand) ClientNetworking.sendToServer(new PortalRecursiveViewDemandPayload(requested.cameraPayload()));
      else ClientNetworking.sendToServer(cameraDemand ? requested.cameraPayload() : requested.payload());
      sentViews = requested;
    }
  }

  private PortalSceneManager() {}

  public static TerrainWorkCameras terrainWorkCameras() {
    return terrainWorkCameras;
  }

  public static final class TerrainWorkCameras {
    private final Vec3[] positions;

    private TerrainWorkCameras(Vec3[] positions) {
      this.positions = positions;
    }

    public boolean isEmpty() {
      return positions.length == 0;
    }

    public double distanceSquared(BlockPos origin) {
      double distance = Double.MAX_VALUE;
      for (var position : positions) distance = Math.min(distance, origin.distToCenterSqr(position));
      return distance;
    }
  }

  public static Camera camera() {
    return activeScene == null ? null : activeScene.camera;
  }

  public static Vec3 environmentPosition() {
    if (activeScene != null) return activeScene.camera.environmentPosition();
    var view = PortalCameraController.currentView();
    return view == null || view.spacePath().isEmpty() && !PortalCameraController.active()
        ? null
        : view.position();
  }

  public static boolean consumeTerrainPreparationChange() {
    return activeScene.camera.consumeTerrainPreparationChange();
  }

  public static long visibilityRevision() {
    return activeScene.camera.visibilityRevision();
  }

  public static RenderTarget target() {
    return activeScene == null ? null : activeScene.rendering.target();
  }

  public static MappableRingBuffer postProcessBuffer(
      PostPass pass, String name, MappableRingBuffer primary) {
    if (activeScene == null) return primary;

    return activeScene.rendering.postProcessBuffer(pass, name, primary);
  }

  static PortalRenderScene activeScene() {
    return activeScene;
  }

  public static boolean isPortalView() {
    return activeScene != null;
  }

  public static List<PortalLink> path() {
    return activeScene == null ? List.of() : activeScene.path;
  }

  public static void terrainChanged(SectionRenderDispatcher.RenderSection section) {
    var updates = terrainUpdates;
    if (updates != null) updates.add(section);
  }

  public static void terrainMeshReleased(CompiledSectionMesh mesh) {
    var releases = terrainReleases;
    if (releases != null) releases.add(mesh);
  }

  public static boolean hasPendingTerrainChanges() {
    var updates = terrainUpdates;
    return updates != null && !updates.isEmpty();
  }

  public static void invalidateTerrainPreparation() {
    PortalTerrainBackend.invalidatePrimaryDemand();
    for (var scene : SCENES.values()) scene.terrainComplete = false;
    for (var scene : IDLE_SCENES) scene.terrainComplete = false;
  }

  public static void invalidateTerrainPreparation(LevelRenderer renderer) {
    for (var scene : SCENES.values())
      if (scene.renderer == renderer) scene.terrainComplete = false;
    for (var scene : IDLE_SCENES)
      if (scene.renderer == renderer) scene.terrainComplete = false;
  }

  public static void invalidateTerrainPreparation(int x, int y, int z) {
    PortalTerrainBackend.invalidatePrimaryDemand();
    for (var scene : SCENES.values()) scene.terrainChanged(x, y, z);
    for (var scene : IDLE_SCENES) scene.terrainChanged(x, y, z);
  }

  public static void publishTerrainChanges() {
    var primary = Minecraft.getInstance().levelRenderer;
    var updates = terrainUpdates;
    var sections = VanillaSceneTerrain.sectionStorage(primary);
    var releases = terrainReleases;
    boolean changed = false;
    CompiledSectionMesh mesh;
    while (releases != null && (mesh = releases.poll()) != null) {
      changed = true;
      ((PortalViewIndicesAccess) primary).portalix$indices().release(mesh);
      for (var scene : SCENES.values())
        ((PortalViewIndicesAccess) scene.renderer).portalix$indices().release(mesh);
      for (var scene : IDLE_SCENES)
        ((PortalViewIndicesAccess) scene.renderer).portalix$indices().release(mesh);
    }
    SectionRenderDispatcher.RenderSection section;
    while (updates != null && (section = updates.poll()) != null) {
      if (sections == null || sections.getExisting(section.getSectionNode()) != section) continue;
      changed = true;
      long node = section.getSectionNode();
      int x = SectionPos.x(node), y = SectionPos.y(node), z = SectionPos.z(node);
      MinecraftRenderAccess.occlusionGraph(primary).schedulePropagationFrom(section);
      for (var scene : SCENES.values()) {
        scene.terrainChanged(x, y, z);
        scene.rendering.terrainChanged(section);
      }
      for (var scene : IDLE_SCENES) {
        scene.terrainChanged(x, y, z);
        scene.rendering.terrainChanged(section);
      }
    }
    if (changed) PortalTerrainBackend.invalidatePrimaryDemand();
  }

  public static boolean terrainOnly() {
    return activeScene != null && !activeScene.drawsImage;
  }

  public static boolean arrivalView() {
    return activeScene != null && activeScene.camera.arrival();
  }

  public static Frustum entityFrustum(Frustum ordinary) {
    return activeScene == null || IrisShaders.shadowPass()
        ? ordinary
        : activeScene.camera.renderFrustum();
  }

  public static Frustum renderFrustum() {
    return activeScene == null ? null : activeScene.camera.renderFrustum();
  }

  public static boolean isActiveView(LevelRenderer renderer) {
    for (var scene : SCENES.values()) if (scene.renderer == renderer) return true;
    return false;
  }

  public static double particleDistance(double distance, double x, double y, double z) {
    return PARTICLE_VIEWS.distanceSquared(distance, x, y, z);
  }

  public static boolean hasRenderedView(PortalLink link) {
    return SCENES.values().stream()
        .anyMatch(
            scene ->
                scene.destinationReady
                    && (scene.link().equals(link) || scene.link().equals(link.inverse())));
  }

  public static boolean hidesCameraSource() {
    var source = new ArrayList<PortalLink>();
    if (activeScene != null && activeScene.camera.entity() != null)
      for (var change : PortalEntityScenes.frame(activeScene.camera.entity()))
        PortalRoutes.append(source, change);
    return (activeScene == null
            || activeScene.camera.entity() != null && cameraPath().equals(source))
        && Minecraft.getInstance().options.getCameraType().isFirstPerson();
  }

  public static List<PortalLink> cameraPath() {
    List<PortalLink> path = new ArrayList<>();
    var main = PortalCameraController.currentView();
    if (main != null) for (PortalLink link : main.spacePath()) PortalRoutes.append(path, link);
    if (activeScene != null) for (PortalLink link : activeScene.path) PortalRoutes.append(path, link);
    return path;
  }

  public record Scene(RenderTarget target, Vector4f uvTransform) {}

  public static float unlinkedOpacity(PortalEndpoint entrance, Scene image, float openingOpacity) {
    var parent = activeScene == null ? List.<PortalLink>of() : activeScene.path;
    float viewOpacity = SURFACE_TRANSITIONS.unlinkedOpacity(parent, entrance, image != null,
        PortalixClientSettings.get().portalRecursionDepth(), PortalFrameTerrainBudget.frame(), PortalixClient.portals().time());
    return Math.max(openingOpacity, viewOpacity);
  }

  public static Scene portalImage(PortalEndpoint entrance) {
    List<PortalLink> parent = activeScene == null ? List.of() : activeScene.path;
    for (PortalRenderScene scene : RENDER_ORDER) {
      if (scene.renderedThisFrame
          && scene.destinationReady
          && scene.path.size() == parent.size() + 1
          && scene.path.subList(0, parent.size()).equals(parent)
          && scene.link().entrance().endpoint().equals(entrance)) {
        var main = MinecraftRenderAccess.mainTarget(Minecraft.getInstance());
        var parentViewport =
            activeScene == null
                ? new PortalSceneViewport(0, 0, main.width, main.height, main.width, main.height)
                : activeScene.viewport;
        return new Scene(scene.rendering.target(), scene.viewport.from(parentViewport));
      }
    }
    return null;
  }

  static void prepareLevel() {
    var clientLevel = Minecraft.getInstance().level;
    if (level != clientLevel) {
      clear();
      level = clientLevel;
      if (level != null) {
        terrainUpdates = new ConcurrentLinkedQueue<>();
        terrainReleases = new ConcurrentLinkedQueue<>();
        for (int view = 0; view < INITIAL_VIEW_CAPACITY; view++)
          PREPARED_SCENES.addLast(new PortalRenderScene(level));
      }
    }
    SURFACE_TRANSITIONS.beginFrame(PortalFrameTerrainBudget.frame());
    RENDER_ORDER.clear();
  }

  static boolean hasLevel() {
    return level != null;
  }

  static void preparePrimaryCamera(Camera camera) {
    primaryCamera = camera;
    if (level != null)
      for (var crossing : PortalCameraController.consumeCameraTransitions()) changeCameraSpace(crossing);
  }

  static void extractPrepared(DeltaTracker delta) {
    if (level == null) return;
    var client = Minecraft.getInstance();
    var root = PortalSceneFrame.primaryState();
    var camera = primaryCamera;
    var terrainWindow = limitedTerrain() ? new PortalTerrainWindow(
        SectionPos.of(terrainOrigin(root.pos)), terrainRadius()) : null;
    PortalSceneFrame.terrainWindow(camera, root, terrainWindow);
    if (PortalTerrainBackend.usesVanillaChunkEvents()) VanillaSceneTerrain.preparePrimary(client.levelRenderer, root);
    var links = PortalTopology.links(level);
    publishTerrainChanges();
    if (PortalTerrainBackend.usesVanillaChunkEvents())
      PortalSceneFrame.reclaimIndices(client.levelRenderer, SCENES.values(), IDLE_SCENES);
    var unloaded = PortalTerrainBackend.captureChanges(level.getChunkSource());
    if (!unloaded.isEmpty()) {
      PortalTerrainBackend.unloadColumns(client.levelRenderer, unloaded);
      for (var scene : SCENES.values()) scene.unloaded(unloaded);
      for (var scene : IDLE_SCENES) scene.unloaded(unloaded);
    }
    PortalEntityScenes.beginFrame(level, delta);

    if (PortalOcclusionOpenings.update(level.dimension(), links)) {
      PortalTerrainBackend.invalidateOcclusion(client.levelRenderer);
      if (PortalTerrainBackend.usesVanillaChunkEvents()) {
        for (var scene : SCENES.values()) PortalTerrainBackend.invalidateOcclusion(scene.renderer);
        for (var scene : IDLE_SCENES) PortalTerrainBackend.invalidateOcclusion(scene.renderer);
      }
    }
    var main = MinecraftRenderAccess.mainTarget(client);
    plannedViews = links.isEmpty() ? List.of()
        : planScenes(root.pos, root.orientation, root.projectionMatrix, root.viewRotationMatrix, main, entrance -> true);
    if (plannedViews.isEmpty()) {
      PARTICLE_VIEWS.clear();
      if (!SCENES.isEmpty()) {
        IDLE_SCENES.addAll(SCENES.values());
        SCENES.clear();
      }
      for (var scene : IDLE_SCENES) scene.consumeChunkEvents();
      PortalFrameTerrainBudget.planViews(0, List.of());
      terrainWorkCameras = NO_TERRAIN_WORK_CAMERAS;
      return;
    }
    Set<List<PortalLink>> used = new HashSet<>();
    for (var plan : plannedViews) used.add(plan.path());
    var iterator = SCENES.entrySet().iterator();
    while (iterator.hasNext()) {
      var entry = iterator.next();
      if (!used.contains(entry.getKey())) {
        IDLE_SCENES.add(entry.getValue());
        iterator.remove();
      }
    }

    for (var scene : SCENES.values()) scene.consumeChunkEvents();
    for (var scene : IDLE_SCENES) scene.consumeChunkEvents();
    for (var plan : plannedViews.reversed()) {
      var scene = SCENES.get(plan.path());
      if (scene == null) continue;
      scene.visible = plan.bounds();
      scene.renderedThisFrame = false;
      if (plan.bounds() == null || scene.lastRenderedFrame != PortalFrameTerrainBudget.frame() - 1)
        scene.configure(
            plan.position(), plan.orientation(), root.projectionMatrix, root.depthFar, camera, null);
      scene.extracted = plan.bounds() != null && scene.destinationReady || scene.needsTerrainPreparation();
    }
    // Reserve preparation time before the primary view consumes this frame's budget.
    var terrainPlans = new ArrayList<PortalScenePlanner.View>();
    for (var plan : plannedViews)
      if (plan.bounds() != null) terrainPlans.add(plan);
    terrainPlans.addAll(nearestHiddenViews(plannedViews, root.pos));
    var positions = new ArrayList<Vec3>();
    var renderers = new ArrayList<LevelRenderer>();
    for (var plan : terrainPlans) {
      var scene = SCENES.get(plan.path());
      if (scene == null ? PortalRenderScene.destinationLoaded(level, plan.link()) : scene.extracted) {
        positions.add(PortalViewLimits.origin(plan.link().exit().endpoint()));
        // Primary occlusion is resolved later; completed hidden views must not reserve a turn.
        if (scene != null && (scene.lastRenderedFrame == PortalFrameTerrainBudget.frame() - 1
            || scene.needsTerrainPreparation()))
          renderers.add(scene.renderer);
      }
    }
    PortalFrameTerrainBudget.planViews(positions.size(), renderers);
    if (PortalTerrainBackend.usesVanillaChunkEvents()) {
      if (positions.isEmpty()) terrainWorkCameras = NO_TERRAIN_WORK_CAMERAS;
      else {
        positions.addFirst(terrainOrigin(root.pos));
        terrainWorkCameras = new TerrainWorkCameras(positions.toArray(Vec3[]::new));
      }
    }
  }

  private static void changeCameraSpace(PortalLink crossing) {
    SURFACE_TRANSITIONS.changeCameraSpace(crossing);
    var scenes = new ArrayList<>(SCENES.values());
    scenes.addAll(IDLE_SCENES);
    PortalRenderScene destination = null;
    for (var scene : scenes)
      if (scene.path.size() == 1 && PortalRoutes.sameIdentity(scene.link(), crossing)) {
        destination = scene;
        break;
      }
    if (destination != null && destination.terrainPrepared) {
      var viewport = destination.viewport;
      boolean compatibleHistory =
          destination.lastRenderedFrame == PortalFrameTerrainBudget.frame() - 1
              && viewport != null
              && viewport.isFullScreen()
              && destination.camera.fullScreenRender()
              && destination.environmentProjection.equals(renderProjection);
      boolean exchangedImage = destination.rendering.exchangePrimary(compatibleHistory);
      destination.lastUsedFrame = PortalFrameTerrainBudget.frame();
      destination.rebase(List.of(crossing.inverse()));
      destination.destinationReady = false;
      if (exchangedImage) {
        var target = destination.rendering.target();
        destination.viewport =
            new PortalSceneViewport(0, 0, target.width, target.height, target.width, target.height);
        destination.lastRenderedFrame = PortalFrameTerrainBudget.frame() - 1;
      }
    } else destination = null;
    SCENES.clear();
    PARTICLE_VIEWS.clear();
    IDLE_SCENES.clear();
    for (var scene : scenes) {
      if (scene != destination) {
        var path = PortalRoutes.afterCrossing(scene.path, crossing);
        if (path.isEmpty() || path.size() > 1 + PortalixClientSettings.get().portalRecursionDepth()) {
          scene.close();
          continue;
        }
        scene.rebase(path);
      }
      IDLE_SCENES.add(scene);
    }
  }

  public static void renderProjection(Matrix4fc projection) {
    renderProjection.set(projection);
  }

  private static List<PortalScenePlanner.View> planScenes(
      Vec3 position, Quaternionfc orientation, Matrix4fc projection, Matrix4fc modelView, RenderTarget main,
      Predicate<PortalEndpoint> primaryVisible) {
    var sceneLevel = level;
    int recursionDepth = PortalixClientSettings.get().portalRecursionDepth();
    int viewLimit = IrisShaders.active() ? IrisPortalScene.MAX_VIEWS : PortalViewLimits.ROUTES;
    int renderDistance = Minecraft.getInstance().options.getEffectiveRenderDistance();
    return PortalScenePlanner.plan(sceneLevel.dimension(), position, orientation, projection, modelView,
        (eye, distance) -> PortalViewLimits.nearbyEntrances(sceneLevel, eye, distance),
        terrainRadius() * 16.0, primaryVisible, main.width, main.height, viewLimit, recursionDepth,
        terrainOrigin(position), terrainView(null),
        link -> PortalixClient.portalPreviewRadius(link, renderDistance));
  }

  public static void render(DeltaTracker delta, Matrix4fc modelView, boolean reservePrimaryTerrain) {
    if (plannedViews.isEmpty()) {
      requestViews();
      if (!IDLE_SCENES.isEmpty()) trimIdleScenes(Set.copyOf(PortalTopology.links(level)));
      return;
    }
    var primaryCameraState = PortalSceneFrame.primaryState();
    Matrix4fc parentProjection = renderProjection;
    var viewEffects = new Matrix4f(modelView).rotate(primaryCameraState.orientation);
    var main = MinecraftRenderAccess.mainTarget(Minecraft.getInstance());
    var links = PortalTopology.links(level);
    plannedViews = planScenes(primaryCameraState.pos, primaryCameraState.orientation, parentProjection, modelView, main,
        entrance -> !PortalTerrainBackend.primaryOccludes(primaryCameraState, entrance));
    requestViews();
    // Iris initializes shared block materials on the primary world's first render after a pack change.
    if (!IrisPortalScene.renderingReady()) {
      PARTICLE_VIEWS.clear();
      plannedViews = List.of();
      PortalFrameTerrainBudget.planViews(0, List.of());
      terrainWorkCameras = NO_TERRAIN_WORK_CAMERAS;
      return;
    }
    long availablePixels = (long) main.width * main.height * PortalScenePlanner.SCREEN_AREA_LIMIT;
    for (var plan : plannedViews) {
      if (plan.bounds() != null)
        availablePixels -= PortalSceneViewport.of(plan.bounds(), main.width, main.height).pixels();
    }
    Set<PortalLink> liveLinks = new HashSet<>(links);
    for (var scene : SCENES.values()) {
      scene.visible = null;
      scene.drawsImage = false;
    }
    for (var plan : plannedViews.reversed()) {
      PortalRenderScene parent =
          plan.path().size() == 1 ? null : SCENES.get(plan.path().subList(0, plan.path().size() - 1));
      if (plan.path().size() > 1 && (parent == null || parent.visible == null)) continue;
      var bounds = plan.bounds();
      var scene = SCENES.get(plan.path());
      if (bounds != null) {
        // A renderer joins the active set only when it can attach its terrain graph.
        if (scene == null && !PortalRenderScene.destinationLoaded(level, plan.link())) continue;
        scene = acquireScene(plan.path(), liveLinks);
        scene.visible = bounds;
        boolean parentDrawsImage = parent == null || parent.drawsImage;
        scene.extracted = parentDrawsImage && scene.destinationReady || scene.needsTerrainPreparation();
        if (!scene.extracted) continue;
        var viewport = PortalSceneViewport.of(scene.visible, main.width, main.height);
        var target = scene.rendering.target();
        var retained = viewport.retainSize(target.width, target.height);
        long extraPixels = retained.pixels() - viewport.pixels();
        if (extraPixels <= availablePixels) {
          viewport = retained;
          availablePixels -= extraPixels;
        }
        scene.viewport = viewport;
        scene.configure(plan.position(), plan.orientation(), parentProjection,
            primaryCameraState.depthFar, primaryCamera, viewEffects);
        scene.prepareTerrain(parentDrawsImage);
      }
    }
    var preparing = new HashSet<List<PortalLink>>();
    for (var plan : nearestHiddenViews(plannedViews.reversed(), primaryCameraState.pos)) {
      preparing.add(plan.path());
      var scene = acquireScene(plan.path(), liveLinks);
      scene.visible = null;
      scene.configure(plan.position(), plan.orientation(), primaryCameraState.projectionMatrix,
          primaryCameraState.depthFar, primaryCamera, null);
      scene.extracted = scene.needsTerrainPreparation();
      if (scene.extracted) scene.prepareTerrain(false);
    }
    var inactive = SCENES.entrySet().iterator();
    while (inactive.hasNext()) {
      var entry = inactive.next();
      var scene = entry.getValue();
      if (scene.visible != null) continue;
      if (preparing.contains(entry.getKey())) scene.rendering.releaseShaderView();
      else {
        scene.renderedThisFrame = false;
        IDLE_SCENES.add(scene);
        inactive.remove();
      }
    }
    RENDER_ORDER.clear();
    var particleViews = new ArrayList<PortalParticleViews.View>(SCENES.size());
    for (var plan : plannedViews) {
      var scene = SCENES.get(plan.path());
      if (scene == null) continue;
      RENDER_ORDER.add(scene);
      particleViews.add(new PortalParticleViews.View(plan.link().exit().endpoint(), plan.position()));
    }
    PARTICLE_VIEWS.publish(particleViews);
    trimIdleScenes(liveLinks);
    updateTerrainWorkCameras();
    plannedViews = List.of();
    var preparingRenderers = RENDER_ORDER.stream().filter(scene -> scene.extracted)
        .map(scene -> scene.renderer).toList();
    PortalFrameTerrainBudget.planViews(preparingRenderers.size(), preparingRenderers);
    if (reservePrimaryTerrain) PortalFrameTerrainBudget.claim(Minecraft.getInstance().levelRenderer);
    try {
      for (PortalRenderScene scene : RENDER_ORDER) {
        if (!scene.extracted) continue;
        scene.extract(delta);
        scene.lastTick = level.getGameTime();
        scene.terrainPrepared = true;
        if (!scene.drawsImage) {
          scene.maintain();
          continue;
        }
        var camera = PortalSceneFrame.sceneState(scene);
        scene.environmentProjection.set(scene.viewport.projection(camera.projectionMatrix));
        camera.projectionMatrix.set(scene.environmentProjection);
        scene.render(delta);
      }
    } finally {
      PortalTerrainBackend.restorePrimary();
    }
  }

  private static List<PortalScenePlanner.View> nearestHiddenViews(
      List<PortalScenePlanner.View> views, Vec3 cameraPosition) {
    return views.stream()
        .filter(view -> view.bounds() == null && view.path().size() == 1
            && PortalRenderScene.destinationLoaded(level, view.link()))
        .sorted(Comparator.comparingDouble(view ->
            cameraPosition.distanceToSqr(view.link().entrance().endpoint().center())))
        .limit(IDLE_VIEW_CAPACITY)
        .toList();
  }

  private static void updateTerrainWorkCameras() {
    if (PortalTerrainBackend.usesVanillaChunkEvents()) {
      int count = 1;
      for (var scene : RENDER_ORDER) if (scene.extracted) count++;
      if (count == 1) terrainWorkCameras = NO_TERRAIN_WORK_CAMERAS;
      else {
        var positions = new Vec3[count];
        positions[0] = terrainOrigin(PortalSceneFrame.primaryState().pos);
        int index = 1;
        for (var scene : RENDER_ORDER)
          if (scene.extracted) positions[index++] = PortalViewLimits.origin(scene.link().exit().endpoint());
        terrainWorkCameras = new TerrainWorkCameras(positions);
      }
    }
  }

  public static Matrix4f surfaceProjection() {
    return new Matrix4f(activeScene == null ? renderProjection : activeScene.environmentProjection);
  }

  private static PortalRenderScene acquireScene(List<PortalLink> path, Set<PortalLink> liveLinks) {
    PortalRenderScene existing = SCENES.get(path);
    if (existing != null) {
      existing.lastUsedFrame = PortalFrameTerrainBudget.frame();
      return existing;
    }
    PortalRenderScene reusable = null;
    var exit = path.getLast().exit().endpoint();
    int bestPriority = -1;
    double nearest = Double.POSITIVE_INFINITY;
    for (PortalRenderScene candidate : IDLE_SCENES) {
      if (candidate.path.equals(path)) {
        reusable = candidate;
        break;
      }
      // A live path keeps its view caches for the next trip through the pair.
      if (liveLinks.containsAll(candidate.path)) continue;
      var oldExit = candidate.link().exit().endpoint();
      // When one end moved, leave the other end's renderer for its new route.
      int priority = 1;
      if (oldExit.equals(exit)) priority = 2;
      else if (liveLinks.stream().anyMatch(link -> link.exit().endpoint().equals(oldExit))) priority = 0;
      double distance = oldExit.center().distanceToSqr(exit.center());
      if (priority > bestPriority || priority == bestPriority && distance < nearest) {
        bestPriority = priority;
        nearest = distance;
        reusable = candidate;
      }
    }
    if (reusable == null) {
      reusable = PREPARED_SCENES.pollFirst();
      if (reusable == null) reusable = new PortalRenderScene(level);
    } else IDLE_SCENES.remove(reusable);
    reusable.bind(path);
    reusable.lastUsedFrame = PortalFrameTerrainBudget.frame();
    SCENES.put(reusable.path, reusable);
    return reusable;
  }

  private static void trimIdleScenes(Set<PortalLink> liveLinks) {
    // Replacements have claimed reusable renderers. Retire disconnected graphs
    // before they can accumulate terrain events for a route that no longer exists.
    var idle = IDLE_SCENES.iterator();
    while (idle.hasNext()) {
      var scene = idle.next();
      if (!liveLinks.containsAll(scene.path)) {
        idle.remove();
        scene.close();
      } else scene.rendering.releaseShaderView();
    }
    int available = IDLE_VIEW_CAPACITY;
    for (var scene : SCENES.values()) if (scene.visible == null) available--;
    if (IDLE_SCENES.size() <= available) return;
    IDLE_SCENES.sort(Comparator.comparingLong((PortalRenderScene scene) -> scene.lastUsedFrame).reversed());
    while (IDLE_SCENES.size() > available) IDLE_SCENES.removeLast().close();
  }

  public static void clear() {
    RenderSystem.assertOnRenderThread();
    PARTICLE_VIEWS.clear();
    level = null;
    sentViews = null;
    PortalTerrainBackend.invalidatePrimaryDemand();
    terrainWorkCameras = NO_TERRAIN_WORK_CAMERAS;
    terrainUpdates = null;
    terrainReleases = null;
    IrisShaders.invalidatePrimaryHistory();
    if (PortalTerrainBackend.usesVanillaChunkEvents())
      ((PortalViewIndicesAccess) Minecraft.getInstance().levelRenderer).portalix$clearIndices();
    for (PortalRenderScene scene : SCENES.values()) scene.close();
    for (PortalRenderScene scene : IDLE_SCENES) scene.close();
    for (PortalRenderScene scene : PREPARED_SCENES) scene.close();
    PREPARED_SCENES.clear();
    IDLE_SCENES.clear();
    SCENES.clear();
    SURFACE_TRANSITIONS.clear();
    RENDER_ORDER.clear();
    plannedViews = List.of();
    PortalOcclusionOpenings.update(null, List.of());
    PortalSceneFrame.clear();
    primaryCamera = null;
    PortalMousePicking.select(null);
    PortalEntityScenes.clear();
    PortalSurfaceRenderer.clearResources();
  }

  static final class SceneScope implements AutoCloseable {
    private final PortalRenderScene previous;
    private final MinecraftSceneRenderer.Binding binding;

    SceneScope(PortalRenderScene scene) {
      previous = activeScene;
      binding = scene.rendering.bind();
      activeScene = scene;
    }

    @Override
    public void close() {
      try {
        binding.close();
      } finally {
        activeScene = previous;
      }
    }
  }
}
