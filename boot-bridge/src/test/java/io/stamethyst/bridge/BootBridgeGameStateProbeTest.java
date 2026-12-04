package io.stamethyst.bridge;

import org.junit.After;
import org.junit.Test;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.FileOutputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.zip.Deflater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class BootBridgeGameStateProbeTest {
    private static final String CARD_CRAWL_GAME_CLASS = "com.megacrit.cardcrawl.core.CardCrawlGame";
    private static final String PROP_CLINIT_RAN = "amethyst.test.probe.clinit_ran";
    private static final String PROP_ENABLED = "amethyst.mts.patch_cache.enabled";
    private static final String PROP_CURRENT = "amethyst.mts.patch_cache.current";
    private static final String PROP_JAR = "amethyst.mts.patch_cache.jar";
    private static final String PROP_BASE_JAR = "amethyst.mts.patch_cache.base_jar";
    private static final String PROP_MARKER = "amethyst.mts.patch_cache.marker";
    private static final String PROP_PACKAGE_DIR = "amethyst.mts.patch_cache.package_dir";
    private static final String PROP_EXPECTED = "amethyst.mts.patch_cache.expected";
    private static final String PROP_GAME_DIR = "amethyst.mts.patch_cache.game_dir";

    @After
    public void tearDown() {
        MtsPatchCacheBootstrap.setActiveCachedClassLoaderForTest(null);
        System.clearProperty(PROP_CLINIT_RAN);
        System.clearProperty(PROP_ENABLED);
        System.clearProperty(PROP_CURRENT);
        System.clearProperty(PROP_JAR);
        System.clearProperty(PROP_BASE_JAR);
        System.clearProperty(PROP_MARKER);
        System.clearProperty(PROP_PACKAGE_DIR);
        System.clearProperty(PROP_EXPECTED);
        System.clearProperty(PROP_GAME_DIR);
    }

    @Test
    public void readSnapshot_doesNotPrematurelyLoadOrInitializeCachedCardCrawlGame() throws Exception {
        File root = Files.createTempDirectory("boot-bridge-probe-unloaded-").toFile();
        try {
            File gameJar = buildFakeCachedGameJar(root, false);
            MtsPatchCacheBootstrap.ChildFirstJarClassLoader loader =
                    new MtsPatchCacheBootstrap.ChildFirstJarClassLoader(
                            new URL[]{gameJar.toURI().toURL()},
                            BootBridgeGameStateProbeTest.class.getClassLoader()
                    );
            MtsPatchCacheBootstrap.setActiveCachedClassLoaderForTest(loader);

            BootBridgeGameStateProbe probe = new BootBridgeGameStateProbe();
            try {
                probe.readSnapshot();
                fail("Expected ClassNotFoundException before cached loader loads CardCrawlGame");
            } catch (ClassNotFoundException expected) {
                // Expected before DesktopLauncher loads CardCrawlGame.
            }

            assertNull(
                    "Probe must not load CardCrawlGame into the cached classloader prematurely",
                    loader.findAlreadyLoadedClass(CARD_CRAWL_GAME_CLASS)
            );
            assertNull(
                    "Probe must not trigger CardCrawlGame static initialization prematurely",
                    System.getProperty(PROP_CLINIT_RAN)
            );
        } finally {
            deleteRecursively(root);
        }
    }

    @Test
    public void readSnapshot_readsSplashAndMainMenuStateFromWatcherThreadUnderCachedLoader() throws Exception {
        File root = Files.createTempDirectory("boot-bridge-probe-loaded-").toFile();
        try {
            File gameJar = buildFakeCachedGameJar(root, false);
            MtsPatchCacheBootstrap.ChildFirstJarClassLoader loader =
                    new MtsPatchCacheBootstrap.ChildFirstJarClassLoader(
                            new URL[]{gameJar.toURI().toURL()},
                            BootBridgeGameStateProbeTest.class.getClassLoader()
                    );
            MtsPatchCacheBootstrap.setActiveCachedClassLoaderForTest(loader);

            Class<?> gameClass = Class.forName(CARD_CRAWL_GAME_CLASS, true, loader);
            gameClass.getMethod("enterSplash", float.class).invoke(null, 0.92f);

            BootBridgeGameStateProbe probe = new BootBridgeGameStateProbe();
            BootBridgeGameStateProbe.Snapshot splashSnapshot = readSnapshotOnWatcherThread(probe);
            assertNotNull(splashSnapshot);
            assertEquals("SPLASH", splashSnapshot.modeName);
            assertEquals("WAIT", splashSnapshot.splashPhaseName);
            assertEquals(0.92f, splashSnapshot.splashLogoAlpha, 0.001f);
            assertTrue(BootBridgeGameStateWatcher.isSplashLogoVisible(splashSnapshot, true));

            gameClass.getMethod("enterMainMenu").invoke(null);
            BootBridgeGameStateProbe.Snapshot menuSnapshot = readSnapshotOnWatcherThread(probe);
            assertNotNull(menuSnapshot);
            assertEquals("CHAR_SELECT", menuSnapshot.modeName);
            assertTrue(menuSnapshot.hasMainMenuScreen);
            assertEquals("MAIN_MENU", menuSnapshot.menuScreenName);
            assertTrue(BootBridgeGameStateWatcher.isReadyGameState(menuSnapshot, false));
        } finally {
            deleteRecursively(root);
        }
    }

    @Test
    public void launchIfCurrent_keepsCachedClassLoaderVisibleToProbeAfterLauncherReturns() throws Exception {
        File root = Files.createTempDirectory("boot-bridge-probe-launch-").toFile();
        try {
            File cachedJar = buildFakeCachedGameJar(root, true);
            File marker = new File(root, ".mts_patch_cache");
            File packageDir = new File(root, "package");
            File gameDir = new File(root, "game");
            Files.write(marker.toPath(), "expected\n".getBytes(StandardCharsets.UTF_8));
            writeMinimalPackageJar(packageDir);

            System.setProperty(PROP_ENABLED, "true");
            System.setProperty(PROP_CURRENT, "true");
            System.setProperty(PROP_JAR, cachedJar.getAbsolutePath());
            System.setProperty(PROP_BASE_JAR, "");
            System.setProperty(PROP_MARKER, marker.getAbsolutePath());
            System.setProperty(PROP_PACKAGE_DIR, packageDir.getAbsolutePath());
            System.setProperty(PROP_EXPECTED, "expected");
            System.setProperty(PROP_GAME_DIR, gameDir.getAbsolutePath());

            assertTrue(MtsPatchCacheBootstrap.launchIfCurrent());
            assertNotNull(
                    "Active cached classloader must remain registered after PrepackagedLauncher.main returns",
                    MtsPatchCacheBootstrap.getActiveCachedClassLoader()
            );

            BootBridgeGameStateProbe.Snapshot snapshot =
                    readSnapshotOnWatcherThread(new BootBridgeGameStateProbe());
            assertNotNull(snapshot);
            assertEquals("CHAR_SELECT", snapshot.modeName);
            assertTrue(snapshot.hasMainMenuScreen);
            assertEquals("MAIN_MENU", snapshot.menuScreenName);
            assertTrue(BootBridgeGameStateWatcher.isReadyGameState(snapshot, false));
        } finally {
            deleteRecursively(root);
        }
    }

    @Test
    public void launchIfCurrent_leavesActiveCachedClassLoaderNullWhenSetupFails() throws Exception {
        File root = Files.createTempDirectory("boot-bridge-probe-fallback-").toFile();
        try {
            File cachedJar = new File(root, "desktop-1.0-modded.jar");
            try (JarOutputStream out = new JarOutputStream(new FileOutputStream(cachedJar))) {
                out.setLevel(Deflater.NO_COMPRESSION);
                out.putNextEntry(new JarEntry("padding.bin"));
                out.write(new byte[1024 * 1024 + 64]);
                out.closeEntry();
            }
            assertTrue(cachedJar.length() >= 1024L * 1024L);
            File marker = new File(root, ".mts_patch_cache");
            File packageDir = new File(root, "package");
            File gameDir = new File(root, "game");
            Files.write(marker.toPath(), "expected\n".getBytes(StandardCharsets.UTF_8));
            writeMinimalPackageJar(packageDir);

            System.setProperty(PROP_ENABLED, "true");
            System.setProperty(PROP_CURRENT, "true");
            System.setProperty(PROP_JAR, cachedJar.getAbsolutePath());
            System.setProperty(PROP_BASE_JAR, "");
            System.setProperty(PROP_MARKER, marker.getAbsolutePath());
            System.setProperty(PROP_PACKAGE_DIR, packageDir.getAbsolutePath());
            System.setProperty(PROP_EXPECTED, "expected");
            System.setProperty(PROP_GAME_DIR, gameDir.getAbsolutePath());

            assertFalse(MtsPatchCacheBootstrap.launchIfCurrent());
            assertNull(MtsPatchCacheBootstrap.getActiveCachedClassLoader());
        } finally {
            deleteRecursively(root);
        }
    }

    private static BootBridgeGameStateProbe.Snapshot readSnapshotOnWatcherThread(
            final BootBridgeGameStateProbe probe
    ) throws Exception {
        final AtomicReference<BootBridgeGameStateProbe.Snapshot> result =
                new AtomicReference<BootBridgeGameStateProbe.Snapshot>();
        final AtomicReference<Throwable> failure = new AtomicReference<Throwable>();
        Thread watcher = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    result.set(probe.readSnapshot());
                } catch (Throwable error) {
                    failure.set(error);
                }
            }
        }, "Test-BootBridge-MenuWatcher");
        watcher.setContextClassLoader(ClassLoader.getSystemClassLoader());
        watcher.start();
        watcher.join(5000L);
        if (failure.get() != null) {
            Throwable error = failure.get();
            if (error instanceof Exception) {
                throw (Exception) error;
            }
            throw new AssertionError(error);
        }
        return result.get();
    }

    private static File buildFakeCachedGameJar(File root, boolean includePrepackagedLauncher) throws Exception {
        File sourceDir = new File(root, "src");
        File classesDir = new File(root, "classes");
        classesDir.mkdirs();

        File gameSource = new File(sourceDir, "com/megacrit/cardcrawl/core/CardCrawlGame.java");
        gameSource.getParentFile().mkdirs();
        String gameCode =
                "package com.megacrit.cardcrawl.core;\n" +
                "public class CardCrawlGame {\n" +
                "    public enum GameMode { SPLASH, CHAR_SELECT, GAMEPLAY }\n" +
                "    public static class FakeColor {\n" +
                "        public float a;\n" +
                "        public FakeColor(float a) { this.a = a; }\n" +
                "    }\n" +
                "    public static class FakeSplashScreen {\n" +
                "        public enum Phase { INIT, WAIT, FADE_OUT }\n" +
                "        public Phase phase;\n" +
                "        public FakeColor color;\n" +
                "        public FakeSplashScreen(Phase phase, float alpha) {\n" +
                "            this.phase = phase;\n" +
                "            this.color = new FakeColor(alpha);\n" +
                "        }\n" +
                "    }\n" +
                "    public static class FakeMainMenuScreen {\n" +
                "        public enum CurScreen { NONE, MAIN_MENU }\n" +
                "        public CurScreen screen;\n" +
                "        public FakeMainMenuScreen(CurScreen screen) { this.screen = screen; }\n" +
                "    }\n" +
                "    public static GameMode mode = GameMode.CHAR_SELECT;\n" +
                "    public static FakeMainMenuScreen mainMenuScreen = null;\n" +
                "    public static FakeSplashScreen splashScreen = null;\n" +
                "    static {\n" +
                "        System.setProperty(\"" + PROP_CLINIT_RAN + "\", \"true\");\n" +
                "    }\n" +
                "    public static void enterSplash(float alpha) {\n" +
                "        mode = GameMode.SPLASH;\n" +
                "        splashScreen = new FakeSplashScreen(FakeSplashScreen.Phase.WAIT, alpha);\n" +
                "        mainMenuScreen = null;\n" +
                "    }\n" +
                "    public static void enterMainMenu() {\n" +
                "        mode = GameMode.CHAR_SELECT;\n" +
                "        splashScreen = null;\n" +
                "        mainMenuScreen = new FakeMainMenuScreen(FakeMainMenuScreen.CurScreen.MAIN_MENU);\n" +
                "    }\n" +
                "}\n";
        Files.write(gameSource.toPath(), gameCode.getBytes(StandardCharsets.UTF_8));

        String[] compileArgs;
        if (includePrepackagedLauncher) {
            File launcherSource = new File(sourceDir, "com/evacipated/cardcrawl/modthespire/PackageJar.java");
            launcherSource.getParentFile().mkdirs();
            String launcherCode =
                    "package com.evacipated.cardcrawl.modthespire;\n" +
                    "import com.megacrit.cardcrawl.core.CardCrawlGame;\n" +
                    "public class PackageJar {\n" +
                    "    public static class PrepackagedLauncher {\n" +
                    "        public static void main(String[] args) {\n" +
                    "            CardCrawlGame.enterMainMenu();\n" +
                    "        }\n" +
                    "    }\n" +
                    "}\n";
            Files.write(launcherSource.toPath(), launcherCode.getBytes(StandardCharsets.UTF_8));
            compileArgs = new String[]{
                    "-source", "8", "-target", "8",
                    "-d", classesDir.getAbsolutePath(),
                    gameSource.getAbsolutePath(),
                    launcherSource.getAbsolutePath()
            };
        } else {
            compileArgs = new String[]{
                    "-source", "8", "-target", "8",
                    "-d", classesDir.getAbsolutePath(),
                    gameSource.getAbsolutePath()
            };
        }

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assertNotNull("JDK compiler required for test", compiler);
        assertEquals(0, compiler.run(null, null, null, compileArgs));

        File jarFile = new File(root, "desktop-1.0-modded.jar");
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(jarFile))) {
            out.setLevel(Deflater.NO_COMPRESSION);
            addClassesToJar(classesDir, classesDir, out);
            out.putNextEntry(new JarEntry("padding.bin"));
            out.write(new byte[1024 * 1024 + 64]);
            out.closeEntry();
        }
        assertTrue(jarFile.length() >= 1024L * 1024L);
        return jarFile;
    }

    private static void addClassesToJar(File baseDir, File current, JarOutputStream out) throws Exception {
        File[] children = current.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                addClassesToJar(baseDir, child, out);
            } else {
                String rel = baseDir.toPath().relativize(child.toPath()).toString().replace(File.separatorChar, '/');
                out.putNextEntry(new JarEntry(rel));
                out.write(Files.readAllBytes(child.toPath()));
                out.closeEntry();
            }
        }
    }

    private static void writeMinimalPackageJar(File packageDir) throws Exception {
        packageDir.mkdirs();
        File modJar = new File(packageDir, "ExampleMod-modded.jar");
        try (JarOutputStream out = new JarOutputStream(new FileOutputStream(modJar))) {
            out.putNextEntry(new JarEntry("marker.txt"));
            out.write("ok".getBytes(StandardCharsets.UTF_8));
            out.closeEntry();
        }
    }

    private static void deleteRecursively(File file) throws Exception {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        Files.deleteIfExists(file.toPath());
    }
}
