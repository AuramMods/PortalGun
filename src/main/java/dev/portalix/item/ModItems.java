package dev.portalix.item;

import dev.portalix.PortalixMod;
import dev.portalix.resource.ModAssetLoader;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraftforge.event.BuildCreativeModeTabContentsEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;

public final class ModItems {
  private static final DeferredRegister<Item> ITEMS =
      DeferredRegister.create(ForgeRegistries.ITEMS, PortalixMod.ID);
  private static final DeferredRegister<SoundEvent> SOUNDS =
      DeferredRegister.create(Registries.SOUND_EVENT, PortalixMod.ID);
  private static final DeferredRegister<RecipeSerializer<?>> RECIPES =
      DeferredRegister.create(Registries.RECIPE_SERIALIZER, PortalixMod.ID);
  public static final RegistryObject<RecipeSerializer<?>> UPGRADE =
      RECIPES.register("gun_upgrade", GunUpgradeRecipe.Serializer::new);
  private static final Map<String, RegistryObject<SoundEvent>> soundEvents = new LinkedHashMap<>();
  public static final RegistryObject<Item> AI_MODULE = part("ai_module");

  private static RegistryObject<Item> part(String id) {
    return ITEMS.register(id, () -> new Item(new Item.Properties()));
  }

  public static void register(IEventBus bus) {
    for (var v : PortalixVariant.values())
      ITEMS.register(v.itemId().getPath(), () -> new PortalixItem(v));
    for (String part :
        new String[] {
          "control_board",
          "portal_core",
          "portal_gun_shell",
          "miniature_black_hole",
          "cooling_unit",
          "potatos"
        }) part(part);
    for (String name : ModAssetLoader.json("/assets/portalix/sounds.json").keySet())
      soundEvents.put(
          name,
          SOUNDS.register(name, () -> SoundEvent.createVariableRangeEvent(PortalixMod.id(name))));
    ITEMS.register(bus);
    SOUNDS.register(bus);
    RECIPES.register(bus);
    bus.addListener(ModItems::fillTab);
  }

  private static void fillTab(BuildCreativeModeTabContentsEvent event) {
    for (var item : ITEMS.getEntries()) {
      var tab =
          item.get() instanceof PortalixItem
              ? CreativeModeTabs.TOOLS_AND_UTILITIES
              : CreativeModeTabs.INGREDIENTS;
      if (event.getTabKey().equals(tab)) event.accept(item.get());
    }
  }

  public static SoundEvent sound(String key) {
    return soundEvents.get(key).get();
  }
}
