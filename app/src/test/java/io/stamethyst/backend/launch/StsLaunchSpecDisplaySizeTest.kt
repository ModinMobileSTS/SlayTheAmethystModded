package io.stamethyst.backend.launch

import io.stamethyst.backend.render.FullscreenCanvasSize
import org.junit.Assert.assertEquals
import org.junit.Test

class StsLaunchSpecDisplaySizeTest {
    @Test
    fun onlyLaunchingPortraitModRequestsPortrait() {
        val selected = listOf("basemod", "sts1portrait")
        assertEquals(true, StsLaunchSpec.needsPortraitCanvas(StsLaunchSpec.LAUNCH_MODE_MTS, selected))
        assertEquals(false, StsLaunchSpec.needsPortraitCanvas(StsLaunchSpec.LAUNCH_MODE_VANILLA, selected))
        assertEquals(false, StsLaunchSpec.needsPortraitCanvas(StsLaunchSpec.LAUNCH_MODE_MTS, listOf("sts1portrait-addon")))
        assertEquals(false, StsLaunchSpec.needsPortraitCanvas(StsLaunchSpec.LAUNCH_MODE_MTS, emptyList()))
    }
    @Test
    fun resolveLaunchVirtualSize_prefersCroppedBridgeViewport() {
        assertEquals(
            FullscreenCanvasSize(width = 2304, height = 1080),
            StsLaunchSpec.resolveLaunchVirtualSize(
                bridgeWidth = 2304,
                bridgeHeight = 1080,
                fallback = { error("Must not recompute a ready surface") },
            )
        )
    }

    @Test
    fun resolveLaunchVirtualSize_usesFullscreenFallbackUntilBridgeIsReady() {
        assertEquals(
            FullscreenCanvasSize(width = 2400, height = 1080),
            StsLaunchSpec.resolveLaunchVirtualSize(
                bridgeWidth = 0,
                bridgeHeight = 0,
                fallback = { FullscreenCanvasSize(2400, 1080) },
            )
        )
    }
}
