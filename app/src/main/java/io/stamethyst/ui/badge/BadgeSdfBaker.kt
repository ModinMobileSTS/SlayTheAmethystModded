package io.stamethyst.ui.badge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal class RgbaTextureData(
    val width: Int,
    val height: Int,
    val pixels: ByteArray,
) {
    fun toDirectByteBuffer(): ByteBuffer =
        ByteBuffer.allocateDirect(pixels.size).apply {
            put(pixels)
            position(0)
        }
}

/**
 * Exact linear-time 2D Euclidean Distance Transform (Felzenszwalb-Huttenlocher) and
 * offscreen lettering for the tier plate and reverse inscription.
 */
internal object BadgeSdfBaker {

    private const val INF = 1e12f
    private val romanPlateCache = ConcurrentHashMap<String, RgbaTextureData>()

    internal fun edt1d(
        f: FloatArray,
        d: FloatArray,
        v: IntArray,
        z: FloatArray,
        n: Int,
    ) {
        var k = 0
        v[0] = 0
        z[0] = -1e20f
        z[1] = 1e20f
        for (q in 1 until n) {
            var s = ((f[q] + q * q) - (f[v[k]] + v[k] * v[k])) / (2 * q - 2 * v[k])
            while (s <= z[k]) {
                k--
                s = ((f[q] + q * q) - (f[v[k]] + v[k] * v[k])) / (2 * q - 2 * v[k])
            }
            k++
            v[k] = q
            z[k] = s
            z[k + 1] = 1e20f
        }
        k = 0
        for (q in 0 until n) {
            while (z[k + 1] < q) k++
            val dx = q - v[k]
            d[q] = dx * dx + f[v[k]]
        }
    }

    internal fun computeEdt2D(grid: FloatArray, width: Int, height: Int) {
        val size = max(width, height)
        val f = FloatArray(size)
        val d = FloatArray(size)
        val v = IntArray(size)
        val z = FloatArray(size + 1)
        for (x in 0 until width) {
            for (y in 0 until height) f[y] = grid[y * width + x]
            edt1d(f, d, v, z, height)
            for (y in 0 until height) grid[y * width + x] = d[y]
        }
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) f[x] = grid[row + x]
            edt1d(f, d, v, z, width)
            for (x in 0 until width) grid[row + x] = sqrt(max(0f, d[x]))
        }
    }

    internal fun buildSignedDistanceField(
        insideMask: BooleanArray,
        width: Int,
        height: Int,
    ): FloatArray {
        val count = width * height
        val outD = FloatArray(count)
        val inD = FloatArray(count)
        for (i in 0 until count) {
            if (insideMask[i]) {
                outD[i] = 0f
                inD[i] = INF
            } else {
                outD[i] = INF
                inD[i] = 0f
            }
        }
        computeEdt2D(outD, width, height)
        computeEdt2D(inD, width, height)
        val sdf = FloatArray(count)
        for (i in 0 until count) {
            sdf[i] = inD[i] - outD[i]
        }
        return sdf
    }

    fun getOrBakeRomanPlateSdf(romanNumeral: String): RgbaTextureData {
        return romanPlateCache.getOrPut(romanNumeral) {
            bakeRomanPlateSdf(romanNumeral)
        }
    }

    private fun bakeRomanPlateSdf(romanNumeral: String): RgbaTextureData {
        val width = 512
        val height = 256
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.TRANSPARENT)

        val fontSize = when {
            romanNumeral.length >= 3 -> 132f
            romanNumeral.length == 2 -> 148f
            else -> 162f
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textSize = fontSize
            textAlign = Paint.Align.CENTER
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = 2.0f
            strokeJoin = Paint.Join.ROUND
        }

        val fm = paint.fontMetrics
        val baselineOffset = -(fm.ascent + fm.descent) * 0.5f

        canvas.save()
        canvas.translate(width * 0.5f, height * 0.5f + 4f)
        // Subtle horizontal compensation for ~2.25:1 curved-trapezoid plate vs 2:1 texture
        canvas.scale(0.88f, 1.0f)
        canvas.drawText(romanNumeral, 0f, baselineOffset, paint)
        canvas.restore()

        val argb = IntArray(width * height)
        bitmap.getPixels(argb, 0, width, 0, 0, width, height)
        bitmap.recycle()

        val inside = BooleanArray(width * height) { i -> ((argb[i] ushr 24) and 0xFF) >= 128 }
        val sdf = buildSignedDistanceField(inside, width, height)

        val out = ByteArray(width * height * 4)
        fun sAt(x: Int, y: Int): Float =
            sdf[y.coerceIn(0, height - 1) * width + x.coerceIn(0, width - 1)]

        for (y in 0 until height) {
            for (x in 0 until width) {
                val sd = sdf[y * width + x]
                val gx = sAt(x - 1, y) - sAt(x + 1, y)
                val gy = sAt(x, y - 1) - sAt(x, y + 1)
                val gl = hypot(gx.toDouble(), gy.toDouble()).toFloat().let { if (it > 0f) it else 1f }
                val o = (y * width + x) * 4
                out[o] = (((gx / gl) * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255).toByte()
                out[o + 1] = (((gy / gl) * 0.5f + 0.5f) * 255f).roundToInt().coerceIn(0, 255).toByte()
                out[o + 2] = ((0.5f + sd / 14.0f).coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                out[o + 3] = 255.toByte()
            }
        }
        return RgbaTextureData(width, height, out)
    }

    fun drawBackInscription(acquiredDate: String): Bitmap {
        val size = 512
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textAlign = Paint.Align.CENTER
        }
        fun line(text: String, centreY: Float) {
            val width = paint.measureText(text)
            if (width > 300f) paint.textSize *= 300f / width
            val baseline = centreY - (paint.ascent() + paint.descent()) * .5f
            canvas.drawText(text, size * .5f, baseline, paint)
        }
        val dated = acquiredDate.isNotBlank()
        if (dated) {
            paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            paint.textSize = 46f
            line(acquiredDate, 235f)
        }
        paint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        paint.textSize = 27f
        line("slaytheamethyst", if (dated) 287f else size * .5f)
        return bitmap
    }
}
