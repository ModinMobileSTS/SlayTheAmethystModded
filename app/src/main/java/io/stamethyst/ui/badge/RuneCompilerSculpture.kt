package io.stamethyst.ui.badge

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** An open grimoire with silver-edged leaves, a split pen nib, and four seals for the earned tiers. */
internal class RuneCompilerSculpture(private val triangle: BadgeFacet) {
    private companion object {
        const val SILVER = 5f
        const val INK = 19f
        const val PAGE = 20f
        const val COVER = 21f
    }

    private fun p(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)
    private fun quad(a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, material: Float) {
        triangle(a, b, c, material)
        triangle(a, c, d, material)
    }

    private fun stroke(a: FloatArray, b: FloatArray, width: Float, material: Float) {
        val length = hypot(b[0] - a[0], b[1] - a[1])
        val x = (b[1] - a[1]) * width / length
        val y = (a[0] - b[0]) * width / length
        quad(p(a[0]+x, a[1]+y, a[2]), p(b[0]+x, b[1]+y, b[2]),
            p(b[0]-x, b[1]-y, b[2]), p(a[0]-x, a[1]-y, a[2]), material)
    }

    fun build(tier: BadgeTier?, halos: MutableList<BadgeHalo>) {
        val ink = if (tier == null) SILVER else INK
        for (side in listOf(-1f, 1f)) {
            // The page bows above the binding. Its top and lower edge follow the same rolled profile.
            fun page(u: Float, v: Float, zOffset: Float = 0f): FloatArray {
                val bow = u * (1f - u)
                return p(side * u * .54f, -.558f + u * .13f + bow * .19f + v * .70f,
                    .098f + bow * .22f + zOffset)
            }
            for (i in 0 until 12) {
                val u = i / 12f
                val v = (i + 1) / 12f
                val a = page(u, 0f)
                val b = page(v, 0f)
                quad(a, b, page(v, 1f), page(u, 1f), PAGE)
                fun hem(t: Float, down: Float, depth: Float) = page(t, 0f, depth).apply { this[1] -= down }
                quad(a, b, hem(v, .027f, -.012f), hem(u, .027f, -.012f), SILVER)
                quad(hem(u, .027f, -.012f), hem(v, .027f, -.012f),
                    hem(v, .065f, -.045f), hem(u, .065f, -.045f), COVER)
            }
            stroke(page(1f, 0f), page(1f, 1f), .012f, SILVER)
            // A pair of inlaid angle brackets remains legible even at wall-tile size.
            val top = page(.29f, .72f, .009f)
            val elbow = page(.61f, .51f, .011f)
            val bottom = page(.29f, .32f, .009f)
            stroke(top, elbow, .021f, ink)
            stroke(elbow, bottom, .021f, ink)
            for (v in listOf(.14f, .20f, .84f, .90f)) {
                stroke(page(.16f, v, .006f), page(.53f, v, .006f), .005f, SILVER)
                stroke(page(.53f, v, .006f), page(.88f, v, .006f), .005f, SILVER)
            }
        }
        // A fountain pen rotated across the book; the two tines meet just above the gutter.
        fun nib(x: Float, y: Float, z: Float) = p(.014f + .85f*x + .52f*y, -.14f - .52f*x + .85f*y, z)
        val tip = nib(0f, 0f, .173f)
        for (s in listOf(-1f, 1f)) {
            val slit = nib(s * .008f, .32f, .249f)
            val eye = nib(s * .037f, .36f, .246f)
            val crown = nib(0f, .405f, .250f)
            val shoulder = nib(s * .159f, .40f, .172f)
            val neck = nib(s * .084f, .53f, .170f)
            triangle(tip, slit, shoulder, SILVER)
            triangle(slit, eye, shoulder, SILVER)
            triangle(eye, crown, shoulder, SILVER)
            quad(crown, shoulder, neck, nib(0f, .53f, .211f), SILVER)
            quad(neck, nib(0f, .53f, .211f), nib(0f, .82f, .202f), nib(s*.065f, .82f, .156f), COVER)
            triangle(nib(s*.065f, .82f, .156f), nib(0f, .82f, .202f), nib(0f, .94f, .145f), SILVER)
            for (y in listOf(.54f, .60f, .79f)) {
                stroke(nib(0f, y, .214f), nib(s * .082f, y, .177f), .010f, SILVER)
            }
            triangle(tip, slit, nib(0f, .36f, .230f), ink)
            triangle(slit, eye, nib(0f, .36f, .230f), ink)
            triangle(eye, crown, nib(0f, .36f, .230f), ink)
        }
        if (tier != null) halos += BadgeHalo(.07f, -.01f, .252f, .28f, .33f, .54f)
        for ((i, angle) in listOf(-55, -31, 31, 55).withIndex()) {
            val radians = Math.toRadians(angle.toDouble())
            val x = .829f * sin(radians).toFloat()
            val y = -.829f * cos(radians).toFloat()
            val lit = tier != null && i <= tier.index
            fun seal(w: Float, z: Float, material: Float) {
                val corners = listOf(p(x-w, y, z), p(x, y+w*1.38f, z), p(x+w, y, z), p(x, y-w*1.38f, z))
                for (j in corners.indices) triangle(corners[j], corners[(j+1)%4], p(x, y, z+w*.7f), material)
            }
            seal(.048f, .069f, SILVER)
            seal(.034f, .086f, if (lit) INK else COVER)
            if (lit) halos += BadgeHalo(x, y, .114f, .12f, .13f, .73f)
        }
    }
}
