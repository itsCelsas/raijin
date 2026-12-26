package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.fabric.BuiltinCoreModule
import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.registry.ModuleRegistryIndex
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.ConfigSchema
import dev.skyblock.platform.sdk.DropdownField
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.KeybindField
import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.SkyblockModule
import dev.skyblock.platform.sdk.UiThemeTokens
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.math.roundToInt

class HudAndKeybindDialogOverhaulTest {

    private class RecordingHudContext(
        override val viewportWidth: Int,
        override val viewportHeight: Int,
        override val theme: UiThemeTokens,
    ) : HudRenderContext2D {
        data class DrawTransform(val tx: Float, val ty: Float, val sx: Float, val sy: Float)

        val transforms = mutableListOf<DrawTransform>()
        val drawnTexts = mutableListOf<String>()
        private var curTx = 0f
        private var curTy = 0f
        private var curSx = 1f
        private var curSy = 1f

        override fun fillRect(x: Int, y: Int, width: Int, height: Int, argb: Int) {}
        override fun fillRoundedRect(x: Int, y: Int, width: Int, height: Int, radius: Int, argb: Int) {}
        override fun fillGradientRect(x: Int, y: Int, width: Int, height: Int, topArgb: Int, bottomArgb: Int) {}
        override fun drawHorizontalGradientRect(x: Int, y: Int, width: Int, height: Int, leftArgb: Int, rightArgb: Int) {}
        override fun drawOutlineRect(x: Int, y: Int, width: Int, height: Int, argb: Int, thickness: Int) {}
        override fun drawCircle(centerX: Float, centerY: Float, radius: Float, argb: Int) {}
        override fun drawLine(x1: Float, y1: Float, x2: Float, y2: Float, argb: Int, thickness: Float) {}
        override fun drawAnnularSegment(
            centerX: Float,
            centerY: Float,
            innerRadius: Float,
            outerRadius: Float,
            startAngleRad: Double,
            endAngleRad: Double,
            argb: Int,
        ) {}

        override fun drawText(text: String, x: Int, y: Int, argb: Int, shadow: Boolean) {
            drawnTexts.add(text)
        }

        override fun textWidth(text: String): Int = text.length * 6
        override fun drawItemIcon(item: SkyblockItem, x: Int, y: Int) {}
        override fun drawTexture(
            textureId: String,
            x: Int,
            y: Int,
            width: Int,
            height: Int,
            u0: Float,
            v0: Float,
            u1: Float,
            v1: Float,
        ) {}

        override fun pushScissor(x: Int, y: Int, width: Int, height: Int) {}
        override fun popScissor() {}
        override fun pushMatrix() {
            curTx = 0f; curTy = 0f; curSx = 1f; curSy = 1f
        }

        override fun popMatrix() {
            transforms.add(DrawTransform(curTx, curTy, curSx, curSy))
        }

        override fun translate(dx: Float, dy: Float) {
            curTx += dx
            curTy += dy
        }

        override fun scale(sx: Float, sy: Float) {
            curSx *= sx
            curSy *= sy
        }
    }

    private fun testCanvas(): UiCanvas = object : UiCanvas {
        override val pixelDensity: Int = 2
        override fun withPhysicalPixels(block: () -> Unit) = block()
        override fun fillPhysicalRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
        override fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {}
        override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {}
        override fun measureText(text: String, scale: Float): Int = (text.length * 6 * scale).roundToInt()
        override fun lineHeight(scale: Float): Int = (9 * scale).roundToInt().coerceAtLeast(6)
        override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {}
        override fun popScissor() {}
    }

    private fun keybindTestModule(): SkyblockModule = object : SkyblockModule {
        override val id = "kb-overhaul-mod"
        override val name = "Keybind Overhaul Mod"
        override val version = "1.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "dungeon.map",
                    canonical = true,
                    name = "Dungeon Map",
                    description = "Catacombs map.",
                    category = FeatureCategory.DUNGEONS,
                    defaultKeybind = "M",
                )
            },
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "auction.price_tooltip",
                    canonical = false,
                    name = "AH Price Tooltip",
                    description = "Tooltip pricing.",
                    category = FeatureCategory.ECONOMY_HUD,
                )
                override fun configSchema() = ConfigSchema(
                    listOf(
                        KeybindField("protect_key", "Protect Hovered Item Key", 15), // L
                        KeybindField("bind_slot_key", "Bind Slot Key", 21), // R
                    )
                )
            },
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor(
                    id = "dungeon.secrets",
                    canonical = false,
                    name = "Secret Waypoints",
                    description = "Secret helper.",
                    category = FeatureCategory.DUNGEONS,
                    hudAnchors = listOf("hud.secrets.test"),
                )
                override fun onEnable(context: FeatureContext) {
                    context.registerHudWidget(object : HudWidget {
                        override val anchorKey = "hud.secrets.test"
                        override val displayName = "Secrets"
                        override val defaultX = 360.0
                        override val defaultY = 84.0
                        override val baseWidth = 128
                        override val baseHeight = 24
                        override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {
                            ctx.drawText("Secrets: 5/7", 8, 7, 0xFFFFFFFF.toInt(), false)
                        }
                    })
                }
            },
        )
    }

    @Test
    fun `rendered HUD widget coordinates match HUD Editor selection bounds pixel-for-pixel across GUI scales 1 to 4`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("platform-core", "hud.stats_bar")

        val hud = HudEditorController(runtime)
        val statsReg = hud.widgets().first { it.widget.anchorKey == "hud.stats_bar.main" }

        // Reproduce the exact Round 9 bug: widget positioned near top-center at Scale 2 (960x540),
        // saving a relative anchor `C:T:...`, then viewed at Scale 1, 2, 3, and 4!
        val initial = hud.widgetRect(statsReg, 960, 540)
        assertTrue(hud.beginDrag(initial.centerX.toDouble(), initial.centerY.toDouble(), 960, 540))
        // Drag near top-center at 960x540 -> triggers C:T relative anchor!
        hud.dragTo(464.0, 24.0, 960, 540)
        hud.endDrag(960, 540)

        val relPref = runtime.getUiPreference("hud.rel.Default.hud.stats_bar.main")
        assertNotNull(relPref, "Expected 9-point relative anchor preference to be persisted")

        // Verify exact match across 1920x1080 GUI scales 1 (1920x1080), 2 (960x540), 3 (640x360), 4 (480x270)
        val scaleViewports = listOf(1920 to 1080, 960 to 540, 640 to 360, 480 to 270)
        for ((vw, vh) in scaleViewports) {
            val ctx = RecordingHudContext(vw, vh, runtime.currentTokens())
            runtime.renderHudWidgets(ctx, previewMode = true)
            assertEquals(1, ctx.transforms.size)
            val drawn = ctx.transforms.single()
            val editorRect = hud.widgetRect(statsReg, vw, vh)
            val editorAnchor = hud.anchorFor(statsReg, vw, vh)
            assertEquals(
                editorRect.x.toFloat(),
                drawn.tx,
                0.5f,
                "Stats Bar drawn X (${drawn.tx}) diverged from HUD Editor bounds X (${editorRect.x}) at ${vw}x${vh} (rel=$relPref)",
            )
            assertEquals(
                editorRect.y.toFloat(),
                drawn.ty,
                0.5f,
                "Stats Bar drawn Y (${drawn.ty}) diverged from HUD Editor bounds Y (${editorRect.y}) at ${vw}x${vh}",
            )
            assertEquals(editorAnchor.scale.toFloat(), drawn.sx, 0.001f)
            assertEquals(editorAnchor.scale.toFloat(), drawn.sy, 0.001f)
        }
        runtime.shutdown()
    }

    @Test
    fun `built-in Stats Bar and Scoreboard support Glass Minimal No Background styles and Scoreboard omits trailing colons`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("platform-core", "hud.stats_bar")
        runtime.enableFeature("platform-core", "hud.scoreboard_theme")

        val statsStyle = runtime.getFeatureSchema("platform-core", "hud.stats_bar").field("style") as? DropdownField
        assertNotNull(statsStyle, "Stats Bar must expose a surface style dropdown")
        assertEquals(listOf("Glass", "Minimal", "No Background"), statsStyle!!.options)

        val sbStyle = runtime.getFeatureSchema("platform-core", "hud.scoreboard_theme").field("style") as? DropdownField
        assertNotNull(sbStyle, "Scoreboard must expose a surface style dropdown")
        assertEquals(listOf("Glass", "Minimal", "No Background"), sbStyle!!.options)

        // Render Scoreboard in preview mode and verify no trailing colons appear on row labels
        val sbWidget = runtime.registeredHudWidgets().first { it.widget.anchorKey == "hud.scoreboard.main" }.widget
        val ctx = RecordingHudContext(640, 360, runtime.currentTokens())
        sbWidget.render(ctx, previewMode = true)
        assertTrue(ctx.drawnTexts.none { it.trimEnd().endsWith(":") }, "Scoreboard rows must not contain trailing colons: ${ctx.drawnTexts}")
        runtime.shutdown()
    }

    @Test
    fun `HUD Studio dock is compact and clears vanilla hotbar and default Scoreboard at Scale 3`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(BuiltinCoreModule(), ModuleChannel.STANDARD_VERIFIED)
        runtime.enableFeature("platform-core", "hud.stats_bar")
        runtime.enableFeature("platform-core", "hud.scoreboard_theme")

        val hud = HudEditorController(runtime)
        val bar = hud.computeBottomBarLayout(640, 360)
        assertTrue(bar.barRect.w <= 400, "Studio dock should be sleek and compact, got width ${bar.barRect.w}")
        assertTrue(bar.barRect.bottom <= 338, "Studio dock (${bar.barRect}) should sit above the 22px vanilla hotbar (y=338..360)")

        val sbReg = hud.widgets().first { it.widget.anchorKey == "hud.scoreboard.main" }
        val sbRect = hud.widgetRect(sbReg, 640, 360)
        val overlapsScoreboard = bar.barRect.x < sbRect.right && bar.barRect.right > sbRect.x &&
            bar.barRect.y < sbRect.bottom && bar.barRect.bottom > sbRect.y
        assertFalse(overlapsScoreboard, "Studio dock ${bar.barRect} must not collide with Scoreboard $sbRect")
        runtime.shutdown()
    }

    @Test
    fun `Keybind Capture Dialog supports interactive mouse diagram zones, live conflict staging, clear, cancel, and runtime dispatch`(@TempDir dir: Path) {
        val runtime = PlatformRuntime(dir)
        runtime.registerInMemoryModule(keybindTestModule(), ModuleChannel.STANDARD_VERIFIED)
        val gui = ClickGuiController(runtime, ModuleRegistryIndex())
        val renderer = ClickGuiRenderer(gui, ModulesOverlayController(runtime, ModuleRegistryIndex()), SecurityModalController("26.3"))
        val canvas = testCanvas()

        // Chip label formatting preserves formatKeyCode compatibility while adding compact mouse pills
        assertEquals("LMB", UiTextUtils.formatMouseChipLabel(-101))
        assertEquals("MMB", UiTextUtils.formatMouseChipLabel(-102))
        assertEquals("RMB", UiTextUtils.formatMouseChipLabel(-103))
        assertEquals("M4", UiTextUtils.formatMouseChipLabel(-104))
        assertEquals("M5", UiTextUtils.formatMouseChipLabel(-105))
        assertTrue(UiTextUtils.isMouseKeyCode(-104))
        assertFalse(UiTextUtils.isMouseKeyCode(16))

        // Open capture modal for Dungeon Map toggle bind
        gui.beginFeatureToggleKeybindCapture("kb-overhaul-mod", "dungeon.map")
        val modal = gui.keybindCaptureModal()
        assertNotNull(modal, "Opening keybind capture must populate KeybindCaptureModalState")
        assertEquals("Dungeon Map", modal!!.featureName)
        assertEquals("Toggle Feature", modal.bindLabel)
        assertEquals(16, modal.currentKeyCode) // M

        // Render modal and click the visual LMB (-101) mouse zone -> binds LMB safely instead of cancelling!
        val layout = KeybindCaptureDialog.computeLayout(960, 540, hasConflictBanner = false)
        renderer.render(canvas, 960, 540, layout.mouseLmbRect.centerX, layout.mouseLmbRect.centerY)
        assertTrue(renderer.handleMouseClicked(layout.mouseLmbRect.centerX.toDouble(), layout.mouseLmbRect.centerY.toDouble(), UiInputMapping.LOGICAL_LEFT))
        assertNull(gui.capturingKeybind, "Non-conflicting mouse diagram click should commit and close modal")
        assertEquals(-101, runtime.resolveFeatureToggleKeyCode("kb-overhaul-mod", "dungeon.map"))

        // Re-open and click M4 (-104) on the mouse diagram
        gui.beginFeatureToggleKeybindCapture("kb-overhaul-mod", "dungeon.map")
        renderer.render(canvas, 960, 540, layout.mouseM4Rect.centerX, layout.mouseM4Rect.centerY)
        assertTrue(renderer.handleMouseClicked(layout.mouseM4Rect.centerX.toDouble(), layout.mouseM4Rect.centerY.toDouble(), UiInputMapping.LOGICAL_LEFT))
        assertEquals(-104, runtime.resolveFeatureToggleKeyCode("kb-overhaul-mod", "dungeon.map"))

        // Verify live runtime dispatch for M4 (-104) toggles Dungeon Map!
        assertEquals(LifecycleState.DISABLED, runtime.featureState("kb-overhaul-mod", "dungeon.map"))
        runtime.dispatchKeybindPress(-104)
        assertEquals(LifecycleState.ENABLED, runtime.featureState("kb-overhaul-mod", "dungeon.map"))
        runtime.dispatchKeybindPress(-104)
        assertEquals(LifecycleState.DISABLED, runtime.featureState("kb-overhaul-mod", "dungeon.map"))

        // Live conflict detection: attempt to bind AH Price Tooltip's protect_key to M4 (-104) -> dialog stays open with conflict warning!
        gui.beginKeybindCaptureByKey("kb-overhaul-mod", "auction.price_tooltip", "protect_key")
        assertTrue(gui.handleKeybindCaptureMouse(4)) // SDL Mouse4 -> -104 conflicts with Dungeon Map!
        val conflictModal = gui.keybindCaptureModal()
        assertNotNull(conflictModal, "Conflicting key/mouse bind should keep modal open showing live conflict warning")
        assertEquals(-104, conflictModal!!.pendingConflictKeyCode)
        assertTrue(conflictModal.pendingConflictTargets.any { it.contains("Dungeon Map") })

        // Confirm Bind Anyway commits the conflicting bind and pushes undo!
        assertTrue(gui.confirmConflictingKeybind())
        assertNull(gui.capturingKeybind)
        assertEquals(-104, runtime.getFeatureConfig("kb-overhaul-mod", "auction.price_tooltip")!!.getKeybind("protect_key", -1))

        // Undo restores prior bind (L = 15)
        assertTrue(gui.undoLastConfigChange())
        assertEquals(15, runtime.getFeatureConfig("kb-overhaul-mod", "auction.price_tooltip")!!.getKeybind("protect_key", -1))

        // Clear Bind button inside modal clears to -1
        gui.beginKeybindCaptureByKey("kb-overhaul-mod", "auction.price_tooltip", "protect_key")
        renderer.render(canvas, 960, 540, layout.clearBtnRect.centerX, layout.clearBtnRect.centerY)
        assertTrue(renderer.handleMouseClicked(layout.clearBtnRect.centerX.toDouble(), layout.clearBtnRect.centerY.toDouble(), UiInputMapping.LOGICAL_LEFT))
        assertNull(gui.capturingKeybind)
        assertEquals(-1, runtime.getFeatureConfig("kb-overhaul-mod", "auction.price_tooltip")!!.getKeybind("protect_key", 15))

        runtime.shutdown()
    }

    @Test
    fun `tooltip hints with L-Click and R-Click draw mini mouse glyphs alongside labels`() {
        var accentFillCount = 0
        val accent = 0xFF5B9CF6.toInt()
        val spyCanvas = object : UiCanvas {
            override val pixelDensity: Int = 2
            override fun withPhysicalPixels(block: () -> Unit) = block()
            override fun fillPhysicalRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {
                if (argb == accent) accentFillCount++
            }
            override fun fillRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {
                if (argb == accent) accentFillCount++
            }
            override fun fillRoundedSurface(
                x: Float,
                y: Float,
                w: Float,
                h: Float,
                radius: Float,
                argb: Int,
                roundTop: Boolean,
                roundBottom: Boolean,
                roundLeft: Boolean,
                roundRight: Boolean,
            ): Boolean {
                if (argb == accent) accentFillCount++
                return true
            }
            override fun drawText(text: String, x: Float, y: Float, argb: Int, scale: Float, shadow: Boolean) {}
            override fun measureText(text: String, scale: Float): Int = (text.length * 6 * scale).roundToInt()
            override fun lineHeight(scale: Float): Int = (9 * scale).roundToInt().coerceAtLeast(6)
            override fun pushScissor(x: Int, y: Int, w: Int, h: Int) {}
            override fun popScissor() {}
        }

        // Accent bar alone draws 1 accent shape; L-Click + R-Click mouse glyphs add 2 highlighted button quads
        UiDrawPrimitives.drawTooltip(
            canvas = spyCanvas,
            title = "Party Finder",
            subtitle = "NoammAddons · Enabled",
            bodyLines = listOf("Party Finder tooltip breakdown."),
            hint = "L-Click toggle · R-Click settings",
            mouseX = 200,
            mouseY = 200,
            viewportWidth = 960,
            viewportHeight = 540,
            accentArgb = accent,
        )
        assertTrue(accentFillCount >= 3, "Expected accent bar plus both L-Click and R-Click mini mouse button highlights, saw $accentFillCount")
    }
}
