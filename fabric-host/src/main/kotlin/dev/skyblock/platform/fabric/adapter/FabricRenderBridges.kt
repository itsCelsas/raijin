package dev.skyblock.platform.fabric.adapter

import dev.skyblock.platform.fabric.ui.GuiGraphicsUiCanvas
import dev.skyblock.platform.fabric.ui.UiDrawPrimitives
import dev.skyblock.platform.fabric.ui.UiFontFamily
import dev.skyblock.platform.fabric.ui.UiIcon
import dev.skyblock.platform.runtime.HudStyledRenderContext
import dev.skyblock.platform.runtime.ResolvedHudSurfaceMode
import dev.skyblock.platform.sdk.BlockPos3i
import dev.skyblock.platform.sdk.GpuResourceHandle
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.ShaderKind
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.UiThemeTokens
import dev.skyblock.platform.sdk.Vec3d
import dev.skyblock.platform.sdk.Vertex3D
import dev.skyblock.platform.sdk.WorldRenderContext3D
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.client.gui.components.PlayerFaceExtractor
import net.minecraft.client.renderer.SubmitNodeCollector
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives
import net.minecraft.client.renderer.state.level.CameraRenderState
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.gizmos.TextGizmo
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemStack
import net.minecraft.world.phys.Vec3
import org.joml.Quaternionf
import org.joml.Vector3f
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Pure policy deciding which HUD draw calls represent widget card backgrounds or card borders
 * so Raijin's native Invisible / Border-Only HUD surface modes work seamlessly across all
 * built-in and sandboxed third-party modules without suppressing map tiles or progress bars.
 */
object HudSurfaceDrawPolicy {
    fun isNeutralDarkCardColor(argb: Int): Boolean {
        val alpha = (argb ushr 24) and 0xFF
        if (alpha == 0) return false
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        return maxC <= 64 && (maxC - minC) <= 36
    }

    fun isWidgetBackgroundFill(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        argb: Int,
        theme: UiThemeTokens,
        widgetBaseWidth: Int,
        widgetBaseHeight: Int,
    ): Boolean {
        if (argb == theme.hudSurfaceTint ||
            argb == theme.panelBackground ||
            argb == theme.headerBackground ||
            argb == theme.expandedBodyBackground
        ) {
            return true
        }
        if (widgetBaseWidth > 0 && widgetBaseHeight > 0 &&
            x <= 2 && y <= 2 &&
            width >= (widgetBaseWidth * 0.85).toInt() &&
            height >= (widgetBaseHeight * 0.85).toInt() &&
            isNeutralDarkCardColor(argb)
        ) {
            return true
        }
        return false
    }

    fun isWidgetBorderOutline(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        argb: Int,
        theme: UiThemeTokens,
        widgetBaseWidth: Int,
        widgetBaseHeight: Int,
    ): Boolean {
        if (argb == theme.panelBorder) return true
        if (widgetBaseWidth > 0 && widgetBaseHeight > 0 &&
            x <= 2 && y <= 2 &&
            width >= (widgetBaseWidth * 0.85).toInt() &&
            height >= (widgetBaseHeight * 0.85).toInt()
        ) {
            return true
        }
        return false
    }
}

/**
 * 2D HUD render bridge translating SDK draw calls onto Minecraft 26.3's [GuiGraphicsExtractor].
 */
class FabricHudRenderContext2D(
    private var graphics: GuiGraphicsExtractor,
    private var font: Font,
    override var theme: UiThemeTokens,
) : HudRenderContext2D, HudStyledRenderContext {

    private var reusableCanvas: GuiGraphicsUiCanvas? = null
    private var cachedGuiScale: Int = GuiGraphicsUiCanvas.resolveGuiScale()
    private val formatScratch: StringBuilder = StringBuilder(64)

    private var inWidgetScope: Boolean = false
    private var scopedUseRaijinFont: Boolean = true
    private var scopedSurfaceMode: ResolvedHudSurfaceMode = ResolvedHudSurfaceMode.CARD
    private var scopedBaseWidth: Int = 0
    private var scopedBaseHeight: Int = 0
    private var widgetDrewAnything: Boolean = false
    private var widgetDrewOuterBorder: Boolean = false
    private var hasSuppressedCardRect: Boolean = false
    private var suppressedCardX: Int = 0
    private var suppressedCardY: Int = 0
    private var suppressedCardW: Int = 0
    private var suppressedCardH: Int = 0
    private var suppressedCardRadius: Int = 6

    internal val effectiveUseRaijinHudFont: Boolean
        get() = if (inWidgetScope) scopedUseRaijinFont else useRaijinHudFont

    internal val effectiveSurfaceMode: ResolvedHudSurfaceMode
        get() = if (inWidgetScope) scopedSurfaceMode else ResolvedHudSurfaceMode.CARD

    override fun beginHudWidgetStyle(
        anchorKey: String,
        displayName: String,
        baseWidth: Int,
        baseHeight: Int,
        useInterFont: Boolean,
        surfaceMode: ResolvedHudSurfaceMode,
    ) {
        inWidgetScope = true
        scopedUseRaijinFont = useInterFont
        scopedSurfaceMode = surfaceMode
        scopedBaseWidth = baseWidth
        scopedBaseHeight = baseHeight
        widgetDrewAnything = false
        widgetDrewOuterBorder = false
        hasSuppressedCardRect = false
        suppressedCardX = 0
        suppressedCardY = 0
        suppressedCardW = 0
        suppressedCardH = 0
        suppressedCardRadius = 6
    }

    override fun endHudWidgetStyle() {
        if (inWidgetScope &&
            scopedSurfaceMode == ResolvedHudSurfaceMode.BORDER &&
            widgetDrewAnything &&
            !widgetDrewOuterBorder
        ) {
            val bx = if (hasSuppressedCardRect) suppressedCardX else 0
            val by = if (hasSuppressedCardRect) suppressedCardY else 0
            val bw = if (hasSuppressedCardRect) suppressedCardW else scopedBaseWidth
            val bh = if (hasSuppressedCardRect) suppressedCardH else scopedBaseHeight
            val br = if (hasSuppressedCardRect) suppressedCardRadius.coerceAtLeast(4) else 6
            if (bw > 0 && bh > 0) {
                val borderColor = UiDrawPrimitives.multiplyAlpha(theme.hudAccentOrNeutral, 0.82)
                UiDrawPrimitives.strokeRoundedRect(
                    uiCanvas,
                    bx.toFloat(),
                    by.toFloat(),
                    bw.toFloat(),
                    bh.toFloat(),
                    br.toFloat(),
                    borderColor,
                    1f,
                )
            }
        }
        inWidgetScope = false
        scopedSurfaceMode = ResolvedHudSurfaceMode.CARD
        scopedBaseWidth = 0
        scopedBaseHeight = 0
        widgetDrewAnything = false
        widgetDrewOuterBorder = false
        hasSuppressedCardRect = false
    }

    private fun recordSuppressedCardRect(x: Int, y: Int, width: Int, height: Int, radius: Int) {
        val area = width.toLong() * height.toLong()
        val prevArea = suppressedCardW.toLong() * suppressedCardH.toLong()
        if (!hasSuppressedCardRect || area >= prevArea) {
            hasSuppressedCardRect = true
            suppressedCardX = x
            suppressedCardY = y
            suppressedCardW = width
            suppressedCardH = height
            suppressedCardRadius = radius.coerceAtLeast(0)
        }
    }

    internal fun noteWidgetCardBounds(x: Int, y: Int, width: Int, height: Int, radius: Int) {
        if (width <= 0 || height <= 0) return
        widgetDrewAnything = true
        recordSuppressedCardRect(x, y, width, height, radius)
    }

    fun rebind(newGraphics: GuiGraphicsExtractor, newFont: Font, newTheme: UiThemeTokens): FabricHudRenderContext2D {
        graphics = newGraphics
        font = newFont
        theme = newTheme
        val scale = GuiGraphicsUiCanvas.resolveGuiScale()
        cachedGuiScale = scale
        reusableCanvas?.rebind(newGraphics, newFont, scale)
        return this
    }

    internal val uiCanvas: GuiGraphicsUiCanvas
        get() {
            val existing = reusableCanvas
            return existing ?: GuiGraphicsUiCanvas(graphics, font, cachedGuiScale).also { reusableCanvas = it }
        }

    internal fun drawGlassHudCard(x: Int, y: Int, width: Int, height: Int, radius: Int, bgArgb: Int, borderArgb: Int) {
        widgetDrewAnything = true
        if (inWidgetScope && scopedSurfaceMode != ResolvedHudSurfaceMode.CARD) {
            recordSuppressedCardRect(x, y, width, height, radius)
            return
        }
        val c = uiCanvas
        UiDrawPrimitives.drawSoftShadow(c, x.toFloat(), y.toFloat(), width.toFloat(), height.toFloat(), radius.toFloat(), offsetY = 2f, spread = 4f, maxAlpha = 0x46)
        UiDrawPrimitives.drawGlassSurface(c, x.toFloat(), y.toFloat(), width.toFloat(), height.toFloat(), radius.toFloat(), bgArgb, borderArgb, sheenAlpha = 0x0E, rimAlpha = 0x22)
    }

    internal fun drawMinimalHudCard(x: Int, y: Int, width: Int, height: Int, radius: Int, borderArgb: Int = 0x3894A3B8) {
        widgetDrewAnything = true
        if (inWidgetScope && scopedSurfaceMode != ResolvedHudSurfaceMode.CARD) {
            recordSuppressedCardRect(x, y, width, height, radius)
            return
        }
        val c = uiCanvas
        UiDrawPrimitives.fillRoundedRect(c, x.toFloat(), y.toFloat(), width.toFloat(), height.toFloat(), radius.toFloat(), 0x7A0A0F18)
        UiDrawPrimitives.strokeRoundedRect(c, x.toFloat(), y.toFloat(), width.toFloat(), height.toFloat(), radius.toFloat(), borderArgb, 1f)
    }

    internal fun drawRoundedOutline(x: Int, y: Int, width: Int, height: Int, radius: Int, argb: Int) {
        widgetDrewAnything = true
        if (inWidgetScope && scopedSurfaceMode == ResolvedHudSurfaceMode.BORDER) {
            widgetDrewOuterBorder = true
        }
        UiDrawPrimitives.strokeRoundedRect(uiCanvas, x.toFloat(), y.toFloat(), width.toFloat(), height.toFloat(), radius.toFloat(), argb, 1f)
    }

    internal fun drawMonoText(text: String, x: Int, y: Int, argb: Int, scale: Float = 0.85f) {
        widgetDrewAnything = true
        val shadow = inWidgetScope && scopedSurfaceMode != ResolvedHudSurfaceMode.CARD
        if (effectiveUseRaijinHudFont) {
            uiCanvas.drawFontText(text, x.toFloat(), y.toFloat(), argb, scale, shadow = shadow, family = UiFontFamily.MONO)
        } else {
            graphics.text(font, text, x, y, argb, shadow)
        }
    }

    internal fun measureMonoText(text: String, scale: Float = 0.85f): Int =
        if (effectiveUseRaijinHudFont) {
            uiCanvas.measureFontText(text, scale, UiFontFamily.MONO)
        } else {
            font.width(text)
        }

    internal fun drawHudIcon(icon: UiIcon, x: Float, y: Float, size: Float, argb: Int) {
        widgetDrewAnything = true
        UiDrawPrimitives.drawIcon(uiCanvas, icon, x, y, size, argb)
    }

    override val viewportWidth: Int get() = graphics.guiWidth()
    override val viewportHeight: Int get() = graphics.guiHeight()

    override fun fillRect(x: Int, y: Int, width: Int, height: Int, argb: Int) {
        if (width <= 0 || height <= 0) return
        widgetDrewAnything = true
        if (inWidgetScope && scopedSurfaceMode != ResolvedHudSurfaceMode.CARD &&
            HudSurfaceDrawPolicy.isWidgetBackgroundFill(x, y, width, height, argb, theme, scopedBaseWidth, scopedBaseHeight)
        ) {
            recordSuppressedCardRect(x, y, width, height, 4)
            return
        }
        graphics.fill(x, y, x + width, y + height, argb)
    }

    override fun fillRoundedRect(x: Int, y: Int, width: Int, height: Int, radius: Int, argb: Int) {
        if (width <= 0 || height <= 0) return
        widgetDrewAnything = true
        if (inWidgetScope && scopedSurfaceMode != ResolvedHudSurfaceMode.CARD &&
            HudSurfaceDrawPolicy.isWidgetBackgroundFill(x, y, width, height, argb, theme, scopedBaseWidth, scopedBaseHeight)
        ) {
            recordSuppressedCardRect(x, y, width, height, radius.coerceAtLeast(4))
            return
        }
        if (radius <= 0) {
            graphics.fill(x, y, x + width, y + height, argb)
            return
        }
        // Automatically elevate standard module HUD cards using theme.hudSurfaceTint into 2040 frosted glass
        if (argb == theme.hudSurfaceTint && radius >= 4 && width >= 32 && height >= 16) {
            drawGlassHudCard(x, y, width, height, radius.coerceAtLeast(6), 0xDF0C111C.toInt(), 0x4F5B6B85)
            return
        }
        UiDrawPrimitives.fillRoundedRect(
            canvas = uiCanvas,
            x = x.toFloat(),
            y = y.toFloat(),
            w = width.toFloat(),
            h = height.toFloat(),
            radius = radius.toFloat(),
            argb = argb,
        )
    }

    override fun fillGradientRect(x: Int, y: Int, width: Int, height: Int, topArgb: Int, bottomArgb: Int) {
        if (width <= 0 || height <= 0) return
        widgetDrewAnything = true
        graphics.fillGradient(x, y, x + width, y + height, topArgb, bottomArgb)
    }

    override fun drawHorizontalGradientRect(x: Int, y: Int, width: Int, height: Int, leftArgb: Int, rightArgb: Int) {
        if (width <= 0 || height <= 0) return
        widgetDrewAnything = true
        graphics.pose().pushMatrix()
        graphics.pose().translate(x.toFloat(), (y + height).toFloat())
        graphics.pose().rotate((-Math.PI / 2.0).toFloat())
        graphics.fillGradient(0, 0, height, width, leftArgb, rightArgb)
        graphics.pose().popMatrix()
    }

    override fun drawOutlineRect(x: Int, y: Int, width: Int, height: Int, argb: Int, thickness: Int) {
        if (width <= 0 || height <= 0) return
        widgetDrewAnything = true
        if (inWidgetScope &&
            HudSurfaceDrawPolicy.isWidgetBorderOutline(x, y, width, height, argb, theme, scopedBaseWidth, scopedBaseHeight)
        ) {
            if (scopedSurfaceMode == ResolvedHudSurfaceMode.INVISIBLE) {
                return
            }
            if (scopedSurfaceMode == ResolvedHudSurfaceMode.BORDER) {
                widgetDrewOuterBorder = true
            }
        }
        val t = thickness.coerceAtLeast(1)
        graphics.fill(x, y, x + width, y + t, argb)
        graphics.fill(x, y + height - t, x + width, y + height, argb)
        graphics.fill(x, y + t, x + t, y + height - t, argb)
        graphics.fill(x + width - t, y + t, x + width, y + height - t, argb)
    }

    override fun drawCircle(centerX: Float, centerY: Float, radius: Float, argb: Int) {
        if (radius <= 0f) return
        widgetDrewAnything = true
        UiDrawPrimitives.fillCircle(uiCanvas, centerX, centerY, radius, argb)
    }

    override fun drawLine(x1: Float, y1: Float, x2: Float, y2: Float, argb: Int, thickness: Float) {
        val dx = x2 - x1
        val dy = y2 - y1
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (dist <= 0.001f) return
        widgetDrewAnything = true
        val angle = atan2(dy.toDouble(), dx.toDouble()).toFloat()
        graphics.pose().pushMatrix()
        graphics.pose().translate(x1, y1)
        graphics.pose().rotate(angle)
        graphics.pose().translate(0f, -thickness / 2f)
        graphics.pose().scale(dist, thickness)
        graphics.fill(0, 0, 1, 1, argb)
        graphics.pose().popMatrix()
    }

    override fun drawAnnularSegment(
        centerX: Float,
        centerY: Float,
        innerRadius: Float,
        outerRadius: Float,
        startAngleRad: Double,
        endAngleRad: Double,
        argb: Int,
    ) {
        widgetDrewAnything = true
        val arcSpan = kotlin.math.abs(endAngleRad - startAngleRad)
        val steps = ((arcSpan * outerRadius / 3.0).toInt()).coerceIn(16, 48)
        val midR = (innerRadius + outerRadius) / 2f
        val thick = (outerRadius - innerRadius).coerceAtLeast(1f)
        val step = (endAngleRad - startAngleRad) / steps
        for (i in 0 until steps) {
            val a1 = startAngleRad + i * step
            val a2 = a1 + step
            drawLine(
                centerX + cos(a1).toFloat() * midR,
                centerY + sin(a1).toFloat() * midR,
                centerX + cos(a2).toFloat() * midR,
                centerY + sin(a2).toFloat() * midR,
                argb,
                thick,
            )
        }
    }

    override fun drawText(text: String, x: Int, y: Int, argb: Int, shadow: Boolean) {
        widgetDrewAnything = true
        val effectiveShadow = shadow || (inWidgetScope && scopedSurfaceMode != ResolvedHudSurfaceMode.CARD)
        if (effectiveUseRaijinHudFont) {
            if (!text.contains('§')) {
                uiCanvas.drawFontText(text, x.toFloat(), y.toFloat(), argb, scale = 0.88f, shadow = effectiveShadow, family = UiFontFamily.MEDIUM)
            } else {
                drawFormattedRaijinText(text, x.toFloat(), y.toFloat(), argb, scale = 0.88f, shadow = effectiveShadow)
            }
        } else {
            graphics.text(font, text, x, y, argb, effectiveShadow)
        }
    }

    override fun textWidth(text: String): Int =
        if (effectiveUseRaijinHudFont) {
            if (!text.contains('§')) {
                uiCanvas.measureFontText(text, scale = 0.88f, family = UiFontFamily.MEDIUM)
            } else {
                measureFormattedRaijinText(text, scale = 0.88f)
            }
        } else {
            font.width(text)
        }

    private fun drawFormattedRaijinText(text: String, startX: Float, y: Float, defaultArgb: Int, scale: Float, shadow: Boolean) {
        val alphaMask = defaultArgb and 0xFF000000.toInt()
        var currentColor = defaultArgb
        var bold = false
        var cursorX = startX
        val seg = formatScratch
        seg.setLength(0)
        val canvas = uiCanvas

        var i = 0
        val len = text.length
        while (i < len) {
            val ch = text[i]
            if (ch == '§' && i + 1 < len) {
                if (seg.isNotEmpty()) {
                    val part = seg.toString()
                    seg.setLength(0)
                    val fam = if (bold) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM
                    canvas.drawFontText(part, cursorX, y, currentColor, scale = scale, shadow = shadow, family = fam)
                    cursorX += canvas.measureFontText(part, scale = scale, family = fam)
                }
                val code = text[i + 1].lowercaseChar()
                when (code) {
                    'l' -> bold = true
                    'r' -> {
                        bold = false
                        currentColor = defaultArgb
                    }
                    else -> {
                        val rgb = mcFormatColorRgb(code)
                        if (rgb >= 0) {
                            bold = false
                            currentColor = alphaMask or rgb
                        }
                    }
                }
                i += 2
            } else {
                seg.append(ch)
                i++
            }
        }
        if (seg.isNotEmpty()) {
            val part = seg.toString()
            seg.setLength(0)
            val fam = if (bold) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM
            canvas.drawFontText(part, cursorX, y, currentColor, scale = scale, shadow = shadow, family = fam)
        }
    }

    private fun measureFormattedRaijinText(text: String, scale: Float): Int {
        var bold = false
        var total = 0
        val seg = formatScratch
        seg.setLength(0)
        val canvas = uiCanvas

        var i = 0
        val len = text.length
        while (i < len) {
            val ch = text[i]
            if (ch == '§' && i + 1 < len) {
                if (seg.isNotEmpty()) {
                    val fam = if (bold) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM
                    total += canvas.measureFontText(seg.toString(), scale = scale, family = fam)
                    seg.setLength(0)
                }
                val code = text[i + 1].lowercaseChar()
                when (code) {
                    'l' -> bold = true
                    'r' -> bold = false
                    else -> if (mcFormatColorRgb(code) >= 0) bold = false
                }
                i += 2
            } else {
                seg.append(ch)
                i++
            }
        }
        if (seg.isNotEmpty()) {
            val fam = if (bold) UiFontFamily.SEMIBOLD else UiFontFamily.MEDIUM
            total += canvas.measureFontText(seg.toString(), scale = scale, family = fam)
            seg.setLength(0)
        }
        return total
    }

    override fun drawItemIcon(item: SkyblockItem, x: Int, y: Int) {
        val stack = resolveCachedItemStack(item.minecraftId, item.count)
        if (!stack.isEmpty) {
            widgetDrewAnything = true
            graphics.item(stack, x, y)
        }
    }

    override fun drawPlayerHead(playerNameOrUuid: String, x: Int, y: Int, size: Int) {
        if (size <= 0) return
        val texturePath = resolveOnlinePlayerSkinTexture(playerNameOrUuid)
        if (texturePath != null) {
            widgetDrewAnything = true
            PlayerFaceExtractor.extractRenderState(
                graphics,
                texturePath,
                x,
                y,
                size,
                true,
                false,
                -1,
            )
            return
        }
        val radius = (size / 6).coerceIn(1, 3)
        fillRoundedRect(x, y, size, size, radius, 0xFF3A4358.toInt())
    }

    companion object {
        @Volatile
        var useRaijinHudFont: Boolean = true

        private val FORMAT_CODE_REGEX = Regex("§.")

        internal fun parseUuidOrNull(raw: String): UUID? {
            val trimmed = raw.trim()
            if (trimmed.length == 36) {
                return runCatching { UUID.fromString(trimmed) }.getOrNull()
            }
            if (trimmed.length == 32 && trimmed.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                val dashed = buildString(36) {
                    append(trimmed, 0, 8).append('-')
                    append(trimmed, 8, 12).append('-')
                    append(trimmed, 12, 16).append('-')
                    append(trimmed, 16, 20).append('-')
                    append(trimmed, 20, 32)
                }
                return runCatching { UUID.fromString(dashed) }.getOrNull()
            }
            return null
        }

        internal fun <T> findMatchingOnlinePlayer(
            playerNameOrUuid: String,
            entries: Collection<T>,
            nameOf: (T) -> String?,
            uuidOf: (T) -> UUID?,
        ): T? {
            val cleaned = if ('§' in playerNameOrUuid) {
                FORMAT_CODE_REGEX.replace(playerNameOrUuid, "").trim()
            } else {
                playerNameOrUuid.trim()
            }
            if (cleaned.isEmpty()) return null
            val targetUuid = parseUuidOrNull(cleaned)
            if (targetUuid != null) {
                for (entry in entries) {
                    if (uuidOf(entry) == targetUuid) return entry
                }
            }
            for (entry in entries) {
                if (nameOf(entry).equals(cleaned, ignoreCase = true)) return entry
            }
            return null
        }

        private fun resolveOnlinePlayerSkinTexture(playerNameOrUuid: String): Identifier? {
            val mc = runCatching { Minecraft.getInstance() }.getOrNull() ?: return null
            val onlinePlayers = mc.connection?.onlinePlayers ?: return null
            val entry = findMatchingOnlinePlayer(
                playerNameOrUuid = playerNameOrUuid,
                entries = onlinePlayers,
                nameOf = { it.profile.name() },
                uuidOf = { it.profile.id() },
            ) ?: return null
            return runCatching<Identifier?> { entry.skin.body().texturePath() }.getOrNull()
        }

        private fun mcFormatColorRgb(code: Char): Int = when (code) {
            '0' -> 0x1E293B
            '1' -> 0x3B82F6
            '2' -> 0x22C55E
            '3' -> 0x06B6D4
            '4' -> 0xEF4444
            '5' -> 0xA855F7
            '6' -> 0xF59E0B
            '7' -> 0xCBD5E1
            '8' -> 0x94A3B8
            '9' -> 0x60A5FA
            'a' -> 0x4ADE80
            'b' -> 0x38BDF8
            'c' -> 0xF87171
            'd' -> 0xF472B6
            'e' -> 0xFACC15
            'f' -> 0xF8FAFC
            else -> -1
        }

        private const val MAX_ITEM_CACHE = 512
        private val itemCacheLock = Any()
        private val ITEM_LOOKUP_CACHE = object : LinkedHashMap<String, net.minecraft.world.item.Item>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, net.minecraft.world.item.Item>?): Boolean =
                size > MAX_ITEM_CACHE
        }
        private val SINGLE_STACK_CACHE = object : LinkedHashMap<String, ItemStack>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ItemStack>?): Boolean =
                size > MAX_ITEM_CACHE
        }

        @JvmStatic
        fun resolveCachedItemStack(minecraftId: String, rawCount: Int): ItemStack {
            val count = rawCount.coerceIn(1, 99)
            synchronized(itemCacheLock) {
                if (count == 1) {
                    SINGLE_STACK_CACHE[minecraftId]?.let { return it }
                }
                val mcItem = ITEM_LOOKUP_CACHE[minecraftId] ?: run {
                    val id = Identifier.tryParse(minecraftId) ?: return ItemStack.EMPTY
                    val resolved = BuiltInRegistries.ITEM.getValue(id)
                    ITEM_LOOKUP_CACHE[minecraftId] = resolved
                    resolved
                }
                val stack = ItemStack(mcItem, count)
                if (count == 1) {
                    SINGLE_STACK_CACHE[minecraftId] = stack
                }
                return stack
            }
        }
    }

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
    ) {
        val id = Identifier.tryParse(textureId) ?: return
        widgetDrewAnything = true
        graphics.blit(id, x, y, x + width, y + height, u0, u1, v0, v1)
    }

    override fun pushScissor(x: Int, y: Int, width: Int, height: Int) {
        val rw = width.coerceAtLeast(0)
        val rh = height.coerceAtLeast(0)
        graphics.enableScissor(x, y, x + rw, y + rh)
    }

    override fun popScissor() {
        graphics.disableScissor()
    }

    override fun pushMatrix() {
        graphics.pose().pushMatrix()
    }

    override fun popMatrix() {
        graphics.pose().popMatrix()
    }

    override fun translate(dx: Float, dy: Float) {
        graphics.pose().translate(dx, dy)
    }

    override fun scale(sx: Float, sy: Float) {
        graphics.pose().scale(sx, sy)
    }

    override fun rotate(angleRad: Float) {
        graphics.pose().rotate(angleRad)
    }
}

sealed interface WorldDrawCommand {
    data class Box(val min: Vec3d, val max: Vec3d, val argb: Int, val throughWall: Boolean) : WorldDrawCommand
    data class OutlineBox(val min: Vec3d, val max: Vec3d, val argb: Int, val lineWidth: Float, val throughWall: Boolean) : WorldDrawCommand
    data class Line(val start: Vec3d, val end: Vec3d, val argb: Int, val lineWidth: Float, val throughWall: Boolean) : WorldDrawCommand
    data class Circle(val center: Vec3d, val radius: Double, val argb: Int, val thickness: Float, val throughWall: Boolean) : WorldDrawCommand
    data class BillboardedCircle(val center: Vec3d, val radius: Double, val argb: Int, val thickness: Float, val throughWall: Boolean) : WorldDrawCommand
    data class Tracer(val target: Vec3d, val argb: Int, val lineWidth: Float) : WorldDrawCommand
    data class Beacon(val pos: BlockPos3i, val argb: Int, val height: Double, val throughWall: Boolean) : WorldDrawCommand
    data class FloatingText(val pos: Vec3d, val text: String, val argb: Int, val scale: Float, val throughWall: Boolean) : WorldDrawCommand
    data class Mesh(val shader: ShaderKind, val vertices: List<Vertex3D>, val throughWall: Boolean) : WorldDrawCommand
}

/**
 * Version-independent 3D world render bridge queuing batched world primitives and
 * binding GPU resource allocations to host lifecycle cleanup.
 */
class FabricWorldRenderContext3D(
    override val cameraPosition: Vec3d,
    override val partialTicks: Float,
    override val cameraYaw: Float = 0f,
    override val cameraPitch: Float = 0f,
) : WorldRenderContext3D {

    val commands = mutableListOf<WorldDrawCommand>()
    private val seq = AtomicInteger(0)
    private val allocatedResources = CopyOnWriteArrayList<GpuResourceHandle>()

    override fun drawBox(min: Vec3d, max: Vec3d, argb: Int, throughWall: Boolean) {
        commands.add(WorldDrawCommand.Box(min, max, argb, throughWall))
    }

    override fun drawOutlineBox(min: Vec3d, max: Vec3d, argb: Int, lineWidth: Float, throughWall: Boolean) {
        commands.add(WorldDrawCommand.OutlineBox(min, max, argb, lineWidth, throughWall))
    }

    override fun drawLine(start: Vec3d, end: Vec3d, argb: Int, lineWidth: Float, throughWall: Boolean) {
        commands.add(WorldDrawCommand.Line(start, end, argb, lineWidth, throughWall))
    }

    override fun drawCircle(center: Vec3d, radius: Double, argb: Int, thickness: Float, throughWall: Boolean) {
        commands.add(WorldDrawCommand.Circle(center, radius, argb, thickness, throughWall))
    }

    override fun drawBillboardedCircle(
        center: Vec3d,
        radius: Double,
        argb: Int,
        thickness: Float,
        throughWall: Boolean,
    ) {
        commands.add(WorldDrawCommand.BillboardedCircle(center, radius, argb, thickness, throughWall))
    }

    override fun drawTracer(target: Vec3d, argb: Int, lineWidth: Float) {
        commands.add(WorldDrawCommand.Tracer(target, argb, lineWidth))
    }

    override fun drawBeaconBeam(pos: BlockPos3i, argb: Int, height: Double, throughWall: Boolean) {
        commands.add(WorldDrawCommand.Beacon(pos, argb, height, throughWall))
    }

    override fun drawFloatingText(pos: Vec3d, text: String, argb: Int, scale: Float, throughWall: Boolean) {
        commands.add(WorldDrawCommand.FloatingText(pos, text, argb, scale, throughWall))
    }

    override fun drawVertexMesh(shader: ShaderKind, vertices: List<Vertex3D>, throughWall: Boolean) {
        commands.add(WorldDrawCommand.Mesh(shader, vertices, throughWall))
    }

    override fun allocateGpuResource(label: String, estimatedBytes: Long, onRelease: () -> Unit): GpuResourceHandle {
        val disposed = AtomicBoolean(false)
        val handle = object : GpuResourceHandle {
            override val resourceId: String = "gpu-$label-${seq.incrementAndGet()}"
            override val kind: String = "gpu-resource"
            override val estimatedBytes: Long = estimatedBytes
            override val isDisposed: Boolean get() = disposed.get()
            override fun dispose() {
                if (disposed.compareAndSet(false, true)) {
                    allocatedResources.remove(this)
                    onRelease()
                }
            }
        }
        allocatedResources.add(handle)
        return handle
    }

    fun releaseAllGpuResources() {
        allocatedResources.toList().forEach { it.dispose() }
    }

    /**
     * Submits all queued 3D draw commands into Minecraft 26.3's [SubmitNodeCollector]
     * using [DrawableGizmoPrimitives], split between depth-tested and always-on-top groups.
     */
    fun flushTo(collector: SubmitNodeCollector, cameraState: CameraRenderState) {
        if (commands.isEmpty()) return
        val depthTested = DrawableGizmoPrimitives()
        val throughWall = DrawableGizmoPrimitives()

        for (cmd in commands) {
            when (cmd) {
                is WorldDrawCommand.Box -> {
                    val target = if (cmd.throughWall) throughWall else depthTested
                    addFilledBox(target, cmd.min, cmd.max, cmd.argb)
                }
                is WorldDrawCommand.OutlineBox -> {
                    val target = if (cmd.throughWall) throughWall else depthTested
                    addOutlineBox(target, cmd.min, cmd.max, cmd.argb, cmd.lineWidth)
                }
                is WorldDrawCommand.Line -> {
                    val target = if (cmd.throughWall) throughWall else depthTested
                    target.addLine(cmd.start.toMc(), cmd.end.toMc(), cmd.argb, cmd.lineWidth)
                }
                is WorldDrawCommand.Circle -> {
                    val target = if (cmd.throughWall) throughWall else depthTested
                    addHorizontalCircle(target, cmd.center, cmd.radius, cmd.argb, cmd.thickness)
                }
                is WorldDrawCommand.BillboardedCircle -> {
                    val target = if (cmd.throughWall) throughWall else depthTested
                    addBillboardedCircle(target, cmd.center, cmd.radius, cmd.argb, cmd.thickness, cameraState)
                }
                is WorldDrawCommand.Tracer -> {
                    val cam = cameraState.pos
                    val start = computeTracerStart(Vec3d(cam.x, cam.y, cam.z), cameraState.orientation).toMc()
                    throughWall.addLine(start, cmd.target.toMc(), cmd.argb, cmd.lineWidth)
                }
                is WorldDrawCommand.Beacon -> {
                    val target = if (cmd.throughWall) throughWall else depthTested
                    val min = Vec3d(cmd.pos.x + 0.35, cmd.pos.y.toDouble(), cmd.pos.z + 0.35)
                    val max = Vec3d(cmd.pos.x + 0.65, cmd.pos.y + cmd.height, cmd.pos.z + 0.65)
                    addFilledBox(target, min, max, cmd.argb)
                }
                is WorldDrawCommand.FloatingText -> {
                    val target = if (cmd.throughWall) throughWall else depthTested
                    val style = TextGizmo.Style.forColorAndCentered(cmd.argb).withScale(cmd.scale.coerceAtLeast(0.1f))
                    target.addText(cmd.pos.toMc(), cmd.text, style)
                }
                is WorldDrawCommand.Mesh -> {
                    val target = if (cmd.throughWall) throughWall else depthTested
                    val verts = cmd.vertices
                    when (cmd.shader) {
                        ShaderKind.LINES -> {
                            var i = 0
                            while (i + 1 < verts.size) {
                                val a = verts[i]
                                val b = verts[i + 1]
                                target.addLine(Vec3(a.x, a.y, a.z), Vec3(b.x, b.y, b.z), a.argb, 2f)
                                i += 2
                            }
                        }
                        ShaderKind.SOLID_COLOR, ShaderKind.BEACON_BEAM, ShaderKind.TEXT_BILLBOARD -> {
                            var i = 0
                            while (i + 3 < verts.size) {
                                val a = verts[i]
                                val b = verts[i + 1]
                                val c = verts[i + 2]
                                val d = verts[i + 3]
                                target.addQuad(
                                    Vec3(a.x, a.y, a.z),
                                    Vec3(b.x, b.y, b.z),
                                    Vec3(c.x, c.y, c.z),
                                    Vec3(d.x, d.y, d.z),
                                    a.argb,
                                )
                                i += 4
                            }
                        }
                    }
                }
            }
        }

        if (!depthTested.isEmpty) {
            depthTested.submit(collector, cameraState, false)
        }
        if (!throughWall.isEmpty) {
            throughWall.submit(collector, cameraState, true)
        }
    }

    private fun Vec3d.toMc(): Vec3 = Vec3(x, y, z)

    private fun addFilledBox(target: DrawableGizmoPrimitives, min: Vec3d, max: Vec3d, argb: Int) {
        val x0 = min.x; val y0 = min.y; val z0 = min.z
        val x1 = max.x; val y1 = max.y; val z1 = max.z
        val p000 = Vec3(x0, y0, z0); val p100 = Vec3(x1, y0, z0)
        val p110 = Vec3(x1, y1, z0); val p010 = Vec3(x0, y1, z0)
        val p001 = Vec3(x0, y0, z1); val p101 = Vec3(x1, y0, z1)
        val p111 = Vec3(x1, y1, z1); val p011 = Vec3(x0, y1, z1)
        target.addQuad(p000, p010, p110, p100, argb) // -Z
        target.addQuad(p101, p111, p011, p001, argb) // +Z
        target.addQuad(p001, p011, p010, p000, argb) // -X
        target.addQuad(p100, p110, p111, p101, argb) // +X
        target.addQuad(p001, p000, p100, p101, argb) // -Y
        target.addQuad(p010, p011, p111, p110, argb) // +Y
    }

    private fun addOutlineBox(target: DrawableGizmoPrimitives, min: Vec3d, max: Vec3d, argb: Int, lineWidth: Float) {
        val x0 = min.x; val y0 = min.y; val z0 = min.z
        val x1 = max.x; val y1 = max.y; val z1 = max.z
        val p000 = Vec3(x0, y0, z0); val p100 = Vec3(x1, y0, z0)
        val p110 = Vec3(x1, y1, z0); val p010 = Vec3(x0, y1, z0)
        val p001 = Vec3(x0, y0, z1); val p101 = Vec3(x1, y0, z1)
        val p111 = Vec3(x1, y1, z1); val p011 = Vec3(x0, y1, z1)
        // bottom
        target.addLine(p000, p100, argb, lineWidth)
        target.addLine(p100, p101, argb, lineWidth)
        target.addLine(p101, p001, argb, lineWidth)
        target.addLine(p001, p000, argb, lineWidth)
        // top
        target.addLine(p010, p110, argb, lineWidth)
        target.addLine(p110, p111, argb, lineWidth)
        target.addLine(p111, p011, argb, lineWidth)
        target.addLine(p011, p010, argb, lineWidth)
        // verticals
        target.addLine(p000, p010, argb, lineWidth)
        target.addLine(p100, p110, argb, lineWidth)
        target.addLine(p101, p111, argb, lineWidth)
        target.addLine(p001, p011, argb, lineWidth)
    }

    private fun addHorizontalCircle(target: DrawableGizmoPrimitives, center: Vec3d, radius: Double, argb: Int, thickness: Float) {
        val segments = 24
        for (i in 0 until segments) {
            val a1 = i * 2.0 * Math.PI / segments
            val a2 = (i + 1) * 2.0 * Math.PI / segments
            target.addLine(
                Vec3(center.x + cos(a1) * radius, center.y, center.z + sin(a1) * radius),
                Vec3(center.x + cos(a2) * radius, center.y, center.z + sin(a2) * radius),
                argb,
                thickness,
            )
        }
    }

    private fun addBillboardedCircle(
        target: DrawableGizmoPrimitives,
        center: Vec3d,
        radius: Double,
        argb: Int,
        thickness: Float,
        cameraState: CameraRenderState,
    ) {
        val orientation = cameraState.orientation
        val right = Vector3f(1f, 0f, 0f).rotate(orientation)
        val up = Vector3f(0f, 1f, 0f).rotate(orientation)
        val segments = 24
        for (i in 0 until segments) {
            val a1 = i * 2.0 * Math.PI / segments
            val a2 = (i + 1) * 2.0 * Math.PI / segments
            val c1 = cos(a1) * radius; val s1 = sin(a1) * radius
            val c2 = cos(a2) * radius; val s2 = sin(a2) * radius
            target.addLine(
                Vec3(
                    center.x + right.x * c1 + up.x * s1,
                    center.y + right.y * c1 + up.y * s1,
                    center.z + right.z * c1 + up.z * s1,
                ),
                Vec3(
                    center.x + right.x * c2 + up.x * s2,
                    center.y + right.y * c2 + up.y * s2,
                    center.z + right.z * c2 + up.z * s2,
                ),
                argb,
                thickness,
            )
        }
    }

    companion object {
        const val TRACER_NEAR_PLANE_OFFSET: Double = 0.5

        fun computeTracerStart(
            cameraPos: Vec3d,
            orientation: Quaternionf,
            offset: Double = TRACER_NEAR_PLANE_OFFSET,
        ): Vec3d {
            val forward = Vector3f(0f, 0f, -1f).rotate(orientation)
            return Vec3d(
                cameraPos.x + forward.x * offset,
                cameraPos.y + forward.y * offset,
                cameraPos.z + forward.z * offset,
            )
        }
    }
}
