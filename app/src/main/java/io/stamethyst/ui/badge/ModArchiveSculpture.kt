package io.stamethyst.ui.badge

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** An open, chamfered jewel casket and a loose amethyst suspended above its velvet tray. */
internal class ModArchiveSculpture(private val triangle: BadgeFacet) {
    private companion object {
        const val GOLD = 5f
        const val SILVER = 10f
        const val AMETHYST = 11f
        const val LACQUER = 12f
        const val EMPTY_SOCKET = 13f
        const val VELVET = 14f
    }

    private fun point(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)

    /** Join two matching polygon contours; each bevel gets its own normal and reflection. */
    private fun band(a: List<FloatArray>, b: List<FloatArray>, material: Float, panels: IntRange = a.indices) {
        for (i in panels) {
            val next = (i + 1) % a.size
            triangle(a[i], a[next], b[next], material)
            triangle(a[i], b[next], b[i], material)
        }
    }

    private fun cap(rim: List<FloatArray>, centre: FloatArray, material: Float) {
        for (i in rim.indices) triangle(rim[i], rim[(i + 1) % rim.size], centre, material)
    }

    // Clipped corners leave a wide uninterrupted front panel to receive the four collets.
    private fun octagon(width: Float, halfHeight: Float, y: Float, z: Float, tilt: Float = 0f): List<FloatArray> {
        fun p(u: Float, v: Float) = point(width * u, y + halfHeight * v, z - tilt * v)
        return listOf(p(-.74f, 1f), p(.74f, 1f), p(1f, .38f), p(1f, -.38f),
            p(.74f, -1f), p(-.74f, -1f), p(-1f, -.38f), p(-1f, .38f))
    }

    fun build(tier: BadgeTier?, halos: MutableList<BadgeHalo>) {
        // Open lid, hinged behind the lip. A narrow second bezel frames the lining.
        val back = octagon(.419f, .114f, .040f, .057f)
        val lidEdge = octagon(.411f, .106f, .040f, .091f)
        val lining = octagon(.383f, .083f, .040f, .083f)
        band(back, lidEdge, GOLD)
        band(lidEdge, lining, SILVER)
        cap(lining, point(0f, .040f, .075f), LACQUER)
        for (x in listOf(-.277f, .277f)) {
            val hinge = octagon(.052f, .021f, .001f, .118f).onEach { it[0] += x }
            cap(hinge, point(x, .005f, .136f), GOLD)
        }

        // The back half of the box is behind the lip; only the front and side panels are visible.
        val foot = octagon(.374f, .074f, -.492f, .080f, .026f)
        val footLip = octagon(.410f, .077f, -.460f, .112f, .034f)
        val inset = octagon(.400f, .068f, -.432f, .100f, .033f)
        val shoulder = octagon(.493f, .110f, -.192f, .111f, .043f)
        val lip = octagon(.529f, .128f, -.125f, .123f, .047f)
        val mouth = octagon(.521f, .134f, -.096f, .137f, .050f)
        val inner = octagon(.466f, .098f, -.096f, .127f, .045f)
        val tray = octagon(.413f, .062f, -.103f, .097f, .023f)
        // The contours descend on screen, so the far panels would overlay the hollow mouth
        // if drawn as solid rings. Only form the five viewer-facing panels of these courses.
        val frontPanels = 2..6
        band(foot, footLip, GOLD, frontPanels)
        band(footLip, inset, GOLD, frontPanels)
        band(inset, shoulder, LACQUER, frontPanels)
        band(shoulder, lip, GOLD, frontPanels)
        band(lip, mouth, SILVER, frontPanels)
        band(mouth, inner, GOLD)
        band(inner, tray, VELVET)
        cap(tray, point(0f, -.103f, .088f), VELVET)

        // Gold bindings follow the taper from the bottom moulding to the rim.
        for (side in listOf(-1f, 1f)) {
            val x0 = side * .289f
            val x1 = side * .359f
            val root = point(x0, -.499f, .154f)
            val tip = point(x1, -.301f, .174f)
            val left = point(x1 - .019f, -.303f, .157f)
            val right = point(x1 + .019f, -.303f, .157f)
            triangle(root, left, tip, GOLD)
            triangle(root, tip, right, GOLD)
        }
        for (i in 0..3) {
            val x = (i - 1.5f) * .133f
            val bezel = diamond(x, -.395f, .057f, .069f, .160f)
            val seat = diamond(x, -.395f, .042f, .052f, .180f)
            band(bezel, seat, GOLD)
            val lit = tier != null && i <= tier.index
            cap(seat, point(x, -.391f, .208f), if (lit) AMETHYST else EMPTY_SOCKET)
            if (lit) halos += BadgeHalo(x, -.391f, .209f, .095f, .113f, .78f)
        }
        suspendedCrystal()
        if (tier != null) halos += BadgeHalo(-.012f, .419f, .253f, .42f, .55f, .76f)
    }

    private fun diamond(x: Float, y: Float, w: Float, h: Float, z: Float) = listOf(
        point(x, y + h, z), point(x + w, y, z), point(x, y - h, z), point(x - w, y, z),
    )

    private fun suspendedCrystal() {
        // A step-cut lozenge, with alternating kite and triangular facets round a raised table.
        // Its lower tip clears the tray and its crown projects furthest from the die.
        val outline = listOf(
            point(-.040f, .734f, .103f), point(.174f, .524f, .129f),
            point(.194f, .344f, .131f), point(.032f, .104f, .123f),
            point(-.163f, .289f, .114f), point(-.199f, .463f, .125f),
        )
        val table = listOf(
            point(-.023f, .603f, .213f), point(.090f, .493f, .233f),
            point(.100f, .380f, .233f), point(.020f, .238f, .215f),
            point(-.077f, .335f, .200f), point(-.107f, .451f, .196f),
        )
        val setting = outline.map { point(it[0] * 1.075f, .417f + (it[1] - .417f) * 1.056f, it[2] - .025f) }
        val mount = setting.map { point(it[0] * 1.01f, .417f + (it[1] - .417f) * 1.007f, .044f) }
        band(mount, setting, GOLD)
        band(setting, outline, GOLD)
        band(outline, table, AMETHYST)
        cap(table, point(.004f, .423f, .252f), AMETHYST)

        // Small glints in the field frame the crystal without competing with the tier stones.
        for ((x, y, r) in listOf(Triple(-.315f, .432f, .033f), Triple(.293f, .574f, .047f))) {
            val rays = (0 until 8).map { i ->
                val angle = i * PI / 4
                val radius = if (i % 2 == 0) r else r * .24f
                point(x + cos(angle).toFloat() * radius, y + sin(angle).toFloat() * radius * 1.36f, .060f)
            }
            cap(rays, point(x, y, .088f), SILVER)
        }
    }
}
