package io.stamethyst.backend.steam

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CancellationException
import top.apricityx.workshop.steam.proto.CMsgProtoBufHeader
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamAppProductInfo
import top.apricityx.workshop.steam.protocol.SteamAuthenticationException
import top.apricityx.workshop.steam.protocol.SteamCredentialCircuitOpenException
import top.apricityx.workshop.steam.protocol.SteamLoginRateLimitCooldownException
import top.apricityx.workshop.steam.protocol.SteamPacket
import top.apricityx.workshop.steam.protocol.SteamProtocolException
import top.apricityx.workshop.steam.protocol.SteamServerUnavailableException
import top.apricityx.workshop.steam.protocol.SteamServiceMethodException
import top.apricityx.workshop.steam.protocol.SteamSessionRevokedException
import top.apricityx.workshop.steam.protocol.withCmLogonFailure

internal object SteamCmIpcOps {
    const val DESCRIPTOR = "io.stamethyst.backend.steam.ISteamCmSessionService"
    const val CALLBACK_DESCRIPTOR = "io.stamethyst.backend.steam.ISteamCmSessionCallback"

    const val OP_ENSURE_LOGGED_ON = 1
    const val OP_CALL_SERVICE_METHOD = 2
    const val OP_SEND_CLIENT_MESSAGE_RPC = 3
    const val OP_SEND_CLIENT_MESSAGE_FIRE = 4
    const val OP_REQUEST_DEPOT_KEY = 5
    const val OP_REQUEST_APP_PRODUCT_INFO = 6
    const val OP_RESET_STALE_TRANSPORT = 7
    const val OP_INVALIDATE = 8
    const val OP_CANCEL_REQUEST = 9
    const val OP_SUBSCRIBE_EVENTS = 10
    const val OP_UNSUBSCRIBE_EVENTS = 11

    const val CB_REPLY_OK = 1
    const val CB_REPLY_ERROR = 2
    const val EVT_SESSION_CHANGED = 10
    const val EVT_INCOMING_PACKET = 11
}

internal interface SteamCmIpcReplySink {
    fun onSuccess(requestId: Long, payload: ByteArray)

    fun onError(requestId: Long, errorBytes: ByteArray)
}

internal interface SteamCmIpcEventSink {
    fun onSessionChanged(sessionBytes: ByteArray): Boolean

    fun onIncomingPacket(packetBytes: ByteArray): Boolean
}

internal object SteamCmIpcCodec {
    private const val ERR_GENERIC = 0
    private const val ERR_RATE_LIMIT_COOLDOWN = 1
    private const val ERR_CREDENTIAL_CIRCUIT_OPEN = 2
    private const val ERR_AUTHENTICATION = 3
    private const val ERR_SERVICE_METHOD = 4
    private const val ERR_SERVER_UNAVAILABLE = 5
    private const val ERR_SESSION_REVOKED = 6
    private const val ERR_PROTOCOL = 7
    private const val ERR_SOCKET_TIMEOUT = 8
    private const val ERR_IO = 9
    private const val ERR_CANCELLATION = 10

    data class EnsureLoggedOnRequest(
        val servers: List<CmServer>,
        val requestedAccount: SteamAccountSession?,
    )

    data class CallServiceMethodRequest(
        val expectedAccount: SteamAccountSession?,
        val methodName: String,
        val body: ByteArray,
    )

    data class SendClientMessageRpcRequest(
        val expectedAccount: SteamAccountSession?,
        val emsg: Int,
        val responseEmsg: Int,
        val routingAppId: UInt?,
        val body: ByteArray,
    )

    data class SendClientMessageFireRequest(
        val expectedAccount: SteamAccountSession?,
        val emsg: Int,
        val routingAppId: UInt?,
        val body: ByteArray,
    )

    data class RequestDepotKeyRequest(
        val expectedAccount: SteamAccountSession?,
        val appId: UInt,
        val depotId: UInt,
    )

    data class RequestAppProductInfoRequest(
        val expectedAccount: SteamAccountSession?,
        val appId: UInt,
    )

    data class IncomingPacketEvent(
        val session: SessionContext?,
        val packet: SteamPacket,
    )

    fun encodeEnsureLoggedOn(servers: List<CmServer>, requestedAccount: SteamAccountSession?): ByteArray = encode {
        writeInt(servers.size)
        for (server in servers) {
            writeUTF(server.endpoint)
            writeUTF(server.type)
            writeUTF(server.websocketUri)
        }
        writeAccount(requestedAccount)
    }

    fun decodeEnsureLoggedOn(bytes: ByteArray): EnsureLoggedOnRequest = decode(bytes) {
        val count = readInt()
        val servers = ArrayList<CmServer>(count)
        repeat(count) {
            servers += CmServer(endpoint = readUTF(), type = readUTF(), websocketUri = readUTF())
        }
        EnsureLoggedOnRequest(servers = servers, requestedAccount = readAccount())
    }

    fun encodeCallServiceMethod(
        expectedAccount: SteamAccountSession?,
        methodName: String,
        body: ByteArray,
    ): ByteArray = encode {
        writeAccount(expectedAccount)
        writeUTF(methodName)
        writeBytesWithLength(body)
    }

    fun decodeCallServiceMethod(bytes: ByteArray): CallServiceMethodRequest = decode(bytes) {
        CallServiceMethodRequest(
            expectedAccount = readAccount(),
            methodName = readUTF(),
            body = readBytesWithLength(),
        )
    }

    fun encodeSendClientMessageRpc(
        expectedAccount: SteamAccountSession?,
        emsg: Int,
        responseEmsg: Int,
        routingAppId: UInt?,
        body: ByteArray,
    ): ByteArray = encode {
        writeAccount(expectedAccount)
        writeInt(emsg)
        writeInt(responseEmsg)
        writeBoolean(routingAppId != null)
        if (routingAppId != null) writeInt(routingAppId.toInt())
        writeBytesWithLength(body)
    }

    fun decodeSendClientMessageRpc(bytes: ByteArray): SendClientMessageRpcRequest = decode(bytes) {
        val account = readAccount()
        val emsg = readInt()
        val responseEmsg = readInt()
        val routingAppId = if (readBoolean()) readInt().toUInt() else null
        val body = readBytesWithLength()
        SendClientMessageRpcRequest(account, emsg, responseEmsg, routingAppId, body)
    }

    fun encodeSendClientMessageFire(
        expectedAccount: SteamAccountSession?,
        emsg: Int,
        routingAppId: UInt?,
        body: ByteArray,
    ): ByteArray = encode {
        writeAccount(expectedAccount)
        writeInt(emsg)
        writeBoolean(routingAppId != null)
        if (routingAppId != null) writeInt(routingAppId.toInt())
        writeBytesWithLength(body)
    }

    fun decodeSendClientMessageFire(bytes: ByteArray): SendClientMessageFireRequest = decode(bytes) {
        val account = readAccount()
        val emsg = readInt()
        val routingAppId = if (readBoolean()) readInt().toUInt() else null
        val body = readBytesWithLength()
        SendClientMessageFireRequest(account, emsg, routingAppId, body)
    }

    fun encodeRequestDepotKey(
        expectedAccount: SteamAccountSession?,
        appId: UInt,
        depotId: UInt,
    ): ByteArray = encode {
        writeAccount(expectedAccount)
        writeInt(appId.toInt())
        writeInt(depotId.toInt())
    }

    fun decodeRequestDepotKey(bytes: ByteArray): RequestDepotKeyRequest = decode(bytes) {
        RequestDepotKeyRequest(
            expectedAccount = readAccount(),
            appId = readInt().toUInt(),
            depotId = readInt().toUInt(),
        )
    }

    fun encodeRequestAppProductInfo(
        expectedAccount: SteamAccountSession?,
        appId: UInt,
    ): ByteArray = encode {
        writeAccount(expectedAccount)
        writeInt(appId.toInt())
    }

    fun decodeRequestAppProductInfo(bytes: ByteArray): RequestAppProductInfoRequest = decode(bytes) {
        RequestAppProductInfoRequest(
            expectedAccount = readAccount(),
            appId = readInt().toUInt(),
        )
    }

    fun encodeSessionContext(session: SessionContext?): ByteArray = encode {
        writeSession(session)
    }

    fun decodeSessionContext(bytes: ByteArray): SessionContext? = decode(bytes) {
        readSession()
    }

    fun encodeAppProductInfo(info: SteamAppProductInfo): ByteArray = encode {
        writeInt(info.appId.toInt())
        writeInt(info.changeNumber.toInt())
        writeBoolean(info.missingToken)
        writeBytesWithLength(info.buffer)
    }

    fun decodeAppProductInfo(bytes: ByteArray): SteamAppProductInfo = decode(bytes) {
        SteamAppProductInfo(
            appId = readInt().toUInt(),
            changeNumber = readInt().toUInt(),
            missingToken = readBoolean(),
            buffer = readBytesWithLength(),
        )
    }

    fun encodeIncomingPacket(session: SessionContext?, packet: SteamPacket): ByteArray = encode {
        writeSession(session)
        writeInt(packet.emsg)
        writeBytesWithLength(packet.header.toByteArray())
        writeBytesWithLength(packet.body)
    }

    fun decodeIncomingPacket(bytes: ByteArray): IncomingPacketEvent = decode(bytes) {
        val session = readSession()
        val emsg = readInt()
        val header = CMsgProtoBufHeader.parseFrom(readBytesWithLength())
        val body = readBytesWithLength()
        IncomingPacketEvent(session = session, packet = SteamPacket(emsg = emsg, header = header, body = body))
    }

    fun encodeError(error: Throwable, depth: Int = 0): ByteArray = encode {
        val isCmLogonFailure = (error as? SteamProtocolException)?.isCmLogonFailure == true
        when (error) {
            is SteamLoginRateLimitCooldownException -> {
                writeInt(ERR_RATE_LIMIT_COOLDOWN)
                writeInt(error.resultCode)
                writeLong(error.remainingMillis)
                writeBoolean(isCmLogonFailure)
                writeNullableString(error.message)
            }

            is SteamCredentialCircuitOpenException -> {
                writeInt(ERR_CREDENTIAL_CIRCUIT_OPEN)
                writeInt(error.resultCode)
                writeBoolean(isCmLogonFailure)
                writeNullableString(error.message)
            }

            is SteamAuthenticationException -> {
                writeInt(ERR_AUTHENTICATION)
                writeInt(error.resultCode)
                writeBoolean(isCmLogonFailure)
                writeNullableString(error.message)
            }

            is SteamServiceMethodException -> {
                writeInt(ERR_SERVICE_METHOD)
                writeUTF(error.methodName)
                writeInt(error.resultCode)
                writeNullableString(error.steamMessage)
                writeBoolean(isCmLogonFailure)
            }

            is SteamServerUnavailableException -> {
                writeInt(ERR_SERVER_UNAVAILABLE)
                writeInt(error.emsgSent)
                writeLong(error.jobIdSent)
                writeInt(error.serverTypeUnavailable)
                writeBoolean(isCmLogonFailure)
            }

            is SteamSessionRevokedException -> {
                writeInt(ERR_SESSION_REVOKED)
            }

            is SteamProtocolException -> {
                writeInt(ERR_PROTOCOL)
                writeBoolean(isCmLogonFailure)
                writeNullableString(error.message)
            }

            is SocketTimeoutException -> {
                writeInt(ERR_SOCKET_TIMEOUT)
                writeNullableString(error.message)
            }

            is IOException -> {
                writeInt(ERR_IO)
                writeNullableString(error.message)
            }

            is CancellationException -> {
                writeInt(ERR_CANCELLATION)
                writeNullableString(error.message)
            }

            else -> {
                writeInt(ERR_GENERIC)
                writeNullableString(error.message ?: error.javaClass.simpleName)
            }
        }
        val cause = error.cause?.takeIf { it !== error && depth < 3 }
        writeBoolean(cause != null)
        if (cause != null) {
            writeBytesWithLength(encodeError(cause, depth + 1))
        }
    }

    fun decodeError(bytes: ByteArray): Exception = decode(bytes) {
        val kind = readInt()
        val parsed: (Throwable?) -> Exception = when (kind) {
            ERR_RATE_LIMIT_COOLDOWN -> {
                val resultCode = readInt()
                val remainingMs = readLong()
                val isLogon = readBoolean()
                val msg = readNullableString()
                ({ cause ->
                    SteamLoginRateLimitCooldownException(
                        resultCode = resultCode,
                        remainingMillis = remainingMs,
                        message = msg ?: "Steam login rate limited",
                        cause = cause,
                    ).withCmLogonFailure(isLogon)
                })
            }

            ERR_CREDENTIAL_CIRCUIT_OPEN -> {
                val resultCode = readInt()
                val isLogon = readBoolean()
                val msg = readNullableString()
                ({ cause ->
                    SteamCredentialCircuitOpenException(
                        resultCode = resultCode,
                        message = msg ?: "Steam credentials rejected",
                        cause = cause,
                    ).withCmLogonFailure(isLogon)
                })
            }

            ERR_AUTHENTICATION -> {
                val resultCode = readInt()
                val isLogon = readBoolean()
                val msg = readNullableString()
                ({ cause ->
                    SteamAuthenticationException(
                        resultCode = resultCode,
                        message = msg ?: "Steam authentication failed (EResult=$resultCode)",
                        cause = cause,
                    ).withCmLogonFailure(isLogon)
                })
            }

            ERR_SERVICE_METHOD -> {
                val methodName = readUTF()
                val resultCode = readInt()
                val steamMessage = readNullableString()
                val isLogon = readBoolean()
                ({ cause ->
                    SteamServiceMethodException(
                        methodName = methodName,
                        resultCode = resultCode,
                        steamMessage = steamMessage,
                        cause = cause,
                    ).withCmLogonFailure(isLogon)
                })
            }

            ERR_SERVER_UNAVAILABLE -> {
                val emsgSent = readInt()
                val jobIdSent = readLong()
                val serverType = readInt()
                val isLogon = readBoolean()
                ({ _ ->
                    SteamServerUnavailableException(
                        emsgSent = emsgSent,
                        jobIdSent = jobIdSent,
                        serverTypeUnavailable = serverType,
                    ).withCmLogonFailure(isLogon)
                })
            }

            ERR_SESSION_REVOKED -> ({ _ -> SteamSessionRevokedException() })

            ERR_PROTOCOL -> {
                val isLogon = readBoolean()
                val msg = readNullableString()
                ({ cause ->
                    SteamProtocolException(msg ?: "Steam protocol error", cause).withCmLogonFailure(isLogon)
                })
            }

            ERR_SOCKET_TIMEOUT -> {
                val msg = readNullableString()
                ({ cause -> SocketTimeoutException(msg ?: "Timed out").apply { if (cause != null) initCause(cause) } })
            }

            ERR_IO -> {
                val msg = readNullableString()
                ({ cause -> IOException(msg ?: "Steam CM I/O error", cause) })
            }

            ERR_CANCELLATION -> {
                val msg = readNullableString()
                ({ cause -> CancellationException(msg).apply { if (cause != null) initCause(cause) } })
            }

            else -> {
                val msg = readNullableString()
                ({ cause -> IllegalStateException(msg ?: "Steam CM IPC error", cause) })
            }
        }
        val cause = if (readBoolean()) decodeError(readBytesWithLength()) else null
        parsed(cause)
    }

    private fun DataOutputStream.writeSession(session: SessionContext?) {
        writeBoolean(session != null)
        if (session != null) {
            writeInt(session.sessionId)
            writeLong(session.steamId)
            writeInt(session.cellId.toInt())
            writeInt(session.heartbeatSeconds)
        }
    }

    private fun DataInputStream.readSession(): SessionContext? {
        if (!readBoolean()) return null
        return SessionContext(
            sessionId = readInt(),
            steamId = readLong(),
            cellId = readInt().toUInt(),
            heartbeatSeconds = readInt(),
        )
    }

    private fun DataOutputStream.writeAccount(account: SteamAccountSession?) {
        writeBoolean(account != null)
        if (account != null) {
            writeUTF(account.accountName)
            writeLong(account.steamId)
            writeUTF(account.refreshToken)
            writeBoolean(account.shouldRememberPassword)
            writeUTF(account.machineName)
        }
    }

    private fun DataInputStream.readAccount(): SteamAccountSession? {
        if (!readBoolean()) return null
        return SteamAccountSession(
            accountName = readUTF(),
            steamId = readLong(),
            refreshToken = readUTF(),
            shouldRememberPassword = readBoolean(),
            machineName = readUTF(),
        )
    }

    private fun DataOutputStream.writeBytesWithLength(bytes: ByteArray) {
        writeInt(bytes.size)
        if (bytes.isNotEmpty()) write(bytes)
    }

    private fun DataInputStream.readBytesWithLength(): ByteArray {
        val len = readInt()
        if (len <= 0) return ByteArray(0)
        val buffer = ByteArray(len)
        readFully(buffer)
        return buffer
    }

    private fun DataOutputStream.writeNullableString(value: String?) {
        writeBoolean(value != null)
        if (value != null) {
            val encoded = value.toByteArray(Charsets.UTF_8)
            writeBytesWithLength(encoded)
        }
    }

    private fun DataInputStream.readNullableString(): String? {
        if (!readBoolean()) return null
        return String(readBytesWithLength(), Charsets.UTF_8)
    }

    private inline fun encode(block: DataOutputStream.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use(block)
        return out.toByteArray()
    }

    private inline fun <T> decode(bytes: ByteArray, block: DataInputStream.() -> T): T =
        DataInputStream(ByteArrayInputStream(bytes)).use(block)
}
