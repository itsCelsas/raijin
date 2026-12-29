package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.hub.RaijinHubConfigStore
import kotlin.math.min

/**
 * Floating bottom-center Raijin Command Dock:
 * - Official Raijin emblem
 * - Mod Filter pills (`All`, `Odin`, `NoammAddons`, `Raijin`, plus any API-registered mods)
 * - Live search box (filtering all category panels in real time)
 * - Quick icon/action buttons: `Ctrl+K` Command Palette, HUD Editor(s), Unified Keybinds,
 *   Theme & Scale Studio, and Reset Panel Positions
 */
internal object ClickGuiDockRenderer {

    fun computeDockRect(viewportWidth: Int, viewportHeight: Int): UiRect {
        val compact = viewportWidth < 600
        val dockH = if (compact) 46 else 32
        val maxW = (viewportWidth - 16).coerceAtLeast(280)
        val dockW = min(840, maxW)
        val x = ((viewportWidth - dockW) / 2).coerceAtLeast(8)
        val y = (viewportHeight - dockH - 10).coerceAtLeast(8)
        return UiRect(x, y, dockW, dockH)
    }

    fun render(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pal = ctx.palette
        val controller = ctx.controller
        val compact = ctx.viewportWidth < 600
        val dock = computeDockRect(ctx.viewportWidth, ctx.viewportHeight)
        ctx.dockRect = dock

        UiDrawPrimitives.drawSoftShadow(
            canvas,
            dock.x.toFloat(),
            dock.y.toFloat(),
            dock.w.toFloat(),
            dock.h.toFloat(),
            9f,
            offsetY = 5f,
            spread = 12f,
            maxAlpha = 0x8A,
        )
        UiDrawPrimitives.drawGlassSurface(
            canvas,
            dock.x.toFloat(),
            dock.y.toFloat(),
            dock.w.toFloat(),
            dock.h.toFloat(),
            9f,
            pal.dockBg,
            pal.borderStrong,
            sheenAlpha = 0x12,
            rimAlpha = 0x24,
        )
        // Swallow empty dock clicks so they don't fall through to panels underneath
        ctx.addClick(dock, UiClickLayer.PANELS, onLeft = {})

        val mods = controller.availableMods()
        val activeFilter = controller.resolvedModFilter()
        val includeDev = controller.configStore.showDevFeatures

        data class FilterPill(val id: String, val label: String, val accent: Int)
        val pills = buildList {
            add(FilterPill(RaijinHubConfigStore.MOD_FILTER_ALL, "All", pal.accent))
            for (m in mods) {
                val count = m.allFeatures().count { includeDev || !it.isDev }
                if (count > 0 || m.id == activeFilter) {
                    add(FilterPill(m.id, m.name, 0xFF000000.toInt() or (m.accentRgb and 0x00FFFFFF)))
                }
            }
        }

        val conflictCount = controller.keybindConflictCount()
        val hudCount = controller.hudEditorEntries().size

        if (!compact) {
            renderSingleRowDock(ctx, canvas, dock, pills.map { Triple(it.id, it.label, it.accent) }, activeFilter, conflictCount, hudCount)
        } else {
            renderCompactTwoRowDock(ctx, canvas, dock, pills.map { Triple(it.id, it.label, it.accent) }, activeFilter, conflictCount, hudCount)
        }
    }

    private fun renderSingleRowDock(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        dock: UiRect,
        pills: List<Triple<String, String, Int>>,
        activeFilter: String,
        conflictCount: Int,
        hudCount: Int,
    ) {
        val pal = ctx.palette
        val controller = ctx.controller
        var x = dock.x + 8
        val cy = dock.y + 5
        val itemH = dock.h - 10

        // 1. Raijin Emblem
        UiDrawPrimitives.drawRaijinEmblem(canvas, x.toFloat(), (dock.y + (dock.h - 16) / 2f), 16f)
        x += 22

        // 2. Right-side action buttons (computed from right so search gets remaining center space!)
        var rx = dock.right - 7
        val iconBtnW = 22

        // Reset Layout
        val resetR = UiRect(rx - iconBtnW, cy, iconBtnW, itemH)
        drawDockIconButton(ctx, canvas, resetR, UiIcon.RESET, false, "Reset Panel Positions", "Snap all category panels back to default columns") {
            controller.resetPanelLayout()
        }
        rx = resetR.x - 4

        // Theme & Scale
        val themeR = UiRect(rx - iconBtnW, cy, iconBtnW, itemH)
        drawDockIconButton(ctx, canvas, themeR, UiIcon.PALETTE, controller.themeModalOpen, "Theme & Scale Studio", "Material presets, accent color, opacity, UI scale") {
            controller.closePopovers()
            controller.keybindsModalOpen = false
            controller.themeModalOpen = !controller.themeModalOpen
        }
        rx = themeR.x - 4

        // Keybinds Overview
        val kbR = UiRect(rx - iconBtnW, cy, iconBtnW, itemH)
        drawDockIconButton(
            ctx,
            canvas,
            kbR,
            UiIcon.KEYBIND,
            controller.keybindsModalOpen,
            "Unified Keybinds",
            if (conflictCount > 0) "$conflictCount keybind conflict(s) detected across mods" else "Audit and rebind keys across all mods",
            alertDot = conflictCount > 0,
        ) {
            controller.closePopovers()
            controller.themeModalOpen = false
            controller.keybindsModalOpen = !controller.keybindsModalOpen
        }
        rx = kbR.x - 4

        // HUD Editor(s)
        val hudW = 42
        val hudR = UiRect(rx - hudW, cy, hudW, itemH)
        ctx.hudBtnRect = hudR
        val hudHov = ctx.hoveredInLayer(hudR, UiClickLayer.PANELS)
        UiDrawPrimitives.drawActionButton(
            canvas,
            hudR,
            "HUD",
            if (hudHov || controller.hudPickerPopover != null) pal.accentSoft else pal.inputBg,
            if (hudHov || controller.hudPickerPopover != null) pal.accentBorder else pal.borderSubtle,
            if (hudCount > 0) pal.textPrimary else pal.textDisabled,
            5f,
            0.72f,
            icon = UiIcon.LAYOUT,
        )
        ctx.addClick(hudR, UiClickLayer.PANELS, onLeft = {
            controller.openHudActionOrPicker(hudR.x, hudR.y - 6)
        })
        if (hudHov) {
            ctx.requestTooltip(
                "HUD Editors",
                if (hudCount == 0) "None installed" else "$hudCount mod HUD editor(s)",
                listOf("Open Odin or NoammAddons HUD layout editor."),
                null,
                hudR,
            )
        }
        rx = hudR.x - 4

        // Ctrl+K Command Palette
        val cmdR = UiRect(rx - iconBtnW, cy, iconBtnW, itemH)
        drawDockIconButton(ctx, canvas, cmdR, UiIcon.COMMAND, controller.commandPaletteOpen, "Quick Command Palette (Ctrl+K)", "Jump to any feature, setting, mod, or action") {
            controller.openCommandPalette()
        }
        rx = cmdR.x - 6

        // 3. Mod Filter Pills on the left
        val maxPillsRight = (rx - 128).coerceAtLeast(x + 60)
        for ((id, label, modAccent) in pills) {
            val active = id == activeFilter
            val showDot = id != RaijinHubConfigStore.MOD_FILTER_ALL
            val tw = canvas.measureFontText(label, 0.74f, if (active) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM)
            val pw = (tw + (if (showDot) 18 else 12)).coerceAtLeast(32)
            if (x + pw > maxPillsRight) break
            val pr = UiRect(x, cy, pw, itemH)
            val hov = ctx.hoveredInLayer(pr, UiClickLayer.PANELS)
            val bg = when {
                active -> UiDrawPrimitives.multiplyAlpha(modAccent, 0.28)
                hov -> pal.rowHoverBg
                else -> pal.inputBg
            }
            val border = when {
                active -> modAccent
                hov -> pal.borderStrong
                else -> pal.borderSubtle
            }
            UiDrawPrimitives.fillRoundedRect(canvas, pr.x.toFloat(), pr.y.toFloat(), pr.w.toFloat(), pr.h.toFloat(), 5f, bg)
            UiDrawPrimitives.strokeRoundedRect(canvas, pr.x.toFloat(), pr.y.toFloat(), pr.w.toFloat(), pr.h.toFloat(), 5f, border)
            if (showDot) {
                UiDrawPrimitives.fillCircle(canvas, pr.x + 7f, pr.centerY.toFloat(), 2.4f, modAccent)
            }
            val tx = pr.x + (if (showDot) 13 else 6)
            canvas.drawFontText(
                label,
                tx.toFloat(),
                pr.y + (pr.h - canvas.lineHeight(0.74f)) / 2f,
                if (active) pal.textPrimary else if (hov) pal.textPrimary else pal.textSecondary,
                0.74f,
                shadow = false,
                family = if (active) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM,
            )
            ctx.addClick(pr, UiClickLayer.PANELS, onLeft = { controller.selectModFilter(id) })
            x += pw + 4
        }

        // 4. Center Search Box filling remaining space between Mod Pills and Action Buttons
        val searchX = x + 4
        val searchW = (rx - searchX).coerceAtLeast(72)
        val searchRect = UiRect(searchX, cy, searchW, itemH)
        drawDockSearchBox(ctx, canvas, searchRect)
    }

    private fun renderCompactTwoRowDock(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        dock: UiRect,
        pills: List<Triple<String, String, Int>>,
        activeFilter: String,
        conflictCount: Int,
        hudCount: Int,
    ) {
        val pal = ctx.palette
        val controller = ctx.controller
        // Top row: Mod pills
        var x = dock.x + 6
        val row1Y = dock.y + 4
        val rowH = 17
        UiDrawPrimitives.drawRaijinEmblem(canvas, x.toFloat(), (row1Y + 2).toFloat(), 13f)
        x += 17
        for ((id, label, modAccent) in pills) {
            val active = id == activeFilter
            val tw = canvas.measureFontText(label, 0.70f, UiFontFamily.MEDIUM)
            val pw = (tw + 10).coerceAtLeast(26)
            if (x + pw > dock.right - 6) break
            val pr = UiRect(x, row1Y, pw, rowH)
            UiDrawPrimitives.fillRoundedRect(canvas, pr.x.toFloat(), pr.y.toFloat(), pr.w.toFloat(), pr.h.toFloat(), 4f, if (active) UiDrawPrimitives.multiplyAlpha(modAccent, 0.30) else pal.inputBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, pr.x.toFloat(), pr.y.toFloat(), pr.w.toFloat(), pr.h.toFloat(), 4f, if (active) modAccent else pal.borderSubtle)
            canvas.drawFontText(label, (pr.x + 5).toFloat(), pr.y + (pr.h - canvas.lineHeight(0.70f)) / 2f, if (active) pal.textPrimary else pal.textSecondary, 0.70f, shadow = false, family = UiFontFamily.MEDIUM)
            ctx.addClick(pr, UiClickLayer.PANELS, onLeft = { controller.selectModFilter(id) })
            x += pw + 3
        }

        // Bottom row: Search + compact action icons
        val row2Y = dock.y + 24
        var rx = dock.right - 6
        val btnW = 19
        val resetR = UiRect(rx - btnW, row2Y, btnW, rowH)
        drawDockIconButton(ctx, canvas, resetR, UiIcon.RESET, false, "Reset Layout", "") { controller.resetPanelLayout() }
        rx = resetR.x - 3
        val themeR = UiRect(rx - btnW, row2Y, btnW, rowH)
        drawDockIconButton(ctx, canvas, themeR, UiIcon.PALETTE, controller.themeModalOpen, "Theme", "") { controller.themeModalOpen = !controller.themeModalOpen }
        rx = themeR.x - 3
        val kbR = UiRect(rx - btnW, row2Y, btnW, rowH)
        drawDockIconButton(ctx, canvas, kbR, UiIcon.KEYBIND, controller.keybindsModalOpen, "Keybinds", "", alertDot = conflictCount > 0) { controller.keybindsModalOpen = !controller.keybindsModalOpen }
        rx = kbR.x - 3
        val hudR = UiRect(rx - btnW, row2Y, btnW, rowH)
        ctx.hudBtnRect = hudR
        drawDockIconButton(ctx, canvas, hudR, UiIcon.LAYOUT, controller.hudPickerPopover != null, "HUD ($hudCount)", "") { controller.openHudActionOrPicker(hudR.x, hudR.y - 6) }
        rx = hudR.x - 3
        val cmdR = UiRect(rx - btnW, row2Y, btnW, rowH)
        drawDockIconButton(ctx, canvas, cmdR, UiIcon.COMMAND, controller.commandPaletteOpen, "Ctrl+K", "") { controller.openCommandPalette() }
        rx = cmdR.x - 4

        val searchRect = UiRect(dock.x + 6, row2Y, (rx - (dock.x + 6)).coerceAtLeast(60), rowH)
        drawDockSearchBox(ctx, canvas, searchRect)
    }

    private fun drawDockSearchBox(ctx: ClickGuiFrameContext, canvas: UiCanvas, rect: UiRect) {
        val pal = ctx.palette
        val controller = ctx.controller
        val focused = ctx.searchFocusedProvider()
        val hov = ctx.hoveredInLayer(rect, UiClickLayer.PANELS)
        UiDrawPrimitives.fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 5f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 5f, if (focused) pal.accent else if (hov) pal.borderStrong else pal.borderSubtle)
        UiDrawPrimitives.drawIcon(canvas, UiIcon.SEARCH, rect.x + 6f, rect.y + (rect.h - 9.5f) / 2f, 9.5f, if (focused) pal.accent else pal.textMuted)
        val clearReserve = if (controller.searchQuery.isNotEmpty()) 18 else 4
        ClickGuiLayoutMath.drawEditableText(
            canvas = canvas,
            rect = UiRect(rect.x + 18, rect.y, (rect.w - 18 - clearReserve).coerceAtLeast(24), rect.h),
            text = controller.searchQuery,
            caretIndex = controller.searchCaret.clamp(controller.searchQuery),
            selectAll = controller.searchCaret.selectAll,
            focused = focused,
            placeholder = if (rect.w >= 135) "Search features & settings..." else "Search...",
            palette = pal,
            scale = 0.76f,
            padLeft = 2,
            padRight = 2,
        )
        ctx.addClick(rect, UiClickLayer.PANELS, onLeft = {
            ctx.setSearchFocused(true)
            controller.searchCaret.syncToEnd(controller.searchQuery)
        }, keepsActiveTextEdit = true)

        if (controller.searchQuery.isNotEmpty()) {
            val clr = UiRect(rect.right - 16, rect.y + (rect.h - 14) / 2, 14, 14)
            UiDrawPrimitives.drawIcon(canvas, UiIcon.CLOSE, clr.x + 2.5f, clr.y + 2.5f, 9f, pal.textMuted)
            ctx.addClick(clr, UiClickLayer.PANELS, onLeft = {
                controller.searchQuery = ""
                controller.searchCaret.syncToEnd("")
                ctx.setSearchFocused(false)
            })
        }
    }

    private fun drawDockIconButton(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        rect: UiRect,
        icon: UiIcon,
        active: Boolean,
        tooltipTitle: String,
        tooltipDesc: String,
        alertDot: Boolean = false,
        onClick: () -> Unit,
    ) {
        val pal = ctx.palette
        val hov = ctx.hoveredInLayer(rect, UiClickLayer.PANELS)
        UiDrawPrimitives.fillRoundedRect(
            canvas,
            rect.x.toFloat(),
            rect.y.toFloat(),
            rect.w.toFloat(),
            rect.h.toFloat(),
            5f,
            if (active) pal.accentSoft else if (hov) pal.rowHoverBg else pal.inputBg,
        )
        UiDrawPrimitives.strokeRoundedRect(
            canvas,
            rect.x.toFloat(),
            rect.y.toFloat(),
            rect.w.toFloat(),
            rect.h.toFloat(),
            5f,
            if (active || hov) pal.accentBorder else pal.borderSubtle,
        )
        val iconSz = if (rect.h < 19) 9f else 10.5f
        UiDrawPrimitives.drawIcon(
            canvas,
            icon,
            rect.x + (rect.w - iconSz) / 2f,
            rect.y + (rect.h - iconSz) / 2f,
            iconSz,
            if (active) pal.accent else if (hov) pal.textPrimary else pal.textSecondary,
        )
        if (alertDot) {
            UiDrawPrimitives.fillCircle(canvas, (rect.right - 4).toFloat(), (rect.y + 4).toFloat(), 2.5f, 0xFFF85149.toInt())
        }
        ctx.addClick(rect, UiClickLayer.PANELS, onLeft = onClick)
        if (hov && tooltipTitle.isNotEmpty()) {
            ctx.requestTooltip(
                tooltipTitle,
                null,
                if (tooltipDesc.isNotBlank()) listOf(tooltipDesc) else emptyList(),
                null,
                rect,
            )
        }
    }
}
