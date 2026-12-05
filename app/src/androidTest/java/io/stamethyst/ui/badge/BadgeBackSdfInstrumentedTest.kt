package io.stamethyst.ui.badge

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.EGL14
import android.opengl.GLES20
import android.opengl.GLUtils
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

class BadgeBackSdfInstrumentedTest {

    @Test
    fun reverseInscriptionSdfBakesAwardDateAndBrandWithCastShadow() {
        val locked = BadgeSdfBaker.getOrBakeBackInscriptionSdf("")
        val first = BadgeSdfBaker.getOrBakeBackInscriptionSdf("2024-03-17")
        val later = BadgeSdfBaker.getOrBakeBackInscriptionSdf("2026-12-04")

        fun insideBands(tex: RgbaTextureData): Int {
            val rows = (0 until tex.height).map { y ->
                (0 until tex.width).any { x ->
                    val b = tex.pixels[(y * tex.width + x) * 4 + 2].toInt() and 0xFF
                    b > 128
                }
            }
            return rows.zipWithNext().count { (prev, next) -> !prev && next }
        }

        fun hasShadow(tex: RgbaTextureData): Boolean {
            for (i in 0 until tex.width * tex.height) {
                val a = tex.pixels[i * 4 + 3].toInt() and 0xFF
                if (a < 230) return true
            }
            return false
        }

        assertEquals(1024, locked.width)
        assertEquals(1024, locked.height)
        assertEquals(1, insideBands(locked))
        assertEquals(3, insideBands(first)) // date + hallmark divider rule + app name
        assertTrue(hasShadow(locked))
        assertTrue(hasShadow(first))
        assertFalse(first.pixels.contentEquals(later.pixels))
    }

    @Test
    fun deviceGpuRendersVisible3dBackLetteringWithoutGlErrors() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val size = 512

        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        assertNotEquals(EGL14.EGL_NO_DISPLAY, display)
        val version = IntArray(2)
        assertTrue(EGL14.eglInitialize(display, version, 0, version, 1))

        val configAttribs = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_DEPTH_SIZE, 16,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val numConfigs = IntArray(1)
        assertTrue(EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0))
        val config = configs[0]!!

        val eglContext = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
            0,
        )
        assertNotEquals(EGL14.EGL_NO_CONTEXT, eglContext)

        val surface = EGL14.eglCreatePbufferSurface(
            display,
            config,
            intArrayOf(EGL14.EGL_WIDTH, size, EGL14.EGL_HEIGHT, size, EGL14.EGL_NONE),
            0,
        )
        assertNotEquals(EGL14.EGL_NO_SURFACE, surface)
        assertTrue(EGL14.eglMakeCurrent(display, surface, surface, eglContext))

        try {
            fun compile(type: Int, src: String): Int {
                val sh = GLES20.glCreateShader(type)
                GLES20.glShaderSource(sh, src)
                GLES20.glCompileShader(sh)
                val ok = IntArray(1)
                GLES20.glGetShaderiv(sh, GLES20.GL_COMPILE_STATUS, ok, 0)
                assertEquals(GLES20.glGetShaderInfoLog(sh), GLES20.GL_TRUE, ok[0])
                return sh
            }

            fun link(vs: String, fs: String): Int {
                val p = GLES20.glCreateProgram()
                val v = compile(GLES20.GL_VERTEX_SHADER, vs)
                val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
                GLES20.glAttachShader(p, v)
                GLES20.glAttachShader(p, f)
                GLES20.glLinkProgram(p)
                val ok = IntArray(1)
                GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
                assertEquals(GLES20.glGetProgramInfoLog(p), GLES20.GL_TRUE, ok[0])
                GLES20.glDeleteShader(v)
                GLES20.glDeleteShader(f)
                return p
            }

            fun uploadMesh(mesh: BadgeMeshData): IntArray {
                val ids = IntArray(6)
                GLES20.glGenBuffers(6, ids, 0)
                val arrays = arrayOf(mesh.positions, mesh.normals, mesh.tangents, mesh.uvs, mesh.meta)
                for (i in arrays.indices) {
                    GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[i])
                    GLES20.glBufferData(
                        GLES20.GL_ARRAY_BUFFER,
                        arrays[i].size * 4,
                        mesh.toDirectFloatBuffer(arrays[i]),
                        GLES20.GL_STATIC_DRAW,
                    )
                }
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[5])
                GLES20.glBufferData(
                    GLES20.GL_ELEMENT_ARRAY_BUFFER,
                    mesh.indices.size * 2,
                    mesh.toDirectShortBuffer(mesh.indices),
                    GLES20.GL_STATIC_DRAW,
                )
                return ids
            }

            fun bindMesh(prog: Int, ids: IntArray) {
                val attrs = arrayOf("aPos" to 3, "aNor" to 3, "aTan" to 3, "aUv" to 2, "aMeta" to 2)
                for (i in attrs.indices) {
                    val loc = GLES20.glGetAttribLocation(prog, attrs[i].first)
                    if (loc >= 0) {
                        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ids[i])
                        GLES20.glEnableVertexAttribArray(loc)
                        GLES20.glVertexAttribPointer(loc, attrs[i].second, GLES20.GL_FLOAT, false, 0, 0)
                    }
                }
                GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[5])
            }

            fun uploadAsset(path: String): Int {
                val bmp = context.assets.open(path).use {
                    BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inScaled = false })!!
                }
                val id = IntArray(1)
                GLES20.glGenTextures(1, id, 0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0])
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                bmp.recycle()
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                return id[0]
            }

            fun uploadRgba(data: RgbaTextureData): Int {
                val id = IntArray(1)
                GLES20.glGenTextures(1, id, 0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, id[0])
                GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
                GLES20.glTexImage2D(
                    GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, data.width, data.height, 0,
                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, data.toDirectByteBuffer(),
                )
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
                return id[0]
            }

            val coinProg = link(BadgeShaders.COIN_VERT, BadgeShaders.COIN_FRAG)
            val shellProg = link(BadgeShaders.SHELL_VERT, BadgeShaders.SHELL_FRAG)
            val coinMesh = BadgeMeshBuilder.buildStarGateMesh(BadgeTier.TIER_4)
            val shellMesh = BadgeMeshBuilder.buildBackTextShellMesh()
            val coinVbos = uploadMesh(coinMesh)
            val shellVbos = uploadMesh(shellMesh)

            val texMatcap = uploadAsset("badges/gold_matcap_256.jpg")
            val texStarry = uploadAsset("badges/amethyst_starry_512.jpg")
            val texBack = uploadRgba(BadgeSdfBaker.getOrBakeBackInscriptionSdf("2026-12-04"))
            val texRoman = uploadRgba(BadgeSdfBaker.getOrBakeRomanPlateSdf("IV"))

            val f = 1f / tan(Math.toRadians(18.0)).toFloat()
            val nf = 1f / (0.1f - 20f)
            val proj = floatArrayOf(
                f, 0f, 0f, 0f,
                0f, f, 0f, 0f,
                0f, 0f, 20.1f * nf, -1f,
                0f, 0f, 4f * nf, 0f,
            )
            val rotY = PI.toFloat() - 0.35f
            val cy = cos(rotY.toDouble()).toFloat()
            val sy = sin(rotY.toDouble()).toFloat()
            val model = floatArrayOf(
                cy, 0f, -sy, 0f,
                0f, 1f, 0f, 0f,
                sy, 0f, cy, 0f,
                0f, 0f, -3.46f, 1f,
            )
            val nmat = floatArrayOf(cy, 0f, -sy, 0f, 1f, 0f, sy, 0f, cy)

            GLES20.glViewport(0, 0, size, size)
            GLES20.glEnable(GLES20.GL_DEPTH_TEST)
            GLES20.glDepthFunc(GLES20.GL_LEQUAL)
            GLES20.glEnable(GLES20.GL_CULL_FACE)
            GLES20.glCullFace(GLES20.GL_BACK)
            GLES20.glClearColor(0f, 0f, 0f, 1f)

            fun renderFrame(drawShells: Boolean): ByteArray {
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texMatcap)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texStarry)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texBack)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texRoman)

                GLES20.glUseProgram(coinProg)
                bindMesh(coinProg, coinVbos)
                GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(coinProg, "uProj"), 1, false, proj, 0)
                GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(coinProg, "uModel"), 1, false, model, 0)
                GLES20.glUniformMatrix3fv(GLES20.glGetUniformLocation(coinProg, "uNormalMat"), 1, false, nmat, 0)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uMatcap"), 0)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uStarryTex"), 1)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uBackSdf"), 2)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uRomanTex"), 3)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uHasFront"), 0)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uFrontDie"), 1)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uDormant"), 0)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uAlloy"), 0)
                GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uRingTheme"), 1)
                GLES20.glUniform1f(GLES20.glGetUniformLocation(coinProg, "uSpecBoost"), 1.05f)
                GLES20.glUniform1f(GLES20.glGetUniformLocation(coinProg, "uFlash"), 0f)
                GLES20.glDrawElements(GLES20.GL_TRIANGLES, coinMesh.opaqueIndexCount, GLES20.GL_UNSIGNED_SHORT, 0)

                if (drawShells) {
                    GLES20.glUseProgram(shellProg)
                    bindMesh(shellProg, shellVbos)
                    GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(shellProg, "uProj"), 1, false, proj, 0)
                    GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(shellProg, "uModel"), 1, false, model, 0)
                    GLES20.glUniformMatrix3fv(GLES20.glGetUniformLocation(shellProg, "uNormalMat"), 1, false, nmat, 0)
                    GLES20.glUniform1i(GLES20.glGetUniformLocation(shellProg, "uMatcap"), 0)
                    GLES20.glUniform1i(GLES20.glGetUniformLocation(shellProg, "uBackSdf"), 2)
                    GLES20.glUniform1i(GLES20.glGetUniformLocation(shellProg, "uAlloy"), 0)
                    GLES20.glUniform1f(GLES20.glGetUniformLocation(shellProg, "uSpecBoost"), 1.05f)
                    GLES20.glUniform1f(GLES20.glGetUniformLocation(shellProg, "uFlash"), 0f)
                    GLES20.glDrawElements(GLES20.GL_TRIANGLES, shellMesh.indices.size, GLES20.GL_UNSIGNED_SHORT, 0)
                }

                assertEquals("Expected zero OpenGL ES 2.0 errors", GLES20.GL_NO_ERROR, GLES20.glGetError())
                val pixels = ByteBuffer.allocateDirect(size * size * 4).order(ByteOrder.nativeOrder())
                GLES20.glReadPixels(0, 0, size, size, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
                return ByteArray(size * size * 4).also { pixels.get(it) }
            }

            val withoutShells = renderFrame(drawShells = false)
            val withShells = renderFrame(drawShells = true)

            var changedPixels = 0
            for (y in 160 until 352) {
                for (x in 140 until 372) {
                    val o = (y * size + x) * 4
                    val diff = abs((withShells[o].toInt() and 0xFF) - (withoutShells[o].toInt() and 0xFF)) +
                        abs((withShells[o + 1].toInt() and 0xFF) - (withoutShells[o + 1].toInt() and 0xFF)) +
                        abs((withShells[o + 2].toInt() and 0xFF) - (withoutShells[o + 2].toInt() and 0xFF))
                    if (diff > 24) changedPixels++
                }
            }
            assertTrue(
                "3D back lettering shells must visibly render on device GPU (changedPixels=$changedPixels)",
                changedPixels > 1200,
            )

            // Also verify Patch Weaver (uFrontDie = 5, EMERALD ring uRingTheme = 3) compiles and renders green/gold cleanly
            val patchMesh = BadgeMeshBuilder.buildPatchWeaverMesh(BadgeTier.TIER_4)
            val patchVbos = uploadMesh(patchMesh)
            val frontRot = -0.35f
            val fCy = cos(frontRot.toDouble()).toFloat()
            val fSy = sin(frontRot.toDouble()).toFloat()
            val frontModel = floatArrayOf(
                fCy, 0f, -fSy, 0f,
                0f, 1f, 0f, 0f,
                fSy, 0f, fCy, 0f,
                0f, 0f, -3.46f, 1f,
            )
            val frontNmat = floatArrayOf(fCy, 0f, -fSy, 0f, 1f, 0f, fSy, 0f, fCy)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            GLES20.glUseProgram(coinProg)
            bindMesh(coinProg, patchVbos)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(coinProg, "uProj"), 1, false, proj, 0)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(coinProg, "uModel"), 1, false, frontModel, 0)
            GLES20.glUniformMatrix3fv(GLES20.glGetUniformLocation(coinProg, "uNormalMat"), 1, false, frontNmat, 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uFrontDie"), 5)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uRingTheme"), BadgeRingTheme.EMERALD.shaderIndex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uAlloy"), BadgeAlloy.CHAMPAGNE_GOLD.shaderIndex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uDormant"), 0)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, patchMesh.opaqueIndexCount, GLES20.GL_UNSIGNED_SHORT, 0)
            if (patchMesh.indices.size > patchMesh.opaqueIndexCount) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_COLOR)
                GLES20.glDepthMask(false)
                GLES20.glDrawElements(
                    GLES20.GL_TRIANGLES,
                    patchMesh.indices.size - patchMesh.opaqueIndexCount,
                    GLES20.GL_UNSIGNED_SHORT,
                    patchMesh.opaqueIndexCount * 2,
                )
                GLES20.glDepthMask(true)
                GLES20.glDisable(GLES20.GL_BLEND)
            }
            assertEquals("Expected zero GL errors rendering PatchWeaver", GLES20.GL_NO_ERROR, GLES20.glGetError())
            val patchBuf = ByteBuffer.allocateDirect(size * size * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, size, size, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, patchBuf)
            val patchPixels = ByteArray(size * size * 4).also { patchBuf.get(it) }
            var emeraldPixels = 0
            for (i in 0 until size * size) {
                val r = patchPixels[i * 4].toInt() and 0xFF
                val g = patchPixels[i * 4 + 1].toInt() and 0xFF
                val b = patchPixels[i * 4 + 2].toInt() and 0xFF
                if (g > r + 24 && g > b + 12 && g > 70) emeraldPixels++
            }
            assertTrue(
                "PatchWeaver must visibly render emerald ring and beacon crystal (emeraldPixels=$emeraldPixels)",
                emeraldPixels > 2500,
            )

            // Also verify Dawn Pioneer (uFrontDie = 6, OBSIDIAN_TITANIUM + AMBER ring uRingTheme = 4) renders cleanly
            val pioneerMesh = BadgeMeshBuilder.buildDawnPioneerMesh()
            val pioneerVbos = uploadMesh(pioneerMesh)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            GLES20.glUseProgram(coinProg)
            bindMesh(coinProg, pioneerVbos)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(coinProg, "uProj"), 1, false, proj, 0)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(coinProg, "uModel"), 1, false, frontModel, 0)
            GLES20.glUniformMatrix3fv(GLES20.glGetUniformLocation(coinProg, "uNormalMat"), 1, false, frontNmat, 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uFrontDie"), 6)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uRingTheme"), BadgeRingTheme.AMBER.shaderIndex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uAlloy"), BadgeAlloy.OBSIDIAN_TITANIUM.shaderIndex)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uDormant"), 0)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, pioneerMesh.opaqueIndexCount, GLES20.GL_UNSIGNED_SHORT, 0)
            if (pioneerMesh.indices.size > pioneerMesh.opaqueIndexCount) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_COLOR)
                GLES20.glDepthMask(false)
                GLES20.glDrawElements(
                    GLES20.GL_TRIANGLES,
                    pioneerMesh.indices.size - pioneerMesh.opaqueIndexCount,
                    GLES20.GL_UNSIGNED_SHORT,
                    pioneerMesh.opaqueIndexCount * 2,
                )
                GLES20.glDepthMask(true)
                GLES20.glDisable(GLES20.GL_BLEND)
            }
            assertEquals("Expected zero GL errors rendering DawnPioneer", GLES20.GL_NO_ERROR, GLES20.glGetError())
            val pioneerBuf = ByteBuffer.allocateDirect(size * size * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, size, size, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pioneerBuf)
            val pioneerPixels = ByteArray(size * size * 4).also { pioneerBuf.get(it) }
            var amberPixels = 0
            for (i in 0 until size * size) {
                val r = pioneerPixels[i * 4].toInt() and 0xFF
                val g = pioneerPixels[i * 4 + 1].toInt() and 0xFF
                val b = pioneerPixels[i * 4 + 2].toInt() and 0xFF
                if (r > 120 && g > 70 && r > b + 45) amberPixels++
            }
            assertTrue(
                "DawnPioneer must visibly render solar-amber ring and golden compass (amberPixels=$amberPixels)",
                amberPixels > 3000,
            )
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, eglContext)
            EGL14.eglTerminate(display)
        }
    }
}
