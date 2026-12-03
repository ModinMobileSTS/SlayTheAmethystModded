package io.stamethyst.backend.llm

import dev.langchain4j.agent.tool.ToolSpecification
import dev.langchain4j.model.chat.request.json.JsonArraySchema
import dev.langchain4j.model.chat.request.json.JsonObjectSchema
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Exact, single-match edits; shares the write/delete tools' canonical patch-source boundary. */
class AgentWorkspaceEditTool(
    workspaceRoot: File,
    private val maxBytes: Long = MAX_WORKSPACE_TEXT_BYTES,
    binding: (() -> String?)? = null,
) : AgentTool {
    private val paths = AgentWorkspacePaths(workspaceRoot, binding)
    override val specification: ToolSpecification = ToolSpecification.builder()
        .name("edit_agent_workspace_file")
        .description(
            "Edit an existing UTF-8 file under /patch_source/<patch_id>/ using exact literal replacement(s). " +
                "Pass old_text+new_text for a single edit, or edits=[{old_text, new_text}, ...] to apply multiple " +
                "non-overlapping edits atomically in one call. Each old_text must match exactly once. " +
                "Pass expected_sha256 from the latest read/write/edit to detect conflicts. Line-number prefixes from " +
                "normal reads are not file content. Returns a short summary and the new sha256.",
        )
        .parameters(
            JsonObjectSchema.builder()
                .addStringProperty("path", "Existing file in the bound workspace: patch-relative or full virtual path.")
                .addStringProperty("old_text", "Nonempty literal text matching exactly once (for single edit).")
                .addStringProperty("new_text", "Literal replacement text (may be empty to delete).")
                .addProperty(
                    "edits",
                    JsonArraySchema.builder()
                        .description("Multiple sequential atomic edits [{old_text, new_text}] on the same file. Omit top-level old_text/new_text when using this.")
                        .items(
                            JsonObjectSchema.builder()
                                .addStringProperty("old_text", "Nonempty literal text matching exactly once.")
                                .addStringProperty("new_text", "Literal replacement text (may be empty).")
                                .required("old_text", "new_text")
                                .additionalProperties(false)
                                .build(),
                        )
                        .build(),
                )
                .addStringProperty("expected_sha256", "Optional whole-file SHA-256 from the latest read, write, or edit.")
                .required("path")
                .additionalProperties(false)
                .build(),
        )
        .build()

    override val safety = AgentToolSafety.WORKSPACE_WRITE
    override val concurrency = AgentToolConcurrency.EXCLUSIVE

    override fun execute(arguments: String): String {
        val json = runCatching { Json.parseToJsonElement(arguments).jsonObject }.getOrNull()
            ?: return failure("invalid_arguments", "Provide path, old_text and new_text as JSON strings.")
        val path = json.string("path")?.takeIf(String::isNotBlank)
            ?: return failure("invalid_arguments", "Provide a nonempty virtual workspace path.")
        val hasSingle = "old_text" in json || "new_text" in json
        val hasBatch = "edits" in json
        if (hasSingle == hasBatch) {
            return failure("invalid_arguments", "Provide either old_text+new_text or a nonempty edits array, not both.")
        }
        val hunks = if (hasBatch) {
            val array = json["edits"] as? JsonArray
                ?: return failure("invalid_arguments", "edits must be a JSON array of {old_text, new_text} objects.")
            if (array.isEmpty()) return failure("invalid_arguments", "edits must contain at least one {old_text, new_text} item.")
            array.map { item ->
                val obj = item as? JsonObject
                    ?: return failure("invalid_arguments", "Each item in edits must be an object with old_text and new_text.")
                val old = obj.string("old_text")
                    ?: return failure("invalid_arguments", "Each edit item requires old_text as a JSON string.")
                val new = obj.string("new_text")
                    ?: return failure("invalid_arguments", "Each edit item requires new_text as a JSON string.")
                old to new
            }
        } else {
            val oldText = json.string("old_text")
                ?: return failure("invalid_arguments", "Provide old_text as a JSON string.")
            val newText = json.string("new_text")
                ?: return failure("invalid_arguments", "Provide new_text as a JSON string; use an empty string to delete text.")
            listOf(oldText to newText)
        }
        for ((index, pair) in hunks.withIndex()) {
            val (oldText, newText) = pair
            if (oldText.isEmpty()) {
                return failure("empty_old_text", "Edit $index: read the file and provide a nonempty, unique text span.")
            }
            if (oldText.length > maxBytes || newText.length > maxBytes) return tooLarge()
            runCatching {
                encodeWorkspaceUtf8(oldText)
                encodeWorkspaceUtf8(newText)
            }.getOrElse {
                return failure("invalid_text", "Edit $index: old_text and new_text must be valid Unicode text without NUL characters.")
            }
        }
        val expectedHash = if ("expected_sha256" in json) {
            json.string("expected_sha256")?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }
                ?: return failure("invalid_sha256", "Use the complete 64-character sha256 returned by a text read or edit.")
        } else null
        val target = try { paths.resolve(path, writable = true) } catch (error: AgentWorkspacePathException) { return error.json() }
        if (!target.isFile) return failure("file_not_found", "Edit requires an existing file; use write_agent_workspace_file to create it.")
        if (target.length() > maxBytes) return tooLarge()
        val original = runCatching { target.readBytes() }.getOrElse {
            return failure("read_failed", "Check the file path and access, then read it again before editing.")
        }
        if (original.size > maxBytes) return tooLarge()
        val hash = workspaceTextSha256(original)
        if (expectedHash != null && !expectedHash.equals(hash, ignoreCase = true)) return conflict()
        val initialText = runCatching { decodeWorkspaceUtf8(original) }.getOrElse {
            return failure("invalid_text", "The file is not valid UTF-8 text without NUL characters; use the binary read/write tools if intended.")
        }
        var working = initialText
        for ((index, pair) in hunks.withIndex()) {
            val (oldText, newText) = pair
            val start = working.indexOf(oldText)
            if (start < 0) {
                return failure(
                    "text_not_found",
                    "Edit $index not found. Read the latest file with encoding=utf8_chars and copy an exact span including whitespace.",
                )
            }
            // Start one character later to detect overlapping matches too (e.g. 'aa' in 'aaa').
            if (working.indexOf(oldText, start + 1) >= 0) {
                return failure("multiple_matches", "Edit $index matched multiple places. Include more surrounding text in old_text so it matches exactly once.")
            }
            if (oldText == newText) {
                return failure("no_change", "Edit $index has identical old_text and new_text; provide a changed replacement.")
            }
            working = working.replaceRange(start, start + oldText.length, newText)
        }
        // Valid UTF-8 round-trips exactly: BOM, CRLF, mixed newlines and final-newline absence survive.
        val updated = encodeWorkspaceUtf8(working)
        if (updated.size > maxBytes) return tooLarge()
        var temporary: File? = null
        try {
            temporary = Files.createTempFile(target.parentFile.toPath(), ".agent-edit-", ".tmp").toFile()
            temporary.writeBytes(updated)
            // Recheck both the boundary and bytes immediately before the atomic replacement. The
            // scheduler already excludes other agent tools; this also catches changes during IO.
            if (runCatching { paths.resolve(path, writable = true) }.getOrNull() != target || !target.readBytes().contentEquals(original)) {
                return conflict()
            }
            Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.io.IOException) {
            return failure("write_failed", "Atomic replacement failed; read the file again and check available storage and access before retrying.")
        } finally {
            temporary?.delete()
        }
        return buildJsonObject {
            put("status", JsonPrimitive("edited"))
            put("path", JsonPrimitive(paths.virtual(target)))
            put("replacements", JsonPrimitive(hunks.size))
            put("bytes", JsonPrimitive(updated.size))
            put("sha256", JsonPrimitive(workspaceTextSha256(updated)))
        }.toString()
    }

    private fun conflict() = failure("file_conflict", "The file changed. Read it again and rebuild the edit using the new sha256; do not retry with the stale text/hash.")
    private fun tooLarge() = failure("file_too_large", "Text edits are limited to $maxBytes bytes for both the input and result.")
    private fun failure(code: String, hint: String) = buildJsonObject {
        put("error", JsonPrimitive(code))
        put("hint", JsonPrimitive(hint))
    }.toString()

    private fun JsonObject.string(name: String): String? =
        (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.content
}

internal const val MAX_WORKSPACE_TEXT_BYTES = 16L * 1024L * 1024L

/** Hash the same raw bytes used for text reads, never the line-numbered or paged output. */
internal fun workspaceTextSha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal fun decodeWorkspaceUtf8(bytes: ByteArray): String = Charsets.UTF_8.newDecoder()
    .onMalformedInput(CodingErrorAction.REPORT)
    .onUnmappableCharacter(CodingErrorAction.REPORT)
    .decode(ByteBuffer.wrap(bytes)).toString().also { require('\u0000' !in it) }

private fun encodeWorkspaceUtf8(text: String): ByteArray {
    require('\u0000' !in text)
    val buffer = Charsets.UTF_8.newEncoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .encode(CharBuffer.wrap(text))
    return ByteArray(buffer.remaining()).also { buffer.get(it) }
}
