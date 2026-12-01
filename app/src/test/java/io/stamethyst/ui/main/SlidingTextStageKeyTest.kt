package io.stamethyst.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SlidingTextStageKeyTest {
    @Test
    fun resourceDownloadByteTicksShareSameStageKey() {
        val first = slidingTextStageKey("正在下载外置运行资源… 1.2 MB / 85.0 MB")
        val second = slidingTextStageKey("正在下载外置运行资源… 42.6 MB / 85.0 MB（4.1 MB/s）")
        assertEquals(first, second)
        assertEquals("正在下载外置运行资源", first)
    }

    @Test
    fun resourceExtractPercentTicksShareSameStageKeyAndDifferFromDownload() {
        val download = slidingTextStageKey("正在下载外置运行资源… 85.0 MB / 85.0 MB")
        val extract1 = slidingTextStageKey("正在准备外置运行资源… 12%")
        val extract2 = slidingTextStageKey("正在准备外置运行资源… 89%")
        assertEquals(extract1, extract2)
        assertNotEquals(download, extract1)
    }

    @Test
    fun englishProgressAndLinkChecksKeepStableStageKeys() {
        assertEquals(
            slidingTextStageKey("Downloading external runtime resources... 5.0 MB / 85.0 MB"),
            slidingTextStageKey("Downloading external runtime resources... 31.4 MB / 85.0 MB"),
        )
        assertEquals(
            slidingTextStageKey("正在检查资源下载链路… 1 / 4（GitHub）"),
            slidingTextStageKey("正在检查资源下载链路… 3 / 4（Mirror）"),
        )
        assertEquals(
            slidingTextStageKey("MTS 启动阶段 15%…"),
            slidingTextStageKey("MTS 启动阶段 72%…"),
        )
    }
}
