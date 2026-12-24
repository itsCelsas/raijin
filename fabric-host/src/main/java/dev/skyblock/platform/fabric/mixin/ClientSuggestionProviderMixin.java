package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.multiplayer.ClientSuggestionProvider;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;

/**
 * Host-owned Mixin exposing tab-completion player name rewrite hooks.
 */
@Mixin(ClientSuggestionProvider.class)
public abstract class ClientSuggestionProviderMixin {

    @Inject(method = "getOnlinePlayerNames", at = @At("RETURN"), cancellable = true)
    private void skyblockPlatform$rewriteOnlineNames(CallbackInfoReturnable<Collection<String>> cir) {
        if (!SkyblockPlatformMod.INSTANCE.hasTabCompletionHooks()) return;
        Collection<String> original = cir.getReturnValue();
        if (original == null) return;
        Collection<String> rewritten = SkyblockPlatformMod.INSTANCE.dispatchTabPlayerNames(original);
        if (rewritten != original) {
            cir.setReturnValue(rewritten);
        }
    }
}
