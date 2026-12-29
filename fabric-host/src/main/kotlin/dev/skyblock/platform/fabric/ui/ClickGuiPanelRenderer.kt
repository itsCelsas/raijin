package dev.skyblock.platform.fabric.ui

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Renders Odin / NoammAddons-style draggable, collapsible vertical Category Panels
 * styled with Raijin's SDF obsidian glass surfaces, top specular sheen, FreeType typography,
 * 48-icon SVG atlas, smooth animated collapse/expand, and inline feature settings dropdowns.
 */
internal object ClickGuiPanelRenderer {

    const val HEADER_H = 24
    const val FEATURE_ROW_H = 21

    fun renderAllPanels(ctx: ClickGuiFrameContext, canvas: UiCanvas, panels: List<PanelViewModel>) {
        if (panels.isEmpty()) {
            val pal = ctx.palette
            val q = ctx.controller.searchQuery.trim()
            val msg = if (q.isNotEmpty()) "No features match \"$q\"" else "No mods or features available in this filter"
            val tw = canvas.measureFontText(msg, 0.92f, UiFontFamily.SEMIBOLD)
            canvas.drawFontText(msg, (ctx.viewportWidth - tw) / 2f, ctx.viewportHeight * 0.42f, pal.textSecondary, 0.92f, shadow = false, family = UiFontFamily.SEMIBOLD)
            return
        }

        val draggingId = (ctx.controller.activeDrag as? ActiveDragTarget.PanelDrag)?.panelId
        for (vm in panels) {
            if (vm.state.panelId != draggingId) {
                renderPanel(ctx, canvas, vm)
            }
        }
        if (draggingId != null) {
            panels.firstOrNull { it.state.panelId == draggingId }?.let { renderPanel(ctx, canvas, it) }
        }
    }

    private fun renderPanel(ctx: ClickGuiFrameContext, canvas: UiCanvas, vm: PanelViewModel) {
        val st = vm.state
        val pal = ctx.palette
        val controller = ctx.controller
        val searching = controller.searchQuery.isNotBlank()
        val showModBadges = controller.isShowingMultipleMods()
        val effectiveCollapsed = st.collapsed && !searching

        val panelAccent = st.modAccentRgb?.let { 0xFF000000.toInt() or (it and 0x00FFFFFF) } ?: pal.accent
        val openProgress = UiMotionEngine.animate(
            key = "panel:open:${st.panelId}",
            target = if (effectiveCollapsed) 0f else 1f,
            rate = 18f,
            initial = if (effectiveCollapsed) 0f else 1f,
        )

        // Compute total scrollable body height (including animated expanded inline feature dropdowns)
        var totalContentH = 2
        val featureAnimHeights = IntArray(vm.features.size)
        for ((idx, feat) in vm.features.withIndex()) {
            val expanded = controller.isFeatureExpanded(feat)
            val targetH = if (expanded) ClickGuiSettingRenderer.measureExpandedHeight(controller, feat) else 0
            val animProgress = UiMotionEngine.animate(
                key = "feat:open:${feat.qualifiedId}",
                target = if (expanded) 1f else 0f,
                rate = 20f,
                initial = if (expanded) 1f else 0f,
            )
            val curH = if (expanded) {
                max(1, (targetH * animProgress).roundToInt())
            } else if (animProgress > 0.02f) {
                (ClickGuiSettingRenderer.measureExpandedHeight(controller, feat) * animProgress).roundToInt()
            } else {
                0
            }
            featureAnimHeights[idx] = curH
            totalContentH += FEATURE_ROW_H + curH
        }
        totalContentH += 2

        val maxAllowedBottom = (ctx.dockRect.y - 10).coerceAtLeast(st.y + HEADER_H + 40)
        val maxBodyH = (maxAllowedBottom - (st.y + HEADER_H)).coerceIn(48, 360)
        val visibleBodyH = min(totalContentH, maxBodyH)
        val animatedBodyH = (visibleBodyH * openProgress).roundToInt()

        st.maxScroll = (totalContentH - visibleBodyH).coerceAtLeast(0)
        st.scrollOffset = st.scrollOffset.coerceIn(0, st.maxScroll)

        val totalPanelH = HEADER_H + animatedBodyH
        val panelRect = UiRect(st.x, st.y, st.width, totalPanelH)
        val headerRect = UiRect(st.x, st.y, st.width, HEADER_H)

        // Soft diffused shadow beneath panel
        UiDrawPrimitives.drawSoftShadow(
            canvas,
            panelRect.x.toFloat(),
            panelRect.y.toFloat(),
            panelRect.w.toFloat(),
            panelRect.h.toFloat(),
            8f,
            offsetY = 5f,
            spread = 10f,
            maxAlpha = 0x72,
        )

        // Panel background body (if expanded/animating)
        if (animatedBodyH > 0) {
            UiDrawPrimitives.fillRoundedRect(
                canvas,
                st.x.toFloat(),
                (st.y + HEADER_H - 2).toFloat(),
                st.width.toFloat(),
                (animatedBodyH + 2).toFloat(),
                8f,
                pal.panelBg,
                roundTop = false,
                roundBottom = true,
            )
        }

        // Header SDF glass surface with top specular sheen & crisp top accent hairline
        val headerHover = ctx.hoveredInLayer(headerRect, UiClickLayer.PANELS)
        UiDrawPrimitives.fillRoundedRect(
            canvas,
            headerRect.x.toFloat(),
            headerRect.y.toFloat(),
            headerRect.w.toFloat(),
            headerRect.h.toFloat(),
            8f,
            if (headerHover) UiDrawPrimitives.blendOver(pal.headerBg, 0xFFFFFF, 0.05) else pal.headerBg,
            roundTop = true,
            roundBottom = animatedBodyH <= 0,
        )
        canvas.fillRoundedTopSheen(
            headerRect.x.toFloat(),
            headerRect.y.toFloat(),
            headerRect.w.toFloat(),
            14f,
            8f,
            0x18FFFFFF,
            roundTop = true,
            roundLeft = true,
            roundRight = true,
        )
        // Subtle glowing accent bar across the top center of the header
        UiDrawPrimitives.fillRoundedRect(
            canvas,
            (headerRect.x + 8).toFloat(),
            (headerRect.y + 1).toFloat(),
            (headerRect.w - 16).toFloat(),
            2f,
            1f,
            panelAccent,
        )

        // Category icon + Title + Count + Collapse chevron
        val catIcon = ClickGuiLayoutMath.iconForCanonicalCategory(st.canonicalCategory)
        UiDrawPrimitives.drawIcon(canvas, catIcon, headerRect.x + 7f, headerRect.y + (HEADER_H - 10f) / 2f + 0.5f, 10f, panelAccent)

        val chevronRect = UiRect(headerRect.right - 18, headerRect.y + 3, 15, HEADER_H - 6)
        UiDrawPrimitives.drawIcon(
            canvas,
            if (effectiveCollapsed) UiIcon.CHEVRON_RIGHT else UiIcon.CHEVRON_DOWN,
            chevronRect.x + 3f,
            chevronRect.y + (chevronRect.h - 8.5f) / 2f,
            8.5f,
            if (headerHover) pal.textPrimary else pal.textMuted,
        )

        val countStr = "${vm.enabledFeatureCount}/${vm.totalFeatureCount}"
        val countW = canvas.measureFontText(countStr, 0.66f, UiFontFamily.MONO)
        val countX = chevronRect.x - countW - 3
        UiDrawPrimitives.drawMonoText(
            canvas,
            countStr,
            countX.toFloat(),
            headerRect.y + (HEADER_H - canvas.lineHeight(0.66f)) / 2f + 0.5f,
            pal.textMuted,
            0.66f,
        )

        val titleX = headerRect.x + 20
        val titleMaxW = (countX - titleX - 4).coerceAtLeast(32)
        val titleClip = UiTextUtils.truncate(st.title, titleMaxW) { canvas.measureFontText(it, 0.82f, UiFontFamily.SEMIBOLD) }
        canvas.drawFontText(
            titleClip,
            titleX.toFloat(),
            headerRect.y + (HEADER_H - canvas.lineHeight(0.82f)) / 2f + 0.5f,
            pal.textPrimary,
            0.82f,
            shadow = false,
            family = UiFontFamily.SEMIBOLD,
        )

        // Header interactions: left-drag moves panel, right-click collapses/expands, chevron click collapses/expands
        ctx.addClick(
            headerRect,
            UiClickLayer.PANELS,
            onLeft = { controller.beginPanelDrag(st, ctx.mouseX.toDouble(), ctx.mouseY.toDouble()) },
            onRight = { controller.togglePanelCollapsed(st) },
        )
        ctx.addClick(
            chevronRect,
            UiClickLayer.PANELS,
            onLeft = { controller.togglePanelCollapsed(st) },
            onRight = { controller.togglePanelCollapsed(st) },
        )

        // Panel Body (scissored & scrollable)
        if (animatedBodyH > 0) {
            val bodyTop = st.y + HEADER_H
            val bodyBottom = bodyTop + animatedBodyH
            val bodyRect = UiRect(st.x, bodyTop, st.width, animatedBodyH)

            canvas.fillRect(st.x + 1, bodyTop, st.width - 2, 1, pal.borderSubtle)
            if (st.maxScroll > 0) {
                ctx.addScroll(bodyRect, UiClickLayer.PANELS) { delta -> controller.scrollPanel(st, delta) }
            }

            val showScrollbar = st.maxScroll > 0 && openProgress > 0.9f
            val rowW = if (showScrollbar) st.width - 6 else st.width - 2

            canvas.pushScissor(st.x + 1, bodyTop, st.width - 2, animatedBodyH)
            try {
                var curY = bodyTop + 2 - st.scrollOffset
                val q = controller.searchQuery.trim()
                for ((idx, feat) in vm.features.withIndex()) {
                    val rowRect = UiRect(st.x + 1, curY, rowW, FEATURE_ROW_H)
                    val expanded = controller.isFeatureExpanded(feat)
                    val dropH = featureAnimHeights[idx]

                    if (rowRect.bottom > bodyTop && rowRect.y < bodyBottom) {
                        val hitTop = rowRect.y.coerceAtLeast(bodyTop)
                        val hitBot = rowRect.bottom.coerceAtMost(bodyBottom)
                        val hitRect = UiRect(rowRect.x, hitTop, rowRect.w, (hitBot - hitTop).coerceAtLeast(0))
                        val rowHover = hitRect.h > 0 && ctx.hoveredInLayer(hitRect, UiClickLayer.PANELS)
                        val enabled = feat.isEnabled()
                        val modAccent = 0xFF000000.toInt() or (feat.modAccentRgb and 0x00FFFFFF)
                        val rowAccent = if (showModBadges) modAccent else panelAccent

                        // Row fill
                        val rowBg = when {
                            enabled && rowHover -> UiDrawPrimitives.blendOver(pal.rowEnabledBg, 0xFFFFFF, 0.06)
                            enabled -> pal.rowEnabledBg
                            rowHover -> pal.rowHoverBg
                            else -> 0x00000000
                        }
                        if (((rowBg ushr 24) and 0xFF) > 0) {
                            canvas.fillRect(rowRect.x + 1, rowRect.y, rowRect.w - 2, rowRect.h, rowBg)
                        }
                        if (enabled) {
                            UiDrawPrimitives.drawAccentBar(
                                canvas,
                                (rowRect.x + 2).toFloat(),
                                (rowRect.y + 3).toFloat(),
                                2.5f,
                                (rowRect.h - 6).toFloat(),
                                rowAccent,
                            )
                        }

                        // Right-hand controls: expand chevron (if feature has settings) + bound keybind pill + subtle mod badge
                        var rightEdge = rowRect.right - 3
                        val hasSettings = feat.settings().isNotEmpty()
                        val chevRect = if (hasSettings) UiRect(rightEdge - 13, rowRect.y + 3, 13, rowRect.h - 6) else null
                        if (chevRect != null) {
                            UiDrawPrimitives.drawIcon(
                                canvas,
                                if (expanded) UiIcon.CHEVRON_DOWN else UiIcon.CHEVRON_RIGHT,
                                chevRect.x + 2.5f,
                                chevRect.y + (chevRect.h - 8f) / 2f,
                                8f,
                                if (expanded) pal.accent else if (rowHover) pal.textPrimary else pal.textMuted,
                            )
                            rightEdge = chevRect.x - 2
                        }

                        val toggleKb = feat.toggleKeybind?.invoke()
                        val kbRect = if (toggleKb != null && toggleKb.isBound) {
                            val kbTxt = UiTextUtils.formatKeybindChipLabel(toggleKb.encodedCode)
                            val kw = (canvas.measureFontText(kbTxt, 0.62f, UiFontFamily.MONO) + 7).coerceIn(16, 40)
                            val kr = UiRect(rightEdge - kw, rowRect.y + 4, kw, rowRect.h - 8)
                            UiDrawPrimitives.fillRoundedRect(canvas, kr.x.toFloat(), kr.y.toFloat(), kr.w.toFloat(), kr.h.toFloat(), 3f, 0x22FFFFFF)
                            val tw = canvas.measureFontText(kbTxt, 0.62f, UiFontFamily.MONO)
                            UiDrawPrimitives.drawMonoText(canvas, kbTxt, kr.x + (kr.w - tw) / 2f, kr.y + (kr.h - canvas.lineHeight(0.62f)) / 2f, pal.textSecondary, 0.62f)
                            rightEdge = kr.x - 3
                            kr
                        } else null

                        // Subtle 2-letter mod provenance pill when viewing All Mods together
                        if (showModBadges) {
                            val badge = feat.modName.filter { it.isLetterOrDigit() }.take(2).uppercase().ifEmpty { "MD" }
                            val modBadge = controller.api.getMod(feat.modId)?.badgeCode ?: badge
                            val bw = (canvas.measureFontText(modBadge, 0.60f, UiFontFamily.MONO) + 6).coerceIn(16, 24)
                            val br = UiRect(rightEdge - bw, rowRect.y + 5, bw, rowRect.h - 10)
                            UiDrawPrimitives.fillRoundedRect(
                                canvas,
                                br.x.toFloat(),
                                br.y.toFloat(),
                                br.w.toFloat(),
                                br.h.toFloat(),
                                3f,
                                UiDrawPrimitives.multiplyAlpha(modAccent, 0.22),
                            )
                            val tw = canvas.measureFontText(modBadge, 0.60f, UiFontFamily.MONO)
                            UiDrawPrimitives.drawMonoText(canvas, modBadge, br.x + (br.w - tw) / 2f, br.y + (br.h - canvas.lineHeight(0.60f)) / 2f, modAccent, 0.60f)
                            rightEdge = br.x - 3
                        }

                        // Feature name
                        val nameX = rowRect.x + 8
                        val nameMaxW = (rightEdge - nameX - 2).coerceAtLeast(28)
                        val nameColor = when {
                            enabled -> pal.textPrimary
                            rowHover -> pal.textPrimary
                            else -> pal.textSecondary
                        }
                        if (q.isNotEmpty() && feat.name.contains(q, ignoreCase = true)) {
                            UiDrawPrimitives.drawTextTruncatedHighlighted(
                                canvas,
                                feat.name,
                                q,
                                nameX.toFloat(),
                                rowRect.y + (rowRect.h - canvas.lineHeight(0.78f)) / 2f,
                                nameMaxW,
                                nameColor,
                                pal.accent,
                                0.78f,
                                bold = enabled,
                            )
                        } else {
                            val clipName = UiTextUtils.truncate(feat.name, nameMaxW) { canvas.measureFontText(it, 0.78f, if (enabled) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM) }
                            canvas.drawFontText(
                                clipName,
                                nameX.toFloat(),
                                rowRect.y + (rowRect.h - canvas.lineHeight(0.78f)) / 2f,
                                nameColor,
                                0.78f,
                                shadow = false,
                                family = if (enabled) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM,
                            )
                        }

                        // Register row click (L=toggle, R=expand settings, M=keybind capture)
                        if (hitRect.h > 0) {
                            ctx.addClick(
                                hitRect,
                                UiClickLayer.PANELS,
                                onLeft = {
                                    controller.bringPanelToFront(st)
                                    if (feat.alwaysActive) {
                                        controller.toggleFeatureExpanded(feat)
                                    } else {
                                        feat.toggle()
                                    }
                                },
                                onRight = {
                                    controller.bringPanelToFront(st)
                                    if (hasSettings) controller.toggleFeatureExpanded(feat)
                                },
                                onMiddle = {
                                    controller.bringPanelToFront(st)
                                    if (feat.toggleKeybind != null && feat.setToggleKeybind != null) {
                                        controller.beginFeatureToggleKeybindCapture(feat)
                                    } else {
                                        controller.showToast("${feat.name} has no toggle keybind", 0xFFF59E0B.toInt())
                                    }
                                },
                            )
                            if (chevRect != null) {
                                val chHit = UiRect(chevRect.x, chevRect.y.coerceAtLeast(bodyTop), chevRect.w, (chevRect.bottom.coerceAtMost(bodyBottom) - chevRect.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                                if (chHit.h > 0) {
                                    ctx.addClick(chHit, UiClickLayer.PANELS, onLeft = {
                                        controller.bringPanelToFront(st)
                                        controller.toggleFeatureExpanded(feat)
                                    })
                                }
                            }
                            if (kbRect != null) {
                                val kHit = UiRect(kbRect.x, kbRect.y.coerceAtLeast(bodyTop), kbRect.w, (kbRect.bottom.coerceAtMost(bodyBottom) - kbRect.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                                if (kHit.h > 0) {
                                    ctx.addClick(kHit, UiClickLayer.PANELS, onLeft = {
                                        controller.beginFeatureToggleKeybindCapture(feat)
                                    })
                                }
                            }
                            if (rowHover) {
                                val hintParts = buildList {
                                    if (!feat.alwaysActive) add("L-Click toggle")
                                    if (hasSettings) add("R-Click settings")
                                    if (feat.toggleKeybind != null && feat.setToggleKeybind != null) add("M-Click bind")
                                }
                                ctx.requestTooltip(
                                    title = feat.name,
                                    subtitle = "${feat.modName} · ${if (enabled) "Enabled" else "Disabled"}",
                                    bodyLines = if (feat.description.isNotBlank()) listOf(feat.description) else emptyList(),
                                    hint = hintParts.joinToString(" · "),
                                    avoidRect = rowRect,
                                )
                            }
                        }
                    }

                    curY += FEATURE_ROW_H

                    // Inline Settings Dropdown (smoothly clipped to dropH)
                    if (dropH > 0) {
                        val dropClipTop = max(bodyTop, curY)
                        val dropClipBot = min(bodyBottom, curY + dropH)
                        if (dropClipBot > dropClipTop) {
                            canvas.pushScissor(st.x + 1, dropClipTop, rowW, dropClipBot - dropClipTop)
                            try {
                                ClickGuiSettingRenderer.renderExpandedSettings(
                                    ctx = ctx,
                                    canvas = canvas,
                                    feature = feat,
                                    x = st.x + 1,
                                    startY = curY,
                                    width = rowW,
                                    clipTop = dropClipTop,
                                    clipBottom = dropClipBot,
                                )
                            } finally {
                                canvas.popScissor()
                            }
                        }
                        curY += dropH
                    }
                }
            } finally {
                canvas.popScissor()
            }

            if (showScrollbar) {
                UiDrawPrimitives.drawScrollbar(
                    canvas = canvas,
                    x = st.x + st.width - 5,
                    y = bodyTop + 3,
                    trackHeight = (animatedBodyH - 6).coerceAtLeast(12),
                    scrollOffset = st.scrollOffset,
                    maxScroll = st.maxScroll,
                    contentHeight = totalContentH,
                    accentArgb = panelAccent,
                )
            }
        }

        // Crisp 1px SDF border around full panel silhouette
        UiDrawPrimitives.strokeRoundedRect(
            canvas,
            panelRect.x.toFloat(),
            panelRect.y.toFloat(),
            panelRect.w.toFloat(),
            panelRect.h.toFloat(),
            8f,
            if (headerHover) pal.borderStrong else pal.borderSubtle,
            1f,
        )
    }
}
