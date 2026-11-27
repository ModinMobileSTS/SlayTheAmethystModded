package io.stamethyst.backend.workshop

import org.junit.Assert.assertEquals
import org.junit.Test

class WorkshopMetadataCodecTest {
    @Test
    fun roundTripsInstalledWorkshopRecord() {
        val record = WorkshopInstalledModRecord(
            appId = 646570u,
            publishedFileId = 1605060445u,
            title = "BaseMod",
            description = "Required mod",
            previewUrl = "https://cdn.example/preview.jpg",
            versionText = "1710000000000",
            updatedAtMillis = 1_710_000_000_000L,
            installedAtMillis = 1_710_000_100_000L,
            localJarPath = "mods/BaseMod.jar",
            dependencies = listOf(
                WorkshopItemSummary(
                    appId = 646570u,
                    publishedFileId = 1609158507u,
                    title = "StSLib",
                    previewUrl = "https://cdn.example/stslib.jpg",
                    description = "Library",
                    authorName = "Author",
                    fileSizeBytes = 42L,
                    updatedAtMillis = 1_710_000_200_000L,
                )
            ),
        )

        val decoded = WorkshopMetadataCodec.fromJson(WorkshopMetadataCodec.toJson(record))

        assertEquals(record, decoded)
    }

    @Test
    fun roundTripsContentPackageWorkshopRecord() {
        val record = WorkshopInstalledModRecord(
            appId = 646570u,
            publishedFileId = 3506704233u,
            title = "Workshop content pack",
            description = "Non-JAR workshop content",
            previewUrl = "",
            versionText = "1710000000000",
            updatedAtMillis = 1_710_000_000_000L,
            installedAtMillis = 1_710_000_100_000L,
            localJarPath = "/data/user/0/io.stamethyst/files/sts/steamapps/workshop/content/646570/3506704233",
            contentKind = WorkshopInstalledContentKind.ContentPackage,
            contentPath = "/data/user/0/io.stamethyst/files/sts/steamapps/workshop/content/646570/3506704233",
            cardState = WorkshopModCardState.ContentPackageInstalled,
            statusText = "Workshop content installed",
        )

        val decoded = WorkshopMetadataCodec.fromJson(WorkshopMetadataCodec.toJson(record))

        assertEquals(record, decoded)
    }

    @Test
    fun decodesLegacyTexturePackAndNonStandardRecordsIntoContentPackage() {
        val legacyTexturePackJson = org.json.JSONObject()
            .put("appId", 646570L)
            .put("publishedFileId", "3506704233")
            .put("title", "Legacy Texture Pack")
            .put("localJarPath", "/sts/texPacks/3506704233")
            .put("contentKind", "TexturePack")
            .put("texturePackPath", "/sts/texPacks/3506704233")
            .put("cardState", "TexturePackInstalled")
        val decodedTexturePack = WorkshopMetadataCodec.fromJson(legacyTexturePackJson)
        assertEquals(WorkshopInstalledContentKind.ContentPackage, decodedTexturePack.contentKind)
        assertEquals("/sts/texPacks/3506704233", decodedTexturePack.contentPath)
        assertEquals(WorkshopModCardState.ContentPackageInstalled, decodedTexturePack.cardState)

        val legacyNonStandardJson = org.json.JSONObject()
            .put("appId", 646570L)
            .put("publishedFileId", "123456")
            .put("title", "Legacy NonStandard")
            .put("localJarPath", "/workshop/646570/123456")
            .put("contentKind", "NonStandard")
            .put("cardState", "NonStandardDownloaded")
        val decodedNonStandard = WorkshopMetadataCodec.fromJson(legacyNonStandardJson)
        assertEquals(WorkshopInstalledContentKind.ContentPackage, decodedNonStandard.contentKind)
        assertEquals("/workshop/646570/123456", decodedNonStandard.contentPath)
        assertEquals(WorkshopModCardState.ContentPackageInstalled, decodedNonStandard.cardState)
    }

    @Test
    fun roundTripsMultipleInstalledJarPaths() {
        val record = WorkshopInstalledModRecord(
            appId = 646570u,
            publishedFileId = 223344u,
            title = "Multi jar workshop",
            description = "",
            previewUrl = "",
            versionText = "1710000000000",
            updatedAtMillis = 1_710_000_000_000L,
            installedAtMillis = 1_710_000_100_000L,
            localJarPath = "/mods/First.jar",
            localJarPaths = listOf("/mods/First.jar", "/mods/Second.jar"),
            cardState = WorkshopModCardState.ImportedPatched,
            statusText = "Installed two mods",
        )

        val decoded = WorkshopMetadataCodec.fromJson(WorkshopMetadataCodec.toJson(record))

        assertEquals(record, decoded)
        assertEquals(record.localJarPaths, decoded.allLocalJarPaths())
    }
}
