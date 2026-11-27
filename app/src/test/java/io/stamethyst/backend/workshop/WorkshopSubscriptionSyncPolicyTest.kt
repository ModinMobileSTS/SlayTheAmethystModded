package io.stamethyst.backend.workshop

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WorkshopSubscriptionSyncPolicyTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder(
        File(
            generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
                .first { File(it, "gradlew").isFile },
            "agent-tmp",
        ).apply { check(isDirectory || mkdirs()) },
    )

    @Test
    fun enqueuesOnlyMissingUnblockedUndeletedItemsWithNoTaskOrCompletedTask() {
        val statuses: List<WorkshopDownloadTaskStatus?> =
            listOf(null) + WorkshopDownloadTaskStatus.entries
        for (status in statuses) {
            for (blocked in listOf(false, true)) {
                for (markedDeleted in listOf(false, true)) {
                    for (hasLocalContent in listOf(false, true)) {
                        val expected = !blocked && !markedDeleted && !hasLocalContent &&
                            (status == null || status == WorkshopDownloadTaskStatus.Completed)
                        assertEquals(
                            "status=$status blocked=$blocked deleted=$markedDeleted local=$hasLocalContent",
                            expected,
                            WorkshopSubscriptionSyncPolicy.shouldEnqueue(
                                blocked = blocked,
                                markedDeleted = markedDeleted,
                                taskStatus = status,
                                hasLocalContent = hasLocalContent,
                            ),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun completedTaskDoesNotProveLocalFilesExist() {
        val jar = temporaryFolder.newFile("installed.jar")
        val record = record(localJarPath = jar.absolutePath)
        assertFalse(shouldEnqueueCompleted(record))

        assertTrue(jar.delete())

        assertTrue(shouldEnqueueCompleted(record))
    }

    @Test
    fun nullRecordHasNoLocalContent() {
        assertFalse(WorkshopSubscriptionSyncPolicy.hasLocalContent(null))
    }

    @Test
    fun jarModRejectsBlankMissingAndDirectoryPaths() {
        val directory = temporaryFolder.newFolder("not-a-jar")
        File(directory, "undeclared.jar").writeText("not a declared file")
        val missing = File(temporaryFolder.root, "missing.jar").absolutePath
        for (path in listOf("", "   ", missing, directory.absolutePath)) {
            assertFalse(
                "JarMod must not treat '$path' as a local file",
                WorkshopSubscriptionSyncPolicy.hasLocalContent(
                    record(contentKind = WorkshopInstalledContentKind.JarMod, localJarPath = path),
                ),
            )
        }
        assertFalse(
            WorkshopSubscriptionSyncPolicy.hasLocalContent(
                record(
                    contentKind = WorkshopInstalledContentKind.JarMod,
                    localJarPaths = listOf("", "  ", missing, directory.absolutePath),
                ),
            ),
        )
    }

    @Test
    fun jarModAcceptsExistingLegacyFileWithoutInspectingItsContentsOrExtension() {
        val file = temporaryFolder.newFile("local-content.bin")
        assertTrue(
            "JarMod accepts a declared actual file, even when empty",
            WorkshopSubscriptionSyncPolicy.hasLocalContent(
                record(contentKind = WorkshopInstalledContentKind.JarMod, localJarPath = "  ${file.absolutePath}  "),
            ),
        )
    }

    @Test
    fun jarModAcceptsAnyExistingFileInDeclaredList() {
        val file = temporaryFolder.newFile("second.jar")
        val directory = temporaryFolder.newFolder("directory")
        assertTrue(
            WorkshopSubscriptionSyncPolicy.hasLocalContent(
                record(
                    contentKind = WorkshopInstalledContentKind.JarMod,
                    localJarPath = File(temporaryFolder.root, "missing-legacy.jar").absolutePath,
                    localJarPaths = listOf(
                        " ",
                        File(temporaryFolder.root, "missing-first.jar").absolutePath,
                        directory.absolutePath,
                        "  ${file.absolutePath}  ",
                        file.absolutePath,
                    ),
                ),
            ),
        )
    }

    @Test
    fun nonemptyDeclaredListTakesPrecedenceOverLegacyPathAsInAllLocalJarPaths() {
        val legacyFile = temporaryFolder.newFile("legacy.jar")
        for (paths in listOf(listOf(" "), listOf(File(temporaryFolder.root, "missing.jar").absolutePath))) {
            assertFalse(
                "JarMod must honor the declared list rather than the legacy fallback",
                WorkshopSubscriptionSyncPolicy.hasLocalContent(
                    record(
                        contentKind = WorkshopInstalledContentKind.JarMod,
                        localJarPath = legacyFile.absolutePath,
                        localJarPaths = paths,
                    ),
                ),
            )
        }
    }

    @Test
    fun jarModDoesNotUseContentPathAsFallback() {
        val pack = temporaryFolder.newFolder("pack")
        File(pack, "image.png").writeText("texture")
        assertFalse(
            WorkshopSubscriptionSyncPolicy.hasLocalContent(
                record(contentKind = WorkshopInstalledContentKind.JarMod, contentPath = pack.absolutePath),
            ),
        )
    }

    @Test
    fun contentPackageRejectsBlankMissingEmptyDirectoryAndRegularFilePaths() {
        val empty = temporaryFolder.newFolder("empty-pack")
        val file = temporaryFolder.newFile("not-a-pack.png")
        for (path in listOf("", "   ", File(temporaryFolder.root, "missing-pack").absolutePath, empty.absolutePath, file.absolutePath)) {
            assertFalse(
                "ContentPackage must not accept '$path'",
                WorkshopSubscriptionSyncPolicy.hasLocalContent(
                    record(contentKind = WorkshopInstalledContentKind.ContentPackage, contentPath = path),
                ),
            )
        }
    }

    @Test
    fun contentPackageRequiresAnActualFileNotJustNestedDirectories() {
        val pack = temporaryFolder.newFolder("nested-pack", "images", "empty").parentFile.parentFile
        val record = record(contentKind = WorkshopInstalledContentKind.ContentPackage, contentPath = pack.absolutePath)
        assertFalse(WorkshopSubscriptionSyncPolicy.hasLocalContent(record))

        File(pack, "images/empty/texture.bin").writeBytes(byteArrayOf())

        assertTrue(WorkshopSubscriptionSyncPolicy.hasLocalContent(record))
    }

    @Test
    fun contentPackageAcceptsDirectFileAndRechecksWhenItDisappears() {
        val pack = temporaryFolder.newFolder("direct-pack")
        val file = File(pack, "texture.png").apply { writeText("texture") }
        val record = record(contentKind = WorkshopInstalledContentKind.ContentPackage, contentPath = pack.absolutePath)
        assertTrue(WorkshopSubscriptionSyncPolicy.hasLocalContent(record))

        assertTrue(file.delete())

        assertFalse(WorkshopSubscriptionSyncPolicy.hasLocalContent(record))
    }

    @Test
    fun contentPackageDoesNotUseDeclaredJarFilesAsFallback() {
        val jar = temporaryFolder.newFile("unrelated.jar")
        for (packPath in listOf("", File(temporaryFolder.root, "missing-pack").absolutePath)) {
            assertFalse(
                WorkshopSubscriptionSyncPolicy.hasLocalContent(
                    record(
                        contentKind = WorkshopInstalledContentKind.ContentPackage,
                        localJarPath = jar.absolutePath,
                        localJarPaths = listOf(jar.absolutePath),
                        contentPath = packPath,
                    ),
                ),
            )
        }
    }

    private fun shouldEnqueueCompleted(record: WorkshopInstalledModRecord): Boolean =
        WorkshopSubscriptionSyncPolicy.shouldEnqueue(
            blocked = false,
            markedDeleted = false,
            taskStatus = WorkshopDownloadTaskStatus.Completed,
            hasLocalContent = WorkshopSubscriptionSyncPolicy.hasLocalContent(record),
        )

    private fun record(
        contentKind: WorkshopInstalledContentKind = WorkshopInstalledContentKind.JarMod,
        localJarPath: String = "",
        localJarPaths: List<String> = emptyList(),
        contentPath: String = "",
    ) = WorkshopInstalledModRecord(
        appId = 646570u,
        publishedFileId = 1uL,
        title = "Subscription policy fixture",
        description = "",
        previewUrl = "",
        versionText = "1",
        updatedAtMillis = 1L,
        installedAtMillis = 1L,
        localJarPath = localJarPath,
        localJarPaths = localJarPaths,
        contentKind = contentKind,
        contentPath = contentPath,
    )
}
