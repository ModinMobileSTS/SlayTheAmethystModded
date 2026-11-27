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
            assertEquals("e096a701", info.id);
            assertEquals("芙莉莲 | 测试", info.title);
            assertEquals(assets.getAbsolutePath(), info.path);
            assertEquals("123", info.updated);
            assertEquals("texture pack", info.tags);
        } finally {
            System.clearProperty("amethyst.mts.workshop_catalog");
            WORKSHOP_INFOS = null;
        }
    }

    @Test public void fallsBackToSixColumnSteamCatalogFiltersToolTagsAndDeduplicatesIds() throws Exception {
        File catalog = temporaryFolder.newFile();
        File modDir = temporaryFolder.newFolder("mod-one");
        File dupDir = temporaryFolder.newFolder("mod-one-dup");
        File toolDir = temporaryFolder.newFolder("tool-item");
        File toolsDir = temporaryFolder.newFolder("tools-item");
        File missingDir = new File(temporaryFolder.getRoot(), "does-not-exist");

        String content = String.join("\n",
                encodeRow("1001", "Character Mod", modDir.getAbsolutePath(), "1700000000", "Character, Expansion", "4096"),
                encodeRow("1001", "Duplicate Entry", dupDir.getAbsolutePath(), "1700000001", "Character", "4096"),
                encodeRow("1002", "Tool Helper", toolDir.getAbsolutePath(), "1700000002", "Utility, Tool", "512"),
                encodeRow("1003", "Tools Bundle", toolsDir.getAbsolutePath(), "1700000003", "TOOLS", "512"),
                encodeRow("1004", "Missing Dir", missingDir.getAbsolutePath(), "1700000004", "Cards", "512")
        );
        Files.write(catalog.toPath(), content.getBytes(StandardCharsets.UTF_8));
        System.clearProperty("amethyst.mts.workshop_catalog");
        System.setProperty("amethyst.steam.workshop_catalog", catalog.getAbsolutePath());
        try {
            MtsWorkshopCatalog.install(MtsWorkshopCatalogTest.class);
            assertEquals(1, WORKSHOP_INFOS.size());
            WorkshopInfo info = WORKSHOP_INFOS.get(0);
            assertEquals("3e9", info.id);
            assertEquals("Character Mod", info.title);
            assertEquals(modDir.getAbsolutePath(), info.path);
            assertEquals("1700000000", info.updated);
            assertEquals("Character, Expansion", info.tags);
        } finally {
            System.clearProperty("amethyst.mts.workshop_catalog");
            System.clearProperty("amethyst.steam.workshop_catalog");
            WORKSHOP_INFOS = null;
        }
    }

    @Test public void formatWorkshopInfoIdMatchesDesktopSteamHexFormat() {
        assertEquals("a9b22425", MtsWorkshopCatalog.formatWorkshopInfoId("2847024165"));
        assertEquals("e096a701", MtsWorkshopCatalog.formatWorkshopInfoId("3767969537"));
        assertEquals("already_hex", MtsWorkshopCatalog.formatWorkshopInfoId("already_hex"));
        assertEquals("", MtsWorkshopCatalog.formatWorkshopInfoId("   "));
    }

    private static String encodeRow(String... fields) {
        String[] encoded = new String[fields.length];
        for (int i = 0; i < fields.length; i++) {
            encoded[i] = Base64.getEncoder().encodeToString(fields[i].getBytes(StandardCharsets.UTF_8));
        }
        return String.join("\t", encoded);
    }
}
