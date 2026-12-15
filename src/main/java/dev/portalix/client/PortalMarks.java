package dev.portalix.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.portalix.PortalixMod;
import dev.portalix.network.PortalEndpoints;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = PortalixMod.ID, value = Dist.CLIENT)
public final class PortalMarks {
  // Four columns of animation frames, with four rows for each of the three layers.
  private static final float FRAME_HEIGHT = 1f / 12;
  private static final RenderType DECAL =
      RenderType.entityTranslucentEmissive(PortalixMod.id("textures/portal/endpoints.png"), false);

  @SubscribeEvent
  public static void render(RenderLevelStageEvent event) {
    if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return;
    var mc = Minecraft.getInstance();
    if (mc.level == null || PortalEndpoints.clientMarks().isEmpty()) return;
    var eye = event.getCamera().getPosition();
    var pose = event.getPoseStack().last();
    var buffers = mc.renderBuffers().bufferSource();
    var out = buffers.getBuffer(DECAL);
    int frame = (int) ((mc.level.getGameTime() / 3) % 16);
    float u = (frame % 4) * .25f, v = (frame / 4) * FRAME_HEIGHT;
    for (var mark : PortalEndpoints.renderedMarks()) {
      var face = mark.face();
      if (face.dimension() != mc.level.dimension()) continue;
      var normal = face.normal();
      var center = face.center().subtract(eye);
      if (center.dot(normal) >= 0 || !mc.level.hasChunkAt(BlockPos.containing(face.center())))
        continue;
      center = center.add(normal.scale(.006));
      var right = face.right().scale(face.width() / 2 + .08);
      var up = face.up().scale(face.height() / 2 + .08);
      var quad =
          new Quad(
              center.subtract(right).subtract(up),
              center.add(right).subtract(up),
              center.add(right).add(up),
              center.subtract(right).add(up),
              normal);
      quad.draw(out, pose, mark.color(), u, v + (mark.exit() == null ? 0 : 4 * FRAME_HEIGHT));
      // Mix the gun color with white for narrow highlights that also read on dark blocks.
      int glint = ((mark.color() & 0xfefefe) >>> 1) + 0x7f7f7f;
      quad.draw(out, pose, glint, u, v + 8 * FRAME_HEIGHT);
    }
    buffers.endBatch(DECAL);
  }

  private record Quad(Vec3 bl, Vec3 br, Vec3 tr, Vec3 tl, Vec3 normal) {
    void draw(VertexConsumer out, PoseStack.Pose pose, int color, float u, float v) {
      vertex(out, pose, bl, normal, color, u, v + FRAME_HEIGHT);
      vertex(out, pose, br, normal, color, u + .25f, v + FRAME_HEIGHT);
      vertex(out, pose, tr, normal, color, u + .25f, v);
      vertex(out, pose, tl, normal, color, u, v);
    }
  }

  private static void vertex(
      VertexConsumer out, PoseStack.Pose pose, Vec3 p, Vec3 n, int rgb, float u, float v) {
    out.vertex(pose.pose(), (float) p.x, (float) p.y, (float) p.z)
        .color(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, 255)
        .uv(u, v)
        .overlayCoords(OverlayTexture.NO_OVERLAY)
        .uv2(LightTexture.FULL_BRIGHT)
        .normal(pose.normal(), (float) n.x, (float) n.y, (float) n.z)
        .endVertex();
  }
}
