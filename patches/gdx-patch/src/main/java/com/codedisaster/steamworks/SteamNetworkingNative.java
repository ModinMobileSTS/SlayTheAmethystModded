package com.codedisaster.steamworks;

import java.nio.ByteBuffer;

final class SteamNetworkingNative {
    SteamNetworkingNative() {
    }

    static long createCallback(SteamNetworkingCallbackAdapter callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    static boolean sendP2PPacket(boolean server, long steamIDRemote, ByteBuffer data, int offset, int size, int sendType, int channel) {
        return false;
    }

    static boolean isP2PPacketAvailable(boolean server, int[] msgSize, int channel) {
        if (msgSize != null && msgSize.length > 0) {
            msgSize[0] = 0;
        }
        return false;
    }

    static boolean readP2PPacket(boolean server, ByteBuffer dest, int offset, int size, int[] msgSizeInBytes, long[] steamIDRemote, int channel) {
        if (msgSizeInBytes != null && msgSizeInBytes.length > 0) {
            msgSizeInBytes[0] = 0;
        }
        return false;
    }

    static boolean acceptP2PSessionWithUser(boolean server, long steamIDRemote) {
        return false;
    }

    static boolean closeP2PSessionWithUser(boolean server, long steamIDRemote) {
        return false;
    }

    static boolean closeP2PChannelWithUser(boolean server, long steamIDRemote, int channel) {
        return false;
    }

    static boolean getP2PSessionState(boolean server, long steamIDRemote, SteamNetworking.P2PSessionState connectionState) {
        return false;
    }

    static boolean allowP2PPacketRelay(boolean server, boolean allow) {
        return true;
    }
}
