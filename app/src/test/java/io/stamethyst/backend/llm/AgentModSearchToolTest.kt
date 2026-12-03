package io.stamethyst.backend.llm

import io.stamethyst.backend.mods.ModManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.io.File
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

class AgentModSearchToolTest {
    @get:Rule val temp = TemporaryFolder()

    private fun jar(name: String, vararg entries: Pair<String, ByteArray>): File =
        File(temp.root, name).also { file ->
            JarOutputStream(file.outputStream()).use { output ->
                entries.forEach { (path, bytes) ->
                    output.putNextEntry(JarEntry(path))
                    output.write(bytes)
                    output.closeEntry()
                }
            }
        }

    private fun syntheticCardClass(
        internalName: String,
        cardId: String,
        helperOwner: String,
        helperMethod: String,
        fieldOwner: String,
        fieldName: String,
    ): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null, "com/megacrit/cardcrawl/cards/AbstractCard", null)
        val mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "use", "()V", null, null)
        mv.visitCode()
        mv.visitLdcInsn(cardId)
        mv.visitInsn(Opcodes.POP)
        mv.visitFieldInsn(Opcodes.GETSTATIC, fieldOwner, fieldName, "I")
        mv.visitInsn(Opcodes.POP)
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, helperOwner, helperMethod, "()V", false)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(2, 1)
        mv.visitEnd()
        cw.visitEnd()
        return cw.toByteArray()
    }

    @Test
    fun resourceSearchFindsLocalizedCardNameAndSkipsBinaryEntries() {
        val cardJson = """
            {
              "mymod:StarSlash": {
                "NAME": "星辰斩",
                "DESCRIPTION": "造成 !D! 点伤害。"
              }
            }
        """.trimIndent().toByteArray(Charsets.UTF_8)
        val parent = jar(
            "parent.jar",
            "mymodResources/localization/zhs/CardStrings.json" to cardJson,
            "mymodResources/localization/eng/CardStrings.json" to """{"mymod:StarSlash":{"NAME":"Star Slash"}}""".toByteArray(),
            "mymodResources/img/star.png" to byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x00, 0x01),
        )
        val tool = AgentModSearchTool(parent)
        assertEquals(AgentToolSafety.READ_ONLY, tool.safety)
        assertEquals(AgentToolConcurrency.PARALLEL, tool.concurrency)

        val result = Json.parseToJsonElement(
            tool.execute("""{"pattern":"星辰斩","include":"*.json"}"""),
        ).jsonObject
        assertEquals("resources", result["search_kind"]!!.jsonPrimitive.content)
        assertEquals(1, result["returned"]!!.jsonPrimitive.int)
        assertFalse(result["truncated"]!!.jsonPrimitive.boolean)
        val match = result["matches"]!!.jsonArray.single().jsonObject
        assertEquals("mymodResources/localization/zhs/CardStrings.json", match["entry"]!!.jsonPrimitive.content)
        assertEquals(3, match["line"]!!.jsonPrimitive.int)
        assertTrue(match["text"]!!.jsonPrimitive.content.contains("星辰斩"))
    }

    @Test
    fun bytecodeRefSearchFindsStringsCallsAndFieldAccesses() {
        val cardBytes = syntheticCardClass(
            internalName = "com/mymod/cards/StarSlash",
            cardId = "mymod:StarSlash",
            helperOwner = "com/mymod/util/StarHelper",
            helperMethod = "applyStarBonus",
            fieldOwner = "com/mymod/state/StarState",
            fieldName = "starCharge",
        )
        val parent = jar("parent.jar", "com/mymod/cards/StarSlash.class" to cardBytes)
        val tool = AgentModSearchTool(parent)

        val byId = Json.parseToJsonElement(
            tool.execute("""{"search_kind":"bytecode_refs","pattern":"mymod:StarSlash","literal":true}"""),
        ).jsonObject
        assertEquals(1, byId["returned"]!!.jsonPrimitive.int)
        val idMatch = byId["matches"]!!.jsonArray.single().jsonObject
        assertEquals("com.mymod.cards.StarSlash", idMatch["class_name"]!!.jsonPrimitive.content)
        assertEquals("use", idMatch["member"]!!.jsonPrimitive.content)
        assertEquals("string", idMatch["ref_kind"]!!.jsonPrimitive.content)

        val byCall = Json.parseToJsonElement(
            tool.execute("""{"search_kind":"bytecode_refs","pattern":"applyStarBonus|starCharge"}"""),
        ).jsonObject
        assertEquals(2, byCall["returned"]!!.jsonPrimitive.int)
        val kinds = byCall["matches"]!!.jsonArray.map { it.jsonObject["ref_kind"]!!.jsonPrimitive.content }.toSet()
        assertEquals(setOf("method_call", "field_access"), kinds)
    }

    @Test
    fun searchSupportsOtherModAndGameSources() {
        val parent = jar("parent.jar", "a.txt" to "parent".toByteArray())
        val other = jar("other.jar", "localization/zhs/relics.json" to """{"other:Orb":{"NAME":"测试遗物"}}""".toByteArray())
        val game = jar("desktop-1.0.jar", "localization/zhs/cards.json" to """{"Strike_R":{"NAME":"打击"}}""".toByteArray())
        val targets = AgentModReadTargets("parent", parent) {
            listOf(
                ModManager.InstalledMod(
                    "other", "Other", "Other", "1.0", "", emptyList(),
                    other, false, true, false, null, null,
                ),
            )
        }
        val tool = AgentModSearchTool(parent, targets, game)

        val otherResult = Json.parseToJsonElement(
            tool.execute("""{"mod_id":"other","pattern":"测试遗物"}"""),
        ).jsonObject
        assertEquals("other", otherResult["mod_id"]!!.jsonPrimitive.content)
        assertEquals(1, otherResult["returned"]!!.jsonPrimitive.int)

        val gameResult = Json.parseToJsonElement(
            tool.execute("""{"source":"game","pattern":"打击"}"""),
        ).jsonObject
        assertEquals("game", gameResult["source"]!!.jsonPrimitive.content)
        assertEquals(1, gameResult["returned"]!!.jsonPrimitive.int)
    }

    @Test
    fun listEntriesSupportsCaseInsensitiveQuerySubstringAndGlob() {
        val parent = jar(
            "parent.jar",
            "mymodResources/localization/zhs/CardStrings.json" to "{}".toByteArray(),
            "mymodResources/localization/eng/CardStrings.json" to "{}".toByteArray(),
            "mymodResources/img/cards/star.png" to byteArrayOf(1),
        )
        val listTool = AgentModEntriesListTool(parent)

        val bySubstring = Json.parseToJsonElement(
            listTool.execute("""{"query":"cardstrings"}"""),
        ).jsonObject
        assertEquals(2, bySubstring["total_entries"]!!.jsonPrimitive.int)

        val byGlob = Json.parseToJsonElement(
            listTool.execute("""{"query":"*zhs*.json"}"""),
        ).jsonObject
        assertEquals(1, byGlob["total_entries"]!!.jsonPrimitive.int)
        assertEquals(
            "mymodResources/localization/zhs/CardStrings.json",
            byGlob["entries"]!!.jsonArray.single().jsonPrimitive.content,
        )
    }
}
