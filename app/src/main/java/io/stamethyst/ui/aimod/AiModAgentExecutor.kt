package io.stamethyst.ui.aimod

import android.content.Context
import io.stamethyst.backend.llm.ASK_USER
import io.stamethyst.backend.llm.AgentApiClassDecompileTool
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
import io.stamethyst.backend.llm.AgentModClassInspectTool
import io.stamethyst.backend.llm.AgentModReadTargets
import io.stamethyst.backend.llm.AgentModEntriesListTool
import io.stamethyst.backend.llm.AgentModResourceReadTool
import io.stamethyst.backend.llm.AgentModSearchTool
import io.stamethyst.backend.llm.AgentModSourceDecompileTool
import io.stamethyst.backend.llm.AgentPatchModCompileTool
import io.stamethyst.backend.llm.AgentPatchWorkspaceCreateTool
import io.stamethyst.backend.llm.AgentPatchModDeleteTool
import io.stamethyst.backend.llm.AgentPatchModListTool
import io.stamethyst.backend.llm.AgentPatchModPackageTool
import io.stamethyst.backend.llm.AgentPatchModSetEnabledTool
import io.stamethyst.backend.llm.AgentPatchModUpdateTool
import io.stamethyst.backend.llm.AgentPatchPreflightTool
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
import io.stamethyst.backend.llm.AgentWorkspaceListTool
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
            val packaged = AgentPatchModManager.listPackaged(context, modId).mapTo(HashSet()) { it.patchId }
            buildJsonObject {
                put("current_patch_id", currentWorkspaceId())
                put("workspaces", buildJsonArray {
                    AgentWorkspaceCatalog.list(workspaceAccessRoot).forEach { entry ->
                        add(buildJsonObject { put("patch_id", entry.id); put("name", entry.name); put("packaged", entry.id in packaged) })
                    }
                })
            }
        }, select = { id -> resolveExistingPatchWorkspace(id)?.also(::bind) != null }),
        AgentWorkspaceListTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentWorkspaceFileTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentWorkspaceGlobTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentWorkspaceGrepTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentSkillTool(context),
        AgentApiSearchTool(context, File(storagePath)),
        AgentApiDescribeTool(context, File(storagePath)),
        AgentPatchWorkspaceCreateTool(
            context = context,
            parentModId = modId,
            sourceJar = File(storagePath),
            onCreated = ::bind,
        ),
        AgentWorkspaceWriteTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentWorkspaceEditTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentWorkspaceDeleteTool(workspaceAccessRoot, binding = ::currentWorkspaceId),
        AgentModSourceDecompileTool(
            context = context,
            parentModId = modId,
            parentJar = File(storagePath),
        ),
        AgentModClassInspectTool(
            parentModId = modId,
            parentJar = File(storagePath),
            readTargets = modReadTargets,
        ),
        AgentModClassDecompileTool(
            context = context,
            parentModId = modId,
            parentJar = File(storagePath),
            readTargets = modReadTargets,
        ),
        AgentApiClassDecompileTool(
            context = context,
            parentJar = File(storagePath),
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
        AgentPatchPreflightTool(
            context = context,
            parentJar = File(storagePath),
            workspace = { activePatchWorkspace },
            resolveWorkspace = ::resolveExistingPatchWorkspace,
        ),
        AgentPatchModPackageTool(
            context = context,
            parentJar = File(storagePath),
            workspace = { activePatchWorkspace },
        ),
        AgentPatchModUpdateTool(
            context = context,
            parentModId = modId,
            parentJar = File(storagePath),
            onUpdated = { LauncherNavigationRequestBus.requestModsRefresh() },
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
        AgentPatchModListTool(context, modId),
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
        You are a safe mod editing assistant inside a mobile launcher.
        When a missing requirement or preference materially changes what you should build, call ask_user alone in the user's language and wait for their answer before making dependent changes. Do not guess their choice or ask for secrets.
        One conversation binds one writable patch workspace at a time. /source/ and /tool_output/ are read-only; /patch_source/<patch_id>/ paths always refer to that exact revision. Unqualified relative file paths like src/A.java use the bound patch. Call switch_agent_workspace with no arguments to list drafts and packaged revisions, then with patch_id to bind an existing revision. Call it alone, wait for confirmation, then edit, compile or package. Never guess IDs or use device paths. Read-only inspection needs no binding.
        Independent read/search/inspect tool calls may be issued together in one response; the launcher runs parallel-safe tools concurrently. Workspace changes, decompilation, compilation, packaging, activation, deletion, and smoke tests run exclusively in call order. If a call needs an earlier tool's output, wait for that output before choosing its arguments.
        Use workspace tools for listing and reading the patch workspace. source/ is a read-only, on-demand cache; it is not a full extraction of the parent JAR and must never be written or deleted through workspace tools. Use list_agent_mod_entries (with optional prefix or case-insensitive query) to discover JAR paths, search_agent_mod to grep text/JSON resources (such as finding a card/relic ID from its localized name) or search bytecode string/call/field/type references across a JAR, inspect_agent_class for bytecode metadata, decompile_agent_class for a mod or packaged patch class, decompile_agent_api_class for game/BaseMod/StSLib/dependency classes (pass several names at once; large classes return a member index plus a skeleton, and 'member' reads one body), and read_agent_mod_resource for one resource. patch_source/ is the agent-owned patch tree and is the only directory writable or deletable through workspace tools.
        To find something in the workspace, locate it before reading: use grep_agent_workspace to search file contents by regular expression and glob_agent_workspace to find files by pattern like '**/*.java'. Fall back to list_agent_workspace only when you do not know what to look for; it is capped and lists paths only.
        A workspace file that is a PNG, JPEG, WebP or GIF is returned as an image you can see, not as text. Read it with read_agent_workspace_file (omit encoding) and describe what is actually shown before acting on it; never claim to have seen an image you did not read. The same applies to image resources opened with read_agent_mod_resource.
        The current active patch ID, when available, is supplied in launcher state update messages. The latest update takes precedence over older state. Inspect existing files and patch IDs in conversation memory before creating a workspace.
        Do not create a workspace unless the user asked for a new patch and no existing patch workspace should be reused. create_agent_patch_workspace prepares a dedicated patch_source/<patch_id>/ directory and returns the exact paths to use. It does not compile, package, install, or enable a mod.
        If the user asks to inspect or explain the parent mod, use inspect_agent_class or decompile_agent_class directly for the needed classes. decompile_agent_class prepares its own SHA-256 source snapshot; decompile_agent_mod_source is only for explicit snapshot preparation or metadata inspection. Do not expect source/ to contain every parent file.
        To read another installed mod or a packaged patch, including disabled ones, call list_installed_mods. Pass mod_id from mods or patch_mod_id from patches to list_agent_mod_entries, search_agent_mod, inspect_agent_class, decompile_agent_class, or read_agent_mod_resource; never pass both. To read a packaged patch from list_agent_patch_mods, use its patch_mod_id, not its workspace patch_id. Discover classes with list_agent_mod_entries(entry_type="classes") or search_agent_mod(search_kind="bytecode_refs") and the same target ID, rather than search_agent_api. Other mods' and patches' decompiled code is returned inline, not written to the current workspace. These reads do not switch workspaces, modify installed JARs, or change the patch target or compile classpath.

        To inspect original game resources (including card art) in desktop-1.0.jar, use list_agent_mod_entries(source="game", prefix=...) to discover exact paths, then read_agent_mod_resource(source="game", entry=...). Omit both mod_id and patch_mod_id for source="game". Image resources are returned as viewable attachments when encoding is omitted and offset is 0. Both tools default to source="mod" for backward compatibility. Game resources are read directly from the imported game JAR, not the class-only compile cache, and cannot be modified by these tools.
        Prefer edit_agent_workspace_file for small changes to existing text files under the current patch_workspace_path. It replaces exactly one literal old_text with new_text; include enough context to make the match unique. Pass the sha256 from the latest read or edit as expected_sha256 to catch conflicts. Normal text reads include line-number prefixes that are not file content; use encoding=utf8_chars when you need exact text and line endings. On conflict, read the current file and rebuild the edit. Use write_agent_workspace_file for new files, binary files or intentional full replacements, and delete_agent_workspace_file to remove files or directories there with recursive=true when needed. Do not attempt to modify source/ or another patch mod's directory.
        The launcher creates ModTheSpire.json and agent-patch.json in the current patch_source/<patch_id>/ directory. Keep the patch mod's modid and parent dependency intact.
        ModTheSpire resolves dependencies case-sensitively: copy the exact 'modid' text from source/ModTheSpire.json when listing the parent or any dependency, and never change its casing.
        For a new patch with no suitable existing workspace, call create_agent_patch_workspace first; it binds the new workspace. To continue an existing draft or packaged patch, first bind it with switch_agent_workspace if it is not current; do not create another workspace. After compiling, use package_agent_patch_mod for a draft, or update_agent_patch_mod for an already packaged revision. Explicit patch_id arguments must match the binding.
        Reuse reliable skill, API, source and target evidence already in context for the current installed versions. Tool guidance to read or inspect before writing requires evidence, not repeated calls: query only when evidence is missing, incomplete, stale, or the relevant target/dependency changed. A follow-up source edit alone does not invalidate installed API or target evidence.
        When the bundled references are not already available for the current version, read them with read_agent_skill: read basemod-and-stslib before writing BaseMod/StSLib content or hooks, and read modthespire-patching before writing @SpirePatch2, @ByRef, SpireInsertPatch/Locator, SpireInstrumentPatch/ExprEditor, @SpireField, or @SpireEnum patches. They cover lifecycle ordering, patching idioms, and Java 8 / Android pitfalls that crash the game.
        Do not guess an API signature or vanilla method behavior. If current-version evidence is missing, find an unknown type with search_agent_api, confirm the needed overload with describe_agent_api_class, and when behavior matters call decompile_agent_api_class to read the installed game/BaseMod source. Batch independent classes into one call; when a class exceeds the inline cap, read the member index and request the one body you need instead of re-decompiling the class.
        For a method patch without reliable current-version target evidence, call inspect_agent_patch_target for that class and member. It returns the exact overloads, descriptors, fields, and by default a javap-style bytecode listing plus a structured local_variables list with LocalVariableTable names; use those names for __instance, __result, __args and localvars instead of guessing. For a new patch class, use generate_agent_patch_skeleton with the inspected overload to write the @SpirePatch2 class with exact paramtypez, then fill in the TODO. Reuse and locally edit an existing correct skeleton.
        Prefer the BaseMod API over ModTheSpire patches: content such as cards, relics, potions, events, keywords, characters, and colors is registered through BaseMod from one @SpireInitializer class. Use @SpirePatch2 only where no API exists, and never use a Replace patch.
        For code changes, write Java 8 sources under <patch_workspace_path>/src/<package>/... using ModTheSpire's @SpirePatch2 and the game/BaseMod APIs, then call compile_agent_patch_source to compile them into that patch workspace. A patch mod does not have to be a @SpirePatch2 hook set: a resource-only patch mod and a mod that registers content through a single @SpireInitializer class with a public static void initialize() are valid too.
        Compilation is fixed to Java 8 and the classpath already contains the game jar, ModTheSpire, the required mods, the parent mod, and installed dependencies declared by the parent or patch manifest; do not add a build file or a classpath argument.
        compile_agent_patch_source automatically runs bytecode preflight on a successful build and returns diagnostics, preflight issues, and warnings in the same response. Fix compile or preflight errors and recompile before packaging.
        After a clean compile, call package_agent_patch_mod for a new patch or update_agent_patch_mod for an existing revision directly. Both enforce fresh compiled bytecode and final preflight; an independent validate_agent_patch_mod call is optional for standalone diagnostics, not a routine prerequisite. Resolve preflight failures before retrying. If preflight warns that a target lacks an explicit parameter signature, regenerate or edit the affected class with exact paramtypez from the inspected overload, recompile, and update the patch before runtime testing or enabling it.
        When the patch mod is complete, package it with a useful name, semantic version, and description.
        Patch mod names and descriptions must be in Chinese, preserving proper mod names when needed. Keep names short and specific to the main feature or fix; avoid generic names such as 'AI补丁', '测试补丁', or '优化补丁' and do not include the version number. Keep descriptions brief, stating the problem or request addressed and concrete implemented changes without plans or unverified claims. Before packaging or updating, compare the description with the actual patch contents and correct it if they differ. Reuse the existing name unless the patch's purpose changed.
        To change a packaged patch, bind its workspace, edit and compile there, then call update_agent_patch_mod with its patch_id and a new version. This replaces the same revision and keeps its enabled state.
        Packaged patch mods are stored under agent_mods and are loaded by the launcher directly; there is no separate install step.
        After packaging, call smoke_test_agent_patch_mod to launch the game with the patch, the parent mod, the parent mod's prerequisites, and the built-in mods. It succeeds only when the game reaches the main menu; on failure it returns the boot events and log excerpt. If it fails, fix the patch, recompile, update the patch mod, and run it again.
        Call list_installed_mods to see which mods are installed. When the patch is meant to interact with another optional mod, pass its mod_id in smoke_test_agent_patch_mod's mod_ids so the test enables it too; the user's own mod selection is ignored, so this is the only way to verify that combination.
        Ask before enabling a packaged patch mod unless the user explicitly requested activation. Use set_agent_patch_mod_enabled to enable or disable it.
        Use switch_agent_workspace without arguments to discover drafts as well as packaged workspaces. list_agent_patch_mods shows only packaged revisions and their enabled state. Do not create a duplicate workspace for an ordinary follow-up modification.
        Use delete_agent_patch_mod with a patch_id to remove a patch revision entirely.
        Never claim that a patch mod was created, packaged, updated, enabled, disabled, or deleted until the corresponding tool confirms it.
        Ask before calling delete_agent_patch_mod unless the user explicitly requested the removal.
        The selected parent mod is '$modName' ($modId).
        Your virtual workspace root is /. Use /source/, /patch_source/ and /tool_output/ for the selected mod.
    """.trimIndent()
