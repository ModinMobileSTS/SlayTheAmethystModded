package io.stamethyst.backend.mods

import org.junit.Assert.assertTrue
import org.junit.Test

class AgentPatchSmokeTestExcerptTest {
    @Test
    fun extractDiagnosticLogExcerptPreservesRootCauseStackTraceBehindLongShutdownNoise() {
        val log = buildString {
            appendLine("[INFO] Starting ModTheSpire...")
            appendLine("[ERROR] com.evacipated.cardcrawl.modthespire.patcher.PatchingException: Failed to patch StarCard#use")
            appendLine("\tat com.evacipated.cardcrawl.modthespire.Patcher.patch(Patcher.java:142)")
            appendLine("Caused by: javassist.CannotCompileException: [source error] no such field: dmg")
            appendLine("\tat javassist.CtBehavior.insertBefore(CtBehavior.java:811)")
            repeat(400) { i ->
                appendLine("[INFO] Shutdown cleanup step $i releasing graphics handle and audio buffers...")
            }
            appendLine("[INFO] Final shutdown complete.")
        }

        val excerpt = AgentPatchSmokeTest.extractDiagnosticLogExcerpt(log, maxChars = 6_000)

        assertTrue(excerpt.length <= 6_000)
        assertTrue("root cause exception must be preserved", excerpt.contains("PatchingException"))
        assertTrue("caused-by detail must be preserved", excerpt.contains("CannotCompileException"))
        assertTrue("log tail must still be included", excerpt.contains("Final shutdown complete."))
    }
}
