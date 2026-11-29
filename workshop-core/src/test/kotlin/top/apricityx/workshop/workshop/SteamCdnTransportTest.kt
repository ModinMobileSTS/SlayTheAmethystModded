package top.apricityx.workshop.workshop

import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import top.apricityx.workshop.steam.protocol.CdnServer
import top.apricityx.workshop.steam.protocol.SteamDeclaredCdnHosts

class SteamCdnTransportTest {
    @After
    fun tearDown() {
        SteamDeclaredCdnHosts.clear()
    }

    private fun cdnServer(
        host: String,
        vHost: String = host,
        useAsProxy: Boolean = false,
        proxyRequestPathTemplate: String? = null,
    ) = CdnServer(
        type = "CDN",
        sourceId = 1,
        cellId = 0,
        load = 0,
        weightedLoad = 0f,
        numEntriesInClientList = 1,
        steamChinaOnly = true,
        host = host,
        vHost = vHost,
        useAsProxy = useAsProxy,
        proxyRequestPathTemplate = proxyRequestPathTemplate,
        httpsSupport = "optional",
        allowedAppIds = emptyList(),
        priorityClass = 0u,
    )

    @Test
    fun buildServerPool_registersSteamDeclaredHostsForCleartextAllowance() {
        val transport = SteamCdnTransport(okhttp3.OkHttpClient())

        transport.buildServerPool(
            appId = 646570u,
            contentServers = listOf(
                cdnServer(host = "st.dl.eccdnx.com"),
                cdnServer(host = "origin-host.steamchina.test", vHost = "xz.sycontroller.com"),
                cdnServer(
                    host = "proxy-host.steamchina.test",
                    vHost = "proxy.steamchina.test",
                    useAsProxy = true,
                    proxyRequestPathTemplate = "/proxy/%host%/%path%",
                ),
            ),
        )

        assertTrue(SteamDeclaredCdnHosts.isDeclared("st.dl.eccdnx.com"))
        assertTrue(SteamDeclaredCdnHosts.isDeclared("origin-host.steamchina.test"))
        assertTrue(SteamDeclaredCdnHosts.isDeclared("xz.sycontroller.com"))
        assertTrue(SteamDeclaredCdnHosts.isDeclared("proxy-host.steamchina.test"))
        assertTrue(SteamDeclaredCdnHosts.isDeclared("proxy.steamchina.test"))
    }

    @Test
    fun steamDeclaredCdnHosts_normalizesHosts() {
        SteamDeclaredCdnHosts.register("  XZ.SYCONTROLLER.COM ")

        assertTrue(SteamDeclaredCdnHosts.isDeclared("xz.sycontroller.com"))
        assertFalse(SteamDeclaredCdnHosts.isDeclared("steamcontent.com"))
    }

    @Test
    fun optionalHttpsRemembersHttpFallbackWithinSameTransport() = runBlocking {
        val schemes = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request()
            schemes += req.url.scheme
            if (req.url.isHttps) {
                throw IOException("443 blocked")
            }
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("ok".encodeToByteArray().toResponseBody())
                .build()
        }.build()
        val transport = SteamCdnTransport(client)
        val server = cdnServer(host = "optional-cdn.test")

        assertArrayEquals("ok".encodeToByteArray(), transport.requestBytes(server, "depot/1/chunk/a", null, null))
        assertArrayEquals("ok".encodeToByteArray(), transport.requestBytes(server, "depot/1/chunk/b", null, null))
        // 1st call tries https -> http; 2nd call skips broken https and goes straight to http.
        assertEquals(listOf("https", "http", "http"), schemes)
    }
}
