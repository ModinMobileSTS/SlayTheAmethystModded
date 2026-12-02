package optispire.framestudio;

import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.RamSaverTestSupport;
import com.badlogic.gdx.graphics.Texture;
import com.evacipated.cardcrawl.modthespire.Loader;
import com.evacipated.cardcrawl.modthespire.Patcher;
import javassist.ClassPool;
import javassist.CtClass;
import javassist.LoaderClassPath;
import optispire.RamSaver;
import optispire.patches.FrameStudioLazySffPatches;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.Assert.*;

/**
 * Applies ModTheSpire's real Patcher to com.sts1.framestudio.* mirrors and verifies
 * lazy SFF v2 indexing, on-demand texture uploads, render-frame-safe LRU/idle eviction,
 * lazy copy refcounting, disposal, and SFF v1 / non-lazy pass-through.
 */
public class FrameStudioLazyRuntimeTest extends RamSaverTestSupport {
    private static Class<?> patchedSffReaderClass;
    private static Class<?> patchedSpriteFrameClass;
    private static Class<?> patchedSffProjectClass;
    private static Class<?> patchedLoadResultClass;

    @Rule
    public final TemporaryFolder tmp = new TemporaryFolder();

    private final AtomicLong fakeClockNanos = new AtomicLong(1_000_000_000L);
    private final AtomicInteger decodeCount = new AtomicInteger();
    private final AtomicInteger uploadCount = new AtomicInteger();
    private final List<Boolean> uploadDisposeFlags = new ArrayList<Boolean>();
    private final Map<Texture, Boolean> appliedFilters = new HashMap<Texture, Boolean>();
    private final Set<Texture> liveFakeTextures = new HashSet<Texture>();
    private final List<Texture> disposedFakeTextures = new ArrayList<Texture>();
    private boolean failNextDecode;
    private DummyTexture fallbackDummyTexture;
    private Pixmap sentinelDummyPixmap;

    @BeforeClass
    public static void patchFrameStudioWithModTheSpire() throws Exception {
        ClassLoader parent = FrameStudioLazyRuntimeTest.class.getClassLoader();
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
            List<String> patchClasses = Arrays.asList(
                    FrameStudioLazySffPatches.class.getName(),
                    FrameStudioLazySffPatches.SffReaderReadPatch.class.getName(),
                    FrameStudioLazySffPatches.SpriteFrameGetWidthPatch.class.getName(),
                    FrameStudioLazySffPatches.SpriteFrameGetHeightPatch.class.getName(),
                    FrameStudioLazySffPatches.SpriteFrameGetTexturePatch.class.getName(),
                    FrameStudioLazySffPatches.SpriteFrameGetPixmapPatch.class.getName(),
                    FrameStudioLazySffPatches.SpriteFrameGetThumbnailTexturePatch.class.getName(),
                    FrameStudioLazySffPatches.SpriteFrameCopyPatch.class.getName(),
                    FrameStudioLazySffPatches.SpriteFrameSetNearestFilterPatch.class.getName(),
                    FrameStudioLazySffPatches.SpriteFrameDisposePatch.class.getName()
            );
            Patcher.injectPatches(parent, pool, patchClasses);
            Patcher.finalizePatches(parent);

            Map<String, byte[]> overrides = new HashMap<String, byte[]>();
            List<String> classesToIsolate = new ArrayList<String>(Arrays.asList(
                    "com.sts1.framestudio.format.LoadResult",
                    "com.sts1.framestudio.format.SffReader",
                    "com.sts1.framestudio.model.SffProject",
                    "com.sts1.framestudio.model.SffProject$1",
                    "com.sts1.framestudio.model.SpriteGroup",
                    "com.sts1.framestudio.model.SpriteGroup$1",
                    "com.sts1.framestudio.model.SpriteFrame"
            ));
            classesToIsolate.addAll(patchClasses);

            for (String name : classesToIsolate) {
                CtClass ct = pool.get(name);
                overrides.put(name, ct.toBytecode());
            }

            IsolatedPatchClassLoader loader = new IsolatedPatchClassLoader(overrides, parent);
            patchedLoadResultClass = loader.loadClass("com.sts1.framestudio.format.LoadResult");
            patchedSffReaderClass = loader.loadClass("com.sts1.framestudio.format.SffReader");
            patchedSffProjectClass = loader.loadClass("com.sts1.framestudio.model.SffProject");
            patchedSpriteFrameClass = loader.loadClass("com.sts1.framestudio.model.SpriteFrame");
        } finally {
            patchInfos.clear();
            @SuppressWarnings("unchecked")
            List<Object> raw = (List<Object>) patchInfos;
            raw.addAll(previousPatchInfos);
            poolField.set(null, previousPool);
        }
    }

    @Before
    public void setUpLazyRuntime() throws Exception {
        resetMirrorCounters();
        decodeCount.set(0);
        uploadCount.set(0);
        uploadDisposeFlags.clear();
        appliedFilters.clear();
        liveFakeTextures.clear();
        disposedFakeTextures.clear();
        failNextDecode = false;
        sentinelDummyPixmap = allocateUncheckedPixmap();
        fallbackDummyTexture = new DummyTexture("fallback");
        File cacheRoot = tmp.newFolder("lazy-runtime-cache");

        // Budget = 2000 bytes so 2 frames of 1024 bytes (16x16 RGBA) exceed the budget!
        FrameStudioLazyRuntime.configureForTests(
                true,
                true,
                2000L,
                10_000_000_000L, // 10 seconds idle
                cacheRoot,
                fakeClockNanos::get,
                () -> sentinelDummyPixmap,
                (archive, desc) -> {
                    decodeCount.incrementAndGet();
                    if (failNextDecode) {
                        throw new IOException("Simulated corrupt frame");
                    }
                    // Verify the archive slice is readable on demand.
                    byte[] raw = archive.readEncodedFrameBytes(desc);
                    assertNotNull(raw);
                    assertEquals(desc.dataLength, raw.length);
                    return allocateUncheckedPixmap();
                },
                (pixmap, disposeAfterUpload) -> {
                    uploadCount.incrementAndGet();
                    uploadDisposeFlags.add(disposeAfterUpload);
                    DummyTexture tex = new DummyTexture("tex-" + uploadCount.get());
                    liveFakeTextures.add(tex);
                    return tex;
                },
                (texture, nearest) -> appliedFilters.put(texture, nearest),
                texture -> {
                    if (texture != fallbackDummyTexture) {
                        assertTrue("Double dispose detected for " + texture, liveFakeTextures.remove(texture));
                        disposedFakeTextures.add(texture);
                    }
                },
                () -> fallbackDummyTexture
        );
    }

    @After
    public void tearDownLazyRuntime() {
        FrameStudioLazyRuntime.resetForTests();
    }

    @Test
    public void lazyReadAvoidsEagerDecodeServesDimensionsAndEnforcesRenderSafeLruAndIdleEviction() throws Exception {
        byte[] sff2 = buildThreeFrameArchive(16, 16); // each frame = 1024 bytes RGBA, budget = 2000 bytes
        FileHandle handle = SffV2ArchiveTest.internalHandle("VUPShionMod/img/vfx/Sff/vfx.sff2", sff2, null);

        Object loadResult = invokeRead(handle);
        assertNotNull(loadResult);
        assertEquals("Original eager SffReader.read must be bypassed for SFF v2", 0, readStaticInt(patchedSffReaderClass, "eagerReadCalls"));
        assertEquals("No frames may be decoded at startup", 0, decodeCount.get());
        assertEquals("No GL textures may be uploaded at startup", 0, uploadCount.get());

        Object project = patchedLoadResultClass.getField("value").get(loadResult);
        Object f0 = findFrame(project, 1, 0);
        Object f1 = findFrame(project, 1, 1);
        Object f2 = findFrame(project, 1, 2);
        assertNotNull(f0);
        assertNotNull(f1);
        assertNotNull(f2);

        // getWidth / getHeight use metadata without decoding or invoking original SpriteFrame methods.
        assertEquals(16, invokeInt(f0, "getWidth"));
        assertEquals(16, invokeInt(f0, "getHeight"));
        assertEquals(0, decodeCount.get());
        assertEquals(0, readStaticInt(patchedSpriteFrameClass, "originalGetWidthCalls"));
        assertEquals(0, readStaticInt(patchedSpriteFrameClass, "originalGetHeightCalls"));

        // Frame 1 render: request f0 and f1 in the SAME render frame (total 2048 > 2000 budget).
        // Neither may be evicted mid-frame so an active SpriteBatch never draws a deleted texture!
        Texture t0 = invokeGetTexture(f0);
        Texture t1 = invokeGetTexture(f1);
        assertNotNull(t0);
        assertNotNull(t1);
        assertSame("Repeat getTexture must hit LRU cache", t0, invokeGetTexture(f0));
        assertEquals(2, decodeCount.get());
        assertEquals(2, uploadCount.get());
        assertEquals(Arrays.asList(Boolean.TRUE, Boolean.TRUE), uploadDisposeFlags);
        assertEquals("Textures used in the current render frame must stay alive mid-frame", 2, FrameStudioLazyRuntime.cachedTextureCount());
        assertEquals(0, disposedFakeTextures.size());

        // Filter changes propagate to live cached texture.
        invokeSetNearestFilter(f0, true);
        assertEquals(Boolean.TRUE, appliedFilters.get(t0));

        // End of render frame (hooked from RamSaver.update()): over-budget oldest LRU (t1, since t0 was re-touched!) is evicted.
        RamSaver.update();
        assertEquals(1, FrameStudioLazyRuntime.cachedTextureCount());
        assertEquals(1024L, FrameStudioLazyRuntime.cachedTextureBytes());
        assertEquals(Collections.singletonList(t1), disposedFakeTextures);

        // Next render frame: requesting f2 immediately evicts older-frame t0 because 2048 > 2000 and t0 is from an older frame.
        Texture t2 = invokeGetTexture(f2);
        assertNotNull(t2);
        assertEquals(1, FrameStudioLazyRuntime.cachedTextureCount());
        assertTrue(disposedFakeTextures.contains(t0));
        assertTrue(liveFakeTextures.contains(t2));

        // Advance clock past idle expiration (10s) and run RamSaver.update(): all idle textures drop to 0 bytes.
        fakeClockNanos.addAndGet(11_000_000_000L);
        RamSaver.update();
        assertEquals(0, FrameStudioLazyRuntime.cachedTextureCount());
        assertEquals(0L, FrameStudioLazyRuntime.cachedTextureBytes());
        assertTrue(liveFakeTextures.isEmpty());

        // Clear project -> disposes lazy frames cleanly without touching original sentinel disposal.
        patchedSffProjectClass.getMethod("clear").invoke(project);
        assertEquals(0, FrameStudioLazyRuntime.trackedLazyFrameCount());
        assertEquals(0, readStaticInt(patchedSpriteFrameClass, "originalDisposeCalls"));
    }

    @Test
    public void copyIsLazySharesArchiveRefcountAndDisposeIsIdempotent() throws Exception {
        byte[] sff2 = buildThreeFrameArchive(16, 16);
        FileHandle handle = SffV2ArchiveTest.internalHandle("mod/copy.sff2", sff2, null);

        Object loadResult = invokeRead(handle);
        Object project = patchedLoadResultClass.getField("value").get(loadResult);
        Object f0 = findFrame(project, 1, 0);
        Object f1 = findFrame(project, 1, 1);
        Object f2 = findFrame(project, 1, 2);

        Object clone = patchedSpriteFrameClass.getMethod("copy", int.class).invoke(f0, 99);
        assertNotNull(clone);
        assertEquals(0, decodeCount.get());
        assertEquals(16, invokeInt(clone, "getWidth"));
        assertEquals(16, invokeInt(clone, "getHeight"));

        // Dispose all original frames; clone must still decode cleanly because archive refcount > 0.
        invokeVoid(f0, "dispose");
        invokeVoid(f0, "dispose"); // idempotent double dispose must not underflow refcount
        invokeVoid(f1, "dispose");
        invokeVoid(f2, "dispose");

        Texture cloneTex = invokeGetTexture(clone);
        assertNotNull(cloneTex);
        assertNotSame(fallbackDummyTexture, cloneTex);
        assertEquals(1, decodeCount.get());

        invokeVoid(clone, "dispose");
        assertEquals(0, FrameStudioLazyRuntime.trackedLazyFrameCount());
        assertTrue(liveFakeTextures.isEmpty());
    }

    @Test
    public void decodeFailureReturnsNonNullFallbackTextureWithoutCrashing() throws Exception {
        byte[] sff2 = buildThreeFrameArchive(16, 16);
        FileHandle handle = SffV2ArchiveTest.internalHandle("mod/corrupt.sff2", sff2, null);

        Object loadResult = invokeRead(handle);
        Object project = patchedLoadResultClass.getField("value").get(loadResult);
        Object f0 = findFrame(project, 1, 0);

        failNextDecode = true;
        Texture tex = invokeGetTexture(f0);
        assertSame(fallbackDummyTexture, tex);
        assertEquals(0, FrameStudioLazyRuntime.cachedTextureCount());
    }

    @Test
    public void sffV1AndNonLazySpriteFrameFallThroughToOriginalImplementations() throws Exception {
        byte[] sffV1 = new byte[512];
        byte[] sig = "ElecbyteSpr\0".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(sig, 0, sffV1, 0, sig.length);
        sffV1[15] = 1;
        FileHandle v1Handle = SffV2ArchiveTest.internalHandle("mod/v1.sff", sffV1, null);

        Object v1Result = invokeRead(v1Handle);
        assertNotNull(v1Result);
        assertEquals("SFF v1 must fall through to original SffReader.read", 1, readStaticInt(patchedSffReaderClass, "eagerReadCalls"));

        // Directly constructed non-lazy SpriteFrame must execute original methods untouched.
        Constructor<?> frameCtor = patchedSpriteFrameClass.getConstructor(int.class, Pixmap.class, String.class, int.class, int.class);
        Object eagerFrame = frameCtor.newInstance(0, allocateUncheckedPixmap(), "eager", 0, 0);
        assertEquals(777, invokeInt(eagerFrame, "getWidth"));
        assertEquals(888, invokeInt(eagerFrame, "getHeight"));
        assertEquals(1, readStaticInt(patchedSpriteFrameClass, "originalGetWidthCalls"));
        assertEquals(1, readStaticInt(patchedSpriteFrameClass, "originalGetHeightCalls"));
        invokeVoid(eagerFrame, "dispose");
        assertEquals(1, readStaticInt(patchedSpriteFrameClass, "originalDisposeCalls"));
    }

    private static byte[] buildThreeFrameArchive(int width, int height) throws IOException {
        byte[] pngPayload = SffV2ArchiveTest.fakePngWithPrefix(width, height);
        SffV2ArchiveTest.SffV2Builder builder = new SffV2ArchiveTest.SffV2Builder();
        builder.addSprite(1, 0, width, height, 8, 16, 0, SffV2Archive.FORMAT_PNG32, 32, pngPayload, 0, 0);
        builder.addSprite(1, 1, width, height, 8, 16, 0, SffV2Archive.FORMAT_PNG32, 32, pngPayload, 0, 0);
        builder.addSprite(1, 2, width, height, 8, 16, 0, SffV2Archive.FORMAT_PNG32, 32, pngPayload, 0, 0);
        return builder.build();
    }

    private static Object invokeRead(FileHandle handle) throws Exception {
        Method read = patchedSffReaderClass.getMethod("read", FileHandle.class);
        return read.invoke(null, handle);
    }

    private static Object findFrame(Object project, int group, int image) throws Exception {
        Method findFrame = patchedSffProjectClass.getMethod("findFrame", int.class, int.class);
        return findFrame.invoke(project, group, image);
    }

    private static Texture invokeGetTexture(Object frame) throws Exception {
        return (Texture) patchedSpriteFrameClass.getMethod("getTexture").invoke(frame);
    }

    private static int invokeInt(Object target, String method) throws Exception {
        return ((Integer) target.getClass().getMethod(method).invoke(target)).intValue();
    }

    private static void invokeVoid(Object target, String method) throws Exception {
        target.getClass().getMethod(method).invoke(target);
    }

    private static void invokeSetNearestFilter(Object frame, boolean nearest) throws Exception {
        patchedSpriteFrameClass.getMethod("setNearestFilter", boolean.class).invoke(frame, nearest);
    }

    private static int readStaticInt(Class<?> cls, String fieldName) throws Exception {
        return cls.getField(fieldName).getInt(null);
    }

    private static void resetMirrorCounters() throws Exception {
        patchedSffReaderClass.getField("eagerReadCalls").setInt(null, 0);
        patchedSpriteFrameClass.getField("originalGetWidthCalls").setInt(null, 0);
        patchedSpriteFrameClass.getField("originalGetHeightCalls").setInt(null, 0);
        patchedSpriteFrameClass.getField("originalGetTextureCalls").setInt(null, 0);
        patchedSpriteFrameClass.getField("originalGetPixmapCalls").setInt(null, 0);
        patchedSpriteFrameClass.getField("originalDisposeCalls").setInt(null, 0);
    }

    /** Allocates a Java-only Pixmap shell for headless unit tests without loading libgdx native JNI. */
    private static Pixmap allocateUncheckedPixmap() {
        try {
            Field theUnsafe = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            sun.misc.Unsafe unsafe = (sun.misc.Unsafe) theUnsafe.get(null);
            return (Pixmap) unsafe.allocateInstance(Pixmap.class);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static final class DummyTexture extends Texture {
        private final String label;

        DummyTexture(String label) {
            super(GL20.GL_TEXTURE_2D, 0);
            this.label = label;
        }

        @Override
        public String toString() {
            return "DummyTexture{" + label + "}";
        }
    }

    private static final class IsolatedPatchClassLoader extends ClassLoader {
        private final Map<String, byte[]> overrides;

        IsolatedPatchClassLoader(Map<String, byte[]> overrides, ClassLoader parent) {
            super(parent);
            this.overrides = overrides;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded != null) {
                    return loaded;
                }
                byte[] bytecode = overrides.get(name);
                if (bytecode != null) {
                    Class<?> defined = defineClass(name, bytecode, 0, bytecode.length);
                    if (resolve) {
                        resolveClass(defined);
                    }
                    return defined;
                }
                return super.loadClass(name, resolve);
            }
        }
    }
}
