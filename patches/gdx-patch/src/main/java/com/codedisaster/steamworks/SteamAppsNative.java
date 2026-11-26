package com.codedisaster.steamworks;

final class SteamAppsNative {
    SteamAppsNative() {
    }

    static boolean isSubscribed() {
        return true;
    }

    static boolean isLowViolence() {
        return false;
    }

    static boolean isCybercafe() {
        return false;
    }

    static boolean isVACBanned() {
        return false;
    }

    static String getCurrentGameLanguage() {
        return AmethystSteamRuntime.getLanguage();
    }

    static String getAvailableGameLanguages() {
        return "english,schinese,tchinese,japanese,koreana,french,german,spanish,russian,brazilian,italian,polish,turkish,thai,ukrainian,vietnamese";
    }

    static boolean isSubscribedApp(int appID) {
        return appID == AmethystSteamRuntime.getAppId();
    }

    static boolean isDlcInstalled(int appID) {
        return false;
    }

    static int getEarliestPurchaseUnixTime(int appID) {
        return 0;
    }

    static boolean isSubscribedFromFreeWeekend() {
        return false;
    }

    static int getDLCCount() {
        return 0;
    }

    static void installDLC(int appID) {
    }

    static void uninstallDLC(int appID) {
    }

    static long getAppOwner() {
        return AmethystSteamRuntime.getSteamId();
    }

    static int getAppBuildId() {
        return AmethystSteamRuntime.getBuildId();
    }
}
