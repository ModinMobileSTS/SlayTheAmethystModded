package io.stamethyst.ui.badge

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

internal typealias BadgeFacet = (FloatArray, FloatArray, FloatArray, Float) -> Unit

/** An elliptical pool of light in the plane of the die; z is the height of its emitter. */
internal data class BadgeHalo(
    val x: Float, val y: Float, val z: Float,
    val radiusX: Float, val radiusY: Float, val strength: Float,
)

internal class BadgeMeshData(
    val positions: FloatArray,
    val normals: FloatArray,
    val tangents: FloatArray,
    val uvs: FloatArray,
    val meta: FloatArray,
    val indices: ShortArray,
    val opaqueIndexCount: Int = indices.size,
) {
    val vertexCount: Int get() = positions.size / 3
    val triangleCount: Int get() = indices.size / 3

    fun toDirectFloatBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }

    fun toDirectShortBuffer(data: ShortArray): ShortBuffer =
        ByteBuffer.allocateDirect(data.size * 2)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()
            .apply {
                put(data)
                position(0)
            }
}

private class FloatList(initialCapacity: Int = 256) {
    private var data = FloatArray(initialCapacity)
    var size: Int = 0
        private set

    fun add(v: Float) {
        ensureCapacity(size + 1)
        data[size++] = v
    }

    fun add2(a: Float, b: Float) {
        ensureCapacity(size + 2)
        data[size++] = a
        data[size++] = b
    }

    fun add3(a: Float, b: Float, c: Float) {
        ensureCapacity(size + 3)
        data[size++] = a
        data[size++] = b
        data[size++] = c
    }

    private fun ensureCapacity(needed: Int) {
        if (needed <= data.size) return
        var newCap = data.size * 2
        while (newCap < needed) newCap *= 2
        data = data.copyOf(newCap)
    }

    fun toFloatArray(): FloatArray = data.copyOf(size)
}

private class ShortList(initialCapacity: Int = 256) {
    private var data = ShortArray(initialCapacity)
    var size: Int = 0
        private set

    fun addTriangle(a: Int, b: Int, c: Int) {
        ensureCapacity(size + 3)
        data[size++] = a.toShort()
        data[size++] = b.toShort()
        data[size++] = c.toShort()
    }

    fun addQuadIndices(a0: Int, a1: Int, b0: Int, b1: Int) {
        ensureCapacity(size + 6)
        data[size++] = a0.toShort()
        data[size++] = a1.toShort()
        data[size++] = b0.toShort()
        data[size++] = b0.toShort()
        data[size++] = a1.toShort()
        data[size++] = b1.toShort()
    }

    private fun ensureCapacity(needed: Int) {
        if (needed <= data.size) return
        var newCap = data.size * 2
        while (newCap < needed) newCap *= 2
        data = data.copyOf(newCap)
    }

    fun toShortArray(): ShortArray = data.copyOf(size)
}

/**
 * Builds the Direction-C sculptural 3D medallion geometry:
 * - Double-stepped mirror-gold watchmaker coin rim & inner bezel (Mat 3)
 * - Domed starry amethyst glass ring (Mat 2)
 * - Front concentric-lathed satin gold disc with analytical crescent V-grooves (Mat 1)
 * - Flush inlaid curved-trapezoid bottom tier plate for Roman numerals I/II/III/IV (Mat 6)
 * - Custom front sculpture and tier lights
 * - Clean full satin champagne-gold commemorative reverse face + 3D recessed groove (Mat 4 & 3)
 */
internal object BadgeMeshBuilder {

    private const val RING_SEGMENTS = 128

    fun buildReliefMesh(frontRelief: (Float, Float) -> Float): BadgeMeshData =
        buildCoin(frontRelief, null)

    fun buildStarGateMesh(tier: BadgeTier?): BadgeMeshData =
        buildCoin(null) { facet, halos -> StarGateSculpture(facet).build(tier, halos) }

    fun buildRuneCompilerMesh(tier: BadgeTier?): BadgeMeshData =
        buildCoin(null) { facet, halos -> RuneCompilerSculpture(facet).build(tier, halos) }

    fun buildModArchiveMesh(tier: BadgeTier?): BadgeMeshData =
        buildCoin(null) { facet, halos -> ModArchiveSculpture(facet).build(tier, halos) }

    fun buildLastEmberMesh(): BadgeMeshData = buildCoin(null) { facet, halos ->
        LastEmberSculpture(facet).build()
        halos += BadgeHalo(-.015f, -.05f, .256f, .49f, .56f, .83f)
        halos += BadgeHalo(.04f, .25f, .155f, .16f, .30f, .42f)
    }

    private fun buildCoin(
        frontRelief: ((Float, Float) -> Float)?,
        sculptFront: ((BadgeFacet, MutableList<BadgeHalo>) -> Unit)?,
    ): BadgeMeshData {
        val pos = FloatList(20_000)
        val nor = FloatList(20_000)
        val tan = FloatList(20_000)
        val uv = FloatList(14_000)
        val meta = FloatList(14_000)
        val indices = ShortList(22_000)
        val halos = mutableListOf<BadgeHalo>()

        fun pushV(
            x: Float,
            y: Float,
            z: Float,
            nx: Float,
            ny: Float,
            nz: Float,
            tx: Float,
            ty: Float,
            tz: Float,
            u: Float,
            v: Float,
            matId: Float,
            ao: Float,
        ): Int {
            val idx = pos.size / 3
            pos.add3(x, y, z)
            val nl = hypot(hypot(nx.toDouble(), ny.toDouble()), nz.toDouble()).toFloat().let {
                if (it > 0f) it else 1f
            }
            nor.add3(nx / nl, ny / nl, nz / nl)
            val tl = hypot(hypot(tx.toDouble(), ty.toDouble()), tz.toDouble()).toFloat().let {
                if (it > 0f) it else 1f
            }
            tan.add3(tx / tl, ty / tl, tz / tl)
            uv.add2(u, v)
            meta.add2(matId, ao)
            return idx
        }

        fun addRingStrip(
            rA: Float,
            zA: Float,
            nrA: Float,
            nzA: Float,
            aoA: Float,
            rB: Float,
            zB: Float,
            nrB: Float,
            nzB: Float,
            aoB: Float,
            matId: Float,
        ) {
            val base = pos.size / 3
            for (i in 0..RING_SEGMENTS) {
                val th = (i.toDouble() / RING_SEGMENTS) * PI * 2.0
                val c = cos(th).toFloat()
                val s = sin(th).toFloat()
                val ax = c * rA
                val ay = s * rA
                val bx = c * rB
                val by = s * rB
                pushV(ax, ay, zA, c * nrA, s * nrA, nzA, -s, c, 0f, ax * 0.5f + 0.5f, 0.5f - ay * 0.5f, matId, aoA)
                pushV(bx, by, zB, c * nrB, s * nrB, nzB, -s, c, 0f, bx * 0.5f + 0.5f, 0.5f - by * 0.5f, matId, aoB)
            }
            for (i in 0 until RING_SEGMENTS) {
                val a0 = base + i * 2
                indices.addQuadIndices(a0, a0 + 2, a0 + 1, a0 + 3)
            }
        }

        fun addArcStrip(
            aStart: Double,
            aEnd: Double,
            segs: Int,
            rA: Float,
            zA: Float,
            nrA: Float,
            nzA: Float,
            aoA: Float,
            rB: Float,
            zB: Float,
            nrB: Float,
            nzB: Float,
            aoB: Float,
            matId: Float,
            customUv: ((Float, Boolean) -> Pair<Float, Float>)? = null,
        ) {
            val base = pos.size / 3
            for (i in 0..segs) {
                val f = i.toFloat() / segs.toFloat()
                val th = aStart + (aEnd - aStart) * f.toDouble()
                val c = cos(th).toFloat()
                val s = sin(th).toFloat()
                val ax = c * rA
                val ay = s * rA
                val bx = c * rB
                val by = s * rB
                val uvA = customUv?.invoke(f, false) ?: Pair(ax * 0.5f + 0.5f, 0.5f - ay * 0.5f)
                val uvB = customUv?.invoke(f, true) ?: Pair(bx * 0.5f + 0.5f, 0.5f - by * 0.5f)
                pushV(ax, ay, zA, c * nrA, s * nrA, nzA, -s, c, 0f, uvA.first, uvA.second, matId, aoA)
                pushV(bx, by, zB, c * nrB, s * nrB, nzB, -s, c, 0f, uvB.first, uvB.second, matId, aoB)
            }
            for (i in 0 until segs) {
                val a0 = base + i * 2
                indices.addQuadIndices(a0, a0 + 2, a0 + 1, a0 + 3)
            }
        }

        // --- A. SLIM DOUBLE-STEPPED WATCHMAKER COIN EDGE & OUTER FRAME (Mat 3.0) ---
        addRingStrip(0.996f, -0.036f, 0.98f, -0.20f, 0.90f, 1.000f, -0.012f, 1.00f, 0.00f, 1.00f, 3.0f)
        addRingStrip(1.000f, -0.012f, 1.00f, 0.00f, 0.72f, 0.995f, 0.000f, 1.00f, 0.00f, 0.62f, 3.0f)
        addRingStrip(0.995f, 0.000f, 1.00f, 0.00f, 0.62f, 1.000f, 0.012f, 1.00f, 0.00f, 1.00f, 3.0f)
        addRingStrip(1.000f, 0.012f, 1.00f, 0.00f, 1.00f, 0.996f, 0.036f, 0.98f, 0.20f, 0.98f, 3.0f)

        // Double-stepped front outer gold bezel
        addRingStrip(0.996f, 0.036f, 0.72f, 0.69f, 1.00f, 0.976f, 0.055f, 0.20f, 0.980f, 1.00f, 3.0f)
        addRingStrip(0.976f, 0.055f, 0.00f, 1.00f, 1.00f, 0.952f, 0.055f, -0.14f, 0.990f, 0.98f, 3.0f)
        addRingStrip(0.952f, 0.055f, -0.65f, 0.76f, 0.80f, 0.938f, 0.043f, -0.72f, 0.69f, 0.68f, 3.0f)

        // --- B. DEEP COSMIC STARRY AMETHYST GLASS RING (Mat 2.0, r = 0.718 .. 0.940) ---
        val domeSteps = 8
        val rOut = 0.940f
        val rIn = 0.718f
        val rMid = (rOut + rIn) * 0.5f
        val rHalf = (rOut - rIn) * 0.5f
        for (k in 0 until domeSteps) {
            val t0 = k.toFloat() / domeSteps
            val t1 = (k + 1).toFloat() / domeSteps
            val u0 = 1.0f - t0 * 2.0f
            val u1 = 1.0f - t1 * 2.0f
            val ra = rMid + u0 * rHalf
            val rb = rMid + u1 * rHalf
            val za = 0.043f + 0.014f * sqrt(max(0f, 1.0f - u0 * u0 * 0.88f))
            val zb = 0.043f + 0.014f * sqrt(max(0f, 1.0f - u1 * u1 * 0.88f))
            val nra = u0 * 0.36f
            val nza = sqrt(max(0.05f, 1.0f - nra * nra))
            val nrb = u1 * 0.36f
            val nzb = sqrt(max(0.05f, 1.0f - nrb * nrb))
            addRingStrip(ra, za, nra, nza, 0.96f, rb, zb, nrb, nzb, 0.96f, 2.0f)
        }

        // --- C. SLEEK RAISED INNER MIRROR-GOLD BEZEL RING (Mat 3.0, r = 0.688 .. 0.720) ---
        addRingStrip(0.720f, 0.043f, 0.68f, 0.73f, 0.76f, 0.708f, 0.056f, 0.16f, 0.987f, 1.00f, 3.0f)
        addRingStrip(0.708f, 0.056f, 0.00f, 1.00f, 1.00f, 0.696f, 0.056f, -0.16f, 0.987f, 1.00f, 3.0f)
        addRingStrip(0.696f, 0.056f, -0.65f, 0.76f, 0.84f, 0.686f, 0.045f, -0.32f, 0.947f, 0.80f, 3.0f)

        // --- D. FRONT CONCENTRIC-LATHED SATIN GOLD DISC (Mat 1.0) ---
        val fCenter = pushV(0f, 0f, 0.045f + (frontRelief?.invoke(0f, 0f) ?: 0f),
            0f, 0f, 1f, 1f, 0f, 0f, 0.5f, 0.5f, 1.0f, 1.0f)
        val rings = if (frontRelief == null) 1 else 48
        for (ring in 1..rings) {
            val start = pos.size / 3
            val radius = 0.688 * ring / rings
            for (i in 0..RING_SEGMENTS) {
                val th = i * 2.0 * PI / RING_SEGMENTS
                val x = (cos(th) * radius).toFloat()
                val y = (sin(th) * radius).toFloat()
                val dx = frontRelief?.let { (it(x + 0.01f, y) - it(x - 0.01f, y)) / 0.02f } ?: 0f
                val dy = frontRelief?.let { (it(x, y + 0.01f) - it(x, y - 0.01f)) / 0.02f } ?: 0f
                pushV(x, y, 0.045f + (frontRelief?.invoke(x, y) ?: 0f),
                    -dx, -dy, 1f, 1f, 0f, dx, 0.5f + x / 0.688f * 0.48f,
                    0.5f - y / 0.688f * 0.48f, 1.0f, 0.92f)
            }
            for (i in 0 until RING_SEGMENTS) {
                val outer = start + i
                if (ring == 1) indices.addTriangle(fCenter, outer, outer + 1)
                else {
                    val inner = outer - RING_SEGMENTS - 1
                    indices.addTriangle(inner, outer, outer + 1)
                    indices.addTriangle(inner, outer + 1, inner + 1)
                }
            }
        }

        // --- E. FLUSH INLAID BOTTOM CURVED-TRAPEZOID GOLD TIER PLATE (Mat 6.0 + Mat 3.0 Chamfer) ---
        val pA0 = -PI / 2.0 - 0.245
        val pA1 = -PI / 2.0 + 0.245
        val pSegs = 24
        val pRin = 0.720f
        val pRout = 0.942f
        val pZtop = 0.070f
        val pZbase = 0.042f
        val pBev = 0.014f

        addArcStrip(
            pA0 + 0.020, pA1 - 0.020, pSegs,
            pRout - pBev, pZtop, 0f, 1f, 1.0f,
            pRin + pBev, pZtop, 0f, 1f, 1.0f,
            6.0f,
        ) { f, isInner -> Pair(f, if (isInner) 0.0f else 1.0f) }

        addArcStrip(pA0 + 0.020, pA1 - 0.020, pSegs, pRin + pBev, pZtop, -0.58f, 0.81f, 1.0f, pRin, pZbase, -0.82f, 0.57f, 0.48f, 3.0f)
        addArcStrip(pA0 + 0.020, pA1 - 0.020, pSegs, pRout, pZbase, 0.82f, 0.57f, 0.48f, pRout - pBev, pZtop, 0.58f, 0.81f, 1.0f, 3.0f)

        fun addFlatTri(
            a: FloatArray,
            b: FloatArray,
            c: FloatArray,
            matId: Float,
            aoA: Float,
            aoB: Float,
            aoC: Float,
            dirSign: Float,
        ) {
            var p1 = b
            var p2 = c
            var a1 = aoB
            var a2 = aoC
            val ux = p1[0] - a[0]
            val uy = p1[1] - a[1]
            val uz = p1[2] - a[2]
            val vx = p2[0] - a[0]
            val vy = p2[1] - a[1]
            val vz = p2[2] - a[2]
            var nx = uy * vz - uz * vy
            var ny = uz * vx - ux * vz
            var nz = ux * vy - uy * vx
            if (dirSign != 0f && nz * dirSign < 0f) {
                val tmp = p1
                p1 = p2
                p2 = tmp
                val tmpA = a1
                a1 = a2
                a2 = tmpA
                nx = -nx
                ny = -ny
                nz = -nz
            }
            val i0 = pushV(a[0], a[1], a[2], nx, ny, nz, ux, uy, uz, 0.5f, 0.5f, matId, aoA)
            val i1 = pushV(p1[0], p1[1], p1[2], nx, ny, nz, ux, uy, uz, 0.5f, 0.5f, matId, a1)
            val i2 = pushV(p2[0], p2[1], p2[2], nx, ny, nz, ux, uy, uz, 0.5f, 0.5f, matId, a2)
            indices.addTriangle(i0, i1, i2)
        }

        fun addFlatQuad(
            a: FloatArray,
            b: FloatArray,
            c: FloatArray,
            d: FloatArray,
            matId: Float,
            ao0: Float,
            ao1: Float,
            ao2: Float,
            ao3: Float,
            dirSign: Float,
        ) {
            addFlatTri(a, b, c, matId, ao0, ao1, ao2, dirSign)
            addFlatTri(a, c, d, matId, ao0, ao2, ao3, dirSign)
        }

        for (side in intArrayOf(-1, 1)) {
            val aOut = if (side < 0) pA0 else pA1
            val aIn = if (side < 0) pA0 + 0.020 else pA1 - 0.020
            val tIn = floatArrayOf((cos(aIn) * (pRin + pBev)).toFloat(), (sin(aIn) * (pRin + pBev)).toFloat(), pZtop)
            val tOut = floatArrayOf((cos(aIn) * (pRout - pBev)).toFloat(), (sin(aIn) * (pRout - pBev)).toFloat(), pZtop)
            val bIn = floatArrayOf((cos(aOut) * pRin).toFloat(), (sin(aOut) * pRin).toFloat(), pZbase)
            val bOut = floatArrayOf((cos(aOut) * pRout).toFloat(), (sin(aOut) * pRout).toFloat(), pZbase)
            addFlatQuad(tIn, tOut, bOut, bIn, 3.0f, 1.0f, 1.0f, 0.45f, 0.45f, 1.0f)
        }

        // --- F. BACK MIRROR CHAMFER + STEPPED LIP + 3D RECESSED GROOVE + SATIN FACE (Mat 3 & 4) ---
        addRingStrip(0.972f, -0.045f, 0.55f, -0.83f, 0.98f, 0.996f, -0.036f, 0.72f, -0.69f, 0.96f, 3.0f)
        addRingStrip(0.950f, -0.049f, 0.00f, -1.00f, 1.00f, 0.972f, -0.045f, 0.25f, -0.968f, 1.00f, 3.0f)
        addRingStrip(0.938f, -0.044f, -0.52f, -0.85f, 0.88f, 0.950f, -0.049f, -0.25f, -0.968f, 0.96f, 3.0f)
        addRingStrip(0.708f, -0.044f, 0.00f, -1.00f, 0.95f, 0.940f, -0.044f, 0.00f, -1.00f, 0.94f, 4.0f)
        addRingStrip(0.702f, -0.037f, 0.65f, -0.76f, 0.58f, 0.708f, -0.044f, 0.45f, -0.89f, 0.90f, 3.0f)
        addRingStrip(0.696f, -0.044f, -0.65f, -0.76f, 0.92f, 0.702f, -0.037f, -0.45f, -0.89f, 0.58f, 3.0f)

        val backCenter = pushV(0f, 0f, -0.044f, 0f, 0f, -1f, -1f, 0f, 0f, 0.5f, 0.5f, 4.0f, 1.0f)
        val bRing = pos.size / 3
        for (i in 0..RING_SEGMENTS) {
            val th = (i.toDouble() / RING_SEGMENTS) * PI * 2.0
            val x = (cos(th) * 0.698).toFloat()
            val y = (sin(th) * 0.698).toFloat()
            pushV(
                x, y, -0.044f,
                0f, 0f, -1f,
                -1f, 0f, 0f,
                0.5f - (x / 0.974f) * 0.485f,
                0.5f - (y / 0.974f) * 0.485f,
                4.0f,
                0.96f,
            )
        }
        for (i in 0 until RING_SEGMENTS) {
            indices.addTriangle(backCenter, bRing + i + 1, bRing + i)
        }

        if (sculptFront != null) {
            sculptFront({ a, b, c, material ->
                addFlatTri(a, b, c, material, 1f, 1f, 1f, 1f)
            }, halos)
        }
        // Draw these last without depth writes. Back-face culling hides them when the medal flips.
        val opaqueIndexCount = indices.size
        for (halo in halos) {
            fun corner(u: Float, v: Float) = pushV(
                halo.x + u * halo.radiusX, halo.y + v * halo.radiusY, halo.z,
                0f, 0f, 1f, 1f, 0f, 0f, u, v, -1f, halo.strength,
            )
            indices.addQuadIndices(corner(-1f, -1f), corner(1f, -1f), corner(-1f, 1f), corner(1f, 1f))
        }
        return BadgeMeshData(
            positions = pos.toFloatArray(),
            normals = nor.toFloatArray(),
            tangents = tan.toFloatArray(),
            uvs = uv.toFloatArray(),
            meta = meta.toFloatArray(),
            indices = indices.toShortArray(),
            opaqueIndexCount = opaqueIndexCount,
        )
    }
}
