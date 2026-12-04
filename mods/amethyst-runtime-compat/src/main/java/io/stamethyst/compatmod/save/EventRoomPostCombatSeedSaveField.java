package io.stamethyst.compatmod.save;

import basemod.BaseMod;
import basemod.abstracts.CustomSavable;

import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.evacipated.cardcrawl.modthespire.lib.SpirePrefixPatch;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import com.megacrit.cardcrawl.rooms.EventRoom;
import com.megacrit.cardcrawl.saveAndContinue.SaveFile;

public final class EventRoomPostCombatSeedSaveField implements CustomSavable<Boolean> {
    private static final String SAVE_KEY = "amethystruntimecompat:event_room_post_combat_seed_rewound_v1";
    private static final EventRoomPostCombatSeedState STATE = new EventRoomPostCombatSeedState();
    private static final EventRoomPostCombatSeedSaveField INSTANCE = new EventRoomPostCombatSeedSaveField();
    private static SaveFile.SaveType activeSaveType;

    private EventRoomPostCombatSeedSaveField() {
    }

    public static void initialize() {
        BaseMod.addSaveField(SAVE_KEY, INSTANCE);
    }

    @Override
    public Boolean onSave() {
        AbstractRoom currentRoom = AbstractDungeon.getCurrRoom();
        int eventSeedCount = AbstractDungeon.eventRng != null ? AbstractDungeon.eventRng.counter : 0;
        boolean rewound = EventRoomPostCombatSeedState.shouldRewindPostCombatEventSeed(
            activeSaveType == SaveFile.SaveType.POST_COMBAT,
            currentRoom instanceof EventRoom,
            currentRoom != null && currentRoom.combatEvent,
            eventSeedCount
        );
        return rewound ? Boolean.TRUE : Boolean.FALSE;
    }

    @Override
    public void onLoad(Boolean rewound) {
        STATE.load(rewound);
    }

    static boolean consumeRewoundReplay(boolean isLoadingCompletedEvent, boolean loadingSave) {
        return STATE.consumeRewoundReplay(isLoadingCompletedEvent, loadingSave);
    }

    @SpirePatch2(
        clz = SaveFile.class,
        method = "<ctor>",
        paramtypez = {SaveFile.SaveType.class}
    )
    public static class SaveFileConstructorPatch {
        @SpirePrefixPatch
        public static void Prefix(Object[] __args) {
            activeSaveType = (SaveFile.SaveType)__args[0];
        }
    }
}
