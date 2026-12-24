package dev.skyblock.platform.registry

data class AlphaInstallDecision(
    val allowed: Boolean,
    val restartRequired: Boolean,
    val reason: String,
)

/**
 * Enforces strict isolation rules for opt-in alpha modules shipping raw Fabric Mixins.
 */
object AlphaMixinPolicy {

    fun canInstall(
        manifest: ModuleManifest,
        unsafeAlphaEnabled: Boolean,
        userAcknowledgedRisk: Boolean,
        targetMcVersion: String,
    ): AlphaInstallDecision {
        val alpha = manifest.alphaMixins
            ?: return AlphaInstallDecision(allowed = true, restartRequired = false, reason = "Standard sandboxed module")

        if (!unsafeAlphaEnabled) {
            return AlphaInstallDecision(
                allowed = false,
                restartRequired = true,
                reason = "Unsafe Alpha Mixin channel is disabled in platform settings.",
            )
        }
        if (!userAcknowledgedRisk) {
            return AlphaInstallDecision(
                allowed = false,
                restartRequired = true,
                reason = "Explicit user acknowledgement of unsandboxed Mixin risk is required.",
            )
        }
        if (!alpha.mcVersion.equals(targetMcVersion, ignoreCase = true)) {
            return AlphaInstallDecision(
                allowed = false,
                restartRequired = true,
                reason = "Alpha Mixin module targets Fabric ${alpha.mcVersion} only (running $targetMcVersion).",
            )
        }
        return AlphaInstallDecision(
            allowed = true,
            restartRequired = true,
            reason = "Approved unsandboxed alpha Mixin install for ${alpha.corePr}. Minecraft restart required.",
        )
    }
}
