package dev.raijin.api

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RaijinApiTest {

    @AfterEach
    fun cleanup() {
        RaijinApi.clearAll()
    }

    @Test
    fun `dsl builds unified mod with live two-way sync and dynamic visibility`() {
        var enabled = false
        var groupOpen = false
        var showBox = true
        var range = 10.0
        var mode = 0
        var tint = 0xFF5B9CF6.toInt()
        var saved = 0
        var ranAction = 0

        val mod = raijinMod(id = "future-mod", name = "Future Mod", version = "2.1.0", accentRgb = 0x3FB950) {
            onSave { saved++ }
            category("Dungeons", CanonicalCategory.DUNGEONS) {
                feature("secret_aura", "Secret Helper", "Highlights dungeon secrets") {
                    enabled({ enabled }, { enabled = it })
                    dropdownGroup("visual_group", "Visual Options", false, { groupOpen }, { groupOpen = it })
                    toggle("show_box", "Show Box", true, { showBox }, { showBox = it }, visible = { groupOpen })
                    slider("range", "Range", 10.0, 2.0..20.0, 1.0, "m", { range }, { range = it }, isInteger = true)
                    selector("mode", "Mode", listOf("Filled", "Outline", "Both"), 0, { mode }, { mode = it })
                    color("tint", "Box Color", 0xFF5B9CF6.toInt(), { tint }, { tint = it })
                    action("scan_now", "Scan Room", "Scan") { ranAction++ }
                }
            }
        }

        RaijinApi.registerMod(mod)
        val feat = RaijinApi.findFeature("future-mod", "secret_aura")
        assertNotNull(feat)
        assertFalse(feat!!.isEnabled())
        feat.toggle()
        assertTrue(enabled)
        assertTrue(feat.isEnabled())

        val settings = feat.settings()
        val group = settings[0] as UnifiedSetting.DropdownGroup
        val boxToggle = settings[1] as UnifiedSetting.Toggle
        val rangeSlider = settings[2] as UnifiedSetting.NumberSlider
        val modeSelector = settings[3] as UnifiedSetting.Selector
        val colorSetting = settings[4] as UnifiedSetting.Color
        val actionSetting = settings[5] as UnifiedSetting.Action

        // Dynamic visibility driven by dropdown group
        assertFalse(boxToggle.isVisible())
        group.setExpanded(true)
        assertTrue(groupOpen)
        assertTrue(boxToggle.isVisible())

        // Live two-way sync
        rangeSlider.set(16.0)
        assertEquals(16.0, range)
        modeSelector.setIndex(2)
        assertEquals("Both", modeSelector.currentOption())
        colorSetting.setArgb(0xCCFF00AA.toInt())
        assertEquals(0xCCFF00AA.toInt(), tint)
        actionSetting.invoke()
        assertEquals(1, ranAction)

        // Reset all restores defaults
        feat.resetAll()
        assertEquals(10.0, range)
        assertEquals(0, mode)
        assertEquals(0xFF5B9CF6.toInt(), tint)

        // Save all invokes mod save hook
        RaijinApi.saveAll()
        assertEquals(1, saved)
    }

    @Test
    fun `dispatchInputKeybind fires api-managed mods and skips mods handling own input`() {
        var apiEnabled = false
        var apiActionCount = 0
        var thirdPartyEnabled = false

        val apiMod = raijinMod("custom-api", "Custom API", handlesOwnKeybinds = false) {
            category("General") {
                feature("auto_swap", "Auto Swap") {
                    enabled({ apiEnabled }, { apiEnabled = it })
                    toggleKeybind({ UnifiedKeybindValue.keyboard(10) }, {}) // Key G
                    keybind("trigger", "Trigger Swap", UnifiedKeybindValue.mouse(4), { UnifiedKeybindValue.mouse(4) }, {}, onPress = { apiActionCount++ })
                }
            }
        }
        val thirdPartyMod = raijinMod("odin", "Odin", handlesOwnKeybinds = true) {
            category("Dungeon") {
                feature("leap", "Leap") {
                    enabled({ thirdPartyEnabled }, { thirdPartyEnabled = it })
                    toggleKeybind({ UnifiedKeybindValue.keyboard(10) }, {})
                }
            }
        }

        RaijinApi.registerMod(apiMod)
        RaijinApi.registerMod(thirdPartyMod)

        // Action bind shouldn't fire while feature is disabled
        assertEquals(0, RaijinApi.dispatchInputKeybind(-104))
        assertEquals(0, apiActionCount)

        // Keyboard toggle bind enables API mod feature, skips third-party mod!
        assertEquals(1, RaijinApi.dispatchInputKeybind(10))
        assertTrue(apiEnabled)
        assertFalse(thirdPartyEnabled)

        // Now mouse button M4 (-104) fires the action bind!
        assertEquals(1, RaijinApi.dispatchInputKeybind(-104))
        assertEquals(1, apiActionCount)
    }

    @Test
    fun `saveAll isolates failing mods so remaining mods still save`() {
        var healthySaved = false
        RaijinApi.registerMod(raijinMod("bad-mod", "Bad Mod") {
            onSave { error("disk failure") }
        })
        RaijinApi.registerMod(raijinMod("good-mod", "Good Mod") {
            onSave { healthySaved = true }
        })

        RaijinApi.saveAll()
        assertTrue(healthySaved)
    }

    @Test
    fun `keybind encoding and theme tokens work cleanly`() {
        val m4 = UnifiedKeybindValue.mouse(4)
        assertTrue(m4.isBound)
        assertTrue(m4.isMouse)
        assertEquals(4, m4.mouseButton)
        assertEquals(-104, m4.encodedCode)

        val keyM = UnifiedKeybindValue.keyboard(16)
        assertTrue(keyM.isBound)
        assertFalse(keyM.isMouse)
        assertEquals(16, keyM.keyCode)

        assertFalse(UnifiedKeybindValue.UNBOUND.isBound)

        val tokens = GeneralUiTintConfig(accentRgb = 0x5B9CF6, surfaceTintIntensity = 0.2, panelOpacity = 0.9).toTokens()
        assertEquals(0xFF5B9CF6.toInt(), tokens.accentColor)
        assertEquals(CanonicalCategory.FLOOR7_BOSS, CanonicalCategory.infer("Floor 7"))
        assertEquals(CanonicalCategory.DUNGEONS, CanonicalCategory.infer("Dungeon"))
        assertEquals(CanonicalCategory.RENDER_VISUAL, CanonicalCategory.infer("Visual"))
    }
}
