package com.codedisaster.steamworks;

import java.util.List;

final class SteamUserStatsNative {
    SteamUserStatsNative() {
    }

    static long createCallback(SteamUserStatsCallbackAdapter callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    static boolean requestCurrentStats() {
        final long gameId = AmethystSteamRuntime.getAppId();
        final long userId = AmethystSteamRuntime.getSteamId();
        AmethystSteamRuntime.enqueueCallback(new Runnable() {
            @Override
            public void run() {
                List<SteamUserStatsCallbackAdapter> adapters = AmethystSteamRuntime.getUserStatsAdapters();
                for (int i = 0; i < adapters.size(); i++) {
                    adapters.get(i).onUserStatsReceived(gameId, userId, AmethystSteamRuntime.STEAM_RESULT_OK);
                }
            }
        });
        return true;
    }

    static boolean getStat(String name, int[] value) {
        return AmethystSteamRuntime.getStatInt(name, value);
    }

    static boolean setStat(String name, int value) {
        return AmethystSteamRuntime.setStatInt(name, value);
    }

    static boolean getStat(String name, float[] value) {
        return AmethystSteamRuntime.getStatFloat(name, value);
    }

    static boolean setStat(String name, float value) {
        return AmethystSteamRuntime.setStatFloat(name, value);
    }

    static boolean getAchievement(String name, boolean[] achieved) {
        return AmethystSteamRuntime.getAchievement(name, achieved);
    }

    static boolean setAchievement(String name) {
        return AmethystSteamRuntime.setAchievement(name);
    }

    static boolean clearAchievement(String name) {
        return AmethystSteamRuntime.clearAchievement(name);
    }

    static boolean storeStats() {
        return AmethystSteamRuntime.storeStats();
    }

    static boolean indicateAchievementProgress(String name, int curProgress, int maxProgress) {
        return name != null && !name.isEmpty();
    }

    static int getNumAchievements() {
        return AmethystSteamRuntime.getNumAchievements();
    }

    static String getAchievementName(int index) {
        return AmethystSteamRuntime.getAchievementName(index);
    }

    static boolean resetAllStats(boolean achievementsToo) {
        return AmethystSteamRuntime.resetAllStats(achievementsToo);
    }

    static long findOrCreateLeaderboard(long callback, String leaderboardName, int leaderboardSortMethod, int leaderboardDisplayType) {
        return AmethystSteamRuntime.findOrCreateLeaderboard(callback, leaderboardName, leaderboardSortMethod, leaderboardDisplayType);
    }

    static long findLeaderboard(long callback, String leaderboardName) {
        return AmethystSteamRuntime.findLeaderboard(callback, leaderboardName);
    }

    static String getLeaderboardName(long leaderboard) {
        return AmethystSteamRuntime.getLeaderboardName(leaderboard);
    }

    static int getLeaderboardEntryCount(long leaderboard) {
        return AmethystSteamRuntime.getLeaderboardEntryCount(leaderboard);
    }

    static int getLeaderboardSortMethod(long leaderboard) {
        return AmethystSteamRuntime.getLeaderboardSortMethod(leaderboard);
    }

    static int getLeaderboardDisplayType(long leaderboard) {
        return AmethystSteamRuntime.getLeaderboardDisplayType(leaderboard);
    }

    static long downloadLeaderboardEntries(long callback, long leaderboard, int leaderboardDataRequest, int rangeStart, int rangeEnd) {
        return AmethystSteamRuntime.downloadLeaderboardEntries(callback, leaderboard, leaderboardDataRequest, rangeStart, rangeEnd);
    }

    static long downloadLeaderboardEntriesForUsers(long callback, long leaderboard, long[] users, int count) {
        return AmethystSteamRuntime.downloadLeaderboardEntriesForUsers(callback, leaderboard, users, count);
    }

    static boolean getDownloadedLeaderboardEntry(long leaderboardEntries, int index, SteamLeaderboardEntry entry, int[] details, int detailsMax) {
        return AmethystSteamRuntime.getDownloadedLeaderboardEntry(leaderboardEntries, index, entry, details, detailsMax);
    }

    static boolean getDownloadedLeaderboardEntry(long leaderboardEntries, int index, SteamLeaderboardEntry entry) {
        return AmethystSteamRuntime.getDownloadedLeaderboardEntry(leaderboardEntries, index, entry, null, 0);
    }

    static long uploadLeaderboardScore(long callback, long leaderboard, int method, int score, int[] scoreDetails, int scoreDetailsCount) {
        return uploadLeaderboardScore(callback, leaderboard, method, score);
    }

    static long uploadLeaderboardScore(long callback, long leaderboard, int method, final int score) {
        final SteamUserStatsCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUserStatsCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onLeaderboardScoreUploaded(true, leaderboard, score, true, 1, 0);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static long getNumberOfCurrentPlayers(long callback) {
        return AmethystSteamRuntime.getNumberOfCurrentPlayers(callback);
    }

    static long requestGlobalStats(long callback, int historyDays) {
        return AmethystSteamRuntime.requestGlobalStats(callback, historyDays);
    }

    static boolean getGlobalStat(String name, long[] value) {
        return AmethystSteamRuntime.getGlobalStatLong(name, value);
    }

    static boolean getGlobalStat(String name, double[] value) {
        return AmethystSteamRuntime.getGlobalStatDouble(name, value);
    }

    static int getGlobalStatHistory(String name, long[] data, int count) {
        return AmethystSteamRuntime.getGlobalStatHistoryLong(name, data, count);
    }

    static int getGlobalStatHistory(String name, double[] data, int count) {
        return AmethystSteamRuntime.getGlobalStatHistoryDouble(name, data, count);
    }
}
