package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.SkyblockPlatformMod
import dev.skyblock.platform.runtime.DiagnosticKind
import dev.skyblock.platform.sdk.LifecycleState
import net.minecraft.client.DeltaTracker
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor

/**
 * Live in-game Dev Overlay implementing `05-dev-console-crash-isolation.svg`.
 * Renders while gameplay stays running:
 * - Top-Right floating ClickGUI Dev Column (module name, reload ms, sandbox status, feature health)
 * - Bottom-Left compact Dev Diagnostics terminal above chat (crash stack trace + sandbox violations)
 */
class DevHudOverlay(
    private val controller: DevOverlayController,
) {
    fun render(graphics: GuiGraphicsExtractor, deltaTracker: DeltaTracker) {
        if (!controller.visible) return
        val mc = Minecraft.getInstance()
        val font = mc.font
        val tokens = SkyblockPlatformMod.runtime.currentTokens()
        val snap = controller.snapshot()

        val vw = graphics.guiWidth()
        val vh = graphics.guiHeight()

        // 1. Top-Right floating ClickGUI Dev Column (242px wide)
        val colW = 242
        val colX = vw - colW - 14
        val colY = 14
        val rows = snap.featureHealth.take(6)
        val colH = 88 + rows.size * 24

        graphics.fill(colX, colY, colX + colW, colY + colH, tokens.panelBackground)
        graphics.fill(colX, colY, colX + colW, colY + 28, tokens.headerBackground)
        graphics.outline(colX, colY, colW, colH, tokens.panelBorder)

        graphics.fill(colX + 10, colY + 11, colX + 16, colY + 17, tokens.semanticVerifiedGreen)
        graphics.text(font, snap.activeDevModuleId ?: "no-dev-module", colX + 22, colY + 10, 0xFFEDF0F5.toInt(), false)
        val reloadLabel = "${snap.lastReloadMs}ms"
        graphics.text(font, reloadLabel, colX + colW - 10 - font.width(reloadLabel), colY + 10, tokens.accentColor, false)

        val sandboxText = if (snap.hotReloadPort != null) "sandbox on · :${snap.hotReloadPort}" else "sandbox on · localhost"
        graphics.text(font, sandboxText, colX + 10, colY + 38, 0xFF676F80.toInt(), false)

        var ry = colY + 58
        for (fh in rows) {
            val dotColor = when (fh.state) {
                LifecycleState.ENABLED -> tokens.semanticVerifiedGreen
                LifecycleState.CRASHED_PAUSED -> tokens.semanticCrashRed
                LifecycleState.SANDBOX_BLOCKED -> tokens.semanticSandboxWarningAmber
                else -> 0xFF5A6273.toInt()
            }
            if (fh.state == LifecycleState.CRASHED_PAUSED) {
                graphics.fill(colX + 4, ry - 3, colX + colW - 4, ry + 18, 0xFF1F1519.toInt())
            }
            graphics.fill(colX + 10, ry + 3, colX + 15, ry + 8, dotColor)
            val shortName = fh.key.featureId.substringAfterLast('.')
            graphics.text(font, shortName, colX + 22, ry + 1, 0xFFC7CEDB.toInt(), false)
            val statusStr = when (fh.state) {
                LifecycleState.CRASHED_PAUSED -> "paused"
                LifecycleState.SANDBOX_BLOCKED -> "blocked"
                else -> String.format("%.1fms", fh.lastExecutionMs)
            }
            val statusColor = when (fh.state) {
                LifecycleState.CRASHED_PAUSED -> tokens.semanticCrashRed
                LifecycleState.SANDBOX_BLOCKED -> tokens.semanticSandboxWarningAmber
                else -> 0xFF5A6273.toInt()
            }
            graphics.text(font, statusStr, colX + colW - 10 - font.width(statusStr), ry + 1, statusColor, false)
            ry += 24
        }
        graphics.text(font, "Ctrl+R reloads without restarting MC", colX + 14, colY + colH - 16, 0xFF5A6273.toInt(), false)

        // 2. Bottom-Left compact Dev Diagnostics terminal (only shown when diagnostics exist)
        if (snap.diagnostics.isEmpty()) return
        val entries = snap.diagnostics.take(2)
        val termW = 460.coerceAtMost(vw - 28)
        val termH = 34 + entries.size * 72
        val tx = 14
        val ty = (vh - termH - 64).coerceAtLeast(14)

        graphics.fill(tx, ty, tx + termW, ty + termH, 0xF0101217.toInt())
        graphics.fill(tx, ty, tx + termW, ty + 24, 0xFF16181F.toInt())
        graphics.outline(tx, ty, termW, termH, 0xFF252934.toInt())
        graphics.text(font, "Dev Diagnostics (${snap.diagnostics.size})", tx + 10, ty + 8, 0xFFEDF0F5.toInt(), false)

        var ey = ty + 30
        for (diag in entries) {
            val barColor = when (diag.kind) {
                DiagnosticKind.FEATURE_CRASH -> tokens.semanticCrashRed
                DiagnosticKind.SANDBOX_VIOLATION -> tokens.semanticSandboxWarningAmber
                else -> tokens.accentColor
            }
            graphics.fill(tx + 8, ey, tx + 11, ey + 62, barColor)
            graphics.text(font, diag.title, tx + 18, ey + 2, 0xFFF2F5FA.toInt(), false)
            graphics.text(font, diag.detail.take(68), tx + 18, ey + 16, barColor, false)
            val line3 = diag.suggestedFix
                ?: diag.stackFrames.firstOrNull()?.take(68)
                ?: ""
            val line3Color = if (diag.suggestedFix != null) tokens.semanticVerifiedGreen else tokens.accentColor
            graphics.text(font, line3, tx + 18, ey + 30, line3Color, false)
            if (diag.sweptResources > 0) {
                graphics.text(font, "Swept ${diag.sweptResources} resources · hot reload to reset", tx + 18, ey + 44, tokens.semanticVerifiedGreen, false)
            }
            ey += 70
        }
    }
}
