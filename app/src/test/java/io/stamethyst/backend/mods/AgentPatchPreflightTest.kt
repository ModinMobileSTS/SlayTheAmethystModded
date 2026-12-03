package io.stamethyst.backend.mods

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.io.File
import java.nio.file.Files

/**
 * Covers the non-hook side of the preflight: resource-only patch mods, plain helper classes, and
 * `@SpireInitializer` content registration must not be rejected for lacking a `@SpirePatch`.
 */
class AgentPatchPreflightTest {
    private val classpath = emptyList<File>()

    @Test
    fun validate_acceptsResourceOnlyPatchModWithoutClasses() {
        val root = Files.createTempDirectory("preflight-resource").toFile()
        File(root, "data/config.txt").apply {
            parentFile?.mkdirs()
            writeText("value")
        }

        val result = AgentPatchPreflight.validate(root, classpath)

        assertTrue(result.valid)
        assertEquals(0, result.patchClassCount)
        assertTrue(result.warnings.any { it.contains("resource or helper-only") })
    }

    @Test
    fun validate_acceptsHelperClassWithoutAnnotations() {
        val root = Files.createTempDirectory("preflight-helper").toFile()
        writeClass(root, "agent/Helper", null)

        val result = AgentPatchPreflight.validate(root, classpath)

        assertTrue(result.valid)
        assertEquals(0, result.patchAnnotationCount)
        assertEquals(0, result.patchInitializerCount)
        assertTrue(result.issues.isEmpty())
    }

    @Test
    fun validate_acceptsSpireInitializerEntryPoint() {
        val root = Files.createTempDirectory("preflight-initializer").toFile()
        writeClass(root, "agent/ModInitializer", SPIRE_INITIALIZER)

        val result = AgentPatchPreflight.validate(root, classpath)

        assertTrue(result.valid)
        assertEquals(1, result.patchInitializerCount)
        assertEquals(0, result.patchAnnotationCount)
    }

    @Test
    fun validate_rejectsSpireInitializerWithoutInitializeMethod() {
        val root = Files.createTempDirectory("preflight-initializer-missing").toFile()
        writeClass(root, "agent/BrokenInitializer", SPIRE_INITIALIZER, withInitialize = false)

        val result = AgentPatchPreflight.validate(root, classpath)

        assertFalse(result.valid)
        assertTrue(result.issues.any { it.contains("initialize()") })
    }

    @Test
    fun validate_rejectsNonStaticInitializeMethod() {
        val root = Files.createTempDirectory("preflight-initializer-nonstatic").toFile()
        writeClass(
            root,
            "agent/InstanceInitializer",
            SPIRE_INITIALIZER,
            initializeAccess = Opcodes.ACC_PUBLIC,
        )

        val result = AgentPatchPreflight.validate(root, classpath)

        assertFalse(result.valid)
        assertTrue(result.issues.any { it.contains("must be static") })
    }

    @Test
    fun validate_rejectsSpireInitializerOnInterface() {
        val root = Files.createTempDirectory("preflight-initializer-interface").toFile()
        writeClass(
            root,
            "agent/InitializerContract",
            SPIRE_INITIALIZER,
            classAccess = Opcodes.ACC_PUBLIC or Opcodes.ACC_INTERFACE or Opcodes.ACC_ABSTRACT,
        )

        val result = AgentPatchPreflight.validate(root, classpath)

        assertFalse(result.valid)
        assertTrue(result.issues.any { it.contains("concrete class") })
    }

    @Test
    fun validate_warnsAboutClassWithNoMatchingSource() {
        val root = Files.createTempDirectory("preflight-stale-class").toFile()
        File(root, "src/agent/Current.java").apply {
            parentFile?.mkdirs()
            writeText("package agent; public class Current {}")
        }
        writeClass(root, "agent/Current", null)
        writeClass(root, "agent/RenamedAway", null)

        val result = AgentPatchPreflight.validate(root, classpath)

        assertTrue(result.valid)
        assertTrue(
            "expected a stale-class warning, got ${result.warnings}",
            result.warnings.any { it.contains("RenamedAway") && it.contains("stale") },
        )
        assertTrue(result.warnings.none { it.contains("Current.class") })
    }

    @Test
    fun validate_rejectsStalePatchClassWithNoMatchingSource() {
        val root = Files.createTempDirectory("preflight-stale-patch").toFile()
        File(root, "src/agent/Current.java").apply {
            parentFile?.mkdirs()
            writeText("package agent; public class Current {}")
        }
        writeClass(root, "agent/Current", null)
        writePatchClass(root, "agent/OldPatch")

        val result = AgentPatchPreflight.validate(root, classpath)

        assertFalse("a stale patch class would still be applied at runtime", result.valid)
        assertTrue(
            "expected a stale-patch issue, got ${result.issues}",
            result.issues.any { it.contains("OldPatch") && it.contains("stale class") },
        )
    }

    @Test
    fun validate_acceptsByRefOnSuperclassFieldAndTypedNamedParam() {
        val classpathDir = Files.createTempDirectory("preflight-cp").toFile()
        writeTargetHierarchy(classpathDir)
        val root = Files.createTempDirectory("preflight-byref").toFile()
        writeByRefPatchClass(root, byRefArray = true, fieldName = "___baseDamage", paramName = "amount", paramDesc = "[I")

        val result = AgentPatchPreflight.validate(root, listOf(classpathDir))

        assertTrue("expected valid preflight, got issues=${result.issues}", result.valid)
        assertTrue("expected no warnings for valid @ByRef + LVT param, got ${result.warnings}", result.warnings.isEmpty())
    }

    @Test
    fun validate_rejectsNonArrayByRefParameter() {
        val classpathDir = Files.createTempDirectory("preflight-cp-bad-byref").toFile()
        writeTargetHierarchy(classpathDir)
        val root = Files.createTempDirectory("preflight-bad-byref").toFile()
        writeByRefPatchClass(root, byRefArray = false, fieldName = "___baseDamage", paramName = "amount", paramDesc = "I")

        val result = AgentPatchPreflight.validate(root, listOf(classpathDir))

        assertFalse(result.valid)
        assertTrue(result.issues.any { it.contains("@ByRef") && it.contains("array") })
    }

    @Test
    fun validate_rejectsInvalidJsonAndWarnsOnStrayJavaOutsideSrc() {
        val root = Files.createTempDirectory("preflight-json").toFile()
        File(root, "localization/cards.json").apply {
            parentFile?.mkdirs()
            writeText("""{"card": {"NAME": "broken",}""")
        }
        File(root, "Stray.java").writeText("class Stray {}")

        val result = AgentPatchPreflight.validate(root, classpath)

        assertFalse(result.valid)
        assertTrue(result.issues.any { it.contains("localization/cards.json") && it.contains("invalid JSON") })
        assertTrue(result.warnings.any { it.contains("Stray.java") && it.contains("outside src/") })
    }

    @Test
    fun validate_checksSpireInsertLocatorAndSpireInstrumentReturnType() {
        val classpathDir = Files.createTempDirectory("preflight-cp-adv").toFile()
        writeTargetHierarchy(classpathDir)
        val root = Files.createTempDirectory("preflight-adv").toFile()

        // Bad SpireInstrumentPatch: returns void instead of javassist.expr.ExprEditor
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "agent/BadInstrument", null, "java/lang/Object", null)
        cw.visitAnnotation("Lcom/evacipated/cardcrawl/modthespire/lib/SpirePatch2;", true).apply {
            visit("cls", "demo.SubCard")
            visit("method", "deal")
            visitArray("paramtypez").apply {
                visit(null, org.objectweb.asm.Type.INT_TYPE)
                visitEnd()
            }
            visitEnd()
        }
        cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "instrument", "()V", null, null).apply {
            visitAnnotation("Lcom/evacipated/cardcrawl/modthespire/lib/SpireInstrumentPatch;", true).visitEnd()
            visitCode()
            visitInsn(Opcodes.RETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        cw.visitEnd()
        File(root, "agent/BadInstrument.class").apply { parentFile?.mkdirs(); writeBytes(cw.toByteArray()) }

        // Bad SpireInsertPatch: locator does not extend SpireInsertLocator and has no no-arg ctor
        val locCw = ClassWriter(0)
        locCw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "agent/BadLocator", null, "java/lang/Object", null)
        locCw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Ljava/lang/String;)V", null, null).apply {
            visitCode()
            visitVarInsn(Opcodes.ALOAD, 0)
            visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false)
            visitInsn(Opcodes.RETURN)
            visitMaxs(1, 2)
            visitEnd()
        }
        locCw.visitEnd()
        File(root, "agent/BadLocator.class").apply { parentFile?.mkdirs(); writeBytes(locCw.toByteArray()) }

        val insCw = ClassWriter(0)
        insCw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "agent/BadInsert", null, "java/lang/Object", null)
        insCw.visitAnnotation("Lcom/evacipated/cardcrawl/modthespire/lib/SpirePatch2;", true).apply {
            visit("cls", "demo.SubCard")
            visit("method", "deal")
            visitArray("paramtypez").apply {
                visit(null, org.objectweb.asm.Type.INT_TYPE)
                visitEnd()
            }
            visitEnd()
        }
        insCw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "insert", "()V", null, null).apply {
            visitAnnotation("Lcom/evacipated/cardcrawl/modthespire/lib/SpireInsertPatch;", true).apply {
                visit("locator", org.objectweb.asm.Type.getObjectType("agent/BadLocator"))
                visitArray("localvars").apply {
                    visit(null, "missingVar")
                    visitEnd()
                }
                visitEnd()
            }
            visitCode()
            visitInsn(Opcodes.RETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        insCw.visitEnd()
        File(root, "agent/BadInsert.class").apply { parentFile?.mkdirs(); writeBytes(insCw.toByteArray()) }

        val result = AgentPatchPreflight.validate(root, listOf(classpathDir))

        assertFalse(result.valid)
        assertTrue(result.issues.any { it.contains("ExprEditor") })
        assertTrue(result.issues.any { it.contains("no-arg constructor") })
        assertTrue(result.issues.any { it.contains("SpireInsertLocator") })
        assertTrue(result.warnings.any { it.contains("missingVar") })
    }

    private fun writeTargetHierarchy(cpRoot: File) {
        val base = ClassWriter(0)
        base.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "demo/BaseCard", null, "java/lang/Object", null)
        base.visitField(Opcodes.ACC_PROTECTED, "baseDamage", "I", null, null).visitEnd()
        base.visitEnd()
        File(cpRoot, "demo/BaseCard.class").apply { parentFile?.mkdirs(); writeBytes(base.toByteArray()) }

        val sub = ClassWriter(0)
        sub.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "demo/SubCard", null, "demo/BaseCard", null)
        val mv = sub.visitMethod(Opcodes.ACC_PUBLIC, "deal", "(I)V", null, null)
        mv.visitCode()
        val start = org.objectweb.asm.Label()
        val end = org.objectweb.asm.Label()
        mv.visitLabel(start)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitLabel(end)
        mv.visitLocalVariable("this", "Ldemo/SubCard;", null, start, end, 0)
        mv.visitLocalVariable("amount", "I", null, start, end, 1)
        mv.visitMaxs(0, 2)
        mv.visitEnd()
        sub.visitEnd()
        File(cpRoot, "demo/SubCard.class").apply { parentFile?.mkdirs(); writeBytes(sub.toByteArray()) }
    }

    private fun writeByRefPatchClass(
        root: File,
        byRefArray: Boolean,
        fieldName: String,
        paramName: String,
        paramDesc: String,
    ) {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "agent/ByRefPatch", null, "java/lang/Object", null)
        cw.visitAnnotation("Lcom/evacipated/cardcrawl/modthespire/lib/SpirePatch2;", true).apply {
            visit("cls", "demo.SubCard")
            visit("method", "deal")
            visitArray("paramtypez").apply {
                visit(null, org.objectweb.asm.Type.INT_TYPE)
                visitEnd()
            }
            visitEnd()
        }
        val fieldDesc = if (byRefArray) "[I" else "I"
        val mv = cw.visitMethod(
            Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC,
            "Prefix",
            "($fieldDesc$paramDesc)V",
            null,
            null,
        )
        mv.visitAnnotation("Lcom/evacipated/cardcrawl/modthespire/lib/SpirePrefixPatch;", true).visitEnd()
        mv.visitParameterAnnotation(0, "Lcom/evacipated/cardcrawl/modthespire/lib/ByRef;", true).visitEnd()
        mv.visitParameterAnnotation(1, "Lcom/evacipated/cardcrawl/modthespire/lib/ByRef;", true).visitEnd()
        mv.visitCode()
        val start = org.objectweb.asm.Label()
        val end = org.objectweb.asm.Label()
        mv.visitLabel(start)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitLabel(end)
        mv.visitLocalVariable(fieldName, fieldDesc, null, start, end, 0)
        mv.visitLocalVariable(paramName, paramDesc, null, start, end, 1)
        mv.visitMaxs(0, 2)
        mv.visitEnd()
        cw.visitEnd()
        File(root, "agent/ByRefPatch.class").apply { parentFile?.mkdirs(); writeBytes(cw.toByteArray()) }
    }

    private fun writeClass(
        root: File,
        internalName: String,
        annotationDescriptor: String?,
        classAccess: Int = Opcodes.ACC_PUBLIC,
        withInitialize: Boolean = true,
        initializeAccess: Int = Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC,
    ) {
        val writer = ClassWriter(0)
        writer.visit(Opcodes.V1_8, classAccess, internalName, null, "java/lang/Object", null)
        annotationDescriptor?.let {
            writer.visitAnnotation(it, true).visitEnd()
        }
        if (withInitialize) {
            val initialize = writer.visitMethod(initializeAccess, "initialize", "()V", null, null)
            initialize.visitCode()
            initialize.visitInsn(Opcodes.RETURN)
            initialize.visitMaxs(0, 0)
            initialize.visitEnd()
        }
        writer.visitEnd()
        File(root, "$internalName.class").apply {
            parentFile?.mkdirs()
            writeBytes(writer.toByteArray())
        }
    }

    private fun writePatchClass(root: File, internalName: String) {
        val writer = ClassWriter(0)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null)
        val annotation = writer.visitAnnotation(
            "Lcom/evacipated/cardcrawl/modthespire/lib/SpirePatch2;",
            true,
        )
        annotation.visit("cls", "com/example/Target")
        annotation.visit("method", "run")
        annotation.visitEnd()
        val hook = writer.visitMethod(
            Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC,
            "Prefix",
            "()V",
            null,
            null,
        )
        hook.visitAnnotation("Lcom/evacipated/cardcrawl/modthespire/lib/SpirePrefixPatch;", true).visitEnd()
        hook.visitInsn(Opcodes.RETURN)
        hook.visitMaxs(0, 0)
        hook.visitEnd()
        writer.visitEnd()
        File(root, "$internalName.class").apply {
            parentFile?.mkdirs()
            writeBytes(writer.toByteArray())
        }
    }

    private companion object {
        const val SPIRE_INITIALIZER =
            "Lcom/evacipated/cardcrawl/modthespire/lib/SpireInitializer;"
    }
}
