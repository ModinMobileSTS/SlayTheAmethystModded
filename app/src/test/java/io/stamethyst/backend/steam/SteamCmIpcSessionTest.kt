package io.stamethyst.backend.steam

import com.google.protobuf.MessageLite
import com.google.protobuf.Parser
import java.io.Closeable
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.apricityx.workshop.steam.proto.CMsgClientHeartBeat
import top.apricityx.workshop.steam.proto.CMsgProtoBufHeader
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SharedSteamCmSession
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamAppProductInfo
import top.apricityx.workshop.steam.protocol.SteamAuthenticationException
import top.apricityx.workshop.steam.protocol.SteamCmSession
import top.apricityx.workshop.steam.protocol.SteamCredentialCircuitOpenException
import top.apricityx.workshop.steam.protocol.SteamLoginRateLimitCooldownException
import top.apricityx.workshop.steam.protocol.SteamPacket
import top.apricityx.workshop.steam.protocol.SteamPacketCodec
import top.apricityx.workshop.steam.protocol.SteamProtocolException
import top.apricityx.workshop.steam.protocol.SteamServerUnavailableException
import top.apricityx.workshop.steam.protocol.SteamServiceMethodException
import top.apricityx.workshop.steam.protocol.SteamSessionRevokedException
import top.apricityx.workshop.steam.protocol.withCmLogonFailure

class SteamCmIpcSessionTest {
    private val servers = listOf(CmServer("cm1.example:443", "websockets"))
    private val account = SteamAccountSession("alice", 76561198000000001L, "refresh-token-1")

    @Test
    fun codecRoundTripsAllTypedExceptionsAndFlags() {
        val cases = listOf<Exception>(
            SteamLoginRateLimitCooldownException(87, 1_234_567L, "throttled"),
            SteamCredentialCircuitOpenException(27, "expired"),
            SteamAuthenticationException(5, "bad password").withCmLogonFailure(true),
            SteamServiceMethodException("Cloud.GetAppFileChangelist#1", 84, "rate limited"),
            SteamServerUnavailableException(5514, -1L, 3).withCmLogonFailure(true),
            SteamSessionRevokedException(),
            SteamProtocolException("cm failure", SocketTimeoutException("read timeout")).withCmLogonFailure(true),
            SocketTimeoutException("deadline"),
            IOException("socket reset"),
            CancellationException("cancelled"),
        )

        for (original in cases) {
            val decoded = SteamCmIpcCodec.decodeError(SteamCmIpcCodec.encodeError(original))
            assertEquals(original::class.java, decoded::class.java)
            if (original is SteamProtocolException && decoded is SteamProtocolException) {
                assertEquals(original.isCmLogonFailure, decoded.isCmLogonFailure)
            }
            if (original is SteamAuthenticationException && decoded is SteamAuthenticationException) {
                assertEquals(original.resultCode, decoded.resultCode)
            }
            if (original is SteamLoginRateLimitCooldownException && decoded is SteamLoginRateLimitCooldownException) {
                assertEquals(original.remainingMillis, decoded.remainingMillis)
            }
            if (original is SteamServiceMethodException && decoded is SteamServiceMethodException) {
                assertEquals(original.methodName, decoded.methodName)
                assertEquals(original.resultCode, decoded.resultCode)
                assertEquals(original.steamMessage, decoded.steamMessage)
            }
            if (original is SteamServerUnavailableException && decoded is SteamServerUnavailableException) {
                assertEquals(original.emsgSent, decoded.emsgSent)
                assertEquals(original.jobIdSent, decoded.jobIdSent)
                assertEquals(original.serverTypeUnavailable, decoded.serverTypeUnavailable)
            }
        }
    }

    @Test
    fun multipleRemoteProcessesShareOneHostLogonAndForwardRpcsAndPushes() = runBlocking {
        val hostTransport = FakeHostCmSession()
        val hostShared = SharedSteamCmSession(
            sessionFactory = { hostTransport },
            accountProvider = { account },
            fallbackServersProvider = { servers },
        )
        val server = SteamCmIpcServerEngine(
            hostSessionProvider = { hostShared },
            onInvalidateHost = { hostShared.invalidate() },
        )
        try {
            val mainClient = RemoteSteamCmSession(LoopbackIpcClientTransport("main-client", server))
            val gameClient = RemoteSteamCmSession(LoopbackIpcClientTransport("game-client", server))
            try {
                // Both processes connect concurrently -> strictly ONE real logon on the host!
                val sessions = listOf(
                    async(Dispatchers.IO) { mainClient.connectWithRefreshToken(servers, account) },
                    async(Dispatchers.IO) { gameClient.connectWithRefreshToken(emptyList(), account) },
                    async(Dispatchers.IO) { hostShared.ensureLoggedOn(emptyList(), account) },
                ).awaitAll()

                assertEquals(1, hostTransport.logonCount.get())
                assertEquals(sessions[0], sessions[1])
                assertEquals(sessions[0], sessions[2])
                assertEquals(sessions[0], mainClient.currentSession.value)
                assertEquals(sessions[0], gameClient.currentSession.value)

                // Service RPC, client RPC, fire-and-forget, depot key, and product info all forward cleanly.
                val serviceResp = mainClient.callServiceMethod(
                    "Test.Ping#1",
                    CMsgClientHeartBeat.getDefaultInstance(),
                    CMsgClientHeartBeat.parser(),
                )
                assertNotNull(serviceResp)
                assertEquals(listOf("Test.Ping#1"), hostTransport.serviceMethods)

                val rpcResp = gameClient.sendClientMessage(
                    emsg = SteamPacketCodec.emsgClientGetUserStats,
                    request = CMsgClientHeartBeat.getDefaultInstance(),
                    responseEmsg = SteamPacketCodec.emsgClientGetUserStatsResponse,
                    parser = CMsgClientHeartBeat.parser(),
                    routingAppId = 646570u,
                )
                assertNotNull(rpcResp)
                gameClient.sendClientMessage(
                    SteamPacketCodec.emsgClientRichPresenceUpload,
                    CMsgClientHeartBeat.getDefaultInstance(),
                    646570u,
                )
                assertEquals(listOf(SteamPacketCodec.emsgClientRichPresenceUpload to 646570u), hostTransport.firedEmsgs)

                assertArrayEquals(byteArrayOf(7, 8, 9), mainClient.requestDepotDecryptionKey(646570u, 646571u))
                val productInfo = mainClient.requestAppProductInfo(646570u)
                assertEquals(646570u, productInfo.appId)
                assertEquals(42u, productInfo.changeNumber)

                // Unsolicited push packets on the host reach both remote processes.
                val mainReceived = CompletableDeferred<Int>()
                val gameReceived = CompletableDeferred<Int>()
                mainClient.addIncomingPacketListener { _, packet -> mainReceived.complete(packet.emsg) }
                gameClient.addIncomingPacketListener { _, packet -> gameReceived.complete(packet.emsg) }

                hostTransport.emitIncoming(
                    SteamPacket(
                        emsg = SteamPacketCodec.emsgClientFriendsList,
                        header = CMsgProtoBufHeader.newBuilder().setSteamid(account.steamId).build(),
                        body = byteArrayOf(1, 2, 3),
                    ),
                )
                assertEquals(SteamPacketCodec.emsgClientFriendsList, withTimeout(2_000) { mainReceived.await() })
                assertEquals(SteamPacketCodec.emsgClientFriendsList, withTimeout(2_000) { gameReceived.await() })

                // Host socket drop propagates to remote StateFlows so Presence detects disconnect.
                hostTransport.simulateDisconnect()
                withTimeout(2_000) {
                    mainClient.currentSession.first { it == null }
                    gameClient.currentSession.first { it == null }
                }
                assertNull(mainClient.currentSession.value)
                assertNull(gameClient.currentSession.value)
            } finally {
                mainClient.close()
                gameClient.close()
            }
        } finally {
            server.close()
            hostShared.invalidate()
        }
    }

    @Test
    fun remoteClientCancellationCancelsInFlightHostRequestAndTypedErrorsPropagate() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val hostTransport = FakeHostCmSession(
            onCallService = { method ->
                if (method == "Slow.Call#1") {
                    started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled.complete(Unit)
                    }
                }
                throw SteamServiceMethodException(method, 84, "RateLimitExceeded")
            },
        )
        val hostShared = SharedSteamCmSession({ hostTransport }, { account })
        val server = SteamCmIpcServerEngine({ hostShared }, { hostShared.invalidate() })
        try {
            val client = RemoteSteamCmSession(LoopbackIpcClientTransport("cancel-client", server))
            try {
                client.connectWithRefreshToken(servers, account)

                val slowJob = async(Dispatchers.IO) {
                    client.callServiceMethod("Slow.Call#1", CMsgClientHeartBeat.getDefaultInstance(), CMsgClientHeartBeat.parser())
                }
                withTimeout(2_000) { started.await() }
                slowJob.cancelAndJoin()
                withTimeout(2_000) { cancelled.await() }

                val rpcError = runCatching {
                    client.callServiceMethod("Cloud.Write#1", CMsgClientHeartBeat.getDefaultInstance(), CMsgClientHeartBeat.parser())
                }.exceptionOrNull()
                assertTrue(rpcError is SteamServiceMethodException)
                assertEquals(84, (rpcError as SteamServiceMethodException).resultCode)
                assertEquals("Cloud.Write#1", rpcError.methodName)
            } finally {
                client.close()
            }
        } finally {
            server.close()
            hostShared.invalidate()
        }
    }

    @Test
    fun invalidateFromRemoteClientRevokesHostSessionBeforeClosingTransport() = runBlocking {
        val hostTransport = FakeHostCmSession()
        var invalidatedHost = false
        val hostShared = SharedSteamCmSession({ hostTransport }, { account })
        val server = SteamCmIpcServerEngine(
            hostSessionProvider = { hostShared },
            onInvalidateHost = {
                invalidatedHost = true
                hostShared.invalidate()
            },
        )
        try {
            lateinit var remote: RemoteSteamCmSession
            val clientShared = SharedSteamCmSession(
                sessionFactory = { RemoteSteamCmSession(LoopbackIpcClientTransport("invalidate-client", server)).also { remote = it } },
                accountProvider = { account },
                onInvalidate = { remote.invalidateRemoteHost() },
            )
            clientShared.ensureLoggedOn(servers, account)
            assertEquals(1, hostTransport.logonCount.get())

            clientShared.invalidate()
            assertTrue(invalidatedHost)
            assertTrue(hostTransport.closed)
        } finally {
            server.close()
            hostShared.invalidate()
        }
    }

    @Test
    fun concurrentClientsWithSameRequestNumberDoNotCancelOrUnsubscribeEachOther() = runBlocking {
        val mainStarted = CompletableDeferred<Unit>()
        val gameStarted = CompletableDeferred<Unit>()
        val mainCancelled = CompletableDeferred<Unit>()
        val allowGameComplete = CompletableDeferred<Unit>()
        val gameCancelled = AtomicInteger(0)
        val hostTransport = FakeHostCmSession(
            onCallService = { method ->
                when (method) {
                    "Main.Slow#1" -> {
                        mainStarted.complete(Unit)
                        try {
                            awaitCancellation()
                        } finally {
                            mainCancelled.complete(Unit)
                        }
                    }

                    "Game.Slow#1" -> {
                        gameStarted.complete(Unit)
                        try {
                            allowGameComplete.await()
                            ByteArray(0)
                        } catch (cancelled: CancellationException) {
                            gameCancelled.incrementAndGet()
                            throw cancelled
                        }
                    }

                    else -> ByteArray(0)
                }
            },
        )
        val hostShared = SharedSteamCmSession({ hostTransport }, { account })
        val server = SteamCmIpcServerEngine({ hostShared }, { hostShared.invalidate() })
        try {
            val mainClient = RemoteSteamCmSession(LoopbackIpcClientTransport("proc-main-1", server))
            val gameClient = RemoteSteamCmSession(LoopbackIpcClientTransport("proc-game-1", server))
            try {
                // Both clients connect first (requestId=1), then issue requestId=2 concurrently.
                mainClient.connectWithRefreshToken(servers, account)
                gameClient.connectWithRefreshToken(servers, account)

                val mainCall = async(Dispatchers.IO) {
                    mainClient.callServiceMethod("Main.Slow#1", CMsgClientHeartBeat.getDefaultInstance(), CMsgClientHeartBeat.parser())
                }
                val gameCall = async(Dispatchers.IO) {
                    gameClient.callServiceMethod("Game.Slow#1", CMsgClientHeartBeat.getDefaultInstance(), CMsgClientHeartBeat.parser())
                }
                withTimeout(2_000) {
                    mainStarted.await()
                    gameStarted.await()
                }

                // Cancelling mainClient's request #1 must not affect gameClient's request #1.
                mainCall.cancelAndJoin()
                withTimeout(2_000) { mainCancelled.await() }
                assertFalse(gameCall.isCancelled)
                assertEquals(0, gameCancelled.get())

                allowGameComplete.complete(Unit)
                assertNotNull(withTimeout(2_000) { gameCall.await() })

                // Closing mainClient must not drop gameClient's push packet subscription.
                val gameReceived = CompletableDeferred<Int>()
                gameClient.addIncomingPacketListener { _, packet -> gameReceived.complete(packet.emsg) }
                mainClient.close()

                hostTransport.emitIncoming(
                    SteamPacket(
                        emsg = SteamPacketCodec.emsgClientFriendsList,
                        header = CMsgProtoBufHeader.newBuilder().setSteamid(account.steamId).build(),
                        body = byteArrayOf(9),
                    ),
                )
                assertEquals(SteamPacketCodec.emsgClientFriendsList, withTimeout(2_000) { gameReceived.await() })
            } finally {
                mainClient.close()
                gameClient.close()
            }
        } finally {
            server.close()
            hostShared.invalidate()
        }
    }

    private class LoopbackIpcClientTransport(
        private val clientId: String,
        private val server: SteamCmIpcServerEngine,
    ) : SteamCmIpcClientTransport {
        private val nextRequestId = AtomicLong(1L)
        private val pending = ConcurrentHashMap<Long, CompletableDeferred<ByteArray>>()
        @Volatile
        private var listener: SteamCmIpcClientTransport.EventListener? = null
        @Volatile
        private var closed = false

        private val eventSink = object : SteamCmIpcEventSink {
            override fun onSessionChanged(sessionBytes: ByteArray): Boolean {
                if (closed) return false
                listener?.onSessionChanged(SteamCmIpcCodec.decodeSessionContext(sessionBytes))
                return true
            }

            override fun onIncomingPacket(packetBytes: ByteArray): Boolean {
                if (closed) return false
                val decoded = SteamCmIpcCodec.decodeIncomingPacket(packetBytes)
                listener?.onIncomingPacket(decoded.session, decoded.packet)
                return true
            }
        }

        private val replySink = object : SteamCmIpcReplySink {
            override fun onSuccess(requestId: Long, payload: ByteArray) {
                pending.remove(requestId)?.complete(payload)
            }

            override fun onError(requestId: Long, errorBytes: ByteArray) {
                pending.remove(requestId)?.completeExceptionally(SteamCmIpcCodec.decodeError(errorBytes))
            }
        }

        override fun setEventListener(listener: SteamCmIpcClientTransport.EventListener?) {
            this.listener = listener
            if (listener != null && !closed) {
                server.subscribe(clientId, eventSink)
            }
        }

        override suspend fun request(opCode: Int, payload: ByteArray): ByteArray {
            if (closed) throw SteamSessionRevokedException()
            val id = nextRequestId.getAndIncrement()
            val deferred = CompletableDeferred<ByteArray>()
            pending[id] = deferred
            server.dispatchRequest(clientId, id, opCode, payload, replySink)
            return try {
                deferred.await()
            } catch (cancelled: CancellationException) {
                pending.remove(id)
                server.cancelRequest(clientId, id)
                throw cancelled
            }
        }

        override fun sendOneWay(opCode: Int, payload: ByteArray) {
            if (!closed) {
                server.handleOneWay(opCode, payload)
            }
        }

        override fun close() {
            if (closed) return
            closed = true
            server.unsubscribe(clientId)
            pending.values.forEach { it.completeExceptionally(SteamSessionRevokedException()) }
            pending.clear()
        }
    }

    private class FakeHostCmSession(
        private val onCallService: suspend (String) -> ByteArray = { ByteArray(0) },
    ) : SteamCmSession {
        override val currentSession = MutableStateFlow<SessionContext?>(null)
        private val listeners = CopyOnWriteArrayList<(SessionContext?, SteamPacket) -> Unit>()
        val logonCount = AtomicInteger(0)
        val serviceMethods = CopyOnWriteArrayList<String>()
        val firedEmsgs = CopyOnWriteArrayList<Pair<Int, UInt?>>()
        @Volatile
        var closed = false

        override suspend fun connect(servers: List<CmServer>) = Unit

        override suspend fun connectAnonymous(servers: List<CmServer>): SessionContext = logon(0L)

        override suspend fun connectWithRefreshToken(
            servers: List<CmServer>,
            account: SteamAccountSession,
        ): SessionContext = logon(account.steamId)

        private fun logon(steamId: Long): SessionContext {
            currentSession.value?.let { return it }
            val id = logonCount.incrementAndGet()
            return SessionContext(id, steamId, 1u, 30).also { currentSession.value = it }
        }

        fun emitIncoming(packet: SteamPacket) {
            val session = currentSession.value
            listeners.forEach { it(session, packet) }
        }

        fun simulateDisconnect() {
            currentSession.value = null
        }

        override fun addIncomingPacketListener(listener: (SessionContext?, SteamPacket) -> Unit): Closeable {
            listeners += listener
            return Closeable { listeners -= listener }
        }

        override suspend fun <T : MessageLite> callServiceMethod(
            methodName: String,
            request: MessageLite,
            parser: Parser<T>,
        ): T {
            serviceMethods += methodName
            return parser.parseFrom(onCallService(methodName))
        }

        override suspend fun <T : MessageLite> sendClientMessage(
            emsg: Int,
            request: MessageLite,
            responseEmsg: Int,
            parser: Parser<T>,
        ): T = parser.parseFrom(ByteArray(0))

        override suspend fun sendClientMessage(emsg: Int, request: MessageLite) {
            firedEmsgs += emsg to null
        }

        override suspend fun sendClientMessage(emsg: Int, request: MessageLite, routingAppId: UInt) {
            firedEmsgs += emsg to routingAppId
        }

        override suspend fun requestDepotDecryptionKey(appId: UInt, depotId: UInt): ByteArray = byteArrayOf(7, 8, 9)

        override suspend fun requestAppProductInfo(appId: UInt): SteamAppProductInfo =
            SteamAppProductInfo(appId = appId, changeNumber = 42u, missingToken = false, buffer = byteArrayOf(1, 2))

        override fun close() {
            closed = true
            currentSession.value = null
        }
    }
}
