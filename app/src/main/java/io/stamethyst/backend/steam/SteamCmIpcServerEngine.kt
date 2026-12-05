package io.stamethyst.backend.steam

import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import top.apricityx.workshop.steam.protocol.RawSteamProtoPayload
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SharedSteamCmSession
import top.apricityx.workshop.steam.protocol.SteamPacket

/**
 * Pure-Kotlin request dispatcher and event broadcaster owned by [SteamCmSessionService]
 * inside the `:steamcloud` process. Keeps Binder glue thin so all cross-process semantics
 * can be verified deterministically in JVM unit tests.
 */
internal class SteamCmIpcServerEngine(
    private val hostSessionProvider: () -> SharedSteamCmSession,
    private val onInvalidateHost: () -> Unit,
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlight = ConcurrentHashMap<Pair<String, Long>, Job>()
    private val subscribers = ConcurrentHashMap<String, SteamCmIpcEventSink>()
    private val hostObserverLock = Any()

    private var observedHost: SharedSteamCmSession? = null
    private var observedSessionJob: Job? = null
    private var observedPacketRegistration: Closeable? = null
    @Volatile
    private var lastBroadcastSession: SessionContext? = null

    fun attachHostSession(host: SharedSteamCmSession) {
        synchronized(hostObserverLock) {
            if (observedHost === host) return
            observedSessionJob?.cancel()
            observedPacketRegistration?.close()
            observedHost = host
            observedPacketRegistration = host.addIncomingPacketListener { session, packet ->
                broadcastIncomingPacket(session, packet)
            }
            observedSessionJob = scope.launch {
                host.currentSession.collect { session ->
                    broadcastSessionChanged(session)
                }
            }
        }
    }

    fun subscribe(clientId: String, sink: SteamCmIpcEventSink) {
        subscribers[clientId] = sink
        val currentSession = runCatching {
            val host = hostSessionProvider()
            attachHostSession(host)
            host.currentSession.value
        }.getOrNull()
        val encoded = SteamCmIpcCodec.encodeSessionContext(currentSession)
        if (!runCatching { sink.onSessionChanged(encoded) }.getOrDefault(false)) {
            subscribers.remove(clientId, sink)
        }
    }

    fun unsubscribe(clientId: String, expectedSink: SteamCmIpcEventSink? = null) {
        if (expectedSink != null) {
            subscribers.remove(clientId, expectedSink)
        } else {
            subscribers.remove(clientId)
        }
    }

    fun onClientDisconnected(clientId: String, expectedSink: SteamCmIpcEventSink? = null) {
        unsubscribe(clientId, expectedSink)
        val iterator = inFlight.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key.first == clientId && inFlight.remove(entry.key, entry.value)) {
                entry.value.cancel(CancellationException("Remote Steam CM client disconnected"))
            }
        }
    }

    fun cancelRequest(clientId: String, requestId: Long) {
        inFlight.remove(clientId to requestId)
            ?.cancel(CancellationException("Cancelled by remote Steam CM client"))
    }

    fun handleOneWay(opCode: Int, payload: ByteArray) {
        when (opCode) {
            SteamCmIpcOps.OP_RESET_STALE_TRANSPORT -> {
                val staleSession = SteamCmIpcCodec.decodeSessionContext(payload)
                runCatching {
                    val host = hostSessionProvider()
                    attachHostSession(host)
                    host.resetStaleTransport(staleSession)
                }
            }

            SteamCmIpcOps.OP_INVALIDATE -> {
                cancelAllInFlight()
                runCatching { onInvalidateHost() }
                broadcastSessionChanged(null)
            }
        }
    }

    fun dispatchRequest(
        clientId: String,
        requestId: Long,
        opCode: Int,
        payload: ByteArray,
        reply: SteamCmIpcReplySink,
    ) {
        val key = clientId to requestId
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val host = hostSessionProvider()
                attachHostSession(host)
                val responseBytes = when (opCode) {
                    SteamCmIpcOps.OP_ENSURE_LOGGED_ON -> {
                        val req = SteamCmIpcCodec.decodeEnsureLoggedOn(payload)
                        val session = host.ensureLoggedOn(req.servers, req.requestedAccount)
                        SteamCmIpcCodec.encodeSessionContext(session)
                    }

                    SteamCmIpcOps.OP_CALL_SERVICE_METHOD -> {
                        val req = SteamCmIpcCodec.decodeCallServiceMethod(payload)
                        val result = host.withLoggedOnTransport(req.expectedAccount) { transport ->
                            transport.callServiceMethod(
                                methodName = req.methodName,
                                request = RawSteamProtoPayload(req.body),
                                parser = RawSteamProtoPayload.PARSER,
                            )
                        }
                        result.rawBytes
                    }

                    SteamCmIpcOps.OP_SEND_CLIENT_MESSAGE_RPC -> {
                        val req = SteamCmIpcCodec.decodeSendClientMessageRpc(payload)
                        val result = host.withLoggedOnTransport(req.expectedAccount) { transport ->
                            transport.sendClientMessage(
                                emsg = req.emsg,
                                request = RawSteamProtoPayload(req.body),
                                responseEmsg = req.responseEmsg,
                                parser = RawSteamProtoPayload.PARSER,
                                routingAppId = req.routingAppId,
                            )
                        }
                        result.rawBytes
                    }

                    SteamCmIpcOps.OP_SEND_CLIENT_MESSAGE_FIRE -> {
                        val req = SteamCmIpcCodec.decodeSendClientMessageFire(payload)
                        host.withLoggedOnTransport(req.expectedAccount) { transport ->
                            val raw = RawSteamProtoPayload(req.body)
                            val routing = req.routingAppId
                            if (routing != null) {
                                transport.sendClientMessage(req.emsg, raw, routing)
                            } else {
                                transport.sendClientMessage(req.emsg, raw)
                            }
                        }
                        ByteArray(0)
                    }

                    SteamCmIpcOps.OP_REQUEST_DEPOT_KEY -> {
                        val req = SteamCmIpcCodec.decodeRequestDepotKey(payload)
                        host.withLoggedOnTransport(req.expectedAccount) { transport ->
                            transport.requestDepotDecryptionKey(req.appId, req.depotId)
                        }
                    }

                    SteamCmIpcOps.OP_REQUEST_APP_PRODUCT_INFO -> {
                        val req = SteamCmIpcCodec.decodeRequestAppProductInfo(payload)
                        val info = host.withLoggedOnTransport(req.expectedAccount) { transport ->
                            transport.requestAppProductInfo(req.appId)
                        }
                        SteamCmIpcCodec.encodeAppProductInfo(info)
                    }

                    else -> throw IllegalArgumentException("Unknown Steam CM IPC opCode=$opCode")
                }
                reply.onSuccess(requestId, responseBytes)
            } catch (error: Throwable) {
                if (error is Error) throw error
                runCatching { reply.onError(requestId, SteamCmIpcCodec.encodeError(error)) }
            } finally {
                inFlight.remove(key, job)
            }
        }
        inFlight[key] = job
        job.start()
    }

    private fun broadcastSessionChanged(session: SessionContext?) {
        if (lastBroadcastSession == session && session == null) return
        lastBroadcastSession = session
        val encoded = SteamCmIpcCodec.encodeSessionContext(session)
        for ((clientId, sink) in subscribers) {
            if (!runCatching { sink.onSessionChanged(encoded) }.getOrDefault(false)) {
                subscribers.remove(clientId, sink)
            }
        }
    }

    private fun broadcastIncomingPacket(session: SessionContext?, packet: SteamPacket) {
        if (subscribers.isEmpty()) return
        val encoded = SteamCmIpcCodec.encodeIncomingPacket(session, packet)
        for ((clientId, sink) in subscribers) {
            if (!runCatching { sink.onIncomingPacket(encoded) }.getOrDefault(false)) {
                subscribers.remove(clientId, sink)
            }
        }
    }

    private fun cancelAllInFlight() {
        val jobs = inFlight.values.toList()
        inFlight.clear()
        jobs.forEach { it.cancel(CancellationException("Steam CM session invalidated")) }
    }

    override fun close() {
        cancelAllInFlight()
        synchronized(hostObserverLock) {
            observedSessionJob?.cancel()
            observedSessionJob = null
            observedPacketRegistration?.close()
            observedPacketRegistration = null
            observedHost = null
        }
        subscribers.clear()
        scope.cancel()
    }
}
