package io.stamethyst.compatmod.compatibility;

import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.integrations.steam.SSCallback;
import com.megacrit.cardcrawl.integrations.steam.SteamIntegration;

import org.junit.After;
import org.junit.Test;

import java.lang.reflect.Field;
import java.util.Queue;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ModdedLeaderboardCompatPatchesTest {
    private boolean prevDev;
    private boolean prevModded;
    private boolean savedSettings;

    @After
    public void restoreStaticState() throws Exception {
        if (savedSettings) {
            Settings.isDev = prevDev;
            Settings.isModded = prevModded;
            savedSettings = false;
        }
        Field taskField = SteamIntegration.class.getDeclaredField("task");
        taskField.setAccessible(true);
        taskField.set(null, null);

        Field uploadingField = SteamIntegration.class.getDeclaredField("isUploadingScore");
        uploadingField.setAccessible(true);
        uploadingField.setBoolean(null, false);

        Field queueField = SteamIntegration.class.getDeclaredField("statsToUpload");
        queueField.setAccessible(true);
        Queue<?> queue = (Queue<?>) queueField.get(null);
        if (queue != null) {
            queue.clear();
        }
    }

    @Test
    public void dailyRunKeepsVanillaCharacterAndSanitizesNullCustomCharacter() {
        assertEquals(
            "IRONCLAD",
            ModdedLeaderboardCompatPatches.resolveUploadScoreCharacter(true, "IRONCLAD")
        );
        assertEquals(
            "",
            ModdedLeaderboardCompatPatches.resolveUploadScoreCharacter(true, null)
        );
    }

    @Test
    public void standardRunAllowsVanillaCharacterAndSkipsBlankOrNullCustomCharacter() {
        assertEquals(
            "SILENT",
            ModdedLeaderboardCompatPatches.resolveUploadScoreCharacter(false, "SILENT")
        );
        assertNull(ModdedLeaderboardCompatPatches.resolveUploadScoreCharacter(false, null));
        assertNull(ModdedLeaderboardCompatPatches.resolveUploadScoreCharacter(false, ""));
        assertNull(ModdedLeaderboardCompatPatches.resolveUploadScoreCharacter(false, "   "));
    }

    @Test
    public void winStreakUploadAllowsVanillaKeysAndSkipsMissingCustomCharacterKeys() {
        assertFalse(
            ModdedLeaderboardCompatPatches.shouldSkipWinStreakLeaderboardUpload(
                "IRONCLAD",
                "IRONCLAD_CONSECUTIVE_WINS"
            )
        );
        assertTrue(
            ModdedLeaderboardCompatPatches.shouldSkipWinStreakLeaderboardUpload(
                null,
                "MY_CUSTOM_CHAR_CONSECUTIVE_WINS"
            )
        );
        assertTrue(
            ModdedLeaderboardCompatPatches.shouldSkipWinStreakLeaderboardUpload(
                "IRONCLAD",
                "   "
            )
        );
        assertTrue(ModdedLeaderboardCompatPatches.shouldSkipWinStreakLeaderboardUpload(null));
    }

    @Test
    public void failedFindCallbackReleasesStuckUploadFlagForUploadTasksOnly() throws Exception {
        SSCallback callback = newDryRunCallback();
        Field taskField = SteamIntegration.class.getDeclaredField("task");
        taskField.setAccessible(true);
        Field uploadingField = SteamIntegration.class.getDeclaredField("isUploadingScore");
        uploadingField.setAccessible(true);

        Class<?> taskEnumClass = Class.forName(
            "com.megacrit.cardcrawl.integrations.steam.SteamIntegration$LeaderboardTask"
        );
        @SuppressWarnings({"unchecked", "rawtypes"})
        Object uploadTask = Enum.valueOf((Class<Enum>) taskEnumClass, "UPLOAD");
        @SuppressWarnings({"unchecked", "rawtypes"})
        Object uploadDailyTask = Enum.valueOf((Class<Enum>) taskEnumClass, "UPLOAD_DAILY");
        @SuppressWarnings({"unchecked", "rawtypes"})
        Object retrieveDailyTask = Enum.valueOf((Class<Enum>) taskEnumClass, "RETRIEVE_DAILY");

        // UPLOAD task with upload in flight -> released
        taskField.set(null, uploadTask);
        uploadingField.setBoolean(null, true);
        assertTrue(ModdedLeaderboardCompatPatches.releaseFailedUploadFindCallback(callback));
        assertFalse(uploadingField.getBoolean(null));

        // UPLOAD_DAILY task with upload in flight -> released
        taskField.set(null, uploadDailyTask);
        uploadingField.setBoolean(null, true);
        assertTrue(ModdedLeaderboardCompatPatches.releaseFailedUploadFindCallback(callback));
        assertFalse(uploadingField.getBoolean(null));

        // UPLOAD task when not currently uploading -> no-op
        taskField.set(null, uploadTask);
        uploadingField.setBoolean(null, false);
        assertFalse(ModdedLeaderboardCompatPatches.releaseFailedUploadFindCallback(callback));

        // RETRIEVE_DAILY task -> never touches upload state
        taskField.set(null, retrieveDailyTask);
        uploadingField.setBoolean(null, true);
        assertFalse(ModdedLeaderboardCompatPatches.releaseFailedUploadFindCallback(callback));
        assertTrue(uploadingField.getBoolean(null));
    }

    private SSCallback newDryRunCallback() {
        prevDev = Settings.isDev;
        prevModded = Settings.isModded;
        savedSettings = true;
        // SteamIntegration skips SteamAPI.loadLibraries()/init() when isDev && !isModded.
        Settings.isDev = true;
        Settings.isModded = false;
        SteamIntegration integration = new SteamIntegration();
        return new SSCallback(integration);
    }
}
