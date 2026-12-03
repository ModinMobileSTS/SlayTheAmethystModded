package io.stamethyst.backend.diag

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.ResultReceiver
import android.os.SystemClock
import io.stamethyst.backend.background.LauncherBackgroundWorkRegistry
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

internal object DiagnosticsProcessClient {
    private const val WAIT_SLICE_MS = 100L
    private const val BIND_TIMEOUT_MS = 10_000L
    private const val OPERATION_TIMEOUT_MS = 120_000L
    private const val PROCESS_DEATH_GRACE_MS = 500L

    private sealed interface DiagnosticsResult {
        data class Success(val data: Bundle) : DiagnosticsResult
        data class Failure(val exception: IOException) : DiagnosticsResult
    }

    fun exportJvmLogBundle(context: Context, destination: Uri): Int =
        exportJvmLogBundle(context, destination, null)

    fun exportJvmLogBundle(
        context: Context,
        destination: Uri,
        onProgress: ((Int) -> Unit)?
    ): Int {
        val result = execute(context, onProgress) { serviceIntent ->
            serviceIntent.action = DiagnosticsProcessService.ACTION_EXPORT_JVM_LOG_BUNDLE
            serviceIntent.putExtra(DiagnosticsProcessService.EXTRA_DESTINATION_URI, destination)
        }
        return result.getInt(DiagnosticsProcessService.EXTRA_ENTRY_COUNT, 0)
    }

    fun buildJvmLogShareArchive(
        context: Context,
        onProgress: ((Int) -> Unit)? = null
    ): DiagnosticsArchiveResult {
        val result = execute(context, onProgress) { serviceIntent ->
            serviceIntent.action = DiagnosticsProcessService.ACTION_BUILD_JVM_LOG_SHARE
        }
        return parseArchiveResult(result)
    }

    fun exportPerformanceLogBundle(context: Context, destination: Uri): Int =
        exportPerformanceLogBundle(context, destination, null)

    fun exportPerformanceLogBundle(
        context: Context,
        destination: Uri,
        onProgress: ((Int) -> Unit)?
    ): Int {
        val result = execute(context, onProgress) { serviceIntent ->
            serviceIntent.action = DiagnosticsProcessService.ACTION_EXPORT_PERFORMANCE_LOG_BUNDLE
            serviceIntent.putExtra(DiagnosticsProcessService.EXTRA_DESTINATION_URI, destination)
        }
        return result.getInt(DiagnosticsProcessService.EXTRA_ENTRY_COUNT, 0)
    }

    fun buildPerformanceLogShareArchive(
        context: Context,
        onProgress: ((Int) -> Unit)? = null
    ): DiagnosticsArchiveResult {
        val result = execute(context, onProgress) { serviceIntent ->
            serviceIntent.action = DiagnosticsProcessService.ACTION_BUILD_PERFORMANCE_LOG_SHARE
        }
        return parseArchiveResult(result)
    }

    fun buildCrashShareArchive(
        context: Context,
        crashContext: CrashArchiveContext,
        onProgress: ((Int) -> Unit)? = null
    ): DiagnosticsArchiveResult {
        val result = execute(context, onProgress) { serviceIntent ->
            serviceIntent.action = DiagnosticsProcessService.ACTION_BUILD_CRASH_SHARE
            serviceIntent.putExtra(DiagnosticsProcessService.EXTRA_CRASH_CODE, crashContext.code)
            serviceIntent.putExtra(
                DiagnosticsProcessService.EXTRA_CRASH_IS_SIGNAL,
                crashContext.isSignal
            )
            serviceIntent.putExtra(DiagnosticsProcessService.EXTRA_CRASH_DETAIL, crashContext.detail)
        }
        return parseArchiveResult(result)
    }

    private fun parseArchiveResult(result: Bundle): DiagnosticsArchiveResult {
        val outputPath = result.getString(DiagnosticsProcessService.EXTRA_OUTPUT_PATH)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: throw IOException("Diagnostics process returned an empty archive path")
        val archiveFile = File(outputPath)
        if (!archiveFile.isFile) {
            throw IOException("Diagnostics archive missing: $outputPath")
        }
        return DiagnosticsArchiveResult(
            archiveFile = archiveFile,
            entryCount = result.getInt(DiagnosticsProcessService.EXTRA_ENTRY_COUNT, 0)
        )
    }

    private fun execute(
        context: Context,
        onProgress: ((Int) -> Unit)?,
        configureIntent: (Intent) -> Unit
    ): Bundle {
        val appContext = context.applicationContext
        return LauncherBackgroundWorkRegistry.withLease(
            context = appContext,
            id = "diagnostics-archive",
            title = "打包诊断日志",
            message = "正在生成诊断归档",
            progressPercent = 0,
            needsWifi = false,
        ) { lease ->
            executeBound(
                appContext = appContext,
                onProgress = { percent ->
                    lease.update(progressPercent = percent.coerceIn(0, 100))
                    onProgress?.invoke(percent)
                },
                configureIntent = configureIntent,
            )
        }
    }

    private fun executeBound(
        appContext: Context,
        onProgress: ((Int) -> Unit)?,
        configureIntent: (Intent) -> Unit,
    ): Bundle {
        val latch = CountDownLatch(1)
        val settled = AtomicBoolean(false)
        val dispatched = AtomicBoolean(false)
        val deathDetectedAtMs = AtomicLong(-1L)
        val resultRef = AtomicReference<DiagnosticsResult?>()
        val remoteBinderRef = AtomicReference<IBinder?>()

        fun fail(exception: IOException) {
            if (settled.compareAndSet(false, true)) {
                resultRef.set(DiagnosticsResult.Failure(exception))
                latch.countDown()
            }
        }

        val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                if (resultCode == DiagnosticsProcessService.RESULT_PROGRESS) {
                    val percent = resultData
                        ?.getInt(DiagnosticsProcessService.EXTRA_PROGRESS_PERCENT, -1)
                        ?: -1
                    if (percent >= 0) {
                        onProgress?.invoke(percent)
                    }
                    return
                }
                if (!settled.compareAndSet(false, true)) {
                    return
                }
                when (resultCode) {
                    DiagnosticsProcessService.RESULT_SUCCESS -> {
                        resultRef.set(DiagnosticsResult.Success(resultData ?: Bundle.EMPTY))
                        latch.countDown()
                    }

                    DiagnosticsProcessService.RESULT_FAILURE -> {
                        resultRef.set(DiagnosticsResult.Failure(buildRemoteFailure(resultData)))
                        latch.countDown()
                    }
                }
            }
        }

        val serviceIntent = Intent(appContext, DiagnosticsProcessService::class.java).apply {
            putExtra(DiagnosticsProcessService.EXTRA_RESULT_RECEIVER, receiver)
        }
        configureIntent(serviceIntent)

        val deathRecipient = IBinder.DeathRecipient {
            deathDetectedAtMs.compareAndSet(-1L, SystemClock.elapsedRealtime())
        }

        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                if (service == null) {
                    fail(IOException("Diagnostics process returned a null binder"))
                    return
                }
                if (!dispatched.compareAndSet(false, true)) return
                remoteBinderRef.set(service)
                runCatching { service.linkToDeath(deathRecipient, 0) }
                val parcel = Parcel.obtain()
                try {
                    parcel.writeInterfaceToken(DiagnosticsProcessService.BINDER_DESCRIPTOR)
                    serviceIntent.writeToParcel(parcel, 0)
                    if (!service.transact(DiagnosticsProcessService.TRANSACT_EXECUTE, parcel, null, IBinder.FLAG_ONEWAY)) {
                        fail(IOException("Diagnostics process rejected IPC transaction"))
                    }
                } catch (error: Throwable) {
                    fail(IOException("Failed to dispatch diagnostics request", error))
                } finally {
                    parcel.recycle()
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                deathDetectedAtMs.compareAndSet(-1L, SystemClock.elapsedRealtime())
            }

            override fun onBindingDied(name: ComponentName?) {
                deathDetectedAtMs.compareAndSet(-1L, SystemClock.elapsedRealtime())
            }

            override fun onNullBinding(name: ComponentName?) {
                fail(IOException("Diagnostics process returned a null binding"))
            }
        }

        // Binding with BIND_IMPORTANT avoids Android 8+ background startService() restrictions
        // and elevates :diag into the caller's foreground-service importance band while active.
        val bindFlags = Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT
        val bound = appContext.bindService(
            Intent(appContext, DiagnosticsProcessService::class.java),
            connection,
            bindFlags,
        )
        if (!bound) {
            throw IOException("Failed to bind diagnostics process service")
        }

        try {
            awaitTerminalResult(
                latch = latch,
                settled = settled,
                dispatched = dispatched,
                deathDetectedAtMs = deathDetectedAtMs,
            )
            return when (val result = resultRef.get()) {
                is DiagnosticsResult.Success -> result.data
                is DiagnosticsResult.Failure -> throw result.exception
                null -> throw IOException("Diagnostics process exited without a terminal result")
            }
        } finally {
            remoteBinderRef.getAndSet(null)?.let { binder ->
                runCatching { binder.unlinkToDeath(deathRecipient, 0) }
            }
            runCatching { appContext.unbindService(connection) }
        }
    }

    private fun awaitTerminalResult(
        latch: CountDownLatch,
        settled: AtomicBoolean,
        dispatched: AtomicBoolean,
        deathDetectedAtMs: AtomicLong,
    ) {
        val startedAt = SystemClock.elapsedRealtime()
        val bindDeadline = startedAt + BIND_TIMEOUT_MS
        val operationDeadline = startedAt + OPERATION_TIMEOUT_MS

        while (true) {
            try {
                if (latch.await(WAIT_SLICE_MS, TimeUnit.MILLISECONDS)) {
                    return
                }
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                if (settled.compareAndSet(false, true)) {
                    throw IOException("Diagnostics operation interrupted", interrupted)
                }
                return
            }

            val now = SystemClock.elapsedRealtime()
            val bindTimedOut = !dispatched.get() && now >= bindDeadline
            val opTimedOut = now >= operationDeadline
            val deathAt = deathDetectedAtMs.get()
            val deathConfirmed = deathAt >= 0L && now - deathAt >= PROCESS_DEATH_GRACE_MS
            if (bindTimedOut || opTimedOut || deathConfirmed) {
                if (!settled.compareAndSet(false, true)) {
                    continue
                }
                throw IOException(
                    when {
                        bindTimedOut -> "Timed out binding diagnostics process after ${BIND_TIMEOUT_MS / 1000L} s"
                        opTimedOut -> "Diagnostics operation timed out after ${OPERATION_TIMEOUT_MS / 1000L} s"
                        else -> "Diagnostics process exited before returning a result"
                    }
                )
            }
        }
    }

    private fun buildRemoteFailure(bundle: Bundle?): IOException {
        val className = bundle?.getString(DiagnosticsProcessService.EXTRA_ERROR_CLASS).orEmpty()
        val message = bundle?.getString(DiagnosticsProcessService.EXTRA_ERROR_MESSAGE).orEmpty()
        val stackTrace = bundle?.getString(DiagnosticsProcessService.EXTRA_ERROR_STACKTRACE).orEmpty()
        val summary = buildString {
            append(if (className.isNotBlank()) className else "DiagnosticsProcessService")
            if (message.isNotBlank()) {
                append(": ").append(message)
            }
            if (stackTrace.isNotBlank()) {
                append('\n').append(stackTrace.trim())
            }
        }.ifBlank {
            "Diagnostics process failed"
        }
        return IOException(summary)
    }
}
