package io.stamethyst.ui.badge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.util.Log
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.TextureView
import android.view.ViewConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

private const val TAG = "BadgeMedallionGL"
private const val ASSET_MATCAP = "badges/gold_matcap_256.jpg"
private const val ASSET_STARRY = "badges/amethyst_starry_512.jpg"
private const val HERO_TILT_RAD = -0.38f

enum class BadgeViewAngle {
    FRONT,
    TILT,
    BACK,
}

@Stable
internal class BadgeMedallionController(
    initialTier: BadgeTier? = BadgeTier.TIER_1,
    initialAlloy: BadgeAlloy = BadgeAlloy.CHAMPAGNE_GOLD,
    initialRingTheme: BadgeRingTheme = BadgeRingTheme.AMETHYST,
) {
    internal val lock = Any()

    // Physics state (horizontal Y-axis rotation ONLY; pitch locked to 0)
    internal var rotY: Float = HERO_TILT_RAD
    internal var velY: Float = 0f
    internal var targetY: Float? = null
    internal var idle: Boolean = true
    internal var dragging: Boolean = false
    internal var phase: Float = 0f
    internal var flash: Float = 0f

    // Material & modular tier state
    internal var tierIndex: Int = initialTier?.index ?: -1
    internal var alloyIndex: Int = initialAlloy.shaderIndex
    internal var ringThemeIndex: Int = initialRingTheme.shaderIndex
    internal var specBoost: Float = 1.05f

    var activeViewAngle by mutableStateOf(BadgeViewAngle.TILT)
        private set

    fun turnTo(angle: BadgeViewAngle) {
        synchronized(lock) {
            idle = false
            velY = 0f
            targetY = when (angle) {
                BadgeViewAngle.FRONT -> 0f
                BadgeViewAngle.TILT -> HERO_TILT_RAD
                BadgeViewAngle.BACK -> PI.toFloat()
            }
        }
        activeViewAngle = angle
    }

    fun flipFrontBack() {
        val next = synchronized(lock) {
            val norm = normalizeRadians(rotY)
            val goingFront = abs(norm) > PI.toFloat() * 0.5f
            idle = false
            velY = 0f
            targetY = if (goingFront) HERO_TILT_RAD else PI.toFloat()
            if (goingFront) BadgeViewAngle.TILT else BadgeViewAngle.BACK
        }
        activeViewAngle = next
    }

    fun playShowcaseSpin() {
        synchronized(lock) {
            idle = false
            velY = 0f
            rotY = -(PI.toFloat() * 2.0f + abs(HERO_TILT_RAD))
            targetY = HERO_TILT_RAD
            flash = 0.001f
        }
        activeViewAngle = BadgeViewAngle.TILT
    }

    fun updateStyle(
        tier: BadgeTier,
        alloy: BadgeAlloy,
        ringTheme: BadgeRingTheme,
        triggerFlashOnTierChange: Boolean = true,
    ) {
        synchronized(lock) {
            if (triggerFlashOnTierChange && tierIndex != tier.index) {
                flash = 0.001f
            }
            tierIndex = tier.index
            alloyIndex = alloy.shaderIndex
            ringThemeIndex = ringTheme.shaderIndex
        }
    }

    internal fun onDragStart() {
        synchronized(lock) {
            dragging = true
            idle = false
            targetY = null
            velY = 0f
        }
    }

    internal fun onDragDeltaX(deltaRad: Float) {
        synchronized(lock) {
            velY = deltaRad
            rotY += deltaRad
        }
    }

    internal fun onDragEnd() {
        synchronized(lock) {
            dragging = false
        }
    }

    internal fun reportAngleFromRenderThread(currentRotY: Float) {
        val norm = normalizeRadians(currentRotY)
        val next = when {
            abs(norm) > PI.toFloat() * 0.5f -> BadgeViewAngle.BACK
            abs(norm) < 0.20f -> BadgeViewAngle.FRONT
            else -> BadgeViewAngle.TILT
        }
        if (next != activeViewAngle) {
            activeViewAngle = next
        }
    }

    private fun normalizeRadians(rad: Float): Float {
        val twoPi = (PI * 2.0).toFloat()
        return ((rad % twoPi) + twoPi + PI.toFloat()) % twoPi - PI.toFloat()
    }
}

@Composable
internal fun rememberBadgeMedallionController(
    initialTier: BadgeTier?,
    initialAlloy: BadgeAlloy,
    initialRingTheme: BadgeRingTheme,
): BadgeMedallionController = remember(initialTier, initialAlloy, initialRingTheme) {
    BadgeMedallionController(
        initialTier = initialTier,
        initialAlloy = initialAlloy,
        initialRingTheme = initialRingTheme,
    )
}

@Composable
internal fun BadgeMedallionGlView(
    badge: BadgeDefinition,
    acquiredDate: String,
    controller: BadgeMedallionController,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var glViewRef by remember { mutableStateOf<BadgeMedallionTextureView?>(null) }

    DisposableEffect(lifecycleOwner, glViewRef) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> glViewRef?.setRenderingPaused(true)
                Lifecycle.Event.ON_RESUME -> glViewRef?.setRenderingPaused(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            glViewRef?.setRenderingPaused(true)
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            BadgeMedallionTextureView(
                context = context,
                badge = badge,
                acquiredDate = acquiredDate,
                controller = controller,
            ).also { view ->
                glViewRef = view
            }
        },
        onRelease = { view ->
            view.releaseRenderer()
            if (glViewRef === view) {
                glViewRef = null
            }
        },
    )
}

/**
 * Transparent hardware-accelerated OpenGL ES 2.0 TextureView rendering the Direction-C
 * 3D medallion at native display refresh rate (60-120 FPS) with strictly horizontal Y-axis spin.
 */
private class BadgeMedallionTextureView(
    context: Context,
    private val badge: BadgeDefinition,
    private val acquiredDate: String,
    private val controller: BadgeMedallionController,
) : TextureView(context), TextureView.SurfaceTextureListener {

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var lastX = 0f
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var renderThread: BadgeGlRenderThread? = null
    private var paused = false

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                controller.flipFrontBack()
                return true
            }
        },
    )

    init {
        isOpaque = false
        surfaceTextureListener = this
    }

    fun setRenderingPaused(paused: Boolean) {
        this.paused = paused
        renderThread?.setPaused(paused)
    }

    fun releaseRenderer() {
        stopThread()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        stopThread()
        val thread = BadgeGlRenderThread(
            context = context.applicationContext,
            surfaceTexture = surface,
            badge = badge,
            acquiredDate = acquiredDate,
            controller = controller,
            initialWidth = width,
            initialHeight = height,
            onAngleUpdated = { rotY ->
                post { controller.reportAngleFromRenderThread(rotY) }
            },
        )
        thread.setPaused(paused)
        renderThread = thread
        thread.start()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        renderThread?.onResize(width, height)
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        stopThread()
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                downX = event.x
                lastX = event.x
                controller.onDragStart()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(activePointerId)
                if (idx >= 0) {
                    val x = event.getX(idx)
                    if (abs(x - downX) > touchSlop) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    val dx = x - lastX
                    lastX = x
                    val viewWidth = width.coerceAtLeast(1).toFloat()
                    // Horizontal-only Y-axis spin; vertical drag intentionally ignored.
                    val deltaRad = (dx / viewWidth) * 3.9f
                    controller.onDragDeltaX(deltaRad)
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val pointerIndex = event.actionIndex
                if (event.getPointerId(pointerIndex) == activePointerId) {
                    val newIndex = if (pointerIndex == 0) 1 else 0
                    if (newIndex < event.pointerCount) {
                        activePointerId = event.getPointerId(newIndex)
                        lastX = event.getX(newIndex)
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                parent?.requestDisallowInterceptTouchEvent(false)
                controller.onDragEnd()
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    performClick()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean = super.performClick()

    private fun stopThread() {
        val thread = renderThread ?: return
        renderThread = null
        thread.requestExit()
        try {
            thread.join(800L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}

private class MeshGlBuffers(
    val posVbo: Int,
    val norVbo: Int,
    val tanVbo: Int,
    val uvVbo: Int,
    val metaVbo: Int,
    val idxVbo: Int,
    val indexCount: Int,
    val opaqueIndexCount: Int,
) {
    fun delete() {
        val ids = intArrayOf(posVbo, norVbo, tanVbo, uvVbo, metaVbo, idxVbo)
        GLES20.glDeleteBuffers(ids.size, ids, 0)
    }
}

private class BadgeGlRenderThread(
    private val context: Context,
    private val surfaceTexture: SurfaceTexture,
    private val badge: BadgeDefinition,
    private val acquiredDate: String,
    private val controller: BadgeMedallionController,
    initialWidth: Int,
    initialHeight: Int,
    private val onAngleUpdated: (Float) -> Unit,
) : Thread("BadgeMedallionGL") {

    private val stateLock = ReentrantLock()
    private val stateCond = stateLock.newCondition()
    @Volatile
    private var running = true
    @Volatile
    private var paused = false
    private var viewportWidth = initialWidth.coerceAtLeast(1)
    private var viewportHeight = initialHeight.coerceAtLeast(1)
    private var sizeDirty = true

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    private var coinProg = 0
    private var shellProg = 0
    private var coinBufs: MeshGlBuffers? = null
    private var shellBufs: MeshGlBuffers? = null

    private var texMatcap = 0
    private var texFront = 0
    private var texStarry = 0
    private var texBackSdf = 0
    private val romanTextures = IntArray(BadgeTier.entries.size)

    // Coin uniform locations
    private var cProj = -1
    private var cModel = -1
    private var cNormalMat = -1
    private var cMatcap = -1
    private var cFront = -1
    private var cHasFront = -1
    private var cStarry = -1
    private var cBackSdf = -1
    private var cRomanTex = -1
    private var cAlloy = -1
    private var cRingTheme = -1
    private var cSpecBoost = -1
    private var cFlash = -1

    // Coin attribute locations
    private var cAPos = -1
    private var cANor = -1
    private var cATan = -1
    private var cAUv = -1
    private var cAMeta = -1

    // Back 3D lettering shell uniform & attribute locations
    private var sProj = -1
    private var sModel = -1
    private var sNormalMat = -1
    private var sMatcap = -1
    private var sBackSdf = -1
    private var sAlloy = -1
    private var sSpecBoost = -1
    private var sFlash = -1
    private var sAPos = -1
    private var sANor = -1
    private var sATan = -1
    private var sAUv = -1
    private var sAMeta = -1

    private val projMatrix = FloatArray(16)
    private val modelMatrix = FloatArray(16)
    private val normalMatrix = FloatArray(9)

    fun onResize(width: Int, height: Int) {
        stateLock.withLock {
            viewportWidth = width.coerceAtLeast(1)
            viewportHeight = height.coerceAtLeast(1)
            sizeDirty = true
            stateCond.signalAll()
        }
    }

    fun setPaused(pause: Boolean) {
        stateLock.withLock {
            paused = pause
            stateCond.signalAll()
        }
    }

    fun requestExit() {
        stateLock.withLock {
            running = false
            paused = false
            stateCond.signalAll()
        }
    }

    override fun run() {
        if (!initEgl()) {
            releaseEgl()
            Log.e(TAG, "Failed to initialize EGL14 for badge renderer")
            return
        }
        try {
            initGlScene()
            var lastFrameNs = System.nanoTime()
            var lastAngleReportNs = 0L

            while (running) {
                stateLock.withLock {
                    while (running && paused) {
                        try {
                            stateCond.await()
                        } catch (_: InterruptedException) {
                            break
                        }
                        lastFrameNs = System.nanoTime()
                    }
                    if (!running) break
                    if (sizeDirty) {
                        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
                        sizeDirty = false
                    }
                }

                val nowNs = System.nanoTime()
                val dtSec = ((nowNs - lastFrameNs) / 1_000_000_000.0).toFloat().coerceIn(0.001f, 0.05f)
                lastFrameNs = nowNs
                val step60 = dtSec * 60f

                val snapshot = stepPhysics(step60)
                drawFrame(snapshot)
                EGL14.eglSwapBuffers(eglDisplay, eglSurface)

                if (nowNs - lastAngleReportNs > 100_000_000L) {
                    lastAngleReportNs = nowNs
                    onAngleUpdated(snapshot.rotY)
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Badge GL render loop failed", t)
        } finally {
            releaseGlScene()
            releaseEgl()
        }
    }

    private data class RenderSnapshot(
        val rotY: Float,
        val tierIndex: Int,
        val alloyIndex: Int,
        val ringThemeIndex: Int,
        val specBoost: Float,
        val flash: Float,
    )

    private fun stepPhysics(step60: Float): RenderSnapshot {
        return synchronized(controller.lock) {
            if (controller.flash > 0f) {
                controller.flash += 0.022f * step60
                if (controller.flash >= 1f) controller.flash = 0f
            }
            val target = controller.targetY
            when {
                target != null -> {
                    val alpha = 1f - 0.90f.pow(step60)
                    controller.rotY += (target - controller.rotY) * alpha
                    if (abs(target - controller.rotY) < 0.003f) {
                        controller.rotY = target
                        controller.targetY = null
                    }
                }

                controller.idle && !controller.dragging -> {
                    controller.phase += 0.015f * step60
                    val goalY = sin(controller.phase.toDouble()).toFloat() * 0.44f
                    val alpha = 1f - 0.94f.pow(step60)
                    controller.rotY += (goalY - controller.rotY) * alpha
                }

                !controller.dragging -> {
                    controller.rotY += controller.velY * step60
                    controller.velY *= 0.93f.pow(step60)
                    if (abs(controller.velY) < 1e-4f) controller.velY = 0f
                }
            }
            RenderSnapshot(
                rotY = controller.rotY,
                tierIndex = controller.tierIndex.coerceIn(0, romanTextures.lastIndex),
                alloyIndex = controller.alloyIndex,
                ringThemeIndex = controller.ringThemeIndex,
                specBoost = controller.specBoost,
                flash = controller.flash,
            )
        }
    }

    private fun drawFrame(s: RenderSnapshot) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)

        val aspect = viewportWidth.toFloat() / viewportHeight.coerceAtLeast(1).toFloat()
        val fovyRad = Math.toRadians(36.0).toFloat()
        val tanHalfFovy = tan((fovyRad * 0.5f).toDouble()).toFloat()
        val minSpan = min(1f, aspect).coerceAtLeast(0.45f)
        val camZ = (1.16f / (tanHalfFovy * minSpan)).coerceAtLeast(3.46f)

        fillPerspectiveMatrix(projMatrix, fovyRad, aspect, 0.1f, 20.0f)
        fillModelYMatrices(modelMatrix, normalMatrix, s.rotY, camZ)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texMatcap)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texStarry)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE2)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texBackSdf)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE3)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, romanTextures[s.tierIndex])
        GLES20.glActiveTexture(GLES20.GL_TEXTURE4)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texFront)

        // Draw opaque coin + front sculpture + reverse 3D metallic lettering before translucent halos.
        coinBufs?.let { bufs ->
            GLES20.glUseProgram(coinProg)
            bindMeshAttributes(bufs, cAPos, cANor, cATan, cAUv, cAMeta)
            GLES20.glUniformMatrix4fv(cProj, 1, false, projMatrix, 0)
            GLES20.glUniformMatrix4fv(cModel, 1, false, modelMatrix, 0)
            GLES20.glUniformMatrix3fv(cNormalMat, 1, false, normalMatrix, 0)
            GLES20.glUniform1i(cMatcap, 0)
            GLES20.glUniform1i(cFront, 4)
            GLES20.glUniform1i(cHasFront, if (texFront != 0) 1 else 0)
            GLES20.glUniform1i(cStarry, 1)
            GLES20.glUniform1i(cBackSdf, 2)
            GLES20.glUniform1i(cRomanTex, 3)
            GLES20.glUniform1i(cAlloy, s.alloyIndex)
            GLES20.glUniform1i(cRingTheme, s.ringThemeIndex)
            GLES20.glUniform1f(cSpecBoost, s.specBoost)
            GLES20.glUniform1f(cFlash, s.flash)
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, bufs.opaqueIndexCount, GLES20.GL_UNSIGNED_SHORT, 0)

            // Pass 2: 24-shell 3D raised metallic SDF lettering on the reverse face.
            shellBufs?.let { sBufs ->
                GLES20.glUseProgram(shellProg)
                bindMeshAttributes(sBufs, sAPos, sANor, sATan, sAUv, sAMeta)
                GLES20.glUniformMatrix4fv(sProj, 1, false, projMatrix, 0)
                GLES20.glUniformMatrix4fv(sModel, 1, false, modelMatrix, 0)
                GLES20.glUniformMatrix3fv(sNormalMat, 1, false, normalMatrix, 0)
                GLES20.glUniform1i(sMatcap, 0)
                GLES20.glUniform1i(sBackSdf, 2)
                GLES20.glUniform1i(sAlloy, s.alloyIndex)
                GLES20.glUniform1f(sSpecBoost, s.specBoost)
                GLES20.glUniform1f(sFlash, s.flash)
                GLES20.glDrawElements(GLES20.GL_TRIANGLES, sBufs.indexCount, GLES20.GL_UNSIGNED_SHORT, 0)
            }

            val haloIndices = bufs.indexCount - bufs.opaqueIndexCount
            if (haloIndices > 0) {
                GLES20.glUseProgram(coinProg)
                bindMeshAttributes(bufs, cAPos, cANor, cATan, cAUv, cAMeta)
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFuncSeparate(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_COLOR,
                    GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
                GLES20.glDepthMask(false)
                GLES20.glDrawElements(GLES20.GL_TRIANGLES, haloIndices, GLES20.GL_UNSIGNED_SHORT, bufs.opaqueIndexCount * 2)
                GLES20.glDepthMask(true)
                GLES20.glDisable(GLES20.GL_BLEND)
            }
        }
    }

    private fun initGlScene() {
        coinProg = createProgram(BadgeShaders.COIN_VERT, BadgeShaders.COIN_FRAG)
        shellProg = createProgram(BadgeShaders.SHELL_VERT, BadgeShaders.SHELL_FRAG)

        cAPos = GLES20.glGetAttribLocation(coinProg, "aPos")
        cANor = GLES20.glGetAttribLocation(coinProg, "aNor")
        cATan = GLES20.glGetAttribLocation(coinProg, "aTan")
        cAUv = GLES20.glGetAttribLocation(coinProg, "aUv")
        cAMeta = GLES20.glGetAttribLocation(coinProg, "aMeta")

        cProj = GLES20.glGetUniformLocation(coinProg, "uProj")
        cModel = GLES20.glGetUniformLocation(coinProg, "uModel")
        cNormalMat = GLES20.glGetUniformLocation(coinProg, "uNormalMat")
        cMatcap = GLES20.glGetUniformLocation(coinProg, "uMatcap")
        cFront = GLES20.glGetUniformLocation(coinProg, "uFront")
        cHasFront = GLES20.glGetUniformLocation(coinProg, "uHasFront")
        GLES20.glUseProgram(coinProg)
        val frontDie = when (badge) {
            BadgeCatalog.StarGate -> 1
            BadgeCatalog.ModArchive -> 2
            BadgeCatalog.LastEmber -> 3
            BadgeCatalog.RuneCompiler -> 4
            BadgeCatalog.PatchWeaver -> 5
            BadgeCatalog.DawnPioneer -> 6
            else -> 0
        }
        GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uFrontDie"), frontDie)
        cStarry = GLES20.glGetUniformLocation(coinProg, "uStarryTex")
        cBackSdf = GLES20.glGetUniformLocation(coinProg, "uBackSdf")
        cRomanTex = GLES20.glGetUniformLocation(coinProg, "uRomanTex")
        cAlloy = GLES20.glGetUniformLocation(coinProg, "uAlloy")
        cRingTheme = GLES20.glGetUniformLocation(coinProg, "uRingTheme")
        cSpecBoost = GLES20.glGetUniformLocation(coinProg, "uSpecBoost")
        cFlash = GLES20.glGetUniformLocation(coinProg, "uFlash")

        sAPos = GLES20.glGetAttribLocation(shellProg, "aPos")
        sANor = GLES20.glGetAttribLocation(shellProg, "aNor")
        sATan = GLES20.glGetAttribLocation(shellProg, "aTan")
        sAUv = GLES20.glGetAttribLocation(shellProg, "aUv")
        sAMeta = GLES20.glGetAttribLocation(shellProg, "aMeta")
        sProj = GLES20.glGetUniformLocation(shellProg, "uProj")
        sModel = GLES20.glGetUniformLocation(shellProg, "uModel")
        sNormalMat = GLES20.glGetUniformLocation(shellProg, "uNormalMat")
        sMatcap = GLES20.glGetUniformLocation(shellProg, "uMatcap")
        sBackSdf = GLES20.glGetUniformLocation(shellProg, "uBackSdf")
        sAlloy = GLES20.glGetUniformLocation(shellProg, "uAlloy")
        sSpecBoost = GLES20.glGetUniformLocation(shellProg, "uSpecBoost")
        sFlash = GLES20.glGetUniformLocation(shellProg, "uFlash")

        val tier = BadgeTier.entries.getOrNull(controller.tierIndex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(coinProg, "uDormant"), if (tier == null) 1 else 0)
        coinBufs = uploadMesh(when (badge) {
            BadgeCatalog.StarGate -> BadgeMeshBuilder.buildStarGateMesh(tier)
            BadgeCatalog.ModArchive -> BadgeMeshBuilder.buildModArchiveMesh(tier)
            BadgeCatalog.LastEmber -> BadgeMeshBuilder.buildLastEmberMesh()
            BadgeCatalog.RuneCompiler -> BadgeMeshBuilder.buildRuneCompilerMesh(tier)
            BadgeCatalog.PatchWeaver -> BadgeMeshBuilder.buildPatchWeaverMesh(tier)
            BadgeCatalog.DawnPioneer -> BadgeMeshBuilder.buildDawnPioneerMesh()
            else -> {
                val bitmap = decodeAsset(badge.previewAsset(tier))
                try {
                    texFront = uploadBitmap(bitmap, GLES20.GL_CLAMP_TO_EDGE)
                    BadgeMeshBuilder.buildReliefMesh(frontRelief(bitmap))
                } finally {
                    bitmap.recycle()
                }
            }
        })
        shellBufs = uploadMesh(BadgeMeshBuilder.buildBackTextShellMesh())
        texMatcap = uploadAssetTexture(ASSET_MATCAP, GLES20.GL_CLAMP_TO_EDGE)
        texStarry = uploadAssetTexture(ASSET_STARRY, GLES20.GL_REPEAT)
        texBackSdf = uploadRgbaTexture(BadgeSdfBaker.getOrBakeBackInscriptionSdf(acquiredDate))
        BadgeTier.entries.forEach { tier ->
            val mark = if (badge.milestones.size == 1 && tier == BadgeTier.TIER_1) "✦" else tier.romanNumeral
            romanTextures[tier.index] = uploadRgbaTexture(
                BadgeSdfBaker.getOrBakeRomanPlateSdf(mark),
            )
        }

        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glEnable(GLES20.GL_CULL_FACE)
        GLES20.glCullFace(GLES20.GL_BACK)
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glViewport(0, 0, viewportWidth, viewportHeight)
        val initError = GLES20.glGetError()
        if (initError != GLES20.GL_NO_ERROR) {
            Log.w(TAG, "GL error after badge scene init: 0x${initError.toString(16)}")
        }
    }

    private fun releaseGlScene() {
        coinBufs?.delete()
        coinBufs = null
        shellBufs?.delete()
        shellBufs = null

        val texIds = intArrayOf(texMatcap, texStarry, texBackSdf, texFront) + romanTextures
        val validTex = texIds.filter { it != 0 }.toIntArray()
        if (validTex.isNotEmpty()) {
            GLES20.glDeleteTextures(validTex.size, validTex, 0)
        }
        texMatcap = 0
        texStarry = 0
        texBackSdf = 0
        texFront = 0
        romanTextures.fill(0)

        if (coinProg != 0) {
            GLES20.glDeleteProgram(coinProg)
            coinProg = 0
        }
        if (shellProg != 0) {
            GLES20.glDeleteProgram(shellProg)
            shellProg = 0
        }
    }

    private fun uploadMesh(mesh: BadgeMeshData): MeshGlBuffers {
        val ids = IntArray(6)
        GLES20.glGenBuffers(6, ids, 0)

        fun uploadFloatVbo(id: Int, data: FloatArray) {
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, id)
            GLES20.glBufferData(
                GLES20.GL_ARRAY_BUFFER,
                data.size * 4,
                mesh.toDirectFloatBuffer(data),
                GLES20.GL_STATIC_DRAW,
            )
        }

        uploadFloatVbo(ids[0], mesh.positions)
        uploadFloatVbo(ids[1], mesh.normals)
        uploadFloatVbo(ids[2], mesh.tangents)
        uploadFloatVbo(ids[3], mesh.uvs)
        uploadFloatVbo(ids[4], mesh.meta)

        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, ids[5])
        GLES20.glBufferData(
            GLES20.GL_ELEMENT_ARRAY_BUFFER,
            mesh.indices.size * 2,
            mesh.toDirectShortBuffer(mesh.indices),
            GLES20.GL_STATIC_DRAW,
        )

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)

        return MeshGlBuffers(
            posVbo = ids[0],
            norVbo = ids[1],
            tanVbo = ids[2],
            uvVbo = ids[3],
            metaVbo = ids[4],
            idxVbo = ids[5],
            indexCount = mesh.indices.size,
            opaqueIndexCount = mesh.opaqueIndexCount,
        )
    }

    private fun bindMeshAttributes(
        bufs: MeshGlBuffers,
        posLoc: Int,
        norLoc: Int,
        tanLoc: Int,
        uvLoc: Int,
        metaLoc: Int,
    ) {
        fun bindAttr(loc: Int, vbo: Int, size: Int) {
            if (loc < 0) return
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
            GLES20.glEnableVertexAttribArray(loc)
            GLES20.glVertexAttribPointer(loc, size, GLES20.GL_FLOAT, false, 0, 0)
        }
        bindAttr(posLoc, bufs.posVbo, 3)
        bindAttr(norLoc, bufs.norVbo, 3)
        bindAttr(tanLoc, bufs.tanVbo, 3)
        bindAttr(uvLoc, bufs.uvVbo, 2)
        bindAttr(metaLoc, bufs.metaVbo, 2)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, bufs.idxVbo)
    }

    /** Use the face artwork as a shallow height field so its engraved edges catch moving light. */
    private fun frontRelief(bitmap: Bitmap): (Float, Float) -> Float {
        val size = bitmap.width
        val pixels = IntArray(size * size)
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        return { x, y ->
            val col = ((x + 1f) * 0.5f * (size - 1)).toInt()
            val row = ((1f - y) * 0.5f * (size - 1)).toInt()
            val rgb = pixels[row * size + col]
            val luma = ((rgb shr 16 and 255) * 0.30f + (rgb shr 8 and 255) * 0.59f + (rgb and 255) * 0.11f)
            val edge = ((0.46f - x * x - y * y) * 25f).coerceIn(0f, 1f)
            (luma - 55f).coerceAtLeast(0f) * 0.00036f * edge
        }
    }

    private fun decodeAsset(path: String) = context.assets.open(path).use { stream ->
        BitmapFactory.decodeStream(stream, null, BitmapFactory.Options().apply { inScaled = false })
            ?: error("Failed to decode badge texture asset: $path")
    }

    private fun uploadAssetTexture(assetPath: String, wrapMode: Int): Int {
        val bitmap = decodeAsset(assetPath)
        return try { uploadBitmap(bitmap, wrapMode) } finally { bitmap.recycle() }
    }

    private fun uploadBitmap(bitmap: Bitmap, wrapMode: Int): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)

        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bitmap, 0)

        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapMode)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapMode)
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        return texId
    }

    private fun uploadRgbaTexture(data: RgbaTextureData): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            data.width,
            data.height,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            data.toDirectByteBuffer(),
        )
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glGenerateMipmap(GLES20.GL_TEXTURE_2D)
        return texId
    }

    private fun createProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        val program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (linkStatus[0] != GLES20.GL_TRUE) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            error("GL program link failed: $log")
        }
        return program
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] != GLES20.GL_TRUE) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            error("GL shader compile failed: $log")
        }
        return shader
    }

    private fun initEgl(): Boolean {
        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (eglDisplay == EGL14.EGL_NO_DISPLAY) return false
        val version = IntArray(2)
        if (!EGL14.eglInitialize(eglDisplay, version, 0, version, 1)) {
            eglDisplay = EGL14.EGL_NO_DISPLAY
            return false
        }

        val config = chooseBestEglConfig() ?: return false
        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        eglContext = EGL14.eglCreateContext(eglDisplay, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (eglContext == EGL14.EGL_NO_CONTEXT) return false

        val surfAttribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, config, surfaceTexture, surfAttribs, 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE) return false

        if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) return false
        EGL14.eglSwapInterval(eglDisplay, 1)
        return true
    }

    private fun chooseBestEglConfig(): EGLConfig? {
        val attempts = listOf(
            intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 24,
                EGL14.EGL_SAMPLE_BUFFERS, 1, EGL14.EGL_SAMPLES, 4,
                EGL14.EGL_NONE,
            ),
            intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_SAMPLE_BUFFERS, 1, EGL14.EGL_SAMPLES, 4,
                EGL14.EGL_NONE,
            ),
            intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_SAMPLE_BUFFERS, 1, EGL14.EGL_SAMPLES, 2,
                EGL14.EGL_NONE,
            ),
            intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_NONE,
            ),
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        for (attribs in attempts) {
            if (EGL14.eglChooseConfig(eglDisplay, attribs, 0, configs, 0, 1, numConfigs, 0) &&
                numConfigs[0] > 0 && configs[0] != null
            ) {
                return configs[0]
            }
        }
        return null
    }

    private fun releaseEgl() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                EGL14.eglDestroyContext(eglDisplay, eglContext)
                eglContext = EGL14.EGL_NO_CONTEXT
            }
            EGL14.eglTerminate(eglDisplay)
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }
    }

    private fun fillPerspectiveMatrix(
        out: FloatArray,
        fovyRad: Float,
        aspect: Float,
        near: Float,
        far: Float,
    ) {
        val f = 1.0f / tan((fovyRad * 0.5f).toDouble()).toFloat()
        val nf = 1.0f / (near - far)
        out.fill(0f)
        out[0] = f / aspect
        out[5] = f
        out[10] = (far + near) * nf
        out[11] = -1f
        out[14] = (2f * far * near) * nf
    }

    private fun fillModelYMatrices(
        modelOut: FloatArray,
        normalOut: FloatArray,
        rotY: Float,
        camZ: Float,
    ) {
        val cy = cos(rotY.toDouble()).toFloat()
        val sy = sin(rotY.toDouble()).toFloat()

        modelOut[0] = cy; modelOut[1] = 0f; modelOut[2] = -sy; modelOut[3] = 0f
        modelOut[4] = 0f; modelOut[5] = 1f; modelOut[6] = 0f; modelOut[7] = 0f
        modelOut[8] = sy; modelOut[9] = 0f; modelOut[10] = cy; modelOut[11] = 0f
        modelOut[12] = 0f; modelOut[13] = 0f; modelOut[14] = -camZ; modelOut[15] = 1f

        normalOut[0] = cy; normalOut[1] = 0f; normalOut[2] = -sy
        normalOut[3] = 0f; normalOut[4] = 1f; normalOut[5] = 0f
        normalOut[6] = sy; normalOut[7] = 0f; normalOut[8] = cy
    }
}
