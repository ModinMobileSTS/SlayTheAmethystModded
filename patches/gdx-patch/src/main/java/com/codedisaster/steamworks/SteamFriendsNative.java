package com.codedisaster.steamworks;

final class SteamFriendsNative {
    SteamFriendsNative() {
    }

    static long createCallback(SteamFriendsCallbackAdapter callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    static String getPersonaName() {
        return AmethystSteamRuntime.getPersonaName();
    }

    static long setPersonaName(long callback, String personaName) {
        AmethystSteamRuntime.setPersonaName(personaName);
        final SteamFriendsCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamFriendsCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onSetPersonaNameResponse(true, false, AmethystSteamRuntime.STEAM_RESULT_OK);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static int getPersonaState() {
        return 1; // Online
    }

    static int getFriendCount(int friendFlags) {
        return 0;
    }

    static long getFriendByIndex(int friend, int friendFlags) {
        return 0L;
    }

    static int getFriendRelationship(long steamIDFriend) {
        return 0; // None
    }

    static int getFriendPersonaState(long steamIDFriend) {
        return steamIDFriend == AmethystSteamRuntime.getSteamId() ? 1 : 0;
    }

    static String getFriendPersonaName(long steamIDFriend) {
        return steamIDFriend == AmethystSteamRuntime.getSteamId()
                ? AmethystSteamRuntime.getPersonaName()
                : "";
    }

    static boolean getFriendGamePlayed(long steamIDFriend, SteamFriends.FriendGameInfo friendGameInfo) {
        return false;
    }

    static void setInGameVoiceSpeaking(long steamID, boolean speaking) {
    }

    static int getSmallFriendAvatar(long steamID) {
        return 0;
    }

    static int getMediumFriendAvatar(long steamID) {
        return 0;
    }

    static int getLargeFriendAvatar(long steamID) {
        return 0;
    }

    static boolean requestUserInformation(long steamID, boolean requireNameOnly) {
        return false;
    }

    static void activateGameOverlay(String dialog) {
    }

    static void activateGameOverlayToUser(String dialog, long steamID) {
    }

    static void activateGameOverlayToWebPage(String url, int mode) {
    }

    static void activateGameOverlayToStore(int appID, int flag) {
    }

    static void setPlayedWith(long steamIDUserPlayedWith) {
    }

    static void activateGameOverlayInviteDialog(long steamIDLobby) {
    }

    static boolean setRichPresence(String key, String value) {
        return AmethystSteamRuntime.setRichPresence(key, value);
    }

    static void clearRichPresence() {
        AmethystSteamRuntime.clearRichPresence();
    }

    static String getFriendRichPresence(long steamIDFriend, String key) {
        if (steamIDFriend == AmethystSteamRuntime.getSteamId() && key != null) {
            String value = AmethystSteamRuntime.getRichPresenceSnapshot().get(key);
            return value == null ? "" : value;
        }
        return "";
    }

    static int getFriendRichPresenceKeyCount(long steamIDFriend) {
        return steamIDFriend == AmethystSteamRuntime.getSteamId()
                ? AmethystSteamRuntime.getRichPresenceSnapshot().size()
                : 0;
    }

    static String getFriendRichPresenceKeyByIndex(long steamIDFriend, int index) {
        if (steamIDFriend != AmethystSteamRuntime.getSteamId() || index < 0) {
            return "";
        }
        int i = 0;
        for (String key : AmethystSteamRuntime.getRichPresenceSnapshot().keySet()) {
            if (i == index) {
                return key;
            }
            i++;
        }
        return "";
    }

    static void requestFriendRichPresence(long steamIDFriend) {
    }

    static boolean inviteUserToGame(long steamIDFriend, String connectString) {
        return false;
    }

    static int getCoplayFriendCount() {
        return 0;
    }

    static long getCoplayFriend(int index) {
        return 0L;
    }

    static int getFriendCoplayTime(long steamIDFriend) {
        return 0;
    }

    static int getFriendCoplayGame(long steamIDFriend) {
        return 0;
    }
}
