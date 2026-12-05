package io.stamethyst.backend.steam

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.util.Log
import com.google.protobuf.MessageLite
import com.google.protobuf.Parser
import java.io.Closeable
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamAppProductInfo
import top.apricityx.workshop.steam.protocol.SteamCmSession
import top.apricityx.workshop.steam.protocol.SteamPacket
import top.apricityx.workshop.steam.protocol.SteamSessionRevokedException

internal interface SteamCmIpcClientTransport : Closeable {
    interface EventListener {
        fun onSessionChanged(session: SessionContext?)

        fun onIncomingPacket(session: SessionContext?, packet: SteamPacket)

        fun onTransportDisconnected()
    }

    suspend fun request(opCode: Int, payload: ByteArray): ByteArray

    fun sendOneWay(opCode: Int, payload: ByteArray)

    fun setEventListener(listener: EventListener?)
}

/**
 * [SteamCmSession] proxy used by the main launcher process and `:game` process.
 * Delegates all logon, RPC, and push-packet work to [SteamCmSessionService] in `:steamcloud`
 * so the entire app maintains at most one authenticated CM WebSocket.
 */
internal class RemoteSteamCmSession(
    private val transport: SteamCmIpcClientTransport,
) : SteamCmSession {
    private val _currentSession = MutableStateFlow<SessionContext?>(null)
    private val incomingPacketListeners = CopyOnWriteArrayList<(SessionContext?, SteamPacket) -> Unit>()
    @Volatile
    private var activeAccount: SteamAccountSession? = null
    @Volatile
    private var closed = false

    override val currentSession: StateFlow<SessionContext?> = _currentSession

    init {
        transport.setEventListener(
            object : SteamCmIpcClientTransport.EventListener {
                override fun onSessionChanged(session: SessionContext?) {
                    if (!closed) {
                        _currentSession.value = session
                    }
                }

                override fun onIncomingPacket(session: SessionContext?, packet: SteamPacket) {
                    if (closed) return
                    for (listener in incomingPacketListeners) {
                        runCatching { listener(session, packet) }
                    }
                }

                override fun onTransportDisconnected() {
                    if (!closed) {
                        _currentSession.value = null
                    }
                }
            },
        )
    }

    override suspend fun connect(servers: List<CmServer>) {
        ensureLoggedOn(servers, null)
    }

    override suspend fun connectAnonymous(servers: List<CmServer>): SessionContext =
        ensureLoggedOn(servers, null)

    override suspend fun connectWithRefreshToken(
        servers: List<CmServer>,
        account: SteamAccountSession,
    ): SessionContext = ensureLoggedOn(servers, account)

    private suspend fun ensureLoggedOn(
        servers: List<CmServer>,
        account: SteamAccountSession?,
    ): SessionContext {
        checkOpen()
        val reply = transport.request(
            SteamCmIpcOps.OP_ENSURE_LOGGED_ON,
            SteamCmIpcCodec.encodeEnsureLoggedOn(servers, account),
        )
        val session = SteamCmIpcCodec.decodeSessionContext(reply)
            ?: throw IOException("Steam CM host returned an empty session context")
        checkOpen()
        activeAccount = account
        _currentSession.value = session
        return session
    }

    override suspend fun <T : MessageLite> callServiceMethod(
        methodName: String,
        request: MessageLite,
        parser: Parser<T>,
    ): T {
        checkOpen()
        val reply = transport.request(
            SteamCmIpcOps.OP_CALL_SERVICE_METHOD,
            SteamCmIpcCodec.encodeCallServiceMethod(activeAccount, methodName, request.toByteArray()),
        )
        return parser.parseFrom(reply)
    }

    override suspend fun <T : MessageLite> sendClientMessage(
        emsg: Int,
        request: MessageLite,
        responseEmsg: Int,
        parser: Parser<T>,
    ): T = sendClientMessage(emsg, request, responseEmsg, parser, null)

    override suspend fun <T : MessageLite> sendClientMessage(
        emsg: Int,
        request: MessageLite,
        responseEmsg: Int,
        parser: Parser<T>,
        routingAppId: UInt?,
    ): T {
        checkOpen()
        val reply = transport.request(
            SteamCmIpcOps.OP_SEND_CLIENT_MESSAGE_RPC,
            SteamCmIpcCodec.encodeSendClientMessageRpc(
                expectedAccount = activeAccount,
                emsg = emsg,
                responseEmsg = responseEmsg,
                routingAppId = routingAppId,
                body = request.toByteArray(),
            ),
        )
        return parser.parseFrom(reply)
    }

    override suspend fun sendClientMessage(emsg: Int, request: MessageLite) {
        checkOpen()
        transport.request(
            SteamCmIpcOps.OP_SEND_CLIENT_MESSAGE_FIRE,
            SteamCmIpcCodec.encodeSendClientMessageFire(
                expectedAccount = activeAccount,
                emsg = emsg,
                routingAppId = null,
                body = request.toByteArray(),
            ),
        )
    }

    override suspend fun sendClientMessage(emsg: Int, request: MessageLite, routingAppId: UInt) {
        checkOpen()
        transport.request(
            SteamCmIpcOps.OP_SEND_CLIENT_MESSAGE_FIRE,
            SteamCmIpcCodec.encodeSendClientMessageFire(
                expectedAccount = activeAccount,
                emsg = emsg,
                routingAppId = routingAppId,
                body = request.toByteArray(),
            ),
        )
    }

    override suspend fun requestDepotDecryptionKey(appId: UInt, depotId: UInt): ByteArray {
        checkOpen()
        return transport.request(
            SteamCmIpcOps.OP_REQUEST_DEPOT_KEY,
            SteamCmIpcCodec.encodeRequestDepotKey(activeAccount, appId, depotId),
        )
    }

    override suspend fun requestAppProductInfo(appId: UInt): SteamAppProductInfo {
        checkOpen()
        val reply = transport.request(
            SteamCmIpcOps.OP_REQUEST_APP_PRODUCT_INFO,
            SteamCmIpcCodec.encodeRequestAppProductInfo(activeAccount, appId),
        )
        return SteamCmIpcCodec.decodeAppProductInfo(reply)
    }

    override fun addIncomingPacketListener(listener: (SessionContext?, SteamPacket) -> Unit): Closeable {
        if (closed) return Closeable {}
        incomingPacketListeners.add(listener)
        return Closeable { incomingPacketListeners.remove(listener) }
    }

    fun resetRemoteStaleTransport(staleSession: SessionContext?) {
        if (closed) return
        _currentSession.value = null
        transport.sendOneWay(
            SteamCmIpcOps.OP_RESET_STALE_TRANSPORT,
            SteamCmIpcCodec.encodeSessionContext(staleSession),
        )
    }

    fun invalidateRemoteHost() {
        transport.sendOneWay(SteamCmIpcOps.OP_INVALIDATE, ByteArray(0))
    }

    override fun close() {
        if (closed) return
        closed = true
        _currentSession.value = null
        activeAccount = null
        incomingPacketListeners.clear()
        transport.setEventListener(null)
        transport.close()
    }

    private fun checkOpen() {
        if (closed) throw SteamSessionRevokedException()
    }
}

/**
 * Android Binder transport binding to [SteamCmSessionService] in `:steamcloud`.
 * Uses asynchronous one-way Binder calls plus a callback Binder so long-running CM RPCs
 * never occupy Android's bounded Binder thread pool.
 */
internal class SteamCmBinderClient(
    context: Context,
) : SteamCmIpcClientTransport {
    private val appContext = context.applicationContext
    private val bindMutex = Mutex()
    private val stateLock = Any()
    private val pendingReplies = ConcurrentHashMap<Long, CompletableDeferred<ByteArray>>()
    private val nextRequestId = AtomicLong(1L)
    // Globally unique across processes so FLAG_ONEWAY requests, cancellations, and event
    // subscriptions from launcher and `:game` never collide in SteamCmSessionService.
    private val clientId = "${android.os.Process.myPid()}-${clientIdSequence.getAndIncrement()}-${UUID.randomUUID()}"

    @Volatile
    private var closed = false
    @Volatile
    private var boundService: IBinder? = null
    @Volatile
    private var serviceBoundRequested = false
    @Volatile
    private var eventListener: SteamCmIpcClientTransport.EventListener? = null
    private var pendingBind: CompletableDeferred<IBinder>? = null

    private val deathRecipient = IBinder.DeathRecipient {
        handleDisconnect("Steam CM session service process died")
    }

    private val callbackBinder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(SteamCmIpcOps.CALLBACK_DESCRIPTOR)
                return true
            }
            if (code != SteamCmIpcOps.CB_REPLY_OK &&
                code != SteamCmIpcOps.CB_REPLY_ERROR &&
                code != SteamCmIpcOps.EVT_SESSION_CHANGED &&
                code != SteamCmIpcOps.EVT_INCOMING_PACKET
            ) {
                return super.onTransact(code, data, reply, flags)
            }
            data.enforceInterface(SteamCmIpcOps.CALLBACK_DESCRIPTOR)
            when (code) {
                SteamCmIpcOps.CB_REPLY_OK -> {
                    val requestId = data.readLong()
                    val payload = SteamCmParcelPayload.read(data)
                    pendingReplies.remove(requestId)?.complete(payload)
                }

                SteamCmIpcOps.CB_REPLY_ERROR -> {
                    val requestId = data.readLong()
                    val errorBytes = SteamCmParcelPayload.read(data)
                    val decoded = runCatching { SteamCmIpcCodec.decodeError(errorBytes) }
                        .getOrElse { IOException("Steam CM IPC error", it) }
                    pendingReplies.remove(requestId)?.completeExceptionally(decoded)
                }

                SteamCmIpcOps.EVT_SESSION_CHANGED -> {
                    val bytes = SteamCmParcelPayload.read(data)
                    runCatching { SteamCmIpcCodec.decodeSessionContext(bytes) }.onSuccess { session ->
                        eventListener?.onSessionChanged(session)
                    }
                }

                SteamCmIpcOps.EVT_INCOMING_PACKET -> {
                    val bytes = SteamCmParcelPayload.read(data)
                    runCatching { SteamCmIpcCodec.decodeIncomingPacket(bytes) }.onSuccess { event ->
                        eventListener?.onIncomingPacket(event.session, event.packet)
                    }
                }
            }
            return true
        }
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service == null) return
            val shouldUnbind = synchronized(stateLock) {
                if (closed) {
                    true
                } else {
                    boundService = service
                    runCatching { service.linkToDeath(deathRecipient, 0) }
                    subscribeEvents(service)
                    pendingBind?.complete(service)
                    pendingBind = null
                    false
                }
            }
            if (shouldUnbind) {
                runCatching { appContext.unbindService(this) }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            handleDisconnect("Steam CM session service disconnected")
        }

        override fun onBindingDied(name: ComponentName?) {
            handleDisconnect("Steam CM session service binding died")
        }

        override fun onNullBinding(name: ComponentName?) {
            handleDisconnect("Steam CM session service returned null binding")
        }
    }

    override fun setEventListener(listener: SteamCmIpcClientTransport.EventListener?) {
        eventListener = listener
    }

    override suspend fun request(opCode: Int, payload: ByteArray): ByteArray {
        currentCoroutineContext().ensureActive()
        if (closed) throw SteamSessionRevokedException()
        val service = ensureBound()
        val requestId = nextRequestId.getAndIncrement()
        val deferred = CompletableDeferred<ByteArray>()
        pendingReplies[requestId] = deferred
        try {
            val parcel = Parcel.obtain()
            var payloadResource: Closeable? = null
            try {
                parcel.writeInterfaceToken(SteamCmIpcOps.DESCRIPTOR)
                parcel.writeString(clientId)
                parcel.writeLong(requestId)
                payloadResource = SteamCmParcelPayload.write(parcel, payload)
                parcel.writeStrongBinder(callbackBinder)
                if (!service.transact(opCode, parcel, null, IBinder.FLAG_ONEWAY)) {
                    throw IOException("Steam CM IPC transaction rejected (op=$opCode)")
                }
            } finally {
                parcel.recycle()
                runCatching { payloadResource?.close() }
            }
            return deferred.await()
        } catch (error: CancellationException) {
            pendingReplies.remove(requestId)
            sendCancel(service, requestId)
            throw error
        } catch (error: Throwable) {
            pendingReplies.remove(requestId)
            if (error is android.os.RemoteException) {
                handleDisconnect("Steam CM IPC remote failure: ${error.message}")
                throw IOException("Steam CM IPC remote failure", error)
            }
            throw error
        }
    }

    override fun sendOneWay(opCode: Int, payload: ByteArray) {
        val service = boundService ?: return
        if (!service.isBinderAlive) return
        val parcel = Parcel.obtain()
        var payloadResource: Closeable? = null
        try {
            parcel.writeInterfaceToken(SteamCmIpcOps.DESCRIPTOR)
            payloadResource = SteamCmParcelPayload.write(parcel, payload)
            service.transact(opCode, parcel, null, IBinder.FLAG_ONEWAY)
        } catch (_: Throwable) {
            // Best-effort control message.
        } finally {
            parcel.recycle()
            runCatching { payloadResource?.close() }
        }
    }

    override fun close() {
        val (serviceToUnsubscribe, shouldUnbind) = synchronized(stateLock) {
            if (closed) return
            closed = true
            val existing = boundService
            boundService = null
            pendingBind?.completeExceptionally(SteamSessionRevokedException())
            pendingBind = null
            val wasBound = serviceBoundRequested
            serviceBoundRequested = false
            existing to wasBound
        }
        failPendingReplies(SteamSessionRevokedException())
        if (serviceToUnsubscribe != null) {
            runCatching { serviceToUnsubscribe.unlinkToDeath(deathRecipient, 0) }
            unsubscribeEvents(serviceToUnsubscribe)
        }
        if (shouldUnbind) {
            runCatching { appContext.unbindService(connection) }
        }
    }

    private suspend fun ensureBound(): IBinder {
        boundService?.takeIf { it.isBinderAlive }?.let { return it }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            throw IOException("Cannot bind SteamCmSessionService synchronously on the main thread")
        }
        val deferred = bindMutex.withLock {
            if (closed) throw SteamSessionRevokedException()
            boundService?.takeIf { it.isBinderAlive }?.let { return it }
            synchronized(stateLock) {
                if (closed) throw SteamSessionRevokedException()
                boundService?.takeIf { it.isBinderAlive }?.let { return it }
                pendingBind?.takeIf { !it.isCompleted } ?: CompletableDeferred<IBinder>().also { created ->
                    pendingBind = created
                    val intent = Intent(appContext, SteamCmSessionService::class.java)
                    val started = try {
                        appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
                    } catch (error: Throwable) {
                        pendingBind = null
                        created.completeExceptionally(IOException("Unable to bind SteamCmSessionService", error))
                        false
                    }
                    if (started) {
                        serviceBoundRequested = true
                    } else if (!created.isCompleted) {
                        pendingBind = null
                        created.completeExceptionally(IOException("Unable to bind SteamCmSessionService"))
                    }
                }
            }
        }
        return try {
            withTimeoutOrNull(BIND_TIMEOUT_MS) { deferred.await() }
                ?: throw IOException("Timed out binding SteamCmSessionService after ${BIND_TIMEOUT_MS}ms")
        } catch (error: TimeoutCancellationException) {
            throw IOException("Timed out binding SteamCmSessionService", error)
        }
    }

    private fun subscribeEvents(service: IBinder) {
        val parcel = Parcel.obtain()
        try {
            parcel.writeInterfaceToken(SteamCmIpcOps.DESCRIPTOR)
            parcel.writeString(clientId)
            parcel.writeStrongBinder(callbackBinder)
            service.transact(SteamCmIpcOps.OP_SUBSCRIBE_EVENTS, parcel, null, IBinder.FLAG_ONEWAY)
        } catch (error: Throwable) {
            Log.w(TAG, "Failed to subscribe to SteamCmSessionService events", error)
        } finally {
            parcel.recycle()
        }
    }

    private fun unsubscribeEvents(service: IBinder) {
        if (!service.isBinderAlive) return
        val parcel = Parcel.obtain()
        try {
            parcel.writeInterfaceToken(SteamCmIpcOps.DESCRIPTOR)
            parcel.writeString(clientId)
            service.transact(SteamCmIpcOps.OP_UNSUBSCRIBE_EVENTS, parcel, null, IBinder.FLAG_ONEWAY)
        } catch (_: Throwable) {
        } finally {
            parcel.recycle()
        }
    }

    private fun sendCancel(service: IBinder, requestId: Long) {
        if (!service.isBinderAlive) return
        val parcel = Parcel.obtain()
        try {
            parcel.writeInterfaceToken(SteamCmIpcOps.DESCRIPTOR)
            parcel.writeString(clientId)
            parcel.writeLong(requestId)
            service.transact(SteamCmIpcOps.OP_CANCEL_REQUEST, parcel, null, IBinder.FLAG_ONEWAY)
        } catch (_: Throwable) {
        } finally {
            parcel.recycle()
        }
    }

    private fun handleDisconnect(reason: String) {
        val oldService = synchronized(stateLock) {
            val prev = boundService
            boundService = null
            pendingBind?.completeExceptionally(IOException(reason))
            pendingBind = null
            prev
        }
        if (oldService != null) {
            runCatching { oldService.unlinkToDeath(deathRecipient, 0) }
        }
        failPendingReplies(IOException(reason))
        eventListener?.onTransportDisconnected()
    }

    private fun failPendingReplies(error: Throwable) {
        val entries = pendingReplies.entries.toList()
        for ((requestId, deferred) in entries) {
            if (pendingReplies.remove(requestId, deferred)) {
                deferred.completeExceptionally(error)
            }
        }
    }

    companion object {
        private const val TAG = "SteamCmBinderClient"
        private const val BIND_TIMEOUT_MS = 10_000L
        private val clientIdSequence = AtomicLong(1L)
    }
}
