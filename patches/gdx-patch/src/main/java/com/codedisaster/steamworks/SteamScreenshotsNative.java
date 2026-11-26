package com.codedisaster.steamworks;

import java.nio.ByteBuffer;

final class SteamScreenshotsNative {
    SteamScreenshotsNative() {
    }

    static long createCallback(SteamScreenshotsCallbackAdapter callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    static int writeScreenshot(ByteBuffer rgb, int size, int width, int height) {
        return 0;
    }

    static int addScreenshotToLibrary(String file, String thumbnail, int width, int height) {
        return 0;
    }

    static void triggerScreenshot() {
    }

    static void hookScreenshots(boolean hook) {
    }

    static boolean setLocation(int screenshot, String location) {
        return false;
    }

    static boolean tagUser(int screenshot, long steamID) {
        return false;
    }

    static boolean tagPublishedFile(int screenshot, long publishedFileID) {
        return false;
    }

    static boolean isScreenshotsHooked() {
        return false;
    }
}
