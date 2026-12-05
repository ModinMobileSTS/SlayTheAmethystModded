package optispire.framestudio;

import com.badlogic.gdx.Files;
import com.badlogic.gdx.files.FileHandle;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class SffV2ArchiveTest {
    @Rule
    public final TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void parsesPng32LinkedDuplicateAndUnsupportedNodesMatchingSffReaderSemantics() throws Exception {
        byte[] pngPayload = fakePngWithPrefix(4, 2);
        SffV2Builder builder = new SffV2Builder();
        // Node 0: valid PNG32 with 4-byte length prefix
        builder.addSprite(10, 0, 4, 2, 2, 1, 0, SffV2Archive.FORMAT_PNG32, 32, pngPayload, 0, 0);
        // Node 1: linked to node 0 with different origin
        builder.addLinkedSprite(10, 1, 5, 6, 0);
        // Node 2: duplicate (10, 0) -> skipped with warning
        builder.addSprite(10, 0, 4, 2, 0, 0, 0, SffV2Archive.FORMAT_PNG32, 32, pngPayload, 0, 0);
        // Node 3: unsupported format 99 -> skipped with warning
        builder.addSprite(11, 0, 4, 2, 0, 0, 0, 99, 8, new byte[] {1, 2, 3, 4}, 0, 0);
        // Node 4: invalid link target -> skipped with warning
        builder.addLinkedSprite(12, 0, 0, 0, 99);

        byte[] sff2 = builder.build();
        SffV2Archive archive = SffV2Archive.openBytes(sff2, "test.sff2", "mod/test.sff2");
        try {
            assertNotNull(archive);
            assertFalse(archive.isDiskBacked());
            assertEquals(2, archive.frames().size());
            assertEquals(3, archive.warnings().size());

            SffV2Archive.FrameDescriptor first = archive.frames().get(0);
            assertEquals(10, first.group);
            assertEquals(0, first.image);
            assertEquals(4, first.width);
            assertEquals(2, first.height);
            assertEquals(2, first.originX);
            assertEquals(1, first.originY);
            assertEquals(SffV2Archive.FORMAT_PNG32, first.format);
            assertEquals(32L, first.estimatedRgbaBytes());

            SffV2Archive.FrameDescriptor linked = archive.frames().get(1);
            assertEquals(10, linked.group);
            assertEquals(1, linked.image);
            assertEquals(4, linked.width);
            assertEquals(2, linked.height);
            assertEquals(5, linked.originX);
            assertEquals(6, linked.originY);
            assertEquals(first.dataStart, linked.dataStart);
            assertEquals(first.dataLength, linked.dataLength);

            byte[] readSlice = archive.readEncodedFrameBytes(first);
            assertArrayEquals(pngPayload, readSlice);
            assertEquals(4, SffV2Archive.findPngOffset(readSlice, 0, readSlice.length));
        } finally {
            archive.close();
        }
    }

    @Test
    public void nonSffV2HeaderReturnsNullForFallback() throws Exception {
        byte[] sffV1 = new byte[512];
        byte[] sig = "ElecbyteSpr\0".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(sig, 0, sffV1, 0, sig.length);
        sffV1[15] = 1; // SFF v1

        assertNull(SffV2Archive.openBytes(sffV1, "legacy.sff", "mod/legacy.sff"));

        byte[] garbage = new byte[512];
        assertNull(SffV2Archive.openBytes(garbage, "bad.sff2", "mod/bad.sff2"));
    }

    @Test
    public void decodesRle8RawAndPaletteLinkedSpritesBitForBit() throws Exception {
        SffV2Builder builder = new SffV2Builder();
        // Palette 0: index 1 = red (R=255, G=10, B=20, A=255), index 2 = blue (R=0, G=128, B=255, A=200)
        byte[] pal0 = new byte[256 * 4];
        pal0[4] = (byte) 255; pal0[5] = 10; pal0[6] = 20; pal0[7] = (byte) 255;
        pal0[8] = 0; pal0[9] = (byte) 128; pal0[10] = (byte) 255; pal0[11] = (byte) 200;
        builder.addPalette(0, 0, 3, pal0);
        // Palette 1 links to Palette 0
        builder.addLinkedPalette(0, 1, 0);

        // RLE8 payload (4-byte uncompressed length + 2x1 pixels: run of 2 index-1, then 0, then index-2 for 2x2)
        byte[] rle8 = new byte[] {
                4, 0, 0, 0,
                (byte) (0x40 | 2), 1, // two pixels of index 1
                0,                    // index 0 -> transparent
                2                     // index 2
        };
        builder.addSprite(1, 0, 2, 2, 0, 0, 0, SffV2Archive.FORMAT_RLE8, 8, rle8, 1, 0);

        // RAW 24-bit BGR payload for 2x1: pixel0=(B=3,G=2,R=1), pixel1=(B=30,G=20,R=10)
        byte[] raw24 = new byte[] {3, 2, 1, 30, 20, 10};
        builder.addSprite(2, 0, 2, 1, 0, 0, 0, SffV2Archive.FORMAT_RAW, 24, raw24, 0, 0);

        SffV2Archive archive = SffV2Archive.openBytes(builder.build(), "indexed.sff2", "mod/indexed.sff2");
        try {
            assertNotNull(archive);
            assertEquals(2, archive.frames().size());

            SffV2Archive.FrameDescriptor rleDesc = archive.frames().get(0);
            byte[] rleSlice = archive.readEncodedFrameBytes(rleDesc);
            byte[] rgba = SffV2Archive.decodeNonPngToRgbaBytes(rleSlice, 0, rleSlice.length, rleDesc);
            assertArrayEquals(new byte[] {
                    (byte) 255, 10, 20, (byte) 255,
                    (byte) 255, 10, 20, (byte) 255,
                    0, 0, 0, 0,
                    0, (byte) 128, (byte) 255, (byte) 200
            }, rgba);

            SffV2Archive.FrameDescriptor rawDesc = archive.frames().get(1);
            byte[] rawSlice = archive.readEncodedFrameBytes(rawDesc);
            byte[] rawRgba = SffV2Archive.decodeNonPngToRgbaBytes(rawSlice, 0, rawSlice.length, rawDesc);
            assertArrayEquals(new byte[] {
                    1, 2, 3, (byte) 255,
                    10, 20, 30, (byte) 255
            }, rawRgba);
        } finally {
            archive.close();
        }
    }

    @Test
    public void diskCacheMaterializesOnceAndReusesWithoutReStreamingFullArchive() throws Exception {
        byte[] largePayload = new byte[128 * 1024];
        byte[] pngMagic = fakePngWithPrefix(32, 32);
        System.arraycopy(pngMagic, 0, largePayload, 0, pngMagic.length);
        largePayload[largePayload.length - 1] = 0x5A;

        SffV2Builder builder = new SffV2Builder();
        builder.addSprite(0, 0, 32, 32, 16, 32, 0, SffV2Archive.FORMAT_PNG32, 32, largePayload, 0, 0);
        byte[] sff2 = builder.build();
        assertTrue("Expected test archive larger than 64 KiB header probe", sff2.length > 70_000);

        File cacheRoot = tmp.newFolder("sff-cache-root");
        AtomicInteger bytesStreamed1 = new AtomicInteger();
        FileHandle handle1 = internalHandle("VUPShionMod/img/vfx/Sff/vfx.sff2", sff2, bytesStreamed1);
        SffV2Archive first = SffV2Archive.open(handle1, cacheRoot, true, getClass().getClassLoader());
        try {
            assertNotNull(first);
            assertTrue(first.isDiskBacked());
            assertEquals(sff2.length, bytesStreamed1.get());
            assertArrayEquals(largePayload, first.readEncodedFrameBytes(first.frames().get(0)));
        } finally {
            first.close();
        }

        // Second open with identical path + header must reuse cache without streaming past the 64 KiB probe.
        AtomicInteger bytesStreamed2 = new AtomicInteger();
        FileHandle handle2 = internalHandle("VUPShionMod/img/vfx/Sff/vfx.sff2", sff2, bytesStreamed2);
        SffV2Archive second = SffV2Archive.open(handle2, cacheRoot, true, getClass().getClassLoader());
        try {
            assertNotNull(second);
            assertTrue(second.isDiskBacked());
            assertTrue("Cache hit must stop after 64 KiB header probe, streamed=" + bytesStreamed2.get(),
                    bytesStreamed2.get() <= 65536);
            assertArrayEquals(largePayload, second.readEncodedFrameBytes(second.frames().get(0)));
        } finally {
            second.close();
        }
    }

    @Test
    public void regularDiskFileOpensZeroCopyDirectly() throws Exception {
        byte[] pngPayload = fakePngWithPrefix(8, 8);
        SffV2Builder builder = new SffV2Builder();
        builder.addSprite(5, 2, 8, 8, 4, 8, 0, SffV2Archive.FORMAT_PNG32, 32, pngPayload, 0, 0);
        File diskFile = tmp.newFile("direct.sff2");
        try (FileOutputStream fos = new FileOutputStream(diskFile)) {
            fos.write(builder.build());
        }

        FileHandle absolute = new FileHandle(diskFile);
        File unusedCache = tmp.newFolder("unused-cache");
        SffV2Archive archive = SffV2Archive.open(absolute, unusedCache, true, getClass().getClassLoader());
        try {
            assertNotNull(archive);
            assertTrue(archive.isDiskBacked());
            assertEquals(1, archive.frames().size());
            assertArrayEquals(pngPayload, archive.readEncodedFrameBytes(archive.frames().get(0)));
            // Cache directory must remain completely untouched for direct on-disk files.
            File[] created = unusedCache.listFiles();
            assertTrue(created == null || created.length == 0);
        } finally {
            archive.close();
        }
    }

    @Test
    public void diskCacheFailureReopensStreamInsteadOfReturningTruncatedFallback() throws Exception {
        byte[] largePayload = new byte[128 * 1024];
        byte[] prefix = fakePngWithPrefix(32, 32);
        System.arraycopy(prefix, 0, largePayload, 0, prefix.length);
        for (int i = prefix.length; i < largePayload.length; i++) {
            largePayload[i] = (byte) ((i * 17) & 0xFF);
        }
        SffV2Builder builder = new SffV2Builder();
        builder.addSprite(7, 1, 32, 32, 0, 0, 0, SffV2Archive.FORMAT_PNG32, 32, largePayload, 0, 0);
        byte[] sff2 = builder.build();

        // Read-only cache dir forces writeCacheFileAtomically to fail after header probe / write attempt.
        File readOnlyCache = tmp.newFolder("ro-cache");
        assertTrue(readOnlyCache.setWritable(false));
        try {
            FileHandle handle = internalHandle("mod/vfx.sff2", sff2, null);
            SffV2Archive archive = SffV2Archive.open(handle, readOnlyCache, true, getClass().getClassLoader());
            try {
                assertNotNull(archive);
                assertFalse(archive.isDiskBacked());
                assertEquals(1, archive.frames().size());
                assertArrayEquals(largePayload, archive.readEncodedFrameBytes(archive.frames().get(0)));
            } finally {
                archive.close();
            }
        } finally {
            readOnlyCache.setWritable(true);
        }
    }

    static byte[] fakePngWithPrefix(int width, int height) {
        ByteBuffer buf = ByteBuffer.allocate(4 + 33).order(ByteOrder.BIG_ENDIAN);
        buf.putInt(width * height * 4); // 4-byte SFF v2 length prefix
        buf.put(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        buf.putInt(13);
        buf.put(new byte[] {'I', 'H', 'D', 'R'});
        buf.putInt(width);
        buf.putInt(height);
        buf.put(new byte[] {8, 6, 0, 0, 0});
        buf.putInt(0); // CRC placeholder
        return buf.array();
    }

    static FileHandle internalHandle(String path, final byte[] bytes, final AtomicInteger bytesReadCounter) {
        return new FileHandle(path, Files.FileType.Internal) {
            @Override
            public InputStream read() {
                return new ByteArrayInputStream(bytes) {
                    @Override
                    public int read(byte[] b, int off, int len) {
                        int n = super.read(b, off, len);
                        if (n > 0 && bytesReadCounter != null) {
                            bytesReadCounter.addAndGet(n);
                        }
                        return n;
                    }
                };
            }
        };
    }

    static final class SffV2Builder {
        private final List<SpriteSpec> sprites = new ArrayList<SpriteSpec>();
        private final List<PaletteSpec> palettes = new ArrayList<PaletteSpec>();
        private final ByteArrayOutputStream ldata = new ByteArrayOutputStream();

        void addPalette(int group, int image, int colors, byte[] rgbaBytes) throws IOException {
            int offset = ldata.size();
            ldata.write(rgbaBytes);
            palettes.add(new PaletteSpec(group, image, colors, 0, offset, rgbaBytes.length));
        }

        void addLinkedPalette(int group, int image, int linkIndex) {
            palettes.add(new PaletteSpec(group, image, 0, linkIndex, 0, 0));
        }

        void addSprite(int group, int image, int width, int height, int axisX, int axisY, int link,
                       int format, int depth, byte[] payload, int paletteIndex, int flags) throws IOException {
            int offset = ldata.size();
            ldata.write(payload);
            sprites.add(new SpriteSpec(group, image, width, height, axisX, axisY, link,
                    format, depth, offset, payload.length, paletteIndex, flags));
        }

        void addLinkedSprite(int group, int image, int axisX, int axisY, int linkIndex) {
            sprites.add(new SpriteSpec(group, image, 0, 0, axisX, axisY, linkIndex,
                    0, 0, 0, 0, 0, 0));
        }

        byte[] build() throws IOException {
            int headerSize = 512;
            int spriteOffset = headerSize;
            int paletteOffset = spriteOffset + sprites.size() * 28;
            int ldataOffset = paletteOffset + palettes.size() * 16;
            byte[] ldataBytes = ldata.toByteArray();
            int totalSize = ldataOffset + ldataBytes.length;

            ByteBuffer buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN);
            buf.put("ElecbyteSpr\0".getBytes(StandardCharsets.US_ASCII));
            buf.put(15, (byte) 2); // major version 2
            buf.putInt(36, spriteOffset);
            buf.putInt(40, sprites.size());
            buf.putInt(44, paletteOffset);
            buf.putInt(48, palettes.size());
            buf.putInt(52, ldataOffset);
            buf.putInt(56, ldataBytes.length);
            buf.putInt(60, ldataOffset + ldataBytes.length);
            buf.putInt(64, 0);

            buf.position(spriteOffset);
            for (SpriteSpec s : sprites) {
                buf.putShort((short) s.group);
                buf.putShort((short) s.image);
                buf.putShort((short) s.width);
                buf.putShort((short) s.height);
                buf.putShort((short) s.axisX);
                buf.putShort((short) s.axisY);
                buf.putShort((short) s.link);
                buf.put((byte) s.format);
                buf.put((byte) s.depth);
                buf.putInt(s.dataOffset);
                buf.putInt(s.dataLength);
                buf.putShort((short) s.paletteIndex);
                buf.putShort((short) s.flags);
            }

            buf.position(paletteOffset);
            for (PaletteSpec p : palettes) {
                buf.putShort((short) p.group);
                buf.putShort((short) p.image);
                buf.putShort((short) p.colors);
                buf.putShort((short) p.link);
                buf.putInt(p.offset);
                buf.putInt(p.length);
            }

            buf.position(ldataOffset);
            buf.put(ldataBytes);
            return buf.array();
        }

        private static final class SpriteSpec {
            final int group, image, width, height, axisX, axisY, link, format, depth, dataOffset, dataLength, paletteIndex, flags;

            SpriteSpec(int group, int image, int width, int height, int axisX, int axisY, int link,
                       int format, int depth, int dataOffset, int dataLength, int paletteIndex, int flags) {
                this.group = group; this.image = image; this.width = width; this.height = height;
                this.axisX = axisX; this.axisY = axisY; this.link = link; this.format = format;
                this.depth = depth; this.dataOffset = dataOffset; this.dataLength = dataLength;
                this.paletteIndex = paletteIndex; this.flags = flags;
            }
        }

        private static final class PaletteSpec {
            final int group, image, colors, link, offset, length;

            PaletteSpec(int group, int image, int colors, int link, int offset, int length) {
                this.group = group; this.image = image; this.colors = colors;
                this.link = link; this.offset = offset; this.length = length;
            }
        }
    }
}
