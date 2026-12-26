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

        if (Files.isDirectory(archivePath)) {
            Files.walk(archivePath).use { stream ->
                stream
                    .filter { Files.isRegularFile(it) && it.toString().endsWith(".class") }
                    .forEach { classFile ->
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
                        jar.getInputStream(entry).use { input ->
                            violations.addAll(scanClassBytes(entry.name, input.readAllBytes()))
                        }
                    }
                }
            }
        }

        return SandboxVerificationResult(scannedClasses = scanned, violations = violations)
    }

    fun verifyClassBytes(entryName: String, classBytes: ByteArray): SandboxVerificationResult {
        val violations = scanClassBytes(entryName, classBytes)
        return SandboxVerificationResult(scannedClasses = 1, violations = violations)
    }

    private fun scanClassBytes(entryName: String, bytes: ByteArray): List<SandboxViolation> {
        val violations = mutableListOf<SandboxViolation>()
        val reader = ClassReader(bytes)

        var currentClassName = entryName.removeSuffix(".class").replace('/', '.')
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

                    override fun visitLineNumber(line: Int, start: Label) {
                        currentLine = line
                    }

                    override fun visitTypeInsn(opcode: Int, type: String) {
                        val t = if (type.startsWith("[")) Type.getType(type) else Type.getObjectType(type)
                        checkType(t, name, currentLine)
                    }

                    override fun visitFieldInsn(opcode: Int, owner: String, fieldName: String, desc: String) {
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
                        reportIfForbidden(name, currentLine, owner, methodName)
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
                        val visited = java.util.IdentityHashMap<Any, Boolean>()
                        inspectBootstrapArg(bootstrapMethodHandle, visited)
                        checkType(Type.getMethodType(desc), name, currentLine)
                        for (arg in bootstrapMethodArguments) {
                            inspectBootstrapArg(arg, visited)
                        }
                    }

                    override fun visitLdcInsn(value: Any?) {
                        inspectBootstrapArg(value)
                    }

                    override fun visitMultiANewArrayInsn(descriptor: String, numDimensions: Int) {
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
            owner.startsWith("jdk/internal/reflect/")
        ) {
            return "Reflection APIs are blocked by the sandbox" to "Use typed SDK interfaces instead of reflection."
        }
        if (owner == "java/lang/Class" && member in FORBIDDEN_CLASS_METHODS) {
            return "Reflective Class.$member access is blocked by the sandbox" to "Use direct SDK types instead of reflective Class inspection."
        }
        if (owner.startsWith("java/lang/invoke/") && owner !in allowedBootstrapOwners) {
            return "MethodHandles/VarHandles are blocked by the sandbox" to "Remove MethodHandles usage; use normal Kotlin/Java calls."
        }
        if (owner == "sun/misc/Unsafe" || owner.startsWith("jdk/internal/misc/Unsafe") || owner.startsWith("java/lang/foreign/")) {
            return "Unsafe / native memory access is blocked by the sandbox" to "Use managed SDK APIs instead of Unsafe."
        }
        if (owner.startsWith("java/lang/instrument/") || owner.startsWith("java/lang/management/") || owner.startsWith("javax/script/")) {
            return "JVM instrumentation and scripting engines are blocked" to "Remove JVM management or scripting calls."
        }

        // Process & Runtime execution
        if (owner == "java/lang/ProcessBuilder" ||
            owner == "java/lang/Process" ||
            owner == "java/lang/ProcessHandle" ||
            owner.startsWith("java/lang/ProcessHandle\$") ||
            owner == "java/lang/Runtime"
        ) {
            return "OS process execution is blocked by the sandbox" to "Sandboxed modules cannot spawn or control OS processes."
        }
        if (owner == "java/lang/System" && member in FORBIDDEN_SYSTEM_METHODS) {
            return "System.$member is blocked by the sandbox" to "Use sdk.storage or host APIs instead of System.$member."
        }

        // Raw filesystem, archive IO, logging file handlers, SPI loaders, & stack walking
        if (owner.startsWith("java/nio/file/") ||
            owner == "java/io/File" ||
            owner.startsWith("java/io/File") ||
            owner == "java/io/RandomAccessFile" ||
            owner.startsWith("java/nio/channels/") ||
            owner == "java/util/Formatter" ||
            owner.startsWith("java/util/Formatter\$") ||
            owner == "java/util/zip/ZipFile" ||
            owner.startsWith("java/util/zip/ZipFile\$") ||
            owner == "java/util/jar/JarFile" ||
            owner.startsWith("java/util/jar/JarFile\$") ||
            owner.startsWith("java/util/logging/")
        ) {
            val fix = when {
                owner == "java/nio/file/Files" && member == "readString" -> "sdk.storage.readText(\"file.json\")"
                owner == "java/nio/file/Files" && member == "writeString" -> "sdk.storage.writeText(\"file.json\", data)"
                else -> "sdk.storage.readText(...) / sdk.storage.writeText(...)"
            }
            return "Raw filesystem IO is blocked by the sandbox" to fix
        }
        if (owner == "java/util/ServiceLoader" ||
            owner.startsWith("java/util/ServiceLoader\$") ||
            owner == "java/lang/StackWalker" ||
            owner.startsWith("java/lang/StackWalker\$")
        ) {
            return "Host classloader SPI loading and stack walking are blocked by the sandbox" to "Use typed SDK interfaces instead of ServiceLoader or StackWalker."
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

        // ClassLoaders & Threads
        if (owner == "java/lang/ClassLoader" || owner.endsWith("ClassLoader")) {
            return "Custom ClassLoader creation is blocked by the sandbox" to "Use declared shared library dependencies in module.toml."
        }
        if (owner == "java/lang/Thread" ||
            owner == "java/lang/ThreadGroup" ||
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
            owner.startsWith("java/util/concurrent/SubmissionPublisher\$")
        ) {
            return "Raw thread and executor creation is blocked by the sandbox" to "Use sdk.scheduler.runAsync(...) or sdk.scheduler.runRepeatingTicks(...)."
        }

        return null
    }

    companion object {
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
            "newInstance",
        )

        private val FORBIDDEN_SYSTEM_METHODS = setOf(
            "exit",
            "halt",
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
