package io.stamethyst.backend.steamcloud

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SteamCloudSyncProgressTrackerTest {
    @get:Rule val temp = TemporaryFolder()

    private fun upload(path: String, size: Long) = SteamCloudUploadCandidate(
        remotePath = path,
        localRelativePath = path,
        rootKind = SteamCloudRootKind.SAVES,
        fileSize = size,
        lastModifiedMs = 1L,
        sha256 = "sha256",
        sha1 = "sha1",
        kind = SteamCloudUploadCandidateKind.MODIFIED_FILE,
    )

    private fun download(path: String, size: Long) = SteamCloudRemoteOnlyChange(
        localRelativePath = path,
        rootKind = SteamCloudRootKind.SAVES,
        kind = SteamCloudRemoteOnlyChangeKind.MODIFIED_REMOTE_FILE,
        currentRemote = SteamCloudManifestEntry(
            remotePath = path,
            localRelativePath = path,
            rootKind = SteamCloudRootKind.SAVES,
            rawSize = size,
            timestamp = 1L,
            machineName = "pc",
            persistState = "Persisted",
            sha1 = "sha1",
        ),
        baselineRemote = null,
    )

    private fun delete(path: String) = SteamCloudRemoteDeleteCandidate(
        remotePath = path,
        localRelativePath = path,
        rootKind = SteamCloudRootKind.SAVES,
    )

    @Test
    fun largeFileUploadAdvancesSmoothlyWithBytesAndNeverRegressesOnRetry() {
        val fiveMb = 5L * 1024L * 1024L
        val tracker = SteamCloudSyncProgressTracker(
            downloads = emptyList(),
            uploads = listOf(upload("saves/IRONCLAD.autosave", fiveMb)),
            deletes = emptyList(),
            hasRemoteWrites = true,
        )
        assertEquals(0, tracker.currentPercent())
        val quarter = tracker.onUploadBytes(0, fiveMb / 4, fiveMb)
        val half = tracker.onUploadBytes(0, fiveMb / 2, fiveMb)
        val retryReset = tracker.onUploadBytes(0, fiveMb / 8, fiveMb)
        val fullHttp = tracker.onUploadBytes(0, fiveMb, fiveMb)
        val committed = tracker.onUploadCompleted(0)
        val verified = tracker.onVerifyRemoteCompleted()
        val done = tracker.onCommitStepCompleted(SteamCloudSyncProgressTracker.LOCAL_COMMIT_STEPS)

        assertTrue("quarter=$quarter half=$half", quarter in 15..30 && half > quarter)
        assertEquals("retry must not regress progress", half, retryReset)
        assertTrue("fullHttp=$fullHttp committed=$committed", fullHttp > half && committed > fullHttp)
        assertTrue("verified=$verified", verified >= committed && verified < 100)
        assertEquals(100, done)
    }

    @Test
    fun mixedSyncStaysStrictlyMonotonicAcrossDownloadsUploadsDeletesVerifyAndCommit() {
        val tracker = SteamCloudSyncProgressTracker(
            downloads = listOf(download("saves/a", 4096L), download("saves/b", 4096L)),
            uploads = listOf(upload("saves/c", 8192L)),
            deletes = listOf(delete("saves/d")),
            hasRemoteWrites = true,
        )
        val timeline = mutableListOf<Int>()
        timeline += tracker.currentPercent()
        timeline += tracker.onDownloadBytes(0, 2048L, 4096L)
        timeline += tracker.onDownloadCompleted(0)
        timeline += tracker.onDownloadBytes(1, 4096L, 4096L)
        timeline += tracker.onDownloadCompleted(1)
        timeline += tracker.onUploadBytes(0, 4096L, 8192L)
        timeline += tracker.onUploadCompleted(0)
        timeline += tracker.onDeleteCompleted()
        timeline += tracker.onVerifyRemoteCompleted()
        for (step in 1..SteamCloudSyncProgressTracker.LOCAL_COMMIT_STEPS) {
            timeline += tracker.onCommitStepCompleted(step)
        }

        assertEquals(0, timeline.first())
        assertEquals(100, timeline.last())
        for (index in 1 until timeline.size) {
            assertTrue(
                "progress regressed at $index: ${timeline[index - 1]} -> ${timeline[index]} ($timeline)",
                timeline[index] >= timeline[index - 1],
            )
        }
        assertTrue("timeline should have multiple intermediate steps: $timeline", timeline.distinct().size >= 8)
    }

    @Test
    fun engineReportsRealMonotonicProgressIncludingByteTransferCallbacks() {
        val root = temp.root
        val live = File(root, "live").apply { mkdirs() }
        val frozen = File(root, "frozen")
        val state = File(root, "steam-cloud")
        val payload = "X".repeat(256 * 1024)
        File(live, "saves/IRONCLAD.autosave").apply {
            parentFile!!.mkdirs()
            writeText(payload)
        }
        SteamCloudFileTransaction.copyPath(live, frozen)

        val remoteFiles = linkedMapOf<String, String>()
        val transport = object : SteamCloudSyncTransport {
            override fun manifest(): SteamCloudManifestSnapshot {
                val entries = remoteFiles.map { (path, content) ->
                    val bytes = content.toByteArray()
                    val sha1 = java.security.MessageDigest.getInstance("SHA-1")
                        .digest(bytes).joinToString("") { "%02x".format(it) }
                    SteamCloudManifestEntry(
                        remotePath = requireNotNull(SteamCloudPathMapper.buildRemotePath(path)),
                        localRelativePath = path,
                        rootKind = SteamCloudRootKind.SAVES,
                        rawSize = bytes.size.toLong(),
                        timestamp = 1L,
                        machineName = "test",
                        persistState = "Persisted",
                        sha1 = sha1,
                    )
                }
                return SteamCloudManifestSnapshot(1L, entries.size, 0, entries.size, entries, emptyList(), steamId64 = "1")
            }

            override fun download(entry: SteamCloudManifestEntry, target: File) {
                download(entry, target) { _, _ -> }
            }

            override fun begin(uploads: List<String>, deletes: List<String>): Long = 1L

            override fun upload(candidate: SteamCloudUploadCandidate, source: File, batch: Long) {
                upload(candidate, source, batch) { _, _ -> }
            }

            override fun upload(
                candidate: SteamCloudUploadCandidate,
                source: File,
                batch: Long,
                onProgress: (Long, Long) -> Unit,
            ) {
                val text = source.readText()
                val total = text.length.toLong()
                onProgress(total / 2, total)
                onProgress(total, total)
                remoteFiles[candidate.localRelativePath] = text
            }

            override fun delete(path: String, batch: Long) {
                remoteFiles.remove(requireNotNull(SteamCloudPathMapper.mapRemotePath(path)).localRelativePath)
            }

            override fun complete(batch: Long) = Unit
            override fun abort(batch: Long) = Unit
            override fun close() = Unit
        }

        val reported = mutableListOf<SteamCloudSyncProgress>()
        val engine = SteamCloudSyncEngine(
            storageRoot = root,
            liveRoot = live,
            stateRoot = state,
            transport = transport,
            pendingStore = SteamCloudRemoteCommitStore(state, "1"),
            blacklist = emptySet(),
            progress = { reported += it },
        )
        val result = engine.run(frozen, null, SteamCloudSyncMode.MERGE)
        assertEquals(1, result.uploaded)

        val percents = reported.mapNotNull { it.progressPercent }
        assertTrue("expected multiple real progress updates: $reported", percents.size >= 5)
        assertEquals(0, percents.first())
        assertEquals(100, percents.last())
        assertTrue("expected intermediate byte-level progress during upload: $percents", percents.any { it in 10..70 })
        for (index in 1 until percents.size) {
            assertTrue("progress regressed: $percents", percents[index] >= percents[index - 1])
        }
    }
}
