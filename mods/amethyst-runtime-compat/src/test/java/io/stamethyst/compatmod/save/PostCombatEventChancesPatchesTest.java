package io.stamethyst.compatmod.save;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PostCombatEventChancesPatchesTest {
    @Test
    public void usesPreRollChancesOnlyForQuestionMarkCombats() {
        assertTrue(PostCombatEventChancesPatches.shouldUsePreRollChances(true, true, false));
        assertTrue(PostCombatEventChancesPatches.shouldUsePreRollChances(true, false, true));
        assertTrue(PostCombatEventChancesPatches.shouldUsePreRollChances(true, true, true));
    }

    @Test
    public void usesCurrentChancesForOrdinaryCombatsAndMissingRoom() {
        assertFalse(PostCombatEventChancesPatches.shouldUsePreRollChances(true, false, false));
        assertFalse(PostCombatEventChancesPatches.shouldUsePreRollChances(false, true, true));
    }
}
