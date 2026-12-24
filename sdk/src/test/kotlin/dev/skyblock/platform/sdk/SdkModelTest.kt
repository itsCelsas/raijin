package dev.skyblock.platform.sdk

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SdkModelTest {

    @Test
    fun `canonical slot alias promotion resolves to canonical slot`() {
        CanonicalSlots.registerAlias("acme.custom_map", "dungeon.map")
        assertEquals("dungeon.map", CanonicalSlots.resolveCanonicalId("acme.custom_map"))
        assertTrue(CanonicalSlots.isCanonical("acme.custom_map"))
        assertEquals(CanonicalSlots.DUNGEON_MAP, CanonicalSlots.find("acme.custom_map"))
    }

    @Test
    fun `general UI tint updates accent and surface tokens while preserving semantic safety colors`() {
        val defaultTokens = GeneralUiTintConfig().toTokens()
        val violetTokens = GeneralUiTintConfig(
            accentRgb = 0xA371F7,
            surfaceTintIntensity = 0.45,
            panelOpacity = 0.85,
            tintModuleHuds = true,
        ).toTokens()

        assertEquals(0xFFA371F7.toInt(), violetTokens.accentColor)
        assertEquals(0xFFA371F7.toInt(), violetTokens.hudSelectionOutline)
        assertEquals(0xFFA371F7.toInt(), violetTokens.hudAccentOrNeutral)
        assertNotEquals(defaultTokens.panelBackground, violetTokens.panelBackground)

        // Semantic safety colors stay strictly reserved regardless of accent tint
        assertEquals(UiThemeTokens.SEMANTIC_VERIFIED_GREEN, violetTokens.semanticVerifiedGreen)
        assertEquals(UiThemeTokens.SEMANTIC_SANDBOX_WARNING_AMBER, violetTokens.semanticSandboxWarningAmber)
        assertEquals(UiThemeTokens.SEMANTIC_ALPHA_DANGER_RED, violetTokens.semanticAlphaDangerRed)
        assertEquals(UiThemeTokens.SEMANTIC_CRASH_RED, violetTokens.semanticCrashRed)

        // Disabling HUD tint keeps module HUD surface neutral
        val noHudTint = GeneralUiTintConfig(accentRgb = 0xF472B6, tintModuleHuds = false).toTokens()
        assertEquals(0xFF5B9CF6.toInt(), noHudTint.hudAccentOrNeutral)
    }

    @Test
    fun `config schema rejects duplicate keys`() {
        assertThrows(IllegalArgumentException::class.java) {
            ConfigSchema(
                listOf(
                    ToggleField("scale", "Scale Toggle", true),
                    SliderField("scale", "Scale", 1.0, 0.5, 2.0),
                )
            )
        }
    }

    @Test
    fun `hud anchor clamps within viewport bounds`() {
        val anchor = HudAnchor("dungeon.map.main", x = 2000.0, y = -30.0, scale = 5.0, sharedCanonical = true)
        val clamped = anchor.clamped(viewportWidth = 1280, viewportHeight = 720, widgetWidth = 160.0, widgetHeight = 180.0)
        assertEquals(3.0, clamped.scale)
        assertEquals(0.0, clamped.y)
        assertEquals(1280.0 - 160.0 * 3.0, clamped.x)
    }
}
