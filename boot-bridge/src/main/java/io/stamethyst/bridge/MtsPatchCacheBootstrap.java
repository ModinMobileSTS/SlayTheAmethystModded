package io.stamethyst.bridge;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.annotation.Annotation;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.CodeSource;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

public final class MtsPatchCacheBootstrap {
    private static final String PROPERTY_ENABLED = "amethyst.mts.patch_cache.enabled";
    private static final String PROPERTY_CURRENT = "amethyst.mts.patch_cache.current";
    private static final String PROPERTY_JAR = "amethyst.mts.patch_cache.jar";
    private static final String PROPERTY_BASE_JAR = "amethyst.mts.patch_cache.base_jar";
    private static final String PROPERTY_MARKER = "amethyst.mts.patch_cache.marker";
    private static final String PROPERTY_PACKAGE_DIR = "amethyst.mts.patch_cache.package_dir";
    private static final String PROPERTY_EXPECTED = "amethyst.mts.patch_cache.expected";
    private static final String PROPERTY_GAME_DIR = "amethyst.mts.patch_cache.game_dir";
    private static final long MIN_CACHE_JAR_BYTES = 1024L * 1024L;
    private static final String PREPACKAGED_LAUNCHER =
            "com.evacipated.cardcrawl.modthespire.PackageJar$PrepackagedLauncher";
    private static final String MTS_LOADER = "com.evacipated.cardcrawl.modthespire.Loader";
    private static final String MTS_MOD_INFO = "com.evacipated.cardcrawl.modthespire.ModInfo";
    private static final String MTS_PATCHER = "com.evacipated.cardcrawl.modthespire.Patcher";
    private static final String GAME_SETTINGS = "com.megacrit.cardcrawl.core.Settings";
    private static final String ANNOTATION_DB = "org.scannotation.AnnotationDB";
    private static final String SPIRE_ENUM = "com.evacipated.cardcrawl.modthespire.lib.SpireEnum";
    private static final String ENUM_BUSTER_REFLECT = "com.evacipated.cardcrawl.modthespire.EnumBusterReflect";
    private static final String REFLECTION_HELPER = "com.evacipated.cardcrawl.modthespire.ReflectionHelper";
    private static volatile ChildFirstJarClassLoader activeCachedClassLoader;

    private MtsPatchCacheBootstrap() {
    }

    static ChildFirstJarClassLoader getActiveCachedClassLoader() {
        return activeCachedClassLoader;
    }

    static void setActiveCachedClassLoaderForTest(ChildFirstJarClassLoader loader) {
        activeCachedClassLoader = loader;
    }

    public static boolean launchIfCurrent() {
        if (!Boolean.parseBoolean(System.getProperty(PROPERTY_ENABLED, "false"))) {
            return false;
        }
        if (!Boolean.parseBoolean(System.getProperty(PROPERTY_CURRENT, "false"))) {
            return false;
        }

        File cachedJar = new File(System.getProperty(PROPERTY_JAR, ""));
        File baseJar = new File(System.getProperty(PROPERTY_BASE_JAR, ""));
        File markerFile = new File(System.getProperty(PROPERTY_MARKER, ""));
        File packageDir = resolvePackageDir();
        String expectedMarker = System.getProperty(PROPERTY_EXPECTED, "").trim();
        if (expectedMarker.length() == 0 || !cachedJar.isFile() || cachedJar.length() < MIN_CACHE_JAR_BYTES) {
            log("Patch cache miss: cached jar is missing");
            return false;
        }
        File cacheRoot = cachedJar.getParentFile();
        List<MtsPatchModSourceManifest.Entry> modSources = null;
        if (MtsPatchModSourceManifest.exists(cacheRoot)) {
            modSources = MtsPatchModSourceManifest.readAndValidate(cacheRoot, packageDir);
            if (modSources == null) {
                log("Patch cache miss: mod source manifest or referenced jars are missing");
                return false;
            }
        } else if (!hasPackageJars(packageDir)) {
            log("Patch cache miss: package jars are missing");
            return false;
        }
        if (!markerMatches(markerFile, expectedMarker)) {
            log("Patch cache miss: marker changed");
            return false;
        }

        try {
            log("Launching cached MTS patch jar: " + cachedJar.getAbsolutePath());
            invokeCachedLauncher(cachedJar, baseJar, packageDir, modSources, readMtsArgs());
            return true;
        } catch (CachedGameLaunchFailure gameFailure) {
            // The cached launcher had already started the game when this failed, so
            // falling back would re-run the whole patch pipeline inside a JVM that is
            // no longer clean. Propagate instead, keeping the real crash as the cause.
            log("Cached MTS launch failed after the game started, not falling back: " + gameFailure.getCause());
            throw gameFailure;
        } catch (Throwable error) {
            log("Patch cache launch failed, falling back to ModTheSpire patching: " + error);
            error.printStackTrace(System.out);
            return false;
        }
    }

    /**
     * Marks a failure raised after control passed to the cached game launcher, to
     * separate it from the setup failures that the ModTheSpire path can still retry.
     */
    private static final class CachedGameLaunchFailure extends RuntimeException {
        CachedGameLaunchFailure(Throwable cause) {
            super(cause);
        }
    }

    private static boolean markerMatches(File markerFile, String expectedMarker) {
        try {
            if (!markerFile.isFile()) {
                return false;
            }
            String actual = new String(Files.readAllBytes(markerFile.toPath()), StandardCharsets.UTF_8).trim();
            return expectedMarker.equals(actual);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static File resolvePackageDir() {
        String raw = System.getProperty(PROPERTY_PACKAGE_DIR, "").trim();
        return raw.length() == 0 ? new File("package") : new File(raw);
    }

    private static boolean hasPackageJars(File packageDir) {
        File[] files = packageDir.isDirectory() ? packageDir.listFiles() : null;
        if (files == null) {
            return false;
        }
        for (File file : files) {
            if (file.isFile() && file.length() > 0L && file.getName().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                return true;
            }
        }
        return false;
    }

    private static String[] readMtsArgs() {
        try {
            Class<?> loader = Class.forName(MTS_LOADER);
            Object rawArgs = loader.getField("ARGS").get(null);
            if (rawArgs instanceof String[]) {
                return (String[]) rawArgs;
            }
        } catch (Throwable ignored) {
        }
        return new String[0];
    }

    public static void preparePrepackagedLaunch() throws Throwable {
        long startedAtNs = System.nanoTime();
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = MtsPatchCacheBootstrap.class.getClassLoader();
        }

        markSettingsAsModded(loader);
        applyGameWorkingDirectory();

        Class<?> mtsLoader = Class.forName(MTS_LOADER, false, loader);
        initializeWorkshopInfos(mtsLoader);
        MtsWorkshopCatalog.install(mtsLoader);
        Object modInfos = mtsLoader.getField("MODINFOS").get(null);
        if (modInfos == null || !modInfos.getClass().isArray()) {
            log("Skipping cached MTS annotation DB preparation: no mod infos");
            return;
        }

        prepareAnnotationDatabase(loader, modInfos);
        log("Prepared cached MTS launch state: mods=" + Array.getLength(modInfos));
        logElapsed("Prepared cached MTS prepackaged launch", startedAtNs);
    }

    private static void initializeWorkshopInfos(Class<?> mtsLoader) throws IllegalAccessException {
        Field workshopInfos;
        try {
            workshopInfos = mtsLoader.getDeclaredField("WORKSHOP_INFOS");
        } catch (NoSuchFieldException ignored) {
            return;
        }
        workshopInfos.setAccessible(true);
        if (workshopInfos.get(null) == null) {
            // Loader.main normally creates this list, but cached launches bypass that path.
            workshopInfos.set(null, new ArrayList<Object>());
            log("Initialized cached MTS workshop infos: items=0");
        }
    }

    public static boolean bustPrepackagedEnumsFromCache() throws Throwable {
        long startedAtNs = System.nanoTime();
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = MtsPatchCacheBootstrap.class.getClassLoader();
        }

        Set<String> enumClassNames = collectCachedSpireEnumClasses(loader);
        if (enumClassNames == null) {
            log("Cached MTS enum DB unavailable, falling back to original enum scan");
            return false;
        }
        if (enumClassNames.isEmpty()) {
            logElapsed("Skipped cached MTS enum scan: no SpireEnum entries", startedAtNs);
            return true;
        }

        int fieldCount = bustEnums(loader, enumClassNames);
        log("Applied cached MTS SpireEnum entries: classes=" + enumClassNames.size() +
                " fields=" + fieldCount);
        logElapsed("Applied cached MTS SpireEnum entries", startedAtNs);
        return true;
    }

    private static Set<String> collectCachedSpireEnumClasses(ClassLoader loader) throws Throwable {
        Class<?> patcher = Class.forName(MTS_PATCHER, false, loader);
        Field annotationDbMapField = patcher.getField("annotationDBMap");
        Object rawMap = annotationDbMapField.get(null);
        if (!(rawMap instanceof Map)) {
            return null;
        }
        Map<?, ?> annotationDbMap = (Map<?, ?>) rawMap;
        if (annotationDbMap.isEmpty()) {
            return null;
        }

        Class<?> annotationDbClass = Class.forName(ANNOTATION_DB, false, loader);
        Method getAnnotationIndex = annotationDbClass.getMethod("getAnnotationIndex");
        Class<?> spireEnumClass = Class.forName(SPIRE_ENUM, false, loader);
        String spireEnumName = spireEnumClass.getName();
        Set<String> enumClassNames = new LinkedHashSet<String>();
        for (Object db : annotationDbMap.values()) {
            addSpireEnumClasses(getAnnotationIndex, spireEnumName, db, enumClassNames);
        }
        addPrepackagedJarSpireEnumClasses(loader, annotationDbClass, getAnnotationIndex, spireEnumName, enumClassNames);
        return enumClassNames;
    }

    private static void addPrepackagedJarSpireEnumClasses(
            ClassLoader loader,
            Class<?> annotationDbClass,
            Method getAnnotationIndex,
            String spireEnumName,
            Set<String> enumClassNames
    ) throws Throwable {
        Set<String> cachedEnumClassNames = readCachedPrepackagedJarSpireEnumClasses();
        if (cachedEnumClassNames != null) {
            enumClassNames.addAll(cachedEnumClassNames);
            log("Loaded cached MTS main jar SpireEnum entries: classes=" + cachedEnumClassNames.size());
            return;
        }

        Class<?> launcher = Class.forName(PREPACKAGED_LAUNCHER, false, loader);
        URL launcherUrl = launcher.getProtectionDomain().getCodeSource().getLocation();
        Object db = annotationDbClass.getDeclaredConstructor().newInstance();
        annotationDbClass.getMethod("setScanClassAnnotations", boolean.class).invoke(db, false);
        annotationDbClass.getMethod("setScanMethodAnnotations", boolean.class).invoke(db, false);
        annotationDbClass.getMethod("scanArchives", URL[].class).invoke(db, (Object) new URL[]{launcherUrl});
        addSpireEnumClasses(getAnnotationIndex, spireEnumName, db, enumClassNames);
    }

    private static Set<String> readCachedPrepackagedJarSpireEnumClasses() {
        File cacheRoot = new File(System.getProperty(PROPERTY_JAR, "")).getParentFile();
        if (cacheRoot == null) {
            return null;
        }
        try {
            return MtsPatchMainJarSpireEnumCache.read(cacheRoot);
        } catch (Throwable error) {
            log("Cached MTS main jar SpireEnum index missed, scanning patched jar: " + error);
            return null;
        }
    }

    private static void addSpireEnumClasses(
            Method getAnnotationIndex,
            String spireEnumName,
            Object db,
            Set<String> enumClassNames
    ) throws Throwable {
        if (db == null) {
            return;
        }
        Object rawIndex = getAnnotationIndex.invoke(db);
        if (!(rawIndex instanceof Map)) {
            return;
        }
        Object rawClasses = ((Map<?, ?>) rawIndex).get(spireEnumName);
        if (!(rawClasses instanceof Iterable)) {
            return;
        }
        for (Object item : (Iterable<?>) rawClasses) {
            if (item instanceof String) {
                enumClassNames.add((String) item);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static int bustEnums(ClassLoader loader, Set<String> enumClassNames) throws Throwable {
        Class<?> patcher = Class.forName(MTS_PATCHER, false, loader);
        Field enumBusterMapField = patcher.getDeclaredField("enumBusterMap");
        enumBusterMapField.setAccessible(true);
        Map<Class<?>, Object> enumBusterMap = (Map<Class<?>, Object>) enumBusterMapField.get(null);

        Class<? extends Annotation> spireEnumAnnotation =
                (Class<? extends Annotation>) Class.forName(SPIRE_ENUM, false, loader);
        Method spireEnumName = spireEnumAnnotation.getMethod("name");
        Class<?> enumBusterClass = Class.forName(ENUM_BUSTER_REFLECT, true, loader);
        Constructor<?> enumBusterConstructor = enumBusterClass.getConstructor(ClassLoader.class, Class.class);
        Method make = enumBusterClass.getMethod("make", String.class);
        Method addByValue = enumBusterClass.getMethod("addByValue", Enum.class);
        Method setStaticFinalField = Class.forName(REFLECTION_HELPER, true, loader)
                .getMethod("setStaticFinalField", Field.class, Object.class);

        int fieldCount = 0;
        for (String className : enumClassNames) {
            Class<?> holder = loader.loadClass(className);
            Field[] fields = holder.getDeclaredFields();
            for (Field field : fields) {
                Annotation annotation = field.getDeclaredAnnotation(spireEnumAnnotation);
                if (annotation == null) {
                    continue;
                }
                String enumName = field.getName();
                String configuredName = String.valueOf(spireEnumName.invoke(annotation));
                if (!configuredName.isEmpty()) {
                    enumName = configuredName;
                }

                Class<?> enumType = field.getType();
                Object enumBuster = enumBusterMap.get(enumType);
                if (enumBuster == null) {
                    enumBuster = enumBusterConstructor.newInstance(loader, enumType);
                    enumBusterMap.put(enumType, enumBuster);
                }
                Object enumValue = make.invoke(enumBuster, enumName);
                addByValue.invoke(enumBuster, enumValue);
                try {
                    setStaticFinalField.invoke(null, enumType.getField(enumName), enumValue);
                } catch (NoSuchFieldException ignored) {
                }
                field.setAccessible(true);
                field.set(null, enumValue);
                fieldCount++;
            }
        }
        return fieldCount;
    }

    private static void prepareAnnotationDatabase(ClassLoader loader, Object modInfos) throws Throwable {
        long startedAtNs = System.nanoTime();
        File cacheRoot = new File(System.getProperty(PROPERTY_JAR, "")).getParentFile();
        if (cacheRoot != null) {
            try {
                // Called for its side effect of populating Patcher.annotationDBMap,
                // which the SpireEnum pass in bustPrepackagedEnumsFromCache reads
                // afterwards. It deliberately does not collect patch sets: their only
                // consumer is Patcher.injectPatches, which must not run on a cache hit
                // because the cached jar already carries the injected bytecode.
                MtsPatchAnnotationDbCache.restoreIntoPatcher(loader, cacheRoot, resolvePackageDir(), modInfos);
                log("Prepared cached MTS annotation DB from cache: mods=" + Array.getLength(modInfos));
                logElapsed("Prepared cached MTS annotation DB", startedAtNs);
                return;
            } catch (Throwable error) {
                log("Cached MTS annotation DB restore missed, scanning mods: " + error);
            }
        }

        Class<?> patcher = Class.forName(MTS_PATCHER, false, loader);
        Method findPatches = patcher.getMethod("findPatches", modInfos.getClass());
        try {
            findPatches.invoke(null, (Object) modInfos);
            log("Prepared cached MTS annotation DB: mods=" + Array.getLength(modInfos));
            logElapsed("Prepared cached MTS annotation DB", startedAtNs);
        } catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            throw cause == null ? error : cause;
        }
    }

    public static void preparePrepackagedPackageUrls() throws Throwable {
        long startedAtNs = System.nanoTime();
        ClassLoader loader = Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = MtsPatchCacheBootstrap.class.getClassLoader();
        }

        Class<?> mtsLoader = Class.forName(MTS_LOADER, false, loader);
        Object modInfos = mtsLoader.getField("MODINFOS").get(null);
        if (modInfos == null || !modInfos.getClass().isArray()) {
            log("Skipping cached MTS package URL preparation: no mod infos");
            return;
        }

        File packageDir = resolvePackageDir();
        File cacheRoot = resolveCacheRoot(packageDir);
        Class<?> modInfoClass = Class.forName(MTS_MOD_INFO, false, loader);
        java.lang.reflect.Field jarUrlField = modInfoClass.getField("jarURL");
        if (MtsPatchModSourceManifest.exists(cacheRoot)) {
            List<MtsPatchModSourceManifest.Entry> entries = MtsPatchModSourceManifest.read(cacheRoot, packageDir);
            int modCount = Array.getLength(modInfos);
            if (entries == null || entries.size() != modCount) {
                throw new IOException(
                        "Cached MTS mod source manifest count mismatch: manifest=" +
                                (entries == null ? -1 : entries.size()) +
                                " mods=" + modCount
                );
            }
            for (int i = 0; i < modCount; i++) {
                Object modInfo = Array.get(modInfos, i);
                jarUrlField.set(modInfo, entries.get(i).sourceJar.toURI().toURL());
            }
            log("Prepared cached MTS in-place mod URLs: mods=" + modCount);
            logElapsed("Prepared cached MTS package URLs", startedAtNs);
            return;
        }

        int prepared = 0;
        for (int i = 0; i < Array.getLength(modInfos); i++) {
            Object modInfo = Array.get(modInfos, i);
            Object rawUrl = jarUrlField.get(modInfo);
            if (!(rawUrl instanceof URL)) {
                continue;
            }
            File packageJar = resolveCachedPackageJar(packageDir, (URL) rawUrl);
            if (packageJar == null) {
                continue;
            }
            jarUrlField.set(modInfo, packageJar.toURI().toURL());
            prepared++;
        }
        log("Prepared cached MTS package URLs: mods=" + prepared + " packageDir=" + packageDir.getAbsolutePath());
        logElapsed("Prepared cached MTS package URLs", startedAtNs);
    }

    private static File resolveCacheRoot(File packageDir) {
        String rawJar = System.getProperty(PROPERTY_JAR, "").trim();
        if (rawJar.length() != 0) {
            File parent = new File(rawJar).getParentFile();
            if (parent != null) {
                return parent;
            }
        }
        return packageDir == null ? null : packageDir.getParentFile();
    }

    private static void markSettingsAsModded(ClassLoader loader) throws Throwable {
        try {
            Class<?> settings = Class.forName(GAME_SETTINGS, false, loader);
            settings.getDeclaredField("isModded").set(null, Boolean.TRUE);
            settings.getDeclaredField("isDev").set(null, Boolean.FALSE);
        } catch (ClassNotFoundException ignored) {
        } catch (NoSuchFieldException ignored) {
        }
    }

    private static void applyGameWorkingDirectory() {
        String rawGameDir = System.getProperty(PROPERTY_GAME_DIR, "").trim();
        if (rawGameDir.length() == 0) {
            return;
        }
        String gameDir = new File(rawGameDir).getAbsolutePath();
        System.setProperty("user.dir", gameDir);
        log("Using game working directory for cached MTS launch: " + gameDir);
    }

    private static String packageFileName(URL url) {
        try {
            return new File(url.toURI()).getName();
        } catch (Throwable ignored) {
            String path = url.getPath();
            int index = path.lastIndexOf('/');
            return index >= 0 ? path.substring(index + 1) : path;
        }
    }

    private static File resolveCachedPackageJar(File packageDir, URL url) {
        String fileName = packageFileName(url);
        if (fileName.length() == 0) {
            return null;
        }

        LinkedHashSet<String> candidates = new LinkedHashSet<String>();
        addPackageFileNameCandidates(candidates, fileName);

        for (String candidate : candidates) {
            File packageJar = new File(packageDir, candidate);
            if (packageJar.isFile()) {
                if (!candidate.equals(fileName)) {
                    log("Resolved cached MTS package URL " + fileName + " to existing jar " + candidate);
                }
                return packageJar;
            }
        }
        return new File(packageDir, fileName);
    }

    private static void addPackageFileNameCandidates(Set<String> candidates, String fileName) {
        if (fileName == null || fileName.length() == 0) {
            return;
        }
        addPackageFileNameCandidate(candidates, fileName);
        addPackageFileNameCandidate(candidates, decodeUrlComponent(fileName));
    }

    private static void addPackageFileNameCandidate(Set<String> candidates, String fileName) {
        if (fileName == null || fileName.length() == 0) {
            return;
        }
        candidates.add(fileName);
        candidates.add(decodeJsonFileNameEscapes(fileName));
    }

    private static String decodeUrlComponent(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (Throwable ignored) {
            return value;
        }
    }

    private static String decodeJsonFileNameEscapes(String value) {
        return value
                .replace("\\u0026", "&")
                .replace("u0026", "&")
                .replace("\\u0027", "'")
                .replace("u0027", "'");
    }

    private static void invokeCachedLauncher(
            File cachedJar,
            File baseJar,
            File packageDir,
            List<MtsPatchModSourceManifest.Entry> modSources,
            String[] args
    ) throws Throwable {
        long urlStartNs = System.nanoTime();
        URL[] urls = modSources != null
                ? buildInPlaceCacheUrls(cachedJar, baseJar, modSources)
                : buildCacheUrls(cachedJar, baseJar, packageDir);
        OverrideIndex overrideIndex = modSources != null
                ? loadOverrideIndex(modSources)
                : OverrideIndex.EMPTY;
        logElapsed(
                "Built cached MTS URL classpath entries=" + urls.length +
                        " overrideClasses=" + overrideIndex.classes.size(),
                urlStartNs
        );
        long loaderStartNs = System.nanoTime();
        ChildFirstJarClassLoader loader = new ChildFirstJarClassLoader(
                urls,
                MtsPatchCacheBootstrap.class.getClassLoader(),
                overrideIndex.classes,
                overrideIndex.resources
        );
        logElapsed("Created cached MTS classloader", loaderStartNs);
        Thread thread = Thread.currentThread();
        ClassLoader previousContextLoader = thread.getContextClassLoader();
        String previousUserDir = System.getProperty("user.dir");
        boolean handedOffToCachedLauncher = false;
        try {
            thread.setContextClassLoader(loader);
            File cacheRoot = cachedJar.getParentFile();
            if (cacheRoot != null) {
                System.setProperty("user.dir", cacheRoot.getAbsolutePath());
            }
            long launcherLoadStartNs = System.nanoTime();
            Class<?> launcher = Class.forName(PREPACKAGED_LAUNCHER, true, loader);
            logElapsed("Loaded cached MTS prepackaged launcher", launcherLoadStartNs);
            long methodLookupStartNs = System.nanoTime();
            Method main = launcher.getMethod("main", String[].class);
            logElapsed("Resolved cached MTS launcher main", methodLookupStartNs);
            log("Invoking cached MTS prepackaged launcher");
            // Keep the cached classloader visible to BootBridgeGameStateProbe even after
            // DesktopLauncher.main returns, because LibGDX runs the game loop on its own thread.
            activeCachedClassLoader = loader;
            handedOffToCachedLauncher = true;
            try {
                main.invoke(null, (Object) args);
            } catch (Throwable gameFailure) {
                // Everything above this point can still be retried by the normal
                // ModTheSpire path. Once the launcher itself is running, the JVM has
                // taken static MTS state, loaded the game classes, and possibly opened
                // a window, so a second patch-and-launch pass in the same JVM cannot
                // succeed. Mark the failure so the caller reports it instead of
                // silently falling back.
                Throwable cause = gameFailure instanceof InvocationTargetException
                        ? gameFailure.getCause()
                        : gameFailure;
                throw new CachedGameLaunchFailure(cause == null ? gameFailure : cause);
            }
        } finally {
            if (!handedOffToCachedLauncher && activeCachedClassLoader == loader) {
                activeCachedClassLoader = null;
            }
            if (previousUserDir == null) {
                System.clearProperty("user.dir");
            } else {
                System.setProperty("user.dir", previousUserDir);
            }
            thread.setContextClassLoader(previousContextLoader);
        }
    }

    private static URL[] buildInPlaceCacheUrls(
            File cachedJar,
            File baseJar,
            List<MtsPatchModSourceManifest.Entry> modSources
    ) throws Exception {
        List<URL> urls = new ArrayList<URL>(modSources.size() + 2);
        urls.add(cachedJar.toURI().toURL());
        for (MtsPatchModSourceManifest.Entry entry : modSources) {
            urls.add(entry.sourceJar.toURI().toURL());
        }
        if (baseJar.isFile()) {
            urls.add(baseJar.toURI().toURL());
        }
        return urls.toArray(new URL[urls.size()]);
    }

    private static OverrideIndex loadOverrideIndex(
            List<MtsPatchModSourceManifest.Entry> modSources
    ) throws IOException {
        Map<String, OverrideClassEntry> classes = null;
        Map<String, URL> resources = null;
        byte[] buffer = new byte[8192];
        for (MtsPatchModSourceManifest.Entry entry : modSources) {
            if (entry.overrideJar == null) {
                continue;
            }
            if (classes == null) {
                classes = new LinkedHashMap<String, OverrideClassEntry>();
                resources = new LinkedHashMap<String, URL>();
            }
            URL sourceJarUrl = entry.sourceJar.toURI().toURL();
            URL overrideJarUrl = entry.overrideJar.toURI().toURL();
            JarFile jarFile = new JarFile(entry.overrideJar);
            try {
                Enumeration<JarEntry> jarEntries = jarFile.entries();
                while (jarEntries.hasMoreElements()) {
                    JarEntry jarEntry = jarEntries.nextElement();
                    if (jarEntry.isDirectory()) {
                        continue;
                    }
                    String name = jarEntry.getName();
                    if (name.startsWith("META-INF/")) {
                        continue;
                    }
                    if (!resources.containsKey(name)) {
                        resources.put(name, new URL("jar:" + overrideJarUrl.toExternalForm() + "!/" + name));
                    }
                    if (name.endsWith(".class")) {
                        String className = name.substring(0, name.length() - ".class".length()).replace('/', '.');
                        if (!classes.containsKey(className)) {
                            classes.put(
                                    className,
                                    new OverrideClassEntry(readAllBytes(jarFile, jarEntry, buffer), sourceJarUrl)
                            );
                        }
                    }
                }
            } finally {
                jarFile.close();
            }
        }
        if (classes == null || classes.isEmpty()) {
            return OverrideIndex.EMPTY;
        }
        return new OverrideIndex(classes, resources);
    }

    private static byte[] readAllBytes(JarFile jarFile, JarEntry entry, byte[] buffer) throws IOException {
        InputStream input = jarFile.getInputStream(entry);
        try {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            int count;
            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        } finally {
            input.close();
        }
    }

    private static URL[] buildCacheUrls(File cachedJar, File baseJar, File packageDir) throws Exception {
        List<URL> urls = new ArrayList<URL>();
        urls.add(cachedJar.toURI().toURL());
        File[] files = packageDir.isDirectory() ? packageDir.listFiles() : null;
        if (files != null) {
            for (File file : files) {
                if (file.isFile() && file.getName().toLowerCase(Locale.ROOT).endsWith(".jar")) {
                    urls.add(file.toURI().toURL());
                }
            }
        }
        if (baseJar.isFile()) {
            urls.add(baseJar.toURI().toURL());
        }
        return urls.toArray(new URL[urls.size()]);
    }

    private static void log(String message) {
        System.out.println("[Amethyst] " + message);
    }

    private static void logElapsed(String message, long startedAtNs) {
        long elapsedMs = (System.nanoTime() - startedAtNs) / 1000000L;
        log(message + " took " + elapsedMs + "ms");
    }

    private static final class OverrideClassEntry {
        final byte[] bytes;
        final URL codeSourceUrl;

        OverrideClassEntry(byte[] bytes, URL codeSourceUrl) {
            this.bytes = bytes;
            this.codeSourceUrl = codeSourceUrl;
        }
    }

    private static final class OverrideIndex {
        static final OverrideIndex EMPTY = new OverrideIndex(
                Collections.<String, OverrideClassEntry>emptyMap(),
                Collections.<String, URL>emptyMap()
        );
        final Map<String, OverrideClassEntry> classes;
        final Map<String, URL> resources;

        OverrideIndex(Map<String, OverrideClassEntry> classes, Map<String, URL> resources) {
            this.classes = classes;
            this.resources = resources;
        }
    }

    static final class ChildFirstJarClassLoader extends URLClassLoader {
        static {
            // Without this the JVM serializes every loadClass call on a single lock.
            // Mod scanner threads, BaseMod, and the GDX asset threads all load
            // classes concurrently through this loader, so a single lock is both a
            // startup bottleneck and a deadlock risk once a parent-first delegation
            // happens while another thread holds the parent's lock.
            registerAsParallelCapable();
        }

        private final Map<String, OverrideClassEntry> overrideClasses;
        private final Map<String, URL> overrideResources;

        ChildFirstJarClassLoader(URL[] urls, ClassLoader parent) {
            this(
                    urls,
                    parent,
                    Collections.<String, OverrideClassEntry>emptyMap(),
                    Collections.<String, URL>emptyMap()
            );
        }

        ChildFirstJarClassLoader(
                URL[] urls,
                ClassLoader parent,
                Map<String, OverrideClassEntry> overrideClasses,
                Map<String, URL> overrideResources
        ) {
            super(urls, parent);
            this.overrideClasses = overrideClasses == null
                    ? Collections.<String, OverrideClassEntry>emptyMap()
                    : overrideClasses;
            this.overrideResources = overrideResources == null
                    ? Collections.<String, URL>emptyMap()
                    : overrideResources;
        }

        Class<?> findAlreadyLoadedClass(String name) {
            return findLoadedClass(name);
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            OverrideClassEntry override = overrideClasses.get(name);
            if (override != null) {
                definePackageIfAbsent(name);
                CodeSource codeSource = new CodeSource(override.codeSourceUrl, (Certificate[]) null);
                return defineClass(name, override.bytes, 0, override.bytes.length, codeSource);
            }
            return super.findClass(name);
        }

        private void definePackageIfAbsent(String className) {
            int dot = className.lastIndexOf('.');
            if (dot <= 0) {
                return;
            }
            String pkgName = className.substring(0, dot);
            if (getPackage(pkgName) != null) {
                return;
            }
            try {
                definePackage(pkgName, null, null, null, null, null, null, null);
            } catch (IllegalArgumentException ignored) {
                // Another thread won the parallel classloading race for this package.
            }
        }

        @Override
        public URL findResource(String name) {
            URL override = overrideResources.get(name);
            if (override != null) {
                return override;
            }
            return super.findResource(name);
        }

        @Override
        public Enumeration<URL> findResources(String name) throws IOException {
            URL override = overrideResources.get(name);
            Enumeration<URL> base = super.findResources(name);
            if (override == null) {
                return base;
            }
            List<URL> ordered = new ArrayList<URL>();
            ordered.add(override);
            addAll(ordered, base);
            return Collections.enumeration(ordered);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) {
                    loaded = isParentFirst(name) ? loadParentFirst(name) : loadChildFirst(name);
                }
                if (resolve) {
                    resolveClass(loaded);
                }
                return loaded;
            }
        }

        private Class<?> loadParentFirst(String name) throws ClassNotFoundException {
            try {
                return super.loadClass(name, false);
            } catch (ClassNotFoundException parentMiss) {
                // The reserved namespaces are not guaranteed to be complete in the
                // parent. `io.stamethyst.bridge.FirstPersonGyroBridge`, for example,
                // ships inside the gdx patch that is merged into the cached jar and
                // has never been on the launch classpath. Falling back keeps the
                // namespace list from turning into a hardcoded per-class exception.
                try {
                    return findClass(name);
                } catch (ClassNotFoundException childMiss) {
                    throw parentMiss;
                }
            }
        }

        private Class<?> loadChildFirst(String name) throws ClassNotFoundException {
            try {
                return findClass(name);
            } catch (ClassNotFoundException childMiss) {
                return super.loadClass(name, false);
            }
        }

        @Override
        public URL getResource(String name) {
            // Class lookup is child-first, so resource lookup has to match. Otherwise
            // the parent's unpatched ModTheSpire.jar can answer for a resource whose
            // class-side counterpart came from the cached patched jar.
            URL childResource = findResource(name);
            if (childResource != null) {
                return childResource;
            }
            return super.getResource(name);
        }

        @Override
        public Enumeration<URL> getResources(String name) throws IOException {
            List<URL> ordered = new ArrayList<URL>();
            addAll(ordered, findResources(name));
            ClassLoader parent = getParent();
            if (parent != null) {
                addAll(ordered, parent.getResources(name));
            }
            return Collections.enumeration(ordered);
        }

        private static void addAll(List<URL> target, Enumeration<URL> source) {
            if (source == null) {
                return;
            }
            while (source.hasMoreElements()) {
                URL url = source.nextElement();
                if (url != null && !target.contains(url)) {
                    target.add(url);
                }
            }
        }

        /**
         * Namespaces that must resolve to a single class identity across the parent
         * and the cached jars. Anything loaded on both sides would otherwise produce
         * two distinct Class objects and fail with ClassCastException the moment an
         * instance crosses the boundary.
         *
         * ModTheSpire's own classes are deliberately absent: the cached jar carries
         * the patched copies and those are the ones the game must run.
         */
        private boolean isParentFirst(String name) {
            return startsWithPackage(name, "java") ||
                    startsWithPackage(name, "javax") ||
                    startsWithPackage(name, "sun") ||
                    startsWithPackage(name, "jdk") ||
                    startsWithPackage(name, "org.w3c.dom") ||
                    startsWithPackage(name, "org.xml.sax") ||
                    startsWithPackage(name, "org.ietf.jgss") ||
                    startsWithPackage(name, "com.badlogic.gdx") ||
                    startsWithPackage(name, "org.lwjgl") ||
                    startsWithPackage(name, "org.apache.logging.log4j") ||
                    startsWithPackage(name, "org.slf4j") ||
                    startsWithPackage(name, "io.stamethyst.bridge");
        }

        /**
         * Matches on a package boundary so an unrelated mod class such as
         * `javafx.Thing` or `sunset.Mod` is not mistaken for a reserved namespace.
         */
        private static boolean startsWithPackage(String name, String packageName) {
            return name.startsWith(packageName) &&
                    name.length() > packageName.length() &&
                    name.charAt(packageName.length()) == '.';
        }
    }
}
