package com.badlogic.gdx.graphics;

import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.utils.GdxNativesLoader;
import optispire.PngFixtures;
import optispire.RamSaver;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Map;

import static org.junit.Assert.*;

/** Verifies header-only .sff size probing and leak-free Texture.getSize() fallbacks. */
public class TextureSizeFallbackTest extends RamSaverTestSupport {
    @BeforeClass
    public static void loadNativeDecoder() {
        GdxNativesLoader.load();
    }

    @Test
    public void sffPngHeaderReadsDimensionsWithoutDecodingOrGlUpload() {
        int[] reads = {0};
        byte[] xorPng = xorBytes(validPngHeader(4096, 4096), "Rita".hashCode());
        FileHandle sff = new MemoryFile("VUPShionMod/characters/KamiShion/portrait_spine/KamiShion.sff", xorPng) {
            @Override
            public InputStream read() {
                reads[0]++;
                return new ByteArrayInputStream(xorBytes(bytes, "Rita".hashCode()));
            }
        };

        Texture texture = new Texture(sff, Pixmap.Format.RGBA8888, false);
        assertTrue(texture.isFake);
        assertEquals(0, reads[0]);
        assertEquals(0, generated);

        assertEquals(4096, texture.getWidth());
        assertEquals(4096, texture.getHeight());
        assertEquals("Header read should happen once and cache dimensions", 1, reads[0]);
        assertEquals("Header-only .sff size check must not allocate any GL texture", 0, generated);
        assertTrue(live.isEmpty());
        assertEquals(0, Texture.getNumManagedTextures());
        assertEquals(4096L * 4096L * 4L, texture.getRamSaverEstimatedBytes());
    }

    @Test
    public void sffHeaderSupportsKtxAndJpegAndRejectsCorruptHeaders() {
        assertArrayEquals(new int[] {2048, 1024},
                Texture.readHeaderSize(new MemoryFile("card.sff", validPngHeader(2048, 1024))));
        assertArrayEquals(new int[] {512, 256},
                Texture.readHeaderSize(new MemoryFile("compressed.sff", validKtxHeader(512, 256, false))));
        assertArrayEquals(new int[] {320, 180},
                Texture.readHeaderSize(new MemoryFile("photo.sff", minimalJpegHeader(320, 180))));
        assertNull(Texture.readHeaderSize(new MemoryFile("garbage.sff", new byte[] {1, 2, 3, 4})));
    }

    @Test
    public void nonHeaderLazyFormatProbesCpuDimensionsWithoutGlUploadOrPin() throws Exception {
        byte[] bmp = valid24BitBmp(3, 2);
        Texture texture = new Texture(new MemoryFile("legacy.bmp", bmp));
        assertTrue(texture.isFake);
        assertEquals(0, generated);

        assertEquals(3, texture.getWidth());
        assertEquals(2, texture.getHeight());

        assertEquals("CPU-side size probe must not allocate GL handles", 0, generated);
        assertTrue(live.isEmpty());
        assertTrue(map("loadedAssets").isEmpty());
        assertTrue(((Map<?, ?>) field(RamSaver.class, "hotPins")).isEmpty());
        assertEquals(0, Texture.getNumManagedTextures());
        assertArrayEquals(new int[] {3, 2}, RamSaver.getCachedTextureSize(texture.getRamSaverKey()));
    }

    @Test
    public void customSupplierSizeFallbackReleasesAndUnpinsTemporaryRealTexture() throws Exception {
        MemoryFile file = new MemoryFile("custom.bmp", new byte[] {1, 2, 3});
        Texture fake = new Texture(file);
        String key = fake.getRamSaverKey();
        int[] supplierCalls = {0};

        // Replace default FileTextureSupplier with a custom slow subclass that triggers hot-pinning.
        Map<String, Object> suppliers = map("textures");
        RamSaver.FileTextureSupplier customSupplier = new RamSaver.FileTextureSupplier(file, null, false) {
            @Override
            public Texture get() {
                supplierCalls[0]++;
                RealTexture real = new RealTexture(new MockData(512));
                RamSaver.markTextureMaterialized(key, real, 50_000_000L);
                return real;
            }
        };
        suppliers.put(key, customSupplier);

        assertEquals(512, fake.getWidth());
        assertEquals(512, fake.getHeight());
        assertEquals(1, supplierCalls[0]);
        assertEquals("Temporary real texture must be disposed after size fallback", 0, live.size());
        assertEquals(1, deleted.size());
        assertTrue("Size fallback must not retain loadedAssets entry", map("loadedAssets").isEmpty());
        assertTrue("Size fallback must not leave texture hot-pinned",
                ((Map<?, ?>) field(RamSaver.class, "hotPins")).isEmpty());
        assertEquals(0, Texture.getNumManagedTextures());
        assertArrayEquals(new int[] {512, 512}, RamSaver.getCachedTextureSize(key));

        // Subsequent wrapper must reuse cached size without invoking supplier again.
        Texture second = new Texture(file);
        assertEquals(512, second.getWidth());
        assertEquals(1, supplierCalls[0]);
    }

    @Test
    public void corruptSffSizeFallbackReturnsOneByOneWithoutLeakingGlHandle() throws Exception {
        Texture corrupt = new Texture(new MemoryFile("broken.sff", new byte[] {1, 2, 3, 4}));
        assertTrue(corrupt.isFake);

        assertEquals(1, corrupt.getWidth());
        assertEquals(1, corrupt.getHeight());
        assertTrue("Corrupt fallback texture created solely for getSize must be disposed", live.isEmpty());
        assertTrue(map("loadedAssets").isEmpty());
        assertTrue(((Map<?, ?>) field(RamSaver.class, "hotPins")).isEmpty());
        assertEquals(0, Texture.getNumManagedTextures());
    }

    @Test
    public void alreadyResidentTextureIsReusedAndNotDisposedByGetSize() throws Exception {
        byte[] png = PngFixtures.image(4, 3, 4, new byte[4 * 3 * 4], 0);
        MemoryFile file = new MemoryFile("already-live.sff", png);
        Texture first = new Texture(file);
        Texture real = first.getRealTexture();
        int handle = real.getTextureObjectHandle();
        assertTrue(live.contains(handle));

        // Clear cached size to force getSize() lookup while texture is resident.
        Map<String, Object> states = map("fakeTextureStates");
        Object state = states.get(first.getRamSaverKey());
        set(state, "knowSize", false);
        set(state, "width", 0);
        set(state, "height", 0);

        Texture second = new Texture(file);
        assertEquals(4, second.getWidth());
        assertEquals(3, second.getHeight());
        assertTrue("Already-resident texture must remain live after getSize()", live.contains(handle));
        assertSame(real, RamSaver.getExistingTexture(second.getRamSaverKey()));
    }

    private static byte[] xorBytes(byte[] input, int key) {
        byte[] out = new byte[input.length];
        for (int i = 0; i < input.length; i++) {
            out[i] = (byte) (input[i] ^ key);
        }
        return out;
    }

    private static byte[] validPngHeader(int width, int height) {
        byte[] data = new byte[33];
        byte[] signature = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
        System.arraycopy(signature, 0, data, 0, signature.length);
        putInt(data, 8, 13, true);
        data[12] = 'I'; data[13] = 'H'; data[14] = 'D'; data[15] = 'R';
        putInt(data, 16, width, true);
        putInt(data, 20, height, true);
        data[24] = 8;
        data[25] = 6;
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(data, 12, 17);
        putInt(data, 29, (int) crc.getValue(), true);
        return data;
    }

    private static byte[] validKtxHeader(int width, int height, boolean bigEndian) {
        byte[] data = new byte[64];
        byte[] signature = {(byte) 0xAB, 'K', 'T', 'X', ' ', '1', '1', (byte) 0xBB, 13, 10, 26, 10};
        System.arraycopy(signature, 0, data, 0, signature.length);
        putInt(data, 12, 0x01020304, true);
        putInt(data, 16, 0x1401, bigEndian);
        putInt(data, 20, 1, bigEndian);
        putInt(data, 24, 0x1908, bigEndian);
        putInt(data, 28, 0x1908, bigEndian);
        putInt(data, 32, 0x80e1, bigEndian);
        putInt(data, 36, width, bigEndian);
        putInt(data, 40, height, bigEndian);
        putInt(data, 44, 0, bigEndian);
        putInt(data, 48, 0, bigEndian);
        putInt(data, 52, 1, bigEndian);
        putInt(data, 56, 1, bigEndian);
        putInt(data, 60, 0, bigEndian);
        return data;
    }

    private static byte[] minimalJpegHeader(int width, int height) {
        return new byte[] {
                (byte) 0xFF, (byte) 0xD8,
                (byte) 0xFF, (byte) 0xC0,
                0x00, 0x0B,
                0x08,
                (byte) ((height >> 8) & 0xFF), (byte) (height & 0xFF),
                (byte) ((width >> 8) & 0xFF), (byte) (width & 0xFF),
                0x03, 0x01, 0x11, 0x00
        };
    }

    private static byte[] valid24BitBmp(int width, int height) {
        int rowStride = (width * 3 + 3) & ~3;
        int pixelBytes = rowStride * height;
        int fileSize = 54 + pixelBytes;
        ByteBuffer buf = ByteBuffer.allocate(fileSize).order(ByteOrder.LITTLE_ENDIAN);
        buf.put((byte) 'B').put((byte) 'M');
        buf.putInt(fileSize);
        buf.putShort((short) 0).putShort((short) 0);
        buf.putInt(54);
        buf.putInt(40);
        buf.putInt(width);
        buf.putInt(height);
        buf.putShort((short) 1);
        buf.putShort((short) 24);
        buf.putInt(0);
        buf.putInt(pixelBytes);
        buf.putInt(2835).putInt(2835);
        buf.putInt(0).putInt(0);
        return buf.array();
    }

    private static void putInt(byte[] data, int index, int value, boolean bigEndian) {
        ByteBuffer.wrap(data, index, 4)
                .order(bigEndian ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN)
                .putInt(value);
    }
}
