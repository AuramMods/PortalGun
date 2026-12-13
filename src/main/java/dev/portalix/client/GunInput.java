package dev.portalix.client;

import com.mojang.blaze3d.systems.RenderSystem;
import dev.portalix.PortalixMod;
import dev.portalix.client.gun.model.GunItemRenderer;
import dev.portalix.item.PortalixVariant;
import dev.portalix.network.GunNetwork;
import dev.portalix.network.GunNetwork.Action;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.InteractionHand;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RenderGuiOverlayEvent;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

@Mod.EventBusSubscriber(modid = PortalixMod.ID, value = Dist.CLIENT)
public final class GunInput {
  private static final KeyMapping GRAB =
      new KeyMapping("key.portalix.grab", GLFW.GLFW_KEY_F, "key.category.portalix.controls");
  private static final KeyMapping RESET =
      new KeyMapping("key.portalix.reset", GLFW.GLFW_KEY_R, "key.category.portalix.controls");

  @Mod.EventBusSubscriber(
      modid = PortalixMod.ID,
      value = Dist.CLIENT,
      bus = Mod.EventBusSubscriber.Bus.MOD)
  public static class Keys {
    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent e) {
      e.register(GRAB);
      e.register(RESET);
    }
  }

  private static int nextFire;
  private static boolean waitForRelease;

  private static void fire(Minecraft mc, boolean secondary) {
    if (waitForRelease || mc.player.tickCount < nextFire) return;
    nextFire = mc.player.tickCount + dev.portalix.gun.GunFireTiming.CLIENT_REPEAT_TICKS;
    var tag = mc.player.getMainHandItem().getTag();
    waitForRelease = tag != null && tag.getBoolean("carrying");
    GunNetwork.send(secondary ? Action.SECONDARY : Action.PRIMARY);
    if (!waitForRelease)
      GunItemRenderer.animate(tag != null && tag.contains("drying_since") ? "dryfire" : "fire1");
  }

  @SubscribeEvent
  public static void input(InputEvent.InteractionKeyMappingTriggered e) {
    var mc = Minecraft.getInstance();
    if (mc.player == null
        || !PortalixMod.isPortalix(mc.player.getMainHandItem())
        || (!e.isAttack() && !e.isUseItem())) return;
    e.setCanceled(true);
    e.setSwingHand(false);
    if (e.getHand() == InteractionHand.MAIN_HAND) {
      fire(mc, e.isUseItem());
    }
  }

  @SubscribeEvent
  public static void tick(TickEvent.ClientTickEvent e) {
    if (e.phase != TickEvent.Phase.START) return;
    var mc = Minecraft.getInstance();
    PortalHum.update(mc);
    boolean holding =
        mc.player != null
            && mc.screen == null
            && PortalixMod.isPortalix(mc.player.getMainHandItem());
    GunItemRenderer.equipped(
        holding ? mc.player.getMainHandItem() : net.minecraft.world.item.ItemStack.EMPTY);
    if (!holding || (!mc.options.keyAttack.isDown() && !mc.options.keyUse.isDown())) {
      waitForRelease = false;
      nextFire = 0;
    } else if (mc.player.tickCount >= nextFire) {
      fire(mc, !mc.options.keyAttack.isDown());
    }
    while (GRAB.consumeClick())
      if (holding) {
        if (mc.options.keySwapOffhand.getKey().equals(GRAB.getKey()))
          mc.options.keySwapOffhand.consumeClick();
        GunNetwork.send(Action.GRAB);
      }
    while (RESET.consumeClick())
      if (holding) {
        GunNetwork.send(Action.RESET);
        GunItemRenderer.animate("fizzle");
      }
  }

  @SubscribeEvent
  public static void logout(net.minecraftforge.client.event.ClientPlayerNetworkEvent.LoggingOut e) {
    dev.portalix.network.PortalEndpoints.clearClient();
  }

  @SubscribeEvent
  public static void hand(net.minecraftforge.client.event.RenderHandEvent e) {
    var player = Minecraft.getInstance().player;
    if (player == null || !PortalixMod.isPortalix(player.getMainHandItem())) return;
    e.setCanceled(true);
    if (e.getHand() == InteractionHand.MAIN_HAND) {
      var context =
          player.getMainArm() == net.minecraft.world.entity.HumanoidArm.LEFT
              ? net.minecraft.world.item.ItemDisplayContext.FIRST_PERSON_LEFT_HAND
              : net.minecraft.world.item.ItemDisplayContext.FIRST_PERSON_RIGHT_HAND;
      GunItemRenderer.instance()
          .renderByItem(
              player.getMainHandItem(),
              context,
              e.getPoseStack(),
              e.getMultiBufferSource(),
              e.getPackedLight(),
              net.minecraft.client.renderer.texture.OverlayTexture.NO_OVERLAY);
    }
  }

  @SubscribeEvent
  public static void reticle(RenderGuiOverlayEvent.Pre e) {
    if (e.getOverlay() != VanillaGuiOverlay.CROSSHAIR.type()
        || !dev.portalix.GunClientConfig.CROSSHAIR.get()) return;
    var mc = Minecraft.getInstance();
    if (mc.player == null || mc.options.hideGui || !mc.options.getCameraType().isFirstPerson())
      return;
    var stack = mc.player.getMainHandItem();
    if (!PortalixMod.isPortalix(stack)) return;
    int mask = stack.hasTag() ? stack.getTag().getInt("portal_mask") : 0;
    String palette = PortalixVariant.of(stack).palette();
    e.setCanceled(true);
    var gui = e.getGuiGraphics();
    var pose = gui.pose();
    pose.pushPose();
    pose.translate(gui.guiWidth() / 2, gui.guiHeight() / 2, 0);
    // At GUI scale 1, keep the thin outlines within the texture's 2x2 filtering footprint.
    float scale = Math.max(1 / 3.0F, 0.5F / (float) mc.getWindow().getGuiScale());
    pose.scale(scale, scale, 1);
    RenderSystem.enableBlend();
    RenderSystem.defaultBlendFunc();
    // Sprites 0/1 are the primary/secondary outlines; 2/3 are their filled counterparts.
    drawArc(gui, palette, (mask & 1) == 0 ? 0 : 2, -30, -42);
    drawArc(gui, palette, (mask & 2) == 0 ? 1 : 3, -18, -22);
    RenderSystem.disableBlend();
    pose.popPose();
  }

  private static void drawArc(GuiGraphics gui, String palette, int sprite, int x, int y) {
    var texture = PortalixMod.id("textures/gui/" + palette + "/reticle_" + sprite + ".png");
    gui.blit(texture, x, y, 0, 0, 48, 64, 48, 64);
  }
}
