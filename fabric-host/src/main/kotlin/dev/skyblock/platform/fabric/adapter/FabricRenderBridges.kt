package dev.skyblock.platform.fabric.adapter

import dev.skyblock.platform.fabric.ui.GuiGraphicsUiCanvas
import dev.skyblock.platform.fabric.ui.UiDrawPrimitives
import dev.skyblock.platform.sdk.BlockPos3i
import dev.skyblock.platform.sdk.GpuResourceHandle
import dev.skyblock.platform.sdk.HudRenderContext2D
import dev.skyblock.platform.sdk.ShaderKind
import dev.skyblock.platform.sdk.SkyblockItem
import dev.skyblock.platform.sdk.UiThemeTokens
import dev.skyblock.platform.sdk.Vec3d
import dev.skyblock.platform.sdk.Vertex3D
import dev.skyblock.platform.sdk.WorldRenderContext3D
import net.minecraft.client.gui.Font
import net.minecraft.client.gui.GuiGraphicsExtractor
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemStack
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 2D HUD render bridge translating SDK draw calls onto Minecraft 26.3's [GuiGraphicsExtractor].
 */
class FabricHudRenderContext2D(
    private val graphics: GuiGraphicsExtractor,
    private val font: Font,
    override val theme: UiThemeTokens,
) : HudRenderContext2D {

    private val uiCanvas: GuiGraphicsUiCanvas by lazy { GuiGraphicsUiCanvas(graphics, font) }

    override val viewportWidth: Int get() = graphics.guiWidth()
    override val viewportHeight: Int get() = graphics.guiHeight()

    override fun fillRect(x: Int, y: Int, width: Int, height: Int, argb: Int) {
        if (width <= 0 || height <= 0) return
        graphics.fill(x, y, x + width, y + height, argb)
    }

    override fun fillRoundedRect(x: Int, y: Int, width: Int, height: Int, radius: Int, argb: Int) {
        if (width <= 0 || height <= 0) return
        if (radius <= 0) {
            graphics.fill(x, y, x + width, y + height, argb)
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
        graphics.fillGradient(x, y, x + width, y + height, topArgb, bottomArgb)
    }

    override fun drawHorizontalGradientRect(x: Int, y: Int, width: Int, height: Int, leftArgb: Int, rightArgb: Int) {
        if (width <= 0 || height <= 0) return
        graphics.pose().pushMatrix()
        graphics.pose().translate(x.toFloat(), (y + height).toFloat())
        graphics.pose().rotate((-Math.PI / 2.0).toFloat())
        graphics.fillGradient(0, 0, height, width, leftArgb, rightArgb)
        graphics.pose().popMatrix()
    }

    override fun drawOutlineRect(x: Int, y: Int, width: Int, height: Int, argb: Int, thickness: Int) {
        if (width <= 0 || height <= 0) return
        val t = thickness.coerceAtLeast(1)
        graphics.fill(x, y, x + width, y + t, argb)
        graphics.fill(x, y + height - t, x + width, y + height, argb)
        graphics.fill(x, y + t, x + t, y + height - t, argb)
        graphics.fill(x + width - t, y + t, x + width, y + height - t, argb)
    }

    override fun drawCircle(centerX: Float, centerY: Float, radius: Float, argb: Int) {
        if (radius <= 0f) return
        UiDrawPrimitives.fillCircle(uiCanvas, centerX, centerY, radius, argb)
    }

    override fun drawLine(x1: Float, y1: Float, x2: Float, y2: Float, argb: Int, thickness: Float) {
        val dx = x2 - x1
        val dy = y2 - y1
        val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        if (dist <= 0.001f) return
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
        val steps = 16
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
        graphics.text(font, text, x, y, argb, shadow)
    }

    override fun textWidth(text: String): Int = font.width(text)

    override fun drawItemIcon(item: SkyblockItem, x: Int, y: Int) {
        val id = Identifier.tryParse(item.minecraftId) ?: return
        val mcItem = BuiltInRegistries.ITEM.getValue(id)
        graphics.item(ItemStack(mcItem, item.count.coerceAtLeast(1)), x, y)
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
}
