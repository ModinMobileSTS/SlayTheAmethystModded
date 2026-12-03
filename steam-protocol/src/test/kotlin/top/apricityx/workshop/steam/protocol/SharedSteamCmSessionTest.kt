package top.apricityx.workshop.steam.protocol

import com.google.protobuf.ByteString
import com.google.protobuf.MessageLite
import com.google.protobuf.Parser
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.junit.Assert.*
import org.junit.Test
import top.apricityx.workshop.steam.proto.CMsgClientHeartBeat
import top.apricityx.workshop.steam.proto.CMsgClientLogonResponse
import top.apricityx.workshop.steam.proto.CMsgMulti
import top.apricityx.workshop.steam.proto.CMsgProtoBufHeader

class SharedSteamCmSessionTest {
    private val servers = listOf(CmServer("cm.example:443", "websockets"))
    private val account = SteamAccountSession("account", 76561198000000001L, "token")

    @Test fun concurrentBorrowersShareOneLogonAndCloseDoesNotDisconnect() = runBlocking {
        val transport = FakeSession()
        val shared = SharedSteamCmSession({ transport }, { account })
        (1..20).map { async { shared.asCmSession().use { it.connectWithRefreshToken(servers, account) } } }.awaitAll()
        assertEquals(listOf(account), transport.logons)
        assertFalse(transport.closed)
        shared.invalidate()
        assertTrue(transport.closed)
    }

    @Test fun capturedAccountCannotLogOnAfterCredentialsWereCleared() = runBlocking {
        var saved: SteamAccountSession? = account
        var created = 0
        val shared = SharedSteamCmSession({ created++; FakeSession() }, { saved })
        val borrower = shared.asCmSession()
        saved = null
        assertRevoked { borrower.connectWithRefreshToken(servers, account) }
        assertEquals(0, created)
    }

    @Test fun invalidatingUnusedManagerDoesNotCreateATransport() = runBlocking {
        var created = 0
        val shared = SharedSteamCmSession({ created++; FakeSession() }, { account })
        val borrower = shared.asCmSession()
        shared.invalidate()
        shared.invalidate()
        assertNull(borrower.currentSession.value)
        assertRevoked { borrower.connectAnonymous(servers) }
        assertEquals(0, created)
    }

    @Test fun invalidateWhileAccountProviderIsSuspendedStopsLogon() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var created = 0
        val shared = SharedSteamCmSession({ created++; FakeSession() }, {
            entered.complete(Unit)
            resume.await()
            account
        })
        val pending = async { runCatching { shared.asCmSession().connectWithRefreshToken(servers, account) } }
        entered.await()
        shared.invalidate()
        resume.complete(Unit)
        assertTrue(pending.await().exceptionOrNull() is SteamSessionRevokedException)
        assertEquals(0, created)
    }

    @Test fun invalidateDuringLogonClosesTransportAndRejectsQueuedBorrowers() = runBlocking {
        val pendingLogon = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val transport = FakeSession { entered.complete(Unit); pendingLogon.await() }
        val shared = SharedSteamCmSession({ transport }, { account })
        val pending = async { runCatching { shared.asCmSession().connectWithRefreshToken(servers, account) } }
        entered.await()
        val queued = async(start = CoroutineStart.UNDISPATCHED) {
            runCatching { shared.asCmSession().connectWithRefreshToken(servers, account) }
        }
        shared.invalidate()
        assertTrue(transport.closed)
        pendingLogon.complete(Unit)
        assertTrue(pending.await().exceptionOrNull() is SteamSessionRevokedException)
        assertTrue(queued.await().exceptionOrNull() is SteamSessionRevokedException)
    }

    @Test fun accountChangedWhileLogonWasInFlightCannotPublishSession() = runBlocking {
        var saved: SteamAccountSession? = account
        val transport = FakeSession { saved = null }
        val shared = SharedSteamCmSession({ transport }, { saved })
        assertRevoked { shared.asCmSession().connectWithRefreshToken(servers, account) }
        assertTrue(transport.closed)
    }

    @Test fun missingAccountReplacesAuthenticatedTransportWithAnonymous() = runBlocking {
        var saved: SteamAccountSession? = account
        val transports = mutableListOf<FakeSession>()
        val shared = SharedSteamCmSession({ FakeSession().also(transports::add) }, { saved })
        val old = shared.asCmSession()
        old.connectWithRefreshToken(servers, account)
        saved = null
        shared.asCmSession().connectAnonymous(servers)
        assertTrue(transports.first().closed)
        assertEquals(listOf<SteamAccountSession?>(null), transports.last().logons)
        assertRevoked { old.requestDepotDecryptionKey(1u, 2u) }
    }

    @Test fun oldBorrowerCannotSendAsAnotherAccount() = runBlocking {
        var saved = account
        val shared = SharedSteamCmSession({ FakeSession() }, { saved })
        val old = shared.asCmSession()
        old.connectWithRefreshToken(servers, account)
        saved = account.copy(steamId = account.steamId + 1, refreshToken = "new-token")
        shared.asCmSession().connectWithRefreshToken(servers, saved)
        assertRevoked { old.requestDepotDecryptionKey(1u, 2u) }
    }

    @Test fun newManagerCanConnectAnonymouslyAfterRevocation() = runBlocking {
        val old = SharedSteamCmSession({ FakeSession() }, { account })
        old.invalidate()
        val transport = FakeSession()
        val fresh = SharedSteamCmSession({ transport }, { null })
        fresh.asCmSession().connectAnonymous(servers)
        assertEquals(listOf<SteamAccountSession?>(null), transport.logons)
    }

    @Test fun failedLogonDiscardsTransportWithoutPoisoningFutureLogins() = runBlocking {
        val failed = FakeSession { throw SteamAuthenticationException(5, "rejected") }
        val recovered = FakeSession()
        var created = 0
        var saved = account
        val shared = SharedSteamCmSession({ if (created++ == 0) failed else recovered }, { saved })
        assertTrue(runCatching { shared.asCmSession().connectWithRefreshToken(servers, account) }.exceptionOrNull()
            is SteamAuthenticationException)
        assertTrue(failed.closed)
        // The same rejected credentials are throttled across queued callers.
        assertTrue(runCatching { shared.asCmSession().connectWithRefreshToken(servers, account) }.isFailure)
        assertEquals(1, created)
        saved = account.copy(refreshToken = "new-token")
        shared.asCmSession().connectWithRefreshToken(servers, saved)
        assertEquals(listOf(saved), recovered.logons)
    }

    @Test fun transientLogonFailureUsesShortCooldownAndResetStaleTransportAllowsImmediateReconnect() = runBlocking {
        var nowNanos = 1_000_000_000L
        var created = 0
        val failed = FakeSession { throw SteamProtocolException("transient cm timeout") }
        val firstHealthy = FakeSession()
        val secondHealthy = FakeSession()
        val shared = SharedSteamCmSession(
            sessionFactory = {
                when (created++) {
                    0 -> failed
                    1 -> firstHealthy
                    else -> secondHealthy
                }
            },
            accountProvider = { account },
            clockNanos = { nowNanos },
        )

        // 1. Transient failure closes transport and applies brief anti-storm throttle.
        assertTrue(
            runCatching { shared.asCmSession().connectWithRefreshToken(servers, account) }
                .exceptionOrNull() is SteamProtocolException
        )
        assertTrue(failed.closed)
        nowNanos += 500_000_000L // 0.5s < 2s transient cooldown
        assertTrue(runCatching { shared.asCmSession().connectWithRefreshToken(servers, account) }.isFailure)
        assertEquals(1, created)

        // 2. After transient cooldown (2s, far shorter than 30s auth throttle), reconnect succeeds.
        nowNanos += SharedSteamCmSession.TRANSIENT_FAILURE_COOLDOWN_NANOS
        val sessionCtx = shared.asCmSession().connectWithRefreshToken(servers, account)
        assertEquals(2, created)
        assertFalse(firstHealthy.closed)

        // 3. Mismatched staleSession leaves healthy transport untouched.
        shared.resetStaleTransport(SessionContext(999, account.steamId, 0u, 30))
        assertFalse(firstHealthy.closed)

        // 4. Matching staleSession drops the half-open transport without revoking the manager.
        shared.resetStaleTransport(sessionCtx)
        assertTrue(firstHealthy.closed)
        shared.asCmSession().connectWithRefreshToken(servers, account)
        assertEquals(3, created)
        assertEquals(listOf(account), secondHealthy.logons)
    }

    @Test fun incomingPacketListenerSurvivesTransportCreationAndSendIfLoggedOnChecksAccount() = runBlocking {
        val transport = FakeSession()
        val shared = SharedSteamCmSession({ transport }, { account })
        val received = mutableListOf<Pair<Long?, Int>>()
        val registration = shared.addIncomingPacketListener { session, packet ->
            received += session?.steamId to packet.emsg
        }

        // Not logged on yet -> sendClientMessageIfLoggedOn returns false without creating transport or connecting.
        assertFalse(
            shared.sendClientMessageIfLoggedOn(
                expectedSteamId = account.steamId,
                emsg = SteamPacketCodec.emsgClientRequestFriendData,
                request = CMsgClientHeartBeat.getDefaultInstance(),
            )
        )

        shared.asCmSession().connectWithRefreshToken(servers, account)
        transport.emitIncoming(
            SteamPacket(
                emsg = SteamPacketCodec.emsgClientFriendsList,
                header = CMsgProtoBufHeader.newBuilder().setSteamid(account.steamId).build(),
                body = byteArrayOf(1, 2, 3),
            )
        )
        assertEquals(listOf(account.steamId to SteamPacketCodec.emsgClientFriendsList), received)

        assertTrue(
            shared.sendClientMessageIfLoggedOn(
                expectedSteamId = account.steamId,
                emsg = SteamPacketCodec.emsgClientRequestFriendData,
                request = CMsgClientHeartBeat.getDefaultInstance(),
            )
        )
        assertEquals(listOf(SteamPacketCodec.emsgClientRequestFriendData), transport.sentEmsgs)
        assertFalse(
            shared.sendClientMessageIfLoggedOn(
                expectedSteamId = account.steamId + 1,
                emsg = SteamPacketCodec.emsgClientRequestFriendData,
                request = CMsgClientHeartBeat.getDefaultInstance(),
            )
        )

        registration.close()
        transport.emitIncoming(
            SteamPacket(
                emsg = SteamPacketCodec.emsgClientPersonaState,
                header = CMsgProtoBufHeader.newBuilder().setSteamid(account.steamId).build(),
                body = byteArrayOf(4),
            )
        )
        assertEquals(1, received.size)
    }

    @Test fun okHttpSessionDeliversUnsolicitedPushPacketsIncludingInsideMulti() = runBlocking {
        var activeListener: WebSocketListener? = null
        var activeSocket: WebSocket? = null
        val factory = SteamWebSocketFactory { request, listener ->
            activeListener = listener
            val socket = object : WebSocket {
                override fun request(): Request = request
                override fun queueSize(): Long = 0L
                override fun send(text: String): Boolean = true
                override fun send(bytes: okio.ByteString): Boolean {
                    val emsg = SteamPacketCodec.peekBaseMessageId(bytes.toByteArray())
                    if (emsg == SteamPacketCodec.emsgClientLogon) {
                        val logonResp = SteamPacketCodec.encode(
                            emsg = SteamPacketCodec.emsgClientLogOnResponse,
                            header = CMsgProtoBufHeader.newBuilder()
                                .setClientSessionid(42)
                                .setSteamid(account.steamId)
                                .build(),
                            body = CMsgClientLogonResponse.newBuilder()
                                .setEresult(1)
                                .setCellId(7)
                                .setHeartbeatSeconds(30)
                                .build(),
                        )
                        val friendsPush = SteamPacketCodec.encode(
                            emsg = SteamPacketCodec.emsgClientFriendsList,
                            header = CMsgProtoBufHeader.newBuilder()
                                .setSteamid(account.steamId)
                                .build(),
                            body = CMsgClientHeartBeat.getDefaultInstance(),
                        )
                        val multiPayload = ByteArrayOutputStream().apply {
                            for (chunk in listOf(logonResp, friendsPush)) {
                                write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(chunk.size).array())
                                write(chunk)
                            }
                        }.toByteArray()
                        val multiPacket = SteamPacketCodec.encode(
                            emsg = SteamPacketCodec.emsgMulti,
                            header = CMsgProtoBufHeader.getDefaultInstance(),
                            body = CMsgMulti.newBuilder()
                                .setSizeUnzipped(0)
                                .setMessageBody(ByteString.copyFrom(multiPayload))
                                .build(),
                        )
                        listener.onMessage(this, multiPacket.toByteString())
                    }
                    return true
                }
                override fun close(code: Int, reason: String?): Boolean = true
                override fun cancel() = Unit
            }
            activeSocket = socket
            val response = Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(101)
                .message("Switching Protocols")
                .build()
            listener.onOpen(socket, response)
            socket
        }

        val received = mutableListOf<Pair<Long?, Int>>()
        OkHttpSteamCmSession(webSocketFactory = factory).use { session ->
            session.addIncomingPacketListener { ctx, packet ->
                received += ctx?.steamId to packet.emsg
            }
            val ctx = session.connectWithRefreshToken(servers, account)
            assertEquals(account.steamId, ctx.steamId)

            val personaPush = SteamPacketCodec.encode(
                emsg = SteamPacketCodec.emsgClientPersonaState,
                header = CMsgProtoBufHeader.newBuilder().setSteamid(account.steamId).build(),
                body = CMsgClientHeartBeat.getDefaultInstance(),
            )
            activeListener!!.onMessage(activeSocket!!, personaPush.toByteString())
        }

        assertTrue(received.contains(account.steamId to SteamPacketCodec.emsgClientFriendsList))
        assertTrue(received.contains(account.steamId to SteamPacketCodec.emsgClientPersonaState))
    }

    @Test fun rateLimitAppliesThirtyMinuteCooldownAcrossAccountsAndSurvivesStaleTransportReset() = runBlocking {
        var nowNanos = 1_000_000_000L
        var created = 0
        var saved: SteamAccountSession? = account
        val failed = FakeSession { throw SteamAuthenticationException(87, "AccountLoginDeniedThrottle") }
        val recovered = FakeSession()
        val shared = SharedSteamCmSession(
            sessionFactory = { if (created++ == 0) failed else recovered },
            accountProvider = { saved },
            clockNanos = { nowNanos },
        )

        assertTrue(
            runCatching { shared.asCmSession().connectWithRefreshToken(servers, account) }
                .exceptionOrNull()?.isSteamLoginRateLimited() == true
        )
        assertEquals(1, created)

        // Even another account or anonymous logon on the same IP is blocked during the 30-minute window.
        nowNanos += 29L * 60L * 1_000_000_000L
        saved = account.copy(steamId = account.steamId + 1, refreshToken = "other-token")
        assertTrue(runCatching { shared.asCmSession().connectWithRefreshToken(servers, saved!!) }.isFailure)
        saved = null
        assertTrue(runCatching { shared.asCmSession().connectAnonymous(servers) }.isFailure)
        shared.resetStaleTransport(null)
        assertTrue(runCatching { shared.asCmSession().connectAnonymous(servers) }.isFailure)
        assertEquals(1, created)

        // After 30 minutes, logon is allowed again.
        nowNanos += 60L * 1_000_000_000L
        shared.asCmSession().connectAnonymous(servers)
        assertEquals(2, created)
    }

    @Test fun loginGateBlocksBeforeTransportCreationAndRecordsFailures() = runBlocking {
        var blocked = false
        val failedEvents = mutableListOf<Throwable>()
        var created = 0
        val gate = object : SteamCmLoginGate {
            override fun checkAllowed(account: SteamAccountSession?) {
                if (blocked) throw SteamLoginRateLimitCooldownException(84, 60_000L)
            }
            override fun onLogonFailed(account: SteamAccountSession?, error: Throwable) {
                failedEvents += error
                if (error.isSteamLoginRateLimited()) blocked = true
            }
        }
        val shared = SharedSteamCmSession(
            sessionFactory = {
                created++
                FakeSession { throw SteamAuthenticationException(84, "RateLimitExceeded") }
            },
            accountProvider = { account },
            loginGate = gate,
        )

        assertTrue(runCatching { shared.asCmSession().connectWithRefreshToken(servers, account) }.isFailure)
        assertEquals(1, created)
        assertEquals(1, failedEvents.size)

        // Second call is stopped by loginGate before constructing another transport or recording again.
        val second = runCatching { shared.asCmSession().connectWithRefreshToken(servers, account) }.exceptionOrNull()
        assertTrue(second is SteamLoginRateLimitCooldownException)
        assertEquals(1, created)
        assertEquals(1, failedEvents.size)
    }

    private suspend fun assertRevoked(block: suspend () -> Unit) {
        try { block(); fail("Expected terminal revocation") } catch (_: SteamSessionRevokedException) { }
    }

    private class FakeSession(private val beforeLogon: suspend () -> Unit = {}) : SteamCmSession {
        override val currentSession = MutableStateFlow<SessionContext?>(null)
        private val listeners = CopyOnWriteArrayList<(SessionContext?, SteamPacket) -> Unit>()
        val logons = mutableListOf<SteamAccountSession?>()
        val sentEmsgs = mutableListOf<Int>()
        var closed = false
        override suspend fun connect(servers: List<CmServer>) = Unit
        override suspend fun connectAnonymous(servers: List<CmServer>) = logon(null)
        override suspend fun connectWithRefreshToken(servers: List<CmServer>, account: SteamAccountSession) = logon(account)
        private suspend fun logon(account: SteamAccountSession?): SessionContext {
            if (closed) throw SteamSessionRevokedException()
            currentSession.value?.let { return it }
            beforeLogon()
            if (closed) throw SteamSessionRevokedException()
            logons += account
            return SessionContext(1, account?.steamId ?: 0L, 0u, 30).also { currentSession.value = it }
        }
        fun emitIncoming(packet: SteamPacket) {
            val session = currentSession.value
            listeners.forEach { it(session, packet) }
        }
        override fun addIncomingPacketListener(listener: (SessionContext?, SteamPacket) -> Unit): Closeable {
            listeners += listener
            return Closeable { listeners -= listener }
        }
        override suspend fun <T : MessageLite> callServiceMethod(methodName: String, request: MessageLite, parser: Parser<T>): T = error("unused")
        override suspend fun <T : MessageLite> sendClientMessage(emsg: Int, request: MessageLite, responseEmsg: Int, parser: Parser<T>): T = error("unused")
        override suspend fun sendClientMessage(emsg: Int, request: MessageLite) {
            sentEmsgs += emsg
        }
        override suspend fun sendClientMessage(emsg: Int, request: MessageLite, routingAppId: UInt) {
            sentEmsgs += emsg
        }
        override suspend fun requestDepotDecryptionKey(appId: UInt, depotId: UInt) = byteArrayOf(1)
        override suspend fun requestAppProductInfo(appId: UInt): SteamAppProductInfo = error("unused")
        override fun close() { closed = true; currentSession.value = null }
    }
}
