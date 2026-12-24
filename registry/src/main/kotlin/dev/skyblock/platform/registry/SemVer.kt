package dev.skyblock.platform.registry

/**
 * Semantic version (MAJOR.MINOR.PATCH with optional prerelease tag).
 */
data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null,
) : Comparable<SemVer> {

    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        return when {
            preRelease == null && other.preRelease == null -> 0
            preRelease == null -> 1
            other.preRelease == null -> -1
            else -> preRelease.compareTo(other.preRelease)
        }
    }

    override fun toString(): String =
        if (preRelease == null) "$major.$minor.$patch" else "$major.$minor.$patch-$preRelease"

    companion object {
        private val PATTERN = Regex("""^(\d+)(?:\.(\d+))?(?:\.(\d+))?(?:-([0-9A-Za-z.-]+))?$""")

        fun parse(raw: String): SemVer {
            val trimmed = raw.trim()
            val match = PATTERN.matchEntire(trimmed)
                ?: throw IllegalArgumentException("Invalid semantic version: '$raw'")
            return SemVer(
                major = match.groupValues[1].toInt(),
                minor = match.groupValues[2].takeIf { it.isNotEmpty() }?.toInt() ?: 0,
                patch = match.groupValues[3].takeIf { it.isNotEmpty() }?.toInt() ?: 0,
                preRelease = match.groupValues[4].takeIf { it.isNotEmpty() },
            )
        }
    }
}

/**
 * Semantic version constraint supporting `^`, `~`, `>=`, `<=`, `>`, `<`, `=`, and exact versions.
 */
data class SemVerRange(
    val raw: String,
    private val predicate: (SemVer) -> Boolean,
) {
    fun matches(version: SemVer): Boolean = predicate(version)

    override fun equals(other: Any?): Boolean = other is SemVerRange && raw == other.raw
    override fun hashCode(): Int = raw.hashCode()
    override fun toString(): String = raw

    companion object {
        fun parse(raw: String): SemVerRange {
            val trimmed = raw.trim()
            require(trimmed.isNotEmpty()) { "Empty version range" }
            val parts = trimmed.split(Regex("\\s+")).filter { it.isNotBlank() }
            val checks = parts.map { parseClause(it) }
            return SemVerRange(trimmed) { version -> checks.all { it(version) } }
        }

        private fun parseClause(clause: String): (SemVer) -> Boolean {
            return when {
                clause == "*" -> ({ _: SemVer -> true })
                clause.startsWith("^") -> {
                    val base = SemVer.parse(clause.substring(1))
                    val upper = when {
                        base.major > 0 -> SemVer(base.major + 1, 0, 0)
                        base.minor > 0 -> SemVer(0, base.minor + 1, 0)
                        else -> SemVer(0, 0, base.patch + 1)
                    }
                    ({ v: SemVer -> v >= base && v < upper })
                }
                clause.startsWith("~") -> {
                    val base = SemVer.parse(clause.substring(1))
                    val upper = SemVer(base.major, base.minor + 1, 0)
                    ({ v: SemVer -> v >= base && v < upper })
                }
                clause.startsWith(">=") -> {
                    val base = SemVer.parse(clause.substring(2))
                    ({ v: SemVer -> v >= base })
                }
                clause.startsWith("<=") -> {
                    val base = SemVer.parse(clause.substring(2))
                    ({ v: SemVer -> v <= base })
                }
                clause.startsWith(">") -> {
                    val base = SemVer.parse(clause.substring(1))
                    ({ v: SemVer -> v > base })
                }
                clause.startsWith("<") -> {
                    val base = SemVer.parse(clause.substring(1))
                    ({ v: SemVer -> v < base })
                }
                clause.startsWith("=") -> {
                    val base = SemVer.parse(clause.substring(1))
                    ({ v: SemVer -> v == base })
                }
                else -> {
                    val base = SemVer.parse(clause)
                    ({ v: SemVer -> v == base })
                }
            }
        }
    }
}
