package io.stamethyst.backend.render

import org.junit.Assert.assertEquals
import org.junit.Test

class VirtualResolutionPolicyTest {
    @Test fun portraitKeepsThePanelShapeAndScalesAgainstItsShortEdge() {
        val size = FullscreenCanvasResolution.portraitPanel(1560, 720)
        assertEquals(FullscreenCanvasSize(720, 1560), size)
        val resolution = VirtualResolutionPolicy.resolve(size.width, size.height, .5f, portrait = true)
        assertEquals(450, resolution.width)
        assertEquals(975, resolution.height)
        assertEquals(FullscreenCanvasSize(900, 1600), FullscreenCanvasResolution.portraitPanel(1600, 1600))
    }

    @Test fun safePortraitCanvasIsIdenticalBeforeAndAfterManifestRotation() {
        val expected = FullscreenCanvasSize(1080, 2319)
        assertEquals(expected, FullscreenCanvasResolution.safePortraitPanel(2400, 1080, 81, 0))
        assertEquals(expected, FullscreenCanvasResolution.safePortraitPanel(1080, 2400, 0, 81))
    }
    @Test
    fun fullscreenCanvas_normalizesPortraitPanelForLandscapeGame() {
        assertEquals(
            FullscreenCanvasSize(width = 2400, height = 1080),
            FullscreenCanvasResolution.normalizeLandscape(width = 1080, height = 2400)
        )
    }

    @Test
    fun fullscreenCanvas_keepsLandscapePanelDimensions() {
        assertEquals(
            FullscreenCanvasSize(width = 2400, height = 1080),
            FullscreenCanvasResolution.normalizeLandscape(width = 2400, height = 1080)
        )
    }

    @Test
    fun resolve_fullscreenFill_usesAvailablePhysicalSize() {
        val resolution = VirtualResolutionPolicy.resolve(
            physicalWidth = 2400,
            physicalHeight = 1080,
            renderScale = 1.0f,
            mode = VirtualResolutionMode.FULLSCREEN_FILL
        )

        assertEquals(2400, resolution.width)
        assertEquals(1080, resolution.height)
        assertEquals(1.0f, resolution.effectiveScale)
    }

    @Test
    fun resolveViewportSize_ratio4By3_fitsWithinWideScreen() {
        val viewport = VirtualResolutionPolicy.resolveViewportSize(
            availableWidth = 2400,
            availableHeight = 1080,
            mode = VirtualResolutionMode.RATIO_4_3
        )

        assertEquals(1440, viewport.width)
        assertEquals(1080, viewport.height)
    }

    @Test
    fun resolve_ratio16By9_usesFittedViewportBeforeRenderScale() {
        val resolution = VirtualResolutionPolicy.resolve(
            physicalWidth = 2400,
            physicalHeight = 1080,
            renderScale = 0.5f,
            mode = VirtualResolutionMode.RATIO_16_9
        )

        assertEquals(960, resolution.width)
        assertEquals(540, resolution.height)
        assertEquals(0.5f, resolution.effectiveScale)
    }

    @Test
    fun resolve_1080p_usesFixedBaseResolution() {
        val resolution = VirtualResolutionPolicy.resolve(
            physicalWidth = 1440,
            physicalHeight = 1080,
            renderScale = 1.0f,
            mode = VirtualResolutionMode.RESOLUTION_1080P
        )

        assertEquals(1920, resolution.width)
        assertEquals(1080, resolution.height)
        assertEquals(1.0f, resolution.effectiveScale)
    }

    @Test
    fun previewFits1080pInsideTheSelectedPixelRegionRatherThanResizingIt() {
        val region = DisplayPixelRect(100, 100, 2300, 1000)
        assertEquals(region, VirtualResolutionPolicy.previewViewport(region, 1f, VirtualResolutionMode.FULLSCREEN_FILL))
        assertEquals(
            DisplayPixelRect(400, 100, 2000, 1000),
            VirtualResolutionPolicy.previewViewport(region, 1f, VirtualResolutionMode.RESOLUTION_1080P),
        )
        assertEquals(
            DisplayPixelRect(400, 100, 2000, 1000),
            VirtualResolutionPolicy.previewViewport(region, .5f, VirtualResolutionMode.RESOLUTION_1080P),
        )
        val exactArea = DisplayPixelRect(240, 0, 2160, 1080)
        assertEquals(exactArea, VirtualResolutionPolicy.previewViewport(exactArea, 1f, VirtualResolutionMode.RESOLUTION_1080P))
    }

    @Test
    fun resolve_720p_usesFixedBaseResolution() {
        val resolution = VirtualResolutionPolicy.resolve(
            physicalWidth = 1440,
            physicalHeight = 1080,
            renderScale = 1.0f,
            mode = VirtualResolutionMode.RESOLUTION_720P
        )

        assertEquals(1280, resolution.width)
        assertEquals(720, resolution.height)
        assertEquals(1.0f, resolution.effectiveScale)
    }
}
