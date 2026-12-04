package io.stamethyst.compatmod.save;

import com.evacipated.cardcrawl.modthespire.lib.ByRef;
import com.evacipated.cardcrawl.modthespire.lib.LineFinder;
import com.evacipated.cardcrawl.modthespire.lib.Matcher;
import com.evacipated.cardcrawl.modthespire.lib.SpireInsertLocator;
import com.evacipated.cardcrawl.modthespire.lib.SpireInsertPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireInstrumentPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.megacrit.cardcrawl.characters.AbstractPlayer;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.helpers.EventHelper;
import com.megacrit.cardcrawl.random.Random;
import com.megacrit.cardcrawl.relics.AbstractRelic;

import javassist.CannotCompileException;
import javassist.CtBehavior;
import javassist.expr.ExprEditor;
import javassist.expr.MethodCall;

public final class TinyChestPostCombatReplayPatches {
    private static final String TINY_CHEST_ID = "Tiny Chest";
    private static final String MIMIC_INFESTATION_ID = "MimicInfestation";

    private TinyChestPostCombatReplayPatches() {
    }

    @SpirePatch2(
        clz = EventHelper.class,
        method = "roll",
        paramtypez = {Random.class}
    )
    public static class RestoreMimicForceChestPatch {
        @SpireInsertPatch(locator = TinyChestCheckLocator.class, localvars = {"forceChest"})
        public static void Insert(@ByRef boolean[] forceChest) {
            if (shouldForceChestOnPostCombatReplay()) {
                forceChest[0] = true;
            }
        }
    }

    @SpirePatch2(
        clz = EventHelper.class,
        method = "roll",
        paramtypez = {Random.class}
    )
    public static class SkipTinyChestIncrementPatch {
        @SpireInstrumentPatch
        public static ExprEditor Instrument() {
            return new ExprEditor() {
                @Override
                public void edit(MethodCall call) throws CannotCompileException {
                    if (!AbstractPlayer.class.getName().equals(call.getClassName())) {
                        return;
                    }
                    if (!"hasRelic".equals(call.getMethodName())) {
                        return;
                    }
                    call.replace(
                        "{ $_ = "
                            + TinyChestPostCombatReplayPatches.class.getName()
                            + ".hasRelicForEventRoll("
                            + "(com.megacrit.cardcrawl.characters.AbstractPlayer)$0, "
                            + "(java.lang.String)$1"
                            + "); }"
                    );
                }
            };
        }
    }

    public static boolean hasRelicForEventRoll(AbstractPlayer player, String relicId) {
        if (player == null) {
            return false;
        }
        if (TINY_CHEST_ID.equals(relicId) && isPostCombatSaveReplay()) {
            return false;
        }
        return player.hasRelic(relicId);
    }

    private static boolean isPostCombatSaveReplay() {
        return TinyChestPostCombatReplayState.isPostCombatSaveReplay(
            CardCrawlGame.loadingSave,
            CardCrawlGame.saveFile != null && CardCrawlGame.saveFile.post_combat
        );
    }

    private static boolean shouldForceChestOnPostCombatReplay() {
        AbstractPlayer player = AbstractDungeon.player;
        if (player == null) {
            return false;
        }
        AbstractRelic tinyChest = player.hasRelic(TINY_CHEST_ID)
            ? player.getRelic(TINY_CHEST_ID)
            : null;
        return TinyChestPostCombatReplayState.shouldForceChestOnPostCombatReplay(
            CardCrawlGame.loadingSave,
            CardCrawlGame.saveFile != null && CardCrawlGame.saveFile.post_combat,
            tinyChest != null,
            tinyChest != null ? tinyChest.counter : -1,
            Settings.isEndless,
            player.hasBlight(MIMIC_INFESTATION_ID)
        );
    }

    private static class TinyChestCheckLocator extends SpireInsertLocator {
        @Override
        public int[] Locate(CtBehavior method) throws Exception {
            Matcher matcher = new Matcher.MethodCallMatcher(AbstractPlayer.class, "hasRelic");
            return LineFinder.findInOrder(method, matcher);
        }
    }
}
