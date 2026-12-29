package dev.skyblock.platform.fabric.hub

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile

/**
 * Verifies every class, method, and field referenced by [OdinModAdapter] and [NoammAddonsModAdapter]
 * against the real installed JARs in PrismLauncher's `OneClient SB` instance.
 */
class RealModJarContractTest {

    private val modsDir: Path = Path.of("/home/celsas/.local/share/PrismLauncher/instances/OneClient SB/minecraft/mods")
    private val odin041Jar: Path = modsDir.resolve("Odin-0.4.1.jar")
    private val odin042Jar: Path = modsDir.resolve("Odin-0.4.2.jar")
    private val noammJar: Path = modsDir.resolve("NoammAddons-1.3.8-26.3-cheat.jar")

    private fun runJavap(jar: Path, className: String): String {
        val proc = ProcessBuilder("javap", "-cp", jar.toString(), "-p", className)
            .redirectErrorStream(true)
            .start()
        val out = proc.inputStream.bufferedReader().readText()
        val exit = proc.waitFor()
        assertTrue(exit == 0, "javap failed for $className in $jar:\n$out")
        return out
    }

    @Test
    fun `real Odin 0_4_1 jar satisfies adapter contract without Module getConfig or HudElement reset`() {
        assumeTrue(Files.isRegularFile(odin041Jar), "Real Odin-0.4.1.jar not present on this machine")

        ZipFile(odin041Jar.toFile()).use { zip ->
            for (cls in OdinModAdapter.REQUIRED_CLASSES) {
                val entryPath = cls.replace('.', '/') + ".class"
                assertTrue(zip.getEntry(entryPath) != null, "Missing required Odin 0.4.1 class: $cls")
            }
        }

        val mm = runJavap(odin041Jar, "com.odtheking.odin.features.ModuleManager")
        assertTrue(mm.contains("saveConfigurations()"))
        assertTrue(mm.contains("getModulesByCategory()"))

        val odinColor = runJavap(odin041Jar, "com.odtheking.odin.utils.Color")
        assertTrue(odinColor.contains("getRgba()"))
        assertTrue(odinColor.contains("Color(int)"))
    }

    @Test
    fun `real Odin 0_4_2 jar satisfies every class, method, and field contract`() {
        assumeTrue(Files.isRegularFile(odin042Jar), "Real Odin-0.4.2.jar not present on this machine")

        ZipFile(odin042Jar.toFile()).use { zip ->
            for (cls in OdinModAdapter.REQUIRED_CLASSES) {
                val entryPath = cls.replace('.', '/') + ".class"
                assertTrue(zip.getEntry(entryPath) != null, "Missing required Odin class: $cls")
            }
        }

        val mm = runJavap(odin042Jar, "com.odtheking.odin.features.ModuleManager")
        assertTrue(mm.contains("INSTANCE"))
        assertTrue(mm.contains("getModules()"))
        assertTrue(mm.contains("getModulesByCategory()"))
        assertTrue(mm.contains("getConfigs()"))

        val mod = runJavap(odin042Jar, "com.odtheking.odin.features.Module")
        assertTrue(mod.contains("getName()"))
        assertTrue(mod.contains("getDescription()"))
        assertTrue(mod.contains("getCategory()"))
        assertTrue(mod.contains("getEnabled()"))
        assertTrue(mod.contains("getAlwaysActive()"))
        assertTrue(mod.contains("isDevModule()"))
        assertTrue(mod.contains("toggle()"))
        assertTrue(mod.contains("getSettings()"))
        assertTrue(mod.contains("getConfig()"))

        val cfg = runJavap(odin042Jar, "com.odtheking.odin.config.ModuleConfig")
        assertTrue(cfg.contains("save()"))

        val num = runJavap(odin042Jar, "com.odtheking.odin.clickgui.settings.impl.NumberSetting")
        assertTrue(num.contains("double minimum"))
        assertTrue(num.contains("double maximum"))
        assertTrue(num.contains("double step"))
        assertTrue(num.contains("String unit"))
        assertTrue(num.contains("getDisplay()"))

        val colorSet = runJavap(odin042Jar, "com.odtheking.odin.clickgui.settings.impl.ColorSetting")
        assertTrue(colorSet.contains("boolean allowAlpha"))

        val odinColor = runJavap(odin042Jar, "com.odtheking.odin.utils.Color")
        assertTrue(odinColor.contains("public final int rgba"))
        assertTrue(odinColor.contains("Color(int)"))

        val hudSet = runJavap(odin042Jar, "com.odtheking.odin.clickgui.settings.impl.HUDSetting")
        assertTrue(hudSet.contains("boolean toggleable"))

        val hudEl = runJavap(odin042Jar, "com.odtheking.odin.clickgui.settings.impl.HudElement")
        assertTrue(hudEl.contains("getEnabled()"))
        assertTrue(hudEl.contains("setEnabled(boolean)"))
        assertTrue(hudEl.contains("reset()"))
    }

    @Test
    fun `real NoammAddons 1_3_8 jar satisfies every class, method, and field contract`() {
        assumeTrue(Files.isRegularFile(noammJar), "Real NoammAddons-1.3.8-26.3-cheat.jar not present on this machine")

        ZipFile(noammJar.toFile()).use { zip ->
            for (cls in NoammAddonsModAdapter.REQUIRED_CLASSES) {
                val entryPath = cls.replace('.', '/') + ".class"
                assertTrue(zip.getEntry(entryPath) != null, "Missing required NoammAddons class: $cls")
            }
        }

        val fm = runJavap(noammJar, "com.github.noamm9.features.FeatureManager")
        assertTrue(fm.contains("INSTANCE"))
        assertTrue(fm.contains("getFeatures()"))

        val cm = runJavap(noammJar, "com.github.noamm9.config.ConfigManager")
        assertTrue(cm.contains("INSTANCE"))
        assertTrue(cm.contains("save()"))

        val feat = runJavap(noammJar, "com.github.noamm9.features.Feature")
        assertTrue(feat.contains("public boolean enabled"))
        assertTrue(feat.contains("getName()"))
        assertTrue(feat.contains("getJsonName()"))
        assertTrue(feat.contains("getDescription()"))
        assertTrue(feat.contains("getCategory()"))
        assertTrue(feat.contains("toggle()"))
        assertTrue(feat.contains("getConfigSettings()"))
        assertTrue(feat.contains("getHudElements()"))

        val holder = runJavap(noammJar, "com.github.noamm9.config.ConfigHolder")
        assertTrue(holder.contains("getName()"))
        assertTrue(holder.contains("getSection()"))
        assertTrue(holder.contains("getVisibility()"))
        assertTrue(holder.contains("getValue()"))
        assertTrue(holder.contains("setValue(T)"))
        assertTrue(holder.contains("getDefaultValue()"))
        assertTrue(holder.contains("reset()"))

        val range = runJavap(noammJar, "com.github.noamm9.config.types.RangeSliderSetting")
        assertTrue(range.contains("getStart()"))
        assertTrue(range.contains("getEnd()"))
        assertTrue(range.contains("SliderSetting<T> scale"))

        val kb = runJavap(noammJar, "com.github.noamm9.config.types.KeybindSetting")
        assertTrue(kb.contains("isMouse()"))
        assertTrue(kb.contains("setMouse(boolean)"))
        assertTrue(kb.contains("setScanCode(int)"))
        assertTrue(kb.contains("displayName()"))

        val colorCode = runJavap(noammJar, "com.github.noamm9.config.types.ColorCodeSetting\$Companion")
        assertTrue(colorCode.contains("getCOLORS()"))

        val snd = runJavap(noammJar, "com.github.noamm9.config.types.SoundSetting\$Companion")
        assertTrue(snd.contains("getAllSounds()"))
    }
}
