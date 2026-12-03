package io.stamethyst.backend.diag

import android.app.Service
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class DiagnosticsServiceLifecycleTest {
    @Test
    fun diagnosticsProcessServiceExposesNonNullBinder() {
        val service = DiagnosticsProcessService()
        assertNotNull(service.onBind(null))
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(null, 0, 1))
    }

    @Test
    fun logcatCaptureServicesReturnNotStickyForNullIntent() {
        val gameLogcat = LogcatCaptureService()
        val launcherLogcat = LauncherLogcatCaptureService()
        assertEquals(Service.START_NOT_STICKY, gameLogcat.onStartCommand(null, 0, 1))
        assertEquals(Service.START_NOT_STICKY, launcherLogcat.onStartCommand(null, 0, 1))
    }
}
