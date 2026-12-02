package io.stamethyst.compatmod.ui;

import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureAtlas;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.scenes.TitleBackground;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class NarrowAspectFullscreenCompatPatchesTest {
    private static final float EPS = 0.0001f;

    private int savedWidth;
    private int savedHeight;
    private int width;
    private int height;
    private int monitorWidth;
    private int monitorHeight;
    private boolean isLetterbox;
    private int horizLetterboxAmt;
    private int vertLetterboxAmt;
    private float letterboxOffsetY;
    private boolean isFourByThree;
    private boolean isSixteenByTen;
    private boolean isMobile;
    private float scale;
    private float xScale;
    private float yScale;
    private float renderScale;
    private float scrollSpeed;
    private float mapScrollSpeed;
    private float defaultScrollLimit;
    private float mapDstY;
    private float clickDistThreshold;
    private float cardDropEndY;
    private float potionW;
    private float potionY;
    private float optionY;
    private float eventY;
    private float cardViewPadX;
    private float cardViewPadY;
    private float hoverButtonRiseAmount;
    private float cardSnapThreshold;
    private float uiSnapThreshold;
    private float fourByThreeOffsetY;

    @Before
    public void saveSettingsSnapshot() {
        savedWidth = Settings.SAVED_WIDTH;
        savedHeight = Settings.SAVED_HEIGHT;
        width = Settings.WIDTH;
        height = Settings.HEIGHT;
        monitorWidth = Settings.M_W;
        monitorHeight = Settings.M_H;
        isLetterbox = Settings.isLetterbox;
        horizLetterboxAmt = Settings.HORIZ_LETTERBOX_AMT;
        vertLetterboxAmt = Settings.VERT_LETTERBOX_AMT;
        letterboxOffsetY = Settings.LETTERBOX_OFFSET_Y;
        isFourByThree = Settings.isFourByThree;
        isSixteenByTen = Settings.isSixteenByTen;
        isMobile = Settings.isMobile;
        scale = Settings.scale;
        xScale = Settings.xScale;
        yScale = Settings.yScale;
        renderScale = Settings.renderScale;
        scrollSpeed = Settings.SCROLL_SPEED;
        mapScrollSpeed = Settings.MAP_SCROLL_SPEED;
        defaultScrollLimit = Settings.DEFAULT_SCROLL_LIMIT;
        mapDstY = Settings.MAP_DST_Y;
        clickDistThreshold = Settings.CLICK_DIST_THRESHOLD;
        cardDropEndY = Settings.CARD_DROP_END_Y;
        potionW = Settings.POTION_W;
        potionY = Settings.POTION_Y;
        optionY = Settings.OPTION_Y;
        eventY = Settings.EVENT_Y;
        cardViewPadX = Settings.CARD_VIEW_PAD_X;
        cardViewPadY = Settings.CARD_VIEW_PAD_Y;
        hoverButtonRiseAmount = Settings.HOVER_BUTTON_RISE_AMOUNT;
        cardSnapThreshold = Settings.CARD_SNAP_THRESHOLD;
        uiSnapThreshold = Settings.UI_SNAP_THRESHOLD;
        fourByThreeOffsetY = Settings.FOUR_BY_THREE_OFFSET_Y;
    }

    @After
    public void restoreSettingsSnapshot() {
        Settings.SAVED_WIDTH = savedWidth;
        Settings.SAVED_HEIGHT = savedHeight;
        Settings.WIDTH = width;
        Settings.HEIGHT = height;
        Settings.M_W = monitorWidth;
        Settings.M_H = monitorHeight;
        Settings.isLetterbox = isLetterbox;
        Settings.HORIZ_LETTERBOX_AMT = horizLetterboxAmt;
        Settings.VERT_LETTERBOX_AMT = vertLetterboxAmt;
        Settings.LETTERBOX_OFFSET_Y = letterboxOffsetY;
        Settings.isFourByThree = isFourByThree;
        Settings.isSixteenByTen = isSixteenByTen;
        Settings.isMobile = isMobile;
        Settings.scale = scale;
        Settings.xScale = xScale;
        Settings.yScale = yScale;
        Settings.renderScale = renderScale;
        Settings.SCROLL_SPEED = scrollSpeed;
        Settings.MAP_SCROLL_SPEED = mapScrollSpeed;
        Settings.DEFAULT_SCROLL_LIMIT = defaultScrollLimit;
        Settings.MAP_DST_Y = mapDstY;
        Settings.CLICK_DIST_THRESHOLD = clickDistThreshold;
        Settings.CARD_DROP_END_Y = cardDropEndY;
        Settings.POTION_W = potionW;
        Settings.POTION_Y = potionY;
        Settings.OPTION_Y = optionY;
        Settings.EVENT_Y = eventY;
        Settings.CARD_VIEW_PAD_X = cardViewPadX;
        Settings.CARD_VIEW_PAD_Y = cardViewPadY;
        Settings.HOVER_BUTTON_RISE_AMOUNT = hoverButtonRiseAmount;
        Settings.CARD_SNAP_THRESHOLD = cardSnapThreshold;
        Settings.UI_SNAP_THRESHOLD = uiSnapThreshold;
        Settings.FOUR_BY_THREE_OFFSET_Y = fourByThreeOffsetY;
        // Reset static active state cleanly for subsequent tests.
        Settings.SAVED_WIDTH = 1920;
        Settings.SAVED_HEIGHT = 1080;
        Settings.VERT_LETTERBOX_AMT = 0;
        NarrowAspectFullscreenCompatPatches.applyIfApplicable(false);
        Settings.SAVED_WIDTH = savedWidth;
        Settings.SAVED_HEIGHT = savedHeight;
        Settings.VERT_LETTERBOX_AMT = vertLetterboxAmt;
    }

    @Test
    public void unfoldedFoldableRestoresFullHeightAndClearsHorizontalLetterbox() {
        simulateVanillaNarrowLetterbox(2504, 2256, false);

        assertTrue(NarrowAspectFullscreenCompatPatches.applyIfApplicable(false));
        assertTrue(NarrowAspectFullscreenCompatPatches.isActive());

        float expectedScale = 2504.0f / 1920.0f;
        float expectedYScale = 2256.0f / 1080.0f;
        assertEquals(2504, Settings.WIDTH);
        assertEquals(2256, Settings.HEIGHT);
        assertFalse(Settings.isLetterbox);
        assertEquals(0, Settings.HORIZ_LETTERBOX_AMT);
        assertEquals(0, Settings.VERT_LETTERBOX_AMT);
        assertEquals(0.0f, Settings.LETTERBOX_OFFSET_Y, EPS);
        assertTrue(Settings.isFourByThree);
        assertFalse(Settings.isSixteenByTen);
        assertEquals(expectedScale, Settings.scale, EPS);
        assertEquals(expectedScale, Settings.xScale, EPS);
        assertEquals(expectedScale, Settings.renderScale, EPS);
        assertEquals(expectedYScale, Settings.yScale, EPS);
        assertEquals(2256.0f * 0.81f, Settings.CARD_DROP_END_Y, EPS);
        assertEquals(56.0f * expectedScale, Settings.POTION_W, EPS);
        assertEquals(2256.0f - 30.0f * expectedScale, Settings.POTION_Y, EPS);
        assertEquals(2256.0f / 2.0f - 32.0f * expectedYScale, Settings.OPTION_Y, EPS);
        assertEquals(2256.0f / 2.0f - 128.0f * expectedScale, Settings.EVENT_Y, EPS);
        assertEquals(50.0f * expectedYScale, Settings.DEFAULT_SCROLL_LIMIT, EPS);
        assertEquals(140.0f * expectedYScale, Settings.FOUR_BY_THREE_OFFSET_Y, EPS);
    }

    @Test
    public void mobileModePreservesMobilePotionMetricsWhenRestoringHeight() {
        simulateVanillaNarrowLetterbox(2504, 2256, true);

        assertTrue(NarrowAspectFullscreenCompatPatches.applyIfApplicable(false));

        float expectedScale = 2504.0f / 1920.0f;
        assertEquals(64.0f * expectedScale, Settings.POTION_W, EPS);
        assertEquals(2256.0f - 42.0f * expectedScale, Settings.POTION_Y, EPS);
    }

    @Test
    public void squareAndSubFourByThreeDeadZoneBothActivateCleanly() {
        simulateVanillaNarrowLetterbox(2256, 2256, false);
        assertTrue(NarrowAspectFullscreenCompatPatches.applyIfApplicable(false));
        assertEquals(2256, Settings.WIDTH);
        assertEquals(2256, Settings.HEIGHT);
        assertFalse(Settings.isLetterbox);

        // 1333x1000 falls into vanilla's [1.333f, 1.3332f) gap where isLetterbox is true
        // but neither letterbox branch runs.
        Settings.SAVED_WIDTH = 1333;
        Settings.SAVED_HEIGHT = 1000;
        Settings.WIDTH = 1333;
        Settings.HEIGHT = 1000;
        Settings.isLetterbox = true;
        Settings.HORIZ_LETTERBOX_AMT = 0;
        Settings.VERT_LETTERBOX_AMT = 0;
        Settings.scale = 0.0f;
        Settings.yScale = 0.0f;

        assertTrue(NarrowAspectFullscreenCompatPatches.applyIfApplicable(false));
        assertFalse(Settings.isLetterbox);
        assertEquals(1333.0f / 1920.0f, Settings.scale, EPS);
        assertEquals(1000.0f / 1080.0f, Settings.yScale, EPS);
    }

    @Test
    public void leavesStandardFourByThreeWidescreenUltrawidePortraitAndPortraitModUntouched() {
        // Exact 4:3
        assertFalse(NarrowAspectFullscreenCompatPatches.shouldApply(2504, 1878, 0, false));
        assertFalse(NarrowAspectFullscreenCompatPatches.shouldApply(1600, 1200, 0, false));
        // 16:9 and 20:9
        assertFalse(NarrowAspectFullscreenCompatPatches.shouldApply(1920, 1080, 0, false));
        assertFalse(NarrowAspectFullscreenCompatPatches.shouldApply(2400, 1080, 0, false));
        // Ultrawide with vertical letterboxing
        assertFalse(NarrowAspectFullscreenCompatPatches.shouldApply(3840, 1080, 660, false));
        // Portrait display
        assertFalse(NarrowAspectFullscreenCompatPatches.shouldApply(1080, 2400, 0, false));
        // sts1portrait loaded even on square/foldable canvas
        assertFalse(NarrowAspectFullscreenCompatPatches.shouldApply(2504, 2256, 0, true));

        // Verify stale active state clears when re-initialized at 16:9.
        simulateVanillaNarrowLetterbox(2504, 2256, false);
        assertTrue(NarrowAspectFullscreenCompatPatches.applyIfApplicable(false));
        assertTrue(NarrowAspectFullscreenCompatPatches.isActive());

        Settings.SAVED_WIDTH = 1920;
        Settings.SAVED_HEIGHT = 1080;
        Settings.WIDTH = 1920;
        Settings.HEIGHT = 1080;
        Settings.isLetterbox = false;
        Settings.HORIZ_LETTERBOX_AMT = 0;
        Settings.VERT_LETTERBOX_AMT = 0;
        Settings.isFourByThree = false;
        assertFalse(NarrowAspectFullscreenCompatPatches.applyIfApplicable(false));
        assertFalse(NarrowAspectFullscreenCompatPatches.isActive());
        assertFalse(Settings.isFourByThree);
    }

    @Test
    public void titleSkyScaleCoversTopEdgeAcrossIntroSlideAndRestingState() {
        float baseScale = 2504.0f / 1920.0f;
        int screenHeight = 2256;
        int skyPackedHeight = 1469;

        float scaleAtSlideStart = NarrowAspectFullscreenCompatPatches.resolveTitleSkyScaleY(
            baseScale,
            screenHeight,
            -100.0f * baseScale,
            skyPackedHeight
        );
        float scaleAtRest = NarrowAspectFullscreenCompatPatches.resolveTitleSkyScaleY(
            baseScale,
            screenHeight,
            0.0f,
            skyPackedHeight
        );

        assertEquals(scaleAtSlideStart, scaleAtRest, EPS);
        assertTrue(scaleAtSlideStart > baseScale);
        assertTrue(-100.0f * baseScale + skyPackedHeight * scaleAtSlideStart >= screenHeight - 0.01f);
        assertTrue(skyPackedHeight * scaleAtRest >= screenHeight);

        // Tall custom sky textures are never shrunk below baseScale.
        assertEquals(
            baseScale,
            NarrowAspectFullscreenCompatPatches.resolveTitleSkyScaleY(baseScale, screenHeight, 0.0f, 2500),
            EPS
        );
    }

    @Test
    public void tryRenderExpandedTitleSkyOnlyExpandsSkyRegionWhileActive() throws Exception {
        simulateVanillaNarrowLetterbox(2504, 2256, false);
        assertTrue(NarrowAspectFullscreenCompatPatches.applyIfApplicable(false));

        Unsafe unsafe = resolveUnsafe();
        TitleBackground background = (TitleBackground) unsafe.allocateInstance(TitleBackground.class);
        RecordingSpriteBatch batch = (RecordingSpriteBatch) unsafe.allocateInstance(RecordingSpriteBatch.class);
        Texture texture = (Texture) unsafe.allocateInstance(StubTexture.class);

        TextureAtlas.AtlasRegion sky = new TextureAtlas.AtlasRegion(texture, 2, 2, 1920, 1469);
        sky.packedWidth = 1920;
        sky.packedHeight = 1469;
        sky.offsetX = 0.0f;
        sky.offsetY = 0.0f;

        TextureAtlas.AtlasRegion tower = new TextureAtlas.AtlasRegion(texture, 2, 860, 1920, 1140);
        tower.packedWidth = 1920;
        tower.packedHeight = 1140;

        Field skyField = TitleBackground.class.getDeclaredField("sky");
        skyField.setAccessible(true);
        skyField.set(background, sky);

        // Non-sky regions fall through to vanilla rendering.
        assertFalse(NarrowAspectFullscreenCompatPatches.tryRenderExpandedTitleSky(background, batch, tower, 0.0f, 847.0f));
        assertEquals(0, batch.drawCalls);

        // Sky region is expanded vertically to cover 0..2256.
        assertTrue(NarrowAspectFullscreenCompatPatches.tryRenderExpandedTitleSky(background, batch, sky, 0.0f, 0.0f));
        assertEquals(1, batch.drawCalls);
        assertSame(texture, batch.lastTexture);
        assertEquals(Settings.scale, batch.lastScaleX, EPS);
        assertEquals(
            NarrowAspectFullscreenCompatPatches.resolveTitleSkyScaleY(Settings.scale, 2256, 0.0f, 1469),
            batch.lastScaleY,
            EPS
        );
        assertTrue(batch.lastScaleY > batch.lastScaleX);

        // When inactive (e.g., 16:9), sky region also falls through to vanilla.
        Settings.SAVED_WIDTH = 1920;
        Settings.SAVED_HEIGHT = 1080;
        Settings.VERT_LETTERBOX_AMT = 0;
        assertFalse(NarrowAspectFullscreenCompatPatches.applyIfApplicable(false));
        assertFalse(NarrowAspectFullscreenCompatPatches.tryRenderExpandedTitleSky(background, batch, sky, 0.0f, 0.0f));
        assertEquals(1, batch.drawCalls);
    }

    private static void simulateVanillaNarrowLetterbox(int rawWidth, int rawHeight, boolean mobile) {
        int clampedHeight = Math.round(rawWidth * 0.75f);
        Settings.M_W = rawWidth;
        Settings.M_H = rawHeight;
        Settings.SAVED_WIDTH = rawWidth;
        Settings.SAVED_HEIGHT = rawHeight;
        Settings.WIDTH = rawWidth;
        Settings.HEIGHT = clampedHeight;
        Settings.isLetterbox = true;
        Settings.HORIZ_LETTERBOX_AMT = (rawHeight - clampedHeight) / 2 + 2;
        Settings.VERT_LETTERBOX_AMT = 0;
        Settings.LETTERBOX_OFFSET_Y = 0.0f;
        Settings.isFourByThree = true;
        Settings.isSixteenByTen = false;
        Settings.isMobile = mobile;
        Settings.scale = (float) rawWidth / 1920.0f;
        Settings.xScale = Settings.scale;
        Settings.renderScale = Settings.scale;
        Settings.yScale = (float) clampedHeight / 1080.0f;
    }

    private static Unsafe resolveUnsafe() throws Exception {
        Field unsafeField = Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        return (Unsafe) unsafeField.get(null);
    }

    private static class StubTexture extends Texture {
        private StubTexture() {
            super((com.badlogic.gdx.graphics.TextureData) null);
        }

        @Override
        public int getWidth() {
            return 2048;
        }

        @Override
        public int getHeight() {
            return 2048;
        }
    }

    private static class RecordingSpriteBatch extends SpriteBatch {
        int drawCalls;
        Texture lastTexture;
        float lastScaleX;
        float lastScaleY;

        @Override
        public void draw(
            Texture texture,
            float x,
            float y,
            float originX,
            float originY,
            float width,
            float height,
            float scaleX,
            float scaleY,
            float rotation,
            int srcX,
            int srcY,
            int srcWidth,
            int srcHeight,
            boolean flipX,
            boolean flipY
        ) {
            drawCalls++;
            lastTexture = texture;
            lastScaleX = scaleX;
            lastScaleY = scaleY;
        }
    }
}
