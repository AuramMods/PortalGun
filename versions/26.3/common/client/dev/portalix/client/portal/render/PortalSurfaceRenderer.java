package dev.portalix.client.portal.render;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.CompareOp;
import com.mojang.renderpearl.api.pipeline.DepthStencilState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.portalix.PortalixMod;
import dev.portalix.api.PortalEndpoint;
import dev.portalix.client.ModResourceReload;
import dev.portalix.client.compat.ShaderBackend;
import dev.portalix.client.compat.minecraft.MinecraftRenderAccess;
import dev.portalix.client.compat.iris.IrisEffectTarget;
import dev.portalix.client.compat.iris.IrisShaders;
import dev.portalix.client.particle.PortalParticleMesh;
import dev.portalix.client.portal.scene.PortalSceneManager;
import dev.portalix.item.PortalixVariant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.StagedVertexBuffer;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.FeatureRenderer;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import net.minecraft.client.renderer.feature.submit.SubmitNode;
import net.minecraft.client.renderer.oit.OitPipelineSet;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.rendertype.PreparedRenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

public final class PortalSurfaceRenderer implements FeatureRenderer<PortalSurfaceRenderer.Submit> {
  public static final FeatureRendererType<Submit> TYPE =
      FeatureRendererType.create("portalix_portal");
  private static final RenderPipeline PIPELINE =
      surfacePipeline("portal").build();
  private static final RenderPipeline IRIS_VIEW_PIPELINE =
      surfacePipeline("portal_iris_view").withShaderDefine("PORTALIX_IRIS_VIEW").build();
  private static final RenderPipeline IRIS_HAND_PIPELINE =
      handSurfacePipeline("portal_iris_hand").build();

  public static void registerPipelines(Consumer<RenderPipeline> register) {
    register.accept(PIPELINE);
    register.accept(IRIS_VIEW_PIPELINE);
    register.accept(IRIS_HAND_PIPELINE);
    for (var pipelines : List.of(REFRACTION, TRANSLUCENT_PARTICLES, TINTED_PARTICLES)) {
      register.accept(pipelines.classic());
      register.accept(pipelines.oit().depthBoundsPipeline());
      register.accept(pipelines.oit().transmittancePipeline());
      register.accept(pipelines.oit().accumulatePipeline());
    }
    register.accept(OitPortalRefraction.WAVE_DEPTH);
    register.accept(OitPortalRefraction.WAVE);
    register.accept(OitPortalRefraction.LAYERED_WAVE);
    register.accept(PortalMarkerPass.PIPELINE);
  }

  private static RenderPipeline.Builder portalPipeline(String name, RenderPipeline.Builder builder) {
    return builder
        .withLocation(PortalixMod.id("pipeline/" + name))
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        .withVertexShader(PortalixMod.id("core/portal"))
        .withFragmentShader(PortalixMod.id("core/portal"))
        .withCull(false)
        .withPrimitiveTopology(PrimitiveTopology.TRIANGLES);
  }

  private static RenderPipeline.Builder surfacePipeline(String name) {
    return portalPipeline(name, RenderPipeline.builder(RenderPipelines.ENTITY_EMISSIVE_SNIPPET))
        .withBindGroupLayout(BindGroupLayouts.SAMPLER1)
        .withBindGroupLayout(BindGroupLayouts.SAMPLER2)
        .withBindGroupLayout(BindGroupLayout.builder()
            .withUniform("PortalScene", UniformType.COMBINED_IMAGE_SAMPLER).build())
        .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
        .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false));
  }

  private static RenderPipeline.Builder handSurfacePipeline(String name) {
    return surfacePipeline(name)
        .withShaderDefine("PORTALIX_IRIS_HAND")
        .withBindGroupLayout(
            BindGroupLayout.builder()
                .withUniform("PortalWorldDepth", UniformType.COMBINED_IMAGE_SAMPLER)
                .withUniform("PortalHandDepth", UniformType.COMBINED_IMAGE_SAMPLER)
                .build());
  }

  private final Map<RenderTarget, Background> backgrounds = new IdentityHashMap<>();
  private final Map<Object, ParticleGeometry> particleGeometry = new IdentityHashMap<>();
  private final List<GpuBuffer> particleBuffers = new ArrayList<>();
  private final ByteBufferBuilder particleStorage = new ByteBufferBuilder(4096);
  private static final Set<PortalSurfaceRenderer> INSTANCES =
      Collections.newSetFromMap(new WeakHashMap<>());

  public PortalSurfaceRenderer() {
    INSTANCES.add(this);
  }

  public static void clearResources() {
    if (ShaderBackend.INSTANCE != null) ShaderBackend.INSTANCE.clearComposite();
    IrisEffectTarget.clear();
    for (PortalSurfaceRenderer renderer : INSTANCES) {
      renderer.releaseBackgrounds();
      renderer.particleGeometry.values().forEach(ParticleGeometry::close);
      renderer.particleGeometry.clear();
      renderer.particleBuffers.forEach(GpuBuffer::close);
      renderer.particleBuffers.clear();
    }
  }

  public static void endFrame() {
    IrisEffectTarget.endFrame();
    for (PortalSurfaceRenderer renderer : INSTANCES) {
      renderer
          .backgrounds
          .entrySet()
          .removeIf(
              entry -> {
                if (entry.getKey().getColorTexture() == entry.getValue().source) return false;
                entry.getValue().close();
                return true;
              });
      renderer
          .particleGeometry
          .values()
          .removeIf(
              geometry -> {
                if (geometry.used) {
                  geometry.used = false;
                  return false;
                }
                geometry.close();
                return true;
              });
    }
  }

  private void releaseBackgrounds() {
    for (Background background : backgrounds.values()) background.close();
    backgrounds.clear();
  }

  private record PreparedDraw(
      PreparedRenderType renderType,
      StagedVertexBuffer.Draw geometry,
      PortalParticleMesh.Batch particles) {}

  private record PreparedGroup(
      List<PreparedDraw> draws, Background background, PortalScreenRegion backgroundRegion, boolean solid) {}

  private final class ParticleGeometry implements AutoCloseable {
    GpuBuffer vertices;
    PortalParticleMesh.Batch uploaded;
    int indexCount;
    boolean used;

    void update(PortalParticleMesh.Batch batch, ByteBufferBuilder storage) {
      used = true;
      if (uploaded != batch) {
        var builder =
            new BufferBuilder(
                storage, PrimitiveTopology.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        batch.write(builder);
        try (var mesh = builder.buildOrThrow()) {
          int size = mesh.vertexBuffer().remaining();
          if (vertices == null || vertices.size() < size) {
            if (vertices != null) particleBuffers.add(vertices);
            vertices = acquireParticleBuffer(size);
          }
          var encoder = RenderSystem.getDevice().createCommandEncoder();
          var staging =
              encoder
                  .transientMemory()
                  .uploadStaging(mesh.vertexBuffer(), 4, GpuBuffer.USAGE_COPY_SRC);
          // Device copies are ordered after earlier draws, including uses by a retired effect.
          encoder.copyToBuffer(staging, vertices.slice(0, size));
          indexCount = mesh.drawState().indexCount();
        }
        uploaded = batch;
      }
    }

    StagedVertexBuffer.ExecuteInfo info() {
      var indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
      return new StagedVertexBuffer.ExecuteInfo(
          vertices, indices.getBuffer(indexCount), indices.type(), 0, 0, indexCount, PrimitiveTopology.QUADS);
    }

    @Override
    public void close() {
      if (vertices != null) {
        particleBuffers.add(vertices);
        vertices = null;
      }
    }
  }

  private GpuBuffer acquireParticleBuffer(int size) {
    int best = -1;
    for (int i = 0; i < particleBuffers.size(); i++) {
      long capacity = particleBuffers.get(i).size();
      if (capacity >= size && (best < 0 || capacity < particleBuffers.get(best).size())) best = i;
    }
    if (best >= 0) return particleBuffers.remove(best);
    return RenderSystem.getDevice()
        .createBuffer(
            () -> "Portal particle geometry",
            GpuBuffer.USAGE_VERTEX | GpuBuffer.USAGE_COPY_DST,
            Mth.smallestEncompassingPowerOfTwo(size));
  }

  private static final class Background implements AutoCloseable {
    final GpuTexture source;
    final GpuTexture texture;
    final GpuTextureView view;

    Background(GpuTexture source) {
      this.source = source;
      texture =
          RenderSystem.getDevice()
              .createTexture(
                  "Portal refraction",
                  GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_TEXTURE_BINDING,
                  source.getFormat(),
                  source.getWidth(0),
                  source.getHeight(0),
                  1,
                  1);
      view = RenderSystem.getDevice().createTextureView(texture);
    }

    @Override
    public void close() {
      view.close();
      texture.close();
    }
  }

  private final List<PreparedGroup> groups = new ArrayList<>();
  private static final ParticlePipelines REFRACTION =
      particlePipelines("portal_close_refraction", true, false);
  private static final ParticlePipelines TRANSLUCENT_PARTICLES =
      particlePipelines("portal_translucent_particles", false, false);
  private static final ParticlePipelines TINTED_PARTICLES =
      particlePipelines("portal_tinted_particles", false, true);

  private record ParticlePipelines(RenderPipeline classic, OitPipelineSet oit) {}

  private static ParticlePipelines particlePipelines(String name, boolean refraction, boolean tinted) {
    var builder = RenderPipeline.builder(RenderPipelines.ENTITY_EMISSIVE_SNIPPET)
        .withVertexBinding(0, DefaultVertexFormat.POSITION_TEX_COLOR)
        .withVertexShader(PortalixMod.id("core/portal_particle"))
        .withFragmentShader(PortalixMod.id(
            refraction ? "core/portal_particle_refract" : "core/portal_particle"))
        .withCull(false);
    if (refraction) builder.withBindGroupLayout(BindGroupLayouts.SAMPLER1);
    if (tinted) builder.withShaderDefine("PORTALIX_TINTED_PARTICLE");
    var oit = OitPipelineSet.builder("portalix_" + name, builder).build();
    var classic = builder
        .withLocation(PortalixMod.id("pipeline/" + name))
        .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT))
        .withDepthStencilState(new DepthStencilState(CompareOp.GREATER_THAN_OR_EQUAL, false))
        .build();
    return new ParticlePipelines(classic, oit);
  }


  public record Submit(
      PortalEndpoint endpoint,
      boolean orange,
      PortalixVariant variant,
      float open,
      float staticAmount,
      float time,
      boolean surface,
      boolean active,
      Vec3 camera,
      List<PortalParticleMesh.Batch> particles)
      implements SubmitNode {
    @Override
    public FeatureRendererType<Submit> featureType() {
      return TYPE;
    }
  }

  @Override
  public void prepareGroup(FeatureFrameContext context, List<Submit> submits, boolean outline) {
    if (IrisShaders.shadowPass()) {
      groups.add(new PreparedGroup(List.of(), null, null, false));
      return;
    }
    Background background = null;
    PortalScreenRegion backgroundRegion = null;
    boolean bundledShaders = ModResourceReload.bundledPortalShaders();
    boolean shaderPack = IrisShaders.active();
    boolean oit = Minecraft.getInstance().gameRenderer.useImprovedTransparency();
    boolean nativeOit = oit && !shaderPack && ModResourceReload.bundledPortalRefraction();
    var surfaces = new PortalSurfaceMesh();
    Matrix4f viewProjection = null;
    StagedVertexBuffer staged = context.stagedVertexBuffer();
    List<PreparedDraw> draws = new ArrayList<>();
    boolean solid = false;
    for (var submit : submits) {
      var endpoint = submit.endpoint;
      var basis = surfaces.basis(endpoint);
      List<PortalSurfaceMesh.Vertex> mesh = List.of();
      if (submit.surface && submit.open > 0) {
        if (viewProjection == null)
          viewProjection =
              PortalSceneManager.surfaceProjection().mul(RenderSystem.getModelViewMatrixCopy());
        mesh = surfaces.mesh(endpoint, submit.camera, viewProjection);
      }
      if (mesh.size() >= 3) {
        solid = true;
        if (background == null) background = prepareBackground();
        int width = background.texture.getWidth(0), height = background.texture.getHeight(0);
        var region = bundledShaders
            ? PortalScreenRegion.project(mesh, viewProjection, width, height)
            : PortalScreenRegion.full(width, height);
        var scene = PortalSceneManager.portalImage(endpoint);
        float staticAmount = PortalSceneManager.unlinkedOpacity(endpoint, scene, submit.staticAmount);
        if (!bundledShaders) {
          backgroundRegion = region;
        } else if (staticAmount > 0 || !PortalSurfaceMesh.insideAperture(mesh, submit.open)) {
          var samples = submit.open < 1
              ? region.openingRefraction(mesh, viewProjection, basis, submit.open, width, height)
              : region;
          backgroundRegion = samples.union(backgroundRegion);
        }
        var noise =
            context
                .textureManager()
                .getTexture(
                    PortalixMod.id("textures/portals/models/portals/noise-blur-256x256.png"));
        var color =
            context
                .textureManager()
                .getTexture(
                    PortalixMod.id(
                        "textures/portals/models/portals/portal-"
                            + (submit.orange ? "orange" : "blue")
                            + "-color.png"));
        boolean tintedRim = submit.variant.usesTintedRim();
        int rgb = tintedRim ? submit.variant.rimColor(submit.orange) : 0;
        var depthTextures = shaderPack ? ShaderBackend.INSTANCE.portalDepthTextures() : null;
        var pipeline = shaderPack ? IRIS_VIEW_PIPELINE : PIPELINE;
        if (depthTextures != null) pipeline = IRIS_HAND_PIPELINE;
        var textures =
            new ArrayList<>(
                List.of(
                    new PreparedRenderType.Texture(
                        "Sampler0",
                        background.view,
                        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)),
                    new PreparedRenderType.Texture(
                        "Sampler1",
                        noise.getTextureView(),
                        RenderSystem.getSamplerCache().getRepeat(FilterMode.LINEAR)),
                    new PreparedRenderType.Texture(
                        "Sampler2", color.getTextureView(), color.getSampler()),
                    new PreparedRenderType.Texture(
                        "PortalScene",
                        scene == null ? background.view : scene.target().getColorTextureView(),
                        RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR))));
        if (depthTextures != null)
          Collections.addAll(textures, depthTextures.world(), depthTextures.hand());
        var surface =
            new PreparedRenderType(
                "Portal surface", pipeline, null,
                RenderSystem.getDynamicUniforms()
                    .writeTransform(
                        RenderSystem.getModelViewMatrixCopy(),
                        PortalSurfaceMesh.surfaceColor(endpoint, submit.camera, rgb),
                        new Vector3f(submit.open, staticAmount, submit.time),
                        PortalSurfaceMesh.surfaceTextureTransform(
                            basis, scene == null ? null : scene.uvTransform(), tintedRim,
                            MinecraftRenderAccess.zeroToOneDepth())),
                new com.mojang.blaze3d.systems.ScissorState(
                    RenderSystem.getScissorStateForRenderTypeDraws()),
                textures);
        var geometry =
            staged.appendDraw(DefaultVertexFormat.POSITION_TEX_COLOR, PrimitiveTopology.TRIANGLES);
        PortalSurfaceMesh.write(mesh, staged.getVertexBuilder(geometry));
        draws.add(new PreparedDraw(surface, geometry, null));
      }
      if (submit.particles.isEmpty()) continue;
      Vec3 plane = endpoint.center().subtract(submit.camera);
      Vec3 center = plane.add(endpoint.normal().scale(PortalSurfaceMesh.NORMAL_OFFSET));
      var batches = submit.particles;
      if (ModResourceReload.bundledPortalParticleTransform()) {
        if (viewProjection == null)
          viewProjection = PortalSceneManager.surfaceProjection().mul(RenderSystem.getModelViewMatrixCopy());
        batches = surfaces.visibleParticles(batches, viewProjection, basis, center, submit.open);
        if (batches.isEmpty()) continue;
      }
      var transform =
          RenderSystem.getDynamicUniforms()
              .writeTransform(
                  RenderSystem.getModelViewMatrixCopy(),
                  new Vector4f(1),
                  new Vector3f((float) center.x, (float) center.y, (float) center.z),
                  PortalSurfaceMesh.particleTextureTransform(
                      basis, plane, submit.open, submit.active, MinecraftRenderAccess.zeroToOneDepth()));
      for (var batch : batches) {
        var texture = context.textureManager().getTexture(batch.texture());
        List<PreparedRenderType.Texture> bindings = new ArrayList<>();
        bindings.add(
            new PreparedRenderType.Texture(
                "Sampler0", texture.getTextureView(), texture.getSampler()));
        boolean postRefraction = batch.refract() && nativeOit;
        if (batch.refract() && !postRefraction) {
          if (background == null) background = prepareBackground();
          backgroundRegion =
              PortalScreenRegion.full(background.texture.getWidth(0), background.texture.getHeight(0));
          bindings.add(
              new PreparedRenderType.Texture(
                  "Sampler1",
                  background.view,
                  RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR)));
        }
        var pipelines = batch.refract() ? REFRACTION
            : batch.additive() ? TINTED_PARTICLES : TRANSLUCENT_PARTICLES;
        var particles =
            new PreparedRenderType(
                "Portal particles", postRefraction ? OitPortalRefraction.WAVE : pipelines.classic,
                postRefraction ? null : pipelines.oit,
                transform,
                new com.mojang.blaze3d.systems.ScissorState(
                    RenderSystem.getScissorStateForRenderTypeDraws()),
                bindings);
        if (batch.persistentKey() != null) {
          // Keep the shared index format stable after the staged draws have captured it.
          RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS)
              .requestIndexCount(batch.vertices().size() / 4 * 6);
          if (oit) updateParticleGeometry(batch);
          draws.add(new PreparedDraw(particles, null, batch));
        } else {
          var geometry =
              staged.appendDraw(DefaultVertexFormat.POSITION_TEX_COLOR, PrimitiveTopology.QUADS);
          batch.write(staged.getVertexBuilder(geometry));
          draws.add(new PreparedDraw(particles, geometry, null));
        }
      }
    }
    groups.add(new PreparedGroup(draws, background, backgroundRegion, solid));
  }

  @Override
  public void finishPrepare(FeatureFrameContext context) {
    if (groups.isEmpty() || !Minecraft.getInstance().gameRenderer.useImprovedTransparency()) return;
    RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).resizeToRequestedIndexCount();
    if (groups.stream().anyMatch(group -> !group.solid && (group.backgroundRegion != null
        || group.draws.stream().anyMatch(draw -> draw.renderType.pipeline() == OitPortalRefraction.WAVE)))) {
      PortalLevelDraws.beforeOit(() -> setupOit(context.stagedVertexBuffer()));
    }
  }

  private void setupOit(StagedVertexBuffer staged) {
    var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
    var color = target.getColorTextureView();
    Background background = null;
    PortalScreenRegion region = null;
    List<OitPortalRefraction.Wave> waves = new ArrayList<>();
    for (var group : groups) {
      if (group.solid) continue;
      for (var draw : group.draws) {
        if (draw.renderType.pipeline() != OitPortalRefraction.WAVE) continue;
        var geometry = draw.particles == null ? staged.getExecuteInfo(draw.geometry)
            : particleGeometry.get(draw.particles.persistentKey()).info();
        if (geometry != null) waves.add(new OitPortalRefraction.Wave(draw.renderType, geometry));
      }
      if (group.backgroundRegion != null) {
        background = group.background;
        region = group.backgroundRegion.union(region);
      }
    }
    if (region != null) copyBackground(background, color.texture(), region);
    if (!waves.isEmpty()) PortalLevelDraws.captureRefraction(target, waves);
  }

  private ParticleGeometry updateParticleGeometry(PortalParticleMesh.Batch batch) {
    var geometry = particleGeometry.computeIfAbsent(batch.persistentKey(), ignored -> new ParticleGeometry());
    geometry.update(batch, particleStorage);
    return geometry;
  }

  private Background prepareBackground() {
    var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
    var source = target.getColorTexture();
    var background = backgrounds.get(target);
    if (background == null || background.source != source) {
      if (background != null) background.close();
      background = new Background(source);
      backgrounds.put(target, background);
    }
    return background;
  }

  @Override
  public void executeGroup(
      FeatureFrameContext context, OitStage stage, RenderPass pass, int groupIndex,
      List<Submit> submits, boolean strictlyOrdered) {
    if (IrisShaders.shadowPass()) return;
    var group = groups.get(groupIndex);
    if (group.draws.isEmpty()) return;
    if (stage != null) {
      for (var draw : group.draws) {
        if (draw.renderType.oitPipelineSet() == null) continue;
        var geometry = draw.particles == null
            ? context.stagedVertexBuffer().getExecuteInfo(draw.geometry)
            : particleGeometry.get(draw.particles.persistentKey()).info();
        if (geometry != null) draw.renderType.drawFromBufferOit(geometry, stage, pass);
      }
      return;
    }
    var draws = new ArrayList<SurfaceDraw>(group.draws.size());
    for (var draw : group.draws) {
      var geometry =
          draw.particles == null
              ? context.stagedVertexBuffer().getExecuteInfo(draw.geometry)
              : null;
      draws.add(new SurfaceDraw(draw.renderType, geometry, draw.particles));
    }
    Runnable render = () -> executeSurfaces(group, draws);
    if (IrisShaders.active()) IrisEffectTarget.deferDraw(render);
    else if (group.solid) PortalLevelDraws.solid(render);
    else PortalLevelDraws.afterTerrain(render);
  }

  private record SurfaceDraw(
      PreparedRenderType renderType,
      StagedVertexBuffer.ExecuteInfo geometry,
      PortalParticleMesh.Batch particles) {}

  @SuppressWarnings("try")
  private void executeSurfaces(PreparedGroup group, List<SurfaceDraw> draws) {
    try (var ignored = IrisEffectTarget.begin()) {
      drawSurfaces(group, draws);
    }
  }

  private void drawSurfaces(PreparedGroup group, List<SurfaceDraw> draws) {
    var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
    var color = IrisEffectTarget.color(target);
    var depth = IrisEffectTarget.depth(target);
    if (group.backgroundRegion != null)
      copyBackground(group.background, color.texture(), group.backgroundRegion);
    // Upload persistent ribbons before opening the pass. Texture copies and buffer uploads
    // cannot be encoded inside it. All draws in this group use the same attachments.
    for (int i = 0; i < draws.size(); i++) {
      var draw = draws.get(i);
      if (draw.particles != null)
        draws.set(i, new SurfaceDraw(draw.renderType, updateParticleGeometry(draw.particles).info(), null));
    }
    try (var pass = RenderSystem.getDevice().createCommandEncoder().createRenderPass(
        () -> "Portal surfaces", color, Optional.empty(), depth, OptionalDouble.empty())) {
      for (var draw : draws) {
        if (draw.geometry == null) continue;
        var type = draw.renderType;
        var pipeline = IrisEffectTarget.pipeline(type.pipeline(), color.texture().getFormat());
        if (pipeline != type.pipeline())
          type = new PreparedRenderType(
              type.name(), pipeline, null, type.dynamicTransforms(), type.scissorState(), type.textures());
        type.drawFromBuffer(draw.geometry, pass);
      }
    }
  }

  private static void copyBackground(Background background, GpuTexture source, PortalScreenRegion region) {
    if (source.getWidth(0) != background.texture.getWidth(0)
        || source.getHeight(0) != background.texture.getHeight(0))
      region = PortalScreenRegion.full(source.getWidth(0), source.getHeight(0));
    RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(
        source, background.texture, 0, region.x(), region.y(),
        region.x(), region.y(), region.width(), region.height());
  }

  @Override
  public void finishExecute(FeatureFrameContext context) {
    groups.clear();
  }

  @Override
  public void close() {
    releaseBackgrounds();
    particleGeometry.values().forEach(ParticleGeometry::close);
    particleGeometry.clear();
    particleBuffers.forEach(GpuBuffer::close);
    particleBuffers.clear();
    particleStorage.close();
    groups.clear();
    INSTANCES.remove(this);
  }
}
