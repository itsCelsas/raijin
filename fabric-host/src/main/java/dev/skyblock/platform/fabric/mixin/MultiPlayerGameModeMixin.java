package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import dev.skyblock.platform.fabric.adapter.FabricSkyblockStateParser;
import dev.skyblock.platform.sdk.BlockPos3i;
import dev.skyblock.platform.sdk.ContainerClickDecision;
import dev.skyblock.platform.sdk.PlayerInteractEvent;
import dev.skyblock.platform.sdk.PlayerInteractKind;
import dev.skyblock.platform.sdk.SkyblockItem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Host-owned Mixin exposing legit player interact cancellation hooks to sandboxed modules.
 * Fast-paths immediately when zero PlayerInteractHooks are registered.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {

    @Shadow
    @Final
    private Minecraft minecraft;

    @Inject(method = "startDestroyBlock", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onStartDestroyBlock(BlockPos pos, Direction direction, CallbackInfoReturnable<Boolean> cir) {
        if (!SkyblockPlatformMod.INSTANCE.hasPlayerInteractHooks()) return;
        SkyblockItem held = this.minecraft.player != null
            ? FabricSkyblockStateParser.INSTANCE.parseItemOrNull(this.minecraft.player.getMainHandItem())
            : null;
        BlockPos3i bpos = pos != null ? new BlockPos3i(pos.getX(), pos.getY(), pos.getZ()) : null;
        PlayerInteractEvent evt = new PlayerInteractEvent(PlayerInteractKind.LEFT_CLICK_BLOCK, bpos, null, held);
        if (SkyblockPlatformMod.INSTANCE.dispatchPlayerInteract(evt) == ContainerClickDecision.CANCEL) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onUseItemOn(LocalPlayer player, InteractionHand hand, BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) {
        if (!SkyblockPlatformMod.INSTANCE.hasPlayerInteractHooks()) return;
        SkyblockItem held = player != null
            ? FabricSkyblockStateParser.INSTANCE.parseItemOrNull(player.getItemInHand(hand))
            : null;
        BlockPos bp = hit != null ? hit.getBlockPos() : null;
        BlockPos3i bpos = bp != null ? new BlockPos3i(bp.getX(), bp.getY(), bp.getZ()) : null;
        PlayerInteractEvent evt = new PlayerInteractEvent(PlayerInteractKind.RIGHT_CLICK_BLOCK, bpos, null, held);
        if (SkyblockPlatformMod.INSTANCE.dispatchPlayerInteract(evt) == ContainerClickDecision.CANCEL) {
            cir.setReturnValue(InteractionResult.PASS);
        }
    }

    @Inject(method = "useItem", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onUseItem(Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        if (!SkyblockPlatformMod.INSTANCE.hasPlayerInteractHooks()) return;
        SkyblockItem held = player != null
            ? FabricSkyblockStateParser.INSTANCE.parseItemOrNull(player.getItemInHand(hand))
            : null;
        PlayerInteractEvent evt = new PlayerInteractEvent(PlayerInteractKind.RIGHT_CLICK_AIR, null, null, held);
        if (SkyblockPlatformMod.INSTANCE.dispatchPlayerInteract(evt) == ContainerClickDecision.CANCEL) {
            cir.setReturnValue(InteractionResult.PASS);
        }
    }

    @Inject(method = "interact", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onInteract(Player player, Entity entity, EntityHitResult hit, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        if (!SkyblockPlatformMod.INSTANCE.hasPlayerInteractHooks() || entity == null) return;
        SkyblockItem held = player != null
            ? FabricSkyblockStateParser.INSTANCE.parseItemOrNull(player.getItemInHand(hand))
            : null;
        PlayerInteractEvent evt = new PlayerInteractEvent(
            PlayerInteractKind.RIGHT_CLICK_ENTITY,
            null,
            FabricSkyblockStateParser.INSTANCE.parseEntity(entity),
            held
        );
        if (SkyblockPlatformMod.INSTANCE.dispatchPlayerInteract(evt) == ContainerClickDecision.CANCEL) {
            cir.setReturnValue(InteractionResult.PASS);
        }
    }

    @Inject(method = "attack", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$onAttackEntity(Player player, Entity targetEntity, CallbackInfo ci) {
        if (!SkyblockPlatformMod.INSTANCE.hasPlayerInteractHooks() || targetEntity == null) return;
        SkyblockItem held = player != null
            ? FabricSkyblockStateParser.INSTANCE.parseItemOrNull(player.getMainHandItem())
            : null;
        PlayerInteractEvent evt = new PlayerInteractEvent(
            PlayerInteractKind.ATTACK_ENTITY,
            null,
            FabricSkyblockStateParser.INSTANCE.parseEntity(targetEntity),
            held
        );
        if (SkyblockPlatformMod.INSTANCE.dispatchPlayerInteract(evt) == ContainerClickDecision.CANCEL) {
            ci.cancel();
        }
    }
}
