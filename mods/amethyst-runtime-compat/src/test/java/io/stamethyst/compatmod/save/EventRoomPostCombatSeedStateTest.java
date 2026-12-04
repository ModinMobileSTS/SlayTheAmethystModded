package io.stamethyst.compatmod.save;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class EventRoomPostCombatSeedStateTest {
    @Test
    public void rewindsOnlyPostCombatEventRoomWithoutCombatEventFlag() {
        assertTrue(EventRoomPostCombatSeedState.shouldRewindPostCombatEventSeed(true, true, false, 5));
        assertFalse(EventRoomPostCombatSeedState.shouldRewindPostCombatEventSeed(false, true, false, 5));
        assertFalse(EventRoomPostCombatSeedState.shouldRewindPostCombatEventSeed(true, false, false, 5));
        assertFalse(EventRoomPostCombatSeedState.shouldRewindPostCombatEventSeed(true, false, true, 5));
        assertFalse(EventRoomPostCombatSeedState.shouldRewindPostCombatEventSeed(true, true, true, 5));
        assertFalse(EventRoomPostCombatSeedState.shouldRewindPostCombatEventSeed(true, true, false, 0));
    }

    @Test
    public void rewoundReplayAdvancesOnceOnCompletedEventLoad() {
        EventRoomPostCombatSeedState state = new EventRoomPostCombatSeedState();

        state.load(Boolean.TRUE);

        assertTrue(state.consumeRewoundReplay(true, true));
        assertFalse(state.consumeRewoundReplay(true, true));
    }

    @Test
    public void nonCompletedOrNonLoadingTransitionClearsPendingStateWithoutAdvancing() {
        EventRoomPostCombatSeedState state = new EventRoomPostCombatSeedState();

        state.load(Boolean.TRUE);
        assertFalse(state.consumeRewoundReplay(false, true));
        assertFalse(state.consumeRewoundReplay(true, true));

        state.load(Boolean.TRUE);
        assertFalse(state.consumeRewoundReplay(true, false));
        assertFalse(state.consumeRewoundReplay(true, true));
    }

    @Test
    public void oldSaveWithoutFieldDoesNotAdvanceEventRng() {
        EventRoomPostCombatSeedState state = new EventRoomPostCombatSeedState();

        state.load(null);
        assertFalse(state.consumeRewoundReplay(true, true));

        state.load(Boolean.FALSE);
        assertFalse(state.consumeRewoundReplay(true, true));
    }
}
