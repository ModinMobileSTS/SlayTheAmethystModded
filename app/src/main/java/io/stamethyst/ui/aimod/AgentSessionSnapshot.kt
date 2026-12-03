package io.stamethyst.ui.aimod

import io.stamethyst.backend.mods.AgentModJarReader
import io.stamethyst.backend.mods.AgentPatchModInfo
import io.stamethyst.backend.mods.AgentWorkspaceCatalog
import io.stamethyst.backend.mods.ModJarManifestParser
import java.io.File

/**
 * Builds a compact, one-time environment snapshot for the first turn of an editor conversation.
 *
 * Delivered as an append-only launcher state message so the shared static system prompt remains
 * byte-for-byte identical across mods and sessions (preserving KV-cache prefixes) while still
 * sparing the agent 2-3 mandatory discovery turns on startup.
 */
internal object AgentSessionSnapshot {
    private const val MAX_PREFIXES = 8
    private const val MAX_WORKSPACES = 10

    fun build(
        parentModName: String,
        parentModId: String,
        parentJar: File,
        workspaceRoot: File,
        packagedPatches: List<AgentPatchModInfo>,
        activePatchId: String?,
    ): String {
        val manifest = if (parentJar.isFile) {
            runCatching { ModJarManifestParser.readModManifest(parentJar) }.getOrNull()
        } else {
            null
        }
        val exactModId = manifest?.modId?.trim().orEmpty().ifEmpty { parentModId }
        val version = manifest?.version?.trim().orEmpty()
        val dependencies = manifest?.dependencies.orEmpty().filter { it.isNotBlank() }

        val entries = if (parentJar.isFile) {
            runCatching { AgentModJarReader.listEntries(parentJar) }.getOrDefault(emptyList())
                .filterNot { it.endsWith("/") }
        } else {
            emptyList()
        }
        val classEntries = entries.filter { it.endsWith(".class", ignoreCase = true) && !it.startsWith("META-INF/") }
        val resourceEntries = entries.filterNot { it.endsWith(".class", ignoreCase = true) || it.startsWith("META-INF/") }
        val topPackages = topPrefixes(classEntries, depth = 3, transform = { it.substringBeforeLast('/', "").replace('/', '.') })
        val topResources = topPrefixes(resourceEntries, depth = 2, transform = { it.substringBeforeLast('/', "") })

        val packagedById = packagedPatches.associateBy { it.patchId }
        val workspaces = AgentWorkspaceCatalog.list(workspaceRoot)

        return buildString {
            appendLine("Launcher state update (not a new user request):")
            append("- Parent mod: ").append(parentModName).append(" (exact manifest modid: `").append(exactModId).append('`')
            if (version.isNotEmpty()) append(", version: ").append(version)
            if (dependencies.isNotEmpty()) append(", dependencies: ").append(dependencies.joinToString(", "))
            appendLine(")")
            if (entries.isNotEmpty()) {
                appendLine("- Parent JAR: ${classEntries.size} classes, ${resourceEntries.size} resources")
                if (topPackages.isNotEmpty()) {
                    appendLine("- Class packages: ${topPackages.joinToString(", ")}")
                }
                if (topResources.isNotEmpty()) {
                    appendLine("- Resource directories: ${topResources.joinToString(", ")}")
                }
            }
            if (activePatchId.isNullOrBlank()) {
                appendLine("- Bound workspace: none (create a new workspace with create_agent_patch_workspace or bind an existing one with switch_agent_workspace)")
            } else {
                appendLine("- Current active patch ID: $activePatchId; workspace: /patch_source/$activePatchId/. Relative file paths use this patch.")
            }
            if (workspaces.isNotEmpty()) {
                appendLine("- Existing workspaces (${workspaces.size}):")
                workspaces.take(MAX_WORKSPACES).forEach { entry ->
                    val pkg = packagedById[entry.id]
                    if (pkg != null) {
                        val state = if (pkg.enabled) "enabled" else "disabled"
                        appendLine("  - ${entry.id} | ${entry.name} | packaged v${pkg.version} ($state, patch_mod_id=${pkg.patchModId})")
                    } else {
                        appendLine("  - ${entry.id} | ${entry.name} | draft")
                    }
                }
                if (workspaces.size > MAX_WORKSPACES) {
                    appendLine("  - ... (${workspaces.size - MAX_WORKSPACES} more; call switch_agent_workspace with no arguments to list all)")
                }
            }
            append("- Bundled skills (via read_agent_skill): basemod-and-stslib, modthespire-patching")
        }
    }

    private fun topPrefixes(
        entries: List<String>,
        depth: Int,
        transform: (String) -> String,
    ): List<String> {
        val counts = LinkedHashMap<String, Int>()
        entries.forEach { entry ->
            val raw = transform(entry).trim('/').trim('.')
            if (raw.isEmpty()) return@forEach
            val sep = if ('.' in raw && '/' !in raw) '.' else '/'
            val prefix = raw.split(sep).filter(String::isNotEmpty).take(depth).joinToString(sep.toString())
            if (prefix.isNotEmpty()) counts[prefix] = (counts[prefix] ?: 0) + 1
        }
        return counts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(MAX_PREFIXES)
            .map { "${it.key} (${it.value})" }
    }
}
