package io.stamethyst.backend.background

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherBackgroundWorkRegistryTest {
    private class FakeServiceHost : LauncherBackgroundWorkRegistry.ServiceHost {
        val updates = mutableListOf<List<BackgroundWorkEntry>>()
        var allReleasedCount = 0

        override fun onEntriesUpdated(entries: List<BackgroundWorkEntry>) {
            updates += entries
        }

        override fun onAllEntriesReleased() {
            allReleasedCount += 1
        }
    }

    private fun fakeContext(): Context = object : ContextWrapper(Application()) {
        override fun getApplicationContext(): Context = this
    }

    @Test
    fun referenceCountedLeasesStartUpdateAndReleaseSingleKeepAliveService() {
        var starts = 0
        var stops = 0
        val registry = LauncherBackgroundWorkRegistry.forTest(
            startService = {
                starts += 1
                true
            },
            stopService = { stops += 1 },
        )
        val context = fakeContext()
        val host = FakeServiceHost()

        // First lease triggers startService.
        val first = registry.acquire(context, id = "task-1", title = "下载游戏本体", message = "连接中", progressPercent = 0)
        assertEquals(1, starts)
        assertEquals(0, stops)
        assertTrue(registry.hasActiveWork())

        // Service attaches and reads active snapshot.
        val attached = registry.attachServiceHost(host)
        assertEquals(1, attached.size)
        assertEquals("task-1", attached.first().id)

        // Second concurrent lease reuses attached service without calling startService again.
        val second = registry.acquire(context, id = "task-2", title = "导入模组", message = "修补中", progressPercent = 25)
        assertEquals(1, starts)
        assertEquals(2, registry.activeEntries.value.size)
        assertEquals(1, host.updates.size)

        // Progress updates forward to host and clamp to 0..100.
        first.update(message = "下载中", progressPercent = 142)
        assertEquals(100, registry.snapshotEntries().first { it.id == "task-1" }.progressPercent)

        // Closing first lease keeps service alive while second is active.
        first.close()
        first.close() // idempotent
        assertTrue(first.isClosed)
        assertEquals(0, host.allReleasedCount)
        assertEquals(1, registry.activeEntries.value.size)

        // Closing last lease notifies host to stop.
        second.close()
        assertFalse(registry.hasActiveWork())
        assertEquals(1, host.allReleasedCount)
    }

    @Test
    fun deferredBackgroundStartPromotesOnAppForegroundedAndStopsIfReleasedBeforeAttach() {
        var starts = 0
        var stops = 0
        val registry = LauncherBackgroundWorkRegistry.forTest(
            startService = {
                starts += 1
                false // simulate Android 12+ background FGS deferral
            },
            stopService = { stops += 1 },
        )
        val context = fakeContext()

        val lease = registry.acquire(context, id = "deferred", title = "迁移模组")
        assertEquals(1, starts)

        // App returns to foreground while work is still active and service not attached: retries start.
        registry.onAppForegrounded(context)
        assertEquals(2, starts)

        // Work finishes before service attaches: does not call stopService while unattached
        // (avoids interrupting an in-flight startForegroundService on Android 8-12).
        lease.close()
        assertEquals(0, stops)
        assertFalse(registry.hasActiveWork())

        // Returning to foreground when idle does not start service.
        registry.onAppForegrounded(context)
        assertEquals(2, starts)
    }

    @Test
    fun releasingLeaseWhileForegroundStartIsInFlightDefersStopToServiceAttach() {
        var starts = 0
        var stops = 0
        val registry = LauncherBackgroundWorkRegistry.forTest(
            startService = {
                starts += 1
                true
            },
            stopService = { stops += 1 },
        )
        val context = fakeContext()
        val host = FakeServiceHost()

        val lease = registry.acquire(context, id = "fast-task", title = "快速任务")
        assertEquals(1, starts)

        // Task completes before onStartCommand attaches the service host.
        lease.close()
        assertEquals(0, stops)

        // When onStartCommand runs, attachServiceHost returns empty so service stops itself
        // safely after calling startForeground().
        val attached = registry.attachServiceHost(host)
        assertTrue(attached.isEmpty())
        assertTrue(registry.detachServiceHostIfIdle(host))

        // Next lease after detach starts a new service cleanly.
        val next = registry.acquire(context, id = "next-task", title = "后续任务")
        assertEquals(2, starts)
        next.close()
    }

    @Test
    fun overlappingLeasesWithSameIdKeepServiceAliveUntilEveryLeaseCloses() {
        var starts = 0
        var stops = 0
        val registry = LauncherBackgroundWorkRegistry.forTest(
            startService = {
                starts += 1
                true
            },
            stopService = { stops += 1 },
        )
        val context = fakeContext()
        val host = FakeServiceHost()

        val first = registry.acquire(context, id = "io-task-1", title = "后台文件任务", message = "正在执行文件任务")
        registry.attachServiceHost(host)
        val second = registry.acquire(context, id = "io-task-1", title = "后台文件任务", message = "正在取消文件任务")

        // Logical id is deduplicated in notifications while both leases remain tracked.
        assertEquals(1, registry.snapshotEntries().size)
        assertEquals("正在取消文件任务", registry.snapshotEntries().single().message)

        // Closing the earlier lease must not drop the newer overlapping lease's keep-alive.
        first.close()
        assertTrue(registry.hasActiveWork())
        assertEquals(0, host.allReleasedCount)
        assertEquals(0, stops)
        assertEquals(1, registry.snapshotEntries().size)
        assertEquals("正在取消文件任务", registry.snapshotEntries().single().message)

        // Closing the remaining lease releases keep-alive cleanly.
        second.close()
        assertFalse(registry.hasActiveWork())
        assertEquals(1, host.allReleasedCount)
    }

    @Test
    fun summarizeNotificationFormatsSingleAndMultipleEntries() {
        val empty = LauncherBackgroundWorkRegistry.summarizeNotification(emptyList())
        assertEquals("后台任务", empty.title)
        assertNull(empty.progressPercent)

        val single = LauncherBackgroundWorkRegistry.summarizeNotification(
            listOf(
                BackgroundWorkEntry(
                    id = "a",
                    title = "下载基础资源包",
                    message = "正在解压",
                    progressPercent = 64,
                ),
            ),
        )
        assertEquals("下载基础资源包", single.title)
        assertEquals("正在解压", single.content)
        assertEquals(64, single.progressPercent)

        val multi = LauncherBackgroundWorkRegistry.summarizeNotification(
            listOf(
                BackgroundWorkEntry(id = "a", title = "下载游戏本体", message = "下载中", progressPercent = 48),
                BackgroundWorkEntry(id = "b", title = "迁移创意工坊模组", message = "剩余 2 个"),
            ),
        )
        assertEquals("正在进行 2 项后台任务", multi.title)
        assertTrue(multi.content.contains("下载游戏本体 (48%)"))
        assertNull(multi.progressPercent)
    }
}
