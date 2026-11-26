package io.stamethyst.bridge;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.Assert.assertEquals;

public class SteamSearchLibraryDiscoveryTest {
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @Test
    public void discoversGameDirFromDotSteamLibraryFoldersVdf() throws Exception {
        File stsRoot = temporaryFolder.newFolder("sts");
        File steamApps = new File(stsRoot, "steamapps");
        File gameDir = new File(steamApps, "common/SlayTheSpire");
        File desktopJar = new File(gameDir, "desktop-1.0.jar");
        File appManifest = new File(steamApps, "appmanifest_646570.acf");
        File stsHome = new File(stsRoot, "home");
        File libraryVdf = new File(stsHome, ".steam/steam/steamapps/libraryfolders.vdf");

        gameDir.mkdirs();
        libraryVdf.getParentFile().mkdirs();
        Files.write(desktopJar.toPath(), "jar".getBytes(StandardCharsets.UTF_8));
        Files.write(appManifest.toPath(), "\"AppState\"\n{\n\t\"appid\"\t\t\"646570\"\n}\n".getBytes(StandardCharsets.UTF_8));
        Files.write(libraryVdf.toPath(), buildLibraryFoldersVdf(stsRoot.getAbsolutePath()).getBytes(StandardCharsets.UTF_8));

        String resolved = invokeFindDesktopJarWithHome(stsHome.getAbsolutePath());
        assertEquals(desktopJar.getAbsolutePath(), resolved);
    }

    @Test
    public void discoversGameDirFromCapitalizedLocalShareSteamLibraryFoldersVdf() throws Exception {
        File stsRoot = temporaryFolder.newFolder("sts-local-share");
        File steamApps = new File(stsRoot, "steamapps");
        File gameDir = new File(steamApps, "common/SlayTheSpire");
        File desktopJar = new File(gameDir, "desktop-1.0.jar");
        File appManifest = new File(steamApps, "appmanifest_646570.acf");
        File stsHome = new File(stsRoot, "home");
        File libraryVdf = new File(stsHome, ".local/share/Steam/steamapps/libraryfolders.vdf");

        gameDir.mkdirs();
        libraryVdf.getParentFile().mkdirs();
        Files.write(desktopJar.toPath(), "jar".getBytes(StandardCharsets.UTF_8));
        Files.write(appManifest.toPath(), "\"AppState\"\n{\n\t\"appid\"\t\t\"646570\"\n}\n".getBytes(StandardCharsets.UTF_8));
        Files.write(libraryVdf.toPath(), buildLibraryFoldersVdf(stsRoot.getAbsolutePath()).getBytes(StandardCharsets.UTF_8));

        String resolved = invokeFindDesktopJarWithHome(stsHome.getAbsolutePath());
        assertEquals(desktopJar.getAbsolutePath(), resolved);
    }

    private String invokeFindDesktopJarWithHome(String homePath) throws Exception {
        String previousHome = System.getProperty("user.home");
        String previousOs = System.getProperty("os.name");
        URL mainClassesUrl = BootBridgeLauncher.class.getProtectionDomain().getCodeSource().getLocation();
        System.setProperty("user.home", homePath);
        System.setProperty("os.name", "Linux");
        try (URLClassLoader loader = new URLClassLoader(new URL[]{mainClassesUrl}, null)) {
            Class<?> steamSearch = loader.loadClass("com.evacipated.cardcrawl.modthespire.steam.SteamSearch");
            Method findDesktopJar = steamSearch.getMethod("findDesktopJar");
            return (String) findDesktopJar.invoke(null);
        } finally {
            restoreProperty("user.home", previousHome);
            restoreProperty("os.name", previousOs);
        }
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static String buildLibraryFoldersVdf(String libraryRoot) {
        return "\"libraryfolders\"\n"
                + "{\n"
                + "\t\"0\"\n"
                + "\t{\n"
                + "\t\t\"path\"\t\t\"" + libraryRoot + "\"\n"
                + "\t\t\"apps\"\n"
                + "\t\t{\n"
                + "\t\t\t\"646570\"\t\t\"4096\"\n"
                + "\t\t}\n"
                + "\t}\n"
                + "}\n";
    }
}
