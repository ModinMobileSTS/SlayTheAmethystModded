package io.stamethyst.backend.mods

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import java.io.File
import java.nio.file.Files

class AgentPatchTargetInspectorTest {
    private val mtsJar = listOf(
        File("src/main/assets/components/mods/ModTheSpire.jar"),
        File("app/src/main/assets/components/mods/ModTheSpire.jar"),
    ).first(File::isFile)
    private val classpath get() = listOf(mtsJar)

    @Test
    fun inspectTarget_returnsAllOverloadsFromRealClassfile() {
        val result = AgentPatchTargetInspector.inspectTarget(
            targetClassName = "com.evacipated.cardcrawl.modthespire.Patcher",
            memberName = "findPatches",
            classpath = classpath,
        )

        assertEquals(3, result.overloads.size)
        assertTrue(result.overloads.any { it.parameterTypes == listOf("java.net.URL[]") })
        assertTrue(result.classOrigin.endsWith("ModTheSpire.jar"))
        assertNull(result.overloads.first().bytecode)
    }

    @Test
    fun inspectTarget_includesBytecodeAndLocalVariableNames() {
        val result = AgentPatchTargetInspector.inspectTarget(
            targetClassName = "com.evacipated.cardcrawl.modthespire.Patcher",
            memberName = "findPatches",
            classpath = classpath,
            includeBytecode = true,
        )

        val signature = result.overloads.first { it.parameterTypes == listOf("java.net.URL[]") }
        val bytecode = signature.bytecode
        assertNotNull(bytecode)
        assertTrue(bytecode!!.contains("findPatches"))
        assertTrue("expected instruction listing", bytecode.contains("INVOKE") || bytecode.contains("ALOAD"))
        assertTrue("expected LocalVariableTable output", bytecode.contains("LOCALVARIABLE"))
        assertTrue("expected target parameter name", bytecode.contains("urls"))
        assertTrue(
            "expected structured local variable",
            signature.localVariables.any { it.name == "urls" && it.type == "java.net.URL[]" },
        )
        assertFalse(signature.bytecodeTruncated)
    }

    @Test
    fun generateSkeleton_usesSelectedExactParameterTypes() {
        val root = Files.createTempDirectory("agent-patch-skeleton").toFile()
        val skeleton = AgentPatchTargetInspector.generateSkeleton(
            patchRoot = root,
            packageName = "agent.generated",
            patchClassName = "PatcherPatch",
            targetClassName = "com.evacipated.cardcrawl.modthespire.Patcher",
            memberName = "findPatches",
            overloadIndex = 0,
            patchKind = "postfix",
            classpath = classpath,
            overwrite = false,
        )

        assertTrue(skeleton.file.isFile)
        assertTrue(skeleton.source.contains("paramtypez"))
        assertTrue("skeleton should use typed LVT parameter name when available", skeleton.source.contains("java.net.URL[] urls"))
        assertTrue(skeleton.source.contains(skeleton.descriptor))
    }

    @Test
    fun generateSkeleton_fallsBackToObjectArgsWhenNoLocalVariableTable() {
        val cpDir = Files.createTempDirectory("agent-patch-no-lvt-cp").toFile()
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "demo/NoLvt", null, "java/lang/Object", null)
        cw.visitMethod(Opcodes.ACC_PUBLIC, "hit", "(I)V", null, null).apply {
            visitCode()
            visitInsn(Opcodes.RETURN)
            visitMaxs(0, 2)
            visitEnd()
        }
        cw.visitEnd()
        File(cpDir, "demo/NoLvt.class").apply { parentFile?.mkdirs(); writeBytes(cw.toByteArray()) }

        val root = Files.createTempDirectory("agent-patch-no-lvt").toFile()
        val skeleton = AgentPatchTargetInspector.generateSkeleton(
            patchRoot = root,
            packageName = "agent.generated",
            patchClassName = "NoLvtPatch",
            targetClassName = "demo.NoLvt",
            memberName = "hit",
            overloadIndex = 0,
            patchKind = "prefix",
            classpath = listOf(cpDir),
            overwrite = false,
        )
        assertTrue(skeleton.source.contains("Object[] __args"))
    }

    @Test
    fun generateSkeleton_includesInstanceForConstructorPostfixOnly() {
        val root = Files.createTempDirectory("agent-patch-ctor-skeleton").toFile()
        val postfix = AgentPatchTargetInspector.generateSkeleton(
            patchRoot = root,
            packageName = "agent.generated",
            patchClassName = "CtorPostfixPatch",
            targetClassName = "com.evacipated.cardcrawl.modthespire.Patcher",
            memberName = "<ctor>",
            overloadIndex = 0,
            patchKind = "postfix",
            classpath = classpath,
            overwrite = false,
        )
        val prefix = AgentPatchTargetInspector.generateSkeleton(
            patchRoot = root,
            packageName = "agent.generated",
            patchClassName = "CtorPrefixPatch",
            targetClassName = "com.evacipated.cardcrawl.modthespire.Patcher",
            memberName = "<ctor>",
            overloadIndex = 0,
            patchKind = "prefix",
            classpath = classpath,
            overwrite = false,
        )

        assertTrue(postfix.source.contains("com.evacipated.cardcrawl.modthespire.Patcher __instance"))
        assertFalse(prefix.source.contains("__instance"))
    }

    @Test
    fun preflight_rejectsOverloadedTargetWithoutExplicitSignature() {
        val root = Files.createTempDirectory("agent-patch-preflight").toFile()
        writePatchClass(root, includeParameterTypes = false)

        val result = AgentPatchPreflight.validate(root, classpath)

        assertFalse(result.valid)
        assertTrue(result.issues.any { it.contains("overloads") })
    }

    @Test
    fun preflight_acceptsMatchingExplicitSignature() {
        val root = Files.createTempDirectory("agent-patch-preflight-valid").toFile()
        writePatchClass(root, includeParameterTypes = true)

        val result = AgentPatchPreflight.validate(root, classpath)

        assertTrue(result.valid)
        assertEquals(1, result.patchAnnotationCount)
    }

    @Test
    fun preflight_rejectsPostfixReturnTypeMismatch() {
        val root = Files.createTempDirectory("agent-patch-preflight-return").toFile()
        writePatchClass(
            root,
            includeParameterTypes = true,
            hookKind = "postfix",
            hookDescriptor = "()Ljava/lang/String;",
        )

        val result = AgentPatchPreflight.validate(root, classpath)

        assertFalse(result.valid)
        assertTrue(result.issues.any { it.contains("Postfix") && it.contains("return") })
    }

    private fun writePatchClass(
        root: File,
        includeParameterTypes: Boolean,
        hookKind: String = "prefix",
        hookDescriptor: String = "()V",
    ) {
        val writer = ClassWriter(0)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "agent/TestPatch", null, "java/lang/Object", null)
        val annotation = writer.visitAnnotation(
            "Lcom/evacipated/cardcrawl/modthespire/lib/SpirePatch2;",
            true,
        )
        annotation.visit("cls", "com.evacipated.cardcrawl.modthespire.Patcher")
        annotation.visit("method", "findPatches")
        if (includeParameterTypes) {
            val parameters = annotation.visitArray("paramtypez")
            parameters.visit(null, Type.getType("[Ljava/net/URL;"))
            parameters.visitEnd()
        }
        annotation.visitEnd()
        val hook = writer.visitMethod(
            Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC,
            if (hookKind == "prefix") "Prefix" else "Postfix",
            hookDescriptor,
            null,
            null,
        )
        hook.visitAnnotation(
            if (hookKind == "prefix") {
                "Lcom/evacipated/cardcrawl/modthespire/lib/SpirePrefixPatch;"
            } else {
                "Lcom/evacipated/cardcrawl/modthespire/lib/SpirePostfixPatch;"
            },
            true,
        ).visitEnd()
        if (hookDescriptor.endsWith("V")) {
            hook.visitInsn(Opcodes.RETURN)
            hook.visitMaxs(0, 0)
        } else {
            hook.visitInsn(Opcodes.ACONST_NULL)
            hook.visitInsn(Opcodes.ARETURN)
            hook.visitMaxs(1, 0)
        }
        hook.visitEnd()
        writer.visitEnd()
        File(root, "agent/TestPatch.class").apply {
            parentFile?.mkdirs()
            writeBytes(writer.toByteArray())
        }
    }
}
