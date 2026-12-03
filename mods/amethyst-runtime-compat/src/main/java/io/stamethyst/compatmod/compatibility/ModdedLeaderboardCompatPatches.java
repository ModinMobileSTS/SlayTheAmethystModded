package io.stamethyst.compatmod.compatibility;

import com.codedisaster.steamworks.SteamLeaderboardHandle;
import com.evacipated.cardcrawl.modthespire.lib.ByRef;
import com.evacipated.cardcrawl.modthespire.lib.SpireInstrumentPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.evacipated.cardcrawl.modthespire.lib.SpirePostfixPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePrefixPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireReturn;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.events.beyond.SpireHeart;
import com.megacrit.cardcrawl.integrations.steam.SSCallback;
import com.megacrit.cardcrawl.integrations.steam.SteamIntegration;
import com.megacrit.cardcrawl.screens.GameOverScreen;
import javassist.CannotCompileException;
import javassist.expr.ExprEditor;
import javassist.expr.FieldAccess;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Keeps vanilla leaderboard uploads and local highest-score tracking active under MTS
 * (`Settings.isModded == true`) while safely guarding modded characters that have no
 * vanilla Steam leaderboard keys.
 */
public final class ModdedLeaderboardCompatPatches {
    private static final String TASK_UPLOAD = "UPLOAD";
    private static final String TASK_UPLOAD_DAILY = "UPLOAD_DAILY";

    private static volatile boolean reflectionInitialized;
    private static Field ssCallbackSteamIntegrationField;
    private static Field steamIntegrationTaskField;
    private static Field steamIntegrationIsUploadingField;
    private static Method steamIntegrationDidCompleteCallbackMethod;

    private ModdedLeaderboardCompatPatches() {
    }

    @SpirePatch2(clz = GameOverScreen.class, method = "canUploadLeaderboards")
    public static class CanUploadLeaderboardsPatch {
        @SpireInstrumentPatch
        public static ExprEditor Instrument() {
            return new ExprEditor() {
                @Override
                public void edit(FieldAccess access) throws CannotCompileException {
                    if (access.isReader()
                        && Settings.class.getName().equals(access.getClassName())
                        && "isModded".equals(access.getFieldName())) {
                        access.replace("{ $_ = false; }");
                    }
                }
            };
        }
    }

    @SpirePatch2(
        clz = GameOverScreen.class,
        method = "uploadScoreHelper",
        paramtypez = {String.class}
    )
    public static class UploadScoreHelperCharacterGuardPatch {
        @SpirePrefixPatch
        public static SpireReturn<Void> Prefix(@ByRef String[] characterString) {
            String rawCharacter = (characterString != null && characterString.length > 0)
                ? characterString[0]
                : null;
            String resolved = resolveUploadScoreCharacter(Settings.isDailyRun, rawCharacter);
            if (resolved == null) {
                return SpireReturn.Return(null);
            }
            if (characterString != null && characterString.length > 0) {
                characterString[0] = resolved;
            }
            return SpireReturn.Continue();
        }
    }

    @SpirePatch2(clz = SpireHeart.class, method = SpirePatch.CONSTRUCTOR)
    public static class SpireHeartWinStreakUploadPatch {
        @SpireInstrumentPatch
        public static ExprEditor Instrument() {
            return new ExprEditor() {
                @Override
                public void edit(FieldAccess access) throws CannotCompileException {
                    if (access.isReader()
                        && Settings.class.getName().equals(access.getClassName())
                        && "isModded".equals(access.getFieldName())) {
                        access.replace(
                            "{ $_ = " + ModdedLeaderboardCompatPatches.class.getName()
                                + ".shouldSkipWinStreakLeaderboardUpload(); }"
                        );
                    }
                }
            };
        }
    }

    @SpirePatch2(
        clz = SSCallback.class,
        method = "onLeaderboardFindResult",
        paramtypez = {SteamLeaderboardHandle.class, boolean.class}
    )
    public static class LeaderboardFindFailureRecoveryPatch {
        @SpirePostfixPatch
        public static void Postfix(SSCallback __instance, boolean found) {
            if (!found) {
                releaseFailedUploadFindCallback(__instance);
            }
        }
    }

    /**
     * Resolves the leaderboard character string passed to {@code GameOverScreen.uploadScoreHelper}.
     *
     * <p>For daily runs, a {@code null} character name (such as BaseMod {@code CustomPlayer}) is
     * sanitized to {@code ""} so vanilla's unused {@code new StringBuilder(characterString)} does
     * not throw a {@code NullPointerException} before uploading {@code DAILY_<date>}.
     *
     * <p>For non-daily runs, returns {@code null} when the character has no leaderboard name so
     * {@code uploadScoreHelper} returns early without crashing or querying nonexistent Steam
     * leaderboards, while allowing {@code uploadToSteamLeaderboards()} to continue updating local
     * {@code StatsScreen.updateHighestScore(score)}.
     */
    static String resolveUploadScoreCharacter(boolean isDailyRun, String characterString) {
        if (isDailyRun) {
            return characterString == null ? "" : characterString;
        }
        return hasNonBlankText(characterString) ? characterString : null;
    }

    /**
     * Used inside {@code SpireHeart.<init>()} in place of {@code Settings.isModded}.
     *
     * <p>Returns {@code false} (allow upload) when the active player defines both a leaderboard
     * character name and a win-streak leaderboard key (all vanilla characters), and {@code true}
     * (skip upload) for modded characters without a leaderboard character name so nonexistent
     * Steam leaderboards are not queried.
     */
    public static boolean shouldSkipWinStreakLeaderboardUpload() {
        return shouldSkipWinStreakLeaderboardUpload(AbstractDungeon.player);
    }

    static boolean shouldSkipWinStreakLeaderboardUpload(AbstractPlayer player) {
        if (player == null) {
            return true;
        }
        return shouldSkipWinStreakLeaderboardUpload(
            player.getLeaderboardCharacterName(),
            player.getLeaderboardWinStreakKey()
        );
    }

    static boolean shouldSkipWinStreakLeaderboardUpload(
        String leaderboardCharacterName,
        String leaderboardWinStreakKey
    ) {
        return !hasNonBlankText(leaderboardCharacterName) || !hasNonBlankText(leaderboardWinStreakKey);
    }

    static boolean releaseFailedUploadFindCallback(Object callbackInstance) {
        if (callbackInstance == null) {
            return false;
        }
        ensureSteamReflectionInitialized();
        if (ssCallbackSteamIntegrationField == null
            || steamIntegrationTaskField == null
            || steamIntegrationIsUploadingField == null
            || steamIntegrationDidCompleteCallbackMethod == null) {
            return false;
        }
        try {
            Object task = steamIntegrationTaskField.get(null);
            if (!isUploadLeaderboardTask(task)) {
                return false;
            }
            if (!steamIntegrationIsUploadingField.getBoolean(null)) {
                return false;
            }
            Object integration = ssCallbackSteamIntegrationField.get(callbackInstance);
            if (integration == null) {
                return false;
            }
            steamIntegrationDidCompleteCallbackMethod.invoke(integration, Boolean.FALSE);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean isUploadLeaderboardTask(Object task) {
        if (!(task instanceof Enum<?>)) {
            return false;
        }
        String name = ((Enum<?>) task).name();
        return TASK_UPLOAD.equals(name) || TASK_UPLOAD_DAILY.equals(name);
    }

    private static boolean hasNonBlankText(String value) {
        return value != null && !value.trim().isEmpty();
    }

    private static void ensureSteamReflectionInitialized() {
        if (reflectionInitialized) {
            return;
        }
        synchronized (ModdedLeaderboardCompatPatches.class) {
            if (reflectionInitialized) {
                return;
            }
            try {
                Field integrationField = SSCallback.class.getDeclaredField("steamIntegration");
                integrationField.setAccessible(true);

                Field taskField = SteamIntegration.class.getDeclaredField("task");
                taskField.setAccessible(true);

                Field uploadingField = SteamIntegration.class.getDeclaredField("isUploadingScore");
                uploadingField.setAccessible(true);

                Method didCompleteMethod = SteamIntegration.class.getDeclaredMethod(
                    "didCompleteCallback",
                    boolean.class
                );
                didCompleteMethod.setAccessible(true);

                ssCallbackSteamIntegrationField = integrationField;
                steamIntegrationTaskField = taskField;
                steamIntegrationIsUploadingField = uploadingField;
                steamIntegrationDidCompleteCallbackMethod = didCompleteMethod;
            } catch (Throwable ignored) {
                ssCallbackSteamIntegrationField = null;
                steamIntegrationTaskField = null;
                steamIntegrationIsUploadingField = null;
                steamIntegrationDidCompleteCallbackMethod = null;
            } finally {
                reflectionInitialized = true;
            }
        }
    }
}
