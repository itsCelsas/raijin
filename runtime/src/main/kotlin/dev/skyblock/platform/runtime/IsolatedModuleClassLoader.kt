package dev.skyblock.platform.runtime

import java.net.URL
import java.net.URLClassLoader

/**
 * Exported package wiring from a loaded shared library module.
 */
data class ExportedLibraryBinding(
    val libraryId: String,
    val exportedPackages: List<String>,
    val classLoader: IsolatedModuleClassLoader,
) {
    fun exportsClass(className: String): Boolean {
        val pkg = className.substringBeforeLast('.', missingDelimiterValue = "")
        return exportedPackages.any { exported ->
            if (exported.endsWith(".*")) {
                val prefix = exported.removeSuffix(".*")
                pkg == prefix || pkg.startsWith("$prefix.")
            } else {
                pkg == exported
            }
        }
    }
}

/**
 * Child-first isolated, reloadable ClassLoader for sandboxed modules.
 * Delegates only to:
 * 1. An allowlisted subset of JDK + Kotlin stdlib classes.
 * 2. The version-independent platform SDK (`dev.skyblock.platform.sdk.*`).
 * 3. Explicit exported packages of declared library module dependencies.
 */
class IsolatedModuleClassLoader(
    val moduleId: String,
    urls: Array<URL>,
    private val hostParent: ClassLoader,
    private val libraryBindings: List<ExportedLibraryBinding> = emptyList(),
) : URLClassLoader("sb-module-$moduleId", urls, null) {

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        synchronized(getClassLoadingLock(name)) {
            // 1. Already loaded in this loader
            findLoadedClass(name)?.let { loaded ->
                if (resolve) resolveClass(loaded)
                return loaded
            }

            // 2. Platform SDK classes always come from host parent so interfaces match
            if (name.startsWith("dev.skyblock.platform.sdk.")) {
                val cls = hostParent.loadClass(name)
                if (resolve) resolveClass(cls)
                return cls
            }

            // 3. Explicit exported packages of declared shared library dependencies
            for (binding in libraryBindings) {
                if (binding.exportsClass(name)) {
                    val cls = binding.classLoader.loadExportedClass(name)
                    if (resolve) resolveClass(cls)
                    return cls
                }
            }

            // 4. Child-first for module's own classes and bundled third-party dependencies
            if (!isJdkOrKotlinNamespace(name)) {
                try {
                    val own = findClass(name)
                    if (resolve) resolveClass(own)
                    return own
                } catch (_: ClassNotFoundException) {
                    // Fall through to strict allowlist check
                }
            }

            // 5. Strict JDK / Kotlin stdlib allowlist delegation
            if (isAllowedHostClass(name)) {
                val cls = hostParent.loadClass(name)
                if (resolve) resolveClass(cls)
                return cls
            }

            throw ClassNotFoundException("Sandbox ClassLoader blocked access to '$name' for module '$moduleId'")
        }
    }

    override fun getResource(name: String): URL? {
        if (name.lowercase().endsWith(".class") || name.contains("..")) return null
        return findResource(name)
    }

    override fun getResources(name: String): java.util.Enumeration<URL> {
        if (name.lowercase().endsWith(".class") || name.contains("..")) {
            return java.util.Collections.emptyEnumeration()
        }
        return findResources(name)
    }

    override fun getResourceAsStream(name: String): java.io.InputStream? {
        val url = getResource(name) ?: return null
        return runCatching { url.openStream() }.getOrNull()
    }

    internal fun loadExportedClass(name: String): Class<*> = loadClass(name, false)

    private fun isJdkOrKotlinNamespace(name: String): Boolean =
        name.startsWith("java.") ||
            name.startsWith("javax.") ||
            name.startsWith("jdk.") ||
            name.startsWith("sun.") ||
            name.startsWith("kotlin.")

    private fun isAllowedHostClass(name: String): Boolean {
        if (ALLOWED_INDY_BOOTSTRAP_CLASSES.contains(name)) return true
        if (ALLOWED_KOTLIN_IO_CLASSES.contains(name)) return true
        if (BLOCKED_EXACT_CLASSES.contains(name)) return false
        if (BLOCKED_PREFIXES.any { name.startsWith(it) }) return false
        return ALLOWED_PREFIXES.any { name.startsWith(it) }
    }

    companion object {
        init {
            registerAsParallelCapable()
        }

        // Required by the JVM to link compiler-generated invokedynamic (lambdas, string concat, records).
        // Direct user calls to MethodHandles.lookup() / VarHandle are rejected statically by BytecodeSandboxVerifier.
        private val ALLOWED_INDY_BOOTSTRAP_CLASSES = setOf(
            "java.lang.invoke.LambdaMetafactory",
            "java.lang.invoke.StringConcatFactory",
            "java.lang.invoke.CallSite",
            "java.lang.invoke.MethodHandle",
            "java.lang.invoke.MethodType",
            "java.lang.invoke.MethodHandles\$Lookup",
            "java.lang.runtime.ObjectMethods",
            "java.lang.runtime.SwitchBootstraps",
        )

        private val ALLOWED_KOTLIN_IO_CLASSES = setOf(
            "kotlin.io.CloseableKt",
            "kotlin.io.ByteStreamsKt",
            "kotlin.io.TextStreamsKt",
        )

        private val ALLOWED_PREFIXES = listOf(
            "java.lang.",
            "java.util.",
            "java.math.",
            "java.time.",
            "java.text.",
            "java.nio.charset.",
            "java.nio.ByteBuffer",
            "java.io.ByteArray",
            "java.io.InputStream",
            "java.io.OutputStream",
            "java.io.Reader",
            "java.io.Writer",
            "java.io.StringReader",
            "java.io.StringWriter",
            "java.io.IOException",
            "java.io.Serializable",
            "java.io.Closeable",
            "kotlin.",
        )

        private val BLOCKED_PREFIXES = listOf(
            "java.lang.reflect.",
            "java.lang.invoke.",
            "java.lang.instrument.",
            "java.lang.management.",
            "java.lang.foreign.",
            "java.lang.classfile.",
            "java.lang.ref.Cleaner\$",
            "java.lang.StackWalker\$",
            "java.lang.Thread\$",
            "java.lang.ThreadLocal\$",
            "java.lang.ProcessBuilder\$",
            "java.lang.ProcessHandle\$",
            "java.lang.Module\$",
            "java.lang.ModuleLayer\$",
            "java.lang.module.",
            "java.lang.ClassValue\$",
            "java.lang.ScopedValue\$",
            "java.nio.file.",
            "java.nio.channels.",
            "java.net.",
            "javax.net.",
            "javax.xml.",
            "javax.naming.",
            "javax.script.",
            "javax.sql.",
            "java.sql.",
            "java.util.logging.",
            "java.util.prefs.",
            "java.util.Formatter\$",
            "java.util.ServiceLoader\$",
            "java.util.ResourceBundle\$",
            "java.util.zip.ZipFile\$",
            "java.util.zip.ZipInputStream\$",
            "java.util.zip.GZIPInputStream\$",
            "java.util.zip.Inflater\$",
            "java.util.zip.InflaterInputStream\$",
            "java.util.zip.Deflater\$",
            "java.util.zip.DeflaterInputStream\$",
            "java.util.jar.JarFile\$",
            "java.util.jar.JarInputStream\$",
            "java.util.concurrent.CompletableFuture\$",
            "java.util.concurrent.SubmissionPublisher\$",
            "java.util.concurrent.StructuredTaskScope\$",
            "java.io.ObjectInputStream",
            "java.io.ObjectOutputStream",
            "java.io.ObjectInputFilter",
            "kotlin.io.",
            "kotlin.reflect.",
            "sun.",
            "jdk.",
            "net.minecraft.",
            "com.mojang.",
            "io.netty.",
            "net.fabricmc.",
            "org.spongepowered.",
        )

        private val BLOCKED_EXACT_CLASSES = setOf(
            "java.lang.Runtime",
            "java.lang.Process",
            "java.lang.ProcessBuilder",
            "java.lang.ProcessHandle",
            "java.lang.ProcessHandle\$Info",
            "java.lang.ClassLoader",
            "java.lang.Module",
            "java.lang.ModuleLayer",
            "java.lang.ClassValue",
            "java.lang.ScopedValue",
            "java.lang.StackWalker",
            "java.lang.Thread",
            "java.lang.ThreadGroup",
            "java.lang.ThreadLocal",
            "java.lang.InheritableThreadLocal",
            "java.lang.ref.Cleaner",
            "java.util.Timer",
            "java.util.Formatter",
            "java.util.ServiceLoader",
            "java.util.ResourceBundle",
            "java.util.zip.ZipFile",
            "java.util.zip.ZipInputStream",
            "java.util.zip.GZIPInputStream",
            "java.util.zip.Inflater",
            "java.util.zip.InflaterInputStream",
            "java.util.zip.Deflater",
            "java.util.zip.DeflaterInputStream",
            "java.util.jar.JarFile",
            "java.util.jar.JarInputStream",
            "java.util.stream.StreamSupport",
            "java.util.concurrent.Executors",
            "java.util.concurrent.ThreadPoolExecutor",
            "java.util.concurrent.ScheduledThreadPoolExecutor",
            "java.util.concurrent.ForkJoinPool",
            "java.util.concurrent.ForkJoinTask",
            "java.util.concurrent.RecursiveTask",
            "java.util.concurrent.RecursiveAction",
            "java.util.concurrent.CountedCompleter",
            "java.util.concurrent.CompletableFuture",
            "java.util.concurrent.SubmissionPublisher",
            "java.util.concurrent.StructuredTaskScope",
        )
    }
}
