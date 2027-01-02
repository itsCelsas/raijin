package dev.skyblock.platform.fabric.ui

/**
 * Snapshot state for the compact Keybind Capture Dialog.
 */
data class KeybindCaptureModalState(
    val moduleId: String,
    val featureId: String,
    val fieldKey: String,
    val featureName: String,
    val bindLabel: String,
    val currentKeyCode: Int,
    val currentConflicts: List<String>,
    val pendingConflictKeyCode: Int?,
    val pendingConflictTargets: List<String>,
)

/**
 * Clean, minimal Keybind Capture dialog:
 * - Feature title + bind label
 * - Flat capture prompt showing current key
 * - Optional plain conflict notice + "Bind anyway"
 * - Compact single row of 5 mouse buttons (`LMB`, `RMB`, `MMB`, `M4`, `M5`)
 * - Clear and Cancel buttons
 */
internal object KeybindCaptureDialog {

    private val MOUSE_BUTTONS = listOf(
        -101 to "LMB",
        -103 to "RMB",
        -102 to "MMB",
        -104 to "M4",
        -105 to "M5",
    )

    fun render(ctx: ClickGuiFrameContext, canvas: UiCanvas, modal: KeybindCaptureModalState) {
        val pal = ctx.palette
        val controller = ctx.controller
        val mx = ctx.mouseX.toDouble()
        val my = ctx.mouseY.toDouble()

        val activeConflictCode = modal.pendingConflictKeyCode
            ?: if (modal.currentConflicts.isNotEmpty()) modal.currentKeyCode else null
        val activeConflictTargets = if (modal.pendingConflictKeyCode != null) {
            modal.pendingConflictTargets
        } else {
            modal.currentConflicts
        }
        val hasConflict = activeConflictTargets.isNotEmpty()

        val mw = 256.coerceAtMost((ctx.viewportWidth - 20).coerceAtLeast(210))
        val mh = (if (hasConflict) 136 else 116).coerceAtMost((ctx.viewportHeight - 20).coerceAtLeast(112))
        val x = ((ctx.viewportWidth - mw) / 2).coerceAtLeast(8)
        val y = ((ctx.viewportHeight - mh) / 2).coerceAtLeast(8)
        val r = UiRect(x, y, mw, mh)

        // Dim scrim; clicking outside cancels
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x72060608)
        ctx.addClick(UiRect(0, 0, ctx.viewportWidth, ctx.viewportHeight), UiClickLayer.KEYBIND_MODAL, onLeft = {
            controller.cancelKeybindCapture()
        })

        UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 5f, pal.popoverBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 5f, pal.borderStrong, 1f)
        ctx.addClick(r, UiClickLayer.KEYBIND_MODAL, onLeft = {})

        val pad = 11
        val innerX = r.x + pad
        val innerW = r.w - pad * 2
        var curY = r.y + 10

        // Header
        val closeR = UiRect(r.right - pad - 14, curY, 14, 14)
        val closeHov = closeR.contains(mx, my)
        if (closeHov) {
            UiDrawPrimitives.fillRoundedRect(canvas, closeR.x.toFloat(), closeR.y.toFloat(), closeR.w.toFloat(), closeR.h.toFloat(), 3f, 0x1AFFFFFF)
        }
        UiDrawPrimitives.drawCloseIcon(canvas, closeR.centerX.toFloat(), closeR.centerY.toFloat(), 3f, if (closeHov) pal.textPrimary else pal.textMuted)
        ctx.addClick(closeR, UiClickLayer.KEYBIND_MODAL, onLeft = { controller.cancelKeybindCapture() })

        val titleClip = UiTextUtils.truncate(modal.featureName, innerW - 20) { canvas.measureFontText(it, 0.84f, UiFontFamily.SEMIBOLD) }
        canvas.drawFontText(titleClip, innerX.toFloat(), curY.toFloat(), pal.textPrimary, 0.84f, shadow = false, family = UiFontFamily.SEMIBOLD)
        curY += 13
        val subClip = UiTextUtils.truncate(modal.bindLabel, innerW) { canvas.measureFontText(it, 0.70f, UiFontFamily.REGULAR) }
        canvas.drawFontText(subClip, innerX.toFloat(), curY.toFloat(), pal.textMuted, 0.70f, shadow = false, family = UiFontFamily.REGULAR)
        curY += 15

        // Capture box
        val capR = UiRect(innerX, curY, innerW, 24)
        UiDrawPrimitives.fillRoundedRect(canvas, capR.x.toFloat(), capR.y.toFloat(), capR.w.toFloat(), capR.h.toFloat(), 3.5f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, capR.x.toFloat(), capR.y.toFloat(), capR.w.toFloat(), capR.h.toFloat(), 3.5f, pal.accent, 1f)
        val previewCode = modal.pendingConflictKeyCode ?: modal.currentKeyCode
        val keyTxt = UiTextUtils.formatKeybindChipLabel(previewCode)
        val kw = canvas.measureFontText(keyTxt, 0.74f, UiFontFamily.MONO)
        canvas.drawFontText("Press a key...", (capR.x + 8).toFloat(), capR.y + (capR.h - canvas.lineHeight(0.76f)) / 2f, pal.textSecondary, 0.76f, shadow = false, family = UiFontFamily.REGULAR)
        UiDrawPrimitives.drawMonoText(canvas, keyTxt, (capR.right - kw - 8).toFloat(), capR.y + (capR.h - canvas.lineHeight(0.74f)) / 2f, pal.textPrimary, 0.74f)
        curY += 30

        // Optional conflict warning (plain text, no noisy alert box)
        if (hasConflict) {
            val isStaged = modal.pendingConflictKeyCode != null
            val btnW = if (isStaged) 62 else 0
            val keyName = activeConflictCode?.let { UiTextUtils.formatKeybindChipLabel(it) } ?: ""
            val msg = "$keyName used by ${activeConflictTargets.first()}"
            val msgClip = UiTextUtils.truncate(msg, (innerW - btnW - 4).coerceAtLeast(40)) { canvas.measureFontText(it, 0.68f, UiFontFamily.REGULAR) }
            canvas.drawFontText(msgClip, innerX.toFloat(), (curY + 2).toFloat(), 0xFFE06C75.toInt(), 0.68f, shadow = false, family = UiFontFamily.REGULAR)
            if (isStaged) {
                val br = UiRect(innerX + innerW - btnW, curY - 1, btnW, 15)
                val bHov = br.contains(mx, my)
                UiDrawPrimitives.drawActionButton(
                    canvas,
                    br,
                    "Bind anyway",
                    if (bHov) 0xFFA63640.toInt() else 0xFF8C2D35.toInt(),
                    0xFFE06C75.toInt(),
                    0xFFFFFFFF.toInt(),
                    2.5f,
                    0.66f,
                )
                ctx.addClick(br, UiClickLayer.KEYBIND_MODAL, onLeft = { controller.confirmConflictingKeybind() })
            }
            curY += 18
        }

        // Single clean horizontal row of mouse buttons
        val gap = 4
        val btnW = (innerW - gap * (MOUSE_BUTTONS.size - 1)) / MOUSE_BUTTONS.size
        for ((idx, pair) in MOUSE_BUTTONS.withIndex()) {
            val (code, lbl) = pair
            val bx = innerX + idx * (btnW + gap)
            val br = UiRect(bx, curY, btnW, 19)
            val sel = previewCode == code
            val hov = br.contains(mx, my)
            UiDrawPrimitives.fillRoundedRect(canvas, br.x.toFloat(), br.y.toFloat(), br.w.toFloat(), br.h.toFloat(), 3f, if (sel) pal.accentSoft else if (hov) pal.rowHoverBg else pal.inputBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, br.x.toFloat(), br.y.toFloat(), br.w.toFloat(), br.h.toFloat(), 3f, if (sel) pal.accent else if (hov) pal.borderStrong else pal.borderSubtle)
            val tw = canvas.measureFontText(lbl, 0.68f, UiFontFamily.MONO)
            UiDrawPrimitives.drawMonoText(canvas, lbl, br.x + (br.w - tw) / 2f, br.y + (br.h - canvas.lineHeight(0.68f)) / 2f, if (sel || hov) pal.textPrimary else pal.textSecondary, 0.68f)
            ctx.addClick(br, UiClickLayer.KEYBIND_MODAL, onLeft = { controller.captureKeybindCode(code) })
        }

        // Footer buttons
        val footY = r.bottom - 24
        val cancelR = UiRect(innerX + innerW - 50, footY, 50, 18)
        val clearR = UiRect(cancelR.x - 50, footY, 46, 18)
        val canClear = UiTextUtils.isBoundKeyCode(modal.currentKeyCode)
        UiDrawPrimitives.drawActionButton(
            canvas,
            clearR,
            "Clear",
            if (canClear && clearR.contains(mx, my)) pal.rowHoverBg else pal.inputBg,
            pal.borderSubtle,
            if (canClear) pal.textSecondary else pal.textDisabled,
            3f,
            0.70f,
        )
        if (canClear) ctx.addClick(clearR, UiClickLayer.KEYBIND_MODAL, onLeft = { controller.clearCapturingKeybind() })

        UiDrawPrimitives.drawActionButton(
            canvas,
            cancelR,
            "Cancel",
            if (cancelR.contains(mx, my)) pal.rowHoverBg else pal.inputBg,
            pal.borderSubtle,
            pal.textSecondary,
            3f,
            0.70f,
        )
        ctx.addClick(cancelR, UiClickLayer.KEYBIND_MODAL, onLeft = { controller.cancelKeybindCapture() })
    }
}
