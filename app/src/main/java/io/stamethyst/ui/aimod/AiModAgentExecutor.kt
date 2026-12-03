package io.stamethyst.ui.aimod

import android.content.Context
import io.stamethyst.backend.llm.ASK_USER
import io.stamethyst.backend.llm.AgentApiDescribeTool
import io.stamethyst.backend.llm.AgentApiSearchTool
import io.stamethyst.backend.llm.AgentChatModelFactory
import io.stamethyst.backend.llm.AgentCacheStats
import io.stamethyst.backend.llm.AgentContextBudget
import io.stamethyst.backend.llm.AgentContextManager
import io.stamethyst.backend.llm.AgentContextState
import io.stamethyst.backend.llm.AgentCompactionTarget
import io.stamethyst.backend.llm.AgentRequestControl
import io.stamethyst.backend.llm.AgentListInstalledModsTool
import io.stamethyst.backend.llm.AgentModClassDecompileTool
import io.stamethyst.backend.llm.AgentModReadTargets
import io.stamethyst.backend.llm.AgentModEntriesListTool
import io.stamethyst.backend.llm.AgentModResourceReadTool
import io.stamethyst.backend.llm.AgentModSearchTool
import io.stamethyst.backend.llm.AgentPatchModCompileTool
import io.stamethyst.backend.llm.AgentPatchWorkspaceCreateTool
import io.stamethyst.backend.llm.AgentPatchModDeleteTool
import io.stamethyst.backend.llm.AgentPatchModPackageTool
import io.stamethyst.backend.llm.AgentPatchModSetEnabledTool
import io.stamethyst.backend.llm.AgentPatchSkeletonTool
import io.stamethyst.backend.llm.AgentPatchSmokeTestTool
import io.stamethyst.backend.llm.AgentPatchTargetInspectTool
import io.stamethyst.backend.llm.AgentSkillTool
import io.stamethyst.backend.llm.AgentTool
import io.stamethyst.backend.llm.AgentToolExecutionEvent
import io.stamethyst.backend.llm.AgentToolPolicyGate
import io.stamethyst.backend.llm.AgentToolRegistry
import io.stamethyst.backend.llm.AgentToolSafety
import io.stamethyst.backend.llm.AgentWorkspaceDeleteTool
import io.stamethyst.backend.llm.AgentWorkspaceEditTool
import io.stamethyst.backend.llm.AgentWorkspaceFileTool
import io.stamethyst.backend.llm.AgentWorkspaceGlobTool
import io.stamethyst.backend.llm.AgentWorkspaceGrepTool
import io.stamethyst.backend.llm.AgentWorkspaceWriteTool
import io.stamethyst.backend.llm.AgentWorkspaceSelectionTool
import io.stamethyst.backend.llm.AskUserTool
import io.stamethyst.backend.llm.BoundRevisionTool
import io.stamethyst.backend.mods.AgentWorkspaceCatalog
import kotlinx.serialization.json.*
import io.stamethyst.backend.llm.LlmReasoningEffort
import io.stamethyst.backend.llm.OpenAiCompatibleModelConfig
import io.stamethyst.backend.llm.PolicyGatedAgentGateway
import io.stamethyst.backend.mods.AgentPatchModManager
import io.stamethyst.backend.mods.ModManager
import io.stamethyst.backend.mods.AgentPatchWorkspace
import io.stamethyst.backend.network.NetworkAvailability
import io.stamethyst.config.RuntimePaths
import io.stamethyst.ui.LauncherNavigationRequestBus
import java.io.File

internal data class AiAgentExecutionResult(
    val text: String,
    val contextTokens: Int? = null,
)

internal class AiModAgentExecutor(
    private val context: Context,
    private val storagePath: String,
    private val modName: String,
    private val modId: String,
    private val reasoningEffort: LlmReasoningEffort,
    private val onToolExecution: (AgentToolExecutionEvent) -> Unit = {},
    private val onText: (String) -> Unit = {},
    private val onThinking: (String) -> Unit = {},
    private val onRetry: (retryNumber: Int, delaySeconds: Long, error: Throwable) -> Unit = { _, _, _ -> },
    private val onContext: (AgentContextState) -> Unit = {},
    private val checkCancelled: () -> Unit = {},
    private val onCompaction: (io.stamethyst.backend.llm.AgentCompactionProgress) -> Unit = {},
    private val receiveInbox: (Boolean) -> AiDeliveredInput? = { null },
    private val onOutputSpeed: (Double) -> Unit = {},
    private val onExecutionStep: (io.stamethyst.backend.llm.AgentExecutionStep) -> Unit = {},
    private val requestControl: AgentRequestControl? = null,
    private val modelFactory: (OpenAiCompatibleModelConfig) -> dev.langchain4j.model.chat.ChatModel = AgentChatModelFactory::create,
    private val streamingModelFactory: (OpenAiCompatibleModelConfig) -> dev.langchain4j.model.chat.StreamingChatModel? = AgentChatModelFactory::createStreaming,
    private val persistSelection: (String?) -> Unit = {},
    private val onQuestionWaiting: () -> Unit = {},
    private val onQuestionAnswered: () -> Unit = {},
) {
    private val settingsRepository = io.stamethyst.backend.llm.LlmSettingsRepository(context)
    private val workspaceAccessRoot = RuntimePaths.agentModWorkspaceRoot(
        context,
        AgentPatchModManager.parentModSegment(modId),
    )
    private val agentToolPolicyGate = AgentToolPolicyGate(
        allowedSafety = setOf(
            AgentToolSafety.READ_ONLY,
            AgentToolSafety.WORKSPACE_WRITE,
            AgentToolSafety.PATCH_CREATE,
            AgentToolSafety.MOD_INSPECTION,
            AgentToolSafety.PATCH_COMPILE,
            AgentToolSafety.PATCH_PACKAGE,
            AgentToolSafety.PATCH_ENABLE,
            AgentToolSafety.PATCH_DELETE,
            AgentToolSafety.PATCH_SMOKE_TEST,
        ),
    )

    @Volatile
    private var activePatchWorkspace: AgentPatchWorkspace? = null
    private var contextManager: AgentContextManager? = null

    fun execute(session: AiEditorSession, assistantMessageId: Long): AiAgentExecutionResult {
        return (requestControl ?: AgentRequestControl()).use { control -> executeControlled(session, assistantMessageId, control) }
    }

    private fun executeControlled(session: AiEditorSession, assistantMessageId: Long, control: AgentRequestControl): AiAgentExecutionResult {
        control.checkActive()
        val settings = settingsRepository.get()
        check(settings.isConfigured()) { "LLM is not configured" }
        val config = OpenAiCompatibleModelConfig(
            baseUrl = settings.baseUrl,
            apiKey = settings.apiKey,
            modelName = settings.modelName,
            endpoint = settings.endpoint,
            requestTimeoutSeconds = settings.requestTimeoutSeconds,
            reasoningEffort = reasoningEffort,
            cacheAffinity = java.util.UUID.nameUUIDFromBytes(session.id.toByteArray(Charsets.UTF_8)).toString(),
        )
        val model = modelFactory(config)
        var activeConfig = config
        var activeModel = model
        var activeStreamingModel = streamingModelFactory(config)
        var summaryConfig = config
        fun summaryTarget(config: OpenAiCompatibleModelConfig, budget: AgentContextBudget): AgentCompactionTarget {
            val off = config.copy(reasoningEffort = LlmReasoningEffort.OFF)
            return AgentCompactionTarget(modelFactory(off), streamingModelFactory(off), budget)
        }
        fun applyInputSettings(input: AiDeliveredInput) {
            val next = activeConfig.copy(
                modelName = input.modelName ?: activeConfig.modelName,
                reasoningEffort = input.reasoningEffort ?: activeConfig.reasoningEffort,
            )
            if (next != activeConfig) {
                activeModel = modelFactory(next)
                activeStreamingModel = streamingModelFactory(next)
                activeConfig = next
            }
            val key = AiContextLimits.key(next.baseUrl, next.modelName)
            val budget = AiContextLimits.budget(context, key)
            if (contextManager?.budget != budget || contextManager?.state?.modelKey != key || next != summaryConfig) {
                contextManager?.switchModel(key, budget, summaryTarget(next, budget))
                summaryConfig = next
            }
        }
        // Compaction needs visible factual text. Reasoning tokens can consume the summary
        // output budget and leave the provider with an empty or truncated answer.
        val binding = session.workspaceBinding ?: inferWorkspaceBinding(session) { AgentWorkspaceCatalog.entry(workspaceAccessRoot, it)?.name }
        activePatchWorkspace = binding.id?.takeUnless { binding.origin == "missing" }?.let(::resolveExistingPatchWorkspace)
        val saved = session.modelContext(assistantMessageId).copy(activePatchId = activePatchWorkspace?.patchId)
        val registry = AgentToolRegistry(
                tools = createAgentTools() + AskUserTool(control.userQuestions,
                    { checkCancelled(); control.checkActive() }, onQuestionWaiting, onQuestionAnswered),
                policyGate = agentToolPolicyGate,
                onToolExecution = onToolExecution,
        )
        val systemPrompt = buildAiEditorSystemPrompt(modName, modId)
        val modelKey = AiContextLimits.key(settings.baseUrl, settings.modelName)
        val budget = AiContextLimits.budget(context, modelKey)
        val compaction = summaryTarget(config, budget)
        val initial = (if (saved.modelKey == modelKey) saved else saved.copy(
            modelKey = modelKey, estimateScale = 1.0, lastInputTokens = null, lastOutputTokens = null,
            measuredMessageCount = null,
            cacheStats = AgentCacheStats(),
        )).let { state ->
            // A gateway's Chat and Responses routes may use different input accounting conventions.
            if (state.cacheStats.endpoint == settings.endpoint.name) state else state.copy(
                cacheStats = AgentCacheStats(endpoint = settings.endpoint.name),
                measuredMessageCount = null,
                lastInputTokens = null,
                lastOutputTokens = null,
            )
        }
        val manager = AgentContextManager(
            initial = initial,
            systemPrompt = systemPrompt,
            toolSchema = registry.toolSpecifications().joinToString("\n"),
            budget = budget,
            sourceMessageId = assistantMessageId,
            model = compaction.model,
            checkpoint = onContext,
            checkCancelled = checkCancelled,
            toolSpecifications = registry.toolSpecifications(),
            streamingModel = compaction.streamingModel,
            summaryTimeoutMillis = config.requestTimeoutSeconds.toLong() * 1_000,
            onCompaction = onCompaction,
            onExecutionStep = onExecutionStep,
            supportsImageInput = settings.supportsImageInput,
            requestControl = control,
            initialEnvironmentContext = {
                AgentSessionSnapshot.build(
                    parentModName = modName,
                    parentModId = modId,
                    parentJar = File(storagePath),
                    workspaceRoot = workspaceAccessRoot,
                    packagedPatches = AgentPatchModManager.listPackaged(context, modId),
                    activePatchId = currentWorkspaceId(),
                )
            },
        )
        contextManager = manager
        manager.persist()
        if (session.messages.firstOrNull { it.id == assistantMessageId }?.parts
                ?.any { it.kind == AiMessagePartKind.COMPACTION_REQUEST } == true) {
            manager.prepare(manual = true)
            return AiAgentExecutionResult("", manager.state.estimatedTokens)
        }
        val gateway = PolicyGatedAgentGateway(
            chatModel = model,
            agentWorkspaceRoot = workspaceAccessRoot,
            toolRegistry = registry,
            contextManager = manager,
            checkCancelled = checkCancelled,
            onRetry = onRetry,
            onNonStreamingText = onText,
            onNonStreamingThinking = onThinking,
            onOutputSpeed = onOutputSpeed,
            onExecutionStep = onExecutionStep,
            currentChatModel = { activeModel },
            currentStreamingModel = { activeStreamingModel },
            currentModelConfiguration = { activeConfig to manager.budget },
            requestControl = control,
            receiveInbox = { idle ->
                val input = receiveInbox(idle)
                if (input == null) false else {
                    applyInputSettings(input)
                    val (message, assistantId) = input
                    manager.appendInput(io.stamethyst.backend.llm.AgentContextMessage(
                        message.id, "user", message.text,
                        attachments = message.attachments.map {
                            io.stamethyst.backend.llm.AgentContextAttachment(
                                name = it.name,
                                content = it.content,
                                mime = it.mime,
                                data = it.data,
                            )
                        },
                    ), assistantId)
                    true
                }
            },
            streamingTimeoutMillis = config.requestTimeoutSeconds.toLong()
                .coerceIn(
                    io.stamethyst.backend.llm.MIN_LLM_REQUEST_TIMEOUT_SECONDS.toLong(),
                    io.stamethyst.backend.llm.MAX_LLM_REQUEST_TIMEOUT_SECONDS.toLong(),
                ) * 1_000L,
            supportsImageInput = settings.supportsImageInput,
            hasUsableNetwork = { NetworkAvailability.hasValidatedNetwork(context) },
            evictConnectionPool = { AgentChatModelFactory.evictConnectionPool(activeConfig) },
        )
        // A resume-only request has no new user prompt; claim pending work before calling the model.
        if (session.messages.lastOrNull { it.id != assistantMessageId }?.fromUser == false) {
            receiveInbox(true)?.let { input ->
                applyInputSettings(input)
                val (message, assistantId) = input
                manager.appendInput(io.stamethyst.backend.llm.AgentContextMessage(
                    message.id, "user", message.text,
                    attachments = message.attachments.map {
                        io.stamethyst.backend.llm.AgentContextAttachment(
                            name = it.name,
                            content = it.content,
                            mime = it.mime,
                            data = it.data,
                        )
                    },
                ), assistantId)
            }
        }
        val streamingModel = activeStreamingModel
        return if (streamingModel == null) {
            val reply = gateway.respond(systemPrompt, "")
            AiAgentExecutionResult(reply.text, reply.contextTokens)
        } else {
            val reply = gateway.respondStreaming(
                systemPrompt = systemPrompt,
                userPrompt = "",
                streamingModel = streamingModel,
                onText = onText,
                onThinking = onThinking,
            )
            AiAgentExecutionResult(reply.text, reply.contextTokens)
        }
    }

    private val modReadTargets by lazy {
        val installedMods = ModManager.listInstalledMods(context)
        AgentModReadTargets(
            modId,
            File(storagePath),
            packagedPatches = { AgentPatchModManager.listAllPackaged(context) },
        ) { installedMods }
    }

    private fun bind(workspace: AgentPatchWorkspace?) {
        persistSelection(workspace?.patchId)
        activePatchWorkspace = workspace
        contextManager?.setActivePatch(workspace?.patchId)
    }

    private fun currentWorkspaceId(): String? = activePatchWorkspace?.takeIf {
        it.patchRoot.isDirectory && it.patchRoot.canonicalFile ==
            File(it.root.canonicalFile, "patch_source/${it.patchId}")
    }?.patchId

    private fun createAgentTools(): List<AgentTool> = listOf(
        AgentWorkspaceSelectionTool(choices = {
            val packagedById = AgentPatchModManager.listPackaged(context, modId).associateBy { it.patchId }
            buildJsonObject {
                put("current_patch_id", currentWorkspaceId())
                put("workspaces", buildJsonArray {
                    AgentWorkspaceCatalog.list(workspaceAccessRoot).forEach { entry ->
                        val pkg = packagedById[entry.id]
                        add(buildJsonObject {
                            put("patch_id", entry.id)
                            put("patch_workspace_path", "/patch_source/${entry.id}")
                            put("name", pkg?.name ?: entry.name)
                            put("packaged", pkg != null)
                            if (pkg != null) {
                                put("patch_mod_id", pkg.patchModId)
                                put("version", pkg.version)
                                put("enabled", pkg.enabled)
                            }
                        })
                    }
                })
            }
        }, select = { id -> resolveExistingPatchWorkspace(id)?.also(::bind) != null }),
        AgentWorkspaceFileTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentWorkspaceGlobTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentWorkspaceGrepTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentSkillTool(context),
        AgentApiSearchTool(context, File(storagePath)),
        AgentApiDescribeTool(
            context = context,
            parentJar = File(storagePath),
            readTargets = modReadTargets,
            workspace = { activePatchWorkspace },
        ),
        AgentPatchWorkspaceCreateTool(
            context = context,
            parentModId = modId,
            sourceJar = File(storagePath),
            onCreated = ::bind,
        ),
        AgentWorkspaceWriteTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentWorkspaceEditTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentWorkspaceDeleteTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentModClassDecompileTool(
            context = context,
            parentModId = modId,
            parentJar = File(storagePath),
            readTargets = modReadTargets,
            workspace = { activePatchWorkspace },
        ),
        AgentModResourceReadTool(File(storagePath), modReadTargets, RuntimePaths.importedStsJar(context)),
        AgentModEntriesListTool(File(storagePath), modReadTargets, RuntimePaths.importedStsJar(context)),
        AgentModSearchTool(File(storagePath), modReadTargets, RuntimePaths.importedStsJar(context)),
        AgentPatchTargetInspectTool(
            context = context,
            parentJar = File(storagePath),
            workspace = { activePatchWorkspace },
        ),
        AgentPatchSkeletonTool(
            context = context,
            parentJar = File(storagePath),
            workspace = { activePatchWorkspace },
        ),
        AgentPatchModCompileTool(
            context = context,
            parentJar = File(storagePath),
            workspace = { activePatchWorkspace },
            resolveWorkspace = ::resolveExistingPatchWorkspace,
        ),
        AgentPatchModPackageTool(
            context = context,
            parentJar = File(storagePath),
            workspace = { activePatchWorkspace },
            onPackaged = { LauncherNavigationRequestBus.requestModsRefresh() },
        ),
        AgentPatchSmokeTestTool(
            context = context,
            parentModId = modId,
            parentJar = File(storagePath),
            workspace = { activePatchWorkspace },
        ),
        AgentListInstalledModsTool(context, modId),
        AgentPatchModSetEnabledTool(
            context = context,
            parentModId = modId,
            workspace = { activePatchWorkspace },
            onChanged = { LauncherNavigationRequestBus.requestModsRefresh() },
        ),
        AgentPatchModDeleteTool(
            context = context,
            parentModId = modId,
            onDeleted = { bind(null); LauncherNavigationRequestBus.requestModsRefresh() },
        ),
    ).map { tool ->
        if (tool.safety in setOf(AgentToolSafety.PATCH_COMPILE, AgentToolSafety.PATCH_PACKAGE,
                AgentToolSafety.PATCH_ENABLE, AgentToolSafety.PATCH_DELETE, AgentToolSafety.PATCH_SMOKE_TEST) ||
            tool is AgentPatchSkeletonTool) {
            val treeCheck: (() -> Boolean)? = if (tool.safety == AgentToolSafety.PATCH_COMPILE ||
                tool.safety == AgentToolSafety.PATCH_PACKAGE) ({
                activePatchWorkspace?.patchRoot?.let { dir ->
                    java.nio.file.Files.walk(dir.toPath()).use { entries -> entries.noneMatch(java.nio.file.Files::isSymbolicLink) }
                } == true
            }) else null
            BoundRevisionTool(tool, treeCheck, ::currentWorkspaceId)
        } else tool
    }

    fun availableTools(): List<AiToolInfo> = createAgentTools()
        .filter(agentToolPolicyGate::allows)
        .map { it.specification.name() }
        .plus(ASK_USER)
        .map { AiToolInfo(it, agentToolDescriptionRes(it)) }

    private fun resolveExistingPatchWorkspace(patchId: String): AgentPatchWorkspace? =
        AgentWorkspaceCatalog.entry(workspaceAccessRoot, patchId)?.let {
            AgentPatchModManager.resolvePatchWorkspace(context, modId, patchId, File(storagePath))
        }
}

/** Shared instructions precede Mod/device-specific data so different editors share a long prefix. */
internal fun buildAiEditorSystemPrompt(modName: String, modId: String): String = """
        You are a Slay the Spire mod editing assistant inside the Amethyst Android launcher.

        ## Boundaries & Concurrency
        - When a missing requirement or preference materially changes what to build, call `ask_user` alone in the user's language before making dependent changes. Never ask for secrets.
        - Virtual workspace root is `/`: `/source/` (on-demand parent cache) and `/tool_output/` are read-only; only `/patch_source/<bound_patch_id>/` is writable or deletable. Never guess IDs or use Android device paths.
        - One conversation binds one writable patch workspace at a time. Unqualified relative file paths like `src/A.java` use the bound patch. Latest launcher state update messages take precedence over older state.
        - Issue independent read/search/describe/decompile calls together in one turn (run in parallel). Call `switch_agent_workspace(patch_id=...)` or `create_agent_patch_workspace` alone and wait for confirmation before editing, compiling, or packaging.
        - Never claim that a patch mod was created, packaged, updated, enabled, disabled, or deleted until the corresponding tool confirms it. Never claim to have seen an image you did not read (`read_agent_workspace_file` / `read_agent_mod_resource` without `encoding` return PNG/JPEG/WebP/GIF as viewable images).

        ## Inspection & Editing Tools
        - Reuse reliable skill, API, source, and target evidence already in context for the current installed versions; query again only when evidence is missing, incomplete, or changed.
        - Locate before reading:
          - Inside JARs (parent mod, another installed mod via `mod_id`, packaged patch via `patch_mod_id`, or vanilla game via `source="game"`): use `search_agent_mod` (`search_kind="resources"` to grep localization JSONs/text by Chinese/English name; `search_kind="bytecode_refs"` to find which classes reference a string/ID/method/field) and `list_agent_mod_entries` (supports `prefix` and case-insensitive `query`).
          - Inside `/patch_source/` or cached `/source/`: use `grep_agent_workspace` and `glob_agent_workspace`.
        - Inspect and decompile:
          - Use `search_agent_api` to find unknown game/BaseMod/StSLib/parent types and `describe_agent_api_class` (set `include_private=true` for private members; pass `mod_id`/`patch_mod_id` for other mods/patches) for exact generic signatures.
          - Use `decompile_agent_class` for both mod classes and game/BaseMod/StSLib/dependency classes; batch independent classes with `class_names`, and use `member` when a large class returns a skeleton.
          - Call `list_installed_mods` when inspecting another installed mod or testing cross-mod interactions.
        - Edit workspace files:
          - Prefer `edit_agent_workspace_file` for changes to existing text files (supports batch `edits` array for multiple atomic hunks in one call). Pass `expected_sha256` from the latest read/write/edit to prevent stale edits; line-number prefixes from normal reads are not file content.
          - Use `write_agent_workspace_file` for new files, binary assets, or full replacements, and `delete_agent_workspace_file` to remove files or subdirectories.

        ## Standard Patching Workflow
        1. **Check session context & skills**: Reuse an existing matching workspace via `switch_agent_workspace(patch_id=...)` rather than creating duplicates. Call `create_agent_patch_workspace` only for a genuinely new patch. Read bundled skills with `read_agent_skill` when not yet in context: `basemod-and-stslib` for BaseMod/StSLib content/hooks, and `modthespire-patching` for `@SpirePatch2`, `@ByRef`, `Locator`, `ExprEditor`, `@SpireField`, and Java 8 / Android pitfalls.
        2. **Verify exact targets**: Never guess signatures or vanilla behavior. Before writing a `@SpirePatch2`, call `inspect_agent_patch_target` for exact overloads, `paramtypez`, `fields`, and `local_variables` (set `include_bytecode=true` only when writing `SpireInsertPatch` `Locator` or `SpireInstrumentPatch`). `generate_agent_patch_skeleton` is optional when creating a new patch class.
        3. **Implement minimal Java 8 changes**: Prefer BaseMod APIs (`@SpireInitializer` + subscribers) over patches; use `@SpirePatch2` only where no API exists, and never use a `Replace` patch. Write Java 8 sources under `src/<package>/...` (compilation is fixed to Java 8; classpath includes game, ModTheSpire, required mods, parent mod, and declared installed dependencies—never add build files). Preserve exact `modid` casing in `ModTheSpire.json` dependencies.
        4. **Compile & fix preflight**: Call `compile_agent_patch_source`. It compiles Java 8 with `-g` and automatically runs bytecode preflight (checking target overloads, hook signatures, `@ByRef`, locators, and JSON syntax). Fix all compile and preflight errors before packaging.
        5. **Package & smoke test**: Call `package_agent_patch_mod` (automatically packages a draft or updates an already-packaged revision in place, keeping `patch_id` and enabled state). Use concise Chinese names/descriptions that accurately describe implemented changes (no generic names or version numbers in name). After packaging, call `smoke_test_agent_patch_mod` (pass `mod_ids` if testing alongside optional mods). If it fails, inspect `log_excerpt`/`boot_events`, fix, recompile, repackage, and re-test.
        6. **Confirm before enabling or deleting**: Ask before calling `set_agent_patch_mod_enabled` or `delete_agent_patch_mod` unless the user explicitly requested it.

        The selected parent mod is '$modName' ($modId).
        Your virtual workspace root is /. Use /source/, /patch_source/ and /tool_output/ for the selected mod.
    """.trimIndent()
