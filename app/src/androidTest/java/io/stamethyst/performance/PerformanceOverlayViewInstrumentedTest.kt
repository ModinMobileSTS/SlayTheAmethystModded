package io.stamethyst.performance

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.stamethyst.config.PerformanceMetric
import io.stamethyst.config.PerformanceOverlayPreset
import io.stamethyst.config.PerformanceOverlaySettings
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PerformanceOverlayViewInstrumentedTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun everyInformationCombinationSharesOneHeightAndWideContentClipsAtTheWindow() {
        instrumentation.runOnMainSync {
            val view = PerformanceOverlayView(instrumentation.targetContext)
            for (fontSize in listOf(10, 14, 22)) {
                var expectedHeight: Int? = null
                val selections = PerformanceOverlayPreset.entries.map { it.metrics } + listOf(PerformanceMetric.entries.toSet())
                selections.forEach { metrics ->
                    view.configure(PerformanceOverlaySettings(metrics = metrics, textSizeSp = fontSize), PerformanceOverlaySnapshot(fps = 90f))
                    view.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.AT_MOST),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                    assertTrue(view.measuredWidth <= 320)
                    expectedHeight?.let { assertEquals(it, view.measuredHeight) } ?: run { expectedHeight = view.measuredHeight }
                }
            }
        }
    }

    @Test fun hudIsFlushWithWindowEdgesAndTouchStillReachesTheGameUnderneath() {
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            val host = FrameLayout(context)
            var clicks = 0
            val game = object : View(context) {
                override fun onTouchEvent(event: MotionEvent): Boolean {
                    if (event.actionMasked == MotionEvent.ACTION_UP) clicks++
                    return true
                }
            }
            host.addView(game, FrameLayout.LayoutParams(-1, -1))
            val hud = PerformanceOverlayView(context)
            hud.configure(PerformanceOverlaySettings(backgroundOpacity = 68), PerformanceOverlaySnapshot(fps = 90f))
            host.addView(hud, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.LEFT))
            host.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(180, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, 320, 180)
            assertEquals(0, hud.left)
            assertEquals(180, hud.bottom)
            assertFalse(hud.isClickable)
            assertFalse(hud.isFocusable)
            val bitmap = Bitmap.createBitmap(hud.width, hud.height, Bitmap.Config.ARGB_8888)
            hud.draw(Canvas(bitmap))
            assertEquals(68 * 255 / 100, Color.alpha(bitmap.getPixel(0, hud.height - 1)))
            val y = (hud.top + hud.bottom) / 2f
            listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEachIndexed { index, action ->
                val event = MotionEvent.obtain(1000, 1000L + index * 50, action, 10f, y, 0)
                host.dispatchTouchEvent(event)
                event.recycle()
            }
            assertEquals(1, clicks)
            bitmap.recycle()
        }
    }
}
