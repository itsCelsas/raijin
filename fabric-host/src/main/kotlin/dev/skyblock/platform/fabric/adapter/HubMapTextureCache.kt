package dev.skyblock.platform.fabric.adapter

import com.mojang.blaze3d.platform.NativeImage
import net.minecraft.client.Minecraft
import net.minecraft.client.renderer.texture.DynamicTexture
import net.minecraft.resources.Identifier
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import javax.imageio.ImageIO

/**
 * Decodes and caches registered custom hub map images asynchronously off the render thread,
 * enforcing strict pre-decode dimension and pixel bounds to prevent decompression bombs,
 * then uploading prepared [NativeImage]s onto MC 26.3's render thread cleanly.
 */
object HubMapTextureCache {
    private const val TARGET_WIDTH = 1664
    private const val TARGET_HEIGHT = 896
    const val MAX_SOURCE_DIMENSION = 4096
    const val MAX_SOURCE_PIXELS = 16_777_216L // 4096 x 4096
    private val TEXTURE_ID: Identifier = Identifier.fromNamespaceAndPath("skyblock-platform", "dynamic/hub_map")

    private data class Sig(val key: String, val hash: Int, val cropMode: Boolean)
    private data class ReadyImage(val sig: Sig, val image: NativeImage?)

    private val decodeExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "strata-hubmap-decoder").apply { isDaemon = true }
    }

    private var cachedSig: Sig? = null
    private var activeTexture: DynamicTexture? = null
    private var failedSig: Sig? = null
    private var pendingSig: Sig? = null
    private val readySlot = AtomicReference<ReadyImage?>(null)
    private var pendingFuture: CompletableFuture<*>? = null

    fun resolve(mc: Minecraft, key: String, bytes: ByteArray, contentHash: Int, cropMode: Boolean): Identifier? {
        val sig = Sig(key, contentHash, cropMode)
        if (failedSig == sig) return null

        // Check if an asynchronous decode finished and is ready to upload on the render thread
        val ready = readySlot.getAndSet(null)
        if (ready != null) {
            if (ready.sig == sig && ready.image != null) {
                pendingSig = null
                failedSig = null
                releaseTextureOnly(mc)
                var dyn: DynamicTexture? = null
                try {
                    dyn = DynamicTexture({ "skyblock-platform-hub-map-${sig.key}" }, ready.image)
                    mc.textureManager.register(TEXTURE_ID, dyn)
                } catch (_: Throwable) {
                    if (dyn != null) {
                        runCatching { dyn.close() }
                    } else {
                        runCatching { ready.image.close() }
                    }
                    failedSig = sig
                    return null
                }
                activeTexture = dyn
                cachedSig = sig
                return TEXTURE_ID
            } else {
                // Stale or failed decode: close NativeImage immediately to prevent leak
                ready.image?.let { runCatching { it.close() } }
                if (ready.sig == sig && ready.image == null) {
                    pendingSig = null
                    failedSig = sig
                    return null
                }
            }
        }

        if (activeTexture != null && cachedSig == sig) {
            return TEXTURE_ID
        }

        // Kick off non-blocking off-render-thread decode if not already in flight
        if (pendingSig != sig) {
            pendingSig = sig
            val copy = bytes.copyOf()
            pendingFuture?.cancel(true)
            pendingFuture = CompletableFuture.runAsync({
                val decoded = runCatching { decodeToNativeImageBounded(copy, cropMode) }.getOrNull()
                val replaced = readySlot.getAndSet(ReadyImage(sig, decoded))
                replaced?.image?.let { runCatching { it.close() } }
            }, decodeExecutor)
        }

        return if (activeTexture != null) TEXTURE_ID else null
    }

    private fun releaseTextureOnly(mc: Minecraft?) {
        val client = mc ?: runCatching { Minecraft.getInstance() }.getOrNull()
        if (activeTexture != null) {
            if (client != null) {
                runCatching { client.textureManager.release(TEXTURE_ID) }
            } else {
                runCatching { activeTexture?.close() }
            }
        }
        activeTexture = null
        cachedSig = null
    }

    fun release(mc: Minecraft? = null) {
        pendingFuture?.cancel(true)
        pendingFuture = null
        pendingSig = null
        readySlot.getAndSet(null)?.image?.let { runCatching { it.close() } }
        releaseTextureOnly(mc)
        failedSig = null
    }

    fun releaseIfMatches(qualifiedKey: String) {
        val cur = cachedSig?.key
        val pend = pendingSig?.key
        if (cur == qualifiedKey || pend == qualifiedKey) {
            release()
        }
    }

    internal fun validateImageBounds(bytes: ByteArray): Pair<Int, Int> {
        ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { iis ->
            if (iis == null) error("Unsupported image stream")
            val readers = ImageIO.getImageReaders(iis)
            if (!readers.hasNext()) error("No image reader available")
            val reader = readers.next()
            try {
                reader.input = iis
                val w = reader.getWidth(0)
                val h = reader.getHeight(0)
                if (w <= 0 || h <= 0 || w > MAX_SOURCE_DIMENSION || h > MAX_SOURCE_DIMENSION) {
                    error("Image dimensions out of bounds: ${w}x${h} (max ${MAX_SOURCE_DIMENSION}x${MAX_SOURCE_DIMENSION})")
                }
                val pixels = w.toLong() * h.toLong()
                if (pixels > MAX_SOURCE_PIXELS) {
                    error("Image pixel count exceeds limit ($pixels > $MAX_SOURCE_PIXELS)")
                }
                return w to h
            } finally {
                reader.dispose()
            }
        }
    }

    private fun decodeToNativeImageBounded(bytes: ByteArray, cropMode: Boolean): NativeImage {
        // Validate dimensions BEFORE allocating any pixel buffer (prevents PNG decompression bombs)
        validateImageBounds(bytes)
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
