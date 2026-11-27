package io.stamethyst.bridge;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class MtsWorkshopCatalog {
    private static final String PROP_MTS_WORKSHOP_CATALOG = "amethyst.mts.workshop_catalog";
    private static final String PROP_STEAM_WORKSHOP_CATALOG = "amethyst.steam.workshop_catalog";

    private MtsWorkshopCatalog() {}

    // Install after the desktop mod discovery step, before any game or mod initialization.
    public static void install(Class<?> loader) {
        File catalogFile = resolveCatalogFile();
        if (catalogFile == null) return;
        try {
            Field list = loader.getDeclaredField("WORKSHOP_INFOS");
            list.setAccessible(true);
            List<Object> infos = new ArrayList<>();
            Set<String> seenIds = new HashSet<>();
            Class<?> item = Class.forName("com.evacipated.cardcrawl.modthespire.steam.SteamSearch$WorkshopInfo",
                    false, loader.getClassLoader());
            Constructor<?> constructor = item.getConstructor(String.class, String.class, String.class,
                    String.class, String.class);
            for (String line : Files.readAllLines(catalogFile.toPath(), StandardCharsets.UTF_8)) {
                if (line == null || line.trim().isEmpty()) continue;
                try {
                    String[] row = line.split("\t", -1);
                    if (row.length != 5 && row.length != 6) continue;
                    String id = formatWorkshopInfoId(decodeBase64(row[0]));
                    String title = decodeBase64(row[1]);
                    String folder = decodeBase64(row[2]);
                    String updated = decodeBase64(row[3]);
                    String tags = decodeBase64(row[4]);
                    if (id.isEmpty() || !seenIds.add(id)) continue;
                    if (hasExcludedToolTag(tags)) continue;
                    if (new File(folder).isDirectory()) {
                        infos.add(constructor.newInstance(title, id, folder, updated, tags));
                    }
                } catch (IllegalArgumentException ignored) {
                    // A malformed entry cannot prevent unrelated mods from loading.
                }
            }
            list.set(null, infos);
            System.out.println("[Amethyst] Published Workshop infos: " + infos.size());
        } catch (ReflectiveOperationException | IOException | RuntimeException error) {
            System.err.println("[Amethyst] Cannot read Workshop catalog: " + error);
        }
    }

    private static File resolveCatalogFile() {
        String mtsPath = System.getProperty(PROP_MTS_WORKSHOP_CATALOG, "").trim();
        if (!mtsPath.isEmpty()) {
            File mtsFile = new File(mtsPath);
            if (mtsFile.isFile()) {
                return mtsFile;
            }
        }
        String steamPath = System.getProperty(PROP_STEAM_WORKSHOP_CATALOG, "").trim();
        if (!steamPath.isEmpty()) {
            File steamFile = new File(steamPath);
            if (steamFile.isFile()) {
                return steamFile;
            }
        }
        return null;
    }

    private static String decodeBase64(String encoded) {
        return new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8);
    }

    // Desktop ModTheSpire prints SteamPublishedFileID.toString(), which formats the 64-bit
    // handle as lowercase hex (Long.toHexString). Mods such as Texture Replacer match
    // WorkshopInfo.getID() against hex workshop IDs.
    static String formatWorkshopInfoId(String rawId) {
        if (rawId == null) {
            return "";
        }
        String trimmed = rawId.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        try {
            return Long.toHexString(Long.parseUnsignedLong(trimmed));
        } catch (NumberFormatException ignored) {
            return trimmed;
        }
    }

    // Matches ModTheSpire Loader.main filtering out items tagged "tool" or "tools".
    private static boolean hasExcludedToolTag(String rawTags) {
        if (rawTags == null || rawTags.isEmpty()) {
            return false;
        }
        String[] parts = rawTags.split(",");
        for (String part : parts) {
            String normalized = part.trim().toLowerCase(Locale.ROOT);
            if ("tool".equals(normalized) || "tools".equals(normalized)) {
                return true;
            }
        }
        return false;
    }
}
