package io.stamethyst.backend.mods

import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes.*
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.InsnList
import org.objectweb.asm.tree.InsnNode
import org.objectweb.asm.tree.LabelNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.MethodNode
import org.objectweb.asm.tree.TryCatchBlockNode
import org.objectweb.asm.tree.VarInsnNode

internal object MtsSpireConfigPatcher {
    const val ENTRY = "com/evacipated/cardcrawl/modthespire/lib/SpireConfig.class"

    fun patch(bytes: ByteArray): ByteArray {
        val reader = ClassReader(bytes)
        val node = ClassNode()
        reader.accept(node, 0)
        var changed = false
        for (method in node.methods) {
            if (method.desc != "()V" || (method.name != "load" && method.name != "save")) continue
            val load = method.name == "load"
            val insns = method.instructions.filter { it.opcode >= 0 }
            // Only the original tail: new File{In,Out}putStream(file), [null], Properties call, return.
            // A future upstream try-with-resources (or other ownership policy) is left alone.
            val open = listOf(ALOAD, GETFIELD, NEW, DUP, ALOAD, GETFIELD, INVOKESPECIAL)
            val use = if (load) listOf(INVOKEVIRTUAL, RETURN) else listOf(ACONST_NULL, INVOKEVIRTUAL, RETURN)
            if (method.tryCatchBlocks.isNotEmpty() || insns.map { it.opcode } != open + use) continue
            val constructor = insns[6] as MethodInsnNode
            val call = insns[insns.size - 2] as MethodInsnNode
            val desc = if (load) "(Ljava/io/InputStream;)V" else "(Ljava/io/OutputStream;Ljava/lang/String;)V"
            if (constructor.name != "<init>" ||
                constructor.owner != (if (load) "java/io/FileInputStream" else "java/io/FileOutputStream") ||
                constructor.desc != "(Ljava/io/File;)V" || call.owner != "java/util/Properties" ||
                call.name != (if (load) "load" else "store") || call.desc != desc
            ) continue
            closeAfterUse(method, constructor, call)
            changed = true
        }
        if (!changed) return bytes
        return ClassWriter(reader, ClassWriter.COMPUTE_FRAMES).also(node::accept).toByteArray()
    }

    /** Inline javac's one-resource try-with-resources pattern; no dependency on a bridge or mod class. */
    private fun closeAfterUse(method: MethodNode, constructor: MethodInsnNode, call: MethodInsnNode) {
        val stream = method.maxLocals
        val failure = stream + 1
        val start = LabelNode()
        val end = LabelNode()
        val onFailure = LabelNode()
        val closing = LabelNode()
        val rethrow = LabelNode()
        val onCloseFailure = LabelNode()
        fun close() = InsnList().apply {
            add(VarInsnNode(ALOAD, stream))
            add(MethodInsnNode(INVOKEVIRTUAL, constructor.owner, "close", "()V", false))
        }
        method.instructions.insert(constructor, InsnList().apply {
            add(InsnNode(DUP))
            add(VarInsnNode(ASTORE, stream))
            add(start)
        })
        method.instructions.insert(call, InsnList().apply { add(end); add(close()) })
        method.instructions.add(InsnList().apply {
            add(onFailure)
            add(VarInsnNode(ASTORE, failure))
            add(closing)
            add(close())
            add(rethrow)
            add(VarInsnNode(ALOAD, failure))
            add(InsnNode(ATHROW))
            add(onCloseFailure)
            // Throwable from close() is already on the stack.
            add(VarInsnNode(ALOAD, failure))
            add(InsnNode(SWAP))
            add(MethodInsnNode(INVOKEVIRTUAL, "java/lang/Throwable", "addSuppressed", "(Ljava/lang/Throwable;)V", false))
            add(VarInsnNode(ALOAD, failure))
            add(InsnNode(ATHROW))
        })
        method.tryCatchBlocks.add(TryCatchBlockNode(start, end, onFailure, "java/lang/Throwable"))
        method.tryCatchBlocks.add(TryCatchBlockNode(closing, rethrow, onCloseFailure, "java/lang/Throwable"))
    }
}
