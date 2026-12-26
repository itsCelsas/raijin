package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.sdk.FeatureCategory

/**
 * Focused renderer for the left navigation rail:
 * - Official HiDPI Strata isometric diamond emblem + radial ambient glow + `⌘K` quick launcher
 * - Profile selector pill (records exact [ClickGuiFrameContext.profileBtnRect] for zero-gap popover anchoring)
 * - Scrollable, scissored `CATEGORIES` list with antialiased SVG vector icons
 * - Pinned 5-item `WORKSPACE` footer (`Modules`, `Keybinds`, `HUD Editor`, `Theme & Scale`, `Dev & Profiler`)
 */
internal object ClickGuiSidebarRenderer {

    fun render(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val rail = ctx.railRect
        val pal = ctx.palette
        val controller = ctx.controller
        val pad = if (rail.w < 126) 7 else 11
        val innerW = rail.w - pad * 2
        val compact = rail.h < 270
        val navLayer = if (ctx.activeLayer == UiClickLayer.MODULES_OVERLAY || ctx.activeLayer == UiClickLayer.DEV_CONSOLE) {
            ctx.activeLayer
        } else {
            UiClickLayer.COLUMNS
        }

        // Soft radial ambient glow behind the Strata brand mark
        canvas.drawAmbientGlow(
            cx = (rail.x + pad + 18).toFloat(),
            cy = (rail.y + 22).toFloat(),
            radiusX = 72f,
            radiusY = 48f,
            argb = UiDrawPrimitives.multiplyAlpha(pal.accent, 0.16),
        )

        // 1. Brand Header (official 1:1 HiDPI Strata mark + Strata SemiBold + 26.3 Mono badge + Ctrl+K button)
        val logoSize = if (compact) 18 else 24
        val headerY = rail.y + (if (compact) 8 else 12)
        UiDrawPrimitives.drawStrataEmblem(canvas, (rail.x + pad).toFloat(), headerY.toFloat(), logoSize.toFloat())

        val brandX = (rail.x + pad + logoSize + 7).toFloat()
        val brandScale = if (compact) 1.02f else 1.20f
        val brandY = headerY + (logoSize - canvas.lineHeight(brandScale)) / 2f - 0.5f
        canvas.drawFontText("Strata", brandX, brandY, pal.textPrimary, brandScale, shadow = false, family = UiFontFamily.SEMIBOLD)

        // Compact OS-aware Command Palette button right-aligned in brand header (Ctrl+K on Linux/Win, ⌘K on macOS)
        val isMacOs = System.getProperty("os.name", "").lowercase().contains("mac")
        val cmdLabel = if (isMacOs) "K" else "^K"
        val cmdW = if (rail.w >= 148) (if (isMacOs) 30 else 28) else 20
        val cmdH = 18
        val cmdRect = UiRect(rail.right - pad - cmdW, headerY + (logoSize - cmdH) / 2, cmdW, cmdH)
        val cmdHover = ctx.hoveredInLayer(cmdRect, navLayer)
        UiDrawPrimitives.fillRoundedRect(
            canvas,
            cmdRect.x.toFloat(),
            cmdRect.y.toFloat(),
            cmdRect.w.toFloat(),
            cmdRect.h.toFloat(),
            5f,
            if (cmdHover) pal.cardHoverBg else pal.inputBg,
        )
        UiDrawPrimitives.strokeRoundedRect(
            canvas,
            cmdRect.x.toFloat(),
            cmdRect.y.toFloat(),
            cmdRect.w.toFloat(),
            cmdRect.h.toFloat(),
            5f,
            if (cmdHover) pal.accentBorder else pal.borderSubtle,
        )
        if (cmdW >= 26) {
            if (isMacOs) {
                UiDrawPrimitives.drawIcon(canvas, UiIcon.COMMAND, cmdRect.x + 4f, cmdRect.y + 4.5f, 9f, if (cmdHover) pal.textPrimary else pal.textMuted)
                UiDrawPrimitives.drawMonoText(canvas, "K", cmdRect.x + 16f, cmdRect.y + 5f, if (cmdHover) pal.textPrimary else pal.textSecondary, 0.76f)
            } else {
                val cw = canvas.measureFontText(cmdLabel, 0.74f, UiFontFamily.MONO)
                UiDrawPrimitives.drawMonoText(canvas, cmdLabel, cmdRect.x + (cmdRect.w - cw) / 2f, cmdRect.y + 5f, if (cmdHover) pal.textPrimary else pal.textSecondary, 0.74f)
            }
        } else {
            UiDrawPrimitives.drawIcon(canvas, UiIcon.SEARCH, cmdRect.x + 5.5f, cmdRect.y + 4.5f, 9f, if (cmdHover) pal.textPrimary else pal.textMuted)
        }
        ctx.addClick(cmdRect, navLayer, onLeft = { controller.openCommandPalette() })
        if (cmdHover) {
            ctx.requestTooltip("Command Palette", if (isMacOs) "⌘K" else "Ctrl+K", listOf("Jump to any feature, setting, profile, or workspace action."), null, cmdRect)
        }

        // 2. Profile Selector Pill
        val profY = headerY + logoSize + (if (compact) 7 else 10)
        val profH = if (compact) 21 else 24
        val profRect = UiRect(rail.x + pad, profY, innerW, profH)
        ctx.profileBtnRect = profRect
        val profHover = ctx.hoveredInLayer(profRect, navLayer)
        val profBg = when {
            controller.profilePopoverOpen -> pal.cardEnabledBg
            profHover -> pal.cardHoverBg
            else -> pal.inputBg
        }
        val profBorder = if (controller.profilePopoverOpen || profHover) pal.accentBorder else pal.borderSubtle
        UiDrawPrimitives.drawGlassSurface(
            canvas,
            profRect.x.toFloat(),
            profRect.y.toFloat(),
            profRect.w.toFloat(),
            profRect.h.toFloat(),
            6f,
            profBg,
            profBorder,
            sheenAlpha = 0x0A,
            rimAlpha = 0x16,
        )
        UiDrawPrimitives.drawIcon(canvas, UiIcon.USER, profRect.x + 7f, profRect.y + (profH - 10f) / 2f, 10f, pal.accent)
        val activeProf = controller.runtime.activeProfileName
        val profTextX = (profRect.x + 21).toFloat()
        val profTextW = (profRect.w - 36).coerceAtLeast(24)
        val clippedProf = UiTextUtils.truncate(activeProf, profTextW) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
        canvas.drawFontText(
            clippedProf,
            profTextX,
            profRect.y + (profH - canvas.lineHeight(0.82f)) / 2f,
            pal.textPrimary,
            0.82f,
            shadow = false,
            family = UiFontFamily.MEDIUM,
        )
        UiDrawPrimitives.drawIcon(
            canvas,
            UiIcon.CHEVRON_DOWN,
            (profRect.right - 15).toFloat(),
            profRect.y + (profH - 9f) / 2f,
            9f,
            pal.textMuted,
        )
        ctx.addClick(
            profRect,
            navLayer,
            onLeft = {
                val next = !controller.profilePopoverOpen
                controller.closePopovers()
                controller.cancelTransientEditors()
                controller.profilePopoverOpen = next
                controller.profilePopoverScrollOffset = 0
            },
        )

        // 3. Pinned 5-item WORKSPACE Footer (anchored from bottom so NEVER pushed off-screen even at 427x240!)
        val rowH = if (compact) 19 else 23
        val rowStride = if (compact) 21 else 25
        val conflictCount = controller.keybindConflictCount()
        data class WorkspaceNavItem(
            val label: String,
            val icon: UiIcon,
            val active: Boolean,
            val badge: String? = null,
            val badgeAccent: Int = pal.accent,
            val onClick: () -> Unit,
        )
        val workspaceItems = listOf(
            WorkspaceNavItem(
                label = "Modules",
                icon = UiIcon.PACKAGES,
                active = controller.modulesOverlayOpen,
                badge = "${controller.runtime.loadedModules().size}",
            ) {
                controller.closePopovers(); controller.cancelTransientEditors()
                controller.devConsoleOpen = false; controller.themeViewOpen = false; controller.keybindsViewOpen = false
                controller.expandedFeatureKey = null; controller.modulesOverlayOpen = true
            },
            WorkspaceNavItem(
                label = "Keybinds",
                icon = UiIcon.KEYBIND,
                active = controller.keybindsViewOpen,
                badge = if (conflictCount > 0) "$conflictCount!" else null,
                badgeAccent = 0xFFF85149.toInt(),
            ) {
                controller.closePopovers(); controller.cancelTransientEditors()
                controller.modulesOverlayOpen = false; controller.devConsoleOpen = false; controller.themeViewOpen = false
                controller.expandedFeatureKey = null; controller.keybindsViewOpen = true
                controller.keybindsScrollOffset = 0
            },
            WorkspaceNavItem(
                label = "HUD Editor",
                icon = UiIcon.LAYOUT,
                active = false,
            ) {
                controller.closePopovers(); controller.cancelTransientEditors()
                ctx.onOpenHudEditor()
            },
            WorkspaceNavItem(
                label = "Theme & Scale",
                icon = UiIcon.PALETTE,
                active = controller.themeViewOpen,
            ) {
                controller.closePopovers(); controller.cancelTransientEditors()
                controller.modulesOverlayOpen = false; controller.devConsoleOpen = false; controller.keybindsViewOpen = false
                controller.expandedFeatureKey = null; controller.themeViewOpen = true
            },
            WorkspaceNavItem(
                label = "Dev & Profiler",
                icon = UiIcon.TERMINAL,
                active = controller.devConsoleOpen,
                badge = controller.runtime.diagnostics().size.takeIf { it > 0 }?.toString(),
                badgeAccent = 0xFFF59E0B.toInt(),
            ) {
                controller.closePopovers(); controller.cancelTransientEditors()
                controller.modulesOverlayOpen = false; controller.themeViewOpen = false; controller.keybindsViewOpen = false
                controller.expandedFeatureKey = null; controller.devConsoleOpen = true
            },
        )

        val wsHeaderH = if (compact) 13 else 16
        val wsFooterH = wsHeaderH + workspaceItems.size * rowStride + 6
        val wsTopY = (rail.bottom - wsFooterH - 4).coerceAtLeast(profRect.bottom + 34)

        UiDrawPrimitives.drawHorizontalDivider(canvas, rail.x + pad, wsTopY - 4, innerW, pal.borderSubtle)
        canvas.drawFontText(
            "WORKSPACE",
            (rail.x + pad + 2).toFloat(),
            wsTopY.toFloat(),
            pal.textMuted,
            0.74f,
            shadow = false,
            family = UiFontFamily.SEMIBOLD,
        )

        var wy = wsTopY + wsHeaderH
        for (item in workspaceItems) {
            val rect = UiRect(rail.x + pad, wy, innerW, rowH)
            val hover = ctx.hoveredInLayer(rect, navLayer)
            val bg = when {
                item.active -> pal.accentSoft
                hover -> pal.cardHoverBg
                else -> 0x00000000
            }
            if (((bg ushr 24) and 0xFF) > 0) {
                UiDrawPrimitives.fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 5f, bg)
            }
            if (item.active) {
                UiDrawPrimitives.drawAccentBar(canvas, (rect.x + 1).toFloat(), (rect.y + 4).toFloat(), 2.5f, (rect.h - 8).toFloat(), pal.accent)
            }
            val iconCol = when {
                item.active -> pal.accent
                hover -> pal.textPrimary
                else -> pal.textMuted
            }
            val textCol = when {
                item.active -> pal.textPrimary
                hover -> pal.textPrimary
                else -> pal.textSecondary
            }
            val iconSz = if (compact) 9.5f else 10.5f
            UiDrawPrimitives.drawIcon(canvas, item.icon, rect.x + 7f, rect.y + (rowH - iconSz) / 2f, iconSz, iconCol)

            val badgeReserve = if (item.badge != null) 26 else 4
            val labelX = (rect.x + 21).toFloat()
            val labelW = (rect.w - 22 - badgeReserve).coerceAtLeast(24)
            val clipped = UiTextUtils.truncate(item.label, labelW) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
            canvas.drawFontText(
                clipped,
                labelX,
                rect.y + (rowH - canvas.lineHeight(0.82f)) / 2f,
                textCol,
                0.82f,
                shadow = false,
                family = if (item.active) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM,
            )
            if (item.badge != null) {
                val bw = (canvas.measureFontText(item.badge, 0.74f, UiFontFamily.MONO) + 8).coerceAtLeast(18)
                val bh = 14
                val bx = rect.right - bw - 4
                val by = rect.y + (rowH - bh) / 2
                val isAlert = item.badgeAccent != pal.accent
                val pillBg = if (isAlert) UiDrawPrimitives.multiplyAlpha(item.badgeAccent, 0.24) else 0x22FFFFFF
                val pillText = if (isAlert) item.badgeAccent else pal.textSecondary
                UiDrawPrimitives.fillRoundedRect(canvas, bx.toFloat(), by.toFloat(), bw.toFloat(), bh.toFloat(), 4f, pillBg)
                UiDrawPrimitives.drawMonoText(
                    canvas,
                    item.badge,
                    bx + (bw - canvas.measureFontText(item.badge, 0.74f, UiFontFamily.MONO)) / 2f,
                    by + (bh - canvas.lineHeight(0.74f)) / 2f,
                    pillText,
                    0.74f,
                )
            }
            ctx.addClick(rect, navLayer, onLeft = item.onClick)
            wy += rowStride
        }

        // 4. Scrollable & Scissored CATEGORIES List (bounded cleanly above WORKSPACE footer)
        val catHeaderY = profRect.bottom + (if (compact) 7 else 11)
        canvas.drawFontText(
            "CATEGORIES",
            (rail.x + pad + 2).toFloat(),
            catHeaderY.toFloat(),
            pal.textMuted,
            0.74f,
            shadow = false,
            family = UiFontFamily.SEMIBOLD,
        )

        val catListTop = catHeaderY + (if (compact) 11 else 14)
        val catListBottom = (wsTopY - 8).coerceAtLeast(catListTop + 16)
        val catViewportH = (catListBottom - catListTop).coerceAtLeast(16)
        val catViewportRect = UiRect(rail.x, catListTop, rail.w, catViewportH)

        // Collect visible categories using cached rows
        val activeCategories = mutableListOf<Pair<FeatureCategory, List<CatalogFeatureRow>>>()
        var totalFeatures = 0
        var totalEnabled = 0
        for (cat in FeatureCategory.entries) {
            val rows = ctx.rowsForCategoryCached(cat)
            if (rows.isNotEmpty()) {
                activeCategories.add(cat to rows)
                totalFeatures += rows.size
                totalEnabled += rows.count { it.enabled }
            }
        }

        val inFeatureGrid = !controller.modulesOverlayOpen && !controller.devConsoleOpen &&
            !controller.themeViewOpen && !controller.keybindsViewOpen && controller.expandedFeatureKey == null
        val catCount = 1 + activeCategories.size
        val contentH = catCount * rowStride
        controller.sidebarMaxScroll = (contentH - catViewportH).coerceAtLeast(0)
        controller.sidebarScrollOffset = controller.sidebarScrollOffset.coerceIn(0, controller.sidebarMaxScroll)
        if (controller.sidebarMaxScroll > 0) {
            ctx.addScroll(catViewportRect, navLayer) { delta -> controller.scrollSidebar(delta) }
        }

        val showCatScrollbar = controller.sidebarMaxScroll > 0
        val catItemW = if (showCatScrollbar) innerW - 7 else innerW
        canvas.pushScissor(rail.x, catListTop, rail.w, catViewportH)
        try {
            var cy = catListTop - controller.sidebarScrollOffset

            fun drawCatRow(
                label: String,
                icon: UiIcon,
                countText: String,
                active: Boolean,
                onSelect: () -> Unit,
            ) {
                val rect = UiRect(rail.x + pad, cy, catItemW, rowH)
                if (rect.bottom > catListTop && rect.y < catListBottom) {
                    val clippedHit = UiRect(
                        rect.x,
                        rect.y.coerceAtLeast(catListTop),
                        rect.w,
                        (rect.bottom.coerceAtMost(catListBottom) - rect.y.coerceAtLeast(catListTop)).coerceAtLeast(0),
                    )
                    val hover = clippedHit.h > 0 && ctx.hoveredInLayer(clippedHit, navLayer)
                    val bg = when {
                        active -> pal.accentSoft
                        hover -> pal.cardHoverBg
                        else -> 0x00000000
                    }
                    if (((bg ushr 24) and 0xFF) > 0) {
                        UiDrawPrimitives.fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 5f, bg)
                    }
                    if (active) {
                        UiDrawPrimitives.drawAccentBar(canvas, (rect.x + 1).toFloat(), (rect.y + 4).toFloat(), 2.5f, (rect.h - 8).toFloat(), pal.accent)
                    }
                    val iconCol = when {
                        active -> pal.accent
                        hover -> pal.textPrimary
                        else -> pal.textMuted
                    }
                    val textCol = when {
                        active -> pal.textPrimary
                        hover -> pal.textPrimary
                        else -> pal.textSecondary
                    }
                    val iconSz = if (compact) 9.5f else 10.5f
                    UiDrawPrimitives.drawIcon(canvas, icon, rect.x + 7f, rect.y + (rowH - iconSz) / 2f, iconSz, iconCol)
                    val countW = canvas.measureFontText(countText, 0.74f, UiFontFamily.MONO)
                    val availW = (rect.w - 24 - countW - 6).coerceAtLeast(20)
                    val clipped = UiTextUtils.truncate(label, availW) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                    canvas.drawFontText(
                        clipped,
                        (rect.x + 21).toFloat(),
                        rect.y + (rowH - canvas.lineHeight(0.82f)) / 2f,
                        textCol,
                        0.82f,
                        shadow = false,
                        family = if (active) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM,
                    )
                    UiDrawPrimitives.drawMonoText(
                        canvas,
                        countText,
                        (rect.right - countW - 5).toFloat(),
                        rect.y + (rowH - canvas.lineHeight(0.74f)) / 2f,
                        if (active) pal.accent else pal.textMuted,
                        0.74f,
                    )
                    if (clippedHit.h > 0) {
                        ctx.addClick(clippedHit, navLayer, onLeft = onSelect)
                    }
                }
                cy += rowStride
            }

            drawCatRow(
                label = "All Features",
                icon = UiIcon.CAT_ALL,
                countText = "$totalEnabled/$totalFeatures",
                active = inFeatureGrid && controller.selectedCategory == null && controller.moduleFilterId == null,
            ) {
                controller.closePopovers(); controller.cancelTransientEditors()
                controller.modulesOverlayOpen = false; controller.devConsoleOpen = false
                controller.themeViewOpen = false; controller.keybindsViewOpen = false
                controller.expandedFeatureKey = null; controller.selectedCategory = null
                controller.moduleFilterId = null; controller.mainScrollOffset = 0
                controller.focusedCardIndex = -1
            }

            for ((cat, rows) in activeCategories) {
                val en = rows.count { it.enabled }
                drawCatRow(
                    label = cat.displayName,
                    icon = ClickGuiLayoutMath.iconForCategory(cat),
                    countText = if (en > 0) "$en/${rows.size}" else "${rows.size}",
                    active = inFeatureGrid && controller.selectedCategory == cat && controller.moduleFilterId == null,
                ) {
                    controller.closePopovers(); controller.cancelTransientEditors()
                    controller.modulesOverlayOpen = false; controller.devConsoleOpen = false
                    controller.themeViewOpen = false; controller.keybindsViewOpen = false
                    controller.expandedFeatureKey = null; controller.selectedCategory = cat
                    controller.moduleFilterId = null; controller.mainScrollOffset = 0
                    controller.focusedCardIndex = -1
                }
            }
        } finally {
            canvas.popScissor()
        }

        if (showCatScrollbar) {
            UiDrawPrimitives.drawScrollbar(
                canvas = canvas,
                x = rail.right - 6,
                y = catListTop + 2,
                trackHeight = (catViewportH - 4).coerceAtLeast(12),
                scrollOffset = controller.sidebarScrollOffset,
                maxScroll = controller.sidebarMaxScroll,
                contentHeight = contentH,
                accentArgb = pal.accent,
            )
        }
    }
}
