package io.stamethyst.bridge;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

public final class MtsWorkshopCatalog {
    private MtsWorkshopCatalog() {}

    // Install after the desktop mod discovery step, before any game or mod initialization.
    public static void install(Class<?> loader) {
        String path = System.getProperty("amethyst.mts.workshop_catalog", "");
        if (path.isEmpty()) return;
        try {
            Field list = loader.getDeclaredField("WORKSHOP_INFOS");
            list.setAccessible(true);
            List<Object> infos = new ArrayList<>();
            Class<?> item = Class.forName("com.evacipated.cardcrawl.modthespire.steam.SteamSearch$WorkshopInfo",
                    false, loader.getClassLoader());
            Constructor<?> constructor = item.getConstructor(String.class, String.class, String.class,
                    String.class, String.class);
            for (String line : Files.readAllLines(new File(path).toPath(), StandardCharsets.UTF_8)) {
                try {
                    String[] row = line.split("\t", -1);
                    if (row.length != 5) continue;
                    for (int i = 0; i < row.length; i++) {
                        row[i] = new String(Base64.getDecoder().decode(row[i]), StandardCharsets.UTF_8);
                    }
                    if (new File(row[2]).isDirectory()) {
                        infos.add(constructor.newInstance(row[1], row[0], row[2], row[3], row[4]));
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
}
