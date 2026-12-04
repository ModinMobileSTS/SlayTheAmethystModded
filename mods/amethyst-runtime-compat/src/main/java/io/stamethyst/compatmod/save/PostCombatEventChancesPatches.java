package io.stamethyst.compatmod.save;

import com.evacipated.cardcrawl.modthespire.lib.SpireInstrumentPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.helpers.EventHelper;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.rooms.EventRoom;
import com.megacrit.cardcrawl.saveAndContinue.SaveFile;

import java.util.ArrayList;

import javassist.CannotCompileException;
import javassist.expr.ExprEditor;
import javassist.expr.MethodCall;

public final class PostCombatEventChancesPatches {
    private PostCombatEventChancesPatches() {
    }

    @SpirePatch2(
        clz = SaveFile.class,
        method = "<ctor>",
        paramtypez = {SaveFile.SaveType.class}
    )
    public static class SaveFilePostCombatEventChancesPatch {
        @SpireInstrumentPatch
        public static ExprEditor Instrument() {
            return new ExprEditor() {
                @Override
                public void edit(MethodCall call) throws CannotCompileException {
                    if (!EventHelper.class.getName().equals(call.getClassName())) {
                        return;
                    }
                    if (!"getChancesPreRoll".equals(call.getMethodName())) {
                        return;
                    }
                    call.replace(
                        "{ $_ = "
                            + PostCombatEventChancesPatches.class.getName()
                            + ".resolvePostCombatEventChances(); }"
                    );
                }
            };
        }
    }

    public static ArrayList<Float> resolvePostCombatEventChances() {
        AbstractRoom currentRoom = AbstractDungeon.getCurrRoom();
        boolean usePreRoll = shouldUsePreRollChances(
            currentRoom != null,
            currentRoom instanceof EventRoom,
            currentRoom != null && currentRoom.combatEvent
        );
        if (usePreRoll) {
            return EventHelper.getChancesPreRoll();
        }
        return EventHelper.getChances();
    }

    static boolean shouldUsePreRollChances(
        boolean hasRoom,
        boolean isEventRoom,
        boolean isCombatEvent
    ) {
        return hasRoom && (isEventRoom || isCombatEvent);
    }
}
