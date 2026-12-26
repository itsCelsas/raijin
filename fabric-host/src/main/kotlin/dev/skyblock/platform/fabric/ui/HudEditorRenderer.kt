package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.UiThemeTokens
import kotlin.math.roundToInt

/**
 * Renderer for Strata's 2040 Spatial HUD Studio:
 * - Subtle alignment grid + Vanilla safe-zone guides (Hotbar, Bossbar, Chat) during drag
 * - High-contrast magnetic snap lines + Figma-style pixel-distance callouts
 * - Floating Selected Widget Inspector Pill (tabular Geist Mono readout + Center H/V + Settings)
 * - Responsive zero-collision glass toolbar (`Snap`, `Grid`, `Hidden`, `Profile`, `Undo`, `Redo`, `Reset`, `Top/Bot`, `?`, WCAG-safe `Done`)
 * - On-demand `?` Shortcut Help popover + Right-Click Context Menu
 */
class HudEditorRenderer(
    private val runtime: PlatformRuntime,
    private val controller: HudEditorController,
) {
    fun render(
        canvas: UiCanvas,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        val tokens = runtime.currentTokens()
        val cfg = runtime.currentConfig()
        val pal = StrataPalette.from(tokens, cfg.panelOpacity.coerceAtLeast(0.84), cfg.surfaceTintIntensity)
        val density = UiDensityProfile.forViewport(viewportWidth, viewportHeight)

        // 0. Optional subtle alignment grid overlay
        if (controller.showGrid) {
            val step = if (density.compact) 24 else 32
            var gx = step
            while (gx < viewportWidth) {
                canvas.fillRect(gx, 0, 1, viewportHeight, 0x14FFFFFF)
                gx += step
            }
            var gy = step
            while (gy < viewportHeight) {
                canvas.fillRect(0, gy, viewportWidth, 1, 0x14FFFFFF)
                gy += step
            }
        }

        // 0b. Subtle Vanilla Safe-Zone Guides (Hotbar, Bossbar, Chat) while actively dragging a widget!
        if (controller.draggingAnchorKey != null) {
            renderVanillaSafeZones(canvas, viewportWidth, viewportHeight)
        }

        // 1. High-contrast magnetic snap guides + Figma-style pixel-distance callouts
        for (line in controller.activeSnapLines) {
            val color = if (line.accent) 0xE8F43F8E.toInt() else 0xE822D3EE.toInt()
            if (line.vertical) {
                UiDrawPrimitives.drawDashedLine(canvas, line.position, 0, line.position, viewportHeight, color, 4, 3)
                line.label?.let { lbl ->
                    val tw = canvas.measureFontText(lbl, 0.72f, UiFontFamily.MONO) + 10
                    val bx = (line.position + 5).coerceIn(6, (viewportWidth - tw - 6).coerceAtLeast(6))
                    UiDrawPrimitives.fillRoundedRect(canvas, bx.toFloat(), 8f, tw.toFloat(), 15f, 4f, 0xF2101522.toInt())
                    UiDrawPrimitives.strokeRoundedRect(canvas, bx.toFloat(), 8f, tw.toFloat(), 15f, 4f, color, 1f)
                    UiDrawPrimitives.drawMonoText(canvas, lbl, (bx + 5).toFloat(), 11.5f, color, 0.72f)
                }
            } else {
                UiDrawPrimitives.drawDashedLine(canvas, 0, line.position, viewportWidth, line.position, color, 4, 3)
                line.label?.let { lbl ->
                    val tw = canvas.measureFontText(lbl, 0.72f, UiFontFamily.MONO) + 10
                    val by = (line.position + 5).coerceIn(6, (viewportHeight - 48).coerceAtLeast(6))
                    UiDrawPrimitives.fillRoundedRect(canvas, 8f, by.toFloat(), tw.toFloat(), 15f, 4f, 0xF2101522.toInt())
                    UiDrawPrimitives.strokeRoundedRect(canvas, 8f, by.toFloat(), tw.toFloat(), 15f, 4f, color, 1f)
                    UiDrawPrimitives.drawMonoText(canvas, lbl, 13f, (by + 3.5f), color, 0.72f)
                }
            }
        }

        // Figma-style pixel-distance measurement ticks during drag
        for (dc in controller.activeDistanceCallouts) {
            val col = 0xD838BDF8.toInt()
            if (dc.y1 == dc.y2) {
                val xMin = minOf(dc.x1, dc.x2)
                val xMax = maxOf(dc.x1, dc.x2)
                canvas.fillRect(xMin, dc.y1, (xMax - xMin).coerceAtLeast(1), 1, col)
                canvas.fillRect(xMin, dc.y1 - 3, 1, 7, col)
                canvas.fillRect(xMax, dc.y1 - 3, 1, 7, col)
                val tag = "${dc.pixels}px"
                val tw = canvas.measureFontText(tag, 0.68f, UiFontFamily.MONO) + 6
                val tx = ((xMin + xMax) / 2 - tw / 2).coerceIn(4, (viewportWidth - tw - 4).coerceAtLeast(4))
                val ty = (dc.y1 - 15).coerceAtLeast(4)
                UiDrawPrimitives.fillRoundedRect(canvas, tx.toFloat(), ty.toFloat(), tw.toFloat(), 12f, 3f, 0xEC0D121D.toInt())
                UiDrawPrimitives.drawMonoText(canvas, tag, (tx + 3).toFloat(), ty + 2f, col, 0.68f)
            } else {
                val yMin = minOf(dc.y1, dc.y2)
                val yMax = maxOf(dc.y1, dc.y2)
                canvas.fillRect(dc.x1, yMin, 1, (yMax - yMin).coerceAtLeast(1), col)
                canvas.fillRect(dc.x1 - 3, yMin, 7, 1, col)
                canvas.fillRect(dc.x1 - 3, yMax, 7, 1, col)
                val tag = "${dc.pixels}px"
                val tw = canvas.measureFontText(tag, 0.68f, UiFontFamily.MONO) + 6
                val tx = (dc.x1 + 5).coerceIn(4, (viewportWidth - tw - 4).coerceAtLeast(4))
                val ty = ((yMin + yMax) / 2 - 6).coerceIn(4, (viewportHeight - 16).coerceAtLeast(4))
                UiDrawPrimitives.fillRoundedRect(canvas, tx.toFloat(), ty.toFloat(), tw.toFloat(), 12f, 3f, 0xEC0D121D.toInt())
                UiDrawPrimitives.drawMonoText(canvas, tag, (tx + 3).toFloat(), ty + 2f, col, 0.68f)
            }
        }

        // 2. Selection outlines, hover states, and 4 draggable corner handles
        val hoveredWidget = if (controller.contextMenu == null && !controller.hiddenDrawerOpen && !controller.shortcutsHelpOpen) {
            controller.hitTest(mouseX.toDouble(), mouseY.toDouble(), viewportWidth, viewportHeight)
        } else null
        val hoveredHandle = if (controller.contextMenu == null && !controller.hiddenDrawerOpen && !controller.shortcutsHelpOpen) {
            controller.hitTestResizeHandle(mouseX.toDouble(), mouseY.toDouble(), viewportWidth, viewportHeight)
        } else null

        for (reg in controller.widgets()) {
            val anchor = controller.anchorFor(reg, viewportWidth, viewportHeight)
            if (!anchor.visible) continue
            val rect = controller.widgetRect(reg, viewportWidth, viewportHeight)
            val selected = controller.selectedAnchorKey == anchor.anchorKey
            val hovered = hoveredWidget?.widget?.anchorKey == anchor.anchorKey

            if (selected) {
                UiDrawPrimitives.strokeRoundedRect(
                    canvas,
                    rect.x.toFloat(),
                    rect.y.toFloat(),
                    rect.w.toFloat(),
                    rect.h.toFloat(),
                    5f,
                    tokens.hudSelectionOutline,
                    1.5f,
                )
                val corners = listOf(
                    ResizeCorner.TOP_LEFT to (rect.x to rect.y),
                    ResizeCorner.TOP_RIGHT to (rect.right to rect.y),
                    ResizeCorner.BOTTOM_LEFT to (rect.x to rect.bottom),
                    ResizeCorner.BOTTOM_RIGHT to (rect.right to rect.bottom),
                )
                for ((corner, pt) in corners) {
                    val active = controller.resizingCorner == corner || hoveredHandle?.second == corner
                    drawCornerHandle(canvas, pt.first, pt.second, tokens.hudSelectionOutline, active)
                }
            } else {
                val borderCol = if (hovered) 0xCC94A3B8.toInt() else 0x88424D66.toInt()
                UiDrawPrimitives.drawDashedRoundedRect(canvas, rect.x - 1, rect.y - 1, rect.w + 2, rect.h + 2, borderCol, 3, 3)
            }
        }

        // 2a. Floating Selected Widget Inspector Pill (coords + scale + Center H/V + Settings)
        controller.computeSelectedInspectorPill(viewportWidth, viewportHeight)?.let { pill ->
            renderSelectedInspectorPill(canvas, pill, pal, viewportWidth, viewportHeight, mouseX, mouseY)
        }

        // 2b. Optional Hidden Widgets Popover Drawer
        renderHiddenDrawer(canvas, tokens, pal, viewportWidth, viewportHeight, mouseX, mouseY)

        // 2c. Optional `?` Shortcut Help Popover
        renderShortcutsHelpPopover(canvas, pal, viewportWidth, viewportHeight)

        // 3. Right-click Context Menu (and optional Provider picker submenu)
        controller.contextMenu?.let { menu ->
            renderContextMenu(canvas, menu, tokens, pal, viewportWidth, viewportHeight, mouseX, mouseY)
        }

        // 4. Responsive Zero-Collision Glass Toolbar
        renderBottomBar(canvas, tokens, pal, viewportWidth, viewportHeight, mouseX, mouseY)
    }

    private fun renderVanillaSafeZones(canvas: UiCanvas, vw: Int, vh: Int) {
        val zoneCol = 0x38F59E0B
        val borderCol = 0x66F59E0B
        // Vanilla Hotbar + Hearts safe zone (bottom center 184x38)
        if (vw >= 220 && vh >= 160) {
            val hbW = 184.coerceAtMost(vw - 16)
            val hbR = UiRect((vw - hbW) / 2, vh - 40, hbW, 38)
            UiDrawPrimitives.fillRoundedRect(canvas, hbR.x.toFloat(), hbR.y.toFloat(), hbR.w.toFloat(), hbR.h.toFloat(), 4f, zoneCol)
            UiDrawPrimitives.drawDashedRoundedRect(canvas, hbR.x, hbR.y, hbR.w, hbR.h, borderCol, 3, 3)
            UiDrawPrimitives.drawMonoText(canvas, "Hotbar Safe Zone", (hbR.x + 6).toFloat(), (hbR.y + 4).toFloat(), 0xCCFDE68A.toInt(), 0.68f)
        }
        // Vanilla Bossbar safe zone (top center 182x20)
        if (vw >= 220 && vh >= 180) {
            val bbW = 182.coerceAtMost(vw - 16)
            val bbR = UiRect((vw - bbW) / 2, 10, bbW, 18)
            UiDrawPrimitives.fillRoundedRect(canvas, bbR.x.toFloat(), bbR.y.toFloat(), bbR.w.toFloat(), bbR.h.toFloat(), 4f, zoneCol)
            UiDrawPrimitives.drawDashedRoundedRect(canvas, bbR.x, bbR.y, bbR.w, bbR.h, borderCol, 3, 3)
            UiDrawPrimitives.drawMonoText(canvas, "Bossbar", (bbR.x + 6).toFloat(), (bbR.y + 4).toFloat(), 0xCCFDE68A.toInt(), 0.68f)
        }
    }

    private fun renderSelectedInspectorPill(
        canvas: UiCanvas,
        pill: HudSelectedInspectorLayout,
        pal: StrataPalette,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        val reg = controller.widgets().firstOrNull { it.widget.anchorKey == pill.anchorKey } ?: return
        val anchor = controller.anchorFor(reg, viewportWidth, viewportHeight)
        val rect = controller.widgetRect(reg, viewportWidth, viewportHeight)
        val r = pill.pillRect

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, offsetY = 3f, spread = 6f, maxAlpha = 0x70)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, pal.popoverBg, pal.accentBorder, sheenAlpha = 0x0C, rimAlpha = 0x20)

        val scHundredths = (anchor.scale * 100.0).roundToInt()
        val scStr = "${scHundredths / 100}.${(scHundredths % 100).toString().padStart(2, '0')}x"
        val readout = "${pill.displayName} · ${rect.x},${rect.y} · $scStr"
        val maxTxtW = (pill.centerHRect.x - r.x - 10).coerceAtLeast(36)
        UiDrawPrimitives.drawMonoText(canvas, readout, (r.x + 7).toFloat(), r.y + (r.h - canvas.lineHeight(0.72f)) / 2f, pal.textPrimary, 0.72f, maxTxtW)

        fun drawMiniBtn(btn: UiRect, icon: UiIcon, tip: String) {
            val hov = btn.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.fillRoundedRect(canvas, btn.x.toFloat(), btn.y.toFloat(), btn.w.toFloat(), btn.h.toFloat(), 3.5f, if (hov) pal.accentSoft else pal.inputBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, btn.x.toFloat(), btn.y.toFloat(), btn.w.toFloat(), btn.h.toFloat(), 3.5f, if (hov) pal.accentBorder else pal.borderSubtle)
            UiDrawPrimitives.drawIcon(canvas, icon, btn.x + 4f, btn.y + 3f, 10f, if (hov) pal.accent else pal.textSecondary)
            if (hov) {
                UiDrawPrimitives.drawTooltip(canvas, tip, null, emptyList(), null, mouseX, mouseY, viewportWidth, viewportHeight, pal.accent, r)
            }
        }
        drawMiniBtn(pill.centerHRect, UiIcon.ALIGN_H, "Center Horizontally")
        drawMiniBtn(pill.centerVRect, UiIcon.ALIGN_V, "Center Vertically")
        drawMiniBtn(pill.settingsRect, UiIcon.SETTINGS, "Open Feature Settings")
    }

    private fun renderShortcutsHelpPopover(canvas: UiCanvas, pal: StrataPalette, vw: Int, vh: Int) {
        val r = controller.computeShortcutsHelpRect(vw, vh) ?: return
        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, offsetY = 4f, spread = 10f, maxAlpha = 0x8A)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, pal.popoverBg, pal.borderStrong, sheenAlpha = 0x0E, rimAlpha = 0x20)

        canvas.drawFontText("Strata HUD Shortcuts", (r.x + 10).toFloat(), (r.y + 8).toFloat(), pal.textPrimary, 0.84f, shadow = false, family = UiFontFamily.SEMIBOLD)
        UiDrawPrimitives.drawHorizontalDivider(canvas, r.x + 8, r.y + 23, r.w - 16, pal.borderSubtle)

        val rows = listOf(
            "Drag / Corners" to "Move & resize widget",
            "Scroll Wheel" to "Scale selected (±5%)",
            "Arrows / Shift" to "Nudge 1px / 5px",
            "Right-Click" to "Scale, provider, hide",
            "G / R / H" to "Grid · Reset · Hide",
            "Ctrl+Z / Ctrl+Y" to "Undo & Redo layout",
        )
        var y = r.y + 28
        for ((k, v) in rows) {
            if (y + 16 > r.bottom - 4) break
            UiDrawPrimitives.drawMonoText(canvas, k, (r.x + 10).toFloat(), y.toFloat(), pal.accent, 0.72f)
            val vwMax = (r.w - 102).coerceAtLeast(48)
            val clip = UiTextUtils.truncate(v, vwMax) { canvas.measureFontText(it, 0.74f, UiFontFamily.REGULAR) }
            canvas.drawFontText(clip, (r.x + 96).toFloat(), y.toFloat(), pal.textSecondary, 0.74f, shadow = false, family = UiFontFamily.REGULAR)
            y += 18
        }
    }

    private fun drawCornerHandle(canvas: UiCanvas, cx: Int, cy: Int, borderArgb: Int, highlighted: Boolean) {
        val half = if (highlighted) 3.8f else 3.1f
        val size = half * 2f
        val fill = if (highlighted) borderArgb else 0xFFFFFFFF.toInt()
        val stroke = if (highlighted) 0xFFFFFFFF.toInt() else borderArgb
        UiDrawPrimitives.fillRoundedRect(canvas, cx - half, cy - half, size, size, 1.5f, fill)
        UiDrawPrimitives.strokeRoundedRect(canvas, cx - half, cy - half, size, size, 1.5f, stroke, 1f)
    }

    private fun renderContextMenu(
        canvas: UiCanvas,
        menu: HudContextMenuState,
        tokens: UiThemeTokens,
        pal: StrataPalette,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        val layout = controller.computeContextMenuLayout(menu, viewportWidth, viewportHeight)
        val r = layout.menuRect
        val anchor = runtime.hudAnchor(menu.anchorKey)
        val scale = anchor?.scale ?: 1.0

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, offsetY = 4f, spread = 10f, maxAlpha = 0x86)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, pal.popoverBg, pal.borderStrong, sheenAlpha = 0x0E, rimAlpha = 0x20)

        // Header: display name + shared badge
        val sharedW = if (menu.sharedCanonical) canvas.measureFontText("shared", 0.70f, UiFontFamily.MONO) else 0
        if (menu.sharedCanonical) {
            UiDrawPrimitives.drawMonoText(canvas, "shared", (r.right - 10 - sharedW).toFloat(), (r.y + 10).toFloat(), pal.textMuted, 0.70f)
        }
        val titleClip = UiTextUtils.truncate(menu.displayName, (r.w - 24 - sharedW).coerceAtLeast(36)) { canvas.measureFontText(it, 0.86f, UiFontFamily.SEMIBOLD) }
        canvas.drawFontText(titleClip, (r.x + 10).toFloat(), (r.y + 9).toFloat(), pal.textPrimary, 0.86f, shadow = false, family = UiFontFamily.SEMIBOLD)
        UiDrawPrimitives.drawHorizontalDivider(canvas, r.x + 1, r.y + 27, r.w - 2, pal.borderSubtle)

        // Inline Fill-Bar Scale Slider
        val sr = layout.scaleSliderRect
        val scaleHov = sr.contains(mouseX.toDouble(), mouseY.toDouble())
        val norm = ((scale - 0.5) / 2.5).coerceIn(0.0, 1.0)
        UiDrawPrimitives.fillRoundedRect(canvas, sr.x.toFloat(), sr.y.toFloat(), sr.w.toFloat(), sr.h.toFloat(), 4f, if (scaleHov) pal.cardHoverBg else pal.inputBg)
        val fillW = (sr.w * norm).roundToInt().coerceIn(0, sr.w)
        if (fillW > 0) {
            UiDrawPrimitives.fillRoundedRect(canvas, sr.x.toFloat(), sr.y.toFloat(), fillW.toFloat(), sr.h.toFloat(), 4f, pal.accentSoft)
            canvas.fillRect(sr.x + 1, sr.y + sr.h - 2, (fillW - 1).coerceAtLeast(1), 2, pal.accent)
        }
        val hundredths = (scale * 100.0).roundToInt()
        val scText = "${hundredths / 100}.${(hundredths % 100).toString().padStart(2, '0')}x"
        val scW = canvas.measureFontText(scText, 0.76f, UiFontFamily.MONO)
        canvas.drawFontText("Scale", (sr.x + 8).toFloat(), sr.y + (sr.h - canvas.lineHeight(0.80f)) / 2f, pal.textPrimary, 0.80f, shadow = false, family = UiFontFamily.MEDIUM)
        UiDrawPrimitives.drawMonoText(canvas, scText, (sr.right - 8 - scW).toFloat(), sr.y + (sr.h - canvas.lineHeight(0.76f)) / 2f, pal.textPrimary, 0.76f)

        // Provider row (ONLY rendered when >1 provider exists!)
        layout.providerRowRect?.let { pr ->
            val provHov = pr.contains(mouseX.toDouble(), mouseY.toDouble()) || menu.providerPickerOpen
            if (provHov) {
                UiDrawPrimitives.fillRoundedRect(canvas, pr.x.toFloat(), pr.y.toFloat(), pr.w.toFloat(), pr.h.toFloat(), 4.5f, pal.cardHoverBg)
            }
            val provName = runtime.getModule(menu.moduleId)?.manifest?.name?.substringBefore(' ') ?: menu.moduleId
            val provW = canvas.measureFontText(provName, 0.76f, UiFontFamily.MONO)
            canvas.drawFontText("Provider", (r.x + 10).toFloat(), pr.y + (pr.h - canvas.lineHeight(0.80f)) / 2f, pal.textPrimary, 0.80f, shadow = false, family = UiFontFamily.MEDIUM)
            UiDrawPrimitives.drawMonoText(canvas, provName, (r.right - 22 - provW).toFloat(), pr.y + (pr.h - canvas.lineHeight(0.76f)) / 2f, pal.accent, 0.76f)
            UiDrawPrimitives.drawIcon(canvas, UiIcon.CHEVRON_RIGHT, (r.right - 16).toFloat(), pr.y + (pr.h - 9f) / 2f, 9f, pal.textMuted)
        }

        // Open Settings row
        val setR = layout.settingsRowRect
        val setHov = setR.contains(mouseX.toDouble(), mouseY.toDouble())
        if (setHov) {
            UiDrawPrimitives.fillRoundedRect(canvas, setR.x.toFloat(), setR.y.toFloat(), setR.w.toFloat(), setR.h.toFloat(), 4.5f, pal.cardHoverBg)
        }
        UiDrawPrimitives.drawIcon(canvas, UiIcon.SETTINGS, (r.x + 10).toFloat(), setR.y + (setR.h - 10f) / 2f, 10f, if (setHov) pal.accent else pal.textMuted)
        canvas.drawFontText("Open Settings", (r.x + 24).toFloat(), setR.y + (setR.h - canvas.lineHeight(0.80f)) / 2f, if (setHov) pal.textPrimary else pal.textSecondary, 0.80f, shadow = false, family = UiFontFamily.MEDIUM)

        // Reset Position & Hide row
        val resR = layout.resetRowRect
        val hideR = layout.hideRowRect
        val resHov = resR.contains(mouseX.toDouble(), mouseY.toDouble())
        val hideHov = hideR.contains(mouseX.toDouble(), mouseY.toDouble())
        if (resHov) UiDrawPrimitives.fillRoundedRect(canvas, resR.x.toFloat(), resR.y.toFloat(), resR.w.toFloat(), resR.h.toFloat(), 4.5f, pal.cardHoverBg)
        if (hideHov) UiDrawPrimitives.fillRoundedRect(canvas, hideR.x.toFloat(), hideR.y.toFloat(), hideR.w.toFloat(), hideR.h.toFloat(), 4.5f, 0x33F85149)

        canvas.drawFontText("Reset Pos", (r.x + 10).toFloat(), resR.y + (resR.h - canvas.lineHeight(0.78f)) / 2f, if (resHov) pal.textPrimary else pal.textMuted, 0.78f, shadow = false, family = UiFontFamily.MEDIUM)
        val hideW = canvas.measureFontText("Hide", 0.78f, UiFontFamily.MEDIUM)
        canvas.drawFontText("Hide", (r.right - 10 - hideW).toFloat(), resR.y + (resR.h - canvas.lineHeight(0.78f)) / 2f, if (hideHov) 0xFFF85149.toInt() else pal.textMuted, 0.78f, shadow = false, family = UiFontFamily.MEDIUM)

        // Provider Picker Submenu
        layout.providerSubmenuRect?.let { sub ->
            val choices = controller.providerOptionsForContextMenu(menu)
            UiDrawPrimitives.drawSoftShadow(canvas, sub.x.toFloat(), sub.y.toFloat(), sub.w.toFloat(), sub.h.toFloat(), 7f, offsetY = 4f, spread = 8f, maxAlpha = 0x80)
            UiDrawPrimitives.drawGlassSurface(canvas, sub.x.toFloat(), sub.y.toFloat(), sub.w.toFloat(), sub.h.toFloat(), 7f, pal.popoverBg, pal.borderStrong)

            var sy = sub.y + 6
            for (choice in choices) {
                val cRect = UiRect(sub.x + 5, sy, sub.w - 10, 22)
                val cHov = cRect.contains(mouseX.toDouble(), mouseY.toDouble())
                when {
                    choice.active -> UiDrawPrimitives.fillRoundedRect(canvas, cRect.x.toFloat(), cRect.y.toFloat(), cRect.w.toFloat(), cRect.h.toFloat(), 4.5f, pal.accentSoft)
                    cHov -> UiDrawPrimitives.fillRoundedRect(canvas, cRect.x.toFloat(), cRect.y.toFloat(), cRect.w.toFloat(), cRect.h.toFloat(), 4.5f, pal.cardHoverBg)
                }
                UiDrawPrimitives.fillCircle(canvas, cRect.x + 8f, cRect.centerY.toFloat(), 2.3f, tokens.semanticVerifiedGreen)
                val rightLbl = if (choice.active) "active" else choice.version
                val rw = canvas.measureFontText(rightLbl, 0.72f, UiFontFamily.MONO)
                val cyText = cRect.y + (cRect.h - canvas.lineHeight(0.78f)) / 2f
                val dClip = UiTextUtils.truncate(choice.displayName, (cRect.w - rw - 24).coerceAtLeast(32)) { canvas.measureFontText(it, 0.78f, UiFontFamily.MEDIUM) }
                canvas.drawFontText(dClip, (cRect.x + 16).toFloat(), cyText, if (choice.active) pal.textPrimary else pal.textSecondary, 0.78f, shadow = false, family = UiFontFamily.MEDIUM)
                UiDrawPrimitives.drawMonoText(canvas, rightLbl, (cRect.right - 6 - rw).toFloat(), cyText, if (choice.active) pal.accent else pal.textMuted, 0.72f)
                sy += 24
            }
        }
    }

    private fun renderHiddenDrawer(
        canvas: UiCanvas,
        tokens: UiThemeTokens,
        pal: StrataPalette,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        val dr = controller.computeHiddenDrawerRect(viewportWidth, viewportHeight) ?: return
        val hidden = controller.hiddenWidgets()

        UiDrawPrimitives.drawSoftShadow(canvas, dr.x.toFloat(), dr.y.toFloat(), dr.w.toFloat(), dr.h.toFloat(), 8f, offsetY = 4f, spread = 8f, maxAlpha = 0x84)
        UiDrawPrimitives.drawGlassSurface(canvas, dr.x.toFloat(), dr.y.toFloat(), dr.w.toFloat(), dr.h.toFloat(), 8f, pal.popoverBg, pal.borderStrong)

        canvas.drawFontText("Hidden HUDs (${hidden.size})", (dr.x + 10).toFloat(), (dr.y + 7).toFloat(), pal.textPrimary, 0.80f, shadow = false, family = UiFontFamily.SEMIBOLD)
        UiDrawPrimitives.drawHorizontalDivider(canvas, dr.x + 1, dr.y + 22, dr.w - 2, pal.borderSubtle)

        val listTop = dr.y + 25
        val footY = dr.bottom - 22
        val listH = (footY - listTop - 2).coerceAtLeast(18)
        val contentH = hidden.size * 20
        controller.hiddenDrawerMaxScroll = (contentH - listH).coerceAtLeast(0)
        controller.hiddenDrawerScrollOffset = controller.hiddenDrawerScrollOffset.coerceIn(0, controller.hiddenDrawerMaxScroll)

        canvas.pushScissor(dr.x + 2, listTop, dr.w - 4, listH)
        try {
            var ry = listTop - controller.hiddenDrawerScrollOffset
            if (hidden.isEmpty()) {
                canvas.drawFontText("All HUD widgets visible", (dr.x + 10).toFloat(), (listTop + 4).toFloat(), pal.textMuted, 0.76f, shadow = false, family = UiFontFamily.REGULAR)
            } else {
                val rowW = dr.w - (if (controller.hiddenDrawerMaxScroll > 0) 16 else 10)
                for (reg in hidden) {
                    val rowRect = UiRect(dr.x + 5, ry, rowW, 18)
                    if (rowRect.bottom >= listTop && rowRect.y <= listTop + listH) {
                        val hov = rowRect.contains(mouseX.toDouble(), mouseY.toDouble())
                        if (hov) UiDrawPrimitives.fillRoundedRect(canvas, rowRect.x.toFloat(), rowRect.y.toFloat(), rowRect.w.toFloat(), rowRect.h.toFloat(), 4f, pal.cardHoverBg)
                        val showW = canvas.measureFontText("Show", 0.74f, UiFontFamily.SEMIBOLD)
                        val ty = rowRect.y + (rowRect.h - canvas.lineHeight(0.76f)) / 2f
                        val clip = UiTextUtils.truncate(reg.widget.displayName, (rowRect.w - showW - 14).coerceAtLeast(30)) { canvas.measureFontText(it, 0.76f, UiFontFamily.MEDIUM) }
                        canvas.drawFontText(clip, (rowRect.x + 5).toFloat(), ty, pal.textPrimary, 0.76f, shadow = false, family = UiFontFamily.MEDIUM)
                        canvas.drawFontText("Show", (rowRect.right - 5 - showW).toFloat(), ty, pal.accent, 0.74f, shadow = false, family = UiFontFamily.SEMIBOLD)
                    }
                    ry += 20
                }
            }
        } finally {
            canvas.popScissor()
        }
        UiDrawPrimitives.drawScrollbar(canvas, dr.right - 5, listTop + 1, (listH - 2).coerceAtLeast(12), controller.hiddenDrawerScrollOffset, controller.hiddenDrawerMaxScroll, contentH, tokens.accentColor)

        UiDrawPrimitives.drawHorizontalDivider(canvas, dr.x + 1, footY, dr.w - 2, pal.borderSubtle)
        val allRect = UiRect(dr.x + 6, footY + 3, dr.w - 12, 16)
        val allHov = allRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (allHov && hidden.isNotEmpty()) UiDrawPrimitives.fillRoundedRect(canvas, allRect.x.toFloat(), allRect.y.toFloat(), allRect.w.toFloat(), allRect.h.toFloat(), 4f, pal.cardHoverBg)
        val allLabel = "Show All"
        val aw = canvas.measureFontText(allLabel, 0.76f, UiFontFamily.SEMIBOLD)
        canvas.drawFontText(allLabel, (allRect.centerX - aw / 2).toFloat(), footY + 6f, if (hidden.isNotEmpty()) pal.accent else pal.textDisabled, 0.76f, shadow = false, family = UiFontFamily.SEMIBOLD)
    }

    private fun renderBottomBar(
        canvas: UiCanvas,
        tokens: UiThemeTokens,
        pal: StrataPalette,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        val bar = controller.computeBottomBarLayout(viewportWidth, viewportHeight)
        val r = bar.barRect
        val scale = if (r.h <= 26) 0.74f else 0.80f

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 9f, offsetY = 5f, spread = 12f, maxAlpha = 0x88)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 9f, pal.popoverBg, pal.borderStrong, sheenAlpha = 0x10, rimAlpha = 0x24)

        val emblemSize = if (r.h <= 26) 13f else 16f
        UiDrawPrimitives.drawStrataEmblem(canvas, (r.x + 7).toFloat(), r.y + (r.h - emblemSize) / 2f, emblemSize)
        if (bar.showBrandLabel) {
            canvas.drawFontText(
                "Strata HUD",
                (r.x + 27).toFloat(),
                r.y + (r.h - canvas.lineHeight(0.82f)) / 2f,
                pal.textPrimary,
                0.82f,
                shadow = false,
                family = UiFontFamily.SEMIBOLD,
            )
        }

        var hoveredDockTooltip: Pair<UiRect, Pair<String, String>>? = null

        fun drawBarBtn(
            rect: UiRect,
            label: String,
            active: Boolean,
            enabled: Boolean = true,
            danger: Boolean = false,
            icon: UiIcon? = null,
            tipTitle: String? = null,
            tipBody: String? = null,
        ) {
            val hov = enabled && rect.contains(mouseX.toDouble(), mouseY.toDouble())
            if (hov && tipTitle != null && tipBody != null) {
                hoveredDockTooltip = rect to (tipTitle to tipBody)
            }
            val bg = when {
                danger -> 0xFF991B1B.toInt()
                active -> pal.accentSoft
                hov -> pal.cardHoverBg
                else -> pal.inputBg
            }
            val border = when {
                danger -> 0xFFF85149.toInt()
                active -> pal.accentBorder
                hov -> pal.borderStrong
                else -> pal.borderSubtle
            }
            val fg = when {
                danger -> 0xFFFFFFFF.toInt()
                !enabled -> pal.textDisabled
                active -> pal.textPrimary
                hov -> pal.textPrimary
                else -> pal.textSecondary
            }
            UiDrawPrimitives.drawActionButton(
                canvas = canvas,
                rect = rect,
                label = label,
                bgArgb = bg,
                borderArgb = border,
                textArgb = fg,
                radius = 5f,
                scale = scale,
                bold = active || danger,
                icon = if (rect.w >= 46) icon else null,
            )
        }

        val divY = r.y + 6
        val divH = (r.h - 12).coerceAtLeast(8)
        drawBarBtn(bar.snapRect, "Snap", active = controller.snapEnabled, icon = UiIcon.MAGNET, tipTitle = "Magnetic Snap", tipBody = "Snap widgets to edges, centers, siblings, and grid lines.")
        drawBarBtn(bar.gridRect, "Grid", active = controller.showGrid, icon = UiIcon.GRID, tipTitle = "Alignment Grid (G)", tipBody = "Toggle visual alignment grid and grid snapping.")
        UiDrawPrimitives.drawVerticalDivider(canvas, bar.gridRect.right + ((bar.hiddenRect.x - bar.gridRect.right) / 2), divY, divH, pal.borderSubtle)

        val hiddenLbl = if (bar.hiddenRect.w < 54) "H(${controller.hiddenCount()})" else "Hidden (${controller.hiddenCount()})"
        drawBarBtn(bar.hiddenRect, hiddenLbl, active = controller.hiddenDrawerOpen, tipTitle = "Hidden Widgets", tipBody = "Show or restore hidden HUD widgets.")
        val profLbl = if (bar.profileRect.w < 68) runtime.activeProfileName else "Profile: ${runtime.activeProfileName}"
        drawBarBtn(bar.profileRect, profLbl, active = false, tipTitle = "Profile: ${runtime.activeProfileName}", tipBody = "Click to cycle active Strata profile.")

        if (bar.undoRect != null || bar.redoRect != null || bar.resetAllRect != null || bar.flipRect != null || bar.helpRect != null) {
            UiDrawPrimitives.drawVerticalDivider(canvas, bar.profileRect.right + 4, divY, divH, pal.borderSubtle)
        }
        bar.undoRect?.let { drawBarBtn(it, "Undo", active = false, enabled = controller.canUndo, icon = UiIcon.UNDO, tipTitle = "Undo (Ctrl+Z)", tipBody = "Revert last HUD move, scale, or reset.") }
        bar.redoRect?.let { drawBarBtn(it, "Redo", active = false, enabled = controller.canRedo, icon = UiIcon.REDO, tipTitle = "Redo (Ctrl+Y)", tipBody = "Re-apply undone HUD layout change.") }
        val resetArmed = controller.isResetConfirmArmed()
        bar.resetAllRect?.let {
            drawBarBtn(
                it,
                if (resetArmed) "Confirm?" else "Reset",
                active = false,
                danger = resetArmed,
                tipTitle = "Reset All HUDs",
                tipBody = if (resetArmed) "Click again to reset all widget positions." else "Reset all HUD widgets to default anchors.",
            )
        }
        bar.flipRect?.let {
            drawBarBtn(
                it,
                if (bar.atTop) "Bot" else "Top",
                active = bar.atTop,
                tipTitle = if (bar.atTop) "Dock at Bottom" else "Dock at Top",
                tipBody = "Move the HUD editor toolbar to the ${if (bar.atTop) "bottom" else "top"} edge.",
            )
        }
        bar.helpRect?.let {
            drawBarBtn(
                it,
                "?",
                active = controller.shortcutsHelpOpen,
                tipTitle = "HUD Shortcuts",
                tipBody = "View keyboard and mouse shortcuts.",
            )
        }
        UiDrawPrimitives.drawVerticalDivider(canvas, bar.doneRect.x - 4, divY, divH, pal.borderSubtle)

        // WCAG AA accessible Done button (guaranteed >= 4.5:1 text contrast on any accent!)
        val dr = bar.doneRect
        val doneHov = dr.contains(mouseX.toDouble(), mouseY.toDouble())
        UiDrawPrimitives.drawAccessibleAccentButton(canvas, dr, "Done", tokens.accentColor, doneHov, radius = 5.5f, scale = scale)

        hoveredDockTooltip?.let { (_, pair) ->
            UiDrawPrimitives.drawTooltip(
                canvas = canvas,
                title = pair.first,
                subtitle = null,
                bodyLines = listOf(pair.second),
                hint = null,
                mouseX = mouseX,
                mouseY = mouseY,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                accentArgb = tokens.accentColor,
                avoidRect = r,
            )
        }
    }
}
