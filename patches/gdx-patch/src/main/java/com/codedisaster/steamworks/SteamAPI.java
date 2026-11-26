package com.codedisaster.steamworks;

import java.io.PrintStream;

public class SteamAPI {
    private static boolean isRunning = false;
    private static boolean isNativeAPILoaded = true;

    public SteamAPI() {
    }

    public static void loadLibraries() throws SteamException {
        loadLibraries(null);
    }

    public static void loadLibraries(String libraryPath) throws SteamException {
        isNativeAPILoaded = true;
    }

    public static void skipLoadLibraries() {
        isNativeAPILoaded = true;
    }

    public static boolean restartAppIfNecessary(int appId) throws SteamException {
        if (!isNativeAPILoaded) {
            throw new SteamException("Native libraries not loaded.\nEnsure to call SteamAPI.loadLibraries() first!");
        }
        return false;
    }

    public static boolean init() throws SteamException {
        if (!isNativeAPILoaded) {
            isNativeAPILoaded = true;
        }
        isRunning = AmethystSteamRuntime.init();
        return isRunning;
    }

    public static void shutdown() {
        isRunning = false;
        AmethystSteamRuntime.shutdown();
    }

    public static boolean isSteamRunning() {
        return isSteamRunning(false);
    }

    public static boolean isSteamRunning(boolean checkNative) {
        return isRunning && (!checkNative || AmethystSteamRuntime.isRunning());
    }

    public static void printDebugInfo(PrintStream stream) {
        if (stream == null) return;
        stream.println("  Steam API initialized: " + isRunning);
        stream.println("  Steam API emulated (Amethyst): true");
        stream.println("  App ID: " + AmethystSteamRuntime.getAppId());
    }

    static boolean isIsNativeAPILoaded() {
        return isNativeAPILoaded;
    }

    public static void releaseCurrentThreadMemory() {
        // Pure-Java runtime uses JVM GC.
    }

    public static void runCallbacks() {
        AmethystSteamRuntime.runCallbacks();
    }
}
