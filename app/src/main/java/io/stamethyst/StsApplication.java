package io.stamethyst;

import android.app.Application;

import io.stamethyst.backend.crash.LauncherCrashReporter;
import io.stamethyst.backend.diag.MemoryDiagnosticsLogger;
import io.stamethyst.backend.feedback.StreamChatPreviewInitializer;
import io.stamethyst.backend.network.AcceleratedRouteLogStore;
import io.stamethyst.backend.presence.GamePresenceReporter;
import io.stamethyst.backend.process.AppProcess;
import io.stamethyst.backend.process.WebViewDataDirectory;
import io.stamethyst.backend.render.ForceHighRefreshRateController;
import io.stamethyst.backend.steamcloud.SteamCloudLegacySensitiveDataCleanup;
import io.stamethyst.backend.steamcloud.SteamCloudSyncRepository;
import io.stamethyst.config.CloudControlConfig;
import io.stamethyst.config.LauncherIconController;
import io.stamethyst.config.LauncherThemeController;
import io.stamethyst.config.SteamGameDirMigration;
import net.kdt.pojavlaunch.MainActivity;

public class StsApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        // The isolated Godot process must not pre-load launcher/JRE native libraries or WebView.
        if (String.valueOf(AppProcess.currentProcessName(this)).endsWith(":minigame")) {
            LauncherCrashReporter.install(getApplicationContext());
            return;
        }
        ForceHighRefreshRateController.install(this);
        WebViewDataDirectory.configure(getApplicationContext());
        LauncherCrashReporter.install(getApplicationContext());
        LauncherCrashReporter.recordLatestLauncherProcessExitIfNeeded(getApplicationContext());
        LauncherThemeController.applySavedThemeMode(getApplicationContext());
        MemoryDiagnosticsLogger.install(getApplicationContext());
        AcceleratedRouteLogStore.install(getApplicationContext());
        MainActivity.init(getApplicationContext());
        if (AppProcess.isDefaultProcess(getApplicationContext())) {
            io.stamethyst.backend.tasks.TaskRuntime.start(getApplicationContext());
            try {
                SteamCloudSyncRepository.recoverOnStartup(getApplicationContext());
            } catch (Exception error) {
                // A running game or damaged journal must not make the launcher crash-loop.
                // Game launch and subsequent cloud operations retry recovery and fail closed.
                android.util.Log.w("SteamCloudRecovery", "Local save recovery deferred", error);
            }
            try {
                SteamGameDirMigration.migrateIfNeeded(getApplicationContext());
            } catch (Exception error) {
                android.util.Log.w("SteamGameDirMigration", "Game directory alignment deferred", error);
            }
            SteamCloudLegacySensitiveDataCleanup.clear(getApplicationContext());
            LauncherIconController.applySavedIconMode(getApplicationContext());
            StreamChatPreviewInitializer.initialize(getApplicationContext());
            CloudControlConfig.refreshOnAppStart(getApplicationContext());
            GamePresenceReporter.install(this);
        }
    }

    @Override
    public void onLowMemory() {
        super.onLowMemory();
        MemoryDiagnosticsLogger.logLowMemory(getApplicationContext(), "application");
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        MemoryDiagnosticsLogger.logTrimMemory(
                getApplicationContext(),
                "application",
                level
        );
    }
}
