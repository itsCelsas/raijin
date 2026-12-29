package dev.skyblock.platform.fabric.hub

import dev.raijin.api.RaijinApi
import dev.raijin.api.UnifiedKeybindValue
import dev.raijin.api.UnifiedSetting
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import javax.tools.ToolProvider

/**
 * Tests missing-mod safety, broken-mod resilience, and full live two-way sync of
 * [OdinModAdapter] and [NoammAddonsModAdapter] against compiled runtime doubles matching
 * the exact class names, methods, and private fields verified in `Odin-0.4.2.jar` and
 * `NoammAddons-1.3.8-26.3-cheat.jar`.
 */
class ModAdaptersIntegrationTest {

    @AfterEach
    fun cleanup() {
        RaijinApi.clearAll()
    }

    @Test
    fun `missing mods never load adapter classes or throw`() {
        val registry = ModAdapterRegistry(isModLoaded = { false })
        val reports = registry.loadAdapters(listOf(OdinModAdapter(), NoammAddonsModAdapter()))

        assertEquals(2, reports.size)
        assertTrue(reports.all { it.status == AdapterStatus.NOT_INSTALLED })
        assertTrue(RaijinApi.mods().isEmpty())
    }

    @Test
    fun `broken or incompatible mod version fails gracefully with diagnostics`() {
        val emptyLoader = URLClassLoader(emptyArray(), null)
        val registry = ModAdapterRegistry(
            isModLoaded = { true },
            classLoader = emptyLoader,
        )
        val reports = registry.loadAdapters(listOf(OdinModAdapter(), NoammAddonsModAdapter()))

        assertEquals(2, reports.size)
        assertTrue(reports.all { it.status == AdapterStatus.FAILED })
        assertTrue(reports.all { !it.error.isNullOrBlank() })
        assertTrue(RaijinApi.mods().isEmpty())
    }

    @Test
    fun `Odin adapter syncs live two-way across all setting types, dynamic dropdown visibility, HUD, and config save`(
        @TempDir tempDir: Path,
    ) {
        val cl = compileJavaSources(tempDir, odinStubSources())
        val openedScreens = mutableListOf<Any>()

        val registry = ModAdapterRegistry(
            isModLoaded = { it == "odin" },
            openScreen = { openedScreens.add(it) },
            classLoader = cl,
        )
        val reports = registry.loadAdapters(listOf(OdinModAdapter()))
        assertEquals(1, reports.size)
        assertEquals(AdapterStatus.LOADED, reports.first().status, "Warnings: ${reports.first().warnings}, Error: ${reports.first().error}")

        val odinMod = RaijinApi.getMod("odin")
        assertNotNull(odinMod)
        assertTrue(odinMod!!.handlesOwnKeybinds)

        val feat = RaijinApi.findFeature("odin", "dungeon_map")
        assertNotNull(feat)
        assertFalse(feat!!.isEnabled())

        // Live toggle sync
        feat.toggle()
        assertTrue(feat.isEnabled())

        val settings = feat.settings()
        val dropGroup = settings.filterIsInstance<UnifiedSetting.DropdownGroup>().first()
        val boolSetting = settings.filterIsInstance<UnifiedSetting.Toggle>().first()
        val numSetting = settings.filterIsInstance<UnifiedSetting.NumberSlider>().first()
        val selSetting = settings.filterIsInstance<UnifiedSetting.Selector>().first()
        val colorSetting = settings.filterIsInstance<UnifiedSetting.Color>().first()
        val textSetting = settings.filterIsInstance<UnifiedSetting.TextInput>().first()
        val actionSetting = settings.filterIsInstance<UnifiedSetting.Action>().first()
        val hudSetting = settings.filterIsInstance<UnifiedSetting.HudControl>().first()
        val toggleKb = settings.filterIsInstance<UnifiedSetting.Keybind>().first { it.isFeatureToggle }

        // Dynamic visibility driven by Odin DropdownSetting
        assertFalse(boolSetting.isVisible())
        dropGroup.setExpanded(true)
        assertTrue(boolSetting.isVisible())

        // Live two-way mutation on every Odin setting
        boolSetting.set(true)
        assertTrue(boolSetting.get())

        numSetting.set(2.5)
        assertEquals(2.5, numSetting.get(), 1e-4)

        selSetting.setIndex(1)
        assertEquals("MODERN", selSetting.currentOption())

        colorSetting.setArgb(0x8833FF99.toInt())
        assertEquals(0x8833FF99.toInt(), colorSetting.getArgb())

        textSetting.set("Room Alert!")
        assertEquals("Room Alert!", textSetting.get())

        // Keybind bidirectional sync (keyboard + mouse)
        toggleKb.setKeybind(UnifiedKeybindValue.mouse(4))
        assertEquals(-104, toggleKb.getKeybind().encodedCode)
        assertEquals(-104, feat.toggleKeybind!!.invoke()!!.encodedCode)

        // Action & HUD jump
        actionSetting.invoke()
        val mmCls = Class.forName("com.odtheking.odin.features.ModuleManager", true, cl)
        assertEquals(1, mmCls.getField("actionInvocations").getInt(null))

        hudSetting.setHudEnabled(false)
        assertFalse(hudSetting.isHudEnabled())
        hudSetting.openHudEditor!!.invoke()
        assertEquals(1, openedScreens.size)

        // Save invokes ModuleConfig.save()
        odinMod.onSave()
        assertEquals(1, mmCls.getField("saveCount").getInt(null))
    }

    @Test
    fun `Odin 0_4_1 adapter works without Module getConfig or HudElement reset and uses Color getRgba and saveConfigurations`(
        @TempDir tempDir: Path,
    ) {
        val sources041 = odinStubSources().toMutableMap().apply {
            this["com/odtheking/odin/utils/Color.java"] = """
                package com.odtheking.odin.utils;
                public final class Color {
                    private int rgba;
                    public Color(int rgba) { this.rgba = rgba; }
                    public final int getRgba() { return rgba; }
                }
            """.trimIndent()
            this["com/odtheking/odin/clickgui/settings/impl/HudElement.java"] = """
                package com.odtheking.odin.clickgui.settings.impl;
                public class HudElement {
                    private boolean enabled = true;
                    private float scale = 1.0f;
                    private int x = 10, y = 20;
                    public final boolean getEnabled() { return enabled; }
                    public final void setEnabled(boolean e) { this.enabled = e; }
                    public final int getX() { return x; }
                    public final int getY() { return y; }
                    public final float getScale() { return scale; }
                }
            """.trimIndent()
            this["com/odtheking/odin/features/Module.java"] = """
                package com.odtheking.odin.features;
                import com.odtheking.odin.clickgui.settings.Setting;
                import com.odtheking.odin.config.ModuleConfig;
                import java.util.LinkedHashMap;
                public abstract class Module {
                    private final String name;
                    private final String description;
                    private final Category category;
                    private boolean enabled;
                    private final LinkedHashMap<String, Setting<?>> settings = new LinkedHashMap<>();
                    public Module(String name, String description, Category category, ModuleConfig config) {
                        this.name = name; this.description = description; this.category = category;
                    }
                    public final String getName() { return name; }
                    public final String getDescription() { return description; }
                    public final Category getCategory() { return category; }
                    public final boolean getEnabled() { return enabled; }
                    public final boolean getAlwaysActive() { return false; }
                    public final boolean isDevModule() { return false; }
                    public final void toggle() { enabled = !enabled; }
                    public final LinkedHashMap<String, Setting<?>> getSettings() { return settings; }
                }
            """.trimIndent()
            this["com/odtheking/odin/features/ModuleManager.java"] = this["com/odtheking/odin/features/ModuleManager.java"]!!
                .replace(
                    "public final HashSet<ModuleConfig> getConfigs() { return configs; }",
                    "public final ArrayList<ModuleConfig> getConfigs() { return new ArrayList<>(configs); }\npublic final void saveConfigurations() { saveCount++; }",
                )
        }
        val cl = compileJavaSources(tempDir, sources041)
        val registry = ModAdapterRegistry(isModLoaded = { it == "odin" }, classLoader = cl)
        val reports = registry.loadAdapters(listOf(OdinModAdapter()))
        assertEquals(1, reports.size)
        assertEquals(AdapterStatus.LOADED, reports.first().status, "Warnings: ${reports.first().warnings}, Error: ${reports.first().error}")

        val odinMod = RaijinApi.getMod("odin")!!
        val feat = RaijinApi.findFeature("odin", "dungeon_map")!!
        val color = feat.settings().filterIsInstance<UnifiedSetting.Color>().first()
        assertEquals(0xFF5B9CF6.toInt(), color.getArgb())
        color.setArgb(0xCCAA33FF.toInt())
        assertEquals(0xCCAA33FF.toInt(), color.getArgb())

        odinMod.onSave()
        val mmCls = Class.forName("com.odtheking.odin.features.ModuleManager", true, cl)
        assertEquals(1, mmCls.getField("saveCount").getInt(null))
    }

    @Test
    fun `NoammAddons adapter syncs live two-way across all setting types, sections, mouse keybinds, HUD, and ConfigManager save`(
        @TempDir tempDir: Path,
    ) {
        val cl = compileJavaSources(tempDir, noammStubSources())
        val openedScreens = mutableListOf<Any>()

        val registry = ModAdapterRegistry(
            isModLoaded = { it == "noammaddons" },
            openScreen = { openedScreens.add(it) },
            classLoader = cl,
        )
        val reports = registry.loadAdapters(listOf(NoammAddonsModAdapter()))
        assertEquals(1, reports.size)
        assertEquals(AdapterStatus.LOADED, reports.first().status, "Warnings: ${reports.first().warnings}, Error: ${reports.first().error}")

        val noamm = RaijinApi.getMod("noammaddons")
        assertNotNull(noamm)
        assertTrue(noamm!!.handlesOwnKeybinds)

        val feat = RaijinApi.findFeature("noammaddons", "terminal_solver")
        assertNotNull(feat)
        assertFalse(feat!!.isEnabled())
        feat.toggle()
        assertTrue(feat.isEnabled())

        val settings = feat.settings()
        val toggle = settings.filterIsInstance<UnifiedSetting.Toggle>().first()
        val slider = settings.filterIsInstance<UnifiedSetting.NumberSlider>().first()
        val range = settings.filterIsInstance<UnifiedSetting.RangeSlider>().first()
        val selector = settings.filterIsInstance<UnifiedSetting.Selector>().first()
        val multi = settings.filterIsInstance<UnifiedSetting.MultiCheckbox>().first()
        val color = settings.filterIsInstance<UnifiedSetting.Color>().first()
        val colorCode = settings.filterIsInstance<UnifiedSetting.ColorCode>().first()
        val kb = settings.filterIsInstance<UnifiedSetting.Keybind>().first()
        val text = settings.filterIsInstance<UnifiedSetting.TextInput>().first()
        val button = settings.filterIsInstance<UnifiedSetting.Action>().first()
        val listEd = settings.filterIsInstance<UnifiedSetting.ListEditor>().first()
        val mapEd = settings.filterIsInstance<UnifiedSetting.MapEditor>().first()
        val hud = settings.filterIsInstance<UnifiedSetting.HudControl>().first()

        // Section metadata preserved
        assertEquals("Solver", toggle.section)

        // Visibility predicate evaluated dynamically
        assertFalse(slider.isVisible())
        toggle.set(true)
        assertTrue(slider.isVisible())

        slider.set(150.0)
        assertEquals(150.0, slider.get(), 1e-4)

        range.setRange(20.0, 80.0)
        assertEquals(20.0, range.getStart(), 1e-4)
        assertEquals(80.0, range.getEnd(), 1e-4)

        selector.setIndex(2)
        assertEquals("Custom", selector.currentOption())

        multi.setChecked("Melody", true)
        assertTrue(multi.isChecked("Melody"))

        color.setArgb(0xAA112233.toInt())
        assertEquals(0xAA112233.toInt(), color.getArgb())

        colorCode.setCodeChar('c')
        assertEquals('c', colorCode.getCodeChar())

        // Mouse keybind M5 (-105) -> NoammAddons isMouse=true, value=5
        kb.setKeybind(UnifiedKeybindValue.mouse(5))
        assertEquals(-105, kb.getKeybind().encodedCode)
        assertTrue(kb.getKeybind().isMouse)

        text.set("Fast Mode")
        assertEquals("Fast Mode", text.get())

        listEd.setItems(listOf("P1", "P2"))
        assertEquals(listOf("P1", "P2"), listEd.getItems())

        mapEd.setEntry("slot1", "click")
        assertTrue(mapEd.getEntries().any { it.first == "slot1" && it.second == "click" })

        button.invoke()
        val cmCls = Class.forName("com.github.noamm9.config.ConfigManager", true, cl)
        assertEquals(1, cmCls.getField("buttonClicks").getInt(null))

        hud.openHudEditor!!.invoke()
        assertEquals(1, openedScreens.size)

        noamm.onSave()
        assertEquals(1, cmCls.getField("saveCount").getInt(null))
    }

    private fun compileJavaSources(tempDir: Path, files: Map<String, String>): ClassLoader {
        val srcRoot = tempDir.resolve("src")
        val outRoot = tempDir.resolve("classes")
        Files.createDirectories(outRoot)
        val javaPaths = mutableListOf<Path>()
        for ((rel, code) in files) {
            val p = srcRoot.resolve(rel)
            Files.createDirectories(p.parent)
            Files.writeString(p, code)
            javaPaths.add(p)
        }
        val compiler = ToolProvider.getSystemJavaCompiler()
        assertNotNull(compiler, "JDK JavaCompiler required for adapter integration tests")
        val diagnostics = javax.tools.DiagnosticCollector<javax.tools.JavaFileObject>()
        val fm = compiler.getStandardFileManager(diagnostics, null, null)
        val units = fm.getJavaFileObjectsFromPaths(javaPaths)
        val cp = System.getProperty("java.class.path")
        val ok = compiler.getTask(null, fm, diagnostics, listOf("-d", outRoot.toString(), "-cp", cp), null, units).call()
        fm.close()
        val errors = diagnostics.diagnostics.joinToString("\n") { it.toString() }
        assertTrue(ok, "Failed to compile runtime stub classes:\n$errors")
        return URLClassLoader(arrayOf(outRoot.toUri().toURL()), this::class.java.classLoader)
    }

    private fun odinStubSources(): Map<String, String> = mapOf(
        "com/odtheking/odin/utils/Color.java" to """
            package com.odtheking.odin.utils;
            public final class Color {
                public final int rgba;
                public Color(int rgba) { this.rgba = rgba; }
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/settings/Setting.java" to """
            package com.odtheking.odin.clickgui.settings;
            public abstract class Setting<T> {
                private final String name;
                private String description;
                public Setting(String name, String description) { this.name = name; this.description = description; }
                public final String getName() { return name; }
                public final String getDescription() { return description; }
                public abstract T getDefault();
                public abstract T getValue();
                public abstract void setValue(T v);
                public final void reset() { setValue(getDefault()); }
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/settings/RenderableSetting.java" to """
            package com.odtheking.odin.clickgui.settings;
            import kotlin.jvm.functions.Function0;
            public abstract class RenderableSetting<T> extends Setting<T> {
                private boolean hidden = false;
                private Function0<Boolean> visibilityDependency;
                public RenderableSetting(String name, String desc) { super(name, desc); }
                public void setVisibilityDependency(Function0<Boolean> dep) { this.visibilityDependency = dep; }
                public final boolean isVisible() { return !hidden && (visibilityDependency == null || Boolean.TRUE.equals(visibilityDependency.invoke())); }
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/settings/impl/BooleanSetting.java" to """
            package com.odtheking.odin.clickgui.settings.impl;
            import com.odtheking.odin.clickgui.settings.RenderableSetting;
            public final class BooleanSetting extends RenderableSetting<Boolean> {
                private final boolean def;
                private boolean value;
                public BooleanSetting(String name, boolean def, String desc) { super(name, desc); this.def = def; this.value = def; }
                @Override public Boolean getDefault() { return def; }
                @Override public Boolean getValue() { return value; }
                @Override public void setValue(Boolean v) { this.value = v; }
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/settings/impl/DropdownSetting.java" to """
            package com.odtheking.odin.clickgui.settings.impl;
            import com.odtheking.odin.clickgui.settings.RenderableSetting;
            public final class DropdownSetting extends RenderableSetting<Boolean> {
                private final boolean def;
                private boolean value;
                public DropdownSetting(String name, boolean def, String desc) { super(name, desc); this.def = def; this.value = def; }
                @Override public Boolean getDefault() { return def; }
                @Override public Boolean getValue() { return value; }
                @Override public void setValue(Boolean v) { this.value = v; }
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/settings/impl/NumberSetting.java" to """
            package com.odtheking.odin.clickgui.settings.impl;
            import com.odtheking.odin.clickgui.settings.RenderableSetting;
            public final class NumberSetting<E extends Number> extends RenderableSetting<E> {
                private final E def;
                private final String unit;
                private final double step;
                private final double minimum;
                private final double maximum;
                private E current;
                public NumberSetting(String name, E def, double min, double max, double step, String unit) {
                    super(name, "Scale"); this.def = def; this.current = def; this.minimum = min; this.maximum = max; this.step = step; this.unit = unit;
                }
                @Override public E getDefault() { return def; }
                @Override public E getValue() { return current; }
                @Override public void setValue(E v) { this.current = v; }
                public final String getDisplay() { return current + unit; }
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/settings/impl/SelectorSetting.java" to """
            package com.odtheking.odin.clickgui.settings.impl;
            import com.odtheking.odin.clickgui.settings.RenderableSetting;
            import java.util.List;
            public final class SelectorSetting<E extends Enum<E>> extends RenderableSetting<E> {
                private final E def;
                private final List<E> options;
                private E value;
                public SelectorSetting(String name, E def, List<E> opts) { super(name, "Style"); this.def = def; this.value = def; this.options = opts; }
                public final List<E> getOptions() { return options; }
                @Override public E getDefault() { return def; }
                @Override public E getValue() { return value; }
                @Override public void setValue(E v) { this.value = v; }
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/settings/impl/ColorSetting.java" to """
            package com.odtheking.odin.clickgui.settings.impl;
            import com.odtheking.odin.clickgui.settings.RenderableSetting;
            import com.odtheking.odin.utils.Color;
            public final class ColorSetting extends RenderableSetting<Color> {
                private final Color def;
                private final boolean allowAlpha;
                private Color value;
                public ColorSetting(String name, Color def, boolean allowAlpha) { super(name, "Color"); this.def = def; this.value = def; this.allowAlpha = allowAlpha; }
                @Override public Color getDefault() { return def; }
                @Override public Color getValue() { return value; }
                @Override public void setValue(Color v) { this.value = v; }
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/settings/impl/StringSetting.java" to """
            package com.odtheking.odin.clickgui.settings.impl;
            import com.odtheking.odin.clickgui.settings.RenderableSetting;
            public final class StringSetting extends RenderableSetting<String> {
                private final String def;
                private final int length;
                private final String placeholder;
                private String text;
                public StringSetting(String name, String def, int length, String placeholder) { super(name, "Text"); this.def = def; this.text = def; this.length = length; this.placeholder = placeholder; }
                public final int getLength() { return length; }
                @Override public String getDefault() { return def; }
                @Override public String getValue() { return text; }
                @Override public void setValue(String v) { this.text = v; }
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/settings/impl/KeybindSetting.java" to """
            package com.odtheking.odin.clickgui.settings.impl;
            import com.mojang.blaze3d.platform.InputConstants;
            import com.odtheking.odin.clickgui.settings.RenderableSetting;
            public final class KeybindSetting extends RenderableSetting<InputConstants.Key> {
                private final InputConstants.Key def;
                private InputConstants.Key value;
                public KeybindSetting(String name, InputConstants.Key def) { super(name, "Bind"); this.def = def; this.value = def; }
                @Override public InputConstants.Key getDefault() { return def; }
                @Override public InputConstants.Key getValue() { return value; }
                @Override public void setValue(InputConstants.Key v) { this.value = v; }
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/settings/impl/ActionSetting.java" to """
            package com.odtheking.odin.clickgui.settings.impl;
            import com.odtheking.odin.clickgui.settings.RenderableSetting;
            import kotlin.Unit;
            import kotlin.jvm.functions.Function0;
            public final class ActionSetting extends RenderableSetting<Function0<Unit>> {
                private final Function0<Unit> action;
                public ActionSetting(String name, Function0<Unit> action) { super(name, "Action"); this.action = action; }
                public final Function0<Unit> getAction() { return action; }
                @Override public Function0<Unit> getDefault() { return action; }
                @Override public Function0<Unit> getValue() { return action; }
                @Override public void setValue(Function0<Unit> v) {}
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/settings/impl/HudElement.java" to """
            package com.odtheking.odin.clickgui.settings.impl;
            public class HudElement {
                private boolean enabled = true;
                private float scale = 1.0f;
                private int x = 10, y = 20;
                public final boolean getEnabled() { return enabled; }
                public final void setEnabled(boolean e) { this.enabled = e; }
                public final int getX() { return x; }
                public final int getY() { return y; }
                public final float getScale() { return scale; }
                public final void reset() { x = 10; y = 20; scale = 1.0f; }
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/settings/impl/HUDSetting.java" to """
            package com.odtheking.odin.clickgui.settings.impl;
            import com.odtheking.odin.clickgui.settings.RenderableSetting;
            public final class HUDSetting extends RenderableSetting<HudElement> {
                private final boolean toggleable;
                private final HudElement el;
                public HUDSetting(String name, HudElement el, boolean toggleable) { super(name, "HUD"); this.el = el; this.toggleable = toggleable; }
                @Override public HudElement getDefault() { return el; }
                @Override public HudElement getValue() { return el; }
                @Override public void setValue(HudElement v) {}
            }
        """.trimIndent(),
        "com/odtheking/odin/clickgui/HudManager.java" to """
            package com.odtheking.odin.clickgui;
            public final class HudManager {
                public static final HudManager INSTANCE = new HudManager();
            }
        """.trimIndent(),
        "com/odtheking/odin/config/ModuleConfig.java" to """
            package com.odtheking.odin.config;
            import com.odtheking.odin.features.ModuleManager;
            public final class ModuleConfig {
                public final void save() { ModuleManager.saveCount++; }
            }
        """.trimIndent(),
        "com/odtheking/odin/features/Category.java" to """
            package com.odtheking.odin.features;
            public final class Category {
                public static final Category DUNGEON = new Category("Dungeon");
                private final String name;
                public Category(String name) { this.name = name; }
                public final String getName() { return name; }
            }
        """.trimIndent(),
        "com/odtheking/odin/features/Module.java" to """
            package com.odtheking.odin.features;
            import com.odtheking.odin.clickgui.settings.Setting;
            import com.odtheking.odin.config.ModuleConfig;
            import java.util.LinkedHashMap;
            public abstract class Module {
                private final String name;
                private final String description;
                private final Category category;
                private boolean enabled;
                private final ModuleConfig config;
                private final LinkedHashMap<String, Setting<?>> settings = new LinkedHashMap<>();
                public Module(String name, String description, Category category, ModuleConfig config) {
                    this.name = name; this.description = description; this.category = category; this.config = config;
                }
                public final String getName() { return name; }
                public final String getDescription() { return description; }
                public final Category getCategory() { return category; }
                public final boolean getEnabled() { return enabled; }
                public final boolean getAlwaysActive() { return false; }
                public final boolean isDevModule() { return false; }
                public final void toggle() { enabled = !enabled; }
                public final LinkedHashMap<String, Setting<?>> getSettings() { return settings; }
                public final ModuleConfig getConfig() { return config; }
            }
        """.trimIndent(),
        "com/odtheking/odin/features/ModuleManager.java" to """
            package com.odtheking.odin.features;
            import com.mojang.blaze3d.platform.InputConstants;
            import com.odtheking.odin.clickgui.settings.impl.*;
            import com.odtheking.odin.config.ModuleConfig;
            import com.odtheking.odin.utils.Color;
            import kotlin.Unit;
            import java.util.*;
            public final class ModuleManager {
                public enum MapStyle { LEGACY, MODERN }
                public static int saveCount = 0;
                public static int actionInvocations = 0;
                public static final ModuleManager INSTANCE = new ModuleManager();
                private final HashMap<String, Module> modules = new HashMap<>();
                private final HashMap<Category, ArrayList<Module>> modulesByCategory = new HashMap<>();
                private final HashSet<ModuleConfig> configs = new HashSet<>();
                private ModuleManager() {
                    ModuleConfig cfg = new ModuleConfig();
                    configs.add(cfg);
                    Module map = new Module("Dungeon Map", "Live dungeon room map", Category.DUNGEON, cfg) {};
                    DropdownSetting group = new DropdownSetting("Advanced", false, "Toggle advanced");
                    BooleanSetting heads = new BooleanSetting("Player Heads", false, "Show heads");
                    heads.setVisibilityDependency(() -> group.getValue());
                    NumberSetting<Double> scale = new NumberSetting<>("Map Scale", 1.0, 0.5, 3.0, 0.1, "x");
                    SelectorSetting<MapStyle> style = new SelectorSetting<>("Style", MapStyle.LEGACY, Arrays.asList(MapStyle.values()));
                    ColorSetting col = new ColorSetting("Border Color", new Color(0xFF5B9CF6), true);
                    StringSetting txt = new StringSetting("Alert Text", "Clear", 64, "Alert...");
                    KeybindSetting kb = new KeybindSetting("Keybind", InputConstants.UNKNOWN);
                    ActionSetting act = new ActionSetting("Reset Map", () -> { actionInvocations++; return Unit.INSTANCE; });
                    HUDSetting hud = new HUDSetting("Map HUD", new HudElement(), true);
                    map.getSettings().put("Advanced", group);
                    map.getSettings().put("Player Heads", heads);
                    map.getSettings().put("Map Scale", scale);
                    map.getSettings().put("Style", style);
                    map.getSettings().put("Border Color", col);
                    map.getSettings().put("Alert Text", txt);
                    map.getSettings().put("Keybind", kb);
                    map.getSettings().put("Reset Map", act);
                    map.getSettings().put("Map HUD", hud);
                    modules.put(map.getName(), map);
                    modulesByCategory.computeIfAbsent(Category.DUNGEON, k -> new ArrayList<>()).add(map);
                }
                public final HashMap<String, Module> getModules() { return modules; }
                public final HashMap<Category, ArrayList<Module>> getModulesByCategory() { return modulesByCategory; }
                public final HashSet<ModuleConfig> getConfigs() { return configs; }
            }
        """.trimIndent(),
    )

    private fun noammStubSources(): Map<String, String> = mapOf(
        "com/github/noamm9/ui/clickgui/enums/CategoryType.java" to """
            package com.github.noamm9.ui.clickgui.enums;
            public enum CategoryType { GENERAL, DUNGEON, FLOOR7, VISUAL, MISC, DEV }
        """.trimIndent(),
        "com/github/noamm9/ui/hud/HudElement.java" to """
            package com.github.noamm9.ui.hud;
            public class HudElement {
                private final String name;
                public HudElement(String name) { this.name = name; }
                public String getName() { return name; }
                public final void reset() {}
            }
        """.trimIndent(),
        "com/github/noamm9/ui/hud/HudEditorScreen.java" to """
            package com.github.noamm9.ui.hud;
            public final class HudEditorScreen {
                public HudEditorScreen() {}
            }
        """.trimIndent(),
        "com/github/noamm9/config/ConfigHolder.java" to """
            package com.github.noamm9.config;
            import kotlin.jvm.functions.Function0;
            public abstract class ConfigHolder<T> {
                private final String name;
                private final T defaultValue;
                private String jsonName;
                private String description = "";
                private String section;
                private Function0<Boolean> visibility = () -> true;
                private T value;
                public ConfigHolder(String name, T def) { this.name = name; this.jsonName = name; this.defaultValue = def; this.value = def; }
                public final String getName() { return name; }
                public final T getDefaultValue() { return defaultValue; }
                public final String getJsonName() { return jsonName; }
                public final String getDescription() { return description; }
                public final void setDescription(String d) { this.description = d; }
                public final String getSection() { return section; }
                public final void setSection(String s) { this.section = s; }
                public final Function0<Boolean> getVisibility() { return visibility; }
                public final void setVisibility(Function0<Boolean> v) { this.visibility = v; }
                public final T getValue() { return value; }
                public final void setValue(T v) { this.value = v; }
                public void reset() { this.value = this.defaultValue; }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/ToggleSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            public final class ToggleSetting extends ConfigHolder<Boolean> {
                public ToggleSetting(String name, boolean def) { super(name, def); }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/SliderSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            public final class SliderSetting<T extends Number> extends ConfigHolder<T> {
                private final T min, max, step;
                private final String suffix;
                public SliderSetting(String name, T def, T min, T max, T step, String suffix) {
                    super(name, def); this.min = min; this.max = max; this.step = step; this.suffix = suffix;
                }
                public final T getMin() { return min; }
                public final T getMax() { return max; }
                public final T getStep() { return step; }
                public final String getSuffix() { return suffix; }
                @SuppressWarnings("unchecked")
                public final T snapToStep(double d) { return (T) Double.valueOf(d); }
                public final String stringify(T v) { return v.intValue() + suffix; }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/RangeSliderSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            import kotlin.Pair;
            public final class RangeSliderSetting<T extends Number> extends ConfigHolder<Pair<T, T>> {
                private final T min, max;
                private final String suffix;
                private final SliderSetting<T> scale;
                public RangeSliderSetting(String name, Pair<T, T> def, T min, T max, T step, String suffix) {
                    super(name, def); this.min = min; this.max = max; this.suffix = suffix;
                    this.scale = new SliderSetting<>(name, def.getFirst(), min, max, step, suffix);
                }
                public final T getMin() { return min; }
                public final T getMax() { return max; }
                public final String getSuffix() { return suffix; }
                public final T getStart() { return getValue().getFirst(); }
                public final T getEnd() { return getValue().getSecond(); }
                @SuppressWarnings("unchecked")
                public final T snapToStep(double d) { return (T) Double.valueOf(d); }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/DropdownSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            import java.util.List;
            public final class DropdownSetting extends ConfigHolder<Integer> {
                private final List<String> options;
                public DropdownSetting(String name, int def, List<String> opts) { super(name, def); this.options = opts; }
                public final List<String> getOptions() { return options; }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/MultiCheckboxSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            import java.util.Map;
            public final class MultiCheckboxSetting extends ConfigHolder<Map<String, Boolean>> {
                public MultiCheckboxSetting(String name, Map<String, Boolean> def) { super(name, def); }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/ColorSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            import java.awt.Color;
            public final class ColorSetting extends ConfigHolder<Color> {
                private final boolean withAlpha;
                public ColorSetting(String name, Color def, boolean withAlpha) { super(name, def); this.withAlpha = withAlpha; }
                public final boolean getWithAlpha() { return withAlpha; }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/ColorCodeSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            import net.minecraft.ChatFormatting;
            import java.util.*;
            public final class ColorCodeSetting extends ConfigHolder<ChatFormatting> {
                public static final ColorCodeCompanion Companion = new ColorCodeCompanion();
                public static final class ColorCodeCompanion {
                    public final List<ChatFormatting> getCOLORS() {
                        return Arrays.asList(
                            ChatFormatting.BLACK, ChatFormatting.DARK_BLUE, ChatFormatting.DARK_GREEN, ChatFormatting.DARK_AQUA,
                            ChatFormatting.DARK_RED, ChatFormatting.DARK_PURPLE, ChatFormatting.GOLD, ChatFormatting.GRAY,
                            ChatFormatting.DARK_GRAY, ChatFormatting.BLUE, ChatFormatting.GREEN, ChatFormatting.AQUA,
                            ChatFormatting.RED, ChatFormatting.LIGHT_PURPLE, ChatFormatting.YELLOW, ChatFormatting.WHITE
                        );
                    }
                }
                public ColorCodeSetting(String name, ChatFormatting def) { super(name, def); }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/KeybindSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            public final class KeybindSetting extends ConfigHolder<Integer> {
                private int scanCode = 0;
                private boolean isMouse = false;
                public KeybindSetting(String name, int def) { super(name, def); }
                public final int getScanCode() { return scanCode; }
                public final void setScanCode(int s) { this.scanCode = s; }
                public final boolean isMouse() { return isMouse; }
                public final void setMouse(boolean m) { this.isMouse = m; }
                public final String displayName() { return getValue() <= 0 ? "NONE" : (isMouse ? "MOUSE" + getValue() : "KEY" + getValue()); }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/ButtonSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            import kotlin.Unit;
            import kotlin.jvm.functions.Function0;
            public final class ButtonSetting extends ConfigHolder<Unit> {
                private final Function0<Unit> action;
                public ButtonSetting(String name, Function0<Unit> action) { super(name, Unit.INSTANCE); this.action = action; }
                public final void invoke() { action.invoke(); }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/TextInputSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            public final class TextInputSetting extends ConfigHolder<String> {
                public TextInputSetting(String name, String def) { super(name, def); }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/SoundSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            import net.minecraft.sounds.SoundEvent;
            import java.util.*;
            public final class SoundSetting extends ConfigHolder<SoundEvent> {
                public static final SoundCompanion Companion = new SoundCompanion();
                public static final class SoundCompanion {
                    public final List<SoundEvent> getAllSounds() { return Collections.emptyList(); }
                }
                public SoundSetting(String name, SoundEvent def) { super(name, def); }
                public final String prettyName(SoundEvent ev) { return ev == null ? "None" : ev.toString(); }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/ListSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            import java.util.List;
            public final class ListSetting<V> extends ConfigHolder<List<V>> {
                public ListSetting(String name, List<V> def) { super(name, def); }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/MapSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            import java.util.Map;
            public final class MapSetting<K, V> extends ConfigHolder<Map<K, V>> {
                public MapSetting(String name, Map<K, V> def) { super(name, def); }
            }
        """.trimIndent(),
        "com/github/noamm9/config/types/UnitSetting.java" to """
            package com.github.noamm9.config.types;
            import com.github.noamm9.config.ConfigHolder;
            import kotlin.Unit;
            public final class UnitSetting extends ConfigHolder<Unit> {
                public UnitSetting(String name) { super(name, Unit.INSTANCE); }
            }
        """.trimIndent(),
        "com/github/noamm9/config/ConfigManager.java" to """
            package com.github.noamm9.config;
            public final class ConfigManager {
                public static int saveCount = 0;
                public static int buttonClicks = 0;
                public static final ConfigManager INSTANCE = new ConfigManager();
                public final void save() { saveCount++; }
            }
        """.trimIndent(),
        "com/github/noamm9/features/Feature.java" to """
            package com.github.noamm9.features;
            import com.github.noamm9.config.ConfigHolder;
            import com.github.noamm9.ui.clickgui.enums.CategoryType;
            import com.github.noamm9.ui.hud.HudElement;
            import java.util.*;
            public class Feature {
                private final String name;
                private final String jsonName;
                private final String description;
                private final CategoryType category;
                public boolean enabled = false;
                private final Set<ConfigHolder<?>> configSettings = new LinkedHashSet<>();
                private final Set<HudElement> hudElements = new LinkedHashSet<>();
                public Feature(String name, String jsonName, String description, CategoryType category) {
                    this.name = name; this.jsonName = jsonName; this.description = description; this.category = category;
                }
                public final String getName() { return name; }
                public final String getJsonName() { return jsonName; }
                public final String getDescription() { return description; }
                public CategoryType getCategory() { return category; }
                public void toggle() { enabled = !enabled; }
                public Set<ConfigHolder<?>> getConfigSettings() { return configSettings; }
                public Set<HudElement> getHudElements() { return hudElements; }
            }
        """.trimIndent(),
        "com/github/noamm9/features/FeatureManager.java" to """
            package com.github.noamm9.features;
            import com.github.noamm9.config.ConfigManager;
            import com.github.noamm9.config.types.*;
            import com.github.noamm9.ui.clickgui.enums.CategoryType;
            import com.github.noamm9.ui.hud.HudElement;
            import kotlin.Pair;
            import kotlin.Unit;
            import net.minecraft.ChatFormatting;
            import java.awt.Color;
            import java.util.*;
            public final class FeatureManager {
                public static final FeatureManager INSTANCE = new FeatureManager();
                private final Set<Feature> features = new LinkedHashSet<>();
                private FeatureManager() {
                    Feature f = new Feature("Terminal Solver", "terminal_solver", "F7 terminal overlay", CategoryType.FLOOR7);
                    ToggleSetting tog = new ToggleSetting("Auto Click", false);
                    tog.setSection("Solver");
                    SliderSetting<Double> delay = new SliderSetting<>("Click Delay", 100.0, 50.0, 300.0, 10.0, "ms");
                    delay.setSection("Solver");
                    delay.setVisibility(() -> tog.getValue());
                    RangeSliderSetting<Double> jitter = new RangeSliderSetting<>("Delay Range", new Pair<>(10.0, 40.0), 0.0, 100.0, 5.0, "ms");
                    DropdownSetting mode = new DropdownSetting("Mode", 0, Arrays.asList("Legit", "Fast", "Custom"));
                    Map<String, Boolean> mMap = new LinkedHashMap<>();
                    mMap.put("Panes", true);
                    mMap.put("Melody", false);
                    MultiCheckboxSetting terms = new MultiCheckboxSetting("Terminals", mMap);
                    ColorSetting col = new ColorSetting("Highlight", new Color(0xFF38BDF8, true), true);
                    ColorCodeSetting cc = new ColorCodeSetting("Prefix Color", ChatFormatting.AQUA);
                    KeybindSetting kb = new KeybindSetting("Keybind", -1);
                    TextInputSetting txt = new TextInputSetting("Label", "Normal");
                    ButtonSetting btn = new ButtonSetting("Test Click", () -> { ConfigManager.buttonClicks++; return Unit.INSTANCE; });
                    ListSetting<String> lst = new ListSetting<>("Phases", new ArrayList<>(Arrays.asList("P1")));
                    MapSetting<String, String> mp = new MapSetting<>("Macros", new LinkedHashMap<>());
                    f.getConfigSettings().addAll(Arrays.asList(tog, delay, jitter, mode, terms, col, cc, kb, txt, btn, lst, mp));
                    f.getHudElements().add(new HudElement("Terminal HUD"));
                    features.add(f);
                }
                public final Set<Feature> getFeatures() { return features; }
            }
        """.trimIndent(),
    )
}
