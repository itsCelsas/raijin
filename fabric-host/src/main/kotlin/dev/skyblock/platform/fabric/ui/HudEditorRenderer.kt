package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.UiThemeTokens
import kotlin.math.roundToInt

/**
 * Renderer for Raijin's 2040 Spatial HUD Studio:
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
        val pal = RaijinPalette.from(tokens, cfg.panelOpacity.coerceAtLeast(0.84), cfg.surfaceTintIntensity)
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
                // Subtle outer selection glow halo + crisp cobalt high-DPI frame
                UiDrawPrimitives.strokeRoundedRect(
                    canvas,
                    rect.x - 1.5f,
                    rect.y - 1.5f,
                    rect.w + 3f,
                    rect.h + 3f,
                    7.5f,
                    UiDrawPrimitives.multiplyAlpha(pal.accent, 0.32),
                    2f,
                )
                UiDrawPrimitives.strokeRoundedRect(
                    canvas,
                    rect.x.toFloat(),
                    rect.y.toFloat(),
                    rect.w.toFloat(),
                    rect.h.toFloat(),
                    6.5f,
                    pal.accent,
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
                    drawCornerHandle(canvas, pt.first, pt.second, pal.accent, active)
                }
            } else if (hovered) {
                UiDrawPrimitives.strokeRoundedRect(
                    canvas,
                    rect.x - 0.5f,
                    rect.y - 0.5f,
                    rect.w + 1f,
                    rect.h + 1f,
                    6.5f,
                    UiDrawPrimitives.multiplyAlpha(pal.accent, 0.72),
                    1.2f,
                )
                // Sleek floating widget name badge on hover
                val tagW = (canvas.measureFontText(reg.widget.displayName, 0.70f, UiFontFamily.MEDIUM) + 10).coerceAtLeast(36)
                val tagH = 14
                val tx = rect.x.coerceIn(6, (viewportWidth - tagW - 6).coerceAtLeast(6))
                val ty = if (rect.y - tagH - 4 >= 6) rect.y - tagH - 4 else rect.bottom + 4
                UiDrawPrimitives.fillRoundedRect(canvas, tx.toFloat(), ty.toFloat(), tagW.toFloat(), tagH.toFloat(), 4f, 0xEC0D1320.toInt())
                UiDrawPrimitives.strokeRoundedRect(canvas, tx.toFloat(), ty.toFloat(), tagW.toFloat(), tagH.toFloat(), 4f, UiDrawPrimitives.multiplyAlpha(pal.accent, 0.55), 1f)
                canvas.drawFontText(reg.widget.displayName, (tx + 5).toFloat(), ty + 2.5f, pal.textPrimary, 0.70f, shadow = false, family = UiFontFamily.MEDIUM)
            } else {
                // Clean subtle hairline guide for unselected widgets
                UiDrawPrimitives.strokeRoundedRect(
                    canvas,
                    rect.x - 0.5f,
                    rect.y - 0.5f,
                    rect.w + 1f,
                    rect.h + 1f,
                    6.5f,
                    0x4464748B,
                    1f,
                )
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
        pal: RaijinPalette,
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

    private fun renderShortcutsHelpPopover(canvas: UiCanvas, pal: RaijinPalette, vw: Int, vh: Int) {
        val r = controller.computeShortcutsHelpRect(vw, vh) ?: return
        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, offsetY = 4f, spread = 10f, maxAlpha = 0x8A)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, pal.popoverBg, pal.borderStrong, sheenAlpha = 0x0E, rimAlpha = 0x20)

        canvas.drawFontText("Raijin HUD Shortcuts", (r.x + 10).toFloat(), (r.y + 8).toFloat(), pal.textPrimary, 0.84f, shadow = false, family = UiFontFamily.SEMIBOLD)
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
        val radius = if (highlighted) 4.2f else 3.4f
        val fill = if (highlighted) borderArgb else 0xFFFFFFFF.toInt()
        val stroke = if (highlighted) 0xFFFFFFFF.toInt() else borderArgb
        UiDrawPrimitives.fillCircle(canvas, cx.toFloat(), cy.toFloat(), radius, fill)
        UiDrawPrimitives.strokeCircle(canvas, cx.toFloat(), cy.toFloat(), radius, stroke, 1.2f)
    }

    private fun renderContextMenu(
        canvas: UiCanvas,
        menu: HudContextMenuState,
        tokens: UiThemeTokens,
        pal: RaijinPalette,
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

        // Quick Anchor Alignment Row (Center H / Center V)
        val chR = layout.centerHRowRect
        val cvR = layout.centerVRowRect
        val chHov = chR.contains(mouseX.toDouble(), mouseY.toDouble())
        val cvHov = cvR.contains(mouseX.toDouble(), mouseY.toDouble())
        UiDrawPrimitives.drawActionButton(
            canvas, chR, "Center H",
            if (chHov) pal.accentSoft else pal.inputBg,
            if (chHov) pal.accentBorder else pal.borderSubtle,
            if (chHov) pal.textPrimary else pal.textSecondary,
            4f, 0.72f, icon = UiIcon.ALIGN_H,
        )
        UiDrawPrimitives.drawActionButton(
            canvas, cvR, "Center V",
            if (cvHov) pal.accentSoft else pal.inputBg,
            if (cvHov) pal.accentBorder else pal.borderSubtle,
            if (cvHov) pal.textPrimary else pal.textSecondary,
            4f, 0.72f, icon = UiIcon.ALIGN_V,
        )

        // Per-HUD Font Override row (Global / Inter / Pack Font)
        val fontR = layout.fontRowRect
        val fontHov = fontR.contains(mouseX.toDouble(), mouseY.toDouble())
        if (fontHov) {
            UiDrawPrimitives.fillRoundedRect(canvas, fontR.x.toFloat(), fontR.y.toFloat(), fontR.w.toFloat(), fontR.h.toFloat(), 4.5f, pal.cardHoverBg)
        }
        val (fontVal, fontCustom) = controller.widgetFontBadge(menu.anchorKey)
        val fontValW = canvas.measureFontText(fontVal, 0.74f, UiFontFamily.MONO)
        canvas.drawFontText("Font", (r.x + 10).toFloat(), fontR.y + (fontR.h - canvas.lineHeight(0.78f)) / 2f, if (fontHov) pal.textPrimary else pal.textSecondary, 0.78f, shadow = false, family = UiFontFamily.MEDIUM)
        UiDrawPrimitives.drawMonoText(canvas, fontVal, (r.right - 10 - fontValW).toFloat(), fontR.y + (fontR.h - canvas.lineHeight(0.74f)) / 2f, if (fontCustom) pal.accent else pal.textMuted, 0.74f)

        // Per-HUD Surface Override row (Global / Card / Border / None)
        val surfR = layout.surfaceRowRect
        val surfHov = surfR.contains(mouseX.toDouble(), mouseY.toDouble())
        if (surfHov) {
            UiDrawPrimitives.fillRoundedRect(canvas, surfR.x.toFloat(), surfR.y.toFloat(), surfR.w.toFloat(), surfR.h.toFloat(), 4.5f, pal.cardHoverBg)
        }
        val (surfVal, surfCustom) = controller.widgetSurfaceBadge(menu.anchorKey, menu.displayName)
        val surfValW = canvas.measureFontText(surfVal, 0.74f, UiFontFamily.MONO)
        canvas.drawFontText("Background", (r.x + 10).toFloat(), surfR.y + (surfR.h - canvas.lineHeight(0.78f)) / 2f, if (surfHov) pal.textPrimary else pal.textSecondary, 0.78f, shadow = false, family = UiFontFamily.MEDIUM)
        UiDrawPrimitives.drawMonoText(canvas, surfVal, (r.right - 10 - surfValW).toFloat(), surfR.y + (surfR.h - canvas.lineHeight(0.74f)) / 2f, if (surfCustom) pal.accent else pal.textMuted, 0.74f)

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
        pal: RaijinPalette,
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
        pal: RaijinPalette,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        val bar = controller.computeBottomBarLayout(viewportWidth, viewportHeight)
        val r = bar.barRect
        val scale = if (r.h <= 26) 0.72f else 0.78f

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 10f, offsetY = 4f, spread = 10f, maxAlpha = 0x7A)
        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 10f, pal.popoverBg, pal.borderStrong, sheenAlpha = 0x10, rimAlpha = 0x24)

        val emblemSize = if (r.h <= 26) 13f else 15f
        UiDrawPrimitives.drawRaijinEmblem(canvas, (r.x + 7).toFloat(), r.y + (r.h - emblemSize) / 2f, emblemSize)
        if (bar.showBrandLabel) {
            canvas.drawFontText(
                "Raijin HUD",
                (r.x + 25).toFloat(),
                r.y + (r.h - canvas.lineHeight(0.78f)) / 2f,
                pal.textPrimary,
                0.78f,
                shadow = false,
                family = UiFontFamily.SEMIBOLD,
            )
        }

        var hoveredDockTooltip: Pair<UiRect, Pair<String, String>>? = null

        fun drawIconToggle(
            rect: UiRect,
            icon: UiIcon,
            active: Boolean,
            enabled: Boolean = true,
            danger: Boolean = false,
            tipTitle: String,
            tipBody: String,
            textOverride: String? = null,
        ) {
            val hov = enabled && rect.contains(mouseX.toDouble(), mouseY.toDouble())
            if (hov) hoveredDockTooltip = rect to (tipTitle to tipBody)
            val bg = when {
                danger -> 0xFF991B1B.toInt()
                active -> pal.accentSoft
                hov -> pal.cardHoverBg
                else -> 0x00000000
            }
            val border = when {
                danger -> 0xFFF85149.toInt()
                active -> pal.accentBorder
                hov -> pal.borderSubtle
                else -> 0x00000000
            }
            val fg = when {
                danger -> 0xFFFFFFFF.toInt()
                !enabled -> pal.textDisabled
                active -> pal.accent
                hov -> pal.textPrimary
                else -> pal.textSecondary
            }
            if ((bg ushr 24) > 0) {
                UiDrawPrimitives.fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 5.5f, bg)
            }
            if ((border ushr 24) > 0) {
                UiDrawPrimitives.strokeRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 5.5f, border, 1f)
            }
            if (textOverride != null) {
                val tw = canvas.measureFontText(textOverride, scale, UiFontFamily.SEMIBOLD)
                canvas.drawFontText(
                    textOverride,
                    rect.x + (rect.w - tw) / 2f,
                    rect.y + (rect.h - canvas.lineHeight(scale)) / 2f,
                    fg,
                    scale,
                    shadow = false,
                    family = UiFontFamily.SEMIBOLD,
                )
            } else {
                val iconSz = if (rect.h <= 18) 9.5f else 11f
                UiDrawPrimitives.drawIcon(canvas, icon, rect.x + (rect.w - iconSz) / 2f, rect.y + (rect.h - iconSz) / 2f, iconSz, fg)
            }
        }

        // Subtle unified pill container behind Snap + Grid canvas toggles
        val segPillX = bar.snapRect.x - 2
        val segPillW = (bar.gridRect.right - bar.snapRect.x) + 4
        UiDrawPrimitives.fillRoundedRect(canvas, segPillX.toFloat(), (bar.snapRect.y - 1).toFloat(), segPillW.toFloat(), (bar.snapRect.h + 2).toFloat(), 6f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, segPillX.toFloat(), (bar.snapRect.y - 1).toFloat(), segPillW.toFloat(), (bar.snapRect.h + 2).toFloat(), 6f, pal.borderSubtle, 1f)

        val divY = r.y + 7
        val divH = (r.h - 14).coerceAtLeast(8)
        drawIconToggle(bar.snapRect, UiIcon.MAGNET, active = controller.snapEnabled, tipTitle = "Magnetic Snap", tipBody = "Snap widgets to edges, centers, siblings, and grid lines.")
        drawIconToggle(bar.gridRect, UiIcon.GRID, active = controller.showGrid, tipTitle = "Alignment Grid (G)", tipBody = "Toggle alignment grid overlay and grid snapping.")
        UiDrawPrimitives.drawVerticalDivider(canvas, bar.gridRect.right + ((bar.hiddenRect.x - bar.gridRect.right) / 2), divY, divH, pal.borderSubtle)

        // Compact Hidden widgets pill (Eye icon + numeric count)
        val hiddenCount = controller.hiddenCount()
        val hiddenHov = bar.hiddenRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (hiddenHov) hoveredDockTooltip = bar.hiddenRect to ("Hidden Widgets ($hiddenCount)" to "Show or restore hidden HUD widgets.")
        val hiddenActive = controller.hiddenDrawerOpen || hiddenCount > 0
        UiDrawPrimitives.fillRoundedRect(
            canvas, bar.hiddenRect.x.toFloat(), bar.hiddenRect.y.toFloat(), bar.hiddenRect.w.toFloat(), bar.hiddenRect.h.toFloat(), 5.5f,
            if (controller.hiddenDrawerOpen) pal.accentSoft else if (hiddenHov) pal.cardHoverBg else pal.inputBg,
        )
        UiDrawPrimitives.strokeRoundedRect(
            canvas, bar.hiddenRect.x.toFloat(), bar.hiddenRect.y.toFloat(), bar.hiddenRect.w.toFloat(), bar.hiddenRect.h.toFloat(), 5.5f,
            if (controller.hiddenDrawerOpen) pal.accentBorder else pal.borderSubtle, 1f,
        )
        val eyeIcon = if (hiddenCount > 0) UiIcon.EYE_OFF else UiIcon.EYE
        val countStr = hiddenCount.toString()
        val countW = canvas.measureFontText(countStr, 0.72f, UiFontFamily.MONO)
        val eyeSz = 10f
        val innerTotal = eyeSz + 3f + countW
        val hx0 = bar.hiddenRect.x + (bar.hiddenRect.w - innerTotal) / 2f
        UiDrawPrimitives.drawIcon(canvas, eyeIcon, hx0, bar.hiddenRect.y + (bar.hiddenRect.h - eyeSz) / 2f, eyeSz, if (hiddenActive) pal.accent else pal.textSecondary)
        UiDrawPrimitives.drawMonoText(canvas, countStr, hx0 + eyeSz + 3f, bar.hiddenRect.y + (bar.hiddenRect.h - canvas.lineHeight(0.72f)) / 2f, if (hiddenActive) pal.textPrimary else pal.textMuted, 0.72f)

        // Compact Profile chip
        val profHov = bar.profileRect.contains(mouseX.toDouble(), mouseY.toDouble())
        if (profHov) hoveredDockTooltip = bar.profileRect to ("Profile: ${runtime.activeProfileName}" to "Click to cycle active Raijin profile.")
        UiDrawPrimitives.fillRoundedRect(
            canvas, bar.profileRect.x.toFloat(), bar.profileRect.y.toFloat(), bar.profileRect.w.toFloat(), bar.profileRect.h.toFloat(), 5.5f,
            if (profHov) pal.cardHoverBg else pal.inputBg,
        )
        UiDrawPrimitives.strokeRoundedRect(
            canvas, bar.profileRect.x.toFloat(), bar.profileRect.y.toFloat(), bar.profileRect.w.toFloat(), bar.profileRect.h.toFloat(), 5.5f,
            if (profHov) pal.borderStrong else pal.borderSubtle, 1f,
        )
        val profAvail = (bar.profileRect.w - 16).coerceAtLeast(14)
        val profClip = UiTextUtils.truncate(runtime.activeProfileName, profAvail) { canvas.measureFontText(it, scale, UiFontFamily.MEDIUM) }
        canvas.drawFontText(profClip, (bar.profileRect.x + 6).toFloat(), bar.profileRect.y + (bar.profileRect.h - canvas.lineHeight(scale)) / 2f, pal.textPrimary, scale, shadow = false, family = UiFontFamily.MEDIUM)
        UiDrawPrimitives.drawIcon(canvas, UiIcon.CHEVRON_DOWN, (bar.profileRect.right - 12).toFloat(), bar.profileRect.y + (bar.profileRect.h - 8f) / 2f, 8f, pal.textMuted)

        if (bar.undoRect != null || bar.redoRect != null || bar.resetAllRect != null || bar.flipRect != null || bar.helpRect != null) {
            UiDrawPrimitives.drawVerticalDivider(canvas, bar.profileRect.right + 4, divY, divH, pal.borderSubtle)
        }
        bar.undoRect?.let { drawIconToggle(it, UiIcon.UNDO, active = false, enabled = controller.canUndo, tipTitle = "Undo (Ctrl+Z)", tipBody = "Revert last HUD move, scale, or reset.") }
        bar.redoRect?.let { drawIconToggle(it, UiIcon.REDO, active = false, enabled = controller.canRedo, tipTitle = "Redo (Ctrl+Y)", tipBody = "Re-apply undone HUD layout change.") }
        val resetArmed = controller.isResetConfirmArmed()
        bar.resetAllRect?.let {
            drawIconToggle(
                it,
                UiIcon.RESET,
                active = false,
                danger = resetArmed,
                tipTitle = "Reset All HUDs",
                tipBody = if (resetArmed) "Click again to confirm resetting all widgets." else "Reset all HUD widgets to default anchors.",
                textOverride = if (resetArmed) "Confirm?" else null,
            )
        }
        bar.helpRect?.let {
            drawIconToggle(
                it,
                UiIcon.SPARKLES,
                active = controller.shortcutsHelpOpen,
                tipTitle = "HUD Shortcuts",
                tipBody = "View keyboard and mouse shortcuts.",
                textOverride = "?",
            )
        }
        bar.flipRect?.let {
            drawIconToggle(
                it,
                UiIcon.DOCK_FLIP,
                active = bar.atTop,
                tipTitle = if (bar.atTop) "Dock at Bottom" else "Dock at Top",
                tipBody = "Move the Studio dock to the ${if (bar.atTop) "bottom" else "top"} edge.",
            )
        }
        UiDrawPrimitives.drawVerticalDivider(canvas, bar.doneRect.x - 4, divY, divH, pal.borderSubtle)

        // WCAG AA accessible Done CTA
        val dr = bar.doneRect
        val doneHov = dr.contains(mouseX.toDouble(), mouseY.toDouble())
        UiDrawPrimitives.drawAccessibleAccentButton(canvas, dr, "Done", tokens.accentColor, doneHov, radius = 6f, scale = scale)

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
