package io.stamethyst.backend.steam

import io.stamethyst.backend.steamcloud.SteamCloudAuthStore
import java.io.IOException
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import top.apricityx.workshop.steam.protocol.STEAM_RESULT_ACCOUNT_LOGIN_DENIED_THROTTLE
import top.apricityx.workshop.steam.protocol.STEAM_RESULT_RATE_LIMIT_EXCEEDED
import top.apricityx.workshop.steam.protocol.SteamAccountSession
import top.apricityx.workshop.steam.protocol.SteamAuthenticationException
import top.apricityx.workshop.steam.protocol.SteamCredentialCircuitOpenException
import top.apricityx.workshop.steam.protocol.SteamLoginRateLimitCooldownException
import top.apricityx.workshop.steam.protocol.SteamServiceMethodException

class SteamLoginGateTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val account = SteamAccountSession("userA", 76561198000000001L, "token-v1")

    @Test
    fun rateLimit84And87BlockAcrossProcessesForThirtyMinutesWithoutExtendingOnLocalBlock() {
        var now = 1_000_000L
        val auth = SteamCloudAuthStore.SavedAuthMaterial("userA", "token-v1", "", account.steamId.toString(), 1L)
        val processA = newEngine(now = { now }, auth = { auth })
        val processB = newEngine(now = { now }, auth = { auth })

        for (code in listOf(STEAM_RESULT_RATE_LIMIT_EXCEEDED, STEAM_RESULT_ACCOUNT_LOGIN_DENIED_THROTTLE)) {
            processA.clearForNewLogin()
            processA.recordFailure(account, SteamAuthenticationException(code, "throttled"))

            // Process B immediately observes the persisted 30-minute rate limit for both account and anonymous logins.
            val blockedAccount = assertThrows(SteamLoginRateLimitCooldownException::class.java) {
                processB.checkAllowed(account)
            }
            assertEquals(code, blockedAccount.resultCode)
            assertEquals(STEAM_LOGIN_RATE_LIMIT_COOLDOWN_MS, blockedAccount.remainingMillis)
            assertThrows(SteamLoginRateLimitCooldownException::class.java) {
                processB.checkAllowed(null)
            }

            // Re-recording a local gate exception must not extend the timer.
            now += 10 * 60_000L
            processB.recordFailure(account, blockedAccount)
            assertEquals(20 * 60_000L, processB.remainingRateLimitMillis())

            // Expires right after the 30-minute window.
            now += 20 * 60_000L
            processB.checkAllowed(account)
            processB.checkAllowed(null)
        }
    }

    @Test
    fun interactiveServiceRateLimitBlocksBackgroundProcessesUntilNewLogin() {
        var now = 5_000_000L
        val auth = SteamCloudAuthStore.SavedAuthMaterial("userA", "token-v1", "", account.steamId.toString(), 1L)
        val interactive = newEngine(now = { now }, auth = { auth })
        val background = newEngine(now = { now }, auth = { auth })

        interactive.recordFailure(
            account = null,
            error = SteamServiceMethodException("Authentication.BeginAuthSessionViaCredentials#1", 87, "throttle"),
        )
        assertTrue(background.isBlocked(account))
        assertTrue(background.isBlocked(null))

        interactive.clearForNewLogin()
        assertFalse(background.isBlocked(account))
    }

    @Test
    fun credentialRejectionOpensCircuitForCurrentRevisionOnlyAndNotifiesOnce() {
        var now = 10_000L
        var epoch = "epoch-1"
        var auth: SteamCloudAuthStore.SavedAuthMaterial? =
            SteamCloudAuthStore.SavedAuthMaterial("userA", "token-v1", "", account.steamId.toString(), 3L)
        val notices = mutableListOf<Triple<Long, Long, String>>()

        val processA = newEngine(
            now = { now },
            epoch = { epoch },
            auth = { auth },
            onRejected = { acc, rev, ep -> notices += Triple(acc.steamId, rev, ep) },
        )
        val processB = newEngine(now = { now }, epoch = { epoch }, auth = { auth })

        processA.recordFailure(
            account = account,
            error = SteamAuthenticationException(5, "InvalidPassword"),
            revision = 3L,
            sessionEpoch = "epoch-1",
        )
        assertEquals(listOf(Triple(account.steamId, 3L, "epoch-1")), notices)

        // Blocked across processes for the rejected revision, even far later in time.
        now += 24L * 60L * 60L * 1_000L
        val blocked = assertThrows(SteamCredentialCircuitOpenException::class.java) {
            processB.checkAllowed(account)
        }
        assertEquals(5, blocked.resultCode)
        // Anonymous logon is unaffected by a credential circuit breaker.
        processB.checkAllowed(null)

        // New credential revision automatically unblocks.
        val updatedAccount = account.copy(refreshToken = "token-v2")
        auth = auth!!.copy(refreshToken = "token-v2", credentialRevision = 4L)
        processB.checkAllowed(updatedAccount)
    }

    @Test
    fun staleEpochOrRevisionCannotOpenCircuitBreaker() {
        var epoch = "epoch-2"
        val auth = SteamCloudAuthStore.SavedAuthMaterial("userA", "token-v2", "", account.steamId.toString(), 4L)
        val notices = mutableListOf<Long>()
        val engine = newEngine(
            epoch = { epoch },
            auth = { auth },
            onRejected = { _, rev, _ -> notices += rev },
        )

        // Old epoch
        engine.recordFailure(account.copy(refreshToken = "token-v2"), SteamAuthenticationException(5, "old"), 4L, "epoch-1")
        // Old revision
        engine.recordFailure(account.copy(refreshToken = "token-v2"), SteamAuthenticationException(5, "old"), 3L, "epoch-2")
        // Old token
        engine.recordFailure(account, SteamAuthenticationException(5, "old"), 4L, "epoch-2")

        assertTrue(notices.isEmpty())
        engine.checkAllowed(account.copy(refreshToken = "token-v2"))
    }

    @Test
    fun clearCredentialRejectionPreservesActiveRateLimitCooldown() {
        var now = 2_000_000L
        val auth = SteamCloudAuthStore.SavedAuthMaterial("userA", "token-v1", "", account.steamId.toString(), 1L)
        val engine = newEngine(now = { now }, auth = { auth })

        engine.recordFailure(account, SteamAuthenticationException(5, "bad token"), 1L, "epoch-1")
        engine.recordFailure(account, SteamAuthenticationException(84, "rate limit"), 1L, "epoch-1")
        engine.clearCredentialRejection()

        // Rate limit stays active until window expires.
        assertThrows(SteamLoginRateLimitCooldownException::class.java) { engine.checkAllowed(account) }
        now += STEAM_LOGIN_RATE_LIMIT_COOLDOWN_MS
        // After rate limit expires, credential circuit was cleared so login is allowed.
        engine.checkAllowed(account)
    }

    @Test
    fun transientNetworkServiceUnavailableAndCancellationDoNotTripGate() {
        val auth = SteamCloudAuthStore.SavedAuthMaterial("userA", "token-v1", "", account.steamId.toString(), 1L)
        val engine = newEngine(auth = { auth })

        engine.recordFailure(account, IOException("socket reset"), 1L, "epoch-1")
        engine.recordFailure(account, SteamAuthenticationException(20, "ServiceUnavailable"), 1L, "epoch-1")
        engine.recordFailure(account, CancellationException("cancelled"), 1L, "epoch-1")

        assertFalse(engine.isBlocked(account))
        assertEquals(0L, engine.remainingRateLimitMillis())
    }

    @Test
    fun concurrentSameJvmEngineInstancesDoNotThrowOverlappingFileLockException() {
        val auth = SteamCloudAuthStore.SavedAuthMaterial("userA", "token-v1", "", account.steamId.toString(), 1L)
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val threads = (1..6).map { idx ->
            Thread {
                try {
                    repeat(20) {
                        val engine = newEngine(auth = { auth })
                        if (idx % 2 == 0) {
                            engine.recordFailure(account, SteamAuthenticationException(STEAM_RESULT_RATE_LIMIT_EXCEEDED, "throttled"))
                        } else {
                            engine.clearForNewLogin()
                        }
                    }
                } catch (error: Throwable) {
                    errors += error
                }
            }.also { it.start() }
        }
        threads.forEach { it.join() }
        assertTrue("Unexpected concurrency errors: $errors", errors.isEmpty())
    }

    private fun newEngine(
        now: () -> Long = { 1_000_000L },
        epoch: () -> String = { "epoch-1" },
        auth: () -> SteamCloudAuthStore.SavedAuthMaterial? = { null },
        onRejected: (SteamAccountSession, Long, String) -> Unit = { _, _, _ -> },
    ): SteamLoginGateEngine = SteamLoginGateEngine(
        stateDir = tempFolder.root,
        clockMs = now,
        readEpoch = epoch,
        readCurrentAuth = auth,
        readPersistedAuth = { expected -> if (expected == epoch()) auth() else null },
        onCredentialRejected = onRejected,
    )
}
