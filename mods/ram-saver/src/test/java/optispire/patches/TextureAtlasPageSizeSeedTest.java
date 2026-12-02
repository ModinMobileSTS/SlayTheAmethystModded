package optispire.patches;

import com.badlogic.gdx.Files;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.RamSaverTestSupport;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.TextureAtlas;
import com.badlogic.gdx.graphics.g2d.TextureRegion;
import com.evacipated.cardcrawl.modthespire.Loader;
import com.evacipated.cardcrawl.modthespire.Patcher;
import javassist.ClassPool;
import javassist.CtClass;
import javassist.LoaderClassPath;
import optispire.RamSaver;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Applies ModTheSpire's real Patcher to TextureAtlas and verifies that declared page sizes
 * seed RamSaver for .sff atlases without opening/decoding page files or allocating GL handles.
 */
public class TextureAtlasPageSizeSeedTest extends RamSaverTestSupport {
    private static Class<?> patchedTextureAtlasClass;
    private static Class<?> patchedTextureAtlasDataClass;

    @BeforeClass
    public static void patchTextureAtlasWithModTheSpire() throws Exception {
        ClassLoader parent = TextureAtlasPageSizeSeedTest.class.getClassLoader();
        ClassPool pool = new ClassPool(false);
        pool.appendSystemPath();
        pool.appendClassPath(new LoaderClassPath(parent));

        Field patchInfosField = Patcher.class.getDeclaredField("patchInfos");
        patchInfosField.setAccessible(true);
        List<?> patchInfos = (List<?>) patchInfosField.get(null);
        Field poolField = Loader.class.getDeclaredField("POOL");
        poolField.setAccessible(true);
        Object previousPool = poolField.get(null);
        List<Object> previousPatchInfos = Arrays.asList(patchInfos.toArray());
        try {
            patchInfos.clear();
            poolField.set(null, pool);
            Patcher.injectPatches(parent, pool,
                    Collections.singletonList(TextureAtlasPageSizeSeed.class.getName()));
            Patcher.finalizePatches(parent);

            Map<String, byte[]> overrides = new HashMap<>();
            String base = TextureAtlas.class.getName();
            for (String name : new String[] {
                    base,
                    base + "$1",
                    base + "$AtlasRegion",
                    base + "$AtlasSprite",
                    base + "$TextureAtlasData",
                    base + "$TextureAtlasData$Page",
                    base + "$TextureAtlasData$Region",
                    TextureAtlasPageSizeSeed.class.getName()
            }) {
                CtClass ct = pool.get(name);
                overrides.put(name, ct.toBytecode());
            }

            IsolatedPatchClassLoader loader = new IsolatedPatchClassLoader(overrides, parent);
            patchedTextureAtlasClass = loader.loadClass(base);
            patchedTextureAtlasDataClass = loader.loadClass(base + "$TextureAtlasData");
        } finally {
            patchInfos.clear();
            @SuppressWarnings("unchecked")
            List<Object> raw = (List<Object>) patchInfos;
            raw.addAll(previousPatchInfos);
            poolField.set(null, previousPool);
        }
    }

    @Test
    public void sffAtlasWithDeclaredSizeLoadsWithZeroPageReadsAndZeroGlHandles() throws Exception {
        int[] pageReads = {0};
        String atlasText = ""
                + "\nKamiShion.sff\n"
                + "size: 4096,4096\n"
                + "format: RGBA8888\n"
                + "filter: Linear,Linear\n"
                + "repeat: none\n"
                + "body\n"
                + "  rotate: false\n"
                + "  xy: 1024, 512\n"
                + "  size: 1024, 2048\n"
                + "  orig: 1024, 2048\n"
                + "  offset: 0, 0\n"
                + "  index: -1\n";
        FileHandle pageFile = new CountingMemoryFile(
                "VUPShionMod/characters/KamiShion/portrait_spine/KamiShion.sff",
                validPngHeader(4096, 4096),
                pageReads
        );
        FileHandle atlasDir = directoryWithChild("VUPShionMod/characters/KamiShion/portrait_spine", pageFile);
        FileHandle packFile = new MemoryFile(
                "VUPShionMod/characters/KamiShion/portrait_spine/KamiShion.atlas",
                atlasText.getBytes(StandardCharsets.UTF_8)
        );

        Object data = newPatchedAtlasData(packFile, atlasDir, false);
        Object atlas = newPatchedAtlas(data);

        assertEquals("Declared .sff atlas size must avoid reading page stream during load", 0, pageReads[0]);
        assertEquals("Loading lazy .sff atlas must not allocate GL handles", 0, generated);
        assertTrue(live.isEmpty());
        assertTrue(map("loadedAssets").isEmpty());
        assertTrue(((Map<?, ?>) field(RamSaver.class, "hotPins")).isEmpty());

        TextureRegion region = findRegion(atlas, "body");
        assertNotNull(region);
        assertEquals(0.25f, region.getU(), 1e-6f);
        assertEquals(0.125f, region.getV(), 1e-6f);
        assertEquals(0.50f, region.getU2(), 1e-6f);
        assertEquals(0.625f, region.getV2(), 1e-6f);
        assertEquals(4096, region.getTexture().getWidth());
        assertEquals(4096, region.getTexture().getHeight());
        assertEquals(0, pageReads[0]);
        assertEquals(0, generated);
    }

    @Test
    public void sffAtlasWithoutDeclaredSizeFallsBackToHeaderReaderWithZeroGlHandles() throws Exception {
        int[] pageReads = {0};
        String atlasText = ""
                + "\nStance_background.sff\n"
                + "format: RGBA8888\n"
                + "filter: Linear,Linear\n"
                + "repeat: none\n"
                + "bg\n"
                + "  rotate: false\n"
                + "  xy: 512, 256\n"
                + "  size: 1024, 512\n"
                + "  orig: 1024, 512\n"
                + "  offset: 0, 0\n"
                + "  index: -1\n";
        FileHandle pageFile = new CountingMemoryFile(
                "VUPShionMod/characters/Kuroisu/portrait_spine/Stance_background.sff",
                validPngHeader(2048, 1024),
                pageReads
        );
        FileHandle atlasDir = directoryWithChild("VUPShionMod/characters/Kuroisu/portrait_spine", pageFile);
        FileHandle packFile = new MemoryFile(
                "VUPShionMod/characters/Kuroisu/portrait_spine/Stance_background.atlas",
                atlasText.getBytes(StandardCharsets.UTF_8)
        );

        Object data = newPatchedAtlasData(packFile, atlasDir, false);
        Object atlas = newPatchedAtlas(data);

        assertEquals("Missing atlas size should fall back to single header read", 1, pageReads[0]);
        assertEquals("Header-only .sff read must not allocate GL handles", 0, generated);
        assertTrue(live.isEmpty());
        assertTrue(map("loadedAssets").isEmpty());

        TextureRegion region = findRegion(atlas, "bg");
        assertNotNull(region);
        assertEquals(0.25f, region.getU(), 1e-6f);
        assertEquals(0.25f, region.getV(), 1e-6f);
        assertEquals(0.75f, region.getU2(), 1e-6f);
        assertEquals(0.75f, region.getV2(), 1e-6f);
    }

    @Test
    public void pngAtlasKeepsAuthoritativeFileHeaderEvenIfDeclaredSizeIsStale() throws Exception {
        int[] pageReads = {0};
        String atlasText = ""
                + "\nui.png\n"
                + "size: 4096,4096\n"
                + "format: RGBA8888\n"
                + "filter: Linear,Linear\n"
                + "repeat: none\n"
                + "icon\n"
                + "  rotate: false\n"
                + "  xy: 256, 256\n"
                + "  size: 256, 256\n"
                + "  orig: 256, 256\n"
                + "  offset: 0, 0\n"
                + "  index: -1\n";
        FileHandle pageFile = new CountingMemoryFile("ui/ui.png", validPngHeader(1024, 1024), pageReads);
        FileHandle atlasDir = directoryWithChild("ui", pageFile);
        FileHandle packFile = new MemoryFile("ui/ui.atlas", atlasText.getBytes(StandardCharsets.UTF_8));

        Object data = newPatchedAtlasData(packFile, atlasDir, false);
        Object atlas = newPatchedAtlas(data);

        assertEquals("PNG pages must read authoritative PNG header", 1, pageReads[0]);
        assertEquals(0, generated);
        TextureRegion region = findRegion(atlas, "icon");
        assertNotNull(region);
        assertEquals(1024, region.getTexture().getWidth());
        assertEquals(1024, region.getTexture().getHeight());
        assertEquals(0.25f, region.getU(), 1e-6f);
        assertEquals(0.50f, region.getU2(), 1e-6f);
    }

    private static Object newPatchedAtlasData(FileHandle packFile, FileHandle imagesDir, boolean flip) throws Exception {
        Constructor<?> ctor = patchedTextureAtlasDataClass.getConstructor(
                FileHandle.class, FileHandle.class, boolean.class);
        return ctor.newInstance(packFile, imagesDir, flip);
    }

    private static Object newPatchedAtlas(Object data) throws Exception {
        Constructor<?> ctor = patchedTextureAtlasClass.getConstructor(patchedTextureAtlasDataClass);
        return ctor.newInstance(data);
    }

    private static TextureRegion findRegion(Object atlas, String name) throws Exception {
        return (TextureRegion) patchedTextureAtlasClass.getMethod("findRegion", String.class)
                .invoke(atlas, name);
    }

    private static FileHandle directoryWithChild(String dirPath, FileHandle child) {
        return new FileHandle(dirPath, Files.FileType.Internal) {
            @Override
            public FileHandle child(String name) {
                if (child.name().equals(name)) {
                    return child;
                }
                return super.child(name);
            }
        };
    }

    private static class CountingMemoryFile extends FileHandle {
        private final byte[] bytes;
        private final int[] reads;

        CountingMemoryFile(String path, byte[] bytes, int[] reads) {
            super(path, Files.FileType.Internal);
            this.bytes = bytes;
            this.reads = reads;
        }

        @Override
        public boolean exists() {
            return true;
        }

        @Override
        public InputStream read() {
            reads[0]++;
            return new ByteArrayInputStream(bytes);
        }
    }

    private static byte[] validPngHeader(int width, int height) {
        byte[] data = new byte[33];
        byte[] signature = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
        System.arraycopy(signature, 0, data, 0, signature.length);
        ByteBuffer.wrap(data, 8, 4).order(ByteOrder.BIG_ENDIAN).putInt(13);
        data[12] = 'I'; data[13] = 'H'; data[14] = 'D'; data[15] = 'R';
        ByteBuffer.wrap(data, 16, 4).order(ByteOrder.BIG_ENDIAN).putInt(width);
        ByteBuffer.wrap(data, 20, 4).order(ByteOrder.BIG_ENDIAN).putInt(height);
        data[24] = 8;
        data[25] = 6;
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(data, 12, 17);
        ByteBuffer.wrap(data, 29, 4).order(ByteOrder.BIG_ENDIAN).putInt((int) crc.getValue());
        return data;
    }

    private static final class IsolatedPatchClassLoader extends ClassLoader {
        private final Map<String, byte[]> overrides;

        IsolatedPatchClassLoader(Map<String, byte[]> overrides, ClassLoader parent) {
            super(parent);
            this.overrides = overrides;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            byte[] bytes = overrides.get(name);
            if (bytes != null) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    loaded = defineClass(name, bytes, 0, bytes.length);
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
            return super.loadClass(name, resolve);
        }
    }
}
