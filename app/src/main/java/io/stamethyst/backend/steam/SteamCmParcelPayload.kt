package io.stamethyst.backend.steam

import android.os.Build
import android.os.Parcel
import android.os.SharedMemory
import android.system.OsConstants
import java.io.Closeable

/**
 * Transfers binary IPC payloads across Binder on API 26+.
 *
 * `Parcel.writeBlob` / `Parcel.readBlob` only became public SDK APIs in API 33 (Android 13),
 * whereas this app ships with `minSdk = 26`. On API 33+ we delegate to the native blob path;
 * on API 27-32 payloads larger than [INLINE_PAYLOAD_LIMIT_BYTES] travel via read-only
 * [SharedMemory] so large protobuf / VDF replies never hit Binder buffer limits; small payloads
 * and API 26 use inline byte arrays.
 */
internal object SteamCmParcelPayload {
    private const val PAYLOAD_INLINE = 0
    private const val PAYLOAD_SHARED_MEMORY = 1
    private const val INLINE_PAYLOAD_LIMIT_BYTES = 64 * 1024

    /**
     * Writes [bytes] to [parcel]. If a backing [Closeable] is returned, the caller must close it
     * after `IBinder.transact` finishes and [parcel] is recycled.
     */
    fun write(parcel: Parcel, bytes: ByteArray): Closeable? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            parcel.writeBlob(bytes)
            return null
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && bytes.size > INLINE_PAYLOAD_LIMIT_BYTES) {
            val sharedMemory = SharedMemory.create("steam-cm-ipc", bytes.size)
            try {
                val mapped = sharedMemory.mapReadWrite()
                try {
                    mapped.put(bytes)
                } finally {
                    SharedMemory.unmap(mapped)
                }
                sharedMemory.setProtect(OsConstants.PROT_READ)
                parcel.writeInt(PAYLOAD_SHARED_MEMORY)
                parcel.writeInt(bytes.size)
                sharedMemory.writeToParcel(parcel, 0)
                return sharedMemory
            } catch (error: Throwable) {
                runCatching { sharedMemory.close() }
                throw error
            }
        }
        parcel.writeInt(PAYLOAD_INLINE)
        parcel.writeByteArray(bytes)
        return null
    }

    fun read(parcel: Parcel): ByteArray {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return parcel.readBlob() ?: ByteArray(0)
        }
        return when (parcel.readInt()) {
            PAYLOAD_INLINE -> parcel.createByteArray() ?: ByteArray(0)
            PAYLOAD_SHARED_MEMORY -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) {
                    throw IllegalStateException("SharedMemory IPC payload is unavailable below API 27")
                }
                val size = parcel.readInt()
                val sharedMemory = SharedMemory.CREATOR.createFromParcel(parcel)
                try {
                    if (size <= 0) return ByteArray(0)
                    val mapped = sharedMemory.mapReadOnly()
                    try {
                        val copySize = minOf(size, mapped.remaining())
                        ByteArray(copySize).also { mapped.get(it) }
                    } finally {
                        SharedMemory.unmap(mapped)
                    }
                } finally {
                    sharedMemory.close()
                }
            }

            else -> ByteArray(0)
        }
    }
}
