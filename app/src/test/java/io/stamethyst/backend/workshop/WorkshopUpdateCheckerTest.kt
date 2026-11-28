package io.stamethyst.backend.workshop

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WorkshopUpdateCheckerTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        WorkshopMetadataStore.clearInMemoryCacheForTests()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        WorkshopMetadataStore.clearInMemoryCacheForTests()
        server.close()
    }

    @Test
    fun checkInstalledModsBatchesRequestsAndFlagsNonOkOrMissingItemsAsFailed() = runBlocking {
        val roots = TestRoots.create("workshop-update-checker-batch")
        val store = WorkshopMetadataStore(roots.context)
        val mod1Jar = File(roots.rootDir, "mods/mod1.jar").apply { parentFile?.mkdirs(); writeText("1") }
        val mod2Jar = File(roots.rootDir, "mods/mod2.jar").apply { writeText("2") }
        val mod3Jar = File(roots.rootDir, "mods/mod3.jar").apply { writeText("3") }
        val mod4Jar = File(roots.rootDir, "mods/mod4.jar").apply { writeText("4") }

        store.save(
            listOf(
                record(publishedFileId = 101uL, updatedAtMillis = 1_000_000L, jarPath = mod1Jar.absolutePath),
                record(publishedFileId = 102uL, updatedAtMillis = 2_000_000L, jarPath = mod2Jar.absolutePath),
                record(
                    publishedFileId = 103uL,
                    updatedAtMillis = 3_000_000L,
                    jarPath = mod3Jar.absolutePath,
                    cardState = WorkshopModCardState.UpdateAvailable,
                ),
                record(publishedFileId = 104uL, updatedAtMillis = 4_000_000L, jarPath = mod4Jar.absolutePath),
            )
        )

        server.enqueue(
            MockResponse(
                code = 200,
                body = """
                    {
                      "response": {
                        "publishedfiledetails": [
                          { "publishedfileid": "101", "result": 1, "time_updated": 1500 },
                          { "publishedfileid": "102", "result": 1, "time_updated": 2000 },
                          { "publishedfileid": "103", "result": 9 }
                        ]
                      }
                    }
                """.trimIndent(),
            )
        )

        val service = createRedirectedService(roots.context)
        try {
            val report = WorkshopUpdateChecker(roots.context, service).checkInstalledMods()

            assertEquals(1, server.requestCount)
            val recorded = server.takeRequest()
            val body = recorded.body?.utf8().orEmpty()
            assertTrue("Expected itemcount=4 in form body: $body", body.contains("itemcount=4"))
            assertTrue(body.contains("appid=646570"))

            assertEquals(2, report.results.size)
            assertEquals(2, report.failedCount)
            val byId = report.results.associateBy { it.publishedFileId }
            assertTrue(byId.getValue(101uL).hasUpdate)
            assertEquals(1_500_000L, byId.getValue(101uL).remoteUpdatedAtMillis)
            assertFalse(byId.getValue(102uL).hasUpdate)
            assertEquals(2_000_000L, byId.getValue(102uL).remoteUpdatedAtMillis)

            val savedById = store.list().associateBy { it.publishedFileId }
            assertEquals(WorkshopModCardState.UpdateAvailable, savedById.getValue(101uL).cardState)
            assertEquals(WorkshopModCardState.ImportedPatched, savedById.getValue(102uL).cardState)
            // Failed item (result=9) must not overwrite its previous state as up-to-date.
            assertEquals(WorkshopModCardState.UpdateAvailable, savedById.getValue(103uL).cardState)
        } finally {
            service.close()
        }
    }

    @Test
    fun checkInstalledModsGroupsByAppIdChunksAndIsolatesBatchFailures() = runBlocking {
        val roots = TestRoots.create("workshop-update-checker-chunks")
        val store = WorkshopMetadataStore(roots.context)
        store.save(
            listOf(
                record(appId = 646570u, publishedFileId = 1uL, updatedAtMillis = 100L),
                record(appId = 646570u, publishedFileId = 2uL, updatedAtMillis = 100L),
                record(appId = 646570u, publishedFileId = 3uL, updatedAtMillis = 100L),
                record(appId = 999999u, publishedFileId = 4uL, updatedAtMillis = 100L),
            )
        )

        val calls = mutableListOf<Pair<UInt, List<ULong>>>()
        val checker = WorkshopUpdateChecker(
            store = store,
            batchSize = 2,
            fetchUpdatedAtMillisBatch = { appId, ids ->
                calls += appId to ids
                if (appId == 646570u && ids.contains(3uL)) {
                    throw IOException("simulated batch failure")
                }
                ids.associateWith { id -> if (id == 1uL || id == 4uL) 500L else 100L }
            },
        )

        val report = checker.checkInstalledMods()

        assertEquals(3, calls.size)
        assertEquals(2, calls.count { it.first == 646570u })
        assertEquals(1, calls.count { it.first == 999999u })
        assertEquals(3, report.results.size)
        assertEquals(1, report.failedCount)
        assertEquals(setOf(1uL, 4uL), report.results.filter { it.hasUpdate }.map { it.publishedFileId }.toSet())
    }

    @Test
    fun checkInstalledModsSkipsServiceCreationWhenNoRecordsMatch() = runBlocking {
        val roots = TestRoots.create("workshop-update-checker-empty")
        val store = WorkshopMetadataStore(roots.context)
        val serviceCreations = AtomicInteger(0)

        val checker = WorkshopUpdateChecker(
            store = store,
            createService = {
                serviceCreations.incrementAndGet()
                error("Service must not be created when there are no records to check")
            },
        )

        val report = checker.checkInstalledMods()

        assertEquals(0, serviceCreations.get())
        assertTrue(report.results.isEmpty())
        assertEquals(0, report.failedCount)
    }

    @Test
    fun checkInstalledModsFiltersByPublishedFileIds() = runBlocking {
        val roots = TestRoots.create("workshop-update-checker-filter")
        val store = WorkshopMetadataStore(roots.context)
        store.save(
            listOf(
                record(publishedFileId = 10uL, updatedAtMillis = 100L),
                record(publishedFileId = 20uL, updatedAtMillis = 100L),
            )
        )

        val requestedIds = mutableListOf<ULong>()
        val checker = WorkshopUpdateChecker(
            store = store,
            fetchUpdatedAtMillisBatch = { _, ids ->
                requestedIds += ids
                ids.associateWith { 200L }
            },
        )

        val report = checker.checkInstalledMods(publishedFileIds = setOf(20uL))

        assertEquals(listOf(20uL), requestedIds)
        assertEquals(listOf(20uL), report.results.map { it.publishedFileId })
        assertEquals(0, report.failedCount)
    }

    private fun createRedirectedService(context: Context): WorkshopService {
        val redirectClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val original = chain.request()
                val redirectedUrl = server.url(original.url.encodedPath)
                    .newBuilder()
                    .encodedQuery(original.url.encodedQuery)
                    .build()
                chain.proceed(original.newBuilder().url(redirectedUrl).build())
            }
            .build()
        return WorkshopService(context = context, client = redirectClient)
    }

    private fun record(
        appId: UInt = 646570u,
        publishedFileId: ULong,
        updatedAtMillis: Long,
        jarPath: String = "",
        cardState: WorkshopModCardState = WorkshopModCardState.ImportedPatched,
    ): WorkshopInstalledModRecord = WorkshopInstalledModRecord(
        appId = appId,
        publishedFileId = publishedFileId,
        title = "Mod $publishedFileId",
        description = "description",
        previewUrl = "",
        versionText = updatedAtMillis.toString(),
        updatedAtMillis = updatedAtMillis,
        installedAtMillis = updatedAtMillis,
        localJarPath = jarPath,
        cardState = cardState,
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
                    },
                )
            }
        }
    }
}
