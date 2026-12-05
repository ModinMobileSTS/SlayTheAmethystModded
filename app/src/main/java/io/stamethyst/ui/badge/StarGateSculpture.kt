package io.stamethyst.ui.badge

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Watertight 3D front die for the Star Gate badge:
 * - Grounded pointed Gothic arch with double-stepped watch-case mouldings rooted at DISC_ROOT
 * - Grounded architectural keystone finial seated cleanly into both arch apex and sapphire ring
 * - Grounded 8-pointed white-gold star nestled within the arch depth with a collet-seated ice gem
 * - Balanced staircase grounded flush into the coin disc with stepped riser AO
 * - Four bezel-set ice sapphires rooted solidly into the sapphire ring
 */
internal class StarGateSculpture(private val sculpt: BadgeSculptBuilder) {
    private companion object {
        const val GOLD = 5f
        const val NIGHT_SKY = 7f
        const val ICE = 8f
        const val UNLIT = 9f
        const val WHITE_GOLD = 10f
        const val DISC_ROOT = BadgeMeshBuilder.DISC_ROOT_Z
        const val PORTAL_SKY_Z = 0.060f
    }

    private fun point(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)

    // Each profile rises vertically from a jamb (inside the plinth) and sweeps to the pointed crown.
    private data class Moulding(val halfWidth: Float, val apex: Float, val z: Float, val ao: Float) {
        fun halfArch(side: Int): List<FloatArray> = buildList {
            add(floatArrayOf(side * halfWidth, -0.350f, z))
            for (i in 0..32) {
                val t = i / 32f
                add(
                    floatArrayOf(
                        side * halfWidth * (1f - t * t),
                        0.10f + (apex - 0.10f) * t * (1.30f - 0.30f * t),
                        z,
                    ),
                )
            }
        }
    }

    fun build(tier: BadgeTier?, halos: MutableList<BadgeHalo>) {
        // Two polished ridges separated by a narrow recessed fillet, rooted solidly into DISC_ROOT
        val mouldings = listOf(
            Moulding(0.394f, 0.801f, DISC_ROOT, 0.58f),
            Moulding(0.380f, 0.779f, 0.104f, 0.94f),
            Moulding(0.366f, 0.756f, 0.132f, 1.00f),
            Moulding(0.345f, 0.721f, 0.104f, 0.78f),
            Moulding(0.337f, 0.707f, 0.097f, 0.70f),
            Moulding(0.320f, 0.683f, 0.123f, 1.00f),
            Moulding(0.304f, 0.659f, 0.112f, 0.92f),
            Moulding(0.279f, 0.620f, 0.056f, 0.62f),
        )
        for (side in listOf(-1, 1)) {
            val profiles = mouldings.map { it.halfArch(side) }
            for (mIdx in 0 until mouldings.lastIndex) {
                val outer = profiles[mIdx]
                val inner = profiles[mIdx + 1]
                val aoOut = mouldings[mIdx].ao
                val aoIn = mouldings[mIdx + 1].ao
                // Smooth along the sweeping arch curve while keeping crisp ridge transitions between mouldings
                sculpt.smoothGrid(
                    rows = listOf(outer, inner),
                    matId = GOLD,
                    closedCols = false,
                    refOutX = if (mIdx == 0) side * 0.65f else if (mIdx == mouldings.lastIndex - 1) -side * 0.65f else 0f,
                    refOutY = 0f,
                    refOutZ = 1f,
                ) { r, _ -> if (r == 0) aoOut else aoIn }
            }

            // Fill portal sky opening cleanly at PORTAL_SKY_Z
            val opening = profiles.last().map { point(it[0], it[1], PORTAL_SKY_Z) }
            for (i in 1 until opening.size) {
                val low = opening[i - 1]
                val high = opening[i]
                val mid = point(0f, low[1], PORTAL_SKY_Z)
                sculpt.frontTri(low, high, mid, NIGHT_SKY)
                if (i < opening.lastIndex) {
                    sculpt.frontTri(high, point(0f, high[1], PORTAL_SKY_Z), mid, NIGHT_SKY)
                }
            }

            // Grounded impost and plinth collars (plinth wraps past jamb bottom at y = -0.350)
            val columnX = side * 0.336f
            ledge(columnX, 0.077f, 0.074f, 0.076f, 0.028f, 0.138f)
            ledge(columnX, -0.312f, 0.075f, 0.092f, 0.046f, 0.138f)
        }

        staircase()
        nestledStar(0f, 0.253f, 0.213f, 0.282f, 0.072f, tier)
        if (tier != null) halos += BadgeHalo(0f, 0.253f, 0.148f, 0.30f, 0.35f, 0.82f)

        // Grounded architectural keystone finial rooted solidly into the sapphire ring & arch crown
        groundedFinial(0f, 0.779f, 0.040f, 0.084f)

        // Four bezel-set ice sapphires rooted solidly into the sapphire glass ring
        for ((i, angle) in listOf(-48, -25, 25, 48).withIndex()) {
            val rad = Math.toRadians(angle.toDouble())
            val x = 0.829f * sin(rad).toFloat()
            val y = 0.829f * cos(rad).toFloat()
            val lit = tier != null && i <= tier.index
            sculpt.ringJewel(
                x = x,
                y = y,
                w = 0.032f,
                h = 0.045f,
                bezelMat = GOLD,
                gemMat = if (lit) ICE else UNLIT,
            )
            if (lit) halos += BadgeHalo(x, y, 0.106f, 0.088f, 0.092f, 0.80f)
        }
    }

    private fun groundedFinial(cx: Float, cy: Float, width: Float, height: Float) {
        fun diamond(w: Float, h: Float, z: Float) = listOf(
            point(cx, cy + h, z),
            point(cx - w, cy, z),
            point(cx, cy - h, z),
            point(cx + w, cy, z),
        )
        val foot = diamond(width * 1.12f, height * 1.05f, BadgeMeshBuilder.RING_ROOT_Z)
        val mid = diamond(width * 0.92f, height * 0.92f, 0.114f)
        val crown = point(cx, cy, 0.140f)
        sculpt.outwardBand(foot, mid, cx, cy, 0.28f, GOLD, aoA = 0.60f, aoB = 0.98f)
        for (i in 0 until 4) {
            sculpt.frontTri(mid[i], mid[(i + 1) % 4], crown, GOLD, 0.96f, 0.96f, 1.0f)
        }
    }

    private fun staircase() {
        val pitch = 0.118f
        for (step in 0..3) {
            val y = -0.110f - step * pitch
            val level = 0.086f + step * 0.011f
            fun course(t: Float, z: Float): List<FloatArray> {
                val w = 0.076f + 0.075f * (step + t)
                val row = y - t * pitch
                return listOf(
                    point(-w, row, DISC_ROOT),
                    point(-w + 0.011f, row, z),
                    point(w - 0.011f, row, z),
                    point(w, row, DISC_ROOT),
                )
            }
            val courses = listOf(
                course(0f, level) to 0.88f,
                course(0.65f, level + 0.008f) to 0.98f,
                course(0.72f, level + 0.011f) to 1.00f,
                course(0.80f, level + 0.008f) to 0.86f,
                course(0.86f, level - 0.004f) to 0.68f,
                course(1f, DISC_ROOT) to 0.58f,
            )
            for (cIdx in 0 until courses.lastIndex) {
                val (far, aoFar) = courses[cIdx]
                val (near, aoNear) = courses[cIdx + 1]
                // Left cheek, center tread/riser, right cheek
                sculpt.orientedQuad(far[0], far[1], near[1], near[0], -1f, 0f, 0.35f, GOLD, 0.60f, aoFar, aoNear, 0.60f)
                sculpt.frontQuad(far[1], far[2], near[2], near[1], GOLD, aoFar, aoFar, aoNear, aoNear)
                sculpt.orientedQuad(far[2], far[3], near[3], near[2], 1f, 0f, 0.35f, GOLD, aoFar, 0.60f, 0.60f, aoNear)
            }
            // Close the back vertical riser cleanly (+Y outward normal)
            val back = courses.first().first
            sculpt.orientedQuad(back[0], back[1], back[2], back[3], 0f, 1f, 0.1f, GOLD, 0.60f, 0.86f, 0.86f, 0.60f)
        }
    }

    private fun ledge(cx: Float, y: Float, topWidth: Float, lipWidth: Float, depth: Float, z: Float) {
        fun outline(top: Float, lip: Float, back: Float, front: Float, level: Float) = listOf(
            point(cx - top, back, level),
            point(cx + top, back, level),
            point(cx + lip, front, level),
            point(cx - lip, front, level),
        )
        val foot = outline(topWidth, lipWidth, y, y - depth, DISC_ROOT)
        val top = outline(topWidth * 0.94f, lipWidth * 0.92f, y - depth * 0.08f, y - depth * 0.68f, z)
        sculpt.frontQuad(top[0], top[1], top[2], top[3], GOLD)
        sculpt.outwardBand(foot, top, cx, y - depth * 0.5f, 0.25f, GOLD, aoA = 0.58f, aoB = 1.0f)
    }

    private fun nestledStar(cx: Float, cy: Float, width: Float, height: Float, waist: Float, tier: BadgeTier?) {
        // Grounded perimeter skirt seated cleanly inside PORTAL_SKY_Z -> sculpted white-gold star peak (0.128)
        val foot = ArrayList<FloatArray>(16)
        val rim = ArrayList<FloatArray>(16)
        for (i in 0 until 16) {
            val angle = i * PI / 8
            val span = when {
                i % 2 == 1 -> waist
                i % 4 == 2 -> width * 0.54f
                i % 8 == 0 -> width
                else -> height
            }
            val dx = cos(angle).toFloat() * span
            val dy = sin(angle).toFloat() * span
            foot += point(cx + dx * 1.03f, cy + dy * 1.03f, PORTAL_SKY_Z - 0.002f)
            rim += point(cx + dx, cy + dy, if (i % 2 == 0) 0.074f else 0.092f)
        }
        val peak = point(cx, cy, 0.128f)
        sculpt.outwardBand(foot, rim, cx, cy, 0.30f, WHITE_GOLD, aoA = 0.64f, aoB = 0.94f)
        for (i in rim.indices) {
            sculpt.frontTri(rim[i], rim[(i + 1) % rim.size], peak, WHITE_GOLD, 0.92f, 0.92f, 1.0f)
        }

        // Seated center ice sapphire inside a white-gold collet embedded cleanly into the star core
        fun diamond(w: Float, h: Float, z: Float) = listOf(
            point(cx, cy + h, z),
            point(cx - w, cy, z),
            point(cx, cy - h, z),
            point(cx + w, cy, z),
        )
        val colletFoot = diamond(0.044f, 0.058f, 0.100f)
        val colletRim = diamond(0.039f, 0.052f, 0.126f)
        val colletSeat = diamond(0.031f, 0.042f, 0.122f)
        val gemBase = diamond(0.033f, 0.044f, 0.121f)
        val gemCrown = point(cx, cy, 0.145f)
        val gemMat = if (tier == null) UNLIT else ICE

        sculpt.outwardBand(colletFoot, colletRim, cx, cy, 0.30f, WHITE_GOLD, aoA = 0.72f, aoB = 1.0f)
        for (i in 0 until 4) {
            val next = (i + 1) % 4
            sculpt.frontQuad(colletRim[i], colletRim[next], colletSeat[next], colletSeat[i], WHITE_GOLD, 1f, 1f, 0.78f, 0.78f)
            sculpt.frontTri(gemBase[i], gemBase[next], gemCrown, gemMat, 0.90f, 0.90f, 1.0f)
        }
    }
}
