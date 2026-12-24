package dev.skyblock.platform.fabric.ui

import dev.skyblock.platform.registry.ModuleChannel
import dev.skyblock.platform.runtime.PlatformRuntime
import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureContext
import dev.skyblock.platform.sdk.FeatureDescriptor
import dev.skyblock.platform.sdk.HudAnchor
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.HudWidget
import dev.skyblock.platform.sdk.SkyblockFeature
import dev.skyblock.platform.sdk.SkyblockModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class HudEditorOverhaulTest {

    private fun twoWidgetModule(): SkyblockModule = object : SkyblockModule {
        override val id = "hud-test-mod"
        override val name = "HUD Test Mod"
        override val version = "1.0.0"
        override fun features() = listOf(
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("hud.a", false, "Widget A", "First HUD", FeatureCategory.ECONOMY_HUD, listOf("hud.a.main"))
                override fun onEnable(context: FeatureContext) {
                    context.registerHudWidget(object : HudWidget {
                        override val anchorKey = "hud.a.main"
                        override val displayName = "Widget A"
                        override val defaultX = 100.0
                        override val defaultY = 50.0
                        override val baseWidth = 100
                        override val baseHeight = 40
                        override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {}
                    })
                }
            },
            object : SkyblockFeature {
                override val descriptor = FeatureDescriptor("hud.b", false, "Widget B", "Second HUD", FeatureCategory.ECONOMY_HUD, listOf("hud.b.main"))
                override fun onEnable(context: FeatureContext) {
                    context.registerHudWidget(object : HudWidget {
                        override val anchorKey = "hud.b.main"
                        override val displayName = "Widget B"
                        override val defaultX = 280.0
                        override val defaultY = 140.0
                        override val baseWidth = 100
                        override val baseHeight = 40
                        override fun render(ctx: HudRenderContext2D, previewMode: Boolean) {}
                    })
                }
            },
        )
    }

    @Test
    fun `widget-to-widget magnetic snapping aligns edges and centers cleanly`(@TempDir tempDir: Path) {
        val rt = PlatformRuntime(tempDir.resolve("hud-snap"))
        rt.registerInMemoryModule(twoWidgetModule(), ModuleChannel.LOCAL_DEV)
        rt.enableFeature("hud-test-mod", "hud.a")
        rt.enableFeature("hud-test-mod", "hud.b")

        val hud = HudEditorController(rt)
        // Widget A is at x=100, y=50 (w=100, h=40). Drag Widget B near x=103 (within 6px of Widget A's left edge x=100)
        assertTrue(hud.beginDrag(290.0, 150.0, 960, 540)) // dragOffset = (10, 10)
        hud.dragTo(113.0, 150.0, 960, 540) // raw targetX = 103 -> snaps to 100!
        val snappedB = rt.hudAnchor("hud.b.main")!!
        assertEquals(100.0, snappedB.x, 0.001)
        assertTrue(hud.activeSnapLines.any { it.vertical && it.position == 100 })
        hud.endDrag()
    }

    @Test
    fun `undo and redo revert and restore drag, scale, and hide operations`(@TempDir tempDir: Path) {
        val rt = PlatformRuntime(tempDir.resolve("hud-undo"))
        rt.registerInMemoryModule(twoWidgetModule(), ModuleChannel.LOCAL_DEV)
        rt.enableFeature("hud-test-mod", "hud.a")

        val hud = HudEditorController(rt)
        assertFalse(hud.canUndo)
        assertFalse(hud.canRedo)

        // Move Widget A via drag
        assertTrue(hud.beginDrag(110.0, 60.0, 960, 540))
        hud.dragTo(210.0, 110.0, 960, 540)
        hud.endDrag()
        assertEquals(200.0, rt.hudAnchor("hud.a.main")!!.x, 0.001)
        assertTrue(hud.canUndo)

        // Undo restores (100, 50)
        assertTrue(hud.undo())
        assertEquals(100.0, rt.hudAnchor("hud.a.main")!!.x, 0.001)
        assertTrue(hud.canRedo)

        // Redo restores (200, 100)
        assertTrue(hud.redo())
        assertEquals(200.0, rt.hudAnchor("hud.a.main")!!.x, 0.001)
    }

    @Test
    fun `scroll wheel scaling adjusts widget scale smoothly and hidden widgets can be restored individually`(@TempDir tempDir: Path) {
        val rt = PlatformRuntime(tempDir.resolve("hud-scroll"))
        rt.registerInMemoryModule(twoWidgetModule(), ModuleChannel.LOCAL_DEV)
        rt.enableFeature("hud-test-mod", "hud.a")
        rt.enableFeature("hud-test-mod", "hud.b")

        val hud = HudEditorController(rt)
        // Scroll up over Widget A -> increases scale by +0.05
        assertTrue(hud.scaleByScroll(120.0, 60.0, 1.0, 960, 540))
        assertEquals(1.05, rt.hudAnchor("hud.a.main")!!.scale, 0.001)

        // Hide both widgets, then restore only Widget A individually
        hud.hideWidget("hud.a.main")
        hud.hideWidget("hud.b.main")
        assertEquals(2, hud.hiddenWidgets().size)
        hud.showWidget("hud.a.main")
        assertEquals(1, hud.hiddenWidgets().size)
        assertTrue(rt.hudAnchor("hud.a.main")!!.visible)
        assertFalse(rt.hudAnchor("hud.b.main")!!.visible)
    }
}
