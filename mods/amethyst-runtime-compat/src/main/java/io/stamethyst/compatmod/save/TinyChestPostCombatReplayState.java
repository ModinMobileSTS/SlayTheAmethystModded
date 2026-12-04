package io.stamethyst.compatmod.save;

final class TinyChestPostCombatReplayState {
    private TinyChestPostCombatReplayState() {
    }

    static boolean isPostCombatSaveReplay(boolean loadingSave, boolean saveIsPostCombat) {
        return loadingSave && saveIsPostCombat;
    }

    static boolean shouldForceChestOnPostCombatReplay(
        boolean loadingSave,
        boolean saveIsPostCombat,
        boolean hasTinyChest,
        int tinyChestCounter,
        boolean isEndless,
        boolean hasMimicInfestation
    ) {
        return isPostCombatSaveReplay(loadingSave, saveIsPostCombat)
            && hasTinyChest
            && tinyChestCounter == 0
            && isEndless
            && hasMimicInfestation;
    }
}
