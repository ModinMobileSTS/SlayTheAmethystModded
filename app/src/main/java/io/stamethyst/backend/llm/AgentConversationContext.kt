package io.stamethyst.backend.llm

import dev.langchain4j.agent.tool.ToolExecutionRequest
import dev.langchain4j.data.message.AiMessage
import dev.langchain4j.data.message.ChatMessage
import dev.langchain4j.data.message.Content
import dev.langchain4j.data.message.ImageContent
import dev.langchain4j.data.message.SystemMessage
import dev.langchain4j.data.message.TextContent
import dev.langchain4j.data.message.ToolExecutionResultMessage
import dev.langchain4j.data.message.UserMessage
import dev.langchain4j.model.chat.ChatModel
import dev.langchain4j.agent.tool.ToolSpecification
import dev.langchain4j.model.chat.StreamingChatModel
import dev.langchain4j.model.chat.response.ChatResponse
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.ceil

const val DEFAULT_AGENT_CONTEXT_LIMIT = 262_000

/**
 * Leading text of the user message that carries images read by a tool.
 *
 * OpenAI-compatible chat APIs accept only text inside a tool result, so media is extracted and
 * re-sent as a user turn after the tool batch, matching OpenCode V2's message conversion.
 */
const val SYNTHETIC_ATTACHMENT_PROMPT = "Attached image(s) from tool result:"

/** Flat prompt cost for one image. Providers price images by resolution; this stays deliberately high. */
const val AGENT_IMAGE_TOKEN_ESTIMATE = 1_600

@Serializable
data class AgentContextToolCall(val id: String, val name: String, val arguments: String)

@Serializable
data class AgentContextAttachment(
    val name: String,
    /** UTF-8 content of a text attachment; empty for an image. */
    val content: String = "",
    /** MIME type: text/plain for pasted text, image/png or image/jpeg for a picture. */
    val mime: String = "text/plain",
    /** Base64 payload of an image attachment; empty for text. Never sent to the model as text. */
    val data: String = "",
) {
    val isImage: Boolean get() = mime.startsWith("image/")
    internal val isValidImage by lazy { AgentImages.isValidAttachment(mime, data) }
}

/** Explains an image to a model that cannot view it, instead of failing the whole turn. */
internal fun imageInputPlaceholder(attachment: AgentContextAttachment): String =
    "[Attached ${attachment.mime}: ${attachment.name}. This model cannot view images; " +
        "ask the user to describe it or enable image input in the LLM settings.]"

private fun AgentContextAttachment.toImageContent(supportsImageInput: Boolean): Content = when {
    !supportsImageInput -> TextContent.from(imageInputPlaceholder(this))
    !isValidImage -> TextContent.from("[Image not sent: $name ($mime) is damaged or unreadable.]")
    else -> ImageContent.from(data, mime)
}

/** One user turn that shows tool-read images to a vision model. */
internal fun agentMediaUserMessage(
    media: List<AgentContextAttachment>,
    supportsImageInput: Boolean,
): UserMessage = UserMessage.from(
    *buildList<Content> {
        add(TextContent.from(SYNTHETIC_ATTACHMENT_PROMPT))
        media.forEach { image ->
            add(image.toImageContent(supportsImageInput))
        }
    }.toTypedArray(),
)

/** Durable protocol messages, separate from the UI's truncated tool previews. */
@Serializable
data class AgentContextMessage(
    val sourceMessageId: Long,
    val role: String,
    val text: String = "",
    val calls: List<AgentContextToolCall> = emptyList(),
    val callId: String = "",
    val toolName: String = "",
    val thinking: String? = null,
    /** Internal append-only state notice, not a new user goal. */
    val patchState: String? = null,
    val attachments: List<AgentContextAttachment> = emptyList(),
) {
    fun toChatMessages(supportsImageInput: Boolean = true): List<ChatMessage> = when (role) {
        "user" -> listOf(userChatMessage(supportsImageInput))
        // Some OpenAI-compatible gateways translate tool_calls into Anthropic tool_use blocks
        // only when the assistant message has a concrete content field. Keep an empty string
        // instead of null for tool-call turns so the preceding tool_use is not dropped.
        "assistant" -> listOf(AiMessage.builder().text(if (calls.isEmpty()) text.ifBlank { null } else text)
            .thinking(thinking)
            .toolExecutionRequests(calls.map {
                ToolExecutionRequest.builder().id(it.id).name(it.name).arguments(it.arguments).build()
            }).build())
        "tool" -> listOf(ToolExecutionResultMessage.from(callId, toolName, text))
        else -> error("Unsupported context role: $role")
    }

    private fun userChatMessage(supportsImageInput: Boolean): UserMessage {
        val prompt = buildString {
            append(text)
            attachments.filterNot { it.isImage }.forEach { append("\n\nAttachment: ${it.name}\n${it.content}") }
        }
        val images = attachments.filter { it.isImage }
        if (images.isEmpty()) return UserMessage.from(prompt)
        val contents = buildList<Content> {
            if (prompt.isNotBlank()) add(TextContent.from(prompt))
            images.forEach { image ->
                add(image.toImageContent(supportsImageInput))
            }
        }
        return UserMessage.from(*contents.toTypedArray())
    }
}

@Serializable
data class AgentContextState(
    val messages: List<AgentContextMessage> = emptyList(),
    val summary: String = "",
    val summarizedCount: Int = 0,
    val compactionCount: Int = 0,
    val activePatchId: String? = null,
    val modelKey: String = "",
    val estimatedTokens: Int? = null,
    val lastInputTokens: Int? = null,
    val lastOutputTokens: Int? = null,
    val estimateScale: Double = 1.0,
    val cacheStats: AgentCacheStats = AgentCacheStats(),
    /** V2 checkpoints include recent conversation as text, never as orphaned protocol messages. */
    val recent: String = "",
    val checkpointVersion: Int = 0,
    val measuredMessageCount: Int? = null,
    /** Tool call IDs whose oversized results were deterministically folded to defer full compaction. */
    val prunedToolCallIds: Set<String> = emptySet(),
) {
    /** Rollback invalidates a summary if any of its source messages were removed. */
    fun retainSources(ids: Set<Long>): AgentContextState {
        val retained = messages.filter { it.sourceMessageId in ids }
        val retainedCallIds = retained.mapNotNullTo(HashSet()) { it.callId.takeIf(String::isNotEmpty) }
        val summaryValid = messages.take(summarizedCount).all { it.sourceMessageId in ids }
        return copy(
            messages = retained,
            summary = if (summaryValid) summary else "",
            recent = if (summaryValid) recent else "",
            summarizedCount = if (summaryValid) summarizedCount else 0,
            estimatedTokens = null,
            lastInputTokens = null,
            lastOutputTokens = null,
            measuredMessageCount = null,
            activePatchId = if (retained == messages) activePatchId else inferActivePatch(retained),
            prunedToolCallIds = prunedToolCallIds.filterTo(LinkedHashSet()) { it in retainedCallIds },
        )
    }

    /** Never replay a tool with unknown side effects after interruption. */
    fun closeInterruptedTools(): AgentContextState {
        val repaired = ArrayList<AgentContextMessage>()
        var index = 0
        while (index < messages.size) {
            val message = messages[index++]
            if (message.role == "tool") continue
            repaired += message
            if (message.calls.isEmpty()) continue
            val results = ArrayList<AgentContextMessage>()
            while (index < messages.size && messages[index].role == "tool") results += messages[index++]
            // Do not replay a stale result from another assistant turn. Providers that enforce
            // tool ordering reject an orphaned tool_result when its tool_use is not immediately
            // present in the preceding assistant message.
            val callsById = message.calls.associateBy { it.id }
            val matched = HashSet<String>()
            results.forEach { result ->
                if (result.callId in callsById && matched.add(result.callId)) repaired += result
            }
            message.calls.forEach { call ->
                if (call.id !in matched) repaired += AgentContextMessage(
                    sourceMessageId = message.sourceMessageId,
                    role = "tool",
                    callId = call.id,
                    toolName = call.name,
                    text = if (call.name == ASK_USER) "No user answer was recorded. Do not assume a choice."
                    else "Execution was interrupted. The outcome is unknown. Inspect files/state before retrying; do not assume failure or success.",
                )
            }
        }
        // A summary boundary must never split an assistant tool-call group. Otherwise the next
        // request can contain a tool_result whose preceding message is no longer its tool_use.
        // That is rejected by Anthropic-compatible gateways even when the durable records looked
        // valid before the boundary was applied.
        var safeSummarizedCount = summarizedCount.coerceIn(0, repaired.size)
        if (safeSummarizedCount < repaired.size && repaired[safeSummarizedCount].role == "tool") {
            var groupStart = safeSummarizedCount
            while (groupStart > 0 && repaired[groupStart - 1].role == "tool") groupStart--
            if (groupStart > 0 && repaired[groupStart - 1].role == "assistant" &&
                repaired[groupStart - 1].calls.isNotEmpty()
            ) {
                safeSummarizedCount = groupStart - 1
            }
        }
        val changedMessages = repaired != messages
        val changedBoundary = safeSummarizedCount != summarizedCount
        return if (!changedMessages && !changedBoundary) {
            this
        } else {
            copy(
                messages = repaired,
                summary = if (changedMessages || changedBoundary) "" else summary,
                recent = if (changedMessages || changedBoundary) "" else recent,
                measuredMessageCount = null,
                summarizedCount = if (changedMessages || changedBoundary) 0 else safeSummarizedCount,
            )
        }
    }

    companion object {
        fun inferActivePatch(messages: List<AgentContextMessage>): String? = messages.asReversed().firstNotNullOfOrNull { message ->
            if (message.patchState != null) message.patchState else if (message.role != "tool" || message.toolName !in setOf(
                    "create_agent_patch_workspace",
                    "create_agent_patch_mod", // Legacy sessions may still contain the old tool name.
                )) null else runCatching {
                Json.parseToJsonElement(message.text).jsonObject["patch_id"]?.jsonPrimitive?.content
            }.getOrNull()
        }
    }
}

/** Approximation for unknown provider tokenizers; calibrated upwards by actual prompt usage. */
object AgentTokenEstimate {
    fun text(value: String): Int {
        var ascii = 0L
        var other = 0L
        value.forEach { if (it.code < 128) ascii++ else other++ }
        return ((ascii + 2) / 3 + (other * 3 + 1) / 2).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    fun message(value: AgentContextMessage): Int {
        val images = value.attachments.filter { it.isImage }
        val textOnly = if (images.isEmpty()) value else value.copy(attachments = value.attachments.filterNot { it.isImage })
        // Base64 never becomes prompt text; charge each image a flat, conservative amount instead.
        return text(Json.encodeToString(textOnly)) + 16 + images.size * AGENT_IMAGE_TOKEN_ESTIMATE
    }
}

class AgentContextCapacityException(message: String) : IllegalStateException(message)
class AgentCompactionException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/** One snapshot per compaction: the transport pair and its own budget must change together. */
data class AgentCompactionTarget(
    val model: ChatModel,
    val streamingModel: StreamingChatModel? = null,
    val budget: AgentContextBudget,
)

/** Only successful, validated summaries replace the active prefix. The archive is never deleted. */
class AgentContextManager(
    initial: AgentContextState,
    private val systemPrompt: String,
    private val toolSchema: String,
    var budget: AgentContextBudget,
    private var sourceMessageId: Long,
    private val model: ChatModel,
    private val checkpoint: (AgentContextState) -> Unit,
    private val checkCancelled: () -> Unit = {},
    private val toolSpecifications: List<ToolSpecification> = emptyList(),
    private val streamingModel: StreamingChatModel? = null,
    private val summaryTimeoutMillis: Long = 120_000,
    private val onCompaction: (AgentCompactionProgress) -> Unit = {},
    /** When false, images are replaced by a short text notice instead of an image part. */
    val supportsImageInput: Boolean = true,
    private val onExecutionStep: (AgentExecutionStep) -> Unit = {},
    private val currentCompactionTarget: (() -> AgentCompactionTarget)? = null,
    private val requestControl: AgentRequestControl? = null,
    private val requestClock: AgentRequestClock = AgentRequestClock.SYSTEM,
    private val initialEnvironmentContext: (() -> String?)? = null,
) {
    var state: AgentContextState = initial.closeInterruptedTools()
        private set

    private var compactionTarget: AgentCompactionTarget? = null

    fun updateCompactionTarget(target: AgentCompactionTarget) {
        compactionTarget = target
    }

    fun switchModel(modelKey: String, contextLimit: Int) {
        switchModel(modelKey, AgentContextBudget(contextLimit))
    }

    fun switchModel(modelKey: String, nextBudget: AgentContextBudget, summaryTarget: AgentCompactionTarget? = null) {
        budget = nextBudget
        if (summaryTarget != null) updateCompactionTarget(summaryTarget)
        if (state.modelKey == modelKey) return
        state = state.copy(modelKey = modelKey, estimateScale = 1.0,
            lastInputTokens = null, lastOutputTokens = null, measuredMessageCount = null,
            cacheStats = AgentCacheStats(endpoint = state.cacheStats.endpoint))
        persist()
    }

    private fun activeRecords(value: AgentContextState = state): List<AgentContextMessage> {
        val tail = value.messages.drop(value.summarizedCount)
        if (value.checkpointVersion >= 2) return tail
        val lastUser = value.messages.indexOfLast { it.role == "user" && it.patchState == null }
        // A long tool loop may compact part of the current turn. Keep its user request verbatim.
        return if (lastUser >= 0 && lastUser < value.summarizedCount) listOf(value.messages[lastUser]) + tail else tail
    }

    private fun memory(value: AgentContextState): String = AgentContextCompaction.memory(value.summary, value.recent)

    private fun fixedEstimate(value: AgentContextState): Long =
        AgentTokenEstimate.text(systemPrompt).toLong() + AgentTokenEstimate.text(memory(value)) +
            AgentTokenEstimate.text(toolSchema) + 64L

    private fun effectiveRecord(record: AgentContextMessage, value: AgentContextState): AgentContextMessage {
        if (record.role != "tool" || record.callId.isEmpty() || record.callId !in value.prunedToolCallIds) {
            return record
        }
        return record.copy(text = prunedToolPlaceholder(record), attachments = emptyList())
    }

    private fun rawEstimate(value: AgentContextState): Int {
        val total = fixedEstimate(value) +
            activeRecords(value).sumOf { AgentTokenEstimate.message(effectiveRecord(it, value)).toLong() }
        return total.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    private fun estimate(value: AgentContextState): Int {
        val anchor = value.measuredMessageCount
        if (anchor != null && anchor in value.summarizedCount..value.messages.size && value.lastInputTokens != null) {
            val output = value.messages.getOrNull(anchor)
            val measuredOutput = value.lastOutputTokens?.takeIf { output?.role == "assistant" }
            val since = value.messages.drop(anchor + if (measuredOutput != null) 1 else 0)
            return (value.lastInputTokens.toLong() + (measuredOutput ?: 0) + since
                .sumOf { AgentTokenEstimate.message(effectiveRecord(it, value)).toLong() }).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        return ceil(rawEstimate(value) * value.estimateScale).coerceAtMost(Int.MAX_VALUE.toDouble()).toInt()
    }

    fun persist() {
        checkCancelled()
        val next = state.copy(estimatedTokens = estimate(state))
        checkpoint(next)
        state = next
    }

    fun append(message: ChatMessage, media: List<AgentContextAttachment> = emptyList()) {
        require(media.all { it.isImage }) { "Only image attachments may accompany a tool result." }
        val record = when (message) {
            is AiMessage -> AgentContextMessage(sourceMessageId, "assistant", message.text().orEmpty(),
                message.toolExecutionRequests().map { AgentContextToolCall(it.id(), it.name(), it.arguments()) },
                thinking = message.thinking())
            is ToolExecutionResultMessage -> AgentContextMessage(sourceMessageId, "tool", message.text(),
                callId = message.id(), toolName = message.toolName(), attachments = media)
            else -> error("Only completed assistant/tool messages may be appended")
        }
        state = state.copy(messages = state.messages + record)
        persist()
    }

    fun appendInput(message: AgentContextMessage, assistantMessageId: Long) {
        require(message.role == "user")
        sourceMessageId = assistantMessageId
        state = state.copy(messages = state.messages + message)
        persist()
    }

    fun observe(response: ChatResponse, requestEstimate: Int) {
        val usage = response.tokenUsage()
        val cacheUsage = AgentCacheUsage.from(response, state.cacheStats.inputExcludesCached)
        val input = cacheUsage.input?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt()
        val observed = if (input != null && requestEstimate > 0) input.toDouble() / requestEstimate else 1.0
        state = state.copy(
            lastInputTokens = input,
            lastOutputTokens = usage?.outputTokenCount(),
            measuredMessageCount = if (input != null) state.messages.size else null,
            estimateScale = maxOf(state.estimateScale, observed * 1.1),
            cacheStats = state.cacheStats.observe(cacheUsage),
        )
        persist()
    }

    fun requestEstimate(): Int = rawEstimate(state)

    fun setActivePatch(patchId: String?) {
        state = state.copy(activePatchId = patchId)
        persist()
    }

    fun prepare(force: Boolean = false, manual: Boolean = false): List<ChatMessage> {
        checkCancelled()
        // Re-run repair before every request. A persisted context may have been created by an
        // older build with a summary boundary between an assistant tool_use and its tool_result,
        // and a long-running turn may also have changed the active tail since initialization.
        val repaired = state.closeInterruptedTools()
        if (repaired != state) {
            state = repaired
            persist()
        }
        appendPatchStateIfNeeded()
        if (manual || force) {
            compact(if (manual) "manual" else "overflow")
            appendPatchStateIfNeeded()
        } else if (shouldCompactAutomatically()) {
            // Try zero-cost deterministic pruning of stale large read/decompile outputs before paying for LLM compaction.
            if (!pruneStaleToolOutputsIfHelpful()) {
                compact("auto")
                appendPatchStateIfNeeded()
            }
        }
        persist()
        if (estimate(state) >= budget.inputLimit) throw AgentContextCapacityException(
            "The latest request, system prompt and tools exceed the input token limit (${budget.inputLimit} tokens). " +
                "Reduce attachments/request size or configure the provider's actual context limit.",
        )
        return buildList {
            add(SystemMessage.from(systemPrompt))
            if (state.summary.isNotBlank()) add(UserMessage.from(memory(state)))
            // Tool media becomes one user turn after the whole tool batch, never between tool
            // results: OpenAI-compatible APIs require all tool messages to follow their call.
            val pendingMedia = ArrayList<AgentContextAttachment>()
            fun flushMedia() {
                if (pendingMedia.isEmpty()) return
                add(agentMediaUserMessage(pendingMedia.toList(), supportsImageInput))
                pendingMedia.clear()
            }
            activeRecords().forEach { rawRecord ->
                val record = effectiveRecord(rawRecord, state)
                if (record.role != "tool") flushMedia()
                addAll(record.toChatMessages(supportsImageInput))
                if (record.role == "tool") pendingMedia += record.attachments.filter { it.isImage }
            }
            flushMedia()
        }
    }

    /**
     * Folds older oversized read/decompile/search tool outputs (leaving the most recent tool
     * results intact and preserving the durable message archive). Runs only when the automatic
     * compaction threshold is reached so normal turns keep an untouched KV-cache prefix.
     */
    internal fun pruneStaleToolOutputsIfHelpful(): Boolean {
        val active = activeRecords()
        val toolIndices = active.indices.filter { active[it].role == "tool" }
        if (toolIndices.size <= KEEP_RECENT_TOOL_RESULTS) return false
        val olderToolIndices = toolIndices.dropLast(KEEP_RECENT_TOOL_RESULTS)
        val candidates = olderToolIndices.mapNotNull { idx ->
            val record = active[idx]
            if (record.callId.isEmpty() || record.callId in state.prunedToolCallIds) return@mapNotNull null
            if (record.toolName !in PRUNABLE_TOOL_NAMES) return@mapNotNull null
            if (record.attachments.any { it.isImage }) return@mapNotNull null
            if (record.text.length < PRUNE_MIN_TOOL_CHARS) return@mapNotNull null
            record.callId
        }
        if (candidates.isEmpty()) return false
        val beforeTokens = estimate(state)
        val candidateState = state.copy(
            prunedToolCallIds = state.prunedToolCallIds + candidates,
            measuredMessageCount = null,
        )
        val afterTokens = estimate(candidateState)
        val tail = candidateState.messages.drop(candidateState.summarizedCount)
        val batch = tail.takeLastWhile { it.role == "tool" }
            .sumOf { AgentTokenEstimate.message(effectiveRecord(it, candidateState)).toLong() }
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val threshold = budget.compactionThreshold(batch)
        if (afterTokens >= threshold || beforeTokens - afterTokens < PRUNE_MIN_SAVED_TOKENS) {
            return false
        }
        state = candidateState
        persist()
        return true
    }

    private fun prunedToolPlaceholder(record: AgentContextMessage): String {
        val target = runCatching {
            val obj = Json.parseToJsonElement(record.text).jsonObject
            listOf("path", "class_name", "target_class", "entry", "pattern")
                .firstNotNullOfOrNull { key -> obj[key]?.jsonPrimitive?.content?.takeIf(String::isNotBlank)?.let { "$key=$it" } }
        }.getOrNull()
        val detail = target?.let { " ($it)" }.orEmpty()
        return "[Pruned older ${record.toolName} output$detail, ${record.text.length} chars; re-run ${record.toolName} if you need the full content again.]"
    }

    private fun shouldCompactAutomatically(): Boolean {
        val tokens = estimate(state)
        if (tokens >= budget.inputLimit) return true
        val tail = state.messages.drop(state.summarizedCount)
        // A user-only request cannot usefully be summarized. A checkpoint by itself must not
        // repeatedly compact simply because the summary landed inside the reserved headroom.
        if (tail.none { it.role == "assistant" || it.role == "tool" }) return false
        val batch = tail.takeLastWhile { it.role == "tool" }
            .sumOf { AgentTokenEstimate.message(it).toLong() }.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val threshold = budget.compactionThreshold(batch)
        if (tokens < threshold) return false
        if (state.summary.isNotBlank() && state.checkpointVersion >= 2) {
            val baseline = ceil(fixedEstimate(state) * state.estimateScale)
                .coerceAtMost(Int.MAX_VALUE.toDouble()).toInt()
            val minimumGrowth = maxOf(1, (budget.inputLimit - threshold) / 2)
            if (tokens.toLong() - baseline < minimumGrowth) return false
        }
        return true
    }

    /** Never rewrite an earlier prompt when a workspace is created or selected. */
    private fun appendPatchStateIfNeeded() {
        val patch = state.activePatchId
        val previous = activeRecords().lastOrNull { it.patchState != null }?.patchState
        if (previous == null && state.summary.isBlank() && state.messages.none { it.patchState != null }) {
            val snapshot = initialEnvironmentContext?.invoke()?.takeIf(String::isNotBlank)
            if (snapshot != null) {
                state = state.copy(messages = state.messages + AgentContextMessage(
                    sourceMessageId, "user", snapshot, patchState = patch.orEmpty(),
                ))
                return
            }
        }
        if (previous.orEmpty() == patch.orEmpty()) return
        state = state.copy(messages = state.messages + AgentContextMessage(
            sourceMessageId, "user",
            if (patch == null) "Launcher state update (not a new user request): No writable workspace is selected."
            else "Launcher state update (not a new user request): Current active patch ID: $patch; workspace: /patch_source/$patch/. Relative file paths use this patch. Explicit virtual paths keep their target.",
            patchState = patch.orEmpty(),
        ))
    }

    private fun compact(reason: String) {
        val original = state
        val target = currentCompactionTarget?.invoke() ?: compactionTarget
            ?: AgentCompactionTarget(model, streamingModel, budget)
        val compactor = AgentContextCompaction(target.model, target.streamingModel, systemPrompt, toolSchema,
            toolSpecifications, target.budget, summaryTimeoutMillis, checkCancelled, onCompaction, onExecutionStep,
            requestControl, requestClock)
        compactor.run(original, reason) { summary, recent ->
            val candidate = original.copy(summary = summary, recent = recent, checkpointVersion = 2,
                summarizedCount = original.messages.size, compactionCount = original.compactionCount + 1,
                measuredMessageCount = null, estimateScale = 1.0)
            if (reason != "manual" && estimate(candidate) >= estimate(original)) throw AgentCompactionException(
                "Compaction did not reduce the context. Original messages were retained.",
            )
            if (estimate(candidate) >= budget.inputLimit) throw AgentContextCapacityException(
                "The checkpoint and latest exchange exceed the context budget. Reduce the request or correct the context limit.",
            )
            checkCancelled()
            val next = candidate.copy(estimatedTokens = estimate(candidate))
            checkpoint(next)
            state = next
        }
    }
    private companion object {
        const val KEEP_RECENT_TOOL_RESULTS = 6
        const val PRUNE_MIN_TOOL_CHARS = 3_000
        const val PRUNE_MIN_SAVED_TOKENS = 1_000
        val PRUNABLE_TOOL_NAMES = setOf(
            "decompile_agent_class",
            "decompile_agent_api_class",
            "read_agent_workspace_file",
            "read_agent_mod_resource",
            "inspect_agent_patch_target",
            "describe_agent_api_class",
            "inspect_agent_class",
            "search_agent_mod",
            "grep_agent_workspace",
            "list_agent_mod_entries",
            "list_agent_workspace",
            "glob_agent_workspace",
        )
    }
}

fun isAgentContextOverflow(error: Throwable): Boolean = generateSequence(error) { it.cause }
    .take(8).any {
        val message = it.message.orEmpty().lowercase()
        listOf("context_length_exceeded", "maximum context length", "context window", "context limit",
            "too many tokens", "prompt is too long", "input is too long").any(message::contains)
    }
