package com.codedisaster.steamworks;

import java.nio.ByteBuffer;

final class SteamUtilsNative {
    SteamUtilsNative() {
    }

    static long createCallback(SteamUtilsCallbackAdapter callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    static int getSecondsSinceAppActive() {
        return AmethystSteamRuntime.getSecondsSinceAppActive();
    }

    static int getSecondsSinceComputerActive() {
        return AmethystSteamRuntime.getSecondsSinceAppActive();
    }

    static int getConnectedUniverse() {
        return AmethystSteamRuntime.STEAM_UNIVERSE_PUBLIC;
    }

    static int getServerRealTime() {
        return (int) (System.currentTimeMillis() / 1000L);
    }

    static String getIPCountry() {
        return "US";
    }

    static int getImageWidth(int image) {
        return AmethystSteamRuntime.getImageWidth(image);
    }

    static int getImageHeight(int image) {
        return AmethystSteamRuntime.getImageHeight(image);
    }

    static boolean getImageSize(int image, int[] size) {
        return AmethystSteamRuntime.getImageSize(image, size);
    }

    static boolean getImageRGBA(int image, ByteBuffer dest, int offset, int size) {
        return AmethystSteamRuntime.getImageRGBA(image, dest, offset, size);
    }

    static int getAppID() {
        return AmethystSteamRuntime.getAppId();
    }

    static void setOverlayNotificationPosition(int position) {
    }

    static boolean isAPICallCompleted(long handle, boolean[] result) {
        if (result != null && result.length > 0) {
            result[0] = false;
        }
        return handle > 0L;
    }

    static int getAPICallFailureReason(long handle) {
        return -1;
    }

    static void enableWarningMessageHook(long callback, boolean enable) {
    }

    static boolean isOverlayEnabled() {
        return false;
    }

    static boolean isSteamRunningOnSteamDeck() {
        return false;
    }

    static boolean showFloatingGamepadTextInput(int mode, int x, int y, int width, int height) {
        return false;
    }

    static boolean dismissFloatingGamepadTextInput() {
        return false;
    }
}
