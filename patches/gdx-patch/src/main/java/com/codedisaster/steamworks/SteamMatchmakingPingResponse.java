package com.codedisaster.steamworks;

public abstract class SteamMatchmakingPingResponse extends SteamInterface {
    protected SteamMatchmakingPingResponse() {
        super(-1L);
        this.callback = createProxy(this);
    }

    public abstract void serverResponded(SteamMatchmakingGameServerItem server);

    public abstract void serverFailedToRespond();

    private static long createProxy(SteamMatchmakingPingResponse callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    @Override
    public void dispose() {
        super.dispose();
    }
}
