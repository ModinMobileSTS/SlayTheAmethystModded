package io.stamethyst.backend.diag

import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.ResultReceiver
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.atomic.AtomicBoolean

class DiagnosticsProcessService : Service() {
    companion object {
        const val ACTION_EXPORT_JVM_LOG_BUNDLE = "io.stamethyst.action.EXPORT_JVM_LOG_BUNDLE"
        const val ACTION_BUILD_JVM_LOG_SHARE = "io.stamethyst.action.BUILD_JVM_LOG_SHARE"
        const val ACTION_BUILD_CRASH_SHARE = "io.stamethyst.action.BUILD_CRASH_SHARE"
        const val ACTION_EXPORT_PERFORMANCE_LOG_BUNDLE = "io.stamethyst.action.EXPORT_PERFORMANCE_LOG_BUNDLE"
        const val ACTION_BUILD_PERFORMANCE_LOG_SHARE = "io.stamethyst.action.BUILD_PERFORMANCE_LOG_SHARE"
        /** No ResultReceiver required. Writes archive to staging dir, then writes sentinel. */
        const val ACTION_ADB_STAGE_JVM_LOG = "io.stamethyst.action.ADB_STAGE_JVM_LOG"

        /** Staging sub-directory inside filesDir, accessible via run-as. */
        const val ADB_STAGING_DIR = "sts-logs-staging"
        /** Archive file name inside ADB_STAGING_DIR. */
        const val ADB_STAGING_ZIP = "export.zip"
        /** Written after success; content = entry count as decimal string. */
        const val ADB_STAGING_SENTINEL_READY = "ready"
        /** Written after failure; content = error message. */
        const val ADB_STAGING_SENTINEL_ERROR = "error"

        const val EXTRA_RESULT_RECEIVER = "io.stamethyst.extra.RESULT_RECEIVER"
        const val EXTRA_DESTINATION_URI = "io.stamethyst.extra.DESTINATION_URI"
        const val EXTRA_OUTPUT_PATH = "io.stamethyst.extra.OUTPUT_PATH"
        const val EXTRA_ENTRY_COUNT = "io.stamethyst.extra.ENTRY_COUNT"
        const val EXTRA_ERROR_CLASS = "io.stamethyst.extra.ERROR_CLASS"
        const val EXTRA_ERROR_MESSAGE = "io.stamethyst.extra.ERROR_MESSAGE"
        const val EXTRA_ERROR_STACKTRACE = "io.stamethyst.extra.ERROR_STACKTRACE"
        const val EXTRA_CRASH_CODE = "io.stamethyst.extra.CRASH_CODE"
        const val EXTRA_CRASH_IS_SIGNAL = "io.stamethyst.extra.CRASH_IS_SIGNAL"
        const val EXTRA_CRASH_DETAIL = "io.stamethyst.extra.CRASH_DETAIL"
        const val EXTRA_PROGRESS_PERCENT = "io.stamethyst.extra.PROGRESS_PERCENT"

        const val RESULT_SUCCESS = 1
        const val RESULT_FAILURE = 2

        /** Intermediate, non-terminal update. The operation keeps running. */
        const val RESULT_PROGRESS = 3

        internal const val BINDER_DESCRIPTOR = "io.stamethyst.backend.diag.IDiagnosticsProcess"
        internal const val TRANSACT_EXECUTE = IBinder.FIRST_CALL_TRANSACTION

        private val adbStageRunning = AtomicBoolean(false)

        internal fun stageAdbJvmLog(appContext: Context) {
            if (!adbStageRunning.compareAndSet(false, true)) return
            val stagingDir = java.io.File(appContext.filesDir, ADB_STAGING_DIR)
            stagingDir.mkdirs()
            val zipFile = java.io.File(stagingDir, ADB_STAGING_ZIP)
            val readySentinel = java.io.File(stagingDir, ADB_STAGING_SENTINEL_READY)
            val errorSentinel = java.io.File(stagingDir, ADB_STAGING_SENTINEL_ERROR)
            // Clear previous run artifacts
            zipFile.delete(); readySentinel.delete(); errorSentinel.delete()
            try {
                val entryCount = java.io.FileOutputStream(zipFile, false).use { out ->
                    DiagnosticsArchiveBuilder.writeDiagnosticsBundlePublic(appContext, out)
                }
                readySentinel.writeText(entryCount.toString())
            } catch (t: Throwable) {
                val sw = StringWriter()
                t.printStackTrace(PrintWriter(sw))
                errorSentinel.writeText(sw.toString())
            } finally {
                adbStageRunning.set(false)
            }
        }
    }

    private val workerLock = Any()

    @Volatile
    private var workerThread: Thread? = null

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(BINDER_DESCRIPTOR)
                return true
            }
            if (code != TRANSACT_EXECUTE) {
                return super.onTransact(code, data, reply, flags)
            }
            data.enforceInterface(BINDER_DESCRIPTOR)
            val requestIntent = Intent.CREATOR.createFromParcel(data)
            requestIntent.setExtrasClassLoader(classLoader)
            dispatchRequest(requestIntent, startId = null)
            return true
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val safeIntent = intent ?: run {
            if (synchronized(workerLock) { workerThread == null }) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        dispatchRequest(safeIntent, startId = startId)
        return START_NOT_STICKY
    }

    private fun dispatchRequest(safeIntent: Intent, startId: Int?) {
        if (safeIntent.action == ACTION_ADB_STAGE_JVM_LOG) {
            // adb-triggered path: no ResultReceiver, signal via staging sentinel files
            val thread = synchronized(workerLock) {
                if (workerThread != null) return
                Thread({ runAdbStage(startId) }, "STS-Diag-Adb").also { workerThread = it }
            }
            thread.start()
            return
        }
        val receiver = extractResultReceiver(safeIntent) ?: run {
            if (startId != null && synchronized(workerLock) { workerThread == null }) {
                stopSelfResult(startId)
            }
            return
        }
        val thread = synchronized(workerLock) {
            if (workerThread != null) null
            else Thread({ runRequest(startId, safeIntent, receiver) }, "STS-Diag").also { workerThread = it }
        }
        if (thread == null) {
            receiver.send(
                RESULT_FAILURE,
                errorBundle(IllegalStateException("Diagnostics process is already busy"))
            )
            return
        }
        thread.start()
    }

    override fun onDestroy() {
        val thread = synchronized(workerLock) {
            workerThread.also { workerThread = null }
        }
        thread?.interrupt()
        super.onDestroy()
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    private fun runAdbStage(startId: Int?) {
        try {
            stageAdbJvmLog(applicationContext)
        } finally {
            if (Thread.currentThread() === workerThread) workerThread = null
            startId?.let(::stopSelfResult)
        }
    }

    private fun runRequest(
        startId: Int?,
        intent: Intent,
        receiver: ResultReceiver
    ) {
        val progress = DiagnosticsProgressListener { percent ->
            receiver.send(
                RESULT_PROGRESS,
                Bundle().apply { putInt(EXTRA_PROGRESS_PERCENT, percent.coerceIn(0, 100)) }
            )
        }
        try {
            val resultData = when (intent.action) {
                ACTION_EXPORT_JVM_LOG_BUNDLE -> {
                    val destination = extractDestinationUri(intent)
                        ?: throw IllegalArgumentException("Missing export destination URI")
                    val exportedCount = DiagnosticsArchiveBuilder.exportJvmLogBundle(
                        applicationContext,
                        destination,
                        progress
                    )
                    Bundle().apply {
                        putInt(EXTRA_ENTRY_COUNT, exportedCount)
                    }
                }

                ACTION_BUILD_JVM_LOG_SHARE -> {
                    val result = DiagnosticsArchiveBuilder.createJvmLogShareArchive(
                        applicationContext,
                        progress
                    )
                    Bundle().apply {
                        putString(EXTRA_OUTPUT_PATH, result.archiveFile.absolutePath)
                        putInt(EXTRA_ENTRY_COUNT, result.entryCount)
                    }
                }

                ACTION_BUILD_CRASH_SHARE -> {
                    val crashContext = CrashArchiveContext(
                        code = intent.getIntExtra(EXTRA_CRASH_CODE, -1),
                        isSignal = intent.getBooleanExtra(EXTRA_CRASH_IS_SIGNAL, false),
                        detail = intent.getStringExtra(EXTRA_CRASH_DETAIL)
                    )
                    val result = DiagnosticsArchiveBuilder.createCrashShareArchive(
                        applicationContext,
                        crashContext,
                        progress
                    )
                    Bundle().apply {
                        putString(EXTRA_OUTPUT_PATH, result.archiveFile.absolutePath)
                        putInt(EXTRA_ENTRY_COUNT, result.entryCount)
                    }
                }

                ACTION_EXPORT_PERFORMANCE_LOG_BUNDLE -> {
                    val destination = extractDestinationUri(intent)
                        ?: throw IllegalArgumentException("Missing export destination URI")
                    val exportedCount = DiagnosticsArchiveBuilder.exportPerformanceDiagnosticsBundle(
                        applicationContext,
                        destination,
                        progress
                    )
                    Bundle().apply {
                        putInt(EXTRA_ENTRY_COUNT, exportedCount)
                    }
                }

                ACTION_BUILD_PERFORMANCE_LOG_SHARE -> {
                    val result = DiagnosticsArchiveBuilder.createPerformanceShareArchive(
                        applicationContext,
                        progress
                    )
                    Bundle().apply {
                        putString(EXTRA_OUTPUT_PATH, result.archiveFile.absolutePath)
                        putInt(EXTRA_ENTRY_COUNT, result.entryCount)
                    }
                }

                else -> throw IllegalArgumentException("Unsupported diagnostics action: ${intent.action}")
            }
            receiver.send(RESULT_SUCCESS, resultData)
        } catch (throwable: Throwable) {
            receiver.send(RESULT_FAILURE, errorBundle(throwable))
        } finally {
            synchronized(workerLock) {
                if (Thread.currentThread() === workerThread) {
                    workerThread = null
                }
            }
            startId?.let(::stopSelfResult)
        }
    }

    private fun extractDestinationUri(intent: Intent): Uri? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_DESTINATION_URI, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_DESTINATION_URI)
        }
    }

    private fun extractResultReceiver(intent: Intent): ResultReceiver? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_RECEIVER, ResultReceiver::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_RECEIVER)
        }
    }

    private fun errorBundle(throwable: Throwable): Bundle {
        val stackTraceWriter = StringWriter()
        throwable.printStackTrace(PrintWriter(stackTraceWriter))
        return Bundle().apply {
            putString(EXTRA_ERROR_CLASS, throwable.javaClass.name)
            putString(EXTRA_ERROR_MESSAGE, throwable.message)
            putString(EXTRA_ERROR_STACKTRACE, stackTraceWriter.toString())
        }
    }
}
