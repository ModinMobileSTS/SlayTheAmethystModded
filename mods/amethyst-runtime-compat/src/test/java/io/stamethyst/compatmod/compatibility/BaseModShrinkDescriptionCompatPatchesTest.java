package io.stamethyst.compatmod.compatibility;

import org.junit.Test;

import static org.junit.Assert.*;

public class BaseModShrinkDescriptionCompatPatchesTest {
    private static final float TARGET_HEIGHT = 95.0f;

    /**
     * Simulates AbstractCard.initializeDescription() -> initializeDescriptionCN() under CJK
     * (lineBreakViaCharacter = true) and non-CJK (lineBreakViaCharacter = false), reproducing
     * both BaseMod's original dual-postfix path and our guarded iterative path.
     */
    private static final class FakeCardHarness {
        final boolean cjk;
        final int linesAtScaleOne;
        final float lineHeightAtScaleOne;
        final BaseModShrinkDescriptionCompatPatches.ShrinkState state =
            new BaseModShrinkDescriptionCompatPatches.ShrinkState();

        float fontScaleX = 1.0f;
        float fontScaleY = 1.0f;
        float descriptionScale = 1.0f;
        int currentLines;
        int layoutCalls;
        int heightMeasurements;
        int throwOnLayoutCall = -1;

        FakeCardHarness(boolean cjk, int linesAtScaleOne, float lineHeightAtScaleOne) {
            this.cjk = cjk;
            this.linesAtScaleOne = linesAtScaleOne;
            this.lineHeightAtScaleOne = lineHeightAtScaleOne;
        }

        private BaseModShrinkDescriptionCompatPatches.CardLayoutAdapter adapter() {
            return new BaseModShrinkDescriptionCompatPatches.CardLayoutAdapter() {
                @Override
                public int lineCount() {
                    return currentLines;
                }

                @Override
                public float measureHeight() {
                    heightMeasurements++;
                    return currentLines * lineHeightAtScaleOne * fontScaleY;
                }

                @Override
                public float getCardScale() {
                    return descriptionScale;
                }

                @Override
                public void setCardScale(float scale) {
                    descriptionScale = scale;
                }

                @Override
                public float getFontScaleX() {
                    return fontScaleX;
                }

                @Override
                public float getFontScaleY() {
                    return fontScaleY;
                }

                @Override
                public void setFontScale(float scaleX, float scaleY) {
                    fontScaleX = scaleX;
                    fontScaleY = scaleY;
                }

                @Override
                public void relayout() {
                    initializeDescription();
                }
            };
        }

        void prefix() {
            if (!state.inShrink) {
                descriptionScale = 1.0f;
            }
        }

        void postfix() {
            BaseModShrinkDescriptionCompatPatches.shrinkIteratively(state, TARGET_HEIGHT, adapter());
        }

        void initializeDescription() {
            prefix();
            if (cjk) {
                initializeDescriptionCN();
            } else {
                computeWrappedLines();
            }
            postfix();
        }

        void initializeDescriptionCN() {
            prefix();
            computeWrappedLines();
            postfix();
        }

        private void computeWrappedLines() {
            layoutCalls++;
            if (throwOnLayoutCall == layoutCalls) {
                throw new IllegalStateException("simulated layout failure");
            }
            // Mirrors wrapping: smaller font fits more characters per line, never fewer than 1 line.
            currentLines = Math.max(1, (int) Math.ceil(linesAtScaleOne * fontScaleX));
        }
    }

    @Test
    public void cjkCardHittingMaxDepthRunsLinearlyInsteadOfExponentially() {
        // Even at 0.50 scale, 16 * 0.50 = 8 lines (> 6) and height = 8 * 30 * 0.50 = 120 (> 95),
        // which triggered 2^11 - 1 = 2,047 layouts in upstream BaseMod.
        FakeCardHarness card = new FakeCardHarness(true, 16, 30.0f);
        card.initializeDescription();

        assertEquals(1 + BaseModShrinkDescriptionCompatPatches.MAX_DEPTH, card.layoutCalls);
        assertEquals(0.50f, card.descriptionScale, 0.0001f);
        assertEquals(8, card.currentLines);
        assertEquals(1.0f, card.fontScaleX, 0.0001f);
        assertEquals(1.0f, card.fontScaleY, 0.0001f);
        assertFalse(card.state.inShrink);
    }

    @Test
    public void cjkCardStopsEarlyWhenLinesOrHeightFitAndSkipsOuterDuplicatePass() {
        // At 1.00: 8 lines (height 160 > 95) -> shrink
        // At 0.95: ceil(7.6)=8 (height 152)
        // At 0.90: ceil(7.2)=8 (height 144)
        // At 0.85: ceil(6.8)=7 (height 119)
        // At 0.80: ceil(6.4)=7 (height 112)
        // At 0.75: ceil(6.0)=6 (<= 6 -> stop!)
        FakeCardHarness card = new FakeCardHarness(true, 8, 20.0f);
        card.initializeDescription();

        assertEquals(6, card.layoutCalls);
        assertEquals(0.75f, card.descriptionScale, 0.0001f);
        assertEquals(6, card.currentLines);
        assertEquals(1.0f, card.fontScaleX, 0.0001f);
        assertFalse(card.state.inShrink);
    }

    @Test
    public void cjkCardStoppingByHeightWhileStillOverSixLinesSkipsOuterDuplicatePass() {
        // 10 lines with short 14px height: at 1.00 height=140 > 95; at 0.85 lines=9, height=107.1;
        // at 0.80 lines=8, height=89.6 <= 95 -> stops with lines > 6 and descriptionScale = 0.80.
        // Outer initializeDescription() Postfix MUST see descriptionScale < 1.0 and skip!
        FakeCardHarness card = new FakeCardHarness(true, 10, 14.0f);
        card.initializeDescription();

        assertEquals(5, card.layoutCalls);
        assertEquals(0.80f, card.descriptionScale, 0.0001f);
        assertEquals(8, card.currentLines);
        assertEquals(1.0f, card.fontScaleX, 0.0001f);
    }

    @Test
    public void shortCardSkipsHeightMeasurementCompletely() {
        FakeCardHarness card = new FakeCardHarness(true, 5, 25.0f);
        card.initializeDescription();

        assertEquals(1, card.layoutCalls);
        assertEquals(0, card.heightMeasurements);
        assertEquals(1.0f, card.descriptionScale, 0.0001f);
    }

    @Test
    public void directInitializeDescriptionCnCallStillShrinksLinearly() {
        FakeCardHarness card = new FakeCardHarness(true, 16, 30.0f);
        card.initializeDescriptionCN();

        assertEquals(1 + BaseModShrinkDescriptionCompatPatches.MAX_DEPTH, card.layoutCalls);
        assertEquals(0.50f, card.descriptionScale, 0.0001f);
        assertEquals(1.0f, card.fontScaleX, 0.0001f);
    }

    @Test
    public void subsequentRelayoutResetsScaleAndRecomputesCleanly() {
        FakeCardHarness card = new FakeCardHarness(true, 16, 30.0f);
        card.initializeDescription();
        assertEquals(0.50f, card.descriptionScale, 0.0001f);
        assertEquals(11, card.layoutCalls);

        // Simulate calling initializeDescription() again after upgrade() or onMoveToDiscard().
        card.initializeDescription();
        assertEquals(0.50f, card.descriptionScale, 0.0001f);
        assertEquals(22, card.layoutCalls);
        assertEquals(1.0f, card.fontScaleX, 0.0001f);
    }

    @Test
    public void englishLayoutRemainsLinearAndMatchesScale() {
        FakeCardHarness card = new FakeCardHarness(false, 16, 30.0f);
        card.initializeDescription();

        assertEquals(1 + BaseModShrinkDescriptionCompatPatches.MAX_DEPTH, card.layoutCalls);
        assertEquals(0.50f, card.descriptionScale, 0.0001f);
        assertEquals(1.0f, card.fontScaleX, 0.0001f);
    }

    @Test
    public void exceptionDuringRelayoutRestoresFontScaleAndReentrancyFlag() {
        FakeCardHarness card = new FakeCardHarness(true, 16, 30.0f);
        card.throwOnLayoutCall = 3;
        try {
            card.initializeDescription();
            fail("Expected simulated layout failure");
        } catch (IllegalStateException expected) {
            assertEquals("simulated layout failure", expected.getMessage());
        }
        assertEquals(1.0f, card.fontScaleX, 0.0001f);
        assertEquals(1.0f, card.fontScaleY, 0.0001f);
        assertFalse(card.state.inShrink);
    }
}
