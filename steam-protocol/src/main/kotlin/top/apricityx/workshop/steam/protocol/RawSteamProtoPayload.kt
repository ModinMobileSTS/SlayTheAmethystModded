package top.apricityx.workshop.steam.protocol

import com.google.protobuf.AbstractParser
import com.google.protobuf.ByteString
import com.google.protobuf.CodedInputStream
import com.google.protobuf.CodedOutputStream
import com.google.protobuf.ExtensionRegistryLite
import com.google.protobuf.MessageLite
import com.google.protobuf.Parser
import java.io.OutputStream

/**
 * Schema-agnostic protobuf payload wrapper for forwarding arbitrary CM RPCs and
 * client messages across process boundaries without duplicating proto bindings.
 */
class RawSteamProtoPayload(
    val rawBytes: ByteArray,
) : MessageLite {
    override fun writeTo(output: CodedOutputStream) {
        if (rawBytes.isNotEmpty()) {
            output.writeRawBytes(rawBytes)
        }
    }

    override fun writeTo(output: OutputStream) {
        if (rawBytes.isNotEmpty()) {
            output.write(rawBytes)
        }
    }

    override fun writeDelimitedTo(output: OutputStream) {
        val coded = CodedOutputStream.newInstance(output)
        coded.writeUInt32NoTag(rawBytes.size)
        if (rawBytes.isNotEmpty()) {
            coded.writeRawBytes(rawBytes)
        }
        coded.flush()
    }

    override fun getSerializedSize(): Int = rawBytes.size

    override fun getParserForType(): Parser<RawSteamProtoPayload> = PARSER

    override fun toByteString(): ByteString = ByteString.copyFrom(rawBytes)

    override fun toByteArray(): ByteArray = rawBytes.copyOf()

    override fun newBuilderForType(): MessageLite.Builder =
        throw UnsupportedOperationException("RawSteamProtoPayload does not support builders")

    override fun toBuilder(): MessageLite.Builder =
        throw UnsupportedOperationException("RawSteamProtoPayload does not support builders")

    override fun getDefaultInstanceForType(): MessageLite = EMPTY

    override fun isInitialized(): Boolean = true

    companion object {
        val EMPTY = RawSteamProtoPayload(ByteArray(0))

        val PARSER: Parser<RawSteamProtoPayload> = object : AbstractParser<RawSteamProtoPayload>() {
            override fun parsePartialFrom(
                data: ByteArray,
                off: Int,
                len: Int,
                extensionRegistry: ExtensionRegistryLite?,
            ): RawSteamProtoPayload = RawSteamProtoPayload(data.copyOfRange(off, off + len))

            override fun parsePartialFrom(
                input: CodedInputStream,
                extensionRegistry: ExtensionRegistryLite?,
            ): RawSteamProtoPayload {
                val remaining = input.bytesUntilLimit
                val bytes = if (remaining >= 0) {
                    input.readRawBytes(remaining)
                } else {
                    val out = java.io.ByteArrayOutputStream()
                    while (!input.isAtEnd) {
                        out.write(input.readRawByte().toInt())
                    }
                    out.toByteArray()
                }
                return RawSteamProtoPayload(bytes)
            }
        }
    }
}
