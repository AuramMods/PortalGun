package dev.portalix.item;

import com.google.gson.JsonObject;
import dev.portalix.PortalixMod;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.CraftingContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.ShapelessRecipe;

public final class GunUpgradeRecipe extends ShapelessRecipe {
  private GunUpgradeRecipe(ShapelessRecipe recipe) {
    super(
        recipe.getId(),
        recipe.getGroup(),
        recipe.category(),
        recipe.getResultItem(RegistryAccess.EMPTY),
        recipe.getIngredients());
  }

  @Override
  public RecipeSerializer<?> getSerializer() {
    return ModItems.UPGRADE.get();
  }

  @Override
  public ItemStack assemble(CraftingContainer grid, RegistryAccess registries) {
    var result = super.assemble(grid, registries);
    for (int i = 0; i < grid.getContainerSize(); i++) {
      var base = grid.getItem(i);
      if (PortalixMod.isPortalix(base) && base.hasTag()) result.setTag(base.getTag().copy());
    }
    return result;
  }

  public static final class Serializer implements RecipeSerializer<GunUpgradeRecipe> {
    public GunUpgradeRecipe fromJson(ResourceLocation id, JsonObject json) {
      return new GunUpgradeRecipe(RecipeSerializer.SHAPELESS_RECIPE.fromJson(id, json));
    }

    public GunUpgradeRecipe fromNetwork(ResourceLocation id, FriendlyByteBuf buf) {
      return new GunUpgradeRecipe(RecipeSerializer.SHAPELESS_RECIPE.fromNetwork(id, buf));
    }

    public void toNetwork(FriendlyByteBuf buf, GunUpgradeRecipe recipe) {
      RecipeSerializer.SHAPELESS_RECIPE.toNetwork(buf, recipe);
    }
  }
}
