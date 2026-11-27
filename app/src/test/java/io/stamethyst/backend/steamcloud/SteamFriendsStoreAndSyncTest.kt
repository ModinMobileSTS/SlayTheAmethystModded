package io.stamethyst.backend.steamcloud

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import com.google.protobuf.ByteString
import `in`.dragonbra.javasteam.protobufs.steamclient.SteammessagesClientserverFriends
import io.stamethyst.config.RuntimePaths
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import top.apricityx.workshop.steam.protocol.SteamPacketCodec

class SteamFriendsStoreAndSyncTest {
    private val ownerId = 76561198123456789L
    private val otherOwnerId = 76561198999999999L
    private val friendAlice = 76561198000000101L
    private val friendBob = 76561198000000102L
    private val blockedCarol = 76561198000000103L
    // Steam Clan/Group SteamID (accountType = 7 in bits 52..55)
    private val clanGroupId = (1L shl 56) or (7L shl 52) or 12345L

    @Test
    fun catalogRoundTripHandlesUnicodeSpecialCharsAndSortsBySteamId() {
        val context = createTestContext("steam-friends-roundtrip")
        val hashAlice = "0123456789abcdef0123456789abcdef01234567"
        val snapshot = SteamFriendsStore.FriendsCatalogSnapshot(
            ownerSteamId64 = ownerId,
            updatedAtMs = 1_720_000_000_000L,
            friends = listOf(
                SteamFriendsStore.FriendEntry(friendBob, 3, "Bob\tWith\nBreaks", 0, ""),
                SteamFriendsStore.FriendEntry(friendAlice, 3, "爱丽丝 ★", 1, hashAlice),
                SteamFriendsStore.FriendEntry(ownerId, 0, "Self", 1, hashAlice),
            ),
        )
        SteamFriendsStore.write(context, snapshot)
        val loaded = SteamFriendsStore.read(context)
        assertNotNull(loaded)
        assertEquals(ownerId, loaded!!.ownerSteamId64)
        assertEquals(1_720_000_000_000L, loaded.updatedAtMs)
        assertEquals(listOf(friendAlice, friendBob, ownerId), loaded.friends.map { it.steamId64 })
        assertEquals("爱丽丝 ★", loaded.friends[0].personaName)
        assertEquals(hashAlice, loaded.friends[0].avatarHashHex)
        assertEquals("Bob\tWith\nBreaks", loaded.friends[1].personaName)
        assertEquals(0, loaded.friends[2].relationship)
    }

    @Test
    fun cmFriendsListAndPersonaStateMergeHandlesFullIncrementalClansAndBatches() {
        val context = createTestContext("steam-friends-cm-merge")
        val hashBytesAlice = ByteArray(20) { index -> (0xA0 + index).toByte() }
        val expectedAliceHex = SteamFriendsStore.avatarHashBytesToHex(hashBytesAlice)
        val zeroHashBytes = ByteArray(20)

        // 1. Full ClientFriendsList with 2 friends, 1 blocked user, and 1 Steam Clan (must be filtered out).
        val fullList = SteammessagesClientserverFriends.CMsgClientFriendsList.newBuilder()
            .setBincremental(false)
            .addFriends(
                SteammessagesClientserverFriends.CMsgClientFriendsList.Friend.newBuilder()
                    .setUlfriendid(friendAlice)
                    .setEfriendrelationship(3)
            )
            .addFriends(
                SteammessagesClientserverFriends.CMsgClientFriendsList.Friend.newBuilder()
                    .setUlfriendid(friendBob)
                    .setEfriendrelationship(3)
            )
            .addFriends(
                SteammessagesClientserverFriends.CMsgClientFriendsList.Friend.newBuilder()
                    .setUlfriendid(blockedCarol)
                    .setEfriendrelationship(1)
            )
            .addFriends(
                SteammessagesClientserverFriends.CMsgClientFriendsList.Friend.newBuilder()
                    .setUlfriendid(clanGroupId)
                    .setEfriendrelationship(3)
            )
            .build()

        val afterFull = SteamFriendsSyncService.processPacketLocked(
            context = context,
            ownerSteamId64 = ownerId,
            emsg = SteamPacketCodec.emsgClientFriendsList,
            bodyBytes = fullList.toByteArray(),
            fallbackSelfAvatarHash = expectedAliceHex,
            nowMs = 1_000L,
        )
        assertNotNull(afterFull)
        assertEquals(listOf(friendAlice, friendBob, blockedCarol, ownerId), afterFull!!.friends.map { it.steamId64 })
        assertFalse(afterFull.friends.any { it.steamId64 == clanGroupId })

        // Missing persona names/avatars should produce a RequestFriendData batch with flags=19.
        val batchesBeforePersona = SteamFriendsSyncService.buildRequestFriendDataBatches(afterFull.friends, ownerId)
        assertEquals(1, batchesBeforePersona.size)
        assertEquals(SteamFriendsSyncService.REQUEST_FRIEND_DATA_FLAGS, batchesBeforePersona[0].personaStateRequested)
        assertEquals(listOf(friendAlice, friendBob, blockedCarol), batchesBeforePersona[0].friendsList)

        // 2. ClientPersonaState fills Alice & Bob, ignores unknown stranger, treats all-zero hash as empty.
        val strangerId = 76561198000000999L
        val personaPacket = SteammessagesClientserverFriends.CMsgClientPersonaState.newBuilder()
            .setStatusFlags(19)
            .addFriends(
                SteammessagesClientserverFriends.CMsgClientPersonaState.Friend.newBuilder()
                    .setFriendid(friendAlice)
                    .setPlayerName("Alice")
                    .setPersonaState(1)
                    .setAvatarHash(ByteString.copyFrom(hashBytesAlice))
            )
            .addFriends(
                SteammessagesClientserverFriends.CMsgClientPersonaState.Friend.newBuilder()
                    .setFriendid(friendBob)
                    .setPlayerName("Bob")
                    .setPersonaState(3)
                    .setAvatarHash(ByteString.copyFrom(zeroHashBytes))
            )
            .addFriends(
                SteammessagesClientserverFriends.CMsgClientPersonaState.Friend.newBuilder()
                    .setFriendid(strangerId)
                    .setPlayerName("Stranger")
                    .setPersonaState(1)
            )
            .build()

        val afterPersona = SteamFriendsSyncService.processPacketLocked(
            context = context,
            ownerSteamId64 = ownerId,
            emsg = SteamPacketCodec.emsgClientPersonaState,
            bodyBytes = personaPacket.toByteArray(),
            nowMs = 2_000L,
        )
        assertNotNull(afterPersona)
        val byId = afterPersona!!.friends.associateBy { it.steamId64 }
        assertNull(byId[strangerId])
        assertEquals("Alice", byId[friendAlice]!!.personaName)
        assertEquals(1, byId[friendAlice]!!.personaState)
        assertEquals(expectedAliceHex, byId[friendAlice]!!.avatarHashHex)
        assertEquals("Bob", byId[friendBob]!!.personaName)
        assertEquals(3, byId[friendBob]!!.personaState)
        assertEquals("", byId[friendBob]!!.avatarHashHex)

        // 3. Incremental ClientFriendsList removes Bob (relationship=0) and preserves Alice's persona metadata.
        val incremental = SteammessagesClientserverFriends.CMsgClientFriendsList.newBuilder()
            .setBincremental(true)
            .addFriends(
                SteammessagesClientserverFriends.CMsgClientFriendsList.Friend.newBuilder()
                    .setUlfriendid(friendBob)
                    .setEfriendrelationship(0)
            )
            .build()
        val afterIncremental = SteamFriendsSyncService.processPacketLocked(
            context = context,
            ownerSteamId64 = ownerId,
            emsg = SteamPacketCodec.emsgClientFriendsList,
            bodyBytes = incremental.toByteArray(),
            nowMs = 3_000L,
        )!!
        val afterById = afterIncremental.friends.associateBy { it.steamId64 }
        assertNull(afterById[friendBob])
        assertEquals("Alice", afterById[friendAlice]!!.personaName)
        assertEquals(expectedAliceHex, afterById[friendAlice]!!.avatarHashHex)
    }

    @Test
    fun rgbaBlobEncodingAvatarRequestsAndAccountSwitchClearWorkCleanly() {
        val context = createTestContext("steam-friends-rgba-clear")
        val hashHex = "fedcba9876543210fedcba9876543210fedcba98"
        assertEquals(
            hashHex,
            SteamFriendsStore.extractAvatarHashFromUrl("https://avatars.akamai.steamstatic.com/${hashHex.uppercase()}_full.jpg")
        )
        assertEquals(
            "https://avatars.steamstatic.com/${hashHex}_full.jpg",
            SteamFriendsStore.buildAvatarCdnUrl(hashHex, SteamFriendsStore.AvatarSize.LARGE)
        )

        // Encode 2x2 ARGB pixels -> RGBA file and verify header + channel order.
        val argbPixels = intArrayOf(
            0xFF112233.toInt(), // R=0x11, G=0x22, B=0x33, A=0xFF
            0x80445566.toInt(), // R=0x44, G=0x55, B=0x66, A=0x80
            0x00778899, // R=0x77, G=0x88, B=0x99, A=0x00
            0xFFAABBCC.toInt(), // R=0xAA, G=0xBB, B=0xCC, A=0xFF
        )
        val avatarFile = SteamFriendsStore.avatarRgbaFile(context, hashHex, SteamFriendsStore.AvatarSize.LARGE)!!
        SteamFriendsStore.writeAvatarRgbaAtomically(avatarFile, 2, 2, argbPixels)
        assertTrue(SteamFriendsStore.isValidAvatarRgbaFile(avatarFile))
        val raw = avatarFile.readBytes()
        assertEquals(12 + 16, raw.size)
        val header = ByteBuffer.wrap(raw, 0, 12).order(ByteOrder.BIG_ENDIAN)
        assertEquals(SteamFriendsStore.AVATAR_RGBA_MAGIC, header.int)
        assertEquals(2, header.int)
        assertEquals(2, header.int)
        assertArrayEquals(
            byteArrayOf(
                0x11, 0x22, 0x33, 0xFF.toByte(),
                0x44, 0x55, 0x66, 0x80.toByte(),
                0x77, 0x88.toByte(), 0x99.toByte(), 0x00,
                0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xFF.toByte(),
            ),
            raw.copyOfRange(12, raw.size),
        )

        // Parse JVM avatar requests, ignoring comment lines, invalid hashes, clans, and duplicates.
        val requestPayload = """
            #seq=7
            $friendAlice	large	$hashHex
            $friendAlice	large	$hashHex
            $clanGroupId	large	$hashHex
            $friendBob	medium	0000000000000000000000000000000000000000
            $friendBob	huge	$hashHex
        """.trimIndent()
        val parsed = SteamFriendsStore.parseAvatarRequests(requestPayload)
        assertEquals(1, parsed.size)
        assertEquals(friendAlice, parsed[0].steamId64)
        assertEquals(SteamFriendsStore.AvatarSize.LARGE, parsed[0].size)
        assertEquals(hashHex, parsed[0].avatarHashHex)

        // Write catalog + request file, then verify switching owner wipes everything.
        SteamFriendsStore.write(
            context,
            SteamFriendsStore.FriendsCatalogSnapshot(ownerId, 100L, listOf(SteamFriendsStore.FriendEntry(friendAlice, 3, "Alice", 1, hashHex)))
        )
        RuntimePaths.steamFriendAvatarRequestFile(context).apply {
            parentFile?.mkdirs()
            writeText(requestPayload)
        }
        assertTrue(RuntimePaths.steamRuntimeFriendsCatalogFile(context).isFile)
        assertTrue(avatarFile.isFile)
        assertTrue(RuntimePaths.steamFriendAvatarRequestFile(context).isFile)

        SteamFriendsStore.ensureOwnerOrClear(context, otherOwnerId)
        assertFalse(RuntimePaths.steamRuntimeFriendsCatalogFile(context).exists())
        assertFalse(avatarFile.exists())
        assertFalse(RuntimePaths.steamFriendAvatarRequestFile(context).exists())
    }

    private fun createTestContext(prefix: String): Context {
        val rootDir = Files.createTempDirectory(prefix).toFile()
        val filesDir = File(rootDir, "internal-files").apply { mkdirs() }
        val externalFilesDir = File(rootDir, "external-files").apply { mkdirs() }
        return object : ContextWrapper(Application()) {
            override fun getFilesDir(): File = filesDir
            override fun getExternalFilesDir(type: String?): File = externalFilesDir
            override fun getApplicationContext(): Context = this
            override fun getPackageName(): String = "io.stamethyst.test"
        }
    }
}
