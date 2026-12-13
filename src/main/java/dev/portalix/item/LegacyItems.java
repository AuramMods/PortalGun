package dev.portalix.item;

import dev.portalix.PortalixMod;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.MissingMappingsEvent;

@Mod.EventBusSubscriber(modid = PortalixMod.ID)
public final class LegacyItems {
  @SubscribeEvent
  public static void remap(MissingMappingsEvent e) {
    for (var missing : e.getMappings(ForgeRegistries.Keys.ITEMS, PortalixMod.ID)) {
      String old = missing.getKey().getPath();
      String next;
      if (old.equals("portalix_shell")) next = "portal_gun_shell";
      else if (old.equals("portalix")) next = "portal_gun";
      else if (old.endsWith("_portalix")) next = old.substring(0, old.length() - 7) + "portal_gun";
      else continue;
      var target = PortalixMod.id(next);
      if (ForgeRegistries.ITEMS.containsKey(target))
        missing.remap(ForgeRegistries.ITEMS.getValue(target));
    }
  }
}
