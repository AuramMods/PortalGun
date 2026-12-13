package dev.portalix.qa;

import com.mojang.blaze3d.platform.InputConstants;
import dev.portalix.network.PortalEndpoints;
import java.io.IOException;
import java.nio.file.Files;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.lwjgl.glfw.GLFW;

/** Disposable-client input and readback for the Forge port's multiplayer regression scene. */
@Mod("portalixqa")
public final class PortalixQa {
  @Mod.EventBusSubscriber(modid = "portalixqa", value = Dist.CLIENT)
  public static class Client {
    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent e) throws IOException {
      var mc = Minecraft.getInstance();
      if (e.phase != TickEvent.Phase.END || mc.player == null) return;
      var root = mc.gameDirectory.toPath();
      var input = root.resolve("portalix-qa.input");
      if (!Files.isRegularFile(input)) return;
      String cmd = Files.readString(input).strip();
      Files.delete(input);
      String[] tokens = cmd.split(" ", 2);
      switch (tokens[0]) {
        case "primary" -> KeyMapping.click(mc.options.keyAttack.getKey());
        case "secondary" -> KeyMapping.click(mc.options.keyUse.getKey());
        case "grab" -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_F));
        case "reset" -> KeyMapping.click(InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_R));
        case "forward" -> mc.options.keyUp.setDown(Boolean.parseBoolean(tokens[1]));
        case "capture" -> {
          var file =
              root.resolve("portalix-qa-" + tokens[1].replaceAll("[^a-zA-Z0-9_-]", "") + ".png");
          try (var frame = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            frame.writeToFile(file);
          }
        }
        case "status" -> {}
        default -> throw new IllegalArgumentException(cmd);
      }
      var p = mc.player;
      Files.writeString(
          root.resolve("portalix-qa.status"),
          cmd
              + " "
              + p.position()
              + " routes="
              + PortalEndpoints.clientRoutes().size()
              + " item="
              + p.getMainHandItem()
              + " mask="
              + (p.getMainHandItem().hasTag()
                  ? p.getMainHandItem().getTag().getInt("portal_mask")
                  : 0)
              + " screen="
              + mc.screen
              + " hit="
              + mc.hitResult);
    }
  }
}
