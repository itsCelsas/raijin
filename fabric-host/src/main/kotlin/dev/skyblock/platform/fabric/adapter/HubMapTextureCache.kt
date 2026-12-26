package dev.skyblock.platform.fabric.adapter

import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO

/**
 * Decodes and caches registered custom hub map images as MC 26.3 [DynamicTexture]s
 * scaled/cropped to 1664x896, releasing previous GPU textures on change or clear.
 */
object HubMapTextureCache {
    private const val TARGET_WIDTH = 1664
    private const val TARGET_HEIGHT = 896
    private val TEXTURE_ID: Identifier = Identifier.fromNamespaceAndPath("skyblock-platform", "dynamic/hub_map")

    private var cachedKey: String? = null
    private var cachedHash: Int = 0
    private var cachedCropMode: Boolean = true
    private var activeTexture: DynamicTexture? = null
    private var failedSignature: Triple<String, Int, Boolean>? = null

    fun resolve(mc: Minecraft, key: String, bytes: ByteArray, contentHash: Int, cropMode: Boolean): Identifier? {
        val sig = Triple(key, contentHash, cropMode)
        if (failedSignature == sig) return null
        if (activeTexture != null && cachedKey == key && cachedHash == contentHash && cachedCropMode == cropMode) {
            return TEXTURE_ID
        }

        val decoded = runCatching { decodeToNativeImage(bytes, cropMode) }.getOrNull()
        if (decoded == null) {
            failedSignature = sig
            return null
        }

        failedSignature = null
        release(mc)
        var dyn: DynamicTexture? = null
        try {
            dyn = DynamicTexture({ "skyblock-platform-hub-map-$key" }, decoded)
            mc.textureManager.register(TEXTURE_ID, dyn)
        } catch (_: Throwable) {
            if (dyn != null) {
                runCatching { dyn.close() }
            } else {
                runCatching { decoded.close() }
            }
            failedSignature = sig
            return null
        }
        activeTexture = dyn
        cachedKey = key
        cachedHash = contentHash
        cachedCropMode = cropMode
        return TEXTURE_ID
    }

    fun release(mc: Minecraft? = null) {
        val client = mc ?: runCatching { Minecraft.getInstance() }.getOrNull()
        if (activeTexture != null) {
            if (client != null) {
                runCatching { client.textureManager.release(TEXTURE_ID) }
            } else {
                runCatching { activeTexture?.close() }
            }
        }
        activeTexture = null
        cachedKey = null
        cachedHash = 0
    }

    fun releaseIfMatches(qualifiedKey: String) {
        val cur = cachedKey ?: return
        if (cur == qualifiedKey) {
            release()
        }
    }

    private fun decodeToNativeImage(bytes: ByteArray, cropMode: Boolean): NativeImage {
        val src = ImageIO.read(ByteArrayInputStream(bytes))
            ?: error("Unsupported image format")
        val canvas = BufferedImage(TARGET_WIDTH, TARGET_HEIGHT, BufferedImage.TYPE_INT_ARGB)
        val g = canvas.createGraphics()
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            val srcW = src.width.toDouble()
            val srcH = src.height.toDouble()
            val targetAspect = TARGET_WIDTH.toDouble() / TARGET_HEIGHT.toDouble()
            val srcAspect = srcW / srcH

            if (cropMode) {
                val (sx, sy, sw, sh) = if (srcAspect > targetAspect) {
                    val cropW = (srcH * targetAspect).toInt().coerceAtLeast(1)
                    val offsetX = ((src.width - cropW) / 2).coerceAtLeast(0)
                    listOf(offsetX, 0, cropW, src.height)
                } else {
                    val cropH = (srcW / targetAspect).toInt().coerceAtLeast(1)
                    val offsetY = ((src.height - cropH) / 2).coerceAtLeast(0)
                    listOf(0, offsetY, src.width, cropH)
                }
                g.drawImage(src, 0, 0, TARGET_WIDTH, TARGET_HEIGHT, sx, sy, sx + sw, sy + sh, null)
            } else {
                val (dw, dh) = if (srcAspect > targetAspect) {
                    TARGET_WIDTH to (TARGET_WIDTH / srcAspect).toInt().coerceAtLeast(1)
                } else {
                    (TARGET_HEIGHT * srcAspect).toInt().coerceAtLeast(1) to TARGET_HEIGHT
                }
                val dx = (TARGET_WIDTH - dw) / 2
                val dy = (TARGET_HEIGHT - dh) / 2
                g.drawImage(src, dx, dy, dw, dh, null)
            }
        } finally {
            g.dispose()
        }

        val native = NativeImage(TARGET_WIDTH, TARGET_HEIGHT, false)
        val pixels = IntArray(TARGET_WIDTH * TARGET_HEIGHT)
        canvas.getRGB(0, 0, TARGET_WIDTH, TARGET_HEIGHT, pixels, 0, TARGET_WIDTH)
        var idx = 0
        for (y in 0 until TARGET_HEIGHT) {
            for (x in 0 until TARGET_WIDTH) {
                native.setPixel(x, y, pixels[idx++])
            }
        }
        return native
    }
}
