package io.stamethyst.backend.render

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.util.DisplayMetrics

internal data class FullscreenCanvasSize(
    val width: Int,
    val height: Int
)

/**
 * Resolves the fixed game canvas from the physical display rather than the current freeform
 * window. Window orientation during boot is not necessarily the game's orientation.
 */
internal object FullscreenCanvasResolution {
    @Suppress("DEPRECATION")
    fun resolve(context: Context, portrait: Boolean = false): FullscreenCanvasSize {
        val display = context.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)
        // The first root can be landscape (manifest) or extend under the camera during boot.
        // Resolve the safe portrait canvas from the panel itself, before either window settles.
        if (portrait && context is android.app.Activity && Build.VERSION.SDK_INT >= 30) {
            val panel = context.windowManager.maximumWindowMetrics
            val cutout = panel.windowInsets.displayCutout
            return safePortraitPanel(panel.bounds.width(), panel.bounds.height(),
                (cutout?.safeInsetLeft ?: 0) + (cutout?.safeInsetRight ?: 0),
                (cutout?.safeInsetTop ?: 0) + (cutout?.safeInsetBottom ?: 0))
        }
        val metrics = DisplayMetrics()
        display?.getRealMetrics(metrics)
        val width = metrics.widthPixels.takeIf { it > 0 }
            ?: context.resources.displayMetrics.widthPixels
        val height = metrics.heightPixels.takeIf { it > 0 }
            ?: context.resources.displayMetrics.heightPixels
        if (!portrait) return normalizeLandscape(width, height)
        val cutout = if (Build.VERSION.SDK_INT >= 29) display?.cutout else if (Build.VERSION.SDK_INT >= 28)
            (context as? android.app.Activity)?.window?.decorView?.rootWindowInsets?.displayCutout else null
        return if (Build.VERSION.SDK_INT >= 28) safePortraitPanel(width, height,
            (cutout?.safeInsetLeft ?: 0) + (cutout?.safeInsetRight ?: 0),
            (cutout?.safeInsetTop ?: 0) + (cutout?.safeInsetBottom ?: 0)) else portraitPanel(width, height)
    }

    fun portraitPanel(width: Int, height: Int): FullscreenCanvasSize {
        return safePortraitPanel(width, height, 0, 0)
    }

    fun safePortraitPanel(width: Int, height: Int, horizontalInset: Int, verticalInset: Int): FullscreenCanvasSize {
        val w = (width - horizontalInset).coerceAtLeast(1)
        val h = (height - verticalInset).coerceAtLeast(1)
        val short = if (width > height) h else w
        val long = (if (width > height) w else h).coerceAtLeast(2)
        return FullscreenCanvasSize(if (short >= long) (long * 9L / 16).toInt() else short, long)
    }

    @JvmStatic
    fun normalizeLandscape(width: Int, height: Int): FullscreenCanvasSize {
        val safeWidth = width.coerceAtLeast(1)
        val safeHeight = height.coerceAtLeast(1)
        return FullscreenCanvasSize(
            width = maxOf(safeWidth, safeHeight),
            height = minOf(safeWidth, safeHeight)
        )
    }
}
