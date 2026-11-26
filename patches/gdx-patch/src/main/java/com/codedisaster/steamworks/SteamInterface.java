package com.codedisaster.steamworks;

import java.nio.Buffer;

abstract class SteamInterface {
    protected long callback;

    SteamInterface() {
        this(0L);
    }

    SteamInterface(long callback) {
        this.callback = callback;
    }

    void setCallback(long callback) {
        this.callback = callback;
    }

    public void dispose() {
        deleteCallback(this.callback);
        this.callback = 0L;
    }

    void checkBuffer(Buffer buffer) throws SteamException {
        if (buffer == null) {
            throw new SteamException("Buffer cannot be null!");
        }
        if (!buffer.isDirect()) {
            throw new SteamException("Direct buffer required!");
        }
    }

    void checkArray(byte[] bytes, int length) throws SteamException {
        if (bytes == null || bytes.length < length) {
            int found = bytes == null ? 0 : bytes.length;
            throw new SteamException("Array too small, " + found + " found but " + length + " expected.");
        }
    }

    protected static void deleteCallback(long callback) {
        AmethystSteamRuntime.unregisterCallback(callback);
    }
}
