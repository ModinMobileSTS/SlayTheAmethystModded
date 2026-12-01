package optispire;

import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.ResourceLifecycleTimings;
import com.badlogic.gdx.graphics.g2d.Gdx2DPixmap;
import com.badlogic.gdx.graphics.Pixmap;
import java.nio.ByteBuffer;
import java.io.*;
import java.util.Arrays;
import java.util.zip.CRC32;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/** Streaming, unpremultiplied PNG decoding. Only post-decode staging uses a private native page. */
public final class PngTextureDecoder implements BoundedTextureDecoder.Source<PngTextureDecoder.Pixels> {
    private static final long SIGNATURE = 0x89504e470d0a1a0aL;
    private final FileHandle file;
    private final boolean allowIndexed;
    private int width, height, channels, indexDepth;
    private volatile boolean canceled;

    public PngTextureDecoder(FileHandle file) { this(file, false); }
    public PngTextureDecoder(FileHandle file, boolean allowIndexed) {
        this.file = file;
        this.allowIndexed = allowIndexed;
    }
    public void cancel() { canceled = true; }

    public static final class Pixels implements AutoCloseable {
        public final int width, height, channels;
        private byte[] bytes;
        private Gdx2DPixmap nativePage;
        public Pixels(int width, int height, int channels, byte[] bytes) {
            this.width = width; this.height = height; this.channels = channels; this.bytes = bytes;
        }
        /** Conservative RGBA byte estimate for upload budgeting. */
        public long pixelBytes() { return (long) width * height * 4L; }
        public byte[] bytes() {
            if (bytes == null) throw new IllegalStateException("Pixels released");
            return bytes;
        }
        void stageNative(FileHandle file) {
            byte[] src = bytes();
            if ((channels != 3 && channels != 4) || width <= 0 || height <= 0 || src.length % channels != 0
                    || (long)width * height != src.length / channels)
                throw new IllegalArgumentException("Expected a complete decoded RGB/RGBA page");
            long t = ResourceLifecycleTimings.ENABLED ? ResourceLifecycleTimings.begin("texture_stage", "allocate_pixmap", file.path(), "worker-full-overwrite") : 0L;
            try {
                nativePage = new Gdx2DPixmap(width, height, channels == 3
                        ? Gdx2DPixmap.GDX2D_FORMAT_RGB888 : Gdx2DPixmap.GDX2D_FORMAT_RGBA8888);
            } finally { if (t != 0L) ResourceLifecycleTimings.end(t, -1, src.length, nativePage != null); }
            t = ResourceLifecycleTimings.ENABLED ? ResourceLifecycleTimings.begin("texture_stage", "copy_pixels", file.path(), "worker-first-touch") : 0L;
            boolean copied = false;
            try {
                ByteBuffer dest = nativePage.getPixels();
                if (dest.remaining() != src.length) throw new IllegalStateException("Unexpected native pixel buffer size");
                dest.put(src).position(0);
                copied = true;
                bytes = null;
            } finally { if (t != 0L) ResourceLifecycleTimings.end(t, -1, src.length, copied); }
        }
        Pixmap takeUploadPixmap() {
            if (nativePage == null || bytes != null) throw new IllegalStateException("No complete upload page");
            Pixmap owner = new Pixmap(nativePage);
            nativePage = null;
            return owner;
        }
        public void close() {
            bytes = null;
            if (nativePage != null) { nativePage.dispose(); nativePage = null; }
        }
    }

    public long probe() throws IOException {
        long t = ResourceLifecycleTimings.ENABLED ? ResourceLifecycleTimings.begin("texture_stage", "probe", file.path(), "worker-header") : 0L;
        boolean ok = false;
        try (Chunks png = new Chunks(file.read(), () -> canceled)) {
            int[] header = png.header(allowIndexed);
            width = header[0]; height = header[1]; channels = header[2]; indexDepth = header[3];
            long area = (long) width * height;
            // Heap output, two filter rows, native staging + format/mipmap/downscale temporaries.
            // Oversize/overflow never reaches decode. Native zlib workspace gets a fixed allowance.
            ok = true;
            if (area > Integer.MAX_VALUE / 4) return Long.MAX_VALUE;
            long rgba = area * 4;
            return rgba * 4 + (long) width * channels * 2 + 128 * 1024;
        } finally { if (t != 0L) ResourceLifecycleTimings.end(t, -1, -1, ok); }
    }

    public Pixels decode() throws IOException {
        if (!ResourceLifecycleTimings.ENABLED) return decode(file.read());
        // Streaming decode includes interleaved reads. Subtract its child read spans to
        // obtain exclusive decode time; never buffer the entire compressed image for tracing.
        long t = ResourceLifecycleTimings.begin("texture_stage", "decode_stream", file.path(), "worker-inclusive");
        Pixels pixels = null;
        try { return pixels = decode(timedInput()); }
        finally { ResourceLifecycleTimings.end(t, -1, pixels == null ? 0 : pixels.bytes().length, pixels != null); }
    }

    private InputStream timedInput() {
        long t = ResourceLifecycleTimings.begin("texture_stage", "read", file.path(), "worker-open");
        InputStream raw = null;
        try { raw = file.read(); }
        finally { ResourceLifecycleTimings.end(t, -1, 0, raw != null); }
        return new BufferedInputStream(new FilterInputStream(raw) {
            @Override public int read(byte[] dst, int off, int len) throws IOException {
                long read = ResourceLifecycleTimings.begin("texture_stage", "read", file.path(), "worker-refill");
                int n = -2;
                try { return n = super.read(dst, off, len); }
                finally { ResourceLifecycleTimings.end(read, -1, Math.max(0,n), n >= -1); }
            }
        }, 65536);
    }

    private Pixels decode(InputStream stream) throws IOException {
        try (Chunks png = new Chunks(stream, () -> canceled)) {
            if (!Arrays.equals(new int[] {width, height, channels, indexDepth}, png.header(allowIndexed)))
                throw new IOException("PNG changed after reservation");
            png.startData(indexDepth);
            int outStride = Math.multiplyExact(width, channels);
            int stride = indexDepth == 0 ? outStride : (int)(((long) width * indexDepth + 7) / 8);
            int bpp = indexDepth == 0 ? channels : 1;
            byte[] pixels = new byte[Math.multiplyExact(outStride, height)];
            byte[] row = new byte[stride], previous = new byte[stride];
            Inflater inflater = new Inflater();
            try {
                InflaterInputStream input = new InflaterInputStream(png, inflater, 8192);
                DataInputStream rows = new DataInputStream(input);
                for (int y = 0; y < height; y++) {
                    if (canceled || Thread.currentThread().isInterrupted()) throw new IOException("Canceled PNG decode");
                    int filter = rows.readUnsignedByte();
                    if (filter > 4) throw new IOException("Invalid PNG filter");
                    rows.readFully(row);
                    for (int x = 0; x < stride; x++) {
                        int a = x >= bpp ? row[x - bpp] & 255 : 0;
                        int b = previous[x] & 255;
                        int c = x >= bpp ? previous[x - bpp] & 255 : 0;
                        int predictor = filter == 0 ? 0 : filter == 1 ? a : filter == 2 ? b
                                : filter == 3 ? (a + b) / 2 : paeth(a, b, c);
                        row[x] = (byte) ((row[x] & 255) + predictor);
                    }
                    if (indexDepth == 0) System.arraycopy(row, 0, pixels, y * stride, stride);
                    else {
                        int dst = y * outStride, perByte = 8 / indexDepth;
                        for (int x = 0; x < width; x++) {
                            int shift = 8 - indexDepth * (x % perByte + 1);
                            int index = (row[x / perByte] >>> shift) & ((1 << indexDepth) - 1);
                            if (index >= png.paletteSize) throw new IOException("PNG palette index out of bounds");
                            System.arraycopy(png.palette, index * 4, pixels, dst, 4);
                            dst += 4;
                        }
                    }
                    byte[] swap = previous; previous = row; row = swap;
                }
                if (rows.read() != -1 || !inflater.finished()) throw new IOException("Invalid PNG data length");
                png.finish();
                return new Pixels(width, height, channels, pixels);
            } finally { inflater.end(); }
        }
    }

    private static int paeth(int a, int b, int c) {
        int p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
        return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
    }

    /** Bounded streaming chunk reader: no allocation from an untrusted compressed/chunk length. */
    private static final class Chunks extends InputStream {
        final DataInputStream in;
        final CRC32 crc = new CRC32();
        final byte[] scratch = new byte[8192];
        final java.util.function.BooleanSupplier canceled;
        int remaining, type;
        long consumed;
        boolean dataEnded;
        byte[] palette;
        int paletteSize;
        Chunks(InputStream input, java.util.function.BooleanSupplier canceled) {
            in = new DataInputStream(new BufferedInputStream(input, 8192));
            this.canceled = canceled;
        }
        int[] header(boolean allowIndexed) throws IOException {
            if (in.readLong() != SIGNATURE) throw new IOException("Not PNG");
            next();
            if (type != 0x49484452 || remaining != 13) throw new IOException("Invalid IHDR");
            byte[] header = new byte[13];
            raw(header, 0, 13);
            DataInputStream h = new DataInputStream(new ByteArrayInputStream(header));
            int w = h.readInt(), height = h.readInt(), depth = h.readUnsignedByte(), color = h.readUnsignedByte();
            boolean indexed = allowIndexed && color == 3 && (depth == 1 || depth == 2 || depth == 4 || depth == 8);
            if (w <= 0 || height <= 0 || (!indexed && (depth != 8 || (color != 2 && color != 6)))
                    || h.readUnsignedByte() != 0 || h.readUnsignedByte() != 0 || h.readUnsignedByte() != 0)
                throw new IOException("Unsupported PNG layout");
            end();
            return new int[] {w, height, color == 2 ? 3 : 4, indexed ? depth : 0};
        }
        void next() throws IOException {
            if (canceled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new IOException("Canceled PNG read");
            remaining = in.readInt(); type = in.readInt();
            if (remaining < 0 || (consumed += (long) remaining + 12) > 64L * 1024 * 1024)
                throw new IOException("PNG input exceeds 64 MiB");
            crc.reset();
            for (int shift = 24; shift >= 0; shift -= 8) crc.update(type >>> shift & 255);
        }
        void end() throws IOException {
            if (remaining != 0 || (int) crc.getValue() != in.readInt()) throw new IOException("PNG CRC mismatch");
        }
        void skipChunk() throws IOException {
            // tRNS changes decoded channel semantics; APNG is intentionally left to the original decoder.
            if (type == 0x74524e53 || type == 0x6163544c
                    || ((type & 0x20000000) == 0 && type != 0x504c5445))
                throw new IOException("Unsupported PNG chunk");
            while (remaining > 0) raw(scratch, 0, Math.min(remaining, scratch.length));
            end();
        }
        void startData(int indexDepth) throws IOException {
            boolean hasAlpha = false;
            next();
            while (type != 0x49444154) {
                if (indexDepth != 0 && type == 0x504c5445) { // PLTE
                    if (palette != null || remaining == 0 || remaining % 3 != 0
                            || remaining / 3 > (1 << indexDepth)) throw new IOException("Invalid PNG palette");
                    paletteSize = remaining / 3;
                    palette = new byte[paletteSize * 4];
                    for (int i = 0; i < paletteSize; i++) {
                        raw(palette, i * 4, 3); palette[i * 4 + 3] = (byte)255;
                    }
                    end();
                } else if (indexDepth != 0 && type == 0x74524e53) { // tRNS
                    if (hasAlpha || palette == null || remaining == 0 || remaining > paletteSize)
                        throw new IOException("Invalid PNG palette alpha");
                    int count = remaining;
                    for (int i = 0; i < count; i++) raw(palette, i * 4 + 3, 1);
                    hasAlpha = true;
                    end();
                } else skipChunk();
                next();
            }
            if (indexDepth != 0 && palette == null) throw new IOException("Missing PNG palette");
        }
        int raw(byte[] bytes, int off, int len) throws IOException {
            if (canceled.getAsBoolean() || Thread.currentThread().isInterrupted()) throw new IOException("Canceled PNG read");
            in.readFully(bytes, off, len); crc.update(bytes, off, len); remaining -= len; return len;
        }
        public int read(byte[] bytes, int off, int len) throws IOException {
            if (len == 0) return 0;
            if (dataEnded) return -1;
            while (remaining == 0) {
                end(); next();
                if (type != 0x49444154) { dataEnded = true; return -1; }
            }
            return raw(bytes, off, Math.min(len, remaining));
        }
        public int read() throws IOException {
            byte[] one = new byte[1]; return read(one, 0, 1) == -1 ? -1 : one[0] & 255;
        }
        void finish() throws IOException {
            // Drain any remaining compressed data through CRC validation, then require IEND.
            while (read(scratch, 0, scratch.length) != -1) { }
            while (type != 0x49454e44) { skipChunk(); next(); }
            if (remaining != 0) throw new IOException("Invalid IEND");
            end();
        }
        public void close() throws IOException { in.close(); }
    }
}
