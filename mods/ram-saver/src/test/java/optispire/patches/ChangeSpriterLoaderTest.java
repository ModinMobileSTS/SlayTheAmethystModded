package optispire.patches;

import com.badlogic.gdx.Application;
import com.badlogic.gdx.Files;
import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.Sprite;
import com.brashmonkey.spriter.Data;
import com.brashmonkey.spriter.Dimension;
import com.brashmonkey.spriter.FileReference;
import com.brashmonkey.spriter.Folder;
import com.brashmonkey.spriter.LibGdx.LibGdxLoader;
import com.brashmonkey.spriter.Point;
import com.evacipated.cardcrawl.modthespire.Loader;
import com.evacipated.cardcrawl.modthespire.Patcher;
import javassist.ClassPool;
import javassist.CtClass;
import javassist.LoaderClassPath;
import org.junit.After;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ChangeSpriterLoaderTest {
    private static Class<?> patchedLoaderClass;
    private static String originalPackProperty;

    @BeforeClass
    public static void patchLibGdxLoaderWithModTheSpire() throws Exception {
        ClassLoader parent = ChangeSpriterLoaderTest.class.getClassLoader();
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
                    ChangeSpriterLoader.PackingPolicy.class.getName(),
                    ChangeSpriterLoader.NoPixmap.class.getName(),
                    ChangeSpriterLoader.FinishLoading.class.getName()
            );
            Patcher.injectPatches(parent, pool, patchClasses);
            Patcher.finalizePatches(parent);

            CtClass patchedCt = pool.get(LibGdxLoader.class.getName());
            byte[] patchedBytes = patchedCt.toBytecode();

            Map<String, byte[]> overrides = new HashMap<String, byte[]>();
            overrides.put(LibGdxLoader.class.getName(), patchedBytes);
            loadClassBytes(pool, LibGdxLoader.class.getName() + "$1", overrides);
            loadClassBytes(pool, ChangeSpriterLoader.class.getName(), overrides);
            loadClassBytes(pool, ChangeSpriterLoader.PackFieldHolder.class.getName(), overrides);
            loadClassBytes(pool, ChangeSpriterLoader.PackingPolicy.class.getName(), overrides);
            loadClassBytes(pool, ChangeSpriterLoader.NoPixmap.class.getName(), overrides);
            loadClassBytes(pool, ChangeSpriterLoader.FinishLoading.class.getName(), overrides);

            IsolatedPatchClassLoader loader = new IsolatedPatchClassLoader(overrides, parent);
            patchedLoaderClass = loader.loadClass(LibGdxLoader.class.getName());
        } finally {
            patchInfos.clear();
            for (Object info : previousPatchInfos) {
                @SuppressWarnings("unchecked")
                List<Object> raw = (List<Object>) patchInfos;
                raw.add(info);
            }
            poolField.set(null, previousPool);
        }
    }

    private static void loadClassBytes(ClassPool pool, String name, Map<String, byte[]> out) throws Exception {
        CtClass ct = pool.get(name);
        out.put(name, ct.toBytecode());
    }

    @After
    public void restorePackProperty() {
        if (originalPackProperty == null) {
            System.clearProperty(ChangeSpriterLoader.PACK_PROPERTY);
        } else {
            System.setProperty(ChangeSpriterLoader.PACK_PROPERTY, originalPackProperty);
        }
        originalPackProperty = null;
    }

    @Test
    public void defaultPolicyDisablesPackingAcrossAllConstructors() throws Exception {
        originalPackProperty = System.getProperty(ChangeSpriterLoader.PACK_PROPERTY);
        System.clearProperty(ChangeSpriterLoader.PACK_PROPERTY);

        Data data = emptyData();
        Object defaultCtor = newPatchedLoader(new Class<?>[]{Data.class}, new Object[]{data});
        Object boolTrueCtor = newPatchedLoader(new Class<?>[]{Data.class, boolean.class}, new Object[]{data, true});
        Object boolFalseCtor = newPatchedLoader(new Class<?>[]{Data.class, boolean.class}, new Object[]{data, false});
        Object atlasSizeCtor = newPatchedLoader(new Class<?>[]{Data.class, int.class, int.class}, new Object[]{data, 1024, 1024});

        assertFalse("LibGdxLoader(Data) must disable packing by default", readPackField(defaultCtor));
        assertFalse("LibGdxLoader(Data, true) must disable packing by default", readPackField(boolTrueCtor));
        assertFalse("LibGdxLoader(Data, false) must keep packing disabled", readPackField(boolFalseCtor));
        assertFalse("LibGdxLoader(Data, int, int) must disable packing by default", readPackField(atlasSizeCtor));
    }

    @Test
    public void optInPropertyReEnablesPackingUnlessExplicitlyFalse() throws Exception {
        originalPackProperty = System.getProperty(ChangeSpriterLoader.PACK_PROPERTY);
        System.setProperty(ChangeSpriterLoader.PACK_PROPERTY, "true");

        Data data = emptyData();
        Object defaultCtor = newPatchedLoader(new Class<?>[]{Data.class}, new Object[]{data});
        Object boolTrueCtor = newPatchedLoader(new Class<?>[]{Data.class, boolean.class}, new Object[]{data, true});
        Object boolFalseCtor = newPatchedLoader(new Class<?>[]{Data.class, boolean.class}, new Object[]{data, false});
        Object atlasSizeCtor = newPatchedLoader(new Class<?>[]{Data.class, int.class, int.class}, new Object[]{data, 1024, 1024});

        assertTrue("LibGdxLoader(Data) should pack when ramsaver.spriter.pack=true", readPackField(defaultCtor));
        assertTrue("LibGdxLoader(Data, true) should pack when ramsaver.spriter.pack=true", readPackField(boolTrueCtor));
        assertFalse("LibGdxLoader(Data, false) must stay false even when opt-in is enabled", readPackField(boolFalseCtor));
        assertTrue("LibGdxLoader(Data, int, int) should pack when ramsaver.spriter.pack=true", readPackField(atlasSizeCtor));
    }

    @Test
    public void patchedLoaderCreatesLazySpritesWithoutPixmapPacker() throws Exception {
        originalPackProperty = System.getProperty(ChangeSpriterLoader.PACK_PROPERTY);
        System.clearProperty(ChangeSpriterLoader.PACK_PROPERTY);

        byte[] pngBytes = createPngBytes(32, 24);
        MemoryPngFileHandle handle = new MemoryPngFileHandle("spriter/test_part.png", pngBytes);

        Application prevApp = Gdx.app;
        Files prevFiles = Gdx.files;
        try {
            Gdx.app = (Application) Proxy.newProxyInstance(
                    Application.class.getClassLoader(),
                    new Class<?>[]{Application.class},
                    (proxy, method, args) -> {
                        if ("getType".equals(method.getName())) {
                            return Application.ApplicationType.Desktop;
                        }
                        return defaultValue(method.getReturnType());
                    }
            );
            Gdx.files = (Files) Proxy.newProxyInstance(
                    Files.class.getClassLoader(),
                    new Class<?>[]{Files.class},
                    (proxy, method, args) -> {
                        if ("internal".equals(method.getName()) || "absolute".equals(method.getName())) {
                            return handle;
                        }
                        return defaultValue(method.getReturnType());
                    }
            );

            Data data = singleFileData("test_part.png", 32, 24);
            Object loader = newPatchedLoader(new Class<?>[]{Data.class}, new Object[]{data});
            Method loadMethod = patchedLoaderClass.getMethod("load", String.class);
            loadMethod.invoke(loader, "spriter");

            assertFalse("pack must remain false after load", readPackField(loader));
            assertNull("PixmapPacker must not be created when packing is disabled", readField(loader, "packer"));
            Map<?, ?> pixmaps = (Map<?, ?>) readField(loader, "pixmaps");
            assertTrue("No eager Pixmaps should be decoded when packing is disabled", pixmaps.isEmpty());

            Method getMethod = patchedLoaderClass.getMethod("get", FileReference.class);
            Sprite sprite = (Sprite) getMethod.invoke(loader, new FileReference(0, 0));
            assertNotNull("Lazy sprite should be stored in resources", sprite);
            Texture texture = sprite.getTexture();
            assertNotNull("Sprite must reference a texture", texture);
            assertTrue("Spriter sprite texture must stay fake/lazy", texture.isFake);
            assertEquals(Texture.TextureFilter.Linear, texture.getMinFilter());
            assertEquals(Texture.TextureFilter.Linear, texture.getMagFilter());
            assertEquals(32, sprite.getRegionWidth());
            assertEquals(24, sprite.getRegionHeight());
        } finally {
            Gdx.app = prevApp;
            Gdx.files = prevFiles;
        }
    }

    private static Object newPatchedLoader(Class<?>[] paramTypes, Object[] args) throws Exception {
        Constructor<?> ctor = patchedLoaderClass.getConstructor(paramTypes);
        return ctor.newInstance(args);
    }

    private static boolean readPackField(Object loader) throws Exception {
        Field packField = patchedLoaderClass.getDeclaredField("pack");
        packField.setAccessible(true);
        return packField.getBoolean(loader);
    }

    private static Object readField(Object loader, String name) throws Exception {
        Field field = patchedLoaderClass.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(loader);
    }

    private static Data emptyData() throws Exception {
        Constructor<Data> dataCtor = Data.class.getDeclaredConstructor(String.class, String.class, String.class);
        dataCtor.setAccessible(true);
        return dataCtor.newInstance("1.0", "test", "1.0");
    }

    private static Data singleFileData(String fileName, int width, int height) throws Exception {
        Data data = emptyData();
        Constructor<Folder> folderCtor = Folder.class.getDeclaredConstructor(int.class, String.class);
        folderCtor.setAccessible(true);
        Folder folder = folderCtor.newInstance(0, "root");

        Constructor<com.brashmonkey.spriter.File> fileCtor = com.brashmonkey.spriter.File.class.getDeclaredConstructor(
                int.class, String.class, Dimension.class, Point.class
        );
        fileCtor.setAccessible(true);
        com.brashmonkey.spriter.File spriterFile = fileCtor.newInstance(
                0, fileName, new Dimension(width, height), new Point(0f, 0f)
        );

        Method addFile = Folder.class.getDeclaredMethod("addFile", com.brashmonkey.spriter.File.class);
        addFile.setAccessible(true);
        addFile.invoke(folder, spriterFile);

        Method addFolder = Data.class.getDeclaredMethod("addFolder", Folder.class);
        addFolder.setAccessible(true);
        addFolder.invoke(data, folder);
        return data;
    }

    private static byte[] createPngBytes(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    private static Object defaultValue(Class<?> returnType) {
        if (!returnType.isPrimitive()) return null;
        if (returnType == boolean.class) return false;
        if (returnType == byte.class) return (byte) 0;
        if (returnType == short.class) return (short) 0;
        if (returnType == int.class) return 0;
        if (returnType == long.class) return 0L;
        if (returnType == float.class) return 0f;
        if (returnType == double.class) return 0d;
        if (returnType == char.class) return '\0';
        return null;
    }

    private static final class IsolatedPatchClassLoader extends ClassLoader {
        private final Map<String, byte[]> overrides;

        IsolatedPatchClassLoader(Map<String, byte[]> overrides, ClassLoader parent) {
            super(parent);
            this.overrides = Collections.unmodifiableMap(overrides);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    byte[] bytes = overrides.get(name);
                    if (bytes != null) {
                        loaded = defineClass(name, bytes, 0, bytes.length);
                    } else {
                        loaded = super.loadClass(name, false);
                    }
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
        }
    }

    private static final class MemoryPngFileHandle extends FileHandle {
        private final byte[] bytes;

        MemoryPngFileHandle(String path, byte[] bytes) {
            super(path, Files.FileType.Internal);
            this.bytes = bytes;
        }

        @Override
        public boolean exists() {
            return true;
        }

        @Override
        public InputStream read() {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public byte[] readBytes() {
            return bytes.clone();
        }
    }
}
