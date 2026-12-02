package optispire;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.RealTexture;
import com.badlogic.gdx.graphics.g2d.Gdx2DPixmap;
import com.badlogic.gdx.graphics.glutils.FileTextureData;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Render-thread facade. The lease transfers a fully initialized, exclusively owned CPU page. */
public final class TextureDecodeService {
    public static final int RUN = 1, FIRST_COMBAT = 2, VISIBLE_PORTRAIT = BoundedTextureDecoder.VISIBLE;
    private static ExecutorService executor;
    private static BoundedTextureDecoder<PngTextureDecoder.Pixels> decoder;
    private static boolean stopped;

    private TextureDecodeService() { }

    private static BoundedTextureDecoder<PngTextureDecoder.Pixels> decoder() {
        if (decoder == null && !stopped) {
            executor = Executors.newSingleThreadExecutor(task -> {
                Thread thread = new Thread(task, "RamSaver-PNG-decode");
                thread.setDaemon(true);
                return thread;
            });
            decoder = new BoundedTextureDecoder<>(executor,
                    property("ramsaver.decode.staging_mb", 96, 1, 256) * 1024L * 1024L,
                    property("ramsaver.decode.max_pending", 16, 1, 64));
        }
        return decoder;
    }

    public static BoundedTextureDecoder.State request(String key, RamSaver.FileTextureSupplier supplier, int scope) {
        // Overridden suppliers may have different semantics. Never call their code off-thread.
        boolean enabled = scope == VISIBLE_PORTRAIT ? RamSaverFeatures.ASYNC_CARD_ART
                : Boolean.parseBoolean(System.getProperty("ramsaver.decode.enabled", "true"));
        if (stopped || !enabled || !supports(supplier) || Gdx.gl20 == null)
            return BoundedTextureDecoder.State.FALLBACK;
        // A merged job keeps its original source. Capability must not depend on who asked first.
        return decoder().request(key, new ReadyPageSource(supplier.file), scope);
    }

    private static final class ReadyPageSource implements BoundedTextureDecoder.Source<PngTextureDecoder.Pixels> {
        // Trigger gdx2d's one-time blend/scale initialization HERE on the requesting game
        // thread. The worker uses only its allocator + an exclusively owned direct buffer.
        static { Gdx2DPixmap.toGlFormat(Gdx2DPixmap.GDX2D_FORMAT_RGBA8888); }
        final com.badlogic.gdx.files.FileHandle file;
        final PngTextureDecoder png;
        volatile boolean canceled;
        ReadyPageSource(com.badlogic.gdx.files.FileHandle file) {
            this.file = file;
            png = new PngTextureDecoder(file, RamSaverFeatures.ASYNC_CARD_ART);
        }
        public long probe() throws Exception { return png.probe(); }
        public long retainedBytes(PngTextureDecoder.Pixels pixels, long probedBytes) {
            // Once stageNative drops the Java byte[], only the single native RGBA/RGB page remains.
            return Math.min(probedBytes, pixels.pixelBytes());
        }
        public void cancel() { canceled = true; png.cancel(); }
        public PngTextureDecoder.Pixels decode() throws Exception {
            PngTextureDecoder.Pixels pixels = png.decode();
            boolean ready = false;
            try {
                if (canceled) throw new java.io.IOException("Canceled before staging");
                pixels.stageNative(file);
                ready = true;
                return pixels;
            } finally { if (!ready) pixels.close(); }
        }
    }

    public static boolean supports(RamSaver.FileTextureSupplier supplier) {
        return supplier != null && supplier.getClass() == RamSaver.FileTextureSupplier.class
                && supplier.file.extension().equalsIgnoreCase("png");
    }

    public static BoundedTextureDecoder.State state(String key) {
        return decoder == null ? BoundedTextureDecoder.State.MISSING : decoder.state(key);
    }

    public static long readyPixelBytes(String key) {
        return decoder == null ? 0L : decoder.readyMeasure(key, PngTextureDecoder.Pixels::pixelBytes);
    }

    /** Demand never waits: take an already-published result, or invalidate it before synchronous fallback. */
    static BoundedTextureDecoder<PngTextureDecoder.Pixels>.Lease take(String key) {
        if (decoder == null) return null;
        BoundedTextureDecoder<PngTextureDecoder.Pixels>.Lease lease = decoder.take(key);
        if (lease == null) decoder.cancel(key);
        return lease;
    }

    static RealTexture upload(RamSaver.FileTextureSupplier supplier, PngTextureDecoder.Pixels pixels) {
        Pixmap pixmap = pixels.takeUploadPixmap();
        // Keep ownership until the whole upload finishes, including glGen/bind/prepare failures.
        StagedData data = null;
        try {
            data = new StagedData(supplier, pixmap);
            RealTexture texture = new RealTexture(data);
            texture.format = supplier.format;
            texture.useMipMaps = supplier.useMipMaps;
            return texture;
        } finally {
            try { if (data != null) data.releaseInitial(); }
            finally { pixmap.dispose(); }
        }
    }

    /** FileTextureData preserves managed reload/source attribution; only the initial pixels are borrowed. */
    private static final class StagedData extends FileTextureData {
        private boolean initial = true;
        StagedData(RamSaver.FileTextureSupplier supplier, Pixmap pixmap) {
            super(supplier.file, pixmap, supplier.format, supplier.useMipMaps);
        }
        public boolean disposePixmap() { return !initial; }
        void releaseInitial() {
            // A failure before consumePixmap must not leave a disposed Pixmap in managed data.
            if (isPrepared()) consumePixmap();
            initial = false;
        }
    }

    public static void cancel(String key) { if (decoder != null) decoder.cancel(key); }
    public static void cancel(String key, int scope) { if (decoder != null) decoder.cancel(key, scope); }
    public static void cancelScope(int scope) { if (decoder != null) decoder.cancelScope(scope); }
    public static void cancelPendingScope(int scope) { if (decoder != null) decoder.cancelPendingScope(scope); }
    public static void cancelAll() { if (decoder != null) decoder.cancelAll(); }
    public static long reservedBytes() { return decoder == null ? 0L : decoder.reservedBytes(); }
    public static void shutdown() {
        stopped = true;
        if (decoder != null) decoder.shutdown();
        if (executor != null) executor.shutdownNow(); // no join on render thread
    }
    private static int property(String name, int fallback, int min, int max) {
        try { return Math.max(min, Math.min(max, Integer.parseInt(System.getProperty(name, "" + fallback)))); }
        catch (NumberFormatException ignored) { return fallback; }
    }
}
