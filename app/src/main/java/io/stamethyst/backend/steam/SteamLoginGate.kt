package io.stamethyst.backend.steam

import android.content.Context
import io.stamethyst.backend.steamcloud.SteamCloudAtomicFileStore
import io.stamethyst.backend.steamcloud.SteamCloudAuthStore
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import top.apricityx.workshop.steam.protocol.STEAM_RESULT_ACCOUNT_LOGIN_DENIED_THROTTLE
import top.apricityx.workshop.steam.protocol.STEAM_RESULT_RATE_LIMIT_EXCEEDED
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamAuthenticationException
import top.apricityx.workshop.steam.protocol.SteamCmLoginGate
import top.apricityx.workshop.steam.protocol.SteamCredentialCircuitOpenException
import top.apricityx.workshop.steam.protocol.SteamLoginRateLimitCooldownException
import top.apricityx.workshop.steam.protocol.SteamSessionRevokedException
import top.apricityx.workshop.steam.protocol.isSteamCmCredentialRejection
import top.apricityx.workshop.steam.protocol.isSteamCmCredentialRejectionInCauseChain
import top.apricityx.workshop.steam.protocol.isSteamLoginGateBlocked
import top.apricityx.workshop.steam.protocol.steamLoginRateLimitResultCode

internal const val STEAM_LOGIN_RATE_LIMIT_COOLDOWN_MS = 30L * 60L * 1_000L

@Serializable
internal data class SteamLoginGateState(
    val rateLimitUntilMs: Long = 0L,
    val rateLimitResultCode: Int = 0,
    val rejectedSteamId: String = "",
    val rejectedCredentialRevision: Long = -1L,
    val rejectedEpoch: String = "",
    val rejectedResultCode: Int = 0,
)

/**
 * Cross-process persisted login circuit breaker and rate-limit cooldown.
 *
 * Shared across the main launcher process, `:steamcloud`, and `:game` via an atomically
 * written JSON state file guarded by an OS file lock.
 */
internal class SteamLoginGateEngine(
    private val stateDir: File,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val readEpoch: () -> String,
    private val readCurrentAuth: () -> SteamCloudAuthStore.SavedAuthMaterial?,
    private val readPersistedAuth: (expectedEpoch: String) -> SteamCloudAuthStore.SavedAuthMaterial?,
    private val onCredentialRejected: (SteamAccountSession, Long, String) -> Unit = { _, _, _ -> },
    private val rateLimitCooldownMs: Long = STEAM_LOGIN_RATE_LIMIT_COOLDOWN_MS,
) {
    private val stateFile = File(stateDir, FILE_NAME)
    private val lockFile = File(stateDir, "$FILE_NAME.lock")

    fun checkAllowed(account: SteamAccountSession?) {
        val state = readState() ?: return
        val now = clockMs()
        if (state.rateLimitUntilMs > now) {
            val remainingMs = (state.rateLimitUntilMs - now).coerceAtLeast(1L)
            val code = state.rateLimitResultCode.takeIf {
                it == STEAM_RESULT_RATE_LIMIT_EXCEEDED || it == STEAM_RESULT_ACCOUNT_LOGIN_DENIED_THROTTLE
            } ?: STEAM_RESULT_RATE_LIMIT_EXCEEDED
            throw SteamLoginRateLimitCooldownException(
                resultCode = code,
                remainingMillis = remainingMs,
                message = formatSteamLoginRateLimitCooldownMessage(remainingMs, code),
            )
        }
        if (account != null && state.rejectedCredentialRevision >= 0L) {
            val currentEpoch = readEpoch()
            if (state.rejectedEpoch == currentEpoch && state.rejectedSteamId == account.steamId.toString()) {
                val auth = runCatching { readCurrentAuth() }.getOrNull()
                if (auth != null &&
                    auth.credentialRevision == state.rejectedCredentialRevision &&
                    auth.steamId64 == account.steamId.toString() &&
                    auth.refreshToken == account.refreshToken
                ) {
                    val code = state.rejectedResultCode.takeIf { it > 0 } ?: 5
                    throw SteamCredentialCircuitOpenException(resultCode = code)
                }
            }
        }
    }

    fun isBlocked(account: SteamAccountSession?): Boolean =
        runCatching { checkAllowed(account) }.isFailure

    fun remainingRateLimitMillis(): Long {
        val state = readState() ?: return 0L
        return (state.rateLimitUntilMs - clockMs()).coerceAtLeast(0L)
    }

    fun recordFailure(
        account: SteamAccountSession?,
        error: Throwable,
        revision: Long? = null,
        sessionEpoch: String? = null,
    ) {
        if (error is java.util.concurrent.CancellationException ||
            error is InterruptedException ||
            error is SteamSessionRevokedException ||
            error.isSteamLoginGateBlocked()
        ) {
            return
        }
        val rateLimitCode = error.steamLoginRateLimitResultCode()
        val credentialRejected = account != null && error.isSteamCmCredentialRejectionInCauseChain()
        if (rateLimitCode == null && !credentialRejected) {
            return
        }

        var noticeToReport: Triple<SteamAccountSession, Long, String>? = null
        locked {
            val current = readState() ?: SteamLoginGateState()
            var updated = current
            if (rateLimitCode != null) {
                val nextUntil = maxOf(current.rateLimitUntilMs, clockMs() + rateLimitCooldownMs)
                updated = updated.copy(
                    rateLimitUntilMs = nextUntil,
                    rateLimitResultCode = rateLimitCode,
                )
            }
            val rejectedAccount = if (credentialRejected) account else null
            if (rejectedAccount != null) {
                val currentEpoch = readEpoch()
                val targetEpoch = sessionEpoch ?: currentEpoch
                val persisted = runCatching { readPersistedAuth(targetEpoch) }.getOrNull()
                val effectiveRevision = revision ?: persisted?.credentialRevision
                if (targetEpoch == currentEpoch &&
                    persisted != null &&
                    effectiveRevision != null &&
                    persisted.credentialRevision == effectiveRevision &&
                    persisted.steamId64 == rejectedAccount.steamId.toString() &&
                    persisted.refreshToken == rejectedAccount.refreshToken
                ) {
                    val rejectionCode = extractCredentialRejectionCode(error) ?: 5
                    updated = updated.copy(
                        rejectedSteamId = persisted.steamId64,
                        rejectedCredentialRevision = effectiveRevision,
                        rejectedEpoch = targetEpoch,
                        rejectedResultCode = rejectionCode,
                    )
                    noticeToReport = Triple(rejectedAccount, effectiveRevision, targetEpoch)
                }
            }
            if (updated != current) {
                writeState(updated)
            }
        }
        noticeToReport?.let { (rejectedAccount, rejectedRevision, rejectedEpoch) ->
            runCatching { onCredentialRejected(rejectedAccount, rejectedRevision, rejectedEpoch) }
        }
    }

    fun recordSuccess(account: SteamAccountSession?) {
        val snapshot = readState() ?: return
        val clearsRateLimit = snapshot.rateLimitUntilMs > 0L
        val clearsRejection = account != null && snapshot.rejectedSteamId == account.steamId.toString()
        if (!clearsRateLimit && !clearsRejection) return
        locked {
            val current = readState() ?: return@locked
            var updated = current.copy(rateLimitUntilMs = 0L, rateLimitResultCode = 0)
            if (account != null && current.rejectedSteamId == account.steamId.toString()) {
                updated = updated.copy(
                    rejectedSteamId = "",
                    rejectedCredentialRevision = -1L,
                    rejectedEpoch = "",
                    rejectedResultCode = 0,
                )
            }
            if (updated == SteamLoginGateState()) {
                deleteState()
            } else if (updated != current) {
                writeState(updated)
            }
        }
    }

    fun clearForNewLogin() = locked {
        deleteState()
    }

    fun clearCredentialRejection() {
        val snapshot = readState() ?: return
        if (snapshot.rejectedCredentialRevision < 0L) return
        locked {
            val current = readState() ?: return@locked
            val now = clockMs()
            val updated = current.copy(
                rateLimitUntilMs = if (current.rateLimitUntilMs > now) current.rateLimitUntilMs else 0L,
                rateLimitResultCode = if (current.rateLimitUntilMs > now) current.rateLimitResultCode else 0,
                rejectedSteamId = "",
                rejectedCredentialRevision = -1L,
                rejectedEpoch = "",
                rejectedResultCode = 0,
            )
            if (updated == SteamLoginGateState()) {
                deleteState()
            } else if (updated != current) {
                writeState(updated)
            }
        }
    }

    fun asCmGate(
        sessionEpoch: String? = null,
        revisionProvider: () -> Long? = { null },
        enforceCredentialCircuit: Boolean = true,
    ): SteamCmLoginGate = object : SteamCmLoginGate {
        override fun checkAllowed(account: SteamAccountSession?) {
            this@SteamLoginGateEngine.checkAllowed(if (enforceCredentialCircuit) account else null)
        }

        override fun onLogonSucceeded(account: SteamAccountSession?) {
            this@SteamLoginGateEngine.recordSuccess(if (enforceCredentialCircuit) account else null)
        }

        override fun onLogonFailed(account: SteamAccountSession?, error: Throwable) {
            this@SteamLoginGateEngine.recordFailure(
                account = if (enforceCredentialCircuit) account else null,
                error = error,
                revision = if (enforceCredentialCircuit) revisionProvider() else null,
                sessionEpoch = sessionEpoch,
            )
        }
    }

    private fun <T> locked(block: () -> T): T {
        stateDir.mkdirs()
        val key = runCatching { lockFile.canonicalPath }.getOrDefault(lockFile.absolutePath)
        val jvmLock = processFileLocks.computeIfAbsent(key) { Any() }
        return synchronized(jvmLock) {
            RandomAccessFile(lockFile, "rw").use { file ->
                file.channel.lock().use { block() }
            }
        }
    }

    private fun readState(): SteamLoginGateState? {
        if (!stateFile.isFile) return null
        return runCatching {
            Json.decodeFromString<SteamLoginGateState>(stateFile.readText())
        }.getOrNull()
    }

    private fun writeState(state: SteamLoginGateState) {
        SteamCloudAtomicFileStore.writeTextWithoutBackup(stateFile, Json.encodeToString(state))
    }

    private fun deleteState() {
        if (stateFile.exists()) {
            stateFile.delete()
        }
    }

    private fun extractCredentialRejectionCode(error: Throwable): Int? =
        generateSequence(error) { current -> current.cause?.takeUnless { it === current } }
            .take(12)
            .firstOrNull(Throwable::isSteamCmCredentialRejection)
            ?.let { (it as? SteamAuthenticationException)?.resultCode }

    companion object {
        const val FILE_NAME = "steam-login-gate.json"
        private val processFileLocks = ConcurrentHashMap<String, Any>()
    }
}

internal object SteamLoginGate {
    private fun engine(context: Context): SteamLoginGateEngine {
        val appContext = context.applicationContext
        return SteamLoginGateEngine(
            stateDir = appContext.filesDir,
            readEpoch = { SteamCmAccountEpoch.read(appContext) },
            readCurrentAuth = { SteamCloudAuthStore.readCmAuthMaterial(appContext) },
            readPersistedAuth = { epoch -> SteamCloudAuthStore.readPersistedCmAuthMaterial(appContext, epoch) },
            onCredentialRejected = { account, revision, epoch ->
                SteamCmLoginFailureNotice.report(appContext, account, revision, epoch)
            },
        )
    }

    fun cmGate(
        context: Context,
        sessionEpoch: String,
        revisionProvider: () -> Long?,
    ): SteamCmLoginGate = engine(context).asCmGate(
        sessionEpoch = sessionEpoch,
        revisionProvider = revisionProvider,
        enforceCredentialCircuit = true,
    )

    fun rateLimitOnlyGate(context: Context): SteamCmLoginGate = engine(context).asCmGate(
        enforceCredentialCircuit = false,
    )

    fun isBlockedForCurrentAccount(context: Context): Boolean {
        val appContext = context.applicationContext
        val auth = runCatching { SteamCloudAuthStore.readCmAuthMaterial(appContext) }.getOrNull()
        val account = auth?.takeIf { it.refreshToken.isNotBlank() }?.let { material ->
            val steamId = material.steamId64.trim().toLongOrNull()?.takeIf { it > 0L } ?: return@let null
            SteamAccountSession(
                accountName = material.accountName,
                steamId = steamId,
                refreshToken = material.refreshToken,
            )
        }
        return engine(appContext).isBlocked(account)
    }

    fun recordInteractiveAuthFailure(context: Context, error: Throwable) {
        engine(context).recordFailure(account = null, error = error)
    }

    fun recordAccountServiceFailure(context: Context, account: SteamAccountSession, error: Throwable) {
        val appContext = context.applicationContext
        val epoch = SteamCmAccountEpoch.read(appContext)
        val revision = runCatching { SteamCloudAuthStore.readPersistedCmAuthMaterial(appContext, epoch) }
            .getOrNull()
            ?.takeIf { it.steamId64 == account.steamId.toString() && it.refreshToken == account.refreshToken }
            ?.credentialRevision
        engine(appContext).recordFailure(
            account = account,
            error = error,
            revision = revision,
            sessionEpoch = epoch,
        )
    }

    fun clearForNewLogin(context: Context) {
        runCatching { engine(context).clearForNewLogin() }
    }

    fun clearCredentialRejection(context: Context) {
        runCatching { engine(context).clearCredentialRejection() }
    }
}

internal fun formatSteamLoginRateLimitCooldownMessage(remainingMillis: Long, resultCode: Int): String {
    val minutes = ((remainingMillis.coerceAtLeast(1L) + 59_999L) / 60_000L).coerceAtLeast(1L)
    return "Steam 登录请求过于频繁，已暂停自动登录，请在约 $minutes 分钟后重试 (EResult=$resultCode)"
}
