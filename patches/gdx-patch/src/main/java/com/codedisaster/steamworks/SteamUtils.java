package com.codedisaster.steamworks;

import java.nio.ByteBuffer;

public class SteamUtils extends SteamInterface {
    public enum NotificationPosition {
        TopLeft,
        TopRight,
        BottomLeft,
        BottomRight
    }

    public enum SteamAPICallFailure {
        None(-1),
        SteamGone(0),
        NetworkFailure(1),
        InvalidHandle(2),
        MismatchedCallback(3);

        private final int code;
        private static final SteamAPICallFailure[] values = values();

        SteamAPICallFailure(int code) {
            this.code = code;
        }

        static SteamAPICallFailure byValue(int code) {
            for (SteamAPICallFailure value : values) {
                if (value.code == code) {
                    return value;
                }
            }
            return None;
        }
    }

    public enum FloatingGamepadTextInputMode {
        ModeSingleLine,
        ModeMultipleLines,
        ModeEmail,
        ModeNumeric
    }

    private final SteamUtilsCallbackAdapter callbackAdapter;

    public SteamUtils(SteamUtilsCallback callback) {
        this.callbackAdapter = new SteamUtilsCallbackAdapter(callback);
        setCallback(SteamUtilsNative.createCallback(this.callbackAdapter));
    }

    public int getSecondsSinceAppActive() {
        return SteamUtilsNative.getSecondsSinceAppActive();
    }

    public int getSecondsSinceComputerActive() {
        return SteamUtilsNative.getSecondsSinceComputerActive();
    }

    public SteamUniverse getConnectedUniverse() {
        return SteamUniverse.byValue(SteamUtilsNative.getConnectedUniverse());
    }

    public int getServerRealTime() {
        return SteamUtilsNative.getServerRealTime();
    }

    public int getImageWidth(int image) {
        return SteamUtilsNative.getImageWidth(image);
    }

    public int getImageHeight(int image) {
        return SteamUtilsNative.getImageHeight(image);
    }

    public boolean getImageSize(int image, int[] size) {
        return SteamUtilsNative.getImageSize(image, size);
    }

    public boolean getImageRGBA(int image, ByteBuffer dest) throws SteamException {
        checkBuffer(dest);
        return SteamUtilsNative.getImageRGBA(image, dest, dest.position(), dest.remaining());
    }

    public int getAppID() {
        return SteamUtilsNative.getAppID();
    }

    public void setOverlayNotificationPosition(NotificationPosition position) {
        if (position != null) {
            SteamUtilsNative.setOverlayNotificationPosition(position.ordinal());
        }
    }

    public boolean isAPICallCompleted(SteamAPICall handle, boolean[] result) {
        return handle != null && SteamUtilsNative.isAPICallCompleted(handle.handle, result);
    }

    public SteamAPICallFailure getAPICallFailureReason(SteamAPICall handle) {
        if (handle == null) {
            return SteamAPICallFailure.InvalidHandle;
        }
        return SteamAPICallFailure.byValue(SteamUtilsNative.getAPICallFailureReason(handle.handle));
    }

    public void setWarningMessageHook(SteamAPIWarningMessageHook messageHook) {
        this.callbackAdapter.setWarningMessageHook(messageHook);
        SteamUtilsNative.enableWarningMessageHook(this.callback, messageHook != null);
    }

    public boolean isOverlayEnabled() {
        return SteamUtilsNative.isOverlayEnabled();
    }

    public boolean isSteamRunningOnSteamDeck() {
        return SteamUtilsNative.isSteamRunningOnSteamDeck();
    }

    public boolean showFloatingGamepadTextInput(
            FloatingGamepadTextInputMode mode,
            int xPosition,
            int yPosition,
            int width,
            int height
    ) {
        int ordinal = mode == null ? 0 : mode.ordinal();
        return SteamUtilsNative.showFloatingGamepadTextInput(ordinal, xPosition, yPosition, width, height);
    }

    public boolean dismissFloatingGamepadTextInput() {
        return SteamUtilsNative.dismissFloatingGamepadTextInput();
    }

    @Override
    public void dispose() {
        super.dispose();
    }
}
