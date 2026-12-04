package io.stamethyst.ui.badge

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Two broken leaves of blackened steel around a single flame of hot enamel. */
internal class LastEmberSculpture(private val triangle: BadgeFacet) {
    private companion object {
        const val GILT = 5f
        const val STEEL = 15f
        const val FRACTURE = 16f
        const val AMBER = 17f
        const val FIRELIGHT = 18f
        const val CURVE_STEPS = 28
    }

    private fun point(x: Float, y: Float, z: Float) = floatArrayOf(x, y, z)

    fun build() {
        // The dark bed is visible only through the break. It sits well below both torn edges.
        val bed = listOf(
            point(.01f, .576f, .048f), point(.30f, .424f, .048f), point(.24f, -.29f, .048f),
            point(.024f, -.584f, .048f), point(-.25f, -.32f, .048f), point(-.30f, .42f, .048f),
        )
        val hearth = point(0f, 0f, .081f)
        for (i in bed.indices) triangle(bed[i], bed[(i + 1) % bed.size], hearth, FRACTURE)

        shieldLeaf(-1f, .043f)
        shieldLeaf(1f, -.037f)

        // Each group of four sections is a cubic. Consecutive curves share their end section.
        plume(AMBER, .146f, .075f, listOf(
            Section(-.014f, 0f, -.313f), Section(-.055f, .087f, -.274f),
            Section(-.069f, .162f, -.136f), Section(-.020f, .139f, -.034f),
            Section(.055f, .109f, .105f), Section(-.065f, .060f, .185f),
            Section(.079f, 0f, .376f),
        ))
        plume(AMBER, .143f, .075f, listOf(
            Section(.005f, 0f, -.271f), Section(.087f, .054f, -.193f),
            Section(.168f, .059f, -.042f), Section(.143f, .033f, .028f),
            Section(.121f, .025f, .079f), Section(.135f, .015f, .130f),
            Section(.149f, 0f, .154f),
        ))
        plume(FIRELIGHT, .222f, .161f, listOf(
            Section(-.015f, 0f, -.246f), Section(-.052f, .047f, -.211f),
            Section(-.063f, .061f, -.141f), Section(-.019f, .056f, -.082f),
            Section(.018f, .044f, -.015f), Section(.050f, .022f, .020f),
            Section(.024f, 0f, .076f),
        ))
        spark(-.034f, .414f, .019f, .044f)
        spark(.048f, .526f, .013f, .030f)
    }

    private fun shieldLeaf(side: Float, lift: Float) {
        // Follow the rolled perimeter from the broken crown, around the shoulder, to the point.
        // Return along the untrimmed fracture; its notches need not mirror the opposite leaf.
        val perimeter = listOf(
            .091f to .623f, .204f to .546f, .344f to .488f, .458f to .460f,
            .548f to .452f, .539f to .231f, .518f to .035f, .469f to -.137f,
            .390f to -.278f, .293f to -.405f, .174f to -.518f, .045f to -.614f,
        )
        val breakLine = if (side < 0f) listOf(
            .126f to -.422f, .086f to -.327f, .169f to -.215f, .145f to -.121f,
            .217f to -.016f, .159f to .115f, .192f to .226f, .092f to .351f, .141f to .438f,
        ) else listOf(
            .056f to -.459f, .136f to -.318f, .094f to -.226f, .216f to -.108f,
            .183f to -.018f, .232f to .091f, .137f to .204f, .175f to .301f, .081f to .425f,
        )
        val outline = perimeter + breakLine
        val bossX = .331f
        fun course(scale: Float, z: Float) = outline.map { (x, y) ->
            point(side * (bossX + (x - bossX) * scale), lift + y * scale,
                z + .015f * y + side * .009f)
        }
        val root = course(1.02f, .059f)
        val rim = course(1f, .117f)
        val lip = course(.942f, .145f)
        val inset = course(.889f, .124f)
        val face = course(.857f, .147f)
        val boss = point(side * bossX, lift, .202f + side * .009f)
        for (i in outline.indices) {
            val next = (i + 1) % outline.size
            fun strip(a: List<FloatArray>, b: List<FloatArray>, material: Float) {
                triangle(a[i], a[next], b[next], material)
                triangle(a[i], b[next], b[i], material)
            }
            val broken = i >= perimeter.lastIndex
            strip(root, rim, FRACTURE)
            strip(rim, lip, if (broken) FRACTURE else GILT)
            strip(lip, inset, if (broken) STEEL else GILT)
            strip(inset, face, STEEL)
            triangle(face[i], face[next], boss, STEEL)
        }
        // Seat each rivet on its actual plate facet, just inside the rolled edge.
        for (i in listOf(3, 6, 9)) {
            val a = face[i]
            val b = face[i + 1]
            val seat = FloatArray(3) { k -> (a[k] + b[k]) * .45f + boss[k] * .1f }
            rivet(seat)
        }
    }

    private fun rivet(seat: FloatArray) {
        fun ring(radius: Float, dz: Float) = List(12) { i ->
            val angle = 2 * PI * i / 12
            point(seat[0] + radius * cos(angle).toFloat(), seat[1] + radius * sin(angle).toFloat(), seat[2] + dz)
        }
        val foot = ring(.022f, -.004f)
        val rim = ring(.017f, .006f)
        val head = point(seat[0], seat[1], seat[2] + .017f)
        for (i in rim.indices) {
            val next = (i + 1) % rim.size
            triangle(foot[i], foot[next], rim[next], FRACTURE)
            triangle(foot[i], rim[next], rim[i], FRACTURE)
            triangle(rim[i], rim[next], head, GILT)
        }
    }

    private data class Section(val x: Float, val width: Float, val y: Float)

    /** A curved ribbon with a raised spine. Both tips close to a single point. */
    private fun plume(material: Float, z: Float, baseZ: Float, controls: List<Section>) {
        var previous = controls.first().let { point(it.x, it.y, z) }
        var left = previous
        var right = previous
        var leftFoot = point(previous[0], previous[1], baseZ)
        var rightFoot = leftFoot
        for (start in 0 until controls.lastIndex step 3) {
            val (a, b, c, d) = controls.subList(start, start + 4)
            for (step in 1..CURVE_STEPS) {
                val t = step.toFloat() / CURVE_STEPS
                val s = 1f - t
                fun cubic(a: Float, b: Float, c: Float, d: Float) =
                    s * s * s * a + 3 * s * s * t * b + 3 * s * t * t * c + t * t * t * d
                val x = cubic(a.x, b.x, c.x, d.x)
                val y = cubic(a.y, b.y, c.y, d.y)
                val w = cubic(a.width, b.width, c.width, d.width)
                val l = point(x - w, y, z)
                val r = point(x + w, y, z)
                val spine = point(x - w * .15f, y, z + w * .54f)
                val lf = point(x - w * 1.045f, y, baseZ)
                val rf = point(x + w * 1.045f, y, baseZ)
                triangle(leftFoot, left, l, material)
                triangle(leftFoot, l, lf, material)
                triangle(rightFoot, r, right, material)
                triangle(rightFoot, rf, r, material)
                if (start != 0 || step != 1) {
                    triangle(left, previous, spine, material)
                    triangle(previous, right, spine, material)
                }
                if (w > 0f) {
                    triangle(left, spine, l, material)
                    triangle(right, r, spine, material)
                }
                left = l
                previous = spine
                right = r
                leftFoot = lf
                rightFoot = rf
            }
        }
    }

    private fun spark(x: Float, y: Float, width: Float, height: Float) {
        val edge = listOf(point(x - width, y, .097f), point(x + width * .7f, y + height, .097f),
            point(x + width, y, .097f), point(x - width * .7f, y - height, .097f))
        val peak = point(x, y, .130f)
        for (i in edge.indices) triangle(edge[i], edge[(i + 1) % edge.size], peak, FIRELIGHT)
    }
}
