package dev.skyblock.platform.fabric.ui

import com.mojang.blaze3d.platform.InputConstants
import dev.skyblock.platform.fabric.RaijinBrand
import dev.skyblock.platform.fabric.SkyblockPlatformMod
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
 * Raijin Unified Dropdown-Panel ClickGUI Screen for Minecraft 26.3 (SDL3 input + Vulkan blur).
 *
 * Automatically flushes Raijin's hub config and calls `onSave()` on all integrated mods when closed.
 */
class ClickGuiScreen(
    private val controller: ClickGuiController,
    private val onPlaySound: (String) -> Unit = { id -> SkyblockPlatformMod.playSound(id, 0.8f, 1.0f) },
    private val onReadClipboard: () -> String? = { SkyblockPlatformMod.readClipboard() },
    private val onWriteClipboard: (String) -> Unit = { text -> SkyblockPlatformMod.writeClipboard(text) },
) : Screen(Component.literal(RaijinBrand.CLICKGUI_TITLE)) {

    private val renderer = ClickGuiRenderer(
        controller = controller,
        onPlaySound = onPlaySound,
        onCopyText = onWriteClipboard,
    )

    private var textInputRegistered: Boolean = false
    private var suppressNextSlashChar: Boolean = false
    private var reusableCanvas: GuiGraphicsUiCanvas? = null

    override fun isPauseScreen(): Boolean = false

    override fun capturesInput(): Boolean = controller.capturingKeybind == null

    override fun init() {
        super.init()
        UiMotionEngine.reducedMotion = controller.reducedMotion
        setTextInputActive(true)
    }

    override fun removed() {
        setTextInputActive(false)
        controller.endActiveDrag()
        controller.cancelTextEdit()
        controller.closePopovers()
        controller.closeCommandPalette()
        controller.cancelKeybindCapture()
        controller.saveAll()
        super.removed()
    }

    private fun setTextInputActive(active: Boolean) {
        if (textInputRegistered == active) return
        textInputRegistered = active
        try {
            Minecraft.getInstance().onTextInputFocusChange(this, active)
        } catch (_: Throwable) {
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
            val effectivePixelScale = (guiScale * scale).coerceAtLeast(0.4f)
            val density = effectivePixelScale.roundToInt().coerceIn(1, 4)
            val canvas = reusableCanvas?.rebind(graphics, font, density, effectivePixelScale)
                ?: GuiGraphicsUiCanvas(graphics, font, density, effectivePixelScale).also { reusableCanvas = it }
            UiMotionEngine.reducedMotion = controller.reducedMotion
            UiMotionEngine.beginFrame()
            renderer.render(canvas, vw, vh, vmx.roundToInt(), vmy.roundToInt())
        } finally {
            if (scaledMatrix) {
                graphics.pose().popMatrix()
            }
        }
    }

    override fun mouseClicked(event: MouseButtonEvent, doubleClick: Boolean): Boolean {
        val guiScale = mcGuiScale()
        val vmx = controller.toVirtualCoord(event.x(), width, height, guiScale)
        val vmy = controller.toVirtualCoord(event.y(), width, height, guiScale)

        if (controller.capturingKeybind != null) {
            val handled = if (event.button() == UiInputMapping.SDL_MOUSE_LEFT) {
                renderer.handleMouseClicked(vmx, vmy, UiInputMapping.LOGICAL_LEFT)
            } else {
                controller.handleKeybindCaptureMouse(event.button())
            }
            setTextInputActive(controller.capturingKeybind == null)
            return handled
        }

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
        if (renderer.handleMouseDragged(vmx, vmy, vw, vh)) return true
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
        if (renderer.handleMouseScrolled(vmx, vmy, verticalAmount)) return true
        return super.mouseScrolled(mouseX, mouseY, horizontalAmount, verticalAmount)
    }

    override fun keyPressed(event: KeyEvent): Boolean {
        val key = event.key()
        val ctrlDown = event.hasControlDown() || event.hasControlDownWithQuirk()

        // 1. Keybind Capture Dialog
        if (controller.capturingKeybind != null) {
            val handled = controller.handleKeybindCaptureKey(key)
            setTextInputActive(controller.capturingKeybind == null)
            return handled
        }

        // 2. Global Ctrl+K Command Palette
        if (ctrlDown && key == InputConstants.KEY_K) {
            if (controller.commandPaletteOpen) controller.closeCommandPalette() else controller.openCommandPalette()
            return true
        }

        if (controller.commandPaletteOpen) {
            val entries = controller.commandPaletteItems()
            return when (key) {
                InputConstants.KEY_ESCAPE -> { controller.closeCommandPalette(); true }
                InputConstants.KEY_UP -> {
                    if (entries.isNotEmpty()) {
                        controller.commandPaletteSelectedIdx = (controller.commandPaletteSelectedIdx - 1 + entries.size) % entries.size
                    }
                    true
                }
                InputConstants.KEY_DOWN -> {
                    if (entries.isNotEmpty()) {
                        controller.commandPaletteSelectedIdx = (controller.commandPaletteSelectedIdx + 1) % entries.size
                    }
                    true
                }
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> {
                    val idx = controller.commandPaletteSelectedIdx.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
                    entries.getOrNull(idx)?.onExecute?.invoke()
                    true
                }
                else -> {
                    handleCaretEditKey(
                        key = key,
                        ctrlDown = ctrlDown,
                        caret = controller.commandPaletteCaret,
                        getText = { controller.commandPaletteQuery },
                        setText = {
                            controller.commandPaletteQuery = it
                            controller.commandPaletteSelectedIdx = 0
                        },
                    )
                    true
                }
            }
        }

        // 3. Color Picker Hex editing
        controller.colorPickerPopover?.let { picker ->
            if (picker.hexFocused) {
                return when (key) {
                    InputConstants.KEY_ESCAPE -> {
                        picker.hexFocused = false
                        picker.hexBuffer = ColorMath.formatHex(picker.currentArgb(), picker.allowAlpha)
                        picker.hexCaret.syncToEnd(picker.hexBuffer)
                        true
                    }
                    InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> { controller.commitColorPickerHex(); true }
                    InputConstants.KEY_LEFT -> { picker.hexCaret.move(picker.hexBuffer, -1); true }
                    InputConstants.KEY_RIGHT -> { picker.hexCaret.move(picker.hexBuffer, 1); true }
                    InputConstants.KEY_HOME -> { picker.hexCaret.moveToEdge(picker.hexBuffer, end = false); true }
                    InputConstants.KEY_END -> { picker.hexCaret.moveToEdge(picker.hexBuffer, end = true); true }
                    InputConstants.KEY_DELETE -> { controller.deleteForwardColorPickerHex(); true }
                    InputConstants.KEY_BACKSPACE -> { controller.backspaceColorPickerHex(deleteAll = ctrlDown); true }
                    InputConstants.KEY_A -> if (ctrlDown) { picker.hexCaret.armSelectAll(picker.hexBuffer); true } else false
                    InputConstants.KEY_C -> if (ctrlDown) { onWriteClipboard(picker.hexBuffer); true } else false
                    InputConstants.KEY_V -> if (ctrlDown) { onReadClipboard()?.let { controller.pasteColorPickerHex(it) }; true } else false
                    else -> false
                }
            }
        }

        // 4. Selector Popover keyboard navigation
        controller.selectorPopover?.let {
            return when (key) {
                InputConstants.KEY_ESCAPE -> { controller.selectorPopover = null; true }
                InputConstants.KEY_UP -> controller.moveSelectorHighlight(-1)
                InputConstants.KEY_DOWN -> controller.moveSelectorHighlight(1)
                InputConstants.KEY_HOME -> controller.moveSelectorHighlight(0, jumpEdge = -1)
                InputConstants.KEY_END -> controller.moveSelectorHighlight(0, jumpEdge = 1)
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> controller.confirmHighlightedSelector()
                else -> false
            }
        }

        // 4b. Sound Picker search & keyboard navigation
        controller.soundPopover?.let { pop ->
            when (key) {
                InputConstants.KEY_ESCAPE -> {
                    controller.soundPopover = null
                    return true
                }
                InputConstants.KEY_UP -> return controller.moveSoundHighlight(-1)
                InputConstants.KEY_DOWN -> return controller.moveSoundHighlight(1)
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER ->
                    return controller.confirmHighlightedSound(onPlaySound)
            }
            if (handleCaretEditKey(
                    key = key,
                    ctrlDown = ctrlDown,
                    caret = pop.searchCaret,
                    getText = { pop.searchQuery },
                    setText = {
                        pop.searchQuery = it
                        pop.scrollOffset = 0
                        pop.highlightedIndex = 0
                    },
                )
            ) return true
        }

        // 5. Inline Text Input editing
        if (controller.activeTextEdit != null) {
            return when (key) {
                InputConstants.KEY_ESCAPE -> { controller.cancelTextEdit(); true }
                InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER -> { controller.commitTextEdit(); true }
                InputConstants.KEY_LEFT -> { controller.moveTextEditCaret(-1); true }
                InputConstants.KEY_RIGHT -> { controller.moveTextEditCaret(1); true }
                InputConstants.KEY_HOME -> { controller.moveTextEditCaretToEdge(end = false); true }
                InputConstants.KEY_END -> { controller.moveTextEditCaretToEdge(end = true); true }
                InputConstants.KEY_DELETE -> { controller.deleteForwardTextEdit(); true }
                InputConstants.KEY_BACKSPACE -> {
                    if (ctrlDown) controller.clearTextEditBuffer() else controller.backspaceTextEdit()
                    true
                }
                InputConstants.KEY_A -> if (ctrlDown) { controller.selectAllTextEdit(); true } else false
                InputConstants.KEY_C -> if (ctrlDown) { controller.activeTextEdit?.buffer?.let(onWriteClipboard); true } else false
                InputConstants.KEY_X -> if (ctrlDown) {
                    controller.activeTextEdit?.buffer?.let(onWriteClipboard)
                    controller.clearTextEditBuffer()
                    true
                } else false
                InputConstants.KEY_V -> if (ctrlDown) { onReadClipboard()?.let { controller.appendTextEditChar(it) }; true } else false
                else -> false
            }
        }

        // 6. Keybinds Modal search & shortcuts
        if (controller.keybindsModalOpen) {
            if (!controller.keybindsSearchFocused && ((ctrlDown && key == InputConstants.KEY_F) || key == InputConstants.KEY_SLASH)) {
                controller.keybindsSearchFocused = true
                controller.keybindsSearchCaret.syncToEnd(controller.keybindsSearchQuery)
                if (key == InputConstants.KEY_SLASH) suppressNextSlashChar = true
                return true
            }
            if (controller.keybindsSearchFocused) {
                if (key == InputConstants.KEY_ESCAPE) {
                    controller.keybindsSearchFocused = false
                    if (controller.keybindsSearchQuery.isNotEmpty()) {
                        controller.keybindsSearchQuery = ""
                        controller.keybindsSearchCaret.syncToEnd("")
                    }
                    return true
                }
                if (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER) {
                    controller.keybindsSearchFocused = false
                    return true
                }
                if (handleCaretEditKey(
                        key = key,
                        ctrlDown = ctrlDown,
                        caret = controller.keybindsSearchCaret,
                        getText = { controller.keybindsSearchQuery },
                        setText = {
                            controller.keybindsSearchQuery = it
                            controller.keybindsScrollOffset = 0
                        },
                    )
                ) return true
            }
        }

        // 7. Layered Escape dismissal
        if (key == InputConstants.KEY_ESCAPE) {
            controller.endActiveDrag()
            when {
                controller.colorPickerPopover != null -> { controller.closeColorPicker(); return true }
                controller.colorCodePopover != null -> { controller.colorCodePopover = null; return true }
                controller.soundPopover != null -> { controller.soundPopover = null; return true }
                controller.selectorPopover != null -> { controller.selectorPopover = null; return true }
                controller.hudPickerPopover != null -> { controller.hudPickerPopover = null; return true }
                controller.keybindsModalOpen -> { controller.keybindsModalOpen = false; controller.keybindsSearchFocused = false; return true }
                controller.themeModalOpen -> { controller.themeModalOpen = false; return true }
                controller.searchQuery.isNotEmpty() -> {
                    controller.searchQuery = ""
                    controller.searchCaret.syncToEnd("")
                    renderer.searchFocused = false
                    return true
                }
                renderer.searchFocused -> { renderer.searchFocused = false; return true }
                else -> { onClose(); return true }
            }
        }

        // 8. Dock Search shortcuts (`/` or `Ctrl+F` or editing while focused) & Ctrl+Tab mod switcher
        if (controller.activeInputLayer() == UiClickLayer.PANELS) {
            if (ctrlDown && key == InputConstants.KEY_TAB) {
                val shiftDown = event.hasShiftDown()
                controller.cycleModFilter(if (shiftDown) -1 else 1)
                return true
            }
            if (key == InputConstants.KEY_SLASH && !renderer.searchFocused && controller.searchQuery.isEmpty()) {
                renderer.searchFocused = true
                suppressNextSlashChar = true
                return true
            }
            if (ctrlDown && key == InputConstants.KEY_F) {
                renderer.searchFocused = true
                return true
            }
            if (renderer.searchFocused && (key == InputConstants.KEY_RETURN || key == InputConstants.KEY_NUMPADENTER)) {
                renderer.searchFocused = false
                return true
            }
            if (renderer.searchFocused || controller.searchQuery.isNotEmpty()) {
                if (handleCaretEditKey(
                        key = key,
                        ctrlDown = ctrlDown,
                        caret = controller.searchCaret,
                        getText = { controller.searchQuery },
                        setText = {
                            if (it.isNotEmpty()) renderer.searchFocused = true
                            controller.searchQuery = it
                        },
                    )
                ) return true
            }
        }

        return super.keyPressed(event)
    }

    override fun charTyped(event: CharacterEvent): Boolean {
        val ch = event.codepointAsString()
        if (ch.isEmpty() || ch[0].isISOControl()) return super.charTyped(event)

        if (controller.capturingKeybind != null) return true
        if (controller.commandPaletteOpen) {
            controller.commandPaletteQuery = controller.commandPaletteCaret.insert(controller.commandPaletteQuery, ch)
            controller.commandPaletteSelectedIdx = 0
            return true
        }
        controller.colorPickerPopover?.let { picker ->
            if (picker.hexFocused) return controller.appendColorPickerHexChar(ch)
            return true
        }
        controller.soundPopover?.let { pop ->
            pop.searchQuery = pop.searchCaret.insert(pop.searchQuery, ch)
            pop.scrollOffset = 0
            pop.highlightedIndex = 0
            return true
        }
        if (controller.activeTextEdit != null) {
            return controller.appendTextEditChar(ch)
        }
        if (controller.keybindsModalOpen && controller.keybindsSearchFocused) {
            if (suppressNextSlashChar && ch == "/") {
                suppressNextSlashChar = false
                return true
            }
            suppressNextSlashChar = false
            controller.keybindsSearchQuery = controller.keybindsSearchCaret.insert(controller.keybindsSearchQuery, ch)
            controller.keybindsScrollOffset = 0
            return true
        }
        if (controller.activeInputLayer() != UiClickLayer.PANELS) return true
        if (suppressNextSlashChar && ch == "/") {
            suppressNextSlashChar = false
            return true
        }
        suppressNextSlashChar = false
        renderer.searchFocused = true
        controller.searchQuery = controller.searchCaret.insert(controller.searchQuery, ch)
        return true
    }

    private fun handleCaretEditKey(
        key: Int,
        ctrlDown: Boolean,
        caret: UiCaretState,
        getText: () -> String,
        setText: (String) -> Unit,
    ): Boolean {
        val text = getText()
        return when (key) {
            InputConstants.KEY_LEFT -> { caret.move(text, -1); true }
            InputConstants.KEY_RIGHT -> { caret.move(text, 1); true }
            InputConstants.KEY_HOME -> { caret.moveToEdge(text, end = false); true }
            InputConstants.KEY_END -> { caret.moveToEdge(text, end = true); true }
            InputConstants.KEY_DELETE -> { setText(caret.deleteForward(text)); true }
            InputConstants.KEY_BACKSPACE -> { setText(caret.backspace(text, deleteAll = ctrlDown)); true }
            InputConstants.KEY_A -> if (ctrlDown) { caret.armSelectAll(text); true } else false
            InputConstants.KEY_X -> if (ctrlDown) {
                onWriteClipboard(text)
                setText(caret.backspace(text, deleteAll = true))
                true
            } else false
            InputConstants.KEY_C -> if (ctrlDown) { onWriteClipboard(text); true } else false
            InputConstants.KEY_V -> if (ctrlDown) {
                onReadClipboard()?.let { clip -> setText(caret.insert(text, clip)) }
                true
            } else false
            else -> false
        }
    }
}
