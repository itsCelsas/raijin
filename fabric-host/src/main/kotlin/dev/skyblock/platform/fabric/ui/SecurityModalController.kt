package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.AlphaInstallDecision
import dev.skyblock.platform.registry.AlphaMixinPolicy
import dev.skyblock.platform.registry.ClipboardPermission
import dev.skyblock.platform.registry.RegistryRelease

sealed interface ActiveSecurityModal {
    data class StandardPermissionPrompt(
        val release: RegistryRelease,
        val requestedFeatureId: String?,
        val requestedFeatureName: String?,
        val otherFeaturesCount: Int,
        val networkSummary: String,
        val chatSummary: String,
        val clipboardSummary: String,
        val websocketSummary: String = "None",
    ) : ActiveSecurityModal

    data class AlphaMixinWarning(
        val release: RegistryRelease,
        val targetMcVersion: String,
        var riskAcknowledged: Boolean = false,
        var lastError: String? = null,
    ) : ActiveSecurityModal
}

/**
 * Pure-logic controller for `04-permission-prompt-and-alpha-warning.svg`.
 */
class SecurityModalController(
    private val runningMcVersion: String,
) {
    var activeModal: ActiveSecurityModal? = null
        private set

    fun computeBounds(viewportWidth: Int, viewportHeight: Int): UiRect {
        val margin = if (viewportWidth <= 720 || viewportHeight <= 400) 10 else 16
        val maxW = (viewportWidth - margin * 2).coerceAtLeast(260)
        val maxH = (viewportHeight - margin * 2).coerceAtLeast(200)
        val w = 396.coerceAtMost(maxW)
        val h = 286.coerceAtMost(maxH)
        val x = ((viewportWidth - w) / 2).coerceAtLeast(margin)
        val y = ((viewportHeight - h) / 2).coerceAtLeast(margin)
        return UiRect(x, y, w, h)
    }

    fun openInstallPrompt(release: RegistryRelease, requestedFeatureId: String? = null) {
        if (release.manifest.isAlphaMixinModule) {
            activeModal = ActiveSecurityModal.AlphaMixinWarning(
                release = release,
                targetMcVersion = runningMcVersion,
                riskAcknowledged = false,
            )
            return
        }

        val perms = release.manifest.permissions
        val networkSummary = if (perms.httpDomains.isEmpty()) "None" else perms.httpDomains.joinToString(", ")
        val websocketSummary = if (perms.websocketDomains.isEmpty()) "None" else perms.websocketDomains.joinToString(", ")
        val chatParts = mutableListOf<String>()
        if ("chat.send.party" in perms.chat) chatParts.add("Party chat")
        if ("chat.send.guild" in perms.chat) chatParts.add("Guild chat")
        if ("chat.send.safe_commands" in perms.chat) chatParts.add("/warp, /joininstance")
        if ("chat.send.high_risk" in perms.chat) chatParts.add("High-risk outgoing chat")
        val chatSummary = if (chatParts.isEmpty()) "Local display only" else chatParts.joinToString(", ")

        val clipSummary = when {
            ClipboardPermission.READ in perms.clipboard && ClipboardPermission.WRITE in perms.clipboard -> "Read & Write"
            ClipboardPermission.WRITE in perms.clipboard -> "Write only"
            ClipboardPermission.READ in perms.clipboard -> "Read only"
            else -> "None"
        }

        val reqFeature = requestedFeatureId?.let { id -> release.manifest.features.firstOrNull { it.id == id } }
        val otherCount = (release.manifest.features.size - if (reqFeature != null) 1 else 0).coerceAtLeast(0)

        activeModal = ActiveSecurityModal.StandardPermissionPrompt(
            release = release,
            requestedFeatureId = reqFeature?.id,
            requestedFeatureName = reqFeature?.name,
            otherFeaturesCount = otherCount,
            networkSummary = networkSummary,
            chatSummary = chatSummary,
            clipboardSummary = clipSummary,
            websocketSummary = websocketSummary,
        )
    }

    fun toggleAlphaRiskCheckbox() {
        val modal = activeModal as? ActiveSecurityModal.AlphaMixinWarning ?: return
        modal.riskAcknowledged = !modal.riskAcknowledged
        modal.lastError = null
    }

    fun confirmAlphaInstall(unsafeAlphaEnabled: Boolean): AlphaInstallDecision {
        val modal = activeModal as? ActiveSecurityModal.AlphaMixinWarning
            ?: return AlphaInstallDecision(false, false, "No alpha modal active")
        val decision = AlphaMixinPolicy.canInstall(
            manifest = modal.release.manifest,
            unsafeAlphaEnabled = unsafeAlphaEnabled,
            userAcknowledgedRisk = modal.riskAcknowledged,
            targetMcVersion = modal.targetMcVersion,
        )
        if (decision.allowed) {
            activeModal = null
        } else {
            modal.lastError = decision.reason
        }
        return decision
    }

    fun dismiss() {
        activeModal = null
    }
}
