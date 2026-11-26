package com.codedisaster.steamworks;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

final class SteamRemoteStorageNative {
    private static final ConcurrentHashMap<Long, byte[]> ASYNC_READS = new ConcurrentHashMap<Long, byte[]>();

    SteamRemoteStorageNative() {
    }

    static long createCallback(SteamRemoteStorageCallbackAdapter callback) {
        return AmethystSteamRuntime.registerCallback(callback);
    }

    static boolean fileWrite(String name, ByteBuffer data, int bufferOffset, int bufferSize) {
        File file = AmethystSteamRuntime.resolveRemoteStorageFile(name);
        if (file == null || data == null || bufferSize < 0) return false;
        byte[] bytes = extractBytes(data, bufferOffset, bufferSize);
        if (bytes == null) return false;
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(file, false)) {
            out.write(bytes);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    static int fileRead(String name, ByteBuffer buffer, int bufferOffset, int bufferSize) {
        File file = AmethystSteamRuntime.resolveRemoteStorageFile(name);
        if (file == null || !file.isFile() || buffer == null || bufferSize <= 0) return 0;
        byte[] raw = readBytes(file);
        if (raw == null) return 0;
        int count = Math.min(raw.length, bufferSize);
        ByteBuffer dup = buffer.duplicate();
        dup.position(bufferOffset);
        dup.put(raw, 0, count);
        return count;
    }

    static long fileWriteAsync(long callback, String name, ByteBuffer data, int bufferOffset, int bufferSize) {
        final boolean ok = fileWrite(name, data, bufferOffset, bufferSize);
        final SteamRemoteStorageCallbackAdapter adapter =
                AmethystSteamRuntime.getCallback(callback, SteamRemoteStorageCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onFileWriteAsyncComplete(ok ? AmethystSteamRuntime.STEAM_RESULT_OK : AmethystSteamRuntime.STEAM_RESULT_FAIL);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static long fileReadAsync(long callback, String name, final int offset, final int toRead) {
        final long apiCall = AmethystSteamRuntime.nextHandle();
        File file = AmethystSteamRuntime.resolveRemoteStorageFile(name);
        byte[] raw = file != null && file.isFile() ? readBytes(file) : null;
        final int result;
        final int readCount;
        if (raw == null || offset < 0 || offset > raw.length) {
            result = AmethystSteamRuntime.STEAM_RESULT_FILE_NOT_FOUND;
            readCount = 0;
        } else {
            readCount = Math.min(Math.max(0, toRead), raw.length - offset);
            byte[] slice = new byte[readCount];
            System.arraycopy(raw, offset, slice, 0, readCount);
            ASYNC_READS.put(apiCall, slice);
            result = AmethystSteamRuntime.STEAM_RESULT_OK;
        }
        final SteamRemoteStorageCallbackAdapter adapter =
                AmethystSteamRuntime.getCallback(callback, SteamRemoteStorageCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onFileReadAsyncComplete(apiCall, result, offset, readCount);
                }
            });
        }
        return apiCall;
    }

    static boolean fileReadAsyncComplete(long readCall, ByteBuffer buffer, long bufferOffset, int toRead) {
        byte[] slice = ASYNC_READS.remove(readCall);
        if (slice == null || buffer == null) return false;
        int count = Math.min(slice.length, Math.max(0, toRead));
        ByteBuffer dup = buffer.duplicate();
        dup.position((int) bufferOffset);
        dup.put(slice, 0, count);
        return true;
    }

    static boolean fileForget(String name) {
        return fileDelete(name);
    }

    static boolean fileDelete(String name) {
        File file = AmethystSteamRuntime.resolveRemoteStorageFile(name);
        return file != null && file.isFile() && file.delete();
    }

    static long fileShare(long callback, String name) {
        final SteamRemoteStorageCallbackAdapter adapter =
                AmethystSteamRuntime.getCallback(callback, SteamRemoteStorageCallbackAdapter.class);
        if (adapter != null) {
            AmethystSteamRuntime.enqueueCallback(new Runnable() {
                @Override
                public void run() {
                    adapter.onFileShareResult(0L, "", AmethystSteamRuntime.STEAM_RESULT_FAIL);
                }
            });
        }
        return AmethystSteamRuntime.nextHandle();
    }

    static boolean setSyncPlatforms(String name, int remoteStoragePlatform) {
        return true;
    }

    static long fileWriteStreamOpen(String name) {
        return 0L;
    }

    static boolean fileWriteStreamWriteChunk(long stream, ByteBuffer data, int bufferOffset, int bufferSize) {
        return false;
    }

    static boolean fileWriteStreamClose(long stream) {
        return false;
    }

    static boolean fileWriteStreamCancel(long stream) {
        return false;
    }

    static boolean fileExists(String name) {
        File file = AmethystSteamRuntime.resolveRemoteStorageFile(name);
        return file != null && file.isFile();
    }

    static boolean filePersisted(String name) {
        return fileExists(name);
    }

    static int getFileSize(String name) {
        File file = AmethystSteamRuntime.resolveRemoteStorageFile(name);
        if (file == null || !file.isFile()) return 0;
        long len = file.length();
        return len > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) len;
    }

    static long getFileTimestamp(String name) {
        File file = AmethystSteamRuntime.resolveRemoteStorageFile(name);
        return file != null && file.isFile() ? Math.max(0L, file.lastModified() / 1000L) : 0L;
    }

    static int getSyncPlatforms(String name) {
        return -1; // All
    }

    static int getFileCount() {
        return AmethystSteamRuntime.listRemoteStorageFiles().size();
    }

    static String getFileNameAndSize(int index, int[] sizes) {
        List<File> files = AmethystSteamRuntime.listRemoteStorageFiles();
        if (index < 0 || index >= files.size()) {
            if (sizes != null && sizes.length > 0) sizes[0] = 0;
            return "";
        }
        File file = files.get(index);
        if (sizes != null && sizes.length > 0) {
            long len = file.length();
            sizes[0] = len > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) len;
        }
        File root = AmethystSteamRuntime.getRemoteStorageDir();
        String rel = root.toPath().relativize(file.toPath()).toString().replace('\\', '/');
        return rel;
    }

    static boolean getQuota(long[] totalBytes, long[] availableBytes) {
        long quota = 100L * 1024L * 1024L;
        if (totalBytes != null && totalBytes.length > 0) totalBytes[0] = quota;
        if (availableBytes != null && availableBytes.length > 0) availableBytes[0] = quota;
        return true;
    }

    static boolean isCloudEnabledForAccount() {
        return true;
    }

    static boolean isCloudEnabledForApp() {
        return AmethystSteamRuntime.isCloudEnabledForApp();
    }

    static void setCloudEnabledForApp(boolean enabled) {
        AmethystSteamRuntime.setCloudEnabledForApp(enabled);
    }

    static long ugcDownload(long callback, long content, int priority) {
        return AmethystSteamRuntime.nextHandle();
    }

    static boolean getUGCDownloadProgress(long content, int[] bytesDownloaded, int[] bytesExpected) {
        return false;
    }

    static int ugcRead(long content, ByteBuffer buffer, int bufferOffset, int dataToRead, int offset, int action) {
        return 0;
    }

    static int getCachedUGCCount() {
        return 0;
    }

    static long getCachedUGCHandle(int cachedContent) {
        return 0L;
    }

    static long publishWorkshopFile(long callback, String file, String previewFile, int consumerAppID, String title, String description, int visibility, String[] tags, int numTags, int workshopFileType) {
        return AmethystSteamRuntime.nextHandle();
    }

    static long createPublishedFileUpdateRequest(long publishedFileID) {
        return 0L;
    }

    static boolean updatePublishedFileFile(long updateHandle, String file) {
        return false;
    }

    static boolean updatePublishedFilePreviewFile(long updateHandle, String previewFile) {
        return false;
    }

    static boolean updatePublishedFileTitle(long updateHandle, String title) {
        return false;
    }

    static boolean updatePublishedFileDescription(long updateHandle, String description) {
        return false;
    }

    static boolean updatePublishedFileVisibility(long updateHandle, int visibility) {
        return false;
    }

    static boolean updatePublishedFileTags(long updateHandle, String[] tags, int numTags) {
        return false;
    }

    static long commitPublishedFileUpdate(long callback, long updateHandle) {
        return AmethystSteamRuntime.nextHandle();
    }

    private static byte[] extractBytes(ByteBuffer data, int offset, int size) {
        if (offset < 0 || size < 0 || offset + size > data.capacity()) return null;
        byte[] out = new byte[size];
        ByteBuffer dup = data.duplicate();
        dup.position(offset);
        dup.get(out);
        return out;
    }

    private static byte[] readBytes(File file) {
        long len = file.length();
        if (len < 0L || len > Integer.MAX_VALUE) return null;
        byte[] out = new byte[(int) len];
        try (FileInputStream in = new FileInputStream(file)) {
            int pos = 0;
            while (pos < out.length) {
                int read = in.read(out, pos, out.length - pos);
                if (read < 0) break;
                pos += read;
            }
            return out;
        } catch (IOException ignored) {
            return null;
        }
    }
}
