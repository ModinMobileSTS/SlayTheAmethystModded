package com.codedisaster.steamworks;

import java.nio.ByteBuffer;

final class SteamUserNative {
    SteamUserNative() {
    }

    static long createCallback(SteamUserCallbackAdapter callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    static long getSteamID() {
        return AmethystSteamRuntime.getSteamId();
    }

    static int initiateGameConnection(ByteBuffer authBlob, int bufferOffset, int bufferSize, long steamIDGameServer, int serverIP, short serverPort, boolean secure) {
        return 0;
    }

    static void terminateGameConnection(int serverIP, short serverPort) {
    }

    static void startVoiceRecording() {
    }

    static void stopVoiceRecording() {
    }

    static int getAvailableVoice(int[] bytesAvailable) {
        if (bytesAvailable != null && bytesAvailable.length > 0) {
            bytesAvailable[0] = 0;
        }
        return 3; // NoData
    }

    static int getVoice(ByteBuffer voiceData, int bufferOffset, int bufferSize, int[] bytesWritten) {
        if (bytesWritten != null && bytesWritten.length > 0) {
            bytesWritten[0] = 0;
        }
        return 3; // NoData
    }

    static int decompressVoice(ByteBuffer voiceData, int voiceBufferOffset, int voiceBufferSize, ByteBuffer audioData, int audioBufferOffset, int audioBufferSize, int[] bytesWritten, int desiredSampleRate) {
        if (bytesWritten != null && bytesWritten.length > 0) {
            bytesWritten[0] = 0;
        }
        return 3; // NoData
    }

    static int getVoiceOptimalSampleRate() {
        return 24000;
    }

    static int getAuthSessionTicket(ByteBuffer authTicket, int bufferOffset, int bufferSize, int[] sizeInBytes) {
        if (sizeInBytes != null && sizeInBytes.length > 0) {
            sizeInBytes[0] = 0;
        }
        return 0;
    }

    static int beginAuthSession(ByteBuffer authTicket, int bufferOffset, int bufferSize, long steamID) {
        return 0; // OK
    }

    static void endAuthSession(long steamID) {
    }

    static void cancelAuthTicket(int authTicket) {
    }

    static int userHasLicenseForApp(long steamID, int appID) {
        return appID == AmethystSteamRuntime.getAppId() ? 0 : 1; // 0 = HasLicense, 1 = DoesNotHaveLicense
    }

    static long requestEncryptedAppTicket(long callback, ByteBuffer dataToInclude, int bufferOffset, int bufferSize) {
        final SteamUserCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUserCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onEncryptedAppTicket(AmethystSteamRuntime.STEAM_RESULT_FAIL);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static boolean getEncryptedAppTicket(ByteBuffer ticket, int bufferOffset, int bufferSize, int[] sizeInBytes) {
        if (sizeInBytes != null && sizeInBytes.length > 0) {
            sizeInBytes[0] = 0;
        }
        return false;
    }

    static boolean isBehindNAT() {
        return false;
    }

    static void advertiseGame(long steamIDGameServer, int serverIP, short serverPort) {
    }
}
