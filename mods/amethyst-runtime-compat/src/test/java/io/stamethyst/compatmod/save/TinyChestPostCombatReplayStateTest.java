package io.stamethyst.compatmod.save;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class TinyChestPostCombatReplayStateTest {
    @Test
    public void identifiesPostCombatSaveReplayOnlyWhenBothFlagsAreTrue() {
        assertTrue(TinyChestPostCombatReplayState.isPostCombatSaveReplay(true, true));
        assertFalse(TinyChestPostCombatReplayState.isPostCombatSaveReplay(true, false));
        assertFalse(TinyChestPostCombatReplayState.isPostCombatSaveReplay(false, true));
        assertFalse(TinyChestPostCombatReplayState.isPostCombatSaveReplay(false, false));
    }

    @Test
    public void skipsForceChestForNormalPostCombatQuestionRooms() {
        assertFalse(TinyChestPostCombatReplayState.shouldForceChestOnPostCombatReplay(
            true, true, true, 1, false, false
        ));
        assertFalse(TinyChestPostCombatReplayState.shouldForceChestOnPostCombatReplay(
            true, true, true, 2, false, false
        ));
        assertFalse(TinyChestPostCombatReplayState.shouldForceChestOnPostCombatReplay(
            true, true, true, 3, false, false
        ));
        // Even if Tiny Chest was obtained inside a combat event with counter 0,
        // non-MimicInfestation runs cannot have entered combat via forceChest.
        assertFalse(TinyChestPostCombatReplayState.shouldForceChestOnPostCombatReplay(
            true, true, true, 0, false, false
        ));
    }

    @Test
    public void preservesForceChestOnlyForEndlessMimicInfestationPostCombatReset() {
        assertTrue(TinyChestPostCombatReplayState.shouldForceChestOnPostCombatReplay(
            true, true, true, 0, true, true
        ));
        assertFalse(TinyChestPostCombatReplayState.shouldForceChestOnPostCombatReplay(
            true, true, true, 1, true, true
        ));
        assertFalse(TinyChestPostCombatReplayState.shouldForceChestOnPostCombatReplay(
            true, true, false, 0, true, true
        ));
        assertFalse(TinyChestPostCombatReplayState.shouldForceChestOnPostCombatReplay(
            true, false, true, 0, true, true
        ));
        assertFalse(TinyChestPostCombatReplayState.shouldForceChestOnPostCombatReplay(
            true, true, true, 0, false, true
        ));
        assertFalse(TinyChestPostCombatReplayState.shouldForceChestOnPostCombatReplay(
            true, true, true, 0, true, false
        ));
    }
}
