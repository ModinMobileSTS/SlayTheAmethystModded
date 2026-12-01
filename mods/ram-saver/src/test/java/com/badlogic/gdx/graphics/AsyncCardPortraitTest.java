package com.badlogic.gdx.graphics;

import com.badlogic.gdx.Application;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.g2d.TextureAtlas.AtlasRegion;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.badlogic.gdx.utils.GdxNativesLoader;
import com.megacrit.cardcrawl.core.CardCrawlGame;
import com.megacrit.cardcrawl.localization.LocalizedStrings;
import optispire.*;
import optispire.patches.AsyncCardPortraits;
import optispire.patches.PlayerCardTextureResidencyTest.TestCard;
import optispire.patches.PlayerCardTextureResidencyTest.TestLanguage;
import org.junit.*;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import sun.misc.Unsafe;

import static org.junit.Assert.*;

/** Calls used by the actual portrait/update patches, with real PNG bytes, a controlled worker and mock GL. */
public class AsyncCardPortraitTest extends RamSaverTestSupport {
    private final Thread render = Thread.currentThread();
    private final AtomicInteger renderReads = new AtomicInteger();
    private BoundedTextureDecoderTest.ManualExecutor worker;
    private BoundedTextureDecoder<PngTextureDecoder.Pixels> queue;
    private final Class<?> budget = Class.forName("optispire.patches.FirstCombatPrewarmBudget");
    public AsyncCardPortraitTest() throws ClassNotFoundException {}

    @Before public void start() throws Exception {
        GdxNativesLoader.load();
        Gdx.app = proxy(Application.class, (name, args) ->
                name.equals("getType") ? Application.ApplicationType.Android : null);
        worker = new BoundedTextureDecoderTest.ManualExecutor();
        queue = new BoundedTextureDecoder<>(worker, 2 * 1024 * 1024, 2);
        set(TextureDecodeService.class, "decoder", queue);
        set(budget, "claimed", false);
        set(budget, "cooldownFrames", 0);
    }
    @After public void stop() throws Exception {
        AsyncCardPortraits.Dispose.Prefix();
        worker.drainWorker();
        assertEquals(0, queue.reservedBytes());
        assertEquals(0, queue.pendingCount());
        set(TextureDecodeService.class, "decoder", null);
    }
    private Texture texture(String name) throws Exception {
        return texture(name, 2, 2);
    }

    private Texture texture(String name, int w, int h) throws Exception {
        byte[] data = PngFixtures.image(w, h, 4, new byte[w * h * 4], 0);
        return new Texture(new MemoryFile(name, data) {
            public InputStream read() {
                if (Thread.currentThread() == render) renderReads.incrementAndGet();
                return super.read();
            }
        });
    }

    @Test public void sharedAtlasMissNeverWaitsAndReadyArtReplacesThePlaceholderOnce() throws Exception {
        Texture a = texture("cards/cards2.png"), b = texture("cards/cards2.png");
        RamSaver.markPortraitTexture(a);
        renderReads.set(0);
        assertTrue(RamSaver.prewarmTexture(a.getRamSaverKey(), true, TextureDecodeService.RUN));
        assertNull(RamSaver.getExistingTexture(a.getRamSaverKey())); // No synchronous prewarm.
        assertTrue(AsyncCardPortraits.needsPlaceholder(a, 50));
        assertTrue(AsyncCardPortraits.needsPlaceholder(b, 50));
        assertEquals(1, queue.pendingCount());
        AsyncCardPortraits.finishVisible(51);
        assertTrue(live.isEmpty());
        worker.drainWorker();
        assertTrue(AsyncCardPortraits.needsPlaceholder(b, 51)); // Even READY does not upload inside draw.
        AsyncCardPortraits.finishVisible(52);
        assertFalse(AsyncCardPortraits.needsPlaceholder(a, 52));
        assertFalse(AsyncCardPortraits.needsPlaceholder(b, 52));
        assertSame(a.getRealTexture(), b.getRealTexture());
        assertEquals(1, generated);
        assertEquals(0, renderReads.get());
    }

    @Test public void fullQueueAndCardsLeavingTheScreenDoNotForceLoads() throws Exception {
        Texture a = texture("a.png"), b = texture("b.png"), c = texture("c.png");
        renderReads.set(0);
        for (Texture t : new Texture[] {a, b, c}) assertTrue(AsyncCardPortraits.needsPlaceholder(t, 1));
        assertEquals(2, queue.pendingCount());
        worker.drainWorker();
        assertTrue(AsyncCardPortraits.needsPlaceholder(b, 4));
        AsyncCardPortraits.finishVisible(4); // Drop invisible a, upload b.
        assertNull(RamSaver.getExistingTexture(a.getRamSaverKey()));
        assertTrue(AsyncCardPortraits.needsPlaceholder(c, 4));
        worker.drainWorker();
        AsyncCardPortraits.finishVisible(4); // Cannot publish another page in the same update.
        assertNull(RamSaver.getExistingTexture(c.getRamSaverKey()));
        assertEquals(0, renderReads.get());
        AsyncCardPortraits.finishVisible(10);
        assertEquals(0, queue.reservedBytes());
    }

    @Test public void unsupportedSourceBypassesQueueAndContextLossDropsReadyPixels() throws Exception {
        assertFalse(AsyncCardPortraits.needsPlaceholder(texture("legacy.jpg"), 1));
        Texture t = texture("visible.png");
        assertTrue(AsyncCardPortraits.needsPlaceholder(t, 1));
        worker.drainWorker();
        Texture.invalidateAllTextures(Gdx.app);
        AsyncCardPortraits.finishVisible(2);
        assertTrue(live.isEmpty());
        assertEquals(0, queue.reservedBytes());
        assertTrue(AsyncCardPortraits.needsPlaceholder(t, 2));
    }

    @Test public void prewarmFirstAndVisibleFirstDecodeTheSameIndexedFileOnce() throws Exception {
        String original = System.getProperty("ramsaver.decode.enabled");
        System.setProperty("ramsaver.decode.enabled", "true");
        try {
            for (boolean prewarmFirst : new boolean[]{true, false}) {
                Texture t = new Texture(new MemoryFile("indexed-" + prewarmFirst + ".png",
                        PngTextureDecoderTest.indexed(8, new byte[9])));
                String key = t.getRamSaverKey();
                if (prewarmFirst) {
                    RamSaver.prewarmTexture(key, true, TextureDecodeService.RUN);
                    worker.drainWorker(); // Even a job finished before the portrait request must be reusable.
                }
                assertTrue(AsyncCardPortraits.needsPlaceholder(t, 1));
                if (!prewarmFirst) RamSaver.prewarmTexture(key, true, TextureDecodeService.RUN);
                worker.drainWorker();
                assertEquals(BoundedTextureDecoder.State.READY, queue.state(key));
                assertEquals(1, queue.pendingCount());
                TextureDecodeService.cancel(key, TextureDecodeService.RUN);
                assertEquals(BoundedTextureDecoder.State.READY, queue.state(key));
                set(budget, "claimed", false); set(budget, "cooldownFrames", 0);
                AsyncCardPortraits.finishVisible(2);
                assertFalse(AsyncCardPortraits.needsPlaceholder(t, 2));
            }
        } finally {
            if (original == null) System.clearProperty("ramsaver.decode.enabled");
            else System.setProperty("ramsaver.decode.enabled", original);
        }
    }

    public static class PortraitBatch extends SpriteBatch {
        List<TextureRegion> draws;
        List<Float> alphas;
        List<Color> colors;
        float r, g, b, alpha;
        @Override public void setColor(float r, float g, float b, float a) { this.r = r; this.g = g; this.b = b; this.alpha = a; }
        @Override public void setColor(Color color) { this.r = color.r; this.g = color.g; this.b = color.b; this.alpha = color.a; }
        @Override public void draw(TextureRegion region, float x, float y, float ox, float oy, float w,
                                   float h, float sx, float sy, float angle) {
            draws.add(region);
            alphas.add(alpha);
            if (colors != null) colors.add(new Color(r, g, b, alpha));
        }
    }

    @Test public void selectedPlaceholderLoadsOnceAndInvalidCustomArtFallsBack() throws Exception {
        final String mode = "ramsaver.card_art.placeholder", path = "ramsaver.card_art.placeholder_file";
        String oldMode = System.getProperty(mode), oldPath = System.getProperty(path);
        com.badlogic.gdx.Files oldFiles = Gdx.files;
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("placeholder");
        try {
            java.io.File custom = dir.resolve("import.png").toFile();
            java.nio.file.Files.write(custom.toPath(), PngFixtures.image(5, 3, 4, new byte[60], 0));
            java.io.File assets = new java.io.File(AsyncCardPortraitTest.class.getClassLoader()
                    .getResource("optispire/art/black.png").toURI()).getParentFile();
            Gdx.files = proxy(com.badlogic.gdx.Files.class, (name, args) -> {
                String arg = (String) args[0];
                if ("absolute".equals(name)) return new com.badlogic.gdx.files.FileHandle(arg);
                if ("classpath".equals(name)) return new com.badlogic.gdx.files.FileHandle(
                        new java.io.File(assets, new java.io.File(arg).getName()));
                return null;
            });
            System.setProperty(path, custom.getAbsolutePath());
            for (String style : new String[]{null, "card_bg", "black", "custom", "builtin", "damaged"}) {
                if ("damaged".equals(style)) java.nio.file.Files.write(custom.toPath(), new byte[]{0});
                if (style == null) System.clearProperty(mode);
                else System.setProperty(mode, "damaged".equals(style) ? "custom" : style);
                int before = generated;
                AsyncCardPortraits.Update.Postfix();
                assertTrue((Boolean) field(AsyncCardPortraits.class, "placeholderReady"));
                TextureRegion page = (TextureRegion)field(AsyncCardPortraits.class, "emblem");
                if ("custom".equals(style)) {
                    assertNotNull(page);
                    Texture t = page.getTexture();
                    assertFalse(t.isFake);
                    assertEquals(5, t.getWidth());
                } else if ("black".equals(style)) {
                    assertNotNull(page);
                    Texture t = page.getTexture();
                    assertFalse(t.isFake);
                    assertEquals(1, t.getWidth());
                    Pixmap pixel = new Pixmap(((com.badlogic.gdx.graphics.glutils.FileTextureData)t.getTextureData()).getFileHandle());
                    try { assertEquals(0x000000ff, pixel.getPixel(0, 0)); } finally { pixel.dispose(); }
                } else if ("builtin".equals(style)) {
                    assertNotNull(page);
                    Texture t = page.getTexture();
                    assertFalse(t.isFake);
                    assertEquals("gilded-spire.png", ((com.badlogic.gdx.graphics.glutils.FileTextureData)t.getTextureData()).getFileHandle().name());
                } else {
                    assertNull("card_bg mode loads no extra placeholder texture", page);
                    if (!"damaged".equals(style)) assertEquals(before, generated);
                    assertTrue(live.isEmpty());
                }
                int uploads = generated;
                AsyncCardPortraits.Update.Postfix();
                assertEquals(uploads, generated);
                AsyncCardPortraits.Dispose.Prefix();
                assertTrue(live.isEmpty());
            }
        } finally {
            if (oldMode == null) System.clearProperty(mode); else System.setProperty(mode, oldMode);
            if (oldPath == null) System.clearProperty(path); else System.setProperty(path, oldPath);
            Gdx.files = oldFiles;
            java.nio.file.Files.deleteIfExists(dir.resolve("import.png"));
            java.nio.file.Files.deleteIfExists(dir);
        }
    }

    @Test public void onlyCardThatShowedEmblemBlendsAndThenReturnsToNativeDraw() throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true);
        Unsafe unsafe = (Unsafe) f.get(null);
        LocalizedStrings previous = CardCrawlGame.languagePack;
        CardCrawlGame.languagePack = (TestLanguage)unsafe.allocateInstance(TestLanguage.class);
        long[] frameId = {10L};
        com.badlogic.gdx.Graphics oldGraphics = Gdx.graphics;
        Gdx.graphics = proxy(com.badlogic.gdx.Graphics.class, (name, args) -> {
            if ("getFrameId".equals(name)) return frameId[0];
            if ("getRawDeltaTime".equals(name)) return delta;
            return null;
        });
        try {
            TestCard first = (TestCard)unsafe.allocateInstance(TestCard.class);
            TestCard other = (TestCard)unsafe.allocateInstance(TestCard.class);
            Texture texture = texture("cards/shared.png");
            first.portrait = other.portrait = new AtlasRegion(texture, 0, 0, 2, 2);
            TextureRegion emblem = new TextureRegion(new Texture(new MockData(1)));
            set(AsyncCardPortraits.class, "emblem", emblem);
            set(AsyncCardPortraits.class, "placeholderReady", true);
            PortraitBatch batch = (PortraitBatch)unsafe.allocateInstance(PortraitBatch.class);
            batch.draws = new ArrayList<>(); batch.alphas = new ArrayList<>();
            Color tint = new Color(1, 1, 1, .6f);

            // Show placeholder across 3 frames (>= 50 ms) so it uses the crisp 80 ms crossfade.
            set(AsyncCardPortraits.class, "frameNanos", 900_000_000L);
            for (int i = 0; i < 3; i++) {
                frameId[0] = 10L + i;
                AsyncCardPortraits.Portrait.Prefix(first, batch, null, tint);
            }
            assertEquals(3, batch.draws.size());
            worker.drainWorker();
            frameId[0] = 13L;
            AsyncCardPortraits.finishVisible(frameId[0]);
            int uploads = generated;
            assertFalse(AsyncCardPortraits.Portrait.Prefix(other, batch, null, tint).isPresent());
            set(AsyncCardPortraits.class, "frameNanos", 1_000_000_000L);
            AsyncCardPortraits.Portrait.Prefix(first, batch, null, tint); // start, still fully emblem
            batch.draws.clear(); batch.alphas.clear();
            set(AsyncCardPortraits.class, "frameNanos", 1_040_000_000L); // 40 ms midpoint of 80 ms fade
            AsyncCardPortraits.Portrait.Prefix(first, batch, null, tint);
            assertEquals(java.util.Arrays.asList(first.portrait, emblem), batch.draws);
            float overlay = batch.alphas.get(1);
            assertEquals(.3f, overlay, .0001f);
            assertEquals(.3f, batch.alphas.get(0) * (1f - overlay), .0001f);
            assertEquals(.6f, batch.alpha, 0f);
            assertEquals(.6f, tint.a, 0f);
            set(AsyncCardPortraits.class, "frameNanos", 1_080_000_000L);
            assertFalse(AsyncCardPortraits.Portrait.Prefix(first, batch, null, tint).isPresent());
            assertEquals(uploads, generated);
        } finally {
            Gdx.graphics = oldGraphics;
            CardCrawlGame.languagePack = previous;
        }
    }

    @Test public void briefPlaceholderHitSnapsImmediatelyWithoutFade() throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true);
        Unsafe unsafe = (Unsafe) f.get(null);
        LocalizedStrings previous = CardCrawlGame.languagePack;
        CardCrawlGame.languagePack = (TestLanguage)unsafe.allocateInstance(TestLanguage.class);
        long[] frameId = {1L};
        com.badlogic.gdx.Graphics oldGraphics = Gdx.graphics;
        Gdx.graphics = proxy(com.badlogic.gdx.Graphics.class, (name, args) -> {
            if ("getFrameId".equals(name)) return frameId[0];
            if ("getRawDeltaTime".equals(name)) return delta;
            return null;
        });
        try {
            TestCard card = (TestCard)unsafe.allocateInstance(TestCard.class);
            Texture texture = texture("cards/fast-hit.png");
            card.portrait = new AtlasRegion(texture, 0, 0, 2, 2);
            set(AsyncCardPortraits.class, "emblem", new TextureRegion(new Texture(new MockData(1))));
            PortraitBatch batch = (PortraitBatch)unsafe.allocateInstance(PortraitBatch.class);
            batch.draws = new ArrayList<>(); batch.alphas = new ArrayList<>();
            Color tint = new Color(1, 1, 1, 1f);

            set(AsyncCardPortraits.class, "frameNanos", 1_000_000_000L);
            assertTrue(AsyncCardPortraits.Portrait.Prefix(card, batch, null, tint).isPresent());
            worker.drainWorker();
            frameId[0] = 2L;
            AsyncCardPortraits.finishVisible(frameId[0]);
            // Still within 2 frames and < 50 ms: skip fade and return directly to native draw.
            set(AsyncCardPortraits.class, "frameNanos", 1_020_000_000L);
            assertFalse(AsyncCardPortraits.Portrait.Prefix(card, batch, null, tint).isPresent());
        } finally {
            Gdx.graphics = oldGraphics;
            CardCrawlGame.languagePack = previous;
        }
    }

    @Test public void cardBgStyleSkipsColdDrawThenFadesRealPortraitDirectlyInOverBackground() throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe"); f.setAccessible(true);
        Unsafe unsafe = (Unsafe) f.get(null);
        LocalizedStrings previous = CardCrawlGame.languagePack;
        CardCrawlGame.languagePack = (TestLanguage)unsafe.allocateInstance(TestLanguage.class);
        long[] frameId = {10L};
        com.badlogic.gdx.Graphics oldGraphics = Gdx.graphics;
        Gdx.graphics = proxy(com.badlogic.gdx.Graphics.class, (name, args) -> {
            if ("getFrameId".equals(name)) return frameId[0];
            if ("getRawDeltaTime".equals(name)) return delta;
            return null;
        });
        try {
            Texture texture = texture("cards/card-bg.png");
            set(AsyncCardPortraits.class, "emblem", null);
            set(AsyncCardPortraits.class, "placeholderReady", true);
            PortraitBatch batch = (PortraitBatch)unsafe.allocateInstance(PortraitBatch.class);
            batch.draws = new ArrayList<>(); batch.alphas = new ArrayList<>(); batch.colors = new ArrayList<>();
            Color tint = new Color(0.8f, 0.9f, 1.0f, 0.6f);

            TestCard card = (TestCard)unsafe.allocateInstance(TestCard.class);
            card.portrait = new AtlasRegion(texture, 0, 0, 2, 2);

            // Cold loading across 3 frames: intercepts renderPortrait and draws nothing (reveals renderCardBg).
            set(AsyncCardPortraits.class, "frameNanos", 900_000_000L);
            for (int i = 0; i < 3; i++) {
                frameId[0] = 10L + i;
                assertTrue(AsyncCardPortraits.Portrait.Prefix(card, batch, null, tint).isPresent());
            }
            assertTrue("card_bg mode must draw nothing over renderCardBg while cold", batch.draws.isEmpty());

            worker.drainWorker();
            frameId[0] = 13L;
            AsyncCardPortraits.finishVisible(frameId[0]);

            // Start of 80 ms fade: still progress=0 -> draws nothing.
            set(AsyncCardPortraits.class, "frameNanos", 1_000_000_000L);
            assertTrue(AsyncCardPortraits.Portrait.Prefix(card, batch, null, tint).isPresent());
            assertTrue(batch.draws.isEmpty());

            // 40 ms midpoint: single real-portrait draw at half card alpha, then batch color restored.
            set(AsyncCardPortraits.class, "frameNanos", 1_040_000_000L);
            assertTrue(AsyncCardPortraits.Portrait.Prefix(card, batch, null, tint).isPresent());
            assertEquals(java.util.Collections.singletonList(card.portrait), batch.draws);
            assertEquals(0.3f, batch.alphas.get(0), 0.0001f);
            assertEquals(tint.r, batch.r, 0.0001f);
            assertEquals(tint.g, batch.g, 0.0001f);
            assertEquals(tint.b, batch.b, 0.0001f);
            assertEquals(tint.a, batch.alpha, 0.0001f);

            // 80 ms complete: returns directly to native draw.
            set(AsyncCardPortraits.class, "frameNanos", 1_080_000_000L);
            assertFalse(AsyncCardPortraits.Portrait.Prefix(card, batch, null, tint).isPresent());
        } finally {
            Gdx.graphics = oldGraphics;
            CardCrawlGame.languagePack = previous;
        }
    }

    @Test public void smallReadyPortraitsBatchUploadWithinBudgetWhileLargeAtlasKeepsCooldown() throws Exception {
        // Use a larger staging budget so 5 small 250x190 cards + 1 large 1024x1024 atlas can decode.
        BoundedTextureDecoder<PngTextureDecoder.Pixels> bigQueue =
                new BoundedTextureDecoder<>(worker, 32 * 1024 * 1024, 16);
        set(TextureDecodeService.class, "decoder", bigQueue);
        try {
            Texture[] small = new Texture[5];
            for (int i = 0; i < small.length; i++) {
                small[i] = texture("mod/small-" + i + ".png", 250, 190);
                assertTrue(AsyncCardPortraits.needsPlaceholder(small[i], 1));
            }
            worker.drainWorker();
            set(budget, "claimed", false); set(budget, "cooldownFrames", 0);
            AsyncCardPortraits.finishVisible(1);
            for (Texture t : small) {
                assertNotNull("Small card should upload in the same frame batch",
                        RamSaver.getExistingTexture(t.getRamSaverKey()));
            }
            assertEquals("Small batch under time/byte budget should not impose 2-frame cooldown",
                    0, field(budget, "cooldownFrames"));

            // Now test a large >2 MiB atlas (1024x1024 = 4 MiB): uploads 1 and sets full 2-clean-updates cooldown.
            Texture atlasA = texture("cards/big-a.png", 1024, 1024);
            Texture atlasB = texture("cards/big-b.png", 1024, 1024);
            assertTrue(AsyncCardPortraits.needsPlaceholder(atlasA, 2));
            assertTrue(AsyncCardPortraits.needsPlaceholder(atlasB, 2));
            worker.drainWorker();
            set(budget, "claimed", false); set(budget, "cooldownFrames", 0);
            AsyncCardPortraits.finishVisible(2);
            assertNotNull(RamSaver.getExistingTexture(atlasA.getRamSaverKey()));
            assertNull("Second large atlas must wait for cooldown", RamSaver.getExistingTexture(atlasB.getRamSaverKey()));
            assertEquals(3, field(budget, "cooldownFrames"));
            bigQueue.shutdown(); worker.drainWorker();
        } finally {
            set(TextureDecodeService.class, "decoder", queue);
        }
    }

    @Test public void nonBlockingPrefetchAndDeckPrewarmAvoidPlaceholdersWhenDecodeEnabled() throws Exception {
        String original = System.getProperty("ramsaver.decode.enabled");
        System.setProperty("ramsaver.decode.enabled", "true");
        BoundedTextureDecoder<PngTextureDecoder.Pixels> bigQueue =
                new BoundedTextureDecoder<>(worker, 16 * 1024 * 1024, 16);
        set(TextureDecodeService.class, "decoder", bigQueue);
        try {
            // 1. Marked deck portraits now prewarm asynchronously when decode.enabled=true (zero render reads).
            Texture deckCard = texture("mod/deck-card.png", 64, 64);
            RamSaver.markPortraitTexture(deckCard);
            renderReads.set(0);
            assertFalse("First call queues background decode",
                    RamSaver.prewarmTexture(deckCard.getRamSaverKey(), true, TextureDecodeService.RUN));
            worker.drainWorker();
            assertTrue("Second call uploads READY native page",
                    RamSaver.prewarmTexture(deckCard.getRamSaverKey(), true, TextureDecodeService.RUN));
            assertNotNull(RamSaver.getExistingTexture(deckCard.getRamSaverKey()));
            assertEquals(0, renderReads.get());

            // 2. Non-blocking prefetch (e.g., BattleDeckPatch / DrawCardAction / Shop / Reward) warms before render.
            Texture upcoming = texture("mod/upcoming-draw.png", 250, 190);
            assertTrue(AsyncCardPortraits.prefetchTexture(upcoming, 10));
            worker.drainWorker();
            set(budget, "claimed", false); set(budget, "cooldownFrames", 0);
            AsyncCardPortraits.finishVisible(11);
            assertFalse("Prefetched card is warm before first render", AsyncCardPortraits.needsPlaceholder(upcoming, 12));
            assertEquals(0, renderReads.get());

            // 3. Under run pressure, prefetched jobs are canceled and new prefetches are skipped.
            Texture pressured = texture("mod/under-pressure.png", 64, 64);
            assertTrue(AsyncCardPortraits.prefetchTexture(pressured, 12));
            RunTextureResidency.updatePressure(Long.MAX_VALUE, 95, 100, 0L);
            AsyncCardPortraits.finishVisible(13);
            assertFalse(AsyncCardPortraits.prefetchTexture(texture("mod/after-pressure.png", 64, 64), 13));
            assertEquals(0, bigQueue.pendingCount());
            bigQueue.shutdown(); worker.drainWorker();
        } finally {
            set(TextureDecodeService.class, "decoder", queue);
            if (original == null) System.clearProperty("ramsaver.decode.enabled");
            else System.setProperty("ramsaver.decode.enabled", original);
        }
    }

    @Test public void allCardPortraitPrefetchPatchTargetsExistAndAreUnambiguous() throws Exception {
        for (Class<?> patchClass : optispire.patches.CardPortraitPrefetch.class.getDeclaredClasses()) {
            for (com.evacipated.cardcrawl.modthespire.lib.SpirePatch2 patch :
                    patchClass.getAnnotationsByType(com.evacipated.cardcrawl.modthespire.lib.SpirePatch2.class)) {
                int count = 0;
                for (java.lang.reflect.Method method : patch.clz().getDeclaredMethods()) {
                    if (!method.getName().equals(patch.method())) continue;
                    Class<?>[] types = patch.paramtypez();
                    boolean unspecified = types.length == 1 && types[0] == void.class;
                    if (unspecified || java.util.Arrays.equals(types, method.getParameterTypes())) count++;
                }
                assertEquals(patchClass.getSimpleName() + " -> " + patch.clz().getName() + "." + patch.method(), 1, count);
            }
        }
    }
}
