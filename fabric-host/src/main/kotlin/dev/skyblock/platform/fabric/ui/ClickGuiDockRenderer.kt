package dev.skyblock.platform.fabric.ui

import kotlin.math.max
import kotlin.math.min

/**
 * Three-pill floating bottom utility bar:
 * - Left pill: Mod ClickGUI switcher (`Odin`, `NoammAddons`, `CelAddons`, ...)
 * - Middle pill: Live cross-mod search input
 * - Right pill: `HUD`, `Settings`, `Binds`
 */
internal object ClickGuiDockRenderer {

    private const val SINGLE_ROW_H = 26
    private const val COMPACT_PILL_H = 22
    private const val COMPACT_ROW_GAP = 4
    private const val COMPACT_TOTAL_H = COMPACT_PILL_H * 2 + COMPACT_ROW_GAP
    private const val BOTTOM_MARGIN = 12
    private const val COMPACT_BREAKPOINT = 540

    internal data class DockPillBounds(
        val bounds: UiRect,
        val switcherPill: UiRect,
        val searchPill: UiRect,
        val actionsPill: UiRect,
        val compact: Boolean,
    )

    private data class ModTab(
        val id: String,
        val label: String,
        val color: Int,
        val showDot: Boolean,
    )

    private data class ActionBtn(
        val label: String,
        val active: Boolean,
        val dot: Boolean,
        val onClick: () -> Unit,
    )

    fun computeDockRect(viewportWidth: Int, viewportHeight: Int): UiRect {
        val compact = viewportWidth < COMPACT_BREAKPOINT
        val dockH = if (compact) COMPACT_TOTAL_H else SINGLE_ROW_H
        val maxW = (viewportWidth - 16).coerceAtLeast(240)
        val dockW = if (compact) min(440, maxW) else min(640, maxW)
        val x = ((viewportWidth - dockW) / 2).coerceAtLeast(8)
        val y = (viewportHeight - dockH - BOTTOM_MARGIN).coerceAtLeast(8)
        return UiRect(x, y, dockW, dockH)
    }

    fun measureAndSync(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val controller = ctx.controller
        val activeFilter = controller.resolvedModFilter()
        val conflictCount = controller.keybindConflictCount()
        val compactViewport = ctx.viewportWidth < COMPACT_BREAKPOINT

        val fullTabs = buildModTabs(controller, activeFilter, abbreviate = compactViewport)
        val actions = buildActionButtons(ctx, controller, conflictCount)

        val pillH = if (compactViewport) COMPACT_PILL_H else SINGLE_ROW_H
        val textScale = if (compactViewport) 0.70f else 0.74f
        val actionScale = if (compactViewport) 0.68f else 0.72f

        val layout = computePillsLayout(
            viewportWidth = ctx.viewportWidth,
            viewportHeight = ctx.viewportHeight,
            canvas = canvas,
            tabs = fullTabs,
            actions = actions,
            compactViewport = compactViewport,
            pillH = pillH,
            tabScale = textScale,
            actionScale = actionScale,
        )

        ctx.dockRect = layout.bounds
        ctx.dockPillRects = listOfNotNull(layout.switcherPill, layout.searchPill, layout.actionsPill)
    }

    fun render(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val controller = ctx.controller
        val activeFilter = controller.resolvedModFilter()
        val conflictCount = controller.keybindConflictCount()
        val compactViewport = ctx.viewportWidth < COMPACT_BREAKPOINT

        val fullTabs = buildModTabs(controller, activeFilter, abbreviate = compactViewport)
        val actions = buildActionButtons(ctx, controller, conflictCount)

        val pillH = if (compactViewport) COMPACT_PILL_H else SINGLE_ROW_H
        val textScale = if (compactViewport) 0.70f else 0.74f
        val actionScale = if (compactViewport) 0.68f else 0.72f

        val layout = computePillsLayout(
            viewportWidth = ctx.viewportWidth,
            viewportHeight = ctx.viewportHeight,
            canvas = canvas,
            tabs = fullTabs,
            actions = actions,
            compactViewport = compactViewport,
            pillH = pillH,
            tabScale = textScale,
            actionScale = actionScale,
        )

        val usedTabs = if (!layout.compact && layout.abbreviated) {
            buildModTabs(controller, activeFilter, abbreviate = true)
        } else {
            fullTabs
        }

        ctx.dockRect = layout.bounds
        ctx.dockPillRects = listOfNotNull(layout.switcherPill, layout.searchPill, layout.actionsPill)

        layout.switcherPill?.let { renderSwitcherPill(ctx, canvas, it, usedTabs, activeFilter, layout.tabScale) }
        renderSearchPill(ctx, canvas, layout.searchPill, layout.tabScale)
        renderActionsPill(ctx, canvas, layout.actionsPill, actions, layout.actionScale)
    }

    private data class ComputedLayout(
        val bounds: UiRect,
        val switcherPill: UiRect?,
        val searchPill: UiRect,
        val actionsPill: UiRect,
        val compact: Boolean,
        val abbreviated: Boolean,
        val tabScale: Float,
        val actionScale: Float,
    )

    private fun buildModTabs(
        controller: ClickGuiController,
        activeFilter: String,
        abbreviate: Boolean,
    ): List<ModTab> {
        val includeDev = controller.configStore.showDevFeatures
        return buildList {
            for (m in controller.visibleMods()) {
                val count = m.allFeatures().count { includeDev || !it.isDev }
                if (count > 0 || m.id == activeFilter) {
                    val label = if (abbreviate && m.name.equals("NoammAddons", ignoreCase = true)) "Noamm" else m.name
                    add(ModTab(m.id, label, 0xFF000000.toInt() or (m.accentRgb and 0x00FFFFFF), showDot = true))
                }
            }
        }
    }

    private fun buildActionButtons(
        ctx: ClickGuiFrameContext,
        controller: ClickGuiController,
        conflictCount: Int,
    ): List<ActionBtn> = listOf(
        ActionBtn("HUD", controller.hudPickerPopover != null, false) {
            if (controller.hudPickerPopover != null) {
                controller.hudPickerPopover = null
            } else {
                controller.themeModalOpen = false
                controller.keybindsModalOpen = false
                controller.openHudActionOrPicker(ctx.hudBtnRect.centerX, ctx.hudBtnRect.y - 6)
            }
        },
        ActionBtn("Settings", controller.themeModalOpen, false) {
            controller.closePopovers()
            controller.keybindsModalOpen = false
            controller.themeModalOpen = !controller.themeModalOpen
        },
        ActionBtn("Binds", controller.keybindsModalOpen, conflictCount > 0) {
            controller.closePopovers()
            controller.themeModalOpen = false
            controller.keybindsModalOpen = !controller.keybindsModalOpen
        },
    )

    private fun measureTabWidth(canvas: UiCanvas, tab: ModTab, scale: Float): Int {
        val tw = canvas.measureFontText(tab.label, scale, UiFontFamily.SEMIBOLD)
        val dotSpace = if (tab.showDot) 8 else 0
        return tw + dotSpace + 12
    }

    private fun measureSwitcherWidth(canvas: UiCanvas, tabs: List<ModTab>, scale: Float): Int {
        if (tabs.isEmpty()) return 48
        val inner = tabs.sumOf { measureTabWidth(canvas, it, scale) } + (tabs.size - 1) * 2
        return inner + 8
    }

    private fun measureActionBtnWidth(canvas: UiCanvas, btn: ActionBtn, scale: Float): Int {
        val dotExtra = if (btn.dot) 8 else 0
        return (canvas.measureFontText(btn.label, scale, UiFontFamily.MEDIUM) + 14 + dotExtra).coerceAtLeast(34)
    }

    private fun measureActionsWidth(canvas: UiCanvas, actions: List<ActionBtn>, scale: Float): Int {
        val inner = actions.sumOf { measureActionBtnWidth(canvas, it, scale) } +
            (actions.size - 1) * 2
        return inner + 8
    }

    private fun computePillsLayout(
        viewportWidth: Int,
        viewportHeight: Int,
        canvas: UiCanvas,
        tabs: List<ModTab>,
        actions: List<ActionBtn>,
        compactViewport: Boolean,
        pillH: Int,
        tabScale: Float,
        actionScale: Float,
    ): ComputedLayout {
        val maxTotalW = (viewportWidth - 16).coerceAtLeast(220)
        val rightW = measureActionsWidth(canvas, actions, actionScale)

        // When no mods are registered, omit the empty left switcher pill cleanly so no blank capsule renders.
        if (tabs.isEmpty()) {
            val gap = if (compactViewport) 6 else 8
            val rowH = if (compactViewport) COMPACT_PILL_H else SINGLE_ROW_H
            val prefSearchW = if (viewportWidth >= 820) 184 else 156
            val searchW = min(prefSearchW, (maxTotalW - rightW - gap).coerceAtLeast(96))
            val totalW = searchW + gap + rightW
            val startX = ((viewportWidth - totalW) / 2).coerceAtLeast(8)
            val y = (viewportHeight - rowH - BOTTOM_MARGIN).coerceAtLeast(8)
            val midR = UiRect(startX, y, searchW, rowH)
            val rightR = UiRect(midR.right + gap, y, rightW, rowH)
            val bounds = UiRect(midR.x, y, rightR.right - midR.x, rowH)
            return ComputedLayout(bounds, null, midR, rightR, compact = compactViewport, abbreviated = false, tabScale = tabScale, actionScale = actionScale)
        }

        if (!compactViewport) {
            var abbreviated = false
            var leftW = measureSwitcherWidth(canvas, tabs, tabScale)
            var gap = 8
            val prefSearchW = if (viewportWidth >= 820) 184 else 156
            val minSearchW = 104

            if (leftW + gap * 2 + minSearchW + rightW > maxTotalW) {
                abbreviated = true
                val abbrTabs = tabs.map {
                    if (it.label.equals("NoammAddons", ignoreCase = true)) it.copy(label = "Noamm") else it
                }
                leftW = measureSwitcherWidth(canvas, abbrTabs, tabScale)
                gap = 6
            }

            if (leftW + gap * 2 + minSearchW + rightW <= maxTotalW) {
                val availForSearch = maxTotalW - leftW - rightW - gap * 2
                val searchW = min(prefSearchW, availForSearch).coerceAtLeast(minSearchW)
                val totalW = leftW + gap + searchW + gap + rightW
                val startX = ((viewportWidth - totalW) / 2).coerceAtLeast(8)
                val y = (viewportHeight - SINGLE_ROW_H - BOTTOM_MARGIN).coerceAtLeast(8)

                val leftR = UiRect(startX, y, leftW, SINGLE_ROW_H)
                val midR = UiRect(leftR.right + gap, y, searchW, SINGLE_ROW_H)
                val rightR = UiRect(midR.right + gap, y, rightW, SINGLE_ROW_H)
                val bounds = UiRect(leftR.x, y, rightR.right - leftR.x, SINGLE_ROW_H)
                return ComputedLayout(bounds, leftR, midR, rightR, compact = false, abbreviated = abbreviated, tabScale = tabScale, actionScale = actionScale)
            }
        }

        // Compact 2-row 3-pill fallback (row 1: switcher pill; row 2: search pill + actions pill)
        val cTabScale = 0.70f
        val cActScale = 0.68f
        val abbrTabs = tabs.map {
            if (it.label.equals("NoammAddons", ignoreCase = true)) it.copy(label = "Noamm") else it
        }
        val cLeftW = measureSwitcherWidth(canvas, abbrTabs, cTabScale).coerceAtMost(maxTotalW)
        val cRightW = measureActionsWidth(canvas, actions, cActScale).coerceAtMost(maxTotalW - 80)
        val rowGap = COMPACT_ROW_GAP
        val pillGap = 6
        val row2Y = (viewportHeight - COMPACT_PILL_H - BOTTOM_MARGIN).coerceAtLeast(8 + COMPACT_PILL_H + rowGap)
        val row1Y = (row2Y - COMPACT_PILL_H - rowGap).coerceAtLeast(8)

        val cSearchW = min(180, (maxTotalW - cRightW - pillGap).coerceAtLeast(84))
        val row2W = cSearchW + pillGap + cRightW
        val row2X = ((viewportWidth - row2W) / 2).coerceAtLeast(8)
        val row1X = ((viewportWidth - cLeftW) / 2).coerceAtLeast(8)

        val leftR = UiRect(row1X, row1Y, cLeftW, COMPACT_PILL_H)
        val midR = UiRect(row2X, row2Y, cSearchW, COMPACT_PILL_H)
        val rightR = UiRect(midR.right + pillGap, row2Y, cRightW, COMPACT_PILL_H)
        val minX = min(leftR.x, midR.x)
        val maxR = max(leftR.right, rightR.right)
        val bounds = UiRect(minX, row1Y, maxR - minX, row2Y + COMPACT_PILL_H - row1Y)
        return ComputedLayout(bounds, leftR, midR, rightR, compact = true, abbreviated = true, tabScale = cTabScale, actionScale = cActScale)
    }

    private fun drawPillShell(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        rect: UiRect,
        borderArgb: Int,
    ) {
        val radius = rect.h / 2f
        UiDrawPrimitives.fillRoundedRect(
            canvas,
            rect.x.toFloat(),
            rect.y.toFloat(),
            rect.w.toFloat(),
            rect.h.toFloat(),
            radius,
            ctx.palette.dockBg,
        )
        UiDrawPrimitives.strokeRoundedRect(
            canvas,
            rect.x.toFloat(),
            rect.y.toFloat(),
            rect.w.toFloat(),
            rect.h.toFloat(),
            radius,
            borderArgb,
            1f,
        )
        ctx.addClick(rect, UiClickLayer.PANELS, onLeft = {})
    }

    private fun renderSwitcherPill(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        pill: UiRect,
        tabs: List<ModTab>,
        activeFilter: String,
        scale: Float,
    ) {
        val pal = ctx.palette
        val controller = ctx.controller
        drawPillShell(ctx, canvas, pill, pal.borderSubtle)

        val itemY = pill.y + 3
        val itemH = pill.h - 6
        val itemRadius = itemH / 2f
        var x = pill.x + 4
        val limitX = pill.right - 4

        val searching = controller.searchQuery.isNotBlank()
        val availInnerW = (pill.w - 8).coerceAtLeast(24)
        val rawWidths = tabs.map { measureTabWidth(canvas, it, scale) }
        val totalRawW = rawWidths.sum() + (tabs.size - 1).coerceAtLeast(0) * 2
        val maxPerTab = if (totalRawW > availInnerW && tabs.isNotEmpty()) {
            ((availInnerW - (tabs.size - 1) * 2) / tabs.size).coerceAtLeast(24)
        } else {
            Int.MAX_VALUE
        }
        for ((idx, tab) in tabs.withIndex()) {
            val active = !searching && tab.id == activeFilter
            val pw = min(rawWidths[idx], maxPerTab)
            if (x + pw > limitX + 1) break
            val tr = UiRect(x, itemY, pw, itemH)
            val hov = ctx.hoveredInLayer(tr, UiClickLayer.PANELS)

            if (active) {
                val activeFill = UiDrawPrimitives.multiplyAlpha(tab.color, 0.22)
                val activeBorder = UiDrawPrimitives.multiplyAlpha(tab.color, 0.55)
                UiDrawPrimitives.fillRoundedRect(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), tr.h.toFloat(), itemRadius, activeFill)
                UiDrawPrimitives.strokeRoundedRect(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), tr.h.toFloat(), itemRadius, activeBorder, 1f)
            } else if (hov) {
                UiDrawPrimitives.fillRoundedRect(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), tr.h.toFloat(), itemRadius, 0x16FFFFFF)
            }

            var textX = tr.x + 6f
            if (tab.showDot) {
                val dotAlpha = if (active) 1.0 else if (hov) 0.92 else 0.72
                UiDrawPrimitives.fillCircle(
                    canvas,
                    tr.x + 7.5f,
                    tr.centerY.toFloat(),
                    2.2f,
                    UiDrawPrimitives.multiplyAlpha(tab.color, dotAlpha),
                )
                textX = tr.x + 13f
            }

            val textCol = when {
                active -> pal.textPrimary
                hov -> pal.textPrimary
                else -> pal.textMuted
            }
            val family = if (active) UiFontFamily.SEMIBOLD else UiFontFamily.REGULAR
            val maxLblW = (tr.right - textX.toInt() - 4).coerceAtLeast(10)
            val clippedLabel = UiTextUtils.truncate(tab.label, maxLblW) { canvas.measureFontText(it, scale, family) }
            canvas.drawFontText(
                clippedLabel,
                textX,
                tr.y + (tr.h - canvas.lineHeight(scale)) / 2f,
                textCol,
                scale,
                shadow = false,
                family = family,
            )

            ctx.addClick(tr, UiClickLayer.PANELS, onLeft = { controller.selectModFilter(tab.id) })
            x += pw + 2
        }
    }

    private fun renderSearchPill(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        pill: UiRect,
        scale: Float,
    ) {
        val pal = ctx.palette
        val controller = ctx.controller
        val focused = ctx.searchFocusedProvider()
        val hov = ctx.hoveredInLayer(pill, UiClickLayer.PANELS)
        val border = when {
            focused -> pal.accent
            hov -> pal.borderStrong
            else -> pal.borderSubtle
        }
        drawPillShell(ctx, canvas, pill, border)

        val iconCx = pill.x + 12.5f
        val iconCy = pill.centerY.toFloat()
        UiDrawPrimitives.drawSearchIcon(canvas, iconCx, iconCy, if (focused) pal.accent else pal.textMuted)

        val clearReserve = if (controller.searchQuery.isNotEmpty()) 18 else 8
        val textRect = UiRect(pill.x + 20, pill.y + 2, (pill.w - 20 - clearReserve).coerceAtLeast(24), pill.h - 4)
        ClickGuiLayoutMath.drawEditableText(
            canvas = canvas,
            rect = textRect,
            text = controller.searchQuery,
            caretIndex = controller.searchCaret.clamp(controller.searchQuery),
            selectAll = controller.searchCaret.selectAll,
            focused = focused,
            placeholder = "Search...",
            palette = pal,
            scale = scale,
            padLeft = 2,
            padRight = 2,
        )

        ctx.addClick(
            pill,
            UiClickLayer.PANELS,
            onLeft = {
                ctx.setSearchFocused(true)
                controller.searchCaret.syncToEnd(controller.searchQuery)
            },
            keepsActiveTextEdit = true,
        )

        if (controller.searchQuery.isNotEmpty()) {
            val clr = UiRect(pill.right - 20, pill.y + 3, 16, (pill.h - 6).coerceAtLeast(12))
            val clrHov = ctx.hoveredInLayer(clr, UiClickLayer.PANELS)
            if (clrHov) {
                UiDrawPrimitives.fillRoundedRect(canvas, clr.x.toFloat(), clr.y.toFloat(), clr.w.toFloat(), clr.h.toFloat(), clr.h / 2f, 0x1AFFFFFF)
            }
            UiDrawPrimitives.drawCloseIcon(canvas, clr.centerX.toFloat(), clr.centerY.toFloat(), 2.5f, if (clrHov) pal.textPrimary else pal.textMuted)
            ctx.addClick(clr, UiClickLayer.PANELS, onLeft = {
                controller.searchQuery = ""
                controller.searchCaret.syncToEnd("")
                ctx.setSearchFocused(false)
            })
        }
    }

    private fun renderActionsPill(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        pill: UiRect,
        actions: List<ActionBtn>,
        scale: Float,
    ) {
        val pal = ctx.palette
        drawPillShell(ctx, canvas, pill, pal.borderSubtle)

        val itemY = pill.y + 3
        val itemH = pill.h - 6
        val itemRadius = itemH / 2f
        var x = pill.x + 4

        for (btn in actions) {
            val bw = measureActionBtnWidth(canvas, btn, scale)
            val r = UiRect(x, itemY, bw, itemH)
            if (btn.label == "HUD") ctx.hudBtnRect = r
            val hov = ctx.hoveredInLayer(r, UiClickLayer.PANELS)

            if (btn.active) {
                UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), itemRadius, pal.accentSoft)
                UiDrawPrimitives.strokeRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), itemRadius, pal.accentBorder, 1f)
            } else if (hov) {
                UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), itemRadius, 0x16FFFFFF)
            }

            val tw = canvas.measureFontText(btn.label, scale, UiFontFamily.MEDIUM)
            val dotGroupW = if (btn.dot) 8 else 0
            val textX = r.x + (r.w - (tw + dotGroupW)) / 2f
            canvas.drawFontText(
                btn.label,
                textX,
                r.y + (r.h - canvas.lineHeight(scale)) / 2f,
                if (btn.active || hov) pal.textPrimary else pal.textSecondary,
                scale,
                shadow = false,
                family = UiFontFamily.MEDIUM,
            )

            if (btn.dot) {
                UiDrawPrimitives.fillCircle(canvas, textX + tw + 4.5f, r.centerY.toFloat(), 2.1f, 0xFFE06C75.toInt())
            }

            ctx.addClick(r, UiClickLayer.PANELS, onLeft = btn.onClick)
            x += bw + 2
        }
    }
}
