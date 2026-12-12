package dev.portalix.item;

import dev.portalix.PortalixMod;
import dev.portalix.platform.RegistryPlatform;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;

public final class ModItems {
  private static final Map<PortalixVariant, Supplier<Item>> GUNS = registerGuns();
  public static final Supplier<Item> CONTROL_BOARD = register("control_board");
  public static final Supplier<Item> PORTAL_CORE = register("portal_core");
  public static final Supplier<Item> PORTAL_GUN_SHELL = register("portal_gun_shell");
  public static final Supplier<Item> MINIATURE_BLACK_HOLE = register("miniature_black_hole");
  public static final Supplier<Item> COOLING_UNIT = register("cooling_unit");
  public static final Supplier<Item> AI_MODULE = register("ai_module");
  public static final Supplier<Item> POTATOS = register("potatos");

  private ModItems() {}

  public static Item gun(PortalixVariant variant) {
    return GUNS.get(variant).get();
  }

  private static Map<PortalixVariant, Supplier<Item>> registerGuns() {
    var guns = new EnumMap<PortalixVariant, Supplier<Item>>(PortalixVariant.class);
    for (PortalixVariant variant : PortalixVariant.values()) {
      var id = variant.itemId();
      var key = ResourceKey.create(Registries.ITEM, id);
      guns.put(variant, RegistryPlatform.INSTANCE.register(Registries.ITEM, id,
          () -> new PortalixItem(new Item.Properties().setId(key).stacksTo(1), variant)));
    }
    return guns;
  }

  private static Supplier<Item> register(String name) {
    var id = PortalixMod.id(name);
    return RegistryPlatform.INSTANCE.register(Registries.ITEM, id, () -> new Item(
        new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id))));
  }

  public static void initialize() {
    // Old stacks resolve to the current items and serialize with their new IDs on the next save.
    var platform = RegistryPlatform.INSTANCE;
    platform.addItemAlias(PortalixMod.id("portalix"), PortalixVariant.STANDARD.itemId());
    platform.addItemAlias(PortalixMod.id("potato_portalix"), PortalixVariant.POTATO.itemId());
    platform.addItemAlias(PortalixMod.id("orange_portalix"), PortalixVariant.ORANGE.itemId());
    platform.addItemAlias(PortalixMod.id("blue_portalix"), PortalixVariant.BLUE.itemId());
    platform.addItemAlias(PortalixMod.id("green_portalix"), PortalixVariant.GREEN.itemId());
    platform.addItemAlias(PortalixMod.id("amethyst_portalix"), PortalixVariant.AMETHYST.itemId());
    platform.addItemAlias(PortalixMod.id("neon_portalix"), PortalixVariant.NEON.itemId());
    platform.addItemAlias(PortalixMod.id("monochrome_portalix"), PortalixVariant.MONOCHROME.itemId());
    platform.addItemAlias(PortalixMod.id("portalix_shell"), PortalixMod.id("portal_gun_shell"));

    platform.appendItems(
        ResourceKey.create(
            Registries.CREATIVE_MODE_TAB, Identifier.withDefaultNamespace("tools_and_utilities")),
        List.copyOf(GUNS.values()));
    platform.appendItems(
        ResourceKey.create(
            Registries.CREATIVE_MODE_TAB, Identifier.withDefaultNamespace("ingredients")),
        List.of(CONTROL_BOARD, PORTAL_GUN_SHELL, PORTAL_CORE, MINIATURE_BLACK_HOLE,
            COOLING_UNIT, AI_MODULE, POTATOS));
  }
}
