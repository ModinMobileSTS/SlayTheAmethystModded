package io.stamethyst.compatmod.save;

final class EventRoomPostCombatSeedState {
    private boolean pendingRewoundReplay;

    static boolean shouldRewindPostCombatEventSeed(
        boolean isPostCombatSave,
        boolean isEventRoom,
        boolean isCombatEvent,
        int eventSeedCount
    ) {
        return isPostCombatSave && isEventRoom && !isCombatEvent && eventSeedCount > 0;
    }

    void load(Boolean rewound) {
        pendingRewoundReplay = Boolean.TRUE.equals(rewound);
    }

    boolean consumeRewoundReplay(boolean isLoadingCompletedEvent, boolean loadingSave) {
        if (!loadingSave) {
            pendingRewoundReplay = false;
            return false;
        }
        boolean shouldAdvance = pendingRewoundReplay && isLoadingCompletedEvent;
        pendingRewoundReplay = false;
        return shouldAdvance;
    }
}
