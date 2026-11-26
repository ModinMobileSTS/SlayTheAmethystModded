package com.codedisaster.steamworks;

import java.nio.ByteBuffer;

final class SteamMatchmakingNative {
    SteamMatchmakingNative() {
    }

    static long createCallback(SteamMatchmakingCallbackAdapter callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    static int getFavoriteGameCount() {
        return 0;
    }

    static boolean getFavoriteGame(int game, int[] appID, int[] ip, short[] connPort, short[] queryPort, int[] flags, int[] lastPlayedOnServer) {
        return false;
    }

    static int addFavoriteGame(int appID, int ip, short connPort, short queryPort, int flags, int lastPlayedOnServer) {
        return 0;
    }

    static boolean removeFavoriteGame(int appID, int ip, short connPort, short queryPort, int flags) {
        return false;
    }

    static long requestLobbyList(long callback) {
        final SteamMatchmakingCallbackAdapter adapter =
                AmethystSteamRuntime.getCallback(callback, SteamMatchmakingCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onLobbyMatchList(0);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static void addRequestLobbyListStringFilter(String keyToMatch, String valueToMatch, int comparisonType) {
    }

    static void addRequestLobbyListNumericalFilter(String keyToMatch, int valueToMatch, int comparisonType) {
    }

    static void addRequestLobbyListNearValueFilter(String keyToMatch, int valueToBeCloseTo) {
    }

    static void addRequestLobbyListFilterSlotsAvailable(int slotsAvailable) {
    }

    static void addRequestLobbyListDistanceFilter(int lobbyDistanceFilter) {
    }

    static void addRequestLobbyListResultCountFilter(int maxResults) {
    }

    static void addRequestLobbyListCompatibleMembersFilter(long steamIDLobby) {
    }

    static long getLobbyByIndex(int lobby) {
        return 0L;
    }

    static long createLobby(long callback, int lobbyType, int maxMembers) {
        final SteamMatchmakingCallbackAdapter adapter =
                AmethystSteamRuntime.getCallback(callback, SteamMatchmakingCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onLobbyCreated(AmethystSteamRuntime.STEAM_RESULT_FAIL, 0L);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static long joinLobby(long callback, final long steamIDLobby) {
        final SteamMatchmakingCallbackAdapter adapter =
                AmethystSteamRuntime.getCallback(callback, SteamMatchmakingCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onLobbyEnter(steamIDLobby, 0, false, 5); // Error
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static void leaveLobby(long steamIDLobby) {
    }

    static boolean inviteUserToLobby(long steamIDLobby, long steamIDInvitee) {
        return false;
    }

    static int getNumLobbyMembers(long steamIDLobby) {
        return 0;
    }

    static long getLobbyMemberByIndex(long steamIDLobby, int memberIndex) {
        return 0L;
    }

    static String getLobbyData(long steamIDLobby, String key) {
        return "";
    }

    static boolean setLobbyData(long steamIDLobby, String key, String value) {
        return false;
    }

    static String getLobbyMemberData(long steamIDLobby, long steamIDUser, String key) {
        return "";
    }

    static void setLobbyMemberData(long steamIDLobby, String key, String value) {
    }

    static int getLobbyDataCount(long steamIDLobby) {
        return 0;
    }

    static boolean getLobbyDataByIndex(long steamIDLobby, int lobbyDataIndex, SteamMatchmakingKeyValuePair keyValuePair) {
        return false;
    }

    static boolean deleteLobbyData(long steamIDLobby, String key) {
        return false;
    }

    static boolean sendLobbyChatMsg(long steamIDLobby, ByteBuffer data, int offset, int size) {
        return false;
    }

    static boolean sendLobbyChatMsg(long steamIDLobby, String data) {
        return false;
    }

    static int getLobbyChatEntry(long steamIDLobby, int chatID, SteamMatchmaking.ChatEntry chatEntry, ByteBuffer dest, int offset, int size) {
        return 0;
    }

    static boolean requestLobbyData(long steamIDLobby) {
        return false;
    }

    static void setLobbyGameServer(long steamIDLobby, int gameServerIP, short gameServerPort, long steamIDGameServer) {
    }

    static boolean getLobbyGameServer(long steamIDLobby, int[] gameServerIP, short[] gameServerPort, long[] steamIDGameServer) {
        return false;
    }

    static boolean setLobbyMemberLimit(long steamIDLobby, int maxMembers) {
        return false;
    }

    static int getLobbyMemberLimit(long steamIDLobby) {
        return 0;
    }

    static boolean setLobbyType(long steamIDLobby, int lobbyType) {
        return false;
    }

    static boolean setLobbyJoinable(long steamIDLobby, boolean joinable) {
        return false;
    }

    static long getLobbyOwner(long steamIDLobby) {
        return 0L;
    }

    static boolean setLobbyOwner(long steamIDLobby, long steamIDNewOwner) {
        return false;
    }

    static boolean setLinkedLobby(long steamIDLobby, long steamIDLobbyDependent) {
        return false;
    }
}
