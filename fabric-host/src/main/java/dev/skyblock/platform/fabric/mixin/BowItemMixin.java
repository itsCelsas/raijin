package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Host-owned Mixin suppressing bow pullback animation for SkyBlock shortbows when enabled.
 */
@Mixin(BowItem.class)
public abstract class BowItemMixin {

    @Inject(method = "use", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$disableShortbowPullback(
        Level level,
        Player player,
        InteractionHand hand,
        CallbackInfoReturnable<InteractionResult> cir
    ) {
        if (level == null || !level.isClientSide() || player == null) return;
        if (!SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks()) return;
        if (!SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getDisableShortbowPullback()) return;
        ItemStack stack = player.getItemInHand(hand);
        if (SkyblockPlatformMod.INSTANCE.isShortbowItem(stack)) {
            cir.setReturnValue(InteractionResult.PASS);
        }
    }
}
