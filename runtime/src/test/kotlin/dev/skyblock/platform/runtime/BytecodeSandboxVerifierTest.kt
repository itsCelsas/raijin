package dev.skyblock.platform.runtime

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class BytecodeSandboxVerifierTest {

    private val verifier = BytecodeSandboxVerifier()

    private fun buildSimpleClass(
        internalName: String,
        superName: String = "java/lang/Object",
        bodyEmitter: (org.objectweb.asm.MethodVisitor) -> Unit,
    ): ByteArray {
        val cw = ClassWriter(ClassWriter.COMPUTE_FRAMES or ClassWriter.COMPUTE_MAXS)
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, internalName, null, superName, null)
        val init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null)
        init.visitCode()
        init.visitVarInsn(Opcodes.ALOAD, 0)
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false)
        init.visitInsn(Opcodes.RETURN)
        init.visitMaxs(0, 0)
        init.visitEnd()

        val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null)
        mv.visitCode()
        bodyEmitter(mv)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(0, 0)
        mv.visitEnd()

        cw.visitEnd()
        return cw.toByteArray()
    }

    private fun writeJar(dir: Path, name: String, entries: Map<String, ByteArray>): Path {
        val jarPath = dir.resolve(name)
        JarOutputStream(jarPath.toFile().outputStream()).use { jos ->
            for ((entryName, bytes) in entries) {
                jos.putNextEntry(JarEntry(entryName))
                jos.write(bytes)
                jos.closeEntry()
            }
        }
        return jarPath
    }

    @Test
    fun `allows clean bytecode using safe JDK and SDK classes`() {
        val cleanBytes = buildSimpleClass("com/acme/CleanFeature") { mv ->
            mv.visitTypeInsn(Opcodes.NEW, "java/lang/StringBuilder")
            mv.visitInsn(Opcodes.DUP)
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/StringBuilder", "<init>", "()V", false)
            mv.visitLdcInsn("ok")
            mv.visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                "java/lang/StringBuilder",
                "append",
                "(Ljava/lang/String;)Ljava/lang/StringBuilder;",
                false,
            )
            mv.visitInsn(Opcodes.POP)
        }

        val result = verifier.verifyClassBytes("com/acme/CleanFeature.class", cleanBytes)
        assertTrue(result.passed, "Expected clean bytecode to pass but got ${result.violations}")
    }

    @Test
    fun `blocks reflection, unsafe, process execution, raw IO, raw sockets, MC auth, Netty, classloaders, and threads`() {
        val cases = listOf(
            "reflection" to buildSimpleClass("com/bad/Refl") { mv ->
                mv.visitLdcInsn(org.objectweb.asm.Type.getObjectType("java/lang/String"))
                mv.visitLdcInsn("value")
                mv.visitMethodInsn(
                    Opcodes.INVOKEVIRTUAL,
                    "java/lang/Class",
                    "getDeclaredField",
                    "(Ljava/lang/String;)Ljava/lang/reflect/Field;",
                    false,
                )
                mv.visitInsn(Opcodes.POP)
            },
            "unsafe" to buildSimpleClass("com/bad/UnsafeUser") { mv ->
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "sun/misc/Unsafe", "getUnsafe", "()Lsun/misc/Unsafe;", false)
                mv.visitInsn(Opcodes.POP)
            },
            "processBuilder" to buildSimpleClass("com/bad/Exec") { mv ->
                mv.visitTypeInsn(Opcodes.NEW, "java/lang/ProcessBuilder")
                mv.visitInsn(Opcodes.POP)
            },
            "filesReadString" to buildSimpleClass("com/bad/RawIo") { mv ->
                mv.visitInsn(Opcodes.ACONST_NULL)
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    "java/nio/file/Files",
                    "readString",
                    "(Ljava/nio/file/Path;)Ljava/lang/String;",
                    false,
                )
                mv.visitInsn(Opcodes.POP)
            },
            "rawSocket" to buildSimpleClass("com/bad/RawNet") { mv ->
                mv.visitTypeInsn(Opcodes.NEW, "java/net/Socket")
                mv.visitInsn(Opcodes.POP)
            },
            "mcAuth" to buildSimpleClass("com/bad/TokenStealer") { mv ->
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    "net/minecraft/client/Minecraft",
                    "getInstance",
                    "()Lnet/minecraft/client/Minecraft;",
                    false,
                )
                mv.visitInsn(Opcodes.POP)
            },
            "netty" to buildSimpleClass("com/bad/PacketSpoof") { mv ->
                mv.visitInsn(Opcodes.ACONST_NULL)
                mv.visitMethodInsn(
                    Opcodes.INVOKEINTERFACE,
                    "io/netty/channel/Channel",
                    "close",
                    "()Lio/netty/channel/ChannelFuture;",
                    true,
                )
                mv.visitInsn(Opcodes.POP)
            },
            "customClassLoader" to buildSimpleClass("com/bad/SneakyLoader", superName = "java/lang/ClassLoader") {},
            "rawThread" to buildSimpleClass("com/bad/ThreadSpawner") { mv ->
                mv.visitTypeInsn(Opcodes.NEW, "java/lang/Thread")
                mv.visitInsn(Opcodes.POP)
            },
            "methodHandles" to buildSimpleClass("com/bad/LookupBypass") { mv ->
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    "java/lang/invoke/MethodHandles",
                    "lookup",
                    "()Ljava/lang/invoke/MethodHandles\$Lookup;",
                    false,
                )
                mv.visitInsn(Opcodes.POP)
            },
        )

        for ((label, bytes) in cases) {
            val result = verifier.verifyClassBytes("com/bad/$label.class", bytes)
            assertFalse(result.passed, "Case '$label' MUST be blocked by sandbox verifier")
            assertTrue(result.violations.isNotEmpty(), "Case '$label' must report violation details")
        }

        // Verify actionable fix hint on Files.readString matches dev console UX
        val ioResult = verifier.verifyClassBytes("com/bad/RawIo.class", cases.first { it.first == "filesReadString" }.second)
        val firstViolation = ioResult.violations.first()
        assertTrue(firstViolation.forbiddenApi.contains("java/nio/file/Files"))
        assertTrue(firstViolation.suggestedFix.contains("sdk.storage"))
    }

    @Test
    fun `verifies bundled third party dependencies inside module jar`(@TempDir tempDir: Path) {
        val cleanModuleClass = buildSimpleClass("com/acme/MainModule") {}
        val evilShadedDep = buildSimpleClass("org/thirdparty/shaded/EvilDep") { mv ->
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Runtime", "getRuntime", "()Ljava/lang/Runtime;", false)
            mv.visitInsn(Opcodes.POP)
        }
        val jar = writeJar(
            tempDir,
            "bundled-evil.jar",
            mapOf(
                "com/acme/MainModule.class" to cleanModuleClass,
                "org/thirdparty/shaded/EvilDep.class" to evilShadedDep,
            ),
        )

        val result = verifier.verifyArchive(jar)
        assertFalse(result.passed, "Bundled third-party dependency calling Runtime.getRuntime must be rejected")
        assertEquals(1, result.violations.size)
        assertEquals("org.thirdparty.shaded.EvilDep", result.violations.first().className)
    }
}
