package io.stamethyst.backend.steam

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import io.stamethyst.backend.workshop.SharedSteamCmSessions
import java.io.Closeable
import top.apricityx.workshop.steam.protocol.SharedSteamCmSession

/**
 * Process-authoritative Steam CM session host running in `:steamcloud`.
 *
 * Main launcher and `:game` processes bind here so the entire app shares a single
 * authenticated CM WebSocket, avoiding duplicate `ClientLogon` calls, concurrent
 * session kicks, and fragmented rate-limit cooldowns.
 */
class SteamCmSessionService : Service() {
    private lateinit var engine: SteamCmIpcServerEngine

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(SteamCmIpcOps.DESCRIPTOR)
                return true
            }
            if (code !in SteamCmIpcOps.OP_ENSURE_LOGGED_ON..SteamCmIpcOps.OP_UNSUBSCRIBE_EVENTS) {
                return super.onTransact(code, data, reply, flags)
            }
            data.enforceInterface(SteamCmIpcOps.DESCRIPTOR)
            when (code) {
                SteamCmIpcOps.OP_CANCEL_REQUEST -> {
                    val clientId = data.readString().orEmpty()
                    val requestId = data.readLong()
                    if (clientId.isNotEmpty()) {
                        engine.cancelRequest(clientId, requestId)
                    }
                }

                SteamCmIpcOps.OP_RESET_STALE_TRANSPORT,
                SteamCmIpcOps.OP_INVALIDATE -> {
                    val payload = SteamCmParcelPayload.read(data)
                    engine.handleOneWay(code, payload)
                }

                SteamCmIpcOps.OP_SUBSCRIBE_EVENTS -> {
                    val clientId = data.readString().orEmpty()
                    val callbackBinder = data.readStrongBinder()
                    if (clientId.isNotEmpty() && callbackBinder != null) {
                        val sink = BinderEventSink(callbackBinder)
                        runCatching {
                            callbackBinder.linkToDeath({ engine.onClientDisconnected(clientId, sink) }, 0)
                        }
                        engine.subscribe(clientId, sink)
                    }
                }

                SteamCmIpcOps.OP_UNSUBSCRIBE_EVENTS -> {
                    val clientId = data.readString().orEmpty()
                    if (clientId.isNotEmpty()) {
                        engine.unsubscribe(clientId)
                    }
                }

                else -> {
                    val clientId = data.readString().orEmpty()
                    val requestId = data.readLong()
                    val payload = SteamCmParcelPayload.read(data)
                    val replyBinder = data.readStrongBinder()
                    if (clientId.isNotEmpty() && replyBinder != null) {
                        engine.dispatchRequest(clientId, requestId, code, payload, BinderReplySink(replyBinder))
                    }
                }
            }
            return true
        }
    }

    override fun onCreate() {
        super.onCreate()
        val appContext = applicationContext
        engine = SteamCmIpcServerEngine(
            hostSessionProvider = { SharedSteamCmSessions.forHostProcess(appContext) },
            onInvalidateHost = { SharedSteamCmSessions.invalidateLocalHostSession() },
        )
        activeEngine = engine
        Log.i(TAG, "SteamCmSessionService created in :steamcloud")
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        Log.i(TAG, "SteamCmSessionService destroying; closing shared CM transport")
        if (activeEngine === engine) {
            activeEngine = null
        }
        engine.close()
        SharedSteamCmSessions.invalidateLocalHostSession()
        super.onDestroy()
    }

    private class BinderReplySink(private val target: IBinder) : SteamCmIpcReplySink {
        override fun onSuccess(requestId: Long, payload: ByteArray) {
            send(SteamCmIpcOps.CB_REPLY_OK, requestId, payload)
        }

        override fun onError(requestId: Long, errorBytes: ByteArray) {
            send(SteamCmIpcOps.CB_REPLY_ERROR, requestId, errorBytes)
        }

        private fun send(code: Int, requestId: Long, bytes: ByteArray) {
            val parcel = Parcel.obtain()
            var payloadResource: Closeable? = null
            try {
                parcel.writeInterfaceToken(SteamCmIpcOps.CALLBACK_DESCRIPTOR)
                parcel.writeLong(requestId)
                payloadResource = SteamCmParcelPayload.write(parcel, bytes)
                target.transact(code, parcel, null, IBinder.FLAG_ONEWAY)
            } catch (_: Throwable) {
                // Caller process died or cancelled; ignore.
            } finally {
                parcel.recycle()
                runCatching { payloadResource?.close() }
            }
        }
    }

    private class BinderEventSink(private val target: IBinder) : SteamCmIpcEventSink {
        override fun onSessionChanged(sessionBytes: ByteArray): Boolean =
            sendEvent(SteamCmIpcOps.EVT_SESSION_CHANGED, sessionBytes)

        override fun onIncomingPacket(packetBytes: ByteArray): Boolean =
            sendEvent(SteamCmIpcOps.EVT_INCOMING_PACKET, packetBytes)

        private fun sendEvent(code: Int, bytes: ByteArray): Boolean {
            if (!target.isBinderAlive) return false
            val parcel = Parcel.obtain()
            var payloadResource: Closeable? = null
            return try {
                parcel.writeInterfaceToken(SteamCmIpcOps.CALLBACK_DESCRIPTOR)
                payloadResource = SteamCmParcelPayload.write(parcel, bytes)
                target.transact(code, parcel, null, IBinder.FLAG_ONEWAY)
            } catch (_: Throwable) {
                false
            } finally {
                parcel.recycle()
                runCatching { payloadResource?.close() }
            }
        }
    }

    companion object {
        private const val TAG = "SteamCmSessionService"

        @Volatile
        private var activeEngine: SteamCmIpcServerEngine? = null

        internal fun attachHostSessionIfRunning(host: SharedSteamCmSession) {
            activeEngine?.attachHostSession(host)
        }
    }
}
