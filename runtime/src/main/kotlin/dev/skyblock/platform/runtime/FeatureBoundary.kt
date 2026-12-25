package dev.skyblock.platform.runtime

import dev.skyblock.platform.sdk.LifecycleState
import dev.skyblock.platform.sdk.ResourceHandle
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
)

/**
 * Tracks every listener, hook, HUD widget, scheduled task, and GPU handle allocated by one feature,
 * so disable, hot reload, or crash isolation sweeps 100% of resources cleanly.
 */
class FeatureResourceTracker(
    val key: FeatureKey,
) {
    private val seq = AtomicInteger(0)
    private val handles = CopyOnWriteArrayList<TrackedHandle>()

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

    fun activeCount(): Int = handles.count { !it.isDisposed }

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
 * Per-feature crash isolation boundary and circuit breaker.
 * Catches unhandled exceptions, pauses only the failing feature, sweeps its resources,
 * and emits a clickable stack trace diagnostic without crashing the host client.
 */
class FeatureBoundary(
    private val onFeatureTrip: (FeatureKey, Throwable, Int) -> Unit,
    private val onDiagnostic: (DiagnosticEntry) -> Unit,
) {
    private data class MetricsSnapshot(
        val lastMs: Double,
        val emaMs: Double,
        val peakMs: Double,
        val calls: Long,
        val crashes: Int,
    )

    private class FeatureMetrics {
        private var lastMs: Double = 0.0
        private var emaMs: Double = 0.0
        private var peakMs: Double = 0.0
        private var calls: Long = 0L
        private var crashes: Int = 0

        @Synchronized
        fun record(elapsedMs: Double) {
            lastMs = elapsedMs
            val c = calls + 1L
            calls = c
            emaMs = if (c == 1L) elapsedMs else (emaMs * 0.90 + elapsedMs * 0.10)
            if (elapsedMs > peakMs) peakMs = elapsedMs
        }

        @Synchronized
        fun recordLifecycle(elapsedMs: Double) {
            lastMs = elapsedMs
        }

        @Synchronized
        fun recordCrash() {
            crashes += 1
        }

        @Synchronized
        fun snapshot(): MetricsSnapshot = MetricsSnapshot(lastMs, emaMs, peakMs, calls, crashes)

        @Synchronized
        fun reset() {
            lastMs = 0.0
            emaMs = 0.0
            peakMs = 0.0
            calls = 0L
        }
    }

    private val states = ConcurrentHashMap<FeatureKey, LifecycleState>()
    private val trackers = ConcurrentHashMap<FeatureKey, FeatureResourceTracker>()
    private val metrics = ConcurrentHashMap<FeatureKey, FeatureMetrics>()
    private val lastError = ConcurrentHashMap<FeatureKey, String>()
    private val diagSeq = AtomicInteger(0)

    fun trackerFor(key: FeatureKey): FeatureResourceTracker =
        trackers.computeIfAbsent(key) { FeatureResourceTracker(it) }

    fun stateOf(key: FeatureKey): LifecycleState = states[key] ?: LifecycleState.DISABLED

    fun setState(key: FeatureKey, state: LifecycleState) {
        states[key] = state
        if (state == LifecycleState.ENABLED) {
            lastError.remove(key)
        }
    }

    fun isCallable(key: FeatureKey): Boolean = stateOf(key) == LifecycleState.ENABLED

    fun <T> execute(key: FeatureKey, operation: String, block: () -> T): T? {
        if (!isCallable(key)) return null
        val startNs = System.nanoTime()
        return try {
            val result = block()
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            metrics.computeIfAbsent(key) { FeatureMetrics() }.record(elapsedMs)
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
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            metrics.computeIfAbsent(key) { FeatureMetrics() }.recordLifecycle(elapsedMs)
            true
        } catch (t: Throwable) {
            tripBreaker(key, operation, t)
            false
        }
    }

    private fun tripBreaker(key: FeatureKey, operation: String, error: Throwable) {
        states[key] = LifecycleState.CRASHED_PAUSED
        val swept = trackerFor(key).sweepAll()
        val m = metrics.computeIfAbsent(key) { FeatureMetrics() }
        m.recordCrash()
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
}
