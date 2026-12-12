package dev.portalix.test;

import static dev.portalix.test.ServerRegressionSuite.check;

import dev.portalix.PortalixMod;
import dev.portalix.item.ModItems;
import dev.portalix.item.PortalixIdentity;
import dev.portalix.item.PortalixVariant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;

final class ContentRegression {
  private ContentRegression() {}

  static void run(RegressionWorld world) {
    Item board = ModItems.CONTROL_BOARD.get();
    Item core = ModItems.PORTAL_CORE.get();
    Item cooling = ModItems.COOLING_UNIT.get();
    Item shell = ModItems.PORTAL_GUN_SHELL.get();
    Item blackHole = ModItems.MINIATURE_BLACK_HOLE.get();
    craft(world, board, Items.AIR, Items.COPPER_INGOT, Items.AIR,
        Items.REDSTONE, Items.QUARTZ, Items.REDSTONE, Items.AIR, Items.COPPER_INGOT, Items.AIR);
    craft(world, core, Items.IRON_INGOT, Items.GLASS, Items.IRON_INGOT,
        Items.QUARTZ, Items.ENDER_PEARL, Items.QUARTZ, Items.IRON_INGOT, board, Items.IRON_INGOT);
    craft(world, cooling, Items.IRON_INGOT, Items.COPPER_INGOT, Items.IRON_INGOT,
        Items.COPPER_INGOT, board, Items.COPPER_INGOT, Items.IRON_INGOT, Items.REDSTONE, Items.IRON_INGOT);
    craft(world, shell, Items.IRON_INGOT, Items.QUARTZ_BLOCK, Items.IRON_INGOT,
        Items.AIR, Items.GLASS, Items.AIR, Items.IRON_INGOT, Items.QUARTZ_BLOCK, Items.IRON_INGOT);
    craft(world, blackHole, Items.OBSIDIAN, Items.ENDER_PEARL, Items.OBSIDIAN,
        Items.ENDER_PEARL, Items.NETHER_STAR, Items.ENDER_PEARL, Items.OBSIDIAN, Items.ENDER_PEARL, Items.OBSIDIAN);
    Item gun = ModItems.gun(PortalixVariant.STANDARD);
    craft(world, gun, Items.AIR, cooling, Items.AIR, core, blackHole, shell, Items.AIR, board, Items.AIR);
    craftVariant(world, PortalixVariant.BLUE, DyeColor.CYAN, DyeColor.PURPLE);
    craftVariant(world, PortalixVariant.ORANGE, DyeColor.YELLOW, DyeColor.RED);
    craftVariant(world, PortalixVariant.GREEN, DyeColor.LIME, DyeColor.GREEN);
    craftVariant(world, PortalixVariant.AMETHYST, DyeColor.MAGENTA, DyeColor.PURPLE);
    craftVariant(world, PortalixVariant.NEON, DyeColor.CYAN, DyeColor.PINK);
    craftVariant(world, PortalixVariant.MONOCHROME, DyeColor.BLACK, DyeColor.WHITE);
    craft(world, ModItems.POTATOS.get(), ModItems.AI_MODULE.get(), Items.POTATO);
    upgrade(world, ModItems.gun(PortalixVariant.POTATO), ModItems.POTATOS.get());

    var identities = new HashSet<UUID>();
    for (PortalixVariant variant : PortalixVariant.values()) {
      var stack = new ItemStack(ModItems.gun(variant));
      check(stack.getMaxStackSize() == 1, "Portalixs must not stack");
      var identity = PortalixIdentity.ensure(stack);
      check(identities.add(identity), "Independent guns share an identity");
      check(identity.equals(PortalixIdentity.get(stack.copy())), "Copying an item lost its gun identity");
    }
    check(PortalixIdentity.get(new ItemStack(Items.IRON_INGOT)) == null, "An ordinary item became a portalix");
    var server = world.level.getServer();
    var advancement = server.getAdvancements().get(PortalixMod.id("recipes/control_board"));
    check(advancement != null, "The control board recipe advancement did not load");
    var recipe = server.getRecipeManager().byKey(ResourceKey.create(Registries.RECIPE, PortalixMod.id("control_board"))).orElseThrow();
    var progress = world.player.getAdvancements().getOrStartProgress(advancement);
    check(!progress.isDone(), "The recipe advancement was already granted before learning the recipe");
    world.player.awardRecipes(List.of(recipe));
    check(progress.isDone() && progress.getCriterion("has_the_recipe").isDone(),
        "Learning the control board recipe did not trigger its advancement");
    BuiltinLootRegression.run(world);
  }

  private static void craftVariant(RegressionWorld world, PortalixVariant variant,
      DyeColor first, DyeColor second) {
    upgrade(world, ModItems.gun(variant), ModItems.CONTROL_BOARD.get(),
        TestContent.dye(first), TestContent.dye(second));
  }

  private static void upgrade(RegressionWorld world, Item result, Item... materials) {
    var gun = new ItemStack(ModItems.gun(PortalixVariant.STANDARD));
    UUID identity = PortalixIdentity.ensure(gun);
    var name = Component.literal("Custom Portalix");
    gun.set(DataComponents.CUSTOM_NAME, name);
    var stacks = new ArrayList<ItemStack>();
    stacks.add(gun);
    for (Item material : materials) stacks.add(new ItemStack(material));
    var output = craft(world, result, stacks);
    check(identity.equals(PortalixIdentity.get(output)), "Upgrading a Portalix changed its identity");
    check(name.equals(output.get(DataComponents.CUSTOM_NAME)), "Upgrading a Portalix lost the custom name");
  }

  private static void craft(RegressionWorld world, Item result, Item... ingredients) {
    var stacks = new ArrayList<ItemStack>();
    for (Item item : ingredients) stacks.add(item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item));
    craft(world, result, stacks);
  }

  private static ItemStack craft(RegressionWorld world, Item result, List<ItemStack> stacks) {
    while (stacks.size() < 9) stacks.add(ItemStack.EMPTY);
    var input = CraftingInput.of(3, 3, stacks);
    var recipe = world.level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, world.level);
    check(recipe.isPresent(), "No crafting recipe accepts the ingredients for " + result);
    var output = RegressionVanilla.craft(recipe.orElseThrow().value(), input, world.level);
    check(output.is(result) && output.getCount() == 1, "Crafting produced the wrong item for " + result);
    return output;
  }
}
