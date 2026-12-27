package dev.skyblock.platform.fabric.ui

import kotlin.math.PI
import kotlin.math.sin

/**
 * Snapshot state for Raijin's flagship Keybind Capture Dialog.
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
 * Computed layout rects for the Keybind Capture Dialog and its interactive gaming mouse diagram.
 */
data class KeybindCaptureDialogLayout(
    val modalRect: UiRect,
    val closeBtnRect: UiRect,
    val listeningStripRect: UiRect,
    val conflictRect: UiRect?,
    val bindAnywayBtnRect: UiRect?,
    val mouseDiagramRect: UiRect,
    val mouseLmbRect: UiRect,
    val mouseRmbRect: UiRect,
    val mouseMmbRect: UiRect,
    val mouseM5Rect: UiRect,
    val mouseM4Rect: UiRect,
    val quickLmbRect: UiRect,
    val quickRmbRect: UiRect,
    val quickMmbRect: UiRect,
    val quickM5Rect: UiRect,
    val quickM4Rect: UiRect,
    val clearBtnRect: UiRect,
    val cancelBtnRect: UiRect,
)

/**
 * Flagship Raijin Keybind Capture Modal featuring a custom-drawn vector gaming mouse diagram
 * with interactive zones for LMB (M1), RMB (M2), MMB (M3), Mouse 4 (Back), and Mouse 5 (Forward),
 * synchronized quick-bind pills, pulsing listening state, and live conflict detection.
 */
internal object KeybindCaptureDialog {

    private data class MouseZoneSpec(
        val code: Int,
        val shortLabel: String,
        val longLabel: String,
        val diagramRect: (KeybindCaptureDialogLayout) -> UiRect,
        val quickRect: (KeybindCaptureDialogLayout) -> UiRect,
    )

    private val MOUSE_ZONES = listOf(
        MouseZoneSpec(-101, "LMB", "Left Click", { it.mouseLmbRect }, { it.quickLmbRect }),
        MouseZoneSpec(-103, "RMB", "Right Click", { it.mouseRmbRect }, { it.quickRmbRect }),
        MouseZoneSpec(-102, "MMB", "Middle Click", { it.mouseMmbRect }, { it.quickMmbRect }),
        MouseZoneSpec(-105, "M5", "Side Forward", { it.mouseM5Rect }, { it.quickM5Rect }),
        MouseZoneSpec(-104, "M4", "Side Back", { it.mouseM4Rect }, { it.quickM4Rect }),
    )

    fun computeLayout(
        viewportWidth: Int,
        viewportHeight: Int,
        hasConflictBanner: Boolean,
    ): KeybindCaptureDialogLayout {
        val compact = viewportWidth < 400 || viewportHeight < 310
        val mw = (if (compact) 288 else 356).coerceAtMost((viewportWidth - 16).coerceAtLeast(240))
        val conflictH = if (hasConflictBanner) (if (compact) 28 else 32) else 0
        val baseH = if (compact) 226 else 264
        val mh = (baseH + conflictH).coerceAtMost((viewportHeight - 16).coerceAtLeast(200))
        val mx = ((viewportWidth - mw) / 2).coerceAtLeast(8)
        val my = ((viewportHeight - mh) / 2).coerceAtLeast(8)
        val modalRect = UiRect(mx, my, mw, mh)

        val pad = if (compact) 10 else 14
        val innerX = mx + pad
        val innerW = (mw - pad * 2).coerceAtLeast(180)
        val closeBtnRect = UiRect(modalRect.right - pad - 16, my + (if (compact) 9 else 11), 16, 16)

        var curY = my + (if (compact) 36 else 44)
        val listenH = if (compact) 28 else 32
        val listeningStripRect = UiRect(innerX, curY, innerW, listenH)
        curY += listenH + (if (compact) 6 else 8)

        val conflictRect = if (hasConflictBanner) {
            UiRect(innerX, curY, innerW, conflictH - 4).also { curY += conflictH }
        } else null
        val bindAnywayBtnRect = conflictRect?.let { cr ->
            val bw = if (compact) 62 else 74
            UiRect(cr.right - bw - 5, cr.y + (cr.h - 18) / 2, bw, 18)
        }

        val footerH = if (compact) 26 else 30
        val footerTop = modalRect.bottom - footerH - (if (compact) 6 else 8)
        val bodyH = (footerTop - curY - 6).coerceAtLeast(96)

        // Two-column mouse studio body: left vector gaming mouse diagram, right 5 synchronized quick-bind rows
        val diagramPanelW = (if (compact) 120 else 148).coerceAtMost(innerW / 2)
        val colGap = if (compact) 8 else 12
        val mouseDiagramRect = UiRect(innerX, curY, diagramPanelW, bodyH)

        // Sculpted gaming mouse body centered inside mouseDiagramRect
        val shellW = (if (compact) 66 else 78).coerceAtMost(diagramPanelW - 22)
        val shellH = (if (compact) 96 else 118).coerceAtMost(bodyH - 12)
        val shellX = mouseDiagramRect.x + (mouseDiagramRect.w - shellW) / 2 + 5
        val shellY = mouseDiagramRect.y + (mouseDiagramRect.h - shellH) / 2

        val topSplitH = (shellH * 0.43f).toInt().coerceAtLeast(28)
        val halfW = shellW / 2
        val wheelW = if (compact) 12 else 14
        val wheelH = (topSplitH * 0.56f).toInt().coerceAtLeast(16)
        val wheelX = shellX + (shellW - wheelW) / 2
        val wheelY = shellY + (topSplitH - wheelH) / 2 + 2

        val mouseLmbRect = UiRect(shellX, shellY, halfW - 1, topSplitH)
        val mouseRmbRect = UiRect(shellX + halfW + 1, shellY, shellW - halfW - 1, topSplitH)
        val mouseMmbRect = UiRect(wheelX, wheelY, wheelW, wheelH)

        // Tactile left-flank side thumb buttons (M5 Forward upper, M4 Back lower) molded cleanly on left flank
        val sideBtnW = if (compact) 11 else 13
        val sideBtnH = (shellH * 0.17f).toInt().coerceAtLeast(15)
        val sideBtnX = (shellX - sideBtnW + 3).coerceAtLeast(mouseDiagramRect.x + 2)
        val sideTopY = shellY + topSplitH - 2
        val mouseM5Rect = UiRect(sideBtnX, sideTopY, sideBtnW, sideBtnH)
        val mouseM4Rect = UiRect(sideBtnX, sideTopY + sideBtnH + 5, sideBtnW, sideBtnH)

        // Right column: 5 clean quick-select mouse rows
        val rightX = mouseDiagramRect.right + colGap
        val rightW = (innerX + innerW - rightX).coerceAtLeast(96)
        val rowGap = if (compact) 3 else 4
        val listTop = curY + 14
        val listAvail = (bodyH - 14).coerceAtLeast(80)
        val rowH = ((listAvail - rowGap * 4) / 5).coerceIn(16, 22)
        val quickLmbRect = UiRect(rightX, listTop, rightW, rowH)
        val quickRmbRect = UiRect(rightX, listTop + (rowH + rowGap) * 1, rightW, rowH)
        val quickMmbRect = UiRect(rightX, listTop + (rowH + rowGap) * 2, rightW, rowH)
        val quickM5Rect = UiRect(rightX, listTop + (rowH + rowGap) * 3, rightW, rowH)
        val quickM4Rect = UiRect(rightX, listTop + (rowH + rowGap) * 4, rightW, rowH)

        // Footer buttons
        val btnH = if (compact) 20 else 22
        val btnY = footerTop + (footerH - btnH) / 2
        val cancelW = if (compact) 54 else 62
        val clearW = if (compact) 68 else 78
        val cancelBtnRect = UiRect(innerX + innerW - cancelW, btnY, cancelW, btnH)
        val clearBtnRect = UiRect(cancelBtnRect.x - clearW - 6, btnY, clearW, btnH)

        return KeybindCaptureDialogLayout(
            modalRect = modalRect,
            closeBtnRect = closeBtnRect,
            listeningStripRect = listeningStripRect,
            conflictRect = conflictRect,
            bindAnywayBtnRect = bindAnywayBtnRect,
            mouseDiagramRect = mouseDiagramRect,
            mouseLmbRect = mouseLmbRect,
            mouseRmbRect = mouseRmbRect,
            mouseMmbRect = mouseMmbRect,
            mouseM5Rect = mouseM5Rect,
            mouseM4Rect = mouseM4Rect,
            quickLmbRect = quickLmbRect,
            quickRmbRect = quickRmbRect,
            quickMmbRect = quickMmbRect,
            quickM5Rect = quickM5Rect,
            quickM4Rect = quickM4Rect,
            clearBtnRect = clearBtnRect,
            cancelBtnRect = cancelBtnRect,
        )
    }

    fun render(ctx: ClickGuiFrameContext, canvas: UiCanvas, modal: KeybindCaptureModalState) {
        val pal = ctx.palette
        val controller = ctx.controller
        val mx = ctx.mouseX.toDouble()
        val my = ctx.mouseY.toDouble()

        // First compute tentative layout to detect which mouse button zone is hovered for live conflict preview
        val initialHasConflict = modal.pendingConflictKeyCode != null || modal.currentConflicts.isNotEmpty()
        val probeLayout = computeLayout(ctx.viewportWidth, ctx.viewportHeight, initialHasConflict)
        val hoveredMouseZone = MOUSE_ZONES.firstOrNull { zone ->
            zone.diagramRect(probeLayout).contains(mx, my) || zone.quickRect(probeLayout).contains(mx, my)
        }
        val hoveredConflicts = if (hoveredMouseZone != null && modal.pendingConflictKeyCode == null) {
            controller.conflictsForKeybind(modal.moduleId, modal.featureId, modal.fieldKey, hoveredMouseZone.code)
        } else emptyList()

        val activeConflictCode: Int?
        val activeConflictTargets: List<String>
        when {
            modal.pendingConflictKeyCode != null -> {
                activeConflictCode = modal.pendingConflictKeyCode
                activeConflictTargets = modal.pendingConflictTargets
            }
            hoveredConflicts.isNotEmpty() && hoveredMouseZone != null -> {
                activeConflictCode = hoveredMouseZone.code
                activeConflictTargets = hoveredConflicts
            }
            modal.currentConflicts.isNotEmpty() -> {
                activeConflictCode = modal.currentKeyCode
                activeConflictTargets = modal.currentConflicts
            }
            else -> {
                activeConflictCode = null
                activeConflictTargets = emptyList()
            }
        }

        val hasConflictBanner = activeConflictTargets.isNotEmpty()
        val layout = computeLayout(ctx.viewportWidth, ctx.viewportHeight, hasConflictBanner)
        val r = layout.modalRect

        // 1. Dimmed backdrop scrim (clicking outside cancels capture safely)
        canvas.fillRect(0, 0, ctx.viewportWidth, ctx.viewportHeight, 0x8604060E.toInt())
        ctx.addClick(UiRect(0, 0, ctx.viewportWidth, ctx.viewportHeight), UiClickLayer.KEYBIND_MODAL, onLeft = {
            controller.cancelKeybindCapture()
        })

        // 2. Elevated Obsidian Glass Modal Card
        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 11f, offsetY = 8f, spread = 16f, maxAlpha = 0xAA)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 11f, pal.popoverBg, pal.accentBorder, sheenAlpha = 0x12, rimAlpha = 0x26)
        // Swallow background clicks inside modal card so clicking empty space doesn't cancel
        ctx.addClick(r, UiClickLayer.KEYBIND_MODAL, onLeft = {})

        val compact = r.w < 320
        val pad = if (compact) 10 else 14

        // 3. Header: Icon badge + Title + Target Feature Subtitle + Close button
        val iconBadgeR = UiRect(r.x + pad, r.y + (if (compact) 9 else 11), 22, 22)
        UiDrawPrimitives.fillRoundedRect(canvas, iconBadgeR.x.toFloat(), iconBadgeR.y.toFloat(), iconBadgeR.w.toFloat(), iconBadgeR.h.toFloat(), 6f, pal.accentSoft)
        UiDrawPrimitives.strokeRoundedRect(canvas, iconBadgeR.x.toFloat(), iconBadgeR.y.toFloat(), iconBadgeR.w.toFloat(), iconBadgeR.h.toFloat(), 6f, pal.accentBorder, 1f)
        UiDrawPrimitives.drawIcon(canvas, UiIcon.KEYBIND, iconBadgeR.x + 5f, iconBadgeR.y + 5f, 12f, pal.accent)

        val titleX = iconBadgeR.right + 8
        val titleMaxW = (layout.closeBtnRect.x - titleX - 8).coerceAtLeast(60)
        val titleText = UiTextUtils.truncate(modal.featureName, titleMaxW) { canvas.measureFontText(it, 0.94f, UiFontFamily.SEMIBOLD) }
        canvas.drawFontText(titleText, titleX.toFloat(), (r.y + (if (compact) 8 else 10)).toFloat(), pal.textPrimary, 0.94f, shadow = false, family = UiFontFamily.SEMIBOLD)

        val subText = UiTextUtils.truncate(modal.bindLabel, titleMaxW) { canvas.measureFontText(it, 0.74f, UiFontFamily.REGULAR) }
        canvas.drawFontText(subText, titleX.toFloat(), (r.y + (if (compact) 21 else 24)).toFloat(), pal.textMuted, 0.74f, shadow = false, family = UiFontFamily.REGULAR)

        val closeHov = layout.closeBtnRect.contains(mx, my)
        if (closeHov) {
            UiDrawPrimitives.fillRoundedRect(canvas, layout.closeBtnRect.x.toFloat(), layout.closeBtnRect.y.toFloat(), layout.closeBtnRect.w.toFloat(), layout.closeBtnRect.h.toFloat(), 4f, pal.cardHoverBg)
        }
        UiDrawPrimitives.drawIcon(canvas, UiIcon.CLOSE, layout.closeBtnRect.x + 3f, layout.closeBtnRect.y + 3f, 10f, if (closeHov) pal.textPrimary else pal.textMuted)
        ctx.addClick(layout.closeBtnRect, UiClickLayer.KEYBIND_MODAL, onLeft = { controller.cancelKeybindCapture() })

        // 4. Listening Status Strip + Current/Captured Bind Preview Chip
        val ls = layout.listeningStripRect
        val pulsePhase = if (UiMotionEngine.reducedMotion) 1.0 else (0.55 + 0.45 * sin((System.currentTimeMillis() % 1600L) / 1600.0 * 2.0 * PI))
        val stripBorder = UiDrawPrimitives.lerpArgb(pal.borderStrong, pal.accent, 0.35 + pulsePhase * 0.45)
        UiDrawPrimitives.fillRoundedRect(canvas, ls.x.toFloat(), ls.y.toFloat(), ls.w.toFloat(), ls.h.toFloat(), 7f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, ls.x.toFloat(), ls.y.toFloat(), ls.w.toFloat(), ls.h.toFloat(), 7f, stripBorder, 1f)

        // Pulsing listening beacon dot
        val dotX = ls.x + 11f
        val dotY = ls.centerY.toFloat()
        val beaconColor = if (modal.pendingConflictKeyCode != null) 0xFFF59E0B.toInt() else pal.accent
        UiDrawPrimitives.fillCircle(canvas, dotX, dotY, (4.8f + (pulsePhase * 1.4).toFloat()), UiDrawPrimitives.multiplyAlpha(beaconColor, 0.22 * pulsePhase))
        UiDrawPrimitives.fillCircle(canvas, dotX, dotY, 2.8f, beaconColor)

        val previewCode = modal.pendingConflictKeyCode ?: hoveredMouseZone?.code ?: modal.currentKeyCode
        val chipW = if (compact) 68 else 82
        val chipRect = UiRect(ls.right - chipW - 6, ls.y + (ls.h - 20) / 2, chipW, 20)
        val listenLabel = when {
            modal.pendingConflictKeyCode != null -> "Conflict detected"
            hoveredMouseZone != null -> "Click to bind ${hoveredMouseZone.longLabel}"
            else -> "Press any key or mouse button"
        }
        val listenMaxW = (chipRect.x - (ls.x + 22) - 8).coerceAtLeast(48)
        val listenClip = UiTextUtils.truncate(listenLabel, listenMaxW) { canvas.measureFontText(it, 0.78f, UiFontFamily.MEDIUM) }
        canvas.drawFontText(listenClip, (ls.x + 21).toFloat(), ls.y + (ls.h - canvas.lineHeight(0.78f)) / 2f, pal.textPrimary, 0.78f, shadow = false, family = UiFontFamily.MEDIUM)

        UiDrawPrimitives.drawKeybindChip(
            canvas = canvas,
            rect = chipRect,
            keyCode = previewCode,
            pal = pal,
            hovered = hoveredMouseZone != null,
            capturing = false,
            conflict = activeConflictCode != null && previewCode == activeConflictCode,
            textScale = 0.74f,
        )

        // 5. Live Conflict Warning Strip (with 1-click Bind Anyway CTA when a conflicting input was pressed)
        layout.conflictRect?.let { cr ->
            val isStaged = modal.pendingConflictKeyCode != null
            val warnBg = if (isStaged) 0x2DF85149 else 0x24F59E0B
            val warnBorder = if (isStaged) 0xCCF85149.toInt() else 0xBBF59E0B.toInt()
            val warnIconCol = if (isStaged) 0xFFF87171.toInt() else 0xFFFBBF24.toInt()
            UiDrawPrimitives.fillRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 6f, warnBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 6f, warnBorder, 1f)
            UiDrawPrimitives.drawIcon(canvas, UiIcon.WARNING, cr.x + 7f, cr.y + (cr.h - 10f) / 2f, 10f, warnIconCol)

            val bindBtn = if (isStaged) layout.bindAnywayBtnRect else null
            val msgMaxW = ((bindBtn?.x ?: (cr.right - 6)) - (cr.x + 22) - 6).coerceAtLeast(48)
            val keyName = activeConflictCode?.let { UiTextUtils.formatKeybindChipLabel(it) } ?: ""
            val msg = "$keyName used by ${activeConflictTargets.joinToString(", ")}"
            val msgClip = UiTextUtils.truncate(msg, msgMaxW) { canvas.measureFontText(it, 0.72f, UiFontFamily.MEDIUM) }
            canvas.drawFontText(msgClip, (cr.x + 21).toFloat(), cr.y + (cr.h - canvas.lineHeight(0.72f)) / 2f, 0xFFFDE68A.toInt(), 0.72f, shadow = false, family = UiFontFamily.MEDIUM)

            if (bindBtn != null) {
                val bHov = bindBtn.contains(mx, my)
                UiDrawPrimitives.drawActionButton(
                    canvas, bindBtn, "Bind Anyway",
                    if (bHov) 0xFFDC2626.toInt() else 0xFF991B1B.toInt(),
                    0xFFF87171.toInt(),
                    0xFFFFFFFF.toInt(),
                    4.5f, 0.70f, bold = true,
                )
                ctx.addClick(bindBtn, UiClickLayer.KEYBIND_MODAL, onLeft = {
                    controller.confirmConflictingKeybind()
                })
            }
        }

        // 6. Left Panel: Custom-Drawn Interactive Vector Gaming Mouse Diagram
        val activeHighlightCode = modal.pendingConflictKeyCode ?: modal.currentKeyCode
        renderGamingMouseDiagram(canvas, layout, pal, activeHighlightCode, hoveredMouseZone?.code, activeConflictCode, mx, my, ctx, controller)

        // 7. Right Panel: Synchronized Mouse Button Quick-Bind List
        val rightX = layout.quickLmbRect.x
        canvas.drawFontText("MOUSE BUTTONS", rightX.toFloat(), (layout.mouseDiagramRect.y + 1).toFloat(), pal.textMuted, 0.66f, shadow = false, family = UiFontFamily.SEMIBOLD)
        for (zone in MOUSE_ZONES) {
            val qr = zone.quickRect(layout)
            val isHov = qr.contains(mx, my) || zone.diagramRect(layout).contains(mx, my)
            val isSelected = activeHighlightCode == zone.code
            val isConflict = activeConflictCode == zone.code && activeConflictTargets.isNotEmpty()
            val rowBg = when {
                isConflict -> 0x2AF85149
                isSelected -> pal.accentSoft
                isHov -> pal.cardHoverBg
                else -> pal.inputBg
            }
            val rowBorder = when {
                isConflict -> 0xCCF85149.toInt()
                isSelected -> pal.accent
                isHov -> pal.accentBorder
                else -> pal.borderSubtle
            }
            UiDrawPrimitives.fillRoundedRect(canvas, qr.x.toFloat(), qr.y.toFloat(), qr.w.toFloat(), qr.h.toFloat(), 5.5f, rowBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, qr.x.toFloat(), qr.y.toFloat(), qr.w.toFloat(), qr.h.toFloat(), 5.5f, rowBorder, 1f)

            // Badge pill on left of row
            val badgeW = 28
            val badgeR = UiRect(qr.x + 4, qr.y + (qr.h - 14).coerceAtLeast(2) / 2, badgeW, (qr.h - 4).coerceAtMost(14))
            val badgeBg = if (isSelected || isHov) UiDrawPrimitives.multiplyAlpha(pal.accent, 0.28) else 0x1AFFFFFF
            UiDrawPrimitives.fillRoundedRect(canvas, badgeR.x.toFloat(), badgeR.y.toFloat(), badgeR.w.toFloat(), badgeR.h.toFloat(), 3.5f, badgeBg)
            val bw = canvas.measureFontText(zone.shortLabel, 0.68f, UiFontFamily.MONO)
            UiDrawPrimitives.drawMonoText(canvas, zone.shortLabel, badgeR.x + (badgeR.w - bw) / 2f, badgeR.y + (badgeR.h - canvas.lineHeight(0.68f)) / 2f, if (isSelected || isHov) pal.textPrimary else pal.textSecondary, 0.68f)

            val labelX = badgeR.right + 6
            val availW = (qr.right - labelX - 14).coerceAtLeast(24)
            val clip = UiTextUtils.truncate(zone.longLabel, availW) { canvas.measureFontText(it, 0.74f, UiFontFamily.MEDIUM) }
            canvas.drawFontText(clip, labelX.toFloat(), qr.y + (qr.h - canvas.lineHeight(0.74f)) / 2f, if (isSelected || isHov) pal.textPrimary else pal.textSecondary, 0.74f, shadow = false, family = UiFontFamily.MEDIUM)

            if (isSelected) {
                UiDrawPrimitives.fillCircle(canvas, (qr.right - 8).toFloat(), qr.centerY.toFloat(), 2.4f, if (isConflict) 0xFFF85149.toInt() else pal.accent)
            }

            ctx.addClick(qr, UiClickLayer.KEYBIND_MODAL, onLeft = {
                controller.captureKeybindCode(zone.code)
            })
        }

        // 8. Footer: Shortcuts Hint + Clear Bind + Cancel
        val footDivY = layout.clearBtnRect.y - 6
        UiDrawPrimitives.drawHorizontalDivider(canvas, r.x + pad, footDivY, r.w - pad * 2, pal.borderSubtle)
        val hintMaxW = (layout.clearBtnRect.x - (r.x + pad) - 8).coerceAtLeast(0)
        if (hintMaxW >= 68) {
            val hint = UiTextUtils.truncate("Esc cancel · Bksp clear", hintMaxW) { canvas.measureFontText(it, 0.68f, UiFontFamily.MONO) }
            UiDrawPrimitives.drawMonoText(canvas, hint, (r.x + pad).toFloat(), layout.clearBtnRect.y + (layout.clearBtnRect.h - canvas.lineHeight(0.68f)) / 2f, pal.textMuted, 0.68f)
        }

        val canClear = UiTextUtils.isBoundKeyCode(modal.currentKeyCode)
        val clearHov = canClear && layout.clearBtnRect.contains(mx, my)
        UiDrawPrimitives.drawActionButton(
            canvas, layout.clearBtnRect, "Clear Bind",
            if (clearHov) 0x38F85149 else pal.inputBg,
            if (clearHov) 0xCCF85149.toInt() else pal.borderSubtle,
            when {
                !canClear -> pal.textDisabled
                clearHov -> 0xFFFCA5A5.toInt()
                else -> pal.textSecondary
            },
            5f, 0.74f,
        )
        if (canClear) {
            ctx.addClick(layout.clearBtnRect, UiClickLayer.KEYBIND_MODAL, onLeft = {
                controller.clearCapturingKeybind()
            })
        }

        val cancelHov = layout.cancelBtnRect.contains(mx, my)
        UiDrawPrimitives.drawActionButton(
            canvas, layout.cancelBtnRect, "Cancel",
            if (cancelHov) pal.cardHoverBg else pal.inputBg,
            if (cancelHov) pal.borderStrong else pal.borderSubtle,
            if (cancelHov) pal.textPrimary else pal.textSecondary,
            5f, 0.74f,
        )
        ctx.addClick(layout.cancelBtnRect, UiClickLayer.KEYBIND_MODAL, onLeft = {
            controller.cancelKeybindCapture()
        })
    }

    private fun renderGamingMouseDiagram(
        canvas: UiCanvas,
        layout: KeybindCaptureDialogLayout,
        pal: RaijinPalette,
        activeCode: Int,
        hoveredCode: Int?,
        conflictCode: Int?,
        mx: Double,
        my: Double,
        ctx: ClickGuiFrameContext,
        controller: ClickGuiController,
    ) {
        val box = layout.mouseDiagramRect
        // Subtle recessed dark-glass stage behind the vector mouse
        UiDrawPrimitives.fillRoundedRect(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 8f, 0x8C080C15.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, box.x.toFloat(), box.y.toFloat(), box.w.toFloat(), box.h.toFloat(), 8f, pal.borderSubtle, 1f)

        val lmb = layout.mouseLmbRect
        val rmb = layout.mouseRmbRect
        val mmb = layout.mouseMmbRect
        val m5 = layout.mouseM5Rect
        val m4 = layout.mouseM4Rect

        val shellX = lmb.x.toFloat()
        val shellY = lmb.y.toFloat()
        val shellW = (rmb.right - lmb.x).toFloat()
        val shellH = (box.bottom - 8 - lmb.y).toFloat().coerceAtLeast(lmb.h * 2.1f).coerceAtMost((box.h - 12).toFloat())
        val topRadius = (shellW * 0.36f).coerceAtLeast(16f)
        val palmRadius = (shellW * 0.44f).coerceAtLeast(20f)

        // Soft ambient cobalt underglow beneath mouse body
        canvas.drawAmbientGlow(
            shellX + shellW / 2f,
            shellY + shellH * 0.52f,
            shellW * 0.78f,
            shellH * 0.52f,
            UiDrawPrimitives.multiplyAlpha(pal.accent, 0.18),
        )

        // Soft shadow + ergonomic main lower palm shell
        UiDrawPrimitives.drawSoftShadow(canvas, shellX, shellY, shellW, shellH, palmRadius, offsetY = 4f, spread = 8f, maxAlpha = 0x66)
        UiDrawPrimitives.fillRoundedRect(canvas, shellX, shellY + lmb.h - 10f, shellW, shellH - lmb.h + 10f, palmRadius, 0xF0141B29.toInt(), roundTop = false, roundBottom = true)
        UiDrawPrimitives.fillRoundedRect(canvas, shellX, shellY, shellW, lmb.h.toFloat() + 6f, topRadius, 0xF0141B29.toInt(), roundTop = true, roundBottom = false)

        // Helper to compute fill/border/text colors for each interactive mouse zone
        fun zoneColors(code: Int, rect: UiRect): Triple<Int, Int, Int> {
            val isHov = hoveredCode == code || rect.contains(mx, my)
            val isAct = activeCode == code
            val isConf = conflictCode == code
            val fill = when {
                isConf && (isAct || isHov) -> 0xB8DC2626.toInt()
                isAct -> UiDrawPrimitives.multiplyAlpha(pal.accent, 0.72)
                isHov -> UiDrawPrimitives.multiplyAlpha(pal.accent, 0.40)
                else -> 0xFF1A2233.toInt()
            }
            val stroke = when {
                isConf && (isAct || isHov) -> 0xFFF87171.toInt()
                isAct -> 0xFF93C5FD.toInt()
                isHov -> pal.accent
                else -> 0xFF36425A.toInt()
            }
            val text = if (isAct || isHov) 0xFFFFFFFF.toInt() else 0xFFA3B1C6.toInt()
            return Triple(fill, stroke, text)
        }

        // Left Click (M1 / LMB) sculpted upper-left pad (pure curved fill, zero square corner overhang)
        val (lmbFill, lmbStroke, lmbText) = zoneColors(-101, lmb)
        UiDrawPrimitives.fillRoundedRect(canvas, lmb.x.toFloat(), lmb.y.toFloat(), lmb.w.toFloat(), lmb.h.toFloat(), topRadius, lmbFill, roundTop = true, roundBottom = false, roundLeft = true, roundRight = false)
        if (activeCode == -101 || hoveredCode == -101) {
            canvas.fillRect(lmb.x + 2, lmb.bottom - 2, (lmb.w - 3).coerceAtLeast(2), 2, lmbStroke)
        }
        val m1w = canvas.measureFontText("M1", 0.66f, UiFontFamily.MONO)
        UiDrawPrimitives.drawMonoText(canvas, "M1", lmb.x + (lmb.w - m1w) / 2f - 2f, lmb.y + lmb.h - 14f, lmbText, 0.66f)
        ctx.addClick(lmb, UiClickLayer.KEYBIND_MODAL, onLeft = { controller.captureKeybindCode(-101) })

        // Right Click (M2 / RMB) sculpted upper-right pad (pure curved fill, zero square corner overhang)
        val (rmbFill, rmbStroke, rmbText) = zoneColors(-103, rmb)
        UiDrawPrimitives.fillRoundedRect(canvas, rmb.x.toFloat(), rmb.y.toFloat(), rmb.w.toFloat(), rmb.h.toFloat(), topRadius, rmbFill, roundTop = true, roundBottom = false, roundLeft = false, roundRight = true)
        if (activeCode == -103 || hoveredCode == -103) {
            canvas.fillRect(rmb.x + 1, rmb.bottom - 2, (rmb.w - 3).coerceAtLeast(2), 2, rmbStroke)
        }
        val m2w = canvas.measureFontText("M2", 0.66f, UiFontFamily.MONO)
        UiDrawPrimitives.drawMonoText(canvas, "M2", rmb.x + (rmb.w - m2w) / 2f + 2f, rmb.y + rmb.h - 14f, rmbText, 0.66f)
        ctx.addClick(rmb, UiClickLayer.KEYBIND_MODAL, onLeft = { controller.captureKeybindCode(-103) })

        // Crisp center trigger seam between LMB and RMB + horizontal seam separating triggers from palm rest
        canvas.fillRect(lmb.right, lmb.y + 2, (rmb.x - lmb.right).coerceAtLeast(1), (lmb.h - 2).coerceAtLeast(4), 0xFF0A0E17.toInt())
        canvas.fillRect((shellX + 3f).toInt(), lmb.bottom, (shellW - 6f).toInt().coerceAtLeast(4), 1, 0xFF2E3950.toInt())

        // Outer shell crisp rim around full mouse body (unified smooth silhouette)
        UiDrawPrimitives.strokeRoundedRect(canvas, shellX, shellY, shellW, shellH, topRadius * 0.92f, 0xFF475569.toInt(), 1.1f)

        // Subtle recessed scroll wheel well + Middle Click (M3 / MMB) capsule with tread ribs
        UiDrawPrimitives.fillRoundedRect(canvas, mmb.x - 2f, mmb.y - 2f, mmb.w + 4f, mmb.h + 4f, 6f, 0xFF0A0E17.toInt())
        val (mmbFill, mmbStroke, _) = zoneColors(-102, mmb)
        UiDrawPrimitives.fillRoundedRect(canvas, mmb.x.toFloat(), mmb.y.toFloat(), mmb.w.toFloat(), mmb.h.toFloat(), 4.5f, mmbFill)
        UiDrawPrimitives.strokeRoundedRect(canvas, mmb.x.toFloat(), mmb.y.toFloat(), mmb.w.toFloat(), mmb.h.toFloat(), 4.5f, mmbStroke, 1.1f)
        // Tactile wheel treads
        var treadY = mmb.y + 4
        while (treadY < mmb.bottom - 3) {
            canvas.fillRect(mmb.x + 3, treadY, (mmb.w - 6).coerceAtLeast(2), 1, 0x44FFFFFF)
            treadY += 3
        }
        // Register MMB click AFTER LMB/RMB so scroll wheel sits strictly on top in hit testing!
        ctx.addClick(mmb, UiClickLayer.KEYBIND_MODAL, onLeft = { controller.captureKeybindCode(-102) })

        // Sculpted palm-rest contour + subtle glowing Raijin emblem on mouse palm
        val emblemSize = (shellW * 0.24f).coerceIn(12f, 18f)
        UiDrawPrimitives.drawRaijinEmblem(canvas, shellX + (shellW - emblemSize) / 2f, shellY + lmb.h + (shellH - lmb.h - emblemSize) * 0.52f, emblemSize)

        // Left-flank protruding side buttons: M5 (Forward, upper) and M4 (Back, lower)
        fun drawSideThumbButton(code: Int, rect: UiRect, tag: String) {
            val (fill, stroke, textCol) = zoneColors(code, rect)
            UiDrawPrimitives.fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 3.5f, fill, roundTop = true, roundBottom = true, roundLeft = true, roundRight = false)
            UiDrawPrimitives.strokeRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 3.5f, stroke, if (activeCode == code || hoveredCode == code) 1.3f else 1f)
            // Compact callout label to the left of the thumb button if space permits
            val tw = canvas.measureFontText(tag, 0.62f, UiFontFamily.MONO)
            if (rect.x - tw - 3 >= box.x + 2) {
                UiDrawPrimitives.drawMonoText(canvas, tag, (rect.x - tw - 3).toFloat(), rect.y + (rect.h - canvas.lineHeight(0.62f)) / 2f, textCol, 0.62f)
            }
            ctx.addClick(rect, UiClickLayer.KEYBIND_MODAL, onLeft = { controller.captureKeybindCode(code) })
        }
        drawSideThumbButton(-105, m5, "M5")
        drawSideThumbButton(-104, m4, "M4")
    }
}
