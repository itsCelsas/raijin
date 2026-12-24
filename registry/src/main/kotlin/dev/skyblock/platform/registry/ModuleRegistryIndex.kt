package dev.skyblock.platform.registry

import dev.skyblock.platform.sdk.CanonicalSlots
import java.nio.file.Path

data class RegistryRelease(
    val manifest: ModuleManifest,
    val commitSha: String,
    val channel: ModuleChannel,
    val archivePath: Path? = null,
    val attestation: ProvenanceAttestation? = null,
    val updateAvailableVersion: SemVer? = null,
) {
    val shortCommitSha: String get() = commitSha.take(7)
}

class DependencyResolutionException(message: String) : IllegalStateException(message)

/**
 * Resolves semantic version dependencies across library and feature modules in topological load order.
 */
object DependencyResolver {

    fun resolveLoadOrder(manifests: Collection<ModuleManifest>): List<ModuleManifest> {
        val byId = manifests.associateBy { it.id }
        val visited = mutableSetOf<String>()
        val visiting = mutableSetOf<String>()
        val result = mutableListOf<ModuleManifest>()

        fun visit(manifest: ModuleManifest) {
            if (manifest.id in visited) return
            if (!visiting.add(manifest.id)) {
                throw DependencyResolutionException("Circular module dependency detected involving '${manifest.id}'")
            }
            for ((depId, requiredRange) in manifest.dependencies) {
                val dep = byId[depId]
                    ?: throw DependencyResolutionException(
                        "Module '${manifest.id}' requires missing library dependency '$depId' ($requiredRange)"
                    )
                if (!requiredRange.matches(dep.version)) {
                    throw DependencyResolutionException(
                        "Module '${manifest.id}' requires '$depId' $requiredRange, but found ${dep.version}"
                    )
                }
                visit(dep)
            }
            visiting.remove(manifest.id)
            visited.add(manifest.id)
            result.add(manifest)
        }

        // Load pure libraries first when independent, then deterministic by id
        val ordered = manifests.sortedWith(compareByDescending<ModuleManifest> { it.isLibraryModule }.thenBy { it.id })
        for (manifest in ordered) {
            visit(manifest)
        }
        return result
    }
}

/**
 * Open-source Git provenance convenience registry index.
 */
class ModuleRegistryIndex {
    private val releasesById = linkedMapOf<String, RegistryRelease>()

    fun registerRelease(release: RegistryRelease) {
        releasesById[release.manifest.id] = release
    }

    fun get(moduleId: String): RegistryRelease? = releasesById[moduleId]

    fun allReleases(includeAlpha: Boolean = false): List<RegistryRelease> =
        releasesById.values.filter { includeAlpha || it.channel != ModuleChannel.ALPHA_MIXIN }

    fun libraries(): List<RegistryRelease> =
        releasesById.values.filter { it.manifest.isLibraryModule && it.channel != ModuleChannel.ALPHA_MIXIN }

    fun alphaReleases(): List<RegistryRelease> =
        releasesById.values.filter { it.channel == ModuleChannel.ALPHA_MIXIN }

    fun search(query: String, includeAlpha: Boolean = false): List<RegistryRelease> {
        val trimmed = query.trim().lowercase()
        val candidates = allReleases(includeAlpha = includeAlpha)
        if (trimmed.isEmpty()) return candidates
        return candidates.filter { rel ->
            rel.manifest.id.lowercase().contains(trimmed) ||
                rel.manifest.name.lowercase().contains(trimmed) ||
                rel.manifest.repository.lowercase().contains(trimmed) ||
                rel.manifest.features.any { f ->
                    f.id.lowercase().contains(trimmed) ||
                        f.name.lowercase().contains(trimmed) ||
                        f.description.lowercase().contains(trimmed)
                }
        }
    }

    fun findByGitUrl(gitUrl: String): RegistryRelease? {
        if (!ProvenanceVerifier.isValidGitRepoUrl(gitUrl)) return null
        val normalized = ProvenanceAttestation.normalizeRepoUrl(gitUrl)
        return releasesById.values.firstOrNull {
            ProvenanceAttestation.normalizeRepoUrl(it.manifest.repository) == normalized
        }
    }

    fun providersForSlot(slotId: String, includeAlpha: Boolean = false): List<RegistryRelease> {
        val canonicalId = CanonicalSlots.resolveCanonicalId(slotId)
        return allReleases(includeAlpha = includeAlpha).filter { rel ->
            rel.manifest.features.any { CanonicalSlots.resolveCanonicalId(it.id) == canonicalId }
        }
    }
}
