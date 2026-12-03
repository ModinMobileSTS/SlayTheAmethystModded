package io.stamethyst.backend.steam

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import io.stamethyst.backend.workshop.SharedSteamCmSessions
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
            val callingPid = getCallingPid().toLong()
            when (code) {
                SteamCmIpcOps.OP_CANCEL_REQUEST -> {
                    val requestId = data.readLong()
                    engine.cancelRequest(callingPid, requestId)
                }

                SteamCmIpcOps.OP_RESET_STALE_TRANSPORT,
                SteamCmIpcOps.OP_INVALIDATE -> {
                    val payload = data.readBlob() ?: ByteArray(0)
                    engine.handleOneWay(code, payload)
                }

                SteamCmIpcOps.OP_SUBSCRIBE_EVENTS -> {
                    val clientId = data.readLong()
                    val callbackBinder = data.readStrongBinder()
                    if (callbackBinder != null) {
                        val sink = BinderEventSink(callbackBinder)
                        runCatching {
                            callbackBinder.linkToDeath({ engine.unsubscribe(clientId) }, 0)
                        }
                        engine.subscribe(clientId, sink)
                    }
                }

                SteamCmIpcOps.OP_UNSUBSCRIBE_EVENTS -> {
                    val clientId = data.readLong()
                    engine.unsubscribe(clientId)
                }

                else -> {
                    val requestId = data.readLong()
                    val payload = data.readBlob() ?: ByteArray(0)
                    val replyBinder = data.readStrongBinder()
                    if (replyBinder != null) {
                        engine.dispatchRequest(callingPid, requestId, code, payload, BinderReplySink(replyBinder))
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
            try {
                parcel.writeInterfaceToken(SteamCmIpcOps.CALLBACK_DESCRIPTOR)
                parcel.writeLong(requestId)
                parcel.writeBlob(bytes)
                target.transact(code, parcel, null, IBinder.FLAG_ONEWAY)
            } catch (_: Throwable) {
                // Caller process died or cancelled; ignore.
            } finally {
                parcel.recycle()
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
            return try {
                parcel.writeInterfaceToken(SteamCmIpcOps.CALLBACK_DESCRIPTOR)
                parcel.writeBlob(bytes)
                target.transact(code, parcel, null, IBinder.FLAG_ONEWAY)
            } catch (_: Throwable) {
                false
            } finally {
                parcel.recycle()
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
