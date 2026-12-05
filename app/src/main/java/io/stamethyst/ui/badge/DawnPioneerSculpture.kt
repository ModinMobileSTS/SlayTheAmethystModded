package io.stamethyst.ui.badge

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Watertight 3D front die for the Dawn Pioneer commemorative badge ("破晓先驱"):
 * - Sleek obsidian-titanium medallion chassis paired with a molten solar-amber starry glass ring
 * - Sculpted 24K solar-gold astrolabe meridian ring with 8 calibration studs & midnight celestial dial
 * - Eccentric gilded ecliptic ring (astrolabe rete) recessed cleanly across the engraved sky basin
 * - Classic two-tone (24K gold vs obsidian titanium) 8-point maritime compass rose straddling the ring
 * - Central 12-faceted brilliant-cut dawn-amber sunstone in an 8-lobed gold sunburst gallery collet
 * - Grounded 12-o'clock golden North-Star finial with inset amber jewel crowning the commemorative ring
 */
internal class DawnPioneerSculpture(private val sculpt: BadgeSculptBuilder) {
    private companion object {
        const val OBSIDIAN_TRIM = 5f
        const val SOLAR_GOLD = 25f
        const val DAWN_AMBER = 26f
        const val ASTRO_ENAMEL = 27f
        const val DISC_ROOT = BadgeMeshBuilder.DISC_ROOT_Z
        const val RING_ROOT = BadgeMeshBuilder.RING_ROOT_Z
    }

    private fun p(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)

    fun build(halos: MutableList<BadgeHalo>) {
        buildAstrolabeRing()
        buildCelestialDial()
        buildEclipticRing()
        buildIntercardinalRays()
        buildCardinalCompassRose()
        buildDawnSunstone()
        buildNorthStarFinial()

        // Two warm dawn-gold halos (automatically discarded in shader when uDormant is true)
        halos += BadgeHalo(0f, 0f, 0.167f, 0.32f, 0.32f, 0.58f)
        halos += BadgeHalo(0f, 0.822f, 0.138f, 0.12f, 0.14f, 0.64f)
    }

    /** Smooth machined 24K gold astrolabe meridian ring + 8 Vernier calibration lugs. */
    private fun buildAstrolabeRing() {
        val segs = 64
        fun circle(r: Float, z: Float): List<FloatArray> = List(segs) { i ->
            val a = (i.toDouble() / segs.toDouble()) * 2.0 * PI
            p((r * cos(a)).toFloat(), (r * sin(a)).toFloat(), z)
        }

        val outFoot = circle(0.548f, DISC_ROOT)
        val outBev = circle(0.526f, 0.098f)
        val outCrest = circle(0.502f, 0.114f)
        val inCrest = circle(0.456f, 0.112f)
        val inWell = circle(0.436f, 0.084f)

        val strips = listOf(
            Triple(outFoot, outBev, 0.54f to 0.92f),
            Triple(outBev, outCrest, 0.92f to 1.00f),
            Triple(outCrest, inCrest, 1.00f to 0.96f),
            Triple(inCrest, inWell, 0.94f to 0.68f),
        )
        for ((rowA, rowB, aos) in strips) {
            sculpt.smoothGrid(
                rows = listOf(rowA, rowB),
                matId = SOLAR_GOLD,
                closedCols = true,
                refOutZ = 1f,
            ) { r, _ -> if (r == 0) aos.first else aos.second }
        }

        // 4 raised intercardinal calibration studs cleanly visible between the cardinal pointers
        for (k in listOf(1, 3, 5, 7)) {
            val a = Math.toRadians(k * 45.0)
            val ux = sin(a).toFloat()
            val uy = cos(a).toFloat()
            val tx = cos(a).toFloat()
            val ty = -sin(a).toFloat()
            val cx = ux * 0.480f
            val cy = uy * 0.480f
            val hw = 0.020f
            val hl = 0.026f

            val base = listOf(
                p(cx + ux * hl, cy + uy * hl, 0.110f),
                p(cx - tx * hw, cy - ty * hw, 0.110f),
                p(cx - ux * hl, cy - uy * hl, 0.110f),
                p(cx + tx * hw, cy + ty * hw, 0.110f),
            )
            val apex = p(cx, cy, 0.126f)
            for (i in 0 until 4) {
                sculpt.frontTri(base[i], base[(i + 1) % 4], apex, SOLAR_GOLD, 0.92f, 0.92f, 1.0f)
            }
        }
    }

    /** Deep midnight-indigo enamel astrolabe sky basin inside the meridian ring. */
    private fun buildCelestialDial() {
        val segs = 48
        fun ring(r: Float, z: Float) = List(segs) { i ->
            val a = (i.toDouble() / segs.toDouble()) * 2.0 * PI
            p((r * cos(a)).toFloat(), (r * sin(a)).toFloat(), z)
        }
        val outer = ring(0.440f, 0.084f)
        val mid = ring(0.240f, 0.090f)
        val inner = ring(0.060f, 0.093f)
        sculpt.smoothGrid(
            rows = listOf(outer, mid, inner),
            matId = ASTRO_ENAMEL,
            closedCols = true,
            refOutZ = 1f,
        ) { r, _ ->
            when (r) {
                0 -> 0.72f
                1 -> 0.94f
                else -> 1.0f
            }
        }
        val center = p(0f, 0f, 0.094f)
        for (i in 0 until segs) {
            sculpt.frontTri(inner[i], inner[(i + 1) % segs], center, ASTRO_ENAMEL, 1f, 1f, 1f)
        }
    }

    /** Eccentric gilded astrolabe ecliptic ring (rete) seated cleanly on the celestial dial. */
    private fun buildEclipticRing() {
        val segs = 48
        val cy = 0.072f
        val rMid = 0.275f
        fun ring(rOff: Float, z: Float) = List(segs) { i ->
            val a = (i.toDouble() / segs.toDouble()) * 2.0 * PI
            val r = rMid + rOff
            p((r * cos(a)).toFloat(), cy + (r * sin(a)).toFloat(), z)
        }
        val inFoot = ring(-0.022f, 0.080f)
        val inEdge = ring(-0.011f, 0.106f)
        val crest = ring(0f, 0.110f)
        val outEdge = ring(0.011f, 0.106f)
        val outFoot = ring(0.022f, 0.080f)

        val strips = listOf(
            Triple(inFoot, inEdge, 0.68f to 0.94f),
            Triple(inEdge, crest, 0.96f to 1.00f),
            Triple(crest, outEdge, 1.00f to 0.96f),
            Triple(outEdge, outFoot, 0.94f to 0.68f),
        )
        for ((rowA, rowB, aos) in strips) {
            sculpt.smoothGrid(
                rows = listOf(rowA, rowB),
                matId = SOLAR_GOLD,
                closedCols = true,
                refOutZ = 1f,
            ) { r, _ -> if (r == 0) aos.first else aos.second }
        }
    }

    /** Four secondary two-tone intercardinal compass rays tucked cleanly behind the cardinal rose. */
    private fun buildIntercardinalRays() {
        for (k in 0 until 4) {
            val a = Math.toRadians(45.0 + k * 90.0)
            val fx = sin(a).toFloat()
            val fy = cos(a).toFloat()
            val rx = cos(a).toFloat()
            val ry = -sin(a).toFloat()

            val hub = p(fx * 0.07f, fy * 0.07f, 0.128f)
            val tipTop = p(fx * 0.360f, fy * 0.360f, 0.094f)
            val tipFoot = p(fx * 0.376f, fy * 0.376f, 0.080f)

            for (side in listOf(-1f, 1f)) {
                val mat = if (side < 0f) SOLAR_GOLD else OBSIDIAN_TRIM
                val sh = p(fx * 0.12f + side * rx * 0.068f, fy * 0.12f + side * ry * 0.068f, 0.104f)
                val ft = p(fx * 0.12f + side * rx * 0.078f, fy * 0.12f + side * ry * 0.078f, 0.080f)
                sculpt.frontTri(hub, tipTop, sh, mat, 1.0f, 0.94f, 0.90f)
                sculpt.orientedQuad(
                    sh, tipTop, tipFoot, ft,
                    side * rx * 0.85f + fx * 0.45f, side * ry * 0.85f + fy * 0.45f, 0.25f, mat,
                    0.88f, 0.88f, 0.64f, 0.64f,
                )
            }
        }
    }

    /** Hero two-tone 4-point Pioneer Compass Rose (24K Solar Gold vs Obsidian Titanium) grounded to DISC_ROOT. */
    private fun buildCardinalCompassRose() {
        val blades = listOf(
            0.0 to 0.618f,   // North (guiding dawn star)
            90.0 to 0.558f,  // East
            180.0 to 0.568f, // South
            270.0 to 0.558f, // West
        )
        for ((deg, tipR) in blades) {
            val a = Math.toRadians(deg)
            val fx = sin(a).toFloat()
            val fy = cos(a).toFloat()
            val rx = cos(a).toFloat()
            val ry = -sin(a).toFloat()

            val hubSpine = p(fx * 0.05f, fy * 0.05f, 0.148f)
            val midSpine = p(fx * 0.28f, fy * 0.28f, 0.142f)
            val bridgeSpine = p(fx * 0.48f, fy * 0.48f, 0.130f)
            val tipTop = p(fx * tipR, fy * tipR, 0.104f)
            val tipFoot = p(fx * (tipR + 0.020f), fy * (tipR + 0.020f), DISC_ROOT)

            for (side in listOf(-1f, 1f)) {
                // Classic maritime two-tone contrast: CCW blade face in 24K Gold, CW blade face in Obsidian Titanium
                val mat = if (side < 0f) SOLAR_GOLD else OBSIDIAN_TRIM
                val shHub = p(fx * 0.08f + side * rx * 0.118f, fy * 0.08f + side * ry * 0.118f, 0.120f)
                val shMid = p(fx * 0.28f + side * rx * 0.078f, fy * 0.28f + side * ry * 0.078f, 0.118f)
                val shBridge = p(fx * 0.48f + side * rx * 0.036f, fy * 0.48f + side * ry * 0.036f, 0.117f)
                val ftHub = p(fx * 0.08f + side * rx * 0.130f, fy * 0.08f + side * ry * 0.130f, DISC_ROOT)
                val ftMid = p(fx * 0.28f + side * rx * 0.090f, fy * 0.28f + side * ry * 0.090f, DISC_ROOT)
                val ftBridge = p(fx * 0.48f + side * rx * 0.048f, fy * 0.48f + side * ry * 0.048f, DISC_ROOT)

                sculpt.frontQuad(hubSpine, midSpine, shMid, shHub, mat, 1.0f, 1.0f, 0.90f, 0.92f)
                sculpt.frontQuad(midSpine, bridgeSpine, shBridge, shMid, mat, 1.0f, 0.98f, 0.92f, 0.90f)
                sculpt.frontTri(bridgeSpine, tipTop, shBridge, mat, 0.98f, 0.94f, 0.92f)

                val outX = side * rx
                val outY = side * ry
                sculpt.orientedQuad(shHub, shMid, ftMid, ftHub, outX, outY, 0.25f, mat, 0.90f, 0.88f, 0.56f, 0.56f)
                sculpt.orientedQuad(shMid, shBridge, ftBridge, ftMid, outX, outY, 0.25f, mat, 0.88f, 0.88f, 0.56f, 0.56f)
                sculpt.orientedQuad(
                    shBridge, tipTop, tipFoot, ftBridge,
                    outX * 0.85f + fx * 0.45f, outY * 0.85f + fy * 0.45f, 0.25f, mat,
                    0.88f, 0.88f, 0.56f, 0.56f,
                )
            }
        }
    }

    /** Central 12-faceted brilliant-cut dawn-amber sunstone in an 8-lobed 24K gold sunburst collet. */
    private fun buildDawnSunstone() {
        val segs = 12
        fun ring(r: Float, z: Float) = List(segs) { i ->
            val a = (i.toDouble() / segs.toDouble()) * 2.0 * PI
            p((r * cos(a)).toFloat(), (r * sin(a)).toFloat(), z)
        }

        // Grounded 24K gold gallery bezel collet anchored to DISC_ROOT
        val colletFoot = ring(0.150f, DISC_ROOT)
        val colletMid = ring(0.138f, 0.124f)
        val colletRim = ring(0.128f, 0.143f)
        val colletSeat = ring(0.108f, 0.132f)

        sculpt.outwardBand(colletFoot, colletMid, 0f, 0f, 0.22f, SOLAR_GOLD, aoA = 0.60f, aoB = 0.94f)
        sculpt.outwardBand(colletMid, colletRim, 0f, 0f, 0.48f, SOLAR_GOLD, aoA = 0.94f, aoB = 1.00f)
        for (i in 0 until segs) {
            val n = (i + 1) % segs
            sculpt.frontQuad(colletRim[i], colletRim[n], colletSeat[n], colletSeat[i], SOLAR_GOLD, 1f, 1f, 0.74f, 0.74f)
        }

        // 12-faceted brilliant-cut dawn-amber sunstone crystal seated cleanly inside collet
        val girdle = ring(0.115f, 0.130f)
        val step1 = ring(0.088f, 0.151f)
        val table = ring(0.054f, 0.163f)
        val apex = p(0.003f, 0.004f, 0.167f)

        sculpt.outwardBand(girdle, step1, 0f, 0f, 0.45f, DAWN_AMBER, aoA = 0.86f, aoB = 0.98f)
        sculpt.outwardBand(step1, table, 0f, 0f, 0.72f, DAWN_AMBER, aoA = 0.96f, aoB = 1.00f)
        for (i in 0 until segs) {
            val n = (i + 1) % segs
            sculpt.frontTri(table[i], table[n], apex, DAWN_AMBER, 0.98f, 0.98f, 1.0f)
        }

        // 8 miniature golden sunburst prongs clasping the amber bezel
        for (k in 0 until 8) {
            val a = Math.toRadians(22.5 + k * 45.0)
            val ux = cos(a).toFloat()
            val uy = sin(a).toFloat()
            val tx = -uy
            val ty = ux
            val rBase = 0.128f
            val rTip = 0.106f
            val foot = listOf(
                p(ux * (rBase - 0.012f) - tx * 0.015f, uy * (rBase - 0.012f) - ty * 0.015f, 0.124f),
                p(ux * (rBase + 0.014f) - tx * 0.015f, uy * (rBase + 0.014f) - ty * 0.015f, 0.124f),
                p(ux * (rBase + 0.014f) + tx * 0.015f, uy * (rBase + 0.014f) + ty * 0.015f, 0.124f),
                p(ux * (rBase - 0.012f) + tx * 0.015f, uy * (rBase - 0.012f) + ty * 0.015f, 0.124f),
            )
            val cap = listOf(
                p(ux * (rTip - 0.008f) - tx * 0.010f, uy * (rTip - 0.008f) - ty * 0.010f, 0.153f),
                p(ux * (rTip + 0.010f) - tx * 0.010f, uy * (rTip + 0.010f) - ty * 0.010f, 0.153f),
                p(ux * (rTip + 0.010f) + tx * 0.010f, uy * (rTip + 0.010f) + ty * 0.010f, 0.153f),
                p(ux * (rTip - 0.008f) + tx * 0.010f, uy * (rTip - 0.008f) + ty * 0.010f, 0.153f),
            )
            sculpt.outwardBand(foot, cap, ux * rBase, uy * rBase, 0.35f, SOLAR_GOLD, aoA = 0.80f, aoB = 1.0f)
            sculpt.frontQuad(cap[0], cap[1], cap[2], cap[3], SOLAR_GOLD, 1f, 1f, 1f, 1f)
        }
    }

    /** Grounded 12-o'clock 24K Gold North-Star commemorative finial with inset dawn-amber jewel. */
    private fun buildNorthStarFinial() {
        val cx = 0f
        val cy = 0.822f
        val w = 0.056f
        val h = 0.086f
        val waist = 0.022f

        fun starOutline(scale: Float, z: Float) = listOf(
            p(cx, cy + h * scale, z),
            p(cx - waist * scale, cy + waist * scale, z),
            p(cx - w * scale, cy, z),
            p(cx - waist * scale, cy - waist * scale, z),
            p(cx, cy - h * 0.84f * scale, z),
            p(cx + waist * scale, cy - waist * scale, z),
            p(cx + w * scale, cy, z),
            p(cx + waist * scale, cy + waist * scale, z),
        )
        val foot = starOutline(1.12f, RING_ROOT)
        val mid = starOutline(0.92f, 0.112f)
        val peak = p(cx, cy, 0.130f)

        sculpt.outwardBand(foot, mid, cx, cy, 0.30f, SOLAR_GOLD, aoA = 0.60f, aoB = 0.98f)
        for (i in mid.indices) {
            sculpt.frontTri(mid[i], mid[(i + 1) % mid.size], peak, SOLAR_GOLD, 0.96f, 0.96f, 1.0f)
        }

        // Tiny inset faceted dawn-amber diamond jewel seated in the star finial center
        val gemBase = listOf(
            p(cx, cy + 0.032f, 0.122f),
            p(cx - 0.024f, cy, 0.122f),
            p(cx, cy - 0.032f, 0.122f),
            p(cx + 0.024f, cy, 0.122f),
        )
        val gemApex = p(cx, cy, 0.140f)
        for (i in 0 until 4) {
            sculpt.frontTri(gemBase[i], gemBase[(i + 1) % 4], gemApex, DAWN_AMBER, 0.92f, 0.92f, 1.0f)
        }
    }
}
