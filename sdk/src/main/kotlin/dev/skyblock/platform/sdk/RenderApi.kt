package dev.skyblock.platform.sdk

/**
 * Shared HUD widget position and scale persisted by the host.
 * Canonical slots share the same [anchorKey] so switching providers preserves layout.
 */
data class HudAnchor(
    val anchorKey: String,
    val x: Double,
    val y: Double,
    val scale: Double = 1.0,
    val visible: Boolean = true,
    val sharedCanonical: Boolean = false,
) {
    fun clamped(viewportWidth: Int, viewportHeight: Int, widgetWidth: Double, widgetHeight: Double): HudAnchor {
        val clampedScale = scale.coerceIn(0.5, 3.0)
        val scaledW = widgetWidth * clampedScale
        val scaledH = widgetHeight * clampedScale
        val maxX = (viewportWidth - scaledW).coerceAtLeast(0.0)
        val maxY = (viewportHeight - scaledH).coerceAtLeast(0.0)
        return copy(
            x = x.coerceIn(0.0, maxX),
            y = y.coerceIn(0.0, maxY),
            scale = clampedScale,
        )
    }
}

/**
 * Managed GPU resource handle (texture, vertex buffer, shader pipeline) bound to a feature.
 */
interface GpuResourceHandle : ResourceHandle {
    val estimatedBytes: Long
}

/**
 * Version-independent 2D HUD rendering context.
 * All coordinates are local to the widget unless drawing full-screen overlays.
 */
interface HudRenderContext2D {
    val viewportWidth: Int
    val viewportHeight: Int
    val theme: UiThemeTokens

    fun fillRect(x: Int, y: Int, width: Int, height: Int, argb: Int)
    fun fillRoundedRect(x: Int, y: Int, width: Int, height: Int, radius: Int, argb: Int)
    fun fillGradientRect(x: Int, y: Int, width: Int, height: Int, topArgb: Int, bottomArgb: Int)
    fun drawHorizontalGradientRect(x: Int, y: Int, width: Int, height: Int, leftArgb: Int, rightArgb: Int) {
        fillGradientRect(x, y, width, height, leftArgb, rightArgb)
    }
    fun drawOutlineRect(x: Int, y: Int, width: Int, height: Int, argb: Int, thickness: Int = 1)
    fun drawLine(x1: Float, y1: Float, x2: Float, y2: Float, argb: Int, thickness: Float = 1f) {}
    fun drawCircle(centerX: Float, centerY: Float, radius: Float, argb: Int) {
        val r = radius.toInt().coerceAtLeast(1)
        fillRoundedRect((centerX - r).toInt(), (centerY - r).toInt(), r * 2, r * 2, r, argb)
    }
    fun drawAnnularSegment(
        centerX: Float,
        centerY: Float,
        innerRadius: Float,
        outerRadius: Float,
        startAngleRad: Double,
        endAngleRad: Double,
        argb: Int,
    ) {}
    fun drawText(text: String, x: Int, y: Int, argb: Int, shadow: Boolean = true)
    fun drawCenteredText(text: String, centerX: Int, y: Int, argb: Int, shadow: Boolean = true) {
        drawText(text, centerX - textWidth(text) / 2, y, argb, shadow)
    }
    fun textWidth(text: String): Int
    fun drawItemIcon(item: SkyblockItem, x: Int, y: Int)
    fun drawPlayerHead(playerNameOrUuid: String, x: Int, y: Int, size: Int) {
        fillRoundedRect(x, y, size, size, 2, 0xFF3A4358.toInt())
    }
    fun drawTexture(textureId: String, x: Int, y: Int, width: Int, height: Int, u0: Float = 0f, v0: Float = 0f, u1: Float = 1f, v1: Float = 1f)
    fun pushScissor(x: Int, y: Int, width: Int, height: Int)
    fun popScissor()
    fun pushMatrix()
    fun popMatrix()
    fun translate(dx: Float, dy: Float)
    fun scale(sx: Float, sy: Float)
    fun rotate(angleRad: Float) {}
}

/**
 * Named HUD widget registered by a feature.
 */
interface HudWidget {
    val anchorKey: String
    val displayName: String
    val defaultX: Double
    val defaultY: Double
    val baseWidth: Int
    val baseHeight: Int
    val sharedCanonical: Boolean get() = false

    fun render(ctx: HudRenderContext2D, previewMode: Boolean)

    /**
     * Optional click handler invoked when the user clicks inside this widget while an eligible
     * GUI screen (such as inventory or chat, never ClickGUI or HUD Editor) is open.
     * Coordinates are in unscaled widget-local pixels. Return true if handled.
     */
    fun onClick(localX: Double, localY: Double, button: Int): Boolean = false
}

enum class ShaderKind {
    SOLID_COLOR,
    LINES,
    BEACON_BEAM,
    TEXT_BILLBOARD,
}

data class Vertex3D(
    val x: Double,
    val y: Double,
    val z: Double,
    val argb: Int,
)

/**
 * Version-independent 3D world rendering context bound to managed platform shaders.
 */
interface WorldRenderContext3D {
    val cameraPosition: Vec3d
    val partialTicks: Float
    val cameraYaw: Float get() = 0f
    val cameraPitch: Float get() = 0f

    fun drawBox(min: Vec3d, max: Vec3d, argb: Int, throughWall: Boolean = false)
    fun drawOutlineBox(min: Vec3d, max: Vec3d, argb: Int, lineWidth: Float = 2f, throughWall: Boolean = false)
    fun drawFilledAndOutlineBox(
        min: Vec3d,
        max: Vec3d,
        fillArgb: Int,
        outlineArgb: Int,
        lineWidth: Float = 2f,
        throughWall: Boolean = false,
    ) {
        drawBox(min, max, fillArgb, throughWall)
        drawOutlineBox(min, max, outlineArgb, lineWidth, throughWall)
    }
    fun drawBlockHighlight(
        pos: BlockPos3i,
        fillArgb: Int? = null,
        outlineArgb: Int? = null,
        lineWidth: Float = 2f,
        throughWall: Boolean = false,
    ) {
        val min = Vec3d(pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble())
        val max = Vec3d(pos.x + 1.0, pos.y + 1.0, pos.z + 1.0)
        if (fillArgb != null) drawBox(min, max, fillArgb, throughWall)
        if (outlineArgb != null) drawOutlineBox(min, max, outlineArgb, lineWidth, throughWall)
    }
    fun drawLine(start: Vec3d, end: Vec3d, argb: Int, lineWidth: Float = 2f, throughWall: Boolean = false)
    fun drawCircle(center: Vec3d, radius: Double, argb: Int, thickness: Float = 2f, throughWall: Boolean = false) {
        val segments = 24
        for (i in 0 until segments) {
            val a1 = i * 2.0 * Math.PI / segments
            val a2 = (i + 1) * 2.0 * Math.PI / segments
            drawLine(
                Vec3d(center.x + kotlin.math.cos(a1) * radius, center.y, center.z + kotlin.math.sin(a1) * radius),
                Vec3d(center.x + kotlin.math.cos(a2) * radius, center.y, center.z + kotlin.math.sin(a2) * radius),
                argb,
                thickness,
                throughWall,
            )
        }
    }
    fun drawBillboardedCircle(
        center: Vec3d,
        radius: Double,
        argb: Int,
        thickness: Float = 2f,
        throughWall: Boolean = true,
    ) = drawCircle(center, radius, argb, thickness, throughWall)
    fun drawTracer(target: Vec3d, argb: Int, lineWidth: Float = 2f) {
        drawLine(cameraPosition, target, argb, lineWidth, throughWall = true)
    }
    fun drawBeaconBeam(pos: BlockPos3i, argb: Int, height: Double = 64.0, throughWall: Boolean = true)
    fun drawFloatingText(pos: Vec3d, text: String, argb: Int, scale: Float = 1f, throughWall: Boolean = true)
    fun drawVertexMesh(shader: ShaderKind, vertices: List<Vertex3D>, throughWall: Boolean = false)
    fun allocateGpuResource(label: String, estimatedBytes: Long, onRelease: () -> Unit): GpuResourceHandle
}

fun interface RenderCallback3D {
    fun renderWorld(ctx: WorldRenderContext3D)
}
