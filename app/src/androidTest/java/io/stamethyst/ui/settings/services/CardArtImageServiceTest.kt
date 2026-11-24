package io.stamethyst.ui.settings.services

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import io.stamethyst.config.RuntimePaths
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class CardArtImageServiceTest {
    @Test fun importCenterCropsAndKeepsLastGoodImageWhenReplacementFails() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = Files.createTempDirectory(base.cacheDir.toPath(), "card-art-test").toFile()
        val context: Context = object : ContextWrapper(base) {
            override fun getFilesDir(): File = dir
        }
        try {
            val input = File(dir, "photo.png")
            val photo = Bitmap.createBitmap(500, 190, Bitmap.Config.ARGB_8888)
            photo.eraseColor(Color.RED)
            val canvas = android.graphics.Canvas(photo)
            canvas.drawRect(125f, 0f, 375f, 190f, android.graphics.Paint().apply { color = Color.BLUE })
            input.outputStream().use { assertTrue(photo.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            photo.recycle()
            CardArtImageService.import(context, Uri.fromFile(input))
            val result = RuntimePaths.cardArtPlaceholder(context)
            val page = BitmapFactory.decodeFile(result.path)
            try {
                assertEquals(250, page.width)
                assertEquals(190, page.height)
                assertEquals(Color.BLUE, page.getPixel(1, 95))
                assertEquals(Color.BLUE, page.getPixel(248, 95))
            } finally { page.recycle() }
            val original = result.readBytes()
            input.writeText("not an image")
            try {
                CardArtImageService.import(context, Uri.fromFile(input))
                fail("Invalid replacement accepted")
            } catch (_: IOException) { }
            assertArrayEquals(original, result.readBytes())
        } finally { dir.deleteRecursively() }
    }
}
