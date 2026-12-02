package io.stamethyst.compatmod.ui;

import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureAtlas;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.evacipated.cardcrawl.modthespire.lib.SpireReturn;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.scenes.TitleBackground;
import io.stamethyst.compatmod.core.CompatRuntimeState;

import java.lang.reflect.Field;

/**
 * Allows landscape/square displays narrower than 4:3 (such as unfolded foldables)
 * to use the full virtual canvas instead of forcing vanilla's 4:3 horizontal letterboxing.
 */
public final class NarrowAspectFullscreenCompatPatches {
    static final float VANILLA_MIN_NON_LETTERBOX_ASPECT = 1.3332f;
    private static final float BASE_REFERENCE_WIDTH = 1920.0f;
    private static final float BASE_REFERENCE_HEIGHT = 1080.0f;
    private static final float TITLE_SKY_SLIDE_OFFSET = 100.0f;

    private static volatile boolean narrowAspectFullscreenActive;
    private static Field titleBackgroundSkyField;
    private static boolean titleBackgroundSkyFieldResolved;

    private NarrowAspectFullscreenCompatPatches() {
    }

    public static boolean isActive() {
        return narrowAspectFullscreenActive;
    }

    static boolean shouldApply(
        int width,
        int height,
        int vertLetterboxAmt,
        boolean portraitModLoaded
    ) {
        if (portraitModLoaded || width <= 0 || height <= 0 || width < height || vertLetterboxAmt != 0) {
            return false;
        }
        float aspectRatio = (float) width / (float) height;
        return aspectRatio < VANILLA_MIN_NON_LETTERBOX_ASPECT;
    }

    static boolean applyIfApplicable(boolean portraitModLoaded) {
        narrowAspectFullscreenActive = false;
        int width = Settings.SAVED_WIDTH > 0 ? Settings.SAVED_WIDTH : Settings.WIDTH;
        int height = Settings.SAVED_HEIGHT > 0 ? Settings.SAVED_HEIGHT : Settings.HEIGHT;
        if (!shouldApply(width, height, Settings.VERT_LETTERBOX_AMT, portraitModLoaded)) {
            return false;
        }
        Settings.WIDTH = width;
        Settings.HEIGHT = height;
        Settings.isLetterbox = false;
        Settings.HORIZ_LETTERBOX_AMT = 0;
        Settings.VERT_LETTERBOX_AMT = 0;
        Settings.LETTERBOX_OFFSET_Y = 0.0f;
        Settings.isFourByThree = true;
        Settings.isSixteenByTen = false;
        Settings.scale = (float) width / BASE_REFERENCE_WIDTH;
        Settings.xScale = Settings.scale;
        Settings.renderScale = Settings.scale;
        Settings.yScale = (float) height / BASE_REFERENCE_HEIGHT;
        recomputeDerivedDisplayMetrics();
        narrowAspectFullscreenActive = true;
        System.out.println(
            "[amethyst-runtime-compat] narrow-aspect fullscreen active: "
                + width + "x" + height
                + " aspect=" + ((float) width / (float) height)
                + " scale=" + Settings.scale
                + " yScale=" + Settings.yScale
        );
        return true;
    }

    private static void recomputeDerivedDisplayMetrics() {
        Settings.SCROLL_SPEED = 75.0f * Settings.scale;
        Settings.MAP_SCROLL_SPEED = 75.0f * Settings.scale;
        Settings.DEFAULT_SCROLL_LIMIT = 50.0f * Settings.yScale;
        Settings.MAP_DST_Y = 150.0f * Settings.scale;
        Settings.CLICK_DIST_THRESHOLD = 30.0f * Settings.scale;
        Settings.CARD_DROP_END_Y = (float) Settings.HEIGHT * 0.81f;
        Settings.POTION_W = Settings.isMobile ? 64.0f * Settings.scale : 56.0f * Settings.scale;
        Settings.POTION_Y = Settings.isMobile
            ? (float) Settings.HEIGHT - 42.0f * Settings.scale
            : (float) Settings.HEIGHT - 30.0f * Settings.scale;
        Settings.OPTION_Y = (float) Settings.HEIGHT / 2.0f - 32.0f * Settings.yScale;
        Settings.EVENT_Y = (float) Settings.HEIGHT / 2.0f - 128.0f * Settings.scale;
        Settings.CARD_VIEW_PAD_X = 40.0f * Settings.scale;
        Settings.CARD_VIEW_PAD_Y = 40.0f * Settings.scale;
        Settings.HOVER_BUTTON_RISE_AMOUNT = 8.0f * Settings.scale;
        Settings.CARD_SNAP_THRESHOLD = 1.0f * Settings.scale;
        Settings.UI_SNAP_THRESHOLD = 1.0f * Settings.scale;
        Settings.FOUR_BY_THREE_OFFSET_Y = 140.0f * Settings.yScale;
    }

    static float resolveTitleSkyScaleY(
        float baseScale,
        int screenHeight,
        float drawY,
        int packedHeight
    ) {
        if (baseScale <= 0.0f || screenHeight <= 0 || packedHeight <= 0) {
            return baseScale;
        }
        // Keep the sky's vertical stretch constant across the title intro slide
        // (drawY animates from -100*scale up to 0) so the backdrop translates cleanly.
        float minDrawY = Math.min(drawY, -TITLE_SKY_SLIDE_OFFSET * baseScale);
        float requiredScaleY = ((float) screenHeight - minDrawY) / (float) packedHeight;
        return Math.max(baseScale, requiredScaleY);
    }

    static boolean tryRenderExpandedTitleSky(
        TitleBackground background,
        SpriteBatch sb,
        TextureAtlas.AtlasRegion region,
        float x,
        float y
    ) {
        if (!narrowAspectFullscreenActive || background == null || sb == null || region == null) {
            return false;
        }
        if (region != readSkyRegion(background) || region.getTexture() == null) {
            return false;
        }
        float baseScale = Settings.isLetterbox ? Settings.xScale : Settings.scale;
        float drawX = region.offsetX * Settings.scale + x;
        float drawY = region.offsetY * Settings.scale + y;
        float scaleY = resolveTitleSkyScaleY(baseScale, Settings.HEIGHT, drawY, region.packedHeight);
        if (scaleY <= baseScale) {
            return false;
        }
        sb.draw(
            region.getTexture(),
            drawX,
            drawY,
            0.0f,
            0.0f,
            (float) region.packedWidth,
            (float) region.packedHeight,
            baseScale,
            scaleY,
            0.0f,
            region.getRegionX(),
            region.getRegionY(),
            region.getRegionWidth(),
            region.getRegionHeight(),
            false,
            false
        );
        return true;
    }

    private static TextureAtlas.AtlasRegion readSkyRegion(TitleBackground background) {
        Field field = resolveTitleBackgroundSkyField();
        if (field == null) {
            return null;
        }
        try {
            Object value = field.get(background);
            return value instanceof TextureAtlas.AtlasRegion
                ? (TextureAtlas.AtlasRegion) value
                : null;
        } catch (IllegalAccessException ignored) {
            return null;
        }
    }

    private static Field resolveTitleBackgroundSkyField() {
        if (titleBackgroundSkyFieldResolved) {
            return titleBackgroundSkyField;
        }
        titleBackgroundSkyFieldResolved = true;
        try {
            Field field = TitleBackground.class.getDeclaredField("sky");
            field.setAccessible(true);
            titleBackgroundSkyField = field;
        } catch (NoSuchFieldException ignored) {
            titleBackgroundSkyField = null;
        }
        return titleBackgroundSkyField;
    }

    @SpirePatch2(
        clz = Settings.class,
        method = "initializeDisplay",
        paramtypez = {}
    )
    public static class SettingsInitializeDisplayPatch {
        public static void Postfix() {
            applyIfApplicable(CompatRuntimeState.isPortraitModLoaded());
        }
    }

    @SpirePatch2(
        clz = TitleBackground.class,
        method = "renderRegion",
        paramtypez = {SpriteBatch.class, TextureAtlas.AtlasRegion.class, float.class, float.class}
    )
    public static class TitleBackgroundRenderRegionPatch {
        public static SpireReturn<Void> Prefix(TitleBackground __instance, Object[] __args) {
            if (!narrowAspectFullscreenActive || __args == null || __args.length < 4) {
                return SpireReturn.Continue();
            }
            if (!(__args[0] instanceof SpriteBatch)
                || !(__args[1] instanceof TextureAtlas.AtlasRegion)
                || !(__args[2] instanceof Number)
                || !(__args[3] instanceof Number)) {
                return SpireReturn.Continue();
            }
            boolean handled = tryRenderExpandedTitleSky(
                __instance,
                (SpriteBatch) __args[0],
                (TextureAtlas.AtlasRegion) __args[1],
                ((Number) __args[2]).floatValue(),
                ((Number) __args[3]).floatValue()
            );
            return handled ? SpireReturn.Return(null) : SpireReturn.Continue();
        }
    }
}
