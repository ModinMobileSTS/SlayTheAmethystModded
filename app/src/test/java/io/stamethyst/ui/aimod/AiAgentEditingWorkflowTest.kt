package io.stamethyst.ui.aimod

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import io.stamethyst.R
import io.stamethyst.backend.llm.LlmReasoningEffort
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AiAgentEditingWorkflowTest {
    @get:Rule val temporary = TemporaryFolder(
        File(if (File("src/main").isDirectory) "../agent-tmp" else "agent-tmp").apply { mkdirs() },
    )

    @Test fun executorAdvertisesTheEditToolWithItsLocalizedDescription() {
        val root = temporary.newFolder()
        val context = object : ContextWrapper(Application()) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
            override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?): File = File(root, "external").apply { mkdirs() }
        }
        val executor = AiModAgentExecutor(context, File(root, "parent.jar").path, "Parent", "parent", LlmReasoningEffort.LOW)
        val tools = executor.availableTools()
        val names = tools.map { it.name }.toSet()
        assertEquals(1, tools.count { it.name == "edit_agent_workspace_file" })
        assertEquals(R.string.ai_mod_editor_tool_desc_edit_agent_workspace_file,
            tools.single { it.name == "edit_agent_workspace_file" }.descriptionRes)
        assertTrue("write_agent_workspace_file" in names)
        assertTrue("smoke_test_agent_patch_mod" in names)
        assertTrue("compile_agent_patch_source" in names)
        assertTrue("package_agent_patch_mod" in names)
        assertTrue("decompile_agent_class" in names)
        assertTrue("describe_agent_api_class" in names)
        assertEquals(R.string.ai_mod_editor_tool_desc_search_agent_mod,
            tools.single { it.name == "search_agent_mod" }.descriptionRes)
        // Consolidated/legacy redundant tools should no longer bloat the active tool schema.
        listOf(
            "decompile_agent_mod_source",
            "inspect_agent_class",
            "decompile_agent_api_class",
            "validate_agent_patch_mod",
            "update_agent_patch_mod",
            "list_agent_patch_mods",
            "list_agent_workspace",
        ).forEach { redundant ->
            assertFalse("redundant tool $redundant should not be exposed", redundant in names)
        }
    }

    @Test fun emittedPromptIsCompactStructuredAndKeepsCoreInvariants() {
        // These are assertions on the actual prompt output contract, not implementation-source checks.
        val prompt = buildAiEditorSystemPrompt("Parent", "parent")
        assertTrue("refactored prompt should stay compact (< 6000 chars), was ${prompt.length}", prompt.length < 6_000)
        assertTrue(prompt.contains("## Boundaries & Concurrency"))
        assertTrue(prompt.contains("## Standard Patching Workflow"))
        assertTrue(prompt.contains("Unqualified relative file paths like `src/A.java` use the bound patch"))
        assertTrue(prompt.contains("switch_agent_workspace"))
        assertFalse(prompt.contains("/synthetic/workspace"))
        assertTrue(prompt.contains("edit_agent_workspace_file"))
        assertTrue(prompt.contains("expected_sha256"))
        assertTrue(prompt.contains("Reuse reliable skill, API, source, and target evidence"))
        assertTrue(prompt.contains("compile_agent_patch_source"))
        assertTrue(prompt.contains("smoke_test_agent_patch_mod"))
        assertTrue(prompt.contains("set_agent_patch_mod_enabled"))
        assertTrue(prompt.contains("search_agent_mod"))
        assertTrue(prompt.contains("modthespire-patching"))
    }

    @Test fun sessionSnapshotSummarizesParentManifestPackagesAndWorkspaces() {
        val root = temporary.newFolder("snapshot-test")
        val jar = File(root, "parent.jar")
        java.util.zip.ZipOutputStream(jar.outputStream()).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("ModTheSpire.json"))
            zip.write("""{"modid":"StarMod","name":"Star Mod","version":"1.2.3","dependencies":["basemod","stslib"]}""".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("com/star/cards/Slash.class"))
            zip.write(byteArrayOf(1))
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("starResources/localization/zhs/cards.json"))
            zip.write("{}".toByteArray())
            zip.closeEntry()
        }
        val workspaceRoot = File(root, "ws").apply { mkdirs() }
        val snapshot = AgentSessionSnapshot.build(
            parentModName = "Star Mod",
            parentModId = "starmod",
            parentJar = jar,
            workspaceRoot = workspaceRoot,
            packagedPatches = emptyList(),
            activePatchId = null,
        )
        assertTrue(snapshot.contains("StarMod"))
        assertTrue(snapshot.contains("1.2.3"))
        assertTrue(snapshot.contains("com.star.cards"))
        assertTrue(snapshot.contains("starResources/localization"))
        assertTrue(snapshot.contains("modthespire-patching"))
    }
}
