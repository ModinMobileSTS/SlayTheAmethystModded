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
import java.nio.ByteOrder;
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
                "amethyst.steam.friends_catalog",
                "amethyst.steam.avatar_dir",
                "amethyst.steam.avatar_request_path",
                "amethyst.steam.userstats_request_path",
                "amethyst.steam.userstats_response_dir",
                "amethyst.steam.leaderboard_upload_enabled",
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
    public void steamUgcTreatsExistingWorkshopCatalogAsAuthoritativeAndHidesOmittedDirectories() throws Exception {
        File enabledDir = new File(stsRoot, "steamapps/workshop/content/646570/1605833019");
        enabledDir.mkdirs();
        Files.write(new File(enabledDir, "Sample.jar").toPath(), new byte[128]);
        File disabledContentDir = new File(stsRoot, "steamapps/workshop/content/646570/2222222222");
        disabledContentDir.mkdirs();
        Files.write(new File(disabledContentDir, "skin.png").toPath(), new byte[64]);

        writeCatalogLine(workshopCatalog, 1605833019L, "Enabled Mod", enabledDir.getAbsolutePath(), 1710000000L, "Character", 128L);

        SteamAPI.loadLibraries();
        assertTrue(SteamAPI.init());

        SteamUGC ugc = new SteamUGC(new SteamUGCCallback() {
            @Override public void onUGCQueryCompleted(SteamUGCQuery query, int numResultsReturned, int totalMatchingResults, boolean isCachedData, SteamResult result) {}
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
        SteamPublishedFileID[] ids = new SteamPublishedFileID[2];
        assertEquals(1, ugc.getSubscribedItems(ids));
        assertEquals(1605833019L, SteamNativeHandle.getNativeHandle(ids[0]));

        // Even an empty authoritative catalog file must hide physical directories.
        Files.write(workshopCatalog.toPath(), new byte[0]);
        workshopCatalog.setLastModified(workshopCatalog.lastModified() + 2000L);
        assertEquals(0, ugc.getNumSubscribedItems());

        // Without a catalog file, fallback directory scanning still discovers physical entries.
        assertTrue(workshopCatalog.delete());
        assertEquals(2, ugc.getNumSubscribedItems());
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

    @Test
    public void steamFriendsReadsLocalCatalogFiltersByFlagsAndEnforcesOwnerIsolation() throws Exception {
        File friendsCatalog = new File(stsRoot, ".steam_friends_catalog.tsv");
        System.setProperty("amethyst.steam.friends_catalog", friendsCatalog.getAbsolutePath());

        long selfId = 76561198123456789L;
        long aliceId = 76561198000000101L;
        long bobId = 76561198000000102L;
        long blockedId = 76561198000000103L;
        String aliceHash = "0123456789abcdef0123456789abcdef01234567";

        // Catalog belonging to another owner must never be exposed.
        writeFriendsCatalog(friendsCatalog, 76561198999999999L, new Object[][]{
                {aliceId, 3, "WrongOwnerFriend", 1, aliceHash},
        });

        SteamAPI.loadLibraries();
        assertTrue(SteamAPI.init());
        SteamFriends friends = new SteamFriends(noopFriendsCallback());
        assertEquals(0, friends.getFriendCount(SteamFriends.FriendFlags.All));

        // Catalog for active owner exposes friends with exact FriendFlags filtering (excluding self).
        writeFriendsCatalog(friendsCatalog, selfId, new Object[][]{
                {aliceId, 3, "Alice", 1, aliceHash},
                {bobId, 3, "Bob", 3, ""},
                {blockedId, 1, "BlockedUser", 0, ""},
                {selfId, 0, "SelfEntry", 1, aliceHash},
        });

        assertEquals(2, friends.getFriendCount(SteamFriends.FriendFlags.Immediate));
        assertEquals(3, friends.getFriendCount(SteamFriends.FriendFlags.All));
        assertEquals(1, friends.getFriendCount(SteamFriends.FriendFlags.Blocked));

        SteamID first = friends.getFriendByIndex(0, SteamFriends.FriendFlags.Immediate);
        SteamID second = friends.getFriendByIndex(1, SteamFriends.FriendFlags.Immediate);
        assertEquals(aliceId, SteamNativeHandle.getNativeHandle(first));
        assertEquals(bobId, SteamNativeHandle.getNativeHandle(second));
        assertEquals(SteamFriends.FriendRelationship.Friend, friends.getFriendRelationship(first));
        assertEquals("Alice", friends.getFriendPersonaName(first));
        assertEquals(SteamFriends.PersonaState.Online, friends.getFriendPersonaState(first));
        assertEquals("Bob", friends.getFriendPersonaName(second));
        assertEquals(SteamFriends.PersonaState.Away, friends.getFriendPersonaState(second));

        SteamID blocked = friends.getFriendByIndex(0, SteamFriends.FriendFlags.Blocked);
        assertEquals(blockedId, SteamNativeHandle.getNativeHandle(blocked));
        assertEquals(SteamFriends.FriendRelationship.Blocked, friends.getFriendRelationship(blocked));

        friends.dispose();
    }

    @Test
    public void steamFriendsAndUtilsSupportSyncHitAndAsyncOnDemandAvatarFlow() throws Exception {
        File friendsCatalog = new File(stsRoot, ".steam_friends_catalog.tsv");
        File avatarDir = new File(stsRoot, "avatars");
        avatarDir.mkdirs();
        File avatarRequestFile = new File(stsRoot, ".steam_avatar_request");
        System.setProperty("amethyst.steam.friends_catalog", friendsCatalog.getAbsolutePath());
        System.setProperty("amethyst.steam.avatar_dir", avatarDir.getAbsolutePath());
        System.setProperty("amethyst.steam.avatar_request_path", avatarRequestFile.getAbsolutePath());

        long selfId = 76561198123456789L;
        long cachedFriendId = 76561198000000201L;
        long asyncFriendId = 76561198000000202L;
        long noAvatarFriendId = 76561198000000203L;
        String cachedHash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
        String asyncHash = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";

        writeFriendsCatalog(friendsCatalog, selfId, new Object[][]{
                {cachedFriendId, 3, "CachedFriend", 1, cachedHash},
                {asyncFriendId, 3, "AsyncFriend", 1, asyncHash},
                {noAvatarFriendId, 3, "NoAvatarFriend", 0, ""},
        });

        byte[] cachedPixels = new byte[]{
                (byte) 0x10, (byte) 0x20, (byte) 0x30, (byte) 0xFF,
                (byte) 0x40, (byte) 0x50, (byte) 0x60, (byte) 0xFF,
                (byte) 0x70, (byte) 0x80, (byte) 0x90, (byte) 0xFF,
                (byte) 0xA0, (byte) 0xB0, (byte) 0xC0, (byte) 0xFF,
        };
        writeAvatarRgbaFile(new File(avatarDir, cachedHash + "_large.rgba"), 2, 2, cachedPixels);

        SteamAPI.loadLibraries();
        assertTrue(SteamAPI.init());

        final AtomicReference<SteamID> loadedSteamId = new AtomicReference<SteamID>();
        final AtomicInteger loadedHandle = new AtomicInteger(0);
        final AtomicInteger loadedWidth = new AtomicInteger(0);
        final AtomicInteger loadedHeight = new AtomicInteger(0);

        SteamFriends friends = new SteamFriends(new SteamFriendsCallback() {
            @Override public void onSetPersonaNameResponse(boolean success, boolean localSuccess, SteamResult result) {}
            @Override public void onPersonaStateChange(SteamID steamID, SteamFriends.PersonaChange change) {}
            @Override public void onGameOverlayActivated(boolean active) {}
            @Override public void onGameLobbyJoinRequested(SteamID steamIDLobby, SteamID steamIDFriend) {}
            @Override public void onAvatarImageLoaded(SteamID steamID, int image, int width, int height) {
                loadedSteamId.set(steamID);
                loadedHandle.set(image);
                loadedWidth.set(width);
                loadedHeight.set(height);
            }
            @Override public void onFriendRichPresenceUpdate(SteamID steamIDFriend, int appID) {}
            @Override public void onGameRichPresenceJoinRequested(SteamID steamIDFriend, String connect) {}
            @Override public void onGameServerChangeRequested(String server, String password) {}
        });
        SteamUtils utils = new SteamUtils(new SteamUtilsCallback() {
            @Override public void onSteamShutdown() {}
        });

        // 1. Friend without avatar hash returns 0 and writes no request.
        assertEquals(0, friends.getLargeFriendAvatar(SteamID.createFromNativeHandle(noAvatarFriendId)));
        assertFalse(avatarRequestFile.exists());

        // 2. Pre-cached avatar returns positive handle immediately and preserves ByteBuffer position like JNI.
        int syncHandle = friends.getLargeFriendAvatar(SteamID.createFromNativeHandle(cachedFriendId));
        assertTrue("Expected positive image handle, got " + syncHandle, syncHandle > 0);
        assertEquals(2, utils.getImageWidth(syncHandle));
        assertEquals(2, utils.getImageHeight(syncHandle));
        int[] dims = new int[2];
        assertTrue(utils.getImageSize(syncHandle, dims));
        assertEquals(2, dims[0]);
        assertEquals(2, dims[1]);
        ByteBuffer syncBuf = ByteBuffer.allocateDirect(dims[0] * dims[1] * 4);
        assertTrue(utils.getImageRGBA(syncHandle, syncBuf));
        assertEquals("ByteBuffer position must remain untouched like JNI", 0, syncBuf.position());
        byte[] readCached = new byte[cachedPixels.length];
        syncBuf.get(readCached);
        assertTrue(Arrays.equals(cachedPixels, readCached));

        // 3. Uncached avatar returns -1, writes request file, and fires onAvatarImageLoaded once materialized.
        SteamID asyncSteamId = SteamID.createFromNativeHandle(asyncFriendId);
        assertEquals(-1, friends.getLargeFriendAvatar(asyncSteamId));
        assertTrue(avatarRequestFile.isFile());
        String requestText = new String(Files.readAllBytes(avatarRequestFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(requestText.contains(asyncFriendId + "\tlarge\t" + asyncHash));

        // Simulate Android side finishing download & RGBA decode.
        byte[] asyncPixels = new byte[]{(byte) 0xDE, (byte) 0xAD, (byte) 0xBE, (byte) 0xEF};
        writeAvatarRgbaFile(new File(avatarDir, asyncHash + "_large.rgba"), 1, 1, asyncPixels);

        SteamAPI.runCallbacks();
        assertNotNull(loadedSteamId.get());
        assertEquals(asyncFriendId, SteamNativeHandle.getNativeHandle(loadedSteamId.get()));
        assertTrue(loadedHandle.get() > 0);
        assertEquals(1, loadedWidth.get());
        assertEquals(1, loadedHeight.get());

        int[] asyncDims = new int[2];
        assertTrue(utils.getImageSize(loadedHandle.get(), asyncDims));
        assertEquals(1, asyncDims[0]);
        assertEquals(1, asyncDims[1]);
        ByteBuffer asyncBuf = ByteBuffer.allocateDirect(4);
        assertTrue(utils.getImageRGBA(loadedHandle.get(), asyncBuf));
        assertEquals(0, asyncBuf.position());
        byte[] readAsync = new byte[4];
        asyncBuf.get(readAsync);
        assertTrue(Arrays.equals(asyncPixels, readAsync));

        // Subsequent getLargeFriendAvatar returns the same cached handle synchronously.
        assertEquals(loadedHandle.get(), friends.getLargeFriendAvatar(asyncSteamId));

        friends.dispose();
        utils.dispose();
    }

    private static SteamFriendsCallback noopFriendsCallback() {
        return new SteamFriendsCallback() {
            @Override public void onSetPersonaNameResponse(boolean success, boolean localSuccess, SteamResult result) {}
            @Override public void onPersonaStateChange(SteamID steamID, SteamFriends.PersonaChange change) {}
            @Override public void onGameOverlayActivated(boolean active) {}
            @Override public void onGameLobbyJoinRequested(SteamID steamIDLobby, SteamID steamIDFriend) {}
            @Override public void onAvatarImageLoaded(SteamID steamID, int image, int width, int height) {}
            @Override public void onFriendRichPresenceUpdate(SteamID steamIDFriend, int appID) {}
            @Override public void onGameRichPresenceJoinRequested(SteamID steamIDFriend, String connect) {}
            @Override public void onGameServerChangeRequested(String server, String password) {}
        };
    }

    private static void writeFriendsCatalog(File target, long ownerSteamId, Object[][] rows) throws Exception {
        Base64.Encoder enc = Base64.getEncoder();
        StringBuilder sb = new StringBuilder();
        sb.append("schema=1\t").append(ownerSteamId).append("\t1720000000000\n");
        for (int i = 0; i < rows.length; i++) {
            Object[] row = rows[i];
            String[] cols = {
                    Long.toString(((Long) row[0]).longValue()),
                    Integer.toString(((Integer) row[1]).intValue()),
                    (String) row[2],
                    Integer.toString(((Integer) row[3]).intValue()),
                    (String) row[4]
            };
            for (int c = 0; c < cols.length; c++) {
                if (c > 0) sb.append('\t');
                sb.append(enc.encodeToString(cols[c].getBytes(StandardCharsets.UTF_8)));
            }
            sb.append('\n');
        }
        Files.write(target.toPath(), sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void writeAvatarRgbaFile(File target, int width, int height, byte[] rgbaBytes) throws Exception {
        ByteBuffer buf = ByteBuffer.allocate(12 + rgbaBytes.length).order(ByteOrder.BIG_ENDIAN);
        buf.putInt(0x41565452); // "AVTR"
        buf.putInt(width);
        buf.putInt(height);
        buf.put(rgbaBytes);
        Files.write(target.toPath(), buf.array());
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

    @Test
    public void steamUserStatsIpcFetchesLeaderboardsResolvesStrangerNamesAndCachesHandle() throws Exception {
        File requestFile = new File(stsRoot, ".steam_userstats_request");
        File responseDir = new File(stsRoot, "userstats-resp");
        responseDir.mkdirs();
        File friendsCatalog = new File(stsRoot, ".steam_friends_catalog.tsv");
        writeFriendsCatalog(friendsCatalog, 76561198123456789L, new Object[][]{
                {76561198000000101L, 3, "KnownFriend", 1, ""}
        });
        System.setProperty("amethyst.steam.friends_catalog", friendsCatalog.getAbsolutePath());
        System.setProperty("amethyst.steam.userstats_request_path", requestFile.getAbsolutePath());
        System.setProperty("amethyst.steam.userstats_response_dir", responseDir.getAbsolutePath());

        SteamAPI.loadLibraries();
        assertTrue(SteamAPI.init());

        final AtomicReference<SteamLeaderboardHandle> foundHandle = new AtomicReference<SteamLeaderboardHandle>();
        final AtomicBoolean foundFlag = new AtomicBoolean(false);
        final AtomicReference<SteamLeaderboardEntriesHandle> entriesHandleRef =
                new AtomicReference<SteamLeaderboardEntriesHandle>();
        final AtomicInteger entriesCountRef = new AtomicInteger(-1);
        final AtomicInteger currentPlayersRef = new AtomicInteger(-1);
        final AtomicBoolean currentPlayersOk = new AtomicBoolean(false);

        SteamUserStats stats = new SteamUserStats(new SteamUserStatsCallback() {
            @Override public void onUserStatsReceived(long gameId, SteamID steamIDUser, SteamResult result) {}
            @Override public void onUserStatsStored(long gameId, SteamResult result) {}
            @Override public void onUserStatsUnloaded(SteamID steamIDUser) {}
            @Override public void onUserAchievementStored(long gameId, boolean isGroupAchievement, String achievementName, int curProgress, int maxProgress) {}
            @Override public void onLeaderboardFindResult(SteamLeaderboardHandle leaderboard, boolean found) {
                foundHandle.set(leaderboard);
                foundFlag.set(found);
            }
            @Override public void onLeaderboardScoresDownloaded(SteamLeaderboardHandle leaderboard, SteamLeaderboardEntriesHandle entries, int numEntries) {
                entriesHandleRef.set(entries);
                entriesCountRef.set(numEntries);
            }
            @Override public void onLeaderboardScoreUploaded(boolean success, SteamLeaderboardHandle leaderboard, int score, boolean scoreChanged, int globalRankNew, int globalRankPrevious) {}
            @Override public void onNumberOfCurrentPlayersReceived(boolean success, int players) {
                currentPlayersOk.set(success);
                currentPlayersRef.set(players);
            }
            @Override public void onGlobalStatsReceived(long gameId, SteamResult result) {}
        });
        SteamFriends friends = new SteamFriends(noopFriendsCallback());

        // 1. findLeaderboard writes IPC request and resolves metadata on response
        // SteamAPI.init() also emits a silent get_user_stats prefetch when IPC is configured.
        assertTrue(hasRequestOp(requestFile, "get_user_stats"));
        stats.findLeaderboard("IRONCLAD_HIGH_SCORE");
        assertTrue(requestFile.isFile());
        String[] reqCols = findRequestCols(requestFile, "find_lb");
        long findReqId = Long.parseLong(reqCols[0]);
        assertEquals("find_lb", reqCols[1]);
        assertEquals("646570", reqCols[2]);
        assertEquals("IRONCLAD_HIGH_SCORE", new String(Base64.getDecoder().decode(reqCols[3]), StandardCharsets.UTF_8));
        assertEquals("0", reqCols[4]);

        String b64Name = Base64.getEncoder().encodeToString("IRONCLAD_HIGH_SCORE".getBytes(StandardCharsets.UTF_8));
        Files.write(
                new File(responseDir, "resp_" + findReqId + ".tsv").toPath(),
                ("schema=1\t" + findReqId + "\tfind_lb\t1\t2554321\t98765\t2\t1\t" + b64Name + "\n").getBytes(StandardCharsets.UTF_8)
        );
        SteamAPI.runCallbacks();

        assertTrue(foundFlag.get());
        assertNotNull(foundHandle.get());
        assertEquals(2554321L, SteamNativeHandle.getNativeHandle(foundHandle.get()));
        assertEquals("IRONCLAD_HIGH_SCORE", stats.getLeaderboardName(foundHandle.get()));
        assertEquals(98765, stats.getLeaderboardEntryCount(foundHandle.get()));
        assertEquals(SteamUserStats.LeaderboardSortMethod.Descending, stats.getLeaderboardSortMethod(foundHandle.get()));
        assertEquals(SteamUserStats.LeaderboardDisplayType.Numeric, stats.getLeaderboardDisplayType(foundHandle.get()));

        // Second findLeaderboard hits the in-memory metadata cache without requiring another IPC response
        foundFlag.set(false);
        stats.findLeaderboard("IRONCLAD_HIGH_SCORE");
        SteamAPI.runCallbacks();
        assertTrue(foundFlag.get());
        assertEquals(2554321L, SteamNativeHandle.getNativeHandle(foundHandle.get()));

        // 2. downloadLeaderboardEntries returns real entries, details, and caches stranger names without polluting friend list
        stats.downloadLeaderboardEntries(foundHandle.get(), SteamUserStats.LeaderboardDataRequest.Global, 1, 20);
        String[] entriesReqCols = findRequestCols(requestFile, "get_lb_entries");
        long entriesReqId = Long.parseLong(entriesReqCols[0]);
        assertEquals("get_lb_entries", entriesReqCols[1]);
        assertEquals("2554321", entriesReqCols[3]);
        assertEquals("0", entriesReqCols[4]);
        assertEquals("1", entriesReqCols[5]);
        assertEquals("20", entriesReqCols[6]);

        ByteBuffer detailsBytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        detailsBytes.putInt(42).putInt(99);
        String b64Details = Base64.getEncoder().encodeToString(detailsBytes.array());
        String b64Stranger = Base64.getEncoder().encodeToString("TopSpirePlayer".getBytes(StandardCharsets.UTF_8));
        String entriesResp =
                "schema=1\t" + entriesReqId + "\tget_lb_entries\t1\t2554321\t98766\n"
                        + "76561198999999999\t1\t4321\t" + b64Details + "\t" + b64Stranger + "\n"
                        + "76561198000000101\t2\t3210\t\t\n";
        Files.write(
                new File(responseDir, "resp_" + entriesReqId + ".tsv").toPath(),
                entriesResp.getBytes(StandardCharsets.UTF_8)
        );
        SteamAPI.runCallbacks();

        assertEquals(2, entriesCountRef.get());
        assertEquals(98766, stats.getLeaderboardEntryCount(foundHandle.get()));

        SteamLeaderboardEntry first = new SteamLeaderboardEntry();
        int[] detailsOut = new int[4];
        assertTrue(stats.getDownloadedLeaderboardEntry(entriesHandleRef.get(), 0, first, detailsOut));
        assertEquals(76561198999999999L, SteamNativeHandle.getNativeHandle(first.getSteamIDUser()));
        assertEquals(1, first.getGlobalRank());
        assertEquals(4321, first.getScore());
        assertEquals(2, first.getNumDetails());
        assertEquals(42, detailsOut[0]);
        assertEquals(99, detailsOut[1]);
        assertEquals("TopSpirePlayer", friends.getFriendPersonaName(first.getSteamIDUser()));

        SteamLeaderboardEntry second = new SteamLeaderboardEntry();
        assertTrue(stats.getDownloadedLeaderboardEntry(entriesHandleRef.get(), 1, second, null));
        assertEquals("KnownFriend", friends.getFriendPersonaName(second.getSteamIDUser()));
        assertEquals(1, friends.getFriendCount(SteamFriends.FriendFlags.All));

        // 3. getNumberOfCurrentPlayers over IPC
        stats.getNumberOfCurrentPlayers();
        String[] playersReqCols = findRequestCols(requestFile, "current_players");
        long playersReqId = Long.parseLong(playersReqCols[0]);
        assertEquals("current_players", playersReqCols[1]);
        Files.write(
                new File(responseDir, "resp_" + playersReqId + ".tsv").toPath(),
                ("schema=1\t" + playersReqId + "\tcurrent_players\t1\t14250\n").getBytes(StandardCharsets.UTF_8)
        );
        SteamAPI.runCallbacks();
        assertTrue(currentPlayersOk.get());
        assertEquals(14250, currentPlayersRef.get());

        friends.dispose();
        stats.dispose();
    }

    @Test
    public void steamUserStatsIpcFetchesGlobalStatsHistoryAndHandlesTimeouts() throws Exception {
        File requestFile = new File(stsRoot, ".steam_userstats_request");
        File responseDir = new File(stsRoot, "userstats-resp");
        responseDir.mkdirs();
        System.setProperty("amethyst.steam.userstats_request_path", requestFile.getAbsolutePath());
        System.setProperty("amethyst.steam.userstats_response_dir", responseDir.getAbsolutePath());

        SteamAPI.loadLibraries();
        assertTrue(SteamAPI.init());

        final AtomicReference<SteamResult> globalResult = new AtomicReference<SteamResult>();
        final AtomicBoolean findCompleted = new AtomicBoolean(false);
        final AtomicBoolean findSuccess = new AtomicBoolean(true);

        SteamUserStats stats = new SteamUserStats(new SteamUserStatsCallback() {
            @Override public void onUserStatsReceived(long gameId, SteamID steamIDUser, SteamResult result) {}
            @Override public void onUserStatsStored(long gameId, SteamResult result) {}
            @Override public void onUserStatsUnloaded(SteamID steamIDUser) {}
            @Override public void onUserAchievementStored(long gameId, boolean isGroupAchievement, String achievementName, int curProgress, int maxProgress) {}
            @Override public void onLeaderboardFindResult(SteamLeaderboardHandle leaderboard, boolean found) {
                findCompleted.set(true);
                findSuccess.set(found);
            }
            @Override public void onLeaderboardScoresDownloaded(SteamLeaderboardHandle leaderboard, SteamLeaderboardEntriesHandle entries, int numEntries) {}
            @Override public void onLeaderboardScoreUploaded(boolean success, SteamLeaderboardHandle leaderboard, int score, boolean scoreChanged, int globalRankNew, int globalRankPrevious) {}
            @Override public void onNumberOfCurrentPlayersReceived(boolean success, int players) {}
            @Override public void onGlobalStatsReceived(long gameId, SteamResult result) {
                globalResult.set(result);
            }
        });

        stats.requestGlobalStats(60);
        String[] reqCols = findRequestCols(requestFile, "global_stats");
        long reqId = Long.parseLong(reqCols[0]);
        assertEquals("global_stats", reqCols[1]);
        assertEquals("60", reqCols[3]);

        String b64IntName = Base64.getEncoder().encodeToString("test_stat".getBytes(StandardCharsets.UTF_8));
        String b64DoubleName = Base64.getEncoder().encodeToString("avg_run_time".getBytes(StandardCharsets.UTF_8));
        long doubleTotalBits = Double.doubleToRawLongBits(1234.5);
        long doubleDay0Bits = Double.doubleToRawLongBits(50.25);
        long doubleDay1Bits = Double.doubleToRawLongBits(49.75);
        String resp =
                "schema=1\t" + reqId + "\tglobal_stats\t1\t646570\n"
                        + b64IntName + "\tI\t987654321012\t5000,4000,3000\n"
                        + b64DoubleName + "\tD\t" + doubleTotalBits + "\t" + doubleDay0Bits + "," + doubleDay1Bits + "\n";
        Files.write(
                new File(responseDir, "resp_" + reqId + ".tsv").toPath(),
                resp.getBytes(StandardCharsets.UTF_8)
        );
        SteamAPI.runCallbacks();

        assertEquals(SteamResult.OK, globalResult.get());
        assertEquals(987654321012L, stats.getGlobalStat("test_stat", -1L));
        long[] intHist = new long[5];
        assertEquals(3, stats.getGlobalStatHistory("test_stat", intHist));
        assertEquals(5000L, intHist[0]);
        assertEquals(4000L, intHist[1]);
        assertEquals(3000L, intHist[2]);

        assertEquals(1234.5, stats.getGlobalStat("avg_run_time", -1.0), 0.0001);
        double[] dblHist = new double[2];
        assertEquals(2, stats.getGlobalStatHistory("avg_run_time", dblHist));
        assertEquals(50.25, dblHist[0], 0.0001);
        assertEquals(49.75, dblHist[1], 0.0001);
        assertEquals(-1L, stats.getGlobalStat("nonexistent_stat", -1L));

        // Timeout produces graceful failure callback instead of hanging UI
        AmethystSteamRuntime.userStatsTimeoutMsOverride = 20L;
        stats.findLeaderboard("MISSING_LB");
        Thread.sleep(60L);
        SteamAPI.runCallbacks();
        assertTrue(findCompleted.get());
        assertFalse(findSuccess.get());

        stats.dispose();
    }

    @Test
    public void steamUserStatsIpcUploadLeaderboardScoreRespectsToggleEncodesDetailsAndHandlesTimeout() throws Exception {
        File requestFile = new File(stsRoot, ".steam_userstats_request");
        File responseDir = new File(stsRoot, "userstats-resp");
        responseDir.mkdirs();
        System.setProperty("amethyst.steam.userstats_request_path", requestFile.getAbsolutePath());
        System.setProperty("amethyst.steam.userstats_response_dir", responseDir.getAbsolutePath());
        System.setProperty("amethyst.steam.leaderboard_upload_enabled", "false");

        SteamAPI.loadLibraries();
        assertTrue(SteamAPI.init());

        final AtomicBoolean uploadSuccess = new AtomicBoolean(false);
        final AtomicBoolean uploadChanged = new AtomicBoolean(false);
        final AtomicInteger uploadScore = new AtomicInteger(-1);
        final AtomicInteger uploadNewRank = new AtomicInteger(-1);
        final AtomicInteger uploadPrevRank = new AtomicInteger(-1);
        final AtomicInteger uploadCalls = new AtomicInteger(0);
        final AtomicReference<SteamLeaderboardHandle> foundHandle = new AtomicReference<SteamLeaderboardHandle>();

        SteamUserStats stats = new SteamUserStats(new SteamUserStatsCallback() {
            @Override public void onUserStatsReceived(long gameId, SteamID steamIDUser, SteamResult result) {}
            @Override public void onUserStatsStored(long gameId, SteamResult result) {}
            @Override public void onUserStatsUnloaded(SteamID steamIDUser) {}
            @Override public void onUserAchievementStored(long gameId, boolean isGroupAchievement, String achievementName, int curProgress, int maxProgress) {}
            @Override public void onLeaderboardFindResult(SteamLeaderboardHandle leaderboard, boolean found) {
                if (found) foundHandle.set(leaderboard);
            }
            @Override public void onLeaderboardScoresDownloaded(SteamLeaderboardHandle leaderboard, SteamLeaderboardEntriesHandle entries, int numEntries) {}
            @Override public void onLeaderboardScoreUploaded(boolean success, SteamLeaderboardHandle leaderboard, int score, boolean scoreChanged, int globalRankNew, int globalRankPrevious) {
                uploadCalls.incrementAndGet();
                uploadSuccess.set(success);
                uploadScore.set(score);
                uploadChanged.set(scoreChanged);
                uploadNewRank.set(globalRankNew);
                uploadPrevRank.set(globalRankPrevious);
            }
            @Override public void onNumberOfCurrentPlayersReceived(boolean success, int players) {}
            @Override public void onGlobalStatsReceived(long gameId, SteamResult result) {}
        });

        // Resolve leaderboard handle first
        stats.findLeaderboard("IRONCLAD_HIGH_SCORE");
        String[] findCols = findRequestCols(requestFile, "find_lb");
        long findReqId = Long.parseLong(findCols[0]);
        String b64Lb = Base64.getEncoder().encodeToString("IRONCLAD_HIGH_SCORE".getBytes(StandardCharsets.UTF_8));
        Files.write(
                new File(responseDir, "resp_" + findReqId + ".tsv").toPath(),
                ("schema=1\t" + findReqId + "\tfind_lb\t1\t2554321\t500\t2\t1\t" + b64Lb + "\n").getBytes(StandardCharsets.UTF_8)
        );
        SteamAPI.runCallbacks();
        assertNotNull(foundHandle.get());

        // 1. Toggle OFF: local safe callback, no upload_lb_score IPC request written
        stats.uploadLeaderboardScore(foundHandle.get(), SteamUserStats.LeaderboardUploadScoreMethod.KeepBest, 1500, new int[]{11, 22});
        SteamAPI.runCallbacks();
        assertFalse(hasRequestOp(requestFile, "upload_lb_score"));
        assertEquals(1, uploadCalls.get());
        assertTrue(uploadSuccess.get());
        assertEquals(1500, uploadScore.get());

        // 2. Toggle ON: writes upload_lb_score with little-endian Base64 details and parses response
        System.setProperty("amethyst.steam.leaderboard_upload_enabled", "true");
        stats.uploadLeaderboardScore(foundHandle.get(), SteamUserStats.LeaderboardUploadScoreMethod.KeepBest, 2345, new int[]{11, -22});
        String[] uploadCols = findRequestCols(requestFile, "upload_lb_score");
        long uploadReqId = Long.parseLong(uploadCols[0]);
        assertEquals("646570", uploadCols[2]);
        assertEquals("2554321", uploadCols[3]);
        assertEquals("1", uploadCols[4]);
        assertEquals("2345", uploadCols[5]);
        byte[] decodedDetails = Base64.getDecoder().decode(uploadCols[6]);
        assertEquals(8, decodedDetails.length);
        ByteBuffer detailBuf = ByteBuffer.wrap(decodedDetails).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(11, detailBuf.getInt());
        assertEquals(-22, detailBuf.getInt());

        Files.write(
                new File(responseDir, "resp_" + uploadReqId + ".tsv").toPath(),
                ("schema=1\t" + uploadReqId + "\tupload_lb_score\t1\t2554321\t2345\t1\t42\t99\t501\n").getBytes(StandardCharsets.UTF_8)
        );
        SteamAPI.runCallbacks();
        assertEquals(2, uploadCalls.get());
        assertTrue(uploadSuccess.get());
        assertEquals(2345, uploadScore.get());
        assertTrue(uploadChanged.get());
        assertEquals(42, uploadNewRank.get());
        assertEquals(99, uploadPrevRank.get());
        assertEquals(501, stats.getLeaderboardEntryCount(foundHandle.get()));

        // 3. Timeout triggers failure callback so SteamIntegration.isUploadingScore never stalls
        AmethystSteamRuntime.userStatsTimeoutMsOverride = 20L;
        stats.uploadLeaderboardScore(foundHandle.get(), SteamUserStats.LeaderboardUploadScoreMethod.ForceUpdate, 9999, null);
        Thread.sleep(50L);
        SteamAPI.runCallbacks();
        assertEquals(3, uploadCalls.get());
        assertFalse(uploadSuccess.get());
        assertEquals(9999, uploadScore.get());
        assertFalse(uploadChanged.get());
        assertEquals(0, uploadNewRank.get());

        stats.dispose();
    }

    @Test
    public void steamUserStatsIpcSyncsUserStatsReadAndWriteWithAutoFlushAndToggle() throws Exception {
        File requestFile = new File(stsRoot, ".steam_userstats_request");
        File responseDir = new File(stsRoot, "userstats-resp");
        responseDir.mkdirs();
        System.setProperty("amethyst.steam.userstats_request_path", requestFile.getAbsolutePath());
        System.setProperty("amethyst.steam.userstats_response_dir", responseDir.getAbsolutePath());
        System.setProperty("amethyst.steam.leaderboard_upload_enabled", "false");

        SteamAPI.loadLibraries();
        assertTrue(SteamAPI.init());

        final AtomicInteger receivedCalls = new AtomicInteger(0);
        final AtomicReference<SteamResult> lastReceivedResult = new AtomicReference<SteamResult>();
        final AtomicInteger storedCalls = new AtomicInteger(0);
        final AtomicReference<SteamResult> lastStoredResult = new AtomicReference<SteamResult>();

        SteamUserStats stats = new SteamUserStats(new SteamUserStatsCallback() {
            @Override public void onUserStatsReceived(long gameId, SteamID steamIDUser, SteamResult result) {
                receivedCalls.incrementAndGet();
                lastReceivedResult.set(result);
            }
            @Override public void onUserStatsStored(long gameId, SteamResult result) {
                storedCalls.incrementAndGet();
                lastStoredResult.set(result);
            }
            @Override public void onUserStatsUnloaded(SteamID steamIDUser) {}
            @Override public void onUserAchievementStored(long gameId, boolean isGroupAchievement, String achievementName, int curProgress, int maxProgress) {}
            @Override public void onLeaderboardFindResult(SteamLeaderboardHandle leaderboard, boolean found) {}
            @Override public void onLeaderboardScoresDownloaded(SteamLeaderboardHandle leaderboard, SteamLeaderboardEntriesHandle entries, int numEntries) {}
            @Override public void onLeaderboardScoreUploaded(boolean success, SteamLeaderboardHandle leaderboard, int score, boolean scoreChanged, int globalRankNew, int globalRankPrevious) {}
            @Override public void onNumberOfCurrentPlayersReceived(boolean success, int players) {}
            @Override public void onGlobalStatsReceived(long gameId, SteamResult result) {}
        });

        // 1. Silent init prefetch merges remote stats without overwriting dirty local writes
        String[] prefetchCols = findRequestCols(requestFile, "get_user_stats");
        long prefetchReqId = Long.parseLong(prefetchCols[0]);
        stats.setStatI("win_streak_ironclad", 4);
        String b64TestStat = Base64.getEncoder().encodeToString("test_stat".getBytes(StandardCharsets.UTF_8));
        String b64Streak = Base64.getEncoder().encodeToString("win_streak_ironclad".getBytes(StandardCharsets.UTF_8));
        String b64FloatStat = Base64.getEncoder().encodeToString("avg_score".getBytes(StandardCharsets.UTF_8));
        Files.write(
                new File(responseDir, "resp_" + prefetchReqId + ".tsv").toPath(),
                ("schema=1\t" + prefetchReqId + "\tget_user_stats\t1\t646570\t76561198123456789\n"
                        + b64TestStat + "\tI\t500\n"
                        + b64Streak + "\tI\t2\n"
                        + b64FloatStat + "\tF\t" + Float.floatToRawIntBits(12.5f) + "\n").getBytes(StandardCharsets.UTF_8)
        );
        SteamAPI.runCallbacks();
        assertEquals(0, receivedCalls.get()); // silent prefetch does not fire unsolicited callback
        assertEquals(500, stats.getStatI("test_stat", -1));
        assertEquals(4, stats.getStatI("win_streak_ironclad", -1)); // dirty local value preserved
        assertEquals(12.5f, stats.getStatF("avg_score", -1f), 0.0001f);

        // 2. Toggle OFF: storeStats persists locally and emits OK, but sends NO store_user_stats IPC
        assertTrue(stats.storeStats());
        SteamAPI.runCallbacks();
        assertFalse(hasRequestOp(requestFile, "store_user_stats"));
        assertEquals(1, storedCalls.get());
        assertEquals(SteamResult.OK, lastStoredResult.get());

        // 3. Explicit requestCurrentStats sends get_user_stats and fires onUserStatsReceived
        assertTrue(stats.requestCurrentStats());
        String[] explicitGetCols = findRequestCols(requestFile, "get_user_stats");
        long explicitGetId = Long.parseLong(explicitGetCols[0]);
        assertTrue(explicitGetId > prefetchReqId);
        Files.write(
                new File(responseDir, "resp_" + explicitGetId + ".tsv").toPath(),
                ("schema=1\t" + explicitGetId + "\tget_user_stats\t1\t646570\t76561198123456789\n"
                        + b64TestStat + "\tI\t510\n").getBytes(StandardCharsets.UTF_8)
        );
        SteamAPI.runCallbacks();
        assertEquals(1, receivedCalls.get());
        assertEquals(SteamResult.OK, lastReceivedResult.get());
        assertEquals(510, stats.getStatI("test_stat", -1));

        // 4. Toggle ON: debounced auto-flush in runCallbacks() sends store_user_stats even without storeStats()
        System.setProperty("amethyst.steam.leaderboard_upload_enabled", "true");
        AmethystSteamRuntime.userStatsAutoFlushDebounceMsOverride = 10L;
        stats.setStatI("test_stat", 550);
        stats.setStatF("avg_score", 15.25f);
        Thread.sleep(30L);
        SteamAPI.runCallbacks();

        String[] autoStoreCols = findRequestCols(requestFile, "store_user_stats");
        long autoStoreReqId = Long.parseLong(autoStoreCols[0]);
        assertTrue(autoStoreCols[3].contains(b64TestStat + ":I:550"));
        assertTrue(autoStoreCols[3].contains(b64FloatStat + ":F:" + Float.floatToRawIntBits(15.25f)));
        Files.write(
                new File(responseDir, "resp_" + autoStoreReqId + ".tsv").toPath(),
                ("schema=1\t" + autoStoreReqId + "\tstore_user_stats\t1\t646570\n").getBytes(StandardCharsets.UTF_8)
        );
        SteamAPI.runCallbacks();
        assertEquals(1, storedCalls.get()); // silent auto-flush does not emit unsolicited onUserStatsStored

        // 5. Explicit storeStats with toggle ON awaits IPC response and emits onUserStatsStored(OK)
        stats.setStatI("win_streak_ironclad", 5);
        assertTrue(stats.storeStats());
        String[] explicitStoreCols = findRequestCols(requestFile, "store_user_stats");
        long explicitStoreReqId = Long.parseLong(explicitStoreCols[0]);
        assertTrue(explicitStoreReqId > autoStoreReqId);
        assertTrue(explicitStoreCols[3].contains(b64Streak + ":I:5"));
        Files.write(
                new File(responseDir, "resp_" + explicitStoreReqId + ".tsv").toPath(),
                ("schema=1\t" + explicitStoreReqId + "\tstore_user_stats\t1\t646570\n").getBytes(StandardCharsets.UTF_8)
        );
        SteamAPI.runCallbacks();
        assertEquals(2, storedCalls.get());
        assertEquals(SteamResult.OK, lastStoredResult.get());

        stats.dispose();
    }

    @Test
    public void steamUserStatsIpcResyncsStalledPendingRequestOnceWithFreshSeq() throws Exception {
        File requestFile = new File(stsRoot, ".steam_userstats_request");
        File responseDir = new File(stsRoot, "userstats-resp");
        responseDir.mkdirs();
        System.setProperty("amethyst.steam.userstats_request_path", requestFile.getAbsolutePath());
        System.setProperty("amethyst.steam.userstats_response_dir", responseDir.getAbsolutePath());

        SteamAPI.loadLibraries();
        assertTrue(SteamAPI.init());

        final AtomicBoolean foundFlag = new AtomicBoolean(false);
        SteamUserStats stats = new SteamUserStats(new SteamUserStatsCallback() {
            @Override public void onUserStatsReceived(long gameId, SteamID steamIDUser, SteamResult result) {}
            @Override public void onUserStatsStored(long gameId, SteamResult result) {}
            @Override public void onUserStatsUnloaded(SteamID steamIDUser) {}
            @Override public void onUserAchievementStored(long gameId, boolean isGroupAchievement, String achievementName, int curProgress, int maxProgress) {}
            @Override public void onLeaderboardFindResult(SteamLeaderboardHandle leaderboard, boolean found) {
                foundFlag.set(found);
            }
            @Override public void onLeaderboardScoresDownloaded(SteamLeaderboardHandle leaderboard, SteamLeaderboardEntriesHandle entries, int numEntries) {}
            @Override public void onLeaderboardScoreUploaded(boolean success, SteamLeaderboardHandle leaderboard, int score, boolean scoreChanged, int globalRankNew, int globalRankPrevious) {}
            @Override public void onNumberOfCurrentPlayersReceived(boolean success, int players) {}
            @Override public void onGlobalStatsReceived(long gameId, SteamResult result) {}
        });

        AmethystSteamRuntime.userStatsResyncAfterMsOverride = 15L;
        AmethystSteamRuntime.userStatsTimeoutMsOverride = 5_000L;
        stats.findLeaderboard("IRONCLAD_HIGH_SCORE");

        List<String> initialLines = Files.readAllLines(requestFile.toPath(), StandardCharsets.UTF_8);
        String initialSeqHeader = initialLines.get(0);
        String[] initialCols = findRequestCols(requestFile, "find_lb");
        long reqId = Long.parseLong(initialCols[0]);

        // Wait past USERSTATS_POLL_INTERVAL_MS (50ms) and resync threshold (15ms).
        Thread.sleep(70L);
        SteamAPI.runCallbacks();
        List<String> resyncedLines = Files.readAllLines(requestFile.toPath(), StandardCharsets.UTF_8);
        String resyncedSeqHeader = resyncedLines.get(0);
        assertFalse("Expected #seq header to advance on resync rewrite", initialSeqHeader.equals(resyncedSeqHeader));
        assertEquals(Long.toString(reqId), findRequestCols(requestFile, "find_lb")[0]);

        // A second poll does not rewrite again once resynced.
        Thread.sleep(70L);
        SteamAPI.runCallbacks();
        assertEquals(resyncedSeqHeader, Files.readAllLines(requestFile.toPath(), StandardCharsets.UTF_8).get(0));

        // Delivering the response still completes normally.
        String b64Name = Base64.getEncoder().encodeToString("IRONCLAD_HIGH_SCORE".getBytes(StandardCharsets.UTF_8));
        Files.write(
                new File(responseDir, "resp_" + reqId + ".tsv").toPath(),
                ("schema=1\t" + reqId + "\tfind_lb\t1\t2388383\t1000\t2\t1\t" + b64Name + "\n").getBytes(StandardCharsets.UTF_8)
        );
        Thread.sleep(70L);
        SteamAPI.runCallbacks();
        assertTrue(foundFlag.get());

        stats.dispose();
    }

    private static String[] findRequestCols(File requestFile, String op) throws Exception {
        assertTrue("Expected request file " + requestFile, requestFile.isFile());
        List<String> lines = Files.readAllLines(requestFile.toPath(), StandardCharsets.UTF_8);
        String[] matched = null;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line == null || line.isEmpty() || line.startsWith("#")) continue;
            String[] cols = line.split("\t", -1);
            if (cols.length >= 2 && op.equals(cols[1])) {
                matched = cols;
            }
        }
        assertNotNull("Expected IPC request with op=" + op + " in " + lines, matched);
        return matched;
    }

    private static boolean hasRequestOp(File requestFile, String op) throws Exception {
        if (!requestFile.isFile()) return false;
        List<String> lines = Files.readAllLines(requestFile.toPath(), StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line == null || line.isEmpty() || line.startsWith("#")) continue;
            String[] cols = line.split("\t", -1);
            if (cols.length >= 2 && op.equals(cols[1])) {
                return true;
            }
        }
        return false;
    }
}
