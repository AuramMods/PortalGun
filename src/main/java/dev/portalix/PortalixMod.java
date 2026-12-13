package dev.portalix;

import dev.portalix.item.ModItems;
import dev.portalix.item.PortalixItem;
import dev.portalix.network.GunNetwork;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@Mod(PortalixMod.ID)
public final class PortalixMod {
  public static final String ID = "portalix";

  public PortalixMod() {
    ModItems.register(FMLJavaModLoadingContext.get().getModEventBus());
    GunNetwork.register();
    net.minecraftforge.fml.ModLoadingContext.get()
        .registerConfig(net.minecraftforge.fml.config.ModConfig.Type.CLIENT, GunClientConfig.SPEC);
  }

  public static ResourceLocation id(String path) {
    return new ResourceLocation(ID, path);
  }

  public static boolean isPortalix(ItemStack stack) {
    return stack.getItem() instanceof PortalixItem;
  }
}
