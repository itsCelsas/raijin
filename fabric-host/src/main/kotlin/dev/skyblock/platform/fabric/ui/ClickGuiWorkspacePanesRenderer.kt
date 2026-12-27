package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.ClipboardPermission
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.sdk.LifecycleState
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Focused renderer for Raijin's four Workspace panes:
 * 1. **Modules Browser**: 32x32 module identity tiles, Verified/Sandboxed trust badges, scannable capability chips,
 *    canonical conflict badges (`Replaces ...`), and responsive wrapped tabs/actions down to `320x240`
 * 2. **Theme & Scale Studio**: Live interactive Preview Card + mini Stats HUD pill, 4 curated Material Presets,
 *    accent swatches + custom picker, tint/opacity sliders, Reduced Motion & HUD Font toggles, shared chip-wrap math
 * 3. **Global Keybinds**: Searchable table of every toggle & action bind with live conflict warnings & 1-click rebind/clear
 * 4. **Dev & Profiler**: Defaults to `All Active`, top Telemetry Summary Strip (live FPS, 64-frame sparkline,
 *    Raijin budget %, JVM heap MB), per-row mini-sparklines + inline toggles, responsive narrow columns
 */
internal object ClickGuiWorkspacePanesRenderer {

    private fun clipVertical(r: UiRect, top: Int, bottom: Int): UiRect {
        val y0 = r.y.coerceAtLeast(top)
        val y1 = r.bottom.coerceAtMost(bottom)
        return UiRect(r.x, y0, r.w, (y1 - y0).coerceAtLeast(0))
    }

    // =========================================================================
    // 1. MODULES BROWSER
    // =========================================================================

    fun renderModules(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pane = ctx.contentRect
        val pal = ctx.palette
        val controller = ctx.controller
        val modCtrl = ctx.modulesController
        val pad = if (pane.w < 320) 10 else 16
        val innerX = pane.x + pad
        val innerW = (pane.w - pad * 2).coerceAtLeast(120)
        val compact = pane.w < 340 || pane.h < 280

        var curY = pane.y + (if (compact) 8 else 14)
        canvas.drawFontText("Modules", innerX.toFloat(), curY.toFloat(), pal.textPrimary, if (compact) 1.05f else 1.24f, shadow = false, family = UiFontFamily.SEMIBOLD)
        val packsCount = modCtrl.totalInstalledCount()
        val libsCount = modCtrl.libraryModules().size
        curY += (if (compact) 18 else 22)

        // Responsive wrapped Tabs (`Packs`, `Registry`, `Libraries`, `Alpha`) — arithmetic matches header badge!
        val tabs = listOf(
            ModulesOverlayTab.INSTALLED to "Packs ($packsCount)",
            ModulesOverlayTab.REGISTRY to "Registry",
            ModulesOverlayTab.LIBRARIES to "Libraries ($libsCount)",
            ModulesOverlayTab.ALPHA to "Alpha",
        )
        val tabWidths = tabs.map { (_, lbl) ->
            (canvas.measureFontText(lbl, 0.78f, UiFontFamily.MEDIUM) + 18).coerceAtLeast(52)
        }
        val wrappedTabs = ClickGuiLayoutMath.layoutWrappedChips(innerX, curY, innerW, tabWidths, rowHeight = 20, gapX = 5, gapY = 5)
        for (wi in wrappedTabs.items) {
            val (tab, lbl) = tabs[wi.index]
            val active = modCtrl.activeTab == tab
            val hov = ctx.hoveredInLayer(wi.rect, UiClickLayer.MODULES_OVERLAY)
            if (active) {
                UiDrawPrimitives.drawAccessibleAccentButton(canvas, wi.rect, lbl, pal.accent, hov, radius = 5f, scale = 0.76f)
            } else {
                UiDrawPrimitives.drawActionButton(
                    canvas, wi.rect, lbl,
                    if (hov) pal.cardHoverBg else pal.inputBg,
                    if (hov) pal.borderStrong else pal.borderSubtle,
                    if (hov) pal.textPrimary else pal.textSecondary,
                    5f, 0.76f,
                )
            }
            ctx.addClick(wi.rect, UiClickLayer.MODULES_OVERLAY, onLeft = { modCtrl.selectTab(tab) })
        }
        curY += wrappedTabs.totalHeight + 8

        // Search / Paste Git URL bar
        val sRect = UiRect(innerX, curY, innerW, 22)
        val sHov = ctx.hoveredInLayer(sRect, UiClickLayer.MODULES_OVERLAY)
        UiDrawPrimitives.drawGlassSurface(
            canvas, sRect.x.toFloat(), sRect.y.toFloat(), sRect.w.toFloat(), sRect.h.toFloat(),
            5.5f, pal.inputBg, if (modCtrl.searchFocused) pal.accent else if (sHov) pal.borderStrong else pal.borderSubtle,
            sheenAlpha = 0x05, rimAlpha = 0x0E,
        )
        UiDrawPrimitives.drawIcon(canvas, UiIcon.SEARCH, sRect.x + 7f, sRect.y + 6f, 10f, if (modCtrl.searchFocused) pal.accent else pal.textMuted)
        ClickGuiLayoutMath.drawEditableText(
            canvas,
            UiRect(sRect.x + 19, sRect.y, (sRect.w - 26).coerceAtLeast(24), sRect.h),
            modCtrl.searchOrGitUrl,
            modCtrl.searchCaret.clamp(modCtrl.searchOrGitUrl),
            modCtrl.searchCaret.selectAll,
            modCtrl.searchFocused,
            if (sRect.w >= 220) "Filter modules or paste Git URL..." else "Filter modules...",
            pal,
            0.78f,
            padLeft = 2,
            padRight = 2,
        )
        ctx.addClick(sRect, UiClickLayer.MODULES_OVERLAY, onLeft = {
            modCtrl.searchFocused = true
            modCtrl.searchCaret.syncToEnd(modCtrl.searchOrGitUrl)
        })
        curY += 28

        val bodyTop = curY
        val bodyBottom = pane.bottom - 10
        val bodyH = (bodyBottom - bodyTop).coerceAtLeast(40)
        val bodyRect = UiRect(pane.x + 4, bodyTop, pane.w - 8, bodyH)
        val contentW = (innerW - 10).coerceAtLeast(100)
        val q = modCtrl.searchOrGitUrl.trim().lowercase()

        when (modCtrl.activeTab) {
            ModulesOverlayTab.INSTALLED -> renderInstalledModules(ctx, canvas, innerX, contentW, bodyTop, bodyBottom, bodyH, bodyRect, q)
            ModulesOverlayTab.REGISTRY -> renderBrowseReleases(ctx, canvas, innerX, contentW, bodyTop, bodyBottom, bodyH, bodyRect, q, alphaOnly = false)
            ModulesOverlayTab.LIBRARIES -> renderLibrariesTab(ctx, canvas, innerX, contentW, bodyTop, bodyBottom, bodyH, bodyRect)
            ModulesOverlayTab.ALPHA -> renderAlphaTab(ctx, canvas, innerX, contentW, bodyTop, bodyBottom, bodyH, bodyRect, q)
        }
    }

    private fun renderInstalledModules(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        innerX: Int,
        contentW: Int,
        bodyTop: Int,
        bodyBottom: Int,
        bodyH: Int,
        bodyRect: UiRect,
        q: String,
    ) {
        val pal = ctx.palette
        val modCtrl = ctx.modulesController
        val controller = ctx.controller
        val rows = modCtrl.installedRows()
        if (rows.isEmpty()) {
            val msg = if (q.isEmpty()) "No modules installed yet. Open Registry to install community modules." else "No installed modules match \"$q\"."
            val lines = UiTextUtils.wrapLines(msg, contentW - 16, { canvas.measureFontText(it, 0.82f, UiFontFamily.REGULAR) }, 3)
            lines.forEachIndexed { idx, l ->
                canvas.drawFontText(l, (innerX + 8).toFloat(), (bodyTop + 14 + idx * 14).toFloat(), pal.textMuted, 0.82f, shadow = false, family = UiFontFamily.REGULAR)
            }
            modCtrl.updateScrollBounds(0, bodyH)
            return
        }

        data class CapChip(val label: String, val dotColor: Int, val detail: String, val neutral: Boolean = false)
        fun capabilityChipsFor(row: InstalledModuleAccordionRow): List<CapChip> {
            val perms = row.record.manifest.permissions
            val chips = mutableListOf<CapChip>()
            if (perms.httpDomains.isNotEmpty() || perms.websocketDomains.isNotEmpty()) {
                val netParts = buildList {
                    if (perms.httpDomains.isNotEmpty()) add("HTTP: ${perms.httpDomains.joinToString(", ")}")
                    if (perms.websocketDomains.isNotEmpty()) add("WebSocket: ${perms.websocketDomains.joinToString(", ")}")
                }
                chips.add(CapChip("Network", 0xFF38BDF8.toInt(), netParts.joinToString(" · ")))
            }
            if (perms.chat.isNotEmpty()) {
                chips.add(CapChip("Chat", 0xFFF59E0B.toInt(), "Chat access: ${perms.chat.joinToString(", ")}"))
            }
            if (perms.clipboard.isNotEmpty()) {
                val cl = perms.clipboard.joinToString(" & ") { if (it == ClipboardPermission.READ) "Read" else "Write" }
                chips.add(CapChip("Clipboard", 0xFFF472B6.toInt(), "Clipboard: $cl"))
            }
            if (row.record.manifest.isLibraryModule) {
                chips.add(CapChip("Library", 0xFF818CF8.toInt(), "Shared library module used by other packs."))
            }
            if (chips.isEmpty()) {
                chips.add(CapChip("No special permissions", 0xFF3FB950.toInt(), "Runs isolated with no network, chat, or clipboard access.", neutral = true))
            }
            return chips
        }

        val narrowCard = contentW < 340
        val chipAreaW = (contentW - 42).coerceAtLeast(80)
        fun wrappedChipsFor(row: InstalledModuleAccordionRow): Pair<List<CapChip>, ClickGuiLayoutMath.WrappedResult> {
            val chips = capabilityChipsFor(row)
            val widths = chips.map { chip ->
                if (chip.neutral) {
                    (canvas.measureFontText(chip.label, 0.74f, UiFontFamily.REGULAR) + 16).coerceAtLeast(60)
                } else {
                    (canvas.measureFontText(chip.label, 0.74f, UiFontFamily.MEDIUM) + 18).coerceAtLeast(44)
                }
            }
            val layout = ClickGuiLayoutMath.layoutWrappedChips(0, 0, chipAreaW, widths, rowHeight = 16, gapX = 5, gapY = 4)
            return chips to layout
        }

        fun cardHeightFor(row: InstalledModuleAccordionRow): Int {
            val (_, chipLayout) = wrappedChipsFor(row)
            val chipTop = if (narrowCard) 70 else 46
            val base = chipTop + chipLayout.totalHeight + 10
            if (!row.expanded) return base
            val cols = if (contentW >= 360) 2 else 1
            val tileRows = ((row.tiles.size + cols - 1) / cols).coerceAtLeast(1)
            return base + 8 + tileRows * 30
        }

        val totalH = rows.sumOf { cardHeightFor(it) + 8 } + 6
        modCtrl.updateScrollBounds(totalH, bodyH)
        ctx.addScroll(bodyRect, UiClickLayer.MODULES_OVERLAY) { delta -> modCtrl.scroll(delta) }

        canvas.pushScissor(bodyRect.x, bodyRect.y, bodyRect.w, bodyRect.h)
        try {
            var y = bodyTop - modCtrl.scrollOffset
            for (row in rows) {
                val rec = row.record
                val moduleId = rec.manifest.id
                val displayName = rec.manifest.name
                val ch = cardHeightFor(row)
                val cRect = UiRect(innerX, y, contentW, ch)
                if (cRect.bottom > bodyTop && cRect.y < bodyBottom) {
                    val expanded = row.expanded
                    UiDrawPrimitives.drawGlassSurface(
                        canvas, cRect.x.toFloat(), cRect.y.toFloat(), cRect.w.toFloat(), cRect.h.toFloat(),
                        8f, pal.cardBg, if (expanded) pal.accentBorder else pal.borderSubtle,
                        sheenAlpha = 0x0C, rimAlpha = 0x18,
                    )

                    // 32x32 Module Identity Monogram Tile
                    val tileRect = UiRect(cRect.x + 10, cRect.y + 10, 32, 32)
                    val tileHue = ((moduleId.hashCode() and 0x7FFFFFFF) % 360).toFloat()
                    val tileBg = ColorMath.hsvaToArgb(tileHue, 0.52f, 0.32f, 255)
                    val tileAccent = ColorMath.hsvaToArgb(tileHue, 0.68f, 0.90f, 255)
                    UiDrawPrimitives.drawGlassSurface(canvas, tileRect.x.toFloat(), tileRect.y.toFloat(), 32f, 32f, 7f, tileBg, UiDrawPrimitives.multiplyAlpha(tileAccent, 0.55), sheenAlpha = 0x14, rimAlpha = 0x22)
                    val initials = displayName.split(' ', '-', '_').filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "M" }
                    val iw = canvas.measureFontText(initials, 0.96f, UiFontFamily.BOLD)
                    canvas.drawFontText(initials, tileRect.x + (32 - iw) / 2f, tileRect.y + (32 - canvas.lineHeight(0.96f)) / 2f, tileAccent, 0.96f, shadow = false, family = UiFontFamily.BOLD)

                    val metaX = tileRect.right + 10
                    val trustIcon = when (rec.channel) {
                        ModuleChannel.STANDARD_VERIFIED -> UiIcon.SHIELD_CHECK
                        ModuleChannel.ALPHA_MIXIN -> UiIcon.WARNING
                        ModuleChannel.LOCAL_DEV -> UiIcon.LOCK
                    }
                    val trustLabel = when (rec.channel) {
                        ModuleChannel.STANDARD_VERIFIED -> "Verified"
                        ModuleChannel.ALPHA_MIXIN -> "Alpha"
                        ModuleChannel.LOCAL_DEV -> "Sandboxed"
                    }
                    val trustCol = when (rec.channel) {
                        ModuleChannel.STANDARD_VERIFIED -> 0xFF3FB950.toInt()
                        ModuleChannel.ALPHA_MIXIN -> 0xFFF85149.toInt()
                        ModuleChannel.LOCAL_DEV -> pal.accent
                    }

                    // Action Buttons (top-right when wide, wrapped below identity on narrow <340px!)
                    val btns = mutableListOf<Pair<Int, (UiRect) -> Unit>>()
                    if (row.totalCount > 0) {
                        btns.add(64 to { r ->
                            val hit = clipVertical(r, bodyTop, bodyBottom)
                            val h = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.MODULES_OVERLAY)
                            UiDrawPrimitives.drawActionButton(canvas, r, "Configure", if (h) pal.cardHoverBg else pal.inputBg, if (h) pal.accentBorder else pal.borderSubtle, pal.textPrimary, 4.5f, 0.74f)
                            if (hit.h > 0) ctx.addClick(hit, UiClickLayer.MODULES_OVERLAY, onLeft = { controller.focusModuleFeatures(moduleId) })
                        })
                    }
                    if (rec.archivePath != null) {
                        btns.add(54 to { r ->
                            val hit = clipVertical(r, bodyTop, bodyBottom)
                            val h = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.MODULES_OVERLAY)
                            UiDrawPrimitives.drawActionButton(canvas, r, "Reload", if (h) pal.cardHoverBg else pal.inputBg, if (h) pal.accentBorder else pal.borderSubtle, pal.textSecondary, 4.5f, 0.74f)
                            if (hit.h > 0) ctx.addClick(hit, UiClickLayer.MODULES_OVERLAY, onLeft = {
                                val ok = modCtrl.reloadModule(moduleId)
                                controller.showToast(modCtrl.lastStatusMessage ?: if (ok) "Reloaded $displayName" else "Reload failed")
                            })
                        })
                    }
                    if (!modCtrl.isBuiltInModule(moduleId)) {
                        val armed = modCtrl.isConfirmUninstallArmed(moduleId)
                        btns.add((if (armed) 62 else 54) to { r ->
                            val hit = clipVertical(r, bodyTop, bodyBottom)
                            val h = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.MODULES_OVERLAY)
                            UiDrawPrimitives.drawActionButton(
                                canvas, r, if (armed) "Confirm?" else "Remove",
                                if (armed) 0xFF991B1B.toInt() else if (h) pal.cardHoverBg else pal.inputBg,
                                if (armed) 0xFFF85149.toInt() else pal.borderSubtle,
                                if (armed) 0xFFFFFFFF.toInt() else 0xFFF85149.toInt(),
                                4.5f, 0.74f, bold = armed,
                            )
                            if (hit.h > 0) ctx.addClick(hit, UiClickLayer.MODULES_OVERLAY, onLeft = {
                                if (modCtrl.isConfirmUninstallArmed(moduleId)) {
                                    modCtrl.uninstallModule(moduleId)
                                    controller.showToast("Removed $displayName")
                                } else {
                                    modCtrl.armConfirmUninstall(moduleId)
                                }
                            })
                        })
                    }

                    val btnClusterW = btns.sumOf { it.first } + max(0, btns.size - 1) * 4
                    val titleAvailW = if (narrowCard) (cRect.right - metaX - 10) else (cRect.right - metaX - btnClusterW - 18)
                    val nameClip = UiTextUtils.truncate(displayName, titleAvailW.coerceAtLeast(48)) { canvas.measureFontText(it, 0.94f, UiFontFamily.SEMIBOLD) }
                    canvas.drawFontText(nameClip, metaX.toFloat(), (cRect.y + 10).toFloat(), pal.textPrimary, 0.94f, shadow = false, family = UiFontFamily.SEMIBOLD)

                    val subY = cRect.y + 25
                    UiDrawPrimitives.drawIcon(canvas, trustIcon, metaX.toFloat(), subY + 0.5f, 9.5f, trustCol)
                    val metaStr = "$trustLabel · v${rec.manifest.version}"
                    val metaClip = UiTextUtils.truncate(metaStr, (cRect.right - metaX - 24).coerceAtLeast(48)) { canvas.measureFontText(it, 0.76f, UiFontFamily.MONO) }
                    UiDrawPrimitives.drawMonoText(canvas, metaClip, (metaX + 13).toFloat(), subY.toFloat(), pal.textSecondary, 0.76f)

                    if (!narrowCard) {
                        var bx = cRect.right - 10 - btnClusterW
                        for ((bw, drawFn) in btns) {
                            drawFn(UiRect(bx, cRect.y + 10, bw, 18))
                            bx += bw + 4
                        }
                    } else {
                        val wrapBtns = ClickGuiLayoutMath.layoutWrappedChips(cRect.x + 10, cRect.y + 46, cRect.w - 20, btns.map { it.first }, 18, 4, 4)
                        for (wi in wrapBtns.items) btns[wi.index].second(wi.rect)
                    }

                    // Calm understated permission pills (hover reveals exact domains/scopes)
                    val chipRowY = if (narrowCard) cRect.y + 70 else cRect.y + 46
                    val (chips, chipLayout) = wrappedChipsFor(row)
                    for (wi in chipLayout.items) {
                        val chip = chips[wi.index]
                        val cr = UiRect(cRect.x + 10 + wi.rect.x, chipRowY + wi.rect.y, wi.rect.w, wi.rect.h)
                        val crVis = clipVertical(cr, bodyTop, bodyBottom)
                        if (crVis.h <= 0) continue
                        if (chip.neutral) {
                            UiDrawPrimitives.drawIcon(canvas, UiIcon.SHIELD_CHECK, cr.x + 1f, cr.y + 3f, 9.5f, 0xCC3FB950.toInt())
                            canvas.drawFontText(chip.label, cr.x + 14f, cr.y + 3f, pal.textMuted, 0.74f, shadow = false, family = UiFontFamily.REGULAR)
                        } else {
                            UiDrawPrimitives.fillRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 4f, 0x16FFFFFF)
                            UiDrawPrimitives.strokeRoundedRect(canvas, cr.x.toFloat(), cr.y.toFloat(), cr.w.toFloat(), cr.h.toFloat(), 4f, 0x26FFFFFF)
                            UiDrawPrimitives.fillCircle(canvas, cr.x + 7f, cr.y + cr.h / 2f, 2.2f, chip.dotColor)
                            canvas.drawFontText(chip.label, cr.x + 13f, cr.y + 3.2f, pal.textSecondary, 0.74f, shadow = false, family = UiFontFamily.MEDIUM)
                        }
                        if (ctx.hoveredInLayer(crVis, UiClickLayer.MODULES_OVERLAY)) {
                            ctx.requestTooltip(chip.label, displayName, listOf(chip.detail), null, cr)
                        }
                    }

                    if (row.totalCount > 0) {
                        val expRect = UiRect(cRect.right - 24, chipRowY - 1, 18, 17)
                        val expHit = clipVertical(expRect, bodyTop, bodyBottom)
                        val expHov = expHit.h > 0 && ctx.hoveredInLayer(expHit, UiClickLayer.MODULES_OVERLAY)
                        UiDrawPrimitives.fillRoundedRect(canvas, expRect.x.toFloat(), expRect.y.toFloat(), expRect.w.toFloat(), expRect.h.toFloat(), 4f, if (expHov) pal.cardHoverBg else pal.inputBg)
                        UiDrawPrimitives.strokeRoundedRect(canvas, expRect.x.toFloat(), expRect.y.toFloat(), expRect.w.toFloat(), expRect.h.toFloat(), 4f, if (expHov) pal.accentBorder else pal.borderSubtle)
                        UiDrawPrimitives.drawIcon(canvas, if (expanded) UiIcon.CHEVRON_DOWN else UiIcon.CHEVRON_RIGHT, expRect.x + 4f, expRect.y + 3.5f, 10f, if (expHov) pal.textPrimary else pal.textSecondary)
                        if (expHit.h > 0) ctx.addClick(expHit, UiClickLayer.MODULES_OVERLAY, onLeft = { modCtrl.toggleAccordion(moduleId) })
                    }

                    // Expanded Feature Accordion with `conflictProviderName` (`Replaces ...`) badges!
                    if (expanded) {
                        val tiles = row.tiles
                        val cols = if (contentW >= 360) 2 else 1
                        val tw = (contentW - 20 - (if (cols == 2) 6 else 0)) / cols
                        val startY = chipRowY + chipLayout.totalHeight + 10
                        for ((ti, tile) in tiles.withIndex()) {
                            val tx = cRect.x + 10 + (ti % cols) * (tw + 6)
                            val ty = startY + (ti / cols) * 30
                            val tr = UiRect(tx, ty, tw, 24)
                            if (tr.bottom <= bodyTop || tr.y >= bodyBottom) continue
                            val tHov = ctx.hoveredInLayer(tr, UiClickLayer.MODULES_OVERLAY)
                            UiDrawPrimitives.fillRoundedRect(canvas, tr.x.toFloat(), tr.y.toFloat(), tr.w.toFloat(), tr.h.toFloat(), 5f, if (tHov) pal.cardHoverBg else pal.inputBg)
                            val hasConflict = tile.conflictProviderName != null
                            val nameMax = (tr.w - (if (hasConflict) 104 else 42)).coerceAtLeast(36)
                            val tClip = UiTextUtils.truncate(controller.cleanDisplayName(tile.displayName), nameMax) { canvas.measureFontText(it, 0.78f, UiFontFamily.MEDIUM) }
                            canvas.drawFontText(tClip, (tr.x + 7).toFloat(), (tr.y + 7).toFloat(), pal.textPrimary, 0.78f, shadow = false, family = UiFontFamily.MEDIUM)
                            if (hasConflict) {
                                val badgeTxt = "Replaces ${tile.conflictProviderName}"
                                val bw = (canvas.measureFontText(badgeTxt, 0.68f, UiFontFamily.MONO) + 8).coerceAtMost(74)
                                val br = UiRect(tr.right - 34 - bw, tr.y + 5, bw, 14)
                                UiDrawPrimitives.fillRoundedRect(canvas, br.x.toFloat(), br.y.toFloat(), br.w.toFloat(), br.h.toFloat(), 3.5f, 0x33F59E0B)
                                UiDrawPrimitives.drawMonoText(canvas, badgeTxt, br.x + 4f, br.y + 3f, 0xFFF59E0B.toInt(), 0.68f, bw - 6)
                                if (tHov) {
                                    ctx.requestTooltip(tile.displayName, "Canonical Slot Swap", listOf("Enabling this feature will replace ${tile.conflictProviderName}."), null, tr)
                                }
                            }
                            UiDrawPrimitives.drawToggleSwitch(
                                canvas, (tr.right - 30).toFloat(), (tr.y + 5).toFloat(), 24f, 13f, tile.enabled, pal.accent, tHov,
                                animKey = "modtile:$moduleId:${tile.featureId}",
                            )
                            val trHit = clipVertical(tr, bodyTop, bodyBottom)
                            if (trHit.h > 0) ctx.addClick(trHit, UiClickLayer.MODULES_OVERLAY, onLeft = {
                                modCtrl.toggleFeatureInPack(moduleId, tile.featureId)
                                if (hasConflict && !tile.enabled) {
                                    controller.showToast("Swapped provider from ${tile.conflictProviderName}", 0xFFF59E0B.toInt())
                                }
                            })
                        }
                    }
                }
                y += ch + 8
            }
        } finally {
            canvas.popScissor()
        }

        if (modCtrl.maxScroll > 0) {
            UiDrawPrimitives.drawScrollbar(canvas, bodyRect.right - 6, bodyTop + 2, bodyH - 4, modCtrl.scrollOffset, modCtrl.maxScroll, totalH, pal.accent)
        }
    }

    private fun renderBrowseReleases(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        innerX: Int,
        contentW: Int,
        bodyTop: Int,
        bodyBottom: Int,
        bodyH: Int,
        bodyRect: UiRect,
        q: String,
        alphaOnly: Boolean,
    ) {
        val pal = ctx.palette
        val modCtrl = ctx.modulesController
        val list = if (alphaOnly) modCtrl.alphaResults() else modCtrl.registryResults()
        if (list.isEmpty()) {
            val msg = if (alphaOnly) "No Alpha Mixin releases match your filter." else "No verified registry modules match your filter."
            val lines = UiTextUtils.wrapLines(msg, contentW - 16, { canvas.measureFontText(it, 0.82f, UiFontFamily.REGULAR) }, 3)
            lines.forEachIndexed { idx, l ->
                canvas.drawFontText(l, (innerX + 8).toFloat(), (bodyTop + 12 + idx * 14).toFloat(), pal.textMuted, 0.82f, shadow = false, family = UiFontFamily.REGULAR)
            }
            modCtrl.updateScrollBounds(0, bodyH)
            return
        }
        val cardH = 54
        val totalH = list.size * (cardH + 8)
        modCtrl.updateScrollBounds(totalH, bodyH)
        ctx.addScroll(bodyRect, UiClickLayer.MODULES_OVERLAY) { delta -> modCtrl.scroll(delta) }
        canvas.pushScissor(bodyRect.x, bodyRect.y, bodyRect.w, bodyRect.h)
        try {
            var y = bodyTop - modCtrl.scrollOffset
            for (rel in list) {
                val r = UiRect(innerX, y, contentW, cardH)
                if (r.bottom > bodyTop && r.y < bodyBottom) {
                    val installed = ctx.controller.runtime.getModule(rel.manifest.id) != null
                    UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 7f, pal.cardBg, pal.borderSubtle, sheenAlpha = 0x0A, rimAlpha = 0x16)
                    val btnW = 64
                    val btnR = UiRect(r.right - btnW - 10, r.y + 17, btnW, 20)
                    val btnHit = clipVertical(btnR, bodyTop, bodyBottom)
                    val bHov = btnHit.h > 0 && ctx.hoveredInLayer(btnHit, UiClickLayer.MODULES_OVERLAY)
                    if (installed) {
                        UiDrawPrimitives.drawActionButton(canvas, btnR, "Installed", pal.inputBg, pal.borderSubtle, 0xFF3FB950.toInt(), 5f, 0.76f, icon = UiIcon.CHECK)
                    } else {
                        UiDrawPrimitives.drawAccessibleAccentButton(canvas, btnR, "Install", pal.accent, bHov, 5f, 0.76f)
                        if (btnHit.h > 0) ctx.addClick(btnHit, UiClickLayer.MODULES_OVERLAY, onLeft = { ctx.modalController.openInstallPrompt(rel) })
                    }
                    val maxW = (btnR.x - r.x - 20).coerceAtLeast(48)
                    val tClip = UiTextUtils.truncate(rel.manifest.name, maxW) { canvas.measureFontText(it, 0.92f, UiFontFamily.SEMIBOLD) }
                    canvas.drawFontText(tClip, (r.x + 12).toFloat(), (r.y + 10).toFloat(), pal.textPrimary, 0.92f, shadow = false, family = UiFontFamily.SEMIBOLD)
                    val sub = "v${rel.manifest.version} · ${rel.manifest.features.size} features · ${rel.manifest.license}"
                    UiDrawPrimitives.drawMonoText(canvas, sub, (r.x + 12).toFloat(), (r.y + 28).toFloat(), pal.textSecondary, 0.74f, maxW)
                }
                y += cardH + 8
            }
        } finally {
            canvas.popScissor()
        }
        if (modCtrl.maxScroll > 0) {
            UiDrawPrimitives.drawScrollbar(canvas, bodyRect.right - 6, bodyTop + 2, bodyH - 4, modCtrl.scrollOffset, modCtrl.maxScroll, totalH, pal.accent)
        }
    }

    private fun renderLibrariesTab(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        innerX: Int,
        contentW: Int,
        bodyTop: Int,
        bodyBottom: Int,
        bodyH: Int,
        bodyRect: UiRect,
    ) {
        val pal = ctx.palette
        val modCtrl = ctx.modulesController
        val libs = modCtrl.libraryModules()
        if (libs.isEmpty()) {
            UiDrawPrimitives.drawIcon(canvas, UiIcon.PACKAGES, (innerX + 8).toFloat(), (bodyTop + 12).toFloat(), 14f, pal.textMuted)
            canvas.drawFontText("No shared library modules installed.", (innerX + 28).toFloat(), (bodyTop + 14).toFloat(), pal.textMuted, 0.86f, shadow = false, family = UiFontFamily.MEDIUM)
            modCtrl.updateScrollBounds(0, bodyH)
            return
        }
        val rowH = 48
        val totalH = libs.size * (rowH + 6)
        modCtrl.updateScrollBounds(totalH, bodyH)
        ctx.addScroll(bodyRect, UiClickLayer.MODULES_OVERLAY) { delta -> modCtrl.scroll(delta) }
        canvas.pushScissor(bodyRect.x, bodyRect.y, bodyRect.w, bodyRect.h)
        try {
            var y = bodyTop - modCtrl.scrollOffset
            for (lib in libs) {
                val r = UiRect(innerX, y, contentW, rowH)
                if (r.bottom > bodyTop && r.y < bodyBottom) {
                    UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 7f, pal.cardBg, pal.borderSubtle)
                    val deps = modCtrl.dependentCount(lib.manifest.id)
                    val titleClip = UiTextUtils.truncate(lib.manifest.name, contentW - 24) { canvas.measureFontText(it, 0.90f, UiFontFamily.SEMIBOLD) }
                    canvas.drawFontText(titleClip, (r.x + 12).toFloat(), (r.y + 10).toFloat(), pal.textPrimary, 0.90f, shadow = false, family = UiFontFamily.SEMIBOLD)
                    UiDrawPrimitives.drawMonoText(canvas, "v${lib.manifest.version} · $deps dependent${if (deps == 1) "" else "s"}", (r.x + 12).toFloat(), (r.y + 27).toFloat(), pal.accent, 0.76f, contentW - 24)
                }
                y += rowH + 6
            }
        } finally {
            canvas.popScissor()
        }
        if (modCtrl.maxScroll > 0) {
            UiDrawPrimitives.drawScrollbar(canvas, bodyRect.right - 6, bodyTop + 2, bodyH - 4, modCtrl.scrollOffset, modCtrl.maxScroll, totalH, pal.accent)
        }
    }

    private fun renderAlphaTab(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        innerX: Int,
        contentW: Int,
        bodyTop: Int,
        bodyBottom: Int,
        bodyH: Int,
        bodyRect: UiRect,
        q: String,
    ) {
        val pal = ctx.palette
        val runtime = ctx.controller.runtime
        val enBtnW = 86
        val textMaxW = (contentW - enBtnW - 30).coerceAtLeast(64)
        val subLines = UiTextUtils.wrapLines(
            "Alpha Mixin modules bypass the bytecode sandbox and are pinned to MC ${ctx.runningMcVersion}.",
            textMaxW,
            { canvas.measureFontText(it, 0.76f, UiFontFamily.REGULAR) },
            maxLines = 3,
        )
        val bannerH = (28 + subLines.size * 12).coerceAtLeast(48)
        val banner = UiRect(innerX, bodyTop, contentW, bannerH)
        UiDrawPrimitives.drawGlassSurface(canvas, banner.x.toFloat(), banner.y.toFloat(), banner.w.toFloat(), banner.h.toFloat(), 7f, 0x33F59E0B, 0x99F59E0B.toInt())
        UiDrawPrimitives.drawIcon(canvas, UiIcon.WARNING, banner.x + 10f, banner.y + 10f, 11f, 0xFFF59E0B.toInt())
        canvas.drawFontText("Unsafe Alpha Channel", (banner.x + 26).toFloat(), (banner.y + 10).toFloat(), 0xFFFDE68A.toInt(), 0.86f, shadow = false, family = UiFontFamily.SEMIBOLD)
        for ((i, line) in subLines.withIndex()) {
            canvas.drawFontText(line, (banner.x + 10).toFloat(), (banner.y + 24 + i * 12).toFloat(), pal.textSecondary, 0.76f, shadow = false, family = UiFontFamily.REGULAR)
        }
        val enBtn = UiRect(banner.right - enBtnW - 8, banner.y + (bannerH - 20) / 2, enBtnW, 20)
        val eHov = ctx.hoveredInLayer(enBtn, UiClickLayer.MODULES_OVERLAY)
        if (runtime.unsafeAlphaEnabled) {
            UiDrawPrimitives.drawActionButton(canvas, enBtn, "Disable Alpha", pal.inputBg, 0xFFF85149.toInt(), 0xFFF85149.toInt(), 5f, 0.74f)
        } else {
            UiDrawPrimitives.drawAccessibleAccentButton(canvas, enBtn, "Enable Alpha", 0xFFF59E0B.toInt(), eHov, 5f, 0.74f)
        }
        ctx.addClick(enBtn, UiClickLayer.MODULES_OVERLAY, onLeft = {
            runtime.unsafeAlphaEnabled = !runtime.unsafeAlphaEnabled
            ctx.controller.showToast(if (runtime.unsafeAlphaEnabled) "Alpha Mixin channel enabled" else "Alpha Mixin channel disabled", 0xFFF59E0B.toInt())
        })

        val subTop = banner.bottom + 10
        if (!runtime.unsafeAlphaEnabled) {
            val emptyLines = UiTextUtils.wrapLines(
                "Alpha channel is locked by default. Enable Alpha above to inspect or install experimental Mixin builds.",
                contentW - 16,
                { canvas.measureFontText(it, 0.80f, UiFontFamily.REGULAR) },
                maxLines = 4,
            )
            emptyLines.forEachIndexed { i, l ->
                canvas.drawFontText(l, (innerX + 8).toFloat(), (subTop + i * 13).toFloat(), pal.textMuted, 0.80f, shadow = false, family = UiFontFamily.REGULAR)
            }
            ctx.modulesController.updateScrollBounds(0, bodyH)
            return
        }
        renderBrowseReleases(ctx, canvas, innerX, contentW, subTop, bodyBottom, (bodyBottom - subTop).coerceAtLeast(32), UiRect(bodyRect.x, subTop, bodyRect.w, (bodyBottom - subTop).coerceAtLeast(32)), q, alphaOnly = true)
    }

    // =========================================================================
    // 2. THEME & SCALE STUDIO (Live Preview + 4 Material Presets + Shared Wrap)
    // =========================================================================

    fun renderThemeStudio(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pane = ctx.contentRect
        val pal = ctx.palette
        val controller = ctx.controller
        val pad = if (pane.w < 320) 10 else 16
        val innerX = pane.x + pad
        val innerW = (pane.w - pad * 2).coerceAtLeast(120)
        val compact = pane.w < 340 || pane.h < 280

        val headerY = pane.y + (if (compact) 8 else 14)
        canvas.drawFontText("Theme & Scale Studio", innerX.toFloat(), headerY.toFloat(), pal.textPrimary, if (compact) 1.05f else 1.24f, shadow = false, family = UiFontFamily.SEMIBOLD)
        val bodyTop = headerY + (if (compact) 20 else 26)
        val bodyBottom = pane.bottom - 10
        val bodyH = (bodyBottom - bodyTop).coerceAtLeast(40)
        val bodyViewport = UiRect(pane.x + 4, bodyTop, pane.w - 8, bodyH)
        val contentW = (innerW - 10).coerceAtLeast(100)

        // Pre-compute exact chip wrap heights using ClickGuiLayoutMath so cards NEVER overflow!
        val presetCols = if (contentW >= 460) 4 else if (contentW >= 240) 2 else 1
        val presetRows = (ThemeMaterialPreset.entries.size + presetCols - 1) / presetCols
        val presetCardH = 26 + presetRows * 42 + (presetRows - 1) * 6 + 10

        val accentSwatchWidths = ColorPickerPopoverState.PRESET_SWATCHES.map { 22 } + listOf(66)
        val accentWrap = ClickGuiLayoutMath.layoutWrappedChips(innerX + 12, 0, contentW - 24, accentSwatchWidths, rowHeight = 22, gapX = 6, gapY = 6)
        val accentCardH = 28 + accentWrap.totalHeight + 12

        val scaleLabels = listOf("Auto") + ClickGuiController.SCALE_PRESETS.map { "${it}x" }
        val scaleWidths = scaleLabels.map { lbl -> (canvas.measureFontText(lbl, 0.78f, UiFontFamily.MONO) + 18).coerceAtLeast(46) }
        val scaleWrap = ClickGuiLayoutMath.layoutWrappedChips(innerX + 12, 0, contentW - 24, scaleWidths, rowHeight = 22, gapX = 6, gapY = 6)
        val scaleCardH = 28 + scaleWrap.totalHeight + 12

        val slidersCardH = 82
        val hudCardH = 112
        val togglesCardH = 68
        val totalH = presetCardH + 8 + accentCardH + 8 + slidersCardH + 8 + scaleCardH + 8 + hudCardH + 8 + togglesCardH + 8

        controller.themeMaxScroll = (totalH - bodyH).coerceAtLeast(0)
        controller.themeScrollOffset = controller.themeScrollOffset.coerceIn(0, controller.themeMaxScroll)
        ctx.addScroll(bodyViewport, UiClickLayer.COLUMNS) { delta -> controller.scrollTheme(delta) }

        canvas.pushScissor(pane.x + 4, bodyTop, pane.w - 8, bodyH)
        try {
            var y = bodyTop - controller.themeScrollOffset

            // A. Curated Material Presets (`Obsidian Glass`, `Midnight Frost`, `Carbon OLED`, `Slate Studio`)
            val pCard = UiRect(innerX, y, contentW, presetCardH)
            if (pCard.bottom > bodyTop && pCard.y < bodyBottom) {
                UiDrawPrimitives.drawGlassSurface(canvas, pCard.x.toFloat(), pCard.y.toFloat(), pCard.w.toFloat(), pCard.h.toFloat(), 8f, pal.cardBg, pal.borderSubtle)
                canvas.drawFontText("Material Presets", (pCard.x + 12).toFloat(), (pCard.y + 9).toFloat(), pal.textPrimary, 0.88f, shadow = false, family = UiFontFamily.SEMIBOLD)
                val cellW = (contentW - 24 - (presetCols - 1) * 6) / presetCols
                for ((pi, preset) in ThemeMaterialPreset.entries.withIndex()) {
                    val pr = UiRect(pCard.x + 12 + (pi % presetCols) * (cellW + 6), pCard.y + 26 + (pi / presetCols) * 48, cellW, 40)
                    val hit = clipVertical(pr, bodyTop, bodyBottom)
                    val active = controller.activeThemePresetId == preset.id
                    val hov = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.COLUMNS)
                    val pCol = (0xFF000000.toInt()) or preset.accentRgb
                    UiDrawPrimitives.drawGlassSurface(
                        canvas, pr.x.toFloat(), pr.y.toFloat(), pr.w.toFloat(), pr.h.toFloat(),
                        6f, if (active) pal.cardEnabledBg else if (hov) pal.cardHoverBg else pal.inputBg,
                        if (active) pCol else pal.borderSubtle,
                    )
                    UiDrawPrimitives.fillCircle(canvas, (pr.x + 11).toFloat(), (pr.y + 14).toFloat(), 4.5f, pCol)
                    val lblClip = UiTextUtils.truncate(preset.label, pr.w - 26) { canvas.measureFontText(it, 0.80f, UiFontFamily.SEMIBOLD) }
                    canvas.drawFontText(lblClip, (pr.x + 20).toFloat(), (pr.y + 9).toFloat(), pal.textPrimary, 0.80f, shadow = false, family = UiFontFamily.SEMIBOLD)
                    val subClip = UiTextUtils.truncate(preset.subtitle, pr.w - 16) { canvas.measureFontText(it, 0.72f, UiFontFamily.REGULAR) }
                    canvas.drawFontText(subClip, (pr.x + 8).toFloat(), (pr.y + 23).toFloat(), pal.textMuted, 0.72f, shadow = false, family = UiFontFamily.REGULAR)
                    if (hit.h > 0) ctx.addClick(hit, UiClickLayer.COLUMNS, onLeft = { controller.applyThemePreset(preset) })
                }
            }
            y += presetCardH + 8

            // C. Accent Color Swatches + Custom HSV Picker
            val aCard = UiRect(innerX, y, contentW, accentCardH)
            if (aCard.bottom > bodyTop && aCard.y < bodyBottom) {
                UiDrawPrimitives.drawGlassSurface(canvas, aCard.x.toFloat(), aCard.y.toFloat(), aCard.w.toFloat(), aCard.h.toFloat(), 8f, pal.cardBg, pal.borderSubtle)
                canvas.drawFontText("Accent Color", (aCard.x + 12).toFloat(), (aCard.y + 9).toFloat(), pal.textPrimary, 0.88f, shadow = false, family = UiFontFamily.SEMIBOLD)
                val curHex = ColorMath.formatHex(pal.accent, false)
                UiDrawPrimitives.drawMonoText(canvas, curHex, (aCard.right - canvas.measureFontText(curHex, 0.78f, UiFontFamily.MONO) - 12).toFloat(), (aCard.y + 10).toFloat(), pal.accent, 0.78f)

                val placed = ClickGuiLayoutMath.layoutWrappedChips(aCard.x + 12, aCard.y + 28, contentW - 24, accentSwatchWidths, rowHeight = 22, gapX = 6, gapY = 6)
                for (wi in placed.items) {
                    val r = wi.rect
                    val hit = UiRect(r.x, r.y.coerceAtLeast(bodyTop), r.w, (r.bottom.coerceAtMost(bodyBottom) - r.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                    if (wi.index < ColorPickerPopoverState.PRESET_SWATCHES.size) {
                        val rgb = ColorPickerPopoverState.PRESET_SWATCHES[wi.index]
                        val col = (0xFF000000.toInt()) or rgb
                        val sel = (controller.runtime.currentConfig().accentRgb and 0x00FFFFFF) == (rgb and 0x00FFFFFF)
                        UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 5f, col)
                        if (sel) {
                            UiDrawPrimitives.strokeRoundedRect(canvas, (r.x - 1).toFloat(), (r.y - 1).toFloat(), (r.w + 2).toFloat(), (r.h + 2).toFloat(), 6f, 0xFFFFFFFF.toInt())
                            UiDrawPrimitives.drawIcon(canvas, UiIcon.CHECK, r.x + 5.5f, r.y + 5.5f, 11f, ColorMath.accessibleInkOn(col))
                        }
                        if (hit.h > 0) ctx.addClick(hit, UiClickLayer.COLUMNS, onLeft = { controller.selectAccentColor(rgb) })
                    } else {
                        val hov = ctx.hoveredInLayer(r, UiClickLayer.COLUMNS)
                        UiDrawPrimitives.drawActionButton(canvas, r, "Custom", if (hov) pal.cardHoverBg else pal.inputBg, if (hov) pal.accentBorder else pal.borderSubtle, pal.textPrimary, 5f, 0.76f, icon = UiIcon.PALETTE)
                        if (hit.h > 0) ctx.addClick(hit, UiClickLayer.COLUMNS, onLeft = { controller.openThemeAccentPicker(r.x, r.bottom + 4) })
                    }
                }
            }
            y += accentCardH + 8

            // D. Surface Tint & Frosted Glass Opacity Sliders
            val sCard = UiRect(innerX, y, contentW, slidersCardH)
            if (sCard.bottom > bodyTop && sCard.y < bodyBottom) {
                UiDrawPrimitives.drawGlassSurface(canvas, sCard.x.toFloat(), sCard.y.toFloat(), sCard.w.toFloat(), sCard.h.toFloat(), 8f, pal.cardBg, pal.borderSubtle)
                val cfg = controller.runtime.currentConfig()
                renderThemeSliderRow(ctx, canvas, UiRect(sCard.x + 12, sCard.y + 12, contentW - 24, 24), "Surface Tint", cfg.surfaceTintIntensity, bodyTop, bodyBottom) { tx, tw, mx ->
                    controller.beginThemeSurfaceSliderDrag(tx, tw, mx)
                }
                val opNorm = ((cfg.panelOpacity - 0.55) / 0.45).coerceIn(0.0, 1.0)
                renderThemeSliderRow(ctx, canvas, UiRect(sCard.x + 12, sCard.y + 44, contentW - 24, 24), "Glass Opacity", opNorm, bodyTop, bodyBottom, "${(cfg.panelOpacity * 100).roundToInt()}%") { tx, tw, mx ->
                    controller.beginThemeOpacitySliderDrag(tx, tw, mx)
                }
            }
            y += slidersCardH + 8

            // E. UI Scale Presets (using identical shared `layoutWrappedChips` — ZERO wrap drift!)
            val scCard = UiRect(innerX, y, contentW, scaleCardH)
            if (scCard.bottom > bodyTop && scCard.y < bodyBottom) {
                UiDrawPrimitives.drawGlassSurface(canvas, scCard.x.toFloat(), scCard.y.toFloat(), scCard.w.toFloat(), scCard.h.toFloat(), 8f, pal.cardBg, pal.borderSubtle)
                canvas.drawFontText("UI Scale", (scCard.x + 12).toFloat(), (scCard.y + 9).toFloat(), pal.textPrimary, 0.88f, shadow = false, family = UiFontFamily.SEMIBOLD)
                val placedSc = ClickGuiLayoutMath.layoutWrappedChips(scCard.x + 12, scCard.y + 28, contentW - 24, scaleWidths, rowHeight = 22, gapX = 6, gapY = 6)
                for (wi in placedSc.items) {
                    val r = wi.rect
                    val hit = UiRect(r.x, r.y.coerceAtLeast(bodyTop), r.w, (r.bottom.coerceAtMost(bodyBottom) - r.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                    val hov = ctx.hoveredInLayer(r, UiClickLayer.COLUMNS)
                    val isAuto = wi.index == 0
                    val active = if (isAuto) controller.autoScale else (!controller.autoScale && kotlin.math.abs(controller.clickGuiScale - ClickGuiController.SCALE_PRESETS[wi.index - 1]) < 0.02)
                    if (active) {
                        UiDrawPrimitives.drawAccessibleAccentButton(canvas, r, scaleLabels[wi.index], pal.accent, hov, 5f, 0.78f)
                    } else {
                        UiDrawPrimitives.drawActionButton(canvas, r, scaleLabels[wi.index], if (hov) pal.cardHoverBg else pal.inputBg, pal.borderSubtle, pal.textSecondary, 5f, 0.78f, family = UiFontFamily.MONO)
                    }
                    if (hit.h > 0) {
                        ctx.addClick(hit, UiClickLayer.COLUMNS, onLeft = {
                            if (isAuto) controller.setAutoScale() else controller.setClickGuiScale(ClickGuiController.SCALE_PRESETS[wi.index - 1])
                        })
                    }
                }
            }
            y += scaleCardH + 8

            // F. HUD Typography & Background Controls
            val hCard = UiRect(innerX, y, contentW, hudCardH)
            if (hCard.bottom > bodyTop && hCard.y < bodyBottom) {
                UiDrawPrimitives.drawGlassSurface(canvas, hCard.x.toFloat(), hCard.y.toFloat(), hCard.w.toFloat(), hCard.h.toFloat(), 8f, pal.cardBg, pal.borderSubtle)
                canvas.drawFontText("HUD Styling", (hCard.x + 12).toFloat(), (hCard.y + 9).toFloat(), pal.textPrimary, 0.88f, shadow = false, family = UiFontFamily.SEMIBOLD)
                val hudItems = listOf(
                    Triple("Raijin Inter HUD Font", controller.useRaijinHudFont, { controller.toggleRaijinHudFont() }),
                    Triple("Invisible HUD Backgrounds", controller.invisibleHudBackgrounds, { controller.toggleInvisibleHudBackgrounds() }),
                    Triple("Keep Map HUD Border", controller.mapBorderOnInvisible, { controller.toggleMapBorderOnInvisible() }),
                )
                for ((idx, item) in hudItems.withIndex()) {
                    val row = UiRect(hCard.x + 12, hCard.y + 26 + idx * 26, contentW - 24, 24)
                    val hit = UiRect(row.x, row.y.coerceAtLeast(bodyTop), row.w, (row.bottom.coerceAtMost(bodyBottom) - row.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                    val hov = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.COLUMNS)
                    val lClip = UiTextUtils.truncate(item.first, row.w - 40) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                    canvas.drawFontText(lClip, row.x.toFloat(), row.y + 6f, if (hov) pal.textPrimary else pal.textSecondary, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)
                    UiDrawPrimitives.drawToggleSwitch(canvas, (row.right - 28).toFloat(), (row.y + 5).toFloat(), 28f, 14f, item.second, pal.accent, hov, animKey = "theme:hud:$idx")
                    if (hit.h > 0) ctx.addClick(hit, UiClickLayer.COLUMNS, onLeft = item.third)
                }
            }
            y += hudCardH + 8

            // G. Motion & HUD Tinting Toggles
            val tCard = UiRect(innerX, y, contentW, togglesCardH)
            if (tCard.bottom > bodyTop && tCard.y < bodyBottom) {
                UiDrawPrimitives.drawGlassSurface(canvas, tCard.x.toFloat(), tCard.y.toFloat(), tCard.w.toFloat(), tCard.h.toFloat(), 8f, pal.cardBg, pal.borderSubtle)
                val items = listOf(
                    Triple("Reduced Motion", controller.reducedMotion, { controller.toggleReducedMotion() }),
                    Triple("Tint Module HUD Surfaces", controller.runtime.currentConfig().tintModuleHuds, { controller.toggleTintModuleHuds() }),
                )
                for ((idx, item) in items.withIndex()) {
                    val row = UiRect(tCard.x + 12, tCard.y + 8 + idx * 27, contentW - 24, 24)
                    val hit = UiRect(row.x, row.y.coerceAtLeast(bodyTop), row.w, (row.bottom.coerceAtMost(bodyBottom) - row.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                    val hov = hit.h > 0 && ctx.hoveredInLayer(hit, UiClickLayer.COLUMNS)
                    val lClip = UiTextUtils.truncate(item.first, row.w - 40) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
                    canvas.drawFontText(lClip, row.x.toFloat(), row.y + 6f, if (hov) pal.textPrimary else pal.textSecondary, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)
                    UiDrawPrimitives.drawToggleSwitch(canvas, (row.right - 28).toFloat(), (row.y + 5).toFloat(), 28f, 14f, item.second, pal.accent, hov, animKey = "theme:tog:$idx")
                    if (hit.h > 0) ctx.addClick(hit, UiClickLayer.COLUMNS, onLeft = item.third)
                }
            }
        } finally {
            canvas.popScissor()
        }

        if (controller.themeMaxScroll > 0) {
            UiDrawPrimitives.drawScrollbar(canvas, pane.right - 7, bodyTop + 2, bodyH - 4, controller.themeScrollOffset, controller.themeMaxScroll, totalH, pal.accent)
        }
    }

    private fun renderThemeSliderRow(
        ctx: ClickGuiFrameContext,
        canvas: UiCanvas,
        rect: UiRect,
        label: String,
        norm: Double,
        bodyTop: Int,
        bodyBottom: Int,
        valueText: String = "${(norm * 100).roundToInt()}%",
        onBeginDrag: (Int, Int, Double) -> Unit,
    ) {
        val pal = ctx.palette
        val labelW = min(98, (rect.w * 0.36f).roundToInt()).coerceAtLeast(62)
        val valW = 38
        val trackX = rect.x + labelW + 6
        val trackW = (rect.right - valW - 6 - trackX).coerceAtLeast(40)
        val clip = UiTextUtils.truncate(label, labelW) { canvas.measureFontText(it, 0.82f, UiFontFamily.MEDIUM) }
        canvas.drawFontText(clip, rect.x.toFloat(), rect.y + 6f, pal.textSecondary, 0.82f, shadow = false, family = UiFontFamily.MEDIUM)

        val ty = rect.y + 10
        UiDrawPrimitives.fillRoundedRect(canvas, trackX.toFloat(), ty.toFloat(), trackW.toFloat(), 4f, 2f, pal.inputBg)
        val fw = (trackW * norm.coerceIn(0.0, 1.0)).roundToInt().coerceIn(3, trackW)
        UiDrawPrimitives.fillRoundedRect(canvas, trackX.toFloat(), ty.toFloat(), fw.toFloat(), 4f, 2f, pal.accent)
        UiDrawPrimitives.fillCircle(canvas, (trackX + fw).toFloat(), ty + 2f, 5f, 0xFFFFFFFF.toInt())
        UiDrawPrimitives.drawMonoText(canvas, valueText, (rect.right - valW + 4).toFloat(), rect.y + 6f, pal.textPrimary, 0.78f)

        val trackHit = UiRect(trackX, rect.y.coerceAtLeast(bodyTop), trackW, (rect.bottom.coerceAtMost(bodyBottom) - rect.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
        if (trackHit.h > 0) {
            ctx.addClick(trackHit, UiClickLayer.COLUMNS, onLeft = { onBeginDrag(trackX, trackW, ctx.mouseX.toDouble()) })
        }
    }

    // =========================================================================
    // 3. GLOBAL KEYBINDS AUDIT VIEW (Live Conflict Detection + 1-Click Rebind)
    // =========================================================================

    fun renderKeybinds(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pane = ctx.contentRect
        val pal = ctx.palette
        val controller = ctx.controller
        val pad = if (pane.w < 320) 10 else 16
        val innerX = pane.x + pad
        val innerW = (pane.w - pad * 2).coerceAtLeast(120)
        val compact = pane.w < 340 || pane.h < 280

        var curY = pane.y + (if (compact) 8 else 14)
        canvas.drawFontText("Keybinds", innerX.toFloat(), curY.toFloat(), pal.textPrimary, if (compact) 1.05f else 1.24f, shadow = false, family = UiFontFamily.SEMIBOLD)
        val allEntries = controller.allKeybindEntries()
        val boundCount = allEntries.count { UiTextUtils.isBoundKeyCode(it.keyCode) }
        val mouseCount = allEntries.count { UiTextUtils.isMouseKeyCode(it.keyCode) }
        val conflicts = allEntries.count { it.conflictsWith.isNotEmpty() }

        val summaryText = if (conflicts > 0) {
            "$conflicts conflict${if (conflicts == 1) "" else "s"}"
        } else if (mouseCount > 0) {
            "$boundCount bound · $mouseCount mouse"
        } else {
            "$boundCount bound"
        }
        val sumW = canvas.measureFontText(summaryText, 0.72f, UiFontFamily.MONO) + 12
        val sumRect = UiRect(innerX + innerW - sumW, curY + 1, sumW, 17)
        val sumBg = if (conflicts > 0) 0x2AF85149 else pal.inputBg
        val sumBorder = if (conflicts > 0) 0xCCF85149.toInt() else pal.borderSubtle
        val sumFg = if (conflicts > 0) 0xFFFCA5A5.toInt() else pal.textSecondary
        UiDrawPrimitives.fillRoundedRect(canvas, sumRect.x.toFloat(), sumRect.y.toFloat(), sumRect.w.toFloat(), sumRect.h.toFloat(), 5f, sumBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, sumRect.x.toFloat(), sumRect.y.toFloat(), sumRect.w.toFloat(), sumRect.h.toFloat(), 5f, sumBorder, 1f)
        UiDrawPrimitives.drawMonoText(canvas, summaryText, sumRect.x + 6f, sumRect.y + (sumRect.h - canvas.lineHeight(0.72f)) / 2f, sumFg, 0.72f)
        curY += (if (compact) 21 else 26)

        // Search bar + Segmented Filter Pills (All | Keyboard | Mouse | Conflicts)
        val showFilters = innerW >= 340
        val filterW = if (showFilters) 196 else 0
        val searchW = if (showFilters) (innerW - filterW - 8).coerceAtLeast(110) else innerW
        val sRect = UiRect(innerX, curY, searchW, 22)
        UiDrawPrimitives.drawGlassSurface(canvas, sRect.x.toFloat(), sRect.y.toFloat(), sRect.w.toFloat(), sRect.h.toFloat(), 5.5f, pal.inputBg, if (controller.keybindsSearchFocused) pal.accent else pal.borderSubtle)
        UiDrawPrimitives.drawIcon(canvas, UiIcon.SEARCH, sRect.x + 7f, sRect.y + 6f, 10f, if (controller.keybindsSearchFocused) pal.accent else pal.textMuted)
        ClickGuiLayoutMath.drawEditableText(
            canvas,
            UiRect(sRect.x + 19, sRect.y, (sRect.w - 26).coerceAtLeast(24), sRect.h),
            controller.keybindsSearchQuery,
            controller.keybindsSearchCaret.clamp(controller.keybindsSearchQuery),
            controller.keybindsSearchCaret.selectAll,
            controller.keybindsSearchFocused,
            "Filter by feature or key (e.g. M, M4, Mouse4)...",
            pal,
            0.78f,
            padLeft = 2,
            padRight = 2,
        )
        ctx.addClick(sRect, UiClickLayer.COLUMNS, onLeft = {
            controller.keybindsSearchFocused = true
            controller.keybindsSearchCaret.syncToEnd(controller.keybindsSearchQuery)
        })

        if (showFilters) {
            val fGroupRect = UiRect(sRect.right + 8, curY, filterW, 22)
            UiDrawPrimitives.fillRoundedRect(canvas, fGroupRect.x.toFloat(), fGroupRect.y.toFloat(), fGroupRect.w.toFloat(), fGroupRect.h.toFloat(), 5.5f, pal.inputBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, fGroupRect.x.toFloat(), fGroupRect.y.toFloat(), fGroupRect.w.toFloat(), fGroupRect.h.toFloat(), 5.5f, pal.borderSubtle, 1f)
            val modes = KeybindFilterMode.entries
            val segW = (fGroupRect.w - 4) / modes.size
            for ((i, mode) in modes.withIndex()) {
                val segR = UiRect(
                    fGroupRect.x + 2 + i * segW,
                    fGroupRect.y + 2,
                    if (i == modes.lastIndex) (fGroupRect.right - 2 - (fGroupRect.x + 2 + i * segW)) else segW,
                    fGroupRect.h - 4,
                )
                val active = controller.keybindsFilter == mode
                val hov = ctx.hoveredInLayer(segR, UiClickLayer.COLUMNS)
                if (active) {
                    UiDrawPrimitives.fillRoundedRect(canvas, segR.x.toFloat(), segR.y.toFloat(), segR.w.toFloat(), segR.h.toFloat(), 4f, pal.accent)
                } else if (hov) {
                    UiDrawPrimitives.fillRoundedRect(canvas, segR.x.toFloat(), segR.y.toFloat(), segR.w.toFloat(), segR.h.toFloat(), 4f, pal.cardHoverBg)
                }
                val lbl = when (mode) {
                    KeybindFilterMode.ALL -> "All"
                    KeybindFilterMode.KEYBOARD -> "Keys"
                    KeybindFilterMode.MOUSE -> "Mouse"
                    KeybindFilterMode.CONFLICTS -> "Warn"
                }
                val lw = canvas.measureFontText(lbl, 0.72f, if (active) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM)
                val ink = when {
                    active -> ColorMath.accessibleAccentButton(pal.accent).second
                    mode == KeybindFilterMode.CONFLICTS && conflicts > 0 -> 0xFFF87171.toInt()
                    hov -> pal.textPrimary
                    else -> pal.textSecondary
                }
                canvas.drawFontText(lbl, segR.x + (segR.w - lw) / 2f, segR.y + (segR.h - canvas.lineHeight(0.72f)) / 2f, ink, 0.72f, shadow = false, family = if (active) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM)
                ctx.addClick(segR, UiClickLayer.COLUMNS, onLeft = {
                    controller.keybindsFilter = mode
                    controller.keybindsScrollOffset = 0
                })
            }
        }
        curY += 29

        val q = controller.keybindsSearchQuery.trim().lowercase()
        val shown = allEntries.filter { e ->
            val filterOk = when (controller.keybindsFilter) {
                KeybindFilterMode.ALL -> true
                KeybindFilterMode.KEYBOARD -> e.keyCode > 0
                KeybindFilterMode.MOUSE -> UiTextUtils.isMouseKeyCode(e.keyCode)
                KeybindFilterMode.CONFLICTS -> e.conflictsWith.isNotEmpty()
            }
            val queryOk = q.isEmpty() ||
                e.featureName.lowercase().contains(q) ||
                e.bindLabel.lowercase().contains(q) ||
                UiTextUtils.formatKeyCode(e.keyCode).lowercase().contains(q) ||
                UiTextUtils.formatMouseChipLabel(e.keyCode).lowercase().contains(q) ||
                UiTextUtils.formatMouseLongLabel(e.keyCode).lowercase().contains(q)
            filterOk && queryOk
        }

        val bodyTop = curY
        val bodyBottom = pane.bottom - 10
        val bodyH = (bodyBottom - bodyTop).coerceAtLeast(36)
        val bodyRect = UiRect(pane.x + 4, bodyTop, pane.w - 8, bodyH)
        val contentW = (innerW - 10).coerceAtLeast(100)

        if (shown.isEmpty()) {
            val emptyMsg = when (controller.keybindsFilter) {
                KeybindFilterMode.MOUSE -> "No mouse keybinds configured yet. Click any keybind chip to assign a mouse button."
                KeybindFilterMode.CONFLICTS -> "No keybind conflicts detected."
                else -> "No keybinds match your filter."
            }
            canvas.drawFontText(emptyMsg, (innerX + 8).toFloat(), (bodyTop + 14).toFloat(), pal.textMuted, 0.80f, shadow = false, family = UiFontFamily.REGULAR)
            controller.keybindsMaxScroll = 0
            return
        }

        val rowH = 42
        val totalH = shown.size * (rowH + 6)
        controller.keybindsMaxScroll = (totalH - bodyH).coerceAtLeast(0)
        controller.keybindsScrollOffset = controller.keybindsScrollOffset.coerceIn(0, controller.keybindsMaxScroll)
        ctx.addScroll(bodyRect, UiClickLayer.COLUMNS) { delta -> controller.scrollKeybinds(delta) }

        canvas.pushScissor(bodyRect.x, bodyRect.y, bodyRect.w, bodyRect.h)
        try {
            var y = bodyTop - controller.keybindsScrollOffset
            for (entry in shown) {
                val r = UiRect(innerX, y, contentW, rowH)
                if (r.bottom > bodyTop && r.y < bodyBottom) {
                    val hasConflict = entry.conflictsWith.isNotEmpty()
                    val capturing = controller.isCapturingKeybind(entry.moduleId, entry.featureId, entry.fieldKey)
                    val isMouse = UiTextUtils.isMouseKeyCode(entry.keyCode)
                    val rowHov = ctx.hoveredInLayer(r, UiClickLayer.COLUMNS)
                    UiDrawPrimitives.drawGlassSurface(
                        canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(),
                        6.5f, if (rowHov) pal.cardHoverBg else pal.cardBg,
                        when {
                            capturing -> pal.accent
                            hasConflict -> 0xCCF85149.toInt()
                            rowHov -> pal.borderStrong
                            else -> pal.borderSubtle
                        },
                    )
                    if (hasConflict) {
                        UiDrawPrimitives.drawAccentBar(canvas, (r.x + 2).toFloat(), (r.y + 7).toFloat(), 2.5f, (r.h - 14).toFloat(), 0xFFF85149.toInt())
                    } else if (isMouse) {
                        UiDrawPrimitives.drawAccentBar(canvas, (r.x + 2).toFloat(), (r.y + 7).toFloat(), 2.5f, (r.h - 14).toFloat(), pal.accent)
                    }

                    val clrW = 22
                    val bindBtnW = 80
                    val clrRect = UiRect(r.right - clrW - 8, r.y + (rowH - 22) / 2, clrW, 22)
                    val bindRect = UiRect(clrRect.x - bindBtnW - 6, r.y + (rowH - 22) / 2, bindBtnW, 22)
                    val maxNameW = (bindRect.x - r.x - 16).coerceAtLeast(48)

                    val titleClip = UiTextUtils.truncate(entry.featureName, maxNameW) { canvas.measureFontText(it, 0.86f, UiFontFamily.SEMIBOLD) }
                    canvas.drawFontText(titleClip, (r.x + 11).toFloat(), (r.y + 8).toFloat(), pal.textPrimary, 0.86f, shadow = false, family = UiFontFamily.SEMIBOLD)

                    val subText = when {
                        hasConflict -> "Conflict with ${entry.conflictsWith.joinToString(", ")}"
                        isMouse -> "${entry.bindLabel} · ${UiTextUtils.formatMouseLongLabel(entry.keyCode)}"
                        else -> entry.bindLabel
                    }
                    val subClip = UiTextUtils.truncate(subText, maxNameW) { canvas.measureFontText(it, 0.74f, UiFontFamily.REGULAR) }
                    canvas.drawFontText(subClip, (r.x + 11).toFloat(), (r.y + 23).toFloat(), if (hasConflict) 0xFFFCA5A5.toInt() else pal.textMuted, 0.74f, shadow = false, family = UiFontFamily.REGULAR)

                    val bHov = ctx.hoveredInLayer(bindRect, UiClickLayer.COLUMNS)
                    UiDrawPrimitives.drawKeybindChip(
                        canvas = canvas,
                        rect = bindRect,
                        keyCode = entry.keyCode,
                        pal = pal,
                        hovered = bHov,
                        capturing = capturing,
                        conflict = hasConflict,
                        textScale = 0.76f,
                    )
                    val bHit = UiRect(bindRect.x, bindRect.y.coerceAtLeast(bodyTop), bindRect.w, (bindRect.bottom.coerceAtMost(bodyBottom) - bindRect.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                    if (bHit.h > 0) {
                        ctx.addClick(bHit, UiClickLayer.COLUMNS, onLeft = {
                            controller.beginKeybindCaptureByKey(entry.moduleId, entry.featureId, entry.fieldKey)
                        })
                    }

                    val canClear = UiTextUtils.isBoundKeyCode(entry.keyCode)
                    val cHov = canClear && ctx.hoveredInLayer(clrRect, UiClickLayer.COLUMNS)
                    UiDrawPrimitives.fillRoundedRect(canvas, clrRect.x.toFloat(), clrRect.y.toFloat(), clrRect.w.toFloat(), clrRect.h.toFloat(), 5f, if (cHov) 0x33F85149 else pal.inputBg)
                    UiDrawPrimitives.strokeRoundedRect(canvas, clrRect.x.toFloat(), clrRect.y.toFloat(), clrRect.w.toFloat(), clrRect.h.toFloat(), 5f, if (cHov) 0xCCF85149.toInt() else pal.borderSubtle, 1f)
                    UiDrawPrimitives.drawIcon(canvas, UiIcon.CLOSE, clrRect.x + 6f, clrRect.y + 6f, 10f, if (cHov) 0xFFF85149.toInt() else if (canClear) pal.textMuted else pal.textDisabled)
                    val cHit = UiRect(clrRect.x, clrRect.y.coerceAtLeast(bodyTop), clrRect.w, (clrRect.bottom.coerceAtMost(bodyBottom) - clrRect.y.coerceAtLeast(bodyTop)).coerceAtLeast(0))
                    if (cHit.h > 0 && canClear) {
                        ctx.addClick(cHit, UiClickLayer.COLUMNS, onLeft = {
                            controller.pushConfigUndoSnapshot(entry.moduleId, entry.featureId, entry.bindLabel)
                            controller.runtime.getFeatureConfig(entry.moduleId, entry.featureId)?.set(entry.fieldKey, -1)
                            controller.showToast("Cleared keybind for ${entry.featureName}", undoLabel = "Undo") {
                                controller.undoLastConfigChange()
                            }
                        })
                    }
                }
                y += rowH + 6
            }
        } finally {
            canvas.popScissor()
        }
        if (controller.keybindsMaxScroll > 0) {
            UiDrawPrimitives.drawScrollbar(canvas, pane.right - 7, bodyTop + 2, bodyH - 4, controller.keybindsScrollOffset, controller.keybindsMaxScroll, totalH, pal.accent)
        }
    }

    // =========================================================================
    // 4. DEV & PROFILER (All Active Default + Telemetry Sparklines + Heap)
    // =========================================================================

    fun renderDevProfiler(ctx: ClickGuiFrameContext, canvas: UiCanvas) {
        val pane = ctx.contentRect
        val pal = ctx.palette
        val dev = ctx.devController ?: return
        val controller = ctx.controller
        val pad = if (pane.w < 320) 10 else 16
        val innerX = pane.x + pad
        val innerW = (pane.w - pad * 2).coerceAtLeast(120)
        val compact = pane.w < 340 || pane.h < 280

        var curY = pane.y + (if (compact) 8 else 14)
        canvas.drawFontText("Dev & Profiler", innerX.toFloat(), curY.toFloat(), pal.textPrimary, if (compact) 1.05f else 1.24f, shadow = false, family = UiFontFamily.SEMIBOLD)

        // Right-aligned quick actions: HUD Overlay toggle + Reload
        val reloadW = 58
        val hudW = 68
        val reloadRect = UiRect(innerX + innerW - reloadW, curY - 1, reloadW, 19)
        val hudRect = UiRect(reloadRect.x - hudW - 6, curY - 1, hudW, 19)
        UiDrawPrimitives.drawActionButton(canvas, reloadRect, "Reload", pal.inputBg, pal.borderSubtle, pal.textPrimary, 4.5f, 0.74f, icon = UiIcon.RELOAD)
        ctx.addClick(reloadRect, UiClickLayer.DEV_CONSOLE, onLeft = {
            dev.reloadActiveDevModule()
            controller.showToast(dev.lastConsoleStatus ?: "Reloaded dev module")
        })
        if (hudRect.x > innerX + 95) {
            val hudOn = controller.devOverlayVisible
            UiDrawPrimitives.drawActionButton(
                canvas, hudRect, if (hudOn) "Overlay: On" else "Overlay: Off",
                if (hudOn) pal.accentSoft else pal.inputBg,
                if (hudOn) pal.accentBorder else pal.borderSubtle,
                if (hudOn) pal.accent else pal.textSecondary,
                4.5f, 0.72f,
            )
            ctx.addClick(hudRect, UiClickLayer.DEV_CONSOLE, onLeft = {
                controller.devOverlayVisible = !controller.devOverlayVisible
                ctx.onToggleDevOverlay(controller.devOverlayVisible)
            })
        }
        curY += (if (compact) 20 else 24)

        // Top Telemetry Summary Strip (Live FPS, dynamically spaced KPIs, 64-frame Sparkline with 16.7ms target)
        val stripH = if (compact) 42 else 50
        val stripRect = UiRect(innerX, curY, innerW, stripH)
        UiDrawPrimitives.drawGlassSurface(canvas, stripRect.x.toFloat(), stripRect.y.toFloat(), stripRect.w.toFloat(), stripRect.h.toFloat(), 7f, pal.inputBg, pal.borderSubtle, sheenAlpha = 0x0A, rimAlpha = 0x16)

        val frameSamples = dev.recentHostFrameTimesMs()
        val avgFrameMs = if (frameSamples.isNotEmpty()) frameSamples.average() else 8.3
        val liveFps = if (avgFrameMs > 0.1) (1000.0 / avgFrameMs).roundToInt().coerceIn(1, 999) else 120
        val allHealth = dev.allModuleFeatureHealth()
        val activeHealth = allHealth.filter { it.state == LifecycleState.ENABLED || it.state == LifecycleState.CRASHED_PAUSED }
        val raijinMs = activeHealth.sumOf { it.avgExecutionMs }
        val budgetPct = ((raijinMs / 16.67) * 100.0).coerceIn(0.0, 999.9)
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
        val maxMb = rt.maxMemory() / (1024L * 1024L)

        // Size every KPI column from measured title/value widths with explicit >=16 logical px gap so labels NEVER collide!
        data class KpiSpec(val title: String, val value: String, val col: Int)
        val kpis = listOf(
            KpiSpec("FRAME RATE", "$liveFps FPS", if (liveFps >= 60) 0xFF3FB950.toInt() else 0xFFF59E0B.toInt()),
            KpiSpec("RAIJIN BUDGET", String.format("%.2f%%", budgetPct), if (budgetPct < 5.0) pal.accent else 0xFFF59E0B.toInt()),
            KpiSpec("JVM HEAP", "${usedMb}MB", pal.textPrimary),
        )
        val valScale = if (compact) 0.80f else 0.92f
        val kpiGap = 16
        var kx = stripRect.x + 12
        for (kpi in kpis) {
            val tw = canvas.measureFontText(kpi.title, 0.68f, UiFontFamily.SEMIBOLD)
            val vw = canvas.measureFontText(kpi.value, valScale, UiFontFamily.MONO)
            val colW = max(tw, vw)
            if (kx + colW > stripRect.right - 10) break
            canvas.drawFontText(kpi.title, kx.toFloat(), (stripRect.y + 8).toFloat(), pal.textMuted, 0.68f, shadow = false, family = UiFontFamily.SEMIBOLD)
            UiDrawPrimitives.drawMonoText(canvas, kpi.value, kx.toFloat(), (stripRect.y + (if (compact) 21 else 24)).toFloat(), kpi.col, valScale)
            kx += colW + kpiGap
        }

        // 64-frame rolling frame-time sparkline on the right half when horizontal budget permits
        val sparkX = kx + 4
        val sparkW = (stripRect.right - sparkX - 10).coerceAtLeast(0)
        if (sparkW >= 68) {
            val sparkRect = UiRect(sparkX, stripRect.y + 8, sparkW, stripH - 16)
            val displaySamples = if (frameSamples.size >= 4) frameSamples else FloatArray(24) { 6.5f + (it % 4) * 0.6f }
            UiDrawPrimitives.drawSparkline(
                canvas = canvas,
                rect = sparkRect,
                samples = displaySamples,
                maxScale = 33.3f,
                lineArgb = pal.accent,
                warnThreshold = 16.67f,
                critThreshold = 25.0f,
                referenceLineValue = 16.67f,
                referenceLineLabel = "16.7ms",
            )
            if (ctx.hoveredInLayer(sparkRect, UiClickLayer.DEV_CONSOLE)) {
                ctx.requestTooltip(
                    "Frame-Time Telemetry (64f)",
                    String.format("Avg %.2f ms · %d FPS", avgFrameMs, liveFps),
                    listOf("Heap: $usedMb / $maxMb MB", String.format("Raijin total: %.3f ms (%.2f%% of 16.67ms budget)", raijinMs, budgetPct)),
                    null,
                    sparkRect,
                )
            }
        }
        curY += stripH + 8

        // Tabs: Profiler (N active) | Diagnostics (M) + Module Filter Pills
        val diagCount = controller.runtime.diagnostics().size
        val tabItems = listOf(
            DevConsoleTab.PROFILER to "Profiler (${activeHealth.size} active)",
            DevConsoleTab.DIAGNOSTICS to "Diagnostics ($diagCount)",
        )
        val tabWidths = tabItems.map { (_, l) -> (canvas.measureFontText(l, 0.78f, UiFontFamily.MEDIUM) + 18).coerceAtLeast(70) }
        val wrappedTabs = ClickGuiLayoutMath.layoutWrappedChips(innerX, curY, innerW, tabWidths, 20, 6, 4)
        for (wi in wrappedTabs.items) {
            val (tab, lbl) = tabItems[wi.index]
            val active = dev.consoleTab == tab
            val hov = ctx.hoveredInLayer(wi.rect, UiClickLayer.DEV_CONSOLE)
            if (active) {
                UiDrawPrimitives.drawAccessibleAccentButton(canvas, wi.rect, lbl, pal.accent, hov, 5f, 0.76f)
            } else {
                UiDrawPrimitives.drawActionButton(canvas, wi.rect, lbl, if (hov) pal.cardHoverBg else pal.inputBg, pal.borderSubtle, pal.textSecondary, 5f, 0.76f)
            }
            ctx.addClick(wi.rect, UiClickLayer.DEV_CONSOLE, onLeft = { dev.selectConsoleTab(tab) })
        }
        curY += wrappedTabs.totalHeight + 6

        if (dev.consoleTab == DevConsoleTab.PROFILER) {
            // Module Filter Chips starting with `All Active` (DEFAULT — NEVER opens to empty void!)
            val mods = dev.availableFeatureModules()
            val filterPills = mutableListOf<Triple<String, Boolean, () -> Unit>>()
            filterPills.add(Triple("All Active (${activeHealth.size})", dev.profilerAllActiveMode) { dev.selectAllActiveProfiler() })
            for (mId in mods) {
                val mName = controller.runtime.getModule(mId)?.manifest?.name?.substringBefore(' ') ?: mId
                val ac = dev.activeCountForModule(mId)
                filterPills.add(Triple("$mName ($ac)", !dev.profilerAllActiveMode && dev.selectedModuleId == mId) { dev.selectModule(mId) })
            }
            val pillWidths = filterPills.map { (l, _, _) -> (canvas.measureFontText(l, 0.74f, UiFontFamily.MEDIUM) + 14).coerceAtLeast(48) }
            val wrappedPills = ClickGuiLayoutMath.layoutWrappedChips(innerX, curY, innerW, pillWidths, 18, 5, 4)
            for (wi in wrappedPills.items) {
                val (lbl, active, onClick) = filterPills[wi.index]
                val hov = ctx.hoveredInLayer(wi.rect, UiClickLayer.DEV_CONSOLE)
                UiDrawPrimitives.drawActionButton(
                    canvas, wi.rect, lbl,
                    if (active) pal.accentSoft else if (hov) pal.cardHoverBg else pal.inputBg,
                    if (active) pal.accentBorder else pal.borderSubtle,
                    if (active) pal.accent else pal.textSecondary,
                    4.5f, 0.74f, bold = active,
                )
                ctx.addClick(wi.rect, UiClickLayer.DEV_CONSOLE, onLeft = onClick)
            }
            curY += wrappedPills.totalHeight + 8

            val rows = if (dev.profilerAllActiveMode) {
                activeHealth.sortedByDescending { it.avgExecutionMs }
            } else {
                val targetId = dev.selectedModuleId ?: dev.snapshot().activeDevModuleId
                if (targetId != null) controller.runtime.featureHealthForModule(targetId).sortedByDescending { it.avgExecutionMs } else emptyList()
            }

            val bodyTop = curY
            val bodyBottom = pane.bottom - 10
            val bodyH = (bodyBottom - bodyTop).coerceAtLeast(36)
            val bodyRect = UiRect(pane.x + 4, bodyTop, pane.w - 8, bodyH)
            val contentW = (innerW - 10).coerceAtLeast(100)

            // Responsive column layout: hides sparkline/FRAME % when narrow (<340px) so FEATURE/AVG/PEAK NEVER collide!
            val showSparkCol = contentW >= 340
            val colToggleX = innerX + contentW - 32
            val colSparkX = colToggleX - 66
            val colPeakX = (if (showSparkCol) colSparkX else colToggleX) - 54
            val colAvgX = colPeakX - 54

            // Table Header
            canvas.drawFontText("FEATURE", (innerX + 8).toFloat(), bodyTop.toFloat(), pal.textMuted, 0.70f, shadow = false, family = UiFontFamily.SEMIBOLD)
            UiDrawPrimitives.drawMonoText(canvas, "AVG", colAvgX.toFloat(), bodyTop.toFloat(), pal.textMuted, 0.70f)
            UiDrawPrimitives.drawMonoText(canvas, "PEAK(32)", colPeakX.toFloat(), bodyTop.toFloat(), pal.textMuted, 0.70f)
            if (showSparkCol) {
                UiDrawPrimitives.drawMonoText(canvas, "TREND", colSparkX.toFloat(), bodyTop.toFloat(), pal.textMuted, 0.70f)
            }

            val listTop = bodyTop + 14
            val listH = (bodyBottom - listTop).coerceAtLeast(24)
            val rowH = 26
            val totalH = rows.size * (rowH + 4)
            dev.updateConsoleScrollBounds(totalH, listH)
            ctx.addScroll(UiRect(pane.x + 4, listTop, pane.w - 8, listH), UiClickLayer.DEV_CONSOLE) { delta -> dev.scrollConsole(delta) }

            canvas.pushScissor(pane.x + 4, listTop, pane.w - 8, listH)
            try {
                if (rows.isEmpty()) {
                    canvas.drawFontText("No active features to profile. Toggle features ON to see live timings.", (innerX + 8).toFloat(), (listTop + 10).toFloat(), pal.textMuted, 0.80f, shadow = false, family = UiFontFamily.REGULAR)
                }
                var y = listTop - dev.consoleScrollOffset
                for (snap in rows) {
                    val r = UiRect(innerX, y, contentW, rowH)
                    if (r.bottom > listTop && r.y < bodyBottom) {
                        val crashed = snap.state == LifecycleState.CRASHED_PAUSED
                        val enabled = snap.state == LifecycleState.ENABLED
                        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 5f, pal.cardBg, if (crashed) 0xFFF85149.toInt() else pal.borderSubtle)
                        val nameMax = (colAvgX - r.x - 14).coerceAtLeast(40)
                        val fName = dev.featureDisplayName(snap.key.moduleId, snap.key.featureId)
                        val clip = UiTextUtils.truncate(fName, nameMax) { canvas.measureFontText(it, 0.80f, UiFontFamily.MEDIUM) }
                        canvas.drawFontText(clip, (r.x + 8).toFloat(), (r.y + 8).toFloat(), if (crashed) 0xFFFCA5A5.toInt() else pal.textPrimary, 0.80f, shadow = false, family = UiFontFamily.MEDIUM)

                        UiDrawPrimitives.drawMonoText(canvas, String.format("%.2fms", snap.avgExecutionMs), colAvgX.toFloat(), (r.y + 8).toFloat(), pal.textSecondary, 0.74f)
                        UiDrawPrimitives.drawMonoText(canvas, String.format("%.2fms", snap.peakExecutionMs), colPeakX.toFloat(), (r.y + 8).toFloat(), if (snap.peakExecutionMs > 2.0) 0xFFF59E0B.toInt() else pal.textMuted, 0.74f)

                        if (showSparkCol) {
                            val spRect = UiRect(colSparkX, r.y + 5, 56, 16)
                            val samples = if (snap.recentSamplesMs.isNotEmpty()) snap.recentSamplesMs else floatArrayOf(snap.avgExecutionMs.toFloat().coerceAtLeast(0.02f))
                            UiDrawPrimitives.drawSparkline(
                                canvas = canvas,
                                rect = spRect,
                                samples = samples,
                                maxScale = 4.0f,
                                lineArgb = pal.accent,
                                warnThreshold = 1.5f,
                                critThreshold = 3.0f,
                                autoScaleFloor = 0.08f,
                            )
                        }

                        val togR = UiRect(colToggleX, r.y + 6, 26, 14)
                        val tHit = UiRect(togR.x, togR.y.coerceAtLeast(listTop), togR.w, (togR.bottom.coerceAtMost(bodyBottom) - togR.y.coerceAtLeast(listTop)).coerceAtLeast(0))
                        UiDrawPrimitives.drawToggleSwitch(canvas, togR.x.toFloat(), togR.y.toFloat(), 26f, 14f, enabled, pal.accent, tHit.h > 0 && ctx.hoveredInLayer(tHit, UiClickLayer.DEV_CONSOLE), animKey = "prof:${snap.key}")
                        if (tHit.h > 0) {
                            ctx.addClick(tHit, UiClickLayer.DEV_CONSOLE, onLeft = { dev.toggleProfilerFeature(snap.key.moduleId, snap.key.featureId) })
                        }
                    }
                    y += rowH + 4
                }
            } finally {
                canvas.popScissor()
            }
            if (dev.consoleMaxScroll > 0) {
                UiDrawPrimitives.drawScrollbar(canvas, pane.right - 7, listTop + 2, listH - 4, dev.consoleScrollOffset, dev.consoleMaxScroll, totalH, pal.accent)
            }
        } else {
            // Diagnostics Log Tab (full scroll + scissor + scrollbar, zero hardcoded .take(8) cap!)
            val diags = controller.runtime.diagnostics().reversed()
            val bodyTop = curY
            val bodyBottom = pane.bottom - 10
            val bodyH = (bodyBottom - bodyTop).coerceAtLeast(36)
            val bodyRect = UiRect(pane.x + 4, bodyTop, pane.w - 8, bodyH)
            val contentW = (innerW - 10).coerceAtLeast(100)
            if (diags.isEmpty()) {
                UiDrawPrimitives.drawIcon(canvas, UiIcon.SHIELD_CHECK, (innerX + 8).toFloat(), (bodyTop + 12).toFloat(), 14f, 0xFF3FB950.toInt())
                canvas.drawFontText("Zero sandbox violations or feature crashes recorded.", (innerX + 28).toFloat(), (bodyTop + 14).toFloat(), pal.textPrimary, 0.86f, shadow = false, family = UiFontFamily.MEDIUM)
                dev.updateConsoleScrollBounds(0, bodyH)
                return
            }
            val rowH = 44
            val totalH = diags.size * (rowH + 4)
            dev.updateConsoleScrollBounds(totalH, bodyH)
            ctx.addScroll(bodyRect, UiClickLayer.DEV_CONSOLE) { delta -> dev.scrollConsole(delta) }
            canvas.pushScissor(bodyRect.x, bodyRect.y, bodyRect.w, bodyRect.h)
            try {
                var y = bodyTop - dev.consoleScrollOffset
                for (entry in diags) {
                    val r = UiRect(innerX, y, contentW, rowH)
                    if (r.bottom > bodyTop && r.y < bodyBottom) {
                        UiDrawPrimitives.drawGlassSurface(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 6f, pal.cardBg, pal.borderSubtle)
                        val copyBtn = UiRect(r.right - 50, r.y + 12, 42, 18)
                        val copyHit = clipVertical(copyBtn, bodyTop, bodyBottom)
                        UiDrawPrimitives.drawActionButton(canvas, copyBtn, "Copy", pal.inputBg, pal.borderSubtle, pal.textSecondary, 4f, 0.72f)
                        if (copyHit.h > 0) ctx.addClick(copyHit, UiClickLayer.DEV_CONSOLE, onLeft = {
                            ctx.onCopyText(dev.formatCrashReport(entry))
                            controller.showToast("Copied diagnostic report")
                        })
                        val maxW = (copyBtn.x - r.x - 16).coerceAtLeast(48)
                        val tClip = UiTextUtils.truncate(entry.title, maxW) { canvas.measureFontText(it, 0.84f, UiFontFamily.SEMIBOLD) }
                        canvas.drawFontText(tClip, (r.x + 10).toFloat(), (r.y + 8).toFloat(), pal.textPrimary, 0.84f, shadow = false, family = UiFontFamily.SEMIBOLD)
                        val dClip = UiTextUtils.truncate(entry.detail, maxW) { canvas.measureFontText(it, 0.74f, UiFontFamily.REGULAR) }
                        canvas.drawFontText(dClip, (r.x + 10).toFloat(), (r.y + 24).toFloat(), pal.textMuted, 0.74f, shadow = false, family = UiFontFamily.REGULAR)
                    }
                    y += rowH + 4
                }
            } finally {
                canvas.popScissor()
            }
            if (dev.consoleMaxScroll > 0) {
                UiDrawPrimitives.drawScrollbar(canvas, pane.right - 7, bodyTop + 2, bodyH - 4, dev.consoleScrollOffset, dev.consoleMaxScroll, totalH, pal.accent)
            }
        }
    }
}
