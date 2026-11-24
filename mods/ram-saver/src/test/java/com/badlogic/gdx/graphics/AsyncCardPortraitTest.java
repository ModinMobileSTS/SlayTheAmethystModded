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
        byte[] data = PngFixtures.image(2, 2, 4, new byte[16], 0);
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
        float alpha;
        @Override public void setColor(float r, float g, float b, float a) { alpha = a; }
        @Override public void setColor(Color color) { alpha = color.a; }
        @Override public void draw(TextureRegion r, float x, float y, float ox, float oy, float w,
                                   float h, float sx, float sy, float angle) {
            draws.add(r); alphas.add(alpha);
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
            for (String style : new String[]{null, "black", "custom", "builtin", "damaged"}) {
                if ("damaged".equals(style)) java.nio.file.Files.write(custom.toPath(), new byte[]{0});
                if (style == null) System.clearProperty(mode);
                else System.setProperty(mode, "damaged".equals(style) ? "custom" : style);
                AsyncCardPortraits.Update.Postfix();
                TextureRegion page = (TextureRegion)field(AsyncCardPortraits.class, "emblem");
                Texture t = page.getTexture();
                assertFalse(t.isFake);
                if ("custom".equals(style)) assertEquals(5, t.getWidth());
                else if (!"builtin".equals(style)) {
                    assertEquals(1, t.getWidth());
                    Pixmap pixel = new Pixmap(((com.badlogic.gdx.graphics.glutils.FileTextureData)t.getTextureData()).getFileHandle());
                    try { assertEquals(0x000000ff, pixel.getPixel(0, 0)); } finally { pixel.dispose(); }
                } else assertEquals("gilded-spire.png", ((com.badlogic.gdx.graphics.glutils.FileTextureData)t.getTextureData()).getFileHandle().name());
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
        try {
            TestCard first = (TestCard)unsafe.allocateInstance(TestCard.class);
            TestCard other = (TestCard)unsafe.allocateInstance(TestCard.class);
            Texture texture = texture("cards/shared.png");
            first.portrait = other.portrait = new AtlasRegion(texture, 0, 0, 2, 2);
            TextureRegion emblem = new TextureRegion(new Texture(new MockData(1)));
            set(AsyncCardPortraits.class, "emblem", emblem);
            PortraitBatch batch = (PortraitBatch)unsafe.allocateInstance(PortraitBatch.class);
            batch.draws = new ArrayList<>(); batch.alphas = new ArrayList<>();
            Color tint = new Color(1, 1, 1, .6f);

            AsyncCardPortraits.Portrait.Prefix(first, batch, null, tint);
            assertEquals(java.util.Collections.singletonList(emblem), batch.draws);
            worker.drainWorker();
            AsyncCardPortraits.finishVisible(0);
            int uploads = generated;
            assertFalse(AsyncCardPortraits.Portrait.Prefix(other, batch, null, tint).isPresent());
            set(AsyncCardPortraits.class, "frameNanos", 1_000_000_000L);
            AsyncCardPortraits.Portrait.Prefix(first, batch, null, tint); // start, still fully emblem
            batch.draws.clear(); batch.alphas.clear();
            set(AsyncCardPortraits.class, "frameNanos", 1_090_000_000L);
            AsyncCardPortraits.Portrait.Prefix(first, batch, null, tint);
            assertEquals(java.util.Arrays.asList(first.portrait, emblem), batch.draws);
            float overlay = batch.alphas.get(1);
            assertEquals(.3f, overlay, .0001f);
            assertEquals(.3f, batch.alphas.get(0) * (1f - overlay), .0001f);
            assertEquals(.6f, batch.alpha, 0f);
            assertEquals(.6f, tint.a, 0f);
            set(AsyncCardPortraits.class, "frameNanos", 1_180_000_000L);
            assertFalse(AsyncCardPortraits.Portrait.Prefix(first, batch, null, tint).isPresent());
            assertEquals(uploads, generated);
        } finally { CardCrawlGame.languagePack = previous; }
    }
}
