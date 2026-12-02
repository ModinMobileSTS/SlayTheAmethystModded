package io.stamethyst.compatmod.compatibility;

import basemod.patches.com.megacrit.cardcrawl.cards.AbstractCard.ShrinkLongDescription;

import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.evacipated.cardcrawl.modthespire.lib.SpirePrefixPatch;
import com.evacipated.cardcrawl.modthespire.lib.SpireReturn;
import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.cards.DescriptionLine;
import com.megacrit.cardcrawl.core.Settings;
import com.megacrit.cardcrawl.helpers.FontHelper;

import java.util.List;

/**
 * Eliminates the O(2^MAX_DEPTH) exponential recursion in BaseMod's
 * {@code ShrinkLongDescription$ShrinkInitializeDescription} for CJK languages
 * ({@code Settings.lineBreakViaCharacter == true}).
 *
 * <p>Upstream BaseMod attaches both {@code Prefix} and {@code Postfix} to both
 * {@code AbstractCard.initializeDescription()} and {@code AbstractCard.initializeDescriptionCN()}.
 * Because {@code initializeDescription()} delegates to {@code initializeDescriptionCN()} under CJK,
 * both postfixes execute on every call level after resetting {@code FontHelper.cardDescFont_N}
 * scale back to {@code 1.0f}, causing up to {@code 2^11 - 1 = 2,047} redundant re-layouts per card.
 *
 * <p>This patch replaces that nested recursion with an iterative shrink loop guarded by a
 * per-thread re-entrancy flag, bounding re-layouts to at most {@code MAX_DEPTH} (10) steps while
 * preserving the exact final {@code descriptionScale} and wrapped lines.
 */
public final class BaseModShrinkDescriptionCompatPatches {
    static final int MAX_LINES_WITHOUT_SHRINK = 6;
    static final int MAX_DEPTH = 10;
    static final float SCALE_STEP = 0.05f;
    static final float BASE_TARGET_HEIGHT = 95.0f;

    private static final String ENABLED_PROP =
        "amethyst.runtime_compat.fix_basemod_shrink_description_recursion";
    private static final boolean ENABLED = readBooleanSystemProperty(ENABLED_PROP, true);

    private static final ThreadLocal<ShrinkState> STATE = new ThreadLocal<ShrinkState>() {
        @Override
        protected ShrinkState initialValue() {
            return new ShrinkState();
        }
    };

    private BaseModShrinkDescriptionCompatPatches() {
    }

    @SpirePatch2(
        cls = "basemod.patches.com.megacrit.cardcrawl.cards.AbstractCard.ShrinkLongDescription$ShrinkInitializeDescription",
        method = "Prefix",
        paramtypez = {AbstractCard.class},
        requiredModId = "basemod",
        optional = true
    )
    public static class ShrinkInitializeDescriptionPrefixPatch {
        @SpirePrefixPatch
        public static SpireReturn<Void> Prefix(Object[] __args) {
            if (!ENABLED) {
                return SpireReturn.Continue();
            }
            if (STATE.get().inShrink) {
                // Prevent BaseMod's Prefix from resetting descriptionScale back to 1.0f while
                // our iterative shrink loop re-runs card.initializeDescription().
                return SpireReturn.Return(null);
            }
            return SpireReturn.Continue();
        }
    }

    @SpirePatch2(
        cls = "basemod.patches.com.megacrit.cardcrawl.cards.AbstractCard.ShrinkLongDescription$ShrinkInitializeDescription",
        method = "Postfix",
        paramtypez = {AbstractCard.class},
        requiredModId = "basemod",
        optional = true
    )
    public static class ShrinkInitializeDescriptionPostfixPatch {
        @SpirePrefixPatch
        public static SpireReturn<Void> Prefix(Object[] __args) {
            if (!ENABLED) {
                return SpireReturn.Continue();
            }
            AbstractCard card = extractCard(__args);
            if (card != null) {
                handlePostfix(card);
            }
            return SpireReturn.Return(null);
        }
    }

    private static void handlePostfix(final AbstractCard card) {
        final ShrinkState state = STATE.get();
        if (state.inShrink) {
            return;
        }
        if (card.description == null || card.description.size() <= MAX_LINES_WITHOUT_SHRINK) {
            return;
        }
        final BitmapFont font = FontHelper.cardDescFont_N;
        if (font == null || font.getData() == null) {
            return;
        }
        float currentScale = readDescriptionScale(card);
        if (currentScale < 1.0f) {
            // Under CJK, initializeDescription() delegates to initializeDescriptionCN().
            // The inner CN Postfix has already shrunk the card to its final descriptionScale (< 1.0f),
            // so the outer initializeDescription() Postfix must not run a duplicate pass.
            return;
        }
        final float targetHeight = BASE_TARGET_HEIGHT * Settings.scale;
        shrinkIteratively(state, targetHeight, new CardLayoutAdapter() {
            @Override
            public int lineCount() {
                return card.description == null ? 0 : card.description.size();
            }

            @Override
            public float measureHeight() {
                return descriptionHeight(font, card.description, state.glyphLayout);
            }

            @Override
            public float getCardScale() {
                return readDescriptionScale(card);
            }

            @Override
            public void setCardScale(float scale) {
                ShrinkLongDescription.Scale.descriptionScale.set(card, scale);
            }

            @Override
            public float getFontScaleX() {
                return font.getData().scaleX;
            }

            @Override
            public float getFontScaleY() {
                return font.getData().scaleY;
            }

            @Override
            public void setFontScale(float scaleX, float scaleY) {
                font.getData().setScale(scaleX, scaleY);
            }

            @Override
            public void relayout() {
                card.initializeDescription();
            }
        });
    }

    static boolean shrinkIteratively(ShrinkState state, float targetHeight, CardLayoutAdapter adapter) {
        if (state.inShrink) {
            return false;
        }
        if (adapter.lineCount() <= MAX_LINES_WITHOUT_SHRINK) {
            return false;
        }
        if (adapter.getCardScale() < 1.0f) {
            return false;
        }
        if (adapter.measureHeight() <= targetHeight) {
            return false;
        }
        float previousScaleX = adapter.getFontScaleX();
        float previousScaleY = adapter.getFontScaleY();
        state.inShrink = true;
        try {
            for (int depth = 1; depth <= MAX_DEPTH; depth++) {
                float nextScale = 1.0f - depth * SCALE_STEP;
                adapter.setFontScale(nextScale, nextScale);
                adapter.setCardScale(nextScale);
                adapter.relayout();
                if (adapter.lineCount() <= MAX_LINES_WITHOUT_SHRINK
                    || adapter.measureHeight() <= targetHeight) {
                    break;
                }
            }
            return true;
        } finally {
            adapter.setFontScale(previousScaleX, previousScaleY);
            state.inShrink = false;
        }
    }

    private static float readDescriptionScale(AbstractCard card) {
        Float scale = ShrinkLongDescription.Scale.descriptionScale.get(card);
        return scale == null ? 1.0f : scale;
    }

    private static float descriptionHeight(
        BitmapFont font,
        List<DescriptionLine> lines,
        GlyphLayout layout
    ) {
        if (lines == null || lines.isEmpty()) {
            return 0.0f;
        }
        float total = 0.0f;
        for (int i = 0; i < lines.size(); i++) {
            DescriptionLine line = lines.get(i);
            if (line == null) {
                continue;
            }
            String text = line.getText();
            layout.setText(font, text == null ? "" : text);
            total += layout.height;
        }
        return total;
    }

    private static AbstractCard extractCard(Object[] args) {
        if (args == null || args.length == 0 || !(args[0] instanceof AbstractCard)) {
            return null;
        }
        return (AbstractCard) args[0];
    }

    private static boolean readBooleanSystemProperty(String key, boolean defaultValue) {
        String value = System.getProperty(key);
        if (value == null || value.trim().length() == 0) {
            return defaultValue;
        }
        return "true".equalsIgnoreCase(value)
            || "1".equals(value)
            || "yes".equalsIgnoreCase(value)
            || "on".equalsIgnoreCase(value);
    }

    static final class ShrinkState {
        boolean inShrink;
        final GlyphLayout glyphLayout = new GlyphLayout();
    }

    interface CardLayoutAdapter {
        int lineCount();
        float measureHeight();
        float getCardScale();
        void setCardScale(float scale);
        float getFontScaleX();
        float getFontScaleY();
        void setFontScale(float scaleX, float scaleY);
        void relayout();
    }
}
