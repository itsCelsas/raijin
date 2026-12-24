package dev.skyblock.platform.fabric.mixin;

import dev.skyblock.platform.fabric.SkyblockPlatformMod;
import net.minecraft.client.resources.language.ClientLanguage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Set;

/**
 * Host-owned Mixin preventing non-vanilla mod translation keys from resolving when hideModTranslationKeys is enabled.
 */
@Mixin(ClientLanguage.class)
public abstract class ClientLanguageMixin {

    @Unique
    private static final Set<String> SKYBLOCK_PLATFORM$VANILLA_PREFIXES = Set.of(
        "block.minecraft.", "item.minecraft.", "entity.minecraft.", "biome.minecraft.",
        "effect.minecraft.", "enchantment.minecraft.", "stat.minecraft.", "color.minecraft.",
        "gui.", "key.", "options.", "commands.", "container.", "death.", "advancements.",
        "chat.", "multiplayer.", "menu.", "selectWorld.", "soundCategory.", "subtitles.",
        "trim_material.", "trim_pattern.", "instrument.", "painting.", "jukebox_song.",
        "upgrade.", "potion.", "attribute.", "gamerule.", "tooltip.", "narration.",
        "accessibility.", "argument.", "parsing.", "disconnect.", "connect.", "translation.",
        "text.", "generator.", "difficulty.", "gameMode.", "createWorld.", "pack.",
        "resourcePack.", "datapackFailure.", "debug.", "telemetry.", "mco.", "realms.",
        "book.", "sign.", "addServer.", "directConnect.", "demo.", "controls.", "mount.",
        "merchant.", "spectatorMenu.", "structure_block.", "jigsaw_block.", "command_block.",
        "itemGroup.", "filled_map."
    );

    @Unique
    private static boolean skyblockPlatform$isAllowedVanillaKey(String key) {
        if (key == null || key.isEmpty()) return true;
        for (String prefix : SKYBLOCK_PLATFORM$VANILLA_PREFIXES) {
            if (key.startsWith(prefix)) return true;
        }
        return false;
    }

    @Inject(method = "getOrDefault", at = @At("HEAD"), cancellable = true)
    private void skyblockPlatform$hideModKeys(String key, String fallback, CallbackInfoReturnable<String> cir) {
        if (!SkyblockPlatformMod.INSTANCE.hasVisualEnvironmentHooks()) return;
        if (!SkyblockPlatformMod.INSTANCE.dispatchVisualEnvironment().getHideModTranslationKeys()) return;
        if (!skyblockPlatform$isAllowedVanillaKey(key)) {
            cir.setReturnValue(fallback != null ? fallback : key);
        }
    }
}
