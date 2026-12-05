package io.stamethyst.ui.badge

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Watertight 3D front die for the Patch Weaver badge ("补天织匠"):
 * - Heroic chamfered-octagonal imperial jade-obsidian relic tablet in a stepped champagne-gold frame
 * - Clean twin molten-gold kintsugi mend veins meeting at the central core + four corner rivet clasps
 * - Interlocking golden dovetail keystone pedestal anchored directly into the lower bezel frame
 * - Sweeping high-contrast faceted ascending chevron crest (^), rooted flush to DISC_ROOT
 * - Deeply step-cut 8-faceted imperial emerald beacon crystal in a 4-prong gallery collet
 * - Twin broad-crested gleaming golden uplink broadcast arcs + grounded crown finial
 * - Four bezel-set emerald tier jewels rooted solidly into the starry emerald ring
 */
internal class PatchWeaverSculpture(private val sculpt: BadgeSculptBuilder) {
    private companion object {
        const val GOLD = 5f
        const val JADE_SLATE = 22f
        const val EMERALD_LIT = 23f
        const val EMERALD_UNLIT = 24f
        const val DISC_ROOT = BadgeMeshBuilder.DISC_ROOT_Z
        const val RING_ROOT = BadgeMeshBuilder.RING_ROOT_Z
        const val TABLET_CY = -0.105f
        const val GEM_CY = -0.020f
    }

    private fun p(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)

    /** Smooth gentle dome height of the recessed jade-obsidian tablet face. */
    private fun tabletSurfaceZ(x: Float, y: Float): Float {
        val dx = x / 0.45f
        val dy = (y - TABLET_CY) / 0.35f
        val r2 = (dx * dx + dy * dy).coerceIn(0f, 1.15f)
        return 0.094f - 0.011f * r2
    }

    fun build(tier: BadgeTier?, halos: MutableList<BadgeHalo>) {
        val gemMat = if (tier != null) EMERALD_LIT else EMERALD_UNLIT

        buildRelicTablet()
        buildKintsugiSeams()
        buildCornerClasps()
        buildKeystonePedestal()
        buildAscendingChevron()
        buildEmeraldBeacon(gemMat)
        buildUplinkArc(radius = 0.468f, halfAngleDeg = 33f, halfWidth = 0.027f, crestZ = 0.120f)
        buildUplinkArc(radius = 0.576f, halfAngleDeg = 41f, halfWidth = 0.024f, crestZ = 0.112f)
        buildCrownFinial(0f, 0.788f, 0.042f, 0.080f)

        if (tier != null) {
            halos += BadgeHalo(0f, GEM_CY, 0.166f, 0.28f, 0.33f, 0.66f)
        }

        // Four bezel-set emerald tier jewels rooted cleanly into the starry emerald glass ring
        for ((i, angle) in listOf(-48, -25, 25, 48).withIndex()) {
            val rad = Math.toRadians(angle.toDouble())
            val x = 0.829f * sin(rad).toFloat()
            val y = 0.829f * cos(rad).toFloat()
            val lit = tier != null && i <= tier.index
            sculpt.ringJewel(
                x = x,
                y = y,
                w = 0.033f,
                h = 0.046f,
                bezelMat = GOLD,
                gemMat = if (lit) EMERALD_LIT else EMERALD_UNLIT,
            )
            if (lit) halos += BadgeHalo(x, y, 0.106f, 0.088f, 0.092f, 0.78f)
        }
    }

    private fun buildRelicTablet() {
        // Strictly convex heroic CCW octagon centered at (0, TABLET_CY)
        val baseOct = listOf(
            floatArrayOf(0.265f, 0.395f),
            floatArrayOf(-0.265f, 0.395f),
            floatArrayOf(-0.515f, 0.165f),
            floatArrayOf(-0.515f, -0.185f),
            floatArrayOf(-0.265f, -0.395f),
            floatArrayOf(0.265f, -0.395f),
            floatArrayOf(0.515f, -0.185f),
            floatArrayOf(0.515f, 0.165f),
        )

        fun ring(scale: Float, z: Float): List<FloatArray> =
            baseOct.map { p(it[0] * scale, TABLET_CY + it[1] * scale, z) }

        val foot = ring(1.042f, DISC_ROOT)
        val outerShoulder = ring(1.000f, 0.090f)
        val rimCrest = ring(0.958f, 0.105f)
        val innerTop = ring(0.896f, 0.100f)
        val wellEdge = ring(0.866f, 0.083f)

        // Stepped armored champagne-gold bezel rooted cleanly into DISC_ROOT
        sculpt.outwardBand(foot, outerShoulder, 0f, TABLET_CY, 0.25f, GOLD, aoA = 0.54f, aoB = 0.90f)
        sculpt.outwardBand(outerShoulder, rimCrest, 0f, TABLET_CY, 0.72f, GOLD, aoA = 0.90f, aoB = 1.00f)
        for (i in baseOct.indices) {
            val n = (i + 1) % baseOct.size
            sculpt.frontQuad(rimCrest[i], rimCrest[n], innerTop[n], innerTop[i], GOLD, 1.0f, 1.0f, 0.96f, 0.96f)
            sculpt.frontQuad(innerTop[i], innerTop[n], wellEdge[n], wellEdge[i], GOLD, 0.94f, 0.94f, 0.68f, 0.68f)
        }

        // Smooth domed dark imperial jade-obsidian tablet face inside wellEdge
        val wellDome = baseOct.map {
            val x = it[0] * 0.870f
            val y = TABLET_CY + it[1] * 0.870f
            p(x, y, 0.083f)
        }
        val midRing = baseOct.map {
            val x = it[0] * 0.48f
            val y = TABLET_CY + it[1] * 0.48f
            p(x, y, tabletSurfaceZ(x, y))
        }
        val innerRing = baseOct.map {
            val x = it[0] * 0.12f
            val y = TABLET_CY + it[1] * 0.12f
            p(x, y, tabletSurfaceZ(x, y))
        }
        sculpt.smoothGrid(
            rows = listOf(wellDome, midRing, innerRing),
            matId = JADE_SLATE,
            closedCols = true,
            refOutZ = 1f,
        ) { r, _ ->
            when (r) {
                0 -> 0.74f
                1 -> 0.94f
                else -> 1.0f
            }
        }
        val center = p(0f, TABLET_CY, tabletSurfaceZ(0f, TABLET_CY))
        for (i in innerRing.indices) {
            val n = (i + 1) % innerRing.size
            sculpt.frontTri(innerRing[i], innerRing[n], center, JADE_SLATE, 1.0f, 1.0f, 1.0f)
        }
    }

    /** Clean, deliberate twin molten-gold kintsugi seams terminating cleanly inside the jade well. */
    private fun buildKintsugiSeams() {
        fun veinSegment(x0: Float, y0: Float, x1: Float, y1: Float, halfWidth: Float, lift: Float) {
            val dx = x1 - x0
            val dy = y1 - y0
            val len = hypot(dx, dy).coerceAtLeast(1e-4f)
            val px = (-dy / len) * halfWidth
            val py = (dx / len) * halfWidth
            val segs = 5

            val leftBase = ArrayList<FloatArray>(segs + 1)
            val rightBase = ArrayList<FloatArray>(segs + 1)
            val ridge = ArrayList<FloatArray>(segs + 1)
            for (i in 0..segs) {
                val t = i.toFloat() / segs.toFloat()
                val cx = x0 + dx * t
                val cy = y0 + dy * t
                val zBase = tabletSurfaceZ(cx, cy) - 0.002f
                leftBase += p(cx + px, cy + py, zBase)
                rightBase += p(cx - px, cy - py, zBase)
                ridge += p(cx, cy, zBase + lift)
            }
            for (i in 0 until segs) {
                sculpt.orientedQuad(leftBase[i], leftBase[i + 1], ridge[i + 1], ridge[i], px, py, 0.72f, GOLD, 0.76f, 0.76f, 1.0f, 1.0f)
                sculpt.orientedQuad(rightBase[i], rightBase[i + 1], ridge[i + 1], ridge[i], -px, -py, 0.72f, GOLD, 0.76f, 0.76f, 1.0f, 1.0f)
            }
            sculpt.orientedTri(leftBase[0], rightBase[0], ridge[0], -dx, -dy, 0.5f, GOLD, 0.76f, 0.76f, 1.0f)
            sculpt.orientedTri(leftBase[segs], rightBase[segs], ridge[segs], dx, dy, 0.5f, GOLD, 0.76f, 0.76f, 1.0f)
        }

        // Left kintsugi mend vein: inner left jade edge -> natural elbow -> emerald collet
        veinSegment(-0.420f, -0.175f, -0.255f, -0.145f, 0.015f, 0.012f)
        veinSegment(-0.255f, -0.145f, -0.095f, -0.065f, 0.016f, 0.013f)

        // Right kintsugi mend vein: inner right jade edge -> natural elbow -> emerald collet
        veinSegment(0.420f, -0.215f, 0.250f, -0.155f, 0.015f, 0.012f)
        veinSegment(0.250f, -0.155f, 0.095f, -0.075f, 0.016f, 0.013f)
    }

    /** Four forged golden corner rivet clasps locking the octagonal bezel frame. */
    private fun buildCornerClasps() {
        val corners = listOf(
            floatArrayOf(-0.374f, TABLET_CY + 0.268f, -0.71f, 0.71f),
            floatArrayOf(0.374f, TABLET_CY + 0.268f, 0.71f, 0.71f),
            floatArrayOf(-0.374f, TABLET_CY - 0.278f, -0.71f, -0.71f),
            floatArrayOf(0.374f, TABLET_CY - 0.278f, 0.71f, -0.71f),
        )
        for (c in corners) {
            val cx = c[0]
            val cy = c[1]
            val nx = c[2]
            val ny = c[3]
            val tx = -ny
            val ty = nx

            fun rect(halfT: Float, halfN: Float, z: Float) = listOf(
                p(cx - tx * halfT - nx * halfN, cy - ty * halfT - ny * halfN, z),
                p(cx + tx * halfT - nx * halfN, cy + ty * halfT - ny * halfN, z),
                p(cx + tx * halfT + nx * halfN, cy + ty * halfT + ny * halfN, z),
                p(cx - tx * halfT + nx * halfN, cy - ty * halfT + ny * halfN, z),
            )

            val strapFoot = rect(0.072f, 0.045f, DISC_ROOT)
            val strapTop = rect(0.058f, 0.035f, 0.112f)
            sculpt.outwardBand(strapFoot, strapTop, cx, cy, 0.28f, GOLD, aoA = 0.62f, aoB = 0.96f)
            sculpt.frontQuad(strapTop[0], strapTop[1], strapTop[2], strapTop[3], GOLD, 0.95f, 0.95f, 0.95f, 0.95f)

            val studBase = rect(0.025f, 0.025f, 0.110f)
            val studApex = p(cx, cy, 0.125f)
            for (i in 0 until 4) {
                sculpt.frontTri(studBase[i], studBase[(i + 1) % 4], studApex, GOLD, 0.92f, 0.92f, 1.0f)
            }
        }
    }

    /** Interlocking golden dovetail keystone pedestal locking the lower bezel straight into the emerald collet. */
    private fun buildKeystonePedestal() {
        // Anchors flush into the bottom octagonal gold bezel (y = -0.490) and tapers up to the emerald seat
        val yLevels = floatArrayOf(-0.490f, -0.420f, -0.355f, -0.230f, -0.100f)
        val halfWidths = floatArrayOf(0.168f, 0.150f, 0.118f, 0.094f, 0.124f)
        val ridgeZ = floatArrayOf(0.118f, 0.124f, 0.126f, 0.129f, 0.132f)

        val lFoot = ArrayList<FloatArray>(yLevels.size)
        val lTop = ArrayList<FloatArray>(yLevels.size)
        val spine = ArrayList<FloatArray>(yLevels.size)
        val rTop = ArrayList<FloatArray>(yLevels.size)
        val rFoot = ArrayList<FloatArray>(yLevels.size)

        for (i in yLevels.indices) {
            val y = yLevels[i]
            val hw = halfWidths[i]
            val zTop = ridgeZ[i] - 0.015f
            lFoot += p(-hw - 0.015f, y, DISC_ROOT)
            lTop += p(-hw * 0.80f, y, zTop)
            spine += p(0f, y, ridgeZ[i])
            rTop += p(hw * 0.80f, y, zTop)
            rFoot += p(hw + 0.015f, y, DISC_ROOT)
        }

        for (i in 0 until yLevels.lastIndex) {
            sculpt.orientedQuad(lFoot[i], lFoot[i + 1], lTop[i + 1], lTop[i], -1f, 0f, 0.28f, GOLD, 0.56f, 0.56f, 0.90f, 0.90f)
            sculpt.frontQuad(lTop[i], lTop[i + 1], spine[i + 1], spine[i], GOLD, 0.90f, 0.90f, 1.0f, 1.0f)
            sculpt.frontQuad(spine[i], spine[i + 1], rTop[i + 1], rTop[i], GOLD, 1.0f, 1.0f, 0.90f, 0.90f)
            sculpt.orientedQuad(rTop[i], rTop[i + 1], rFoot[i + 1], rFoot[i], 1f, 0f, 0.28f, GOLD, 0.90f, 0.90f, 0.56f, 0.56f)
        }
        // Close bottom and top end faces solidly
        sculpt.orientedQuad(lFoot[0], rFoot[0], rTop[0], lTop[0], 0f, -1f, 0.25f, GOLD, 0.56f, 0.56f, 0.90f, 0.90f)
        sculpt.orientedTri(lTop[0], rTop[0], spine[0], 0f, -1f, 0.45f, GOLD, 0.90f, 0.90f, 1.0f)
        val last = yLevels.lastIndex
        sculpt.orientedQuad(lFoot[last], rFoot[last], rTop[last], lTop[last], 0f, 1f, 0.25f, GOLD, 0.56f, 0.56f, 0.90f, 0.90f)
        sculpt.orientedTri(lTop[last], rTop[last], spine[last], 0f, 1f, 0.45f, GOLD, 0.90f, 0.90f, 1.0f)
    }

    /** Bold high-contrast faceted ascending golden chevron crest (^), rooted flush to DISC_ROOT. */
    private fun buildAscendingChevron() {
        val ridgeApex = p(0f, 0.296f, 0.145f)
        val outShApex = p(0f, 0.376f, 0.112f)
        val outFtApex = p(0f, 0.398f, DISC_ROOT)
        val inShApex = p(0f, 0.208f, 0.112f)
        val inFtApex = p(0f, 0.186f, DISC_ROOT)

        for (side in listOf(-1f, 1f)) {
            val ridgeWing = p(side * 0.326f, -0.016f, 0.135f)

            val outShWing = p(side * 0.372f, 0.016f, 0.110f)
            val outShTip = p(side * 0.332f, -0.062f, 0.106f)
            val inShTip = p(side * 0.264f, -0.062f, 0.106f)

            val outFtWing = p(side * 0.394f, 0.020f, DISC_ROOT)
            val outFtTip = p(side * 0.348f, -0.080f, DISC_ROOT)
            val inFtTip = p(side * 0.250f, -0.080f, DISC_ROOT)

            // Steep dihedral gold facets split highlight & shadow cleanly across the chevron ridge
            sculpt.frontTri(ridgeApex, outShApex, outShWing, GOLD, 1.0f, 0.92f, 0.90f)
            sculpt.frontTri(ridgeApex, outShWing, ridgeWing, GOLD, 1.0f, 0.90f, 0.98f)
            sculpt.frontTri(ridgeWing, outShWing, outShTip, GOLD, 0.98f, 0.90f, 0.88f)
            sculpt.frontTri(ridgeWing, outShTip, inShTip, GOLD, 0.98f, 0.88f, 0.88f)
            sculpt.frontQuad(ridgeApex, ridgeWing, inShTip, inShApex, GOLD, 1.0f, 0.98f, 0.88f, 0.92f)

            // Watertight beveled flanks descending cleanly to DISC_ROOT everywhere
            sculpt.orientedQuad(
                outShApex, outShWing, outFtWing, outFtApex,
                side * 0.70f, 0.70f, 0.25f, GOLD,
                0.90f, 0.90f, 0.56f, 0.56f,
            )
            sculpt.orientedQuad(
                outShWing, outShTip, outFtTip, outFtWing,
                side * 0.90f, -0.40f, 0.25f, GOLD,
                0.88f, 0.88f, 0.56f, 0.56f,
            )
            sculpt.orientedQuad(
                outShTip, inShTip, inFtTip, outFtTip,
                0f, -1f, 0.25f, GOLD,
                0.86f, 0.86f, 0.56f, 0.56f,
            )
            sculpt.orientedQuad(
                inShApex, inShTip, inFtTip, inFtApex,
                -side * 0.70f, -0.70f, 0.25f, GOLD,
                0.88f, 0.88f, 0.56f, 0.56f,
            )
        }
    }

    /** Multi-faceted step-cut imperial emerald beacon crystal inside a 4-prong gallery bezel collet. */
    private fun buildEmeraldBeacon(gemMat: Float) {
        fun octGem(rx: Float, ry: Float, z: Float) = listOf(
            p(rx * 0.56f, GEM_CY + ry, z),
            p(-rx * 0.56f, GEM_CY + ry, z),
            p(-rx, GEM_CY + ry * 0.54f, z),
            p(-rx, GEM_CY - ry * 0.54f, z),
            p(-rx * 0.56f, GEM_CY - ry, z),
            p(rx * 0.56f, GEM_CY - ry, z),
            p(rx, GEM_CY - ry * 0.54f, z),
            p(rx, GEM_CY + ry * 0.54f, z),
        )

        // Elevated octagonal golden gallery collet grounded cleanly to DISC_ROOT
        val colletFoot = octGem(0.138f, 0.180f, DISC_ROOT)
        val colletMid = octGem(0.128f, 0.170f, 0.118f)
        val colletRim = octGem(0.120f, 0.162f, 0.138f)
        val colletSeat = octGem(0.102f, 0.144f, 0.126f)

        sculpt.outwardBand(colletFoot, colletMid, 0f, GEM_CY, 0.20f, GOLD, aoA = 0.60f, aoB = 0.94f)
        sculpt.outwardBand(colletMid, colletRim, 0f, GEM_CY, 0.45f, GOLD, aoA = 0.94f, aoB = 1.00f)
        for (i in 0 until 8) {
            val n = (i + 1) % 8
            sculpt.frontQuad(colletRim[i], colletRim[n], colletSeat[n], colletSeat[i], GOLD, 1.0f, 1.0f, 0.74f, 0.74f)
        }

        // Crisp multi-step emerald-cut crystal with pronounced facet angles for vivid jewel fire
        val girdle = octGem(0.109f, 0.151f, 0.124f)
        val step1 = octGem(0.084f, 0.118f, 0.148f)
        val table = octGem(0.052f, 0.076f, 0.161f)
        val apex = p(0.004f, GEM_CY + 0.005f, 0.167f)

        sculpt.outwardBand(girdle, step1, 0f, GEM_CY, 0.45f, gemMat, aoA = 0.84f, aoB = 0.98f)
        sculpt.outwardBand(step1, table, 0f, GEM_CY, 0.68f, gemMat, aoA = 0.95f, aoB = 1.00f)
        for (i in 0 until 8) {
            val n = (i + 1) % 8
            sculpt.frontTri(table[i], table[n], apex, gemMat, 0.96f, 0.96f, 1.0f)
        }

        // Four sculpted corner prongs gripping the emerald corners
        for (sx in listOf(-1f, 1f)) {
            for (sy in listOf(-1f, 1f)) {
                val px = sx * 0.100f
                val py = GEM_CY + sy * 0.132f
                val dx = sx * 0.017f
                val dy = sy * 0.020f
                val foot = listOf(
                    p(px - dx, py - dy, 0.116f),
                    p(px + dx, py - dy, 0.116f),
                    p(px + dx, py + dy, 0.116f),
                    p(px - dx, py + dy, 0.116f),
                )
                val tipX = sx * 0.088f
                val tipY = GEM_CY + sy * 0.118f
                val cap = listOf(
                    p(tipX - dx * 0.62f, tipY - dy * 0.62f, 0.151f),
                    p(tipX + dx * 0.62f, tipY - dy * 0.62f, 0.151f),
                    p(tipX + dx * 0.62f, tipY + dy * 0.62f, 0.151f),
                    p(tipX - dx * 0.62f, tipY + dy * 0.62f, 0.151f),
                )
                sculpt.outwardBand(foot, cap, px, py, 0.35f, GOLD, aoA = 0.78f, aoB = 1.0f)
                sculpt.frontQuad(cap[0], cap[1], cap[2], cap[3], GOLD, 1.0f, 1.0f, 1.0f, 1.0f)
            }
        }
    }

    /** Broad-crested, smooth-sweeping gleaming golden uplink arc grounded flush to DISC_ROOT. */
    private fun buildUplinkArc(radius: Float, halfAngleDeg: Float, halfWidth: Float, crestZ: Float) {
        val segs = 24
        val arcCy = 0.025f
        val halfRad = Math.toRadians(halfAngleDeg.toDouble()).toFloat()

        val rInFoot = ArrayList<FloatArray>(segs + 1)
        val rInEdge = ArrayList<FloatArray>(segs + 1)
        val rCrest = ArrayList<FloatArray>(segs + 1)
        val rOutEdge = ArrayList<FloatArray>(segs + 1)
        val rOutFoot = ArrayList<FloatArray>(segs + 1)

        for (i in 0..segs) {
            val u = (i.toFloat() / segs.toFloat()) * 2f - 1f
            val theta = u * halfRad
            val rx = sin(theta)
            val ry = cos(theta)
            val wTaper = 1f - 0.58f * u * u
            val hTaper = 1f - 0.30f * u * u
            val hw = (halfWidth * wTaper).coerceAtLeast(0.0055f)
            val zTop = DISC_ROOT + (crestZ - DISC_ROOT) * hTaper
            // Broad gently-crowned top table catches luminous champagne-gold specular instead of dark grazing rim
            val zEdge = zTop - 0.0045f * hTaper

            fun radialPt(rOff: Float, z: Float) = p((radius + rOff) * rx, arcCy + (radius + rOff) * ry, z)
            rInFoot += radialPt(-hw, DISC_ROOT)
            rInEdge += radialPt(-hw * 0.60f, zEdge)
            rCrest += radialPt(0f, zTop)
            rOutEdge += radialPt(hw * 0.60f, zEdge)
            rOutFoot += radialPt(hw, DISC_ROOT)
        }

        val strips = listOf(
            Triple(rInFoot, rInEdge, 0.56f to 0.94f),
            Triple(rInEdge, rCrest, 0.96f to 1.00f),
            Triple(rCrest, rOutEdge, 1.00f to 0.96f),
            Triple(rOutEdge, rOutFoot, 0.94f to 0.56f),
        )
        for ((rowA, rowB, aos) in strips) {
            sculpt.smoothGrid(
                rows = listOf(rowA, rowB),
                matId = GOLD,
                closedCols = false,
                refOutZ = 1f,
            ) { r, _ -> if (r == 0) aos.first else aos.second }
        }

        // Close both arc terminals solidly with outward-oriented end caps
        for ((idx, dirSign) in listOf(0 to -1f, segs to 1f)) {
            val theta = dirSign * halfRad
            val tx = dirSign * cos(theta)
            val ty = -dirSign * sin(theta)
            sculpt.orientedTri(rInFoot[idx], rOutFoot[idx], rInEdge[idx], tx, ty, 0.25f, GOLD, 0.56f, 0.56f, 0.92f)
            sculpt.orientedTri(rOutFoot[idx], rOutEdge[idx], rInEdge[idx], tx, ty, 0.25f, GOLD, 0.56f, 0.92f, 0.92f)
            sculpt.orientedTri(rInEdge[idx], rOutEdge[idx], rCrest[idx], tx, ty, 0.45f, GOLD, 0.94f, 0.94f, 1.0f)
        }
    }

    /** Grounded golden upward finial seated cleanly into the starry emerald ring at 12 o'clock. */
    private fun buildCrownFinial(cx: Float, cy: Float, width: Float, height: Float) {
        fun diamond(w: Float, h: Float, z: Float) = listOf(
            p(cx, cy + h, z),
            p(cx - w, cy - h * 0.15f, z),
            p(cx, cy - h * 0.72f, z),
            p(cx + w, cy - h * 0.15f, z),
        )
        val foot = diamond(width * 1.14f, height * 1.06f, RING_ROOT)
        val mid = diamond(width * 0.90f, height * 0.90f, 0.114f)
        val crown = p(cx, cy + height * 0.04f, 0.136f)
        sculpt.outwardBand(foot, mid, cx, cy, 0.30f, GOLD, aoA = 0.60f, aoB = 0.98f)
        for (i in 0 until 4) {
            sculpt.frontTri(mid[i], mid[(i + 1) % 4], crown, GOLD, 0.96f, 0.96f, 1.0f)
        }
    }
}
