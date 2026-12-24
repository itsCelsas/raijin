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
 * Unified floating ClickGUI screen implementing Odin/Noamm interaction conventions
 * and Minecraft 26.3 SDL3 text input integration.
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
    private val onToggleDevOverlay: (Boolean) -> Unit = { visible -> SkyblockPlatformMod.devOverlayController.visible = visible },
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
        val scale = controller.resolvedScale(guiScale).toFloat()
        val (vw, vh) = controller.effectiveViewport(width, height, guiScale)
        val vmx = controller.toVirtualCoord(mouseX.toDouble(), guiScale)
        val vmy = controller.toVirtualCoord(mouseY.toDouble(), guiScale)

        // Keep active column/slider drags smoothly synced every frame even if MouseHandler batches moves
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
        val guiScale = mcGuiScale()
        val vmx = controller.toVirtualCoord(event.x(), guiScale)
        val vmy = controller.toVirtualCoord(event.y(), guiScale)
        val logicalButton = UiInputMapping.normalizeSdlMouseButton(event.button())
        if (logicalButton >= 0 && renderer.handleMouseClicked(vmx, vmy, logicalButton)) {
            setTextInputActive(controller.capturingKeybind == null)
            return true
        }
        return super.mouseClicked(event, doubleClick)
    }

    override fun mouseDragged(event: MouseButtonEvent, dx: Double, dy: Double): Boolean {
        val guiScale = mcGuiScale()
        val vmx = controller.toVirtualCoord(event.x(), guiScale)
        val vmy = controller.toVirtualCoord(event.y(), guiScale)
        val (vw, vh) = controller.effectiveViewport(width, height, guiScale)
        if (renderer.handleMouseDragged(vmx, vmy, vw, vh)) {
            return true
        }
        return super.mouseDragged(event, dx, dy)
    }

    override fun mouseReleased(event: MouseButtonEvent): Boolean {
        renderer.handleMouseReleased()
        return super.mouseReleased(event)
    }

    override fun mouseScrolled(mouseX: Double, mouseY: Double, horizontalAmount: Double, verticalAmount: Double): Boolean {
        val guiScale = mcGuiScale()
        val vmx = controller.toVirtualCoord(mouseX, guiScale)
        val vmy = controller.toVirtualCoord(mouseY, guiScale)
        if (renderer.handleMouseScrolled(vmx, vmy, verticalAmount)) {
            return true
        }
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val key = event.key()
        val ctrlDown = event.hasControlDown() || event.hasControlDownWithQuirk()

        // 1. Keybind capture intercepts all keys first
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
                        picker.hexFocused = false
                        true
                    }
                    InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                        picker.hexFocused = false
                        true
                    }
                    InputConstants.KEY_BACKSPACE -> {
                        if (ctrlDown) {
                            picker.hexBuffer = "#"
                        } else {
                            controller.backspaceColorPickerHex()
                        }
                        true
                    }
                    InputConstants.KEY_V -> {
                        if (ctrlDown) {
                            onReadClipboard()?.let { clip ->
                                picker.hexBuffer = ""
                                controller.appendColorPickerHexChar(clip)
                            }
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
        }

        // 2. Inline TextField / StringList / Numeric Slider editing
        if (controller.activeTextEdit != null) {
            return when (key) {
                InputConstants.KEY_ESCAPE -> {
                    controller.cancelTextEdit()
                    true
                }
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                    controller.commitTextEdit()
                    true
                }
                InputConstants.KEY_BACKSPACE -> {
                    if (ctrlDown) {
                        controller.activeTextEdit?.buffer = ""
                    } else {
                        controller.backspaceTextEdit()
                    }
                    true
                }
                InputConstants.KEY_V -> {
                    if (ctrlDown) {
                        onReadClipboard()?.let { controller.appendTextEditChar(it) }
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }

        // 3. Modules Overlay search / paste Git URL input
        if (controller.modulesOverlayOpen && modulesController.searchFocused) {
            when (key) {
                InputConstants.KEY_ESCAPE -> {
                    modulesController.searchFocused = false
                    return true
                }
                InputConstants.KEY_BACKSPACE -> {
                    modulesController.searchOrGitUrl = if (ctrlDown) "" else modulesController.searchOrGitUrl.dropLast(1)
                    return true
                }
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                    val release = modulesController.resolvePastedGitUrl()
                    if (release != null) {
                        modalController.openInstallPrompt(release)
                    }
                    return true
                }
                InputConstants.KEY_V -> {
                    if (ctrlDown) {
                        onReadClipboard()?.let { clip ->
                            modulesController.searchOrGitUrl += clip.filter { !it.isISOControl() }
                        }
                        return true
                    }
                }
            }
        }

        // 4. Layered Escape dismissal
        if (key == InputConstants.KEY_ESCAPE) {
            if (modalController.activeModal != null) {
                modalController.dismiss()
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
                controller.modulesOverlayOpen = false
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

        // 5. Global ClickGUI search shortcuts & editing
        if ((key == InputConstants.KEY_SLASH || (ctrlDown && key == InputConstants.KEY_F)) &&
            !controller.modulesOverlayOpen && modalController.activeModal == null
        ) {
            renderer.searchFocused = true
            return true
        }
        if (renderer.searchFocused || (!controller.modulesOverlayOpen && modalController.activeModal == null && controller.searchQuery.isNotEmpty())) {
            when (key) {
                InputConstants.KEY_BACKSPACE -> {
                    controller.searchQuery = if (ctrlDown) "" else controller.searchQuery.dropLast(1)
                    return true
                }
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                    controller.expandFirstSearchMatch()
                    renderer.searchFocused = false
                    return true
                }
                InputConstants.KEY_V -> {
                    if (ctrlDown) {
                        onReadClipboard()?.let { clip ->
                            renderer.searchFocused = true
                            controller.searchQuery += clip.filter { !it.isISOControl() }
                        }
                        return true
                    }
                }
            }
        }

        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        val ch = event.codepointAsString()
        if (ch.isEmpty() || ch[0].isISOControl()) return super.charTyped(event)

        if (controller.capturingKeybind != null) return true
        if (controller.colorPickerPopover?.hexFocused == true) {
            return controller.appendColorPickerHexChar(ch)
        }
        if (controller.activeTextEdit != null) {
            return controller.appendTextEditChar(ch)
        }
        if (controller.modulesOverlayOpen && modulesController.searchFocused) {
            modulesController.searchOrGitUrl += ch
            return true
        }
        // Odin/Noamm style: typing while ClickGUI is open immediately focuses & updates Search
        if (!controller.modulesOverlayOpen && modalController.activeModal == null) {
            renderer.searchFocused = true
            controller.searchQuery += ch
            return true
        }
        return super.charTyped(event)
    }
}
