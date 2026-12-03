package io.stamethyst.backend.llm

import dev.langchain4j.agent.tool.ToolSpecification
import dev.langchain4j.model.chat.request.json.JsonObjectSchema
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.CancellationException
import java.util.zip.ZipFile

/**
 * Searches inside a mod, packaged patch, or game JAR without extracting it to disk.
 *
 * Supports two modes:
 * - `resources`: regex/literal text search across UTF-8 resource files (localization JSONs,
 *   configs, shaders, etc.), solving the "find card/relic ID from localized name" bottleneck.
 * - `bytecode_refs`: lightweight ASM scan over `.class` files for string constants, method calls,
 *   field accesses, type references, and annotations, letting the agent locate which classes use a
 *   card ID, power, or helper method before decompiling.
 */
class AgentModSearchTool(
    private val parentJar: File,
    private val readTargets: AgentModReadTargets = AgentModReadTargets("", parentJar) { emptyList() },
    gameJar: File? = null,
) : AgentTool {
    private val resourceTargets = AgentResourceReadTargets(readTargets, gameJar)

    override val specification: ToolSpecification = ToolSpecification.builder()
        .name("search_agent_mod")
        .description(
            "Search inside the parent mod, another installed mod, a packaged patch, or the game desktop-1.0.jar " +
                "without extracting it. Use search_kind='resources' (default) to grep text/JSON resources such as " +
                "localization files (e.g. find a card/relic ID from its Chinese or English name). Use " +
                "search_kind='bytecode_refs' to find which classes reference a string literal, card/power ID, " +
                "method call, field access, or type before decompiling. Case-insensitive by default.",
        )
        .parameters(
            JsonObjectSchema.builder()
                .addStringProperty("pattern", "Java regular expression (or literal substring when literal=true) to search for.")
                .addStringProperty("search_kind", "resources (default, text/JSON files) or bytecode_refs (.class string/call/field/type references).")
                .addStringProperty("source", "mod or game; defaults to mod. game searches desktop-1.0.jar.")
                .addStringProperty("mod_id", "Optional id from list_installed_mods; defaults to the parent mod. Only valid for source=mod.")
                .addStringProperty("patch_mod_id", "Optional packaged patch ID from list_installed_mods or list_agent_patch_mods. Only valid for source=mod and without mod_id.")
                .addStringProperty("prefix", "Optional case-sensitive JAR path prefix to narrow the scan.")
                .addStringProperty("include", "Optional case-insensitive glob filter on JAR entry path or filename (for example '*.json' or '*zhs*').")
                .addBooleanProperty("case_sensitive", "Whether matching is case-sensitive. Defaults to false.")
                .addBooleanProperty("literal", "Treat pattern as a literal substring instead of a regular expression. Defaults to false.")
                .addStringProperty("limit", "Maximum matches to return; defaults to $DEFAULT_LIMIT (max $MAX_LIMIT).")
                .required("pattern")
                .additionalProperties(false)
                .build(),
        )
        .build()

    override val safety: AgentToolSafety = AgentToolSafety.READ_ONLY
    override val concurrency = AgentToolConcurrency.PARALLEL

    override fun execute(arguments: String): String {
        val json = runCatching { Json.parseToJsonElement(arguments).jsonObject }.getOrNull()
            ?: return failure("invalid_arguments")
        val rawPattern = json["pattern"]?.jsonPrimitive?.content?.takeIf(String::isNotEmpty)
            ?: return failure("invalid_arguments")
        val searchKind = json["search_kind"]?.jsonPrimitive?.content?.lowercase() ?: "resources"
        if (searchKind != "resources" && searchKind != "bytecode_refs") {
            return failure("invalid_search_kind")
        }
        val prefix = json["prefix"]?.jsonPrimitive?.content.orEmpty()
        val includeArg = json["include"]?.jsonPrimitive?.content?.takeIf(String::isNotBlank)
        if (includeArg != null && ('\\' in includeArg || '\u0000' in includeArg || includeArg.split('/').any { it == ".." })) {
            return failure("invalid_include")
        }
        val includeMatcher: ((String) -> Boolean)? = if (includeArg == null) {
            null
        } else {
            val lowered = includeArg.removePrefix("/").lowercase()
            val glob = compileGlob(lowered) ?: return failure("invalid_include")
            val pathGlob = if ('/' !in lowered && "**" !in lowered) {
                compileGlob(lowered.replace("*", "**")) ?: glob
            } else {
                glob
            }
            val matcher: (String) -> Boolean = { entry: String ->
                val lower = entry.lowercase()
                glob(lower) || glob(lower.substringAfterLast('/')) || pathGlob(lower)
            }
            matcher
        }
        val caseSensitive = json["case_sensitive"]?.jsonPrimitive?.booleanOrNull ?: false
        val literal = json["literal"]?.jsonPrimitive?.booleanOrNull ?: false
        val limit = (json["limit"]?.jsonPrimitive?.content?.toIntOrNull() ?: DEFAULT_LIMIT)
            .coerceIn(1, MAX_LIMIT)

        val regex = try {
            val sourcePattern = if (literal) Regex.escape(rawPattern) else rawPattern
            val options = if (caseSensitive) setOf(RegexOption.MULTILINE) else setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE)
            Regex(sourcePattern, options)
        } catch (_: IllegalArgumentException) {
            return failure("invalid_pattern")
        }

        val target = runCatching {
            resourceTargets.resolve(
                json["source"]?.jsonPrimitive?.content,
                json["mod_id"]?.jsonPrimitive?.content,
                json["patch_mod_id"]?.jsonPrimitive?.content,
            )
        }.getOrElse { return failure(it.message ?: "mod_resolution_failed") }

        return when (searchKind) {
            "resources" -> searchResources(target, prefix, includeMatcher, includeArg, rawPattern, regex, limit)
            else -> searchBytecodeRefs(target, prefix, includeMatcher, includeArg, rawPattern, regex, limit)
        }
    }

    private fun searchResources(
        target: AgentResourceReadTarget,
        prefix: String,
        includeGlob: ((String) -> Boolean)?,
        includeArg: String?,
        rawPattern: String,
        regex: Regex,
        limit: Int,
    ): String {
        val matches = ArrayList<ResourceMatch>()
        var searchedEntries = 0
        var truncated = false
        val scanError = runCatching {
            forEachEntry(target.jar, MAX_RESOURCE_ENTRY_BYTES) { name, bytes ->
                if (truncated) return@forEachEntry false
                if (name.endsWith("/") || name.endsWith(".class", ignoreCase = true)) return@forEachEntry true
                if (!name.startsWith(prefix)) return@forEachEntry true
                if (includeGlob != null && !includeGlob(name)) return@forEachEntry true
                if (isKnownBinaryResource(name)) return@forEachEntry true
                val data = bytes() ?: return@forEachEntry true
                if (data.containsZeroByte()) return@forEachEntry true
                searchedEntries++
                val text = data.toString(StandardCharsets.UTF_8)
                var lineNo = 1
                var start = 0
                while (start <= text.length) {
                    val nl = text.indexOf('\n', start)
                    val end = if (nl < 0) text.length else nl
                    val line = text.substring(start, end).trimEnd('\r')
                    if (regex.containsMatchIn(line)) {
                        if (matches.size >= limit) {
                            truncated = true
                            return@forEachEntry false
                        }
                        matches += ResourceMatch(name, lineNo, line.take(MAX_PREVIEW_CHARS))
                    }
                    if (nl < 0) break
                    start = nl + 1
                    lineNo++
                }
                true
            }
        }.exceptionOrNull()
        if (scanError is CancellationException) throw scanError
        if (scanError != null) return failure(scanError.message ?: "search_failed")

        return buildJsonObject {
            put("search_kind", JsonPrimitive("resources"))
            put("pattern", JsonPrimitive(rawPattern))
            put("source", JsonPrimitive(target.source))
            put("archive", JsonPrimitive(target.jar.name))
            target.modId?.let { put("mod_id", JsonPrimitive(it)) }
            target.patchModId?.let { put("patch_mod_id", JsonPrimitive(it)) }
            if (prefix.isNotEmpty()) put("prefix", JsonPrimitive(prefix))
            if (includeArg != null) put("include", JsonPrimitive(includeArg))
            put("searched_entries", JsonPrimitive(searchedEntries))
            put("returned", JsonPrimitive(matches.size))
            put("truncated", JsonPrimitive(truncated))
            if (truncated) {
                put("hint", JsonPrimitive("Match limit ($limit) reached. Narrow with prefix, include, or a more specific pattern."))
            }
            put("matches", buildJsonArray {
                matches.forEach { match ->
                    add(buildJsonObject {
                        put("entry", JsonPrimitive(match.entry))
                        put("line", JsonPrimitive(match.line))
                        put("text", JsonPrimitive(match.text))
                    })
                }
            })
        }.toString()
    }

    private fun searchBytecodeRefs(
        target: AgentResourceReadTarget,
        prefix: String,
        includeGlob: ((String) -> Boolean)?,
        includeArg: String?,
        rawPattern: String,
        regex: Regex,
        limit: Int,
    ): String {
        val matches = ArrayList<BytecodeRefMatch>()
        var searchedClasses = 0
        var truncated = false
        val scanError = runCatching {
            forEachEntry(target.jar, MAX_CLASS_ENTRY_BYTES) { name, bytes ->
                if (truncated) return@forEachEntry false
                if (!name.endsWith(".class", ignoreCase = true) || name.startsWith("META-INF/")) return@forEachEntry true
                if (!name.startsWith(prefix)) return@forEachEntry true
                if (includeGlob != null && !includeGlob(name)) return@forEachEntry true
                val data = bytes() ?: return@forEachEntry true
                searchedClasses++
                val classMatches = scanClassBytes(data, regex, limit - matches.size)
                if (classMatches.truncated) truncated = true
                matches.addAll(classMatches.items)
                !truncated
            }
        }.exceptionOrNull()
        if (scanError is CancellationException) throw scanError
        if (scanError != null) return failure(scanError.message ?: "search_failed")

        return buildJsonObject {
            put("search_kind", JsonPrimitive("bytecode_refs"))
            put("pattern", JsonPrimitive(rawPattern))
            put("source", JsonPrimitive(target.source))
            put("archive", JsonPrimitive(target.jar.name))
            target.modId?.let { put("mod_id", JsonPrimitive(it)) }
            target.patchModId?.let { put("patch_mod_id", JsonPrimitive(it)) }
            if (prefix.isNotEmpty()) put("prefix", JsonPrimitive(prefix))
            if (includeArg != null) put("include", JsonPrimitive(includeArg))
            put("searched_classes", JsonPrimitive(searchedClasses))
            put("returned", JsonPrimitive(matches.size))
            put("truncated", JsonPrimitive(truncated))
            if (truncated) {
                put("hint", JsonPrimitive("Match limit ($limit) reached. Narrow with prefix, include, or a more specific pattern."))
            }
            put("matches", buildJsonArray {
                matches.forEach { match ->
                    add(buildJsonObject {
                        put("class_name", JsonPrimitive(match.className))
                        put("member", JsonPrimitive(match.member))
                        put("ref_kind", JsonPrimitive(match.refKind))
                        put("value", JsonPrimitive(match.value))
                    })
                }
            })
        }.toString()
    }

    private fun scanClassBytes(bytes: ByteArray, regex: Regex, remaining: Int): ClassScanResult {
        val found = ArrayList<BytecodeRefMatch>()
        val dedup = HashSet<String>()
        var truncated = false
        var classBinaryName = ""

        fun record(member: String, kind: String, rawValue: String) {
            if (truncated || rawValue.isEmpty()) return
            if (!regex.containsMatchIn(rawValue)) return
            val value = rawValue.take(MAX_PREVIEW_CHARS)
            val key = "$member|$kind|$value"
            if (!dedup.add(key)) return
            if (found.size >= remaining) {
                truncated = true
                return
            }
            found += BytecodeRefMatch(classBinaryName, member, kind, value)
        }

        fun annotationVisitor(member: String): AnnotationVisitor = object : AnnotationVisitor(Opcodes.ASM9) {
            override fun visit(name: String?, value: Any?) {
                if (value is String) record(member, "annotation", value)
            }
            override fun visitArray(name: String?): AnnotationVisitor = this
            override fun visitAnnotation(name: String?, descriptor: String?): AnnotationVisitor {
                descriptor?.let { record(member, "annotation", formatDescriptorType(it)) }
                return this
            }
        }

        runCatching {
            ClassReader(bytes).accept(
                object : ClassVisitor(Opcodes.ASM9) {
                    override fun visit(
                        version: Int,
                        access: Int,
                        name: String,
                        signature: String?,
                        superName: String?,
                        interfaces: Array<out String>?,
                    ) {
                        classBinaryName = name.replace('/', '.')
                        superName?.takeIf { it != "java/lang/Object" }?.let {
                            record("<class>", "type_ref", it.replace('/', '.'))
                        }
                        interfaces.orEmpty().forEach {
                            record("<class>", "type_ref", it.replace('/', '.'))
                        }
                    }

                    override fun visitAnnotation(descriptor: String?, visible: Boolean): AnnotationVisitor {
                        descriptor?.let { record("<class>", "annotation", formatDescriptorType(it)) }
                        return annotationVisitor("<class>")
                    }

                    override fun visitField(
                        access: Int,
                        name: String,
                        descriptor: String,
                        signature: String?,
                        value: Any?,
                    ): FieldVisitor {
                        if (value is String) record(name, "string", value)
                        return object : FieldVisitor(Opcodes.ASM9) {
                            override fun visitAnnotation(desc: String?, visible: Boolean): AnnotationVisitor {
                                desc?.let { record(name, "annotation", formatDescriptorType(it)) }
                                return annotationVisitor(name)
                            }
                        }
                    }

                    override fun visitMethod(
                        access: Int,
                        name: String,
                        descriptor: String,
                        signature: String?,
                        exceptions: Array<out String>?,
                    ): MethodVisitor {
                        val memberLabel = if (name == "<init>") "<ctor>" else name
                        return object : MethodVisitor(Opcodes.ASM9) {
                            override fun visitAnnotation(desc: String?, visible: Boolean): AnnotationVisitor {
                                desc?.let { record(memberLabel, "annotation", formatDescriptorType(it)) }
                                return annotationVisitor(memberLabel)
                            }

                            override fun visitLdcInsn(value: Any?) {
                                if (value is String) record(memberLabel, "string", value)
                            }

                            override fun visitMethodInsn(
                                opcode: Int,
                                owner: String,
                                methodName: String,
                                methodDesc: String,
                                isInterface: Boolean,
                            ) {
                                record(memberLabel, "method_call", "${owner.replace('/', '.')}.$methodName")
                            }

                            override fun visitFieldInsn(
                                opcode: Int,
                                owner: String,
                                fieldName: String,
                                fieldDesc: String,
                            ) {
                                record(memberLabel, "field_access", "${owner.replace('/', '.')}.$fieldName")
                            }

                            override fun visitTypeInsn(opcode: Int, type: String) {
                                record(memberLabel, "type_ref", type.replace('/', '.'))
                            }
                        }
                    }
                },
                ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES,
            )
        }
        return ClassScanResult(found, truncated)
    }

    private fun forEachEntry(
        jar: File,
        maxEntryBytes: Long,
        visitor: (name: String, bytes: () -> ByteArray?) -> Boolean,
    ) {
        val opened = runCatching { ZipFile(jar) }.getOrNull()
        if (opened != null) {
            opened.use { zip ->
                val entries = zip.entries().asSequence().sortedBy { it.name }.toList()
                var checked = 0
                for (entry in entries) {
                    if (++checked % CANCEL_CHECK_INTERVAL == 0 && Thread.currentThread().isInterrupted) {
                        throw CancellationException("Mod search cancelled")
                    }
                    val keepGoing = visitor(entry.name) {
                        if (entry.size > maxEntryBytes) {
                            null
                        } else {
                            zip.getInputStream(entry).use { readBounded(it, maxEntryBytes) }
                        }
                    }
                    if (!keepGoing) break
                }
            }
            return
        }
        // Duplicate-entry archive fallback (matches AgentModJarReader).
        val seen = HashSet<String>()
        var checked = 0
        ZipArchiveInputStream(BufferedInputStream(FileInputStream(jar))).use { input ->
            while (true) {
                if (++checked % CANCEL_CHECK_INTERVAL == 0 && Thread.currentThread().isInterrupted) {
                    throw CancellationException("Mod search cancelled")
                }
                val entry = input.nextZipEntry ?: break
                if (!seen.add(entry.name)) continue
                var cached: ByteArray? = null
                var read = false
                val keepGoing = visitor(entry.name) {
                    if (!read) {
                        read = true
                        cached = if (entry.size > maxEntryBytes) null else readBounded(input, maxEntryBytes)
                    }
                    cached
                }
                if (!keepGoing) break
            }
        }
    }

    private fun readBounded(input: InputStream, maxBytes: Long): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > maxBytes) return null
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun isKnownBinaryResource(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in BINARY_EXTENSIONS
    }

    private fun ByteArray.containsZeroByte(): Boolean {
        for (b in this) {
            if (b == 0.toByte()) return true
        }
        return false
    }

    private fun formatDescriptorType(descriptor: String): String =
        descriptor.removePrefix("L").removeSuffix(";").replace('/', '.')

    private fun failure(code: String): String = buildJsonObject {
        put("error", JsonPrimitive(code))
    }.toString()

    private data class ResourceMatch(val entry: String, val line: Int, val text: String)
    private data class BytecodeRefMatch(val className: String, val member: String, val refKind: String, val value: String)
    private data class ClassScanResult(val items: List<BytecodeRefMatch>, val truncated: Boolean)

    private companion object {
        const val DEFAULT_LIMIT = 80
        const val MAX_LIMIT = 200
        const val MAX_PREVIEW_CHARS = 300
        const val MAX_RESOURCE_ENTRY_BYTES = 2L * 1024L * 1024L
        const val MAX_CLASS_ENTRY_BYTES = 8L * 1024L * 1024L
        const val CANCEL_CHECK_INTERVAL = 32
        val BINARY_EXTENSIONS = setOf(
            "png", "jpg", "jpeg", "webp", "gif", "bmp", "ico", "dds", "ktx",
            "ogg", "wav", "mp3", "flac", "mp4", "webm",
            "ttf", "otf", "woff", "woff2",
            "jar", "zip", "gz", "tar", "7z", "so", "dll", "dylib", "exe", "bin",
        )
    }
}
