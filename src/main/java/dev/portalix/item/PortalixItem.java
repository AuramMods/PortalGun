package dev.portalix.item;

import dev.portalix.client.gun.model.GunItemRenderer;
import dev.portalix.server.PortalServerEvents;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.client.extensions.common.IClientItemExtensions;

public final class PortalixItem extends Item {
  private final PortalixVariant variant;

  PortalixItem(PortalixVariant variant) {
    super(new Item.Properties().stacksTo(1));
    this.variant = variant;
  }

  public PortalixVariant variant() {
    return variant;
  }

  public static UUID identity(ItemStack stack) {
    var tag = stack.getOrCreateTag();
    if (!tag.hasUUID("gun_id")) tag.putUUID("gun_id", UUID.randomUUID());
    return tag.getUUID("gun_id");
  }

  @Override
  public void inventoryTick(
      ItemStack stack, Level level, Entity owner, int slot, boolean selected) {
    if (!(owner instanceof ServerPlayer player)) return;
    identity(stack);
    if (stack == player.getOffhandItem()) {
      player.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, ItemStack.EMPTY);
      if (!player.getInventory().add(stack)) player.drop(stack, false);
    } else PortalServerEvents.updateMoisture(player, stack, selected);
  }

  @Override
  public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
    return false;
  }

  @Override
  public void initializeClient(Consumer<IClientItemExtensions> out) {
    out.accept(
        new IClientItemExtensions() {
          @Override
          public BlockEntityWithoutLevelRenderer getCustomRenderer() {
            return GunItemRenderer.instance();
          }
        });
  }
}
