package io.stamethyst.backend.steamcloud

import android.content.Context
import io.stamethyst.backend.workshop.WorkshopJsonFileStore
import io.stamethyst.config.RuntimePaths
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

internal object SteamFriendsStore {
    const val SCHEMA_VERSION = 1
    const val AVATAR_RGBA_MAGIC = 0x41565452 // "AVTR"
    const val AVATAR_RGBA_HEADER_BYTES = 12
    const val MAX_AVATAR_DIMENSION = 512
    const val MAX_CACHED_AVATAR_FILES = 150

    private const val LOCK_FILE_NAME = "steam_friends_catalog.lock"
    private const val ZERO_AVATAR_HASH = "0000000000000000000000000000000000000000"
    private val HEX_40_REGEX = Regex("^[0-9a-f]{40}$")
    private val AVATAR_URL_HASH_REGEX = Regex("/([0-9a-fA-F]{40})(?:_full|_medium)?\\.(?:jpg|jpeg|png)(?:[?#].*)?$")

    private val lock = Any()
    private val tempFileSeq = AtomicLong(0L)

    enum class AvatarSize(val wireName: String, val cdnSuffix: String) {
        SMALL("small", ""),
        MEDIUM("medium", "_medium"),
        LARGE("large", "_full");

        companion object {
            fun fromWireName(raw: String?): AvatarSize? {
                return when (raw?.trim()?.lowercase(Locale.ROOT)) {
                    "small" -> SMALL
                    "medium" -> MEDIUM
                    "large" -> LARGE
                    else -> null
                }
            }
        }
    }

    data class FriendEntry(
        val steamId64: Long,
        val relationship: Int,
        val personaName: String,
        val personaState: Int,
        val avatarHashHex: String,
    )

    data class FriendsCatalogSnapshot(
        val ownerSteamId64: Long,
        val updatedAtMs: Long,
        val friends: List<FriendEntry>,
    )

    data class AvatarRequest(
        val steamId64: Long,
        val size: AvatarSize,
        val avatarHashHex: String,
    )

    fun isIndividualSteamId(steamId64: Long): Boolean {
        if (steamId64 <= 0L) return false
        val accountId = steamId64 and 0xFFFFFFFFL
        if (accountId == 0L) return false
        val accountType = (steamId64 ushr 52) and 0xFL
        return accountType == 1L
    }

    fun normalizeAvatarHashHex(raw: String?): String {
        val normalized = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (normalized.length != 40 || normalized == ZERO_AVATAR_HASH) {
            return ""
        }
        return if (HEX_40_REGEX.matches(normalized)) normalized else ""
    }

    fun avatarHashBytesToHex(bytes: ByteArray?): String {
        if (bytes == null || bytes.size != 20) {
            return ""
        }
        var nonZero = false
        val chars = CharArray(40)
        val digits = "0123456789abcdef"
        for (i in 0 until 20) {
            val value = bytes[i].toInt() and 0xFF
            if (value != 0) nonZero = true
            chars[i * 2] = digits[value ushr 4]
            chars[i * 2 + 1] = digits[value and 0x0F]
        }
        return if (nonZero) String(chars) else ""
    }

    fun extractAvatarHashFromUrl(avatarUrl: String?): String {
        val raw = avatarUrl?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        val match = AVATAR_URL_HASH_REGEX.find(raw) ?: return ""
        return normalizeAvatarHashHex(match.groupValues.getOrNull(1))
    }

    fun buildAvatarCdnUrl(avatarHashHex: String, size: AvatarSize): String? {
        val normalized = normalizeAvatarHashHex(avatarHashHex)
        if (normalized.isEmpty()) return null
        return "https://avatars.steamstatic.com/$normalized${size.cdnSuffix}.jpg"
    }

    fun read(context: Context): FriendsCatalogSnapshot? {
        val appContext = context.applicationContext
        val catalogFile = RuntimePaths.steamRuntimeFriendsCatalogFile(appContext)
        if (!catalogFile.isFile) {
            return null
        }
        return withCatalogLock(appContext) {
            readUnlocked(catalogFile)
        }
    }

    fun write(context: Context, snapshot: FriendsCatalogSnapshot) {
        val appContext = context.applicationContext
        val catalogFile = RuntimePaths.steamRuntimeFriendsCatalogFile(appContext)
        withCatalogLock(appContext) {
            writeUnlocked(catalogFile, snapshot)
        }
    }

    fun updateForOwner(
        context: Context,
        ownerSteamId64: Long,
        nowMs: Long = System.currentTimeMillis(),
        transform: (Map<Long, FriendEntry>) -> Map<Long, FriendEntry>?,
    ): FriendsCatalogSnapshot? {
        if (!isIndividualSteamId(ownerSteamId64)) {
            return null
        }
        val appContext = context.applicationContext
        val catalogFile = RuntimePaths.steamRuntimeFriendsCatalogFile(appContext)
        return withCatalogLock(appContext) {
            val existing = readUnlocked(catalogFile)?.takeIf { it.ownerSteamId64 == ownerSteamId64 }
            val currentMap = LinkedHashMap<Long, FriendEntry>()
            existing?.friends?.forEach { entry ->
                currentMap[entry.steamId64] = entry
            }
            val updatedMap = transform(currentMap) ?: return@withCatalogLock existing
            val nextSnapshot = FriendsCatalogSnapshot(
                ownerSteamId64 = ownerSteamId64,
                updatedAtMs = nowMs.coerceAtLeast(0L),
                friends = updatedMap.values
                    .filter { isIndividualSteamId(it.steamId64) }
                    .sortedBy(FriendEntry::steamId64),
            )
            writeUnlocked(catalogFile, nextSnapshot)
            nextSnapshot
        }
    }

    fun ensureOwnerOrClear(context: Context, currentOwnerSteamId64: Long?) {
        val appContext = context.applicationContext
        val validOwner = currentOwnerSteamId64?.takeIf(::isIndividualSteamId)
        val catalogFile = RuntimePaths.steamRuntimeFriendsCatalogFile(appContext)
        if (validOwner == null) {
            if (catalogFile.exists() ||
                RuntimePaths.steamFriendAvatarRequestFile(appContext).exists() ||
                RuntimePaths.steamFriendAvatarCacheDir(appContext).exists()
            ) {
                clear(appContext)
            }
            return
        }
        val mismatch = withCatalogLock(appContext) {
            val existing = readUnlocked(catalogFile)
            existing != null && existing.ownerSteamId64 != validOwner
        }
        if (mismatch) {
            clear(appContext)
        }
    }

    fun clear(context: Context) {
        val appContext = context.applicationContext
        withCatalogLock(appContext) {
            runCatching { RuntimePaths.steamRuntimeFriendsCatalogFile(appContext).delete() }
            runCatching { RuntimePaths.steamFriendAvatarRequestFile(appContext).delete() }
            val avatarDir = RuntimePaths.steamFriendAvatarCacheDir(appContext)
            if (avatarDir.exists()) {
                val files = avatarDir.walkBottomUp().filter { it.isFile }.toList()
                if (files.isNotEmpty()) {
                    SteamCloudAtomicFileStore.deleteFiles(*files.toTypedArray())
                }
                avatarDir.listFiles()?.filter { it.isDirectory }?.forEach { it.delete() }
            }
        }
    }

    fun avatarRgbaFile(context: Context, avatarHashHex: String, size: AvatarSize): File? {
        val normalized = normalizeAvatarHashHex(avatarHashHex)
        if (normalized.isEmpty()) return null
        return File(
            RuntimePaths.steamFriendAvatarCacheDir(context.applicationContext),
            "${normalized}_${size.wireName}.rgba",
        )
    }

    fun isValidAvatarRgbaFile(file: File): Boolean {
        if (!file.isFile) return false
        val length = file.length()
        if (length < AVATAR_RGBA_HEADER_BYTES) return false
        return runCatching {
            val header = ByteArray(AVATAR_RGBA_HEADER_BYTES)
            FileInputStream(file).use { input ->
                var offset = 0
                while (offset < header.size) {
                    val read = input.read(header, offset, header.size - offset)
                    if (read <= 0) return@runCatching false
                    offset += read
                }
            }
            val buffer = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
            val magic = buffer.int
            val width = buffer.int
            val height = buffer.int
            if (magic != AVATAR_RGBA_MAGIC) return@runCatching false
            if (width !in 1..MAX_AVATAR_DIMENSION || height !in 1..MAX_AVATAR_DIMENSION) {
                return@runCatching false
            }
            val expectedLength = AVATAR_RGBA_HEADER_BYTES.toLong() + width.toLong() * height.toLong() * 4L
            length == expectedLength
        }.getOrDefault(false)
    }

    fun encodeArgbPixelsToRgbaBlob(width: Int, height: Int, argbPixels: IntArray): ByteArray {
        require(width in 1..MAX_AVATAR_DIMENSION) { "Invalid avatar width: $width" }
        require(height in 1..MAX_AVATAR_DIMENSION) { "Invalid avatar height: $height" }
        val pixelCount = width * height
        require(argbPixels.size >= pixelCount) {
            "Expected at least $pixelCount pixels, got ${argbPixels.size}"
        }
        val out = ByteArray(AVATAR_RGBA_HEADER_BYTES + pixelCount * 4)
        val header = ByteBuffer.wrap(out, 0, AVATAR_RGBA_HEADER_BYTES).order(ByteOrder.BIG_ENDIAN)
        header.putInt(AVATAR_RGBA_MAGIC)
        header.putInt(width)
        header.putInt(height)
        var offset = AVATAR_RGBA_HEADER_BYTES
        for (i in 0 until pixelCount) {
            val argb = argbPixels[i]
            out[offset++] = ((argb ushr 16) and 0xFF).toByte() // R
            out[offset++] = ((argb ushr 8) and 0xFF).toByte()  // G
            out[offset++] = (argb and 0xFF).toByte()           // B
            out[offset++] = ((argb ushr 24) and 0xFF).toByte() // A
        }
        return out
    }

    @Throws(IOException::class)
    fun writeAvatarRgbaAtomically(targetFile: File, width: Int, height: Int, argbPixels: IntArray) {
        val blob = encodeArgbPixelsToRgbaBlob(width, height, argbPixels)
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tempFile = File(parent, "${targetFile.name}.tmp.${tempFileSeq.incrementAndGet()}.${System.nanoTime()}")
        try {
            FileOutputStream(tempFile).use { output ->
                output.write(blob)
                output.fd.sync()
            }
            moveAtomically(tempFile, targetFile)
        } catch (error: Throwable) {
            tempFile.delete()
            if (error is IOException) throw error
            throw IOException("Failed to write avatar RGBA file ${targetFile.name}", error)
        }
        if (parent != null) {
            runCatching { pruneAvatarCacheDir(parent, keepFile = targetFile) }
        }
    }

    fun parseAvatarRequests(payload: String): List<AvatarRequest> {
        if (payload.isBlank()) return emptyList()
        val seen = LinkedHashSet<String>()
        val result = ArrayList<AvatarRequest>()
        payload.lineSequence().forEach { rawLine ->
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val parts = line.split('\t')
            if (parts.size < 3) return@forEach
            val steamId = parts[0].trim().toLongOrNull() ?: return@forEach
            if (!isIndividualSteamId(steamId)) return@forEach
            val size = AvatarSize.fromWireName(parts[1]) ?: return@forEach
            val hash = normalizeAvatarHashHex(parts[2])
            if (hash.isEmpty()) return@forEach
            val dedupeKey = "${size.wireName}:$hash"
            if (seen.add(dedupeKey)) {
                result += AvatarRequest(
                    steamId64 = steamId,
                    size = size,
                    avatarHashHex = hash,
                )
            }
        }
        return result
    }

    internal fun serializeCatalog(snapshot: FriendsCatalogSnapshot): String {
        val encoder = Base64.getEncoder()
        return buildString {
            append("schema=")
            append(SCHEMA_VERSION)
            append('\t')
            append(snapshot.ownerSteamId64)
            append('\t')
            append(snapshot.updatedAtMs.coerceAtLeast(0L))
            for (friend in snapshot.friends) {
                if (!isIndividualSteamId(friend.steamId64)) continue
                append('\n')
                append(encodeBase64(encoder, friend.steamId64.toString()))
                append('\t')
                append(encodeBase64(encoder, friend.relationship.coerceAtLeast(0).toString()))
                append('\t')
                append(encodeBase64(encoder, friend.personaName))
                append('\t')
                append(encodeBase64(encoder, friend.personaState.coerceAtLeast(0).toString()))
                append('\t')
                append(encodeBase64(encoder, normalizeAvatarHashHex(friend.avatarHashHex)))
            }
            append('\n')
        }
    }

    internal fun parseCatalog(content: String): FriendsCatalogSnapshot? {
        val lines = content.lineSequence().filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) return null
        val headerParts = lines.first().split('\t')
        if (headerParts.size < 3 || headerParts[0] != "schema=$SCHEMA_VERSION") {
            return null
        }
        val ownerSteamId64 = headerParts[1].trim().toLongOrNull() ?: return null
        if (!isIndividualSteamId(ownerSteamId64)) return null
        val updatedAtMs = headerParts[2].trim().toLongOrNull()?.coerceAtLeast(0L) ?: 0L
        val decoder = Base64.getDecoder()
        val entriesById = LinkedHashMap<Long, FriendEntry>()
        for (i in 1 until lines.size) {
            val cols = lines[i].split('\t')
            if (cols.size < 5) continue
            val steamId = decodeBase64(decoder, cols[0])?.toLongOrNull() ?: continue
            if (!isIndividualSteamId(steamId)) continue
            val relationship = decodeBase64(decoder, cols[1])?.toIntOrNull()?.coerceAtLeast(0) ?: continue
            val personaName = decodeBase64(decoder, cols[2]) ?: continue
            val personaState = decodeBase64(decoder, cols[3])?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val avatarHashHex = normalizeAvatarHashHex(decodeBase64(decoder, cols[4]))
            entriesById[steamId] = FriendEntry(
                steamId64 = steamId,
                relationship = relationship,
                personaName = personaName,
                personaState = personaState,
                avatarHashHex = avatarHashHex,
            )
        }
        return FriendsCatalogSnapshot(
            ownerSteamId64 = ownerSteamId64,
            updatedAtMs = updatedAtMs,
            friends = entriesById.values.sortedBy(FriendEntry::steamId64),
        )
    }

    private fun readUnlocked(catalogFile: File): FriendsCatalogSnapshot? {
        if (!catalogFile.isFile) return null
        val content = runCatching { catalogFile.readText(StandardCharsets.UTF_8) }.getOrNull() ?: return null
        return parseCatalog(content)
    }

    private fun writeUnlocked(catalogFile: File, snapshot: FriendsCatalogSnapshot) {
        val serialized = serializeCatalog(snapshot)
        WorkshopJsonFileStore.writeAtomically(catalogFile, serialized)
    }

    private fun <T> withCatalogLock(appContext: Context, action: () -> T): T {
        val lockFile = File(appContext.filesDir, LOCK_FILE_NAME)
        return WorkshopJsonFileStore.withFileLock(lockFile, lock, action)
    }

    private fun pruneAvatarCacheDir(dir: File, keepFile: File) {
        val files = dir.listFiles { file -> file.isFile && file.name.endsWith(".rgba") } ?: return
        if (files.size <= MAX_CACHED_AVATAR_FILES) return
        val sortedOldestFirst = files
            .filter { it.name != keepFile.name }
            .sortedBy { it.lastModified() }
        val toDeleteCount = files.size - MAX_CACHED_AVATAR_FILES
        for (i in 0 until minOf(toDeleteCount, sortedOldestFirst.size)) {
            sortedOldestFirst[i].delete()
        }
    }

    @Throws(IOException::class)
    private fun moveAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: Exception) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun encodeBase64(encoder: Base64.Encoder, value: String): String =
        encoder.encodeToString(value.toByteArray(StandardCharsets.UTF_8))

    private fun decodeBase64(decoder: Base64.Decoder, value: String): String? =
        runCatching { String(decoder.decode(value), StandardCharsets.UTF_8) }.getOrNull()
}
