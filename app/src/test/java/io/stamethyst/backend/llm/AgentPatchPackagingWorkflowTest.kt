package io.stamethyst.backend.llm

import android.app.Application
import android.content.ContextWrapper
import io.stamethyst.backend.mods.AgentPatchModManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Real tool calls on synthetic local JARs; no standalone validate call or model/network service. */
class AgentPatchPackagingWorkflowTest {
    @get:Rule val temporary = TemporaryFolder(
        File(if (File("src/main").isDirectory) "../agent-tmp" else "agent-tmp").apply { mkdirs() },
    )
    private fun JsonObject.text(key: String) = this[key]?.jsonPrimitive?.content
    private fun result(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun fixture(): Fixture {
        val root = temporary.newFolder()
        val context = object : ContextWrapper(Application()) {
            override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
            override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?): File = File(root, "external").apply { mkdirs() }
        }
        val jar = File(root, "parent.jar")
        ZipOutputStream(jar.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("ModTheSpire.json"))
            zip.write("""{"modid":"parent","name":"Parent"}""".toByteArray())
            zip.closeEntry()
        }
        val workspace = AgentPatchModManager.createWorkspace(context, "parent", jar, "资源补丁")
        File(workspace.patchRoot, "asset.txt").writeText("resource")
        return Fixture(context, jar, workspace)
    }

    @Test fun packageAndUpdateExposeTheirOwnPreflightWarningsWithoutSeparateValidation() {
        val (context, jar, workspace) = fixture()
        val packaged = result(AgentPatchModPackageTool(context, jar) { workspace }.execute("""{"version":"1.0.0"}"""))
        assertEquals(packaged.toString(), "packaged", packaged.text("status"))
        val preflight = packaged["preflight"]!!.jsonObject
        assertEquals("valid", preflight.text("status"))
        assertTrue(preflight["issues"]!!.jsonArray.isEmpty())
        assertTrue(preflight["warnings"]!!.jsonArray.any { it.jsonPrimitive.content.contains("resource or helper-only") })
        assertFalse("jar_path" in packaged)
        assertEquals("/patch_source/${workspace.patchId}", packaged.text("patch_workspace_path"))
        assertTrue(AgentPatchModManager.listPackaged(context, "parent").single().jarFile.isFile)

        File(workspace.patchRoot, "asset.txt").writeText("updated resource")
        val updated = result(AgentPatchModUpdateTool(context, "parent", jar)
            .execute("""{"patch_id":"${workspace.patchId}","version":"1.1.0"}"""))
        assertEquals("updated", updated.text("status"))
        assertEquals(preflight, updated["preflight"])
        assertEquals(packaged.text("patch_id"), updated.text("patch_id"))
        assertTrue(packaged.text("next_step")!!.contains("smoke_test_agent_patch_mod"))
        assertTrue(updated.text("next_step")!!.contains("smoke_test_agent_patch_mod"))
    }

    @Test fun unifiedPackageToolUpdatesAlreadyPackagedRevisionInPlaceAndPreservesEnabledState() {
        val (context, jar, workspace) = fixture()
        var refreshCount = 0
        val packageTool = AgentPatchModPackageTool(context, jar, onPackaged = { refreshCount++ }) { workspace }

        val first = result(packageTool.execute("""{"version":"1.0.0"}"""))
        assertEquals("packaged", first.text("status"))
        assertEquals("资源补丁", first.text("name"))
        assertEquals(1, refreshCount)

        AgentPatchModManager.setEnabled(context, "parent", workspace.patchId, true)
        File(workspace.patchRoot, "asset.txt").writeText("v2")

        val second = result(packageTool.execute("""{"version":"1.1.0","description":"更新资源"}"""))
        assertEquals("updated", second.text("status"))
        assertEquals(workspace.patchId, second.text("patch_id"))
        assertEquals("1.1.0", second.text("version"))
        assertEquals("资源补丁", second.text("name"))
        assertEquals("true", second.text("enabled"))
        assertEquals(2, refreshCount)
    }

    @Test fun staleSourcesAfterCompileBlockPackagingAndUpdate() {
        val (context, jar, workspace) = fixture()
        val javaFile = File(workspace.patchRoot, "src/demo/Tweak.java").apply {
            parentFile?.mkdirs()
            writeText("package demo; public class Tweak {}")
        }
        File(workspace.patchRoot, "demo/Tweak.class").apply {
            parentFile?.mkdirs()
            writeBytes(minimalClassBytes("demo/Tweak"))
        }
        io.stamethyst.backend.mods.AgentPatchSourceCompiler.recordCompileState(workspace.patchRoot)

        val packaged = result(AgentPatchModPackageTool(context, jar) { workspace }.execute("""{"version":"1.0.0"}"""))
        assertEquals(packaged.toString(), "packaged", packaged.text("status"))
        java.util.zip.ZipFile(AgentPatchModManager.listPackaged(context, "parent").single().jarFile).use { zip ->
            assertNull(zip.getEntry(io.stamethyst.backend.mods.AgentPatchSourceCompiler.COMPILE_STATE_FILE))
        }

        // Edit the Java source without recompiling: both package and update must refuse stale classes.
        javaFile.writeText("package demo; public class Tweak { int x = 1; }")
        val stalePack = result(AgentPatchModPackageTool(context, jar) { workspace }.execute("""{"version":"1.0.1"}"""))
        assertTrue(stalePack.toString(), stalePack.text("error")!!.startsWith("patch_sources_stale"))
        val staleUpdate = result(AgentPatchModUpdateTool(context, "parent", jar)
            .execute("""{"patch_id":"${workspace.patchId}","version":"1.0.1"}"""))
        assertTrue(staleUpdate.toString(), staleUpdate.text("error")!!.startsWith("patch_sources_stale"))
    }

    @Test fun resolveDependencyJarsIncludesTransitiveParentAndPatchDependencies() {
        val (context, _, workspace) = fixture()
        val depB = File(temporary.root, "depB.jar").apply { writeText("b") }
        val depA = File(temporary.root, "depA.jar").apply { writeText("a") }
        val optMod = File(temporary.root, "optMod.jar").apply { writeText("opt") }
        val parentWithDep = File(temporary.root, "parent-with-dep.jar")
        ZipOutputStream(parentWithDep.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("ModTheSpire.json"))
            zip.write("""{"modid":"parent","dependencies":["basemod","DepA"]}""".toByteArray())
            zip.closeEntry()
        }
        workspace.patchRoot.resolve("ModTheSpire.json").writeText(
            """{"modid":"patch","dependencies":["parent"],"optional_dependencies":["OptMod"]}""",
        )
        val installed = listOf(
            io.stamethyst.backend.mods.ModManager.InstalledMod(
                "depa", "DepA", "DepA", "1", "", listOf("depb"), depA, false, true, true, null, null,
            ),
            io.stamethyst.backend.mods.ModManager.InstalledMod(
                "depb", "DepB", "DepB", "1", "", emptyList(), depB, false, true, true, null, null,
            ),
            io.stamethyst.backend.mods.ModManager.InstalledMod(
                "optmod", "OptMod", "OptMod", "1", "", emptyList(), optMod, false, true, false, null, null,
            ),
        )
        val resolved = io.stamethyst.backend.mods.AgentPatchSourceCompiler.resolveDependencyJars(
            context = context,
            parentJar = parentWithDep,
            patchRoot = workspace.patchRoot,
            installedModsProvider = { installed },
        )
        assertEquals(listOf(depA, optMod, depB), resolved)
    }

    private fun minimalClassBytes(internalName: String): ByteArray {
        val cw = org.objectweb.asm.ClassWriter(0)
        cw.visit(org.objectweb.asm.Opcodes.V1_8, org.objectweb.asm.Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null)
        cw.visitEnd()
        return cw.toByteArray()
    }

    @Test fun finalPreflightStillBlocksPackagingInvalidBytecode() {
        val (context, jar, workspace) = fixture()
        File(workspace.patchRoot, "Broken.class").writeBytes(byteArrayOf(1, 2, 3))
        val response = result(AgentPatchModPackageTool(context, jar) { workspace }.execute("{}"))
        assertTrue(response.toString(), response.text("error")!!.startsWith("patch_preflight_failed"))
        assertTrue(response.text("error")!!.contains("invalid class file"))
        assertTrue(AgentPatchModManager.listPackaged(context, "parent").isEmpty())
    }

    @Test fun newConversationSelectsExistingDraftThenPackagesWithoutCopyingAndCannotWritePreviousTarget() {
        val (context, jar, first) = fixture()
        val second = AgentPatchModManager.createWorkspace(context, "parent", jar, "Second")
        var selected: io.stamethyst.backend.mods.AgentPatchWorkspace? = null
        val current = { selected?.patchId }
        val select = AgentWorkspaceSelectionTool({ JsonObject(emptyMap()) }) { id ->
            selected = AgentPatchModManager.resolvePatchWorkspace(context, "parent", id, jar)
            selected != null
        }
        val writer = AgentWorkspaceWriteTool(first.root, binding = current)
        fun write(path: String) = result(writer.execute("""{"path":"$path","content":"new content"}"""))
        val pack = BoundRevisionTool(AgentPatchModPackageTool(context, jar) { selected }, current = current)
        assertEquals("workspace_not_selected", result(pack.execute("{}")).text("error"))
        assertEquals("selected", result(select.execute("""{"patch_id":"${first.patchId}"}""")).text("status"))
        assertNull(write("asset.txt").text("error"))
        assertEquals(first.patchId, result(pack.execute("{}")).text("patch_id"))
        select.execute("""{"patch_id":"${second.patchId}"}""")
        assertEquals("workspace_mismatch", write("/patch_source/${first.patchId}/asset.txt").text("error"))
        assertEquals("workspace_mismatch", result(pack.execute("""{"patch_id":"${first.patchId}"}""")).text("error"))
        java.nio.file.Files.createSymbolicLink(File(second.patchRoot, "link").toPath(), first.patchRoot.toPath().toAbsolutePath())
        assertEquals("workspace_mismatch", write("link/asset.txt").text("error"))
        assertEquals("new content", File(first.patchRoot, "asset.txt").readText())
        assertFalse(File(second.patchRoot, "asset.txt").exists())
        assertEquals(2, io.stamethyst.backend.mods.AgentWorkspaceCatalog.list(first.root).size)
    }

    @Test fun failingUpdateLeavesThePackagedJarAndVersionIntact() {
        val (context, jar, workspace) = fixture()
        val packaged = result(AgentPatchModPackageTool(context, jar) { workspace }.execute("""{"version":"1.0.0"}"""))
        val packagedJar = AgentPatchModManager.listPackaged(context, "parent").single().jarFile
        val original = packagedJar.readBytes()
        File(workspace.patchRoot, "Broken.class").writeBytes(byteArrayOf(1, 2, 3))

        val response = result(AgentPatchModUpdateTool(context, "parent", jar)
            .execute("""{"patch_id":"${workspace.patchId}","version":"1.1.0"}"""))
        assertTrue(response.toString(), response.text("error")!!.startsWith("patch_preflight_failed"))
        assertArrayEquals(original, packagedJar.readBytes())
        assertEquals("1.0.0", AgentPatchModManager.listPackaged(context, "parent").single().version)
    }

    private data class Fixture(
        val context: android.content.Context,
        val jar: File,
        val workspace: io.stamethyst.backend.mods.AgentPatchWorkspace,
    )
}
