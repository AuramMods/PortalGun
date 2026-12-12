package dev.portalix.client;

import dev.portalix.PortalixMod;
import dev.portalix.client.gun.model.GunMaterialTypes;
import dev.portalix.client.gun.model.GunModels;
import dev.portalix.client.particle.ParticleMaterialLibrary;
import dev.portalix.client.particle.SourceParticleSystem;
import dev.portalix.client.platform.ClientPlatform;
import dev.portalix.client.portal.scene.PortalSceneManager;
import dev.portalix.client.render.ParticleRenderTypes;
import dev.portalix.resource.ModAssetLoader;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimplePreparableReloadListener;
import net.minecraft.util.profiling.ProfilerFiller;

public final class ModResourceReload extends SimplePreparableReloadListener<Void> {
  private static boolean bundledPortalShaders;
  private static boolean bundledParticleShaders;
  private static boolean bundledPortalRefraction;
  private static boolean bundledPortalParticleTransform;

  private ModResourceReload() {}

  static void register() {
    ClientPlatform.INSTANCE.registerReloadListener(PortalixMod.id("resources"), new ModResourceReload());
  }

  static void load() {
    ParticleRenderTypes.clear();
    GunMaterialTypes.clear();
    GunModels.load();
    ParticleMaterialLibrary.reloadRenderers();
  }

  public static boolean bundledPortalShaders() {
    return bundledPortalShaders;
  }

  public static boolean bundledParticleShaders() {
    return bundledParticleShaders;
  }

  public static boolean bundledPortalParticleTransform() {
    return bundledPortalParticleTransform;
  }

  public static boolean bundledPortalRefraction() {
    return bundledPortalRefraction;
  }

  static boolean bundledShaders(ResourceManager resources, String... paths) {
    for (String path : paths) {
      var resource = resources.getResource(PortalixMod.id(path)).orElse(null);
      if (resource == null) return false;
      try (var active = resource.open();
          var bundled = ModAssetLoader.open("/assets/portalix/" + path)) {
        if (!matchesBundled(active, bundled)) return false;
      } catch (IOException ignored) {
        return false;
      }
    }
    return true;
  }

  static boolean matchesBundled(InputStream active, InputStream bundled) throws IOException {
    byte[] expected = bundled.readAllBytes();
    return Arrays.equals(active.readNBytes(expected.length), expected) && active.read() == -1;
  }

  private static void checkShaders(ResourceManager resources) {
    // The bounded render passes depend on the bundled shaders' sampling and transforms.
    boolean sharedShaders = VanillaShaderResources.matches(resources,
        "shaders/include/projection.glsl", "shaders/include/dynamictransforms.glsl")
        && bundledShaders(resources, "shaders/include/color_space.glsl");
    boolean vanillaScreenQuad = VanillaShaderResources.matches(resources, "shaders/core/screenquad.vsh");
    bundledParticleShaders = sharedShaders
        && vanillaScreenQuad
        && bundledShaders(resources, "shaders/core/source_particle.vsh",
            "shaders/core/source_particle.fsh", "shaders/core/shot_light_composite.fsh");
    bundledPortalParticleTransform = sharedShaders && bundledShaders(resources, "shaders/core/portal_particle.vsh");
    bundledPortalRefraction = sharedShaders && VanillaShaderResources.bundledPortalRefraction(resources);
    bundledPortalShaders = sharedShaders
        && bundledShaders(resources, "shaders/core/portal.fsh", "shaders/core/portal.vsh",
            "shaders/include/portal_vertex.glsl", "shaders/include/source_portal.glsl");
  }

  @Override
  protected Void prepare(ResourceManager resources, ProfilerFiller profiler) {
    SourceParticleSystem.loadResources();
    return null;
  }

  @Override
  protected void apply(Void prepared, ResourceManager resources, ProfilerFiller profiler) {
    PortalSceneManager.clear();
    checkShaders(resources);
    load();
    var textures = Minecraft.getInstance().getTextureManager();
    var portalixTextures = resources.listResources("textures", id ->
        id.getNamespace().equals(PortalixMod.MOD_ID)
            && !id.getPath().startsWith("textures/model/")
            && id.getPath().endsWith(".png"));
    for (var id : portalixTextures.keySet()) textures.getTexture(id);
    GunModels.view().warmup();
    GunModels.world().warmup();
  }
}
