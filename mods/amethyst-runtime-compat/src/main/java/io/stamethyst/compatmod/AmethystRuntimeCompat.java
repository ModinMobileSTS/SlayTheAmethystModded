package io.stamethyst.compatmod;

import com.evacipated.cardcrawl.modthespire.lib.SpireInitializer;

import io.stamethyst.compatmod.autoplay.AutoplayConfig;
import io.stamethyst.compatmod.autoplay.AutoplayLog;
import io.stamethyst.compatmod.achievement.AchievementBridge;
import io.stamethyst.compatmod.audio.JavaSoundBootstrap;
import io.stamethyst.compatmod.presence.RichPresenceBridge;
import io.stamethyst.compatmod.core.CompatRuntimeState;
import io.stamethyst.compatmod.diagnostics.RuntimeMemoryDiagnostics;
import io.stamethyst.compatmod.save.EventRollPriorRoomSaveField;
import io.stamethyst.compatmod.save.EventRoomPostCombatSeedSaveField;
import io.stamethyst.compatmod.save.ShrineListSaveField;

@SpireInitializer
public class AmethystRuntimeCompat {
    public static void initialize() {
        JavaSoundBootstrap.initialize();
        AchievementBridge.initialize();
        RichPresenceBridge.initialize();
        ShrineListSaveField.initialize();
        EventRollPriorRoomSaveField.initialize();
        EventRoomPostCombatSeedSaveField.initialize();
        CompatRuntimeState.logStartupConfiguration();
        RuntimeMemoryDiagnostics.logStartupConfiguration();
        if (AutoplayConfig.isEnabled()) {
            AutoplayLog.info(
                "autoplay configured tickIntervalMs=" + AutoplayConfig.getTickIntervalMs()
                    + " debugLog=" + AutoplayConfig.isDebugLogEnabled()
            );
        }
    }
}
