package io.stamethyst.bridge;

import com.evacipated.cardcrawl.modthespire.steam.SteamSearch.WorkshopInfo;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Base64;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class MtsWorkshopCatalogTest {
    @Rule public TemporaryFolder temporaryFolder = new TemporaryFolder();
    private static List<WorkshopInfo> WORKSHOP_INFOS;

    @Test public void exposesOriginalWorkshopIdentityAndDirectoryToRuntime() throws Exception {
        File catalog = temporaryFolder.newFile();
        File assets = temporaryFolder.newFolder("美术 data");
        String[] fields = {"3767969537", "芙莉莲 | 测试", assets.getAbsolutePath(), "123", "texture pack"};
        for (int i = 0; i < fields.length; i++) {
            fields[i] = Base64.getEncoder().encodeToString(fields[i].getBytes(StandardCharsets.UTF_8));
        }
        Files.write(catalog.toPath(), ("invalid\n" + String.join("\t", fields)).getBytes(StandardCharsets.UTF_8));
        System.setProperty("amethyst.mts.workshop_catalog", catalog.getAbsolutePath());
        try {
            MtsWorkshopCatalog.install(MtsWorkshopCatalogTest.class);
            assertEquals(1, WORKSHOP_INFOS.size());
            WorkshopInfo info = WORKSHOP_INFOS.get(0);
            assertEquals("3767969537", info.id);
            assertEquals("芙莉莲 | 测试", info.title);
            assertEquals(assets.getAbsolutePath(), info.path);
            assertEquals("123", info.updated);
            assertEquals("texture pack", info.tags);
        } finally {
            System.clearProperty("amethyst.mts.workshop_catalog");
            WORKSHOP_INFOS = null;
        }
    }
}
