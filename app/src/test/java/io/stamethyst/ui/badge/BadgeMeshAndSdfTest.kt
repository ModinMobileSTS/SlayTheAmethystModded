package io.stamethyst.ui.badge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

class BadgeMeshAndSdfTest {

    @Test
    fun runeCompilerHasValidGeometryAndZeroFlippedTriangles() {
        val mesh = BadgeMeshBuilder.buildRuneCompilerMesh(BadgeTier.TIER_4)

        assertTrue("Vertex count must fit signed Short indices", mesh.vertexCount < Short.MAX_VALUE)

        val materialsSeen = mutableSetOf<Int>()
        for (v in 0 until mesh.vertexCount) {
            val nx = mesh.normals[v * 3]
            val ny = mesh.normals[v * 3 + 1]
            val nz = mesh.normals[v * 3 + 2]
            val nLen = hypot(hypot(nx.toDouble(), ny.toDouble()), nz.toDouble()).toFloat()
            assertTrue("Normal at vertex $v must be unit length (was $nLen)", abs(nLen - 1f) < 1e-3f)
            materialsSeen.add(mesh.meta[v * 2].roundToInt())
        }
        assertEquals(setOf(-1, 1, 2, 3, 4, 5, 6, 19, 20, 21), materialsSeen)

        var flipped = 0
        for (t in 0 until mesh.indices.size step 3) {
            val a = mesh.indices[t].toInt() and 0xFFFF
            val b = mesh.indices[t + 1].toInt() and 0xFFFF
            val c = mesh.indices[t + 2].toInt() and 0xFFFF
            assertTrue(a in 0 until mesh.vertexCount)
            assertTrue(b in 0 until mesh.vertexCount)
            assertTrue(c in 0 until mesh.vertexCount)

            val ux = mesh.positions[b * 3] - mesh.positions[a * 3]
            val uy = mesh.positions[b * 3 + 1] - mesh.positions[a * 3 + 1]
            val uz = mesh.positions[b * 3 + 2] - mesh.positions[a * 3 + 2]
            val vx = mesh.positions[c * 3] - mesh.positions[a * 3]
            val vy = mesh.positions[c * 3 + 1] - mesh.positions[a * 3 + 1]
            val vz = mesh.positions[c * 3 + 2] - mesh.positions[a * 3 + 2]
            val fx = uy * vz - uz * vy
            val fy = uz * vx - ux * vz
            val fz = ux * vy - uy * vx
            val nx = mesh.normals[a * 3] + mesh.normals[b * 3] + mesh.normals[c * 3]
            val ny = mesh.normals[a * 3 + 1] + mesh.normals[b * 3 + 1] + mesh.normals[c * 3 + 1]
            val nz = mesh.normals[a * 3 + 2] + mesh.normals[b * 3 + 2] + mesh.normals[c * 3 + 2]
            if (fx * nx + fy * ny + fz * nz < -1e-6f) {
                flipped++
            }
        }
        assertEquals("Expected zero flipped triangles", 0, flipped)
    }

    @Test
    fun allFourReverseFacesArePlainMetalWithoutARaisedCrest() {
        val meshes = listOf(BadgeMeshBuilder.buildRuneCompilerMesh(BadgeTier.TIER_1), BadgeMeshBuilder.buildLastEmberMesh(),
            BadgeMeshBuilder.buildStarGateMesh(BadgeTier.TIER_1), BadgeMeshBuilder.buildModArchiveMesh(BadgeTier.TIER_1))
        for (mesh in meshes) {
            val back = (0 until mesh.vertexCount).filter { mesh.positions[it * 3 + 2] < 0f }
            assertEquals(setOf(3f, 4f), back.map { mesh.meta[it * 2] }.toSet())
            val centre = back.filter { hypot(mesh.positions[it * 3], mesh.positions[it * 3 + 1]) < .69f }
            assertTrue(centre.isNotEmpty())
            assertTrue(centre.all { mesh.meta[it * 2] == 4f && mesh.normals[it * 3 + 2] == -1f })
        }
    }

    @Test
    fun exact2DEdtComputesAccurateSignedDistances() {
        val size = 16
        val mask = BooleanArray(size * size) { idx ->
            val x = idx % size
            val y = idx / size
            x in 4..11 && y in 4..11
        }
        val sdf = BadgeSdfBaker.buildSignedDistanceField(mask, size, size)

        // Center pixel (7, 7) is 4px from outside pixel (3, 7)
        assertEquals(4.0f, sdf[7 * size + 7], 0.01f)
        // Edge inside pixel (4, 7) is 1px from outside pixel (3, 7)
        assertEquals(1.0f, sdf[7 * size + 4], 0.01f)
        // Immediately outside pixel (3, 7) is -1px from inside pixel (4, 7)
        assertEquals(-1.0f, sdf[7 * size + 3], 0.01f)
        // Corner outside pixel (1, 1) is -hypot(3, 3) from inside corner (4, 4)
        assertEquals(-hypot(3.0, 3.0).toFloat(), sdf[1 * size + 1], 0.01f)
    }

    @Test
    fun badgeCatalogContainsFirstBadgeAndAllTiersRoundTrip() {
        assertEquals(4, BadgeCatalog.all.map { it.id }.distinct().size)
        assertTrue(BadgeCatalog.all.none { it.id == "spire_sword_forger" })
        val badge = BadgeCatalog.findById("rune_compiler")
        assertEquals("rune_compiler", badge.id)
        assertEquals("badges/rune_compiler_locked.webp", badge.previewAsset(null))
        BadgeTier.entries.forEach { tier ->
            assertEquals(tier, BadgeTier.fromIndex(tier.index))
        }
        BadgeAlloy.entries.forEach { alloy ->
            assertEquals(alloy, BadgeAlloy.fromIndex(alloy.shaderIndex))
        }
        BadgeRingTheme.entries.forEach { theme ->
            assertEquals(theme, BadgeRingTheme.fromIndex(theme.shaderIndex))
        }
    }

    @Test
    fun enamelFacesHaveRaisedFrontGeometryWithoutAppliedFacets() {
        val mesh = BadgeMeshBuilder.buildReliefMesh { x, y -> 0.055f * (1f - x*x - y*y) }
        assertTrue(mesh.vertexCount < Short.MAX_VALUE)
        val front = (0 until mesh.vertexCount).filter { mesh.meta[it * 2] == 1f }
        assertTrue(front.size > 1000)
        assertEquals(0.10f, front.maxOf { mesh.positions[it * 3 + 2] }, 0.0001f)
        assertTrue((0 until mesh.vertexCount).none { mesh.meta[it * 2] == 5f })
    }

    @Test
    fun lastEmberLeavesAnOpenBreakAroundTheRaisedFire() {
        val mesh = BadgeMeshBuilder.buildLastEmberMesh()
        val vertices = 0 until mesh.vertexCount
        assertTrue(mesh.vertexCount < Short.MAX_VALUE)
        assertTrue(mesh.indices.all { (it.toInt() and 0xffff) in vertices })

        val steel = vertices.filter { mesh.meta[it * 2] == 15f }
        val fire = vertices.filter { mesh.meta[it * 2] == 17f }
        val heart = vertices.filter { mesh.meta[it * 2] == 18f }
        assertTrue(steel.any { mesh.positions[it * 3] < -.45f })
        assertTrue(steel.any { mesh.positions[it * 3] > .45f })
        for (i in mesh.indices.indices step 3) {
            val a = mesh.indices[i].toInt()
            if (mesh.meta[a * 2] != 15f) continue
            val left = mesh.positions[a * 3] < 0f
            for (j in i + 1..i + 2) assertEquals(left, mesh.positions[mesh.indices[j] * 3] < 0f)
        }
        assertTrue(fire.minOf { mesh.positions[it * 3 + 1] } < -.25f)
        assertTrue(fire.maxOf { mesh.positions[it * 3 + 1] } > .30f)
        assertTrue(heart.maxOf { mesh.positions[it * 3 + 2] } > steel.maxOf { mesh.positions[it * 3 + 2] })
        for (v in vertices.filter { mesh.meta[it * 2] >= 15f }) {
            val i = v * 3
            assertEquals(1f, hypot(mesh.normals[i], hypot(mesh.normals[i + 1], mesh.normals[i + 2])), .001f)
        }
    }

    @Test
    fun halosOnlyCoverTheFrontAndTrackAwardedStones() {
        fun checkHalos(mesh: BadgeMeshData, expected: Int) {
            assertEquals(expected * 6, mesh.indices.size - mesh.opaqueIndexCount)
            for (i in mesh.indices.indices) {
                val v = mesh.indices[i].toInt() and 0xffff
                val isHalo = i >= mesh.opaqueIndexCount
                assertEquals(isHalo, mesh.meta[v * 2] < 0f)
                if (isHalo) {
                    assertTrue(mesh.positions[v * 3 + 2] > 0f)
                    assertTrue(mesh.normals[v * 3 + 2] > .99f)
                    assertTrue(mesh.meta[v * 2 + 1] > 0f && mesh.meta[v * 2 + 1] <= 1f)
                }
            }
        }
        checkHalos(BadgeMeshBuilder.buildLastEmberMesh(), 2)
        for (tier in BadgeTier.entries) {
            // One principal light, plus one localized halo per lit stone.
            checkHalos(BadgeMeshBuilder.buildStarGateMesh(tier), 2 + tier.index)
            checkHalos(BadgeMeshBuilder.buildModArchiveMesh(tier), 2 + tier.index)
            checkHalos(BadgeMeshBuilder.buildRuneCompilerMesh(tier), 2 + tier.index)
        }
        val lockedGate = BadgeMeshBuilder.buildStarGateMesh(null)
        val lockedArchive = BadgeMeshBuilder.buildModArchiveMesh(null)
        checkHalos(lockedGate, 0)
        checkHalos(lockedArchive, 0)
        checkHalos(BadgeMeshBuilder.buildRuneCompilerMesh(null), 0)
        assertTrue((0 until lockedGate.vertexCount).none { lockedGate.meta[it * 2] == 8f })
        assertTrue((0 until lockedArchive.vertexCount).none {
            lockedArchive.meta[it * 2] == 11f && lockedArchive.positions[it * 3 + 1] < 0f
        })
        for (badge in listOf(BadgeCatalog.StarGate, BadgeCatalog.ModArchive)) {
            assertTrue(badge.previewAsset(badge.earnedTier(0)) != badge.previewAsset(BadgeTier.TIER_1))
        }
    }

    @Test
    fun modArchiveHasASuspendedCrystalAndFourTierSockets() {
        for (tier in BadgeTier.entries) {
            val mesh = BadgeMeshBuilder.buildModArchiveMesh(tier)
            val vertices = 0 until mesh.vertexCount
            val crystal = vertices.filter { mesh.meta[it * 2] == 11f && mesh.positions[it * 3 + 1] > 0f }
            val body = vertices.filter { mesh.meta[it * 2] == 12f }
            assertTrue(crystal.maxOf { mesh.positions[it * 3 + 1] } > .70f)
            assertTrue(crystal.maxOf { mesh.positions[it * 3 + 2] } > .22f)
            assertTrue(body.minOf { mesh.positions[it * 3 + 1] } < -.45f)
            // Count separate raised stones, not the number of facets used to draw them.
            fun socketCentres(material: Float) = vertices.filter {
                mesh.meta[it * 2] == material && mesh.positions[it * 3 + 1] < 0 &&
                    mesh.positions[it * 3 + 2] > .20f
            }.map { mesh.positions[it * 3] }.toSet()
            assertEquals(tier.index + 1, socketCentres(11f).size)
            assertEquals(3 - tier.index, socketCentres(13f).size)
            assertTrue(mesh.indices.all { (it.toInt() and 0xffff) in vertices })
            for (v in crystal + body) {
                val i = v * 3
                assertEquals(1f, hypot(mesh.normals[i], hypot(mesh.normals[i + 1], mesh.normals[i + 2])), .001f)
            }
        }
    }

    @Test
    fun starGateHasSculptedArchAndOneMoreLitStonePerTier() {
        for (tier in BadgeTier.entries) {
            val mesh = BadgeMeshBuilder.buildStarGateMesh(tier)
            assertTrue(mesh.vertexCount < Short.MAX_VALUE)
            val front = (0 until mesh.vertexCount).filter { mesh.positions[it * 3 + 2] > 0f }
            val gold = front.filter { mesh.meta[it * 2] == 5f }
            assertTrue(gold.any { mesh.positions[it * 3 + 1] > .80f })
            assertTrue(front.any { mesh.meta[it * 2] == 10f && mesh.positions[it * 3 + 2] > .20f })
            assertTrue(front.any { mesh.meta[it * 2] == 7f })
            // Each jewel is a four-facet crown. Exclude the central star's gemstone.
            val stations = front.filter { mesh.positions[it * 3 + 1] > .45f }
            assertEquals(12 * (tier.index + 1), stations.count { mesh.meta[it * 2] == 8f })
            assertEquals(12 * (3 - tier.index), stations.count { mesh.meta[it * 2] == 9f })
            for (v in front) {
                val i = v * 3
                val length = hypot(mesh.normals[i], hypot(mesh.normals[i + 1], mesh.normals[i + 2]))
                assertEquals(1f, length, 0.001f)
            }
        }
    }
}
