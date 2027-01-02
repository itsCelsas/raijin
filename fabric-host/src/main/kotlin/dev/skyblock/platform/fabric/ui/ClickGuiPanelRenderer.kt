package dev.skyblock.platform.fabric.ui

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Clean, flat matte dropdown category panels matching Odin and NoammAddons ergonomics.
 */
internal object ClickGuiPanelRenderer {

    const val HEADER_H = 22
    const val FEATURE_ROW_H = 19

    internal fun computeMaxBodyHeight(panelY: Int, dockTopY: Int): Int {
        val maxAllowedBottom = dockTopY - 10
        return (maxAllowedBottom - (panelY + HEADER_H)).coerceAtLeast(FEATURE_ROW_H)
    }

    private data class MeasuredPanel(
        val vm: PanelViewModel,
        val effectiveCollapsed: Boolean,
        val openProgress: Float,
        val featureAnimHeights: IntArray,
        val totalContentH: Int,
        val visibleBodyH: Int,
        val animatedBodyH: Int,
        val panelRect: UiRect,
    )

    fun renderAllPanels(ctx: ClickGuiFrameContext, canvas: UiCanvas, panels: List<PanelViewModel>) {
        if (panels.isEmpty()) {
            ctx.hoveredPanelId = null
            val pal = ctx.palette
            val q = ctx.controller.searchQuery.trim()
            val hasMods = ctx.controller.visibleMods().isNotEmpty()
            val msg = when {
                q.isNotEmpty() -> "No matches for \"$q\""
                !hasMods -> "No mods registered in Raijin"
                else -> "No features in this view"
            }
            val tw = canvas.measureFontText(msg, 0.86f, UiFontFamily.MEDIUM)
            val msgY = ctx.viewportHeight * 0.42f
            canvas.drawFontText(msg, (ctx.viewportWidth - tw) / 2f, msgY, pal.textMuted, 0.86f, shadow = false, family = UiFontFamily.MEDIUM)
            if (q.isNotEmpty()) {
                val btnLabel = "Clear search"
                val bw = (canvas.measureFontText(btnLabel, 0.74f, UiFontFamily.MEDIUM) + 18).coerceAtLeast(78)
                val btnR = UiRect((ctx.viewportWidth - bw) / 2, (msgY + 18f).roundToInt(), bw, 20)
                val btnHov = ctx.hoveredInLayer(btnR, UiClickLayer.PANELS)
                UiDrawPrimitives.drawActionButton(
                    canvas = canvas,
                    rect = btnR,
                    label = btnLabel,
                    bgArgb = if (btnHov) pal.rowHoverBg else pal.panelBg,
                    borderArgb = if (btnHov) pal.borderStrong else pal.borderSubtle,
                    textArgb = if (btnHov) pal.textPrimary else pal.textSecondary,
                    radius = 4f,
                    scale = 0.74f,
                )
                ctx.addClick(btnR, UiClickLayer.PANELS, onLeft = {
                    ctx.controller.searchQuery = ""
                    ctx.controller.searchCaret.syncToEnd("")
                    ctx.setSearchFocused(false)
                })
            }
            return
        }

        val draggingId = (ctx.controller.activeDrag as? ActiveDragTarget.PanelDrag)?.panelId
        val ordered = buildList(panels.size) {
            for (vm in panels) {
                if (vm.state.panelId != draggingId) add(vm)
            }
            if (draggingId != null) {
                panels.firstOrNull { it.state.panelId == draggingId }?.let { add(it) }
            }
        }

        val autoStacking = ctx.controller.autoArrangePanels || ctx.controller.searchQuery.isNotBlank()
        val measured = ordered.map { vm ->
            val maxBottomOverride = if (autoStacking) {
                ordered
                    .filter { other ->
                        other.state.panelId != vm.state.panelId &&
                            kotlin.math.abs(other.state.x - vm.state.x) < 4 &&
                            other.state.y > vm.state.y + HEADER_H + FEATURE_ROW_H
                    }
                    .minOfOrNull { it.state.y - 8 }
            } else {
                null
            }
            measurePanel(ctx, vm, maxBottomOverride)
        }

        // Resolve the single topmost panel under the cursor so overlapped panels never leak hover states or tooltips.
        val mx = ctx.mouseX.toDouble()
        val my = ctx.mouseY.toDouble()
        val overDock = if (ctx.dockPillRects.isNotEmpty()) ctx.isOverDockPills(mx, my) else ctx.dockRect.contains(mx, my)
        ctx.hoveredPanelId = if (ctx.activeLayer == UiClickLayer.PANELS && !overDock) {
            measured.asReversed().firstOrNull { it.panelRect.contains(mx, my) }?.vm?.state?.panelId
        } else {
            null
        }

        for (mp in measured) {
            renderPanel(ctx, canvas, mp)
        }
    }

    private fun measurePanel(ctx: ClickGuiFrameContext, vm: PanelViewModel, maxBottomOverride: Int? = null): MeasuredPanel {
        val st = vm.state
        val controller = ctx.controller
        val searching = controller.searchQuery.isNotBlank()
        val effectiveCollapsed = st.collapsed && !searching

        val openProgress = UiMotionEngine.animate(
            key = "panel:open:${st.panelId}",
            target = if (effectiveCollapsed) 0f else 1f,
            rate = 20f,
            initial = if (effectiveCollapsed) 0f else 1f,
        )

        var totalContentH = 0
        val featureAnimHeights = IntArray(vm.features.size)
        for ((idx, feat) in vm.features.withIndex()) {
            val expanded = controller.isFeatureExpanded(feat)
            val targetH = if (expanded) ClickGuiSettingRenderer.measureExpandedHeight(controller, feat) else 0
            val animProgress = UiMotionEngine.animate(
                key = "feat:open:${feat.qualifiedId}",
                target = if (expanded) 1f else 0f,
                rate = 22f,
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

        val dockMaxBodyH = computeMaxBodyHeight(st.y, ctx.dockRect.y)
        val maxBodyH = if (maxBottomOverride != null) {
            min(dockMaxBodyH, (maxBottomOverride - (st.y + HEADER_H)).coerceAtLeast(FEATURE_ROW_H))
        } else {
            dockMaxBodyH
        }
        val visibleBodyH = min(totalContentH, maxBodyH)
        val rawAnimatedBodyH = (visibleBodyH * openProgress).roundToInt()
        val animatedBodyH = if (rawAnimatedBodyH < 4) 0 else rawAnimatedBodyH

        st.maxScroll = (totalContentH - visibleBodyH).coerceAtLeast(0)
        st.scrollOffset = st.scrollOffset.coerceIn(0, st.maxScroll)

        val panelRect = UiRect(st.x, st.y, st.width, HEADER_H + animatedBodyH)
        return MeasuredPanel(
            vm = vm,
            effectiveCollapsed = effectiveCollapsed,
            openProgress = openProgress,
            featureAnimHeights = featureAnimHeights,
            totalContentH = totalContentH,
            visibleBodyH = visibleBodyH,
            animatedBodyH = animatedBodyH,
            panelRect = panelRect,
        )
    }

    private fun renderPanel(ctx: ClickGuiFrameContext, canvas: UiCanvas, mp: MeasuredPanel) {
        val vm = mp.vm
        val st = vm.state
        val pal = ctx.palette
        val controller = ctx.controller
        val multiMod = controller.isShowingMultipleMods()
        val effectiveCollapsed = mp.effectiveCollapsed
        val openProgress = mp.openProgress
        val featureAnimHeights = mp.featureAnimHeights
        val totalContentH = mp.totalContentH
        val animatedBodyH = mp.animatedBodyH
        val panelRect = mp.panelRect

        val panelAccent = pal.accent
        val headerRect = UiRect(st.x, st.y, st.width, HEADER_H)
        val radius = 4f
        val isDragging = (controller.activeDrag as? ActiveDragTarget.PanelDrag)?.panelId == st.panelId

        if (animatedBodyH > 0) {
            UiDrawPrimitives.fillRoundedRect(
                canvas,
                st.x.toFloat(),
                (st.y + HEADER_H).toFloat(),
                st.width.toFloat(),
                animatedBodyH.toFloat(),
                radius,
                pal.panelBg,
                roundTop = false,
                roundBottom = true,
            )
        }

        val headerHover = ctx.hoveredInPanel(st.panelId, headerRect)
        UiDrawPrimitives.fillRoundedRect(
            canvas,
            headerRect.x.toFloat(),
            headerRect.y.toFloat(),
            headerRect.w.toFloat(),
            headerRect.h.toFloat(),
            radius,
            if (headerHover || isDragging) pal.rowHoverBg else pal.headerBg,
            roundTop = true,
            roundBottom = animatedBodyH <= 0,
        )
        // Top accent strip inset cleanly to follow the 4px top corner arc (zero corner bleed)
        canvas.fillRect(headerRect.x + 3, headerRect.y, (headerRect.w - 6).coerceAtLeast(2), 1, panelAccent)
        canvas.fillRect(headerRect.x + 2, headerRect.y + 1, (headerRect.w - 4).coerceAtLeast(2), 1, panelAccent)

        val chevronRect = UiRect(headerRect.right - 16, headerRect.y + 4, 14, HEADER_H - 6)
        UiDrawPrimitives.drawChevron(
            canvas,
            chevronRect.centerX.toFloat(),
            chevronRect.centerY.toFloat(),
            expanded = !effectiveCollapsed,
            argb = if (headerHover || isDragging) pal.textPrimary else pal.textMuted,
        )

        val titleX = headerRect.x + 8
        val titleMaxW = (chevronRect.x - titleX - 4).coerceAtLeast(36)
        val titleClip = UiTextUtils.truncate(st.title, titleMaxW) { canvas.measureFontText(it, 0.82f, UiFontFamily.SEMIBOLD) }
        canvas.drawFontText(
            titleClip,
            titleX.toFloat(),
            headerRect.y + (HEADER_H - canvas.lineHeight(0.82f)) / 2f + 1f,
            pal.textPrimary,
            0.82f,
            shadow = false,
            family = UiFontFamily.SEMIBOLD,
        )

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

        if (animatedBodyH > 0) {
            val bodyTop = st.y + HEADER_H
            val bodyBottom = bodyTop + animatedBodyH
            val bodyRect = UiRect(st.x, bodyTop, st.width, animatedBodyH)

            // Swallow clicks anywhere in the body so front panels never pass clicks through to overlapped panels.
            ctx.addClick(
                bodyRect,
                UiClickLayer.PANELS,
                onLeft = { controller.bringPanelToFront(st) },
                onRight = { controller.bringPanelToFront(st) },
            )

            canvas.fillRect(st.x + 1, bodyTop, st.width - 2, 1, pal.borderSubtle)
            if (st.maxScroll > 0) {
                ctx.addScroll(bodyRect, UiClickLayer.PANELS) { delta -> controller.scrollPanel(st, delta) }
            }

            val showScrollbar = st.maxScroll > 0 && openProgress > 0.9f
            val rowW = if (showScrollbar) st.width - 6 else st.width - 2
            val scissorBottom = (bodyBottom - 1).coerceAtLeast(bodyTop)

            canvas.pushScissor(st.x + 1, bodyTop, st.width - 2, (scissorBottom - bodyTop).coerceAtLeast(0))
            try {
                var curY = bodyTop - st.scrollOffset
                val q = controller.searchQuery.trim()
                for ((idx, feat) in vm.features.withIndex()) {
                    val rowRect = UiRect(st.x + 1, curY, rowW, FEATURE_ROW_H)
                    val expanded = controller.isFeatureExpanded(feat)
                    val dropH = featureAnimHeights[idx]

                    if (rowRect.bottom > bodyTop && rowRect.y < scissorBottom) {
                        val hitTop = rowRect.y.coerceAtLeast(bodyTop)
                        val hitBot = rowRect.bottom.coerceAtMost(scissorBottom)
                        val hitRect = UiRect(rowRect.x, hitTop, rowRect.w, (hitBot - hitTop).coerceAtLeast(0))
                        val rowHover = hitRect.h > 0 && ctx.hoveredInPanel(st.panelId, hitRect)
                        val enabled = feat.isEnabled()
                        val modColor = 0xFF000000.toInt() or (feat.modAccentRgb and 0x00FFFFFF)
                        val toggleAccent = pal.accent

                        // Pure translucent tint over panelBg so opacity remains uniform across rows at any panelOpacity
                        val rowBg = when {
                            enabled && rowHover -> UiDrawPrimitives.multiplyAlpha(toggleAccent, 0.27)
                            enabled -> UiDrawPrimitives.multiplyAlpha(toggleAccent, 0.19)
                            rowHover -> 0x14FFFFFF
                            else -> 0x00000000
                        }
                        if (((rowBg ushr 24) and 0xFF) > 0) {
                            val touchesBottom = dropH == 0 && rowRect.bottom >= scissorBottom - 2
                            if (touchesBottom && !showScrollbar) {
                                UiDrawPrimitives.fillRoundedRect(
                                    canvas,
                                    rowRect.x.toFloat(),
                                    rowRect.y.toFloat(),
                                    rowRect.w.toFloat(),
                                    rowRect.h.toFloat(),
                                    3f,
                                    rowBg,
                                    roundTop = false,
                                    roundBottom = true,
                                )
                            } else {
                                canvas.fillRect(rowRect.x, rowRect.y, rowRect.w, rowRect.h, rowBg)
                            }
                        }

                        // Small mod-color indicator on the left edge; main toggle state uses the user's accent color
                        val pipAlpha = if (enabled) 0.92 else 0.48
                        UiDrawPrimitives.fillRoundedRect(
                            canvas,
                            (rowRect.x + 2).toFloat(),
                            (rowRect.y + (rowRect.h - 9) / 2f),
                            2f,
                            9f,
                            1f,
                            UiDrawPrimitives.multiplyAlpha(modColor, pipAlpha),
                        )

                        var rightEdge = rowRect.right - 4
                        val hasSettings = feat.settings().isNotEmpty()
                        val chevRect = if (hasSettings) UiRect(rightEdge - 11, rowRect.y + 3, 11, rowRect.h - 6) else null
                        if (chevRect != null) {
                            val chevCol = when {
                                expanded -> toggleAccent
                                rowHover -> pal.textSecondary
                                else -> pal.textDisabled
                            }
                            UiDrawPrimitives.drawChevron(
                                canvas,
                                chevRect.centerX.toFloat(),
                                chevRect.centerY.toFloat(),
                                expanded = expanded,
                                argb = chevCol,
                            )
                            rightEdge = chevRect.x - 2
                        }

                        val toggleKb = feat.toggleKeybind?.invoke()
                        val kbRect = if (toggleKb != null && toggleKb.isBound) {
                            val kbTxt = UiTextUtils.formatKeybindChipLabel(toggleKb.encodedCode)
                            val kw = (canvas.measureFontText(kbTxt, 0.62f, UiFontFamily.MONO) + 8).coerceIn(16, 42)
                            val kr = UiRect(rightEdge - kw, rowRect.y + 3, kw, rowRect.h - 6)
                            val kHit = UiRect(kr.x, kr.y.coerceAtLeast(bodyTop), kr.w, (kr.bottom.coerceAtMost(scissorBottom) - kr.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                            val kbHov = kHit.h > 0 && ctx.hoveredInPanel(st.panelId, kHit)
                            val toggleSettingId = feat.settings().filterIsInstance<dev.raijin.api.UnifiedSetting.Keybind>()
                                .firstOrNull { it.isFeatureToggle }?.id ?: ClickGuiController.FEATURE_TOGGLE_KEYBIND_ID
                            val kbConflict = controller.conflictsForKeybind(feat.modId, feat.id, toggleSettingId, toggleKb.encodedCode).isNotEmpty()
                            val kbBg = when {
                                kbConflict -> if (kbHov) 0x4CE05555 else 0x33E05555
                                kbHov -> 0x2CFFFFFF
                                else -> 0x1AFFFFFF
                            }
                            val kbTextCol = when {
                                kbConflict -> 0xFFF28B8B.toInt()
                                kbHov -> pal.textPrimary
                                else -> pal.textSecondary
                            }
                            UiDrawPrimitives.fillRoundedRect(canvas, kr.x.toFloat(), kr.y.toFloat(), kr.w.toFloat(), kr.h.toFloat(), 2.5f, kbBg)
                            val tw = canvas.measureFontText(kbTxt, 0.62f, UiFontFamily.MONO)
                            UiDrawPrimitives.drawMonoText(canvas, kbTxt, kr.x + (kr.w - tw) / 2f, kr.y + (kr.h - canvas.lineHeight(0.62f)) / 2f, kbTextCol, 0.62f)
                            rightEdge = kr.x - 3
                            kr
                        } else null

                        val nameX = rowRect.x + 8
                        val nameMaxW = (rightEdge - nameX - 2).coerceAtLeast(28)
                        val nameColor = if (enabled || rowHover) pal.textPrimary else pal.textSecondary
                        if (q.isNotEmpty() && feat.name.contains(q, ignoreCase = true)) {
                            UiDrawPrimitives.drawTextTruncatedHighlighted(
                                canvas,
                                feat.name,
                                q,
                                nameX.toFloat(),
                                rowRect.y + (rowRect.h - canvas.lineHeight(0.76f)) / 2f,
                                nameMaxW,
                                nameColor,
                                toggleAccent,
                                0.76f,
                                bold = enabled,
                            )
                        } else {
                            val clipName = UiTextUtils.truncate(feat.name, nameMaxW) { canvas.measureFontText(it, 0.76f, if (enabled) UiFontFamily.MEDIUM else UiFontFamily.REGULAR) }
                            canvas.drawFontText(
                                clipName,
                                nameX.toFloat(),
                                rowRect.y + (rowRect.h - canvas.lineHeight(0.76f)) / 2f,
                                nameColor,
                                0.76f,
                                shadow = false,
                                family = if (enabled) UiFontFamily.MEDIUM else UiFontFamily.REGULAR,
                            )
                        }

                        if (hitRect.h > 0) {
                            ctx.addClick(
                                hitRect,
                                UiClickLayer.PANELS,
                                onLeft = {
                                    controller.bringPanelToFront(st)
                                    if (feat.alwaysActive) controller.toggleFeatureExpanded(feat) else feat.toggle()
                                },
                                onRight = {
                                    controller.bringPanelToFront(st)
                                    if (hasSettings) controller.toggleFeatureExpanded(feat)
                                },
                                onMiddle = {
                                    controller.bringPanelToFront(st)
                                    if (feat.toggleKeybind != null && feat.setToggleKeybind != null) {
                                        controller.beginFeatureToggleKeybindCapture(feat)
                                    }
                                },
                            )
                            if (chevRect != null) {
                                val chHit = UiRect(chevRect.x, chevRect.y.coerceAtLeast(bodyTop), chevRect.w, (chevRect.bottom.coerceAtMost(scissorBottom) - chevRect.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                                if (chHit.h > 0) {
                                    ctx.addClick(chHit, UiClickLayer.PANELS, onLeft = {
                                        controller.bringPanelToFront(st)
                                        controller.toggleFeatureExpanded(feat)
                                    })
                                }
                            }
                            if (kbRect != null) {
                                val kHit = UiRect(kbRect.x, kbRect.y.coerceAtLeast(bodyTop), kbRect.w, (kbRect.bottom.coerceAtMost(scissorBottom) - kbRect.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                                if (kHit.h > 0) {
                                    ctx.addClick(kHit, UiClickLayer.PANELS, onLeft = {
                                        controller.beginFeatureToggleKeybindCapture(feat)
                                    })
                                }
                            }
                            if (rowHover && feat.description.isNotBlank()) {
                                ctx.requestTooltip(
                                    title = feat.name,
                                    subtitle = if (multiMod) feat.modName else null,
                                    bodyLines = listOf(feat.description),
                                    hint = null,
                                    avoidRect = rowRect,
                                )
                            }
                        }
                    }

                    curY += FEATURE_ROW_H

                    if (dropH > 0) {
                        val dropClipTop = max(bodyTop, curY)
                        val dropClipBot = min(scissorBottom, curY + dropH)
                        if (dropClipBot > dropClipTop) {
                            canvas.pushScissor(st.x + 1, dropClipTop, rowW, dropClipBot - dropClipTop)
                            try {
                                ClickGuiSettingRenderer.renderExpandedSettings(
                                    ctx = ctx,
                                    canvas = canvas,
                                    panelId = st.panelId,
                                    feature = feat,
                                    x = st.x + 1,
                                    startY = curY,
                                    width = rowW,
                                    clipTop = dropClipTop,
                                    clipBottom = dropClipBot,
                                    roundBottom = !showScrollbar && (curY + dropH >= scissorBottom - 2),
                                    hasFollowingRow = idx < vm.features.lastIndex,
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
                val trackH = (animatedBodyH - 6).coerceAtLeast(8)
                ClickGuiLayoutMath.drawThinScrollbar(
                    canvas = canvas,
                    x = st.x + st.width - 4,
                    topY = bodyTop + 3,
                    trackHeight = trackH,
                    visibleHeight = animatedBodyH,
                    totalHeight = totalContentH,
                    scrollOffset = st.scrollOffset,
                    maxScroll = st.maxScroll,
                )
            }
        }

        if (isDragging) {
            UiDrawPrimitives.strokeRoundedRect(
                canvas,
                panelRect.x.toFloat(),
                panelRect.y.toFloat(),
                panelRect.w.toFloat(),
                panelRect.h.toFloat(),
                radius,
                pal.accentBorder,
                1f,
            )
        }
    }
}
