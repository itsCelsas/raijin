package dev.skyblock.platform.runtime

import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.ResourceHandle
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class FeatureKey(
    val moduleId: String,
    val featureId: String,
) {
    override fun toString(): String = "$moduleId:$featureId"
}

enum class DiagnosticKind {
    FEATURE_CRASH,
    SANDBOX_VIOLATION,
    PERMISSION_DENIED,
    HOT_RELOAD,
    INFO,
}

data class DiagnosticEntry(
    val id: Int,
    val kind: DiagnosticKind,
    val moduleId: String,
    val featureId: String?,
    val title: String,
    val detail: String,
    val stackFrames: List<String> = emptyList(),
    val suggestedFix: String? = null,
    val sweptResources: Int = 0,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class FeatureHealthSnapshot(
    val key: FeatureKey,
    val state: LifecycleState,
    val lastExecutionMs: Double,
    val trackedResources: Int,
    val lastErrorSummary: String?,
    val avgExecutionMs: Double = lastExecutionMs,
    val peakExecutionMs: Double = lastExecutionMs,
    val totalCalls: Long = 0L,
    val crashCount: Int = 0,
    val recentSamplesMs: FloatArray = FloatArray(0),
)

/**
 * Tracks every listener, hook, HUD widget, scheduled task, and GPU handle allocated by one feature,
 * so disable, hot reload, or crash isolation sweeps 100% of resources cleanly in O(1).
 */
class FeatureResourceTracker(
    val key: FeatureKey,
) {
    private val seq = AtomicInteger(0)
    private val handles = ConcurrentHashMap.newKeySet<TrackedHandle>()

    private inner class TrackedHandle(
        override val resourceId: String,
        override val kind: String,
        private val onDispose: () -> Unit,
    ) : ResourceHandle {
        private val disposed = AtomicBoolean(false)
        override val isDisposed: Boolean get() = disposed.get()

        override fun dispose() {
            if (disposed.compareAndSet(false, true)) {
                handles.remove(this)
                try {
                    onDispose()
                } catch (_: Throwable) {
                    // Best-effort cleanup during sweep
                }
            }
        }
    }

    fun track(kind: String, cleanup: () -> Unit): ResourceHandle {
        val handle = TrackedHandle("${key.featureId}-$kind-${seq.incrementAndGet()}", kind, cleanup)
        handles.add(handle)
        return handle
    }

    fun activeCount(): Int = handles.size

    fun sweepAll(): Int {
        val snapshot = handles.toList()
        var swept = 0
        for (h in snapshot) {
            if (!h.isDisposed) {
                h.dispose()
                swept++
            }
        }
        handles.clear()
        return swept
    }
}

/**
 * Per-feature crash isolation boundary and circuit breaker with lock-free telemetry metrics.
 */
class FeatureBoundary(
    private val onFeatureTrip: (FeatureKey, Throwable, Int) -> Unit,
    private val onDiagnostic: (DiagnosticEntry) -> Unit,
) {
    internal data class MetricsSnapshot(
        val lastMs: Double,
        val emaMs: Double,
        val peakMs: Double,
        val calls: Long,
        val crashes: Int,
        val recentSamplesMs: FloatArray,
    )

    /**
     * Lock-free per-feature metrics handle cached on hot hook entries to avoid per-call map lookup and monitor locks.
     */
    class FeatureMetrics internal constructor() {
        private val lastNs = AtomicLong(0L)
        private val emaNs = AtomicLong(0L)
        private val peakNs = AtomicLong(0L)
        private val calls = AtomicLong(0L)
        private val crashes = AtomicInteger(0)
        private val ring = FloatArray(SPARKLINE_SAMPLES)
        private val ringIdx = AtomicInteger(0)

        fun recordNs(elapsedNs: Long) {
            val safeNs = elapsedNs.coerceAtLeast(0L)
            lastNs.lazySet(safeNs)
            val c = calls.incrementAndGet()
            if (c == 1L) {
                emaNs.lazySet(safeNs)
            } else {
                val prev = emaNs.get()
                emaNs.lazySet((prev * 9L + safeNs) / 10L)
            }
            var prevPeak = peakNs.get()
            while (safeNs > prevPeak && !peakNs.compareAndSet(prevPeak, safeNs)) {
                prevPeak = peakNs.get()
            }
            val slot = (ringIdx.getAndIncrement() and (SPARKLINE_SAMPLES - 1))
            ring[slot] = (safeNs / 1_000_000.0).toFloat()
        }

        fun recordLifecycleNs(elapsedNs: Long) {
            lastNs.lazySet(elapsedNs.coerceAtLeast(0L))
        }

        fun recordCrash() {
            crashes.incrementAndGet()
        }

        internal fun snapshot(): MetricsSnapshot {
            val total = calls.get()
            val count = minOf(total, SPARKLINE_SAMPLES.toLong()).toInt()
            val ordered = FloatArray(count)
            val head = ringIdx.get()
            var windowPeak = 0f
            for (i in 0 until count) {
                val idx = ((head - count + i) and (SPARKLINE_SAMPLES - 1))
                val sample = ring[idx]
                ordered[i] = sample
                if (sample > windowPeak) windowPeak = sample
            }
            return MetricsSnapshot(
                lastMs = lastNs.get() / 1_000_000.0,
                emaMs = emaNs.get() / 1_000_000.0,
                peakMs = if (count > 0) windowPeak.toDouble() else 0.0,
                calls = total,
                crashes = crashes.get(),
                recentSamplesMs = ordered,
            )
        }

        fun reset() {
            lastNs.set(0L)
            emaNs.set(0L)
            peakNs.set(0L)
            calls.set(0L)
            ringIdx.set(0)
            ring.fill(0f)
        }

        companion object {
            const val SPARKLINE_SAMPLES: Int = 32 // power of 2
        }
    }

    private val states = ConcurrentHashMap<FeatureKey, LifecycleState>()
    private val trackers = ConcurrentHashMap<FeatureKey, FeatureResourceTracker>()
    private val metrics = ConcurrentHashMap<FeatureKey, FeatureMetrics>()
    private val lastError = ConcurrentHashMap<FeatureKey, String>()
    private val diagSeq = AtomicInteger(0)

    // Rolling 64-frame host frame-time ring buffer (ms) for Dev & Profiler telemetry graphs
    private val hostFrameTimesMs = FloatArray(HOST_FRAME_HISTORY)
    private val hostFrameIdx = AtomicInteger(0)
    private val hostFrameCount = AtomicInteger(0)

    fun recordHostFrameTimeMs(frameMs: Float) {
        if (!frameMs.isFinite() || frameMs < 0f) return
        val slot = hostFrameIdx.getAndIncrement() and (HOST_FRAME_HISTORY - 1)
        hostFrameTimesMs[slot] = frameMs.coerceIn(0f, 250f)
        val c = hostFrameCount.get()
        if (c < HOST_FRAME_HISTORY) hostFrameCount.compareAndSet(c, c + 1)
    }

    fun recentHostFrameTimesMs(): FloatArray {
        val count = hostFrameCount.get().coerceIn(0, HOST_FRAME_HISTORY)
        val out = FloatArray(count)
        val head = hostFrameIdx.get()
        for (i in 0 until count) {
            out[i] = hostFrameTimesMs[(head - count + i) and (HOST_FRAME_HISTORY - 1)]
        }
        return out
    }

    fun trackerFor(key: FeatureKey): FeatureResourceTracker =
        trackers.computeIfAbsent(key) { FeatureResourceTracker(it) }

    fun metricsFor(key: FeatureKey): FeatureMetrics =
        metrics.computeIfAbsent(key) { FeatureMetrics() }

    fun stateOf(key: FeatureKey): LifecycleState = states[key] ?: LifecycleState.DISABLED

    fun setState(key: FeatureKey, state: LifecycleState) {
        states[key] = state
        if (state == LifecycleState.ENABLED) {
            lastError.remove(key)
        }
    }

    fun isCallable(key: FeatureKey): Boolean = stateOf(key) == LifecycleState.ENABLED

    fun <T> execute(key: FeatureKey, operation: String, block: () -> T): T? =
        executeFast(key, metricsFor(key), operation, block)

    fun <T> executeFast(key: FeatureKey, cachedMetrics: FeatureMetrics, operation: String, block: () -> T): T? {
        if (states[key] != LifecycleState.ENABLED) return null
        val startNs = System.nanoTime()
        return try {
            val result = block()
            cachedMetrics.recordNs(System.nanoTime() - startNs)
            result
        } catch (t: Throwable) {
            tripBreaker(key, operation, t)
            null
        }
    }

    fun executeLifecycle(key: FeatureKey, operation: String, block: () -> Unit): Boolean {
        val startNs = System.nanoTime()
        return try {
            block()
            metricsFor(key).recordLifecycleNs(System.nanoTime() - startNs)
            true
        } catch (t: Throwable) {
            tripBreaker(key, operation, t)
            false
        }
    }

    private fun tripBreaker(key: FeatureKey, operation: String, error: Throwable) {
        states[key] = LifecycleState.CRASHED_PAUSED
        val swept = trackerFor(key).sweepAll()
        metricsFor(key).recordCrash()
        val summary = "${error::class.simpleName}: ${error.message ?: operation}"
        lastError[key] = summary

        val frames = error.stackTrace.take(8).map { frame ->
            "  at ${frame.className}.${frame.methodName}(${frame.fileName ?: "Unknown"}:${frame.lineNumber})"
        }

        onDiagnostic(
            DiagnosticEntry(
                id = diagSeq.incrementAndGet(),
                kind = DiagnosticKind.FEATURE_CRASH,
                moduleId = key.moduleId,
                featureId = key.featureId,
                title = "${key.featureId.substringAfterLast('.')} paused (${error::class.simpleName})",
                detail = error.message ?: "Unhandled exception during $operation",
                stackFrames = frames,
                sweptResources = swept,
            )
        )
        onFeatureTrip(key, error, swept)
    }

    fun healthSnapshot(key: FeatureKey): FeatureHealthSnapshot {
        val snap = metrics[key]?.snapshot()
        return FeatureHealthSnapshot(
            key = key,
            state = stateOf(key),
            lastExecutionMs = snap?.lastMs ?: 0.0,
            trackedResources = trackerFor(key).activeCount(),
            lastErrorSummary = lastError[key],
            avgExecutionMs = snap?.emaMs ?: 0.0,
            peakExecutionMs = snap?.peakMs ?: 0.0,
            totalCalls = snap?.calls ?: 0L,
            crashCount = snap?.crashes ?: 0,
            recentSamplesMs = snap?.recentSamplesMs ?: FloatArray(0),
        )
    }

    fun resetProfiler() {
        for (m in metrics.values) {
            m.reset()
        }
    }

    fun removeFeature(key: FeatureKey): Int {
        states.remove(key)
        metrics.remove(key)
        lastError.remove(key)
        return trackers.remove(key)?.sweepAll() ?: 0
    }

    companion object {
        const val HOST_FRAME_HISTORY: Int = 64 // power of 2
    }
}
