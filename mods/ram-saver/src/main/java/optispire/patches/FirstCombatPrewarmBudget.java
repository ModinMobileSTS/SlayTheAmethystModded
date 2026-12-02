package optispire.patches;

import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.evacipated.cardcrawl.modthespire.lib.SpirePrefixPatch;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.rooms.MonsterRoom;
import com.megacrit.cardcrawl.saveAndContinue.SaveFile;

/** One main-thread prewarm step followed by two clean updates across all prewarm patches. */
final class FirstCombatPrewarmBudget {
    private static final long RECHECK_WINDOW_NANOS = 5_000_000_000L;
    static final long COMBAT_READY_GRACE_NANOS = 8_000_000_000L;
    private static final int STEP_COOLDOWN_FRAMES = 3;
    private static boolean claimed;
    private static boolean stopped;
    private static int cooldownFrames;
    private static long gameplayStarted = -1L;
    private static long stoppedAtNanos = -1L;
    private static boolean readyDrained;
    private static int texturePass = -1;

    private FirstCombatPrewarmBudget() { }

    @SpirePatch2(clz = CardCrawlGame.class, method = "update")
    public static class UpdatePatch {
        @SpirePrefixPatch
        public static void Prefix() {
            try {
                boolean gameplay = CardCrawlGame.mode == CardCrawlGame.GameMode.GAMEPLAY;
                AbstractRoom room = gameplay ? AbstractDungeon.getCurrRoom() : null;
                beginFrame(System.nanoTime(), gameplay,
                        room != null && room.phase == AbstractRoom.RoomPhase.COMBAT);
            }
            catch (RuntimeException ignored) {
                // The update hook also runs while the dungeon is being initialized.
                // Prewarming must never make the render loop fail during that window.
                claimed = false;
                texturePass = -1;
            }
            // Give visible READY pages first claim. A speculative job can be waiting for
            // the staging bytes they hold, so giving prewarm first claim could starve both.
            if (optispire.RamSaverFeatures.ASYNC_CARD_ART && com.badlogic.gdx.Gdx.gl20 != null)
                AsyncCardPortraits.finishVisible(com.badlogic.gdx.Gdx.graphics.getFrameId());
            // Warm universal combat atlases (vfx, powers, cardui) before lower-impact UI micro-assets.
            CombatTexturePrewarm.prewarmPriorityCoreDuringNonCombat();
        }
    }

    @SpirePatch2(clz = AbstractDungeon.class, method = "nextRoomTransition", paramtypez = {SaveFile.class})
    public static class TransitionPatch {
        @SpirePrefixPatch
        public static void Prefix() {
            if (AbstractDungeon.nextRoom != null && AbstractDungeon.nextRoom.room instanceof MonsterRoom) {
                stopped = true;
                if (stoppedAtNanos == -1L) stoppedAtNanos = System.nanoTime();
                // Cancel only pending work; keep already-READY buffers for the opening combat frames.
                optispire.TextureDecodeService.cancelPendingScope(optispire.TextureDecodeService.FIRST_COMBAT);
                texturePass = -1;
            }
        }
    }

    static void beginFrame(long now, boolean gameplay, boolean combat) {
        claimed = false;
        if (cooldownFrames > 0) cooldownFrames--;
        if (!stopped && !combat) {
            stoppedAtNanos = -1L;
            readyDrained = false;
        }
        stopped |= combat;
        if (stopped) {
            if (stoppedAtNanos == -1L) stoppedAtNanos = now;
            if (!readyDrained) {
                if (now - stoppedAtNanos >= COMBAT_READY_GRACE_NANOS) {
                    readyDrained = true;
                    optispire.TextureDecodeService.cancelScope(optispire.TextureDecodeService.FIRST_COMBAT);
                } else {
                    optispire.TextureDecodeService.cancelPendingScope(optispire.TextureDecodeService.FIRST_COMBAT);
                }
            }
        }
        if (gameplay && gameplayStarted == -1L) gameplayStarted = now;
        // Completion means an attempt, not permanent residency. Recheck only once near run start.
        texturePass = stopped ? -1 : gameplay
                ? (now - gameplayStarted < RECHECK_WINDOW_NANOS ? 1 : -1)
                : (gameplayStarted == -1L ? 0 : -1);
        if (!stopped && texturePass < 0) {
            if (gameplayStarted != -1L && now - gameplayStarted >= RECHECK_WINDOW_NANOS + COMBAT_READY_GRACE_NANOS) {
                optispire.TextureDecodeService.cancelScope(optispire.TextureDecodeService.FIRST_COMBAT);
            } else {
                optispire.TextureDecodeService.cancelPendingScope(optispire.TextureDecodeService.FIRST_COMBAT);
            }
        }
    }

    static int texturePass() {
        return texturePass;
    }

    static boolean tryStep() {
        return !stopped && tryTextureStep();
    }

    /** Run-owned card textures keep using this cadence after first-combat warmup has stopped. */
    static boolean tryTextureStep() {
        if (claimed || cooldownFrames > 0) return false;
        claimed = true;
        cooldownFrames = STEP_COOLDOWN_FRAMES;
        return true;
    }

    static boolean canTextureStep() {
        return !claimed && cooldownFrames == 0;
    }

    /** Claim only the current frame for a bounded small-texture upload batch (no multi-frame cooldown). */
    static boolean trySmallTextureStep() {
        if (claimed || cooldownFrames > 0) return false;
        claimed = true;
        return true;
    }

    /** Apply the full two-clean-updates cooldown when a small batch hits its time budget. */
    static void escalateToFullCooldown() {
        claimed = true;
        if (cooldownFrames < STEP_COOLDOWN_FRAMES) cooldownFrames = STEP_COOLDOWN_FRAMES;
    }
}
