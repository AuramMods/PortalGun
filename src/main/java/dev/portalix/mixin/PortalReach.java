package dev.portalix.mixin;

import dev.portalix.server.GunPortalReach;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(Player.class)
abstract class PortalReach implements GunPortalReach {}
