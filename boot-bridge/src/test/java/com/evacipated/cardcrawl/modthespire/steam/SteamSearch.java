package com.evacipated.cardcrawl.modthespire.steam;

public final class SteamSearch {
    public static final class WorkshopInfo {
        public final String title;
        public final String id;
        public final String path;
        public final String updated;
        public final String tags;

        public WorkshopInfo(String title, String id, String path, String updated, String tags) {
            this.title = title;
            this.id = id;
            this.path = path;
            this.updated = updated;
            this.tags = tags;
        }
    }
}
