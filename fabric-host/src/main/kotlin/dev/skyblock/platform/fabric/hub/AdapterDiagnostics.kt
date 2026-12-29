package dev.skyblock.platform.fabric.hub

import dev.raijin.api.RaijinApi
import dev.raijin.api.UnifiedMod
import java.util.concurrent.CopyOnWriteArrayList

enum class AdapterStatus {
    LOADED,
    NOT_INSTALLED,
    PARTIAL,
    FAILED,
}

data class AdapterReport(
    val modId: String,
    val displayName: String,
    val status: AdapterStatus,
    val featureCount: Int = 0,
    val settingCount: Int = 0,
    val warnings: List<String> = emptyList(),
    val error: String? = null,
)

/**
 * Contract for an optional third-party mod adapter.
 * Implementations must avoid hard-linking target mod classes in their signatures so
 * missing or updated mods never cause `NoClassDefFoundError`.
 */
interface OptionalModAdapter {
    val targetModId: String
    val displayName: String
    fun tryLoad(
        classLoader: ClassLoader,
        openScreen: (Any) -> Unit,
        playSound: (String) -> Unit,
    ): AdapterLoadResult
}

data class AdapterLoadResult(
    val mod: UnifiedMod?,
    val report: AdapterReport,
)

/**
 * Coordinates safe optional adapter discovery with strict `isModLoaded` gating and
 * defensive isolation against missing classes or changed method signatures.
 */
class ModAdapterRegistry(
    private val isModLoaded: (String) -> Boolean,
    private val openScreen: (Any) -> Unit = {},
    private val playSound: (String) -> Unit = {},
    private val classLoader: ClassLoader = ModAdapterRegistry::class.java.classLoader,
) {
    private val reports = CopyOnWriteArrayList<AdapterReport>()

    fun reports(): List<AdapterReport> = reports.toList()

    fun loadAdapters(adapters: List<OptionalModAdapter>, api: RaijinApi = RaijinApi): List<AdapterReport> {
        reports.clear()
        for (adapter in adapters) {
            if (!isModLoaded(adapter.targetModId)) {
                reports.add(
                    AdapterReport(
                        modId = adapter.targetModId,
                        displayName = adapter.displayName,
                        status = AdapterStatus.NOT_INSTALLED,
                    )
                )
                continue
            }
            val result = try {
                adapter.tryLoad(classLoader, openScreen, playSound)
            } catch (t: Throwable) {
                AdapterLoadResult(
                    mod = null,
                    report = AdapterReport(
                        modId = adapter.targetModId,
                        displayName = adapter.displayName,
                        status = AdapterStatus.FAILED,
                        error = "${t.javaClass.simpleName}: ${t.message ?: "unknown error"}",
                    ),
                )
            }
            reports.add(result.report)
            if (result.mod != null) {
                api.registerMod(result.mod)
            }
        }
        return reports.toList()
    }
}
