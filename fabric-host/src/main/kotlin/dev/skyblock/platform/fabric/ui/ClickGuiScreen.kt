package dev.skyblock.platform.fabric.ui

import com.mojang.blaze3d.platform.InputConstants
import dev.skyblock.platform.fabric.SkyblockPlatformMod
import dev.skyblock.platform.fabric.StrataBrand
import dev.skyblock.platform.registry.RegistryRelease
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.screens.Screen
import net.minecraft.client.input.CharacterEvent
import net.minecraft.client.input.KeyEvent
import net.minecraft.client.input.MouseButtonEvent
import net.minecraft.network.chat.Component
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Unified Strata Command Center ClickGUI screen with Minecraft 26.3 SDL3 text input,
 * mouse/keyboard keybind capture, strict layer-gated keyboard routing, and real Vulkan blur.
 */
class ClickGuiScreen(
    private val controller: ClickGuiController,
    private val modulesController: ModulesOverlayController,
    private val modalController: SecurityModalController,
    private val onOpenHudEditor: () -> Unit,
    private val onInstallRelease: (RegistryRelease, String?) -> Unit,
    private val onPlaySound: (String) -> Unit = { id -> SkyblockPlatformMod.versionAdapter.playSound(id, 0.8f, 1.0f) },
    private val onReadClipboard: () -> String? = { SkyblockPlatformMod.versionAdapter.readClipboard() },
    private val onWriteClipboard: (String) -> Unit = { text -> SkyblockPlatformMod.versionAdapter.writeClipboard(text) },
    private val onToggleDevOverlay: (Boolean) -> Unit = { visible ->
        SkyblockPlatformMod.devOverlayController.visible = visible
        controller.runtime.setUiPreference("dev.hudOverlayVisible", visible.toString())
    },
    private val devController: DevOverlayController? = SkyblockPlatformMod.devOverlayController,
) : Screen(Component.literal(StrataBrand.CLICKGUI_TITLE)) {

    private val renderer = ClickGuiRenderer(
        controller = controller,
        modulesController = modulesController,
        modalController = modalController,
        runningMcVersion = SkyblockPlatformMod.versionAdapter.versionWindow.runningMinecraftVersion,
        onOpenHudEditor = onOpenHudEditor,
        onInstallRelease = onInstallRelease,
        onPlaySound = onPlaySound,
        onToggleDevOverlay = onToggleDevOverlay,
        onCopyText = onWriteClipboard,
        devController = devController,
    )

    private var textInputRegistered: Boolean = false
    private var selectAllArmed: Boolean = false
    private var suppressNextSlashChar: Boolean = false

    override fun isPauseScreen(): Boolean = false

    override fun capturesInput(): Boolean = controller.capturingKeybind == null

    override fun init() {
        super.init()
        setTextInputActive(true)
    }

    override fun removed() {
        setTextInputActive(false)
        controller.endActiveDrag()
        controller.cancelTransientEditors()
        controller.closePopovers()
        modulesController.clearPendingConfirmations()
        controller.persistColumnPreferences()
        controller.runtime.saveConfigAsync()
        super.removed()
    }

    private fun setTextInputActive(active: Boolean) {
        if (textInputRegistered == active) return
        textInputRegistered = active
        try {
            Minecraft.getInstance().onTextInputFocusChange(this, active)
        } catch (_: Throwable) {
            // Safe fallback if Minecraft instance is unavailable
        }
    }

    private fun mcGuiScale(): Int = GuiGraphicsUiCanvas.resolveGuiScale()

    override fun extractRenderState(graphics: GuiGraphicsExtractor, mouseX: Int, mouseY: Int, partialTick: Float) {
        val font = Minecraft.getInstance().font
        val guiScale = mcGuiScale()
        val scale = controller.effectiveScale(width, height, guiScale).toFloat()
        val (vw, vh) = controller.effectiveViewport(width, height, guiScale)
        val vmx = controller.toVirtualCoord(mouseX.toDouble(), width, height, guiScale)
        val vmy = controller.toVirtualCoord(mouseY.toDouble(), width, height, guiScale)

        if (controller.activeDrag != null) {
            controller.updateActiveDrag(vmx, vmy, vw, vh)
        }

        val scaledMatrix = abs(scale - 1f) > 0.005f
        if (scaledMatrix) {
            graphics.pose().pushMatrix()
            graphics.pose().scale(scale, scale)
        }
        try {
            val canvas = GuiGraphicsUiCanvas(graphics, font, (guiScale * scale).roundToInt().coerceIn(1, 4))
            renderer.render(canvas, vw, vh, vmx.roundToInt(), vmy.roundToInt())
        } finally {
            if (scaledMatrix) {
                graphics.pose().popMatrix()
            }
        }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        selectAllArmed = false
        if (controller.capturingKeybind != null) {
            val handled = controller.handleKeybindCaptureMouse(event.button())
            setTextInputActive(true)
            return handled
        }

        val guiScale = mcGuiScale()
        val vmx = controller.toVirtualCoord(event.x(), width, height, guiScale)
        val vmy = controller.toVirtualCoord(event.y(), width, height, guiScale)
        val logicalButton = UiInputMapping.normalizeSdlMouseButton(event.button())
        if (logicalButton >= 0 && renderer.handleMouseClicked(vmx, vmy, logicalButton)) {
            setTextInputActive(controller.capturingKeybind == null)
            return true
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val guiScale = mcGuiScale()
        val vmx = controller.toVirtualCoord(event.x(), width, height, guiScale)
        val vmy = controller.toVirtualCoord(event.y(), width, height, guiScale)
        val (vw, vh) = controller.effectiveViewport(width, height, guiScale)
        if (renderer.handleMouseDragged(vmx, vmy, vw, vh)) {
            return true
        }
        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        val logicalButton = UiInputMapping.normalizeSdlMouseButton(event.button())
        if (logicalButton == UiInputMapping.LOGICAL_LEFT) {
            renderer.handleMouseReleased()
        }
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        val guiScale = mcGuiScale()
        val vmx = controller.toVirtualCoord(mouseX, width, height, guiScale)
        val vmy = controller.toVirtualCoord(mouseY, width, height, guiScale)
        if (renderer.handleMouseScrolled(vmx, vmy, verticalAmount)) {
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val key = event.key()
        val ctrlDown = event.hasControlDown() || event.hasControlDownWithQuirk()

        // 1. Keybind capture intercepts all keys first (Esc cancels without wiping, Bksp/Del clears)
        if (controller.capturingKeybind != null) {
            val handled = controller.handleKeybindCaptureKey(key)
            setTextInputActive(true)
            return handled
        }

        // 1b. Color Picker Hex editing
        controller.colorPickerPopover?.let { picker ->
            if (picker.hexFocused) {
                return when (key) {
                    InputConstants.KEY_ESCAPE -> {
                        selectAllArmed = false
                        picker.hexFocused = false
                        picker.hexBuffer = ColorMath.formatHex(picker.currentArgb(), picker.allowAlpha)
                        true
                    }
                    InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                        selectAllArmed = false
                        controller.commitColorPickerHex()
                        true
                    }
                    InputConstants.KEY_BACKSPACE -> {
                        if (ctrlDown || selectAllArmed) {
                            picker.hexBuffer = "#"
                            selectAllArmed = false
                        } else {
                            controller.backspaceColorPickerHex()
                        }
                        true
                    }
                    InputConstants.KEY_A -> if (ctrlDown) {
                        selectAllArmed = true
                        true
                    } else false
                    InputConstants.KEY_C -> if (ctrlDown) {
                        onWriteClipboard(picker.hexBuffer)
                        picker.copiedUntilMs = System.currentTimeMillis() + 1500L
                        true
                    } else false
                    InputConstants.KEY_V -> if (ctrlDown) {
                        selectAllArmed = false
                        onReadClipboard()?.let { clip -> controller.pasteColorPickerHex(clip) }
                        true
                    } else false
                    else -> false
                }
            }
        }

        // 2. Inline TextField / StringList / Numeric Slider editing
        if (controller.activeTextEdit != null) {
            return when (key) {
                InputConstants.KEY_ESCAPE -> {
                    selectAllArmed = false
                    controller.cancelTextEdit()
                    true
                }
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                    selectAllArmed = false
                    controller.commitTextEdit()
                    true
                }
                InputConstants.KEY_BACKSPACE -> {
                    if (ctrlDown || selectAllArmed) {
                        controller.activeTextEdit?.buffer = ""
                        selectAllArmed = false
                    } else {
                        controller.backspaceTextEdit()
                    }
                    true
                }
                InputConstants.KEY_A -> if (ctrlDown) {
                    selectAllArmed = true
                    true
                } else false
                InputConstants.KEY_C -> if (ctrlDown) {
                    controller.activeTextEdit?.buffer?.let(onWriteClipboard)
                    true
                } else false
                InputConstants.KEY_V -> if (ctrlDown) {
                    if (selectAllArmed) {
                        controller.activeTextEdit?.buffer = ""
                        selectAllArmed = false
                    }
                    onReadClipboard()?.let { controller.appendTextEditChar(it) }
                    true
                } else false
                else -> false
            }
        }

        // 3. Security Modal intercepts ALL keys ahead of Modules search & background layers
        if (modalController.activeModal != null) {
            if (key == InputConstants.KEY_ESCAPE) {
                selectAllArmed = false
                controller.endActiveDrag()
                modalController.dismiss()
                return true
            }
            return true
        }

        // 3a. Modules Overlay search / paste Git URL input
        if (controller.modulesOverlayOpen && modulesController.searchFocused) {
            when (key) {
                InputConstants.KEY_ESCAPE -> {
                    selectAllArmed = false
                    modulesController.searchFocused = false
                    return true
                }
                InputConstants.KEY_BACKSPACE -> {
                    modulesController.searchOrGitUrl = if (ctrlDown || selectAllArmed) "" else modulesController.searchOrGitUrl.dropLast(1)
                    selectAllArmed = false
                    return true
                }
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                    selectAllArmed = false
                    val release = modulesController.resolvePastedGitUrl()
                    if (release != null) {
                        modulesController.searchFocused = false
                        modalController.openInstallPrompt(release)
                    }
                    return true
                }
                InputConstants.KEY_A -> if (ctrlDown) {
                    selectAllArmed = true
                    return true
                }
                InputConstants.KEY_C -> if (ctrlDown) {
                    onWriteClipboard(modulesController.searchOrGitUrl)
                    return true
                }
                InputConstants.KEY_V -> if (ctrlDown) {
                    if (selectAllArmed) {
                        modulesController.searchOrGitUrl = ""
                        selectAllArmed = false
                    }
                    onReadClipboard()?.let { clip ->
                        modulesController.searchOrGitUrl += clip.filter { !it.isISOControl() }
                    }
                    return true
                }
            }
        }

        // 3b. Dev Console Ctrl+R hot-reload shortcut
        if (controller.devConsoleOpen && ctrlDown && key == InputConstants.KEY_R) {
            devController?.reloadActiveDevModule()
            return true
        }

        // 4. Layered Escape dismissal (always terminates any active drag!)
        if (key == InputConstants.KEY_ESCAPE) {
            selectAllArmed = false
            controller.endActiveDrag()
            if (modalController.activeModal != null) {
                modalController.dismiss()
                return true
            }
            if (controller.profilePopoverOpen) {
                controller.profilePopoverOpen = false
                controller.clearPendingDeleteProfile()
                controller.newProfileError = null
                return true
            }
            if (controller.colorPickerPopover != null) {
                controller.closeColorPicker()
                return true
            }
            if (controller.dropdownPopover != null) {
                controller.dropdownPopover = null
                return true
            }
            if (controller.providerPopover != null) {
                controller.providerPopover = null
                return true
            }
            if (controller.devConsoleOpen) {
                controller.devConsoleOpen = false
                return true
            }
            if (controller.modulesOverlayOpen) {
                modulesController.searchFocused = false
                modulesController.clearPendingConfirmations()
                controller.modulesOverlayOpen = false
                return true
            }
            if (controller.themeViewOpen) {
                controller.themeViewOpen = false
                return true
            }
            if (controller.expandedFeatureKey != null) {
                controller.expandedFeatureKey = null
                return true
            }
            if (controller.searchQuery.isNotEmpty()) {
                controller.searchQuery = ""
                renderer.searchFocused = false
                return true
            }
            if (renderer.searchFocused) {
                renderer.searchFocused = false
                return true
            }
            onClose()
            return true
        }

        // 5. Strict layer-gated ClickGUI search shortcuts & editing (ONLY in primary feature grid!)
        val activeLayer = controller.activeInputLayer(modalController.activeModal != null)
        if (activeLayer != UiClickLayer.COLUMNS || controller.themeViewOpen || controller.expandedFeatureKey != null) {
            return super.keyPressed(event)
        }

        if (key == InputConstants.KEY_SLASH && !renderer.searchFocused && controller.searchQuery.isEmpty()) {
            renderer.searchFocused = true
            selectAllArmed = false
            suppressNextSlashChar = true
            return true
        }
        if (ctrlDown && key == InputConstants.KEY_F) {
            renderer.searchFocused = true
            selectAllArmed = false
            return true
        }
        if (renderer.searchFocused || controller.searchQuery.isNotEmpty()) {
            when (key) {
                InputConstants.KEY_BACKSPACE -> {
                    controller.searchQuery = if (ctrlDown || selectAllArmed) "" else controller.searchQuery.dropLast(1)
                    controller.mainScrollOffset = 0
                    selectAllArmed = false
                    return true
                }
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                    selectAllArmed = false
                    controller.expandFirstSearchMatch()
                    renderer.searchFocused = false
                    return true
                }
                InputConstants.KEY_A -> if (ctrlDown) {
                    selectAllArmed = true
                    return true
                }
                InputConstants.KEY_C -> if (ctrlDown) {
                    onWriteClipboard(controller.searchQuery)
                    return true
                }
                InputConstants.KEY_V -> if (ctrlDown) {
                    if (selectAllArmed) {
                        controller.searchQuery = ""
                        selectAllArmed = false
                    }
                    onReadClipboard()?.let { clip ->
                        if (controller.searchQuery.isEmpty() && controller.selectedCategory != null) {
                            controller.selectedCategory = null
                        }
                        renderer.searchFocused = true
                        controller.searchQuery += clip.filter { !it.isISOControl() }
                        controller.mainScrollOffset = 0
                    }
                    return true
                }
            }
        }

        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        val ch = event.codepointAsString()
        if (ch.isEmpty() || ch[0].isISOControl()) return super.charTyped(event)

        if (controller.capturingKeybind != null) return true
        if (modalController.activeModal != null) return true
        controller.colorPickerPopover?.let { picker ->
            if (picker.hexFocused) {
                val hasHexChar = ch.any { it == '#' || it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
                if (!hasHexChar) return true
                if (selectAllArmed) {
                    picker.hexBuffer = ""
                    selectAllArmed = false
                }
                return controller.appendColorPickerHexChar(ch)
            }
            // Swallow chars while color picker popover is open (never leak to hidden search!)
            return true
        }
        if (controller.activeTextEdit != null) {
            if (selectAllArmed) {
                controller.activeTextEdit?.buffer = ""
                selectAllArmed = false
            }
            return controller.appendTextEditChar(ch)
        }
        if (controller.modulesOverlayOpen) {
            if (modulesController.searchFocused) {
                if (selectAllArmed) {
                    modulesController.searchOrGitUrl = ""
                    selectAllArmed = false
                }
                modulesController.searchOrGitUrl += ch
                return true
            }
            return true
        }
        val activeLayer = controller.activeInputLayer(modalController.activeModal != null)
        if (activeLayer != UiClickLayer.COLUMNS || controller.themeViewOpen || controller.expandedFeatureKey != null) {
            return true
        }
        if (suppressNextSlashChar && ch == "/") {
            suppressNextSlashChar = false
            return true
        }
        suppressNextSlashChar = false
        // Instant type-to-search while browsing ClickGUI feature grid (searches across all categories!)
        if (selectAllArmed) {
            controller.searchQuery = ""
            selectAllArmed = false
        }
        if (controller.searchQuery.isEmpty() && controller.selectedCategory != null) {
            controller.selectedCategory = null
        }
        renderer.searchFocused = true
        controller.searchQuery += ch
        controller.mainScrollOffset = 0
        return true
    }
}
