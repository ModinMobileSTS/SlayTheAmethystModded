package com.codedisaster.steamworks;

final class SteamMatchmakingServersNative {
    SteamMatchmakingServersNative() {
    }

    static long requestInternetServerList(int appID, SteamMatchmakingKeyValuePair[] filters, int count, long requestServersResponse) {
        return 0L;
    }

    static long requestLANServerList(int appID, long requestServersResponse) {
        return 0L;
    }

    static long requestFriendsServerList(int appID, SteamMatchmakingKeyValuePair[] filters, int count, long requestServersResponse) {
        return 0L;
    }

    static long requestFavoritesServerList(int appID, SteamMatchmakingKeyValuePair[] filters, int count, long requestServersResponse) {
        return 0L;
    }

    static long requestHistoryServerList(int appID, SteamMatchmakingKeyValuePair[] filters, int count, long requestServersResponse) {
        return 0L;
    }

    static long requestSpectatorServerList(int appID, SteamMatchmakingKeyValuePair[] filters, int count, long requestServersResponse) {
        return 0L;
    }

    static void releaseRequest(long request) {
    }

    static boolean getServerDetails(long request, int server, SteamMatchmakingGameServerItem details) {
        return false;
    }

    static void cancelQuery(long request) {
    }

    static void refreshQuery(long request) {
    }

    static boolean isRefreshing(long request) {
        return false;
    }

    static int getServerCount(long request) {
        return 0;
    }

    static void refreshServer(long request, int server) {
    }

    static int pingServer(int ip, short port, long requestServersResponse) {
        return 0;
    }

    static int playerDetails(int ip, short port, long requestServersResponse) {
        return 0;
    }

    static int serverRules(int ip, short port, long requestServersResponse) {
        return 0;
    }

    static void cancelServerQuery(int serverQuery) {
    }
}
