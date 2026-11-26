package com.codedisaster.steamworks;

import java.nio.ByteBuffer;

final class SteamHTTPNative {
    SteamHTTPNative() {
    }

    static long createCallback(SteamHTTPCallbackAdapter callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    static long createHTTPRequest(boolean server, int requestMethod, String absoluteURL) {
        return 0L;
    }

    static boolean setHTTPRequestContextValue(boolean server, long request, long contextValue) {
        return false;
    }

    static boolean setHTTPRequestNetworkActivityTimeout(boolean server, long request, int timeoutSeconds) {
        return false;
    }

    static boolean setHTTPRequestHeaderValue(boolean server, long request, String headerName, String headerValue) {
        return false;
    }

    static boolean setHTTPRequestGetOrPostParameter(boolean server, long request, String paramName, String paramValue) {
        return false;
    }

    static long sendHTTPRequest(boolean server, long callback, long request) {
        return 0L;
    }

    static long sendHTTPRequestAndStreamResponse(boolean server, long request) {
        return 0L;
    }

    static int getHTTPResponseHeaderSize(boolean server, long request, String headerName) {
        return 0;
    }

    static boolean getHTTPResponseHeaderValue(boolean server, long request, String headerName, ByteBuffer value, int offset, int size) {
        return false;
    }

    static int getHTTPResponseBodySize(boolean server, long request) {
        return 0;
    }

    static boolean getHTTPResponseBodyData(boolean server, long request, ByteBuffer data, int offset, int size) {
        return false;
    }

    static boolean getHTTPStreamingResponseBodyData(boolean server, long request, int bodyDataOffset, ByteBuffer data, int offset, int size) {
        return false;
    }

    static boolean releaseHTTPRequest(boolean server, long request) {
        return true;
    }
}
