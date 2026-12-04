package io.stamethyst.compatmod.save;

import com.evacipated.cardcrawl.modthespire.lib.LineFinder;
import com.evacipated.cardcrawl.modthespire.lib.Matcher;
import com.evacipated.cardcrawl.modthespire.lib.SpireInsertLocator;
import com.evacipated.cardcrawl.modthespire.lib.SpireInsertPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireInstrumentPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.helpers.EventHelper;
import com.megacrit.cardcrawl.random.Random;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.rooms.EventRoom;
import com.megacrit.cardcrawl.saveAndContinue.SaveAndContinue;
import com.megacrit.cardcrawl.saveAndContinue.SaveFile;

import java.util.Collections;

import javassist.CannotCompileException;
import javassist.CtBehavior;
import javassist.expr.ExprEditor;
import javassist.expr.MethodCall;

public final class EventRoomPostCombatSeedPatches {
    private EventRoomPostCombatSeedPatches() {
    }

    @SpirePatch2(
        clz = AbstractRoom.class,
        method = "update"
    )
    public static class AbstractRoomPostCombatSavePatch {
        @SpireInstrumentPatch
        public static ExprEditor Instrument() {
            return new ExprEditor() {
                @Override
                public void edit(MethodCall call) throws CannotCompileException {
                    if (!SaveAndContinue.class.getName().equals(call.getClassName())) {
                        return;
                    }
                    if (!"save".equals(call.getMethodName())) {
                        return;
                    }
                    call.replace(
                        "{ "
                            + EventRoomPostCombatSeedPatches.class.getName()
                            + ".adjustPostCombatSaveFile("
                            + "(com.megacrit.cardcrawl.rooms.AbstractRoom)this, "
                            + "(com.megacrit.cardcrawl.saveAndContinue.SaveFile)$1"
                            + "); "
                            + "$proceed($$); "
                            + "}"
                    );
                }
            };
        }
    }

    @SpirePatch2(
        clz = AbstractDungeon.class,
        method = "nextRoomTransition",
        paramtypez = {SaveFile.class}
    )
    public static class NextRoomTransitionReplayEventRngPatch {
        @SpireInsertPatch(
            locator = AfterEventRollBranchLocator.class,
            localvars = {"eventRngDuplicate", "isLoadingCompletedEvent"}
        )
        public static void Insert(Random eventRngDuplicate, boolean isLoadingCompletedEvent) {
            if (EventRoomPostCombatSeedSaveField.consumeRewoundReplay(
                isLoadingCompletedEvent,
                CardCrawlGame.loadingSave
            ) && eventRngDuplicate != null) {
                AbstractDungeon.eventRng = eventRngDuplicate;
            }
        }
    }

    public static void adjustPostCombatSaveFile(AbstractRoom room, SaveFile saveFile) {
        if (room == null || saveFile == null) {
            return;
        }
        if (EventRoomPostCombatSeedState.shouldRewindPostCombatEventSeed(
            saveFile.post_combat,
            room instanceof EventRoom,
            room.combatEvent,
            saveFile.event_seed_count
        )) {
            saveFile.event_seed_count--;
        }
    }

    private static class AfterEventRollBranchLocator extends SpireInsertLocator {
        @Override
        public int[] Locate(CtBehavior method) throws Exception {
            Matcher eventRollMatcher = new Matcher.MethodCallMatcher(EventHelper.class, "roll");
            Matcher mapSymbolMatcher = new Matcher.MethodCallMatcher(AbstractRoom.class, "getMapSymbol");
            return LineFinder.findInOrder(
                method,
                Collections.singletonList(eventRollMatcher),
                mapSymbolMatcher
            );
        }
    }
}
