package dev.skyblock.examples.dungeoncore.internal

/**
 * Unexported internal helper class used to verify library package isolation in tests.
 */
object InternalLibrarySecret {
    fun token(): String = "internal-only"
}
