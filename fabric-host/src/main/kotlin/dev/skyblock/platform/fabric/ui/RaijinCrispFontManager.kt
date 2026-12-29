package dev.skyblock.platform.fabric.ui

import com.mojang.blaze3d.font.GlyphProvider
import com.mojang.blaze3d.font.TrueTypeGlyphProvider
import dev.skyblock.platform.fabric.mixin.FontAccessor
import net.minecraft.client.Minecraft
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GlyphSource
import net.minecraft.client.gui.font.FontOption
import net.minecraft.client.gui.font.FontSet
import net.minecraft.client.gui.font.GlyphStitcher
import net.minecraft.client.gui.font.glyphs.BakedGlyph
import net.minecraft.client.gui.font.glyphs.EffectGlyph
import net.minecraft.client.gui.font.providers.FreeTypeUtil
import net.minecraft.network.chat.FontDescription
import net.minecraft.resources.Identifier
import net.minecraft.util.RandomSource
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil
import org.lwjgl.util.freetype.FT_Face
import org.lwjgl.util.freetype.FreeType
import org.slf4j.LoggerFactory
import java.util.EnumMap
import kotlin.math.roundToInt

/**
 * Dynamic native-DPI FreeType font cache for Raijin's ClickGUI (modeled on CelAddons's CrispFontManager).
 *
 * Instead of picking from only 4 integer oversample JSON tiers (1x/2x/3x/4x) and letting the GPU
 * stretch or shrink glyph atlases at non-1x ClickGUI scales (0.75x, 0.90x, 1.15x, GUI scale 3, etc.),
 * this rasterizes Inter and Geist Mono directly at the exact physical screen pixel height
 * `round(logicalPt * effectivePixelScale)` with `oversample = effectivePixelScale`.
 *
 * When rendered under Minecraft's GUI scale and ClickGUI pose scale (`effectivePixelScale = guiScale * uiScale`),
 * every glyph texel maps 1:1 to physical screen pixels with zero resampling blur or stroke jitter.
 * Unsupported codepoints and private-use SkyBlock symbols fall back seamlessly to Minecraft's default font.
 */
object RaijinCrispFontManager {
    private const val NS = "raijin"
    private const val SCALE_QUANT_STEP = 200f // 0.005 precision: exact for 0.50, 0.75, 0.90, 1.15, 2/3*3, etc.
    private const val MAX_CACHED_ENTRIES = 64

    private val logger = LoggerFactory.getLogger(NS)
    private val TIER_PT_SANS = floatArrayOf(8.0f, 9.0f, 10.0f, 11.5f, 14.0f)
    private val TIER_PT_MONO = floatArrayOf(7.7f, 8.7f, 9.7f, 11.2f, 13.7f)

    internal data class FontCacheKey(
        val family: UiFontFamily,
        val tierIndex: Int,
        val scaleBucket: Int,
    )

    private data class CachedFontEntry(
        val key: FontCacheKey,
        val physPx: Int,
        val fontSet: FontSet,
        val font: Font,
    )

    private val fontBytesCache = EnumMap<UiFontFamily, ByteArray?>(UiFontFamily::class.java)
    private val loadedFamilies = EnumMap<UiFontFamily, Boolean>(UiFontFamily::class.java)
    private var generation = 0

    private val cache = object : LinkedHashMap<FontCacheKey, CachedFontEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<FontCacheKey, CachedFontEntry>?): Boolean {
            if (size > MAX_CACHED_ENTRIES && eldest != null) {
                try { eldest.value.fontSet.close() } catch (_: Throwable) {}
                return true
            }
            return false
        }
    }

    fun fontResourcePath(family: UiFontFamily): String = when (family) {
        UiFontFamily.REGULAR -> "/assets/$NS/font/inter_regular.ttf"
        UiFontFamily.MEDIUM -> "/assets/$NS/font/inter_medium.ttf"
        UiFontFamily.SEMIBOLD -> "/assets/$NS/font/inter_semibold.ttf"
        UiFontFamily.BOLD -> "/assets/$NS/font/inter_bold.ttf"
        UiFontFamily.MONO -> "/assets/$NS/font/geist_mono.ttf"
    }

    fun logicalPt(tierIndex: Int, family: UiFontFamily): Float {
        val idx = tierIndex.coerceIn(0, TIER_PT_SANS.lastIndex)
        return if (family == UiFontFamily.MONO) TIER_PT_MONO[idx] else TIER_PT_SANS[idx]
    }

    fun quantizeEffectiveScale(effectivePixelScale: Float): Int =
        (effectivePixelScale.coerceIn(0.4f, 6.0f) * SCALE_QUANT_STEP).roundToInt().coerceAtLeast(80)

    fun effectiveScaleFromBucket(scaleBucket: Int): Float =
        (scaleBucket.toFloat() / SCALE_QUANT_STEP).coerceIn(0.4f, 6.0f)

    fun computeTargetPhysicalPx(logicalPt: Float, effectivePixelScale: Float): Int {
        val eff = effectivePixelScale.coerceIn(0.4f, 6.0f)
        return (logicalPt * eff).roundToInt().coerceIn(7, 96)
    }

    /**
     * Computes `(adjustedLogicalPt, oversample)` so FreeType rasterizes at exact integer `physPx`
     * while Minecraft's quad divide (`bitmapPx / oversample`) cancels `effectivePixelScale` to 1:1.
     */
    fun computeTrueTypeParams(logicalPt: Float, effectivePixelScale: Float): Pair<Float, Float> {
        val bucket = quantizeEffectiveScale(effectivePixelScale)
        val oversample = effectiveScaleFromBucket(bucket)
        val physPx = computeTargetPhysicalPx(logicalPt, oversample)
        val adjustedPt = physPx.toFloat() / oversample
        return adjustedPt to oversample
    }

    fun resolveFont(
        fallbackFont: Font,
        family: UiFontFamily,
        tierIndex: Int,
        effectivePixelScale: Float,
    ): Font? {
        val tier = tierIndex.coerceIn(0, TIER_PT_SANS.lastIndex)
        val bucket = quantizeEffectiveScale(effectivePixelScale)
        val key = FontCacheKey(family, tier, bucket)
        cache[key]?.let { return it.font }

        val mc = runCatching { Minecraft.getInstance() }.getOrNull() ?: return null
        val built = createEntry(mc, fallbackFont, key) ?: return null
        cache[key] = built
        return built.font
    }

    private fun loadFontBytes(family: UiFontFamily): ByteArray? {
        if (loadedFamilies[family] != true) {
            loadedFamilies[family] = true
            val path = fontResourcePath(family)
            fontBytesCache[family] = runCatching {
                RaijinCrispFontManager::class.java.getResourceAsStream(path)?.use { it.readBytes() }
            }.getOrNull()
        }
        return fontBytesCache[family]
    }

    private fun createEntry(mc: Minecraft, fallbackFont: Font, key: FontCacheKey): CachedFontEntry? {
        val bytes = loadFontBytes(key.family) ?: return null
        val fallbackProvider = (fallbackFont as? FontAccessor)?.`raijin$getProvider`() ?: return null

        val basePt = logicalPt(key.tierIndex, key.family)
        val oversample = effectiveScaleFromBucket(key.scaleBucket)
        val physPx = computeTargetPhysicalPx(basePt, oversample)
        val adjustedPt = physPx.toFloat() / oversample

        val mem = MemoryUtil.memAlloc(bytes.size)
        var ttfProvider: TrueTypeGlyphProvider? = null
        var face: FT_Face? = null
        try {
            mem.put(bytes)
            mem.flip()

            face = synchronized(FreeTypeUtil.LIBRARY_LOCK) {
                MemoryStack.stackPush().use { stack ->
                    val pp = stack.mallocPointer(1)
                    FreeTypeUtil.assertError(
                        FreeType.FT_New_Memory_Face(FreeTypeUtil.getLibrary(), mem, 0L, pp),
                        "Initializing Raijin crisp UI font (${key.family.id} ${physPx}px)",
                    )
                    FT_Face.create(pp.get(0))
                }
            }

            ttfProvider = TrueTypeGlyphProvider(mem, face, adjustedPt, oversample, 0.0f, 0.0f, "")
            val supported = ttfProvider.supportedGlyphs

            val id = Identifier.fromNamespaceAndPath(
                NS,
                "crisp_ui_${key.family.id}_${key.tierIndex}_${key.scaleBucket}_${++generation}",
            )
            val stitcher = GlyphStitcher(mc.textureManager, id)
            val fontSet = FontSet(stitcher)
            fontSet.reload(
                listOf(GlyphProvider.Conditional(ttfProvider, FontOption.Filter.ALWAYS_PASS)),
                emptySet(),
            )

            val crispSource = fontSet.source(false)
            val provider = object : Font.Provider {
                override fun glyphs(desc: FontDescription): GlyphSource {
                    val vanillaSource = fallbackProvider.glyphs(desc)
                    return object : GlyphSource {
                        override fun getGlyph(codePoint: Int): BakedGlyph {
                            if (codePoint >= 0xE000 || !supported.contains(codePoint)) {
                                return vanillaSource.getGlyph(codePoint)
                            }
                            return crispSource.getGlyph(codePoint)
                        }

                        override fun getRandomGlyph(random: RandomSource, width: Int): BakedGlyph =
                            crispSource.getRandomGlyph(random, width)
                    }
                }

                override fun effect(): EffectGlyph = fallbackProvider.effect()
            }

            return CachedFontEntry(key, physPx, fontSet, Font(provider))
        } catch (t: Throwable) {
            logger.warn(
                "Failed to build crisp UI font for {} tier={} scaleBucket={}, falling back to static font",
                key.family.id,
                key.tierIndex,
                key.scaleBucket,
                t,
            )
            if (ttfProvider != null) {
                try { ttfProvider.close() } catch (_: Throwable) {}
            } else {
                if (face != null) {
                    try {
                        synchronized(FreeTypeUtil.LIBRARY_LOCK) {
                            FreeType.FT_Done_Face(face)
                        }
                    } catch (_: Throwable) {}
                }
                try { MemoryUtil.memFree(mem) } catch (_: Throwable) {}
            }
            return null
        }
    }

    fun closeAll() {
        for (entry in cache.values) {
            try { entry.fontSet.close() } catch (_: Throwable) {}
        }
        cache.clear()
    }
}
