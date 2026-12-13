package dev.portalix.client.gun.model;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.portalix.PortalixMod;
import dev.portalix.item.PortalixVariant;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.*;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Draws the original skinned Portalix gun meshes using the 1.20.1 buffered item renderer. */
public final class GunItemRenderer extends BlockEntityWithoutLevelRenderer {
  private static GunItemRenderer renderer;
  private static long actionTime;
  private static String action = "idle";
  private static java.util.UUID equipped;
  private static boolean carrying;

  public static void animate(String clip) {
    action = clip;
    actionTime = System.nanoTime();
  }

  public static void equipped(ItemStack stack) {
    var tag = stack.getTag();
    var id = tag != null && tag.hasUUID("gun_id") ? tag.getUUID("gun_id") : null;
    boolean holding = tag != null && tag.getBoolean("carrying");
    if (!java.util.Objects.equals(id, equipped)) {
      equipped = id;
      if (id != null) {
        animate("draw");
        Minecraft.getInstance().player.playSound(dev.portalix.item.ModItems.sound("draw"), .35f, 1);
      }
    } else if (holding != carrying) {
      animate(holding ? "idle_to_carrying" : "carrying_to_idle");
    }
    carrying = holding;
  }

  public static GunItemRenderer instance() {
    if (renderer == null) renderer = new GunItemRenderer();
    return renderer;
  }

  private final Mesh world = new Mesh("world");
  private final Mesh view = new Mesh("view");

  private GunItemRenderer() {
    super(
        Minecraft.getInstance().getBlockEntityRenderDispatcher(),
        Minecraft.getInstance().getEntityModels());
  }

  private static final class Mesh {
    final GunModelAsset asset;
    final List<float[]> triangles = new ArrayList<>();
    final Matrix4f[] globals;
    final Matrix4f[] skin;
    final Vector3f grip = new Vector3f();
    String lastClip;
    int lastFrame = -1;

    Mesh(String name) {
      asset = GunModelLoader.load(name);
      globals = new Matrix4f[asset.parents().length];
      skin = new Matrix4f[globals.length];
      for (int i = 0; i < skin.length; i++) {
        skin[i] = new Matrix4f();
        globals[i] = new Matrix4f();
      }
      for (var group : asset.groups()) triangles.add(new float[group.vertices().length / 14 * 8]);
    }

    void sample(String clip, float seconds) {
      var frames = asset.clips().get(clip);
      int frame = Math.min(frames.length - 1, (int) (seconds * asset.animationFps()));
      if (clip.equals(lastClip) && frame == lastFrame) return;
      var pose = frames[frame];
      for (int i = 0; i < skin.length; i++) {
        int k = i * 7;
        var local =
            globals[i].translationRotate(
                pose[k],
                pose[k + 1],
                pose[k + 2],
                pose[k + 3],
                pose[k + 4],
                pose[k + 5],
                pose[k + 6]);
        int parent = asset.parents()[i];
        if (parent >= 0) globals[parent].mul(local, local);
        local.mul(asset.inverseBind()[i], skin[i]);
      }
      for (int i = 0; i < triangles.size(); i++)
        GunVertexSkinning.skin(asset.groups().get(i).vertices(), skin, triangles.get(i));
      globals[asset.gripBone()].getTranslation(grip);
      grip.set(-grip.x, grip.z, grip.y);
      lastClip = clip;
      lastFrame = frame;
    }
  }

  @Override
  public void renderByItem(
      ItemStack stack,
      ItemDisplayContext context,
      PoseStack pose,
      MultiBufferSource buffers,
      int light,
      int overlay) {
    boolean first = context.firstPerson();
    var mesh = first ? view : world;
    var variant = PortalixVariant.of(stack);
    var asset = mesh.asset;
    float elapsed = (System.nanoTime() - actionTime) * 1e-9f;
    var frames = first ? asset.clips().get(action) : null;
    if (frames != null && elapsed * asset.animationFps() < frames.length)
      mesh.sample(action, elapsed);
    else {
      boolean held = stack.hasTag() && stack.getTag().getBoolean("carrying");
      String idle =
          held
              ? "idle_carrying"
              : first && Minecraft.getInstance().player.isSprinting() ? "lowidle" : "idle";
      if (!asset.clips().containsKey(idle)) idle = "idle";
      int length = asset.clips().get(idle).length;
      float time = (float) ((System.nanoTime() * 1e-9) % (length / asset.animationFps()));
      mesh.sample(idle, time);
    }
    var display =
        context == ItemDisplayContext.GUI
            ? GunPose.ICON
            : context == ItemDisplayContext.GROUND
                ? GunPose.GROUND
                : first
                    ? GunPose.HAND
                    : context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                            || context == ItemDisplayContext.THIRD_PERSON_RIGHT_HAND
                        ? GunPose.WORLD_HAND
                        : GunPose.ITEM;
    pose.pushPose();
    pose.mulPoseMatrix(
        asset.presentation()
            .get(display)[
            (context == ItemDisplayContext.FIRST_PERSON_LEFT_HAND
                    || context == ItemDisplayContext.THIRD_PERSON_LEFT_HAND)
                ? 1
                : 0]);
    if (display == GunPose.WORLD_HAND) {
      var off = asset.gripOffset();
      pose.translate(off.x - mesh.grip.x, off.y - mesh.grip.y, off.z - mesh.grip.z);
    }
    for (int i = 0; i < asset.groups().size(); i++) {
      var group = asset.groups().get(i);
      if (group.material().toLowerCase(java.util.Locale.ROOT).contains("potat")
          && !variant.potato()) continue;
      String name = group.texture();
      if (name.equals("w_portalix_faces") || name.equals("v_portalix_faces"))
        name += variant.skin();
      var tex = PortalixMod.id("textures/model/" + name + ".png");
      var out =
          buffers.getBuffer(
              group.mode() == GunModelAsset.MaterialMode.ADDITIVE
                  ? RenderType.entityTranslucent(tex)
                  : RenderType.entitySolid(tex));
      var vertices = mesh.triangles.get(i);
      for (int t = 0; t < vertices.length; t += 24) {
        // Entity render types consume quads. Repeat the last triangle vertex for a degenerate
        // fourth corner.
        for (int n = 0; n < 4; n++) {
          int v = t + 8 * Math.min(n, 2);
          out.vertex(pose.last().pose(), vertices[v], vertices[v + 1], vertices[v + 2])
              .color(255, 255, 255, 255)
              .uv(vertices[v + 6], vertices[v + 7])
              .overlayCoords(overlay)
              .uv2(light)
              .normal(pose.last().normal(), vertices[v + 3], vertices[v + 4], vertices[v + 5])
              .endVertex();
        }
      }
    }
    pose.popPose();
  }
}
