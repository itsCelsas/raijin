package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.hub.RaijinHubConfigStore
import kotlin.math.min

/**
 * Compact centered bottom utility bar (NoammAddons/Odin inspired):
 * - Plain mod tabs (`All`, `Odin`, `NoammAddons`, `Raijin`, ...) with a crisp colored underline when active
 * - Compact search box
 * - Clear text buttons: `HUD`, `Binds`, `Settings`, `Reset`
 */
internal object ClickGuiDockRenderer {

    fun computeDockRect(viewportWidth: Int, viewportHeight: Int): UiRect {
        val compact = viewportWidth < 560
        val dockH = if (compact) 44 else 26
        val maxW = (viewportWidth - 16).coerceAtLeast(260)
        val dockW = if (compact) min(440, maxW) else min(580, maxW)
        val x = ((viewportWidth - dockW) / 2).coerceAtLeast(8)
        val y = (viewportHeight - dockH - 12).coerceAtLeast(8)
        return UiRect(x, y, dockW, dockH)
    }

    fun render(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pal = ctx.palette
        val controller = ctx.controller
        val compact = ctx.viewportWidth < 560
        val dock = computeDockRect(ctx.viewportWidth, ctx.viewportHeight)
        ctx.dockRect = dock

        UiDrawPrimitives.drawSoftShadow(canvas, dock.x.toFloat(), dock.y.toFloat(), dock.w.toFloat(), dock.h.toFloat(), 4f, offsetY = 3f, spread = 6f, maxAlpha = 0x56)
        UiDrawPrimitives.fillRoundedRect(canvas, dock.x.toFloat(), dock.y.toFloat(), dock.w.toFloat(), dock.h.toFloat(), 4f, pal.dockBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, dock.x.toFloat(), dock.y.toFloat(), dock.w.toFloat(), dock.h.toFloat(), 4f, pal.borderSubtle, 1f)
        ctx.addClick(dock, UiClickLayer.PANELS, onLeft = {})

        val mods = controller.availableMods()
        val activeFilter = controller.resolvedModFilter()
        val includeDev = controller.configStore.showDevFeatures
        val conflictCount = controller.keybindConflictCount()

        val tabs = buildList {
            add(Triple(RaijinHubConfigStore.MOD_FILTER_ALL, "All", pal.accent))
            for (m in mods) {
                val count = m.allFeatures().count { includeDev || !it.isDev }
                if (count > 0 || m.id == activeFilter) {
                    val shortName = if (m.name.equals("NoammAddons", ignoreCase = true) && compact) "Noamm" else m.name
                    add(Triple(m.id, shortName, 0xFF000000.toInt() or (m.accentRgb and 0x00FFFFFF)))
                }
            }
        }

        if (!compact) {
            renderSingleRow(ctx, canvas, dock, tabs, activeFilter, conflictCount)
        } else {
            renderCompactTwoRow(ctx, canvas, dock, tabs, activeFilter, conflictCount)
        }
    }

    private fun renderSingleRow(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        dock: UiRect,
        tabs: List<Triple<String, String, Int>>,
        activeFilter: String,
        conflictCount: Int,
    ) {
        val pal = ctx.palette
        val controller = ctx.controller
        val cy = dock.y + 3
        val itemH = dock.h - 6

        // Right-side readable text buttons: Reset, Settings, Binds, HUD
        var rx = dock.right - 5
        val buttons = listOf(
            Quad("Reset", false, false) { controller.resetPanelLayout() },
            Quad("Settings", controller.themeModalOpen, false) {
                controller.closePopovers()
                controller.keybindsModalOpen = false
                controller.themeModalOpen = !controller.themeModalOpen
            },
            Quad("Binds", controller.keybindsModalOpen, conflictCount > 0) {
                controller.closePopovers()
                controller.themeModalOpen = false
                controller.keybindsModalOpen = !controller.keybindsModalOpen
            },
            Quad("HUD", controller.hudPickerPopover != null, false) {
                controller.openHudActionOrPicker(ctx.hudBtnRect.x, ctx.hudBtnRect.y - 6)
            },
        )
        for (btn in buttons) {
            val bw = (canvas.measureFontText(btn.label, 0.72f, UiFontFamily.MEDIUM) + 12).coerceAtLeast(30)
            val r = UiRect(rx - bw, cy, bw, itemH)
            if (btn.label == "HUD") ctx.hudBtnRect = r
            val hov = ctx.hoveredInLayer(r, UiClickLayer.PANELS)
            if (btn.active || hov) {
                UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 3f, if (btn.active) pal.rowHoverBg else 0x16FFFFFF)
            }
            val tw = canvas.measureFontText(btn.label, 0.72f, UiFontFamily.MEDIUM)
            canvas.drawFontText(
                btn.label,
                r.x + (r.w - tw) / 2f,
                r.y + (r.h - canvas.lineHeight(0.72f)) / 2f,
                if (btn.active || hov) pal.textPrimary else pal.textSecondary,
                0.72f,
                shadow = false,
                family = UiFontFamily.MEDIUM,
            )
            if (btn.dot) {
                UiDrawPrimitives.fillCircle(canvas, (r.right - 3).toFloat(), (r.y + 4).toFloat(), 2f, 0xFFE06C75.toInt())
            }
            ctx.addClick(r, UiClickLayer.PANELS, onLeft = btn.onClick)
            rx = r.x - 2
        }

        // Subtle vertical divider before buttons
        canvas.fillRect(rx - 2, dock.y + 5, 1, dock.h - 10, pal.borderSubtle)
        rx -= 7

        // Left-side clean mod tabs (plain text + colored active underline)
        var x = dock.x + 6
        val maxTabsRight = (rx - 110).coerceAtLeast(x + 48)
        for ((id, label, modColor) in tabs) {
            val active = id == activeFilter
            val tw = canvas.measureFontText(label, 0.74f, if (active) UiFontFamily.SEMIBOLD else UiFontFamily.REGULAR)
            val pw = tw + 10
            if (x + pw > maxTabsRight) break
            val tr = UiRect(x, cy, pw, itemH)
            val hov = ctx.hoveredInLayer(tr, UiClickLayer.PANELS)
            if (hov && !active) {
                UiDrawPrimitives.fillRoundedRect(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), tr.h.toFloat(), 3f, 0x12FFFFFF)
            }
            val textCol = when {
                active -> pal.textPrimary
                hov -> pal.textPrimary
                else -> pal.textMuted
            }
            canvas.drawFontText(
                label,
                tr.x + 5f,
                tr.y + (tr.h - canvas.lineHeight(0.74f)) / 2f,
                textCol,
                0.74f,
                shadow = false,
                family = if (active) UiFontFamily.SEMIBOLD else UiFontFamily.REGULAR,
            )
            if (active) {
                canvas.fillRect(tr.x + 4, dock.bottom - 2, tr.w - 8, 2, modColor)
            } else if (id != RaijinHubConfigStore.MOD_FILTER_ALL) {
                canvas.fillRect(tr.x + 5, dock.bottom - 2, tr.w - 10, 1, UiDrawPrimitives.multiplyAlpha(modColor, if (hov) 0.90 else 0.58))
            }
            ctx.addClick(tr, UiClickLayer.PANELS, onLeft = { controller.selectModFilter(id) })
            x += pw + 2
        }

        canvas.fillRect(x + 2, dock.y + 5, 1, dock.h - 10, pal.borderSubtle)
        val searchX = x + 7
        val searchW = (rx - searchX).coerceAtLeast(70)
        drawSearchBox(ctx, canvas, UiRect(searchX, cy, searchW, itemH))
    }

    private fun renderCompactTwoRow(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        dock: UiRect,
        tabs: List<Triple<String, String, Int>>,
        activeFilter: String,
        conflictCount: Int,
    ) {
        val pal = ctx.palette
        val controller = ctx.controller
        var x = dock.x + 6
        val row1Y = dock.y + 3
        val rowH = 17
        for ((id, label, modColor) in tabs) {
            val active = id == activeFilter
            val tw = canvas.measureFontText(label, 0.70f, if (active) UiFontFamily.SEMIBOLD else UiFontFamily.REGULAR)
            val pw = tw + 8
            if (x + pw > dock.right - 6) break
            val tr = UiRect(x, row1Y, pw, rowH)
            canvas.drawFontText(label, tr.x + 4f, tr.y + (tr.h - canvas.lineHeight(0.70f)) / 2f, if (active) pal.textPrimary else pal.textMuted, 0.70f, shadow = false, family = if (active) UiFontFamily.SEMIBOLD else UiFontFamily.REGULAR)
            if (active) {
                canvas.fillRect(tr.x + 3, tr.bottom - 2, tr.w - 6, 2, modColor)
            } else if (id != RaijinHubConfigStore.MOD_FILTER_ALL) {
                canvas.fillRect(tr.x + 4, tr.bottom - 2, tr.w - 8, 1, UiDrawPrimitives.multiplyAlpha(modColor, 0.58))
            }
            ctx.addClick(tr, UiClickLayer.PANELS, onLeft = { controller.selectModFilter(id) })
            x += pw + 2
        }

        val row2Y = dock.y + 23
        var rx = dock.right - 5
        val buttons = listOf(
            Quad("Reset", false, false) { controller.resetPanelLayout() },
            Quad("Cfg", controller.themeModalOpen, false) { controller.themeModalOpen = !controller.themeModalOpen },
            Quad("Binds", controller.keybindsModalOpen, conflictCount > 0) { controller.keybindsModalOpen = !controller.keybindsModalOpen },
            Quad("HUD", controller.hudPickerPopover != null, false) { controller.openHudActionOrPicker(ctx.hudBtnRect.x, ctx.hudBtnRect.y - 6) },
        )
        for (btn in buttons) {
            val bw = (canvas.measureFontText(btn.label, 0.68f, UiFontFamily.MEDIUM) + 8).coerceAtLeast(24)
            val r = UiRect(rx - bw, row2Y, bw, rowH)
            if (btn.label == "HUD") ctx.hudBtnRect = r
            val tw = canvas.measureFontText(btn.label, 0.68f, UiFontFamily.MEDIUM)
            canvas.drawFontText(btn.label, r.x + (r.w - tw) / 2f, r.y + (r.h - canvas.lineHeight(0.68f)) / 2f, if (btn.active) pal.textPrimary else pal.textSecondary, 0.68f, shadow = false, family = UiFontFamily.MEDIUM)
            if (btn.dot) UiDrawPrimitives.fillCircle(canvas, (r.right - 2).toFloat(), (r.y + 3).toFloat(), 1.8f, 0xFFE06C75.toInt())
            ctx.addClick(r, UiClickLayer.PANELS, onLeft = btn.onClick)
            rx = r.x - 2
        }
        drawSearchBox(ctx, canvas, UiRect(dock.x + 6, row2Y, (rx - (dock.x + 8)).coerceAtLeast(60), rowH))
    }

    private fun drawSearchBox(ctx: ClickGuiFrameContext, canvas: UiCanvas, rect: UiRect) {
        val pal = ctx.palette
        val controller = ctx.controller
        val focused = ctx.searchFocusedProvider()
        val hov = ctx.hoveredInLayer(rect, UiClickLayer.PANELS)
        UiDrawPrimitives.fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 3f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 3f, if (focused) pal.accent else if (hov) pal.borderStrong else pal.borderSubtle)
        val clearReserve = if (controller.searchQuery.isNotEmpty()) 16 else 4
        ClickGuiLayoutMath.drawEditableText(
            canvas = canvas,
            rect = UiRect(rect.x + 4, rect.y, (rect.w - 4 - clearReserve).coerceAtLeast(24), rect.h),
            text = controller.searchQuery,
            caretIndex = controller.searchCaret.clamp(controller.searchQuery),
            selectAll = controller.searchCaret.selectAll,
            focused = focused,
            placeholder = "Search...",
            palette = pal,
            scale = 0.74f,
            padLeft = 2,
            padRight = 2,
        )
        ctx.addClick(rect, UiClickLayer.PANELS, onLeft = {
            ctx.setSearchFocused(true)
            controller.searchCaret.syncToEnd(controller.searchQuery)
        }, keepsActiveTextEdit = true)

        if (controller.searchQuery.isNotEmpty()) {
            val clr = UiRect(rect.right - 14, rect.y + (rect.h - 12) / 2, 12, 12)
            UiDrawPrimitives.drawCloseIcon(canvas, clr.centerX.toFloat(), clr.centerY.toFloat(), 2.5f, pal.textMuted)
            ctx.addClick(clr, UiClickLayer.PANELS, onLeft = {
                controller.searchQuery = ""
                controller.searchCaret.syncToEnd("")
                ctx.setSearchFocused(false)
            })
        }
    }

    private data class Quad(val label: String, val active: Boolean, val dot: Boolean, val onClick: () -> Unit)
}
