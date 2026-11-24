package optispire.patches;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureAtlas.AtlasRegion;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.graphics.glutils.FileTextureData;
import com.evacipated.cardcrawl.modthespire.lib.SpirePatch2;
import com.evacipated.cardcrawl.modthespire.lib.SpireReturn;
import com.megacrit.cardcrawl.cards.AbstractCard;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.core.Settings;
import optispire.BoundedTextureDecoder.State;
import optispire.RamSaver;
import optispire.RamSaverFeatures;
import optispire.TextureDecodeService;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Render-thread only. Decode by page; transition only cards that actually displayed the emblem. */
public final class AsyncCardPortraits {
    private static final int SCOPE = TextureDecodeService.VISIBLE_PORTRAIT;
    private static final int MAX_VISIBLE_JOBS = 8;
    private static final boolean TRACE = Boolean.getBoolean("ramsaver.card_art.trace");
    private static final String EMBLEM = "optispire/art/gilded-spire.png";
    private static final Map<String, Visible> visible = new LinkedHashMap<>();
    private static TextureRegion emblem;
    private static class Visible { long lastFrame; }
    private static final long FADE_NANOS = 180_000_000L;
    private static final Map<AbstractCard, Fade> fades = new IdentityHashMap<>();
    private static long frameNanos;
    private static final class Fade {
        final Object portrait;
        long lastFrame, start;
        boolean started;
        Fade(Object portrait) { this.portrait = portrait; }
    }

    @SpirePatch2(clz = AbstractCard.class, method = "renderPortrait")
    public static class Portrait {
        public static SpireReturn<Void> Prefix(AbstractCard __instance, SpriteBatch sb,
                                                Texture ___portraitImg, Color ___renderColor) {
            return draw(__instance, sb, __instance.portrait, ___portraitImg, ___renderColor);
        }
    }

    @SpirePatch2(clz = AbstractCard.class, method = "renderJokePortrait")
    public static class BetaPortrait {
        public static SpireReturn<Void> Prefix(AbstractCard __instance, SpriteBatch sb,
                                                Texture ___portraitImg, Color ___renderColor) {
            return draw(__instance, sb, __instance.jokePortrait, ___portraitImg, ___renderColor);
        }
    }

    private static SpireReturn<Void> draw(AbstractCard card, SpriteBatch sb, AtlasRegion region,
                                           Texture standalone, Color tint) {
        if (!RamSaverFeatures.ASYNC_CARD_ART || card.isLocked || emblem == null) return SpireReturn.Continue();
        Texture texture = region == null ? standalone : region.getTexture();
        long frame = Gdx.graphics.getFrameId();
        Object portrait = region == null ? standalone : region;
        Fade fade = fades.get(card);
        float progress = 0f;
        if (needsPlaceholder(texture, frame)) {
            if (fade == null || fade.portrait != portrait) fades.put(card, fade = new Fade(portrait));
            fade.started = false;
        } else {
            if (fade == null) return SpireReturn.Continue();
            if (fade.portrait != portrait || frame < fade.lastFrame || frame - fade.lastFrame > 2) {
                fades.remove(card);
                return SpireReturn.Continue();
            }
            if (!fade.started) { fade.start = frameNanos; fade.started = true; }
            float t = (frameNanos - fade.start) / (float)FADE_NANOS;
            if (t >= 1f) {
                fades.remove(card);
                return SpireReturn.Continue();
            }
            progress = t * t * (3f - 2f * t);
        }
        fade.lastFrame = frame;

        float scale = card.drawScale * Settings.scale;
        float overlayAlpha = tint.a * (1f - progress);
        try {
            if (progress > 0f) {
                // Source-over: the emblem attenuates the real layer underneath. Compensate
                // so partially transparent cards keep their original opacity throughout.
                float realAlpha = overlayAlpha < 1f ? tint.a * progress / (1f - overlayAlpha) : 0f;
                sb.setColor(tint.r, tint.g, tint.b, realAlpha);
                if (region != null) {
                    AtlasRegion layout = card.portrait == null ? region : card.portrait;
                    sb.draw(region, card.current_x - layout.packedWidth / 2f,
                            card.current_y - layout.packedHeight / 2f + 72f, region.packedWidth / 2f,
                            region.packedHeight / 2f - 72f, region.packedWidth, region.packedHeight,
                            scale, scale, card.angle);
                } else {
                    sb.draw(standalone, card.current_x - 125f, card.current_y - 23f, 125f, 23f,
                            250f, 190f, scale, scale, card.angle, 0, 0, 250, 190, false, false);
                }
            }
            sb.setColor(tint.r, tint.g, tint.b, overlayAlpha);
            sb.draw(emblem, card.current_x - 125f, card.current_y - 23f, 125f, 23f,
                    250f, 190f, scale, scale, card.angle);
        } finally {
            sb.setColor(tint); // Same batch state as the native portrait draw.
        }
        return SpireReturn.Return(null);
    }

    public static boolean needsPlaceholder(Texture texture, long frame) {
        if (!RamSaverFeatures.ASYNC_CARD_ART || texture == null || !texture.isFake) return false;
        String key = texture.getRamSaverKey();
        if (key == null || RamSaver.getExistingTexture(key) != null) return false;
        RamSaver.FileTextureSupplier supplier = RamSaver.getTextureSupplier(key);
        if (!TextureDecodeService.supports(supplier)) return false;
        Visible job = visible.get(key);
        if (job == null) {
            // Backpressure draws the emblem too; never turn saturation into a synchronous read.
            if (visible.size() == MAX_VISIBLE_JOBS) return true;
            State state = TextureDecodeService.request(key, supplier, SCOPE);
            if (state == State.MISSING) return true;
            job = new Visible();
            visible.put(key, job);
            trace("placeholder", frame, key);
        }
        job.lastFrame = frame;
        return true;
    }

    @SpirePatch2(clz = CardCrawlGame.class, method = "update")
    public static class Update {
        public static void Postfix() {
            if (!RamSaverFeatures.ASYNC_CARD_ART || Gdx.gl20 == null) return;
            if (emblem == null) {
                // Eager, managed, small and shared: the placeholder itself can never be a lazy miss.
                Texture t = loadPlaceholder();
                t.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
                emblem = new TextureRegion(t);
            }
        }
    }

    private static Texture loadPlaceholder() {
        String style = System.getProperty("ramsaver.card_art.placeholder", "black");
        if ("custom".equals(style)) {
            String path = System.getProperty("ramsaver.card_art.placeholder_file", "");
            if (!path.isEmpty()) {
                try {
                    return loadPage(Gdx.files.absolute(path));
                } catch (RuntimeException ignored) {
                    // An unavailable or damaged imported image must not prevent gameplay.
                }
            }
        }
        return loadPage(Gdx.files.classpath("builtin".equals(style) ? EMBLEM : "optispire/art/black.png"));
    }

    private static Texture loadPage(FileHandle file) {
        return new Texture(new FileTextureData(file, null, null, false));
    }

    public static void finishVisible(long frame) {
        if (!fades.isEmpty()) {
            frameNanos = System.nanoTime();
            Iterator<Fade> fading = fades.values().iterator();
            while (fading.hasNext()) {
                long last = fading.next().lastFrame;
                if (frame < last || frame - last > 2) fading.remove();
            }
        }
        Iterator<Map.Entry<String, Visible>> it = visible.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Visible> entry = it.next();
            String key = entry.getKey();
            State state = TextureDecodeService.state(key);
            if (frame < entry.getValue().lastFrame || frame - entry.getValue().lastFrame > 2
                    || state == State.MISSING || RamSaver.getExistingTexture(key) != null) {
                TextureDecodeService.cancel(key, SCOPE);
                it.remove();
            } else if ((state == State.READY || state == State.FALLBACK) && FirstCombatPrewarmBudget.tryTextureStep()) {
                // READY consumes the decoded lease. Invalid/unsupported PNGs get one ordinary
                // compatibility attempt here, outside draw. One upload then two clear updates.
                it.remove();
                RamSaver.getTexture(null, key, true);
                if (TRACE) trace(state.name(), frame, key);
                break;
            }
        }
    }

    private static void trace(String event, long frame, String key) {
        if (TRACE) System.out.println("[portrait] " + event + " frame=" + frame
                + " timeMs=" + System.currentTimeMillis() + " key=" + key);
    }

    @SpirePatch2(clz = CardCrawlGame.class, method = "dispose")
    public static class Dispose {
        public static void Prefix() {
            if (!RamSaverFeatures.ASYNC_CARD_ART) return;
            TextureDecodeService.cancelScope(SCOPE);
            visible.clear();
            fades.clear();
            if (emblem != null) { emblem.getTexture().dispose(); emblem = null; }
        }
    }
}
