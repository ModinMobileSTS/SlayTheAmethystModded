package com.codedisaster.steamworks;

class SteamSharedLibraryLoader {
    enum PLATFORM {
        Windows,
        Linux,
        MacOS
    }

    static final boolean DEBUG = false;

    SteamSharedLibraryLoader() {
    }

    static String getSdkRedistributableBinPath() {
        return "";
    }

    static String getSdkLibraryPath() {
        return "";
    }

    static void loadLibrary(String libraryName, String libraryPath) throws SteamException {
        // No-op: pure-Java Steamworks emulation layer requires no desktop native libraries.
    }
}
