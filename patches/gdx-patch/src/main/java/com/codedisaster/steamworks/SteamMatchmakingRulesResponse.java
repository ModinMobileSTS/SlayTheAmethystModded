package com.codedisaster.steamworks;

public abstract class SteamMatchmakingRulesResponse extends SteamInterface {
    protected SteamMatchmakingRulesResponse() {
        super(-1L);
        this.callback = createProxy(this);
    }

    public abstract void rulesResponded(String rule, String value);

    public abstract void rulesFailedToRespond();

    public abstract void rulesRefreshComplete();

    private static long createProxy(SteamMatchmakingRulesResponse callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    @Override
    public void dispose() {
        super.dispose();
    }
}
