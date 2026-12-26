package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.RegistryRelease
import dev.skyblock.platform.runtime.DiagnosticKind
import dev.skyblock.platform.sdk.ColorField
import dev.skyblock.platform.sdk.ConfigField
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.GeneralUiTintConfig
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.MultiCheckboxField
import dev.skyblock.platform.sdk.PreviewField
import dev.skyblock.platform.sdk.RangeSliderField
import dev.skyblock.platform.sdk.SliderField
import dev.skyblock.platform.sdk.SoundField
import dev.skyblock.platform.sdk.StringListField
import dev.skyblock.platform.sdk.TextField
import dev.skyblock.platform.sdk.ToggleField
import dev.skyblock.platform.sdk.UiThemeTokens
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Flagship Strata Command Center ClickGUI renderer:
 * - Native Vulkan backdrop blur + deep elevated shell with Gaussian shadows & SDF AA surfaces
 * - Left navigation rail (Brand + Profile Switcher + Categories with live counts + Workspace tools)
 * - Spacious 2-column Feature Card Grid with unmistakable ON/OFF capsule toggles and 1-line descriptions
 * - Dedicated Grouped Feature Settings Inspector (2-column toggles, full-width scrubbable sliders with
 *   separate numeric edit pills, continuous GPU HSV+Alpha color picker, scrollable dropdowns)
 * - Integrated opaque Modules Browser, Theme & Scale studio, and Human-Readable Dev Profiler
 * - 380ms dwell-delayed tooltips anchored outside hovered cards so settings are never occluded
 */
class ClickGuiRenderer(
    private val controller: ClickGuiController,
    private val modulesController: ModulesOverlayController,
    private val modalController: SecurityModalController,
    private val runningMcVersion: String = "26.3",
    private val onOpenHudEditor: () -> Unit,
    private val onInstallRelease: (RegistryRelease, String?) -> Unit,
    private val onPlaySound: (String) -> Unit = {},
    private val onToggleDevOverlay: (Boolean) -> Unit = {},
    private val onCopyText: (String) -> Unit = {},
    private val devController: DevOverlayController? = null,
) {
    data class ClickRegion(
        val rect: UiRect,
        val onLeft: () -> Unit = {},
        val onRight: () -> Unit = {},
        val keepsActiveTextEdit: Boolean = false,
        val keepsModuleConfirm: Boolean = false,
        val keepsProfileConfirm: Boolean = false,
    ) {
        fun contains(mx: Double, my: Double): Boolean = rect.contains(mx, my)
    }

    data class ScrollZone(
        val rect: UiRect,
        val onScroll: (Double) -> Boolean,
    )

    private data class PendingTooltip(
        val key: String,
        val title: String,
        val subtitle: String?,
        val bodyLines: List<String>,
        val hint: String?,
        val avoidRect: UiRect?,
    )

    val clickRegions: MutableList<ClickRegion> = mutableListOf()
    val scrollZones: MutableList<ScrollZone> = mutableListOf()

    var searchFocused: Boolean = false
    private var pendingTooltip: PendingTooltip? = null
    private var hoverKey: String? = null
    private var hoverStartMs: Long = 0L
    private var lastMouseX: Int = 0
    private var lastMouseY: Int = 0
    private var cursorBlinkFrame: Long = 0L
    private var copiedDiagId: Int = -1
    private var copiedDiagUntilMs: Long = 0L

    private fun renderInteractiveScrollbar(
        canvas: UiCanvas,
        x: Int,
        y: Int,
        trackHeight: Int,
        scrollOffset: Int,
        maxScroll: Int,
        contentHeight: Int,
        accentArgb: Int,
        interactive: Boolean,
        onSetOffset: (Int) -> Unit,
    ) {
        if (maxScroll <= 0 || trackHeight <= 10 || contentHeight <= 0) return
        UiDrawPrimitives.drawScrollbar(canvas, x, y, trackHeight, scrollOffset, maxScroll, contentHeight, accentArgb)
        if (interactive) {
            val visibleFraction = ((contentHeight - maxScroll).toFloat() / contentHeight.toFloat()).coerceIn(0.14f, 1.0f)
            val thumbH = (trackHeight * visibleFraction).roundToInt().coerceIn(18, trackHeight)
            val hitRect = UiRect(x - 4, y, 12, trackHeight)
            clickRegions.add(
                ClickRegion(
                    rect = hitRect,
                    onLeft = {
                        controller.beginScrollbarDrag(y, trackHeight, thumbH, maxScroll, lastMouseY.toDouble(), onSetOffset)
                    },
                )
            )
        }
    }

    private fun cardSurface(baseRgb: Int, panelOpacity: Double = controller.runtime.currentConfig().panelOpacity): Int {
        val alpha = ((0.55 + (panelOpacity.coerceIn(0.55, 1.0) - 0.55) * 0.96).coerceIn(0.55, 1.0) * 255.0)
            .roundToInt()
            .coerceIn(140, 255)
        return (alpha shl 24) or (baseRgb and 0x00FFFFFF)
    }

    private fun fadeEdgeArgb(panelOpacity: Double = controller.runtime.currentConfig().panelOpacity): Int {
        val alpha = (panelOpacity.coerceIn(0.55, 1.0) * 0.88 * 255.0).roundToInt().coerceIn(120, 224)
        return (alpha shl 24) or 0x10141E
    }

    fun computeShellRect(viewportWidth: Int, viewportHeight: Int): UiRect {
        val marginX = if (viewportWidth <= 680) 10 else 28
        val marginY = if (viewportHeight <= 400) 8 else 22
        val maxW = (viewportWidth - marginX * 2).coerceAtLeast(300)
        val maxH = (viewportHeight - marginY * 2).coerceAtLeast(210)
        val w = 884.coerceAtMost(maxW)
        val h = 516.coerceAtMost(maxH)
        return UiRect((viewportWidth - w) / 2, (viewportHeight - h) / 2, w, h)
    }

    fun render(
        canvas: UiCanvas,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        cursorBlinkFrame++
        lastMouseX = mouseX
        lastMouseY = mouseY
        clickRegions.clear()
        scrollZones.clear()
        pendingTooltip = null

        controller.layoutForViewport(viewportWidth, viewportHeight)

        val tokens = controller.runtime.currentTokens()
        val cfg = controller.runtime.currentConfig()
        val activeLayer = controller.activeInputLayer(modalController.activeModal != null)
        val shellRect = computeShellRect(viewportWidth, viewportHeight)

        // 0. Native GPU backdrop blur (strictly ONCE per frame: either behind shell or behind modal!)
        if (modalController.activeModal == null) {
            canvas.blurBackdrop()
        }
        canvas.fillGradient(0, 0, viewportWidth, viewportHeight, 0x6A060912, 0x8604060D.toInt())

        // 1. Main Strata Command Window shell driven live by cfg.panelOpacity & surfaceTintIntensity
        // Render left rail (left-rounded only) and right content pane (right-rounded only) sharing
        // the exact float split x = railRect.right with ZERO scissor: zero 3px gap at fractional scales
        // and zero double/triple-alpha overlap at translucent glass opacities!
        val panelAlpha = ((cfg.panelOpacity.coerceIn(0.55, 1.0) * 255.0).roundToInt().coerceIn(140, 255)) shl 24
        val railAlpha = (((cfg.panelOpacity.coerceIn(0.55, 1.0) * 0.98 + 0.02).coerceIn(0.58, 1.0) * 255.0).roundToInt().coerceIn(148, 255)) shl 24
        val shellBaseRgb = UiDrawPrimitives.blendOver(0xFF10141E.toInt(), tokens.accentColor and 0x00FFFFFF, cfg.surfaceTintIntensity * 0.14) and 0x00FFFFFF
        val railBaseRgb = UiDrawPrimitives.blendOver(0xFF0C1018.toInt(), tokens.accentColor and 0x00FFFFFF, cfg.surfaceTintIntensity * 0.10) and 0x00FFFFFF
        val shellBg = panelAlpha or shellBaseRgb
        val railBg = railAlpha or railBaseRgb
        val borderCol = UiDrawPrimitives.blendOver(0xFF283247.toInt(), tokens.accentColor and 0x00FFFFFF, 0.14)

        UiDrawPrimitives.drawSoftShadow(canvas, shellRect.x.toFloat(), shellRect.y.toFloat(), shellRect.w.toFloat(), shellRect.h.toFloat(), 10f, offsetY = 7f, spread = 14f, maxAlpha = 0x8A)

        val railW = if (shellRect.w < 540) 128 else 166
        val railRect = UiRect(shellRect.x, shellRect.y, railW, shellRect.h)
        val contentRect = UiRect(shellRect.x + railW, shellRect.y, shellRect.w - railW, shellRect.h)

        UiDrawPrimitives.fillRoundedRect(canvas, railRect.x.toFloat(), railRect.y.toFloat(), railRect.w.toFloat(), railRect.h.toFloat(), 10f, railBg, roundLeft = true, roundRight = false)
        UiDrawPrimitives.fillRoundedRect(canvas, contentRect.x.toFloat(), contentRect.y.toFloat(), contentRect.w.toFloat(), contentRect.h.toFloat(), 10f, shellBg, roundLeft = false, roundRight = true)

        UiDrawPrimitives.drawVerticalDivider(canvas, railRect.right, shellRect.y + 1, shellRect.h - 2, 0xFF1F2739.toInt())

        val shellInteractive = activeLayer == UiClickLayer.COLUMNS ||
            activeLayer == UiClickLayer.MODULES_OVERLAY ||
            activeLayer == UiClickLayer.DEV_CONSOLE
        val sMouseX = if (shellInteractive) mouseX else -9999
        val sMouseY = if (shellInteractive) mouseY else -9999

        // Cache category rows ONCE per frame across all categories
        val rowsByCat = linkedMapOf<FeatureCategory, List<CatalogFeatureRow>>()
        for (cat in FeatureCategory.entries) {
            rowsByCat[cat] = controller.rowsForCategory(cat)
        }

        // Render Left Navigation Rail
        renderSidebarRail(
            canvas = canvas,
            railRect = railRect,
            rowsByCat = rowsByCat,
            tokens = tokens,
            mouseX = sMouseX,
            mouseY = sMouseY,
            interactive = shellInteractive,
        )

        // Render active Main Pane view (100% opaque, zero bleed-through!)
        when {
            controller.modulesOverlayOpen -> {
                val modInteractive = activeLayer == UiClickLayer.MODULES_OVERLAY
                renderModulesPane(
                    canvas = canvas,
                    pane = contentRect,
                    tokens = tokens,
                    mouseX = if (modInteractive) mouseX else -9999,
                    mouseY = if (modInteractive) mouseY else -9999,
                    interactive = modInteractive,
                )
            }
            controller.devConsoleOpen && devController != null -> {
                val devInteractive = activeLayer == UiClickLayer.DEV_CONSOLE
                renderDevConsolePane(
                    canvas = canvas,
                    pane = contentRect,
                    devCtrl = devController,
                    tokens = tokens,
                    mouseX = if (devInteractive) mouseX else -9999,
                    mouseY = if (devInteractive) mouseY else -9999,
                    interactive = devInteractive,
                )
            }
            controller.themeViewOpen -> {
                val themeInteractive = activeLayer == UiClickLayer.COLUMNS
                renderThemeStudioPane(
                    canvas = canvas,
                    pane = contentRect,
                    tokens = tokens,
                    mouseX = if (themeInteractive) mouseX else -9999,
                    mouseY = if (themeInteractive) mouseY else -9999,
                    interactive = themeInteractive,
                )
            }
            controller.expandedFeatureKey != null -> {
                val (modId, featId) = controller.expandedFeatureKey!!
                val inspInteractive = activeLayer == UiClickLayer.COLUMNS
                renderFeatureInspectorPane(
                    canvas = canvas,
                    pane = contentRect,
                    moduleId = modId,
                    featureId = featId,
                    tokens = tokens,
                    mouseX = if (inspInteractive) mouseX else -9999,
                    mouseY = if (inspInteractive) mouseY else -9999,
                    interactive = inspInteractive,
                )
            }
            else -> {
                val gridInteractive = activeLayer == UiClickLayer.COLUMNS
                renderFeatureGridPane(
                    canvas = canvas,
                    pane = contentRect,
                    rowsByCat = rowsByCat,
                    tokens = tokens,
                    mouseX = if (gridInteractive) mouseX else -9999,
                    mouseY = if (gridInteractive) mouseY else -9999,
                    interactive = gridInteractive,
                )
            }
        }

        // Outer crisp window hairline border
        UiDrawPrimitives.strokeRoundedRect(canvas, shellRect.x.toFloat(), shellRect.y.toFloat(), shellRect.w.toFloat(), shellRect.h.toFloat(), 10f, borderCol, 1f)

        // 2a. Profile Switcher Popover
        if (controller.profilePopoverOpen) {
            val profInteractive = activeLayer == UiClickLayer.PROFILE_POPOVER
            if (profInteractive) {
                clickRegions.add(
                    ClickRegion(
                        rect = UiRect(0, 0, viewportWidth, viewportHeight),
                        onLeft = { controller.profilePopoverOpen = false },
                        onRight = { controller.profilePopoverOpen = false },
                    )
                )
            }
            renderProfilePopover(
                canvas = canvas,
                anchorX = railRect.x + 12,
                anchorY = railRect.y + 72,
                width = (railRect.w - 24).coerceAtLeast(136),
                tokens = tokens,
                viewportHeight = viewportHeight,
                mouseX = if (profInteractive) mouseX else -9999,
                mouseY = if (profInteractive) mouseY else -9999,
                interactive = profInteractive,
            )
        }

        // 2b. Floating Dropdown Popover (scrollable, flips cleanly!)
        controller.dropdownPopover?.let { drop ->
            val dropInteractive = activeLayer == UiClickLayer.DROPDOWN_POPOVER
            if (dropInteractive) {
                clickRegions.add(
                    ClickRegion(
                        rect = UiRect(0, 0, viewportWidth, viewportHeight),
                        onLeft = { controller.dropdownPopover = null },
                        onRight = { controller.dropdownPopover = null },
                    )
                )
            }
            renderDropdownPopover(
                canvas = canvas,
                popover = drop,
                tokens = tokens,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                mouseX = if (dropInteractive) mouseX else -9999,
                mouseY = if (dropInteractive) mouseY else -9999,
                interactive = dropInteractive,
            )
        }

        // 2c. Floating HSV + Alpha + Hex Color Picker Popover
        controller.colorPickerPopover?.let { picker ->
            val pickInteractive = activeLayer == UiClickLayer.COLOR_PICKER
            if (pickInteractive) {
                clickRegions.add(
                    ClickRegion(
                        rect = UiRect(0, 0, viewportWidth, viewportHeight),
                        onLeft = {
                            controller.commitColorPickerHex()
                            controller.closeColorPicker()
                        },
                        onRight = {
                            controller.commitColorPickerHex()
                            controller.closeColorPicker()
                        },
                    )
                )
            }
            renderColorPickerPopover(
                canvas = canvas,
                picker = picker,
                tokens = tokens,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                mouseX = if (pickInteractive) mouseX else -9999,
                mouseY = if (pickInteractive) mouseY else -9999,
                interactive = pickInteractive,
            )
        }

        // 2d. Provider Swap Popover
        controller.providerPopover?.let { popover ->
            val popInteractive = activeLayer == UiClickLayer.PROVIDER_POPOVER
            if (popInteractive) {
                clickRegions.add(
                    ClickRegion(
                        rect = UiRect(0, 0, viewportWidth, viewportHeight),
                        onLeft = { controller.providerPopover = null },
                        onRight = { controller.providerPopover = null },
                    )
                )
            }
            renderProviderPopover(
                canvas = canvas,
                popover = popover,
                tokens = tokens,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                mouseX = if (popInteractive) mouseX else -9999,
                mouseY = if (popInteractive) mouseY else -9999,
                interactive = popInteractive,
            )
        }

        // 3. Dwell-delayed Floating Tooltip (380ms dwell, anchored outside hovered card!)
        val tip = pendingTooltip
        if (tip != null && controller.activeDrag == null && modalController.activeModal == null) {
            val now = System.currentTimeMillis()
            if (hoverKey != tip.key) {
                hoverKey = tip.key
                hoverStartMs = now
            }
            if (now - hoverStartMs >= TOOLTIP_DWELL_MS) {
                UiDrawPrimitives.drawTooltip(
                    canvas = canvas,
                    title = tip.title,
                    subtitle = tip.subtitle,
                    bodyLines = tip.bodyLines,
                    hint = tip.hint,
                    mouseX = mouseX,
                    mouseY = mouseY,
                    viewportWidth = viewportWidth,
                    viewportHeight = viewportHeight,
                    accentArgb = tokens.accentColor,
                    avoidRect = tip.avoidRect,
                )
            }
        } else {
            hoverKey = null
        }

        // 4. Security Modal Overlays (heavy blur + opaque dim scrim -> zero bleed!)
        modalController.activeModal?.let { modal ->
            canvas.blurBackdrop()
            canvas.fillRect(0, 0, viewportWidth, viewportHeight, 0xC405070E.toInt())
            clickRegions.add(ClickRegion(UiRect(0, 0, viewportWidth, viewportHeight)))
            renderSecurityModal(
                canvas = canvas,
                modal = modal,
                tokens = tokens,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                mouseX = mouseX,
                mouseY = mouseY,
            )
        }
    }

    fun handleMouseClicked(mouseX: Double, mouseY: Double, button: Int): Boolean {
        lastMouseX = mouseX.roundToInt()
        lastMouseY = mouseY.roundToInt()

        val prevTextEdit = controller.activeTextEdit
        val prevHexFocused = controller.colorPickerPopover?.hexFocused == true
        searchFocused = false
        modulesController.searchFocused = false

        var clickedRegion: ClickRegion? = null
        for (region in clickRegions.asReversed()) {
            if (region.contains(mouseX, mouseY)) {
                clickedRegion = region
                break
            }
        }

        // Always commit any active inline text edit if clicking outside its own edit box (or on right-click reset!),
        // EXCEPT "+ New Profile" draft which cancels cleanly on outside click (never creates half-typed profiles!)
        val keepEdit = button == 0 && clickedRegion?.keepsActiveTextEdit == true
        if (prevTextEdit != null && !keepEdit) {
            if (prevTextEdit.isNewProfileDraft) {
                controller.cancelTextEdit()
            } else {
                controller.commitTextEdit()
            }
        }
        if (prevHexFocused && !keepEdit) {
            controller.commitColorPickerHex()
        }
        if (clickedRegion?.keepsModuleConfirm != true) {
            modulesController.clearPendingConfirmations()
        }
        if (clickedRegion?.keepsProfileConfirm != true) {
            controller.clearPendingDeleteProfile()
        }

        if (clickedRegion != null) {
            if (button == 0) clickedRegion.onLeft() else if (button == 1) clickedRegion.onRight()
            return true
        }
        return false
    }

    fun handleMouseDragged(mouseX: Double, mouseY: Double, viewportWidth: Int, viewportHeight: Int): Boolean {
        lastMouseX = mouseX.roundToInt()
        lastMouseY = mouseY.roundToInt()
        return controller.updateActiveDrag(mouseX, mouseY, viewportWidth, viewportHeight)
    }

    fun handleMouseReleased() {
        controller.endActiveDrag()
    }

    fun handleMouseScrolled(mouseX: Double, mouseY: Double, deltaY: Double): Boolean {
        if (modalController.activeModal != null) return true
        if (controller.profilePopoverOpen) return controller.scrollProfilePopover(deltaY)
        if (controller.providerPopover != null) return true
        if (controller.colorPickerPopover != null) return true
        if (controller.dropdownPopover != null) {
            return controller.scrollDropdown(deltaY)
        }
        for (zone in scrollZones.asReversed()) {
            if (zone.rect.contains(mouseX, mouseY)) {
                return zone.onScroll(deltaY)
            }
        }
        return false
    }

    private fun setTooltip(
        key: String,
        title: String,
        subtitle: String? = null,
        bodyLines: List<String> = emptyList(),
        hint: String? = null,
        avoidRect: UiRect? = null,
    ) {
        pendingTooltip = PendingTooltip(key, title, subtitle, bodyLines, hint, avoidRect)
    }

    // =========================================================================
    // Left Navigation Rail
    // =========================================================================

    private fun renderSidebarRail(
        canvas: UiCanvas,
        railRect: UiRect,
        rowsByCat: Map<FeatureCategory, List<CatalogFeatureRow>>,
        tokens: UiThemeTokens,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val pad = 12
        val innerX = railRect.x + pad
        val innerW = railRect.w - pad * 2
        val compactRail = railRect.h < 360
        val rowH = if (railRect.h < 300) 20 else if (compactRail) 22 else 24
        val rowStride = rowH + 2

        // 1. Brand header (24x24 virtual = exact 48x48 physical 1:1 logo)
        val brandY = railRect.y + if (compactRail) 8 else 12
        val logoSize = 24
        UiDrawPrimitives.drawStrataEmblem(canvas, innerX.toFloat(), brandY.toFloat(), logoSize.toFloat())
        canvas.drawStyledText("Strata", (innerX + logoSize + 6).toFloat(), (brandY + (logoSize - canvas.lineHeight(1.10f)) / 2f + 1f), 0xFFF8FAFC.toInt(), 1.10f, bold = true)
        val verW = canvas.measureText(runningMcVersion, 0.78f) + 8
        val verX = innerX + innerW - verW
        val verY = brandY + (logoSize - 14) / 2
        UiDrawPrimitives.fillRoundedRect(canvas, verX.toFloat(), verY.toFloat(), verW.toFloat(), 14f, 4f, 0xFF171D2B.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, verX.toFloat(), verY.toFloat(), verW.toFloat(), 14f, 4f, 0xFF28334A.toInt(), 1f)
        canvas.drawText(runningMcVersion, (verX + 4).toFloat(), (verY + (14 - canvas.lineHeight(0.78f)) / 2f), 0xFF8C9BB5.toInt(), 0.78f)

        // 2. Profile selector card
        val profY = brandY + if (compactRail) 28 else 32
        val profH = if (compactRail) 22 else 24
        val profRect = UiRect(innerX, profY, innerW, profH)
        val profHov = interactive && profRect.contains(mouseX.toDouble(), mouseY.toDouble())
        val profBg = if (controller.profilePopoverOpen || profHov) 0xFF1A2233.toInt() else 0xFF131824.toInt()
        UiDrawPrimitives.fillRoundedRect(canvas, profRect.x.toFloat(), profRect.y.toFloat(), profRect.w.toFloat(), profRect.h.toFloat(), 6f, profBg)
        UiDrawPrimitives.strokeRoundedRect(
            canvas, profRect.x.toFloat(), profRect.y.toFloat(), profRect.w.toFloat(), profRect.h.toFloat(), 6f,
            if (controller.profilePopoverOpen) tokens.accentColor else 0xFF263046.toInt(), 1f,
        )
        canvas.drawText("Profile", (profRect.x + 8).toFloat(), profRect.y + (profRect.h - canvas.lineHeight(0.80f)) / 2f, 0xFF7B88A1.toInt(), 0.80f)
        val profName = controller.runtime.activeProfileName
        val profNameW = canvas.measureStyledText(profName, 0.88f, bold = true)
        UiDrawPrimitives.drawTextTruncated(
            canvas, profName, (profRect.right - 20 - min(profNameW, innerW - 60)).toFloat(), profRect.y + (profRect.h - canvas.lineHeight(0.88f)) / 2f,
            (innerW - 60).coerceAtLeast(32), 0xFFF1F5FB.toInt(), 0.88f, bold = true,
        )
        UiDrawPrimitives.drawChevron(canvas, (profRect.right - 10).toFloat(), profRect.centerY.toFloat(), controller.profilePopoverOpen, 0xFF8D9AB2.toInt())
        if (interactive) {
            if (profHov) {
                setTooltip("dock-profile", "Active Profile: $profName", bodyLines = listOf("Click to switch, create, or delete Strata profiles."), avoidRect = railRect)
            }
            clickRegions.add(ClickRegion(profRect, onLeft = {
                controller.closePopovers()
                controller.profilePopoverOpen = !controller.profilePopoverOpen
            }))
        }

        val dividerY = profRect.bottom + if (compactRail) 6 else 8
        UiDrawPrimitives.drawHorizontalDivider(canvas, innerX, dividerY, innerW, 0xFF1C2333.toInt())

        // 3. Pin bottom Workspace footer FIRST so it NEVER overflows off-screen on 720p, 854x480, or 7-category layouts!
        val bottomToolsH = 4 * rowStride + 14
        val toolsTopY = (railRect.bottom - bottomToolsH - 8).coerceAtLeast(dividerY + 34)

        // 4. Scrollable Categories section bounded cleanly above the pinned Workspace footer
        val catHeaderY = dividerY + if (compactRail) 6 else 8
        canvas.drawStyledText("CATEGORIES", (innerX + 4).toFloat(), catHeaderY.toFloat(), 0xFF66738C.toInt(), 0.74f, bold = true)
        val catListTop = catHeaderY + 13
        val catListBottom = (toolsTopY - 10).coerceAtLeast(catListTop + rowH)
        val catListRect = UiRect(innerX, catListTop, innerW, catListBottom - catListTop)

        val inFeatureBrowser = !controller.modulesOverlayOpen && !controller.devConsoleOpen && !controller.themeViewOpen
        val totalFeatures = rowsByCat.values.sumOf { it.size }
        val totalEnabled = rowsByCat.values.sumOf { list -> list.count { it.enabled } }

        val catOrder = listOf(
            FeatureCategory.GENERAL,
            FeatureCategory.DUNGEONS,
            FeatureCategory.KUUDRA,
            FeatureCategory.SLAYERS,
            FeatureCategory.ECONOMY_HUD,
            FeatureCategory.FARMING,
            FeatureCategory.MINING,
        )
        val visibleCats = catOrder.filter { cat ->
            val rows = rowsByCat[cat].orEmpty()
            rows.isNotEmpty() || controller.selectedCategory == cat
        }
        val catContentH = (1 + visibleCats.size) * rowStride
        controller.sidebarMaxScroll = (catContentH - catListRect.h).coerceAtLeast(0)
        controller.sidebarScrollOffset = controller.sidebarScrollOffset.coerceIn(0, controller.sidebarMaxScroll)
        val catItemW = if (controller.sidebarMaxScroll > 0) innerW - 7 else innerW
        if (interactive && controller.sidebarMaxScroll > 0) {
            scrollZones.add(ScrollZone(catListRect) { delta -> controller.scrollSidebar(delta) })
        }

        canvas.pushScissor(railRect.x + 2, catListRect.y, railRect.w - 4, catListRect.h)
        var cy = catListRect.y - controller.sidebarScrollOffset

        // "All Features" item
        renderRailNavItem(
            canvas = canvas,
            rect = UiRect(innerX, cy, catItemW, rowH),
            clipRect = catListRect,
            label = "All Features",
            badge = "$totalEnabled/$totalFeatures",
            selected = inFeatureBrowser && controller.selectedCategory == null && controller.moduleFilterId == null,
            tokens = tokens,
            mouseX = mouseX,
            mouseY = mouseY,
            interactive = interactive,
            onClick = {
                controller.modulesOverlayOpen = false
                controller.devConsoleOpen = false
                controller.themeViewOpen = false
                controller.expandedFeatureKey = null
                controller.selectedCategory = null
                controller.moduleFilterId = null
                controller.mainScrollOffset = 0
            },
        )
        cy += rowStride

        for (cat in visibleCats) {
            val rows = rowsByCat[cat].orEmpty()
            val enabledCnt = rows.count { it.enabled }
            val selected = inFeatureBrowser && controller.selectedCategory == cat && controller.moduleFilterId == null
            renderRailNavItem(
                canvas = canvas,
                rect = UiRect(innerX, cy, catItemW, rowH),
                clipRect = catListRect,
                label = categoryDisplayName(cat),
                badge = "$enabledCnt/${rows.size}",
                selected = selected,
                tokens = tokens,
                mouseX = mouseX,
                mouseY = mouseY,
                interactive = interactive,
                onClick = {
                    controller.modulesOverlayOpen = false
                    controller.devConsoleOpen = false
                    controller.themeViewOpen = false
                    controller.expandedFeatureKey = null
                    controller.selectedCategory = cat
                    controller.moduleFilterId = null
                    controller.mainScrollOffset = 0
                },
            )
            cy += rowStride
        }
        canvas.popScissor()

        if (controller.sidebarMaxScroll > 0) {
            renderInteractiveScrollbar(
                canvas = canvas,
                x = catListRect.right - 3,
                y = catListRect.y + 1,
                trackHeight = catListRect.h - 2,
                scrollOffset = controller.sidebarScrollOffset,
                maxScroll = controller.sidebarMaxScroll,
                contentHeight = catContentH,
                accentArgb = tokens.accentColor,
                interactive = interactive,
            ) { next -> controller.sidebarScrollOffset = next }
        }

        // 5. Pinned Bottom Workspace tools
        UiDrawPrimitives.drawHorizontalDivider(canvas, innerX, toolsTopY - 7, innerW, 0xFF1C2333.toInt())
        canvas.drawStyledText("WORKSPACE", (innerX + 4).toFloat(), toolsTopY.toFloat(), 0xFF66738C.toInt(), 0.74f, bold = true)

        var ty = toolsTopY + 13
        val installedCount = modulesController.totalInstalledCount()
        renderRailNavItem(
            canvas = canvas,
            rect = UiRect(innerX, ty, innerW, rowH),
            label = "Modules",
            badge = "$installedCount",
            selected = controller.modulesOverlayOpen,
            tokens = tokens,
            mouseX = mouseX,
            mouseY = mouseY,
            interactive = interactive,
            onClick = {
                controller.closePopovers()
                controller.devConsoleOpen = false
                controller.themeViewOpen = false
                controller.modulesOverlayOpen = !controller.modulesOverlayOpen
                modulesController.searchFocused = false
            },
        )
        ty += rowStride

        renderRailNavItem(
            canvas = canvas,
            rect = UiRect(innerX, ty, innerW, rowH),
            label = "HUD Editor",
            badge = "${controller.runtime.registeredHudWidgets().size}",
            selected = false,
            tokens = tokens,
            mouseX = mouseX,
            mouseY = mouseY,
            interactive = interactive,
            onClick = {
                controller.closePopovers()
                controller.cancelTransientEditors()
                onOpenHudEditor()
            },
        )
        ty += rowStride

        renderRailNavItem(
            canvas = canvas,
            rect = UiRect(innerX, ty, innerW, rowH),
            label = "Theme & Scale",
            badge = controller.scaleDisplayLabel(),
            selected = controller.themeViewOpen,
            tokens = tokens,
            mouseX = mouseX,
            mouseY = mouseY,
            interactive = interactive,
            onClick = {
                controller.closePopovers()
                controller.modulesOverlayOpen = false
                controller.devConsoleOpen = false
                controller.expandedFeatureKey = null
                controller.themeViewOpen = !controller.themeViewOpen
            },
        )
        ty += rowStride

        val crashedTotal = controller.runtime.loadedModules().sumOf { mod ->
            mod.featuresById.keys.count { fid -> controller.runtime.featureState(mod.manifest.id, fid) == LifecycleState.CRASHED_PAUSED }
        }
        renderRailNavItem(
            canvas = canvas,
            rect = UiRect(innerX, ty, innerW, rowH),
            label = "Dev & Profiler",
            badge = if (crashedTotal > 0) "$crashedTotal err" else if (controller.devOverlayVisible) "HUD on" else null,
            badgeAlert = crashedTotal > 0,
            selected = controller.devConsoleOpen,
            tokens = tokens,
            mouseX = mouseX,
            mouseY = mouseY,
            interactive = interactive,
            onClick = {
                controller.closePopovers()
                controller.modulesOverlayOpen = false
                controller.themeViewOpen = false
                controller.devConsoleOpen = !controller.devConsoleOpen
            },
        )
    }

    private fun renderRailNavItem(
        canvas: UiCanvas,
        rect: UiRect,
        label: String,
        badge: String?,
        selected: Boolean,
        tokens: UiThemeTokens,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
        badgeAlert: Boolean = false,
        clipRect: UiRect? = null,
        onClick: () -> Unit,
    ) {
        val hitRect = if (clipRect != null) intersectRect(rect, clipRect) else rect
        if (clipRect != null && hitRect == null) return
        val hovered = interactive && hitRect != null && hitRect.contains(mouseX.toDouble(), mouseY.toDouble())
        val bg = when {
            selected -> UiDrawPrimitives.blendOver(0xFF182235.toInt(), tokens.accentColor and 0x00FFFFFF, 0.20)
            hovered -> 0xFF151C2A.toInt()
            else -> 0x00000000
        }
        if (bg != 0) {
            UiDrawPrimitives.fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 6f, bg)
        }
        if (selected) {
            UiDrawPrimitives.fillRoundedRect(canvas, (rect.x + 1).toFloat(), (rect.y + 4).toFloat(), 2.5f, (rect.h - 8).coerceAtLeast(6).toFloat(), 1.25f, tokens.accentColor)
        }

        val badgeW = if (badge != null) canvas.measureText(badge, 0.78f) + 10 else 0
        if (badge != null) {
            val bx = rect.right - badgeW - 4
            val by = rect.y + (rect.h - 14) / 2
            val bBg = when {
                badgeAlert -> 0x38F85149
                selected -> UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.24)
                else -> 0xFF171D2B.toInt()
            }
            val bFg = when {
                badgeAlert -> tokens.semanticCrashRed
                selected -> 0xFFF4F8FF.toInt()
                else -> 0xFF7D8AA4.toInt()
            }
            UiDrawPrimitives.fillRoundedRect(canvas, bx.toFloat(), by.toFloat(), badgeW.toFloat(), 14f, 4f, bBg)
            val tw = canvas.measureText(badge, 0.78f)
            canvas.drawText(badge, (bx + (badgeW - tw) / 2).toFloat(), by + (14 - canvas.lineHeight(0.78f)) / 2f, bFg, 0.78f)
        }

        val textY = rect.y + (rect.h - canvas.lineHeight(0.92f)) / 2f
        UiDrawPrimitives.drawTextTruncated(
            canvas = canvas,
            text = label,
            x = (rect.x + 9).toFloat(),
            y = textY,
            maxWidth = (rect.w - badgeW - 18).coerceAtLeast(36),
            argb = if (selected) 0xFFF8FAFC.toInt() else if (hovered) 0xFFE2E8F4.toInt() else 0xFFA4B0C6.toInt(),
            scale = 0.92f,
            bold = selected,
        )

        if (interactive && hitRect != null) {
            clickRegions.add(ClickRegion(hitRect, onLeft = onClick))
        }
    }

    // =========================================================================
    // View A: Responsive 2-Column Feature Card Grid
    // =========================================================================

    private fun renderFeatureGridPane(
        canvas: UiCanvas,
        pane: UiRect,
        rowsByCat: Map<FeatureCategory, List<CatalogFeatureRow>>,
        tokens: UiThemeTokens,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val pad = 16
        val innerX = pane.x + pad
        val innerW = pane.w - pad * 2

        // 1. Top Search & Filter Bar
        val topY = pane.y + 14
        val filterW = 144
        val searchW = (innerW - filterW - 10).coerceAtLeast(130)
        val searchRect = UiRect(innerX, topY, searchW, 26)
        val searchHov = interactive && searchRect.contains(mouseX.toDouble(), mouseY.toDouble())
        val searchBorder = when {
            searchFocused -> tokens.accentColor
            searchHov -> 0xFF3E4B68.toInt()
            else -> 0xFF242D42.toInt()
        }
        UiDrawPrimitives.fillRoundedRect(canvas, searchRect.x.toFloat(), searchRect.y.toFloat(), searchRect.w.toFloat(), searchRect.h.toFloat(), 6f, 0xFF0C1018.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, searchRect.x.toFloat(), searchRect.y.toFloat(), searchRect.w.toFloat(), searchRect.h.toFloat(), 6f, searchBorder, 1f)
        UiDrawPrimitives.drawSearchIcon(canvas, (searchRect.x + 11).toFloat(), searchRect.centerY.toFloat(), if (searchFocused) tokens.accentColor else 0xFF717F9B.toInt())

        val q = controller.searchQuery
        val activeRows = controller.activeCatalogRows()
        val showCursor = searchFocused && ((cursorBlinkFrame / 18L) % 2L == 0L)
        val displayQ = if (q.isEmpty() && !searchFocused) "Search Strata features, settings, keybinds..." else "$q${if (showCursor) "|" else ""}"
        val qColor = if (q.isEmpty() && !searchFocused) 0xFF66748E.toInt() else 0xFFF4F7FC.toInt()

        var rightSearchReserve = 8
        if (q.isNotEmpty()) {
            val clearRect = UiRect(searchRect.right - 22, searchRect.y + 4, 18, 18)
            val clearHov = interactive && clearRect.contains(mouseX.toDouble(), mouseY.toDouble())
            if (clearHov) UiDrawPrimitives.fillRoundedRect(canvas, clearRect.x.toFloat(), clearRect.y.toFloat(), 18f, 18f, 4f, 0x22FFFFFF)
            UiDrawPrimitives.drawCloseIcon(canvas, clearRect.centerX.toFloat(), clearRect.centerY.toFloat(), 3f, if (clearHov) 0xFFF4F7FC.toInt() else 0xFF8C98B2.toInt())
            if (interactive) {
                clickRegions.add(ClickRegion(clearRect, onLeft = {
                    controller.searchQuery = ""
                    controller.mainScrollOffset = 0
                    searchFocused = false
                }))
            }
            val matchCount = activeRows.size
            val badgeTxt = "$matchCount"
            val bw = canvas.measureText(badgeTxt, 0.78f) + 10
            val bx = clearRect.x - bw - 4
            UiDrawPrimitives.fillRoundedRect(canvas, bx.toFloat(), (searchRect.y + 5).toFloat(), bw.toFloat(), 16f, 4f, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.24))
            canvas.drawText(badgeTxt, (bx + 5).toFloat(), (searchRect.y + 9).toFloat(), tokens.accentColor, 0.78f)
            rightSearchReserve = searchRect.right - bx + 6
        } else {
            val slashRect = UiRect(searchRect.right - 22, searchRect.y + 5, 16, 16)
            UiDrawPrimitives.fillRoundedRect(canvas, slashRect.x.toFloat(), slashRect.y.toFloat(), 16f, 16f, 3.5f, 0xFF171D2B.toInt())
            canvas.drawText("/", (slashRect.x + 6).toFloat(), (slashRect.y + 4).toFloat(), 0xFF67758F.toInt(), 0.80f)
            rightSearchReserve = 26
        }
        UiDrawPrimitives.drawTextTruncated(
            canvas, displayQ, (searchRect.x + 24).toFloat(), searchRect.y + (searchRect.h - canvas.lineHeight(0.90f)) / 2f,
            (searchRect.w - 24 - rightSearchReserve).coerceAtLeast(30), qColor, 0.90f,
        )
        if (interactive) {
            clickRegions.add(ClickRegion(UiRect(searchRect.x, searchRect.y, (searchRect.w - if (q.isNotEmpty()) 24 else 0).coerceAtLeast(20), searchRect.h), onLeft = {
                searchFocused = true
            }))
        }

        // Filter segmented pills (All / On / HUD)
        val segX = searchRect.right + 10
        val segRect = UiRect(segX, topY, filterW, 26)
        UiDrawPrimitives.fillRoundedRect(canvas, segRect.x.toFloat(), segRect.y.toFloat(), segRect.w.toFloat(), segRect.h.toFloat(), 6f, 0xFF0C1018.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, segRect.x.toFloat(), segRect.y.toFloat(), segRect.w.toFloat(), segRect.h.toFloat(), 6f, 0xFF222B3E.toInt(), 1f)
        val filters = listOf(FeatureListFilter.ALL to "All", FeatureListFilter.ENABLED to "On", FeatureListFilter.HUD to "HUD")
        val pillW = (segRect.w - 6) / 3
        filters.forEachIndexed { idx, (filter, lbl) ->
            val pr = UiRect(segRect.x + 3 + idx * pillW, segRect.y + 3, pillW, segRect.h - 6)
            val active = controller.featureFilter == filter
            val hov = interactive && pr.contains(mouseX.toDouble(), mouseY.toDouble())
            if (active) {
                UiDrawPrimitives.fillRoundedRect(canvas, pr.x.toFloat(), pr.y.toFloat(), pr.w.toFloat(), pr.h.toFloat(), 4.5f, tokens.accentColor)
            } else if (hov) {
                UiDrawPrimitives.fillRoundedRect(canvas, pr.x.toFloat(), pr.y.toFloat(), pr.w.toFloat(), pr.h.toFloat(), 4.5f, 0x18FFFFFF)
            }
            val tw = canvas.measureStyledText(lbl, 0.82f, bold = active)
            canvas.drawStyledText(
                lbl, (pr.x + (pr.w - tw) / 2).toFloat(), pr.y + (pr.h - canvas.lineHeight(0.82f)) / 2f,
                if (active) 0xFFFFFFFF.toInt() else 0xFF96A3BA.toInt(), 0.82f, bold = active,
            )
            if (interactive) {
                clickRegions.add(ClickRegion(pr, onLeft = {
                    controller.featureFilter = filter
                    controller.mainScrollOffset = 0
                }))
            }
        }

        // 2. Section Heading Row
        val headY = topY + 34
        val heading = when {
            controller.searchQuery.isNotBlank() -> "Search Results (${activeRows.size})"
            controller.moduleFilterId != null -> {
                val modName = controller.runtime.getModule(controller.moduleFilterId!!)?.manifest?.name ?: controller.moduleFilterId!!
                "$modName (${activeRows.size})"
            }
            controller.selectedCategory != null -> "${categoryDisplayName(controller.selectedCategory!!)} (${activeRows.size})"
            else -> "All Features (${activeRows.size})"
        }
        canvas.drawStyledText(heading, innerX.toFloat(), headY.toFloat(), 0xFFF1F5FB.toInt(), 1.02f, bold = true)

        if (controller.moduleFilterId != null) {
            val clearChipW = 84
            val chipRect = UiRect(innerX + innerW - clearChipW, headY - 2, clearChipW, 18)
            val hov = interactive && chipRect.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.fillRoundedRect(canvas, chipRect.x.toFloat(), chipRect.y.toFloat(), chipRect.w.toFloat(), chipRect.h.toFloat(), 4.5f, if (hov) 0xFF243048.toInt() else 0xFF182032.toInt())
            val txt = "Clear filter ×"
            val tw = canvas.measureText(txt, 0.78f)
            canvas.drawText(txt, (chipRect.x + (chipRect.w - tw) / 2).toFloat(), (chipRect.y + 4).toFloat(), tokens.accentColor, 0.78f)
            if (interactive) {
                clickRegions.add(ClickRegion(chipRect, onLeft = {
                    controller.moduleFilterId = null
                    controller.mainScrollOffset = 0
                }))
            }
        } else {
            val enabledShown = activeRows.count { it.enabled }
            val subTxt = "$enabledShown active · Click card for settings"
            val subW = canvas.measureText(subTxt, 0.80f)
            canvas.drawText(subTxt, (innerX + innerW - subW).toFloat(), (headY + 2).toFloat(), 0xFF72809C.toInt(), 0.80f)
        }

        // 3. Scrollable 2-Column Feature Card Grid
        val listTop = headY + 22
        val listH = (pane.bottom - 12 - listTop).coerceAtLeast(40)
        val listRect = UiRect(innerX, listTop, innerW, listH)

        val cols = if (innerW >= 440) 2 else 1
        val colGap = 10
        val rowGap = 9
        val cardH = if (controller.searchQuery.isNotBlank()) 76 else 68

        val totalGridRows = (activeRows.size + cols - 1) / cols
        val contentH = if (totalGridRows == 0) 60 else totalGridRows * cardH + (totalGridRows - 1).coerceAtLeast(0) * rowGap + 8
        controller.mainMaxScroll = (contentH - listH).coerceAtLeast(0)
        controller.mainScrollOffset = controller.mainScrollOffset.coerceIn(0, controller.mainMaxScroll)

        val scrollbarReserve = if (controller.mainMaxScroll > 0) 10 else 0
        val usableW = innerW - scrollbarReserve
        val cardW = (usableW - colGap * (cols - 1)) / cols

        if (interactive) {
            scrollZones.add(ScrollZone(listRect) { delta -> controller.scrollMain(delta) })
        }

        // Expand horizontal scissor to pane padding so vertical scrolling never clips card side borders at fractional scales
        canvas.pushScissor(pane.x + 4, listRect.y, pane.w - 8, listRect.h)
        if (activeRows.isEmpty()) {
            val emptyMsg = when {
                controller.searchQuery.isNotBlank() -> "No features match '${controller.searchQuery}'."
                controller.featureFilter == FeatureListFilter.ENABLED -> "No features enabled in this view yet."
                controller.featureFilter == FeatureListFilter.HUD -> "No HUD widgets in this category."
                else -> "No features installed in this category."
            }
            val ew = canvas.measureText(emptyMsg, 0.92f)
            canvas.drawText(emptyMsg, (listRect.centerX - ew / 2).toFloat(), (listRect.y + 28).toFloat(), 0xFF7B88A3.toInt(), 0.92f)
        } else {
            activeRows.forEachIndexed { idx, row ->
                val r = idx / cols
                val c = idx % cols
                val cx = listRect.x + c * (cardW + colGap)
                val cy = listRect.y + r * (cardH + rowGap) - controller.mainScrollOffset
                if (cy + cardH < listRect.y - 4 || cy > listRect.bottom + 4) return@forEachIndexed

                renderFeatureCard(
                    canvas = canvas,
                    rect = UiRect(cx, cy, cardW, cardH),
                    clipRect = listRect,
                    row = row,
                    tokens = tokens,
                    mouseX = mouseX,
                    mouseY = mouseY,
                    interactive = interactive,
                )
            }
        }
        canvas.popScissor()

        // Top and bottom subtle overflow fades so scrolled cards never look brutally chopped
        val edgeFade = fadeEdgeArgb()
        if (controller.mainScrollOffset > 0) {
            canvas.fillGradient(listRect.x, listRect.y, usableW, 14, edgeFade, 0x0010141E)
        }
        if (controller.mainScrollOffset < controller.mainMaxScroll) {
            canvas.fillGradient(listRect.x, listRect.bottom - 18, usableW, 18, 0x0010141E, edgeFade)
        }

        renderInteractiveScrollbar(
            canvas = canvas,
            x = listRect.right - 5,
            y = listRect.y + 2,
            trackHeight = listRect.h - 4,
            scrollOffset = controller.mainScrollOffset,
            maxScroll = controller.mainMaxScroll,
            contentHeight = contentH,
            accentArgb = tokens.accentColor,
            interactive = interactive,
        ) { next -> controller.mainScrollOffset = next }
    }

    private fun renderFeatureCard(
        canvas: UiCanvas,
        rect: UiRect,
        clipRect: UiRect,
        row: CatalogFeatureRow,
        tokens: UiThemeTokens,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val visibleRect = intersectRect(rect, clipRect)
        val hovered = interactive && visibleRect != null && visibleRect.contains(mouseX.toDouble(), mouseY.toDouble())
        val baseCardBg = if (row.enabled) {
            UiDrawPrimitives.blendOver(0xFF161D2B.toInt(), tokens.accentColor and 0x00FFFFFF, 0.08)
        } else {
            0xFF141925.toInt()
        }
        val cardBg = cardSurface(if (hovered) UiDrawPrimitives.blendOver(baseCardBg, 0xFFFFFF, 0.05) else baseCardBg)
        val cardBorder = when {
            hovered -> UiDrawPrimitives.blendOver(0xFF3A4966.toInt(), tokens.accentColor and 0x00FFFFFF, if (row.enabled) 0.45 else 0.15)
            row.enabled -> UiDrawPrimitives.blendOver(0xFF28354E.toInt(), tokens.accentColor and 0x00FFFFFF, 0.35)
            else -> 0xFF21293B.toInt()
        }

        UiDrawPrimitives.fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 7f, cardBg)
        UiDrawPrimitives.strokeRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 7f, cardBorder, 1f)
        if (row.enabled) {
            UiDrawPrimitives.fillRoundedRect(canvas, (rect.x + 1).toFloat(), (rect.y + 8).toFloat(), 2.5f, (rect.h - 16).toFloat(), 1.25f, tokens.accentColor)
        }

        // Top-right Capsule Toggle Switch (unmistakable ON/OFF!)
        val toggleW = 28
        val toggleH = 14
        val toggleRect = UiRect(rect.right - 10 - toggleW, rect.y + 10, toggleW, toggleH)
        val toggleHov = interactive && visibleRect != null && toggleRect.contains(mouseX.toDouble(), mouseY.toDouble())
        UiDrawPrimitives.drawToggleSwitch(
            canvas = canvas,
            x = toggleRect.x.toFloat(),
            y = toggleRect.y.toFloat(),
            w = toggleRect.w.toFloat(),
            h = toggleRect.h.toFloat(),
            enabled = row.enabled,
            accentArgb = tokens.accentColor,
            hovered = toggleHov,
        )

        // Optional Settings pill button next to toggle
        var rightReserve = toggleW + 16
        if (row.hasSettings && row.installedModuleId != null) {
            val gearW = 26
            val gearRect = UiRect(toggleRect.x - gearW - 6, rect.y + 9, gearW, 16)
            val gearHov = interactive && visibleRect != null && gearRect.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.fillRoundedRect(
                canvas, gearRect.x.toFloat(), gearRect.y.toFloat(), gearRect.w.toFloat(), gearRect.h.toFloat(), 4f,
                if (gearHov) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.25) else 0xFF1C2334.toInt(),
            )
            val gTxt = "Edit"
            val gw = canvas.measureText(gTxt, 0.74f)
            canvas.drawText(
                gTxt, (gearRect.x + (gearRect.w - gw) / 2).toFloat(), (gearRect.y + 4).toFloat(),
                if (gearHov) 0xFFFFFFFF.toInt() else 0xFF93A1BA.toInt(), 0.74f,
            )
            rightReserve += gearW + 8
        }

        // Row 1: Crisp Bold Feature Title with inline search match highlighting
        val titleX = rect.x + 11
        val queryStr = controller.searchQuery.trim()
        UiDrawPrimitives.drawTextTruncatedHighlighted(
            canvas = canvas,
            text = row.displayName,
            query = queryStr,
            x = titleX.toFloat(),
            y = (rect.y + 10).toFloat(),
            maxWidth = (rect.w - 14 - rightReserve).coerceAtLeast(40),
            argb = if (row.enabled) 0xFFF8FAFC.toInt() else 0xFFDCE3F0.toInt(),
            highlightArgb = tokens.accentColor,
            scale = 0.94f,
            bold = true,
        )

        // Row 2: 1-line Description (or contextual match snippet if match is in truncated tail)
        val rawDesc = row.description.ifBlank { "${row.providerLabel} · ${categoryDisplayName(row.category)}" }
        val descDisplay = if (queryStr.isNotEmpty() && !row.displayName.contains(queryStr, ignoreCase = true) && row.searchMatchSnippet != null && !row.searchMatchSnippet.startsWith("ID:")) {
            row.searchMatchSnippet
        } else {
            rawDesc
        }
        UiDrawPrimitives.drawTextTruncatedHighlighted(
            canvas = canvas,
            text = descDisplay,
            query = queryStr,
            x = titleX.toFloat(),
            y = (rect.y + 27).toFloat(),
            maxWidth = (rect.w - 22).coerceAtLeast(40),
            argb = 0xFF8C99B3.toInt(),
            highlightArgb = tokens.accentColor,
            scale = 0.80f,
        )

        // Row 3: Meta chips (Provider, Live Keybind, HUD badge, Inactive provider badge, or Styled Search Match chip)
        var chipX = titleX
        val chipY = rect.bottom - 20
        val provW = canvas.measureText(row.providerLabel, 0.74f) + 10
        UiDrawPrimitives.fillRoundedRect(canvas, chipX.toFloat(), chipY.toFloat(), provW.toFloat(), 13f, 3.5f, 0xFF1A2131.toInt())
        canvas.drawText(row.providerLabel, (chipX + 5).toFloat(), (chipY + 2.5f), 0xFF8A98B4.toInt(), 0.74f)
        chipX += provW + 5

        if (row.inactiveCanonicalProvider) {
            val altTxt = "Alt Provider"
            val altW = canvas.measureText(altTxt, 0.74f) + 10
            if (chipX + altW < rect.right - 8) {
                UiDrawPrimitives.fillRoundedRect(canvas, chipX.toFloat(), chipY.toFloat(), altW.toFloat(), 13f, 3.5f, 0x24F59E0B)
                canvas.drawText(altTxt, (chipX + 5).toFloat(), (chipY + 2.5f), 0xFFF59E0B.toInt(), 0.74f)
                chipX += altW + 5
            }
        }

        if (!row.keybindLabel.isNullOrEmpty()) {
            val kbTxt = "Key ${row.keybindLabel}"
            val kbW = canvas.measureText(kbTxt, 0.74f) + 10
            if (chipX + kbW < rect.right - 8) {
                UiDrawPrimitives.fillRoundedRect(canvas, chipX.toFloat(), chipY.toFloat(), kbW.toFloat(), 13f, 3.5f, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.16))
                canvas.drawText(kbTxt, (chipX + 5).toFloat(), (chipY + 2.5f), tokens.accentColor, 0.74f)
                chipX += kbW + 5
            }
        }

        if (row.hasHudAnchor) {
            val hudW = canvas.measureText("HUD", 0.74f) + 10
            if (chipX + hudW < rect.right - 8) {
                UiDrawPrimitives.fillRoundedRect(canvas, chipX.toFloat(), chipY.toFloat(), hudW.toFloat(), 13f, 3.5f, 0x203FB950)
                canvas.drawText("HUD", (chipX + 5).toFloat(), (chipY + 2.5f), 0xFF56D364.toInt(), 0.74f)
                chipX += hudW + 5
            }
        }

        val visibleTextMatchesQuery = queryStr.isNotEmpty() &&
            (row.displayName.contains(queryStr, ignoreCase = true) || descDisplay.contains(queryStr, ignoreCase = true))
        val matchBadgeText = when {
            queryStr.isEmpty() || visibleTextMatchesQuery -> null
            row.matchedFieldLabels.isNotEmpty() -> "Setting: ${row.matchedFieldLabels.first()}"
            row.searchMatchSnippet != null && row.searchMatchSnippet.startsWith("ID:") -> row.searchMatchSnippet
            else -> null
        }
        if (matchBadgeText != null) {
            val avail = (rect.right - 10 - chipX).coerceAtLeast(0)
            if (avail > 48) {
                val clippedMatch = UiTextUtils.truncate(matchBadgeText, avail - 10) { canvas.measureText(it, 0.72f) }
                val mw = (canvas.measureText(clippedMatch, 0.72f) + 10).coerceAtMost(avail)
                UiDrawPrimitives.fillRoundedRect(canvas, chipX.toFloat(), chipY.toFloat(), mw.toFloat(), 13f, 3.5f, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.16))
                UiDrawPrimitives.strokeRoundedRect(canvas, chipX.toFloat(), chipY.toFloat(), mw.toFloat(), 13f, 3.5f, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.42), 1f)
                canvas.drawText(clippedMatch, (chipX + 5).toFloat(), (chipY + 2.5f), UiDrawPrimitives.blendOver(tokens.accentColor, 0xFFFFFF, 0.30), 0.72f)
            }
        }

        // Dwell tooltip on Feature Card so full truncated descriptions are always readable
        if (hovered) {
            val sub = buildString {
                append(row.providerLabel)
                append(" · ")
                append(if (row.enabled) "Enabled" else "Disabled")
                if (row.inactiveCanonicalProvider) append(" · Alt provider")
            }
            val tipHint = if (row.hasSettings) "Click card for settings · Switch to toggle" else "Click to toggle"
            setTooltip(
                key = "card:${row.installedModuleId}:${row.featureId}",
                title = row.displayName,
                subtitle = sub,
                bodyLines = listOf(rawDesc),
                hint = tipHint,
                avoidRect = rect,
            )
        }

        // Click registration (Toggle switch toggles immediately; Card body/Edit opens Settings Inspector!)
        if (interactive && visibleRect != null) {
            clickRegions.add(
                ClickRegion(
                    rect = visibleRect,
                    onLeft = {
                        if (row.installedModuleId != null && row.hasSettings) {
                            controller.openFeatureInspector(row.installedModuleId, row.featureId)
                        } else {
                            val release = controller.leftClickFeature(row)
                            if (release != null) modalController.openInstallPrompt(release, row.featureId)
                        }
                    },
                    onRight = {
                        if (row.installedModuleId != null && row.hasSettings) {
                            controller.openFeatureInspector(row.installedModuleId, row.featureId)
                        } else {
                            controller.leftClickFeature(row)
                        }
                    },
                )
            )
            // Toggle hitbox registered AFTER card so clicking the switch always toggles cleanly!
            val toggleHit = intersectRect(
                UiRect(toggleRect.x - 4, toggleRect.y - 4, toggleRect.w + 8, toggleRect.h + 8),
                clipRect,
            )
            if (toggleHit != null) {
                clickRegions.add(
                    ClickRegion(
                        rect = toggleHit,
                        onLeft = {
                            val release = controller.leftClickFeature(row)
                            if (release != null) modalController.openInstallPrompt(release, row.featureId)
                        },
                    )
                )
            }
        }
    }

    // =========================================================================
    // View B: Spacious Grouped Feature Settings Inspector
    // =========================================================================

    private fun renderFeatureInspectorPane(
        canvas: UiCanvas,
        pane: UiRect,
        moduleId: String,
        featureId: String,
        tokens: UiThemeTokens,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val mod = controller.runtime.getModule(moduleId)
        val feature = mod?.featuresById?.get(featureId)
        if (mod == null || feature == null) {
            controller.expandedFeatureKey = null
            return
        }

        val pad = 16
        val innerX = pane.x + pad
        val innerW = pane.w - pad * 2
        val enabled = controller.runtime.featureState(moduleId, featureId) == LifecycleState.ENABLED
        val schema = controller.runtime.getFeatureSchema(moduleId, featureId)
        val config = controller.runtime.getFeatureConfig(moduleId, featureId)
        val matchedKeys = controller.matchingFieldKeys(moduleId, featureId)

        // 1. Sticky Inspector Header
        val headerY = pane.y + 14
        val backRect = UiRect(innerX, headerY, 56, 22)
        val backHov = interactive && backRect.contains(mouseX.toDouble(), mouseY.toDouble())
        UiDrawPrimitives.drawActionButton(
            canvas = canvas,
            rect = backRect,
            label = "← Back",
            bgArgb = if (backHov) 0xFF212A3E.toInt() else 0xFF161C2A.toInt(),
            borderArgb = 0xFF2A354C.toInt(),
            textArgb = 0xFFDCE4F2.toInt(),
            radius = 5.5f,
            scale = 0.84f,
        )
        if (interactive) {
            clickRegions.add(ClickRegion(backRect, onLeft = {
                controller.endActiveDrag()
                controller.expandedFeatureKey = null
                controller.closePopovers()
                controller.cancelTransientEditors()
            }))
        }

        // Measure right action cluster upfront so narrow 720p headers cleanly wrap actions onto row 2 without colliding with the title
        val kbConfigKey = controller.primaryKeybindConfigKey(moduleId, featureId)
        val capturing = controller.isCapturingKeybind(moduleId, featureId, kbConfigKey)
        val liveKb = controller.liveKeybindLabel(moduleId, featureId, feature.descriptor.defaultKeybind)
        val kbTxt = if (capturing) "Press key..." else if (liveKb != null) "Key: $liveKb" else "Bind"
        val kbW = (canvas.measureText(kbTxt, 0.78f) + 16).coerceIn(44, 96)
        val hasHud = feature.descriptor.hudAnchors.isNotEmpty() || (feature.descriptor.canonical && dev.skyblock.platform.sdk.CanonicalSlots.find(featureId)?.sharedHudAnchors?.isNotEmpty() == true)
        val hasMultiProv = feature.descriptor.canonical && controller.availableProviderCount(featureId) > 1
        val provName = mod.manifest.name.substringBefore(' ')
        val provW = if (hasMultiProv) (canvas.measureText(provName, 0.80f) + 26).coerceAtLeast(68) else 0
        val hasCustomToggleBind = config != null && config.getKeybind(ClickGuiController.FEATURE_TOGGLE_KEYBIND_CONFIG_KEY, -9999) != -9999
        val showReset = schema.fields.isNotEmpty() || hasCustomToggleBind
        val actionClusterW = 32 + 8 + (if (showReset) 54 else 0) + (kbW + 6) + (if (hasHud) 70 else 0) + (if (hasMultiProv) provW + 8 else 0)
        val titleX = backRect.right + 12
        val compactHeaderWrap = (innerX + innerW - actionClusterW - titleX) < 108
        val actionsY = if (compactHeaderWrap) headerY + 26 else headerY

        // Right-side header action controls: Master Toggle, Reset, Edit HUD, Keybind, Provider Switcher
        var rx = innerX + innerW
        val masterToggleRect = UiRect(rx - 32, actionsY + 3, 32, 16)
        val masterHov = interactive && masterToggleRect.contains(mouseX.toDouble(), mouseY.toDouble())
        UiDrawPrimitives.drawToggleSwitch(canvas, masterToggleRect.x.toFloat(), masterToggleRect.y.toFloat(), 32f, 16f, enabled, tokens.accentColor, masterHov)
        if (interactive) {
            clickRegions.add(ClickRegion(masterToggleRect, onLeft = { controller.runtime.toggleFeature(moduleId, featureId) }))
        }
        rx = masterToggleRect.x - 8

        if (showReset) {
            val resetW = 48
            val resetRect = UiRect(rx - resetW, actionsY + 1, resetW, 20)
            val resetHov = interactive && resetRect.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.drawActionButton(
                canvas = canvas,
                rect = resetRect,
                label = "Reset",
                bgArgb = if (resetHov) 0xFF281A22.toInt() else 0xFF171D2B.toInt(),
                borderArgb = if (resetHov) 0xFF6B3242.toInt() else 0xFF283247.toInt(),
                textArgb = if (resetHov) 0xFFF87171.toInt() else 0xFF97A4BC.toInt(),
                radius = 5f,
                scale = 0.80f,
            )
            if (interactive) {
                clickRegions.add(ClickRegion(resetRect, onLeft = { controller.resetAllFeatureFields(moduleId, featureId) }))
            }
            rx = resetRect.x - 6
        }

        // Universal editable feature keybind pill (so every card key badge is genuinely rebindable!)
        run {
            val kbRect = UiRect(rx - kbW, actionsY + 1, kbW, 20)
            val kbHov = interactive && kbRect.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.drawActionButton(
                canvas = canvas,
                rect = kbRect,
                label = kbTxt,
                bgArgb = if (capturing) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.28) else if (kbHov) 0xFF212B40.toInt() else 0xFF171D2B.toInt(),
                borderArgb = if (capturing || liveKb != null) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.55) else 0xFF283247.toInt(),
                textArgb = if (capturing) 0xFFFFFFFF.toInt() else if (liveKb != null) tokens.accentColor else 0xFF97A4BC.toInt(),
                radius = 5f,
                scale = 0.78f,
            )
            if (interactive) {
                if (kbHov) {
                    setTooltip(
                        key = "insp-kb:$moduleId:$featureId",
                        title = "Feature Keybind",
                        subtitle = liveKb ?: "Unbound",
                        bodyLines = listOf("Press a keyboard key or mouse button (Middle, Mouse4, Mouse5) to toggle this feature."),
                        hint = "L-Click bind · Esc cancel · Bksp/R-Click clear",
                        avoidRect = kbRect,
                    )
                }
                clickRegions.add(ClickRegion(
                    kbRect,
                    onLeft = { controller.beginFeatureToggleKeybindCapture(moduleId, featureId) },
                    onRight = { config?.set(kbConfigKey, -1) },
                ))
            }
            rx = kbRect.x - 6
        }

        if (hasHud) {
            val hudW = 64
            val hudRect = UiRect(rx - hudW, actionsY + 1, hudW, 20)
            val hudHov = interactive && hudRect.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.drawActionButton(
                canvas = canvas,
                rect = hudRect,
                label = "Edit HUD",
                bgArgb = if (hudHov) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.28) else 0xFF172133.toInt(),
                borderArgb = UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.55),
                textArgb = tokens.accentColor,
                radius = 5f,
                scale = 0.80f,
            )
            if (interactive) {
                clickRegions.add(ClickRegion(hudRect, onLeft = { onOpenHudEditor() }))
            }
            rx = hudRect.x - 6
        }

        if (hasMultiProv) {
            val provRect = UiRect(rx - provW, actionsY + 1, provW, 20)
            val provHov = interactive && provRect.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.fillRoundedRect(canvas, provRect.x.toFloat(), provRect.y.toFloat(), provW.toFloat(), 20f, 5f, if (provHov) 0xFF212B40.toInt() else 0xFF171D2B.toInt())
            UiDrawPrimitives.strokeRoundedRect(canvas, provRect.x.toFloat(), provRect.y.toFloat(), provW.toFloat(), 20f, 5f, 0xFF2D3952.toInt(), 1f)
            val pw = canvas.measureText(provName, 0.80f)
            canvas.drawText(provName, (provRect.x + (provW - 14 - pw) / 2f + 2f), provRect.y + (20 - canvas.lineHeight(0.80f)) / 2f, tokens.accentColor, 0.80f)
            UiDrawPrimitives.drawChevron(canvas, (provRect.right - 9).toFloat(), provRect.centerY.toFloat(), true, tokens.accentColor)
            if (interactive) {
                clickRegions.add(ClickRegion(provRect, onLeft = { controller.openProviderSwap(featureId, provRect.x, provRect.bottom + 4) }))
            }
            rx = provRect.x - 8
        }

        // Canonical Feature Title (matches card grid cleanly) + Wrapped 2-line Full Description
        val canonicalDisplayName = if (feature.descriptor.canonical) {
            dev.skyblock.platform.sdk.CanonicalSlots.find(featureId)?.displayName ?: feature.descriptor.name
        } else {
            feature.descriptor.name
        }
        val titleAvail = (if (compactHeaderWrap) (innerX + innerW - titleX) else (rx - titleX - 6)).coerceAtLeast(60)
        UiDrawPrimitives.drawTextTruncated(canvas, canonicalDisplayName, titleX.toFloat(), headerY + (22 - canvas.lineHeight(1.06f)) / 2f, titleAvail, 0xFFF8FAFC.toInt(), 1.06f, bold = true)
        val descY = (if (compactHeaderWrap) actionsY + 26 else headerY + 28)
        val descLine = feature.descriptor.description.ifBlank { "${mod.manifest.name} v${mod.manifest.version}" }
        val descWrapped = UiTextUtils.wrapLines(descLine, innerW, { canvas.measureText(it, 0.84f) }, maxLines = 2)
        val descLineH = canvas.lineHeight(0.84f) + 3
        descWrapped.forEachIndexed { idx, line ->
            canvas.drawText(line, innerX.toFloat(), (descY + idx * descLineH).toFloat(), 0xFF8C9AB3.toInt(), 0.84f)
        }
        val dividerY = descY + descWrapped.size * descLineH + 4
        UiDrawPrimitives.drawHorizontalDivider(canvas, innerX, dividerY, innerW, 0xFF1E2638.toInt())

        // 2. Grouped Settings Body
        val bodyTop = dividerY + 8
        val bodyH = (pane.bottom - 12 - bodyTop).coerceAtLeast(40)
        val bodyRect = UiRect(innerX, bodyTop, innerW, bodyH)

        val groups = buildSettingsGroups(schema.fields, matchedKeys)
        val initialMeasuredH = measureInspectorGroupsHeight(groups, moduleId, featureId, innerW)
        val contentW = if (initialMeasuredH > bodyH) innerW - 10 else innerW
        val measuredH = if (contentW == innerW) initialMeasuredH else measureInspectorGroupsHeight(groups, moduleId, featureId, contentW)
        controller.inspectorMaxScroll = (measuredH - bodyH).coerceAtLeast(0)
        controller.inspectorScrollOffset = controller.inspectorScrollOffset.coerceIn(0, controller.inspectorMaxScroll)

        if (interactive) {
            scrollZones.add(ScrollZone(bodyRect) { delta -> controller.scrollInspector(delta) })
        }

        canvas.pushScissor(pane.x + 4, bodyRect.y, pane.w - 8, bodyRect.h)
        if (groups.isEmpty() || config == null) {
            val msg = "This feature has no configurable settings."
            val mw = canvas.measureText(msg, 0.90f)
            canvas.drawText(msg, (bodyRect.centerX - mw / 2).toFloat(), (bodyRect.y + 26).toFloat(), 0xFF7B88A3.toInt(), 0.90f)
        } else {
            var y = bodyRect.y - controller.inspectorScrollOffset
            for ((sectionTitle, fields) in groups) {
                val isToggleGrid = sectionTitle == "GENERAL & TOGGLES" && contentW >= 420
                val sectionBodyH = measureSectionBodyHeight(fields, isToggleGrid, moduleId, featureId)
                val sectionCardH = 24 + sectionBodyH + 10
                val secRect = UiRect(bodyRect.x, y, contentW, sectionCardH)

                if (secRect.bottom >= bodyRect.y - 8 && secRect.y <= bodyRect.bottom + 8) {
                    UiDrawPrimitives.fillRoundedRect(canvas, secRect.x.toFloat(), secRect.y.toFloat(), secRect.w.toFloat(), secRect.h.toFloat(), 8f, cardSurface(0x141925))
                    UiDrawPrimitives.strokeRoundedRect(canvas, secRect.x.toFloat(), secRect.y.toFloat(), secRect.w.toFloat(), secRect.h.toFloat(), 8f, 0xFF212A3D.toInt(), 1f)
                    canvas.drawStyledText(sectionTitle, (secRect.x + 12).toFloat(), (secRect.y + 8).toFloat(), 0xFF7484A0.toInt(), 0.76f, bold = true)
                    UiDrawPrimitives.drawHorizontalDivider(canvas, secRect.x + 10, secRect.y + 21, secRect.w - 20, 0xFF1D2536.toInt())

                    var fy = secRect.y + 27
                    if (isToggleGrid) {
                        val halfW = (secRect.w - 30) / 2
                        fields.forEachIndexed { idx, field ->
                            val tf = field as ToggleField
                            val col = idx % 2
                            val row = idx / 2
                            val fx = secRect.x + 10 + col * (halfW + 10)
                            val ry = fy + row * 28
                            renderInspectorToggleRow(
                                canvas, UiRect(fx, ry, halfW, 24), bodyRect, moduleId, featureId, tf, config, tokens,
                                matched = tf.key in matchedKeys, mouseX, mouseY, interactive,
                            )
                        }
                    } else {
                        for (field in fields) {
                            val fh = measureFieldHeight(field, moduleId, featureId)
                            val fRect = UiRect(secRect.x + 10, fy, secRect.w - 20, fh)
                            if (fRect.bottom >= bodyRect.y - 4 && fRect.y <= bodyRect.bottom + 4) {
                                renderInspectorField(
                                    canvas, fRect, bodyRect, moduleId, featureId, field, config, tokens,
                                    matched = field.key in matchedKeys, mouseX, mouseY, interactive,
                                )
                            }
                            fy += fh + 6
                        }
                    }
                }
                y += sectionCardH + 10
            }
        }
        canvas.popScissor()

        val inspFade = fadeEdgeArgb()
        if (controller.inspectorScrollOffset > 0) {
            canvas.fillGradient(bodyRect.x, bodyRect.y, contentW, 14, inspFade, 0x0010141E)
        }
        if (controller.inspectorScrollOffset < controller.inspectorMaxScroll) {
            canvas.fillGradient(bodyRect.x, bodyRect.bottom - 18, contentW, 18, 0x0010141E, inspFade)
        }
        renderInteractiveScrollbar(
            canvas, bodyRect.right - 5, bodyRect.y + 2, bodyRect.h - 4,
            controller.inspectorScrollOffset, controller.inspectorMaxScroll, measuredH, tokens.accentColor,
            interactive,
        ) { next -> controller.inspectorScrollOffset = next }
    }

    private fun buildSettingsGroups(fields: List<ConfigField<*>>, matchedKeys: Set<String>): List<Pair<String, List<ConfigField<*>>>> {
        if (fields.isEmpty()) return emptyList()
        val ordered = if (matchedKeys.isNotEmpty()) {
            fields.sortedByDescending { it.key in matchedKeys }
        } else {
            fields
        }
        val toggles = ordered.filterIsInstance<ToggleField>()
        val sliders = ordered.filter { it is SliderField || it is RangeSliderField }
        val colors = ordered.filterIsInstance<ColorField>()
        val selects = ordered.filter { it is DropdownField || it is MultiCheckboxField || it is SoundField }
        val inputs = ordered.filter { it is KeybindField || it is TextField || it is StringListField || it is PreviewField }

        return buildList {
            if (toggles.isNotEmpty()) add("GENERAL & TOGGLES" to toggles)
            if (sliders.isNotEmpty()) add("SLIDERS & DIMENSIONS" to sliders)
            if (colors.isNotEmpty()) add("COLORS & APPEARANCE" to colors)
            if (selects.isNotEmpty()) add("OPTIONS & AUDIO" to selects)
            if (inputs.isNotEmpty()) add("KEYBINDS & INPUTS" to inputs)
        }
    }

    private fun measureInspectorGroupsHeight(
        groups: List<Pair<String, List<ConfigField<*>>>>,
        moduleId: String,
        featureId: String,
        contentW: Int,
    ): Int {
        var total = 8
        for ((title, fields) in groups) {
            val isGrid = title == "GENERAL & TOGGLES" && contentW >= 420
            total += 24 + measureSectionBodyHeight(fields, isGrid, moduleId, featureId) + 10 + 10
        }
        return total
    }

    private fun measureSectionBodyHeight(fields: List<ConfigField<*>>, isToggleGrid: Boolean, moduleId: String, featureId: String): Int {
        if (isToggleGrid) {
            val rows = (fields.size + 1) / 2
            return rows * 28
        }
        var h = 0
        for (f in fields) h += measureFieldHeight(f, moduleId, featureId) + 6
        return (h - 6).coerceAtLeast(0)
    }

    private fun measureFieldHeight(field: ConfigField<*>, moduleId: String, featureId: String): Int = when (field) {
        is MultiCheckboxField -> {
            val exp = controller.expandedMultiCheckboxKey == Triple(moduleId, featureId, field.key)
            if (exp) 26 + ((field.options.size + 2) / 3) * 22 + 4 else 26
        }
        is StringListField -> {
            val exp = controller.expandedStringListKey == Triple(moduleId, featureId, field.key)
            if (exp) {
                val items = controller.runtime.getFeatureConfig(moduleId, featureId)?.getStringList(field.key, field.defaultValue).orEmpty()
                26 + 24 + (items.size * 20) + 4
            } else 26
        }
        is SliderField, is RangeSliderField -> 30
        is PreviewField -> 24
        else -> 26
    }

    private fun renderInspectorToggleRow(
        canvas: UiCanvas,
        rect: UiRect,
        clipRect: UiRect,
        moduleId: String,
        featureId: String,
        field: ToggleField,
        config: dev.skyblock.platform.sdk.ConfigValues,
        tokens: UiThemeTokens,
        matched: Boolean,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val vis = intersectRect(rect, clipRect) ?: return
        val on = config.getBoolean(field.key, field.defaultValue)
        val hov = interactive && vis.contains(mouseX.toDouble(), mouseY.toDouble())
        val bg = when {
            matched -> UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.16)
            hov -> 0x16FFFFFF
            else -> 0x0AFFFFFF
        }
        UiDrawPrimitives.fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 5.5f, bg)
        if (matched) {
            UiDrawPrimitives.fillRoundedRect(canvas, (rect.x + 1).toFloat(), (rect.y + 4).toFloat(), 2f, (rect.h - 8).toFloat(), 1f, tokens.accentColor)
        }
        val swRect = UiRect(rect.right - 34, rect.y + 5, 26, 14)
        UiDrawPrimitives.drawToggleSwitch(canvas, swRect.x.toFloat(), swRect.y.toFloat(), 26f, 14f, on, tokens.accentColor, hov)
        UiDrawPrimitives.drawTextTruncated(
            canvas, field.label, (rect.x + 8).toFloat(), rect.y + (rect.h - canvas.lineHeight(0.86f)) / 2f,
            (swRect.x - rect.x - 14).coerceAtLeast(30), if (on) 0xFFF5F8FF.toInt() else 0xFFD0D9E8.toInt(), 0.86f,
        )
        if (interactive) {
            if (hov) {
                setTooltip(
                    key = "field:$moduleId:$featureId:${field.key}",
                    title = field.label,
                    subtitle = if (on) "Enabled" else "Disabled",
                    bodyLines = listOfNotNull(field.description.takeIf { it.isNotBlank() }),
                    hint = "L-Click toggle · R-Click reset",
                    avoidRect = rect,
                )
            }
            clickRegions.add(ClickRegion(vis, onLeft = { config.set(field.key, !on) }, onRight = { controller.resetFeatureField(moduleId, featureId, field.key) }))
        }
    }

    private fun renderInspectorField(
        canvas: UiCanvas,
        rect: UiRect,
        clipRect: UiRect,
        moduleId: String,
        featureId: String,
        field: ConfigField<*>,
        config: dev.skyblock.platform.sdk.ConfigValues,
        tokens: UiThemeTokens,
        matched: Boolean,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val vis = intersectRect(rect, clipRect) ?: return
        val hov = interactive && vis.contains(mouseX.toDouble(), mouseY.toDouble())
        if (matched) {
            UiDrawPrimitives.fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 5.5f, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.14))
            UiDrawPrimitives.fillRoundedRect(canvas, (rect.x + 1).toFloat(), (rect.y + 4).toFloat(), 2f, (rect.h - 8).toFloat(), 1f, tokens.accentColor)
        } else if (hov) {
            UiDrawPrimitives.fillRoundedRect(canvas, rect.x.toFloat(), rect.y.toFloat(), rect.w.toFloat(), rect.h.toFloat(), 5.5f, 0x0FFFFFFF)
        }

        when (field) {
            is ToggleField -> renderInspectorToggleRow(canvas, rect, clipRect, moduleId, featureId, field, config, tokens, matched, mouseX, mouseY, interactive)

            is SliderField -> {
                // Full-width scrubbable track + SEPARATE numeric value pill (never hijacks 100% drag!)
                val cur = config.getDouble(field.key, field.defaultValue)
                val norm = ((cur - field.min) / (field.max - field.min).coerceAtLeast(1e-9)).coerceIn(0.0, 1.0)
                val isEditing = controller.activeTextEdit?.let { it.moduleId == moduleId && it.featureId == featureId && it.fieldKey == field.key && it.isNumericSlider } == true

                val labelW = (rect.w * 0.42f).roundToInt().coerceIn(90, 220)
                val valPillW = 58
                val valPillRect = UiRect(rect.right - valPillW - 4, rect.y + 5, valPillW, 20)
                val trackX = rect.x + labelW + 10
                val trackW = (valPillRect.x - trackX - 10).coerceAtLeast(60)
                val trackRect = UiRect(trackX, rect.y + 12, trackW, 6)
                val trackHitRect = UiRect(trackX - 4, rect.y + 2, trackW + 8, rect.h - 4)

                UiDrawPrimitives.drawTextTruncated(canvas, field.label, (rect.x + 8).toFloat(), rect.y + (rect.h - canvas.lineHeight(0.86f)) / 2f, labelW - 6, 0xFFE2E8F4.toInt(), 0.86f)

                // Track + Fill + Circular Thumb
                UiDrawPrimitives.fillRoundedRect(canvas, trackRect.x.toFloat(), trackRect.y.toFloat(), trackRect.w.toFloat(), trackRect.h.toFloat(), 3f, 0xFF232B3E.toInt())
                val fillW = (trackRect.w * norm).roundToInt().coerceIn(0, trackRect.w)
                if (fillW > 0) {
                    UiDrawPrimitives.fillRoundedRect(canvas, trackRect.x.toFloat(), trackRect.y.toFloat(), fillW.toFloat(), trackRect.h.toFloat(), 3f, tokens.accentColor)
                }
                val thumbX = trackRect.x + fillW
                UiDrawPrimitives.fillCircle(canvas, thumbX.toFloat(), trackRect.centerY.toFloat(), 5.5f, 0xFFFFFFFF.toInt())

                // Separate clickable numeric pill
                val valHov = interactive && valPillRect.contains(mouseX.toDouble(), mouseY.toDouble())
                UiDrawPrimitives.fillRoundedRect(canvas, valPillRect.x.toFloat(), valPillRect.y.toFloat(), valPillRect.w.toFloat(), valPillRect.h.toFloat(), 4.5f, if (isEditing) 0xFF0C1018.toInt() else if (valHov) 0xFF232C42.toInt() else 0xFF1A2132.toInt())
                UiDrawPrimitives.strokeRoundedRect(canvas, valPillRect.x.toFloat(), valPillRect.y.toFloat(), valPillRect.w.toFloat(), valPillRect.h.toFloat(), 4.5f, if (isEditing) tokens.accentColor else 0xFF2B3650.toInt(), 1f)
                val showCur = isEditing && ((cursorBlinkFrame / 18L) % 2L == 0L)
                val valText = if (isEditing) "${controller.activeTextEdit?.buffer.orEmpty()}${if (showCur) "|" else ""}" else formatSliderValue(cur, field.step, field.unitSuffix)
                val vw = canvas.measureText(valText, 0.80f)
                UiDrawPrimitives.drawTextTruncated(canvas, valText, (valPillRect.x + ((valPillRect.w - vw) / 2).coerceAtLeast(4)).toFloat(), (valPillRect.y + 6).toFloat(), valPillRect.w - 8, 0xFFF4F7FC.toInt(), 0.80f)

                if (interactive) {
                    if (hov) {
                        setTooltip("field:$moduleId:$featureId:${field.key}", field.label, formatSliderValue(cur, field.step, field.unitSuffix), listOfNotNull(field.description.takeIf { it.isNotBlank() }), "Drag track · Click value to type · R-Click reset", rect)
                    }
                    intersectRect(trackHitRect, clipRect)?.let { th ->
                        clickRegions.add(ClickRegion(th, onLeft = { controller.beginFeatureSliderDrag(moduleId, featureId, field, trackRect.x, trackRect.w, lastMouseX.toDouble()) }, onRight = { controller.resetFeatureField(moduleId, featureId, field.key) }))
                    }
                    intersectRect(valPillRect, clipRect)?.let { vh ->
                        clickRegions.add(ClickRegion(vh, keepsActiveTextEdit = isEditing, onLeft = { if (!isEditing) controller.beginSliderNumericEdit(moduleId, featureId, field) }, onRight = { controller.resetFeatureField(moduleId, featureId, field.key) }))
                    }
                }
            }

            is RangeSliderField -> {
                val cur = config.getRange(field.key, field.defaultValue)
                val span = (field.max - field.min).coerceAtLeast(1e-9)
                val minN = ((cur.min - field.min) / span).coerceIn(0.0, 1.0)
                val maxN = ((cur.max - field.min) / span).coerceIn(0.0, 1.0)
                val labelW = (rect.w * 0.38f).roundToInt().coerceIn(85, 200)
                val valTxt = "${formatSliderValue(cur.min, field.step, "")}-${formatSliderValue(cur.max, field.step, field.unitSuffix)}"
                val valPillW = (canvas.measureText(valTxt, 0.78f) + 14).coerceAtLeast(66)
                val valRect = UiRect(rect.right - valPillW - 4, rect.y + 5, valPillW, 20)
                val trackX = rect.x + labelW + 10
                val trackW = (valRect.x - trackX - 10).coerceAtLeast(60)
                val trackRect = UiRect(trackX, rect.y + 12, trackW, 6)

                UiDrawPrimitives.drawTextTruncated(canvas, field.label, (rect.x + 8).toFloat(), rect.y + (rect.h - canvas.lineHeight(0.86f)) / 2f, labelW - 6, 0xFFE2E8F4.toInt(), 0.86f)
                UiDrawPrimitives.fillRoundedRect(canvas, trackRect.x.toFloat(), trackRect.y.toFloat(), trackRect.w.toFloat(), trackRect.h.toFloat(), 3f, 0xFF232B3E.toInt())
                val x1 = trackRect.x + (trackRect.w * minN).roundToInt()
                val x2 = trackRect.x + (trackRect.w * maxN).roundToInt()
                UiDrawPrimitives.fillRoundedRect(canvas, x1.toFloat(), trackRect.y.toFloat(), (x2 - x1).coerceAtLeast(3).toFloat(), trackRect.h.toFloat(), 3f, tokens.accentColor)
                UiDrawPrimitives.fillCircle(canvas, x1.toFloat(), trackRect.centerY.toFloat(), 5f, 0xFFFFFFFF.toInt())
                UiDrawPrimitives.fillCircle(canvas, x2.toFloat(), trackRect.centerY.toFloat(), 5f, 0xFFFFFFFF.toInt())

                UiDrawPrimitives.fillRoundedRect(canvas, valRect.x.toFloat(), valRect.y.toFloat(), valRect.w.toFloat(), valRect.h.toFloat(), 4.5f, 0xFF1A2132.toInt())
                val vw = canvas.measureText(valTxt, 0.78f)
                canvas.drawText(valTxt, (valRect.x + (valRect.w - vw) / 2).toFloat(), (valRect.y + 6).toFloat(), 0xFFDCE4F2.toInt(), 0.78f)

                if (interactive) {
                    if (hov) setTooltip("field:$moduleId:$featureId:${field.key}", field.label, valTxt, listOfNotNull(field.description.takeIf { it.isNotBlank() }), "Drag either thumb · R-Click reset", rect)
                    intersectRect(UiRect(trackX - 6, rect.y + 2, trackW + 12, rect.h - 4), clipRect)?.let { th ->
                        clickRegions.add(ClickRegion(th, onLeft = { controller.beginRangeSliderDrag(moduleId, featureId, field, trackRect.x, trackRect.w, lastMouseX.toDouble()) }, onRight = { controller.resetFeatureField(moduleId, featureId, field.key) }))
                    }
                }
            }

            is ColorField -> {
                val cur = config.getColor(field.key, field.defaultValue)
                val hex = ColorMath.formatHex(cur, field.allowAlpha)
                val swatchRect = UiRect(rect.right - 28, rect.y + 5, 22, 16)
                val hexW = canvas.measureText(hex, 0.80f)
                UiDrawPrimitives.drawTextTruncated(canvas, field.label, (rect.x + 8).toFloat(), rect.y + (rect.h - canvas.lineHeight(0.86f)) / 2f, (swatchRect.x - hexW - rect.x - 20).coerceAtLeast(40), 0xFFE2E8F4.toInt(), 0.86f)
                canvas.drawText(hex, (swatchRect.x - hexW - 8).toFloat(), rect.y + (rect.h - canvas.lineHeight(0.80f)) / 2f, 0xFF8C9AB5.toInt(), 0.80f)
                if (field.allowAlpha) {
                    canvas.drawAlphaChecker(swatchRect.x + 1, swatchRect.y + 1, swatchRect.w - 2, swatchRect.h - 2)
                }
                UiDrawPrimitives.fillRoundedRect(canvas, swatchRect.x.toFloat(), swatchRect.y.toFloat(), swatchRect.w.toFloat(), swatchRect.h.toFloat(), 4f, if (field.allowAlpha) cur else (0xFF000000.toInt() or (cur and 0x00FFFFFF)))
                UiDrawPrimitives.strokeRoundedRect(canvas, swatchRect.x.toFloat(), swatchRect.y.toFloat(), swatchRect.w.toFloat(), swatchRect.h.toFloat(), 4f, 0xFF45526E.toInt(), 1f)
                if (interactive) {
                    if (hov) setTooltip("field:$moduleId:$featureId:${field.key}", field.label, hex, listOfNotNull(field.description.takeIf { it.isNotBlank() }), "L-Click open HSV picker · R-Click reset", rect)
                    clickRegions.add(ClickRegion(vis, onLeft = { controller.openColorPicker(moduleId, featureId, field, swatchRect.right + 8, rect.y, anchorFlipLeftX = swatchRect.x) }, onRight = { controller.resetFeatureField(moduleId, featureId, field.key) }))
                }
            }

            is DropdownField -> {
                val cur = config.getString(field.key, field.defaultValue)
                val pillW = (canvas.measureText(cur, 0.82f) + 28).coerceIn(88, (rect.w * 0.48f).roundToInt().coerceAtLeast(96))
                val pillRect = UiRect(rect.right - pillW - 4, rect.y + 3, pillW, 20)
                val pillHov = interactive && pillRect.contains(mouseX.toDouble(), mouseY.toDouble())
                UiDrawPrimitives.drawTextTruncated(canvas, field.label, (rect.x + 8).toFloat(), rect.y + (rect.h - canvas.lineHeight(0.86f)) / 2f, (pillRect.x - rect.x - 16).coerceAtLeast(40), 0xFFE2E8F4.toInt(), 0.86f)
                UiDrawPrimitives.fillRoundedRect(canvas, pillRect.x.toFloat(), pillRect.y.toFloat(), pillRect.w.toFloat(), pillRect.h.toFloat(), 5f, if (pillHov) 0xFF232C42.toInt() else 0xFF1A2132.toInt())
                UiDrawPrimitives.strokeRoundedRect(canvas, pillRect.x.toFloat(), pillRect.y.toFloat(), pillRect.w.toFloat(), pillRect.h.toFloat(), 5f, if (pillHov) tokens.accentColor else 0xFF2B3650.toInt(), 1f)
                UiDrawPrimitives.drawTextTruncated(canvas, cur, (pillRect.x + 8).toFloat(), (pillRect.y + 6).toFloat(), pillRect.w - 22, 0xFFF4F7FC.toInt(), 0.82f)
                UiDrawPrimitives.drawChevron(canvas, (pillRect.right - 9).toFloat(), pillRect.centerY.toFloat(), true, 0xFF93A1BC.toInt())
                if (interactive) {
                    if (hov) setTooltip("field:$moduleId:$featureId:${field.key}", field.label, cur, listOfNotNull(field.description.takeIf { it.isNotBlank() }), "L-Click choose option · R-Click reset", rect)
                    clickRegions.add(ClickRegion(vis, onLeft = { controller.openDropdownPopover(moduleId, featureId, field, pillRect.x, pillRect.bottom + 4, pillRect.w.coerceAtLeast(136), anchorFlipLeftX = pillRect.right) }, onRight = { controller.resetFeatureField(moduleId, featureId, field.key) }))
                }
            }

            is MultiCheckboxField -> {
                val selected = config.getStringSet(field.key, field.defaultValue)
                val expanded = controller.expandedMultiCheckboxKey == Triple(moduleId, featureId, field.key)
                val headerRect = UiRect(rect.x, rect.y, rect.w, 26)
                val summary = "${selected.size}/${field.options.size} selected"
                val sumW = canvas.measureText(summary, 0.80f)
                UiDrawPrimitives.drawTextTruncated(canvas, field.label, (rect.x + 8).toFloat(), (rect.y + 8).toFloat(), (rect.w - sumW - 36).coerceAtLeast(40), 0xFFE2E8F4.toInt(), 0.86f)
                canvas.drawText(summary, (rect.right - sumW - 22).toFloat(), (rect.y + 8.5f), tokens.accentColor, 0.80f)
                UiDrawPrimitives.drawChevron(canvas, (rect.right - 11).toFloat(), (rect.y + 13).toFloat(), expanded, 0xFF93A1BC.toInt())
                if (interactive) {
                    if (hov) setTooltip("field:$moduleId:$featureId:${field.key}", field.label, summary, listOfNotNull(field.description.takeIf { it.isNotBlank() }), "L-Click expand options · R-Click reset", headerRect)
                    intersectRect(headerRect, clipRect)?.let { hh ->
                        clickRegions.add(ClickRegion(hh, onLeft = { controller.toggleMultiCheckboxExpanded(moduleId, featureId, field.key) }, onRight = { controller.resetFeatureField(moduleId, featureId, field.key) }))
                    }
                }
                if (expanded) {
                    val cols = 3
                    val chipW = (rect.w - 28) / cols
                    field.options.forEachIndexed { idx, opt ->
                        val cx = rect.x + 8 + (idx % cols) * (chipW + 6)
                        val cy = rect.y + 28 + (idx / cols) * 22
                        val cRect = UiRect(cx, cy, chipW, 18)
                        val isOn = opt in selected
                        val cVis = intersectRect(cRect, clipRect) ?: return@forEachIndexed
                        val cHov = interactive && cVis.contains(mouseX.toDouble(), mouseY.toDouble())
                        UiDrawPrimitives.fillRoundedRect(canvas, cRect.x.toFloat(), cRect.y.toFloat(), cRect.w.toFloat(), cRect.h.toFloat(), 4.5f, if (isOn) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.28) else if (cHov) 0xFF20283B.toInt() else 0xFF181E2E.toInt())
                        UiDrawPrimitives.strokeRoundedRect(canvas, cRect.x.toFloat(), cRect.y.toFloat(), cRect.w.toFloat(), cRect.h.toFloat(), 4.5f, if (isOn) tokens.accentColor else 0xFF28334A.toInt(), 1f)
                        UiDrawPrimitives.drawTextTruncated(canvas, opt, (cRect.x + 7).toFloat(), (cRect.y + 5).toFloat(), cRect.w - 14, if (isOn) 0xFFF8FAFC.toInt() else 0xFF9CA8C0.toInt(), 0.78f)
                        if (interactive) {
                            clickRegions.add(ClickRegion(cVis, onLeft = { controller.toggleMultiCheckboxOption(moduleId, featureId, field, opt) }))
                        }
                    }
                }
            }

            is SoundField -> {
                val cur = config.getString(field.key, field.defaultValue)
                val shortSound = cur.substringAfterLast('.').substringAfterLast(':')
                val playRect = UiRect(rect.right - 40, rect.y + 3, 36, 20)
                val playHov = interactive && playRect.contains(mouseX.toDouble(), mouseY.toDouble())
                val pickW = (canvas.measureText(shortSound, 0.80f) + 20).coerceIn(80, 150)
                val pickRect = UiRect(playRect.x - pickW - 6, rect.y + 3, pickW, 20)
                UiDrawPrimitives.drawTextTruncated(canvas, field.label, (rect.x + 8).toFloat(), (rect.y + 8).toFloat(), (pickRect.x - rect.x - 14).coerceAtLeast(40), 0xFFE2E8F4.toInt(), 0.86f)
                UiDrawPrimitives.fillRoundedRect(canvas, pickRect.x.toFloat(), pickRect.y.toFloat(), pickRect.w.toFloat(), 20f, 5f, 0xFF1A2132.toInt())
                UiDrawPrimitives.strokeRoundedRect(canvas, pickRect.x.toFloat(), pickRect.y.toFloat(), pickRect.w.toFloat(), 20f, 5f, 0xFF2B3650.toInt(), 1f)
                UiDrawPrimitives.drawTextTruncated(canvas, shortSound, (pickRect.x + 8).toFloat(), (pickRect.y + 6).toFloat(), pickRect.w - 16, 0xFFDCE4F2.toInt(), 0.80f)
                UiDrawPrimitives.fillRoundedRect(canvas, playRect.x.toFloat(), playRect.y.toFloat(), 36f, 20f, 5f, if (playHov) tokens.accentColor else UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.22))
                val pw = canvas.measureText("Play", 0.78f)
                canvas.drawText("Play", (playRect.x + (36 - pw) / 2).toFloat(), (playRect.y + 6).toFloat(), if (playHov) 0xFFFFFFFF.toInt() else tokens.accentColor, 0.78f)
                if (interactive) {
                    if (hov) setTooltip("field:$moduleId:$featureId:${field.key}", field.label, cur, listOfNotNull(field.description.takeIf { it.isNotBlank() }), "L-Click cycle sound · Play to preview · R-Click reset", rect)
                    intersectRect(pickRect, clipRect)?.let { ph ->
                        clickRegions.add(ClickRegion(ph, onLeft = { val next = controller.cycleSoundField(moduleId, featureId, field); onPlaySound(next) }, onRight = { controller.resetFeatureField(moduleId, featureId, field.key) }))
                    }
                    intersectRect(playRect, clipRect)?.let { plh ->
                        clickRegions.add(ClickRegion(plh, onLeft = { onPlaySound(cur) }))
                    }
                }
            }

            is KeybindField -> {
                val capturing = controller.isCapturingKeybind(moduleId, featureId, field.key)
                val code = config.getKeybind(field.key, field.defaultValue)
                val keyText = if (capturing) "Press key..." else UiTextUtils.formatKeyCode(code)
                val pillW = (canvas.measureText(keyText, 0.82f) + 20).coerceIn(68, 128)
                val pillRect = UiRect(rect.right - pillW - 4, rect.y + 3, pillW, 20)
                UiDrawPrimitives.drawTextTruncated(canvas, field.label, (rect.x + 8).toFloat(), (rect.y + 8).toFloat(), (pillRect.x - rect.x - 16).coerceAtLeast(40), 0xFFE2E8F4.toInt(), 0.86f)
                UiDrawPrimitives.fillRoundedRect(canvas, pillRect.x.toFloat(), pillRect.y.toFloat(), pillRect.w.toFloat(), 20f, 5f, if (capturing) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.26) else 0xFF1A2132.toInt())
                UiDrawPrimitives.strokeRoundedRect(canvas, pillRect.x.toFloat(), pillRect.y.toFloat(), pillRect.w.toFloat(), 20f, 5f, if (capturing) tokens.accentColor else 0xFF2B3650.toInt(), 1f)
                val kw = canvas.measureText(keyText, 0.82f)
                canvas.drawText(keyText, (pillRect.x + (pillRect.w - kw) / 2).toFloat(), (pillRect.y + 6).toFloat(), if (capturing) 0xFFFFFFFF.toInt() else tokens.accentColor, 0.82f)
                if (interactive) {
                    if (hov) setTooltip("field:$moduleId:$featureId:${field.key}", field.label, keyText, listOfNotNull(field.description.takeIf { it.isNotBlank() }), "L-Click bind key/mouse · Esc cancel · Bksp/R-Click clear", rect)
                    clickRegions.add(ClickRegion(vis, onLeft = { controller.beginKeybindCapture(moduleId, featureId, field) }, onRight = { config.set(field.key, -1) }))
                }
            }

            is TextField -> {
                val editing = controller.activeTextEdit?.let { it.moduleId == moduleId && it.featureId == featureId && it.fieldKey == field.key && !it.isStringListDraft } == true
                val cur = if (editing) controller.activeTextEdit!!.buffer else config.getString(field.key, field.defaultValue)
                val showCur = editing && ((cursorBlinkFrame / 18L) % 2L == 0L)
                val boxW = (rect.w * 0.48f).roundToInt().coerceIn(110, 240)
                val boxRect = UiRect(rect.right - boxW - 4, rect.y + 3, boxW, 20)
                UiDrawPrimitives.drawTextTruncated(canvas, field.label, (rect.x + 8).toFloat(), (rect.y + 8).toFloat(), (boxRect.x - rect.x - 14).coerceAtLeast(40), 0xFFE2E8F4.toInt(), 0.86f)
                UiDrawPrimitives.fillRoundedRect(canvas, boxRect.x.toFloat(), boxRect.y.toFloat(), boxRect.w.toFloat(), 20f, 5f, 0xFF0C1018.toInt())
                UiDrawPrimitives.strokeRoundedRect(canvas, boxRect.x.toFloat(), boxRect.y.toFloat(), boxRect.w.toFloat(), 20f, 5f, if (editing) tokens.accentColor else 0xFF283247.toInt(), 1f)
                val shown = if (cur.isEmpty() && !editing) field.placeholder.ifEmpty { "Empty..." } else "$cur${if (showCur) "|" else ""}"
                UiDrawPrimitives.drawTextTruncated(canvas, shown, (boxRect.x + 7).toFloat(), (boxRect.y + 6).toFloat(), boxRect.w - 14, if (cur.isEmpty() && !editing) 0xFF66748E.toInt() else 0xFFF4F7FC.toInt(), 0.80f)
                if (interactive) {
                    if (hov) setTooltip("field:$moduleId:$featureId:${field.key}", field.label, cur.ifEmpty { "Empty" }, listOfNotNull(field.description.takeIf { it.isNotBlank() }), "L-Click edit · Enter save · R-Click reset", rect)
                    intersectRect(boxRect, clipRect)?.let { bh ->
                        clickRegions.add(ClickRegion(bh, keepsActiveTextEdit = editing, onLeft = { if (!editing) controller.beginTextFieldEdit(moduleId, featureId, field) }, onRight = { controller.resetFeatureField(moduleId, featureId, field.key) }))
                    }
                }
            }

            is StringListField -> {
                val items = config.getStringList(field.key, field.defaultValue)
                val expanded = controller.expandedStringListKey == Triple(moduleId, featureId, field.key)
                val hdrRect = UiRect(rect.x, rect.y, rect.w, 26)
                val cntTxt = "${items.size} items"
                val cw = canvas.measureText(cntTxt, 0.80f)
                UiDrawPrimitives.drawTextTruncated(canvas, field.label, (rect.x + 8).toFloat(), (rect.y + 8).toFloat(), (rect.w - cw - 36).coerceAtLeast(40), 0xFFE2E8F4.toInt(), 0.86f)
                canvas.drawText(cntTxt, (rect.right - cw - 22).toFloat(), (rect.y + 8.5f), tokens.accentColor, 0.80f)
                UiDrawPrimitives.drawChevron(canvas, (rect.right - 11).toFloat(), (rect.y + 13).toFloat(), expanded, 0xFF93A1BC.toInt())
                if (interactive) {
                    if (hov) setTooltip("field:$moduleId:$featureId:${field.key}", field.label, cntTxt, listOfNotNull(field.description.takeIf { it.isNotBlank() }), "L-Click expand list · R-Click reset", hdrRect)
                    intersectRect(hdrRect, clipRect)?.let { hh ->
                        clickRegions.add(ClickRegion(hh, onLeft = { controller.toggleStringListExpanded(moduleId, featureId, field.key) }, onRight = { controller.resetFeatureField(moduleId, featureId, field.key) }))
                    }
                }
                if (expanded) {
                    val draftEditing = controller.activeTextEdit?.let { it.moduleId == moduleId && it.featureId == featureId && it.fieldKey == field.key && it.isStringListDraft } == true
                    val addBox = UiRect(rect.x + 8, rect.y + 28, rect.w - 60, 18)
                    val addBtn = UiRect(addBox.right + 6, rect.y + 28, 42, 18)
                    UiDrawPrimitives.fillRoundedRect(canvas, addBox.x.toFloat(), addBox.y.toFloat(), addBox.w.toFloat(), 18f, 4f, 0xFF0C1018.toInt())
                    UiDrawPrimitives.strokeRoundedRect(canvas, addBox.x.toFloat(), addBox.y.toFloat(), addBox.w.toFloat(), 18f, 4f, if (draftEditing) tokens.accentColor else 0xFF283247.toInt(), 1f)
                    val draftTxt = if (draftEditing) controller.activeTextEdit!!.buffer + if ((cursorBlinkFrame / 18L) % 2L == 0L) "|" else "" else "Add item..."
                    UiDrawPrimitives.drawTextTruncated(canvas, draftTxt, (addBox.x + 6).toFloat(), (addBox.y + 5).toFloat(), addBox.w - 12, if (draftEditing) 0xFFF4F7FC.toInt() else 0xFF66748E.toInt(), 0.78f)
                    UiDrawPrimitives.drawActionButton(
                        canvas = canvas,
                        rect = addBtn,
                        label = "+ Add",
                        bgArgb = UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.25),
                        borderArgb = 0,
                        textArgb = tokens.accentColor,
                        radius = 4f,
                        scale = 0.78f,
                        drawBorder = false,
                    )
                    if (interactive) {
                        intersectRect(addBox, clipRect)?.let { clickRegions.add(ClickRegion(it, keepsActiveTextEdit = draftEditing, onLeft = { if (!draftEditing) controller.beginStringListDraftEdit(moduleId, featureId, field) })) }
                        intersectRect(addBtn, clipRect)?.let { clickRegions.add(ClickRegion(it, onLeft = { if (draftEditing) controller.commitTextEdit() else controller.beginStringListDraftEdit(moduleId, featureId, field) })) }
                    }
                    var iy = rect.y + 50
                    items.forEachIndexed { idx, item ->
                        val iRect = UiRect(rect.x + 8, iy, rect.w - 16, 17)
                        if (iRect.bottom >= clipRect.y - 2 && iRect.y <= clipRect.bottom + 2) {
                            UiDrawPrimitives.fillRoundedRect(canvas, iRect.x.toFloat(), iRect.y.toFloat(), iRect.w.toFloat(), 17f, 4f, 0xFF181F2E.toInt())
                            UiDrawPrimitives.drawTextTruncated(canvas, item, (iRect.x + 7).toFloat(), (iRect.y + 4.5f), iRect.w - 28, 0xFFDCE4F2.toInt(), 0.78f)
                            val rmRect = UiRect(iRect.right - 18, iRect.y + 1, 16, 15)
                            UiDrawPrimitives.drawCloseIcon(canvas, rmRect.centerX.toFloat(), rmRect.centerY.toFloat(), 2.5f, 0xFFF87171.toInt())
                            if (interactive) {
                                intersectRect(rmRect, clipRect)?.let { clickRegions.add(ClickRegion(it, onLeft = { controller.removeStringListItem(moduleId, featureId, field, idx) })) }
                            }
                        }
                        iy += 20
                    }
                }
            }

            is PreviewField -> {
                UiDrawPrimitives.drawTextTruncated(canvas, "${field.label}: ${field.description}", (rect.x + 8).toFloat(), (rect.y + 7).toFloat(), rect.w - 16, 0xFF8C9AB3.toInt(), 0.80f)
            }
        }
    }

    // =========================================================================
    // View C: Theme & Scale Studio Pane
    // =========================================================================

    private fun renderThemeStudioPane(
        canvas: UiCanvas,
        pane: UiRect,
        tokens: UiThemeTokens,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val pad = 16
        val innerX = pane.x + pad
        val innerW = pane.w - pad * 2
        val cfg = controller.runtime.currentConfig()

        canvas.drawStyledText("Theme & Interface", innerX.toFloat(), (pane.y + 16).toFloat(), 0xFFF8FAFC.toInt(), 1.08f, bold = true)
        UiDrawPrimitives.drawTextTruncated(canvas, "Customize Strata's accent color, glass depth, and display scaling.", innerX.toFloat(), (pane.y + 34).toFloat(), innerW, 0xFF8C9AB3.toInt(), 0.84f)
        UiDrawPrimitives.drawHorizontalDivider(canvas, innerX, pane.y + 50, innerW, 0xFF1E2638.toInt())

        val bodyTop = pane.y + 58
        val bodyH = (pane.bottom - 12 - bodyTop).coerceAtLeast(40)
        val bodyRect = UiRect(innerX, bodyTop, innerW, bodyH)

        // Compute dynamic wrapping heights for Accent and Scale cards; only reserve scrollbar gutter when overflowing
        val initialSwatchesWrap = (7 * 34 + 6 + 96 + 24) > innerW
        val initialScaleWrap = (54 + 8 + ClickGuiController.SCALE_PRESETS.size * 58 + 24) > innerW
        val surfCardH = 122
        val initialMeasuredH = (if (initialSwatchesWrap) 108 else 74) + 10 + surfCardH + 10 + (if (initialScaleWrap) 106 else 74) + 8
        val contentW = if (initialMeasuredH > bodyH) innerW - 10 else innerW

        val swatchesWrap = (7 * 34 + 6 + 96 + 24) > contentW
        val accentCardH = if (swatchesWrap) 108 else 74
        val scalePresetsWrap = (54 + 8 + ClickGuiController.SCALE_PRESETS.size * 58 + 24) > contentW
        val scaleCardH = if (scalePresetsWrap) 106 else 74
        val measuredH = accentCardH + 10 + surfCardH + 10 + scaleCardH + 8

        controller.themeMaxScroll = (measuredH - bodyH).coerceAtLeast(0)
        controller.themeScrollOffset = controller.themeScrollOffset.coerceIn(0, controller.themeMaxScroll)
        if (interactive) {
            scrollZones.add(ScrollZone(bodyRect) { delta -> controller.scrollTheme(delta) })
        }

        val themeCardBg = cardSurface(0x141925, cfg.panelOpacity)
        canvas.pushScissor(pane.x + 4, bodyRect.y, pane.w - 8, bodyRect.h)
        var cy = bodyRect.y - controller.themeScrollOffset

        // Card 1: Accent Color
        val accentCard = UiRect(bodyRect.x, cy, contentW, accentCardH)
        if (accentCard.bottom >= bodyRect.y - 6 && accentCard.y <= bodyRect.bottom + 6) {
            UiDrawPrimitives.fillRoundedRect(canvas, accentCard.x.toFloat(), accentCard.y.toFloat(), accentCard.w.toFloat(), accentCard.h.toFloat(), 8f, themeCardBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, accentCard.x.toFloat(), accentCard.y.toFloat(), accentCard.w.toFloat(), accentCard.h.toFloat(), 8f, 0xFF212A3D.toInt(), 1f)
            canvas.drawStyledText("ACCENT COLOR", (accentCard.x + 12).toFloat(), (accentCard.y + 10).toFloat(), 0xFF7484A0.toInt(), 0.76f, bold = true)

            var sx = accentCard.x + 12
            var sy = accentCard.y + 32
            for (argb in ClickGuiController.COLOR_FIELD_PALETTE.take(7)) {
                val rgb = argb and 0x00FFFFFF
                if (sx + 26 > accentCard.right - 12 && sx > accentCard.x + 12) {
                    sx = accentCard.x + 12
                    sy += 34
                }
                val sr = UiRect(sx, sy, 26, 26)
                val sel = (cfg.accentRgb and 0x00FFFFFF) == rgb
                UiDrawPrimitives.fillRoundedRect(canvas, sr.x.toFloat(), sr.y.toFloat(), 26f, 26f, 6f, 0xFF000000.toInt() or rgb)
                if (sel) {
                    UiDrawPrimitives.strokeRoundedRect(canvas, (sr.x - 2).toFloat(), (sr.y - 2).toFloat(), 30f, 30f, 7f, 0xFFFFFFFF.toInt(), 1.5f)
                }
                if (interactive) {
                    intersectRect(sr, bodyRect)?.let { clickRegions.add(ClickRegion(it, onLeft = { controller.selectAccentColor(rgb) })) }
                }
                sx += 34
            }
            val customW = 96
            if (sx + 6 + customW > accentCard.right - 12) {
                sx = accentCard.x + 12
                sy += 34
            } else {
                sx += 6
            }
            val customBtn = UiRect(sx, sy, customW, 26)
            val cVis = intersectRect(customBtn, bodyRect)
            val cHov = interactive && cVis != null && cVis.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.drawActionButton(
                canvas = canvas,
                rect = customBtn,
                label = "Custom HSV...",
                bgArgb = if (cHov) 0xFF232C42.toInt() else 0xFF1A2132.toInt(),
                borderArgb = 0xFF2D3952.toInt(),
                textArgb = 0xFFDCE4F2.toInt(),
                radius = 6f,
                scale = 0.82f,
            )
            if (interactive && cVis != null) {
                clickRegions.add(ClickRegion(cVis, onLeft = { controller.openThemeAccentPicker(customBtn.x, customBtn.bottom + 6) }))
            }
        }
        cy += accentCardH + 10

        // Card 2: Surface Tint, Panel Opacity, Tint HUDs (bordered value pills aligned right with toggle!)
        val surfCard = UiRect(bodyRect.x, cy, contentW, surfCardH)
        if (surfCard.bottom >= bodyRect.y - 6 && surfCard.y <= bodyRect.bottom + 6) {
            UiDrawPrimitives.fillRoundedRect(canvas, surfCard.x.toFloat(), surfCard.y.toFloat(), surfCard.w.toFloat(), surfCard.h.toFloat(), 8f, themeCardBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, surfCard.x.toFloat(), surfCard.y.toFloat(), surfCard.w.toFloat(), surfCard.h.toFloat(), 8f, 0xFF212A3D.toInt(), 1f)
            canvas.drawStyledText("SURFACES & DEPTH", (surfCard.x + 12).toFloat(), (surfCard.y + 10).toFloat(), 0xFF7484A0.toInt(), 0.76f, bold = true)

            renderThemeSlider(
                canvas, UiRect(surfCard.x + 12, surfCard.y + 28, surfCard.w - 24, 28), bodyRect,
                "Surface Tint Intensity", "${(cfg.surfaceTintIntensity * 100).roundToInt()}%", cfg.surfaceTintIntensity, tokens, interactive,
                onDragStart = { tx, tw -> controller.beginThemeSurfaceSliderDrag(tx, tw, lastMouseX.toDouble()) },
            )
            renderThemeSlider(
                canvas, UiRect(surfCard.x + 12, surfCard.y + 60, surfCard.w - 24, 28), bodyRect,
                "Panel Opacity", "${(cfg.panelOpacity * 100).roundToInt()}%", ((cfg.panelOpacity - 0.55) / 0.45).coerceIn(0.0, 1.0), tokens, interactive,
                onDragStart = { tx, tw -> controller.beginThemeOpacitySliderDrag(tx, tw, lastMouseX.toDouble()) },
            )
            val tintHudRow = UiRect(surfCard.x + 12, surfCard.y + 92, surfCard.w - 24, 22)
            val thVis = intersectRect(tintHudRow, bodyRect)
            val thHov = interactive && thVis != null && thVis.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.drawTextTruncated(canvas, "Propagate Accent Tint to Module HUDs", (tintHudRow.x + 4).toFloat(), tintHudRow.y + (tintHudRow.h - canvas.lineHeight(0.86f)) / 2f, (tintHudRow.w - 38).coerceAtLeast(40), 0xFFE2E8F4.toInt(), 0.86f)
            UiDrawPrimitives.drawToggleSwitch(canvas, (tintHudRow.right - 28).toFloat(), (tintHudRow.y + 4).toFloat(), 26f, 14f, cfg.tintModuleHuds, tokens.accentColor, thHov)
            if (interactive && thVis != null) {
                clickRegions.add(ClickRegion(thVis, onLeft = { controller.toggleTintModuleHuds() }))
            }
        }
        cy += surfCardH + 10

        // Card 3: Display Scale Presets (wraps cleanly on narrow screens)
        val scaleCard = UiRect(bodyRect.x, cy, contentW, scaleCardH)
        if (scaleCard.bottom >= bodyRect.y - 6 && scaleCard.y <= bodyRect.bottom + 6) {
            UiDrawPrimitives.fillRoundedRect(canvas, scaleCard.x.toFloat(), scaleCard.y.toFloat(), scaleCard.w.toFloat(), scaleCard.h.toFloat(), 8f, themeCardBg)
            UiDrawPrimitives.strokeRoundedRect(canvas, scaleCard.x.toFloat(), scaleCard.y.toFloat(), scaleCard.w.toFloat(), scaleCard.h.toFloat(), 8f, 0xFF212A3D.toInt(), 1f)
            canvas.drawStyledText("CLICKGUI SCALE", (scaleCard.x + 12).toFloat(), (scaleCard.y + 10).toFloat(), 0xFF7484A0.toInt(), 0.76f, bold = true)

            var bx = scaleCard.x + 12
            var by = scaleCard.y + 32
            val autoSel = controller.autoScale
            renderScaleChip(canvas, UiRect(bx, by, 54, 24), bodyRect, "Auto", autoSel, tokens, mouseX, mouseY, interactive) { controller.setAutoScale() }
            bx += 62
            for (preset in ClickGuiController.SCALE_PRESETS) {
                if (bx + 52 > scaleCard.right - 12 && bx > scaleCard.x + 12) {
                    bx = scaleCard.x + 12
                    by += 32
                }
                val sel = !controller.autoScale && abs(controller.clickGuiScale - preset) < 0.02
                renderScaleChip(canvas, UiRect(bx, by, 52, 24), bodyRect, formatScaleLabel(preset), sel, tokens, mouseX, mouseY, interactive) { controller.setClickGuiScale(preset) }
                bx += 60
            }
        }
        canvas.popScissor()

        renderInteractiveScrollbar(
            canvas, bodyRect.right - 5, bodyRect.y + 2, bodyRect.h - 4,
            controller.themeScrollOffset, controller.themeMaxScroll, measuredH, tokens.accentColor,
            interactive,
        ) { next -> controller.themeScrollOffset = next }
    }

    private fun renderThemeSlider(
        canvas: UiCanvas,
        rect: UiRect,
        clipRect: UiRect,
        label: String,
        valueText: String,
        norm: Double,
        tokens: UiThemeTokens,
        interactive: Boolean,
        onDragStart: (Int, Int) -> Unit,
    ) {
        val valPillW = 50
        val valPillRect = UiRect(rect.right - valPillW - 2, rect.y + 4, valPillW, 20)
        val minTrackW = 48
        val maxLabelW = (valPillRect.x - rect.x - minTrackW - 20).coerceAtLeast(40)
        val labelW = (rect.w * 0.36f).roundToInt().coerceIn(40, min(172, maxLabelW))
        val trackX = rect.x + labelW + 8
        val trackW = (valPillRect.x - trackX - 10).coerceAtLeast(28)
        val trackRect = UiRect(trackX, rect.y + 11, trackW, 6)
        UiDrawPrimitives.drawTextTruncated(canvas, label, (rect.x + 4).toFloat(), rect.y + (rect.h - canvas.lineHeight(0.86f)) / 2f, labelW, 0xFFE2E8F4.toInt(), 0.86f)
        UiDrawPrimitives.fillRoundedRect(canvas, trackRect.x.toFloat(), trackRect.y.toFloat(), trackRect.w.toFloat(), 6f, 3f, 0xFF232B3E.toInt())
        val fillW = (trackRect.w * norm.coerceIn(0.0, 1.0)).roundToInt()
        if (fillW > 0) UiDrawPrimitives.fillRoundedRect(canvas, trackRect.x.toFloat(), trackRect.y.toFloat(), fillW.toFloat(), 6f, 3f, tokens.accentColor)
        UiDrawPrimitives.fillCircle(canvas, (trackRect.x + fillW).toFloat(), trackRect.centerY.toFloat(), 5.5f, 0xFFFFFFFF.toInt())
        // Matching bordered numeric value pill (consistent with Feature Inspector sliders!)
        UiDrawPrimitives.fillRoundedRect(canvas, valPillRect.x.toFloat(), valPillRect.y.toFloat(), valPillRect.w.toFloat(), valPillRect.h.toFloat(), 4.5f, 0xFF1A2132.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, valPillRect.x.toFloat(), valPillRect.y.toFloat(), valPillRect.w.toFloat(), valPillRect.h.toFloat(), 4.5f, 0xFF2B3650.toInt(), 1f)
        val vw = canvas.measureText(valueText, 0.80f)
        canvas.drawText(valueText, valPillRect.x + (valPillRect.w - vw) / 2f, valPillRect.y + (valPillRect.h - canvas.lineHeight(0.80f)) / 2f, 0xFFF4F7FC.toInt(), 0.80f)
        if (interactive) {
            intersectRect(UiRect(trackX - 6, rect.y, trackW + 12, rect.h), clipRect)?.let { th ->
                clickRegions.add(ClickRegion(th, onLeft = { onDragStart(trackRect.x, trackRect.w) }))
            }
        }
    }

    private fun renderScaleChip(
        canvas: UiCanvas,
        rect: UiRect,
        clipRect: UiRect,
        label: String,
        selected: Boolean,
        tokens: UiThemeTokens,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
        onClick: () -> Unit,
    ) {
        val vis = intersectRect(rect, clipRect) ?: return
        val hov = interactive && vis.contains(mouseX.toDouble(), mouseY.toDouble())
        UiDrawPrimitives.drawActionButton(
            canvas = canvas,
            rect = rect,
            label = label,
            bgArgb = if (selected) tokens.accentColor else if (hov) 0xFF232C42.toInt() else 0xFF1A2132.toInt(),
            borderArgb = if (selected) 0 else 0xFF2A354D.toInt(),
            textArgb = if (selected) 0xFFFFFFFF.toInt() else 0xFFDCE4F2.toInt(),
            radius = 5.5f,
            scale = 0.82f,
            bold = selected,
            drawBorder = !selected,
        )
        if (interactive) clickRegions.add(ClickRegion(vis, onLeft = onClick))
    }

    // =========================================================================
    // View D: Integrated Opaque Modules Browser Pane
    // =========================================================================

    private fun renderModulesPane(
        canvas: UiCanvas,
        pane: UiRect,
        tokens: UiThemeTokens,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val pad = 16
        val innerX = pane.x + pad
        val innerW = pane.w - pad * 2
        val topY = pane.y + 14

        // Header + Tabs + Search/Git URL box (tab count uses unfiltered totalInstalledCount!)
        val tabs = listOf(
            ModulesOverlayTab.INSTALLED to "Installed (${modulesController.totalInstalledCount()})",
            ModulesOverlayTab.REGISTRY to "Registry",
            ModulesOverlayTab.LIBRARIES to "Libraries (${modulesController.libraryModules().size})",
            ModulesOverlayTab.ALPHA to "Alpha",
        )
        var tx = innerX
        for ((tab, label) in tabs) {
            val tw = canvas.measureStyledText(label, 0.86f, bold = modulesController.activeTab == tab) + 18
            val tRect = UiRect(tx, topY, tw, 24)
            val sel = modulesController.activeTab == tab
            val hov = interactive && tRect.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.drawActionButton(
                canvas = canvas,
                rect = tRect,
                label = label,
                bgArgb = if (sel) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.24) else if (hov) 0x16FFFFFF else 0,
                borderArgb = if (sel) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.65) else 0,
                textArgb = if (sel) 0xFFF8FAFC.toInt() else 0xFF8E9BB5.toInt(),
                radius = 6f,
                scale = 0.86f,
                bold = sel,
                drawBorder = sel,
            )
            if (interactive) clickRegions.add(ClickRegion(tRect, onLeft = { modulesController.selectTab(tab) }))
            tx += tw + 4
        }

        // Search / Git URL input row
        val searchY = topY + 32
        val searchRect = UiRect(innerX, searchY, innerW, 24)
        val sBorder = if (modulesController.searchFocused) tokens.accentColor else 0xFF242D42.toInt()
        UiDrawPrimitives.fillRoundedRect(canvas, searchRect.x.toFloat(), searchRect.y.toFloat(), searchRect.w.toFloat(), 24f, 6f, 0xFF0C1018.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, searchRect.x.toFloat(), searchRect.y.toFloat(), searchRect.w.toFloat(), 24f, 6f, sBorder, 1f)
        UiDrawPrimitives.drawSearchIcon(canvas, (searchRect.x + 11).toFloat(), searchRect.centerY.toFloat(), if (modulesController.searchFocused) tokens.accentColor else 0xFF717F9B.toInt())
        val mq = modulesController.searchOrGitUrl
        val showCur = modulesController.searchFocused && ((cursorBlinkFrame / 18L) % 2L == 0L)
        val mTxt = if (mq.isEmpty() && !modulesController.searchFocused) "Filter modules or paste GitHub release URL + Enter..." else "$mq${if (showCur) "|" else ""}"
        var modSearchReserve = 8
        if (mq.isNotEmpty()) {
            val mClearRect = UiRect(searchRect.right - 22, searchRect.y + 3, 18, 18)
            val mClearHov = interactive && mClearRect.contains(mouseX.toDouble(), mouseY.toDouble())
            if (mClearHov) UiDrawPrimitives.fillRoundedRect(canvas, mClearRect.x.toFloat(), mClearRect.y.toFloat(), 18f, 18f, 4f, 0x22FFFFFF)
            UiDrawPrimitives.drawCloseIcon(canvas, mClearRect.centerX.toFloat(), mClearRect.centerY.toFloat(), 3f, if (mClearHov) 0xFFF4F7FC.toInt() else 0xFF8C98B2.toInt())
            if (interactive) {
                clickRegions.add(ClickRegion(mClearRect, onLeft = {
                    modulesController.searchOrGitUrl = ""
                    modulesController.scrollOffset = 0
                    modulesController.searchFocused = false
                }))
            }
            modSearchReserve = 26
        }
        UiDrawPrimitives.drawTextTruncated(canvas, mTxt, (searchRect.x + 24).toFloat(), (searchRect.y + 7).toFloat(), (searchRect.w - 24 - modSearchReserve).coerceAtLeast(30), if (mq.isEmpty() && !modulesController.searchFocused) 0xFF66748E.toInt() else 0xFFF4F7FC.toInt(), 0.84f)
        if (interactive) {
            clickRegions.add(ClickRegion(UiRect(searchRect.x, searchRect.y, (searchRect.w - if (mq.isNotEmpty()) 24 else 0).coerceAtLeast(20), searchRect.h), onLeft = { modulesController.searchFocused = true }))
        }

        // Legend bar explaining status pills cleanly (dynamically bounds status width so it never overlaps legend at 720p!)
        val legY = searchY + 30
        UiDrawPrimitives.fillCircle(canvas, (innerX + 4).toFloat(), (legY + 4).toFloat(), 3f, tokens.semanticVerifiedGreen)
        canvas.drawText("Verified", (innerX + 11).toFloat(), legY.toFloat(), 0xFF8C9AB3.toInt(), 0.78f)
        UiDrawPrimitives.fillCircle(canvas, (innerX + 64).toFloat(), (legY + 4).toFloat(), 3f, tokens.accentColor)
        canvas.drawText("Local Sandboxed", (innerX + 71).toFloat(), legY.toFloat(), 0xFF8C9AB3.toInt(), 0.78f)
        val legendRightX = innerX + 71 + canvas.measureText("Local Sandboxed", 0.78f) + 12
        modulesController.lastStatusMessage?.let { status ->
            val maxStatusW = (innerX + innerW - legendRightX).coerceAtLeast(48)
            val sw = canvas.measureText(status, 0.78f)
            UiDrawPrimitives.drawTextTruncated(canvas, status, (innerX + innerW - min(sw, maxStatusW)).toFloat(), legY.toFloat(), maxStatusW, tokens.accentColor, 0.78f)
        }

        // Body (only reserve scrollbar gutter when overflowing!)
        val bodyTop = legY + 16
        val bodyH = (pane.bottom - 20 - bodyTop).coerceAtLeast(40)
        val bodyRect = UiRect(innerX, bodyTop, innerW, bodyH)

        val initialMeasuredH = measureModulesContentHeight(innerW)
        val contentW = if (initialMeasuredH > bodyH) innerW - 10 else innerW
        val measuredH = if (contentW == innerW) initialMeasuredH else measureModulesContentHeight(contentW)
        modulesController.updateScrollBounds(measuredH, bodyH)
        if (interactive) {
            scrollZones.add(ScrollZone(bodyRect) { delta -> modulesController.scroll(delta) })
        }

        val modCardBg = cardSurface(0x141925)
        canvas.pushScissor(pane.x + 4, bodyRect.y, pane.w - 8, bodyRect.h)
        var y = bodyRect.y - modulesController.scrollOffset
        when (modulesController.activeTab) {
            ModulesOverlayTab.INSTALLED -> {
                val installedRows = modulesController.installedRows()
                if (installedRows.isEmpty()) {
                    val emptyMsg = if (modulesController.searchOrGitUrl.isNotBlank()) {
                        "No installed modules match '${modulesController.searchOrGitUrl}'."
                    } else {
                        "No modules installed yet."
                    }
                    UiDrawPrimitives.drawTextTruncated(canvas, emptyMsg, (bodyRect.x + 8).toFloat(), (y + 12).toFloat(), (contentW - 16).coerceAtLeast(60), 0xFF7B88A3.toInt(), 0.86f)
                }
                for (row in installedRows) {
                    val rec = row.record
                    val isBuiltIn = modulesController.isBuiltInModule(rec.manifest.id)
                    val tileCols = modulesController.featureTileColumnsForWidth(contentW)
                    val tileRows = if (row.expanded) (row.tiles.size + tileCols - 1) / tileCols else 0
                    val cardH = if (row.expanded) 78 + 26 + tileRows * 24 + 8 else 64
                    val cRect = UiRect(bodyRect.x, y, contentW, cardH)
                    if (cRect.bottom >= bodyRect.y - 6 && cRect.y <= bodyRect.bottom + 6) {
                        UiDrawPrimitives.fillRoundedRect(canvas, cRect.x.toFloat(), cRect.y.toFloat(), cRect.w.toFloat(), cRect.h.toFloat(), 8f, modCardBg)
                        UiDrawPrimitives.strokeRoundedRect(canvas, cRect.x.toFloat(), cRect.y.toFloat(), cRect.w.toFloat(), cRect.h.toFloat(), 8f, if (row.expanded) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.55) else 0xFF212A3D.toInt(), 1f)

                        // Right action buttons first so left-side title/meta width is measured dynamically against actual button cluster!
                        var bx = cRect.right - 10
                        val btnY = cRect.y + 11
                        if (!isBuiltIn) {
                            val confirming = modulesController.isConfirmUninstallArmed(rec.manifest.id)
                            val uLbl = if (confirming) "Confirm?" else "Remove"
                            val uw = (canvas.measureText(uLbl, 0.78f) + 16).coerceAtLeast(52)
                            val uRect = UiRect(bx - uw, btnY, uw, 20)
                            UiDrawPrimitives.drawActionButton(
                                canvas = canvas,
                                rect = uRect,
                                label = uLbl,
                                bgArgb = if (confirming) 0xFF7A2029.toInt() else 0xFF21161C.toInt(),
                                borderArgb = if (confirming) 0xFFEF4444.toInt() else 0xFF42222C.toInt(),
                                textArgb = if (confirming) 0xFFFFFFFF.toInt() else 0xFFF87171.toInt(),
                                radius = 5f,
                                scale = 0.78f,
                                bold = confirming,
                            )
                            if (interactive) {
                                intersectRect(uRect, bodyRect)?.let {
                                    clickRegions.add(ClickRegion(it, keepsModuleConfirm = true, onLeft = {
                                        if (confirming) modulesController.uninstallModule(rec.manifest.id)
                                        else modulesController.armConfirmUninstall(rec.manifest.id)
                                    }))
                                }
                            }
                            bx = uRect.x - 6
                        }

                        if (rec.archivePath != null) {
                            val rRect = UiRect(bx - 52, btnY, 52, 20)
                            val rVis = intersectRect(rRect, bodyRect)
                            val rHov = interactive && rVis != null && rVis.contains(mouseX.toDouble(), mouseY.toDouble())
                            UiDrawPrimitives.drawActionButton(
                                canvas = canvas,
                                rect = rRect,
                                label = "Reload",
                                bgArgb = if (rHov) 0xFF232D42.toInt() else 0xFF1A2233.toInt(),
                                borderArgb = 0xFF2B3650.toInt(),
                                textArgb = 0xFFC5D0E4.toInt(),
                                radius = 5f,
                                scale = 0.78f,
                            )
                            if (interactive && rVis != null) clickRegions.add(ClickRegion(rVis, onLeft = { modulesController.reloadModule(rec.manifest.id) }))
                            bx = rRect.x - 6
                        }

                        val cfgRect = UiRect(bx - 64, btnY, 64, 20)
                        val cfgVis = intersectRect(cfgRect, bodyRect)
                        val cfgHov = interactive && cfgVis != null && cfgVis.contains(mouseX.toDouble(), mouseY.toDouble())
                        UiDrawPrimitives.drawActionButton(
                            canvas = canvas,
                            rect = cfgRect,
                            label = "Configure",
                            bgArgb = UiDrawPrimitives.multiplyAlpha(tokens.accentColor, if (cfgHov) 0.34 else 0.22),
                            borderArgb = UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.50),
                            textArgb = tokens.accentColor,
                            radius = 5f,
                            scale = 0.78f,
                        )
                        if (interactive && cfgVis != null) clickRegions.add(ClickRegion(cfgVis, onLeft = { controller.focusModuleFeatures(rec.manifest.id) }))
                        bx = cfgRect.x - 6

                        val cntTxt = "${row.enabledCount}/${row.totalCount} on"
                        val cntW = canvas.measureText(cntTxt, 0.78f) + 14
                        val cntRect = UiRect(bx - cntW, btnY, cntW, 20)
                        UiDrawPrimitives.drawActionButton(
                            canvas = canvas,
                            rect = cntRect,
                            label = cntTxt,
                            bgArgb = 0xFF1A2132.toInt(),
                            borderArgb = 0,
                            textArgb = if (row.enabledCount > 0) 0xFF56D364.toInt() else 0xFF8C9AB3.toInt(),
                            radius = 5f,
                            scale = 0.78f,
                            drawBorder = false,
                        )

                        val isVerified = rec.channel == dev.skyblock.platform.registry.ModuleChannel.STANDARD_VERIFIED
                        val dotCol = if (isVerified) tokens.semanticVerifiedGreen else tokens.accentColor
                        UiDrawPrimitives.fillCircle(canvas, (cRect.x + 14).toFloat(), (cRect.y + 18).toFloat(), 3.5f, dotCol)
                        val leftAvail = (cntRect.x - (cRect.x + 24) - 8).coerceAtLeast(48)
                        val nameW = min(canvas.measureStyledText(rec.manifest.name, 0.98f, bold = true), leftAvail)
                        UiDrawPrimitives.drawTextTruncated(canvas, rec.manifest.name, (cRect.x + 24).toFloat(), (cRect.y + 12).toFloat(), leftAvail, 0xFFF8FAFC.toInt(), 0.98f, bold = true)
                        val metaAvail = cntRect.x - (cRect.x + 32 + nameW) - 8
                        if (metaAvail > 28) {
                            val metaStr = "v${rec.manifest.version} · ${if (isVerified) "Verified" else "Local"} · ${rec.manifest.repository.removePrefix("https://")}"
                            UiDrawPrimitives.drawTextTruncated(canvas, metaStr, (cRect.x + 32 + nameW).toFloat(), (cRect.y + 14).toFloat(), metaAvail, 0xFF7D8AA4.toInt(), 0.78f)
                        }

                        // Permission summary line (clear 9dp breathing room beneath button row!)
                        UiDrawPrimitives.drawTextTruncated(canvas, modulesController.formatPermissionAudit(rec), (cRect.x + 24).toFloat(), (cRect.y + 40).toFloat(), (cRect.w - 36).coerceAtLeast(60), 0xFF8E9BB5.toInt(), 0.78f)

                        // Expandable click area on left header
                        if (interactive) {
                            intersectRect(UiRect(cRect.x, cRect.y, (cntRect.x - cRect.x - 4).coerceAtLeast(40), 58), bodyRect)?.let {
                                clickRegions.add(ClickRegion(it, onLeft = { modulesController.toggleAccordion(rec.manifest.id) }))
                            }
                        }

                        if (row.expanded) {
                            UiDrawPrimitives.drawHorizontalDivider(canvas, cRect.x + 12, cRect.y + 54, cRect.w - 24, 0xFF1F2739.toInt())
                            // Pack bulk actions (with auto-expiring confirmation for Enable All on large packs!)
                            val actY = cRect.y + 60
                            val confirmAll = modulesController.isConfirmEnableAllArmed(rec.manifest.id)
                            val enLbl = if (confirmAll) "Confirm Enable All (${row.totalCount})?" else "Enable All"
                            val enW = (canvas.measureText(enLbl, 0.78f) + 18).coerceAtLeast(66)
                            val enRect = UiRect(cRect.x + 12, actY, enW, 18)
                            UiDrawPrimitives.drawActionButton(
                                canvas = canvas,
                                rect = enRect,
                                label = enLbl,
                                bgArgb = if (confirmAll) tokens.accentColor else 0xFF1A2336.toInt(),
                                borderArgb = UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.45),
                                textArgb = if (confirmAll) 0xFFFFFFFF.toInt() else tokens.accentColor,
                                radius = 4.5f,
                                scale = 0.78f,
                                bold = confirmAll,
                            )
                            val disRect = UiRect(enRect.right + 8, actY, 68, 18)
                            UiDrawPrimitives.drawActionButton(
                                canvas = canvas,
                                rect = disRect,
                                label = "Disable All",
                                bgArgb = 0xFF1A2132.toInt(),
                                borderArgb = 0xFF28334A.toInt(),
                                textArgb = 0xFF96A3BC.toInt(),
                                radius = 4.5f,
                                scale = 0.78f,
                            )
                            if (interactive) {
                                intersectRect(enRect, bodyRect)?.let {
                                    clickRegions.add(ClickRegion(it, keepsModuleConfirm = true, onLeft = {
                                        if (row.totalCount > 6 && !confirmAll) modulesController.armConfirmEnableAll(rec.manifest.id)
                                        else {
                                            modulesController.clearPendingConfirmations()
                                            modulesController.enableWholePack(rec.manifest.id)
                                        }
                                    }))
                                }
                                intersectRect(disRect, bodyRect)?.let { clickRegions.add(ClickRegion(it, onLeft = { modulesController.disableAll(rec.manifest.id) })) }
                            }

                            val tileW = (cRect.w - 24 - (tileCols - 1) * 8) / tileCols
                            row.tiles.forEachIndexed { tidx, tile ->
                                val tr = tidx / tileCols
                                val tc = tidx % tileCols
                                val tileRect = UiRect(cRect.x + 12 + tc * (tileW + 8), actY + 24 + tr * 24, tileW, 20)
                                val tVis = intersectRect(tileRect, bodyRect) ?: return@forEachIndexed
                                UiDrawPrimitives.fillRoundedRect(canvas, tileRect.x.toFloat(), tileRect.y.toFloat(), tileRect.w.toFloat(), 20f, 4.5f, if (tile.enabled) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.20) else 0xFF181F2E.toInt())
                                UiDrawPrimitives.drawToggleSwitch(canvas, (tileRect.right - 28).toFloat(), (tileRect.y + 4).toFloat(), 22f, 12f, tile.enabled, tokens.accentColor)
                                UiDrawPrimitives.drawTextTruncated(canvas, tile.displayName, (tileRect.x + 8).toFloat(), (tileRect.y + 5.5f), tileRect.w - 42, if (tile.enabled) 0xFFF8FAFC.toInt() else 0xFFA4B0C6.toInt(), 0.80f)
                                if (interactive) {
                                    clickRegions.add(ClickRegion(tVis, onLeft = { modulesController.toggleFeatureInPack(rec.manifest.id, tile.featureId) }))
                                }
                            }
                        }
                    }
                    y += cardH + 8
                }
            }

            ModulesOverlayTab.LIBRARIES -> {
                val libs = modulesController.libraryModules()
                if (libs.isEmpty()) {
                    canvas.drawText("No shared library modules loaded.", (bodyRect.x + 8).toFloat(), (y + 12).toFloat(), 0xFF7B88A3.toInt(), 0.88f)
                } else {
                    for (lib in libs) {
                        val lRect = UiRect(bodyRect.x, y, contentW, 50)
                        UiDrawPrimitives.fillRoundedRect(canvas, lRect.x.toFloat(), lRect.y.toFloat(), lRect.w.toFloat(), 50f, 7f, 0xFF141925.toInt())
                        UiDrawPrimitives.strokeRoundedRect(canvas, lRect.x.toFloat(), lRect.y.toFloat(), lRect.w.toFloat(), 50f, 7f, 0xFF212A3D.toInt(), 1f)
                        canvas.drawStyledText("${lib.manifest.name} v${lib.manifest.version}", (lRect.x + 12).toFloat(), (lRect.y + 10).toFloat(), 0xFFF8FAFC.toInt(), 0.92f, bold = true)
                        val expTxt = "Exports: ${lib.manifest.exportedPackages.joinToString(", ").ifEmpty { "none" }} · ${modulesController.dependentCount(lib.manifest.id)} dependents"
                        UiDrawPrimitives.drawTextTruncated(canvas, expTxt, (lRect.x + 12).toFloat(), (lRect.y + 28).toFloat(), lRect.w - 24, 0xFF8C9AB3.toInt(), 0.80f)
                        y += 58
                    }
                }
            }

            ModulesOverlayTab.REGISTRY, ModulesOverlayTab.ALPHA -> {
                val releases = if (modulesController.activeTab == ModulesOverlayTab.ALPHA) modulesController.alphaResults() else modulesController.registryResults()
                if (modulesController.activeTab == ModulesOverlayTab.ALPHA && !controller.runtime.unsafeAlphaEnabled) {
                    val enBtnW = 86
                    val textMaxW = (contentW - enBtnW - 32).coerceAtLeast(80)
                    val warnSub = "Alpha Mixin modules bypass the bytecode sandbox and are pinned to MC $runningMcVersion."
                    val subLines = UiTextUtils.wrapLines(warnSub, textMaxW, { canvas.measureText(it, 0.80f) }, maxLines = 3)
                    val subLineH = canvas.lineHeight(0.80f) + 3
                    val bannerH = max(56, 28 + subLines.size * subLineH + 10)
                    val banner = UiRect(bodyRect.x, y, contentW, bannerH)
                    UiDrawPrimitives.fillRoundedRect(canvas, banner.x.toFloat(), banner.y.toFloat(), banner.w.toFloat(), bannerH.toFloat(), 7f, 0xFF221A14.toInt())
                    UiDrawPrimitives.strokeRoundedRect(canvas, banner.x.toFloat(), banner.y.toFloat(), banner.w.toFloat(), bannerH.toFloat(), 7f, 0xFF6B4C22.toInt(), 1f)
                    UiDrawPrimitives.drawTextTruncated(canvas, "Alpha Mixin Channel Disabled", (banner.x + 12).toFloat(), (banner.y + 10).toFloat(), textMaxW, tokens.semanticSandboxWarningAmber, 0.90f, bold = true)
                    subLines.forEachIndexed { idx, line ->
                        canvas.drawText(line, (banner.x + 12).toFloat(), (banner.y + 28 + idx * subLineH).toFloat(), 0xFFC5B49A.toInt(), 0.80f)
                    }
                    val enBtn = UiRect(banner.right - enBtnW - 12, banner.y + (bannerH - 24) / 2, enBtnW, 24)
                    UiDrawPrimitives.drawActionButton(
                        canvas = canvas,
                        rect = enBtn,
                        label = "Enable Alpha",
                        bgArgb = 0xFF5C3E18.toInt(),
                        borderArgb = 0xFF8C6226.toInt(),
                        textArgb = 0xFFFDE68A.toInt(),
                        radius = 5f,
                        scale = 0.80f,
                    )
                    if (interactive) intersectRect(enBtn, bodyRect)?.let { clickRegions.add(ClickRegion(it, onLeft = { controller.runtime.unsafeAlphaEnabled = true })) }
                    y += bannerH + 10
                }
                if (releases.isEmpty()) {
                    val emptyLines = UiTextUtils.wrapLines(
                        "No releases found. Paste a GitHub release URL above to inspect and install.",
                        (contentW - 16).coerceAtLeast(80),
                        { canvas.measureText(it, 0.86f) },
                        maxLines = 3,
                    )
                    val eLineH = canvas.lineHeight(0.86f) + 3
                    emptyLines.forEachIndexed { idx, line ->
                        canvas.drawText(line, (bodyRect.x + 8).toFloat(), (y + 12 + idx * eLineH).toFloat(), 0xFF7B88A3.toInt(), 0.86f)
                    }
                } else {
                    for (rel in releases) {
                        val rRect = UiRect(bodyRect.x, y, contentW, 54)
                        UiDrawPrimitives.fillRoundedRect(canvas, rRect.x.toFloat(), rRect.y.toFloat(), rRect.w.toFloat(), 54f, 7f, 0xFF141925.toInt())
                        UiDrawPrimitives.strokeRoundedRect(canvas, rRect.x.toFloat(), rRect.y.toFloat(), rRect.w.toFloat(), 54f, 7f, 0xFF212A3D.toInt(), 1f)
                        canvas.drawStyledText("${rel.manifest.name} v${rel.manifest.version}", (rRect.x + 12).toFloat(), (rRect.y + 10).toFloat(), 0xFFF8FAFC.toInt(), 0.92f, bold = true)
                        UiDrawPrimitives.drawTextTruncated(canvas, rel.manifest.repository, (rRect.x + 12).toFloat(), (rRect.y + 29).toFloat(), rRect.w - 110, 0xFF8C9AB3.toInt(), 0.80f)
                        val instBtn = UiRect(rRect.right - 74, rRect.y + 15, 62, 24)
                        UiDrawPrimitives.drawActionButton(
                            canvas = canvas,
                            rect = instBtn,
                            label = "Install",
                            bgArgb = tokens.accentColor,
                            borderArgb = 0,
                            textArgb = 0xFFFFFFFF.toInt(),
                            radius = 5f,
                            scale = 0.82f,
                            bold = true,
                            drawBorder = false,
                        )
                        if (interactive) intersectRect(instBtn, bodyRect)?.let { clickRegions.add(ClickRegion(it, onLeft = {
                            modulesController.searchFocused = false
                            modalController.openInstallPrompt(rel)
                        })) }
                        y += 62
                    }
                }
            }
        }
        canvas.popScissor()

        renderInteractiveScrollbar(
            canvas, bodyRect.right - 5, bodyRect.y + 2, bodyRect.h - 4,
            modulesController.scrollOffset, modulesController.maxScroll, measuredH, tokens.accentColor,
            interactive,
        ) { next -> modulesController.scrollOffset = next }
        val footerTxt = "Strata · Fabric $runningMcVersion · ${modulesController.totalInstalledCount()} modules · ${controller.totalCatalogSlotCount()} catalog features (${modulesController.totalRawFeatureCount()} implementations)"
        UiDrawPrimitives.drawTextTruncated(
            canvas,
            footerTxt,
            innerX.toFloat(),
            (pane.bottom - 13).toFloat(),
            innerW,
            0xFF66748E.toInt(),
            0.74f,
        )
    }

    private fun measureModulesContentHeight(contentW: Int): Int = when (modulesController.activeTab) {
        ModulesOverlayTab.INSTALLED -> modulesController.installedRows().sumOf { row ->
            val cols = modulesController.featureTileColumnsForWidth(contentW)
            val rows = if (row.expanded) (row.tiles.size + cols - 1) / cols else 0
            (if (row.expanded) 78 + 26 + rows * 24 + 8 else 64) + 8
        }
        ModulesOverlayTab.LIBRARIES -> (modulesController.libraryModules().size * 58).coerceAtLeast(40)
        ModulesOverlayTab.REGISTRY -> (modulesController.registryResults().size * 62).coerceAtLeast(40)
        ModulesOverlayTab.ALPHA -> (modulesController.alphaResults().size * 62 + 86).coerceAtLeast(100)
    }

    // =========================================================================
    // View E: Integrated Human-Readable Dev Console & Profiler Pane
    // =========================================================================

    private fun renderDevConsolePane(
        canvas: UiCanvas,
        pane: UiRect,
        devCtrl: DevOverlayController,
        tokens: UiThemeTokens,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val pad = 16
        val innerX = pane.x + pad
        val innerW = pane.w - pad * 2
        val snap = devCtrl.snapshot()
        val topY = pane.y + 14

        // Top tabs + Actions (Profiler tab displays global active count matching left rail!)
        val globalActiveCount = controller.runtime.loadedModules().sumOf { mod ->
            mod.featuresById.keys.count { fid ->
                val st = controller.runtime.featureState(mod.manifest.id, fid)
                st == LifecycleState.ENABLED || st == LifecycleState.CRASHED_PAUSED
            }
        }
        val profLabel = "Profiler ($globalActiveCount active)"
        val diagLabel = "Diagnostics (${snap.diagnostics.size})"
        val pW = canvas.measureStyledText(profLabel, 0.88f, bold = devCtrl.consoleTab == DevConsoleTab.PROFILER) + 18
        val dW = canvas.measureStyledText(diagLabel, 0.88f, bold = devCtrl.consoleTab == DevConsoleTab.DIAGNOSTICS) + 18

        val pTab = UiRect(innerX, topY, pW, 24)
        val dTab = UiRect(pTab.right + 6, topY, dW, 24)
        for ((tab, rect, lbl) in listOf(Triple(DevConsoleTab.PROFILER, pTab, profLabel), Triple(DevConsoleTab.DIAGNOSTICS, dTab, diagLabel))) {
            val sel = devCtrl.consoleTab == tab
            val hov = interactive && rect.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.drawActionButton(
                canvas = canvas,
                rect = rect,
                label = lbl,
                bgArgb = if (sel) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.24) else if (hov) 0x16FFFFFF else 0,
                borderArgb = if (sel) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.65) else 0,
                textArgb = if (sel) 0xFFF8FAFC.toInt() else 0xFF8E9BB5.toInt(),
                radius = 6f,
                scale = 0.86f,
                bold = sel,
                drawBorder = sel,
            )
            if (interactive) clickRegions.add(ClickRegion(rect, onLeft = { devCtrl.selectConsoleTab(tab) }))
        }

        // Right-side actions (wrap cleanly onto row 2 on narrow 720p screens so tabs never overlap!)
        val actionsWrap = (pW + dW + 6 + 226) > innerW
        val actionsY = if (actionsWrap) topY + 30 else topY
        val relRect = UiRect(innerX + innerW - 60, actionsY, 60, 24)
        val hudBtnRect = UiRect(relRect.x - 86, actionsY, 80, 24)
        val rstRect = UiRect(hudBtnRect.x - 74, actionsY, 68, 24)

        UiDrawPrimitives.drawActionButton(
            canvas = canvas,
            rect = relRect,
            label = "Reload",
            bgArgb = tokens.accentColor,
            borderArgb = 0,
            textArgb = 0xFFFFFFFF.toInt(),
            radius = 5.5f,
            scale = 0.82f,
            bold = true,
            drawBorder = false,
        )
        if (interactive) clickRegions.add(ClickRegion(relRect, onLeft = { devCtrl.reloadActiveDevModule() }))

        val hudOn = controller.devOverlayVisible
        val hudLbl = if (hudOn) "HUD: On" else "HUD: Off"
        UiDrawPrimitives.drawActionButton(
            canvas = canvas,
            rect = hudBtnRect,
            label = hudLbl,
            bgArgb = if (hudOn) 0x283FB950 else 0xFF171D2B.toInt(),
            borderArgb = if (hudOn) tokens.semanticVerifiedGreen else 0xFF283247.toInt(),
            textArgb = if (hudOn) 0xFF56D364.toInt() else 0xFF97A4BC.toInt(),
            radius = 5.5f,
            scale = 0.80f,
        )
        if (interactive) {
            clickRegions.add(ClickRegion(hudBtnRect, onLeft = {
                val next = !controller.devOverlayVisible
                controller.devOverlayVisible = next
                devCtrl.visible = next
                onToggleDevOverlay(next)
            }))
        }

        val actionLbl = if (devCtrl.consoleTab == DevConsoleTab.DIAGNOSTICS) "Clear" else "Reset"
        UiDrawPrimitives.drawActionButton(
            canvas = canvas,
            rect = rstRect,
            label = actionLbl,
            bgArgb = 0xFF171D2B.toInt(),
            borderArgb = 0xFF283247.toInt(),
            textArgb = 0xFF97A4BC.toInt(),
            radius = 5.5f,
            scale = 0.80f,
        )
        if (interactive) {
            clickRegions.add(ClickRegion(rstRect, onLeft = {
                if (devCtrl.consoleTab == DevConsoleTab.DIAGNOSTICS) devCtrl.clearDiagnostics()
                else devCtrl.resetProfiler()
            }))
        }

        // Module Filter Pills (wrapping cleanly so >5 modules never disappear!)
        var curY = actionsY + 32
        var px = innerX
        val mods = devCtrl.availableFeatureModules()
        for (mid in mods) {
            val mName = controller.runtime.getModule(mid)?.manifest?.name ?: mid
            val pw = canvas.measureText(mName, 0.80f) + 16
            if (px + pw > innerX + innerW && px > innerX) {
                px = innerX
                curY += 24
            }
            val sel = snap.activeDevModuleId == mid
            val mRect = UiRect(px, curY, pw, 20)
            UiDrawPrimitives.fillRoundedRect(canvas, mRect.x.toFloat(), mRect.y.toFloat(), pw.toFloat(), 20f, 5f, if (sel) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.25) else 0xFF141925.toInt())
            UiDrawPrimitives.strokeRoundedRect(canvas, mRect.x.toFloat(), mRect.y.toFloat(), pw.toFloat(), 20f, 5f, if (sel) tokens.accentColor else 0xFF222B3E.toInt(), 1f)
            canvas.drawText(mName, (mRect.x + 8).toFloat(), (mRect.y + 6).toFloat(), if (sel) 0xFFF8FAFC.toInt() else 0xFF94A1BA.toInt(), 0.80f)
            if (interactive) clickRegions.add(ClickRegion(mRect, onLeft = { devCtrl.selectModule(mid) }))
            px += pw + 6
        }
        curY += 28

        val bodyH = (pane.bottom - 30 - curY).coerceAtLeast(40)
        val bodyRect = UiRect(innerX, curY, innerW, bodyH)
        val devRowBg = cardSurface(0x141925)

        if (devCtrl.consoleTab == DevConsoleTab.PROFILER) {
            val tableTop = curY + 18
            val tableRect = UiRect(bodyRect.x, tableTop, bodyRect.w, (bodyRect.bottom - tableTop).coerceAtLeast(30))

            val sorted = snap.featureHealth.sortedWith(
                compareByDescending<dev.skyblock.platform.runtime.FeatureHealthSnapshot> { it.state == LifecycleState.CRASHED_PAUSED }
                    .thenByDescending { it.state == LifecycleState.ENABLED }
                    .thenByDescending { it.peakExecutionMs }
                    .thenBy { devCtrl.featureDisplayName(it.key.moduleId, it.key.featureId) }
            )
            val activeRows = sorted.filter { it.state == LifecycleState.ENABLED || it.state == LifecycleState.CRASHED_PAUSED || it.totalCalls > 0L || it.trackedResources > 0 }
            val idleRows = sorted.filter { it !in activeRows }
            // Scale cost bar against a realistic 16.6ms (60 FPS) frame budget floor so 1.99ms doesn't look pegged at 100%!
            val budgetCeilingMs = max(16.6, activeRows.maxOfOrNull { it.peakExecutionMs } ?: 16.6)

            val measuredH = activeRows.size * 26 + (if (idleRows.isNotEmpty()) 30 + (if (devCtrl.idleProfilerExpanded) idleRows.size * 24 else 0) else 0) + 16
            devCtrl.updateConsoleScrollBounds(measuredH, tableRect.h)
            val contentW = if (devCtrl.consoleMaxScroll > 0) innerW - 10 else innerW

            // Crisp column headers (flush right when non-scrollable!)
            val colAvgX = bodyRect.x + contentW - 228
            val colPeakX = bodyRect.x + contentW - 168
            val colBarX = bodyRect.x + contentW - 110
            val colBarW = 54
            val colResX = bodyRect.x + contentW - 40
            canvas.drawStyledText("FEATURE", (bodyRect.x + 12).toFloat(), curY.toFloat(), 0xFF6B7894.toInt(), 0.74f, bold = true)
            canvas.drawStyledText("AVG", colAvgX.toFloat(), curY.toFloat(), 0xFF6B7894.toInt(), 0.74f, bold = true)
            canvas.drawStyledText("PEAK", colPeakX.toFloat(), curY.toFloat(), 0xFF6B7894.toInt(), 0.74f, bold = true)
            canvas.drawStyledText("FRAME %", colBarX.toFloat(), curY.toFloat(), 0xFF6B7894.toInt(), 0.74f, bold = true)
            canvas.drawStyledText("RES", colResX.toFloat(), curY.toFloat(), 0xFF6B7894.toInt(), 0.74f, bold = true)
            UiDrawPrimitives.drawHorizontalDivider(canvas, bodyRect.x, curY + 13, contentW, 0xFF1F2739.toInt())

            if (interactive) scrollZones.add(ScrollZone(tableRect) { delta -> devCtrl.scrollConsole(delta) })

            canvas.pushScissor(pane.x + 4, tableRect.y, pane.w - 8, tableRect.h)
            var ry = tableRect.y - devCtrl.consoleScrollOffset
            if (activeRows.isEmpty()) {
                canvas.drawText("No active features in this module. Enable a feature to see live timings.", (tableRect.x + 10).toFloat(), (ry + 8).toFloat(), 0xFF7B88A3.toInt(), 0.84f)
                ry += 28
            } else {
                for (fh in activeRows) {
                    val rRect = UiRect(tableRect.x, ry, contentW, 23)
                    val rVis = intersectRect(rRect, tableRect)
                    if (rVis != null) {
                        val crashed = fh.state == LifecycleState.CRASHED_PAUSED
                        val hov = interactive && rVis.contains(mouseX.toDouble(), mouseY.toDouble())
                        UiDrawPrimitives.fillRoundedRect(canvas, rRect.x.toFloat(), rRect.y.toFloat(), rRect.w.toFloat(), 23f, 5f, if (crashed) cardSurface(0x25151C) else if (hov) cardSurface(0x1A2233) else devRowBg)
                        val dotCol = when (fh.state) {
                            LifecycleState.ENABLED -> tokens.semanticVerifiedGreen
                            LifecycleState.CRASHED_PAUSED -> tokens.semanticCrashRed
                            else -> 0xFF6B7894.toInt()
                        }
                        UiDrawPrimitives.fillCircle(canvas, (rRect.x + 10).toFloat(), rRect.centerY.toFloat(), 3f, dotCol)
                        val name = devCtrl.featureDisplayName(fh.key.moduleId, fh.key.featureId)
                        val retryReserve = if (crashed) 52 else 0
                        UiDrawPrimitives.drawTextTruncated(canvas, name, (rRect.x + 20).toFloat(), (rRect.y + 7).toFloat(), (colAvgX - rRect.x - 28 - retryReserve).coerceAtLeast(60), 0xFFF2F6FD.toInt(), 0.84f)

                        if (crashed) {
                            val retryBtn = UiRect(colAvgX - 50, rRect.y + 3, 44, 17)
                            UiDrawPrimitives.drawActionButton(
                                canvas = canvas,
                                rect = retryBtn,
                                label = "Retry",
                                bgArgb = 0xFF3E1C26.toInt(),
                                borderArgb = tokens.semanticCrashRed,
                                textArgb = 0xFFFECACA.toInt(),
                                radius = 4f,
                                scale = 0.74f,
                                bold = true,
                            )
                            if (interactive) {
                                intersectRect(retryBtn, tableRect)?.let { rb ->
                                    clickRegions.add(ClickRegion(rb, onLeft = { devCtrl.retryFeature(fh.key.moduleId, fh.key.featureId) }))
                                }
                            }
                        }

                        canvas.drawText(formatMs(fh.avgExecutionMs), colAvgX.toFloat(), (rRect.y + 7).toFloat(), 0xFFC5CEE0.toInt(), 0.80f)
                        canvas.drawText(formatMs(fh.peakExecutionMs), colPeakX.toFloat(), (rRect.y + 7).toFloat(), if (fh.peakExecutionMs > 4.0) tokens.semanticSandboxWarningAmber else 0xFF9AA7C0.toInt(), 0.80f)

                        // Frame-budget peak bar (scaled against 16.6ms so 1.99ms renders ~12% rather than 100%)
                        UiDrawPrimitives.fillRoundedRect(canvas, colBarX.toFloat(), (rRect.y + 9).toFloat(), colBarW.toFloat(), 5f, 2.5f, 0xFF1E2638.toInt())
                        val fillW = ((fh.peakExecutionMs / budgetCeilingMs).coerceIn(0.0, 1.0) * colBarW).roundToInt().coerceAtLeast(if (fh.peakExecutionMs > 0.01) 3 else 0)
                        if (fillW > 0) UiDrawPrimitives.fillRoundedRect(canvas, colBarX.toFloat(), (rRect.y + 9).toFloat(), fillW.toFloat(), 5f, 2.5f, if (fh.peakExecutionMs > 4.0) tokens.semanticSandboxWarningAmber else tokens.accentColor)

                        canvas.drawText("${fh.trackedResources}", colResX.toFloat(), (rRect.y + 7).toFloat(), 0xFF8C9AB3.toInt(), 0.80f)
                        if (interactive) {
                            val rowClickW = if (crashed) (colAvgX - 54 - rRect.x).coerceAtLeast(24) else rRect.w
                            intersectRect(UiRect(rRect.x, rRect.y, rowClickW, rRect.h), tableRect)?.let { rc ->
                                clickRegions.add(ClickRegion(rc, onLeft = { controller.openFeatureInspector(fh.key.moduleId, fh.key.featureId) }))
                            }
                        }
                    }
                    ry += 26
                }
            }

            // Collapsible Idle Features group (eliminates wall of 36 zeros!)
            if (idleRows.isNotEmpty()) {
                val accRect = UiRect(tableRect.x, ry + 4, contentW, 22)
                val accVis = intersectRect(accRect, tableRect)
                if (accVis != null) {
                    val hov = interactive && accVis.contains(mouseX.toDouble(), mouseY.toDouble())
                    UiDrawPrimitives.fillRoundedRect(canvas, accRect.x.toFloat(), accRect.y.toFloat(), accRect.w.toFloat(), 22f, 5f, if (hov) 0xFF1A2233.toInt() else 0xFF121722.toInt())
                    UiDrawPrimitives.drawChevron(canvas, (accRect.x + 12).toFloat(), accRect.centerY.toFloat(), devCtrl.idleProfilerExpanded, 0xFF8C9AB3.toInt())
                    canvas.drawText("Idle / disabled features (${idleRows.size})", (accRect.x + 22).toFloat(), (accRect.y + 7).toFloat(), 0xFF8C9AB3.toInt(), 0.82f)
                    if (interactive) clickRegions.add(ClickRegion(accVis, onLeft = { devCtrl.idleProfilerExpanded = !devCtrl.idleProfilerExpanded }))
                }
                ry += 30
                if (devCtrl.idleProfilerExpanded) {
                    for (fh in idleRows) {
                        val rRect = UiRect(tableRect.x, ry, contentW, 21)
                        val rVis = intersectRect(rRect, tableRect)
                        if (rVis != null) {
                            val hov = interactive && rVis.contains(mouseX.toDouble(), mouseY.toDouble())
                            if (hov) UiDrawPrimitives.fillRoundedRect(canvas, rRect.x.toFloat(), rRect.y.toFloat(), rRect.w.toFloat(), 21f, 4f, 0x12FFFFFF)
                            val name = devCtrl.featureDisplayName(fh.key.moduleId, fh.key.featureId)
                            UiDrawPrimitives.drawTextTruncated(canvas, name, (rRect.x + 20).toFloat(), (rRect.y + 6).toFloat(), (colAvgX - rRect.x - 30).coerceAtLeast(60), 0xFF7B88A3.toInt(), 0.80f)
                            canvas.drawText("idle", colAvgX.toFloat(), (rRect.y + 6).toFloat(), 0xFF5D6A84.toInt(), 0.78f)
                            if (interactive) clickRegions.add(ClickRegion(rVis, onLeft = { controller.openFeatureInspector(fh.key.moduleId, fh.key.featureId) }))
                        }
                        ry += 24
                    }
                }
            }
            canvas.popScissor()
            renderInteractiveScrollbar(
                canvas, tableRect.right - 5, tableRect.y + 2, tableRect.h - 4,
                devCtrl.consoleScrollOffset, devCtrl.consoleMaxScroll, measuredH, tokens.accentColor,
                interactive,
            ) { next -> devCtrl.consoleScrollOffset = next }
        } else {
            val diags = snap.diagnostics
            val measuredH = (diags.size * 72).coerceAtLeast(40)
            devCtrl.updateConsoleScrollBounds(measuredH, bodyRect.h)
            val diagContentW = if (devCtrl.consoleMaxScroll > 0) innerW - 10 else innerW
            if (interactive) scrollZones.add(ScrollZone(bodyRect) { delta -> devCtrl.scrollConsole(delta) })
            canvas.pushScissor(pane.x + 4, bodyRect.y, pane.w - 8, bodyRect.h)
            if (diags.isEmpty()) {
                canvas.drawText("No crashes, sandbox violations, or reload errors recorded.", (bodyRect.x + 8).toFloat(), (bodyRect.y + 12).toFloat(), 0xFF7B88A3.toInt(), 0.88f)
            } else {
                var dy = bodyRect.y - devCtrl.consoleScrollOffset
                val now = System.currentTimeMillis()
                for (diag in diags) {
                    val dRect = UiRect(bodyRect.x, dy, diagContentW, 64)
                    if (dRect.bottom >= bodyRect.y && dRect.y <= bodyRect.bottom) {
                        UiDrawPrimitives.fillRoundedRect(canvas, dRect.x.toFloat(), dRect.y.toFloat(), dRect.w.toFloat(), 64f, 7f, cardSurface(0x161A25))
                        val barCol = when (diag.kind) {
                            DiagnosticKind.FEATURE_CRASH -> tokens.semanticCrashRed
                            DiagnosticKind.SANDBOX_VIOLATION -> tokens.semanticSandboxWarningAmber
                            else -> tokens.accentColor
                        }
                        UiDrawPrimitives.fillRoundedRect(canvas, (dRect.x + 1).toFloat(), (dRect.y + 8).toFloat(), 2.5f, 48f, 1.25f, barCol)
                        UiDrawPrimitives.drawTextTruncated(canvas, diag.title, (dRect.x + 12).toFloat(), (dRect.y + 8).toFloat(), dRect.w - 130, 0xFFF8FAFC.toInt(), 0.88f, bold = true)
                        UiDrawPrimitives.drawTextTruncated(canvas, diag.detail, (dRect.x + 12).toFloat(), (dRect.y + 26).toFloat(), dRect.w - 130, barCol, 0.80f)
                        UiDrawPrimitives.drawTextTruncated(canvas, diag.suggestedFix ?: diag.stackFrames.firstOrNull().orEmpty(), (dRect.x + 12).toFloat(), (dRect.y + 42).toFloat(), dRect.w - 24, 0xFF8C9AB3.toInt(), 0.76f)

                        val isCopied = copiedDiagId == diag.id && now < copiedDiagUntilMs
                        val copyBtn = UiRect(dRect.right - 56, dRect.y + 8, 48, 18)
                        UiDrawPrimitives.drawActionButton(
                            canvas = canvas,
                            rect = copyBtn,
                            label = if (isCopied) "Copied" else "Copy",
                            bgArgb = if (isCopied) 0x2A3FB950 else 0xFF1D2537.toInt(),
                            borderArgb = if (isCopied) tokens.semanticVerifiedGreen else 0xFF2B3650.toInt(),
                            textArgb = if (isCopied) 0xFF56D364.toInt() else 0xFFDCE4F2.toInt(),
                            radius = 4.5f,
                            scale = 0.76f,
                        )
                        if (interactive) intersectRect(copyBtn, bodyRect)?.let { clickRegions.add(ClickRegion(it, onLeft = {
                            onCopyText(devCtrl.formatCrashReport(diag))
                            copiedDiagId = diag.id
                            copiedDiagUntilMs = System.currentTimeMillis() + 1500L
                        })) }
                    }
                    dy += 72
                }
            }
            canvas.popScissor()
            renderInteractiveScrollbar(
                canvas, bodyRect.right - 5, bodyRect.y + 2, bodyRect.h - 4,
                devCtrl.consoleScrollOffset, devCtrl.consoleMaxScroll, measuredH, tokens.accentColor,
                interactive,
            ) { next -> devCtrl.consoleScrollOffset = next }
        }

        // Clean footer status line
        val portStr = snap.hotReloadPort?.let { "127.0.0.1:$it" } ?: "off"
        val footerMsg = devCtrl.lastConsoleStatus ?: "Strata Dev · Hot-reload $portStr · Sandbox enforced · Ctrl+R reloads"
        UiDrawPrimitives.drawTextTruncated(canvas, footerMsg, innerX.toFloat(), (pane.bottom - 18).toFloat(), innerW, 0xFF6B7894.toInt(), 0.78f)
    }

    // =========================================================================
    // Popovers (Profile, Dropdown, Color Picker, Provider Swap) & Security Modal
    // =========================================================================

    private fun renderProfilePopover(
        canvas: UiCanvas,
        anchorX: Int,
        anchorY: Int,
        width: Int,
        tokens: UiThemeTokens,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val profiles = controller.runtime.availableProfiles()
        val rowH = 24
        val errMsg = controller.newProfileError
        val footerH = if (errMsg != null) 44 else 30
        val listContentH = profiles.size * rowH
        val maxPopH = (viewportHeight - anchorY - 12).coerceAtLeast(82)
        val listViewH = min(listContentH, (maxPopH - footerH - 12).coerceAtLeast(rowH))
        val popH = listViewH + footerH + 12
        val popRect = UiRect(anchorX, anchorY, width, popH)
        val listRect = UiRect(popRect.x + 4, popRect.y + 5, popRect.w - 8, listViewH)

        controller.profilePopoverMaxScroll = (listContentH - listViewH).coerceAtLeast(0)
        controller.profilePopoverScrollOffset = controller.profilePopoverScrollOffset.coerceIn(0, controller.profilePopoverMaxScroll)

        // Fully opaque elevated popover surface so sidebar text behind it NEVER bleeds through!
        UiDrawPrimitives.drawSoftShadow(canvas, popRect.x.toFloat(), popRect.y.toFloat(), popRect.w.toFloat(), popRect.h.toFloat(), 7f, offsetY = 5f, spread = 10f, maxAlpha = 0x8A)
        UiDrawPrimitives.fillRoundedRect(canvas, popRect.x.toFloat(), popRect.y.toFloat(), popRect.w.toFloat(), popRect.h.toFloat(), 7f, 0xFF171D2B.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, popRect.x.toFloat(), popRect.y.toFloat(), popRect.w.toFloat(), popRect.h.toFloat(), 7f, 0xFF33405C.toInt(), 1f)
        if (interactive) clickRegions.add(ClickRegion(popRect))

        val rowW = listRect.w - (if (controller.profilePopoverMaxScroll > 0) 8 else 2)
        canvas.pushScissor(listRect.x, listRect.y, listRect.w, listRect.h)
        var ry = listRect.y - controller.profilePopoverScrollOffset
        for (name in profiles) {
            val active = name == controller.runtime.activeProfileName
            val canDeleteRow = profiles.size > 1 && !name.equals("Default", ignoreCase = true)
            val confirmDel = canDeleteRow && controller.isConfirmDeleteProfileArmed(name)
            val rRect = UiRect(listRect.x + 1, ry, rowW, 22)
            val vis = intersectRect(rRect, listRect)
            if (vis != null) {
                val hov = interactive && vis.contains(mouseX.toDouble(), mouseY.toDouble())
                if (active) UiDrawPrimitives.fillRoundedRect(canvas, rRect.x.toFloat(), rRect.y.toFloat(), rRect.w.toFloat(), 22f, 5f, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.24))
                else if (hov) UiDrawPrimitives.fillRoundedRect(canvas, rRect.x.toFloat(), rRect.y.toFloat(), rRect.w.toFloat(), 22f, 5f, 0x18FFFFFF)
                UiDrawPrimitives.fillCircle(canvas, (rRect.x + 9).toFloat(), rRect.centerY.toFloat(), 2.5f, if (active) tokens.accentColor else 0xFF5D6A84.toInt())
                val delW = if (confirmDel) 34 else if (canDeleteRow) 18 else 0
                val delReserve = if (delW > 0) delW + 4 else 4
                UiDrawPrimitives.drawTextTruncated(canvas, name, (rRect.x + 18).toFloat(), (rRect.y + 6.5f), (rRect.w - 20 - delReserve).coerceAtLeast(24), if (active) 0xFFF8FAFC.toInt() else 0xFFC5CEE0.toInt(), 0.84f, bold = active)
                if (interactive) {
                    val switchHit = intersectRect(UiRect(rRect.x, rRect.y, rRect.w - delReserve, rRect.h), listRect)
                    if (switchHit != null) {
                        clickRegions.add(ClickRegion(switchHit, onLeft = {
                            controller.runtime.switchProfile(name)
                            controller.clearPendingDeleteProfile()
                            controller.newProfileError = null
                            controller.profilePopoverOpen = false
                        }))
                    }
                }
                if (canDeleteRow) {
                    val delRect = UiRect(rRect.right - delW - 2, rRect.y + 3, delW, 16)
                    val delVis = intersectRect(delRect, listRect)
                    val delHov = interactive && delVis != null && delVis.contains(mouseX.toDouble(), mouseY.toDouble())
                    if (confirmDel) {
                        UiDrawPrimitives.drawActionButton(
                            canvas = canvas,
                            rect = delRect,
                            label = "Del?",
                            bgArgb = 0xFF7A2029.toInt(),
                            borderArgb = 0xFFEF4444.toInt(),
                            textArgb = 0xFFFFFFFF.toInt(),
                            radius = 3.5f,
                            scale = 0.72f,
                            bold = true,
                        )
                    } else {
                        UiDrawPrimitives.drawCloseIcon(canvas, delRect.centerX.toFloat(), delRect.centerY.toFloat(), 2.4f, if (delHov) 0xFFF87171.toInt() else 0xFF6B7894.toInt())
                    }
                    if (interactive && delVis != null) {
                        clickRegions.add(ClickRegion(delVis, keepsProfileConfirm = true, onLeft = {
                            if (confirmDel) {
                                controller.runtime.deleteProfile(name)
                                controller.clearPendingDeleteProfile()
                            } else {
                                controller.armConfirmDeleteProfile(name)
                            }
                        }))
                    }
                }
            }
            ry += rowH
        }
        canvas.popScissor()

        renderInteractiveScrollbar(
            canvas, listRect.right - 4, listRect.y + 1, listRect.h - 2,
            controller.profilePopoverScrollOffset, controller.profilePopoverMaxScroll, listContentH, tokens.accentColor,
            interactive,
        ) { next -> controller.profilePopoverScrollOffset = next }

        // Inline "+ New Profile" footer (non-flickering placeholder + inline duplicate/invalid error feedback!)
        val footerY = listRect.bottom + 5
        UiDrawPrimitives.drawHorizontalDivider(canvas, popRect.x + 6, footerY - 2, popRect.w - 12, 0xFF232C40.toInt())
        val creating = controller.activeTextEdit?.isNewProfileDraft == true
        val newRect = UiRect(popRect.x + 6, footerY + 2, popRect.w - 12, 20)
        if (creating) {
            UiDrawPrimitives.fillRoundedRect(canvas, newRect.x.toFloat(), newRect.y.toFloat(), newRect.w.toFloat(), 20f, 4.5f, 0xFF0C1018.toInt())
            UiDrawPrimitives.strokeRoundedRect(canvas, newRect.x.toFloat(), newRect.y.toFloat(), newRect.w.toFloat(), 20f, 4.5f, if (errMsg != null) tokens.semanticCrashRed else tokens.accentColor, 1f)
            val rawBuf = controller.activeTextEdit?.buffer.orEmpty()
            val showCur = (cursorBlinkFrame / 18L) % 2L == 0L
            val displayTxt = if (rawBuf.isEmpty()) "Name + Enter..." else "$rawBuf${if (showCur) "|" else ""}"
            val txtCol = if (rawBuf.isEmpty()) 0xFF6B7894.toInt() else 0xFFF8FAFC.toInt()
            UiDrawPrimitives.drawTextTruncated(canvas, displayTxt, (newRect.x + 6).toFloat(), (newRect.y + 6).toFloat(), newRect.w - 12, txtCol, 0.78f)
            if (interactive) clickRegions.add(ClickRegion(newRect, keepsActiveTextEdit = true))
        } else {
            val newHov = interactive && newRect.contains(mouseX.toDouble(), mouseY.toDouble())
            UiDrawPrimitives.drawActionButton(
                canvas = canvas,
                rect = newRect,
                label = "+ New Profile",
                bgArgb = if (newHov) UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.25) else 0xFF1D2537.toInt(),
                borderArgb = 0xFF2E3B56.toInt(),
                textArgb = tokens.accentColor,
                radius = 4.5f,
                scale = 0.78f,
            )
            if (interactive) clickRegions.add(ClickRegion(newRect, keepsActiveTextEdit = true, onLeft = { controller.beginNewProfileEdit() }))
        }
        if (errMsg != null) {
            UiDrawPrimitives.drawTextTruncated(canvas, errMsg, (popRect.x + 8).toFloat(), (newRect.bottom + 3).toFloat(), popRect.w - 16, 0xFFF87171.toInt(), 0.72f)
        }
    }

    private fun renderDropdownPopover(
        canvas: UiCanvas,
        popover: DropdownPopoverState,
        tokens: UiThemeTokens,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val opts = popover.field.options
        val rowH = 22
        val maxVisible = 8
        val contentH = opts.size * rowH + 8
        val popH = min(contentH, maxVisible * rowH + 8).coerceAtMost((viewportHeight - 24).coerceAtLeast(48))
        popover.maxScroll = (contentH - popH).coerceAtLeast(0)
        popover.scrollOffset = popover.scrollOffset.coerceIn(0, popover.maxScroll)

        val w = popover.width.coerceIn(120, 240)
        val x = if (popover.anchorX + w > viewportWidth - 8 && popover.anchorFlipLeftX != null) {
            (popover.anchorFlipLeftX!! - w).coerceIn(8, (viewportWidth - w - 8).coerceAtLeast(8))
        } else {
            popover.anchorX.coerceIn(8, (viewportWidth - w - 8).coerceAtLeast(8))
        }
        val y = if (popover.anchorY + popH > viewportHeight - 8) {
            (popover.anchorY - popH - 26).coerceIn(8, (viewportHeight - popH - 8).coerceAtLeast(8))
        } else {
            popover.anchorY.coerceIn(8, (viewportHeight - popH - 8).coerceAtLeast(8))
        }
        val popRect = UiRect(x, y, w, popH)

        UiDrawPrimitives.drawSoftShadow(canvas, x.toFloat(), y.toFloat(), w.toFloat(), popH.toFloat(), 7f, offsetY = 5f, spread = 10f, maxAlpha = 0x8A)
        UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), popH.toFloat(), 7f, 0xFF171D2B.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), popH.toFloat(), 7f, 0xFF364461.toInt(), 1f)
        if (interactive) clickRegions.add(ClickRegion(popRect))

        val current = controller.runtime.getFeatureConfig(popover.moduleId, popover.featureId)
            ?.getString(popover.field.key, popover.field.defaultValue) ?: popover.field.defaultValue

        canvas.pushScissor(x + 2, y + 3, w - 4, popH - 6)
        var ry = y + 4 - popover.scrollOffset
        for (opt in opts) {
            val rRect = UiRect(x + 4, ry, w - (if (popover.maxScroll > 0) 14 else 8), rowH - 2)
            val vis = intersectRect(rRect, popRect)
            if (vis != null) {
                val sel = opt == current
                val hov = interactive && vis.contains(mouseX.toDouble(), mouseY.toDouble())
                if (sel) UiDrawPrimitives.fillRoundedRect(canvas, rRect.x.toFloat(), rRect.y.toFloat(), rRect.w.toFloat(), rRect.h.toFloat(), 4.5f, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.24))
                else if (hov) UiDrawPrimitives.fillRoundedRect(canvas, rRect.x.toFloat(), rRect.y.toFloat(), rRect.w.toFloat(), rRect.h.toFloat(), 4.5f, 0x18FFFFFF)
                UiDrawPrimitives.drawTextTruncated(canvas, opt, (rRect.x + 8).toFloat(), (rRect.y + 5.5f), rRect.w - 16, if (sel) 0xFFF8FAFC.toInt() else 0xFFC5CEE0.toInt(), 0.82f, bold = sel)
                if (interactive) clickRegions.add(ClickRegion(vis, onLeft = { controller.selectDropdownOption(opt) }))
            }
            ry += rowH
        }
        canvas.popScissor()

        renderInteractiveScrollbar(
            canvas, popRect.right - 5, popRect.y + 4, popRect.h - 8,
            popover.scrollOffset, popover.maxScroll, contentH, tokens.accentColor,
            interactive,
        ) { next -> popover.scrollOffset = next }
    }

    private fun renderColorPickerPopover(
        canvas: UiCanvas,
        picker: ColorPickerPopoverState,
        tokens: UiThemeTokens,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val layout = picker.computeLayout(viewportWidth, viewportHeight, viewportHeight - 10)
        val r = layout.popoverRect

        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, offsetY = 6f, spread = 12f, maxAlpha = 0x84)
        UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, 0xFF151B28.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 8f, 0xFF364461.toInt(), 1f)
        if (interactive) clickRegions.add(ClickRegion(r))

        // Header: live preview swatch + title + close
        val curArgb = picker.currentArgb()
        if (picker.allowAlpha) canvas.drawAlphaChecker(r.x + 10, r.y + 7, 14, 14)
        UiDrawPrimitives.fillRoundedRect(canvas, (r.x + 10).toFloat(), (r.y + 7).toFloat(), 14f, 14f, 3.5f, curArgb)
        UiDrawPrimitives.strokeRoundedRect(canvas, (r.x + 10).toFloat(), (r.y + 7).toFloat(), 14f, 14f, 3.5f, 0xFF4C5B7A.toInt(), 1f)
        UiDrawPrimitives.drawTextTruncated(canvas, picker.label, (r.x + 30).toFloat(), (r.y + 9).toFloat(), r.w - 56, 0xFFF8FAFC.toInt(), 0.86f, bold = true)
        val closeR = UiRect(r.right - 22, r.y + 5, 16, 16)
        UiDrawPrimitives.drawCloseIcon(canvas, closeR.centerX.toFloat(), closeR.centerY.toFloat(), 3f, 0xFF94A1BA.toInt())
        if (interactive) clickRegions.add(ClickRegion(closeR, onLeft = { controller.commitColorPickerHex(); controller.closeColorPicker() }))

        // Zero-upload continuous GPU SV Square with crisp 1px square border and mathematically centered, strictly inset reticle
        val sv = layout.svBoxRect
        if (!canvas.drawHsvSvSquare(sv.x, sv.y, sv.w, sv.h, picker.hue)) {
            val pureHue = ColorMath.hsvaToArgb(picker.hue, 1f, 1f, 255)
            canvas.fillGradient(sv.x, sv.y, sv.w, sv.h, pureHue, 0xFF000000.toInt())
        }
        canvas.fillRect(sv.x, sv.y, sv.w, 1, 0xFF33405C.toInt())
        canvas.fillRect(sv.x, sv.bottom - 1, sv.w, 1, 0xFF33405C.toInt())
        canvas.fillRect(sv.x, sv.y, 1, sv.h, 0xFF33405C.toInt())
        canvas.fillRect(sv.right - 1, sv.y, 1, sv.h, 0xFF33405C.toInt())
        val svCx = (sv.x + (picker.saturation * sv.w).roundToInt()).coerceIn(sv.x + 6, sv.right - 6)
        val svCy = (sv.y + ((1f - picker.value) * sv.h).roundToInt()).coerceIn(sv.y + 6, sv.bottom - 6)
        UiDrawPrimitives.fillCircle(canvas, svCx.toFloat(), svCy.toFloat(), 5.0f, 0xFFFFFFFF.toInt())
        UiDrawPrimitives.fillCircle(canvas, svCx.toFloat(), svCy.toFloat(), 3.0f, 0xFF000000.toInt() or (curArgb and 0x00FFFFFF))
        if (interactive) clickRegions.add(ClickRegion(sv, onLeft = { controller.beginColorPickerDrag(ColorPickerDragChannel.SV_BOX, sv, lastMouseX.toDouble(), lastMouseY.toDouble()) }))

        // Continuous 256px GPU Hue Bar (6px rounded capsule thumb with dark outline for crisp contrast over yellow/cyan!)
        val hb = layout.hueBarRect
        if (!canvas.drawHsvHueStrip(hb.x, hb.y, hb.w, hb.h)) {
            canvas.fillRect(hb.x, hb.y, hb.w, hb.h, tokens.accentColor)
        }
        val hueX = (hb.x + ((picker.hue / 360f) * hb.w).roundToInt()).coerceIn(hb.x + 3, hb.right - 3)
        UiDrawPrimitives.fillRoundedRect(canvas, (hueX - 3).toFloat(), (hb.y - 1).toFloat(), 6f, (hb.h + 2).toFloat(), 2.5f, 0xFFFFFFFF.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, (hueX - 3).toFloat(), (hb.y - 1).toFloat(), 6f, (hb.h + 2).toFloat(), 2.5f, 0xCC0D111A.toInt(), 1f)
        if (interactive) clickRegions.add(ClickRegion(hb, onLeft = { controller.beginColorPickerDrag(ColorPickerDragChannel.HUE_BAR, hb, lastMouseX.toDouble(), lastMouseY.toDouble()) }))

        // Alpha Bar with Checkerboard (6px rounded capsule thumb with dark outline!)
        layout.alphaBarRect?.let { ab ->
            canvas.drawAlphaChecker(ab.x, ab.y, ab.w, ab.h)
            val solid = 0xFF000000.toInt() or (curArgb and 0x00FFFFFF)
            val steps = 16
            val sw = (ab.w + steps - 1) / steps
            for (i in 0 until steps) {
                val a = ((i.toFloat() / (steps - 1)) * 255f).roundToInt().coerceIn(0, 255)
                val sx = ab.x + i * sw
                val cw = min(sw, ab.right - sx)
                if (cw > 0) canvas.fillRect(sx, ab.y, cw, ab.h, (a shl 24) or (solid and 0x00FFFFFF))
            }
            val ax = (ab.x + ((picker.alpha / 255f) * ab.w).roundToInt()).coerceIn(ab.x + 3, ab.right - 3)
            UiDrawPrimitives.fillRoundedRect(canvas, (ax - 3).toFloat(), (ab.y - 1).toFloat(), 6f, (ab.h + 2).toFloat(), 2.5f, 0xFFFFFFFF.toInt())
            UiDrawPrimitives.strokeRoundedRect(canvas, (ax - 3).toFloat(), (ab.y - 1).toFloat(), 6f, (ab.h + 2).toFloat(), 2.5f, 0xCC0D111A.toInt(), 1f)
            if (interactive) clickRegions.add(ClickRegion(ab, onLeft = { controller.beginColorPickerDrag(ColorPickerDragChannel.ALPHA_BAR, ab, lastMouseX.toDouble(), lastMouseY.toDouble()) }))
        }

        // Hex Input + Copy (with Copied flash) + Reset (all centered!)
        val hx = layout.hexBoxRect
        UiDrawPrimitives.fillRoundedRect(canvas, hx.x.toFloat(), hx.y.toFloat(), hx.w.toFloat(), hx.h.toFloat(), 4.5f, 0xFF0C1018.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, hx.x.toFloat(), hx.y.toFloat(), hx.w.toFloat(), hx.h.toFloat(), 4.5f, if (picker.hexFocused) tokens.accentColor else 0xFF283247.toInt(), 1f)
        val showCur = picker.hexFocused && ((cursorBlinkFrame / 18L) % 2L == 0L)
        UiDrawPrimitives.drawTextTruncated(canvas, "${picker.hexBuffer}${if (showCur) "|" else ""}", (hx.x + 6).toFloat(), hx.y + (hx.h - canvas.lineHeight(0.80f)) / 2f, hx.w - 10, 0xFFF4F7FC.toInt(), 0.80f)
        if (interactive) clickRegions.add(ClickRegion(hx, keepsActiveTextEdit = true, onLeft = { picker.hexFocused = true }))

        val copiedFlash = System.currentTimeMillis() < picker.copiedUntilMs
        val cp = layout.copyBtnRect
        UiDrawPrimitives.drawActionButton(
            canvas = canvas,
            rect = cp,
            label = if (copiedFlash) "Copied" else "Copy",
            bgArgb = if (copiedFlash) 0x2A3FB950 else 0xFF1D2537.toInt(),
            borderArgb = if (copiedFlash) tokens.semanticVerifiedGreen else 0xFF2B3650.toInt(),
            textArgb = if (copiedFlash) 0xFF56D364.toInt() else 0xFFDCE4F2.toInt(),
            radius = 4.5f,
            scale = 0.76f,
        )
        if (interactive) {
            clickRegions.add(ClickRegion(cp, onLeft = {
                onCopyText(ColorMath.formatHex(picker.currentArgb(), picker.allowAlpha))
                picker.copiedUntilMs = System.currentTimeMillis() + 1500L
            }))
        }

        val rs = layout.resetBtnRect
        UiDrawPrimitives.drawActionButton(
            canvas = canvas,
            rect = rs,
            label = "Reset",
            bgArgb = 0xFF1D2537.toInt(),
            borderArgb = 0xFF2B3650.toInt(),
            textArgb = 0xFFDCE4F2.toInt(),
            radius = 4.5f,
            scale = 0.76f,
        )
        if (interactive) clickRegions.add(ClickRegion(rs, onLeft = { controller.resetColorPickerToDefault() }))

        // Quick swatches with crisp 1px borders (so dark swatches remain clearly visible!) and active ring
        val curRgb = curArgb and 0x00FFFFFF
        for ((sRect, swatchArgb) in layout.swatchRects) {
            val matched = (swatchArgb and 0x00FFFFFF) == curRgb
            UiDrawPrimitives.fillRoundedRect(canvas, sRect.x.toFloat(), sRect.y.toFloat(), sRect.w.toFloat(), sRect.h.toFloat(), 3.5f, swatchArgb)
            UiDrawPrimitives.strokeRoundedRect(
                canvas, sRect.x.toFloat(), sRect.y.toFloat(), sRect.w.toFloat(), sRect.h.toFloat(), 3.5f,
                if (matched) 0xFFFFFFFF.toInt() else 0xFF42506B.toInt(), 1f,
            )
            if (interactive) {
                clickRegions.add(ClickRegion(sRect, onLeft = {
                    val withAlpha = if (picker.allowAlpha) (picker.alpha shl 24) or (swatchArgb and 0x00FFFFFF) else swatchArgb
                    picker.setFromArgb(withAlpha)
                    controller.applyColorPickerArgb(withAlpha)
                }))
            }
        }
    }

    private fun renderProviderPopover(
        canvas: UiCanvas,
        popover: ProviderSwapPopover,
        tokens: UiThemeTokens,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
        interactive: Boolean,
    ) {
        val w = 186
        val h = (popover.options.size * 26 + 12).coerceAtLeast(38)
        val x = popover.anchorX.coerceIn(8, (viewportWidth - w - 8).coerceAtLeast(8))
        val y = popover.anchorY.coerceIn(8, (viewportHeight - h - 8).coerceAtLeast(8))
        val popRect = UiRect(x, y, w, h)

        UiDrawPrimitives.drawSoftShadow(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 7f, offsetY = 5f, spread = 10f, maxAlpha = 0x8A)
        UiDrawPrimitives.fillRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 7f, 0xFF171D2B.toInt())
        UiDrawPrimitives.strokeRoundedRect(canvas, x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), 7f, 0xFF364461.toInt(), 1f)
        if (interactive) clickRegions.add(ClickRegion(popRect))

        var ry = y + 6
        for (opt in popover.options) {
            val rRect = UiRect(x + 5, ry, w - 10, 24)
            val hov = interactive && rRect.contains(mouseX.toDouble(), mouseY.toDouble())
            if (opt.active) UiDrawPrimitives.fillRoundedRect(canvas, rRect.x.toFloat(), rRect.y.toFloat(), rRect.w.toFloat(), 24f, 5f, UiDrawPrimitives.multiplyAlpha(tokens.accentColor, 0.24))
            else if (hov) UiDrawPrimitives.fillRoundedRect(canvas, rRect.x.toFloat(), rRect.y.toFloat(), rRect.w.toFloat(), 24f, 5f, 0x18FFFFFF)
            UiDrawPrimitives.fillCircle(canvas, (rRect.x + 9).toFloat(), rRect.centerY.toFloat(), 2.8f, if (opt.installed) tokens.semanticVerifiedGreen else tokens.accentColor)
            val rightLbl = if (opt.active) "active" else if (opt.installed) opt.version else "install"
            val rw = canvas.measureText(rightLbl, 0.78f)
            UiDrawPrimitives.drawTextTruncated(canvas, opt.displayName, (rRect.x + 18).toFloat(), (rRect.y + 7).toFloat(), rRect.w - rw - 28, if (opt.active) 0xFFF8FAFC.toInt() else 0xFFC5CEE0.toInt(), 0.82f, bold = opt.active)
            canvas.drawText(rightLbl, (rRect.right - rw - 6).toFloat(), (rRect.y + 7.5f), if (opt.active) tokens.accentColor else 0xFF7B88A3.toInt(), 0.78f)
            if (interactive) {
                clickRegions.add(ClickRegion(rRect, onLeft = {
                    val toInstall = controller.selectProviderOption(opt)
                    if (toInstall != null) modalController.openInstallPrompt(toInstall, popover.canonicalSlotId)
                }))
            }
            ry += 26
        }
    }

    private fun renderSecurityModal(
        canvas: UiCanvas,
        modal: ActiveSecurityModal,
        tokens: UiThemeTokens,
        viewportWidth: Int,
        viewportHeight: Int,
        mouseX: Int,
        mouseY: Int,
    ) {
        val r = modalController.computeBounds(viewportWidth, viewportHeight)
        UiDrawPrimitives.drawSoftShadow(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 10f, offsetY = 8f, spread = 16f, maxAlpha = 0x98)
        UiDrawPrimitives.fillRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 10f, 0xFF131824.toInt())
        val borderCol = if (modal is ActiveSecurityModal.AlphaMixinWarning) tokens.semanticSandboxWarningAmber else 0xFF364461.toInt()
        UiDrawPrimitives.strokeRoundedRect(canvas, r.x.toFloat(), r.y.toFloat(), r.w.toFloat(), r.h.toFloat(), 10f, borderCol, 1f)

        val pad = 16
        val innerX = r.x + pad
        val innerW = r.w - pad * 2

        when (modal) {
            is ActiveSecurityModal.StandardPermissionPrompt -> {
                canvas.drawStyledText("Install ${modal.release.manifest.name}", innerX.toFloat(), (r.y + 14).toFloat(), 0xFFF8FAFC.toInt(), 1.02f, bold = true)
                canvas.drawText("v${modal.release.manifest.version} · Strata sandbox permission review", innerX.toFloat(), (r.y + 32).toFloat(), 0xFF8C9AB3.toInt(), 0.80f)
                UiDrawPrimitives.drawHorizontalDivider(canvas, innerX, r.y + 48, innerW, 0xFF212A3E.toInt())

                var py = r.y + 58
                val rows = listOf(
                    "HTTP Domains" to modal.networkSummary,
                    "WebSocket" to modal.websocketSummary,
                    "Chat Access" to modal.chatSummary,
                    "Clipboard" to modal.clipboardSummary,
                )
                for ((k, v) in rows) {
                    UiDrawPrimitives.fillRoundedRect(canvas, innerX.toFloat(), py.toFloat(), innerW.toFloat(), 26f, 6f, 0xFF181F2F.toInt())
                    canvas.drawStyledText(k, (innerX + 10).toFloat(), (py + 8).toFloat(), 0xFF8C9AB3.toInt(), 0.80f, bold = true)
                    UiDrawPrimitives.drawTextTruncated(canvas, v, (innerX + 106).toFloat(), (py + 8).toFloat(), innerW - 116, 0xFFF2F6FD.toInt(), 0.82f)
                    py += 32
                }

                val cancelBtn = UiRect(innerX, r.bottom - 38, 84, 24)
                val approveBtn = UiRect(r.right - pad - 120, r.bottom - 38, 120, 24)
                UiDrawPrimitives.drawActionButton(
                    canvas = canvas,
                    rect = cancelBtn,
                    label = "Cancel",
                    bgArgb = 0xFF1A2132.toInt(),
                    borderArgb = 0xFF2B3650.toInt(),
                    textArgb = 0xFFB8C2D6.toInt(),
                    radius = 6f,
                    scale = 0.84f,
                )
                UiDrawPrimitives.drawActionButton(
                    canvas = canvas,
                    rect = approveBtn,
                    label = "Approve & Install",
                    bgArgb = tokens.accentColor,
                    borderArgb = 0,
                    textArgb = 0xFFFFFFFF.toInt(),
                    radius = 6f,
                    scale = 0.82f,
                    bold = true,
                    drawBorder = false,
                )
                clickRegions.add(ClickRegion(cancelBtn, onLeft = { modalController.dismiss() }))
                clickRegions.add(ClickRegion(approveBtn, onLeft = {
                    val rel = modal.release
                    val fid = modal.requestedFeatureId
                    modalController.dismiss()
                    onInstallRelease(rel, fid)
                }))
            }

            is ActiveSecurityModal.AlphaMixinWarning -> {
                canvas.drawStyledText("Alpha Mixin Security Warning", innerX.toFloat(), (r.y + 14).toFloat(), tokens.semanticSandboxWarningAmber, 1.02f, bold = true)
                canvas.drawText("${modal.release.manifest.name} · Bypasses Strata sandbox.", innerX.toFloat(), (r.y + 34).toFloat(), 0xFFDCE4F2.toInt(), 0.84f)
                UiDrawPrimitives.drawHorizontalDivider(canvas, innerX, r.y + 50, innerW, 0xFF2D251A.toInt())
                val warnLines = UiTextUtils.wrapLines(
                    "Alpha Mixin modules run with full JVM privileges and are strictly pinned to Minecraft ${modal.targetMcVersion}. Install only if you trust the author and commit SHA.",
                    innerW,
                    { canvas.measureText(it, 0.82f) },
                    maxLines = 4,
                )
                var wy = r.y + 62
                for (line in warnLines) {
                    canvas.drawText(line, innerX.toFloat(), wy.toFloat(), 0xFFC5B49A.toInt(), 0.82f)
                    wy += 15
                }
                modal.lastError?.let { err ->
                    UiDrawPrimitives.fillRoundedRect(canvas, innerX.toFloat(), (r.bottom - 104).toFloat(), innerW.toFloat(), 22f, 5f, 0xFF2E171E.toInt())
                    UiDrawPrimitives.strokeRoundedRect(canvas, innerX.toFloat(), (r.bottom - 104).toFloat(), innerW.toFloat(), 22f, 5f, tokens.semanticCrashRed, 1f)
                    UiDrawPrimitives.drawTextTruncated(canvas, err, (innerX + 8).toFloat(), (r.bottom - 97).toFloat(), innerW - 16, 0xFFFECACA.toInt(), 0.78f)
                }
                val chkRow = UiRect(innerX, r.bottom - 76, innerW, 24)
                UiDrawPrimitives.fillRoundedRect(canvas, innerX.toFloat(), (chkRow.y + 4).toFloat(), 15f, 15f, 3.5f, if (modal.riskAcknowledged) tokens.semanticSandboxWarningAmber else 0xFF1A2132.toInt())
                if (modal.riskAcknowledged) UiDrawPrimitives.drawCheckmark(canvas, innerX.toFloat(), (chkRow.y + 4).toFloat(), 15f, 0xFF10141E.toInt())
                canvas.drawText("I understand this module bypasses the sandbox.", (innerX + 22).toFloat(), (chkRow.y + 7).toFloat(), 0xFFF2F6FD.toInt(), 0.82f)
                clickRegions.add(ClickRegion(chkRow, onLeft = { modalController.toggleAlphaRiskCheckbox() }))

                val cancelBtn = UiRect(innerX, r.bottom - 38, 84, 24)
                val installBtn = UiRect(r.right - pad - 116, r.bottom - 38, 116, 24)
                UiDrawPrimitives.drawActionButton(
                    canvas = canvas,
                    rect = cancelBtn,
                    label = "Cancel",
                    bgArgb = 0xFF1A2132.toInt(),
                    borderArgb = 0xFF2B3650.toInt(),
                    textArgb = 0xFFB8C2D6.toInt(),
                    radius = 6f,
                    scale = 0.84f,
                )
                UiDrawPrimitives.drawActionButton(
                    canvas = canvas,
                    rect = installBtn,
                    label = "Install Alpha",
                    bgArgb = if (modal.riskAcknowledged) tokens.semanticSandboxWarningAmber else 0xFF3A3022.toInt(),
                    borderArgb = 0,
                    textArgb = if (modal.riskAcknowledged) 0xFF10141E.toInt() else 0xFF8C7E6A.toInt(),
                    radius = 6f,
                    scale = 0.82f,
                    bold = true,
                    drawBorder = false,
                )
                clickRegions.add(ClickRegion(cancelBtn, onLeft = { modalController.dismiss() }))
                clickRegions.add(ClickRegion(installBtn, onLeft = {
                    val dec = modalController.confirmAlphaInstall(controller.runtime.unsafeAlphaEnabled)
                    if (dec.allowed) {
                        onInstallRelease(modal.release, null)
                    } else {
                        modulesController.lastStatusMessage = dec.reason
                    }
                }))
            }
        }
    }

    // =========================================================================
    // Pure Helpers (zero String.format in hot loops)
    // =========================================================================

    private fun categoryDisplayName(cat: FeatureCategory): String = when (cat) {
        FeatureCategory.GENERAL -> "General"
        FeatureCategory.DUNGEONS -> "Dungeons"
        FeatureCategory.KUUDRA -> "Kuudra"
        FeatureCategory.SLAYERS -> "Slayers"
        FeatureCategory.ECONOMY_HUD -> "Economy & HUD"
        FeatureCategory.FARMING -> "Farming"
        FeatureCategory.MINING -> "Mining"
    }

    private fun intersectRect(a: UiRect, b: UiRect): UiRect? {
        val x1 = max(a.x, b.x)
        val y1 = max(a.y, b.y)
        val x2 = min(a.right, b.right)
        val y2 = min(a.bottom, b.bottom)
        return if (x2 > x1 && y2 > y1) UiRect(x1, y1, x2 - x1, y2 - y1) else null
    }

    private fun formatMs(ms: Double): String {
        val hundredths = (ms * 100.0).roundToInt()
        val whole = hundredths / 100
        val frac = abs(hundredths % 100)
        return if (frac < 10) "$whole.0${frac}ms" else "$whole.${frac}ms"
    }

    private fun formatScaleLabel(scale: Double): String {
        val hundredths = (scale * 100.0).roundToInt()
        val whole = hundredths / 100
        val frac = abs(hundredths % 100)
        return if (frac < 10) "$whole.0${frac}x" else "$whole.${frac}x"
    }

    private fun formatSliderValue(value: Double, step: Double, suffix: String): String {
        val numStr = if (step >= 1.0) {
            value.roundToInt().toString()
        } else {
            val hundredths = (value * 100.0).roundToInt()
            val neg = if (hundredths < 0) "-" else ""
            val absH = abs(hundredths)
            val whole = absH / 100
            val frac = absH % 100
            when {
                frac == 0 -> "$neg$whole"
                frac % 10 == 0 -> "$neg$whole.${frac / 10}"
                frac < 10 -> "$neg$whole.0$frac"
                else -> "$neg$whole.$frac"
            }
        }
        return if (suffix.isEmpty()) numStr else "$numStr$suffix"
    }

    companion object {
        private const val TOOLTIP_DWELL_MS: Long = 380L
    }
}
