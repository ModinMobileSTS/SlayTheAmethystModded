package io.stamethyst.backend.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

internal const val VALID_AGENT_PNG_BASE64 =
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="

internal fun pngWithBadIdatCrc(): ByteArray = Base64.getDecoder().decode(VALID_AGENT_PNG_BASE64).apply {
    // Flip a checksum byte; leave the dimensions and image data untouched.
    this[54] = (this[54].toInt() xor 1).toByte()
}

class AgentImagesTest {
    private val png = Base64.getDecoder().decode(VALID_AGENT_PNG_BASE64)

    @Test
    fun sniffsSupportedImageFormats() {
        assertEquals("image/png", AgentImages.sniffMime(png))
        assertEquals("image/jpeg", AgentImages.sniffMime(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals("image/gif", AgentImages.sniffMime("GIF89a".toByteArray(Charsets.US_ASCII)))
        assertEquals(
            "image/webp",
            AgentImages.sniffMime("RIFF".toByteArray(Charsets.US_ASCII) + ByteArray(4) + "WEBP".toByteArray(Charsets.US_ASCII)),
        )
    }

    @Test
    fun fallsBackToTheFileExtension() {
        assertEquals("image/png", AgentImages.detectMime("screenshot.PNG", byteArrayOf(1, 2, 3)))
        assertEquals("image/jpeg", AgentImages.detectMime("photo.jpeg", ByteArray(0)))
        assertNull(AgentImages.detectMime("notes.txt", "hello".toByteArray()))
        assertNull(AgentImages.detectMime("icon.svg", "<svg/>".toByteArray()))
    }

    @Test
    fun smallImagesPassThroughUntouched() {
        val payload = AgentImages.prepare("shot.png", png)

        assertNotNull(payload)
        assertEquals("image/png", payload!!.mime)
        assertEquals(png.size, payload.bytes)
        assertEquals(Base64.getEncoder().encodeToString(png), payload.base64)
        assertTrue(!payload.downscaled)
    }

    @Test
    fun nonImagesAreRejected() {
        assertNull(AgentImages.prepare("notes.txt", "hello".toByteArray()))
    }

    @Test
    fun rejectsPngWithAnInvalidDataChecksum() {
        assertNull(AgentImages.prepare("relic.png", pngWithBadIdatCrc()))
    }

    @Test
    fun rejectsTruncatedPngAndNonImageWithImageExtension() {
        assertNull(AgentImages.prepare("relic.png", png.copyOf(png.size - 12))) // Missing IEND.
        assertNull(AgentImages.prepare("relic.png", "not a PNG".toByteArray()))
    }

    @Test
    fun rejectsMalformedBase64AndMislabeledSavedImages() {
        assertEquals(false, AgentImages.isValidAttachment("image/png", "%%%"))
        assertEquals(false, AgentImages.isValidAttachment("image/jpeg", VALID_AGENT_PNG_BASE64))
    }
}
