package top.apricityx.workshop.steam.protocol

const val STEAM_RESULT_RATE_LIMIT_EXCEEDED = 84
const val STEAM_RESULT_ACCOUNT_LOGIN_DENIED_THROTTLE = 87

private val CREDENTIAL_REJECTION_RESULT_CODES = setOf(
    5,   // InvalidPassword (ClientLogon using a refresh token)
    27,  // Expired
    106, // InvalidSignature
    109, // ExpiredLoginAuthCode
)

private val RATE_LIMIT_RESULT_CODES = setOf(
    STEAM_RESULT_RATE_LIMIT_EXCEEDED,
    STEAM_RESULT_ACCOUNT_LOGIN_DENIED_THROTTLE,
)

private val TERMINAL_CM_AUTH_RESULT_CODES = CREDENTIAL_REJECTION_RESULT_CODES + RATE_LIMIT_RESULT_CODES + setOf(
    14, // InvalidName
    15, // AccessDenied
    18, // AccountNotFound
    43, // AccountDisabled
    63, // AccountLogonDenied
    65, // InvalidLoginAuthCode
    66, // AccountLogonDeniedNoMail
    73, // AccountLockedDown
    74, // AccountLogonDeniedVerifiedEmailRequired
    85, // AccountLoginDeniedNeedTwoFactor
    88, // TwoFactorCodeMismatch
)

private fun Throwable.causeSequence(limit: Int = 12): Sequence<Throwable> =
    generateSequence(this) { current -> current.cause?.takeUnless { it === current } }.take(limit)

/**
 * Only an explicit ClientLogon credential rejection warrants a re-login suggestion.
 * A failed connection, rate limit, routing failure or generic AccessDenied does not
 * establish that the saved refresh token is invalid. Do not match exception text.
 */
fun Throwable.isSteamCmCredentialRejection(): Boolean =
    this is SteamAuthenticationException && resultCode in CREDENTIAL_REJECTION_RESULT_CODES

fun Throwable.isSteamCmCredentialRejectionInCauseChain(): Boolean =
    causeSequence().any(Throwable::isSteamCmCredentialRejection)

fun Throwable.steamLoginRateLimitResultCode(): Int? =
    causeSequence().firstNotNullOfOrNull { current ->
        when {
            current is SteamLoginRateLimitCooldownException -> current.resultCode
            current is SteamAuthenticationException && current.resultCode in RATE_LIMIT_RESULT_CODES -> current.resultCode
            current is SteamServiceMethodException && current.resultCode in RATE_LIMIT_RESULT_CODES -> current.resultCode
            else -> null
        }
    }

fun Throwable.isSteamLoginRateLimited(): Boolean = steamLoginRateLimitResultCode() != null

fun Throwable.isSteamLoginGateBlocked(): Boolean =
    causeSequence().any { current ->
        current is SteamLoginRateLimitCooldownException || current is SteamCredentialCircuitOpenException
    }

/**
 * True when retrying CM logon in the background would either keep hitting invalid/denied
 * credentials or reset Steam's login rate-limit window. Transient service unavailability
 * (EResult=20) and generic Fail (EResult=2) remain retryable.
 */
fun Throwable.isSteamCmTerminalAuthFailure(): Boolean =
    isSteamLoginRateLimited() || causeSequence().any { current ->
        current is SteamAuthenticationException && current.resultCode in TERMINAL_CM_AUTH_RESULT_CODES
    }
