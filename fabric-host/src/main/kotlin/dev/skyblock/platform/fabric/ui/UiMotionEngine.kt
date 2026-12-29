package dev.skyblock.platform.fabric.ui

import kotlin.math.abs
import kotlin.math.exp

/**
 * Lightweight frame-delta damped exponential/spring micro-motion engine.
 * Drives toggle thumb glides, sliding active nav/segmented pills, hover/popover transitions,
 * and smooth inertial scroll. Automatically snaps immediately when [reducedMotion] is enabled.
 */
object UiMotionEngine {
    @Volatile
    private var _reducedMotion: Boolean = false

    var reducedMotion: Boolean
        get() = _reducedMotion
        set(value) {
            synchronized(this) {
                val changed = _reducedMotion != value
                _reducedMotion = value
                if (value && changed) {
                    values.clear()
                    lastTouchedFrame.clear()
                }
            }
        }

    private var lastFrameNs: Long = 0L
    private var currentDtSec: Float = 1f / 60f
    private val values = HashMap<String, Float>(128)
    private val lastTouchedFrame = HashMap<String, Long>(128)
    private var frameCounter: Long = 0L

    fun beginFrame(nowNs: Long = System.nanoTime()) {
        synchronized(this) {
            frameCounter++
            if (lastFrameNs > 0L) {
                val rawDt = (nowNs - lastFrameNs) / 1_000_000_000f
                currentDtSec = rawDt.coerceIn(0.001f, 0.05f)
            } else {
                currentDtSec = 1f / 60f
            }
            lastFrameNs = nowNs
            // Periodically prune stale animation keys so memory stays bounded
            if ((frameCounter and 0xFFL) == 0L && values.size > 256) {
                val cutoff = frameCounter - 240L
                val it = lastTouchedFrame.entries.iterator()
                while (it.hasNext()) {
                    val entry = it.next()
                    if (entry.value < cutoff) {
                        values.remove(entry.key)
                        it.remove()
                    }
                }
            }
        }
    }

    /**
     * Smoothly approaches [target] using critically-damped exponential decay (`rate` in 1/s).
     */
    fun animate(key: String, target: Float, rate: Float = 18f, initial: Float = target): Float {
        synchronized(this) {
            lastTouchedFrame[key] = frameCounter
            if (_reducedMotion) {
                values[key] = target
                return target
            }
            val prev = values[key]
            if (prev == null) {
                values[key] = initial
                return initial
            }
            val diff = target - prev
            if (abs(diff) < 0.002f) {
                values[key] = target
                return target
            }
            val factor = (1.0 - exp((-rate * currentDtSec).toDouble())).toFloat().coerceIn(0f, 1f)
            val next = prev + diff * factor
            values[key] = next
            return next
        }
    }

    fun snap(key: String, value: Float) {
        synchronized(this) {
            values[key] = value
            lastTouchedFrame[key] = frameCounter
        }
    }

    fun clear() {
        synchronized(this) {
            values.clear()
            lastTouchedFrame.clear()
            lastFrameNs = 0L
        }
    }
}
