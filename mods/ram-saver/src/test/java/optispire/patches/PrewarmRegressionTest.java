package optispire.patches;

import org.junit.Test;

import static org.junit.Assert.*;

public class PrewarmRegressionTest {
    @Test
    public void combatAtlasPathMatchesTheDeclaredAtlas() {
        assertEquals("cardui/cardui.atlas", CombatTexturePrewarm.atlasPath("cardui/cardui.png"));
        assertEquals("cards/cards.atlas", CombatTexturePrewarm.atlasPath("cards/cards5.png"));
        assertEquals("powers/powers.atlas", CombatTexturePrewarm.atlasPath("powers/powers.png"));
        assertEquals("bottomScene/scene.atlas", CombatTexturePrewarm.atlasPath("bottomScene/scene3.jpg"));
        assertEquals("cityScene/scene.atlas", CombatTexturePrewarm.atlasPath("cityScene/scene3.jpg"));
        assertEquals("beyondScene/scene.atlas", CombatTexturePrewarm.atlasPath("beyondScene/scene3.jpg"));
        assertEquals("endingScene/scene.atlas", CombatTexturePrewarm.atlasPath("endingScene/scene3.jpg"));
        assertEquals("vfx/vfx.atlas", CombatTexturePrewarm.atlasPath("vfx/vfx.png"));
        assertEquals("vfx/vfx.atlas", CombatTexturePrewarm.atlasPath("vfx/vfx2.png"));
    }

    @Test
    public void corePrewarmPrioritizesOpeningCombatAtlasesAndCoversVfx2() {
        assertEquals("vfx/vfx.png", CombatTexturePrewarm.CORE_COMBAT_TEXTURES[0]);
        assertEquals("powers/powers.png", CombatTexturePrewarm.CORE_COMBAT_TEXTURES[1]);
        assertEquals("cardui/cardui.png", CombatTexturePrewarm.CORE_COMBAT_TEXTURES[2]);
        boolean hasVfx2 = false;
        for (String path : CombatTexturePrewarm.CORE_COMBAT_TEXTURES) {
            if ("vfx/vfx2.png".equals(path)) hasVfx2 = true;
        }
        assertTrue("vfx/vfx2.png must be included in core combat prewarm", hasVfx2);
        assertEquals("cityScene/scene3.jpg", CombatTexturePrewarm.sceneTexturesForDungeon("TheCity")[0]);
        assertEquals("beyondScene/scene3.jpg", CombatTexturePrewarm.sceneTexturesForDungeon("TheBeyond")[0]);
        assertEquals("endingScene/scene3.jpg", CombatTexturePrewarm.sceneTexturesForDungeon("TheEnding")[0]);
        assertEquals(0, CombatTexturePrewarm.sceneTexturesForDungeon("CustomModAct").length);
    }

    @Test
    public void prewarmBudgetAllowsOnlyOneStepPerFrame() {
        FirstCombatPrewarmBudget.beginFrame(0L, false, false);
        assertTrue(FirstCombatPrewarmBudget.tryStep());
        assertFalse(FirstCombatPrewarmBudget.tryStep());
        FirstCombatPrewarmBudget.beginFrame(1L, false, false);
        assertFalse(FirstCombatPrewarmBudget.tryStep());
        FirstCombatPrewarmBudget.beginFrame(2L, false, false);
        assertFalse(FirstCombatPrewarmBudget.tryStep());
        FirstCombatPrewarmBudget.beginFrame(3L, false, false);
        assertTrue(FirstCombatPrewarmBudget.tryStep());
    }
}
