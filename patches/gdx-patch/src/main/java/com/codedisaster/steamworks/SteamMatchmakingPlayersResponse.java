package com.codedisaster.steamworks;

public abstract class SteamMatchmakingPlayersResponse extends SteamInterface {
    protected SteamMatchmakingPlayersResponse() {
        super(-1L);
        this.callback = createProxy(this);
    }

    public abstract void addPlayerToList(String name, int score, float timePlayed);

    public abstract void playersFailedToRespond();

    public abstract void playersRefreshComplete();

    private static long createProxy(SteamMatchmakingPlayersResponse callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    @Override
    public void dispose() {
        super.dispose();
    }
}
