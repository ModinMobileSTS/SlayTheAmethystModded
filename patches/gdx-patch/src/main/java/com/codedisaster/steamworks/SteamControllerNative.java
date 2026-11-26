package com.codedisaster.steamworks;

final class SteamControllerNative {
    SteamControllerNative() {
    }

    static boolean init() {
        return false;
    }

    static boolean shutdown() {
        return true;
    }

    static void runFrame() {
    }

    static int getConnectedControllers(long[] handlesOut) {
        return 0;
    }

    static boolean showBindingPanel(long controllerHandle) {
        return false;
    }

    static long getActionSetHandle(String actionSetName) {
        return 0L;
    }

    static void activateActionSet(long controllerHandle, long actionSetHandle) {
    }

    static long getCurrentActionSet(long controllerHandle) {
        return 0L;
    }

    static long getDigitalActionHandle(String actionName) {
        return 0L;
    }

    static void getDigitalActionData(long controllerHandle, long digitalActionHandle, SteamControllerDigitalActionData digitalActionData) {
    }

    static int getDigitalActionOrigins(long controllerHandle, long actionSetHandle, long digitalActionHandle, int[] originsOut) {
        return 0;
    }

    static long getAnalogActionHandle(String actionName) {
        return 0L;
    }

    static void getAnalogActionData(long controllerHandle, long analogActionHandle, SteamControllerAnalogActionData analogActionData) {
    }

    static int getAnalogActionOrigins(long controllerHandle, long actionSetHandle, long analogActionHandle, int[] originsOut) {
        return 0;
    }

    static void stopAnalogActionMomentum(long controllerHandle, long analogActionHandle) {
    }

    static void triggerHapticPulse(long controllerHandle, int targetPad, int durationMicroSec) {
    }

    static void triggerRepeatedHapticPulse(long controllerHandle, int targetPad, int durationMicroSec, int offMicroSec, int repeat, int flags) {
    }

    static void triggerVibration(long controllerHandle, short leftSpeed, short rightSpeed) {
    }

    static void setLEDColor(long controllerHandle, byte colorR, byte colorG, byte colorB, int flags) {
    }

    static int getGamepadIndexForController(long controllerHandle) {
        return -1;
    }

    static long getControllerForGamepadIndex(int index) {
        return 0L;
    }

    static void getMotionData(long controllerHandle, float[] motionData) {
    }

    static String getStringForActionOrigin(int origin) {
        return "";
    }

    static String getGlyphForActionOrigin(int origin) {
        return "";
    }

    static int getInputTypeForHandle(long controllerHandle) {
        return 0;
    }
}
