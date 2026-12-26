package dev.skyblock.platform.fabric.ui

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Focused renderer for the primary Feature Grid pane:
 * - Fully responsive search + segmented filter bar (`All | On | Fav | HUD`) that wraps cleanly down to `320x240`
 * - Elevated 2040 glass feature cards with top specular rim, enabled accent bloom, favorite star, crisp vector Settings icon,
 *   animated spring toggle, clean 2-line descriptions (zero mid-word truncation), and `Key:` search match badges
 */
internal object ClickGuiFeatureGridRenderer {

    fun render(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pane = ctx.contentRect
        val pal = ctx.palette
        val controller = ctx.controller
        val pad = if (pane.w < 320) 10 else 16
        val innerX = pane.x + pad
        val innerW = (pane.w - pad * 2).coerceAtLeast(120)
        val compact = pane.w < 340 || pane.h < 280

        // 1. Top Header Bar (Title + active module filter badge + live count)
        val headerY = pane.y + (if (compact) 9 else 14)
        val titleText = when {
            controller.moduleFilterId != null -> {
                val modName = controller.runtime.getModule(controller.moduleFilterId!!)?.manifest?.name ?: controller.moduleFilterId!!
                modName
            }
            controller.selectedCategory != null -> controller.selectedCategory!!.displayName
            else -> "All Features"
        }
        val titleScale = if (compact) 1.05f else 1.24f
        canvas.drawFontText(titleText, innerX.toFloat(), headerY.toFloat(), pal.textPrimary, titleScale, shadow = false, family = UiFontFamily.SEMIBOLD)

        val rows = controller.activeCatalogRows()
        val enabledCount = rows.count { it.enabled }
        val summaryText = "$enabledCount/${rows.size} active"
        val summaryW = canvas.measureFontText(summaryText, 0.78f, UiFontFamily.MONO)
        UiDrawPrimitives.drawMonoText(
            canvas,
            summaryText,
            (innerX + innerW - summaryW).toFloat(),
            headerY + (canvas.lineHeight(titleScale) - canvas.lineHeight(0.78f)) / 2f,
            pal.textMuted,
            0.78f,
        )

        // Clear module filter chip if active
        if (controller.moduleFilterId != null) {
            val clearW = 58
            val clearRect = UiRect(innerX + innerW - summaryW - clearW - 8, headerY - 1, clearW, 17)
            val hover = ctx.hoveredInLayer(clearRect, UiClickLayer.COLUMNS)
            UiDrawPrimitives.drawActionButton(
                canvas,
                clearRect,
                "All Mods",
                if (hover) pal.cardHoverBg else pal.inputBg,
                if (hover) pal.accentBorder else pal.borderSubtle,
                pal.textSecondary,
                radius = 4f,
                scale = 0.74f,
            )
            ctx.addClick(clearRect, UiClickLayer.COLUMNS, onLeft = {
                controller.moduleFilterId = null
                controller.mainScrollOffset = 0
            })
        }

        // 2. Responsive Search + Filter Bar (NEVER overflows shellRect even at innerW=247 / 427x240!)
        val barY = headerY + canvas.lineHeight(titleScale) + (if (compact) 7 else 10)
        val barH = if (compact) 22 else 25
        val filters = listOf(
            FeatureListFilter.ALL to "All",
            FeatureListFilter.ENABLED to "On",
            FeatureListFilter.FAVORITES to "Fav",
            FeatureListFilter.HUD to "HUD",
        )
        val filterW = if (innerW < 280) innerW else 164
        val stackFilters = innerW < 330

        val searchRect = if (stackFilters) {
            UiRect(innerX, barY, innerW, barH)
        } else {
            UiRect(innerX, barY, (innerW - filterW - 10).coerceAtLeast(100), barH)
        }
        val filterRect = if (stackFilters) {
            UiRect(innerX, barY + barH + 6, innerW, barH - 2)
        } else {
            UiRect(searchRect.right + 10, barY, filterW, barH)
        }

        // Render Search Box
        val searchFocused = ctx.searchFocusedProvider()
        val searchHover = ctx.hoveredInLayer(searchRect, UiClickLayer.COLUMNS)
        val searchBorder = when {
            searchFocused -> pal.accent
            searchHover -> pal.borderStrong
            else -> pal.borderSubtle
        }
        UiDrawPrimitives.drawGlassSurface(
            canvas,
            searchRect.x.toFloat(),
            searchRect.y.toFloat(),
            searchRect.w.toFloat(),
            searchRect.h.toFloat(),
            6f,
            pal.inputBg,
            searchBorder,
            sheenAlpha = 0x06,
            rimAlpha = 0x10,
        )
        UiDrawPrimitives.drawIcon(
            canvas,
            UiIcon.SEARCH,
            searchRect.x + 7.5f,
            searchRect.y + (searchRect.h - 10.5f) / 2f,
            10.5f,
            if (searchFocused) pal.accent else pal.textMuted,
        )

        val clearReserve = if (controller.searchQuery.isNotEmpty()) 22 else 8
        val textBox = UiRect(searchRect.x + 21, searchRect.y, (searchRect.w - 21 - clearReserve).coerceAtLeast(24), searchRect.h)
        ClickGuiLayoutMath.drawEditableText(
            canvas = canvas,
            rect = textBox,
            text = controller.searchQuery,
            caretIndex = controller.searchCaret.clamp(controller.searchQuery),
            selectAll = controller.searchCaret.selectAll,
            focused = searchFocused,
            placeholder = if (searchRect.w >= 210) "Search Strata features, settings, keybinds..." else "Search Strata...",
            palette = pal,
            scale = 0.82f,
            family = UiFontFamily.MEDIUM,
            padLeft = 2,
            padRight = 2,
        )
        ctx.addClick(searchRect, UiClickLayer.COLUMNS, onLeft = {
            ctx.setSearchFocused(true)
            controller.searchCaret.syncToEnd(controller.searchQuery)
            controller.focusedCardIndex = -1
        })
        if (controller.searchQuery.isNotEmpty()) {
            val clearBtn = UiRect(searchRect.right - 20, searchRect.y + (searchRect.h - 16) / 2, 16, 16)
            val chov = ctx.hoveredInLayer(clearBtn, UiClickLayer.COLUMNS)
            UiDrawPrimitives.drawIcon(canvas, UiIcon.CLOSE, clearBtn.x + 3f, clearBtn.y + 3f, 10f, if (chov) pal.textPrimary else pal.textMuted)
            ctx.addClick(clearBtn, UiClickLayer.COLUMNS, onLeft = {
                controller.searchQuery = ""
                controller.searchCaret.syncToEnd("")
                controller.mainScrollOffset = 0
                ctx.setSearchFocused(false)
            })
        }

        // Render Segmented Filter Pill (`All | On | Fav | HUD`) with WCAG-safe active ink
        UiDrawPrimitives.fillRoundedRect(canvas, filterRect.x.toFloat(), filterRect.y.toFloat(), filterRect.w.toFloat(), filterRect.h.toFloat(), 6f, pal.inputBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, filterRect.x.toFloat(), filterRect.y.toFloat(), filterRect.w.toFloat(), filterRect.h.toFloat(), 6f, pal.borderSubtle)
        val segCount = filters.size
        val segW = (filterRect.w - 4) / segCount
        for ((idx, pair) in filters.withIndex()) {
            val (filterVal, label) = pair
            val sx = filterRect.x + 2 + idx * segW
            val sw = if (idx == segCount - 1) (filterRect.right - 2 - sx) else segW
            val segRect = UiRect(sx, filterRect.y + 2, sw, filterRect.h - 4)
            val active = controller.featureFilter == filterVal
            val hov = ctx.hoveredInLayer(segRect, UiClickLayer.COLUMNS)
            if (active) {
                UiDrawPrimitives.fillRoundedRect(canvas, segRect.x.toFloat(), segRect.y.toFloat(), segRect.w.toFloat(), segRect.h.toFloat(), 4.5f, pal.accentFill)
            } else if (hov) {
                UiDrawPrimitives.fillRoundedRect(canvas, segRect.x.toFloat(), segRect.y.toFloat(), segRect.w.toFloat(), segRect.h.toFloat(), 4.5f, pal.cardHoverBg)
            }
            val tw = canvas.measureFontText(label, 0.78f, if (active) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM)
            canvas.drawFontText(
                label,
                segRect.x + (segRect.w - tw) / 2f,
                segRect.y + (segRect.h - canvas.lineHeight(0.78f)) / 2f,
                if (active) pal.accentInk else if (hov) pal.textPrimary else pal.textSecondary,
                0.78f,
                shadow = false,
                family = if (active) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM,
            )
            ctx.addClick(segRect, UiClickLayer.COLUMNS, onLeft = {
                controller.featureFilter = filterVal
                controller.mainScrollOffset = 0
                controller.focusedCardIndex = -1
            })
        }

        // 3. Scrollable Feature Cards Grid
        val listTop = filterRect.bottom + (if (compact) 8 else 11)
        val listBottom = pane.bottom - (if (compact) 8 else 12)
        val listH = (listBottom - listTop).coerceAtLeast(32)
        val listRect = UiRect(pane.x + 4, listTop, pane.w - 8, listH)

        if (rows.isEmpty()) {
            val emptyTitle = when {
                controller.searchQuery.isNotBlank() -> "No matches for \"${controller.searchQuery.trim()}\""
                controller.featureFilter == FeatureListFilter.FAVORITES -> "No pinned favorite features yet"
                controller.featureFilter == FeatureListFilter.ENABLED -> "No active features in this view"
                else -> "No features available"
            }
            val emptySub = when {
                controller.featureFilter == FeatureListFilter.FAVORITES -> "Click the star icon on any feature card to pin it here."
                controller.searchQuery.isNotBlank() -> "Try searching by feature name, setting label, or keybind (e.g. M)."
                else -> "Install or enable modules in the Modules tab."
            }
            val tw = canvas.measureFontText(emptyTitle, 0.94f, UiFontFamily.SEMIBOLD)
            val cy = listTop + (listH / 2) - 12
            canvas.drawFontText(emptyTitle, pane.x + (pane.w - tw) / 2f, cy.toFloat(), pal.textSecondary, 0.94f, shadow = false, family = UiFontFamily.SEMIBOLD)
            val subClip = UiTextUtils.truncate(emptySub, innerW - 12) { canvas.measureFontText(it, 0.80f, UiFontFamily.REGULAR) }
            val sw = canvas.measureFontText(subClip, 0.80f, UiFontFamily.REGULAR)
            canvas.drawFontText(subClip, pane.x + (pane.w - sw) / 2f, (cy + 16).toFloat(), pal.textMuted, 0.80f, shadow = false, family = UiFontFamily.REGULAR)
            controller.mainMaxScroll = 0
            controller.mainScrollOffset = 0
            return
        }

        val cols = when {
            innerW >= 600 -> 2
            else -> 1
        }
        val gapX = 10
        val gapY = 8
        val scrollbarReserve = 9
        val gridW = innerW - scrollbarReserve
        val cardW = if (cols == 2) (gridW - gapX) / 2 else gridW
        val cardH = if (compact) 58 else 66

        val rowCount = (rows.size + cols - 1) / cols
        val contentH = rowCount * cardH + max(0, rowCount - 1) * gapY + 6
        controller.mainMaxScroll = (contentH - listH).coerceAtLeast(0)
        controller.mainScrollOffset = controller.mainScrollOffset.coerceIn(0, controller.mainMaxScroll)

        ctx.addScroll(listRect, UiClickLayer.COLUMNS) { delta -> controller.scrollMain(delta) }

        canvas.pushScissor(pane.x + 4, listTop, pane.w - 8, listH)
        try {
            val query = controller.searchQuery.trim()
            for ((idx, row) in rows.withIndex()) {
                val r = idx / cols
                val c = idx % cols
                val cx = innerX + c * (cardW + gapX)
                val cy = listTop + r * (cardH + gapY) - controller.mainScrollOffset
                val cardRect = UiRect(cx, cy, cardW, cardH)
                if (cardRect.bottom <= listTop || cardRect.y >= listBottom) continue

                val visibleCard = UiRect(
                    cardRect.x,
                    cardRect.y.coerceAtLeast(listTop),
                    cardRect.w,
                    (cardRect.bottom.coerceAtMost(listBottom) - cardRect.y.coerceAtLeast(listTop)).coerceAtLeast(0),
                )
                val hovered = visibleCard.h > 0 && ctx.hoveredInLayer(visibleCard, UiClickLayer.COLUMNS)
                val kbdFocused = controller.focusedCardIndex == idx

                val cardBg = when {
                    row.enabled && hovered -> UiDrawPrimitives.blendOver(pal.cardEnabledBg, 0xFFFFFF, 0.05)
                    row.enabled -> pal.cardEnabledBg
                    hovered -> pal.cardHoverBg
                    else -> pal.cardBg
                }
                val cardBorder = when {
                    kbdFocused -> pal.accent
                    row.enabled -> pal.accentBorder
                    hovered -> pal.borderStrong
                    else -> pal.borderSubtle
                }

                // 4-tier layered glass card with specular top rim + enabled glow bar
                UiDrawPrimitives.drawGlassSurface(
                    canvas,
                    cardRect.x.toFloat(),
                    cardRect.y.toFloat(),
                    cardRect.w.toFloat(),
                    cardRect.h.toFloat(),
                    8f,
                    cardBg,
                    cardBorder,
                    sheenAlpha = if (row.enabled) 0x16 else 0x0C,
                    rimAlpha = if (row.enabled) 0x2A else 0x16,
                )
                if (row.enabled) {
                    UiDrawPrimitives.drawAccentBar(
                        canvas,
                        (cardRect.x + 2).toFloat(),
                        (cardRect.y + 9).toFloat(),
                        2.5f,
                        (cardRect.h - 18).toFloat(),
                        pal.accent,
                    )
                }

                // Top Row: Title + Right Controls (Favorite Star + Settings Gear Icon + Toggle Switch)
                val topY = cardRect.y + 9
                val toggleW = 28
                val toggleH = 15
                val toggleRect = UiRect(cardRect.right - 10 - toggleW, topY, toggleW, toggleH)

                val gearSize = 16
                val gearRect = if (row.hasSettings && row.installedModuleId != null) {
                    UiRect(toggleRect.x - 6 - gearSize, topY - 1, gearSize, gearSize)
                } else {
                    null
                }
                val starSize = 15
                val starRight = (gearRect?.x ?: toggleRect.x) - 4
                val starRect = if (row.installedModuleId != null) {
                    UiRect(starRight - starSize, topY, starSize, starSize)
                } else {
                    null
                }

                // Title (highlighted if search active)
                val titleX = (cardRect.x + 11).toFloat()
                val titleMaxW = ((starRect?.x ?: gearRect?.x ?: toggleRect.x) - cardRect.x - 16).coerceAtLeast(36)
                if (query.isNotEmpty()) {
                    UiDrawPrimitives.drawTextTruncatedHighlighted(
                        canvas,
                        row.displayName,
                        query,
                        titleX,
                        (topY + 1).toFloat(),
                        titleMaxW,
                        pal.textPrimary,
                        pal.accent,
                        0.92f,
                        bold = true,
                    )
                } else {
                    val clipTitle = UiTextUtils.truncate(row.displayName, titleMaxW) { canvas.measureFontText(it, 0.92f, UiFontFamily.SEMIBOLD) }
                    canvas.drawFontText(clipTitle, titleX, (topY + 1).toFloat(), pal.textPrimary, 0.92f, shadow = false, family = UiFontFamily.SEMIBOLD)
                }

                // Helper to clip any card sub-control cleanly to the scissored viewport
                fun clipToList(r: UiRect): UiRect {
                    val top = r.y.coerceAtLeast(listTop)
                    val bot = r.bottom.coerceAtMost(listBottom)
                    return UiRect(r.x, top, r.w, (bot - top).coerceAtLeast(0))
                }

                // Register card body click FIRST so topmost sub-controls (Star, Gear, Toggle) win hit-testing!
                if (visibleCard.h > 0) {
                    ctx.addClick(
                        visibleCard,
                        UiClickLayer.COLUMNS,
                        onLeft = {
                            controller.focusedCardIndex = idx
                            val release = controller.leftClickFeature(row)
                            if (release != null) {
                                ctx.modalController.openInstallPrompt(release, row.featureId)
                            }
                        },
                        onRight = {
                            if (row.installedModuleId != null) {
                                controller.openFeatureInspector(row.installedModuleId, row.featureId)
                            }
                        },
                    )
                }

                // Favorite Star Button
                if (starRect != null && visibleCard.h > 0) {
                    val starHit = clipToList(starRect)
                    val starHov = starHit.h > 0 && ctx.hoveredInLayer(starHit, UiClickLayer.COLUMNS)
                    val starCol = when {
                        row.favorite -> 0xFFF59E0B.toInt()
                        starHov -> pal.textPrimary
                        else -> pal.textDisabled
                    }
                    if (row.favorite || hovered || starHov) {
                        UiDrawPrimitives.drawIcon(
                            canvas,
                            if (row.favorite) UiIcon.STAR_FILLED else UiIcon.STAR,
                            starRect.x + 2.5f,
                            starRect.y + 2.5f,
                            10f,
                            starCol,
                        )
                    }
                    if (starHit.h > 0) {
                        ctx.addClick(starHit, UiClickLayer.COLUMNS, onLeft = { controller.toggleFavorite(row) })
                    }
                }

                // Settings Gear Icon Button (replaces passive text `Edit` pill)
                if (gearRect != null && visibleCard.h > 0) {
                    val gearHit = clipToList(gearRect)
                    val gearHov = gearHit.h > 0 && ctx.hoveredInLayer(gearHit, UiClickLayer.COLUMNS)
                    if (gearHov) {
                        UiDrawPrimitives.fillRoundedRect(canvas, gearRect.x.toFloat(), gearRect.y.toFloat(), gearRect.w.toFloat(), gearRect.h.toFloat(), 4f, 0x24FFFFFF)
                    }
                    UiDrawPrimitives.drawIcon(
                        canvas,
                        UiIcon.SETTINGS,
                        gearRect.x + 2.5f,
                        gearRect.y + 2.5f,
                        11f,
                        if (gearHov) pal.textPrimary else pal.textSecondary,
                    )
                    if (gearHit.h > 0) {
                        ctx.addClick(gearHit, UiClickLayer.COLUMNS, onLeft = {
                            controller.openFeatureInspector(row.installedModuleId!!, row.featureId)
                        })
                    }
                }

                // Spring-Animated Toggle Switch (or Install Pill if registry-only)
                val toggleHit = clipToList(toggleRect)
                if (row.installedModuleId != null) {
                    val togHov = toggleHit.h > 0 && ctx.hoveredInLayer(toggleHit, UiClickLayer.COLUMNS)
                    UiDrawPrimitives.drawToggleSwitch(
                        canvas = canvas,
                        x = toggleRect.x.toFloat(),
                        y = toggleRect.y.toFloat(),
                        w = toggleRect.w.toFloat(),
                        h = toggleRect.h.toFloat(),
                        enabled = row.enabled,
                        accentArgb = pal.accent,
                        hovered = togHov,
                        animKey = "card:${row.installedModuleId}:${row.featureId}",
                    )
                    if (toggleHit.h > 0) {
                        ctx.addClick(
                            toggleHit,
                            UiClickLayer.COLUMNS,
                            onLeft = {
                                controller.leftClickFeature(row)
                                controller.focusedCardIndex = idx
                            },
                        )
                    }
                } else {
                    UiDrawPrimitives.drawAccessibleAccentButton(canvas, toggleRect, "Get", pal.accent, hovered, radius = 4f, scale = 0.72f)
                }

                // Description (ALWAYS preserve human description — never replace body with raw `ID: dungeon.*`!)
                val descY = topY + 17
                val descMaxW = (cardRect.w - 22).coerceAtLeast(48)
                val descSource = if (row.description.isNotBlank()) row.description else "${row.providerLabel} feature"
                val maxDescLines = if (compact) 1 else 2
                val descLines = UiTextUtils.wrapLines(
                    descSource,
                    descMaxW,
                    { canvas.measureFontText(it, 0.78f, UiFontFamily.REGULAR) },
                    maxLines = maxDescLines,
                )
                val descLineH = canvas.lineHeight(0.78f) + 2
                for ((li, line) in descLines.withIndex()) {
                    val ly = (descY + li * descLineH).toFloat()
                    if (query.isNotEmpty() && line.contains(query, ignoreCase = true)) {
                        UiDrawPrimitives.drawTextTruncatedHighlighted(canvas, line, query, titleX, ly, descMaxW, pal.textSecondary, pal.accent, 0.78f, bold = false)
                    } else {
                        canvas.drawFontText(line, titleX, ly, pal.textSecondary, 0.78f, shadow = false, family = UiFontFamily.REGULAR)
                    }
                }

                // Compact Bottom Metadata Strip (Keybind chip, centered HUD chip, and compact search match badge)
                if (!compact) {
                    val metaY = cardRect.bottom - 16
                    var mx = cardRect.x + 11
                    if (row.keybindLabel != null) {
                        val kbStr = row.keybindLabel
                        val kw = (canvas.measureFontText(kbStr, 0.72f, UiFontFamily.MONO) + 10).coerceAtLeast(20)
                        val isKbMatch = row.matchedKeybindBadge != null
                        val kbBg = if (isKbMatch) UiDrawPrimitives.multiplyAlpha(pal.accent, 0.28) else 0x20FFFFFF
                        UiDrawPrimitives.fillRoundedRect(canvas, mx.toFloat(), metaY.toFloat(), kw.toFloat(), 12f, 3.5f, kbBg)
                        UiDrawPrimitives.drawMonoText(
                            canvas,
                            kbStr,
                            mx + (kw - canvas.measureFontText(kbStr, 0.72f, UiFontFamily.MONO)) / 2f,
                            metaY + 2f,
                            if (isKbMatch) pal.textPrimary else pal.textSecondary,
                            0.72f,
                        )
                        mx += kw + 5
                    }
                    if (row.hasHudAnchor) {
                        val hudTxtW = canvas.measureFontText("HUD", 0.70f, UiFontFamily.MONO)
                        val hw = (hudTxtW + 10).coerceAtLeast(26)
                        UiDrawPrimitives.fillRoundedRect(canvas, mx.toFloat(), metaY.toFloat(), hw.toFloat(), 12f, 3.5f, UiDrawPrimitives.multiplyAlpha(pal.accent, 0.16))
                        UiDrawPrimitives.drawMonoText(canvas, "HUD", mx + (hw - hudTxtW) / 2f, metaY + 2f, pal.accent, 0.70f)
                        mx += hw + 5
                    }
                    val matchChipLabel = when {
                        row.matchedFieldLabels.isNotEmpty() && query.isNotEmpty() -> "Setting: ${row.matchedFieldLabels.first()}"
                        row.searchMatchSnippet != null && query.isNotEmpty() -> row.searchMatchSnippet.removePrefix("ID: ")
                        else -> null
                    }
                    if (matchChipLabel != null) {
                        val avail = (cardRect.right - 10 - mx).coerceAtLeast(0)
                        if (avail >= 42) {
                            val clippedMatch = UiTextUtils.truncate(matchChipLabel, avail - 8) { canvas.measureFontText(it, 0.68f, UiFontFamily.MONO) }
                            val cw = (canvas.measureFontText(clippedMatch, 0.68f, UiFontFamily.MONO) + 8).coerceAtMost(avail)
                            UiDrawPrimitives.fillRoundedRect(canvas, mx.toFloat(), metaY.toFloat(), cw.toFloat(), 12f, 3.5f, 0x18FFFFFF)
                            UiDrawPrimitives.drawMonoText(canvas, clippedMatch, mx + 4f, metaY + 2f, pal.accent, 0.68f)
                        }
                    }
                }

                // Hover tooltip ONLY when description was clipped or extra info exists
                if (visibleCard.h > 0 && hovered && row.description.length > 72 &&
                    !(gearRect?.contains(ctx.mouseX.toDouble(), ctx.mouseY.toDouble()) == true) &&
                    !(starRect?.contains(ctx.mouseX.toDouble(), ctx.mouseY.toDouble()) == true)
                ) {
                    ctx.requestTooltip(
                        title = row.displayName,
                        subtitle = "${row.providerLabel} · ${if (row.enabled) "Enabled" else "Disabled"}",
                        bodyLines = listOf(row.description),
                        hint = "L-Click toggle · R-Click settings",
                        avoidRect = cardRect,
                    )
                }
            }
        } finally {
            canvas.popScissor()
        }

        if (controller.mainMaxScroll > 0) {
            UiDrawPrimitives.drawScrollbar(
                canvas = canvas,
                x = pane.right - 7,
                y = listTop + 2,
                trackHeight = (listH - 4).coerceAtLeast(16),
                scrollOffset = controller.mainScrollOffset,
                maxScroll = controller.mainMaxScroll,
                contentHeight = contentH,
                accentArgb = pal.accent,
            )
        }
    }
}
