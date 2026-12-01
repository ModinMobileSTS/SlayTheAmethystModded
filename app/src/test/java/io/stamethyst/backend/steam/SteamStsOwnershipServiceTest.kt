package io.stamethyst.backend.steam

import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.apricityx.workshop.steam.protocol.CmServer
import top.apricityx.workshop.steam.protocol.SessionContext
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamAppProductInfo
import top.apricityx.workshop.steam.protocol.SteamCmSession
import top.apricityx.workshop.steam.protocol.SteamProtocolException

class SteamStsOwnershipServiceTest {
    @After
    fun tearDown() {
        SteamStsOwnershipService.clear()
    }

    @Test
    fun classifyOwnershipDepotKeyError_detectsEResult15AndAccessDenied() {
        assertEquals(
            SteamStsOwnershipStatus.NOT_OWNED,
            SteamStsOwnershipService.classifyOwnershipDepotKeyError(
                SteamProtocolException("Steam depot key request failed for depot=646571 app=646570 with EResult=15"),
            ),
        )
        assertEquals(
            SteamStsOwnershipStatus.NOT_OWNED,
            SteamStsOwnershipService.classifyOwnershipDepotKeyError(
                IOException("wrapped", SteamProtocolException("AccessDenied")),
            ),
        )
    }

    @Test
    fun classifyOwnershipDepotKeyError_ignoresNonOwnershipErrors() {
        assertEquals(
            SteamStsOwnershipStatus.UNKNOWN,
            SteamStsOwnershipService.classifyOwnershipDepotKeyError(
                SteamProtocolException("Steam depot key request failed with EResult=150"),
            ),
        )
        assertEquals(
            SteamStsOwnershipStatus.UNKNOWN,
            SteamStsOwnershipService.classifyOwnershipDepotKeyError(
                SteamProtocolException("Steam depot key request failed with EResult=84"),
            ),
        )
        assertEquals(
            SteamStsOwnershipStatus.UNKNOWN,
            SteamStsOwnershipService.classifyOwnershipDepotKeyError(
                SocketTimeoutException("Timed out waiting for ClientGetDepotDecryptionKey"),
            ),
        )
    }

    @Test
    fun isOwnershipAccessDeniedError_detectsManifestCodeAndCdn403() {
        assertTrue(
            SteamStsOwnershipService.isOwnershipAccessDeniedError(
                IOException("Steam returned no manifest request code for depot=646571 manifest=123"),
            ),
        )
        assertTrue(
            SteamStsOwnershipService.isOwnershipAccessDeniedError(
                IOException("Steam CDN request failed: 403"),
            ),
        )
        assertFalse(
            SteamStsOwnershipService.isOwnershipAccessDeniedError(
                IOException("Steam CDN request failed: 502"),
            ),
        )
    }

    @Test
    fun checkOwnershipOnConnectedSession_cachesOwnedAndNotOwnedDecisions() = runBlocking {
        var calls = 0
        val ownedKey = ByteArray(32) { 7 }
        val ownedSession = FakeDepotKeyCmSession { _, _ ->
            calls += 1
            ownedKey
        }

        val first = SteamStsOwnershipService.checkOwnershipOnConnectedSession(
            session = ownedSession,
            steamId64 = "76561198000000001",
            credentialRevision = 1L,
            cmAccountEpoch = "epoch-1",
        )
        val second = SteamStsOwnershipService.checkOwnershipOnConnectedSession(
            session = ownedSession,
            steamId64 = "76561198000000001",
            credentialRevision = 1L,
            cmAccountEpoch = "epoch-1",
        )
        assertEquals(SteamStsOwnershipStatus.OWNED, first.status)
        assertEquals(SteamStsOwnershipStatus.OWNED, second.status)
        assertArrayEquals(ownedKey, first.depotKey)
        assertEquals(1, calls)

        val unownedSession = FakeDepotKeyCmSession { _, _ ->
            calls += 1
            throw SteamProtocolException("Steam depot key request failed for depot=646571 app=646570 with EResult=15")
        }
        val third = SteamStsOwnershipService.checkOwnershipOnConnectedSession(
            session = unownedSession,
            steamId64 = "76561198000000002",
            credentialRevision = 2L,
            cmAccountEpoch = "epoch-2",
        )
        val fourth = SteamStsOwnershipService.checkOwnershipOnConnectedSession(
            session = unownedSession,
            steamId64 = "76561198000000002",
            credentialRevision = 2L,
            cmAccountEpoch = "epoch-2",
        )
        assertEquals(SteamStsOwnershipStatus.NOT_OWNED, third.status)
        assertEquals(SteamStsOwnershipStatus.NOT_OWNED, fourth.status)
        assertEquals(2, calls)
    }

    @Test
    fun checkOwnershipOnConnectedSession_doesNotCacheTransientFailure() = runBlocking {
        var calls = 0
        val flakySession = FakeDepotKeyCmSession { _, _ ->
            calls += 1
            if (calls == 1) {
                throw SocketTimeoutException("Timed out")
            }
            ByteArray(32) { 3 }
        }

        val first = SteamStsOwnershipService.checkOwnershipOnConnectedSession(
            session = flakySession,
            steamId64 = "76561198000000003",
            credentialRevision = 3L,
            cmAccountEpoch = "epoch-3",
        )
        val second = SteamStsOwnershipService.checkOwnershipOnConnectedSession(
            session = flakySession,
            steamId64 = "76561198000000003",
            credentialRevision = 3L,
            cmAccountEpoch = "epoch-3",
        )
        assertEquals(SteamStsOwnershipStatus.UNKNOWN, first.status)
        assertEquals(SteamStsOwnershipStatus.OWNED, second.status)
        assertEquals(2, calls)
    }

    @Test
    fun notifyUnownedIfNeeded_deduplicatesPerLoginAndResetsOnClear() {
        assertNull(SteamStsOwnershipService.unownedNotice.value)
        assertTrue(
            SteamStsOwnershipService.notifyUnownedIfNeeded(
                accountName = "demo",
                steamId64 = "76561198000000009",
                credentialRevision = 5L,
                cmAccountEpoch = "epoch-5",
            ),
        )
        assertNotNull(SteamStsOwnershipService.unownedNotice.value)
        assertEquals("demo", SteamStsOwnershipService.unownedNotice.value?.accountName)

        SteamStsOwnershipService.dismissUnownedNotice()
        assertNull(SteamStsOwnershipService.unownedNotice.value)

        // Same login revision should not re-open the modal automatically.
        assertFalse(
            SteamStsOwnershipService.notifyUnownedIfNeeded(
                accountName = "demo",
                steamId64 = "76561198000000009",
                credentialRevision = 5L,
                cmAccountEpoch = "epoch-5",
            ),
        )
        assertNull(SteamStsOwnershipService.unownedNotice.value)

        // Logout / clear resets deduplication so a new login warns again.
        SteamStsOwnershipService.clear()
        assertTrue(
            SteamStsOwnershipService.notifyUnownedIfNeeded(
                accountName = "demo",
                steamId64 = "76561198000000009",
                credentialRevision = 5L,
                cmAccountEpoch = "epoch-5",
            ),
        )
        assertNotNull(SteamStsOwnershipService.unownedNotice.value)
    }

    private class FakeDepotKeyCmSession(
        private val onRequestDepotKey: (UInt, UInt) -> ByteArray,
    ) : SteamCmSession {
        override val currentSession: StateFlow<SessionContext?> = MutableStateFlow(null)

        override suspend fun connect(servers: List<CmServer>) = Unit

        override suspend fun connectAnonymous(servers: List<CmServer>): SessionContext =
            error("Unused in test")

        override suspend fun connectWithRefreshToken(
            servers: List<CmServer>,
            account: SteamAccountSession,
        ): SessionContext = error("Unused in test")

        override suspend fun <T : com.google.protobuf.MessageLite> callServiceMethod(
            methodName: String,
            request: com.google.protobuf.MessageLite,
            parser: com.google.protobuf.Parser<T>,
        ): T = error("Unused in test")

        override suspend fun <T : com.google.protobuf.MessageLite> sendClientMessage(
            emsg: Int,
            request: com.google.protobuf.MessageLite,
            responseEmsg: Int,
            parser: com.google.protobuf.Parser<T>,
        ): T = error("Unused in test")

        override suspend fun sendClientMessage(
            emsg: Int,
            request: com.google.protobuf.MessageLite,
        ) = Unit

        override suspend fun sendClientMessage(
            emsg: Int,
            request: com.google.protobuf.MessageLite,
            routingAppId: UInt,
        ) = Unit

        override suspend fun requestDepotDecryptionKey(appId: UInt, depotId: UInt): ByteArray =
            onRequestDepotKey(appId, depotId)

        override suspend fun requestAppProductInfo(appId: UInt): SteamAppProductInfo =
            error("Unused in test")

        override fun close() = Unit
    }
}
