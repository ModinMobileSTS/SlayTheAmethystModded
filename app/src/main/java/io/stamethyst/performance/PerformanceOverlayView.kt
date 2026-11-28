package io.stamethyst.performance

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import io.stamethyst.config.PerformanceOverlaySettings
import kotlin.math.ceil
import kotlin.math.max

/** One drawing path for the settings preview and the game; never participates in touch handling. */
internal class PerformanceOverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val normal = Typeface.create("sans-serif", Typeface.NORMAL)
    private val bold = Typeface.create("sans-serif", Typeface.BOLD)
    private var settings = PerformanceOverlaySettings()
    private var parts: List<HudPart> = performanceHudParts(settings.metrics, PerformanceOverlaySnapshot())
    private var fontPx = 0f

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        updateFontSize()
    }

    internal fun configure(value: PerformanceOverlaySettings, snapshot: PerformanceOverlaySnapshot) {
        val previousWidth = contentWidth()
        val previousFontSize = fontPx
        settings = value.normalized()
        parts = performanceHudParts(settings.metrics, snapshot)
        updateFontSize()
        if (previousFontSize != fontPx || ceil(previousWidth) != ceil(contentWidth())) requestLayout()
        invalidate()
    }

    private fun updateFontSize() {
        fontPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, settings.textSizeSp.toFloat(), resources.displayMetrics)
        paint.textSize = fontPx
        paint.fontFeatureSettings = "tnum"
    }

    private fun textWidth(text: String, label: Boolean = false): Float {
        paint.typeface = if (label) bold else normal
        return paint.measureText(text)
    }

    private val separatorWidth get() = textWidth("|") + fontPx * .72f
    private fun partWidth(part: HudPart): Float = when (part) {
        is HudPart.Graph -> fontPx * 6.35f
        is HudPart.Metric -> (if (part.label.isEmpty()) 0f else textWidth(part.label, true) + fontPx * .25f) +
            textWidth(part.value) + if (part.cores.isEmpty()) 0f else fontPx * 2.95f
    }

    private fun contentWidth(): Double = parts.sumOf { partWidth(it).toDouble() } +
        max(0, parts.size - 1) * separatorWidth + fontPx * .5f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredWidth = ceil(contentWidth()).toInt()
        setMeasuredDimension(resolveSize(desiredWidth, widthMeasureSpec),
            resolveSize(ceil(fontPx * 1.55f).toInt(), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(Color.argb(settings.backgroundOpacity * 255 / 100, 0, 0, 0))
        val baseline = height / 2f - (paint.fontMetrics.ascent + paint.fontMetrics.descent) / 2f
        var x = fontPx * .25f
        parts.forEachIndexed { index, part ->
            if (index > 0) {
                x += fontPx * .36f
                drawText(canvas, "|", x, baseline, 0xffa4a6a2.toInt())
                x += textWidth("|") + fontPx * .36f
            }
            when (part) {
                is HudPart.Metric -> {
                    if (part.label.isNotEmpty()) {
                        drawText(canvas, part.label, x, baseline, toneColor(part.tone), true)
                        x += textWidth(part.label, true) + fontPx * .25f
                    }
                    drawText(canvas, part.value, x, baseline, 0xffc5c5c5.toInt())
                    x += textWidth(part.value)
                    if (part.cores.isNotEmpty()) {
                        x += fontPx * .25f
                        val barWidth = fontPx * 2.7f / part.cores.size
                        part.cores.forEachIndexed { i, value ->
                            paint.color = saturated(toneColor(HudTone.CPU))
                            val fraction = value?.takeIf { it.isFinite() }?.coerceIn(0f, 100f)?.div(100f)
                            if (fraction != null) canvas.drawRect(x + i * barWidth, height / 2f + fontPx * .475f - fontPx * .95f * fraction,
                                x + (i + 1) * barWidth - 1f, height / 2f + fontPx * .475f, paint)
                        }
                        x += fontPx * 2.7f
                    }
                }
                is HudPart.Graph -> {
                    drawGraph(canvas, x, part.samples)
                    x += partWidth(part)
                }
            }
        }
    }

    private fun drawText(canvas: Canvas, text: String, x: Float, baseline: Float, color: Int, label: Boolean = false) {
        paint.typeface = if (label) bold else normal
        paint.color = saturated(color)
        canvas.drawText(text, x, baseline, paint)
    }

    private fun drawGraph(canvas: Canvas, x: Float, samples: List<Float?>) {
        val w = fontPx * 5.5f
        val h = fontPx * 1.05f
        val top = (height - h) / 2f
        val valid = samples.mapNotNull { it?.takeIf { value -> value.isFinite() && value >= 0 } }
        val ceiling = max(100f, valid.maxOrNull() ?: 100f)
        paint.strokeWidth = max(1f, fontPx * .055f)
        paint.color = 0xff4b4b4b.toInt()
        canvas.drawLine(x, top, x + w, top, paint)
        canvas.drawLine(x, top + h, x + w, top + h, paint)
        var previous: Pair<Float, Float>? = null
        samples.forEachIndexed { i, sample ->
            if (sample == null || !sample.isFinite() || sample < 0) { previous = null; return@forEachIndexed }
            val px = x + w * i / max(1, samples.size - 1)
            val py = top + h * (1f - (sample / ceiling).coerceIn(0f, 1f))
            paint.color = saturated(0xff00ff00.toInt())
            previous?.let { (oldX, oldY) -> canvas.drawLine(oldX, oldY, px, py, paint) }
            if (sample < ceiling * .5f) {
                paint.color = saturated(0xffff405a.toInt())
                canvas.drawLine(px, top, px, py, paint)
            }
            previous = px to py
        }
        val originalSize = paint.textSize
        paint.textSize = fontPx * .43f
        drawText(canvas, ceiling.toInt().toString(), x + w + fontPx * .12f, top + paint.textSize, 0xff00ff00.toInt())
        drawText(canvas, if (valid.isEmpty()) "--" else "0", x + w + fontPx * .12f, top + h, 0xff00ff00.toInt())
        paint.textSize = originalSize
    }

    private fun toneColor(tone: HudTone): Int = when (tone) {
        HudTone.FPS -> 0xffbfc4bf.toInt()
        HudTone.CPU -> 0xffd4d342.toInt()
        HudTone.GPU -> 0xff00e52a.toInt()
        HudTone.RAM -> 0xffbb62e7.toInt()
        HudTone.JVM -> 0xff71c8ef.toInt()
        HudTone.GC -> 0xffe7a354.toInt()
    }

    private fun saturated(color: Int): Int {
        val r = Color.red(color); val g = Color.green(color); val b = Color.blue(color)
        val gray = .213f * r + .715f * g + .072f * b
        val factor = settings.saturation / 100f
        return Color.rgb((gray + (r - gray) * factor).toInt(), (gray + (g - gray) * factor).toInt(),
            (gray + (b - gray) * factor).toInt())
    }
}
