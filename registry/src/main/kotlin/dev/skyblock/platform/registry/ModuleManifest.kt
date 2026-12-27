package dev.skyblock.platform.registry

import dev.skyblock.platform.sdk.FeatureCategory
import dev.skyblock.platform.sdk.FeatureDescriptor

enum class ClipboardPermission {
    READ,
    WRITE,
}

data class PermissionManifest(
    val httpDomains: List<String> = emptyList(),
    val websocketDomains: List<String> = emptyList(),
    val clipboard: Set<ClipboardPermission> = emptySet(),
    val chat: Set<String> = emptySet(),
) {
    val requiresHighRiskChat: Boolean
        get() = "chat.send.high_risk" in chat

    fun isEmpty(): Boolean =
        httpDomains.isEmpty() && websocketDomains.isEmpty() && clipboard.isEmpty() && chat.isEmpty()
}

/**
 * Optional segregated metadata for experimental alpha modules that ship raw Fabric Mixins.
 */
data class AlphaMixinMetadata(
    val targets: List<String>,
    val mcVersion: String,
    val corePr: String,
    val mixinConfig: String,
)

/**
 * Parsed representation of a module's `module.toml`.
 */
data class ModuleManifest(
    val id: String,
    val name: String,
    val version: SemVer,
    val sdkVersion: SemVerRange,
    val repository: String,
    val license: String,
    val entrypoint: String,
    val supportedMcVersions: List<String> = listOf("26.3", "26.4"),
    val dependencies: Map<String, SemVerRange> = emptyMap(),
    val exportedPackages: List<String> = emptyList(),
    val permissions: PermissionManifest = PermissionManifest(),
    val features: List<FeatureDescriptor> = emptyList(),
    val alphaMixins: AlphaMixinMetadata? = null,
) {
    val isLibraryModule: Boolean
        get() = exportedPackages.isNotEmpty()

    val isAlphaMixinModule: Boolean
        get() = alphaMixins != null
}

class ManifestParseException(message: String) : IllegalArgumentException(message)

/**
 * Zero-dependency TOML parser supporting the platform's `module.toml` specification.
 */
object ModuleTomlParser {

    fun parse(tomlText: String): ModuleManifest {
        val tables = mutableMapOf<String, MutableMap<String, Any>>()
        val featureTables = mutableListOf<MutableMap<String, Any>>()
        var currentTable: MutableMap<String, Any>? = null

        val lines = tomlText.lines()
        var index = 0
        while (index < lines.size) {
            val lineNo = index + 1
            val line = stripComment(lines[index]).trim()
            index++
            if (line.isEmpty()) continue

            if (line.startsWith("[[") && line.endsWith("]]")) {
                val section = line.substring(2, line.length - 2).trim()
                if (section != "features") {
                    throw ManifestParseException("Line $lineNo: Unsupported array table [[$section]]")
                }
                val entry = mutableMapOf<String, Any>()
                featureTables.add(entry)
                currentTable = entry
                continue
            }

            if (line.startsWith("[") && line.endsWith("]")) {
                val section = line.substring(1, line.length - 1).trim()
                currentTable = tables.getOrPut(section) { mutableMapOf() }
                continue
            }

            val eqIdx = findAssignmentEquals(line)
            if (eqIdx <= 0) {
                throw ManifestParseException("Line $lineNo: Expected key = value, got '$line'")
            }
            val target = currentTable ?: throw ManifestParseException("Line $lineNo: Key outside section")
            val rawKey = line.substring(0, eqIdx).trim()
            val key = unquoteKey(rawKey)
            var rawValue = line.substring(eqIdx + 1).trim()
            if (rawValue.startsWith("[")) {
                var depth = bracketDepth(rawValue)
                if (depth > 0) {
                    val combined = StringBuilder(rawValue)
                    while (depth > 0) {
                        if (index >= lines.size) {
                            throw ManifestParseException("Line $lineNo: Unterminated TOML array for key '$key'")
                        }
                        val contLine = stripComment(lines[index]).trim()
                        index++
                        if (contLine.isEmpty()) continue
                        combined.append(' ').append(contLine)
                        depth += bracketDepth(contLine)
                    }
                    rawValue = combined.toString()
                }
            }
            target[key] = parseValue(rawValue, lineNo)
        }

        val moduleTable = tables["module"] ?: throw ManifestParseException("Missing [module] section")
        val id = requireString(moduleTable, "id", "module")
        val name = requireString(moduleTable, "name", "module")
        val version = SemVer.parse(requireString(moduleTable, "version", "module"))
        val sdkVersion = SemVerRange.parse(requireString(moduleTable, "sdk_version", "module"))
        val repository = requireString(moduleTable, "repository", "module")
        val license = requireString(moduleTable, "license", "module")
        val entrypoint = optionalString(moduleTable, "entrypoint") ?: ""
        val supportedMcVersions = optionalStringList(moduleTable, "supported_mc_versions")
            .ifEmpty { listOf("26.3", "26.4") }

        val depsTable = tables["dependencies"].orEmpty()
        val dependencies = depsTable.mapValues { (depId, rawRange) ->
            val rangeStr = rawRange as? String
                ?: throw ManifestParseException("Dependency '$depId' must map to a version range string")
            SemVerRange.parse(rangeStr)
        }

        val exportsTable = tables["exports"].orEmpty()
        val exportedPackages = optionalStringList(exportsTable, "packages")

        val permsTable = tables["permissions"].orEmpty()
        val httpDomains = optionalStringList(permsTable, "http_domains")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        val websocketDomains = optionalStringList(permsTable, "websocket_domains")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
        val clipboard = optionalStringList(permsTable, "clipboard")
            .map { raw ->
                when (raw.trim().lowercase()) {
                    "read" -> ClipboardPermission.READ
                    "write" -> ClipboardPermission.WRITE
                    else -> throw ManifestParseException("Unknown clipboard permission '$raw'")
                }
            }.toSet()
        val chat = optionalStringList(permsTable, "chat").map { it.trim() }.toSet()

        val features = featureTables.map { ft ->
            val fid = requireString(ft, "id", "features")
            val canonical = (ft["canonical"] as? Boolean) ?: false
            val fname = requireString(ft, "name", "features")
            val fdesc = optionalString(ft, "description") ?: ""
            val categoryStr = optionalString(ft, "category") ?: inferCategory(fid)
            val category = runCatching { FeatureCategory.valueOf(categoryStr.uppercase()) }
                .getOrElse { FeatureCategory.GENERAL }
            FeatureDescriptor(
                id = fid,
                canonical = canonical,
                name = fname,
                description = fdesc,
                category = category,
                hudAnchors = optionalStringList(ft, "hud_anchors"),
                requiredPermissions = optionalStringList(ft, "required_permissions").toSet(),
                defaultKeybind = optionalString(ft, "default_keybind"),
            )
        }

        val alphaMixins = tables["alpha_mixins"]?.let { alpha ->
            AlphaMixinMetadata(
                targets = optionalStringList(alpha, "targets"),
                mcVersion = requireString(alpha, "mc_version", "alpha_mixins"),
                corePr = requireString(alpha, "core_pr", "alpha_mixins"),
                mixinConfig = requireString(alpha, "mixin_config", "alpha_mixins"),
            )
        }

        return ModuleManifest(
            id = id,
            name = name,
            version = version,
            sdkVersion = sdkVersion,
            repository = repository,
            license = license,
            entrypoint = entrypoint,
            supportedMcVersions = supportedMcVersions,
            dependencies = dependencies,
            exportedPackages = exportedPackages,
            permissions = PermissionManifest(
                httpDomains = httpDomains,
                websocketDomains = websocketDomains,
                clipboard = clipboard,
                chat = chat,
            ),
            features = features,
            alphaMixins = alphaMixins,
        )
    }

    private fun inferCategory(featureId: String): String = when {
        featureId.startsWith("dungeon.") -> "DUNGEONS"
        featureId.startsWith("kuudra.") -> "KUUDRA"
        featureId.startsWith("slayer.") -> "SLAYERS"
        featureId.startsWith("auction.") || featureId.startsWith("economy.") || featureId.startsWith("hud.") -> "ECONOMY_HUD"
        featureId.startsWith("farming.") -> "FARMING"
        featureId.startsWith("mining.") -> "MINING"
        else -> "GENERAL"
    }

    private fun stripComment(line: String): String {
        var inString = false
        var escaped = false
        for (i in line.indices) {
            val ch = line[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (ch == '#' && !inString) {
                return line.substring(0, i)
            }
        }
        return line
    }

    private fun findAssignmentEquals(line: String): Int {
        var inString = false
        for (i in line.indices) {
            val ch = line[i]
            if (ch == '"') inString = !inString
            if (ch == '=' && !inString) return i
        }
        return -1
    }

    private fun unquoteKey(rawKey: String): String =
        if (rawKey.startsWith("\"") && rawKey.endsWith("\"") && rawKey.length >= 2) {
            rawKey.substring(1, rawKey.length - 1)
        } else {
            rawKey
        }

    private fun bracketDepth(text: String): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (ch in text) {
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '[') depth++
                else if (ch == ']') depth--
            }
        }
        return depth
    }

    private fun isQuotedString(raw: String): Boolean {
        if (raw.length < 2 || raw.first() != '"' || raw.last() != '"') return false
        var escaped = false
        for (i in 1 until raw.length - 1) {
            val ch = raw[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\') {
                escaped = true
                continue
            }
            if (ch == '"') return false
        }
        return !escaped
    }

    private fun parseValue(raw: String, lineNo: Int): Any {
        return when {
            isQuotedString(raw) -> unescapeString(raw.substring(1, raw.length - 1))
            raw == "true" -> true
            raw == "false" -> false
            raw.startsWith("[") && raw.endsWith("]") -> parseArray(raw.substring(1, raw.length - 1), lineNo)
            raw.toLongOrNull() != null -> raw.toLong()
            else -> throw ManifestParseException("Line $lineNo: Invalid TOML value '$raw'")
        }
    }

    private fun parseArray(inner: String, lineNo: Int): List<Any> {
        val trimmed = inner.trim()
        if (trimmed.isEmpty()) return emptyList()
        val items = mutableListOf<Any>()
        val current = StringBuilder()
        var inString = false
        var escaped = false
        var nestedBrackets = 0
        for (ch in trimmed) {
            if (escaped) {
                current.append(ch)
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                current.append(ch)
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                current.append(ch)
                continue
            }
            if (!inString) {
                if (ch == '[') nestedBrackets++
                else if (ch == ']') nestedBrackets--
            }
            if (ch == ',' && !inString && nestedBrackets == 0) {
                val token = current.toString().trim()
                if (token.isNotEmpty()) items.add(parseValue(token, lineNo))
                current.setLength(0)
            } else {
                current.append(ch)
            }
        }
        val last = current.toString().trim()
        if (last.isNotEmpty()) items.add(parseValue(last, lineNo))
        return items
    }

    private fun unescapeString(s: String): String =
        s.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\n", "\n").replace("\\t", "\t")

    private fun requireString(table: Map<String, Any>, key: String, section: String): String =
        table[key] as? String
            ?: throw ManifestParseException("Missing required string '$key' in [$section]")

    private fun optionalString(table: Map<String, Any>, key: String): String? =
        table[key] as? String

    private fun optionalStringList(table: Map<String, Any>, key: String): List<String> {
        val raw = table[key] ?: return emptyList()
        val list = raw as? List<*> ?: throw ManifestParseException("Expected array for '$key'")
        return list.map { item ->
            item as? String ?: throw ManifestParseException("Expected string elements in '$key'")
        }
    }
}
