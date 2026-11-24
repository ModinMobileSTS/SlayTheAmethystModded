package io.stamethyst.ui.settings.services

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import io.stamethyst.config.RuntimePaths
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal object CardArtImageService {
    private const val WIDTH = 250
    private const val HEIGHT = 190

    /** Decode a bounded local copy, then publish an opaque, card-sized PNG in one rename. */
    fun import(context: Context, uri: Uri) {
        val target = RuntimePaths.cardArtPlaceholder(context)
        val dir = requireNotNull(target.parentFile)
        dir.mkdirs()
        val input = File.createTempFile("source", ".tmp", context.cacheDir)
        try {
            context.contentResolver.openInputStream(uri)?.use { src ->
                input.outputStream().use { dst ->
                    val buffer = ByteArray(32 * 1024)
                    var size = 0
                    while (true) {
                        val n = src.read(buffer)
                        if (n < 0) break
                        size += n
                        if (size > 16 * 1024 * 1024) throw IOException("Image exceeds 16 MiB")
                        dst.write(buffer, 0, n)
                    }
                }
            } ?: throw IOException("Cannot read image")
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(input.path, options)
            val edge = maxOf(options.outWidth, options.outHeight)
            if (options.outWidth <= 0 || options.outHeight <= 0 || edge > 32768) throw IOException("Invalid dimensions")
            options.inJustDecodeBounds = false
            options.inSampleSize = 1
            while (edge / options.inSampleSize > 1024) options.inSampleSize *= 2
            val source = BitmapFactory.decodeFile(input.path, options) ?: throw IOException("Invalid image")
            try {
                val orientation = try {
                    ExifInterface(input.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)
                } catch (_: IOException) { 1 }
                val transform = Matrix().apply {
                    setRotate(when (orientation) { 3, 4 -> 180f; 5, 6 -> 90f; 7, 8 -> -90f; else -> 0f })
                    if (orientation in listOf(2, 4, 5, 7)) postScale(-1f, 1f)
                }
                val bounds = RectF(0f, 0f, source.width.toFloat(), source.height.toFloat())
                transform.mapRect(bounds)
                val scale = maxOf(WIDTH / bounds.width(), HEIGHT / bounds.height())
                transform.postScale(scale, scale)
                transform.postTranslate(WIDTH / 2f - bounds.centerX() * scale, HEIGHT / 2f - bounds.centerY() * scale)
                val page = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
                try {
                    Canvas(page).apply {
                        drawColor(Color.BLACK)
                        drawBitmap(source, transform, Paint(Paint.FILTER_BITMAP_FLAG))
                    }
                    val temp = File.createTempFile("portrait", ".png", dir)
                    try {
                        temp.outputStream().use {
                            if (!page.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("PNG encoding failed")
                        }
                        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                    } finally { temp.delete() }
                } finally { page.recycle() }
            } finally { source.recycle() }
        } finally { input.delete() }
    }
}
