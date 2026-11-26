package com.codedisaster.steamworks;

import java.util.List;

final class SteamUGCNative {
    SteamUGCNative() {
    }

    static long createCallback(SteamUGCCallbackAdapter callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    static long createQueryUserUGCRequest(int accountID, int listType, int matchingType, int sortOrder, int creatorAppID, int consumerAppID, int page) {
        if (page > 1) {
            return AmethystSteamRuntime.createUgcDetailsQuery(null, 0);
        }
        return AmethystSteamRuntime.createUgcAllSubscribedQuery();
    }

    static long createQueryAllUGCRequest(int queryType, int matchingType, int creatorAppID, int consumerAppID, int page) {
        if (page > 1) {
            return AmethystSteamRuntime.createUgcDetailsQuery(null, 0);
        }
        return AmethystSteamRuntime.createUgcAllSubscribedQuery();
    }

    static long createQueryUGCDetailsRequest(long[] publishedFileIDs, int numPublishedFileIDs) {
        return AmethystSteamRuntime.createUgcDetailsQuery(publishedFileIDs, numPublishedFileIDs);
    }

    static long sendQueryUGCRequest(long callback, final long query) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        final List<AmethystSteamRuntime.WorkshopEntry> entries = AmethystSteamRuntime.getUgcQueryResults(query);
        final int count = entries == null ? 0 : entries.size();
        final int result = entries == null ? AmethystSteamRuntime.STEAM_RESULT_FAIL : AmethystSteamRuntime.STEAM_RESULT_OK;
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onUGCQueryCompleted(query, count, count, false, result);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static boolean getQueryUGCResult(long query, int index, SteamUGCDetails details) {
        List<AmethystSteamRuntime.WorkshopEntry> entries = AmethystSteamRuntime.getUgcQueryResults(query);
        if (entries == null || index < 0 || index >= entries.size() || details == null) {
            return false;
        }
        AmethystSteamRuntime.WorkshopEntry entry = entries.get(index);
        details.publishedFileID = entry.publishedFileId;
        details.result = AmethystSteamRuntime.STEAM_RESULT_OK;
        details.fileType = 0; // Community
        details.title = entry.title;
        details.description = "";
        details.ownerID = AmethystSteamRuntime.getSteamId();
        details.timeCreated = entry.timeUpdatedSec;
        details.timeUpdated = entry.timeUpdatedSec;
        details.tagsTruncated = false;
        details.tags = entry.tags;
        details.fileHandle = 0L;
        details.previewFileHandle = 0L;
        details.fileName = "";
        details.fileSize = entry.sizeBytes > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) entry.sizeBytes;
        details.previewFileSize = 0;
        details.url = "";
        details.votesUp = 0;
        details.votesDown = 0;
        return true;
    }

    static String getQueryUGCPreviewURL(long query, int index) {
        return "";
    }

    static String getQueryUGCMetadata(long query, int index) {
        return "";
    }

    static long getQueryUGCStatistic(long query, int index, int statType) {
        return 0L;
    }

    static int getQueryUGCNumAdditionalPreviews(long query, int index) {
        return 0;
    }

    static boolean getQueryUGCAdditionalPreview(long query, int index, int previewIndex, SteamUGC.ItemAdditionalPreview previewData) {
        return false;
    }

    static int getQueryUGCNumKeyValueTags(long query, int index) {
        return 0;
    }

    static boolean getQueryUGCKeyValueTag(long query, int index, int keyValueTagIndex, String[] keyAndValue) {
        return false;
    }

    static boolean releaseQueryUserUGCRequest(long query) {
        return AmethystSteamRuntime.releaseUgcQuery(query);
    }

    static boolean addRequiredTag(long query, String tagName) {
        return true;
    }

    static boolean addExcludedTag(long query, String tagName) {
        return true;
    }

    static boolean setReturnOnlyIDs(long query, boolean returnOnlyIDs) {
        return true;
    }

    static boolean setReturnKeyValueTags(long query, boolean returnKeyValueTags) {
        return true;
    }

    static boolean setReturnLongDescription(long query, boolean returnLongDescription) {
        return true;
    }

    static boolean setReturnMetadata(long query, boolean returnMetadata) {
        return true;
    }

    static boolean setReturnChildren(long query, boolean returnChildren) {
        return true;
    }

    static boolean setReturnAdditionalPreviews(long query, boolean returnAdditionalPreviews) {
        return true;
    }

    static boolean setReturnTotalOnly(long query, boolean returnTotalOnly) {
        return true;
    }

    static boolean setReturnPlaytimeStats(long query, int days) {
        return true;
    }

    static boolean setLanguage(long query, String language) {
        return true;
    }

    static boolean setAllowCachedResponse(long query, int maxAgeSeconds) {
        return true;
    }

    static boolean setCloudFileNameFilter(long query, String matchCloudFileName) {
        return true;
    }

    static boolean setMatchAnyTag(long query, boolean matchAnyTag) {
        return true;
    }

    static boolean setSearchText(long query, String searchText) {
        return true;
    }

    static boolean setRankedByTrendDays(long query, int days) {
        return true;
    }

    static boolean addRequiredKeyValueTag(long query, String key, String value) {
        return true;
    }

    static long requestUGCDetails(long callback, final long publishedFileID, int maxAgeSeconds) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        final AmethystSteamRuntime.WorkshopEntry entry = AmethystSteamRuntime.findWorkshopEntry(publishedFileID);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    if (entry != null) {
                        int size = entry.sizeBytes > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) entry.sizeBytes;
                        adapter.onRequestUGCDetails(
                                entry.publishedFileId,
                                AmethystSteamRuntime.STEAM_RESULT_OK,
                                entry.title,
                                "",
                                0L,
                                0L,
                                "",
                                false,
                                0,
                                0,
                                AmethystSteamRuntime.getSteamId(),
                                entry.timeUpdatedSec,
                                size
                        );
                    } else {
                        adapter.onRequestUGCDetails(
                                publishedFileID,
                                AmethystSteamRuntime.STEAM_RESULT_FILE_NOT_FOUND,
                                "",
                                "",
                                0L,
                                0L,
                                "",
                                false,
                                0,
                                0,
                                0L,
                                0,
                                0
                        );
                    }
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static long createItem(long callback, int consumerAppID, int fileType) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onCreateItem(0L, false, AmethystSteamRuntime.STEAM_RESULT_FAIL);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static long startItemUpdate(int consumerAppID, long publishedFileID) {
        return 0L;
    }

    static boolean setItemTitle(long update, String title) {
        return false;
    }

    static boolean setItemDescription(long update, String description) {
        return false;
    }

    static boolean setItemUpdateLanguage(long update, String language) {
        return false;
    }

    static boolean setItemMetadata(long update, String metaData) {
        return false;
    }

    static boolean setItemVisibility(long update, int visibility) {
        return false;
    }

    static boolean setItemTags(long update, String[] tags, int numTags) {
        return false;
    }

    static boolean setItemContent(long update, String contentFolder) {
        return false;
    }

    static boolean setItemPreview(long update, String previewFile) {
        return false;
    }

    static boolean removeItemKeyValueTags(long update, String key) {
        return false;
    }

    static boolean addItemKeyValueTag(long update, String key, String value) {
        return false;
    }

    static long submitItemUpdate(long callback, long update, String changeNote) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onSubmitItemUpdate(0L, false, AmethystSteamRuntime.STEAM_RESULT_FAIL);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static int getItemUpdateProgress(long update, long[] bytesProcessedAndTotal) {
        return 0;
    }

    static long setUserItemVote(long callback, final long publishedFileID, final boolean voteUp) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onSetUserItemVote(publishedFileID, voteUp, AmethystSteamRuntime.STEAM_RESULT_OK);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static long getUserItemVote(long callback, final long publishedFileID) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onGetUserItemVote(publishedFileID, false, false, true, AmethystSteamRuntime.STEAM_RESULT_OK);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static long addItemToFavorites(long callback, int appID, final long publishedFileID) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onUserFavoriteItemsListChanged(publishedFileID, true, AmethystSteamRuntime.STEAM_RESULT_OK);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static long removeItemFromFavorites(long callback, int appID, final long publishedFileID) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onUserFavoriteItemsListChanged(publishedFileID, false, AmethystSteamRuntime.STEAM_RESULT_OK);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static long subscribeItem(long callback, final long publishedFileID) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    int result = AmethystSteamRuntime.findWorkshopEntry(publishedFileID) != null
                            ? AmethystSteamRuntime.STEAM_RESULT_OK
                            : AmethystSteamRuntime.STEAM_RESULT_FAIL;
                    adapter.onSubscribeItem(publishedFileID, result);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static long unsubscribeItem(long callback, final long publishedFileID) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onUnsubscribeItem(publishedFileID, AmethystSteamRuntime.STEAM_RESULT_FAIL);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static int getNumSubscribedItems() {
        return AmethystSteamRuntime.getWorkshopEntries().size();
    }

    static int getSubscribedItems(long[] files, int maxEntries) {
        if (files == null || maxEntries <= 0) {
            return 0;
        }
        List<AmethystSteamRuntime.WorkshopEntry> entries = AmethystSteamRuntime.getWorkshopEntries();
        int count = Math.min(Math.min(files.length, maxEntries), entries.size());
        for (int i = 0; i < count; i++) {
            files[i] = entries.get(i).publishedFileId;
        }
        return count;
    }

    static int getItemState(long publishedFileID) {
        return AmethystSteamRuntime.findWorkshopEntry(publishedFileID) != null
                ? (AmethystSteamRuntime.UGC_ITEM_STATE_SUBSCRIBED | AmethystSteamRuntime.UGC_ITEM_STATE_INSTALLED)
                : 0;
    }

    static boolean getItemInstallInfo(long publishedFileID, SteamUGC.ItemInstallInfo installInfo) {
        AmethystSteamRuntime.WorkshopEntry entry = AmethystSteamRuntime.findWorkshopEntry(publishedFileID);
        return entry != null && AmethystSteamRuntime.populateItemInstallInfo(installInfo, entry);
    }

    static boolean getItemDownloadInfo(long publishedFileID, long[] bytesDownloadedAndTotal) {
        AmethystSteamRuntime.WorkshopEntry entry = AmethystSteamRuntime.findWorkshopEntry(publishedFileID);
        if (entry == null || bytesDownloadedAndTotal == null || bytesDownloadedAndTotal.length < 2) {
            return false;
        }
        bytesDownloadedAndTotal[0] = entry.sizeBytes;
        bytesDownloadedAndTotal[1] = entry.sizeBytes;
        return true;
    }

    static long deleteItem(long callback, final long publishedFileID) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onDeleteItem(publishedFileID, AmethystSteamRuntime.STEAM_RESULT_FAIL);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static boolean downloadItem(long publishedFileID, boolean highPriority) {
        return AmethystSteamRuntime.findWorkshopEntry(publishedFileID) != null;
    }

    static boolean initWorkshopForGameServer(int workshopDepotID, String folder) {
        return false;
    }

    static void suspendDownloads(boolean suspend) {
    }

    static long startPlaytimeTracking(long callback, long[] publishedFileIDs, int numPublishedFileIDs) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onStartPlaytimeTracking(AmethystSteamRuntime.STEAM_RESULT_OK);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static long stopPlaytimeTracking(long callback, long[] publishedFileIDs, int numPublishedFileIDs) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onStopPlaytimeTracking(AmethystSteamRuntime.STEAM_RESULT_OK);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static long stopPlaytimeTrackingForAllItems(long callback) {
        final SteamUGCCallbackAdapter adapter = AmethystSteamRuntime.getCallback(callback, SteamUGCCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onStopPlaytimeTrackingForAllItems(AmethystSteamRuntime.STEAM_RESULT_OK);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }
}
