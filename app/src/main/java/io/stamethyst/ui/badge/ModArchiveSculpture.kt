package io.stamethyst.ui.badge

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Watertight 3D front die for the Mod Archive badge:
 * - Solid grounded octagonal jewel casket with full side/rear enclosure into the coin disc
 * - Flush-inlaid front diamond bezels and gold corner straps matching the sloped front lacquer wall
 * - Grounded open lid with solid extruded hinges
 * - Balanced step-cut amethyst lozenge seated in a grounded gold bezel + grounded silver glints
 */
internal class ModArchiveSculpture(private val sculpt: BadgeSculptBuilder) {
    private companion object {
        const val GOLD = 5f
        const val SILVER = 10f
        const val AMETHYST = 11f
        const val LACQUER = 12f
        const val EMPTY_SOCKET = 13f
        const val VELVET = 14f
        const val DISC_ROOT = BadgeMeshBuilder.DISC_ROOT_Z
    }

    private fun point(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)

    private fun cap(rim: List<FloatArray>, centre: FloatArray, material: Float, edgeAo: Float = 1f, centerAo: Float = 1f) {
        for (i in rim.indices) {
            sculpt.frontTri(rim[i], rim[(i + 1) % rim.size], centre, material, edgeAo, edgeAo, centerAo)
        }
    }

    // Clipped corners leave a wide uninterrupted front panel to receive the four collets.
    private fun octagon(width: Float, halfHeight: Float, y: Float, z: Float, tilt: Float = 0f): List<FloatArray> {
        fun p(u: Float, v: Float) = point(width * u, y + halfHeight * v, z - tilt * v)
        return listOf(
            p(-0.74f, 1f), p(0.74f, 1f), p(1f, 0.38f), p(1f, -0.38f),
            p(0.74f, -1f), p(-0.74f, -1f), p(-1f, -0.38f), p(-1f, 0.38f),
        )
    }

    fun build(tier: BadgeTier?, halos: MutableList<BadgeHalo>) {
        // 1) Grounded open lid, hinged behind the lip
        val back = octagon(0.422f, 0.116f, 0.036f, DISC_ROOT)
        val lidEdge = octagon(0.408f, 0.105f, 0.036f, 0.088f)
        val lining = octagon(0.380f, 0.082f, 0.036f, 0.082f)
        sculpt.outwardBand(back, lidEdge, 0f, 0.036f, 0.25f, GOLD, aoA = 0.58f, aoB = 1.0f)
        sculpt.outwardBand(lidEdge, lining, 0f, 0.036f, 0.60f, SILVER, aoA = 1.0f, aoB = 0.85f)
        cap(lining, point(0f, 0.036f, 0.075f), LACQUER, edgeAo = 0.85f, centerAo = 0.78f)

        // Solid 3D extruded hinges seated cleanly across the lid/mouth back seam
        for (x in listOf(-0.277f, 0.277f)) {
            val hingeBase = octagon(0.054f, 0.023f, -0.004f, 0.080f).onEach { it[0] += x }
            val hingeTop = octagon(0.048f, 0.019f, -0.004f, 0.104f).onEach { it[0] += x }
            sculpt.outwardBand(hingeBase, hingeTop, x, -0.004f, 0.25f, GOLD, aoA = 0.66f, aoB = 1.0f)
            cap(hingeTop, point(x, -0.002f, 0.113f), GOLD)
        }

        // 2) Watertight, grounded 3D jewel casket body (all outer perimeters terminate at DISC_ROOT)
        val foot = octagon(0.376f, 0.074f, -0.490f, 0.076f, 0.018f)
        val footRoot = foot.map { point(it[0] * 1.02f, it[1] - 0.005f, DISC_ROOT) }
        val footLip = octagon(0.410f, 0.077f, -0.458f, 0.092f, 0.022f)
        val inset = octagon(0.400f, 0.068f, -0.430f, 0.086f, 0.021f)
        val shoulder = octagon(0.493f, 0.110f, -0.192f, 0.095f, 0.027f)
        val lip = octagon(0.529f, 0.128f, -0.125f, 0.104f, 0.030f)
        val mouth = octagon(0.521f, 0.134f, -0.096f, 0.114f, 0.032f)
        val inner = octagon(0.466f, 0.098f, -0.096f, 0.108f, 0.028f)
        val tray = octagon(0.413f, 0.062f, -0.103f, 0.086f, 0.015f)

        val frontPanels = 2..6
        sculpt.outwardBand(footRoot, foot, 0f, -0.490f, 0.15f, GOLD, aoA = 0.56f, aoB = 0.88f, panels = frontPanels)
        sculpt.outwardBand(foot, footLip, 0f, -0.474f, 0.25f, GOLD, aoA = 0.86f, aoB = 1.0f, panels = frontPanels)
        sculpt.outwardBand(footLip, inset, 0f, -0.444f, 0.30f, GOLD, aoA = 0.96f, aoB = 0.72f, panels = frontPanels)
        sculpt.outwardBand(inset, shoulder, 0f, -0.311f, 0.22f, LACQUER, aoA = 0.76f, aoB = 0.98f, panels = frontPanels)
        sculpt.outwardBand(shoulder, lip, 0f, -0.158f, 0.22f, GOLD, aoA = 0.88f, aoB = 1.0f, panels = frontPanels)
        sculpt.outwardBand(lip, mouth, 0f, -0.110f, 0.35f, SILVER, aoA = 0.96f, aoB = 1.0f, panels = frontPanels)

        // Close rear-side vertical walls (at vertex 2 on the right, vertex 7 on the left) down to DISC_ROOT,
        // and close the rear 3 panels (7, 0, 1) of mouth down to DISC_ROOT so zero side gap ever appears.
        val courses = listOf(
            foot to GOLD,
            footLip to GOLD,
            inset to GOLD,
            shoulder to LACQUER,
            lip to GOLD,
            mouth to SILVER,
        )
        fun dropRoot(pt: FloatArray) = point(pt[0], pt[1], DISC_ROOT)
        var prevCourse = footRoot
        for ((nextCourse, wallMat) in courses) {
            // Right rear-side enclosure (vertex 2)
            sculpt.orientedQuad(
                prevCourse[2], nextCourse[2], dropRoot(nextCourse[2]), dropRoot(prevCourse[2]),
                1f, 0.45f, 0.05f, wallMat, 0.82f, 0.88f, 0.56f, 0.56f,
            )
            // Left rear-side enclosure (vertex 7)
            sculpt.orientedQuad(
                prevCourse[7], nextCourse[7], dropRoot(nextCourse[7]), dropRoot(prevCourse[7]),
                -1f, 0.45f, 0.05f, wallMat, 0.82f, 0.88f, 0.56f, 0.56f,
            )
            prevCourse = nextCourse
        }
        val mouthRoot = mouth.map { dropRoot(it) }
        for (panel in listOf(7, 0, 1)) {
            val next = (panel + 1) % mouth.size
            val mx = (mouth[panel][0] + mouth[next][0]) * 0.5f
            val my = (mouth[panel][1] + mouth[next][1]) * 0.5f - (-0.096f)
            sculpt.orientedQuad(mouthRoot[panel], mouthRoot[next], mouth[next], mouth[panel], mx, my, 0.15f, GOLD, 0.56f, 0.56f, 0.90f, 0.90f)
        }

        // Hollow velvet interior well
        for (i in mouth.indices) {
            val next = (i + 1) % mouth.size
            sculpt.frontQuad(mouth[i], mouth[next], inner[next], inner[i], GOLD, 1f, 1f, 0.86f, 0.86f)
            sculpt.frontQuad(inner[i], inner[next], tray[next], tray[i], VELVET, 0.88f, 0.88f, 0.72f, 0.72f)
        }
        cap(tray, point(0f, -0.103f, 0.078f), VELVET, edgeAo = 0.76f, centerAo = 0.68f)

        // Exact front lacquer wall Z(y) for flush-inlaid corner straps and tier bezels
        val yInsetFront = -0.430f - 0.068f // -0.498
        val zInsetFront = 0.086f + 0.021f  //  0.107
        val yShoulderFront = -0.192f - 0.110f // -0.302
        val zShoulderFront = 0.095f + 0.027f  //  0.122
        fun frontWallZ(y: Float): Float {
            val t = ((y - yInsetFront) / (yShoulderFront - yInsetFront)).coerceIn(0f, 1f)
            return zInsetFront + (zShoulderFront - zInsetFront) * t
        }

        // 3) Flush-seated solid gold bindings along the tapered front lacquer corners
        for (side in listOf(-1f, 1f)) {
            val x0 = side * 0.289f
            val x1 = side * 0.359f
            val y0 = -0.494f
            val y1 = -0.305f
            val z0Base = frontWallZ(y0) - 0.005f
            val z1Base = frontWallZ(y1) - 0.005f
            val rootTop = point(x0, y0, frontWallZ(y0) + 0.009f)
            val rootL = point(x0 - 0.011f, y0, z0Base)
            val rootR = point(x0 + 0.011f, y0, z0Base)
            val tipTop = point(x1, y1, frontWallZ(y1) + 0.011f)
            val tipL = point(x1 - 0.020f, y1, z1Base)
            val tipR = point(x1 + 0.020f, y1, z1Base)
            sculpt.orientedQuad(rootL, tipL, tipTop, rootTop, -1f, 0f, 0.6f, GOLD, 0.72f, 0.72f, 1f, 1f)
            sculpt.orientedQuad(rootTop, tipTop, tipR, rootR, 1f, 0f, 0.6f, GOLD, 1f, 1f, 0.72f, 0.72f)
            sculpt.orientedTri(rootL, rootR, rootTop, 0f, -1f, 0.3f, GOLD, 0.72f, 0.72f, 1f)
            sculpt.orientedTri(tipL, tipR, tipTop, 0f, 1f, 0.3f, GOLD, 0.72f, 0.72f, 1f)
        }

        // 4) Flush-seated 4 front diamond bezels & amethyst sockets (embedded cleanly into frontWallZ)
        for (i in 0..3) {
            val x = (i - 1.5f) * 0.133f
            val cy = -0.395f
            fun slopedDiamond(w: Float, h: Float, dz: Float) = listOf(
                point(x, cy + h, frontWallZ(cy + h) + dz),
                point(x - w, cy, frontWallZ(cy) + dz),
                point(x, cy - h, frontWallZ(cy - h) + dz),
                point(x + w, cy, frontWallZ(cy) + dz),
            )
            val bezelFoot = slopedDiamond(0.058f, 0.070f, -0.006f)
            val bezelRim = slopedDiamond(0.044f, 0.054f, 0.012f)
            val seat = slopedDiamond(0.039f, 0.048f, 0.009f)
            val crown = point(x, cy + 0.003f, frontWallZ(cy) + 0.028f)

            sculpt.outwardBand(bezelFoot, bezelRim, x, cy, 0.35f, GOLD, aoA = 0.66f, aoB = 1.0f)
            val lit = tier != null && i <= tier.index
            val stoneMat = if (lit) AMETHYST else EMPTY_SOCKET
            for (k in 0 until 4) {
                val next = (k + 1) % 4
                sculpt.frontQuad(bezelRim[k], bezelRim[next], seat[next], seat[k], GOLD, 1f, 1f, 0.78f, 0.78f)
                sculpt.frontTri(seat[k], seat[next], crown, stoneMat, 0.88f, 0.88f, 1f)
            }
            if (lit) halos += BadgeHalo(x, cy + 0.003f, crown[2] + 0.003f, 0.082f, 0.096f, 0.76f)
        }

        suspendedCrystal()
        if (tier != null) halos += BadgeHalo(-0.012f, 0.419f, 0.169f, 0.34f, 0.44f, 0.72f)
    }

    private fun suspendedCrystal() {
        // Balanced step-cut lozenge amethyst seated in a grounded gold collet (peak z = 0.166)
        val outline = listOf(
            point(-0.040f, 0.734f, 0.096f), point(0.174f, 0.524f, 0.110f),
            point(0.194f, 0.344f, 0.112f), point(0.032f, 0.104f, 0.106f),
            point(-0.163f, 0.289f, 0.102f), point(-0.199f, 0.463f, 0.108f),
        )
        val table = listOf(
            point(-0.023f, 0.603f, 0.146f), point(0.090f, 0.493f, 0.157f),
            point(0.100f, 0.380f, 0.157f), point(0.020f, 0.238f, 0.148f),
            point(-0.077f, 0.335f, 0.140f), point(-0.107f, 0.451f, 0.138f),
        )
        val setting = outline.map { point(it[0] * 1.072f, 0.417f + (it[1] - 0.417f) * 1.054f, it[2] - 0.017f) }
        val mount = setting.map { point(it[0] * 1.015f, 0.417f + (it[1] - 0.417f) * 1.010f, DISC_ROOT) }

        sculpt.outwardBand(mount, setting, 0f, 0.417f, 0.22f, GOLD, aoA = 0.58f, aoB = 0.94f)
        sculpt.outwardBand(setting, outline, 0f, 0.417f, 0.45f, GOLD, aoA = 0.94f, aoB = 1.0f)
        sculpt.outwardBand(outline, table, 0f, 0.417f, 0.55f, AMETHYST, aoA = 0.92f, aoB = 1.0f)
        cap(table, point(0.004f, 0.423f, 0.166f), AMETHYST)

        // Small silver glints grounded cleanly on the coin disc (zero floating gap!)
        for ((x, y, r) in listOf(Triple(-0.315f, 0.432f, 0.034f), Triple(0.293f, 0.574f, 0.048f))) {
            val rays = (0 until 8).map { i ->
                val angle = i * PI / 4
                val radius = if (i % 2 == 0) r else r * 0.26f
                point(x + cos(angle).toFloat() * radius, y + sin(angle).toFloat() * radius * 1.34f, DISC_ROOT)
            }
            cap(rays, point(x, y, 0.073f), SILVER, edgeAo = 0.66f, centerAo = 1.0f)
        }
    }
}
