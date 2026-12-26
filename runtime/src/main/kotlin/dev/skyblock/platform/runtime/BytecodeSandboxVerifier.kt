package dev.skyblock.platform.runtime

import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.Handle
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile

data class SandboxViolation(
    val className: String,
    val methodName: String,
    val sourceFile: String?,
    val lineNumber: Int?,
    val forbiddenApi: String,
    val reason: String,
    val suggestedFix: String,
) {
    val locationLabel: String
        get() = buildString {
            append(sourceFile ?: className.substringAfterLast('.'))
            if (lineNumber != null) append(":$lineNumber")
        }
}

data class SandboxVerificationResult(
    val scannedClasses: Int,
    val violations: List<SandboxViolation>,
) {
    val passed: Boolean get() = violations.isEmpty()
}

/**
 * Static ASM bytecode verifier enforcing the platform sandbox on every class file
 * inside a module archive or directory, including bundled third-party dependencies.
 */
class BytecodeSandboxVerifier {

    private val allowedBootstrapOwners = setOf(
        "java/lang/invoke/LambdaMetafactory",
        "java/lang/invoke/StringConcatFactory",
        "java/lang/runtime/ObjectMethods",
        "java/lang/runtime/SwitchBootstraps",
    )

    private val allowedBootstrapSignatureOwners = setOf(
        "java/lang/invoke/MethodHandles\$Lookup",
        "java/lang/invoke/MethodType",
        "java/lang/invoke/MethodHandle",
        "java/lang/invoke/CallSite",
    )

    fun verifyArchive(archivePath: Path): SandboxVerificationResult {
        val violations = mutableListOf<SandboxViolation>()
        var scanned = 0
        var totalBytesRead = 0L

        if (Files.isDirectory(archivePath)) {
            Files.walk(archivePath).use { stream ->
                stream
                    .filter { Files.isRegularFile(it) && it.toString().endsWith(".class") }
                    .forEach { classFile ->
                        val size = Files.size(classFile)
                        if (size > MAX_CLASS_ENTRY_BYTES) {
                            throw IllegalArgumentException(
                                "Class file '$classFile' exceeds max allowed size ($size > $MAX_CLASS_ENTRY_BYTES bytes)"
                            )
                        }
                        totalBytesRead += size
                        if (totalBytesRead > MAX_TOTAL_ARCHIVE_BYTES) {
                            throw IllegalArgumentException(
                                "Archive decompressed class bytes exceed limit ($totalBytesRead > $MAX_TOTAL_ARCHIVE_BYTES bytes)"
                            )
                        }
                        scanned++
                        val rel = archivePath.relativize(classFile).toString()
                        violations.addAll(scanClassBytes(rel, Files.readAllBytes(classFile)))
                    }
            }
        } else {
            JarFile(archivePath.toFile()).use { jar ->
                val entries = jar.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (!entry.isDirectory && entry.name.endsWith(".class")) {
                        // Skip module-info.class
                        if (entry.name == "module-info.class" || entry.name.endsWith("/module-info.class")) continue
                        scanned++
                        val bytes = jar.getInputStream(entry).use { input ->
                            readBoundedClassBytes(entry.name, input, MAX_CLASS_ENTRY_BYTES, MAX_TOTAL_ARCHIVE_BYTES - totalBytesRead)
                        }
                        totalBytesRead += bytes.size
                        violations.addAll(scanClassBytes(entry.name, bytes))
                    }
                }
            }
        }

        return SandboxVerificationResult(scannedClasses = scanned, violations = violations)
    }

    private fun readBoundedClassBytes(
        entryName: String,
        input: java.io.InputStream,
        maxEntryBytes: Int,
        remainingArchiveBytes: Long,
    ): ByteArray {
        val cap = minOf(maxEntryBytes.toLong(), remainingArchiveBytes).coerceAtLeast(0L).toInt()
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > cap) {
                throw IllegalArgumentException(
                    "Class entry '$entryName' exceeded decompressed byte cap ($cap bytes; possible zip bomb)"
                )
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun verifyClassBytes(entryName: String, classBytes: ByteArray): SandboxVerificationResult {
        val violations = scanClassBytes(entryName, classBytes)
        return SandboxVerificationResult(scannedClasses = 1, violations = violations)
    }

    private fun scanClassBytes(entryName: String, bytes: ByteArray): List<SandboxViolation> {
        val violations = mutableListOf<SandboxViolation>()
        val reader = ClassReader(bytes)

        var currentClassName = entryName.removeSuffix(".class").replace('/', '.')
        var currentClassInternalName = entryName.removeSuffix(".class")
        var currentSourceFile: String? = null

        fun reportIfForbidden(
            methodName: String,
            lineNumber: Int?,
            internalOwner: String,
            memberName: String? = null,
        ): Boolean {
            val match = matchForbiddenOwner(internalOwner, memberName) ?: return false
            val apiLabel = if (memberName != null) "$internalOwner.$memberName" else internalOwner
            val alreadyReported = violations.any {
                it.className == currentClassName &&
                    it.methodName == methodName &&
                    it.lineNumber == lineNumber &&
                    (it.forbiddenApi == apiLabel || it.forbiddenApi.startsWith("$internalOwner."))
            }
            if (!alreadyReported) {
                violations.add(
                    SandboxViolation(
                        className = currentClassName,
                        methodName = methodName,
                        sourceFile = currentSourceFile,
                        lineNumber = lineNumber,
                        forbiddenApi = apiLabel,
                        reason = match.first,
                        suggestedFix = match.second,
                    )
                )
            }
            return true
        }

        fun checkType(
            type: Type,
            methodName: String,
            lineNumber: Int?,
            allowBootstrapSignatureTypes: Boolean = false,
        ) {
            when (type.sort) {
                Type.OBJECT -> {
                    if (!allowBootstrapSignatureTypes || type.internalName !in allowedBootstrapSignatureOwners) {
                        reportIfForbidden(methodName, lineNumber, type.internalName)
                    }
                }
                Type.ARRAY -> checkType(type.elementType, methodName, lineNumber, allowBootstrapSignatureTypes)
                Type.METHOD -> {
                    checkType(type.returnType, methodName, lineNumber, allowBootstrapSignatureTypes)
                    type.argumentTypes.forEach { checkType(it, methodName, lineNumber, allowBootstrapSignatureTypes) }
                }
            }
        }

        val visitor = object : ClassVisitor(Opcodes.ASM9) {
            override fun visit(
                version: Int,
                access: Int,
                name: String,
                signature: String?,
                superName: String?,
                interfaces: Array<out String>?,
            ) {
                currentClassName = name.replace('/', '.')
                currentClassInternalName = name
                if (superName != null) reportIfForbidden("<class>", null, superName)
                interfaces?.forEach { reportIfForbidden("<class>", null, it) }
            }

            override fun visitSource(source: String?, debug: String?) {
                currentSourceFile = source
            }

            override fun visitAnnotation(descriptor: String, visible: Boolean): AnnotationVisitor? {
                checkType(Type.getType(descriptor), "<class>", null)
                return null
            }

            override fun visitField(
                access: Int,
                name: String,
                descriptor: String,
                signature: String?,
                value: Any?,
            ): FieldVisitor? {
                checkType(Type.getType(descriptor), "<field:$name>", null)
                return null
            }

            override fun visitMethod(
                access: Int,
                name: String,
                descriptor: String,
                signature: String?,
                exceptions: Array<out String>?,
            ): MethodVisitor {
                checkType(Type.getMethodType(descriptor), name, null)
                exceptions?.forEach { reportIfForbidden(name, null, it) }

                return object : MethodVisitor(Opcodes.ASM9) {
                    private var currentLine: Int? = null
                    private var prevLdcClassInternal: String? = null
                    private var prevLdcResourcePath: String? = null

                    private fun resetOwnResourcePattern() {
                        prevLdcClassInternal = null
                        prevLdcResourcePath = null
                    }

                    override fun visitLineNumber(line: Int, start: Label) {
                        currentLine = line
                    }

                    override fun visitLabel(label: Label) = resetOwnResourcePattern()
                    override fun visitFrame(
                        type: Int,
                        numLocal: Int,
                        local: Array<out Any>?,
                        numStack: Int,
                        stack: Array<out Any>?,
                    ) = resetOwnResourcePattern()

                    override fun visitInsn(opcode: Int) = resetOwnResourcePattern()
                    override fun visitIntInsn(opcode: Int, operand: Int) = resetOwnResourcePattern()
                    override fun visitVarInsn(opcode: Int, varIndex: Int) = resetOwnResourcePattern()
                    override fun visitJumpInsn(opcode: Int, label: Label) = resetOwnResourcePattern()
                    override fun visitIincInsn(varIndex: Int, increment: Int) = resetOwnResourcePattern()
                    override fun visitTableSwitchInsn(min: Int, max: Int, dflt: Label, vararg labels: Label) = resetOwnResourcePattern()
                    override fun visitLookupSwitchInsn(dflt: Label, keys: IntArray, labels: Array<out Label>) = resetOwnResourcePattern()

                    override fun visitTypeInsn(opcode: Int, type: String) {
                        resetOwnResourcePattern()
                        val t = if (type.startsWith("[")) Type.getType(type) else Type.getObjectType(type)
                        checkType(t, name, currentLine)
                    }

                    override fun visitFieldInsn(opcode: Int, owner: String, fieldName: String, desc: String) {
                        resetOwnResourcePattern()
                        reportIfForbidden(name, currentLine, owner, fieldName)
                        checkType(Type.getType(desc), name, currentLine)
                    }

                    override fun visitMethodInsn(
                        opcode: Int,
                        owner: String,
                        methodName: String,
                        desc: String,
                        isInterface: Boolean,
                    ) {
                        val isSafeOwnAssetStream = owner == "java/lang/Class" &&
                            methodName == "getResourceAsStream" &&
                            prevLdcClassInternal == currentClassInternalName &&
                            prevLdcResourcePath != null &&
                            !prevLdcResourcePath!!.contains("..") &&
                            !prevLdcResourcePath!!.lowercase().endsWith(".class")
                        resetOwnResourcePattern()
                        if (!isSafeOwnAssetStream) {
                            reportIfForbidden(name, currentLine, owner, methodName)
                        }
                        checkType(Type.getMethodType(desc), name, currentLine)
                    }

                    private fun inspectBootstrapArg(
                        arg: Any?,
                        visited: java.util.IdentityHashMap<Any, Boolean> = java.util.IdentityHashMap(),
                    ) {
                        if (arg == null) return
                        when (arg) {
                            is Handle -> {
                                val isAllowedBootstrap = arg.owner in allowedBootstrapOwners
                                if (!isAllowedBootstrap) {
                                    reportIfForbidden(name, currentLine, arg.owner, arg.name)
                                }
                                if (arg.desc.startsWith("(")) {
                                    checkType(Type.getMethodType(arg.desc), name, currentLine, allowBootstrapSignatureTypes = isAllowedBootstrap)
                                } else {
                                    checkType(Type.getType(arg.desc), name, currentLine, allowBootstrapSignatureTypes = isAllowedBootstrap)
                                }
                            }
                            is Type -> checkType(arg, name, currentLine)
                            is org.objectweb.asm.ConstantDynamic -> {
                                if (visited.put(arg, java.lang.Boolean.TRUE) != null) return
                                checkType(Type.getType(arg.descriptor), name, currentLine)
                                inspectBootstrapArg(arg.bootstrapMethod, visited)
                                for (i in 0 until arg.bootstrapMethodArgumentCount) {
                                    inspectBootstrapArg(arg.getBootstrapMethodArgument(i), visited)
                                }
                            }
                        }
                    }

                    override fun visitInvokeDynamicInsn(
                        indName: String,
                        desc: String,
                        bootstrapMethodHandle: Handle,
                        vararg bootstrapMethodArguments: Any,
                    ) {
                        resetOwnResourcePattern()
                        val visited = java.util.IdentityHashMap<Any, Boolean>()
                        inspectBootstrapArg(bootstrapMethodHandle, visited)
                        checkType(Type.getMethodType(desc), name, currentLine)
                        for (arg in bootstrapMethodArguments) {
                            inspectBootstrapArg(arg, visited)
                        }
                    }

                    override fun visitLdcInsn(value: Any?) {
                        when {
                            value is Type && value.sort == Type.OBJECT && value.internalName == currentClassInternalName -> {
                                prevLdcClassInternal = value.internalName
                                prevLdcResourcePath = null
                            }
                            value is String && prevLdcClassInternal == currentClassInternalName && prevLdcResourcePath == null -> {
                                prevLdcResourcePath = value
                            }
                            else -> resetOwnResourcePattern()
                        }
                        inspectBootstrapArg(value)
                    }

                    override fun visitMultiANewArrayInsn(descriptor: String, numDimensions: Int) {
                        resetOwnResourcePattern()
                        checkType(Type.getType(descriptor), name, currentLine)
                    }

                    override fun visitTryCatchBlock(start: Label, end: Label, handler: Label, type: String?) {
                        if (type != null) reportIfForbidden(name, currentLine, type)
                    }
                }
            }
        }

        reader.accept(visitor, 0)
        return violations
    }

    private fun matchForbiddenOwner(owner: String, member: String?): Pair<String, String>? {
        // Reflection & Unsafe & Instrumentation
        if (owner.startsWith("java/lang/reflect/") ||
            owner.startsWith("sun/reflect/") ||
            owner.startsWith("jdk/internal/reflect/") ||
            owner.startsWith("kotlin/reflect/")
        ) {
            return "Reflection APIs are blocked by the sandbox" to "Use typed SDK interfaces instead of reflection."
        }
        if (owner == "java/lang/Class" && member in FORBIDDEN_CLASS_METHODS) {
            return "Reflective Class.$member access is blocked by the sandbox" to "Use direct SDK types instead of reflective Class inspection."
        }
        if (owner == "java/lang/Module" ||
            owner.startsWith("java/lang/Module\$") ||
            owner == "java/lang/ModuleLayer" ||
            owner.startsWith("java/lang/ModuleLayer\$") ||
            owner.startsWith("java/lang/module/")
        ) {
            return "JVM Module/ModuleLayer inspection is blocked by the sandbox" to "Use typed SDK interfaces instead of Module/ModuleLayer."
        }
        if (owner == "java/lang/ClassValue" ||
            owner.startsWith("java/lang/ClassValue\$") ||
            owner == "java/lang/ScopedValue" ||
            owner.startsWith("java/lang/ScopedValue\$")
        ) {
            return "ClassValue and ScopedValue are blocked by the sandbox" to "Store state on module/feature instances cleared in onDisable/onUnload."
        }
        if (owner.startsWith("java/lang/invoke/") && owner !in allowedBootstrapOwners) {
            return "MethodHandles/VarHandles are blocked by the sandbox" to "Remove MethodHandles usage; use normal Kotlin/Java calls."
        }
        if (owner == "sun/misc/Unsafe" ||
            owner.startsWith("jdk/internal/misc/Unsafe") ||
            owner.startsWith("java/lang/foreign/") ||
            owner.startsWith("java/lang/classfile/")
        ) {
            return "Unsafe, native memory, and ClassFile APIs are blocked by the sandbox" to "Use managed SDK APIs instead."
        }
        if (owner.startsWith("java/lang/instrument/") ||
            owner.startsWith("java/lang/management/") ||
            owner.startsWith("javax/script/") ||
            owner.startsWith("javax/xml/") ||
            owner.startsWith("javax/naming/") ||
            owner.startsWith("javax/sql/") ||
            owner.startsWith("java/sql/")
        ) {
            return "JVM instrumentation, scripting, JNDI, and XML/SQL engines are blocked" to "Remove JVM management, JNDI, XML, or scripting calls."
        }

        // Process & Runtime execution
        if (owner == "java/lang/ProcessBuilder" ||
            owner.startsWith("java/lang/ProcessBuilder\$") ||
            owner == "java/lang/Process" ||
            owner == "java/lang/ProcessHandle" ||
            owner.startsWith("java/lang/ProcessHandle\$") ||
            owner == "java/lang/Runtime"
        ) {
            return "OS process execution is blocked by the sandbox" to "Sandboxed modules cannot spawn or control OS processes."
        }
        if (owner == "java/lang/System" && (member in FORBIDDEN_SYSTEM_METHODS || member in FORBIDDEN_SYSTEM_FIELDS)) {
            return "System.$member is blocked by the sandbox" to "Use sdk.storage, sdk.chat, or module logging instead of System.$member."
        }
        if ((owner == "java/util/TimeZone" || owner == "java/util/Locale") && member == "setDefault") {
            return "Mutating global JVM $owner.setDefault is blocked by the sandbox" to "Pass explicit Locale/TimeZone instances locally instead."
        }
        if (owner == "java/nio/ByteBuffer" && member == "allocateDirect") {
            return "Off-heap ByteBuffer.allocateDirect is blocked by the sandbox" to "Use heap ByteBuffer.allocate(...) instead."
        }

        // Raw filesystem, archive IO, prefs, serialization, console IO, logging file handlers, SPI loaders, & stack walking
        if (owner.startsWith("java/nio/file/") ||
            owner == "java/io/File" ||
            owner.startsWith("java/io/File") ||
            owner == "java/io/RandomAccessFile" ||
            owner == "java/io/ObjectInputStream" ||
            owner.startsWith("java/io/ObjectInputStream\$") ||
            owner == "java/io/ObjectOutputStream" ||
            owner.startsWith("java/io/ObjectOutputStream\$") ||
            owner == "java/io/ObjectInputFilter" ||
            owner.startsWith("java/io/ObjectInputFilter\$") ||
            owner.startsWith("java/nio/channels/") ||
            owner == "java/util/Formatter" ||
            owner.startsWith("java/util/Formatter\$") ||
            owner == "java/util/zip/ZipFile" ||
            owner.startsWith("java/util/zip/ZipFile\$") ||
            owner == "java/util/zip/ZipInputStream" ||
            owner.startsWith("java/util/zip/ZipInputStream\$") ||
            owner == "java/util/zip/GZIPInputStream" ||
            owner.startsWith("java/util/zip/GZIPInputStream\$") ||
            owner == "java/util/zip/Inflater" ||
            owner.startsWith("java/util/zip/Inflater\$") ||
            owner == "java/util/zip/InflaterInputStream" ||
            owner.startsWith("java/util/zip/InflaterInputStream\$") ||
            owner == "java/util/zip/Deflater" ||
            owner.startsWith("java/util/zip/Deflater\$") ||
            owner == "java/util/zip/DeflaterInputStream" ||
            owner.startsWith("java/util/zip/DeflaterInputStream\$") ||
            owner == "java/util/jar/JarFile" ||
            owner.startsWith("java/util/jar/JarFile\$") ||
            owner == "java/util/jar/JarInputStream" ||
            owner.startsWith("java/util/jar/JarInputStream\$") ||
            owner.startsWith("java/util/logging/") ||
            owner.startsWith("java/util/prefs/") ||
            (owner.startsWith("kotlin/io/") && owner !in ALLOWED_KOTLIN_IO_OWNERS)
        ) {
            val fix = when {
                owner == "java/nio/file/Files" && member == "readString" -> "sdk.storage.readText(\"file.json\")"
                owner == "java/nio/file/Files" && member == "writeString" -> "sdk.storage.writeText(\"file.json\", data)"
                else -> "sdk.storage.readText(...) / sdk.storage.writeText(...)"
            }
            return "Raw filesystem, preferences, serialization, or console IO is blocked by the sandbox" to fix
        }
        if (owner == "java/util/ServiceLoader" ||
            owner.startsWith("java/util/ServiceLoader\$") ||
            owner == "java/util/ResourceBundle" ||
            owner.startsWith("java/util/ResourceBundle\$") ||
            owner == "java/lang/StackWalker" ||
            owner.startsWith("java/lang/StackWalker\$")
        ) {
            return "Host classloader SPI loading, ResourceBundle, and stack walking are blocked by the sandbox" to "Use typed SDK interfaces instead of ServiceLoader, ResourceBundle, or StackWalker."
        }

        // Raw network sockets & HTTP
        if (owner.startsWith("java/net/") || owner.startsWith("javax/net/")) {
            return "Raw network access is blocked by the sandbox" to "Declare allowed domain in module.toml and use sdk.http.get(...)"
        }

        // Minecraft internals, auth, session, Netty, Fabric/Mixin
        if (owner.startsWith("net/minecraft/")) {
            return "Direct Minecraft internal access is blocked for standard modules" to "Use sdk.skyblockData, sdk.hooks, or propose a core hook via an alpha PR."
        }
        if (owner.startsWith("com/mojang/authlib/") || owner.startsWith("com/mojang/blaze3d/")) {
            return "Minecraft auth/session and low-level graphics internals are blocked" to "Use sdk render APIs; account/session access is never permitted."
        }
        if (owner.startsWith("io/netty/")) {
            return "Raw Netty packet pipeline access is blocked (vanilla-only legit boundary)" to "Use read-only sdk.skyblockData and sdk.hooks."
        }
        if (owner.startsWith("org/spongepowered/asm/") || owner.startsWith("net/fabricmc/")) {
            return "Raw Mixin and Fabric Loader internals are blocked for standard modules" to "Use host-owned sdk.hooks instead of raw Mixins."
        }

        // ClassLoaders, Threads, Parallel Streams, Structured Concurrency, and ThreadLocal classloader pinning
        if (owner == "java/lang/ClassLoader" || owner.endsWith("ClassLoader")) {
            return "Custom ClassLoader creation is blocked by the sandbox" to "Use declared shared library dependencies in module.toml."
        }
        if (owner == "java/lang/Thread" ||
            owner.startsWith("java/lang/Thread\$") ||
            owner == "java/lang/ThreadGroup" ||
            owner == "java/lang/ThreadLocal" ||
            owner.startsWith("java/lang/ThreadLocal\$") ||
            owner == "java/lang/InheritableThreadLocal" ||
            owner == "java/lang/ref/Cleaner" ||
            owner.startsWith("java/lang/ref/Cleaner\$") ||
            owner == "java/util/Timer" ||
            owner == "java/util/concurrent/Executors" ||
            owner == "java/util/concurrent/ThreadPoolExecutor" ||
            owner == "java/util/concurrent/ScheduledThreadPoolExecutor" ||
            owner == "java/util/concurrent/ForkJoinPool" ||
            owner == "java/util/concurrent/ForkJoinTask" ||
            owner == "java/util/concurrent/RecursiveTask" ||
            owner == "java/util/concurrent/RecursiveAction" ||
            owner == "java/util/concurrent/CountedCompleter" ||
            owner == "java/util/concurrent/CompletableFuture" ||
            owner.startsWith("java/util/concurrent/CompletableFuture\$") ||
            owner == "java/util/concurrent/SubmissionPublisher" ||
            owner.startsWith("java/util/concurrent/SubmissionPublisher\$") ||
            owner == "java/util/concurrent/StructuredTaskScope" ||
            owner.startsWith("java/util/concurrent/StructuredTaskScope\$") ||
            owner == "java/util/stream/StreamSupport"
        ) {
            return "Raw thread, virtual-thread, ThreadLocal, and executor creation is blocked by the sandbox" to "Use sdk.scheduler.runAsync(...) or sdk.scheduler.runRepeatingTicks(...)."
        }
        if ((owner.startsWith("java/util/stream/") && member == "parallel") ||
            (owner.startsWith("java/util/") && member == "parallelStream") ||
            (owner == "java/util/Arrays" && member != null && member.startsWith("parallel"))
        ) {
            return "Parallel stream/array execution on ForkJoinPool.commonPool is blocked by the sandbox" to "Use sequential streams or sdk.scheduler.runAsync(...)."
        }

        return null
    }

    companion object {
        const val MAX_CLASS_ENTRY_BYTES: Int = 8 * 1024 * 1024
        const val MAX_TOTAL_ARCHIVE_BYTES: Long = 64L * 1024 * 1024

        private val ALLOWED_KOTLIN_IO_OWNERS = setOf(
            "kotlin/io/CloseableKt",
            "kotlin/io/ByteStreamsKt",
            "kotlin/io/TextStreamsKt",
        )

        private val FORBIDDEN_CLASS_METHODS = setOf(
            "forName",
            "getDeclaredField",
            "getDeclaredFields",
            "getField",
            "getFields",
            "getDeclaredMethod",
            "getDeclaredMethods",
            "getMethod",
            "getMethods",
            "getDeclaredConstructor",
            "getDeclaredConstructors",
            "getConstructor",
            "getConstructors",
            "getClassLoader",
            "getModule",
            "getResource",
            "getResourceAsStream",
            "getProtectionDomain",
            "getRecordComponents",
            "getNestMembers",
            "getNestHost",
            "getDeclaredClasses",
            "getClasses",
            "getPermittedSubclasses",
            "newInstance",
        )

        private val FORBIDDEN_SYSTEM_FIELDS = setOf(
            "in",
            "out",
            "err",
        )

        private val FORBIDDEN_SYSTEM_METHODS = setOf(
            "exit",
            "halt",
            "gc",
            "runFinalization",
            "getLogger",
            "load",
            "loadLibrary",
            "setSecurityManager",
            "getenv",
            "getProperty",
            "setProperty",
            "getProperties",
            "setProperties",
            "clearProperty",
            "console",
            "setIn",
            "setOut",
            "setErr",
        )
    }
}
