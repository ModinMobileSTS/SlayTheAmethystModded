package io.stamethyst.ui.badge

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Watertight 3D front die for the Last Ember badge:
 * - Flush-grounded blackened steel broken shield leaves with smooth domed curvature
 * - Rounded hemispherical gilt armor rivets seated cleanly on the curved plates
 * - Smooth-shaded cohesive multi-layer ember flame rooted solidly into the dark hearth bed
 * - Grounded upper ember sparks with zero floating undersides
 */
internal class LastEmberSculpture(private val sculpt: BadgeSculptBuilder) {
    private companion object {
        const val GILT = 5f
        const val STEEL = 15f
        const val FRACTURE = 16f
        const val AMBER = 17f
        const val FIRELIGHT = 18f
        const val CURVE_STEPS = 24
        const val DISC_ROOT = BadgeMeshBuilder.DISC_ROOT_Z
    }

    private fun point(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)

    fun build() {
        // 1) Grounded dark fracture hearth bed rooted cleanly at DISC_ROOT
        val bedOutline = listOf(
            0.01f to 0.576f, 0.30f to 0.424f, 0.24f to -0.29f,
            0.024f to -0.584f, -0.25f to -0.32f, -0.30f to 0.42f,
        )
        val bedOuter = bedOutline.map { (x, y) -> point(x, y, DISC_ROOT) }
        val bedMid = bedOutline.map { (x, y) -> point(x * 0.55f, y * 0.55f, 0.068f) }
        val hearth = point(0f, 0f, 0.073f)
        sculpt.outwardBand(bedOuter, bedMid, 0f, 0f, 0.8f, FRACTURE, aoA = 0.64f, aoB = 0.84f)
        for (i in bedMid.indices) {
            sculpt.frontTri(bedMid[i], bedMid[(i + 1) % bedMid.size], hearth, FRACTURE, 0.84f, 0.84f, 0.90f)
        }

        // 2) Flush-grounded broken shield leaves
        shieldLeaf(-1f, 0.043f)
        shieldLeaf(1f, -0.037f)

        // 3) Smooth-shaded, grounded multi-layer flame nestled cleanly within the fracture
        plume(
            material = AMBER,
            shoulderZ = 0.116f,
            baseZ = DISC_ROOT + 0.001f,
            ridgeScale = 0.24f,
            controls = listOf(
                Section(-0.014f, 0f, -0.313f), Section(-0.055f, 0.087f, -0.274f),
                Section(-0.069f, 0.162f, -0.136f), Section(-0.020f, 0.139f, -0.034f),
                Section(0.055f, 0.109f, 0.105f), Section(-0.065f, 0.060f, 0.185f),
                Section(0.079f, 0f, 0.376f),
            ),
        )
        plume(
            material = AMBER,
            shoulderZ = 0.112f,
            baseZ = DISC_ROOT + 0.001f,
            ridgeScale = 0.22f,
            controls = listOf(
                Section(0.005f, 0f, -0.271f), Section(0.087f, 0.054f, -0.193f),
                Section(0.168f, 0.059f, -0.042f), Section(0.143f, 0.033f, 0.028f),
                Section(0.121f, 0.025f, 0.079f), Section(0.135f, 0.015f, 0.130f),
                Section(0.149f, 0f, 0.154f),
            ),
        )
        plume(
            material = FIRELIGHT,
            shoulderZ = 0.144f,
            baseZ = 0.098f,
            ridgeScale = 0.30f,
            controls = listOf(
                Section(-0.015f, 0f, -0.246f), Section(-0.052f, 0.047f, -0.211f),
                Section(-0.063f, 0.061f, -0.141f), Section(-0.019f, 0.056f, -0.082f),
                Section(0.018f, 0.044f, -0.015f), Section(0.050f, 0.022f, 0.020f),
                Section(0.024f, 0f, 0.076f),
            ),
        )

        // 4) Grounded ember sparks (no floating underside)
        spark(-0.034f, 0.414f, 0.020f, 0.044f)
        spark(0.048f, 0.526f, 0.014f, 0.030f)
    }

    private fun shieldLeaf(side: Float, lift: Float) {
        val perimeter = listOf(
            0.091f to 0.623f, 0.204f to 0.546f, 0.344f to 0.488f, 0.458f to 0.460f,
            0.548f to 0.452f, 0.539f to 0.231f, 0.518f to 0.035f, 0.469f to -0.137f,
            0.390f to -0.278f, 0.293f to -0.405f, 0.174f to -0.518f, 0.045f to -0.614f,
        )
        val breakLine = if (side < 0f) listOf(
            0.126f to -0.422f, 0.086f to -0.327f, 0.169f to -0.215f, 0.145f to -0.121f,
            0.217f to -0.016f, 0.159f to 0.115f, 0.192f to 0.226f, 0.092f to 0.351f, 0.141f to 0.438f,
        ) else listOf(
            0.056f to -0.459f, 0.136f to -0.318f, 0.094f to -0.226f, 0.216f to -0.108f,
            0.183f to -0.018f, 0.232f to 0.091f, 0.137f to 0.204f, 0.175f to 0.301f, 0.081f to 0.425f,
        )
        val outline = perimeter + breakLine
        val scaleCx = 0.331f
        val bossWorldX = side * 0.38f
        val bossWorldY = lift + 0.05f

        fun tilt(y: Float) = 0.008f * y + side * 0.005f
        fun course(scale: Float, baseZ: Float, flatRoot: Boolean = false) = outline.map { (x, y) ->
            point(
                side * (scaleCx + (x - scaleCx) * scale),
                lift + y * scale,
                if (flatRoot) baseZ else baseZ + tilt(y),
            )
        }

        // Root is pinned flat at DISC_ROOT on BOTH leaves so neither side floats off the coin disc
        val root = course(1.025f, DISC_ROOT, flatRoot = true)
        val rim = course(1.00f, 0.092f)
        val lip = course(0.942f, 0.112f)
        val inset = course(0.889f, 0.098f)
        val face = course(0.857f, 0.112f)
        val bossZ = 0.142f + side * 0.005f

        for (i in outline.indices) {
            val next = (i + 1) % outline.size
            val broken = i >= perimeter.lastIndex
            val mx = (root[i][0] + root[next][0]) * 0.5f - bossWorldX
            val my = (root[i][1] + root[next][1]) * 0.5f - bossWorldY
            sculpt.orientedQuad(root[i], root[next], rim[next], rim[i], mx, my, 0.20f, FRACTURE, 0.56f, 0.56f, 0.88f, 0.88f)
            sculpt.frontQuad(rim[i], rim[next], lip[next], lip[i], if (broken) FRACTURE else GILT, 0.88f, 0.88f, 1.0f, 1.0f)
            sculpt.frontQuad(lip[i], lip[next], inset[next], inset[i], if (broken) STEEL else GILT, 0.98f, 0.98f, 0.72f, 0.72f)
            sculpt.frontQuad(inset[i], inset[next], face[next], face[i], STEEL, 0.74f, 0.74f, 0.96f, 0.96f)
        }

        // Smooth 4-ring spherical dome across the blackened steel plate (star-shaped center -> zero folded quads!)
        val domeFractions = floatArrayOf(0.0f, 0.36f, 0.68f, 0.94f)
        val domeRows = domeFractions.map { t ->
            val domeEase = sqrt((1f - (1f - t) * (1f - t)).coerceIn(0f, 1f))
            face.map { fPt ->
                val x = fPt[0] + (bossWorldX - fPt[0]) * t
                val y = fPt[1] + (bossWorldY - fPt[1]) * t
                val z = fPt[2] + (bossZ - fPt[2]) * domeEase
                point(x, y, z)
            }
        }
        sculpt.smoothGrid(domeRows, STEEL, closedCols = true, refOutZ = 1f) { r, _ ->
            0.94f + 0.06f * (r.toFloat() / domeFractions.lastIndex.toFloat())
        }
        val innerRing = domeRows.last()
        val boss = point(bossWorldX, bossWorldY, bossZ)
        for (i in innerRing.indices) {
            sculpt.frontTri(innerRing[i], innerRing[(i + 1) % innerRing.size], boss, STEEL, 1f, 1f, 1f)
        }

        // Seat rounded domed armor rivets cleanly onto the actual smooth dome plate
        for (i in listOf(3, 6, 9)) {
            val a = face[i]
            val b = face[i + 1]
            val t = 0.14f
            val domeEase = sqrt((1f - (1f - t) * (1f - t)).coerceIn(0f, 1f))
            val fx = (a[0] + b[0]) * 0.5f
            val fy = (a[1] + b[1]) * 0.5f
            val fz = (a[2] + b[2]) * 0.5f
            val seat = point(
                fx + (bossWorldX - fx) * t,
                fy + (bossWorldY - fy) * t,
                fz + (bossZ - fz) * domeEase,
            )
            domedRivet(seat)
        }
    }

    /** Smooth hemispherical armor rivet instead of a sharp 45-degree cone. */
    private fun domedRivet(seat: FloatArray) {
        val segs = 12
        fun ring(radius: Float, dz: Float) = List(segs) { i ->
            val angle = 2.0 * PI * i / segs
            point(
                seat[0] + radius * cos(angle).toFloat(),
                seat[1] + radius * sin(angle).toFloat(),
                seat[2] + dz,
            )
        }
        val foot = ring(0.020f, -0.004f)
        val base = ring(0.017f, 0.002f)
        val mid = ring(0.0125f, 0.007f)
        val top = ring(0.0055f, 0.010f)
        val apex = point(seat[0], seat[1], seat[2] + 0.0112f)

        sculpt.outwardBand(foot, base, seat[0], seat[1], 0.25f, FRACTURE, aoA = 0.62f, aoB = 0.85f)
        sculpt.smoothGrid(listOf(base, mid, top), GILT, closedCols = true, refOutZ = 1f) { r, _ ->
            0.88f + 0.12f * (r / 2f)
        }
        for (i in 0 until segs) {
            sculpt.frontTri(top[i], top[(i + 1) % segs], apex, GILT)
        }
    }

    private data class Section(val x: Float, val width: Float, val y: Float)

    /** Smooth-shaded, grounded curved flame ribbon with rounded convex cross-section. */
    private fun plume(
        material: Float,
        shoulderZ: Float,
        baseZ: Float,
        ridgeScale: Float,
        controls: List<Section>,
    ) {
        fun eval(a: Float, b: Float, c: Float, d: Float, t: Float): Float {
            val s = 1f - t
            return s * s * s * a + 3f * s * s * t * b + 3f * s * t * t * c + t * t * t * d
        }

        val samples = mutableListOf<Triple<Float, Float, Float>>()
        for (start in 0 until controls.lastIndex step 3) {
            val (a, b, c, d) = controls.subList(start, start + 4)
            val firstStep = if (start == 0) 0 else 1
            for (step in firstStep..CURVE_STEPS) {
                val t = step.toFloat() / CURVE_STEPS.toFloat()
                samples += Triple(
                    eval(a.x, b.x, c.x, d.x, t),
                    eval(a.y, b.y, c.y, d.y, t),
                    eval(a.width, b.width, c.width, d.width, t),
                )
            }
        }

        // Build a smooth 7-column convex cross-section from grounded left foot over rounded spine to right foot.
        // Keep a tiny non-zero tip radius (0.002f) so normals remain smooth and non-degenerate at both tips.
        val rows = samples.map { (x, y, rawW) ->
            val w = rawW.coerceAtLeast(0.002f)
            val tipFade = (rawW / 0.020f).coerceIn(0f, 1f)
            val shZ = baseZ + (shoulderZ - baseZ) * (0.45f + 0.55f * tipFade)
            val spineZ = shZ + rawW * ridgeScale
            val midZ = (baseZ + shZ) * 0.52f
            val lShoulderZ = shZ + rawW * ridgeScale * 0.62f
            val rShoulderZ = shZ + rawW * ridgeScale * 0.58f
            listOf(
                point(x - w * 1.05f, y, baseZ),
                point(x - w * 1.01f, y, midZ),
                point(x - w * 0.72f, y, lShoulderZ),
                point(x - w * 0.14f, y, spineZ),
                point(x + w * 0.68f, y, rShoulderZ),
                point(x + w * 1.01f, y, midZ),
                point(x + w * 1.05f, y, baseZ),
            )
        }
        sculpt.smoothGrid(rows, material, closedCols = false, refOutZ = 1f) { _, c ->
            when (c) {
                0, 6 -> 0.76f
                1, 5 -> 0.90f
                else -> 1.0f
            }
        }
    }

    /** Grounded ember spark seated cleanly into the dark hearth bed (zero floating underside). */
    private fun spark(x: Float, y: Float, width: Float, height: Float) {
        fun diamond(w: Float, h: Float, z: Float) = listOf(
            point(x - w, y, z),
            point(x + w * 0.65f, y + h, z),
            point(x + w, y, z),
            point(x - w * 0.65f, y - h, z),
        )
        val foot = diamond(width * 1.15f, height * 1.10f, DISC_ROOT)
        val collar = diamond(width, height, 0.072f)
        val peak = point(x, y, 0.092f)
        sculpt.outwardBand(foot, collar, x, y, 0.30f, FRACTURE, aoA = 0.65f, aoB = 0.92f)
        for (i in collar.indices) {
            sculpt.frontTri(collar[i], collar[(i + 1) % collar.size], peak, FIRELIGHT)
        }
    }
}
