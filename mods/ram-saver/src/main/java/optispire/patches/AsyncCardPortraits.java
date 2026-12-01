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
import optispire.RunTextureResidency;
import optispire.TextureDecodeService;

import java.lang.reflect.Field;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Render-thread only. Decode by page; transition only cards that actually waited for cold art. */
public final class AsyncCardPortraits {
    private static final int SCOPE = TextureDecodeService.VISIBLE_PORTRAIT;
    private static final int MAX_VISIBLE_JOBS = 16;
    private static final int MAX_PREFETCH_KEYS = 16;
    private static final long PREFETCH_TTL_FRAMES = 240L;
    private static final long SMALL_UPLOAD_BUDGET_BYTES = 2L * 1024L * 1024L;
    private static final int SMALL_UPLOAD_MAX_COUNT = 8;
    private static final long SMALL_UPLOAD_BUDGET_NANOS = 2_000_000L;
    private static final boolean TRACE = Boolean.getBoolean("ramsaver.card_art.trace");
    private static final String EMBLEM = "optispire/art/gilded-spire.png";
    private static final String BLACK = "optispire/art/black.png";
    private static final long FADE_NANOS = 80_000_000L;
    private static final long INSTANT_SWAP_NANOS = 50_000_000L;
    private static final int INSTANT_SWAP_MAX_FRAMES = 2;

    private static final Field PORTRAIT_IMG_FIELD = findPortraitImgField();

    private static final Map<String, Visible> visible = new LinkedHashMap<>();
    private static final Map<String, Prefetch> prefetched = new LinkedHashMap<>();
    private static final Map<AbstractCard, Fade> fades = new IdentityHashMap<>();
    private static TextureRegion emblem;
    private static boolean placeholderReady;
    private static long frameNanos;

    private static final class Visible { long lastFrame; }

    private static final class Prefetch {
        final RamSaver.FileTextureSupplier supplier;
        final long createdFrame;
        long expiresFrame;
        boolean enqueued;
        Prefetch(RamSaver.FileTextureSupplier supplier, long createdFrame, long expiresFrame, boolean enqueued) {
            this.supplier = supplier;
            this.createdFrame = createdFrame;
            this.expiresFrame = expiresFrame;
            this.enqueued = enqueued;
        }
    }

    private static final class Fade {
        final Object portrait;
        final long shownStart;
        long lastFrame, start;
        int placeholderFrames;
        boolean started;
        Fade(Object portrait, long shownStart) {
            this.portrait = portrait;
            this.shownStart = shownStart;
        }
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
        if (!RamSaverFeatures.ASYNC_CARD_ART || card.isLocked || (!placeholderReady && emblem == null)) {
            return SpireReturn.Continue();
        }
        Texture texture = region == null ? standalone : region.getTexture();
        long frame = Gdx.graphics.getFrameId();
        long now = frameNanos != 0L ? frameNanos : (frameNanos = System.nanoTime());
        Object portrait = region == null ? standalone : region;
        Fade fade = fades.get(card);
        float progress = 0f;
        if (needsPlaceholder(texture, frame)) {
            if (fade == null || fade.portrait != portrait) {
                fades.put(card, fade = new Fade(portrait, now));
                fade.placeholderFrames = 1;
            } else if (frame != fade.lastFrame) {
                fade.placeholderFrames++;
            }
            fade.started = false;
        } else {
            if (fade == null) return SpireReturn.Continue();
            if (fade.portrait != portrait || frame < fade.lastFrame || frame - fade.lastFrame > 2) {
                fades.remove(card);
                return SpireReturn.Continue();
            }
            if (!fade.started) {
                long shownElapsed = now - fade.shownStart;
                if (fade.placeholderFrames <= INSTANT_SWAP_MAX_FRAMES
                        && shownElapsed >= 0L && shownElapsed < INSTANT_SWAP_NANOS) {
                    fades.remove(card);
                    return SpireReturn.Continue();
                }
                fade.start = now;
                fade.started = true;
            }
            float t = (now - fade.start) / (float) FADE_NANOS;
            if (t >= 1f) {
                fades.remove(card);
                return SpireReturn.Continue();
            }
            progress = t * t * (3f - 2f * t);
        }
        fade.lastFrame = frame;

        float scale = card.drawScale * Settings.scale;
        if (emblem == null) {
            // Card-background mode: renderCardBg already painted the card's native background color
            // underneath the portrait frame. Skip drawing while cold, then fade the real art in.
            if (progress <= 0f) return SpireReturn.Return(null);
            try {
                sb.setColor(tint.r, tint.g, tint.b, tint.a * progress);
                drawRealPortrait(card, sb, region, standalone, scale);
            } finally {
                sb.setColor(tint);
            }
            return SpireReturn.Return(null);
        }

        float overlayAlpha = tint.a * (1f - progress);
        try {
            if (progress > 0f) {
                // Source-over: the placeholder attenuates the real layer underneath. Compensate
                // so partially transparent cards keep their original opacity throughout.
                float realAlpha = overlayAlpha < 1f ? tint.a * progress / (1f - overlayAlpha) : 0f;
                sb.setColor(tint.r, tint.g, tint.b, realAlpha);
                drawRealPortrait(card, sb, region, standalone, scale);
            }
            sb.setColor(tint.r, tint.g, tint.b, overlayAlpha);
            sb.draw(emblem, card.current_x - 125f, card.current_y - 23f, 125f, 23f,
                    250f, 190f, scale, scale, card.angle);
        } finally {
            sb.setColor(tint); // Same batch state as the native portrait draw.
        }
        return SpireReturn.Return(null);
    }

    private static void drawRealPortrait(AbstractCard card, SpriteBatch sb, AtlasRegion region,
                                         Texture standalone, float scale) {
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

    public static boolean needsPlaceholder(Texture texture, long frame) {
        if (!RamSaverFeatures.ASYNC_CARD_ART || texture == null || !texture.isFake) return false;
        String key = texture.getRamSaverKey();
        if (key == null || RamSaver.getExistingTexture(key) != null) return false;
        RamSaver.FileTextureSupplier supplier = RamSaver.getTextureSupplier(key);
        if (!TextureDecodeService.supports(supplier)) return false;
        Visible job = visible.get(key);
        if (job == null) {
            // Backpressure keeps the placeholder; never turn saturation into a synchronous read.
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

    /** Non-blocking speculative decode for upcoming/soon-visible cards; obeys RUN scope and pressure. */
    public static void prefetchCard(AbstractCard card) {
        if (!RamSaverFeatures.ASYNC_CARD_ART || card == null || card.isLocked || Gdx.gl20 == null) return;
        Texture texture = portraitTextureOf(card);
        if (texture == null) return;
        long frame = Gdx.graphics == null ? 0L : Gdx.graphics.getFrameId();
        prefetchTexture(texture, frame);
    }

    public static void prefetchCards(List<AbstractCard> cards, int maxCards) {
        if (!RamSaverFeatures.ASYNC_CARD_ART || cards == null || cards.isEmpty() || maxCards <= 0
                || Gdx.gl20 == null || RunTextureResidency.isUnderPressure()) return;
        long frame = Gdx.graphics == null ? 0L : Gdx.graphics.getFrameId();
        int limit = Math.min(cards.size(), maxCards);
        for (int i = 0; i < limit; i++) {
            AbstractCard card = cards.get(i);
            if (card != null && !card.isLocked) prefetchTexture(portraitTextureOf(card), frame);
        }
    }

    public static void prefetchCardsFromTop(List<AbstractCard> cards, int maxCards) {
        if (!RamSaverFeatures.ASYNC_CARD_ART || cards == null || cards.isEmpty() || maxCards <= 0
                || Gdx.gl20 == null || RunTextureResidency.isUnderPressure()) return;
        long frame = Gdx.graphics == null ? 0L : Gdx.graphics.getFrameId();
        for (int i = cards.size() - 1, remaining = maxCards; i >= 0 && remaining > 0; i--, remaining--) {
            AbstractCard card = cards.get(i);
            if (card != null && !card.isLocked) prefetchTexture(portraitTextureOf(card), frame);
        }
    }

    public static boolean prefetchTexture(Texture texture, long frame) {
        if (!RamSaverFeatures.ASYNC_CARD_ART || texture == null || !texture.isFake) return false;
        if (RunTextureResidency.isUnderPressure()) return false;
        String key = texture.getRamSaverKey();
        if (key == null || RamSaver.getExistingTexture(key) != null) return false;
        if (visible.containsKey(key)) return true;
        Prefetch existing = prefetched.get(key);
        if (existing != null) {
            existing.expiresFrame = frame + PREFETCH_TTL_FRAMES;
            return true;
        }
        RamSaver.FileTextureSupplier supplier = RamSaver.getTextureSupplier(key);
        if (!TextureDecodeService.supports(supplier)) return false;
        if (prefetched.size() >= MAX_PREFETCH_KEYS) {
            Iterator<Map.Entry<String, Prefetch>> oldest = prefetched.entrySet().iterator();
            if (oldest.hasNext()) {
                String evicted = oldest.next().getKey();
                oldest.remove();
                TextureDecodeService.cancel(evicted, TextureDecodeService.RUN);
            }
        }
        State state = TextureDecodeService.request(key, supplier, TextureDecodeService.RUN);
        if (state == State.FALLBACK) return false;
        prefetched.put(key, new Prefetch(supplier, frame, frame + PREFETCH_TTL_FRAMES, state != State.MISSING));
        trace("prefetch", frame, key);
        return true;
    }

    private static Texture portraitTextureOf(AbstractCard card) {
        if (Settings.PLAYTESTER_ART_MODE && card.jokePortrait != null) {
            return card.jokePortrait.getTexture();
        }
        if (card.portrait != null) return card.portrait.getTexture();
        if (PORTRAIT_IMG_FIELD != null) {
            try {
                return (Texture) PORTRAIT_IMG_FIELD.get(card);
            } catch (IllegalAccessException | RuntimeException ignored) { }
        }
        return null;
    }

    @SpirePatch2(clz = CardCrawlGame.class, method = "update")
    public static class Update {
        public static void Postfix() {
            if (!RamSaverFeatures.ASYNC_CARD_ART || Gdx.gl20 == null) return;
            if (!placeholderReady) {
                // Eager, managed, small and shared when a texture style is selected; null for card_bg.
                Texture t = loadPlaceholder();
                if (t != null) {
                    t.setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
                    emblem = new TextureRegion(t);
                }
                placeholderReady = true;
            }
        }
    }

    private static Texture loadPlaceholder() {
        String style = System.getProperty("ramsaver.card_art.placeholder", "card_bg");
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
        if ("builtin".equals(style)) return loadPage(Gdx.files.classpath(EMBLEM));
        if ("black".equals(style)) return loadPage(Gdx.files.classpath(BLACK));
        return null;
    }

    private static Texture loadPage(FileHandle file) {
        return new Texture(new FileTextureData(file, null, null, false));
    }

    public static void finishVisible(long frame) {
        frameNanos = System.nanoTime();
        if (!fades.isEmpty()) {
            Iterator<Fade> fading = fades.values().iterator();
            while (fading.hasNext()) {
                long last = fading.next().lastFrame;
                if (frame < last || frame - last > 2) fading.remove();
            }
        }
        Iterator<Map.Entry<String, Visible>> vit = visible.entrySet().iterator();
        while (vit.hasNext()) {
            Map.Entry<String, Visible> entry = vit.next();
            String key = entry.getKey();
            State state = TextureDecodeService.state(key);
            if (frame < entry.getValue().lastFrame || frame - entry.getValue().lastFrame > 2
                    || state == State.MISSING || RamSaver.getExistingTexture(key) != null) {
                TextureDecodeService.cancel(key, SCOPE);
                vit.remove();
            }
        }
        prunePrefetched(frame);
        if (FirstCombatPrewarmBudget.canTextureStep()) {
            uploadReadyBatch(frame);
        }
        pumpPrefetchQueue();
    }

    private static void prunePrefetched(long frame) {
        if (prefetched.isEmpty()) return;
        if (RunTextureResidency.isUnderPressure()) {
            for (String key : prefetched.keySet()) TextureDecodeService.cancel(key, TextureDecodeService.RUN);
            prefetched.clear();
            return;
        }
        Iterator<Map.Entry<String, Prefetch>> it = prefetched.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Prefetch> entry = it.next();
            String key = entry.getKey();
            Prefetch p = entry.getValue();
            State state = TextureDecodeService.state(key);
            if (frame < p.createdFrame || frame > p.expiresFrame || RamSaver.getExistingTexture(key) != null
                    || (p.enqueued && (state == State.MISSING || state == State.FALLBACK))) {
                TextureDecodeService.cancel(key, TextureDecodeService.RUN);
                it.remove();
            }
        }
    }

    private static void pumpPrefetchQueue() {
        if (prefetched.isEmpty() || RunTextureResidency.isUnderPressure()) return;
        Iterator<Map.Entry<String, Prefetch>> it = prefetched.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Prefetch> entry = it.next();
            Prefetch p = entry.getValue();
            if (p.enqueued) continue;
            State state = TextureDecodeService.request(entry.getKey(), p.supplier, TextureDecodeService.RUN);
            if (state == State.FALLBACK) {
                it.remove();
            } else if (state == State.PENDING || state == State.READY) {
                p.enqueued = true;
            } else {
                break; // Decoder slot cap still full; try again next update.
            }
        }
    }

    private static void uploadReadyBatch(long frame) {
        int uploadedCount = 0;
        long uploadedBytes = 0L;
        long uploadStart = 0L;

        Iterator<Map.Entry<String, Visible>> vit = visible.entrySet().iterator();
        while (vit.hasNext()) {
            Map.Entry<String, Visible> entry = vit.next();
            String key = entry.getKey();
            State state = TextureDecodeService.state(key);
            if (state != State.READY && state != State.FALLBACK) continue;
            long estBytes = state == State.READY ? TextureDecodeService.readyPixelBytes(key) : Long.MAX_VALUE;
            boolean small = state == State.READY && estBytes > 0L && estBytes <= SMALL_UPLOAD_BUDGET_BYTES;
            if (!small) {
                if (uploadedCount > 0) continue;
                if (!FirstCombatPrewarmBudget.tryTextureStep()) return;
                vit.remove();
                prefetched.remove(key);
                RamSaver.getTexture(null, key, true);
                if (TRACE) trace(state.name(), frame, key);
                return;
            }
            if (uploadedCount > 0 && (uploadedCount >= SMALL_UPLOAD_MAX_COUNT
                    || uploadedBytes + estBytes > SMALL_UPLOAD_BUDGET_BYTES)) {
                break;
            }
            if (uploadedCount == 0) {
                if (!FirstCombatPrewarmBudget.trySmallTextureStep()) return;
                uploadStart = System.nanoTime();
            }
            vit.remove();
            prefetched.remove(key);
            RamSaver.getTexture(null, key, true);
            if (TRACE) trace(state.name(), frame, key);
            uploadedCount++;
            uploadedBytes += estBytes;
            if (System.nanoTime() - uploadStart >= SMALL_UPLOAD_BUDGET_NANOS) {
                FirstCombatPrewarmBudget.escalateToFullCooldown();
                return;
            }
        }

        if (uploadedCount >= SMALL_UPLOAD_MAX_COUNT || RunTextureResidency.isUnderPressure() || prefetched.isEmpty()) return;
        Iterator<Map.Entry<String, Prefetch>> pit = prefetched.entrySet().iterator();
        while (pit.hasNext()) {
            Map.Entry<String, Prefetch> entry = pit.next();
            String key = entry.getKey();
            if (TextureDecodeService.state(key) != State.READY) continue;
            long estBytes = TextureDecodeService.readyPixelBytes(key);
            boolean small = estBytes > 0L && estBytes <= SMALL_UPLOAD_BUDGET_BYTES;
            if (!small) {
                if (uploadedCount > 0) continue;
                if (!FirstCombatPrewarmBudget.tryTextureStep()) return;
                pit.remove();
                RamSaver.getTexture(null, key, true);
                if (TRACE) trace("PREFETCH_READY", frame, key);
                return;
            }
            if (uploadedCount > 0 && (uploadedCount >= SMALL_UPLOAD_MAX_COUNT
                    || uploadedBytes + estBytes > SMALL_UPLOAD_BUDGET_BYTES)) {
                break;
            }
            if (uploadedCount == 0) {
                if (!FirstCombatPrewarmBudget.trySmallTextureStep()) return;
                uploadStart = System.nanoTime();
            }
            pit.remove();
            RamSaver.getTexture(null, key, true);
            if (TRACE) trace("PREFETCH_READY", frame, key);
            uploadedCount++;
            uploadedBytes += estBytes;
            if (System.nanoTime() - uploadStart >= SMALL_UPLOAD_BUDGET_NANOS) {
                FirstCombatPrewarmBudget.escalateToFullCooldown();
                return;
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
            for (String key : prefetched.keySet()) TextureDecodeService.cancel(key, TextureDecodeService.RUN);
            visible.clear();
            prefetched.clear();
            fades.clear();
            frameNanos = 0L;
            placeholderReady = false;
            if (emblem != null) { emblem.getTexture().dispose(); emblem = null; }
        }
    }

    private static Field findPortraitImgField() {
        try {
            Field f = AbstractCard.class.getDeclaredField("portraitImg");
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }
}
