package com.codedisaster.steamworks;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Lightweight pure-Java Steamworks runtime emulator for Android.
 * Backs the com.codedisaster.steamworks.*Native classes using launcher-supplied
 * system properties, local Steam-layout workshop directories, and existing file IPC channels.
 */
final class AmethystSteamRuntime {
    static final int DEFAULT_APP_ID = 646570;
    static final int DEFAULT_BUILD_ID = 10130779;
    static final long DEFAULT_OFFLINE_STEAM_ID = 76561198000000001L;
    static final int STEAM_RESULT_OK = 1;
    static final int STEAM_RESULT_FAIL = 2;
    static final int STEAM_RESULT_FILE_NOT_FOUND = 9;
    static final int STEAM_UNIVERSE_PUBLIC = 1;
    static final int UGC_ITEM_STATE_SUBSCRIBED = 1;
    static final int UGC_ITEM_STATE_INSTALLED = 4;

    private static final String PROP_APP_ID = "amethyst.steam.app_id";
    private static final String PROP_BUILD_ID = "amethyst.steam.build_id";
    private static final String PROP_STEAM_ID = "amethyst.steam.steam_id";
    private static final String PROP_PERSONA_NAME = "amethyst.steam.persona_name";
    private static final String PROP_LANGUAGE = "amethyst.steam.language";
    private static final String PROP_GAME_DIR = "amethyst.steam.game_dir";
    private static final String PROP_STS_ROOT = "amethyst.steam.sts_root";
    private static final String PROP_WORKSHOP_CATALOG = "amethyst.steam.workshop_catalog";
    private static final String PROP_FRIENDS_CATALOG = "amethyst.steam.friends_catalog";
    private static final String PROP_AVATAR_DIR = "amethyst.steam.avatar_dir";
    private static final String PROP_AVATAR_REQUEST_PATH = "amethyst.steam.avatar_request_path";
    private static final String PROP_USERSTATS_REQUEST_PATH = "amethyst.steam.userstats_request_path";
    private static final String PROP_USERSTATS_RESPONSE_DIR = "amethyst.steam.userstats_response_dir";
    private static final String PROP_LEADERBOARD_UPLOAD_ENABLED = "amethyst.steam.leaderboard_upload_enabled";
    private static final String PROP_BRIDGE_MODE = "amethyst.bridge.mode";
    private static final String PROP_RICH_PRESENCE_PATH = "amethyst.richpresence.path";
    private static final String PROP_ACHIEVEMENT_REQUEST_PATH = "amethyst.achievement.request_path";

    private static final int AVATAR_RGBA_MAGIC = 0x41565452; // "AVTR"
    private static final int AVATAR_RGBA_HEADER_BYTES = 12;
    private static final int MAX_AVATAR_DIMENSION = 512;
    private static final int MAX_PENDING_AVATAR_REQUESTS = 64;
    private static final long AVATAR_POLL_INTERVAL_MS = 100L;
    private static final long AVATAR_PENDING_TIMEOUT_MS = 20_000L;
    private static final long AVATAR_RETRY_COOLDOWN_MS = 60_000L;
    private static final int MAX_PENDING_USERSTATS_REQUESTS = 32;
    private static final long USERSTATS_POLL_INTERVAL_MS = 50L;
    private static final long USERSTATS_PENDING_TIMEOUT_MS = 25_000L;
    private static final long USERSTATS_RESYNC_AFTER_MS = 3_000L;
    private static final long USERSTATS_AUTO_FLUSH_DEBOUNCE_MS = 1_500L;
    private static final long LEADERBOARD_META_TTL_MS = 5L * 60L * 1000L;
    private static final int MAX_CACHED_LEADERBOARD_ENTRIES_HANDLES = 32;
    private static final int MAX_RESOLVED_PERSONA_NAMES = 2048;
    private static final int MAX_LEADERBOARD_USERS_PER_QUERY = 100;
    private static final int MAX_LEADERBOARD_DETAILS = 64;
    private static final String USERSTATS_IPC_SCHEMA = "schema=1";
    private static final String OP_FIND_LB = "find_lb";
    private static final String OP_GET_LB_ENTRIES = "get_lb_entries";
    private static final String OP_UPLOAD_LB_SCORE = "upload_lb_score";
    private static final String OP_GLOBAL_STATS = "global_stats";
    private static final String OP_CURRENT_PLAYERS = "current_players";
    private static final String OP_GET_USER_STATS = "get_user_stats";
    private static final String OP_STORE_USER_STATS = "store_user_stats";
    private static final String FRIENDS_CATALOG_SCHEMA_PREFIX = "schema=1";
    private static final String ZERO_AVATAR_HASH = "0000000000000000000000000000000000000000";

    private static final int FRIEND_FLAG_BLOCKED = 0x1;
    private static final int FRIEND_FLAG_FRIENDSHIP_REQUESTED = 0x2;
    private static final int FRIEND_FLAG_IMMEDIATE = 0x4;
    private static final int FRIEND_FLAG_REQUESTING_FRIENDSHIP = 0x80;
    private static final int FRIEND_FLAG_IGNORED = 0x200;
    private static final int FRIEND_FLAG_IGNORED_FRIEND = 0x400;

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final AtomicLong HANDLE_SEQ = new AtomicLong(1000L);
    private static final AtomicInteger IMAGE_HANDLE_SEQ = new AtomicInteger(0);
    private static final AtomicLong AVATAR_REQUEST_SEQ = new AtomicLong(0L);
    private static final AtomicLong USERSTATS_REQUEST_SEQ = new AtomicLong(0L);
    private static final AtomicLong USERSTATS_FILE_SEQ = new AtomicLong(0L);
    private static final ConcurrentHashMap<Long, Object> CALLBACKS = new ConcurrentHashMap<Long, Object>();
    private static final CopyOnWriteArrayList<SteamUserStatsCallbackAdapter> USER_STATS_ADAPTERS =
            new CopyOnWriteArrayList<SteamUserStatsCallbackAdapter>();
    private static final CopyOnWriteArrayList<SteamFriendsCallbackAdapter> FRIENDS_ADAPTERS =
            new CopyOnWriteArrayList<SteamFriendsCallbackAdapter>();
    private static final ConcurrentLinkedQueue<Runnable> CALLBACK_QUEUE = new ConcurrentLinkedQueue<Runnable>();
    private static final ConcurrentHashMap<Long, List<WorkshopEntry>> UGC_QUERIES =
            new ConcurrentHashMap<Long, List<WorkshopEntry>>();
    private static final ConcurrentHashMap<Long, LeaderboardMeta> LEADERBOARDS_BY_HANDLE =
            new ConcurrentHashMap<Long, LeaderboardMeta>();
    private static final ConcurrentHashMap<String, Long> LEADERBOARD_HANDLES =
            new ConcurrentHashMap<String, Long>();
    private static final ConcurrentHashMap<String, GlobalStatEntry> GLOBAL_STATS_BY_NAME =
            new ConcurrentHashMap<String, GlobalStatEntry>();
    private static final ConcurrentHashMap<String, GlobalStatEntry> GLOBAL_STATS_BY_LOWER_NAME =
            new ConcurrentHashMap<String, GlobalStatEntry>();
    private static final ConcurrentHashMap<Integer, AvatarHandleEntry> AVATAR_BY_HANDLE =
            new ConcurrentHashMap<Integer, AvatarHandleEntry>();
    private static final ConcurrentHashMap<String, Integer> AVATAR_HANDLE_BY_KEY =
            new ConcurrentHashMap<String, Integer>();

    private static final Object STATE_LOCK = new Object();
    private static final Map<String, Integer> INT_STATS = new LinkedHashMap<String, Integer>();
    private static final Map<String, Float> FLOAT_STATS = new LinkedHashMap<String, Float>();
    private static final Map<String, Integer> DIRTY_INT_STATS = new LinkedHashMap<String, Integer>();
    private static final Map<String, Float> DIRTY_FLOAT_STATS = new LinkedHashMap<String, Float>();
    private static final Map<String, Boolean> ACHIEVEMENTS = new LinkedHashMap<String, Boolean>();
    private static final Map<String, String> RICH_PRESENCE = new LinkedHashMap<String, String>();
    private static final List<String> PENDING_ACHIEVEMENT_CALLBACKS = new ArrayList<String>();
    private static final Map<String, PendingAvatarRequest> PENDING_AVATAR_REQUESTS =
            new LinkedHashMap<String, PendingAvatarRequest>();
    private static final Map<String, Long> TIMED_OUT_AVATAR_REQUESTS =
            new LinkedHashMap<String, Long>();
    private static final Map<Long, PendingUserStatsRequest> PENDING_USERSTATS_REQUESTS =
            new LinkedHashMap<Long, PendingUserStatsRequest>();
    private static final Map<Long, List<LeaderboardEntryData>> LEADERBOARD_ENTRIES_BY_HANDLE =
            new LinkedHashMap<Long, List<LeaderboardEntryData>>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, List<LeaderboardEntryData>> eldest) {
                    return size() > MAX_CACHED_LEADERBOARD_ENTRIES_HANDLES;
                }
            };
    private static final Map<Long, String> RESOLVED_PERSONA_NAMES =
            new LinkedHashMap<Long, String>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, String> eldest) {
                    return size() > MAX_RESOLVED_PERSONA_NAMES;
                }
            };

    private static volatile long startedAtMillis = System.currentTimeMillis();
    private static volatile String personaNameOverride;
    private static volatile boolean cloudEnabledForApp = true;
    private static volatile boolean statsLoaded;
    private static volatile String statsLoadedPath;
    private static volatile List<WorkshopEntry> cachedWorkshopEntries;
    private static volatile String cachedWorkshopSourceKey;
    private static volatile long cachedWorkshopLastModified = -1L;
    private static volatile Map<Long, FriendEntry> cachedFriendsById;
    private static volatile List<FriendEntry> cachedFriendsList;
    private static volatile String cachedFriendsSourceKey;
    private static volatile long cachedFriendsOwnerSteamId = -1L;
    private static volatile long cachedFriendsLastModified = -1L;
    private static volatile long cachedFriendsLength = -1L;
    private static volatile long lastAvatarPollMs = 0L;
    private static volatile long lastUserStatsPollMs = 0L;
    private static volatile long lastStatDirtyAtMs = 0L;
    private static volatile boolean initialUserStatsPrefetchRequested = false;
    static volatile long userStatsTimeoutMsOverride = 0L;
    static volatile long userStatsResyncAfterMsOverride = 0L;
    static volatile long userStatsAutoFlushDebounceMsOverride = -1L;

    private static Field installInfoFolderField;
    private static Field installInfoSizeField;

    static final class WorkshopEntry {
        final long publishedFileId;
        final String title;
        final String folder;
        final int timeUpdatedSec;
        final String tags;
        final long sizeBytes;

        WorkshopEntry(long publishedFileId, String title, String folder, int timeUpdatedSec, String tags, long sizeBytes) {
            this.publishedFileId = publishedFileId;
            this.title = title == null ? "" : title;
            this.folder = folder == null ? "" : folder;
            this.timeUpdatedSec = Math.max(0, timeUpdatedSec);
            this.tags = tags == null ? "" : tags;
            this.sizeBytes = Math.max(0L, sizeBytes);
        }
    }

    static final class FriendEntry {
        final long steamId64;
        final int relationship;
        final String personaName;
        final int personaState;
        final String avatarHashHex;

        FriendEntry(long steamId64, int relationship, String personaName, int personaState, String avatarHashHex) {
            this.steamId64 = steamId64;
            this.relationship = Math.max(0, relationship);
            this.personaName = personaName == null ? "" : personaName;
            this.personaState = Math.max(0, personaState);
            this.avatarHashHex = avatarHashHex == null ? "" : avatarHashHex;
        }
    }

    private static final class AvatarHandleEntry {
        final int handle;
        final int width;
        final int height;
        final File file;

        AvatarHandleEntry(int handle, int width, int height, File file) {
            this.handle = handle;
            this.width = width;
            this.height = height;
            this.file = file;
        }
    }

    private static final class PendingAvatarRequest {
        final long steamId64;
        final String size;
        final String avatarHashHex;
        final long requestedAtMs;

        PendingAvatarRequest(long steamId64, String size, String avatarHashHex, long requestedAtMs) {
            this.steamId64 = steamId64;
            this.size = size;
            this.avatarHashHex = avatarHashHex;
            this.requestedAtMs = requestedAtMs;
        }
    }

    private static final class LeaderboardMeta {
        final long handle;
        final String name;
        final int entryCount;
        final int sortMethod;
        final int displayType;
        final long fetchedAtMs;

        LeaderboardMeta(long handle, String name, int entryCount, int sortMethod, int displayType, long fetchedAtMs) {
            this.handle = handle;
            this.name = name == null ? "" : name;
            this.entryCount = Math.max(0, entryCount);
            this.sortMethod = sortMethod;
            this.displayType = displayType;
            this.fetchedAtMs = fetchedAtMs;
        }
    }

    private static final class LeaderboardEntryData {
        final long steamId64;
        final int globalRank;
        final int score;
        final int[] details;

        LeaderboardEntryData(long steamId64, int globalRank, int score, int[] details) {
            this.steamId64 = steamId64;
            this.globalRank = globalRank;
            this.score = score;
            this.details = details == null ? new int[0] : details;
        }
    }

    private static final class GlobalStatEntry {
        final String name;
        final boolean isDouble;
        final long longTotal;
        final double doubleTotal;
        final long[] longHistory;
        final double[] doubleHistory;

        GlobalStatEntry(
                String name,
                boolean isDouble,
                long longTotal,
                double doubleTotal,
                long[] longHistory,
                double[] doubleHistory
        ) {
            this.name = name;
            this.isDouble = isDouble;
            this.longTotal = longTotal;
            this.doubleTotal = doubleTotal;
            this.longHistory = longHistory == null ? new long[0] : longHistory;
            this.doubleHistory = doubleHistory == null ? new double[0] : doubleHistory;
        }
    }

    private static final class PendingUserStatsRequest {
        final long requestId;
        final long callbackHandle;
        final String op;
        final String wireLine;
        final long leaderboardHandle;
        final int uploadedScore;
        final boolean notifyAllAdapters;
        final long requestedAtMs;
        boolean resynced;

        PendingUserStatsRequest(
                long requestId,
                long callbackHandle,
                String op,
                String wireLine,
                long leaderboardHandle,
                int uploadedScore,
                boolean notifyAllAdapters,
                long requestedAtMs
        ) {
            this.requestId = requestId;
            this.callbackHandle = callbackHandle;
            this.op = op;
            this.wireLine = wireLine;
            this.leaderboardHandle = leaderboardHandle;
            this.uploadedScore = uploadedScore;
            this.notifyAllAdapters = notifyAllAdapters;
            this.requestedAtMs = requestedAtMs;
        }
    }

    private AmethystSteamRuntime() {
    }

    static boolean init() {
        startedAtMillis = System.currentTimeMillis();
        RUNNING.set(true);
        ensureStatsLoaded();
        if (isUserStatsIpcConfigured() && !initialUserStatsPrefetchRequested) {
            initialUserStatsPrefetchRequested = true;
            submitGetUserStatsIpcRequest(false);
        }
        return true;
    }

    static void shutdown() {
        flushDirtyUserStatsIfDue(true);
        RUNNING.set(false);
        CALLBACK_QUEUE.clear();
        CALLBACKS.clear();
        USER_STATS_ADAPTERS.clear();
        FRIENDS_ADAPTERS.clear();
        UGC_QUERIES.clear();
        synchronized (STATE_LOCK) {
            PENDING_AVATAR_REQUESTS.clear();
            PENDING_USERSTATS_REQUESTS.clear();
        }
    }

    static boolean isRunning() {
        return RUNNING.get();
    }

    /** Test helper to clear cached runtime state between test cases. */
    static void resetForTests() {
        RUNNING.set(false);
        CALLBACK_QUEUE.clear();
        CALLBACKS.clear();
        USER_STATS_ADAPTERS.clear();
        FRIENDS_ADAPTERS.clear();
        UGC_QUERIES.clear();
        synchronized (STATE_LOCK) {
            INT_STATS.clear();
            FLOAT_STATS.clear();
            DIRTY_INT_STATS.clear();
            DIRTY_FLOAT_STATS.clear();
            ACHIEVEMENTS.clear();
            RICH_PRESENCE.clear();
            PENDING_ACHIEVEMENT_CALLBACKS.clear();
            PENDING_AVATAR_REQUESTS.clear();
            TIMED_OUT_AVATAR_REQUESTS.clear();
            PENDING_USERSTATS_REQUESTS.clear();
            LEADERBOARD_ENTRIES_BY_HANDLE.clear();
            RESOLVED_PERSONA_NAMES.clear();
            statsLoaded = false;
            statsLoadedPath = null;
            personaNameOverride = null;
            cloudEnabledForApp = true;
            cachedWorkshopEntries = null;
            cachedWorkshopSourceKey = null;
            cachedWorkshopLastModified = -1L;
            cachedFriendsById = null;
            cachedFriendsList = null;
            cachedFriendsSourceKey = null;
            cachedFriendsOwnerSteamId = -1L;
            cachedFriendsLastModified = -1L;
            cachedFriendsLength = -1L;
            lastAvatarPollMs = 0L;
            lastUserStatsPollMs = 0L;
            lastStatDirtyAtMs = 0L;
            initialUserStatsPrefetchRequested = false;
            userStatsTimeoutMsOverride = 0L;
            userStatsResyncAfterMsOverride = 0L;
            userStatsAutoFlushDebounceMsOverride = -1L;
            AVATAR_BY_HANDLE.clear();
            AVATAR_HANDLE_BY_KEY.clear();
            IMAGE_HANDLE_SEQ.set(0);
            AVATAR_REQUEST_SEQ.set(0L);
            USERSTATS_REQUEST_SEQ.set(0L);
            USERSTATS_FILE_SEQ.set(0L);
            LEADERBOARDS_BY_HANDLE.clear();
            LEADERBOARD_HANDLES.clear();
            GLOBAL_STATS_BY_NAME.clear();
            GLOBAL_STATS_BY_LOWER_NAME.clear();
        }
    }

    static long nextHandle() {
        return HANDLE_SEQ.incrementAndGet();
    }

    static long registerCallback(Object adapter) {
        long handle = nextHandle();
        if (adapter != null) {
            CALLBACKS.put(handle, adapter);
            if (adapter instanceof SteamUserStatsCallbackAdapter) {
                USER_STATS_ADAPTERS.addIfAbsent((SteamUserStatsCallbackAdapter) adapter);
            } else if (adapter instanceof SteamFriendsCallbackAdapter) {
                FRIENDS_ADAPTERS.addIfAbsent((SteamFriendsCallbackAdapter) adapter);
            }
        }
        return handle;
    }

    static void unregisterCallback(long handle) {
        if (handle <= 0L) {
            return;
        }
        Object removed = CALLBACKS.remove(handle);
        if (removed instanceof SteamUserStatsCallbackAdapter) {
            USER_STATS_ADAPTERS.remove(removed);
        } else if (removed instanceof SteamFriendsCallbackAdapter) {
            FRIENDS_ADAPTERS.remove(removed);
        }
    }

    @SuppressWarnings("unchecked")
    static <T> T getCallback(long handle, Class<T> type) {
        Object value = CALLBACKS.get(handle);
        return type.isInstance(value) ? (T) value : null;
    }

    static List<SteamUserStatsCallbackAdapter> getUserStatsAdapters() {
        return USER_STATS_ADAPTERS;
    }

    static void enqueueCallback(Runnable task) {
        if (task != null) {
            CALLBACK_QUEUE.add(task);
        }
    }

    static void runCallbacks() {
        pollPendingAvatarRequests();
        flushDirtyUserStatsIfDue(false);
        pollPendingUserStatsRequests();
        int remaining = Math.max(64, CALLBACK_QUEUE.size());
        while (remaining-- > 0) {
            Runnable task = CALLBACK_QUEUE.poll();
            if (task == null) {
                break;
            }
            try {
                task.run();
            } catch (Throwable error) {
                System.err.println("[AmethystSteam] Callback error: " + error);
            }
        }
    }

    static int getAppId() {
        int fromProp = parseInt(System.getProperty(PROP_APP_ID), -1);
        if (fromProp > 0) {
            return fromProp;
        }
        int fromEnv = parseInt(System.getenv("SteamAppId"), -1);
        if (fromEnv > 0) {
            return fromEnv;
        }
        return DEFAULT_APP_ID;
    }

    static int getBuildId() {
        int buildId = parseInt(System.getProperty(PROP_BUILD_ID), DEFAULT_BUILD_ID);
        return buildId > 0 ? buildId : DEFAULT_BUILD_ID;
    }

    static long getSteamId() {
        long configured = parseLong(System.getProperty(PROP_STEAM_ID), 0L);
        return isValidSteamId(configured) ? configured : DEFAULT_OFFLINE_STEAM_ID;
    }

    static boolean isValidSteamId(long handle) {
        return handle != 0L && (handle & 0xFFFFFFFFL) != 0L;
    }

    static String getPersonaName() {
        String override = personaNameOverride;
        if (override != null && !override.isEmpty()) {
            return override;
        }
        String configured = trimOrEmpty(System.getProperty(PROP_PERSONA_NAME));
        return configured.isEmpty() ? "Player" : configured;
    }

    static void setPersonaName(String name) {
        if (name != null && !name.trim().isEmpty()) {
            personaNameOverride = name.trim();
        }
    }

    static String getLanguage() {
        String configured = trimOrEmpty(System.getProperty(PROP_LANGUAGE));
        if (!configured.isEmpty()) {
            return configured;
        }
        return mapLocaleToSteamLanguage(Locale.getDefault());
    }

    static String mapLocaleToSteamLanguage(Locale locale) {
        if (locale == null) {
            return "english";
        }
        String lang = locale.getLanguage().toLowerCase(Locale.ROOT);
        String country = locale.getCountry().toUpperCase(Locale.ROOT);
        String script = locale.getScript().toLowerCase(Locale.ROOT);
        if ("zh".equals(lang)) {
            if ("TW".equals(country) || "HK".equals(country) || "MO".equals(country) || "hant".equals(script)) {
                return "tchinese";
            }
            return "schinese";
        }
        if ("ja".equals(lang)) return "japanese";
        if ("ko".equals(lang)) return "koreana";
        if ("fr".equals(lang)) return "french";
        if ("de".equals(lang)) return "german";
        if ("es".equals(lang)) return "spanish";
        if ("ru".equals(lang)) return "russian";
        if ("pt".equals(lang)) return "BR".equals(country) ? "brazilian" : "portuguese";
        if ("it".equals(lang)) return "italian";
        if ("pl".equals(lang)) return "polish";
        if ("tr".equals(lang)) return "turkish";
        if ("th".equals(lang)) return "thai";
        if ("uk".equals(lang)) return "ukrainian";
        if ("vi".equals(lang)) return "vietnamese";
        return "english";
    }

    static int getSecondsSinceAppActive() {
        long elapsed = (System.currentTimeMillis() - startedAtMillis) / 1000L;
        return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, elapsed));
    }

    static File getGameDir() {
        String configured = trimOrEmpty(System.getProperty(PROP_GAME_DIR));
        if (!configured.isEmpty()) {
            return new File(configured);
        }
        String userDir = trimOrEmpty(System.getProperty("user.dir"));
        return userDir.isEmpty() ? new File(".") : new File(userDir);
    }

    static File getStsRootDir() {
        String configured = trimOrEmpty(System.getProperty(PROP_STS_ROOT));
        if (!configured.isEmpty()) {
            return new File(configured);
        }
        File gameDir = getGameDir();
        File common = gameDir.getParentFile();
        File steamapps = common == null ? null : common.getParentFile();
        File inferred = steamapps == null ? null : steamapps.getParentFile();
        if (inferred != null && steamapps != null && "steamapps".equalsIgnoreCase(steamapps.getName())) {
            return inferred;
        }
        return gameDir;
    }

    static boolean isVanillaBridgeMode() {
        return "vanilla".equalsIgnoreCase(trimOrEmpty(System.getProperty(PROP_BRIDGE_MODE)));
    }

    // ---- Workshop catalog & UGC queries ----

    static List<WorkshopEntry> getWorkshopEntries() {
        String catalogProp = trimOrEmpty(System.getProperty(PROP_WORKSHOP_CATALOG));
        String sourceKey = catalogProp.isEmpty()
                ? "scan:" + getWorkshopContentAppDir().getAbsolutePath()
                : "file:" + catalogProp;
        long modified = catalogProp.isEmpty()
                ? getWorkshopContentAppDir().lastModified()
                : new File(catalogProp).lastModified();
        List<WorkshopEntry> cached = cachedWorkshopEntries;
        if (cached != null && sourceKey.equals(cachedWorkshopSourceKey) && modified == cachedWorkshopLastModified) {
            return cached;
        }
        List<WorkshopEntry> loaded = loadWorkshopEntries(catalogProp);
        cachedWorkshopEntries = loaded;
        cachedWorkshopSourceKey = sourceKey;
        cachedWorkshopLastModified = modified;
        return loaded;
    }

    static WorkshopEntry findWorkshopEntry(long publishedFileId) {
        List<WorkshopEntry> entries = getWorkshopEntries();
        for (int i = 0; i < entries.size(); i++) {
            WorkshopEntry entry = entries.get(i);
            if (entry.publishedFileId == publishedFileId) {
                return entry;
            }
        }
        return null;
    }

    static long createUgcDetailsQuery(long[] publishedFileIds, int count) {
        long handle = nextHandle();
        List<WorkshopEntry> results = new ArrayList<WorkshopEntry>();
        if (publishedFileIds != null) {
            int limit = Math.min(publishedFileIds.length, Math.max(0, count));
            for (int i = 0; i < limit; i++) {
                WorkshopEntry entry = findWorkshopEntry(publishedFileIds[i]);
                if (entry != null) {
                    results.add(entry);
                }
            }
        }
        UGC_QUERIES.put(handle, results);
        return handle;
    }

    static long createUgcAllSubscribedQuery() {
        long handle = nextHandle();
        UGC_QUERIES.put(handle, new ArrayList<WorkshopEntry>(getWorkshopEntries()));
        return handle;
    }

    static List<WorkshopEntry> getUgcQueryResults(long queryHandle) {
        return UGC_QUERIES.get(queryHandle);
    }

    static boolean releaseUgcQuery(long queryHandle) {
        return UGC_QUERIES.remove(queryHandle) != null;
    }

    static boolean populateItemInstallInfo(SteamUGC.ItemInstallInfo info, WorkshopEntry entry) {
        if (info == null || entry == null) {
            return false;
        }
        try {
            if (installInfoFolderField == null) {
                Field f = SteamUGC.ItemInstallInfo.class.getDeclaredField("folder");
                f.setAccessible(true);
                installInfoFolderField = f;
            }
            if (installInfoSizeField == null) {
                Field f = SteamUGC.ItemInstallInfo.class.getDeclaredField("sizeOnDisk");
                f.setAccessible(true);
                installInfoSizeField = f;
            }
            installInfoFolderField.set(info, entry.folder);
            int clampedSize = entry.sizeBytes > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) entry.sizeBytes;
            installInfoSizeField.setInt(info, clampedSize);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static File getWorkshopContentAppDir() {
        return new File(getStsRootDir(), "steamapps/workshop/content/" + getAppId());
    }

    private static List<WorkshopEntry> loadWorkshopEntries(String catalogProp) {
        Map<Long, WorkshopEntry> byId = new LinkedHashMap<Long, WorkshopEntry>();
        boolean hasAuthoritativeCatalog = false;
        if (!catalogProp.isEmpty()) {
            File catalogFile = new File(catalogProp);
            if (catalogFile.isFile()) {
                hasAuthoritativeCatalog = true;
                try {
                    List<String> lines = Files.readAllLines(catalogFile.toPath(), StandardCharsets.UTF_8);
                    for (int i = 0; i < lines.size(); i++) {
                        String line = lines.get(i);
                        if (line == null || line.isEmpty()) {
                            continue;
                        }
                        String[] cols = line.split("\t", -1);
                        if (cols.length < 5) {
                            continue;
                        }
                        try {
                            long id = Long.parseLong(decodeBase64(cols[0]));
                            String title = decodeBase64(cols[1]);
                            String folder = decodeBase64(cols[2]);
                            int updatedSec = (int) Math.max(0L, parseLong(decodeBase64(cols[3]), 0L));
                            String tags = decodeBase64(cols[4]);
                            long sizeBytes = cols.length >= 6
                                    ? parseLong(decodeBase64(cols[5]), -1L)
                                    : -1L;
                            File dir = new File(folder);
                            if (id > 0L && dir.isDirectory()) {
                                if (sizeBytes < 0L) {
                                    sizeBytes = measureDirSize(dir);
                                }
                                byId.put(id, new WorkshopEntry(id, title, dir.getAbsolutePath(), updatedSec, tags, sizeBytes));
                            }
                        } catch (IllegalArgumentException ignored) {
                        }
                    }
                } catch (IOException ignored) {
                }
            }
        }
        // Fallback when no launcher-synced workshop catalog file is present:
        // scan physical steamapps/workshop/content/<appId>/<id>/ directories.
        if (!hasAuthoritativeCatalog) {
            File contentAppDir = getWorkshopContentAppDir();
            File[] children = contentAppDir.isDirectory() ? contentAppDir.listFiles() : null;
            if (children != null) {
                for (int i = 0; i < children.length; i++) {
                    File child = children[i];
                    if (!child.isDirectory() || child.getName().startsWith(".")) {
                        continue;
                    }
                    long id = parseLong(child.getName(), -1L);
                    if (id > 0L && !byId.containsKey(id)) {
                        int updatedSec = (int) Math.max(0L, child.lastModified() / 1000L);
                        byId.put(id, new WorkshopEntry(
                                id,
                                "Workshop " + id,
                                child.getAbsolutePath(),
                                updatedSec,
                                "",
                                measureDirSize(child)
                        ));
                    }
                }
            }
        }
        List<WorkshopEntry> result = new ArrayList<WorkshopEntry>(byId.values());
        Collections.sort(result, new Comparator<WorkshopEntry>() {
            @Override
            public int compare(WorkshopEntry left, WorkshopEntry right) {
                return Long.compare(left.publishedFileId, right.publishedFileId);
            }
        });
        return Collections.unmodifiableList(result);
    }

    private static long measureDirSize(File root) {
        if (root == null || !root.isDirectory()) {
            return 0L;
        }
        long total = 0L;
        File[] children = root.listFiles();
        if (children == null) {
            return 0L;
        }
        for (int i = 0; i < children.length; i++) {
            File child = children[i];
            if (Files.isSymbolicLink(child.toPath())) {
                continue;
            }
            if (child.isDirectory()) {
                total += measureDirSize(child);
            } else if (child.isFile()) {
                total += Math.max(0L, child.length());
            }
        }
        return total;
    }

    // ---- Friends & Avatars (local snapshot + file-IPC on-demand avatar cache) ----

    private static File getFriendsCatalogFile() {
        String configured = trimOrEmpty(System.getProperty(PROP_FRIENDS_CATALOG));
        if (!configured.isEmpty()) {
            return new File(configured);
        }
        return new File(getStsRootDir(), ".steam_friends_catalog.tsv");
    }

    private static File getAvatarDir() {
        String configured = trimOrEmpty(System.getProperty(PROP_AVATAR_DIR));
        return configured.isEmpty() ? null : new File(configured);
    }

    private static File getAvatarRequestFile() {
        String configured = trimOrEmpty(System.getProperty(PROP_AVATAR_REQUEST_PATH));
        return configured.isEmpty() ? null : new File(configured);
    }

    private static void ensureFriendsLoaded() {
        File catalogFile = getFriendsCatalogFile();
        String sourceKey = catalogFile.getAbsolutePath();
        long ownerSteamId = getSteamId();
        boolean exists = catalogFile.isFile();
        long modified = exists ? catalogFile.lastModified() : -1L;
        long length = exists ? catalogFile.length() : -1L;
        if (cachedFriendsById != null
                && sourceKey.equals(cachedFriendsSourceKey)
                && ownerSteamId == cachedFriendsOwnerSteamId
                && modified == cachedFriendsLastModified
                && length == cachedFriendsLength) {
            return;
        }
        Map<Long, FriendEntry> loadedById = new LinkedHashMap<Long, FriendEntry>();
        if (exists) {
            try {
                List<String> lines = Files.readAllLines(catalogFile.toPath(), StandardCharsets.UTF_8);
                if (!lines.isEmpty()) {
                    String[] header = lines.get(0).split("\t", -1);
                    if (header.length >= 2 && FRIENDS_CATALOG_SCHEMA_PREFIX.equals(header[0])) {
                        long fileOwner = parseLong(header[1], 0L);
                        if (fileOwner == ownerSteamId && isValidSteamId(fileOwner)) {
                            for (int i = 1; i < lines.size(); i++) {
                                String line = lines.get(i);
                                if (line == null || line.isEmpty()) {
                                    continue;
                                }
                                String[] cols = line.split("\t", -1);
                                if (cols.length < 5) {
                                    continue;
                                }
                                try {
                                    long id = Long.parseLong(decodeBase64(cols[0]));
                                    int relationship = Math.max(0, parseInt(decodeBase64(cols[1]), 0));
                                    String name = decodeBase64(cols[2]);
                                    int state = Math.max(0, parseInt(decodeBase64(cols[3]), 0));
                                    String avatarHash = normalizeAvatarHashHex(decodeBase64(cols[4]));
                                    if (isValidSteamId(id)) {
                                        loadedById.put(id, new FriendEntry(id, relationship, name, state, avatarHash));
                                    }
                                } catch (IllegalArgumentException ignored) {
                                }
                            }
                        }
                    }
                }
            } catch (IOException ignored) {
            }
        }
        List<FriendEntry> sorted = new ArrayList<FriendEntry>(loadedById.values());
        Collections.sort(sorted, new Comparator<FriendEntry>() {
            @Override
            public int compare(FriendEntry left, FriendEntry right) {
                return Long.compare(left.steamId64, right.steamId64);
            }
        });
        cachedFriendsById = Collections.unmodifiableMap(loadedById);
        cachedFriendsList = Collections.unmodifiableList(sorted);
        cachedFriendsSourceKey = sourceKey;
        cachedFriendsOwnerSteamId = ownerSteamId;
        cachedFriendsLastModified = modified;
        cachedFriendsLength = length;
    }

    private static int relationshipToFriendFlag(int relationship) {
        switch (relationship) {
            case 1: return FRIEND_FLAG_BLOCKED;
            case 2: return FRIEND_FLAG_FRIENDSHIP_REQUESTED;
            case 3: return FRIEND_FLAG_IMMEDIATE;
            case 4: return FRIEND_FLAG_REQUESTING_FRIENDSHIP;
            case 5: return FRIEND_FLAG_IGNORED;
            case 6: return FRIEND_FLAG_IGNORED_FRIEND;
            default: return 0;
        }
    }

    static int getFriendCount(int friendFlags) {
        if (friendFlags == 0) return 0;
        ensureFriendsLoaded();
        List<FriendEntry> friends = cachedFriendsList;
        if (friends == null || friends.isEmpty()) return 0;
        long selfId = getSteamId();
        int count = 0;
        for (int i = 0; i < friends.size(); i++) {
            FriendEntry entry = friends.get(i);
            if (entry.steamId64 != selfId && (relationshipToFriendFlag(entry.relationship) & friendFlags) != 0) {
                count++;
            }
        }
        return count;
    }

    static long getFriendByIndex(int index, int friendFlags) {
        if (index < 0 || friendFlags == 0) return 0L;
        ensureFriendsLoaded();
        List<FriendEntry> friends = cachedFriendsList;
        if (friends == null || friends.isEmpty()) return 0L;
        long selfId = getSteamId();
        int matched = 0;
        for (int i = 0; i < friends.size(); i++) {
            FriendEntry entry = friends.get(i);
            if (entry.steamId64 != selfId && (relationshipToFriendFlag(entry.relationship) & friendFlags) != 0) {
                if (matched == index) {
                    return entry.steamId64;
                }
                matched++;
            }
        }
        return 0L;
    }

    static int getFriendRelationship(long steamId) {
        if (steamId == getSteamId()) return 0;
        ensureFriendsLoaded();
        Map<Long, FriendEntry> map = cachedFriendsById;
        FriendEntry entry = map == null ? null : map.get(steamId);
        if (entry == null) return 0;
        return entry.relationship <= 6 ? entry.relationship : 0;
    }

    static int getFriendPersonaState(long steamId) {
        if (steamId == getSteamId()) return 1;
        ensureFriendsLoaded();
        Map<Long, FriendEntry> map = cachedFriendsById;
        FriendEntry entry = map == null ? null : map.get(steamId);
        if (entry == null) return 0;
        return entry.personaState <= 7 ? entry.personaState : 0;
    }

    static String getFriendPersonaName(long steamId) {
        if (steamId == getSteamId()) return getPersonaName();
        ensureFriendsLoaded();
        Map<Long, FriendEntry> map = cachedFriendsById;
        FriendEntry entry = map == null ? null : map.get(steamId);
        if (entry != null && !entry.personaName.isEmpty()) {
            return entry.personaName;
        }
        synchronized (STATE_LOCK) {
            String resolved = RESOLVED_PERSONA_NAMES.get(steamId);
            if (resolved != null && !resolved.isEmpty()) {
                return resolved;
            }
        }
        return entry == null ? "" : entry.personaName;
    }

    private static void cacheResolvedPersonaName(long steamId64, String personaName) {
        if (!isValidSteamId(steamId64) || personaName == null) return;
        String trimmed = personaName.trim();
        if (trimmed.isEmpty()) return;
        synchronized (STATE_LOCK) {
            RESOLVED_PERSONA_NAMES.put(steamId64, trimmed);
        }
    }

    static boolean requestUserInformation(long steamId, boolean requireNameOnly) {
        if (steamId == getSteamId()) return false;
        ensureFriendsLoaded();
        Map<Long, FriendEntry> map = cachedFriendsById;
        FriendEntry entry = map == null ? null : map.get(steamId);
        if (entry != null && !requireNameOnly && !entry.avatarHashHex.isEmpty()) {
            getFriendAvatar(steamId, "large");
        }
        return false;
    }

    static int getFriendAvatar(long steamId, String size) {
        if (size == null || (!"small".equals(size) && !"medium".equals(size) && !"large".equals(size))) {
            return 0;
        }
        ensureFriendsLoaded();
        Map<Long, FriendEntry> map = cachedFriendsById;
        FriendEntry entry = map == null ? null : map.get(steamId);
        if (entry == null || entry.avatarHashHex.isEmpty()) {
            return 0;
        }
        File avatarDir = getAvatarDir();
        if (avatarDir == null) {
            return 0;
        }
        String cacheKey = entry.avatarHashHex + "_" + size;
        File rgbaFile = new File(avatarDir, cacheKey + ".rgba");
        int loadedHandle = tryLoadAvatarHandle(cacheKey, rgbaFile);
        if (loadedHandle > 0) {
            return loadedHandle;
        }
        File requestFile = getAvatarRequestFile();
        if (requestFile == null) {
            return 0;
        }
        String pendingKey = steamId + ":" + size + ":" + entry.avatarHashHex;
        List<PendingAvatarRequest> snapshotToWrite = null;
        long now = System.currentTimeMillis();
        synchronized (STATE_LOCK) {
            if (PENDING_AVATAR_REQUESTS.containsKey(pendingKey)) {
                return -1;
            }
            Long timedOutAt = TIMED_OUT_AVATAR_REQUESTS.get(pendingKey);
            if (timedOutAt != null && now - timedOutAt.longValue() < AVATAR_RETRY_COOLDOWN_MS) {
                return 0;
            }
            if (PENDING_AVATAR_REQUESTS.size() >= MAX_PENDING_AVATAR_REQUESTS) {
                return 0;
            }
            PENDING_AVATAR_REQUESTS.put(pendingKey, new PendingAvatarRequest(steamId, size, entry.avatarHashHex, now));
            lastAvatarPollMs = 0L;
            snapshotToWrite = new ArrayList<PendingAvatarRequest>(PENDING_AVATAR_REQUESTS.values());
        }
        writeAvatarRequestsFile(requestFile, snapshotToWrite);
        return -1;
    }

    private static int tryLoadAvatarHandle(String cacheKey, File rgbaFile) {
        Integer existingHandle = AVATAR_HANDLE_BY_KEY.get(cacheKey);
        if (existingHandle != null) {
            AvatarHandleEntry existing = AVATAR_BY_HANDLE.get(existingHandle);
            if (existing != null && existing.file.isFile()) {
                return existingHandle.intValue();
            }
        }
        int[] dims = readAvatarRgbaHeader(rgbaFile);
        if (dims == null) {
            return 0;
        }
        synchronized (STATE_LOCK) {
            Integer raced = AVATAR_HANDLE_BY_KEY.get(cacheKey);
            if (raced != null) {
                AvatarHandleEntry entry = AVATAR_BY_HANDLE.get(raced);
                if (entry != null && entry.file.isFile()) {
                    return raced.intValue();
                }
            }
            int handle = IMAGE_HANDLE_SEQ.incrementAndGet();
            AvatarHandleEntry created = new AvatarHandleEntry(handle, dims[0], dims[1], rgbaFile);
            AVATAR_BY_HANDLE.put(handle, created);
            AVATAR_HANDLE_BY_KEY.put(cacheKey, handle);
            return handle;
        }
    }

    private static void pollPendingAvatarRequests() {
        File avatarDir = getAvatarDir();
        if (avatarDir == null) return;
        List<PendingAvatarRequest> snapshot;
        long now = System.currentTimeMillis();
        synchronized (STATE_LOCK) {
            if (PENDING_AVATAR_REQUESTS.isEmpty()) {
                return;
            }
            if (now - lastAvatarPollMs < AVATAR_POLL_INTERVAL_MS) {
                return;
            }
            lastAvatarPollMs = now;
            snapshot = new ArrayList<PendingAvatarRequest>(PENDING_AVATAR_REQUESTS.values());
        }
        List<AvatarReadyNotification> ready = null;
        for (int i = 0; i < snapshot.size(); i++) {
            PendingAvatarRequest req = snapshot.get(i);
            String pendingKey = req.steamId64 + ":" + req.size + ":" + req.avatarHashHex;
            String cacheKey = req.avatarHashHex + "_" + req.size;
            File rgbaFile = new File(avatarDir, cacheKey + ".rgba");
            int handle = tryLoadAvatarHandle(cacheKey, rgbaFile);
            if (handle > 0) {
                AvatarHandleEntry entry = AVATAR_BY_HANDLE.get(handle);
                synchronized (STATE_LOCK) {
                    PENDING_AVATAR_REQUESTS.remove(pendingKey);
                    TIMED_OUT_AVATAR_REQUESTS.remove(pendingKey);
                }
                if (entry != null) {
                    if (ready == null) {
                        ready = new ArrayList<AvatarReadyNotification>();
                    }
                    ready.add(new AvatarReadyNotification(req.steamId64, handle, entry.width, entry.height));
                }
            } else if (now - req.requestedAtMs >= AVATAR_PENDING_TIMEOUT_MS) {
                synchronized (STATE_LOCK) {
                    PENDING_AVATAR_REQUESTS.remove(pendingKey);
                    TIMED_OUT_AVATAR_REQUESTS.put(pendingKey, now);
                }
            }
        }
        if (ready != null && !ready.isEmpty()) {
            List<SteamFriendsCallbackAdapter> adapters = FRIENDS_ADAPTERS;
            for (int i = 0; i < ready.size(); i++) {
                AvatarReadyNotification item = ready.get(i);
                for (int j = 0; j < adapters.size(); j++) {
                    try {
                        adapters.get(j).onAvatarImageLoaded(item.steamId64, item.handle, item.width, item.height);
                    } catch (Throwable error) {
                        System.err.println("[AmethystSteam] Avatar callback error: " + error);
                    }
                }
            }
        }
    }

    private static final class AvatarReadyNotification {
        final long steamId64;
        final int handle;
        final int width;
        final int height;

        AvatarReadyNotification(long steamId64, int handle, int width, int height) {
            this.steamId64 = steamId64;
            this.handle = handle;
            this.width = width;
            this.height = height;
        }
    }

    private static void writeAvatarRequestsFile(File requestFile, List<PendingAvatarRequest> requests) {
        StringBuilder sb = new StringBuilder();
        sb.append("#seq=").append(AVATAR_REQUEST_SEQ.incrementAndGet()).append('\n');
        for (int i = 0; i < requests.size(); i++) {
            PendingAvatarRequest req = requests.get(i);
            sb.append(req.steamId64).append('\t').append(req.size).append('\t').append(req.avatarHashHex).append('\n');
        }
        writeTextAtomically(requestFile, sb.toString());
    }

    static int getImageWidth(int image) {
        AvatarHandleEntry entry = AVATAR_BY_HANDLE.get(image);
        return entry == null ? 0 : entry.width;
    }

    static int getImageHeight(int image) {
        AvatarHandleEntry entry = AVATAR_BY_HANDLE.get(image);
        return entry == null ? 0 : entry.height;
    }

    static boolean getImageSize(int image, int[] size) {
        if (size == null || size.length < 2) return false;
        AvatarHandleEntry entry = AVATAR_BY_HANDLE.get(image);
        if (entry == null) return false;
        size[0] = entry.width;
        size[1] = entry.height;
        return true;
    }

    static boolean getImageRGBA(int image, ByteBuffer dest, int offset, int size) {
        if (dest == null || offset < 0 || size <= 0) return false;
        AvatarHandleEntry entry = AVATAR_BY_HANDLE.get(image);
        if (entry == null || !entry.file.isFile()) return false;
        int expectedBytes = entry.width * entry.height * 4;
        if (expectedBytes <= 0 || size < expectedBytes || offset + expectedBytes > dest.capacity()) {
            return false;
        }
        try {
            byte[] raw = Files.readAllBytes(entry.file.toPath());
            if (raw.length != AVATAR_RGBA_HEADER_BYTES + expectedBytes) {
                return false;
            }
            ByteBuffer header = ByteBuffer.wrap(raw, 0, AVATAR_RGBA_HEADER_BYTES).order(ByteOrder.BIG_ENDIAN);
            int magic = header.getInt();
            int width = header.getInt();
            int height = header.getInt();
            if (magic != AVATAR_RGBA_MAGIC || width != entry.width || height != entry.height) {
                return false;
            }
            // Write via duplicate() to preserve caller ByteBuffer position/limit just like JNI GetDirectBufferAddress.
            ByteBuffer dup = dest.duplicate();
            dup.position(offset);
            dup.limit(offset + expectedBytes);
            dup.put(raw, AVATAR_RGBA_HEADER_BYTES, expectedBytes);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    private static int[] readAvatarRgbaHeader(File file) {
        if (file == null || !file.isFile()) return null;
        long length = file.length();
        if (length < AVATAR_RGBA_HEADER_BYTES) return null;
        byte[] header = new byte[AVATAR_RGBA_HEADER_BYTES];
        try (FileInputStream input = new FileInputStream(file)) {
            int offset = 0;
            while (offset < header.length) {
                int read = input.read(header, offset, header.length - offset);
                if (read <= 0) return null;
                offset += read;
            }
        } catch (IOException ignored) {
            return null;
        }
        ByteBuffer buf = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN);
        int magic = buf.getInt();
        int width = buf.getInt();
        int height = buf.getInt();
        if (magic != AVATAR_RGBA_MAGIC
                || width <= 0 || width > MAX_AVATAR_DIMENSION
                || height <= 0 || height > MAX_AVATAR_DIMENSION) {
            return null;
        }
        long expectedLength = AVATAR_RGBA_HEADER_BYTES + ((long) width) * ((long) height) * 4L;
        if (length != expectedLength) {
            return null;
        }
        return new int[]{width, height};
    }

    private static String normalizeAvatarHashHex(String raw) {
        if (raw == null) return "";
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (normalized.length() != 40 || ZERO_AVATAR_HASH.equals(normalized)) {
            return "";
        }
        for (int i = 0; i < 40; i++) {
            char c = normalized.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hex) return "";
        }
        return normalized;
    }

    // ---- Stats & Achievements ----

    private static File getStatsFile() {
        return new File(getStsRootDir(), ".steam_emu_stats.properties");
    }

    private static void ensureStatsLoaded() {
        File file = getStatsFile();
        String path = file.getAbsolutePath();
        synchronized (STATE_LOCK) {
            if (statsLoaded && path.equals(statsLoadedPath)) {
                return;
            }
            INT_STATS.clear();
            FLOAT_STATS.clear();
            ACHIEVEMENTS.clear();
            statsLoaded = true;
            statsLoadedPath = path;
            if (!file.isFile()) {
                return;
            }
            Properties props = new Properties();
            try (InputStreamReader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
                props.load(reader);
                for (String key : props.stringPropertyNames()) {
                    String value = props.getProperty(key, "");
                    if (key.startsWith("i.")) {
                        INT_STATS.put(key.substring(2), parseInt(value, 0));
                    } else if (key.startsWith("f.")) {
                        try {
                            FLOAT_STATS.put(key.substring(2), Float.parseFloat(value));
                        } catch (NumberFormatException ignored) {
                        }
                    } else if (key.startsWith("a.")) {
                        ACHIEVEMENTS.put(key.substring(2), Boolean.parseBoolean(value));
                    }
                }
            } catch (IOException ignored) {
            }
        }
    }

    static boolean requestCurrentStats() {
        ensureStatsLoaded();
        if (isUserStatsIpcConfigured()) {
            if (submitGetUserStatsIpcRequest(true)) {
                return true;
            }
        }
        enqueueUserStatsReceivedCallback(getAppId(), getSteamId(), STEAM_RESULT_OK);
        return true;
    }

    static boolean getStatInt(String name, int[] value) {
        if (name == null || value == null || value.length == 0) return false;
        ensureStatsLoaded();
        synchronized (STATE_LOCK) {
            Integer stored = INT_STATS.get(name);
            if (stored == null) return false;
            value[0] = stored.intValue();
            return true;
        }
    }

    static boolean setStatInt(String name, int value) {
        if (name == null || name.isEmpty()) return false;
        ensureStatsLoaded();
        synchronized (STATE_LOCK) {
            INT_STATS.put(name, value);
            DIRTY_INT_STATS.put(name, value);
            lastStatDirtyAtMs = System.currentTimeMillis();
            return true;
        }
    }

    static boolean getStatFloat(String name, float[] value) {
        if (name == null || value == null || value.length == 0) return false;
        ensureStatsLoaded();
        synchronized (STATE_LOCK) {
            Float stored = FLOAT_STATS.get(name);
            if (stored == null) return false;
            value[0] = stored.floatValue();
            return true;
        }
    }

    static boolean setStatFloat(String name, float value) {
        if (name == null || name.isEmpty()) return false;
        ensureStatsLoaded();
        synchronized (STATE_LOCK) {
            FLOAT_STATS.put(name, value);
            DIRTY_FLOAT_STATS.put(name, value);
            lastStatDirtyAtMs = System.currentTimeMillis();
            return true;
        }
    }

    static boolean getAchievement(String name, boolean[] achieved) {
        if (name == null || achieved == null || achieved.length == 0) return false;
        ensureStatsLoaded();
        synchronized (STATE_LOCK) {
            Boolean stored = ACHIEVEMENTS.get(name);
            achieved[0] = stored != null && stored.booleanValue();
            return true;
        }
    }

    static boolean setAchievement(String name) {
        if (name == null || name.isEmpty()) return false;
        ensureStatsLoaded();
        synchronized (STATE_LOCK) {
            Boolean prev = ACHIEVEMENTS.put(name, Boolean.TRUE);
            if (prev == null || !prev.booleanValue()) {
                PENDING_ACHIEVEMENT_CALLBACKS.add(name);
            }
            return true;
        }
    }

    static boolean clearAchievement(String name) {
        if (name == null || name.isEmpty()) return false;
        ensureStatsLoaded();
        synchronized (STATE_LOCK) {
            ACHIEVEMENTS.put(name, Boolean.FALSE);
            return true;
        }
    }

    static boolean resetAllStats(boolean achievementsToo) {
        ensureStatsLoaded();
        synchronized (STATE_LOCK) {
            INT_STATS.clear();
            FLOAT_STATS.clear();
            DIRTY_INT_STATS.clear();
            DIRTY_FLOAT_STATS.clear();
            if (achievementsToo) {
                ACHIEVEMENTS.clear();
            }
            PENDING_ACHIEVEMENT_CALLBACKS.clear();
        }
        return storeStats();
    }

    static int getNumAchievements() {
        ensureStatsLoaded();
        synchronized (STATE_LOCK) {
            return ACHIEVEMENTS.size();
        }
    }

    static String getAchievementName(int index) {
        ensureStatsLoaded();
        synchronized (STATE_LOCK) {
            if (index < 0 || index >= ACHIEVEMENTS.size()) return "";
            int i = 0;
            for (String key : ACHIEVEMENTS.keySet()) {
                if (i == index) return key;
                i++;
            }
            return "";
        }
    }

    static boolean storeStats() {
        ensureStatsLoaded();
        final List<String> newlyUnlocked;
        final List<String> allUnlocked;
        final Map<String, Integer> dirtyInts;
        final Map<String, Float> dirtyFloats;
        Properties props = new Properties();
        synchronized (STATE_LOCK) {
            populateStatsPropertiesLocked(props);
            allUnlocked = new ArrayList<String>();
            for (Map.Entry<String, Boolean> entry : ACHIEVEMENTS.entrySet()) {
                if (Boolean.TRUE.equals(entry.getValue())) {
                    allUnlocked.add(entry.getKey());
                }
            }
            newlyUnlocked = new ArrayList<String>(PENDING_ACHIEVEMENT_CALLBACKS);
            PENDING_ACHIEVEMENT_CALLBACKS.clear();
            dirtyInts = new LinkedHashMap<String, Integer>(DIRTY_INT_STATS);
            dirtyFloats = new LinkedHashMap<String, Float>(DIRTY_FLOAT_STATS);
            DIRTY_INT_STATS.clear();
            DIRTY_FLOAT_STATS.clear();
            lastStatDirtyAtMs = 0L;
        }

        writeStatsPropertiesFile(props);

        // In vanilla mode AchievementBridge (from amethyst-runtime-compat) is not loaded;
        // forward achievement sync requests directly via the same launcher IPC file.
        if (isVanillaBridgeMode() && !newlyUnlocked.isEmpty()) {
            writeVanillaAchievementSyncRequest(allUnlocked);
        }

        final long gameId = getAppId();
        boolean dispatchedRemoteStore = false;
        if (isUserStatsIpcConfigured()
                && isLeaderboardUploadEnabled()
                && (!dirtyInts.isEmpty() || !dirtyFloats.isEmpty())) {
            dispatchedRemoteStore = submitStoreUserStatsIpcRequest(dirtyInts, dirtyFloats, true);
        }

        if (!newlyUnlocked.isEmpty() || !dispatchedRemoteStore) {
            final boolean emitStoredNow = !dispatchedRemoteStore;
            enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    List<SteamUserStatsCallbackAdapter> adapters = getUserStatsAdapters();
                    for (int i = 0; i < adapters.size(); i++) {
                        SteamUserStatsCallbackAdapter adapter = adapters.get(i);
                        for (int j = 0; j < newlyUnlocked.size(); j++) {
                            adapter.onUserAchievementStored(gameId, false, newlyUnlocked.get(j), 0, 0);
                        }
                        if (emitStoredNow) {
                            adapter.onUserStatsStored(gameId, STEAM_RESULT_OK);
                        }
                    }
                }
            });
        }
        return true;
    }

    private static void populateStatsPropertiesLocked(Properties props) {
        for (Map.Entry<String, Integer> entry : INT_STATS.entrySet()) {
            props.setProperty("i." + entry.getKey(), Integer.toString(entry.getValue()));
        }
        for (Map.Entry<String, Float> entry : FLOAT_STATS.entrySet()) {
            props.setProperty("f." + entry.getKey(), Float.toString(entry.getValue()));
        }
        for (Map.Entry<String, Boolean> entry : ACHIEVEMENTS.entrySet()) {
            props.setProperty("a." + entry.getKey(), Boolean.toString(entry.getValue()));
        }
    }

    private static void writeStatsPropertiesFile(Properties props) {
        File target = getStatsFile();
        try {
            File parent = target.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            File temp = new File(target.getPath() + ".tmp");
            try (OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(temp), StandardCharsets.UTF_8)) {
                props.store(writer, "Amethyst Steam Emulation Stats");
            }
            moveAtomically(temp, target);
        } catch (IOException ignored) {
        }
    }

    private static void flushDirtyUserStatsIfDue(boolean force) {
        if (!isUserStatsIpcConfigured()) {
            return;
        }
        long now = System.currentTimeMillis();
        long debounceMs = userStatsAutoFlushDebounceMsOverride >= 0L
                ? userStatsAutoFlushDebounceMsOverride
                : USERSTATS_AUTO_FLUSH_DEBOUNCE_MS;
        Map<String, Integer> dirtyInts;
        Map<String, Float> dirtyFloats;
        Properties props = null;
        synchronized (STATE_LOCK) {
            if (DIRTY_INT_STATS.isEmpty() && DIRTY_FLOAT_STATS.isEmpty()) {
                return;
            }
            if (!force && now - lastStatDirtyAtMs < debounceMs) {
                return;
            }
            dirtyInts = new LinkedHashMap<String, Integer>(DIRTY_INT_STATS);
            dirtyFloats = new LinkedHashMap<String, Float>(DIRTY_FLOAT_STATS);
            DIRTY_INT_STATS.clear();
            DIRTY_FLOAT_STATS.clear();
            lastStatDirtyAtMs = 0L;
            props = new Properties();
            populateStatsPropertiesLocked(props);
        }
        writeStatsPropertiesFile(props);
        if (isLeaderboardUploadEnabled()) {
            submitStoreUserStatsIpcRequest(dirtyInts, dirtyFloats, false);
        }
    }

    static long getOrCreateLeaderboardHandle(String name) {
        String key = name == null ? "" : name;
        Long existing = LEADERBOARD_HANDLES.get(key);
        if (existing != null) {
            return existing.longValue();
        }
        long created = nextHandle();
        Long raced = LEADERBOARD_HANDLES.putIfAbsent(key, created);
        if (raced != null) {
            return raced.longValue();
        }
        LEADERBOARDS_BY_HANDLE.put(created, new LeaderboardMeta(created, key, 0, 2, 1, System.currentTimeMillis()));
        return created;
    }

    static String getLeaderboardName(long handle) {
        LeaderboardMeta meta = LEADERBOARDS_BY_HANDLE.get(handle);
        return meta == null ? "" : meta.name;
    }

    static int getLeaderboardEntryCount(long handle) {
        LeaderboardMeta meta = LEADERBOARDS_BY_HANDLE.get(handle);
        return meta == null ? 0 : meta.entryCount;
    }

    static int getLeaderboardSortMethod(long handle) {
        LeaderboardMeta meta = LEADERBOARDS_BY_HANDLE.get(handle);
        return meta == null ? 2 : meta.sortMethod;
    }

    static int getLeaderboardDisplayType(long handle) {
        LeaderboardMeta meta = LEADERBOARDS_BY_HANDLE.get(handle);
        return meta == null ? 1 : meta.displayType;
    }

    private static File getUserStatsRequestFile() {
        String configured = trimOrEmpty(System.getProperty(PROP_USERSTATS_REQUEST_PATH));
        return configured.isEmpty() ? null : new File(configured);
    }

    private static File getUserStatsResponseDir() {
        String configured = trimOrEmpty(System.getProperty(PROP_USERSTATS_RESPONSE_DIR));
        return configured.isEmpty() ? null : new File(configured);
    }

    private static boolean isUserStatsIpcConfigured() {
        return getUserStatsRequestFile() != null && getUserStatsResponseDir() != null;
    }

    static boolean isLeaderboardUploadEnabled() {
        return Boolean.parseBoolean(trimOrEmpty(System.getProperty(PROP_LEADERBOARD_UPLOAD_ENABLED)));
    }

    static long findLeaderboard(long callback, String leaderboardName) {
        return findLeaderboardInternal(callback, leaderboardName, false, 0, 0);
    }

    static long findOrCreateLeaderboard(long callback, String leaderboardName, int sortMethod, int displayType) {
        return findLeaderboardInternal(callback, leaderboardName, true, sortMethod, displayType);
    }

    private static long findLeaderboardInternal(
            long callback,
            String leaderboardName,
            boolean createIfNotFound,
            int sortMethod,
            int displayType
    ) {
        final String trimmedName = trimOrEmpty(leaderboardName);
        if (trimmedName.isEmpty()) {
            enqueueLeaderboardFindCallback(callback, 0L, false);
            return nextHandle();
        }
        if (!isUserStatsIpcConfigured()) {
            long syntheticHandle = getOrCreateLeaderboardHandle(trimmedName);
            enqueueLeaderboardFindCallback(callback, syntheticHandle, true);
            return nextHandle();
        }
        Long cachedHandle = LEADERBOARD_HANDLES.get(trimmedName);
        if (cachedHandle != null) {
            LeaderboardMeta cachedMeta = LEADERBOARDS_BY_HANDLE.get(cachedHandle);
            if (cachedMeta != null && System.currentTimeMillis() - cachedMeta.fetchedAtMs < LEADERBOARD_META_TTL_MS) {
                enqueueLeaderboardFindCallback(callback, cachedMeta.handle, true);
                return nextHandle();
            }
        }
        long reqId = USERSTATS_REQUEST_SEQ.incrementAndGet();
        String wire = reqId + "\t" + OP_FIND_LB + "\t" + getAppId() + "\t"
                + encodeBase64(trimmedName) + "\t" + (createIfNotFound ? "1" : "0") + "\t"
                + sortMethod + "\t" + displayType;
        if (!submitUserStatsIpcRequest(reqId, callback, OP_FIND_LB, wire, 0L, 0, false)) {
            enqueueLeaderboardFindCallback(callback, 0L, false);
        }
        return nextHandle();
    }

    static long downloadLeaderboardEntries(
            long callback,
            long leaderboard,
            int leaderboardDataRequest,
            int rangeStart,
            int rangeEnd
    ) {
        return downloadLeaderboardEntriesInternal(callback, leaderboard, leaderboardDataRequest, rangeStart, rangeEnd, null, 0);
    }

    static long downloadLeaderboardEntriesForUsers(long callback, long leaderboard, long[] users, int count) {
        return downloadLeaderboardEntriesInternal(callback, leaderboard, 3, 0, 0, users, count);
    }

    private static long downloadLeaderboardEntriesInternal(
            long callback,
            final long leaderboard,
            int dataRequest,
            int rangeStart,
            int rangeEnd,
            long[] users,
            int count
    ) {
        if (!isUserStatsIpcConfigured()) {
            final long entriesHandle = nextHandle();
            enqueueLeaderboardEntriesCallback(callback, leaderboard, entriesHandle, 0);
            return nextHandle();
        }
        if (leaderboard <= 0L) {
            enqueueLeaderboardEntriesCallback(callback, leaderboard, 0L, 0);
            return nextHandle();
        }
        StringBuilder userIdsCsv = new StringBuilder();
        if (users != null && count > 0) {
            int limit = Math.min(Math.min(users.length, count), MAX_LEADERBOARD_USERS_PER_QUERY);
            for (int i = 0; i < limit; i++) {
                if (isValidSteamId(users[i])) {
                    if (userIdsCsv.length() > 0) userIdsCsv.append(',');
                    userIdsCsv.append(users[i]);
                }
            }
        }
        long reqId = USERSTATS_REQUEST_SEQ.incrementAndGet();
        String wire = reqId + "\t" + OP_GET_LB_ENTRIES + "\t" + getAppId() + "\t"
                + leaderboard + "\t" + dataRequest + "\t" + rangeStart + "\t" + rangeEnd + "\t"
                + userIdsCsv.toString();
        if (!submitUserStatsIpcRequest(reqId, callback, OP_GET_LB_ENTRIES, wire, leaderboard, 0, false)) {
            enqueueLeaderboardEntriesCallback(callback, leaderboard, 0L, 0);
        }
        return nextHandle();
    }

    static boolean getDownloadedLeaderboardEntry(
            long leaderboardEntries,
            int index,
            SteamLeaderboardEntry entry,
            int[] details,
            int detailsMax
    ) {
        if (leaderboardEntries <= 0L || index < 0 || entry == null) {
            return false;
        }
        LeaderboardEntryData item;
        synchronized (STATE_LOCK) {
            List<LeaderboardEntryData> entries = LEADERBOARD_ENTRIES_BY_HANDLE.get(leaderboardEntries);
            if (entries == null || index >= entries.size()) {
                return false;
            }
            item = entries.get(index);
        }
        entry.steamIDUser = item.steamId64;
        entry.globalRank = item.globalRank;
        entry.score = item.score;
        int availDetails = item.details.length;
        entry.details = availDetails;
        if (details != null && detailsMax > 0 && availDetails > 0) {
            int toCopy = Math.min(Math.min(details.length, detailsMax), availDetails);
            System.arraycopy(item.details, 0, details, 0, toCopy);
        }
        return true;
    }

    static long requestGlobalStats(long callback, int historyDays) {
        if (!isUserStatsIpcConfigured()) {
            enqueueGlobalStatsCallback(callback, getAppId(), STEAM_RESULT_OK);
            return nextHandle();
        }
        int clampedDays = Math.max(0, Math.min(60, historyDays));
        long reqId = USERSTATS_REQUEST_SEQ.incrementAndGet();
        String wire = reqId + "\t" + OP_GLOBAL_STATS + "\t" + getAppId() + "\t" + clampedDays;
        if (!submitUserStatsIpcRequest(reqId, callback, OP_GLOBAL_STATS, wire, 0L, 0, false)) {
            enqueueGlobalStatsCallback(callback, getAppId(), STEAM_RESULT_FAIL);
        }
        return nextHandle();
    }

    static boolean getGlobalStatLong(String name, long[] value) {
        if (value != null && value.length > 0) {
            value[0] = 0L;
        }
        GlobalStatEntry entry = findGlobalStat(name);
        if (entry == null || value == null || value.length == 0) {
            return false;
        }
        value[0] = entry.isDouble ? (long) entry.doubleTotal : entry.longTotal;
        return true;
    }

    static boolean getGlobalStatDouble(String name, double[] value) {
        if (value != null && value.length > 0) {
            value[0] = 0.0;
        }
        GlobalStatEntry entry = findGlobalStat(name);
        if (entry == null || value == null || value.length == 0) {
            return false;
        }
        value[0] = entry.isDouble ? entry.doubleTotal : (double) entry.longTotal;
        return true;
    }

    static int getGlobalStatHistoryLong(String name, long[] data, int count) {
        GlobalStatEntry entry = findGlobalStat(name);
        if (entry == null || data == null || count <= 0) {
            return 0;
        }
        int available = entry.isDouble ? entry.doubleHistory.length : entry.longHistory.length;
        int n = Math.min(Math.min(data.length, count), available);
        for (int i = 0; i < n; i++) {
            data[i] = entry.isDouble ? (long) entry.doubleHistory[i] : entry.longHistory[i];
        }
        return n;
    }

    static int getGlobalStatHistoryDouble(String name, double[] data, int count) {
        GlobalStatEntry entry = findGlobalStat(name);
        if (entry == null || data == null || count <= 0) {
            return 0;
        }
        int available = entry.isDouble ? entry.doubleHistory.length : entry.longHistory.length;
        int n = Math.min(Math.min(data.length, count), available);
        for (int i = 0; i < n; i++) {
            data[i] = entry.isDouble ? entry.doubleHistory[i] : (double) entry.longHistory[i];
        }
        return n;
    }

    static long uploadLeaderboardScore(
            long callback,
            long leaderboard,
            int method,
            int score,
            int[] scoreDetails,
            int scoreDetailsCount
    ) {
        if (!isUserStatsIpcConfigured() || !isLeaderboardUploadEnabled()) {
            enqueueLeaderboardUploadCallback(callback, true, leaderboard, score, true, 1, 0);
            return nextHandle();
        }
        if (leaderboard <= 0L) {
            enqueueLeaderboardUploadCallback(callback, false, leaderboard, score, false, 0, 0);
            return nextHandle();
        }
        String b64Details = encodeLittleEndianIntArrayBase64(scoreDetails, scoreDetailsCount);
        long reqId = USERSTATS_REQUEST_SEQ.incrementAndGet();
        String wire = reqId + "\t" + OP_UPLOAD_LB_SCORE + "\t" + getAppId() + "\t"
                + leaderboard + "\t" + method + "\t" + score + "\t" + b64Details;
        if (!submitUserStatsIpcRequest(reqId, callback, OP_UPLOAD_LB_SCORE, wire, leaderboard, score, false)) {
            enqueueLeaderboardUploadCallback(callback, false, leaderboard, score, false, 0, 0);
        }
        return nextHandle();
    }

    private static boolean submitGetUserStatsIpcRequest(boolean notifyAllAdapters) {
        long reqId = USERSTATS_REQUEST_SEQ.incrementAndGet();
        String wire = reqId + "\t" + OP_GET_USER_STATS + "\t" + getAppId();
        return submitUserStatsIpcRequest(reqId, 0L, OP_GET_USER_STATS, wire, 0L, 0, notifyAllAdapters);
    }

    private static boolean submitStoreUserStatsIpcRequest(
            Map<String, Integer> dirtyInts,
            Map<String, Float> dirtyFloats,
            boolean notifyAllAdapters
    ) {
        StringBuilder entries = new StringBuilder();
        for (Map.Entry<String, Integer> entry : dirtyInts.entrySet()) {
            String key = entry.getKey();
            Integer val = entry.getValue();
            if (key == null || key.isEmpty() || val == null) continue;
            if (entries.length() > 0) entries.append(',');
            entries.append(encodeBase64(key)).append(":I:").append(val.intValue());
        }
        for (Map.Entry<String, Float> entry : dirtyFloats.entrySet()) {
            String key = entry.getKey();
            Float val = entry.getValue();
            if (key == null || key.isEmpty() || val == null) continue;
            if (entries.length() > 0) entries.append(',');
            entries.append(encodeBase64(key)).append(":F:").append(Float.floatToRawIntBits(val.floatValue()));
        }
        if (entries.length() == 0) {
            return false;
        }
        long reqId = USERSTATS_REQUEST_SEQ.incrementAndGet();
        String wire = reqId + "\t" + OP_STORE_USER_STATS + "\t" + getAppId() + "\t" + entries.toString();
        return submitUserStatsIpcRequest(reqId, 0L, OP_STORE_USER_STATS, wire, 0L, 0, notifyAllAdapters);
    }

    static long getNumberOfCurrentPlayers(long callback) {
        if (!isUserStatsIpcConfigured()) {
            enqueueCurrentPlayersCallback(callback, true, 1);
            return nextHandle();
        }
        long reqId = USERSTATS_REQUEST_SEQ.incrementAndGet();
        String wire = reqId + "\t" + OP_CURRENT_PLAYERS + "\t" + getAppId();
        if (!submitUserStatsIpcRequest(reqId, callback, OP_CURRENT_PLAYERS, wire, 0L, 0, false)) {
            enqueueCurrentPlayersCallback(callback, false, 0);
        }
        return nextHandle();
    }

    private static GlobalStatEntry findGlobalStat(String name) {
        if (name == null || name.isEmpty()) return null;
        GlobalStatEntry exact = GLOBAL_STATS_BY_NAME.get(name);
        if (exact != null) return exact;
        return GLOBAL_STATS_BY_LOWER_NAME.get(name.toLowerCase(Locale.ROOT));
    }

    private static boolean submitUserStatsIpcRequest(
            long reqId,
            long callbackHandle,
            String op,
            String wireLine,
            long leaderboardHandle,
            int uploadedScore,
            boolean notifyAllAdapters
    ) {
        File requestFile = getUserStatsRequestFile();
        File responseDir = getUserStatsResponseDir();
        if (requestFile == null || responseDir == null) {
            return false;
        }
        List<PendingUserStatsRequest> snapshot;
        long now = System.currentTimeMillis();
        synchronized (STATE_LOCK) {
            if (PENDING_USERSTATS_REQUESTS.size() >= MAX_PENDING_USERSTATS_REQUESTS) {
                return false;
            }
            PENDING_USERSTATS_REQUESTS.put(
                    reqId,
                    new PendingUserStatsRequest(
                            reqId,
                            callbackHandle,
                            op,
                            wireLine,
                            leaderboardHandle,
                            uploadedScore,
                            notifyAllAdapters,
                            now
                    )
            );
            lastUserStatsPollMs = 0L;
            snapshot = new ArrayList<PendingUserStatsRequest>(PENDING_USERSTATS_REQUESTS.values());
        }
        writeUserStatsRequestsFile(requestFile, snapshot);
        return true;
    }

    private static void writeUserStatsRequestsFile(File requestFile, List<PendingUserStatsRequest> requests) {
        StringBuilder sb = new StringBuilder();
        sb.append("#seq=").append(USERSTATS_FILE_SEQ.incrementAndGet()).append('\n');
        for (int i = 0; i < requests.size(); i++) {
            sb.append(requests.get(i).wireLine).append('\n');
        }
        writeTextAtomically(requestFile, sb.toString());
    }

    private static void pollPendingUserStatsRequests() {
        File responseDir = getUserStatsResponseDir();
        if (responseDir == null) return;
        List<PendingUserStatsRequest> snapshot;
        long now = System.currentTimeMillis();
        synchronized (STATE_LOCK) {
            if (PENDING_USERSTATS_REQUESTS.isEmpty()) {
                return;
            }
            if (now - lastUserStatsPollMs < USERSTATS_POLL_INTERVAL_MS) {
                return;
            }
            lastUserStatsPollMs = now;
            snapshot = new ArrayList<PendingUserStatsRequest>(PENDING_USERSTATS_REQUESTS.values());
        }
        long timeoutMs = userStatsTimeoutMsOverride > 0L ? userStatsTimeoutMsOverride : USERSTATS_PENDING_TIMEOUT_MS;
        long resyncAfterMs = userStatsResyncAfterMsOverride > 0L ? userStatsResyncAfterMsOverride : USERSTATS_RESYNC_AFTER_MS;
        boolean needsResyncRewrite = false;
        for (int i = 0; i < snapshot.size(); i++) {
            PendingUserStatsRequest req = snapshot.get(i);
            File respFile = new File(responseDir, "resp_" + req.requestId + ".tsv");
            if (respFile.isFile()) {
                List<String> lines = null;
                try {
                    lines = Files.readAllLines(respFile.toPath(), StandardCharsets.UTF_8);
                } catch (IOException ignored) {
                }
                respFile.delete();
                synchronized (STATE_LOCK) {
                    PENDING_USERSTATS_REQUESTS.remove(req.requestId);
                }
                handleUserStatsIpcResponse(req, lines);
            } else if (now - req.requestedAtMs >= timeoutMs) {
                synchronized (STATE_LOCK) {
                    PENDING_USERSTATS_REQUESTS.remove(req.requestId);
                }
                dispatchUserStatsTimeout(req);
            } else if (resyncAfterMs > 0L && now - req.requestedAtMs >= resyncAfterMs) {
                synchronized (STATE_LOCK) {
                    PendingUserStatsRequest current = PENDING_USERSTATS_REQUESTS.get(req.requestId);
                    if (current != null && !current.resynced) {
                        current.resynced = true;
                        needsResyncRewrite = true;
                    }
                }
            }
        }
        if (needsResyncRewrite) {
            File requestFile = getUserStatsRequestFile();
            if (requestFile != null) {
                List<PendingUserStatsRequest> pendingNow;
                synchronized (STATE_LOCK) {
                    pendingNow = PENDING_USERSTATS_REQUESTS.isEmpty()
                            ? null
                            : new ArrayList<PendingUserStatsRequest>(PENDING_USERSTATS_REQUESTS.values());
                }
                if (pendingNow != null) {
                    writeUserStatsRequestsFile(requestFile, pendingNow);
                }
            }
        }
    }

    private static void dispatchUserStatsTimeout(PendingUserStatsRequest req) {
        if (OP_FIND_LB.equals(req.op)) {
            enqueueLeaderboardFindCallback(req.callbackHandle, 0L, false);
        } else if (OP_GET_LB_ENTRIES.equals(req.op)) {
            enqueueLeaderboardEntriesCallback(req.callbackHandle, req.leaderboardHandle, 0L, 0);
        } else if (OP_UPLOAD_LB_SCORE.equals(req.op)) {
            enqueueLeaderboardUploadCallback(req.callbackHandle, false, req.leaderboardHandle, req.uploadedScore, false, 0, 0);
        } else if (OP_GLOBAL_STATS.equals(req.op)) {
            enqueueGlobalStatsCallback(req.callbackHandle, getAppId(), STEAM_RESULT_FAIL);
        } else if (OP_CURRENT_PLAYERS.equals(req.op)) {
            enqueueCurrentPlayersCallback(req.callbackHandle, false, 0);
        } else if (OP_GET_USER_STATS.equals(req.op)) {
            if (req.notifyAllAdapters) {
                // Fall back to local cached stats so offline play still receives onUserStatsReceived(OK).
                enqueueUserStatsReceivedCallback(getAppId(), getSteamId(), STEAM_RESULT_OK);
            }
        } else if (OP_STORE_USER_STATS.equals(req.op)) {
            if (req.notifyAllAdapters) {
                enqueueUserStatsStoredCallback(getAppId(), STEAM_RESULT_FAIL);
            }
        }
    }

    private static void handleUserStatsIpcResponse(PendingUserStatsRequest req, List<String> lines) {
        if (lines == null || lines.isEmpty()) {
            dispatchUserStatsTimeout(req);
            return;
        }
        String[] header = lines.get(0).split("\t", -1);
        if (header.length < 4 || !USERSTATS_IPC_SCHEMA.equals(header[0])) {
            dispatchUserStatsTimeout(req);
            return;
        }
        long respReqId = parseLong(header[1], -1L);
        String op = header[2];
        boolean ok = "1".equals(header[3]);
        if (respReqId != req.requestId || !req.op.equals(op)) {
            dispatchUserStatsTimeout(req);
            return;
        }
        if (OP_FIND_LB.equals(op)) {
            if (!ok || header.length < 9) {
                enqueueLeaderboardFindCallback(req.callbackHandle, 0L, false);
                return;
            }
            long lbId = parseLong(header[4], 0L);
            int entryCount = Math.max(0, parseInt(header[5], 0));
            int sortMethod = parseInt(header[6], 2);
            int displayType = parseInt(header[7], 1);
            String resolvedName = "";
            try {
                resolvedName = decodeBase64(header[8]);
            } catch (IllegalArgumentException ignored) {
            }
            if (lbId <= 0L) {
                enqueueLeaderboardFindCallback(req.callbackHandle, 0L, false);
                return;
            }
            LeaderboardMeta meta = new LeaderboardMeta(
                    lbId,
                    resolvedName,
                    entryCount,
                    sortMethod,
                    displayType,
                    System.currentTimeMillis()
            );
            LEADERBOARDS_BY_HANDLE.put(lbId, meta);
            if (!resolvedName.isEmpty()) {
                LEADERBOARD_HANDLES.put(resolvedName, lbId);
            }
            enqueueLeaderboardFindCallback(req.callbackHandle, lbId, true);
            return;
        }
        if (OP_GET_LB_ENTRIES.equals(op)) {
            if (!ok || header.length < 6) {
                enqueueLeaderboardEntriesCallback(req.callbackHandle, req.leaderboardHandle, 0L, 0);
                return;
            }
            long lbId = parseLong(header[4], req.leaderboardHandle);
            int totalEntryCount = parseInt(header[5], -1);
            if (lbId > 0L && totalEntryCount >= 0) {
                LeaderboardMeta existing = LEADERBOARDS_BY_HANDLE.get(lbId);
                if (existing != null) {
                    LEADERBOARDS_BY_HANDLE.put(
                            lbId,
                            new LeaderboardMeta(
                                    existing.handle,
                                    existing.name,
                                    totalEntryCount,
                                    existing.sortMethod,
                                    existing.displayType,
                                    System.currentTimeMillis()
                            )
                    );
                }
            }
            List<LeaderboardEntryData> entries = new ArrayList<LeaderboardEntryData>();
            for (int i = 1; i < lines.size(); i++) {
                String line = lines.get(i);
                if (line == null || line.isEmpty()) continue;
                String[] cols = line.split("\t", -1);
                if (cols.length < 5) continue;
                long userSteamId = parseLong(cols[0], 0L);
                int globalRank = parseInt(cols[1], 0);
                int score = parseInt(cols[2], 0);
                int[] details = decodeLittleEndianIntArrayBase64(cols[3]);
                String personaName = "";
                if (!cols[4].isEmpty()) {
                    try {
                        personaName = decodeBase64(cols[4]);
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                if (isValidSteamId(userSteamId) && !personaName.isEmpty()) {
                    cacheResolvedPersonaName(userSteamId, personaName);
                }
                entries.add(new LeaderboardEntryData(userSteamId, globalRank, score, details));
            }
            long entriesHandle = nextHandle();
            synchronized (STATE_LOCK) {
                LEADERBOARD_ENTRIES_BY_HANDLE.put(entriesHandle, Collections.unmodifiableList(entries));
            }
            enqueueLeaderboardEntriesCallback(req.callbackHandle, lbId > 0L ? lbId : req.leaderboardHandle, entriesHandle, entries.size());
            return;
        }
        if (OP_GLOBAL_STATS.equals(op)) {
            long gameId = header.length >= 5 ? parseLong(header[4], getAppId()) : getAppId();
            if (!ok) {
                enqueueGlobalStatsCallback(req.callbackHandle, gameId, STEAM_RESULT_FAIL);
                return;
            }
            for (int i = 1; i < lines.size(); i++) {
                String line = lines.get(i);
                if (line == null || line.isEmpty()) continue;
                String[] cols = line.split("\t", -1);
                if (cols.length < 4) continue;
                String statName;
                try {
                    statName = decodeBase64(cols[0]);
                } catch (IllegalArgumentException ignored) {
                    continue;
                }
                if (statName.isEmpty()) continue;
                boolean isDouble = "D".equals(cols[1]);
                long rawTotal = parseLong(cols[2], 0L);
                String[] histParts = cols[3].isEmpty() ? new String[0] : cols[3].split(",");
                long[] longHist = isDouble ? new long[0] : new long[histParts.length];
                double[] doubleHist = isDouble ? new double[histParts.length] : new double[0];
                for (int h = 0; h < histParts.length; h++) {
                    long rawDay = parseLong(histParts[h], 0L);
                    if (isDouble) {
                        doubleHist[h] = Double.longBitsToDouble(rawDay);
                    } else {
                        longHist[h] = rawDay;
                    }
                }
                GlobalStatEntry statEntry = new GlobalStatEntry(
                        statName,
                        isDouble,
                        isDouble ? 0L : rawTotal,
                        isDouble ? Double.longBitsToDouble(rawTotal) : 0.0,
                        longHist,
                        doubleHist
                );
                GLOBAL_STATS_BY_NAME.put(statName, statEntry);
                GLOBAL_STATS_BY_LOWER_NAME.put(statName.toLowerCase(Locale.ROOT), statEntry);
            }
            enqueueGlobalStatsCallback(req.callbackHandle, gameId, STEAM_RESULT_OK);
            return;
        }
        if (OP_UPLOAD_LB_SCORE.equals(op)) {
            if (!ok || header.length < 9) {
                enqueueLeaderboardUploadCallback(req.callbackHandle, false, req.leaderboardHandle, req.uploadedScore, false, 0, 0);
                return;
            }
            long lbId = parseLong(header[4], req.leaderboardHandle);
            int respScore = parseInt(header[5], req.uploadedScore);
            boolean scoreChanged = "1".equals(header[6]);
            int globalRankNew = Math.max(0, parseInt(header[7], 0));
            int globalRankPrevious = Math.max(0, parseInt(header[8], 0));
            int totalEntryCount = header.length >= 10 ? parseInt(header[9], -1) : -1;
            if (lbId > 0L && totalEntryCount >= 0) {
                LeaderboardMeta existing = LEADERBOARDS_BY_HANDLE.get(lbId);
                if (existing != null) {
                    LEADERBOARDS_BY_HANDLE.put(
                            lbId,
                            new LeaderboardMeta(
                                    existing.handle,
                                    existing.name,
                                    totalEntryCount,
                                    existing.sortMethod,
                                    existing.displayType,
                                    System.currentTimeMillis()
                            )
                    );
                }
            }
            enqueueLeaderboardUploadCallback(
                    req.callbackHandle,
                    true,
                    lbId > 0L ? lbId : req.leaderboardHandle,
                    respScore,
                    scoreChanged,
                    globalRankNew,
                    globalRankPrevious
            );
            return;
        }
        if (OP_GET_USER_STATS.equals(op)) {
            long gameId = header.length >= 5 ? parseLong(header[4], getAppId()) : getAppId();
            long userId = header.length >= 6 ? parseLong(header[5], getSteamId()) : getSteamId();
            if (ok) {
                Properties mergedProps = null;
                synchronized (STATE_LOCK) {
                    ensureStatsLoaded();
                    boolean changed = false;
                    for (int i = 1; i < lines.size(); i++) {
                        String line = lines.get(i);
                        if (line == null || line.isEmpty()) continue;
                        String[] cols = line.split("\t", -1);
                        if (cols.length < 3) continue;
                        String statName;
                        try {
                            statName = decodeBase64(cols[0]);
                        } catch (IllegalArgumentException ignored) {
                            continue;
                        }
                        if (statName.isEmpty()) continue;
                        int rawBits = parseInt(cols[2], 0);
                        if ("F".equals(cols[1])) {
                            if (!DIRTY_FLOAT_STATS.containsKey(statName)) {
                                FLOAT_STATS.put(statName, Float.intBitsToFloat(rawBits));
                                changed = true;
                            }
                        } else {
                            if (!DIRTY_INT_STATS.containsKey(statName)) {
                                INT_STATS.put(statName, rawBits);
                                changed = true;
                            }
                        }
                    }
                    if (changed) {
                        mergedProps = new Properties();
                        populateStatsPropertiesLocked(mergedProps);
                    }
                }
                if (mergedProps != null) {
                    writeStatsPropertiesFile(mergedProps);
                }
            }
            if (req.notifyAllAdapters) {
                enqueueUserStatsReceivedCallback(gameId, isValidSteamId(userId) ? userId : getSteamId(), STEAM_RESULT_OK);
            }
            return;
        }
        if (OP_STORE_USER_STATS.equals(op)) {
            long gameId = header.length >= 5 ? parseLong(header[4], getAppId()) : getAppId();
            if (req.notifyAllAdapters) {
                enqueueUserStatsStoredCallback(gameId, ok ? STEAM_RESULT_OK : STEAM_RESULT_FAIL);
            }
            return;
        }
        if (OP_CURRENT_PLAYERS.equals(op)) {
            int playerCount = header.length >= 5 ? Math.max(0, parseInt(header[4], 0)) : 0;
            enqueueCurrentPlayersCallback(req.callbackHandle, ok, ok ? playerCount : 0);
        }
    }

    private static String encodeLittleEndianIntArrayBase64(int[] details, int count) {
        if (details == null || count <= 0) {
            return "";
        }
        int limit = Math.min(Math.min(details.length, count), MAX_LEADERBOARD_DETAILS);
        if (limit <= 0) {
            return "";
        }
        ByteBuffer buf = ByteBuffer.allocate(limit * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < limit; i++) {
            buf.putInt(details[i]);
        }
        return Base64.getEncoder().encodeToString(buf.array());
    }

    private static int[] decodeLittleEndianIntArrayBase64(String encoded) {
        if (encoded == null || encoded.isEmpty()) {
            return new int[0];
        }
        try {
            byte[] raw = Base64.getDecoder().decode(encoded);
            int count = raw.length / 4;
            if (count <= 0) return new int[0];
            ByteBuffer buf = ByteBuffer.wrap(raw, 0, count * 4).order(ByteOrder.LITTLE_ENDIAN);
            int[] out = new int[count];
            for (int i = 0; i < count; i++) {
                out[i] = buf.getInt();
            }
            return out;
        } catch (IllegalArgumentException ignored) {
            return new int[0];
        }
    }

    private static void enqueueLeaderboardFindCallback(long callbackHandle, final long leaderboardHandle, final boolean found) {
        final SteamUserStatsCallbackAdapter adapter = getCallback(callbackHandle, SteamUserStatsCallbackAdapter.class);
        if (adapter != null) {
            enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onLeaderboardFindResult(leaderboardHandle, found);
                }
            });
        }
    }

    private static void enqueueLeaderboardEntriesCallback(
            long callbackHandle,
            final long leaderboardHandle,
            final long entriesHandle,
            final int numEntries
    ) {
        final SteamUserStatsCallbackAdapter adapter = getCallback(callbackHandle, SteamUserStatsCallbackAdapter.class);
        if (adapter != null) {
            enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onLeaderboardScoresDownloaded(leaderboardHandle, entriesHandle, numEntries);
                }
            });
        }
    }

    private static void enqueueGlobalStatsCallback(long callbackHandle, final long gameId, final int result) {
        final SteamUserStatsCallbackAdapter adapter = getCallback(callbackHandle, SteamUserStatsCallbackAdapter.class);
        if (adapter != null) {
            enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onGlobalStatsReceived(gameId, result);
                }
            });
        }
    }

    private static void enqueueCurrentPlayersCallback(long callbackHandle, final boolean success, final int players) {
        final SteamUserStatsCallbackAdapter adapter = getCallback(callbackHandle, SteamUserStatsCallbackAdapter.class);
        if (adapter != null) {
            enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onNumberOfCurrentPlayersReceived(success, players);
                }
            });
        }
    }

    private static void enqueueLeaderboardUploadCallback(
            long callbackHandle,
            final boolean success,
            final long leaderboardHandle,
            final int score,
            final boolean scoreChanged,
            final int globalRankNew,
            final int globalRankPrevious
    ) {
        final SteamUserStatsCallbackAdapter adapter = getCallback(callbackHandle, SteamUserStatsCallbackAdapter.class);
        if (adapter != null) {
            enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onLeaderboardScoreUploaded(
                            success,
                            leaderboardHandle,
                            score,
                            scoreChanged,
                            globalRankNew,
                            globalRankPrevious
                    );
                }
            });
        }
    }

    private static void enqueueUserStatsReceivedCallback(final long gameId, final long userId, final int result) {
        enqueueCallback(new Runnable() {
            @Override
            public void run() {
                List<SteamUserStatsCallbackAdapter> adapters = getUserStatsAdapters();
                for (int i = 0; i < adapters.size(); i++) {
                    adapters.get(i).onUserStatsReceived(gameId, userId, result);
                }
            }
        });
    }

    private static void enqueueUserStatsStoredCallback(final long gameId, final int result) {
        enqueueCallback(new Runnable() {
            @Override
            public void run() {
                List<SteamUserStatsCallbackAdapter> adapters = getUserStatsAdapters();
                for (int i = 0; i < adapters.size(); i++) {
                    adapters.get(i).onUserStatsStored(gameId, result);
                }
            }
        });
    }

    // ---- Rich Presence ----

    static boolean setRichPresence(String key, String value) {
        if (key == null || key.isEmpty()) return false;
        Map<String, String> snapshot;
        synchronized (STATE_LOCK) {
            if (value == null || value.isEmpty()) {
                RICH_PRESENCE.remove(key);
            } else {
                RICH_PRESENCE.put(key, value);
            }
            snapshot = new LinkedHashMap<String, String>(RICH_PRESENCE);
        }
        if (isVanillaBridgeMode()) {
            writeVanillaRichPresence(snapshot);
        }
        return true;
    }

    static void clearRichPresence() {
        synchronized (STATE_LOCK) {
            RICH_PRESENCE.clear();
        }
        if (isVanillaBridgeMode()) {
            writeVanillaRichPresence(Collections.<String, String>emptyMap());
        }
    }

    static Map<String, String> getRichPresenceSnapshot() {
        synchronized (STATE_LOCK) {
            return new LinkedHashMap<String, String>(RICH_PRESENCE);
        }
    }

    // ---- Remote Storage (isolated local directory so SteamCloudSyncRepository stays authoritative) ----

    static boolean isCloudEnabledForApp() {
        return cloudEnabledForApp;
    }

    static void setCloudEnabledForApp(boolean enabled) {
        cloudEnabledForApp = enabled;
    }

    static File getRemoteStorageDir() {
        return new File(getStsRootDir(), ".steam_remote_storage");
    }

    static File resolveRemoteStorageFile(String fileName) {
        if (fileName == null) return null;
        String normalized = fileName.replace('\\', '/').trim();
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        if (normalized.isEmpty()) return null;
        String[] parts = normalized.split("/");
        for (int i = 0; i < parts.length; i++) {
            String part = parts[i];
            if (part.isEmpty() || ".".equals(part) || "..".equals(part) || part.indexOf('\u0000') >= 0) {
                return null;
            }
        }
        File root = getRemoteStorageDir();
        File candidate = new File(root, normalized);
        try {
            String rootCanonical = root.getCanonicalPath();
            String candidateCanonical = candidate.getCanonicalPath();
            if (!candidateCanonical.startsWith(rootCanonical + File.separator)) {
                return null;
            }
        } catch (IOException ignored) {
            return null;
        }
        return candidate;
    }

    static List<File> listRemoteStorageFiles() {
        File root = getRemoteStorageDir();
        if (!root.isDirectory()) {
            return Collections.emptyList();
        }
        List<File> files = new ArrayList<File>();
        collectRegularFiles(root, files);
        Collections.sort(files, new Comparator<File>() {
            @Override
            public int compare(File left, File right) {
                return left.getAbsolutePath().compareTo(right.getAbsolutePath());
            }
        });
        return files;
    }

    private static void collectRegularFiles(File dir, List<File> sink) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (int i = 0; i < children.length; i++) {
            File child = children[i];
            if (Files.isSymbolicLink(child.toPath())) continue;
            if (child.isDirectory()) {
                collectRegularFiles(child, sink);
            } else if (child.isFile()) {
                sink.add(child);
            }
        }
    }

    private static void writeVanillaRichPresence(Map<String, String> kv) {
        String path = trimOrEmpty(System.getProperty(PROP_RICH_PRESENCE_PATH));
        if (path.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : kv.entrySet()) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(entry.getKey()).append('=').append(
                    entry.getValue().replace("\\", "\\\\").replace("\n", "\\n").replace("=", "\\=")
            );
        }
        writeTextAtomically(new File(path), sb.toString() + "\n");
    }

    private static void writeVanillaAchievementSyncRequest(List<String> unlocked) {
        String path = trimOrEmpty(System.getProperty(PROP_ACHIEVEMENT_REQUEST_PATH));
        if (path.isEmpty()) return;
        StringBuilder sb = new StringBuilder("{\"version\":1,\"type\":\"achievement_sync\",\"save_slot\":0,\"achievements\":[");
        for (int i = 0; i < unlocked.size(); i++) {
            if (i > 0) sb.append(',');
            String normalized = unlocked.get(i).replace('\r', '_').replace('\n', '_').trim().toLowerCase(Locale.ROOT);
            sb.append('"').append(normalized.replace("\\", "\\\\").replace("\"", "\\\"")).append('"');
        }
        sb.append("]}\n");
        writeTextAtomically(new File(path), sb.toString());
    }

    private static void writeTextAtomically(File target, String text) {
        File parent = target.getParentFile();
        if (parent != null) parent.mkdirs();
        File temp = new File(target.getPath() + ".tmp");
        try {
            Writer writer = new OutputStreamWriter(new FileOutputStream(temp), StandardCharsets.UTF_8);
            try {
                writer.write(text);
            } finally {
                writer.close();
            }
            moveAtomically(temp, target);
        } catch (IOException ignored) {
            temp.delete();
        }
    }

    private static void moveAtomically(File source, File target) throws IOException {
        try {
            Files.move(source.toPath(), target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception ignored) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String encodeBase64(String value) {
        return Base64.getEncoder().encodeToString((value == null ? "" : value).getBytes(StandardCharsets.UTF_8));
    }

    private static String decodeBase64(String value) {
        return new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
    }

    private static String trimOrEmpty(String value) {
        return value == null ? "" : value.trim();
    }

    private static int parseInt(String raw, int fallback) {
        if (raw == null || raw.trim().isEmpty()) return fallback;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static long parseLong(String raw, long fallback) {
        if (raw == null || raw.trim().isEmpty()) return fallback;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
