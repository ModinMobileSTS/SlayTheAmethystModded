package top.apricityx.workshop.steam.protocol

import java.io.Closeable
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Process-wide CM connection pool.
 *
 * Every feature (market queries, web-token issuance, workshop downloads, cloud
 * sync, achievements, presence) borrows the same underlying [OkHttpSteamCmSession]
 * instead of opening its own websocket per operation. Connect requests are
 * serialized through one mutex and deduplicated: once the shared transport is
 * logged on, further connects with the same refresh token return immediately,
 * which removes the per-RPC/per-file logon storms that trip Steam rate limiting.
 *
 * Borrowed handles ([asCmSession]) report [SteamCmSession.close] as a no-op so
 * existing `sessionFactory().use { }` call sites keep compiling while no longer
 * tearing down the shared transport. A server-side logoff or socket failure
 * clears the session state; the next borrowed connect transparently re-logons.
 */
class SharedSteamCmSession(
    private val sessionFactory: () -> SteamCmSession,
    private val accountProvider: suspend () -> SteamAccountSession?,
    private val clockNanos: () -> Long = System::nanoTime,
    private val loginGate: SteamCmLoginGate? = null,
    private val fallbackServersProvider: (suspend () -> List<CmServer>)? = null,
    private val onResetStaleTransport: ((SessionContext?) -> Unit)? = null,
    private val onInvalidate: (() -> Unit)? = null,
) {
    private val mutex = Mutex()
    private val stateLock = Any()
    private val mirrorScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var underlying: SteamCmSession? = null
    private var mirrorJob: Job? = null
    private val incomingPacketListeners = CopyOnWriteArrayList<(SessionContext?, SteamPacket) -> Unit>()
    private val _currentSession = MutableStateFlow<SessionContext?>(null)
    @Volatile private var revoked = false
    @Volatile private var loggedOnAccount: SteamAccountSession? = null
    private var failedLogon: FailedLogon? = null

    private data class FailedLogon(val account: SteamAccountSession?, val error: Exception, val retryAfterNanos: Long)

    companion object {
        internal const val RATE_LIMIT_COOLDOWN_NANOS = 30L * 60L * 1_000_000_000L
        internal const val AUTH_FAILURE_COOLDOWN_NANOS = 30_000_000_000L
        internal const val TRANSIENT_FAILURE_COOLDOWN_NANOS = 2_000_000_000L
    }

    /**
     * Registers a listener for unsolicited/broadcast CM protobuf packets across
     * all underlying transports created by this shared session.
     */
    fun addIncomingPacketListener(listener: (SessionContext?, SteamPacket) -> Unit): Closeable {
        if (revoked) return Closeable {}
        incomingPacketListeners.add(listener)
        return Closeable { incomingPacketListeners.remove(listener) }
    }

    /**
     * Returns a [SteamCmSession] handle whose close() never closes the shared
     * transport and whose connect methods reuse an existing logon.
     */
    fun asCmSession(): SteamCmSession = Borrowed()

    private fun transport(): SteamCmSession = synchronized(stateLock) {
        checkActive()
        underlying ?: sessionFactory().also { created ->
            created.addIncomingPacketListener { session, packet ->
                for (listener in incomingPacketListeners) {
                    runCatching { listener(session, packet) }
                }
            }
            underlying = created
            mirrorJob?.cancel()
            _currentSession.value = created.currentSession.value
            mirrorJob = mirrorScope.launch(start = CoroutineStart.UNDISPATCHED) {
                created.currentSession.collect { session ->
                    synchronized(stateLock) {
                        if (underlying === created && !revoked) {
                            _currentSession.value = session
                        }
                    }
                }
            }
        }
    }

    val currentSession: StateFlow<SessionContext?> = _currentSession

    private fun checkActive() {
        if (revoked) throw SteamSessionRevokedException()
    }

    private suspend fun currentAccount(): SteamAccountSession? {
        checkActive()
        return accountProvider().also { checkActive() }
    }

    private fun sameAccount(first: SteamAccountSession?, second: SteamAccountSession?): Boolean =
        first?.steamId == second?.steamId && first?.refreshToken == second?.refreshToken &&
            first?.accountName == second?.accountName

    /**
     * Ensures the shared transport is connected and logged on.
     *
     * Pass an explicit [requestedAccount] to pin the credentials for this call;
     * pass null to use whatever [accountProvider] currently reports, falling
     * back to an anonymous logon when no account is available. An already
     * authenticated transport is reused only while its credentials are current.
     */
    suspend fun ensureLoggedOn(
        servers: List<CmServer>,
        requestedAccount: SteamAccountSession?,
    ): SessionContext = mutex.withLock {
        val account = currentAccount()
        // Explicit credentials are a claim, never authority. A task created before logout
        // must not be allowed to resurrect its captured refresh token.
        if (requestedAccount != null && !sameAccount(requestedAccount, account)) {
            throw SteamSessionRevokedException()
        }
        // Reuse an already-established transport for the current account without re-entering logon gating.
        val existingSession = synchronized(stateLock) {
            checkActive()
            if (sameAccount(loggedOnAccount, account)) underlying?.currentSession?.value else null
        }
        if (existingSession != null) {
            return@withLock existingSession
        }
        // Check cross-process rate-limit / credential circuit breaker before opening any transport.
        loginGate?.checkAllowed(account)
        // Queued callers must not turn one failed logon into an authentication storm.
        failedLogon?.let { failure ->
            val applies = failure.error.isSteamLoginRateLimited() || sameAccount(failure.account, account)
            if (applies && clockNanos() < failure.retryAfterNanos) throw failure.error
        }
        if (!sameAccount(loggedOnAccount, account)) {
            synchronized(stateLock) {
                checkActive()
                mirrorJob?.cancel()
                mirrorJob = null
                underlying?.close()
                underlying = null
                _currentSession.value = null
            }
        }
        val session = transport()
        try {
            val effectiveServers = servers.ifEmpty {
                fallbackServersProvider?.invoke().orEmpty()
            }
            val result = if (account != null) session.connectWithRefreshToken(effectiveServers, account)
                else session.connectAnonymous(effectiveServers)
            if (!sameAccount(account, currentAccount())) {
                session.close()
                throw SteamSessionRevokedException()
            }
            synchronized(stateLock) {
                checkActive()
                loggedOnAccount = account
                failedLogon = null
                _currentSession.value = result
            }
            runCatching { loginGate?.onLogonSucceeded(account) }
            result
        } catch (error: Exception) {
            // A cancelled/failed logon must not leave an account-bearing retry plan behind.
            val gateBlocked = error.isSteamLoginGateBlocked()
            if (!revoked &&
                !gateBlocked &&
                error !is java.util.concurrent.CancellationException &&
                error !is InterruptedException &&
                error !is SteamSessionRevokedException
            ) {
                runCatching { loginGate?.onLogonFailed(account, error) }
            }
            synchronized(stateLock) {
                if (!revoked &&
                    !gateBlocked &&
                    error !is java.util.concurrent.CancellationException &&
                    error !is InterruptedException &&
                    error !is SteamSessionRevokedException
                ) {
                    val cooldownNanos = when {
                        error.isSteamLoginRateLimited() -> RATE_LIMIT_COOLDOWN_NANOS
                        error is SteamAuthenticationException -> AUTH_FAILURE_COOLDOWN_NANOS
                        else -> TRANSIENT_FAILURE_COOLDOWN_NANOS
                    }
                    failedLogon = FailedLogon(account, error, clockNanos() + cooldownNanos)
                }
                if (underlying === session) {
                    mirrorJob?.cancel()
                    mirrorJob = null
                    session.close()
                    underlying = null
                    loggedOnAccount = null
                    _currentSession.value = null
                }
            }
            throw error
        }
    }

    /**
     * Drops the current underlying transport when an RPC times out on a suspected
     * half-open socket, without revoking the manager or throttling immediate reconnect.
     * No-op if the session has already been replaced by a newer logon.
     */
    fun resetStaleTransport(staleSession: SessionContext?) {
        var reset = false
        synchronized(stateLock) {
            if (revoked) return
            val current = underlying
            if (current != null) {
                if (staleSession != null && current.currentSession.value != staleSession) return
                mirrorJob?.cancel()
                mirrorJob = null
                current.close()
                underlying = null
                _currentSession.value = null
                if (failedLogon?.error !is SteamAuthenticationException) {
                    failedLogon = null
                }
                reset = true
            }
        }
        if (reset || onResetStaleTransport != null) {
            runCatching { onResetStaleTransport?.invoke(staleSession) }
        }
    }

    /**
     * Sends a fire-and-forget client message only if the shared transport is
     * already logged on for [expectedSteamId]. Never triggers a new connection.
     */
    suspend fun sendClientMessageIfLoggedOn(
        expectedSteamId: Long,
        emsg: Int,
        request: com.google.protobuf.MessageLite,
    ): Boolean {
        if (revoked || expectedSteamId <= 0L) return false
        val account = runCatching { currentAccount() }.getOrNull() ?: return false
        if (account.steamId != expectedSteamId) return false
        val activeTransport = synchronized(stateLock) {
            if (revoked || loggedOnAccount?.steamId != expectedSteamId) null else underlying
        } ?: return false
        if (activeTransport.currentSession.value?.steamId != expectedSteamId) return false
        activeTransport.sendClientMessage(emsg, request)
        return true
    }

    /**
     * Executes [block] on the currently logged-on underlying transport without initiating a new
     * logon. Used by cross-process session proxies to forward RPCs with full revocation fencing.
     */
    suspend fun <T> withLoggedOnTransport(
        expectedAccount: SteamAccountSession?,
        block: suspend (SteamCmSession) -> T,
    ): T {
        val account = currentAccount()
        if (!sameAccount(loggedOnAccount, account) || !sameAccount(expectedAccount, account)) {
            throw SteamSessionRevokedException()
        }
        val activeTransport = synchronized(stateLock) {
            checkActive()
            underlying
        } ?: throw SteamProtocolException("Steam CM session is not logged on")
        if (activeTransport.currentSession.value == null) {
            throw SteamProtocolException("Steam CM session is not logged on")
        }
        return block(activeTransport)
    }

    /**
     * Permanently revokes this manager and all of its borrowed handles, including
     * queued/in-flight connects. The owner must create a new manager afterwards.
     */
    fun invalidate() {
        runCatching { onInvalidate?.invoke() }
        synchronized(stateLock) {
            revoked = true
            incomingPacketListeners.clear()
            mirrorJob?.cancel()
            mirrorJob = null
            underlying?.close()
            underlying = null
            loggedOnAccount = null
            failedLogon = null
            _currentSession.value = null
        }
        mirrorScope.cancel()
    }

    private suspend fun checkedTransport(expectedAccount: SteamAccountSession?): SteamCmSession {
        val account = currentAccount()
        if (!sameAccount(loggedOnAccount, account) || !sameAccount(expectedAccount, account)) {
            throw SteamSessionRevokedException()
        }
        return transport()
    }

    private inner class Borrowed : SteamCmSession {
        private var expectedAccount: SteamAccountSession? = null
        private var connected = false

        private suspend fun connectBorrowed(servers: List<CmServer>, account: SteamAccountSession?): SessionContext {
            val claimedAccount = account ?: currentAccount()
            val result = ensureLoggedOn(servers, claimedAccount)
            expectedAccount = claimedAccount
            connected = true
            return result
        }

        private suspend fun checkedTransport(): SteamCmSession {
            if (!connected) throw SteamProtocolException("Steam CM handle has not connected")
            return this@SharedSteamCmSession.checkedTransport(expectedAccount)
        }

        override val currentSession get() = this@SharedSteamCmSession.currentSession

        override suspend fun connect(servers: List<CmServer>) {
            connectBorrowed(servers, null)
        }

        override suspend fun connectAnonymous(servers: List<CmServer>): SessionContext =
            connectBorrowed(servers, null)

        override suspend fun connectWithRefreshToken(
            servers: List<CmServer>,
            account: SteamAccountSession,
        ): SessionContext = connectBorrowed(servers, account)

        override suspend fun <T : com.google.protobuf.MessageLite> callServiceMethod(
            methodName: String,
            request: com.google.protobuf.MessageLite,
            parser: com.google.protobuf.Parser<T>,
        ): T = checkedTransport().callServiceMethod(methodName, request, parser)

        override suspend fun <T : com.google.protobuf.MessageLite> sendClientMessage(
            emsg: Int,
            request: com.google.protobuf.MessageLite,
            responseEmsg: Int,
            parser: com.google.protobuf.Parser<T>,
        ): T = checkedTransport().sendClientMessage(emsg, request, responseEmsg, parser)

        override suspend fun <T : com.google.protobuf.MessageLite> sendClientMessage(
            emsg: Int,
            request: com.google.protobuf.MessageLite,
            responseEmsg: Int,
            parser: com.google.protobuf.Parser<T>,
            routingAppId: UInt?,
        ): T = checkedTransport().sendClientMessage(emsg, request, responseEmsg, parser, routingAppId)

        override suspend fun sendClientMessage(emsg: Int, request: com.google.protobuf.MessageLite) =
            checkedTransport().sendClientMessage(emsg, request)

        override suspend fun sendClientMessage(
            emsg: Int,
            request: com.google.protobuf.MessageLite,
            routingAppId: UInt,
        ) = checkedTransport().sendClientMessage(emsg, request, routingAppId)

        override suspend fun requestDepotDecryptionKey(appId: UInt, depotId: UInt): ByteArray =
            checkedTransport().requestDepotDecryptionKey(appId, depotId)

        override suspend fun requestAppProductInfo(appId: UInt): SteamAppProductInfo =
            checkedTransport().requestAppProductInfo(appId)

        override fun addIncomingPacketListener(
            listener: (SessionContext?, SteamPacket) -> Unit,
        ): Closeable = this@SharedSteamCmSession.addIncomingPacketListener(listener)

        /** Borrowed handle: the shared transport stays open for other features. */
        override fun close() = Unit
    }
}
