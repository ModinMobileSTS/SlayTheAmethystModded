package io.stamethyst.backend.llm

import dev.langchain4j.agent.tool.ToolExecutionRequest
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentVerificationLoopDetectorTest {
    private fun req(name: String) = ToolExecutionRequest.builder().id("c").name(name).arguments("{}").build()

    @Test
    fun tracksRepeatedVerificationFailuresAcrossInterveningEditsAndResetsOnPass() {
        val detector = AgentVerificationLoopDetector(nudgeAt = 3, stopAt = 5)
        val compileFailLine10 = AgentToolOutput("""{"status":"failed","diagnostics":"src/A.java:10: cannot find symbol"}""")
        val compileFailLine12 = AgentToolOutput("""{"status":"failed","diagnostics":"src/A.java:12: cannot find symbol"}""")
        val editOk = AgentToolOutput("""{"status":"edited","path":"/patch_source/patch-1/src/A.java"}""")
        val compileOk = AgentToolOutput("""{"status":"compiled","preflight_passed":true}""")

        // Attempt 1 + edit
        val r1 = detector.observe(req("compile_agent_patch_source"), compileFailLine10)
        assertNull(r1.nudge)
        assertNull(r1.stop)
        assertNull(detector.observe(req("edit_agent_workspace_file"), editOk).nudge)

        // Attempt 2 (different line number, same normalized error) + edit
        val r2 = detector.observe(req("compile_agent_patch_source"), compileFailLine12)
        assertNull(r2.nudge)
        assertNull(r2.stop)
        assertNull(detector.observe(req("edit_agent_workspace_file"), editOk).nudge)

        // Attempt 3 -> nudge
        val r3 = detector.observe(req("compile_agent_patch_source"), compileFailLine10)
        assertNotNull(r3.nudge)
        assertTrue(r3.nudge!!.contains("3 times in a row"))
        assertNull(r3.stop)

        // Attempt 4 -> nudge
        assertNotNull(detector.observe(req("compile_agent_patch_source"), compileFailLine12).nudge)

        // Attempt 5 -> hard stop
        val r5 = detector.observe(req("compile_agent_patch_source"), compileFailLine10)
        assertNotNull(r5.stop)
        assertTrue(r5.stop!!.contains("5 consecutive"))

        // Passing compile resets streak
        val pass = detector.observe(req("compile_agent_patch_source"), compileOk)
        assertNull(pass.nudge)
        assertNull(pass.stop)
        assertNull(detector.observe(req("compile_agent_patch_source"), compileFailLine10).nudge)
    }

    @Test
    fun tracksInlinePreflightFailuresOnCompiledOutput() {
        val detector = AgentVerificationLoopDetector(nudgeAt = 2, stopAt = 4)
        val preflightFail = AgentToolOutput(
            """{"status":"compiled","preflight_passed":false,"preflight":{"status":"failed","issues":["A.class: target member not found: Foo#bar"]}}""",
        )
        assertNull(detector.observe(req("compile_agent_patch_source"), preflightFail).nudge)
        val second = detector.observe(req("compile_agent_patch_source"), preflightFail)
        assertNotNull(second.nudge)
        assertTrue(second.nudge!!.contains("2 times in a row"))
    }
}
