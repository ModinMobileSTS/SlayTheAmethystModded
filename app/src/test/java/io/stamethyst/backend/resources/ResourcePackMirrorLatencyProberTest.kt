package io.stamethyst.backend.resources

import io.stamethyst.backend.update.UpdateSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResourcePackMirrorLatencyProberTest {
    @Test
    fun classifyTierCoversFastMediumSlowAndUnavailable() {
        assertEquals(
            MirrorLatencyTier.FAST,
            ResourcePackMirrorLatencyProber.classifyTier(
                MirrorLatencySample(UpdateSource.GH_PROXY_COM, MirrorProbeStatus.REACHABLE, 120L)
            ),
        )
        assertEquals(
            MirrorLatencyTier.MEDIUM,
            ResourcePackMirrorLatencyProber.classifyTier(
                MirrorLatencySample(UpdateSource.GH_PROXY_VIP, MirrorProbeStatus.REACHABLE, 820L)
            ),
        )
        assertEquals(
            MirrorLatencyTier.SLOW,
            ResourcePackMirrorLatencyProber.classifyTier(
                MirrorLatencySample(UpdateSource.OFFICIAL, MirrorProbeStatus.REACHABLE, 1_900L)
            ),
        )
        assertEquals(
            MirrorLatencyTier.UNAVAILABLE,
            ResourcePackMirrorLatencyProber.classifyTier(
                MirrorLatencySample(UpdateSource.GH_LLKK, MirrorProbeStatus.UNREACHABLE, null)
            ),
        )
        assertEquals(
            MirrorLatencyTier.UNAVAILABLE,
            ResourcePackMirrorLatencyProber.classifyTier(null),
        )
    }

    @Test
    fun recommendFasterMirrorTriggersWhenCurrentUnreachableOrSignificantlySlower() {
        val unreachableSelected = mapOf(
            UpdateSource.OFFICIAL to MirrorLatencySample(UpdateSource.OFFICIAL, MirrorProbeStatus.UNREACHABLE, null),
            UpdateSource.GH_PROXY_COM to MirrorLatencySample(UpdateSource.GH_PROXY_COM, MirrorProbeStatus.REACHABLE, 180L),
            UpdateSource.GH_PROXY_VIP to MirrorLatencySample(UpdateSource.GH_PROXY_VIP, MirrorProbeStatus.REACHABLE, 410L),
        )
        assertEquals(
            UpdateSource.GH_PROXY_COM,
            ResourcePackMirrorLatencyProber.findRecommendedFasterMirror(
                UpdateSource.OFFICIAL,
                unreachableSelected,
            )?.source,
        )

        val muchSlowerSelected = mapOf(
            UpdateSource.OFFICIAL to MirrorLatencySample(UpdateSource.OFFICIAL, MirrorProbeStatus.REACHABLE, 920L),
            UpdateSource.GH_PROXY_COM to MirrorLatencySample(UpdateSource.GH_PROXY_COM, MirrorProbeStatus.REACHABLE, 160L),
        )
        assertEquals(
            UpdateSource.GH_PROXY_COM,
            ResourcePackMirrorLatencyProber.findRecommendedFasterMirror(
                UpdateSource.OFFICIAL,
                muchSlowerSelected,
            )?.source,
        )

        val closeLatencies = mapOf(
            UpdateSource.OFFICIAL to MirrorLatencySample(UpdateSource.OFFICIAL, MirrorProbeStatus.REACHABLE, 220L),
            UpdateSource.GH_PROXY_COM to MirrorLatencySample(UpdateSource.GH_PROXY_COM, MirrorProbeStatus.REACHABLE, 180L),
        )
        assertNull(
            ResourcePackMirrorLatencyProber.findRecommendedFasterMirror(
                UpdateSource.OFFICIAL,
                closeLatencies,
            ),
        )
    }

    @Test
    fun resolveProbeTargetUrlPrefersMirrorableGithubUrl() {
        val url = ResourcePackMirrorLatencyProber.resolveProbeTargetUrl(
            arrayOf(
                "https://example.com/custom.zip",
                "https://github.com/ModinMobileSTS/SlayTheAmethystModded/releases/download/v1/resources.zip",
            )
        )
        assertEquals(
            "https://github.com/ModinMobileSTS/SlayTheAmethystModded/releases/download/v1/resources.zip",
            url,
        )
    }
}
