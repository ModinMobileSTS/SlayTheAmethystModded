package io.stamethyst.ui.aimod

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import io.stamethyst.LauncherActivity
import io.stamethyst.R
import io.stamethyst.backend.background.BackgroundExecutionLock
import io.stamethyst.backend.background.ForegroundServiceSupport
import io.stamethyst.backend.llm.AgentToolExecutionEvent
import io.stamethyst.backend.llm.AgentExecutionStep
import io.stamethyst.backend.llm.AgentQuestionDismissed
import io.stamethyst.backend.llm.AgentUserQuestions
import io.stamethyst.backend.llm.AgentStepKind
import io.stamethyst.backend.llm.AgentStepStatus
import io.stamethyst.backend.llm.agentErrorStep
import io.stamethyst.backend.llm.DEFAULT_LLM_REQUEST_TIMEOUT_SECONDS
import io.stamethyst.backend.llm.LlmSettingsRepository
import io.stamethyst.backend.llm.MAX_LLM_REQUEST_TIMEOUT_SECONDS
import io.stamethyst.backend.llm.MIN_LLM_REQUEST_TIMEOUT_SECONDS
import io.stamethyst.backend.mods.AgentPatchModManager
import io.stamethyst.backend.notify.ForegroundNotificationIds
import io.stamethyst.config.RuntimePaths
import io.stamethyst.navigation.Route
import kotlin.concurrent.thread
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal fun applyToolExecutionEvent(
    message: AiEditorMessage,
    event: AgentToolExecutionEvent,
    json: Json = Json { ignoreUnknownKeys = true },
): AiEditorMessage {
    val step = event.startedAtMs?.let { started ->
        AgentExecutionStep(event.id, AgentStepKind.TOOL, event.name, historyToolDetail(event.arguments),
            started, event.elapsedMs, when {
                event.failed -> AgentStepStatus.FAILED
                event.result != null -> AgentStepStatus.COMPLETED
                else -> AgentStepStatus.RUNNING
            }, inputTokens = 0, outputTokens = 0)
    }
    var recorded = step?.let(message::withExecutionStep) ?: message
    if (event.failed) {
        val error = agentErrorStep("TOOL: ${event.name}", historyToolError(event.result, event.errorDetail), event.id)
        // A repeated terminal callback updates neither the position nor the occurrence timestamp.
        if (message.executionSteps.none { it.id == error.id }) recorded = recorded.withExecutionStep(error)
    }
    if (event.result == null) {
        val orderedParts = buildList {
            addAll(message.parts)
            if (message.parts.isEmpty() && message.text.isNotBlank()) {
                add(AiMessagePart(AiMessagePartKind.TEXT, content = message.text))
            }
            add(AiMessagePart(AiMessagePartKind.TOOL, toolId = event.id))
        }
        return recorded.copy(
            text = "",
            tools = message.tools + AiToolCall(
                id = event.id,
                name = event.name,
                arguments = event.arguments,
                precedingText = message.text,
            ),
            parts = orderedParts,
        )
    }

    val displayResult = runCatching {
        json.parseToJsonElement(event.result).jsonObject["content"]?.jsonPrimitive?.content
    }.getOrNull() ?: event.result
    return recorded.copy(tools = message.tools.map { tool ->
        if (tool.id == event.id) {
            tool.copy(
                result = displayResult.take(12_000),
                failed = event.failed,
                truncated = displayResult.length > 12_000,
                imageAttachments = event.attachments.filter { it.isImage }.map {
                    AiAttachment(name = it.name, mime = it.mime, data = it.data)
                },
            )
        } else {
            tool
        }
    })
}

internal data class EditorQuestionOwner(
    val modId: String,
    val conversationId: String,
    val questions: AgentUserQuestions,
)

class AiAgentExecutionService : Service() {
    companion object {
        const val ACTION_RUN = "io.stamethyst.action.AI_AGENT_RUN"
        const val ACTION_CANCEL = "io.stamethyst.action.AI_AGENT_CANCEL"
        const val EXTRA_JOB_ID = "io.stamethyst.extra.AI_AGENT_JOB_ID"
        const val EXTRA_MOD_ID = "io.stamethyst.extra.AI_AGENT_MOD_ID"

        private const val CHANNEL_ID = "ai_agent_execution"
        private val NOTIFICATION_ID = ForegroundNotificationIds.AI_AGENT
        private const val LOG_TAG = "AiAgentService"

        /**
         * The wake lock is renewed far more often than it expires, so a job that keeps making
         * progress (stream deltas, tool rounds, compaction) never loses it. The lease itself is
         * sized from the request timeout, which covers a whole silent non-streaming response.
         */
        private const val WAKE_LOCK_RENEW_INTERVAL_MS = 60_000L
        private const val WAKE_LOCK_MARGIN_MS = 120_000L
        private const val MIN_WAKE_LOCK_LEASE_MS = 5 * 60_000L

        private val runningJobs = AiAgentRunningJobs()
        @Volatile
        private var runningService: AiAgentExecutionService? = null
        private val mutableOutputSpeeds = kotlinx.coroutines.flow.MutableStateFlow<Map<Pair<String, String>, Double>>(emptyMap())
        internal val outputSpeeds: kotlinx.coroutines.flow.StateFlow<Map<Pair<String, String>, Double>> = mutableOutputSpeeds
        private val mutableQuestionOwner = kotlinx.coroutines.flow.MutableStateFlow<EditorQuestionOwner?>(null)
        internal val questionOwner: kotlinx.coroutines.flow.StateFlow<EditorQuestionOwner?> = mutableQuestionOwner
        internal val isRunning = runningJobs.isRunning
        internal val activeEditorRoute = runningJobs.activeEditorRoute

        private fun AiAgentJobRecord.editorRoute() = Route.AiModEditor(
            storagePath = storagePath,
            modName = modName,
            modId = modId,
            conversationId = conversationId,
        )

        internal fun isJobRunning(jobId: String): Boolean = runningJobs.contains(jobId)

        internal fun reserve(jobId: String): Boolean = runningJobs.reserve(jobId)

        internal fun release(jobId: String) { runningJobs.remove(jobId) }

        internal fun start(context: Context, job: AiAgentJobRecord) {
            val intent = Intent(context.applicationContext, AiAgentExecutionService::class.java).apply {
                action = ACTION_RUN
                putExtra(EXTRA_JOB_ID, job.jobId)
                putExtra(EXTRA_MOD_ID, job.modId)
            }
            runningJobs.add(job.jobId, job.editorRoute())
            ForegroundServiceSupport.startForegroundServiceCompat(context.applicationContext, intent)
                .onFailure { error ->
                    runningJobs.remove(job.jobId)
                    throw error
                }
        }

        internal fun cancel(context: Context, jobId: String, modId: String) {
            val appContext = context.applicationContext
            val active = runningService
            if (active != null) {
                Handler(active.mainLooper).post {
                    runCatching { active.cancelJob(jobId, modId, 0) }
                        .onFailure { Log.w(LOG_TAG, "Failed to cancel AI job $jobId", it) }
                }
                return
            }
            val intent = Intent(appContext, AiAgentExecutionService::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_JOB_ID, jobId)
                putExtra(EXTRA_MOD_ID, modId)
            }
            if (!ForegroundServiceSupport.safeStartService(appContext, intent, LOG_TAG, "cancel")) {
                cancelStoredJobWithoutService(appContext, jobId, modId)
            }
        }

        private fun cancelStoredJobWithoutService(appContext: Context, jobId: String, modId: String) {
            runCatching {
                val jobStore = AiAgentJobStore(appContext, modId)
                val job = jobStore.find(jobId)
                if (job != null && job.status == AiAgentJobStatus.RUNNING) {
                    val message = appContext.getString(R.string.ai_mod_editor_error_stopped)
                    val conversationStore = AiConversationStore(
                        RuntimePaths.agentModConversationsRoot(
                            appContext,
                            AgentPatchModManager.parentModSegment(modId),
                        ),
                    )
                    conversationStore.updateMessage(
                        job.conversationId,
                        job.assistantMessageId,
                        includeExecutionSteps = true,
                    ) {
                        it.withExecutionProblem(message, AgentStepStatus.CANCELLED)
                            .copy(streaming = false, failed = true, retryMessage = "", errorMessage = message)
                    }
                    jobStore.update(job.jobId) {
                        it.copy(status = AiAgentJobStatus.CANCELLED, errorMessage = message)
                    }
                }
            }.onFailure { Log.w(LOG_TAG, "Failed to cancel stored AI job $jobId outside service", it) }
            runningJobs.remove(jobId)
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val workerLock = Any()
    private val executionLock by lazy {
        BackgroundExecutionLock(
            context = this,
            tagSuffix = "ai-agent",
            logTag = LOG_TAG,
            leaseMsProvider = ::wakeLockLease,
            renewIntervalMs = WAKE_LOCK_RENEW_INTERVAL_MS,
        )
    }
    @Volatile
    private var workerThread: Thread? = null
    @Volatile
    private var workerJobId: String? = null
    @Volatile
    private var workerModId: String? = null
    @Volatile
    private var workerJob: AiAgentJobRecord? = null
    @Volatile
    private var lastStartId: Int = 0
    @Volatile
    private var followUpScheduled: Boolean = false
    @Volatile
    private var cancellationRequested = false
    @Volatile
    private var serviceDestroyed = false
    @Volatile
    private var workerRequestControl: io.stamethyst.backend.llm.AgentRequestControl? = null

    override fun onCreate() {
        super.onCreate()
        runningService = this
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (startId > 0) {
            lastStartId = startId
        }
        val safeIntent = intent ?: run {
            stopWhenIdle(startId)
            return START_NOT_STICKY
        }
        val jobId = safeIntent.getStringExtra(EXTRA_JOB_ID).orEmpty()
        val modId = safeIntent.getStringExtra(EXTRA_MOD_ID).orEmpty()

        // Fulfill Android's startForegroundService() contract before validating extras so a
        // malformed ACTION_RUN intent never crashes the process with a 5-second FGS timeout.
        if (safeIntent.action == ACTION_RUN) {
            ensureNotificationChannel()
            val foregroundResult = ForegroundServiceSupport.startForegroundDataSync(
                service = this,
                notificationId = NOTIFICATION_ID,
                notification = buildNotification("正在准备 AI 任务"),
            )
            if (foregroundResult.isFailure) {
                Log.w(LOG_TAG, "Unable to enter foreground for AI job $jobId", foregroundResult.exceptionOrNull())
                if (jobId.isNotBlank()) {
                    runningJobs.remove(jobId)
                    if (modId.isNotBlank()) {
                        runCatching {
                            val store = AiAgentJobStore(applicationContext, modId)
                            store.find(jobId)?.let {
                                markFailed(it, store, foregroundResult.exceptionOrNull()?.message ?: "Foreground start rejected")
                            }
                        }
                    }
                }
                stopWhenIdle(startId)
                return START_NOT_STICKY
            }
        }
        if (jobId.isBlank() || modId.isBlank()) {
            stopWhenIdle(startId)
            return START_NOT_STICKY
        }

        // Storage failures must not escape onStartCommand: an uncaught exception here takes the
        // whole launcher process down. Report the job as failed and leave the app alive instead.
        when (safeIntent.action) {
            ACTION_CANCEL -> runCatching { cancelJob(jobId, modId, startId) }
                .onFailure { Log.w(LOG_TAG, "Failed to cancel AI job $jobId", it) }
            ACTION_RUN -> runCatching { startJob(jobId, modId, startId) }
                .onFailure { error ->
                    Log.w(LOG_TAG, "Failed to start AI job $jobId", error)
                    runningJobs.remove(jobId)
                    runCatching {
                        val store = AiAgentJobStore(applicationContext, modId)
                        store.find(jobId)?.let {
                            markFailed(it, store, error.message ?: error.javaClass.simpleName)
                        }
                    }.onFailure { Log.w(LOG_TAG, "Failed to record AI job failure $jobId", it) }
                    stopWhenIdle(startId)
                }
            else -> stopWhenIdle(startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(LOG_TAG, "Foreground dataSync timeout reached (startId=$startId, fgsType=$fgsType); cancelling AI job")
        cancellationRequested = true
        workerRequestControl?.cancel("AI foreground service timeout")
        synchronized(workerLock) {
            followUpScheduled = false
            workerThread?.interrupt()
        }
        releaseWakeLock()
        ForegroundServiceSupport.stopForegroundRemoveCompat(this)
        stopSelf(startId)
    }

    override fun onDestroy() {
        if (runningService === this) runningService = null
        serviceDestroyed = true
        workerRequestControl?.cancel("AI service destroyed")
        val threadToInterrupt: Thread?
        val jobIdToRelease: String?
        synchronized(workerLock) {
            followUpScheduled = false
            threadToInterrupt = workerThread
            jobIdToRelease = workerJobId
            workerThread = null
            workerJobId = null
            workerModId = null
            workerJob = null
        }
        jobIdToRelease?.let(runningJobs::remove)
        threadToInterrupt?.interrupt()
        releaseWakeLock()
        super.onDestroy()
    }

    private fun startJob(jobId: String, modId: String, startId: Int) {
        synchronized(workerLock) {
            followUpScheduled = false
            if (workerThread != null) {
                if (workerJobId != jobId) {
                    val store = AiAgentJobStore(applicationContext, modId)
                    store.find(jobId)?.let { markFailed(it, store, "Another AI task is running.") }
                    runningJobs.remove(jobId)
                }
                return
            }
        }
        val jobStore = AiAgentJobStore(applicationContext, modId)
        val job = jobStore.find(jobId) ?: run {
            runningJobs.remove(jobId)
            stopWhenIdle(startId)
            return
        }
        if (job.status != AiAgentJobStatus.RUNNING) {
            runningJobs.remove(jobId)
            stopWhenIdle(startId)
            return
        }

        cancellationRequested = false
        serviceDestroyed = false
        val requestControl = io.stamethyst.backend.llm.AgentRequestControl()
        val questionOwner = EditorQuestionOwner(job.modId, job.conversationId, requestControl.userQuestions)
        val createdThread = thread(start = false, name = "STS-AiAgent-$jobId") {
            try {
                runJob(job, jobStore, startId, requestControl)
            } catch (error: Throwable) {
                runCatching { markFailed(job, jobStore, error.message ?: error.javaClass.simpleName) }
                finishWorker(job.jobId, startId)
            } finally {
                requestControl.close()
                mutableQuestionOwner.compareAndSet(questionOwner, null)
            }
        }
        synchronized(workerLock) {
            if (workerThread != null) {
                requestControl.close()
                return
            }
            workerJobId = jobId
            workerModId = modId
            workerJob = job
            workerRequestControl = requestControl
            workerThread = createdThread
        }
        runningJobs.add(jobId, job.editorRoute())
        acquireWakeLock()
        updateNotification("正在执行 AI 任务")
        mutableQuestionOwner.value = questionOwner
        createdThread.start()
    }

    internal fun cancelRunningJob(jobId: String): Boolean {
        val threadToInterrupt = synchronized(workerLock) {
            if (workerJobId != jobId) return false
            cancellationRequested = true
            workerThread
        }
        workerRequestControl?.cancel("AI task stopped")
        threadToInterrupt?.interrupt()
        return true
    }

    private fun cancelJob(jobId: String, modId: String, startId: Int) {
        if (cancelRunningJob(jobId)) {
            updateNotification("正在停止 AI 任务")
            return
        }
        val jobStore = AiAgentJobStore(applicationContext, modId)
        val job = jobStore.find(jobId) ?: run {
            runningJobs.remove(jobId)
            stopWhenIdle(startId)
            return
        }
        if (job.status == AiAgentJobStatus.RUNNING) {
            markCancelled(job, jobStore)
        }
        runningJobs.remove(jobId)
        // stopWhenIdle also releases the lease; this keeps the ordering explicit for the case where
        // the service never started this job and therefore never owned a worker thread.
        stopWhenIdle(startId)
    }

    private fun runJob(
        job: AiAgentJobRecord,
        jobStore: AiAgentJobStore,
        startId: Int,
        requestControl: io.stamethyst.backend.llm.AgentRequestControl,
    ) {
        val conversationStore = conversationStore(job.modId)
        val session = conversationStore.load(job.conversationId)
        val assistant = session?.messages?.firstOrNull { it.id == job.assistantMessageId }
        if (session == null || assistant == null) {
            markFailed(job, jobStore, "Conversation state is missing.")
            finishWorker(job.jobId, startId)
            return
        }

        val startedAt = System.currentTimeMillis()
        synchronized(mutableOutputSpeeds) {
            mutableOutputSpeeds.value = mutableOutputSpeeds.value - (job.modId to job.conversationId)
        }
        val accepting = java.util.concurrent.atomic.AtomicBoolean(true)
        val streamLock = Any()
        val textBuffer = StringBuilder()
        val thinkingBuffer = StringBuilder()
        val pendingParts = ArrayList<AiMessagePart>()
        var activeAssistantMessageId = job.assistantMessageId
        var lastFlush = 0L
        var lastCompactionFlush = 0L
        fun flush(force: Boolean = false) = synchronized(streamLock) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (!force && now - lastFlush < 250L) return@synchronized
            if (textBuffer.isEmpty() && thinkingBuffer.isEmpty()) return@synchronized
            updateAssistant(job, conversationStore, activeAssistantMessageId) { message ->
                message.copy(
                    text = message.text + textBuffer,
                    thinking = message.thinking + thinkingBuffer,
                    parts = coalesceAiParts(message.parts + pendingParts),
                )
            }
            textBuffer.setLength(0)
            thinkingBuffer.setLength(0)
            pendingParts.clear()
            lastFlush = now
            renewWakeLockIfDue(now)
        }
        fun checkActive() {
            if (serviceDestroyed || cancellationRequested || Thread.currentThread().isInterrupted) {
                throw java.util.concurrent.CancellationException("AI task stopped")
            }
            // Between model rounds the worker only touches this check, so it is also the cheapest
            // place to keep the lease fresh during long tool batches.
            renewWakeLockIfDue(android.os.SystemClock.elapsedRealtime())
        }
        val executor = AiModAgentExecutor(
            persistSelection = { id ->
                checkActive()
                checkNotNull(conversationStore.selectWorkspace(job.conversationId, id, fromTool = true))
            },
            requestControl = requestControl,
            onQuestionWaiting = {
                updateNotification(getString(R.string.ai_question_waiting))
                releaseWakeLock()
            },
            onQuestionAnswered = {
                checkActive()
                acquireWakeLock()
                updateNotification("AI 正在处理 ${job.modName}")
            },
            context = applicationContext,
            storagePath = job.storagePath,
            modName = job.modName,
            modId = job.modId,
            reasoningEffort = LlmSettingsRepository(applicationContext).get().reasoningEffort,
            onOutputSpeed = { speed ->
                synchronized(mutableOutputSpeeds) {
                    val key = job.modId to job.conversationId
                    mutableOutputSpeeds.value = (mutableOutputSpeeds.value - key).entries.toList().takeLast(63)
                        .associate { it.toPair() } + (key to speed)
                }
            },
            onExecutionStep = { step ->
                synchronized(streamLock) {
                    flush(true)
                    conversationStore.recordExecutionStep(job.conversationId, activeAssistantMessageId, step)
                }
            },
            onToolExecution = { event ->
                checkActive()
                synchronized(streamLock) { flush(true) }
                handleToolEvent(job, conversationStore, activeAssistantMessageId, event)
            },
            onText = { delta ->
                synchronized(streamLock) {
                    if (accepting.get() && !cancellationRequested && !serviceDestroyed) {
                        textBuffer.append(delta)
                        pendingParts += AiMessagePart(AiMessagePartKind.TEXT, content = delta)
                        flush()
                    }
                }
            },
            onThinking = { delta ->
                synchronized(streamLock) {
                    if (accepting.get() && !cancellationRequested && !serviceDestroyed) {
                        thinkingBuffer.append(delta)
                        pendingParts += AiMessagePart(AiMessagePartKind.THINKING, content = delta)
                        flush()
                    }
                }
            },
            onRetry = { retryNumber, delaySeconds, retryError ->
                val notice = getString(
                    R.string.ai_mod_editor_retry_notice,
                    retryNumber,
                    delaySeconds,
                    describeError(retryError),
                )
                synchronized(streamLock) {
                    flush(true)
                    activeAssistantMessageId = rotateAssistantForRetry(
                        job,
                        jobStore,
                        conversationStore,
                        activeAssistantMessageId,
                        notice,
                    )
                }
            },
            onContext = { state ->
                checkActive()
                conversationStore.updateContext(job.conversationId, state)
            },
            onCompaction = { progress ->
                synchronized(streamLock) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (progress.status != "running" || progress.summary.isEmpty() || now - lastCompactionFlush >= 250) {
                        flush(true)
                        updateAssistant(job, conversationStore, activeAssistantMessageId) { message ->
                            val part = AiMessagePart(AiMessagePartKind.COMPACTION,
                                kotlinx.serialization.json.Json.encodeToString(progress), toolId = progress.id)
                            val index = message.parts.indexOfFirst { it.kind == AiMessagePartKind.COMPACTION && it.toolId == progress.id }
                            val recorded = progress.executionStep()?.let(message::withExecutionStep) ?: message
                            recorded.copy(parts = if (index < 0) message.parts.filterNot { it.kind == AiMessagePartKind.COMPACTION_REQUEST } + part
                                else message.parts.toMutableList().apply { set(index, part) })
                        }
                        lastCompactionFlush = now
                    }
                }
            },
            checkCancelled = ::checkActive,
            receiveInbox = { idle ->
                checkActive()
                synchronized(streamLock) {
                    flush(true)
                    var delivered: AiDeliveredInput? = null
                    if (conversationStore.load(job.conversationId)?.nextInboxItem(idle) == null) {
                        return@synchronized null
                    }
                    conversationStore.mutate(job.conversationId) { current ->
                        val item = current.nextInboxItem(idle) ?: return@mutate current
                        val next = current.deliverInbox(item, assistant.modelName)
                        val user = next.messages[next.messages.lastIndex - 1]
                        activeAssistantMessageId = next.messages.last().id
                        delivered = AiDeliveredInput(user, activeAssistantMessageId, item.modelName, item.reasoningEffort)
                        next
                    }
                    if (delivered != null) {
                        jobStore.update(job.jobId) { it.copy(assistantMessageId = activeAssistantMessageId) }
                    }
                    delivered
                }
            },
        )

        try {
            updateNotification("AI 正在处理 ${job.modName}")
            val result = executor.execute(session, job.assistantMessageId)
            accepting.set(false)
            val interrupted = Thread.interrupted()
            flush(true)
            if (cancellationRequested || interrupted) {
                markCancelled(job, jobStore, activeAssistantMessageId)
            } else {
                updateAssistant(job, conversationStore, activeAssistantMessageId) { message ->
                    message.copy(
                        streaming = false,
                        failed = false,
                        errorMessage = "",
                        retryMessage = "",
                        text = message.text.ifBlank { result.text },
                        elapsedMs = System.currentTimeMillis() - startedAt,
                        contextTokens = result.contextTokens,
                    )
                }
                jobStore.update(job.jobId) {
                    it.copy(status = AiAgentJobStatus.SUCCEEDED, errorMessage = "")
                }
                updateNotification("AI 任务已完成")
            }
        } catch (error: Throwable) {
            accepting.set(false)
            // FileChannel.lock refuses an interrupted thread; clear only after stopping execution.
            val interrupted = Thread.interrupted()
            runCatching { flush(true) }
            if (serviceDestroyed) {
                // A destroyed service may be the result of process death. Leave RUNNING on disk;
                // the next editor open converts it to the explicit interrupted error state.
                return
            }
            if (cancellationRequested || interrupted || error is InterruptedException || error is java.util.concurrent.CancellationException) {
                markCancelled(job, jobStore, activeAssistantMessageId,
                    dismissed = error is AgentQuestionDismissed)
            } else {
                val message = describeError(error)
                markFailed(job, jobStore, message, activeAssistantMessageId)
            }
        } finally {
            accepting.set(false)
            finishWorker(job.jobId, startId)
        }
    }

    private fun handleToolEvent(
        job: AiAgentJobRecord,
        conversationStore: AiConversationStore,
        assistantMessageId: Long,
        event: AgentToolExecutionEvent,
    ) {
        updateAssistant(job, conversationStore, assistantMessageId, includeExecutionSteps = event.failed) { message ->
            applyToolExecutionEvent(message, event, json)
        }
    }

    private fun updateAssistant(
        job: AiAgentJobRecord,
        conversationStore: AiConversationStore,
        assistantMessageId: Long,
        includeExecutionSteps: Boolean = false,
        transform: (AiEditorMessage) -> AiEditorMessage,
    ) {
        conversationStore.updateMessage(job.conversationId, assistantMessageId,
            includeExecutionSteps = includeExecutionSteps, transform = transform)
    }

    private fun markFailed(
        job: AiAgentJobRecord,
        jobStore: AiAgentJobStore,
        message: String,
        assistantMessageId: Long = job.assistantMessageId,
    ) {
        val conversationStore = conversationStore(job.modId)
        updateAssistant(job, conversationStore, assistantMessageId, includeExecutionSteps = true) {
            it.withExecutionProblem(message, AgentStepStatus.FAILED).copy(streaming = false, failed = true, retryMessage = "", errorMessage = message)
        }
        jobStore.update(job.jobId) {
            it.copy(status = AiAgentJobStatus.FAILED, errorMessage = message)
        }
        updateNotification("AI 任务失败")
    }

    /**
     * Turn the transient retry state into durable conversation history.  The
     * failed attempt is kept when it already produced content; an empty
     * placeholder is replaced by a notice followed by a fresh assistant slot.
     */
    private fun rotateAssistantForRetry(
        job: AiAgentJobRecord,
        jobStore: AiAgentJobStore,
        conversationStore: AiConversationStore,
        currentAssistantId: Long,
        noticeText: String,
    ): Long {
        var nextAssistantId = currentAssistantId + 1
        conversationStore.mutate(job.conversationId) { session ->
            val index = session.messages.indexOfFirst { it.id == currentAssistantId }
            if (index < 0) return@mutate session
            val current = session.messages[index]
            val hasOutput = current.text.isNotBlank() || current.thinking.isNotBlank() || current.tools.isNotEmpty() || current.executionSteps.isNotEmpty()
            val nextId = (session.messages.maxOfOrNull { it.id } ?: currentAssistantId) + 1L
            val assistantId = nextId + 1L
            nextAssistantId = assistantId
            val replacement = buildList {
                if (hasOutput) add(current.copy(streaming = false, retryMessage = ""))
                add(AiEditorMessage(id = nextId, fromUser = false, text = noticeText, notice = true))
                add(AiEditorMessage(id = assistantId, fromUser = false, text = "", streaming = true, modelName = current.modelName))
            }
            session.copy(
                messages = session.messages.take(index) + replacement + session.messages.drop(index + 1),
            )
        }
        jobStore.update(job.jobId) { it.copy(assistantMessageId = nextAssistantId) }
        return nextAssistantId
    }

    private fun describeError(error: Throwable): String {
        val parts = buildList {
            var current: Throwable? = error
            val seen = HashSet<Throwable>()
            while (current != null && seen.add(current)) {
                add("${current.javaClass.simpleName}: ${current.message ?: "no message"}")
                current = current.cause
            }
        }
        return parts.joinToString("; caused by ")
    }

    private fun markCancelled(
        job: AiAgentJobRecord,
        jobStore: AiAgentJobStore,
        assistantMessageId: Long = job.assistantMessageId,
        dismissed: Boolean = false,
    ) {
        val message = getString(if (dismissed) R.string.ai_question_dismissed else R.string.ai_mod_editor_error_stopped)
        val conversationStore = conversationStore(job.modId)
        updateAssistant(job, conversationStore, assistantMessageId, includeExecutionSteps = true) {
            it.withExecutionProblem(message, AgentStepStatus.CANCELLED).copy(streaming = false, failed = true, retryMessage = "", errorMessage = message)
        }
        jobStore.update(job.jobId) {
            it.copy(status = AiAgentJobStatus.CANCELLED, errorMessage = message)
        }
        updateNotification("AI 任务已停止")
    }

    private fun finishWorker(jobId: String, startId: Int) {
        val finishedJob = synchronized(workerLock) {
            val current = workerJob
            workerThread = null
            workerJobId = null
            workerModId = null
            workerJob = null
            workerRequestControl = null
            current
        }
        runningJobs.remove(jobId)
        // Close the final-check/admission race even when no editor is observing the database.
        if (!serviceDestroyed && !cancellationRequested && finishedJob != null) {
            val store = AiAgentJobStore(applicationContext, finishedJob.modId)
            val conversations = conversationStore(finishedJob.modId)
            if (store.find(jobId)?.status == AiAgentJobStatus.SUCCEEDED &&
                conversations.load(finishedJob.conversationId)?.inbox?.isNotEmpty() == true) {
                val nextId = java.util.UUID.randomUUID().toString()
                if (runningJobs.reserve(nextId)) {
                    val next = finishedJob.copy(jobId = nextId,
                        status = AiAgentJobStatus.RUNNING, updatedAtMillis = System.currentTimeMillis())
                    store.upsert(next)
                    synchronized(workerLock) {
                        followUpScheduled = true
                    }
                    Handler(mainLooper).post { startJob(next.jobId, next.modId, startId) }
                    return
                }
            }
        }
        // stopWhenIdle releases the wake lock once the worker is really gone.
        stopWhenIdle(startId)
    }

    /**
     * Holds a partial wake lock + Wi-Fi lock during active execution, not while waiting for the user.
     */
    private fun acquireWakeLock() {
        executionLock.acquire()
    }

    /**
     * A non-streaming round can be silent for up to the configured request timeout, so the lease
     * has to outlast one whole request plus the retry backoff and the surrounding tool work.
     */
    private fun wakeLockLease(): Long {
        val requestTimeoutMs = runCatching {
            LlmSettingsRepository(applicationContext).get().requestTimeoutSeconds
                .coerceIn(MIN_LLM_REQUEST_TIMEOUT_SECONDS, MAX_LLM_REQUEST_TIMEOUT_SECONDS) * 1_000L
        }.getOrDefault(DEFAULT_LLM_REQUEST_TIMEOUT_SECONDS * 1_000L)
        return (requestTimeoutMs + WAKE_LOCK_MARGIN_MS).coerceAtLeast(MIN_WAKE_LOCK_LEASE_MS)
    }

    private fun renewWakeLockIfDue(nowMs: Long) {
        executionLock.renewIfDue(nowMs)
    }

    private fun releaseWakeLock() {
        executionLock.release()
    }

    private fun stopWhenIdle(startId: Int) {
        val effectiveStartId = synchronized(workerLock) {
            if (workerThread != null || followUpScheduled) return
            // Every idle exit funnels through here, so the lease cannot outlive the run even on paths
            // that do not call finishWorker (cancel of a job this service never started).
            releaseWakeLock()
            ForegroundServiceSupport.stopForegroundRemoveCompat(this)
            maxOf(startId, lastStartId)
        }
        if (effectiveStartId > 0) stopSelfResult(effectiveStartId) else stopSelf()
    }

    private fun conversationStore(modId: String): AiConversationStore = AiConversationStore(
        RuntimePaths.agentModConversationsRoot(
            applicationContext,
            AgentPatchModManager.parentModSegment(modId),
        ),
    )

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Amethyst Agent", NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun buildNotification(message: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, LauncherActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                workerJob?.let { job ->
                    putExtra(LauncherActivity.EXTRA_OPEN_AI_STORAGE_PATH, job.storagePath)
                    putExtra(LauncherActivity.EXTRA_OPEN_AI_MOD_NAME, job.modName)
                    putExtra(LauncherActivity.EXTRA_OPEN_AI_MOD_ID, job.modId)
                    putExtra(LauncherActivity.EXTRA_OPEN_AI_CONVERSATION_ID, job.conversationId)
                }
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher_amethyst)
            .setContentTitle("Amethyst Agent")
            .setContentText(message)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        val jobId = workerJobId
        val modId = workerModId
        if (jobId != null && modId != null) {
            val cancelIntent = PendingIntent.getService(
                this,
                jobId.hashCode(),
                Intent(this, AiAgentExecutionService::class.java).apply {
                    action = ACTION_CANCEL
                    putExtra(EXTRA_JOB_ID, jobId)
                    putExtra(EXTRA_MOD_ID, modId)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.addAction(0, getString(R.string.ai_mod_editor_stop), cancelIntent)
        }
        return builder.build()
    }

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION_ID,
            buildNotification(message),
        )
    }
}
