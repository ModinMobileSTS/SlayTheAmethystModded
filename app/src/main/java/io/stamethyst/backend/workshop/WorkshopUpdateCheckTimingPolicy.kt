package io.stamethyst.backend.workshop

internal fun isWorkshopUpdateCheckDue(
    lastCheckedAtMs: Long,
    nowMs: Long,
    checkIntervalMs: Long,
    startupDeferredUntilMs: Long = 0L,
): Boolean {
    if (startupDeferredUntilMs > 0L && nowMs < startupDeferredUntilMs) {
        return false
    }
    return lastCheckedAtMs <= 0L || nowMs < lastCheckedAtMs || nowMs - lastCheckedAtMs >= checkIntervalMs
}

internal fun workshopUpdateCheckInitialDelayMs(
    lastCheckedAtMs: Long,
    nowMs: Long,
    checkIntervalMs: Long,
    appStartDelayMs: Long,
): Long {
    return if (isWorkshopUpdateCheckDue(lastCheckedAtMs, nowMs, checkIntervalMs)) {
        appStartDelayMs
    } else {
        0L
    }
}
