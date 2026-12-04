package io.stamethyst.ui.badge

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Front die of the Stargate medal. Dimensions are in coin radii; the shared disc is at z=.045. */
internal class StarGateSculpture(
    private val triangle: (FloatArray, FloatArray, FloatArray, Float) -> Unit,
) {
    private companion object {
        const val GOLD = 5f
        const val NIGHT_SKY = 7f
        const val ICE = 8f
        const val UNLIT = 9f
        const val WHITE_GOLD = 10f
    }

    private fun point(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)

    private fun quad(a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray, material: Float = GOLD) {
        triangle(a, b, c, material)
        triangle(a, c, d, material)
    }

    // Each profile rises vertically from a jamb, then sweeps continuously to the pointed crown.
    private data class Moulding(val halfWidth: Float, val apex: Float, val z: Float) {
        fun halfArch(side: Int): List<FloatArray> = buildList {
            add(floatArrayOf(side * halfWidth, -0.365f, z))
            for (i in 0..32) {
                val t = i / 32f
                add(floatArrayOf(
                    side * halfWidth * (1f - t * t),
                    0.10f + (apex - 0.10f) * t * (1.30f - 0.30f * t),
                    z,
                ))
            }
        }
    }

    fun build(tier: BadgeTier?, halos: MutableList<BadgeHalo>) {
        // Two polished ridges separated by a narrow recessed fillet, like a cut metal watch case.
        val mouldings = listOf(
            Moulding(.393f, .801f, .060f), Moulding(.379f, .778f, .112f),
            Moulding(.366f, .755f, .142f), Moulding(.345f, .721f, .109f),
            Moulding(.337f, .707f, .100f), Moulding(.320f, .683f, .132f),
            Moulding(.304f, .659f, .121f), Moulding(.279f, .620f, .062f),
        )
        for (side in listOf(-1, 1)) {
            val profiles = mouldings.map { it.halfArch(side) }
            for ((outer, inner) in profiles.zipWithNext()) {
                for (i in 1 until outer.size) quad(outer[i - 1], outer[i], inner[i], inner[i - 1])
            }
            // Fill each horizontal slice of the door to the centre seam. The uppermost is a triangle.
            val opening = profiles.last()
            for (i in 1 until opening.size) {
                val low = opening[i - 1]
                val high = opening[i]
                val mid = point(0f, low[1], low[2])
                triangle(low, high, mid, NIGHT_SKY)
                if (i < opening.lastIndex) triangle(high, point(0f, high[1], high[2]), mid, NIGHT_SKY)
            }
            // Impost and plinth collars break the long highlight down each jamb.
            val columnX = side * .336f
            ledge(columnX, .077f, .073f, .075f, .027f, .155f)
            ledge(columnX, -.316f, .074f, .090f, .041f, .149f)
        }

        staircase()
        star(0f, .253f, .213f, .282f, .072f, .079f, .216f)
        jewel(0f, .253f, .038f, .051f, .213f, if (tier == null) UNLIT else ICE)
        if (tier != null) halos += BadgeHalo(0f, .253f, .247f, .38f, .43f, .85f)
        // The finial pierces the sapphire ring; four bezel-set stones track the same tiers as the plate.
        jewel(0f, .779f, .038f, .085f, .149f, GOLD)
        for ((i, angle) in listOf(-48, -25, 25, 48).withIndex()) {
            val rad = Math.toRadians(angle.toDouble())
            val x = .829f * sin(rad).toFloat()
            val y = .829f * cos(rad).toFloat()
            jewel(x, y, .030f, .043f, .066f, GOLD)
            val lit = tier != null && i <= tier.index
            jewel(x, y, .020f, .032f, .089f, if (lit) ICE else UNLIT)
            if (lit) halos += BadgeHalo(x, y, .108f, .101f, .106f, .84f)
        }
    }

    private fun staircase() {
        // Sweep one continuous flight towards the viewer. Each tread has a polished nosing,
        // a shadowed riser and two bevelled cheeks; adjacent steps share their silhouette.
        val pitch = .118f
        for (step in 0..3) {
            val y = -.110f - step * pitch
            val level = .100f + step * .014f
            fun course(t: Float, z: Float): List<FloatArray> {
                val w = .076f + .075f * (step + t)
                val row = y - t * pitch
                return listOf(point(-w, row, .046f), point(-w + .011f, row, z),
                    point(w - .011f, row, z), point(w, row, .046f))
            }
            val courses = listOf(
                course(0f, level), course(.65f, level + .015f), course(.70f, level + .020f),
                course(.78f, level + .018f), course(.83f, level + .006f), course(1f, .053f),
            )
            for ((far, near) in courses.zipWithNext()) {
                for (i in 0 until far.lastIndex) quad(far[i], far[i + 1], near[i + 1], near[i])
            }
            // Close the back of the next step above the preceding riser.
            val back = courses.first()
            quad(back[0], back[1], back[2], back[3])
        }
    }

    private fun ledge(cx: Float, y: Float, topWidth: Float, lipWidth: Float, depth: Float, z: Float) {
        // Raised trapezoid with four chamfers. Its inset top keeps the side faces visible from the front.
        fun outline(top: Float, lip: Float, back: Float, front: Float, level: Float) = listOf(
            point(cx - top, back, level), point(cx + top, back, level),
            point(cx + lip, front, level), point(cx - lip, front, level),
        )
        val foot = outline(topWidth, lipWidth, y, y - depth, .061f)
        val top = outline(topWidth * .96f, lipWidth * .94f, y - depth * .07f, y - depth * .70f, z)
        quad(top[0], top[1], top[2], top[3])
        for (i in top.indices) {
            val next = (i + 1) % top.size
            quad(top[i], foot[i], foot[next], top[next])
        }
    }

    private fun star(x: Float, y: Float, width: Float, height: Float, waist: Float, base: Float, peak: Float) {
        val centre = point(x, y, peak)
        val points = (0 until 16).map { i ->
            val angle = i * PI / 8
            val span = when {
                i % 2 == 1 -> waist
                i % 4 == 2 -> width * .54f
                i % 8 == 0 -> width
                else -> height
            }
            point(x + cos(angle).toFloat() * span, y + sin(angle).toFloat() * span,
                if (i % 2 == 0) base else base + .030f)
        }
        for (i in points.indices) triangle(points[i], points[(i + 1) % points.size], centre, WHITE_GOLD)
    }

    private fun jewel(x: Float, y: Float, width: Float, height: Float, z: Float, material: Float) {
        val crown = point(x, y, z + width * .85f)
        val corners = listOf(point(x - width, y, z), point(x, y + height, z),
            point(x + width, y, z), point(x, y - height, z))
        for (i in corners.indices) triangle(corners[i], corners[(i + 1) % corners.size], crown, material)
    }
}
