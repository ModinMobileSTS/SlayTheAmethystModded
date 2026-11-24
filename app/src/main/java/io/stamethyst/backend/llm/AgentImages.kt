package io.stamethyst.backend.llm

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.CRC32

/**
 * Image handling for the agent workspace.
 *
 * OpenCode V2 returns images as `file` parts straight from its read tool. This launcher has no
 * separate file-part channel, so the read tools hand back a normalised payload that the gateway
 * re-sends as an image content part on the next user turn.
 */
object AgentImages {
    /** Largest decoded image kept as-is; larger images are downscaled before they reach the model. */
    const val MAX_IMAGE_DIMENSION = 1_568

    /** Wire limit for one attachment. The encoded payload travels twice (tool call + next request). */
    const val MAX_IMAGE_BYTES = 3_500_000

    /** Formats every supported OpenAI-compatible vision endpoint accepts. */
    private val SUPPORTED_MIME_TYPES = setOf("image/png", "image/jpeg", "image/webp", "image/gif")
    private const val PNG_SIGNATURE = -8552249625308161526L // 89 50 4e 47 0d 0a 1a 0a
    private const val PNG_IHDR = 0x49484452
    private const val PNG_IDAT = 0x49444154
    private const val PNG_IEND = 0x49454e44

    /** Detects the image MIME type from magic bytes, which is more reliable than the file extension. */
    fun sniffMime(bytes: ByteArray): String? {
        if (bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
        ) return "image/png"
        if (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return "image/jpeg"
        }
        if (bytes.size >= 6 && bytes.copyOfRange(0, 3).contentEquals("GIF".toByteArray(Charsets.US_ASCII))) {
            return "image/gif"
        }
        if (bytes.size >= 12 &&
            bytes.copyOfRange(0, 4).contentEquals("RIFF".toByteArray(Charsets.US_ASCII)) &&
            bytes.copyOfRange(8, 12).contentEquals("WEBP".toByteArray(Charsets.US_ASCII))
        ) return "image/webp"
        return null
    }

    fun mimeForName(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        else -> null
    }

    /** Falls back to the extension when the file is too short to sniff or the magic bytes are absent. */
    fun detectMime(name: String, bytes: ByteArray): String? =
        sniffMime(bytes)?.takeIf { it in SUPPORTED_MIME_TYPES } ?: mimeForName(name)?.takeIf { it in SUPPORTED_MIME_TYPES }

    /**
     * Normalises [bytes] into something a vision endpoint accepts.
     *
     * Images at or below the dimension and size limits pass through untouched. Larger screenshots
     * are downscaled and re-encoded as WebP so a 1440x3200 PNG capture stays under the wire cap.
     * Returns null when the payload cannot be represented within [MAX_IMAGE_BYTES].
     */
    fun prepare(name: String, bytes: ByteArray): AgentImagePayload? {
        val mime = detectMime(name, bytes) ?: return null
        val (width, height) = imageBounds(mime, bytes) ?: return null
        val oversized = bytes.size > MAX_IMAGE_BYTES || maxOf(width, height) > MAX_IMAGE_DIMENSION
        if (!oversized) {
            if (!canDecodeImage(mime, bytes, width, height)) return null
            return payload(mime, bytes, width, height, downscaled = false)
        }

        val bitmap = decodeBitmap(bytes, sampleSize(width, height, MAX_IMAGE_DIMENSION)) ?: return null
        val scale = minOf(
            1f,
            MAX_IMAGE_DIMENSION.toFloat() / maxOf(bitmap.width, bitmap.height).coerceAtLeast(1),
        )
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            bitmap
        }
        // GIF frame selection and transparency are not preserved; WebP at high quality keeps text legible.
        val encoded = runCatching {
            ByteArrayOutputStream().use { output ->
                if (scaled.compress(Bitmap.CompressFormat.WEBP, 88, output)) output.toByteArray() else null
            }
        }.getOrNull() ?: return null
        if (encoded.size > MAX_IMAGE_BYTES) return null
        return payload("image/webp", encoded, scaled.width, scaled.height, downscaled = true)
    }

    /** Saved attachments may predate validation; check them before they become image parts. */
    internal fun isValidAttachment(mime: String, base64: String): Boolean {
        if (base64.isEmpty() || base64.length > (MAX_IMAGE_BYTES + 2) / 3 * 4) return false
        val bytes = try {
            Base64.getDecoder().decode(base64)
        } catch (_: IllegalArgumentException) {
            return false
        }
        if (bytes.size > MAX_IMAGE_BYTES) return false
        val (width, height) = imageBounds(mime, bytes) ?: return false
        return canDecodeImage(mime, bytes, width, height)
    }

    private fun imageBounds(mime: String, bytes: ByteArray): Pair<Int, Int>? {
        if (sniffMime(bytes) != mime) return null
        if (mime == "image/png") return pngBounds(bytes)
        return runCatching {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (options.outWidth > 0 && options.outHeight > 0) options.outWidth to options.outHeight else null
        }.getOrNull()
    }

    private fun canDecodeImage(mime: String, bytes: ByteArray, width: Int, height: Int): Boolean {
        // Local JVM tests can still exercise PNG structure and CRC without an Android decoder.
        if (Build.VERSION.SDK_INT == 0) return mime == "image/png"
        val bitmap = decodeBitmap(bytes, sampleSize(width, height, 256)) ?: return false
        bitmap.recycle()
        return true
    }

    private fun sampleSize(width: Int, height: Int, target: Int): Int =
        Integer.highestOneBit((maxOf(width, height) / target).coerceAtLeast(1))

    private fun decodeBitmap(bytes: ByteArray, sample: Int): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= 28) {
            // ImageDecoder rejects partial images unless an OnPartialImageListener accepts them.
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSampleSize(sample)
            }
        } else {
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }
    }.getOrNull()

    /** A dimensions-only decode can succeed even when IDAT is damaged or the file is truncated. */
    private fun pngBounds(bytes: ByteArray): Pair<Int, Int>? {
        val png = ByteBuffer.wrap(bytes)
        if (png.remaining() < Long.SIZE_BYTES || png.long != PNG_SIGNATURE) return null
        val crc = CRC32()
        var dimensions: Pair<Int, Int>? = null
        var hasImageData = false
        while (png.remaining() >= 12) {
            val length = png.int
            val typeOffset = png.position()
            val type = png.int
            if (length < 0 || length > png.remaining() - Int.SIZE_BYTES) return null
            val dataOffset = png.position()
            crc.reset()
            crc.update(bytes, typeOffset, Int.SIZE_BYTES + length)
            png.position(dataOffset + length)
            if (png.int != crc.value.toInt()) return null

            if (dimensions == null) {
                if (type != PNG_IHDR || length != 13) return null
                val width = png.getInt(dataOffset)
                val height = png.getInt(dataOffset + Int.SIZE_BYTES)
                if (width <= 0 || height <= 0) return null
                dimensions = width to height
            } else when (type) {
                PNG_IHDR -> return null
                PNG_IDAT -> if (length > 0) hasImageData = true
                PNG_IEND -> return if (length == 0 && hasImageData && !png.hasRemaining()) dimensions else null
            }
        }
        return null
    }

    private fun payload(
        mime: String,
        bytes: ByteArray,
        width: Int?,
        height: Int?,
        downscaled: Boolean,
    ): AgentImagePayload = AgentImagePayload(
        mime = mime,
        base64 = Base64.getEncoder().encodeToString(bytes),
        bytes = bytes.size,
        width = width,
        height = height,
        downscaled = downscaled,
    )
}

data class AgentImagePayload(
    val mime: String,
    val base64: String,
    val bytes: Int,
    val width: Int?,
    val height: Int?,
    val downscaled: Boolean,
)
