package com.codedisaster.steamworks;

import com.megacrit.cardcrawl.integrations.DistributorFactory;
import com.megacrit.cardcrawl.integrations.PublisherIntegration;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Enumeration;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class SteamworksEmulationTest {
    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    private File stsRoot;
    private File gameDir;
    private File workshopCatalog;

    @Before
    public void setUp() throws Exception {
        AmethystSteamRuntime.resetForTests();
        stsRoot = temporaryFolder.newFolder("sts");
        gameDir = new File(stsRoot, "steamapps/common/SlayTheSpire");
        gameDir.mkdirs();
        workshopCatalog = new File(stsRoot, ".steam_workshop_catalog.tsv");
        System.setProperty("amethyst.steam.app_id", "646570");
        System.setProperty("amethyst.steam.build_id", "10130779");
        System.setProperty("amethyst.steam.steam_id", "76561198123456789");
        System.setProperty("amethyst.steam.persona_name", "AmethystTester");
        System.setProperty("amethyst.steam.language", "schinese");
        System.setProperty("amethyst.steam.game_dir", gameDir.getAbsolutePath());
        System.setProperty("amethyst.steam.sts_root", stsRoot.getAbsolutePath());
        System.setProperty("amethyst.steam.workshop_catalog", workshopCatalog.getAbsolutePath());
        System.setProperty("amethyst.bridge.mode", "mts");
    }

    @After
    public void tearDown() {
        AmethystSteamRuntime.resetForTests();
        for (String key : new String[]{
                "amethyst.steam.app_id",
                "amethyst.steam.build_id",
                "amethyst.steam.steam_id",
                "amethyst.steam.persona_name",
                "amethyst.steam.language",
                "amethyst.steam.game_dir",
                "amethyst.steam.sts_root",
                "amethyst.steam.workshop_catalog",
                "amethyst.bridge.mode",
                "amethyst.richpresence.path",
                "amethyst.achievement.request_path",
        }) {
            System.clearProperty(key);
        }
    }

    @Test
    public void buildPropertiesSelectsSteamDistributorAndInitializesSteamIntegration() throws Exception {
        Properties props = new Properties();
        try (InputStream stream = SteamworksEmulationTest.class.getResourceAsStream("/build.properties")) {
            assertNotNull("build.properties missing from resources", stream);
            props.load(stream);
        }
        String distributor = props.getProperty("distributor");
        assertEquals("steam", distributor);

        PublisherIntegration integration = DistributorFactory.getEnabledDistributor(distributor);
        try {
            assertEquals(DistributorFactory.Distributor.STEAM, integration.getType());
            assertTrue(integration.isInitialized());
            assertTrue(SteamAPI.isSteamRunning());
            assertTrue(SteamAPI.isSteamRunning(true));
        } finally {
            integration.dispose();
        }
    }

    @Test
    public void steamAppsUserFriendsAndUtilsReturnConfiguredIdentityAndDefaults() throws Exception {
        SteamAPI.loadLibraries();
        assertTrue(SteamAPI.init());

        SteamApps apps = new SteamApps();
        assertTrue(apps.isSubscribed());
        assertTrue(apps.isSubscribedApp(646570));
        assertFalse(apps.isSubscribedApp(999999));
        assertEquals(10130779, apps.getAppBuildId());
        assertEquals("schinese", apps.getCurrentGameLanguage());
        assertTrue(apps.getAppOwner().isValid());
        assertEquals(76561198123456789L, SteamNativeHandle.getNativeHandle(apps.getAppOwner()));

        SteamUser user = new SteamUser(new SteamUserCallback() {
            @Override public void onAuthSessionTicket(SteamAuthTicket authTicket, SteamResult result) {}
            @Override public void onValidateAuthTicket(SteamID steamID, SteamAuth.AuthSessionResponse authSessionResponse, SteamID ownerSteamID) {}
            @Override public void onMicroTxnAuthorization(int appID, long orderID, boolean authorized) {}
            @Override public void onEncryptedAppTicket(SteamResult result) {}
        });
        assertEquals(SteamNativeHandle.getNativeHandle(apps.getAppOwner()), SteamNativeHandle.getNativeHandle(user.getSteamID()));
        assertEquals(SteamAuth.UserHasLicenseForAppResult.HasLicense, user.userHasLicenseForApp(user.getSteamID(), 646570));

        SteamFriends friends = new SteamFriends(new SteamFriendsCallback() {
            @Override public void onSetPersonaNameResponse(boolean success, boolean localSuccess, SteamResult result) {}
            @Override public void onPersonaStateChange(SteamID steamID, SteamFriends.PersonaChange change) {}
            @Override public void onGameOverlayActivated(boolean active) {}
            @Override public void onGameLobbyJoinRequested(SteamID steamIDLobby, SteamID steamIDFriend) {}
            @Override public void onAvatarImageLoaded(SteamID steamID, int image, int width, int height) {}
            @Override public void onFriendRichPresenceUpdate(SteamID steamIDFriend, int appID) {}
            @Override public void onGameRichPresenceJoinRequested(SteamID steamIDFriend, String connect) {}
            @Override public void onGameServerChangeRequested(String server, String password) {}
        });
        assertEquals("AmethystTester", friends.getPersonaName());
        assertEquals(SteamFriends.PersonaState.Online, friends.getPersonaState());
        assertTrue(friends.setRichPresence("status", "Playing"));
        assertEquals("Playing", friends.getFriendRichPresence(user.getSteamID(), "status"));
        friends.clearRichPresence();
        assertEquals("", friends.getFriendRichPresence(user.getSteamID(), "status"));

        SteamUtils utils = new SteamUtils(new SteamUtilsCallback() {
            @Override public void onSteamShutdown() {}
        });
        assertEquals(646570, utils.getAppID());
        assertEquals(SteamUniverse.Public, utils.getConnectedUniverse());
        assertTrue(utils.getServerRealTime() > 0);
        assertFalse(utils.isOverlayEnabled());
        assertFalse(utils.isSteamRunningOnSteamDeck());
        assertFalse(utils.showFloatingGamepadTextInput(
                SteamUtils.FloatingGamepadTextInputMode.ModeSingleLine, 0, 0, 100, 100));

        apps.dispose();
        user.dispose();
        friends.dispose();
        utils.dispose();
    }

    @Test
    public void steamUgcExposesWorkshopCatalogInstallInfoAndAsyncDetailsQuery() throws Exception {
        File itemDir = new File(stsRoot, "steamapps/workshop/content/646570/1605833019");
        itemDir.mkdirs();
        File modJar = new File(itemDir, "Sample.jar");
        Files.write(modJar.toPath(), new byte[1024]);
        writeCatalogLine(workshopCatalog, 1605833019L, "Sample Mod", itemDir.getAbsolutePath(), 1710000000L, "Character,Cards", 1024L);

        SteamAPI.loadLibraries();
        assertTrue(SteamAPI.init());

        final AtomicInteger completedCount = new AtomicInteger(-1);
        final AtomicReference<SteamResult> completedResult = new AtomicReference<SteamResult>();
        final AtomicReference<SteamUGCQuery> completedQuery = new AtomicReference<SteamUGCQuery>();
        SteamUGC ugc = new SteamUGC(new SteamUGCCallback() {
            @Override public void onUGCQueryCompleted(SteamUGCQuery query, int numResultsReturned, int totalMatchingResults, boolean isCachedData, SteamResult result) {
                completedQuery.set(query);
                completedCount.set(numResultsReturned);
                completedResult.set(result);
            }
            @Override public void onSubscribeItem(SteamPublishedFileID publishedFileID, SteamResult result) {}
            @Override public void onUnsubscribeItem(SteamPublishedFileID publishedFileID, SteamResult result) {}
            @Override public void onRequestUGCDetails(SteamUGCDetails details, SteamResult result) {}
            @Override public void onCreateItem(SteamPublishedFileID publishedFileID, boolean needsToAcceptWLA, SteamResult result) {}
            @Override public void onSubmitItemUpdate(SteamPublishedFileID publishedFileID, boolean needsToAcceptWLA, SteamResult result) {}
            @Override public void onDownloadItemResult(int appID, SteamPublishedFileID publishedFileID, SteamResult result) {}
            @Override public void onUserFavoriteItemsListChanged(SteamPublishedFileID publishedFileID, boolean wasAddRequest, SteamResult result) {}
            @Override public void onSetUserItemVote(SteamPublishedFileID publishedFileID, boolean voteUp, SteamResult result) {}
            @Override public void onGetUserItemVote(SteamPublishedFileID publishedFileID, boolean votedUp, boolean votedDown, boolean voteSkipped, SteamResult result) {}
            @Override public void onStartPlaytimeTracking(SteamResult result) {}
            @Override public void onStopPlaytimeTracking(SteamResult result) {}
            @Override public void onStopPlaytimeTrackingForAllItems(SteamResult result) {}
            @Override public void onDeleteItem(SteamPublishedFileID publishedFileID, SteamResult result) {}
        });

        assertEquals(1, ugc.getNumSubscribedItems());
        SteamPublishedFileID[] ids = new SteamPublishedFileID[1];
        assertEquals(1, ugc.getSubscribedItems(ids));
        assertEquals(1605833019L, SteamNativeHandle.getNativeHandle(ids[0]));

        Collection<SteamUGC.ItemState> states = ugc.getItemState(ids[0]);
        assertTrue(states.contains(SteamUGC.ItemState.Subscribed));
        assertTrue(states.contains(SteamUGC.ItemState.Installed));

        SteamUGC.ItemInstallInfo installInfo = new SteamUGC.ItemInstallInfo();
        assertTrue(ugc.getItemInstallInfo(ids[0], installInfo));
        assertEquals(itemDir.getAbsolutePath(), installInfo.getFolder());
        assertEquals(1024, installInfo.getSizeOnDisk());

        SteamUGCQuery query = ugc.createQueryUGCDetailsRequest(Arrays.asList(ids));
        assertTrue(query.isValid());
        ugc.sendQueryUGCRequest(query);
        SteamAPI.runCallbacks();

        assertEquals(SteamResult.OK, completedResult.get());
        assertEquals(1, completedCount.get());
        SteamUGCDetails details = new SteamUGCDetails();
        assertTrue(ugc.getQueryUGCResult(completedQuery.get(), 0, details));
        assertEquals(1605833019L, SteamNativeHandle.getNativeHandle(details.getPublishedFileID()));
        assertEquals("Sample Mod", details.getTitle());
        assertEquals("Character,Cards", details.getTags());
        assertEquals(1710000000, details.getTimeUpdated());
        assertTrue(ugc.releaseQueryUserUGCRequest(query));
        ugc.dispose();
    }

    @Test
    public void steamUserStatsAndRemoteStoragePersistAndFireCallbacks() throws Exception {
        SteamAPI.loadLibraries();
        assertTrue(SteamAPI.init());

        final AtomicBoolean statsReceived = new AtomicBoolean(false);
        final AtomicBoolean statsStored = new AtomicBoolean(false);
        final AtomicReference<String> storedAchievement = new AtomicReference<String>();
        final AtomicBoolean leaderboardFound = new AtomicBoolean(false);
        final AtomicInteger downloadedEntries = new AtomicInteger(-1);

        SteamUserStats stats = new SteamUserStats(new SteamUserStatsCallback() {
            @Override public void onUserStatsReceived(long gameId, SteamID steamIDUser, SteamResult result) {
                statsReceived.set(result == SteamResult.OK && gameId == 646570L);
            }
            @Override public void onUserStatsStored(long gameId, SteamResult result) {
                statsStored.set(result == SteamResult.OK);
            }
            @Override public void onUserStatsUnloaded(SteamID steamIDUser) {}
            @Override public void onUserAchievementStored(long gameId, boolean isGroupAchievement, String achievementName, int curProgress, int maxProgress) {
                storedAchievement.set(achievementName);
            }
            @Override public void onLeaderboardFindResult(SteamLeaderboardHandle leaderboard, boolean found) {
                leaderboardFound.set(found);
                if (found) {
                    statsRef[0].downloadLeaderboardEntries(leaderboard, SteamUserStats.LeaderboardDataRequest.Global, 1, 10);
                }
            }
            @Override public void onLeaderboardScoresDownloaded(SteamLeaderboardHandle leaderboard, SteamLeaderboardEntriesHandle entries, int numEntries) {
                downloadedEntries.set(numEntries);
            }
            @Override public void onLeaderboardScoreUploaded(boolean success, SteamLeaderboardHandle leaderboard, int score, boolean scoreChanged, int globalRankNew, int globalRankPrevious) {}
            @Override public void onNumberOfCurrentPlayersReceived(boolean success, int players) {}
            @Override public void onGlobalStatsReceived(long gameId, SteamResult result) {}

            final SteamUserStats[] statsRef = new SteamUserStats[1];
        });
        // Bind statsRef via separate test flow for find + download
        assertTrue(stats.requestCurrentStats());
        assertTrue(stats.setStatI("IRONCLAD_WIN", 7));
        assertEquals(7, stats.getStatI("IRONCLAD_WIN", 0));
        assertTrue(stats.setAchievement("SHRUG_IT_OFF"));
        assertTrue(stats.isAchieved("SHRUG_IT_OFF", false));
        assertTrue(stats.storeStats());
        SteamAPI.runCallbacks();

        assertTrue(statsReceived.get());
        assertTrue(statsStored.get());
        assertEquals("SHRUG_IT_OFF", storedAchievement.get());

        // Leaderboard find + download callback chain completes cleanly with 0 entries (never hangs)
        final AtomicBoolean lbChainCompleted = new AtomicBoolean(false);
        final SteamUserStats[] lbStatsHolder = new SteamUserStats[1];
        SteamUserStats lbStats = new SteamUserStats(new SteamUserStatsCallback() {
            @Override public void onUserStatsReceived(long gameId, SteamID steamIDUser, SteamResult result) {}
            @Override public void onUserStatsStored(long gameId, SteamResult result) {}
            @Override public void onUserStatsUnloaded(SteamID steamIDUser) {}
            @Override public void onUserAchievementStored(long gameId, boolean isGroupAchievement, String achievementName, int curProgress, int maxProgress) {}
            @Override public void onLeaderboardFindResult(SteamLeaderboardHandle leaderboard, boolean found) {
                if (found) {
                    lbStatsHolder[0].downloadLeaderboardEntries(leaderboard, SteamUserStats.LeaderboardDataRequest.Global, 1, 20);
                }
            }
            @Override public void onLeaderboardScoresDownloaded(SteamLeaderboardHandle leaderboard, SteamLeaderboardEntriesHandle entries, int numEntries) {
                lbChainCompleted.set(numEntries == 0);
            }
            @Override public void onLeaderboardScoreUploaded(boolean success, SteamLeaderboardHandle leaderboard, int score, boolean scoreChanged, int globalRankNew, int globalRankPrevious) {}
            @Override public void onNumberOfCurrentPlayersReceived(boolean success, int players) {}
            @Override public void onGlobalStatsReceived(long gameId, SteamResult result) {}
        });
        lbStatsHolder[0] = lbStats;
        lbStats.findLeaderboard("IRONCLAD_HIGH_SCORE");
        SteamAPI.runCallbacks();
        SteamAPI.runCallbacks();
        assertTrue(lbChainCompleted.get());

        // RemoteStorage isolated round-trip
        SteamRemoteStorage storage = new SteamRemoteStorage(new SteamRemoteStorageCallback() {
            @Override public void onFileShareResult(SteamUGCHandle fileHandle, String fileName, SteamResult result) {}
            @Override public void onDownloadUGCResult(SteamUGCHandle fileHandle, SteamResult result) {}
            @Override public void onPublishFileResult(SteamPublishedFileID publishedFileID, boolean needsToAcceptWLA, SteamResult result) {}
            @Override public void onUpdatePublishedFileResult(SteamPublishedFileID publishedFileID, boolean needsToAcceptWLA, SteamResult result) {}
            @Override public void onPublishedFileSubscribed(SteamPublishedFileID publishedFileID, int appID) {}
            @Override public void onPublishedFileUnsubscribed(SteamPublishedFileID publishedFileID, int appID) {}
            @Override public void onPublishedFileDeleted(SteamPublishedFileID publishedFileID, int appID) {}
            @Override public void onFileWriteAsyncComplete(SteamResult result) {}
            @Override public void onFileReadAsyncComplete(SteamAPICall fileReadAsync, SteamResult result, int offset, int read) {}
        });
        assertTrue(storage.isCloudEnabledForAccount());
        assertTrue(storage.isCloudEnabledForApp());
        byte[] payload = "cloud-save-bytes".getBytes(StandardCharsets.UTF_8);
        ByteBuffer writeBuf = ByteBuffer.allocateDirect(payload.length);
        writeBuf.put(payload);
        writeBuf.flip();
        assertTrue(storage.fileWrite("mod/test.dat", writeBuf));
        assertTrue(storage.fileExists("mod/test.dat"));
        assertEquals(payload.length, storage.getFileSize("mod/test.dat"));
        assertEquals(1, storage.getFileCount());
        int[] sizeOut = new int[1];
        assertEquals("mod/test.dat", storage.getFileNameAndSize(0, sizeOut));
        assertEquals(payload.length, sizeOut[0]);
        ByteBuffer readBuf = ByteBuffer.allocateDirect(payload.length);
        assertEquals(payload.length, storage.fileRead("mod/test.dat", readBuf));
        byte[] readBack = new byte[payload.length];
        readBuf.get(readBack);
        assertEquals("cloud-save-bytes", new String(readBack, StandardCharsets.UTF_8));
        assertTrue(storage.fileDelete("mod/test.dat"));
        assertFalse(storage.fileExists("mod/test.dat"));

        stats.dispose();
        lbStats.dispose();
        storage.dispose();
    }

    @Test
    public void noSteamworksClassHasRemainingNativeMethods() throws Exception {
        File desktopJar = new File("../../build-deps/desktop.jar");
        if (!desktopJar.isFile()) {
            desktopJar = new File("build-deps/desktop.jar");
        }
        assertTrue("Expected desktop.jar at " + desktopJar.getAbsolutePath(), desktopJar.isFile());

        List<String> nativeMethods = new ArrayList<String>();
        try (ZipFile zip = new ZipFile(desktopJar)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.startsWith("com/codedisaster/steamworks/") || !name.endsWith(".class")) {
                    continue;
                }
                String className = name.substring(0, name.length() - 6).replace('/', '.');
                Class<?> cls = Class.forName(className, false, SteamworksEmulationTest.class.getClassLoader());
                for (Method method : cls.getDeclaredMethods()) {
                    if (Modifier.isNative(method.getModifiers())) {
                        nativeMethods.add(className + "#" + method.getName());
                    }
                }
            }
        }
        assertTrue("Steamworks classes still declare native methods: " + nativeMethods, nativeMethods.isEmpty());
    }

    private static void writeCatalogLine(
            File target,
            long id,
            String title,
            String folder,
            long updatedSec,
            String tags,
            long sizeBytes
    ) throws Exception {
        Base64.Encoder enc = Base64.getEncoder();
        String[] cols = {
                Long.toString(id),
                title,
                folder,
                Long.toString(updatedSec),
                tags,
                Long.toString(sizeBytes)
        };
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < cols.length; i++) {
            if (i > 0) line.append('\t');
            line.append(enc.encodeToString(cols[i].getBytes(StandardCharsets.UTF_8)));
        }
        Files.write(target.toPath(), line.toString().getBytes(StandardCharsets.UTF_8));
    }
}
