package optispire.patches;

import com.badlogic.gdx.Gdx;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.dungeons.AbstractDungeon;
import com.megacrit.cardcrawl.rooms.AbstractRoom;
import optispire.RamSaverFeatures;
import optispire.RunTextureResidency;
import optispire.TextureDecodeService;

public final class CombatTexturePrewarm {
    /** Universal combat atlases ordered by earliest opening-combat frame impact. */
    static final String[] CORE_COMBAT_TEXTURES = {
            "vfx/vfx.png",
            "powers/powers.png",
            "cardui/cardui.png",
            "cardui/cardui2.png",
            "cardui/cardui3.png",
            "cardui/cardui4.png",
            "vfx/vfx2.png",
            "cards/cards.png",
            "cards/cards2.png",
            "cards/cards3.png",
            "cards/cards4.png",
            "cards/cards5.png",
    };

    private static final String[] EXORDIUM_SCENE_TEXTURES = {
            "bottomScene/scene.jpg",
            "bottomScene/scene.png",
            "bottomScene/scene2.jpg",
            "bottomScene/scene2.png",
            "bottomScene/scene3.jpg",
    };

    private static final String[] CITY_SCENE_TEXTURES = {
            "cityScene/scene3.jpg",
            "cityScene/scene.jpg",
            "cityScene/scene.png",
            "cityScene/scene2.jpg",
            "cityScene/scene2.png",
            "cityScene/scene3.png",
            "cityScene/scene4.png",
            "cityScene/scene5.png",
    };

    private static final String[] BEYOND_SCENE_TEXTURES = {
            "beyondScene/scene3.jpg",
            "beyondScene/scene.jpg",
            "beyondScene/scene.png",
            "beyondScene/scene2.jpg",
            "beyondScene/scene2.png",
            "beyondScene/scene3.png",
    };

    private static final String[] ENDING_SCENE_TEXTURES = {
            "endingScene/scene3.jpg",
            "endingScene/scene.jpg",
            "endingScene/scene2.jpg",
    };

    private static final String[] EMPTY_TEXTURES = new String[0];

    private static int nextCoreIndex;
    private static int attemptedCorePass = -1;
    private static int nextMenuSceneIndex;
    private static int attemptedMenuScenePass = -1;
    private static String activeSceneDungeonId;
    private static int nextActSceneIndex;

    private CombatTexturePrewarm() { }

    @SpirePatch2(clz = CardCrawlGame.class, method = "update")
    public static class CardCrawlGameUpdatePatch {
        public static void Postfix() {
            prewarmOneTextureDuringNonCombat();
        }
    }

    /**
     * Called from {@link FirstCombatPrewarmBudget.UpdatePatch} so universal combat atlases
     * ({@code vfx}, {@code powers}, {@code cardui}) warm ahead of smaller first-combat UI files.
     */
    static void prewarmPriorityCoreDuringNonCombat() {
        if (Gdx.files == null || !shouldPrewarmDuringUpdate()) return;
        prewarmCoreStep();
    }

    private static void prewarmOneTextureDuringNonCombat() {
        if (Gdx.files == null || !shouldPrewarmDuringUpdate()) return;
        if (prewarmCoreStep()) return;
        if (CardCrawlGame.mode == CardCrawlGame.GameMode.GAMEPLAY) {
            prewarmActiveActSceneStep();
            return;
        }
        prewarmExordiumMenuSceneStep();
    }

    private static boolean prewarmCoreStep() {
        int pass = FirstCombatPrewarmBudget.texturePass();
        if (pass < 0) return false;
        if (pass != attemptedCorePass) {
            attemptedCorePass = pass;
            nextCoreIndex = 0;
        }
        // Portrait pages are requested by visible cards instead of decoding the whole library on splash.
        while (RamSaverFeatures.ASYNC_CARD_ART && nextCoreIndex < CORE_COMBAT_TEXTURES.length
                && CORE_COMBAT_TEXTURES[nextCoreIndex].startsWith("cards/")) nextCoreIndex++;
        if (nextCoreIndex >= CORE_COMBAT_TEXTURES.length) return false;
        if (!FirstCombatPrewarmBudget.tryStep()) return true;
        String path = CORE_COMBAT_TEXTURES[nextCoreIndex];
        if (PrewarmTextureRegistry.prewarm(path, atlasPath(path), "combat_texture_prewarm_step")) nextCoreIndex++;
        return true;
    }

    private static void prewarmExordiumMenuSceneStep() {
        int pass = FirstCombatPrewarmBudget.texturePass();
        if (pass < 0) return;
        if (pass != attemptedMenuScenePass) {
            attemptedMenuScenePass = pass;
            nextMenuSceneIndex = 0;
        }
        if (nextMenuSceneIndex >= EXORDIUM_SCENE_TEXTURES.length || !FirstCombatPrewarmBudget.tryStep()) return;
        String path = EXORDIUM_SCENE_TEXTURES[nextMenuSceneIndex];
        if (PrewarmTextureRegistry.prewarm(path, atlasPath(path), "combat_scene_prewarm_step",
                true, TextureDecodeService.FIRST_COMBAT)) {
            nextMenuSceneIndex++;
        }
    }

    private static void prewarmActiveActSceneStep() {
        if (RunTextureResidency.shouldPausePrewarm(TextureDecodeService.RUN)) return;
        String dungeonId = currentDungeonId();
        String[] sceneTextures = sceneTexturesForDungeon(dungeonId);
        if (sceneTextures.length == 0) return;
        if (!dungeonId.equals(activeSceneDungeonId)) {
            activeSceneDungeonId = dungeonId;
            nextActSceneIndex = 0;
        }
        if (nextActSceneIndex >= sceneTextures.length || !FirstCombatPrewarmBudget.tryTextureStep()) return;
        String path = sceneTextures[nextActSceneIndex];
        if (PrewarmTextureRegistry.prewarm(path, atlasPath(path), "act_scene_prewarm_step",
                true, TextureDecodeService.RUN)) {
            nextActSceneIndex++;
        }
    }

    static String[] sceneTexturesForDungeon(String dungeonId) {
        if ("Exordium".equals(dungeonId)) return EXORDIUM_SCENE_TEXTURES;
        if ("TheCity".equals(dungeonId)) return CITY_SCENE_TEXTURES;
        if ("TheBeyond".equals(dungeonId)) return BEYOND_SCENE_TEXTURES;
        if ("TheEnding".equals(dungeonId)) return ENDING_SCENE_TEXTURES;
        return EMPTY_TEXTURES;
    }

    static String atlasPath(String path) {
        String directory = path.substring(0, path.indexOf('/'));
        return directory + "/" + (directory.endsWith("Scene") ? "scene" : directory) + ".atlas";
    }

    private static String currentDungeonId() {
        try {
            return AbstractDungeon.id;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    private static boolean shouldPrewarmDuringUpdate() {
        try {
            if (CardCrawlGame.mode == CardCrawlGame.GameMode.SPLASH
                    || CardCrawlGame.mode == CardCrawlGame.GameMode.CHAR_SELECT) return true;
            if (CardCrawlGame.mode != CardCrawlGame.GameMode.GAMEPLAY) return false;
            AbstractRoom room = AbstractDungeon.getCurrRoom();
            return room == null || room.phase != AbstractRoom.RoomPhase.COMBAT;
        }
        catch (RuntimeException ignored) {
            return false;
        }
    }
}
