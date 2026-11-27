package io.stamethyst.backend.workshop

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkshopMetadataStoreTest {
    @Test
    fun upsertReplacesRecordForSamePublishedFileId() {
        val roots = TestRoots.create("workshop-metadata-store")
        val store = WorkshopMetadataStore(roots.context)
        val first = record(title = "Old", updatedAtMillis = 100L)
        val second = record(title = "New", updatedAtMillis = 200L)

        store.upsert(first)
        store.upsert(second)

        val records = store.list()
        assertEquals(1, records.size)
        assertEquals("New", records.single().title)
        assertEquals(200L, records.single().updatedAtMillis)
    }

    @Test
    fun saveSortsByRemoteUpdatedTimeDescending() {
        val roots = TestRoots.create("workshop-metadata-store-sort")
        val store = WorkshopMetadataStore(roots.context)

        store.save(
            listOf(
                record(title = "Older", publishedFileId = 1u, updatedAtMillis = 100L),
                record(title = "Newer", publishedFileId = 2u, updatedAtMillis = 300L),
            )
        )

        assertEquals(listOf("Newer", "Older"), store.list().map { it.title })
    }

    @Test
    fun removeByLocalJarPathsRemovesOnlyMatchingWorkshopRecords() {
        val roots = TestRoots.create("workshop-metadata-store-remove-paths")
        val store = WorkshopMetadataStore(roots.context)
        val replacedPath = File(roots.rootDir, "optional/Old Workshop.jar").absolutePath
        store.save(
            listOf(
                record(title = "Old Workshop", publishedFileId = 1u, updatedAtMillis = 100L).copy(
                    localJarPath = replacedPath.replace('\\', '/')
                ),
                record(title = "Other Workshop", publishedFileId = 2u, updatedAtMillis = 200L).copy(
                    localJarPath = File(roots.rootDir, "optional/Other.jar").absolutePath
                ),
            )
        )

        val removedCount = store.removeByLocalJarPaths(listOf(replacedPath))

        assertEquals(1, removedCount)
        assertEquals(listOf("Other Workshop"), store.list().map { it.title })
    }

    @Test
    fun removeByLocalJarPathsMatchesAnyInstalledJarPath() {
        val roots = TestRoots.create("workshop-metadata-store-remove-multi-paths")
        val store = WorkshopMetadataStore(roots.context)
        val firstPath = File(roots.rootDir, "optional/First.jar").absolutePath
        val secondPath = File(roots.rootDir, "optional/Second.jar").absolutePath
        store.save(
            listOf(
                record(title = "Multi Jar Workshop", publishedFileId = 1u, updatedAtMillis = 100L).copy(
                    localJarPath = firstPath,
                    localJarPaths = listOf(firstPath, secondPath),
                ),
                record(title = "Other Workshop", publishedFileId = 2u, updatedAtMillis = 200L).copy(
                    localJarPath = File(roots.rootDir, "optional/Other.jar").absolutePath
                ),
            )
        )

        val removedCount = store.removeByLocalJarPaths(listOf(secondPath))

        assertEquals(1, removedCount)
        assertEquals(listOf("Other Workshop"), store.list().map { it.title })
    }

    @Test
    fun rebindLocalJarPathsPreservesWorkshopAssociationForReplacementJar() {
        val roots = TestRoots.create("workshop-metadata-store-rebind")
        val store = WorkshopMetadataStore(roots.context)
        val oldPath = File(roots.rootDir, "optional/Old.jar").absolutePath
        val newPath = File(roots.rootDir, "optional/New.jar").absolutePath
        store.upsert(
            record(title = "Workshop Mod", publishedFileId = 3u, updatedAtMillis = 100L).copy(
                localJarPath = oldPath,
                localJarPaths = listOf(oldPath),
            )
        )

        assertEquals(1, store.rebindLocalJarPaths(listOf(oldPath), newPath))

        val rebound = store.findByPublishedFileId(646570u, 3uL)
        assertEquals(newPath, rebound?.localJarPath)
        assertEquals(listOf(newPath), rebound?.localJarPaths)
    }

    @Test
    fun recoverFinishedTransferRestoresDownloadedJarAsUnpatched() {
        val roots = TestRoots.create("workshop-metadata-store-recover-complete")
        val metadataStore = WorkshopMetadataStore(roots.context)
        val taskStore = WorkshopDownloadTaskStore(roots.context)
        val details = details(publishedFileId = 123uL, title = "Recovered Mod")
        val outputDir = File(roots.context.filesDir, "workshop/646570/123").apply { mkdirs() }
        File(outputDir, "Recovered Mod.jar").writeText("jar-bytes")
        val task = task(details).copy(
            status = WorkshopDownloadTaskStatus.Downloading,
            progressPercent = 100,
            downloadedBytes = 9L,
            totalBytes = 9L,
            completedFiles = 1,
            totalFiles = 1,
        )
        taskStore.upsert(task)

        val recovered = WorkshopInterruptedDownloadRecovery.recoverFinishedTransferIfPossible(
            context = roots.context,
            metadataStore = metadataStore,
            taskStore = taskStore,
            task = task,
        )

        assertTrue(recovered)
        val record = metadataStore.findByPublishedFileId(646570u, 123uL)
        assertEquals(WorkshopModCardState.ImportedUnpatched, record?.cardState)
        assertEquals("Recovered Mod.jar", record?.localJarPath)
        assertEquals(WorkshopDownloadTaskStatus.Completed, taskStore.find(123uL)?.status)
    }

    @Test
    fun recoverFinishedTransferPreservesCompletedAutoImportFailureRecord() {
        val roots = TestRoots.create("workshop-metadata-store-recover-auto-import-failed")
        val metadataStore = WorkshopMetadataStore(roots.context)
        val taskStore = WorkshopDownloadTaskStore(roots.context)
        val details = details(publishedFileId = 127uL, title = "Downfall")
        val outputDir = File(roots.context.filesDir, "workshop/646570/127").apply { mkdirs() }
        File(outputDir, "Downfall.jar").writeText("downloaded-jar")
        val autoImportFailedMessage = "下载完成，自动导入失败：自动导入未产生已安装模组"
        metadataStore.upsert(
            record(title = "Downfall", publishedFileId = 127uL, updatedAtMillis = 200L).copy(
                localJarPath = "Downfall.jar",
                cardState = WorkshopModCardState.ImportedUnpatched,
                statusText = "自动导入失败，请手动导入",
            )
        )
        val task = task(details).copy(
            status = WorkshopDownloadTaskStatus.Completed,
            message = autoImportFailedMessage,
            progressPercent = 100,
            completedFiles = 1,
            totalFiles = 1,
        )
        taskStore.upsert(task)

        val recovered = WorkshopInterruptedDownloadRecovery.recoverFinishedTransferIfPossible(
            context = roots.context,
            metadataStore = metadataStore,
            taskStore = taskStore,
            task = task,
        )

        assertFalse(recovered)
        val record = metadataStore.findByPublishedFileId(646570u, 127uL)
        assertEquals(WorkshopModCardState.ImportedUnpatched, record?.cardState)
        assertEquals("自动导入失败，请手动导入", record?.statusText)
        assertEquals(autoImportFailedMessage, taskStore.find(127uL)?.message)
    }

    @Test
    fun recoverFinishedTransferIgnoresPartialDownloadEvenWhenJarExists() {
        val roots = TestRoots.create("workshop-metadata-store-recover-partial")
        val metadataStore = WorkshopMetadataStore(roots.context)
        val taskStore = WorkshopDownloadTaskStore(roots.context)
        val details = details(publishedFileId = 124uL, title = "Partial Mod")
        val outputDir = File(roots.context.filesDir, "workshop/646570/124").apply { mkdirs() }
        File(outputDir, "Partial Mod.jar").writeText("partial")
        val task = task(details).copy(
            status = WorkshopDownloadTaskStatus.Downloading,
            progressPercent = 50,
            downloadedBytes = 4L,
            totalBytes = 8L,
        )
        taskStore.upsert(task)

        val recovered = WorkshopInterruptedDownloadRecovery.recoverFinishedTransferIfPossible(
            context = roots.context,
            metadataStore = metadataStore,
            taskStore = taskStore,
            task = task,
        )

        assertFalse(recovered)
        assertEquals(null, metadataStore.findByPublishedFileId(646570u, 124uL))
        assertEquals(WorkshopDownloadTaskStatus.Downloading, taskStore.find(124uL)?.status)
    }

    @Test
    fun recoverFinishedTransferKeepsExistingInstalledJarDuringInterruptedUpdate() {
        val roots = TestRoots.create("workshop-metadata-store-recover-update")
        val metadataStore = WorkshopMetadataStore(roots.context)
        val taskStore = WorkshopDownloadTaskStore(roots.context)
        val details = details(publishedFileId = 125uL, title = "Updated Mod")
        val installedJar = File(roots.rootDir, "optional/Updated Mod.jar").apply {
            parentFile?.mkdirs()
            writeText("old-installed-jar")
        }
        metadataStore.upsert(
            record(title = "Updated Mod", publishedFileId = 125uL, updatedAtMillis = 100L).copy(
                localJarPath = installedJar.absolutePath,
                cardState = WorkshopModCardState.Downloading,
                statusText = "正在更新",
            )
        )
        val outputDir = File(roots.context.filesDir, "workshop/646570/125").apply { mkdirs() }
        File(outputDir, "Updated Mod.jar").writeText("new-downloaded-jar")
        val task = task(details).copy(
            status = WorkshopDownloadTaskStatus.Completed,
            progressPercent = 100,
            completedFiles = 1,
            totalFiles = 1,
        )
        taskStore.upsert(task)

        val recovered = WorkshopInterruptedDownloadRecovery.recoverFinishedTransferIfPossible(
            context = roots.context,
            metadataStore = metadataStore,
            taskStore = taskStore,
            task = task,
        )

        assertTrue(recovered)
        val record = metadataStore.findByPublishedFileId(646570u, 125uL)
        assertEquals(WorkshopModCardState.UpdateAvailable, record?.cardState)
        assertEquals(installedJar.absolutePath, record?.localJarPath)
        assertEquals(WorkshopDownloadTaskStatus.Completed, taskStore.find(125uL)?.status)
        assertEquals("UpdatePendingInstall", WorkshopModStateResolver.resolve(record).kind.name)
        assertTrue(File(outputDir, "Updated Mod.jar").isFile)
    }

    @Test
    fun recoverFinishedTransferDoesNotRestoreQueuedUpdateBeforeItStarts() {
        val roots = TestRoots.create("workshop-metadata-store-recover-queued-update")
        val metadataStore = WorkshopMetadataStore(roots.context)
        val taskStore = WorkshopDownloadTaskStore(roots.context)
        val details = details(publishedFileId = 126uL, title = "Queued Update")
        val installedJar = File(roots.rootDir, "optional/Queued Update.jar").apply {
            parentFile?.mkdirs()
            writeText("old-installed-jar")
        }
        metadataStore.upsert(
            record(title = "Queued Update", publishedFileId = 126uL, updatedAtMillis = 100L).copy(
                localJarPath = installedJar.absolutePath,
                cardState = WorkshopModCardState.Downloading,
                statusText = "等待更新",
            )
        )
        val task = task(details).copy(
            status = WorkshopDownloadTaskStatus.Queued,
            message = "等待更新",
        )
        taskStore.upsert(task)

        val recovered = WorkshopInterruptedDownloadRecovery.recoverFinishedTransferIfPossible(
            context = roots.context,
            metadataStore = metadataStore,
            taskStore = taskStore,
            task = task,
        )

        assertFalse(recovered)
        val record = metadataStore.findByPublishedFileId(646570u, 126uL)
        assertEquals(WorkshopModCardState.Downloading, record?.cardState)
        assertEquals("等待更新", record?.statusText)
        assertEquals(WorkshopDownloadTaskStatus.Queued, taskStore.find(126uL)?.status)
    }

    @Test
    fun transientReadErrorDoesNotPoisonCacheOrOverwriteIndex() {
        val roots = TestRoots.create("workshop-metadata-store-transient-read-error")
        val store = WorkshopMetadataStore(roots.context)
        val first = record(title = "First Mod", publishedFileId = 101uL, updatedAtMillis = 100L)
        val second = record(title = "Second Mod", publishedFileId = 102uL, updatedAtMillis = 200L)
        store.save(listOf(first, second))
        val indexFile = File(roots.context.filesDir, "workshop/index.json")
        val originalJson = indexFile.readText(StandardCharsets.UTF_8)
        WorkshopMetadataStore.clearInMemoryCacheForTests()

        val previousReader = WorkshopJsonFileStore.textReader
        try {
            WorkshopJsonFileStore.textReader = { target ->
                if (target.absolutePath == indexFile.absolutePath ||
                    target.absolutePath == "${indexFile.absolutePath}.bak"
                ) {
                    throw IOException("simulated transient storage glitch")
                }
                previousReader(target)
            }

            // Read-only load returns empty fallback without quarantining or caching emptyList.
            assertEquals(emptyList<WorkshopInstalledModRecord>(), store.list())
            assertTrue(indexFile.isFile)
            assertTrue(
                indexFile.parentFile!!.listFiles().orEmpty().none { it.name.contains(".corrupt.") }
            )

            // Mutating operations must refuse to overwrite index.json after a read error.
            assertThrows(IOException::class.java) {
                store.upsert(record(title = "Third Mod", publishedFileId = 103uL, updatedAtMillis = 300L))
            }
            assertThrows(IOException::class.java) {
                store.updateState(646570u, 101uL, WorkshopModCardState.Downloading, "updating")
            }
            assertThrows(IOException::class.java) {
                store.applyUpdateCheckResults(
                    listOf(WorkshopUpdateCheckResult(646570u, 101uL, true, 500L, 100L, "500"))
                )
            }
            assertEquals(originalJson, indexFile.readText(StandardCharsets.UTF_8))
        } finally {
            WorkshopJsonFileStore.textReader = previousReader
        }

        // Once the transient I/O glitch clears, the next read must NOT hit a poisoned empty cache.
        val recovered = store.list()
        assertEquals(listOf(102uL, 101uL), recovered.map { it.publishedFileId })
    }

    @Test
    fun transientPrimaryReadErrorFallsBackToBackupForReadsButStillBlocksWrites() {
        val roots = TestRoots.create("workshop-metadata-store-transient-primary-backup")
        val store = WorkshopMetadataStore(roots.context)
        val first = record(title = "First Mod", publishedFileId = 201uL, updatedAtMillis = 100L)
        val second = record(title = "Second Mod", publishedFileId = 202uL, updatedAtMillis = 200L)
        store.upsert(first)
        store.upsert(second) // creates index.json.bak with [first]
        val indexFile = File(roots.context.filesDir, "workshop/index.json")
        WorkshopMetadataStore.clearInMemoryCacheForTests()

        val previousReader = WorkshopJsonFileStore.textReader
        try {
            WorkshopJsonFileStore.textReader = { target ->
                if (target.absolutePath == indexFile.absolutePath) {
                    throw IOException("simulated transient primary read error")
                }
                previousReader(target)
            }

            assertEquals(listOf(201uL), store.list().map { it.publishedFileId })
            assertThrows(IOException::class.java) {
                store.upsert(record(title = "Third Mod", publishedFileId = 203uL, updatedAtMillis = 300L))
            }
        } finally {
            WorkshopJsonFileStore.textReader = previousReader
        }

        // Both original records are intact once primary is readable again.
        assertEquals(listOf(202uL, 201uL), store.list().map { it.publishedFileId })
    }

    @Test
    fun zeroFilledOrMissingPrimaryIndexRecoversFromBackup() {
        val roots = TestRoots.create("workshop-metadata-store-backup-recovery")
        val store = WorkshopMetadataStore(roots.context)
        store.upsert(record(title = "First", publishedFileId = 301uL, updatedAtMillis = 100L))
        store.upsert(record(title = "Second", publishedFileId = 302uL, updatedAtMillis = 200L))
        store.updateState(646570u, 302uL, WorkshopModCardState.ImportedPatched, "installed")
        val indexFile = File(roots.context.filesDir, "workshop/index.json")
        val backupFile = File(roots.context.filesDir, "workshop/index.json.bak")
        assertTrue(indexFile.isFile)
        assertTrue(backupFile.isFile)

        // Simulate crash leaving zero-filled primary file (like unclean reboot delayed allocation).
        indexFile.writeBytes(ByteArray(256))
        WorkshopMetadataStore.clearInMemoryCacheForTests()
        val recoveredFromZero = store.list()
        assertEquals(listOf(302uL, 301uL), recoveredFromZero.map { it.publishedFileId })
        assertTrue(indexFile.isFile && indexFile.length() > 0L)

        // Simulate primary file disappearing while backup remains.
        assertTrue(indexFile.delete())
        WorkshopMetadataStore.clearInMemoryCacheForTests()
        val recoveredFromMissing = store.list()
        assertEquals(listOf(302uL, 301uL), recoveredFromMissing.map { it.publishedFileId })
        assertTrue(indexFile.isFile && indexFile.length() > 0L)
    }

    @Test
    fun zeroBytePrimaryNeverOverwritesHealthyBackupDuringAtomicWrite() {
        val roots = TestRoots.create("workshop-json-zero-byte-backup-guard")
        val target = File(roots.rootDir, "index.json")
        val backup = File(roots.rootDir, "index.json.bak")
        backup.writeText("""{"items":[{"id":1}]}""", StandardCharsets.UTF_8)
        target.writeBytes(ByteArray(0))

        WorkshopJsonFileStore.writeAtomically(target, """{"items":[{"id":2}]}""")

        assertEquals("""{"items":[{"id":1}]}""", backup.readText(StandardCharsets.UTF_8))
        assertEquals("""{"items":[{"id":2}]}""", target.readText(StandardCharsets.UTF_8))
    }

    @Test
    fun transientlyUnavailableExternalStorageDoesNotForkToInternalIndex() {
        val rootDir = Files.createTempDirectory("workshop-metadata-external-unavailable").toFile()
        val internalFiles = File(rootDir, "internal").apply { mkdirs() }
        val externalFiles = File(rootDir, "external").apply { mkdirs() }
        val hiddenExternal = File(rootDir, "external-unmounted")
        var externalMounted = true
        val context = object : ContextWrapper(Application()) {
            override fun getFilesDir(): File = internalFiles
            override fun getExternalFilesDir(type: String?): File? = if (externalMounted) externalFiles else null
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "io.stamethyst.test"
        }

        val store = WorkshopMetadataStore(context)
        store.upsert(record(title = "External Mod", publishedFileId = 401uL, updatedAtMillis = 100L))
        val externalIndex = File(externalFiles, "workshop/index.json")
        val internalIndex = File(internalFiles, "workshop/index.json")
        assertTrue(externalIndex.isFile)
        assertFalse(internalIndex.exists())

        // Simulate external storage transiently disappearing on early boot (both existing and
        // newly constructed store instances must refuse to fork to internal filesDir).
        externalMounted = false
        assertTrue(externalFiles.renameTo(hiddenExternal))
        WorkshopMetadataStore.clearInMemoryCacheForTests()
        val freshStoreWhileUnmounted = WorkshopMetadataStore(context)
        try {
            assertEquals(emptyList<WorkshopInstalledModRecord>(), store.list())
            assertEquals(emptyList<WorkshopInstalledModRecord>(), freshStoreWhileUnmounted.list())
            assertThrows(IOException::class.java) {
                store.upsert(record(title = "New Mod", publishedFileId = 402uL, updatedAtMillis = 200L))
            }
            assertThrows(IOException::class.java) {
                freshStoreWhileUnmounted.upsert(record(title = "New Mod", publishedFileId = 402uL, updatedAtMillis = 200L))
            }
            assertFalse(internalIndex.exists())
        } finally {
            assertTrue(hiddenExternal.renameTo(externalFiles))
            externalMounted = true
        }

        // Once external storage returns, all records are still intact and writable on both instances.
        assertEquals(listOf(401uL), store.list().map { it.publishedFileId })
        assertEquals(listOf(401uL), freshStoreWhileUnmounted.list().map { it.publishedFileId })
        freshStoreWhileUnmounted.upsert(record(title = "New Mod", publishedFileId = 402uL, updatedAtMillis = 200L))
        assertEquals(listOf(402uL, 401uL), store.list().map { it.publishedFileId })
        assertFalse(internalIndex.exists())
    }

    @Test
    fun markQueuedDownloadPreservesExistingInstalledPathsAndMetadata() {
        val roots = TestRoots.create("workshop-metadata-queued-preserves-installed")
        val store = WorkshopMetadataStore(roots.context)
        val installedJar = File(roots.rootDir, "mods_library/Mod.jar").apply {
            parentFile?.mkdirs()
            writeText("jar")
        }
        val existing = record(title = "Installed Mod", publishedFileId = 501uL, updatedAtMillis = 100L).copy(
            localJarPath = installedJar.absolutePath,
            localJarPaths = listOf(installedJar.absolutePath),
            localPreviewImagePath = "/previews/501.jpg",
            cardState = WorkshopModCardState.ImportedPatched,
        )
        store.upsert(existing)

        // Simulate stale/unloaded UI state passing a blank-path fallback record when queuing an update.
        val fallback = record(title = "Installed Mod", publishedFileId = 501uL, updatedAtMillis = 200L).copy(
            localJarPath = "",
            localJarPaths = emptyList(),
            localPreviewImagePath = "",
            cardState = WorkshopModCardState.Downloading,
            statusText = "等待下载",
        )
        val persisted = store.markQueuedDownload(fallback)

        assertEquals(WorkshopModCardState.Downloading, persisted.cardState)
        assertEquals(installedJar.absolutePath, persisted.localJarPath)
        assertEquals(listOf(installedJar.absolutePath), persisted.localJarPaths)
        assertEquals("/previews/501.jpg", persisted.localPreviewImagePath)
        assertEquals(100L, persisted.updatedAtMillis)
    }

    @Test
    fun restoreInstalledOrRemovePreservesInstalledModAndDeletesUninstalledDownload() {
        val roots = TestRoots.create("workshop-metadata-cancel-restore-or-remove")
        val store = WorkshopMetadataStore(roots.context)
        val installedJar = File(roots.rootDir, "mods_library/Installed.jar").apply {
            parentFile?.mkdirs()
            writeText("jar")
        }
        store.save(
            listOf(
                record(title = "Installed", publishedFileId = 601uL, updatedAtMillis = 100L).copy(
                    localJarPath = installedJar.absolutePath,
                    localJarPaths = listOf(installedJar.absolutePath),
                    cardState = WorkshopModCardState.Downloading,
                    statusText = "等待更新",
                ),
                record(title = "Brand New", publishedFileId = 602uL, updatedAtMillis = 200L).copy(
                    localJarPath = "",
                    localJarPaths = emptyList(),
                    cardState = WorkshopModCardState.Downloading,
                    statusText = "等待下载",
                ),
            )
        )

        val restoredInstalled = store.restoreInstalledOrRemove(646570u, 601uL)
        assertNotNull(restoredInstalled)
        assertEquals(WorkshopModCardState.ImportedPatched, restoredInstalled?.cardState)
        assertEquals(installedJar.absolutePath, restoredInstalled?.localJarPath)
        assertNotNull(store.findByPublishedFileId(646570u, 601uL))

        val restoredNew = store.restoreInstalledOrRemove(646570u, 602uL)
        assertNull(restoredNew)
        assertNull(store.findByPublishedFileId(646570u, 602uL))
    }

    @Test
    fun noopUpdateCheckAndStateUpdatesDoNotRewriteIndexFile() {
        val roots = TestRoots.create("workshop-metadata-noop-skip-write")
        val store = WorkshopMetadataStore(roots.context)
        val installedJar = File(roots.rootDir, "mods_library/Clean.jar").apply {
            parentFile?.mkdirs()
            writeText("jar")
        }
        store.upsert(
            record(title = "Clean", publishedFileId = 701uL, updatedAtMillis = 100L).copy(
                localJarPath = installedJar.absolutePath,
                localJarPaths = listOf(installedJar.absolutePath),
                cardState = WorkshopModCardState.ImportedPatched,
                statusText = "已安装",
            )
        )
        val indexFile = File(roots.context.filesDir, "workshop/index.json")
        val backupFile = File(roots.context.filesDir, "workshop/index.json.bak")
        backupFile.delete()
        val pinnedTime = 1_700_000_000_000L
        assertTrue(indexFile.setLastModified(pinnedTime))

        store.updateState(646570u, 701uL, WorkshopModCardState.ImportedPatched, "已安装")
        store.applyUpdateCheckResults(
            listOf(WorkshopUpdateCheckResult(646570u, 701uL, false, 100L, 100L, "100"))
        )

        assertEquals(pinnedTime, indexFile.lastModified())
        assertFalse(backupFile.exists())
    }

    @Test
    fun withFileLockSucceedsWhenCallerThreadIsInterrupted() {
        val roots = TestRoots.create("workshop-metadata-interrupted-lock")
        val store = WorkshopMetadataStore(roots.context)
        Thread.currentThread().interrupt()
        try {
            store.upsert(record(title = "Interrupted Cleanup", publishedFileId = 801uL, updatedAtMillis = 100L))
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }
        assertEquals(listOf(801uL), store.list().map { it.publishedFileId })
    }

    @Test
    fun resolveRestoredWorkshopRecordPreservesReboundPathsAndCompletedInstall() {
        val roots = TestRoots.create("workshop-restore-rebound-paths")
        val oldDeletedJar = File(roots.rootDir, "mods_library/Mod.jar")
        val reboundJar = File(roots.rootDir, "mods_library/Mod (2).jar").apply {
            parentFile?.mkdirs()
            writeText("new-jar")
        }
        val staleExisting = record(title = "Mod", publishedFileId = 901uL, updatedAtMillis = 100L).copy(
            localJarPath = oldDeletedJar.absolutePath,
            localJarPaths = listOf(oldDeletedJar.absolutePath),
            cardState = WorkshopModCardState.ImportedPatched,
        )
        val currentAfterRebind = staleExisting.copy(
            localJarPath = reboundJar.absolutePath,
            localJarPaths = listOf(reboundJar.absolutePath),
            cardState = WorkshopModCardState.Downloading,
        )

        val restored = resolveRestoredWorkshopRecord(
            existingRecord = staleExisting,
            currentRecord = currentAfterRebind,
            targetUpdatedAtMillis = 200L,
            fallbackStatusText = "下载失败",
            preservePendingInstall = true,
        )
        assertNotNull(restored)
        assertEquals(reboundJar.absolutePath, restored?.localJarPath)
        assertEquals(listOf(reboundJar.absolutePath), restored?.localJarPaths)

        val completedInstall = currentAfterRebind.copy(
            cardState = WorkshopModCardState.ImportedPatched,
            updatedAtMillis = 200L,
            pendingInstall = null,
        )
        assertNull(
            resolveRestoredWorkshopRecord(
                existingRecord = staleExisting,
                currentRecord = completedInstall,
                targetUpdatedAtMillis = 200L,
                fallbackStatusText = "下载失败",
                preservePendingInstall = true,
            )
        )
    }

    @Test
    fun downloadTaskStoreTransientReadErrorDoesNotPoisonCacheOrWipeTasks() {
        val roots = TestRoots.create("workshop-task-store-transient-read-error")
        val taskStore = WorkshopDownloadTaskStore(roots.context)
        val initialTask = task(details(publishedFileId = 951uL, title = "Queued Task"))
        taskStore.upsert(initialTask)
        val taskFile = File(roots.context.filesDir, "workshop/download_tasks.json")
        val originalJson = taskFile.readText(StandardCharsets.UTF_8)

        // Force cache miss by replacing file mtime without changing contents.
        val previousReader = WorkshopJsonFileStore.textReader
        assertTrue(taskFile.setLastModified(taskFile.lastModified() + 5_000L))
        try {
            WorkshopJsonFileStore.textReader = { target ->
                if (target.absolutePath == taskFile.absolutePath ||
                    target.absolutePath == "${taskFile.absolutePath}.bak"
                ) {
                    throw IOException("simulated task store read error")
                }
                previousReader(target)
            }

            // Read returns last-known-good without poisoning cache or quarantining file.
            assertEquals(listOf(951uL), taskStore.list().map { it.publishedFileId })
            assertThrows(IOException::class.java) {
                taskStore.upsert(task(details(publishedFileId = 952uL, title = "Second Task")))
            }
            assertEquals(originalJson, taskFile.readText(StandardCharsets.UTF_8))
        } finally {
            WorkshopJsonFileStore.textReader = previousReader
        }

        assertEquals(listOf(951uL), taskStore.list().map { it.publishedFileId })
    }

    private fun record(
        title: String,
        publishedFileId: ULong = 1605060445u,
        updatedAtMillis: Long,
    ): WorkshopInstalledModRecord = WorkshopInstalledModRecord(
        appId = 646570u,
        publishedFileId = publishedFileId,
        title = title,
        description = "description",
        previewUrl = "https://cdn.example/$publishedFileId.jpg",
        versionText = updatedAtMillis.toString(),
        updatedAtMillis = updatedAtMillis,
        installedAtMillis = updatedAtMillis + 10L,
        localJarPath = "mods/$title.jar",
    )

    private fun details(publishedFileId: ULong, title: String): WorkshopItemDetails = WorkshopItemDetails(
        summary = WorkshopItemSummary(
            appId = 646570u,
            publishedFileId = publishedFileId,
            title = title,
            previewUrl = "https://cdn.example/$publishedFileId.jpg",
            description = "description",
            fileSizeBytes = 9L,
            updatedAtMillis = 200L,
        )
    )

    private fun task(details: WorkshopItemDetails): WorkshopDownloadTaskRecord = WorkshopDownloadTaskRecord(
        publishedFileId = details.summary.publishedFileId,
        title = details.summary.title,
        status = WorkshopDownloadTaskStatus.Downloading,
        message = "正在下载",
        details = details,
    )

    private class TestRoots private constructor(
        val rootDir: File,
        val context: Context,
    ) {
        companion object {
            fun create(prefix: String): TestRoots {
                val rootDir = Files.createTempDirectory(prefix).toFile()
                val filesDir = File(rootDir, "internal-files").apply { mkdirs() }
                return TestRoots(
                    rootDir = rootDir,
                    context = object : ContextWrapper(Application()) {
                        override fun getFilesDir(): File = filesDir

                        override fun getApplicationContext(): Context = this

                        override fun getPackageName(): String = "io.stamethyst.test"
                    }
                )
            }
        }
    }
}
