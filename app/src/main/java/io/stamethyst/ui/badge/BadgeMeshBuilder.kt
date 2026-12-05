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
 * Watertight 3D sculpture builder supporting true CCW flat triangles (including vertical walls
 * and overhangs), outward-oriented helper quads, smooth vertex-normal curved grids, per-vertex
 * contact AO, and grounded bezel-set ring jewels.
 */
internal class BadgeSculptBuilder(
    private val pushVertex: (
        x: Float, y: Float, z: Float,
        nx: Float, ny: Float, nz: Float,
        tx: Float, ty: Float, tz: Float,
        u: Float, v: Float,
        matId: Float, ao: Float,
    ) -> Int,
    private val addIndexTri: (Int, Int, Int) -> Unit,
) {
    /** Emits a true CCW 3D flat triangle without forcing nz >= 0. */
    fun tri(
        a: FloatArray,
        b: FloatArray,
        c: FloatArray,
        matId: Float,
        aoA: Float = 1f,
        aoB: Float = 1f,
        aoC: Float = 1f,
    ) {
        val ux = b[0] - a[0]
        val uy = b[1] - a[1]
        val uz = b[2] - a[2]
        val vx = c[0] - a[0]
        val vy = c[1] - a[1]
        val vz = c[2] - a[2]
        val nx = uy * vz - uz * vy
        val ny = uz * vx - ux * vz
        val nz = ux * vy - uy * vx
        if (nx * nx + ny * ny + nz * nz < 1e-14f) return
        val i0 = pushVertex(a[0], a[1], a[2], nx, ny, nz, ux, uy, uz, 0.5f, 0.5f, matId, aoA)
        val i1 = pushVertex(b[0], b[1], b[2], nx, ny, nz, ux, uy, uz, 0.5f, 0.5f, matId, aoB)
        val i2 = pushVertex(c[0], c[1], c[2], nx, ny, nz, ux, uy, uz, 0.5f, 0.5f, matId, aoC)
        addIndexTri(i0, i1, i2)
    }

    fun quad(
        a: FloatArray,
        b: FloatArray,
        c: FloatArray,
        d: FloatArray,
        matId: Float,
        aoA: Float = 1f,
        aoB: Float = 1f,
        aoC: Float = 1f,
        aoD: Float = 1f,
    ) {
        tri(a, b, c, matId, aoA, aoB, aoC)
        tri(a, c, d, matId, aoA, aoC, aoD)
    }

    /** Emits a flat triangle oriented to agree with the supplied outward reference direction. */
    fun orientedTri(
        a: FloatArray,
        b: FloatArray,
        c: FloatArray,
        outX: Float,
        outY: Float,
        outZ: Float,
        matId: Float,
        aoA: Float = 1f,
        aoB: Float = 1f,
        aoC: Float = 1f,
    ) {
        val ux = b[0] - a[0]
        val uy = b[1] - a[1]
        val uz = b[2] - a[2]
        val vx = c[0] - a[0]
        val vy = c[1] - a[1]
        val vz = c[2] - a[2]
        val nx = uy * vz - uz * vy
        val ny = uz * vx - ux * vz
        val nz = ux * vy - uy * vx
        if (nx * nx + ny * ny + nz * nz < 1e-14f) return
        if (nx * outX + ny * outY + nz * outZ < 0f) {
            tri(a, c, b, matId, aoA, aoC, aoB)
        } else {
            tri(a, b, c, matId, aoA, aoB, aoC)
        }
    }

    fun orientedQuad(
        a: FloatArray,
        b: FloatArray,
        c: FloatArray,
        d: FloatArray,
        outX: Float,
        outY: Float,
        outZ: Float,
        matId: Float,
        aoA: Float = 1f,
        aoB: Float = 1f,
        aoC: Float = 1f,
        aoD: Float = 1f,
    ) {
        orientedTri(a, b, c, outX, outY, outZ, matId, aoA, aoB, aoC)
        orientedTri(a, c, d, outX, outY, outZ, matId, aoA, aoC, aoD)
    }

    /** Convenience for upward-facing relief triangles (+Z hemisphere). */
    fun frontTri(
        a: FloatArray,
        b: FloatArray,
        c: FloatArray,
        matId: Float,
        aoA: Float = 1f,
        aoB: Float = 1f,
        aoC: Float = 1f,
    ) = orientedTri(a, b, c, 0f, 0f, 1f, matId, aoA, aoB, aoC)

    fun frontQuad(
        a: FloatArray,
        b: FloatArray,
        c: FloatArray,
        d: FloatArray,
        matId: Float,
        aoA: Float = 1f,
        aoB: Float = 1f,
        aoC: Float = 1f,
        aoD: Float = 1f,
    ) = orientedQuad(a, b, c, d, 0f, 0f, 1f, matId, aoA, aoB, aoC, aoD)

    /**
     * Connects two matching closed/open contours, orienting each side quad radially away from (cx, cy)
     * plus an optional Z bias so vertical walls and slight overhangs never invert.
     */
    fun outwardBand(
        a: List<FloatArray>,
        b: List<FloatArray>,
        cx: Float,
        cy: Float,
        outZBias: Float,
        matId: Float,
        aoA: Float = 1f,
        aoB: Float = 1f,
        panels: IntRange = a.indices,
    ) {
        for (i in panels) {
            val next = (i + 1) % a.size
            val mx = (a[i][0] + a[next][0] + b[i][0] + b[next][0]) * 0.25f - cx
            val my = (a[i][1] + a[next][1] + b[i][1] + b[next][1]) * 0.25f - cy
            orientedQuad(a[i], a[next], b[next], b[i], mx, my, outZBias, matId, aoA, aoA, aoB, aoB)
        }
    }

    /**
     * Emits a smooth-shaded surface grid (R rows x C cols) with averaged area-weighted vertex normals.
     * Ensures winding matches the supplied reference direction (e.g. +Z for front reliefs).
     */
    fun smoothGrid(
        rows: List<List<FloatArray>>,
        matId: Float,
        closedCols: Boolean = false,
        refOutX: Float = 0f,
        refOutY: Float = 0f,
        refOutZ: Float = 1f,
        aoAt: (Int, Int) -> Float = { _, _ -> 1f },
    ) {
        val rCount = rows.size
        if (rCount < 2) return
        val cCount = rows[0].size
        if (cCount < 2) return

        val colQuads = if (closedCols) cCount else cCount - 1
        // Determine global grid winding from first non-degenerate quad
        var flip = false
        outer@ for (r in 0 until rCount - 1) {
            for (c in 0 until colQuads) {
                val cn = (c + 1) % cCount
                val a = rows[r][c]
                val b = rows[r][cn]
                val d = rows[r + 1][c]
                val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]
                val vx = d[0] - a[0]; val vy = d[1] - a[1]; val vz = d[2] - a[2]
                val nx = uy * vz - uz * vy
                val ny = uz * vx - ux * vz
                val nz = ux * vy - uy * vx
                if (nx * nx + ny * ny + nz * nz > 1e-12f) {
                    if (nx * refOutX + ny * refOutY + nz * refOutZ < 0f) flip = true
                    break@outer
                }
            }
        }

        val accN = Array(rCount) { Array(cCount) { FloatArray(3) } }
        fun accumTri(r0: Int, c0: Int, r1: Int, c1: Int, r2: Int, c2: Int) {
            val a = rows[r0][c0]; val b = rows[r1][c1]; val d = rows[r2][c2]
            val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]
            val vx = d[0] - a[0]; val vy = d[1] - a[1]; val vz = d[2] - a[2]
            val nx = uy * vz - uz * vy
            val ny = uz * vx - ux * vz
            val nz = ux * vy - uy * vx
            if (nx * nx + ny * ny + nz * nz < 1e-14f) return
            for ((rr, cc) in arrayOf(r0 to c0, r1 to c1, r2 to c2)) {
                accN[rr][cc][0] += nx
                accN[rr][cc][1] += ny
                accN[rr][cc][2] += nz
            }
        }

        for (r in 0 until rCount - 1) {
            for (c in 0 until colQuads) {
                val cn = (c + 1) % cCount
                if (!flip) {
                    accumTri(r, c, r, cn, r + 1, cn)
                    accumTri(r, c, r + 1, cn, r + 1, c)
                } else {
                    accumTri(r, c, r + 1, cn, r, cn)
                    accumTri(r, c, r + 1, c, r + 1, cn)
                }
            }
        }

        val vIdx = Array(rCount) { IntArray(cCount) }
        for (r in 0 until rCount) {
            for (c in 0 until cCount) {
                val p = rows[r][c]
                val n = accN[r][c]
                val nl = hypot(hypot(n[0].toDouble(), n[1].toDouble()), n[2].toDouble()).toFloat()
                val nx = if (nl > 1e-6f) n[0] / nl else refOutX
                val ny = if (nl > 1e-6f) n[1] / nl else refOutY
                val nz = if (nl > 1e-6f) n[2] / nl else refOutZ
                val cNext = if (c + 1 < cCount) c + 1 else c
                val cPrev = if (c > 0) c - 1 else c
                val pNext = rows[r][cNext]
                val pPrev = rows[r][cPrev]
                var tx = pNext[0] - pPrev[0]
                var ty = pNext[1] - pPrev[1]
                var tz = pNext[2] - pPrev[2]
                if (tx * tx + ty * ty + tz * tz < 1e-10f) {
                    tx = 1f; ty = 0f; tz = 0f
                }
                vIdx[r][c] = pushVertex(p[0], p[1], p[2], nx, ny, nz, tx, ty, tz, 0.5f, 0.5f, matId, aoAt(r, c))
            }
        }

        for (r in 0 until rCount - 1) {
            for (c in 0 until colQuads) {
                val cn = (c + 1) % cCount
                if (!flip) {
                    addIndexTri(vIdx[r][c], vIdx[r][cn], vIdx[r + 1][cn])
                    addIndexTri(vIdx[r][c], vIdx[r + 1][cn], vIdx[r + 1][c])
                } else {
                    addIndexTri(vIdx[r][c], vIdx[r + 1][cn], vIdx[r][cn])
                    addIndexTri(vIdx[r][c], vIdx[r + 1][c], vIdx[r + 1][cn])
                }
            }
        }
    }

    /**
     * Watertight bezel-set diamond jewel grounded cleanly into the domed starry glass ring.
     * The metallic collet plunges into the glass dome at baseZ and cups the faceted stone inside its rim.
     */
    fun ringJewel(
        x: Float,
        y: Float,
        w: Float,
        h: Float,
        bezelMat: Float,
        gemMat: Float,
        baseZ: Float = BadgeMeshBuilder.RING_ROOT_Z,
        rimZ: Float = 0.084f,
        peakZ: Float = 0.103f,
    ) {
        fun diamond(dw: Float, dh: Float, z: Float) = listOf(
            floatArrayOf(x, y + dh, z),
            floatArrayOf(x - dw, y, z),
            floatArrayOf(x, y - dh, z),
            floatArrayOf(x + dw, y, z),
        )
        val foot = diamond(w * 1.16f, h * 1.14f, baseZ)
        val rim = diamond(w, h, rimZ)
        val seat = diamond(w * 0.72f, h * 0.72f, rimZ - 0.005f)
        val stoneBase = diamond(w * 0.76f, h * 0.76f, rimZ - 0.006f)
        val crown = floatArrayOf(x, y, peakZ)

        outwardBand(foot, rim, x, y, 0.35f, bezelMat, aoA = 0.62f, aoB = 1.0f)
        for (i in 0 until 4) {
            val next = (i + 1) % 4
            frontQuad(rim[i], rim[next], seat[next], seat[i], bezelMat, 1.0f, 1.0f, 0.74f, 0.74f)
            frontTri(stoneBase[i], stoneBase[next], crown, gemMat, 0.90f, 0.90f, 1.0f)
        }
    }
}

/**
 * Builds the Direction-C sculptural 3D medallion geometry:
 * - Substantial double-stepped watchmaker coin edge with true machined channel & mirror bezels (Mat 3)
 * - Domed starry glass ring (Mat 2)
 * - Front concentric-lathed satin metal disc (Mat 1, z = +0.058)
 * - Watertight inlaid bottom curved-trapezoid tier plate for Roman numerals I/II/III/IV (Mat 6 + Mat 3)
 * - Grounded, watertight custom front sculptures and tier lights
 * - Clean full satin commemorative reverse face + 3D recessed groove (Mat 4 & 3, z = -0.058)
 */
internal object BadgeMeshBuilder {

    private const val RING_SEGMENTS = 128

    internal const val FRONT_DISC_Z = 0.058f
    internal const val DISC_ROOT_Z = 0.055f
    internal const val RING_ROOT_Z = 0.060f
    internal const val BACK_FACE_Z = -0.058f

    fun buildReliefMesh(frontRelief: (Float, Float) -> Float): BadgeMeshData =
        buildCoin(frontRelief, null)

    fun buildStarGateMesh(tier: BadgeTier?): BadgeMeshData =
        buildCoin(null) { sculpt, halos -> StarGateSculpture(sculpt).build(tier, halos) }

    fun buildRuneCompilerMesh(tier: BadgeTier?): BadgeMeshData =
        buildCoin(null) { sculpt, halos -> RuneCompilerSculpture(sculpt).build(tier, halos) }

    fun buildModArchiveMesh(tier: BadgeTier?): BadgeMeshData =
        buildCoin(null) { sculpt, halos -> ModArchiveSculpture(sculpt).build(tier, halos) }

    fun buildLastEmberMesh(): BadgeMeshData = buildCoin(null) { sculpt, halos ->
        LastEmberSculpture(sculpt).build()
        halos += BadgeHalo(-.015f, -.05f, .166f, .38f, .44f, .78f)
        halos += BadgeHalo(.03f, .24f, .148f, .14f, .22f, .36f)
    }

    fun buildPatchWeaverMesh(tier: BadgeTier?): BadgeMeshData =
        buildCoin(null) { sculpt, halos -> PatchWeaverSculpture(sculpt).build(tier, halos) }

    fun buildDawnPioneerMesh(): BadgeMeshData =
        buildCoin(null) { sculpt, halos -> DawnPioneerSculpture(sculpt).build(halos) }

    /**
     * Builds the 24-layer extruded shell stack on the reverse face (z = BACK_FACE_Z) for
     * 3D raised metallic SDF lettering (acquisition date + app name).
     * UVs match the reverse center disc mapping (0.5 - x/0.974*0.485, 0.5 - y/0.974*0.485).
     */
    fun buildBackTextShellMesh(): BadgeMeshData {
        val shells = 24
        val quadR = 0.690f
        val uvHalf = (quadR / 0.974f) * 0.485f
        val uLeft = 0.5f - uvHalf
        val uRight = 0.5f + uvHalf
        val vTop = 0.5f - uvHalf
        val vBottom = 0.5f + uvHalf
        val z = BACK_FACE_Z

        val pos = FloatList(shells * 4 * 3)
        val nor = FloatList(shells * 4 * 3)
        val tan = FloatList(shells * 4 * 3)
        val uv = FloatList(shells * 4 * 2)
        val meta = FloatList(shells * 4 * 2)
        val indices = ShortList(shells * 6)

        for (i in 1..shells) {
            val layerT = i.toFloat() / shells.toFloat()
            val base = pos.size / 3

            val corners = arrayOf(
                floatArrayOf(quadR, quadR, z, uLeft, vTop),
                floatArrayOf(-quadR, quadR, z, uRight, vTop),
                floatArrayOf(-quadR, -quadR, z, uRight, vBottom),
                floatArrayOf(quadR, -quadR, z, uLeft, vBottom),
            )
            for (c in corners) {
                pos.add3(c[0], c[1], c[2])
                nor.add3(0f, 0f, -1f)
                tan.add3(-1f, 0f, 0f)
                uv.add2(c[3], c[4])
                meta.add2(1.0f, layerT)
            }
            indices.addTriangle(base, base + 2, base + 1)
            indices.addTriangle(base, base + 3, base + 2)
        }

        val indexArray = indices.toShortArray()
        return BadgeMeshData(
            positions = pos.toFloatArray(),
            normals = nor.toFloatArray(),
            tangents = tan.toFloatArray(),
            uvs = uv.toFloatArray(),
            meta = meta.toFloatArray(),
            indices = indexArray,
            opaqueIndexCount = indexArray.size,
        )
    }

    private fun buildCoin(
        frontRelief: ((Float, Float) -> Float)?,
        sculptFront: ((BadgeSculptBuilder, MutableList<BadgeHalo>) -> Unit)?,
    ): BadgeMeshData {
        val pos = FloatList(24_000)
        val nor = FloatList(24_000)
        val tan = FloatList(24_000)
        val uv = FloatList(16_000)
        val meta = FloatList(16_000)
        val indices = ShortList(26_000)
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

        /** Arc strip where ring A and ring B may span different angular ranges (closes trapezoid corners watertightly). */
        fun addTaperedArcStrip(
            aStartA: Double,
            aEndA: Double,
            aStartB: Double,
            aEndB: Double,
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
                val thA = aStartA + (aEndA - aStartA) * f.toDouble()
                val thB = aStartB + (aEndB - aStartB) * f.toDouble()
                val cA = cos(thA).toFloat(); val sA = sin(thA).toFloat()
                val cB = cos(thB).toFloat(); val sB = sin(thB).toFloat()
                val ax = cA * rA; val ay = sA * rA
                val bx = cB * rB; val by = sB * rB
                val uvA = customUv?.invoke(f, false) ?: Pair(ax * 0.5f + 0.5f, 0.5f - ay * 0.5f)
                val uvB = customUv?.invoke(f, true) ?: Pair(bx * 0.5f + 0.5f, 0.5f - by * 0.5f)
                pushV(ax, ay, zA, cA * nrA, sA * nrA, nzA, -sA, cA, 0f, uvA.first, uvA.second, matId, aoA)
                pushV(bx, by, zB, cB * nrB, sB * nrB, nzB, -sB, cB, 0f, uvB.first, uvB.second, matId, aoB)
            }
            for (i in 0 until segs) {
                val a0 = base + i * 2
                indices.addQuadIndices(a0, a0 + 2, a0 + 1, a0 + 3)
            }
        }

        // --- A. HEFTY WATCHMAKER COIN EDGE WITH TRUE MACHINED CHANNEL & OUTER BEZEL (Mat 3.0) ---
        addRingStrip(0.994f, -0.048f, 0.94f, -0.34f, 0.92f, 1.000f, -0.036f, 1.00f, 0.00f, 0.98f, 3.0f)
        addRingStrip(1.000f, -0.036f, 1.00f, 0.00f, 0.98f, 1.000f, -0.015f, 1.00f, 0.00f, 0.96f, 3.0f)
        // True chamfered central machined channel (continuous AO + real sloped normals catching rim glint)
        addRingStrip(1.000f, -0.015f, 0.55f, 0.83f, 0.94f, 0.988f, -0.007f, 0.55f, 0.83f, 0.64f, 3.0f)
        addRingStrip(0.988f, -0.007f, 1.00f, 0.00f, 0.60f, 0.988f, 0.007f, 1.00f, 0.00f, 0.60f, 3.0f)
        addRingStrip(0.988f, 0.007f, 0.55f, -0.83f, 0.64f, 1.000f, 0.015f, 0.55f, -0.83f, 0.94f, 3.0f)
        addRingStrip(1.000f, 0.015f, 1.00f, 0.00f, 0.96f, 1.000f, 0.036f, 1.00f, 0.00f, 0.99f, 3.0f)
        addRingStrip(1.000f, 0.036f, 1.00f, 0.00f, 0.99f, 0.994f, 0.048f, 0.94f, 0.34f, 0.98f, 3.0f)

        // Double-stepped front outer gold bezel
        addRingStrip(0.994f, 0.048f, 0.72f, 0.69f, 1.00f, 0.974f, 0.068f, 0.20f, 0.980f, 1.00f, 3.0f)
        addRingStrip(0.974f, 0.068f, 0.00f, 1.00f, 1.00f, 0.952f, 0.068f, -0.14f, 0.990f, 0.98f, 3.0f)
        addRingStrip(0.952f, 0.068f, -0.65f, 0.76f, 0.80f, 0.938f, 0.056f, -0.72f, 0.69f, 0.68f, 3.0f)

        // --- B. DEEP COSMIC STARRY GLASS RING (Mat 2.0, r = 0.718 .. 0.940, z = 0.056 .. 0.070) ---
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
            val za = 0.056f + 0.014f * sqrt(max(0f, 1.0f - u0 * u0 * 0.88f))
            val zb = 0.056f + 0.014f * sqrt(max(0f, 1.0f - u1 * u1 * 0.88f))
            val nra = u0 * 0.36f
            val nza = sqrt(max(0.05f, 1.0f - nra * nra))
            val nrb = u1 * 0.36f
            val nzb = sqrt(max(0.05f, 1.0f - nrb * nrb))
            addRingStrip(ra, za, nra, nza, 0.96f, rb, zb, nrb, nzb, 0.96f, 2.0f)
        }

        // --- C. SLEEK RAISED INNER MIRROR BEZEL RING (Mat 3.0, r = 0.686 .. 0.720) ---
        addRingStrip(0.720f, 0.056f, 0.68f, 0.73f, 0.76f, 0.708f, 0.069f, 0.16f, 0.987f, 1.00f, 3.0f)
        addRingStrip(0.708f, 0.069f, 0.00f, 1.00f, 1.00f, 0.696f, 0.069f, -0.16f, 0.987f, 1.00f, 3.0f)
        addRingStrip(0.696f, 0.069f, -0.65f, 0.76f, 0.84f, 0.686f, FRONT_DISC_Z, -0.32f, 0.947f, 0.80f, 3.0f)

        // --- D. FRONT CONCENTRIC-LATHED SATIN DISC (Mat 1.0, z = FRONT_DISC_Z) ---
        val fCenter = pushV(
            0f, 0f, FRONT_DISC_Z + (frontRelief?.invoke(0f, 0f) ?: 0f),
            0f, 0f, 1f, 1f, 0f, 0f, 0.5f, 0.5f, 1.0f, 1.0f,
        )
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
                pushV(
                    x, y, FRONT_DISC_Z + (frontRelief?.invoke(x, y) ?: 0f),
                    -dx, -dy, 1f, 1f, 0f, dx,
                    0.5f + x / 0.688f * 0.48f,
                    0.5f - y / 0.688f * 0.48f,
                    1.0f, 0.92f,
                )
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

        // --- E. WATERTIGHT FLUSH INLAID BOTTOM CURVED-TRAPEZOID TIER PLATE (Mat 6.0 + Mat 3.0) ---
        val pA0 = -PI / 2.0 - 0.245
        val pA1 = -PI / 2.0 + 0.245
        val pTopA0 = pA0 + 0.020
        val pTopA1 = pA1 - 0.020
        val pSegs = 24
        val pRin = 0.720f
        val pRout = 0.942f
        val pZtop = 0.083f
        val pZbase = 0.054f
        val pBev = 0.014f

        addTaperedArcStrip(
            pTopA0, pTopA1, pTopA0, pTopA1, pSegs,
            pRout - pBev, pZtop, 0f, 1f, 1.0f,
            pRin + pBev, pZtop, 0f, 1f, 1.0f,
            6.0f,
        ) { f, isInner -> Pair(f, if (isInner) 0.0f else 1.0f) }

        // Tapered inner & outer arc chamfers meet the exact 4 base corners of the side bevels (zero corner gaps!)
        addTaperedArcStrip(
            pTopA0, pTopA1, pA0, pA1, pSegs,
            pRin + pBev, pZtop, -0.58f, 0.81f, 1.0f,
            pRin, pZbase, -0.82f, 0.57f, 0.52f,
            3.0f,
        )
        addTaperedArcStrip(
            pA0, pA1, pTopA0, pTopA1, pSegs,
            pRout, pZbase, 0.82f, 0.57f, 0.52f,
            pRout - pBev, pZtop, 0.58f, 0.81f, 1.0f,
            3.0f,
        )

        val sculpt = BadgeSculptBuilder(::pushV) { a, b, c -> indices.addTriangle(a, b, c) }

        for (side in intArrayOf(-1, 1)) {
            val aOut = if (side < 0) pA0 else pA1
            val aIn = if (side < 0) pTopA0 else pTopA1
            val tIn = floatArrayOf((cos(aIn) * (pRin + pBev)).toFloat(), (sin(aIn) * (pRin + pBev)).toFloat(), pZtop)
            val tOut = floatArrayOf((cos(aIn) * (pRout - pBev)).toFloat(), (sin(aIn) * (pRout - pBev)).toFloat(), pZtop)
            val bIn = floatArrayOf((cos(aOut) * pRin).toFloat(), (sin(aOut) * pRin).toFloat(), pZbase)
            val bOut = floatArrayOf((cos(aOut) * pRout).toFloat(), (sin(aOut) * pRout).toFloat(), pZbase)
            sculpt.frontQuad(tIn, tOut, bOut, bIn, 3.0f, 1.0f, 1.0f, 0.52f, 0.52f)
        }

        // --- F. BACK MIRROR CHAMFER + STEPPED LIP + 3D RECESSED GROOVE + SATIN FACE (Mat 3 & 4) ---
        addRingStrip(0.970f, -0.059f, 0.55f, -0.83f, 0.98f, 0.994f, -0.048f, 0.72f, -0.69f, 0.96f, 3.0f)
        addRingStrip(0.950f, -0.064f, 0.00f, -1.00f, 1.00f, 0.970f, -0.059f, 0.25f, -0.968f, 1.00f, 3.0f)
        addRingStrip(0.938f, BACK_FACE_Z, -0.52f, -0.85f, 0.88f, 0.950f, -0.064f, -0.25f, -0.968f, 0.96f, 3.0f)
        addRingStrip(0.708f, BACK_FACE_Z, 0.00f, -1.00f, 0.95f, 0.940f, BACK_FACE_Z, 0.00f, -1.00f, 0.94f, 4.0f)
        addRingStrip(0.702f, BACK_FACE_Z + 0.008f, 0.65f, -0.76f, 0.58f, 0.708f, BACK_FACE_Z, 0.45f, -0.89f, 0.90f, 3.0f)
        addRingStrip(0.696f, BACK_FACE_Z, -0.65f, -0.76f, 0.92f, 0.702f, BACK_FACE_Z + 0.008f, -0.45f, -0.89f, 0.58f, 3.0f)

        val backCenter = pushV(0f, 0f, BACK_FACE_Z, 0f, 0f, -1f, -1f, 0f, 0f, 0.5f, 0.5f, 4.0f, 1.0f)
        val bRing = pos.size / 3
        for (i in 0..RING_SEGMENTS) {
            val th = (i.toDouble() / RING_SEGMENTS) * PI * 2.0
            val x = (cos(th) * 0.698).toFloat()
            val y = (sin(th) * 0.698).toFloat()
            pushV(
                x, y, BACK_FACE_Z,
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
            sculptFront(sculpt, halos)
        }

        // Draw luminous halos last without depth writes. Back-face culling hides them when flipped.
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
