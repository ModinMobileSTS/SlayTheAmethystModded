package io.stamethyst.ui.badge

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Watertight 3D front die for the Rune Compiler badge:
 * - Solid grounded hardcover grimoire with smooth arched pages and silver-gilt stacked page edges
 * - Surface-conforming 3D embossed angle brackets (< >) and ruled text lines
 * - Closed 3D faceted fountain pen with exact-fit collar rings and grounded rear cradle
 * - Four bezel-set diamond seals rooted cleanly into the sapphire glass ring
 */
internal class RuneCompilerSculpture(private val sculpt: BadgeSculptBuilder) {
    private companion object {
        const val SILVER = 5f
        const val INK = 19f
        const val PAGE = 20f
        const val COVER = 21f
        const val DISC_ROOT = BadgeMeshBuilder.DISC_ROOT_Z
        const val COVER_LIP_Z = 0.072f
    }

    private fun p(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)

    private fun pagePoint(side: Float, u: Float, v: Float, zOffset: Float = 0f): FloatArray {
        val bow = u * (1f - u)
        return p(
            side * u * 0.525f,
            -0.515f + u * 0.115f + bow * 0.165f + v * 0.670f,
            0.088f + u * 0.008f + bow * 0.120f + zOffset,
        )
    }

    /** Extrudes a closed 3D embossed stroke hugging the curved page surface with zero air gap. */
    private fun curvedEmbossedStroke(
        side: Float,
        u0: Float,
        v0: Float,
        u1: Float,
        v1: Float,
        halfWidth: Float,
        liftZ: Float,
        segs: Int,
        material: Float,
    ) {
        val startP = pagePoint(side, u0, v0)
        val endP = pagePoint(side, u1, v1)
        val dx = endP[0] - startP[0]
        val dy = endP[1] - startP[1]
        val len = hypot(dx, dy).coerceAtLeast(1e-4f)
        val px = (dy / len) * halfWidth
        val py = (-dx / len) * halfWidth
        val pxTop = px * 0.78f
        val pyTop = py * 0.78f

        val lBase = ArrayList<FloatArray>(segs + 1)
        val rBase = ArrayList<FloatArray>(segs + 1)
        val lTop = ArrayList<FloatArray>(segs + 1)
        val rTop = ArrayList<FloatArray>(segs + 1)

        for (i in 0..segs) {
            val t = i.toFloat() / segs.toFloat()
            val u = u0 + (u1 - u0) * t
            val v = v0 + (v1 - v0) * t
            val cBase = pagePoint(side, u, v, -0.0015f)
            val cTop = pagePoint(side, u, v, liftZ)
            lBase += p(cBase[0] + px, cBase[1] + py, cBase[2])
            rBase += p(cBase[0] - px, cBase[1] - py, cBase[2])
            lTop += p(cTop[0] + pxTop, cTop[1] + pyTop, cTop[2])
            rTop += p(cTop[0] - pxTop, cTop[1] - pyTop, cTop[2])
        }

        for (i in 0 until segs) {
            sculpt.frontQuad(lTop[i], lTop[i + 1], rTop[i + 1], rTop[i], material, 1f, 1f, 1f, 1f)
            sculpt.orientedQuad(lBase[i], lBase[i + 1], lTop[i + 1], lTop[i], px, py, 0.35f, material, 0.76f, 0.76f, 1f, 1f)
            sculpt.orientedQuad(rBase[i], rBase[i + 1], rTop[i + 1], rTop[i], -px, -py, 0.35f, material, 0.76f, 0.76f, 1f, 1f)
        }
        // Close start and end caps cleanly into the page
        sculpt.orientedQuad(lBase[0], rBase[0], rTop[0], lTop[0], -dx, -dy, 0.35f, material, 0.76f, 0.76f, 1f, 1f)
        sculpt.orientedQuad(lBase[segs], rBase[segs], rTop[segs], lTop[segs], dx, dy, 0.35f, material, 0.76f, 0.76f, 1f, 1f)
    }

    private fun buildBook(ink: Float) {
        val uSteps = 16
        val vSteps = 8

        for (side in listOf(-1f, 1f)) {
            // 1) Smooth-shaded curved open page surface with subtle spine gutter AO
            val grid = List(vSteps + 1) { vi ->
                val v = vi.toFloat() / vSteps.toFloat()
                List(uSteps + 1) { ui ->
                    val u = ui.toFloat() / uSteps.toFloat()
                    pagePoint(side, u, v)
                }
            }
            sculpt.smoothGrid(grid, PAGE, closedCols = false, refOutZ = 1f) { _, ui ->
                val u = ui.toFloat() / uSteps.toFloat()
                0.72f + 0.28f * (u / 0.25f).coerceIn(0f, 1f)
            }

            // 2) Closed silver-gilt page-block walls + grounded dark hardcover binding on bottom & top
            fun bottomEdge(u: Float) = pagePoint(side, u, 0f)
            fun topEdge(u: Float) = pagePoint(side, u, 1f)
            fun pageBotFoot(u: Float) = bottomEdge(u).let { p(it[0], it[1] - 0.016f, COVER_LIP_Z) }
            fun pageTopFoot(u: Float) = topEdge(u).let { p(it[0], it[1] + 0.013f, COVER_LIP_Z) }
            fun coverBotLip(u: Float) = bottomEdge(u).let { p(it[0] + side * u * 0.018f, it[1] - 0.044f, 0.070f) }
            fun coverBotRoot(u: Float) = bottomEdge(u).let { p(it[0] + side * u * 0.024f, it[1] - 0.052f, DISC_ROOT) }
            fun coverTopLip(u: Float) = topEdge(u).let { p(it[0] + side * u * 0.018f, it[1] + 0.036f, 0.070f) }
            fun coverTopRoot(u: Float) = topEdge(u).let { p(it[0] + side * u * 0.024f, it[1] + 0.044f, DISC_ROOT) }

            for (i in 0 until uSteps) {
                val u0 = i.toFloat() / uSteps.toFloat()
                val u1 = (i + 1).toFloat() / uSteps.toFloat()
                // Bottom gilt page block + cover shelf + grounded bottom cover wall
                sculpt.orientedQuad(bottomEdge(u0), bottomEdge(u1), pageBotFoot(u1), pageBotFoot(u0), 0f, -1f, 0.25f, SILVER, 1f, 1f, 0.74f, 0.74f)
                sculpt.frontQuad(pageBotFoot(u0), pageBotFoot(u1), coverBotLip(u1), coverBotLip(u0), COVER, 0.80f, 0.80f, 0.96f, 0.96f)
                sculpt.orientedQuad(coverBotLip(u0), coverBotLip(u1), coverBotRoot(u1), coverBotRoot(u0), 0f, -1f, 0.20f, COVER, 0.92f, 0.92f, 0.56f, 0.56f)

                // Top gilt page block + cover shelf + grounded top cover wall
                sculpt.orientedQuad(topEdge(u0), topEdge(u1), pageTopFoot(u1), pageTopFoot(u0), 0f, 1f, 0.25f, SILVER, 1f, 1f, 0.74f, 0.74f)
                sculpt.frontQuad(pageTopFoot(u0), pageTopFoot(u1), coverTopLip(u1), coverTopLip(u0), COVER, 0.80f, 0.80f, 0.96f, 0.96f)
                sculpt.orientedQuad(coverTopLip(u0), coverTopLip(u1), coverTopRoot(u1), coverTopRoot(u0), 0f, 1f, 0.20f, COVER, 0.92f, 0.92f, 0.56f, 0.56f)
            }

            // 3) Closed outer fore-edge silver-gilt page block + grounded outer cover side wall
            fun outerPageTop(v: Float) = pagePoint(side, 1f, v)
            fun outerPageFoot(v: Float): FloatArray {
                val pt = outerPageTop(v)
                val yShift = (v - 0.5f) * (0.013f + 0.016f) - (0.016f - 0.013f) * 0.5f
                return p(pt[0] + side * 0.008f, pt[1] + yShift, COVER_LIP_Z)
            }
            fun outerCoverLip(v: Float): FloatArray {
                val pt = outerPageTop(v)
                val yShift = -0.044f + v * (0.036f + 0.044f)
                return p(pt[0] + side * 0.026f, pt[1] + yShift, 0.070f)
            }
            fun outerCoverRoot(v: Float): FloatArray {
                val pt = outerPageTop(v)
                val yShift = -0.052f + v * (0.044f + 0.052f)
                return p(pt[0] + side * 0.032f, pt[1] + yShift, DISC_ROOT)
            }

            for (j in 0 until vSteps) {
                val v0 = j.toFloat() / vSteps.toFloat()
                val v1 = (j + 1).toFloat() / vSteps.toFloat()
                sculpt.orientedQuad(outerPageTop(v0), outerPageTop(v1), outerPageFoot(v1), outerPageFoot(v0), side, 0f, 0.22f, SILVER, 1f, 1f, 0.74f, 0.74f)
                sculpt.frontQuad(outerPageFoot(v0), outerPageFoot(v1), outerCoverLip(v1), outerCoverLip(v0), COVER, 0.80f, 0.80f, 0.96f, 0.96f)
                sculpt.orientedQuad(outerCoverLip(v0), outerCoverLip(v1), outerCoverRoot(v1), outerCoverRoot(v0), side, 0f, 0.20f, COVER, 0.92f, 0.92f, 0.56f, 0.56f)
            }

            // Close corner junctions at (u=1, v=0) and (u=1, v=1) between outer fore-edge and top/bottom lips
            sculpt.orientedTri(bottomEdge(1f), pageBotFoot(1f), outerPageFoot(0f), side, -1f, 0.3f, SILVER, 1f, 0.74f, 0.74f)
            sculpt.frontQuad(pageBotFoot(1f), outerPageFoot(0f), outerCoverLip(0f), coverBotLip(1f), COVER, 0.80f, 0.80f, 0.96f, 0.96f)
            sculpt.orientedQuad(coverBotLip(1f), outerCoverLip(0f), outerCoverRoot(0f), coverBotRoot(1f), side, -1f, 0.2f, COVER, 0.92f, 0.92f, 0.56f, 0.56f)

            sculpt.orientedTri(topEdge(1f), outerPageFoot(1f), pageTopFoot(1f), side, 1f, 0.3f, SILVER, 1f, 0.74f, 0.74f)
            sculpt.frontQuad(pageTopFoot(1f), coverTopLip(1f), outerCoverLip(1f), outerPageFoot(1f), COVER, 0.80f, 0.96f, 0.96f, 0.80f)
            sculpt.orientedQuad(coverTopLip(1f), outerCoverLip(1f), outerCoverRoot(1f), coverTopRoot(1f), side, 1f, 0.2f, COVER, 0.92f, 0.92f, 0.56f, 0.56f)

            // 4) Curved-conforming 3D embossed < > angle brackets and ruled lines
            curvedEmbossedStroke(side, 0.28f, 0.72f, 0.61f, 0.51f, 0.021f, 0.0085f, 8, ink)
            curvedEmbossedStroke(side, 0.61f, 0.51f, 0.28f, 0.31f, 0.021f, 0.0085f, 8, ink)
            for (v in listOf(0.14f, 0.20f, 0.84f, 0.90f)) {
                curvedEmbossedStroke(side, 0.16f, v, 0.53f, v, 0.0055f, 0.0045f, 6, SILVER)
                curvedEmbossedStroke(side, 0.53f, v, 0.87f, v, 0.0055f, 0.0045f, 6, SILVER)
            }
        }
    }

    private fun buildPen(ink: Float) {
        // Rotated pen local frame: lx = across pen, ly = along pen from tip (0) to tail (0.88), z = world Z
        val axX = 0.85f; val axY = -0.52f // +lx direction
        val ayX = 0.52f; val ayY = 0.85f  // +ly direction
        fun nib(lx: Float, ly: Float, z: Float) = p(
            0.014f + axX * lx + ayX * ly,
            -0.135f + axY * lx + ayY * ly,
            z,
        )

        // 1) Watertight 3D faceted fountain nib (ly = 0.00 .. 0.49), touching the gutter at tip & seated over page
        val tipTop = nib(0f, 0f, 0.098f)
        val tipBot = nib(0f, 0f, 0.088f)
        val crown = nib(0f, 0.39f, 0.156f)
        val inkEye = nib(0f, 0.345f, 0.147f)
        val neckTop = nib(0f, 0.49f, 0.148f)
        val neckBot = nib(0f, 0.49f, 0.098f)

        for (s in listOf(-1f, 1f)) {
            val slit = nib(s * 0.008f, 0.31f, 0.154f)
            val eye = nib(s * 0.034f, 0.345f, 0.152f)
            val shTop = nib(s * 0.145f, 0.38f, 0.124f)
            val shBot = nib(s * 0.132f, 0.38f, 0.106f)
            val nkSide = nib(s * 0.072f, 0.49f, 0.123f)
            val nkLow = nib(s * 0.056f, 0.49f, 0.102f)

            // Upper metallic tines & glowing ink channel
            sculpt.frontTri(tipTop, slit, shTop, SILVER)
            sculpt.frontTri(slit, eye, shTop, SILVER)
            sculpt.frontTri(eye, crown, shTop, SILVER)
            sculpt.frontQuad(crown, shTop, nkSide, neckTop, SILVER)
            sculpt.frontTri(tipTop, slit, inkEye, ink)
            sculpt.frontTri(slit, eye, inkEye, ink)
            sculpt.frontTri(eye, crown, inkEye, ink)

            // Closed beveled side edge & solid underside (prevents hollow tent look from ±78° / ±87°!)
            val sideOutX = s * axX; val sideOutY = s * axY
            sculpt.orientedTri(tipTop, shTop, tipBot, sideOutX, sideOutY, -0.25f, SILVER, 0.92f, 0.92f, 0.68f)
            sculpt.orientedTri(shTop, shBot, tipBot, sideOutX, sideOutY, -0.35f, SILVER, 0.92f, 0.72f, 0.68f)
            sculpt.orientedQuad(shTop, nkSide, nkLow, shBot, sideOutX, sideOutY, -0.35f, SILVER, 0.90f, 0.90f, 0.70f, 0.70f)
            // Underside closing to spine belly
            sculpt.orientedTri(tipBot, shBot, neckBot, 0f, 0f, -1f, SILVER, 0.65f, 0.65f, 0.65f)
            sculpt.orientedTri(shBot, nkLow, neckBot, 0f, 0f, -1f, SILVER, 0.65f, 0.65f, 0.65f)
        }

        // 2) Closed 8-sided 3D faceted barrel (ly = 0.49 .. 0.80) + tapered silver cap (0.80 .. 0.89)
        fun barrelRadius(ly: Float): Pair<Float, Float> {
            val t = ((ly - 0.49f) / (0.80f - 0.49f)).coerceIn(0f, 1f)
            val rx = 0.072f + (0.056f - 0.072f) * t
            val rz = 0.026f + (0.021f - 0.026f) * t
            return rx to rz
        }
        fun barrelCenterZ(ly: Float): Float {
            val t = ((ly - 0.49f) / (0.80f - 0.49f)).coerceIn(0f, 1f)
            return 0.123f + (0.096f - 0.123f) * t
        }
        fun barrelRing(ly: Float, rxBoost: Float = 0f, rzBoost: Float = 0f): List<FloatArray> {
            val (rx, rz) = barrelRadius(ly)
            val cz = barrelCenterZ(ly)
            return List(8) { i ->
                val a = i * PI / 4.0
                nib((rx + rxBoost) * cos(a).toFloat(), ly, cz + (rz + rzBoost) * sin(a).toFloat())
            }
        }
        fun connectTube(r0: List<FloatArray>, r1: List<FloatArray>, lyMid: Float, matId: Float) {
            val cMid = nib(0f, lyMid, barrelCenterZ(lyMid))
            for (i in r0.indices) {
                val n = (i + 1) % r0.size
                val mx = (r0[i][0] + r0[n][0] + r1[i][0] + r1[n][0]) * 0.25f - cMid[0]
                val my = (r0[i][1] + r0[n][1] + r1[i][1] + r1[n][1]) * 0.25f - cMid[1]
                val mz = (r0[i][2] + r0[n][2] + r1[i][2] + r1[n][2]) * 0.25f - cMid[2]
                val ao = if (mz < 0f) 0.70f else 1.0f
                sculpt.orientedQuad(r0[i], r0[n], r1[n], r1[i], mx, my, mz, matId, ao, ao, ao, ao)
            }
        }

        val bStart = barrelRing(0.49f)
        val bEnd = barrelRing(0.80f)
        connectTube(bStart, bEnd, 0.645f, COVER)

        // Close barrel front collar seam cleanly to nib neck
        val neckCentre = nib(0f, 0.49f, 0.123f)
        for (i in bStart.indices) {
            val n = (i + 1) % bStart.size
            sculpt.orientedTri(bStart[i], bStart[n], neckCentre, -ayX, -ayY, 0f, SILVER, 0.85f, 0.85f, 0.85f)
        }

        // Tapered closed 3D silver cap tail (ly = 0.80 .. 0.89)
        val tailTip = nib(0f, 0.89f, 0.088f)
        val endMid = nib(0f, 0.80f, barrelCenterZ(0.80f))
        for (i in bEnd.indices) {
            val n = (i + 1) % bEnd.size
            val mx = (bEnd[i][0] + bEnd[n][0]) * 0.5f - endMid[0]
            val my = (bEnd[i][1] + bEnd[n][1]) * 0.5f - endMid[1]
            val mz = (bEnd[i][2] + bEnd[n][2]) * 0.5f - endMid[2]
            sculpt.orientedTri(bEnd[i], bEnd[n], tailTip, mx + ayX * 0.03f, my + ayY * 0.03f, mz, SILVER)
        }

        // 3) Exact-fit 3D wrapped silver collar bands (never overhang past barrel!)
        for (ly in listOf(0.515f, 0.575f, 0.755f)) {
            val h = 0.011f
            val rBack = barrelRing(ly - h, 0f, 0f)
            val rBackOut = barrelRing(ly - h, 0.0055f, 0.0045f)
            val rFrontOut = barrelRing(ly + h, 0.0055f, 0.0045f)
            val rFront = barrelRing(ly + h, 0f, 0f)
            connectTube(rBackOut, rFrontOut, ly, SILVER)
            for (i in rBack.indices) {
                val n = (i + 1) % rBack.size
                sculpt.orientedQuad(rBack[i], rBack[n], rBackOut[n], rBackOut[i], -ayX, -ayY, 0f, SILVER, 0.80f, 0.80f, 1f, 1f)
                sculpt.orientedQuad(rFrontOut[i], rFrontOut[n], rFront[n], rFront[i], ayX, ayY, 0f, SILVER, 1f, 1f, 0.80f, 0.80f)
            }
        }

        // 4) Grounded pen-rest saddle under upper barrel (ly = 0.54 .. 0.78) so the barrel never floats in side views!
        val cr0 = 0.54f; val cr1 = 0.78f
        val (rx0, rz0) = barrelRadius(cr0)
        val (rx1, rz1) = barrelRadius(cr1)
        val cz0 = barrelCenterZ(cr0)
        val cz1 = barrelCenterZ(cr1)
        val topLoop = listOf(
            nib(-rx0 * 0.68f, cr0, cz0 - rz0 * 0.35f),
            nib(rx0 * 0.68f, cr0, cz0 - rz0 * 0.35f),
            nib(rx1 * 0.68f, cr1, cz1 - rz1 * 0.35f),
            nib(-rx1 * 0.68f, cr1, cz1 - rz1 * 0.35f),
        )
        val botLoop = listOf(
            nib(-rx0 * 0.76f, cr0 - 0.01f, DISC_ROOT),
            nib(rx0 * 0.76f, cr0 - 0.01f, DISC_ROOT),
            nib(rx1 * 0.76f, cr1 + 0.01f, DISC_ROOT),
            nib(-rx1 * 0.76f, cr1 + 0.01f, DISC_ROOT),
        )
        val crCenter = nib(0f, (cr0 + cr1) * 0.5f, DISC_ROOT)
        sculpt.outwardBand(botLoop, topLoop, crCenter[0], crCenter[1], 0.15f, COVER, aoA = 0.56f, aoB = 0.78f)
    }

    fun build(tier: BadgeTier?, halos: MutableList<BadgeHalo>) {
        val ink = if (tier == null) SILVER else INK
        buildBook(ink)
        buildPen(ink)

        if (tier != null) halos += BadgeHalo(0.06f, -0.01f, 0.160f, 0.24f, 0.28f, 0.54f)

        for ((i, angle) in listOf(-55, -31, 31, 55).withIndex()) {
            val radians = Math.toRadians(angle.toDouble())
            val x = 0.829f * sin(radians).toFloat()
            val y = -0.829f * cos(radians).toFloat()
            val lit = tier != null && i <= tier.index
            sculpt.ringJewel(
                x = x,
                y = y,
                w = 0.044f,
                h = 0.060f,
                bezelMat = SILVER,
                gemMat = if (lit) INK else COVER,
            )
            if (lit) halos += BadgeHalo(x, y, 0.106f, 0.090f, 0.095f, 0.72f)
        }
    }
}
