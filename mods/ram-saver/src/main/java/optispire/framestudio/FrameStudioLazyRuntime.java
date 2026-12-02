package optispire.framestudio;

import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.RealTexture;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.glutils.PixmapTextureData;
import optispire.RamSaverDiag;

import java.io.File;
import java.io.IOException;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Runtime manager for lazy {@code com.sts1.framestudio} SFF v2 sprite frames.
 *
 * <p>Avoids eager decoding of every SFF v2 frame into permanent native {@link Pixmap} instances at
 * startup, uploads frame textures on demand while immediately freeing the temporary {@link Pixmap},
 * and bounds live GL textures with a render-frame-safe LRU and idle-expiration cache.
 */
public final class FrameStudioLazyRuntime {
    public static final String ENABLED_PROPERTY = "ramsaver.framestudio.enabled";
    public static final String CACHE_MB_PROPERTY = "ramsaver.framestudio.cache_mb";
    public static final String IDLE_SECONDS_PROPERTY = "ramsaver.framestudio.idle_seconds";
    public static final String DISK_CACHE_PROPERTY = "ramsaver.framestudio.disk_cache";

    private static final long MIB = 1024L * 1024L;
    private static final long NANOS_PER_SECOND = 1_000_000_000L;

    private static volatile boolean enabled = readBoolean(ENABLED_PROPERTY, true);
    private static volatile boolean diskCacheEnabled = readBoolean(DISK_CACHE_PROPERTY, true);
    private static volatile long maxCacheBytes = readLong(CACHE_MB_PROPERTY, 24L, 4L, 256L) * MIB;
    private static volatile long idleNanos = readLong(IDLE_SECONDS_PROPERTY, 15L, 1L, 300L) * NANOS_PER_SECOND;

    private static final Object LOCK = new Object();
    private static final WeakHashMap<Object, LazyFrameHandle> LAZY_FRAMES = new WeakHashMap<Object, LazyFrameHandle>();
    private static final ReferenceQueue<Object> FRAME_GC_QUEUE = new ReferenceQueue<Object>();
    private static final Map<FrameGcRef, LazyFrameHandle> GC_REFS = new HashMap<FrameGcRef, LazyFrameHandle>();
    private static final LinkedHashMap<LazyFrameHandle, CachedTexture> TEXTURE_CACHE =
            new LinkedHashMap<LazyFrameHandle, CachedTexture>(16, 0.75f, true);

    private static volatile boolean hasActiveWork;
    private static long cachedTextureBytes;
    private static long renderFrameCounter = 1L;
    private static Pixmap sentinelPixmap;
    private static Texture fallbackTexture;

    private static volatile LongSupplier clock = System::nanoTime;
    private static volatile Supplier<Pixmap> sentinelPixmapFactory =
            () -> new Pixmap(1, 1, Pixmap.Format.RGBA8888);
    private static volatile FramePixmapDecoder framePixmapDecoder =
            (archive, descriptor) -> archive.decodeFramePixmap(descriptor);
    private static volatile TextureUploader textureUploader =
            (pixmap, disposeAfterUpload) -> uploadPixmapTexture(pixmap, disposeAfterUpload);
    private static volatile TextureFilterApplier textureFilterApplier =
            (texture, nearest) -> {
                Texture.TextureFilter filter = nearest ? Texture.TextureFilter.Nearest : Texture.TextureFilter.Linear;
                texture.setFilter(filter, filter);
            };
    private static volatile TextureDisposer textureDisposer =
            texture -> {
                if (texture != null) {
                    texture.dispose();
                }
            };
    private static volatile Supplier<Texture> fallbackTextureFactory =
            () -> {
                Pixmap px = new Pixmap(1, 1, Pixmap.Format.RGBA8888);
                px.setColor(0f, 0f, 0f, 0f);
                px.fill();
                return uploadPixmapTexture(px, true);
            };
    private static volatile File cacheRootOverride;

    private static volatile FrameStudioBindings cachedBindings;

    private FrameStudioLazyRuntime() {
    }

    public static boolean isEnabled() {
        return enabled;
    }

    /**
     * Attempts to load an SFF v2 {@link FileHandle} lazily as a {@code LoadResult<SffProject>}.
     * Returns {@code null} for non-SFFv2 inputs, when disabled, or if bindings are unavailable,
     * allowing the caller to fall back cleanly to the original {@code SffReader.read}.
     */
    public static Object tryReadLazy(FileHandle file, ClassLoader targetLoader) {
        if (!enabled || file == null) {
            return null;
        }
        long started = clock.getAsLong();
        ClassLoader loader = targetLoader != null ? targetLoader : Thread.currentThread().getContextClassLoader();
        if (loader == null) {
            loader = FrameStudioLazyRuntime.class.getClassLoader();
        }
        FrameStudioBindings bindings = resolveBindings(loader);
        if (bindings == null) {
            return null;
        }

        SffV2Archive archive;
        try {
            archive = SffV2Archive.open(file, cacheRootOverride, diskCacheEnabled, loader);
        } catch (IOException | RuntimeException e) {
            if (RamSaverDiag.enabled()) {
                RamSaverDiag.logRepeat(
                        "framestudio_lazy_open_fallback",
                        file.path(),
                        "error=" + e.getClass().getName() + ":" + RamSaverDiag.safe(e.getMessage())
                );
            }
            return null;
        }
        if (archive == null) {
            return null;
        }

        try {
            return buildLazyLoadResult(archive, bindings, started);
        } catch (Throwable t) {
            archive.close();
            if (RamSaverDiag.enabled()) {
                RamSaverDiag.logRepeat(
                        "framestudio_lazy_build_fallback",
                        file.path(),
                        "error=" + t.getClass().getName() + ":" + RamSaverDiag.safe(t.getMessage())
                );
            }
            return null;
        }
    }

    static Object buildLazyLoadResult(SffV2Archive archive, FrameStudioBindings bindings, long startedNanos) throws Exception {
        Pixmap sentinel = getOrCreateSentinelPixmap();
        Object project = bindings.projectCtor.newInstance();
        Object loadResult = bindings.loadResultCtor.newInstance(project);

        for (String warning : archive.warnings()) {
            bindings.loadResultWarn.invoke(loadResult, warning);
        }

        List<SffV2Archive.FrameDescriptor> descriptors = archive.frames();
        ManagedArchive managedArchive = new ManagedArchive(archive, 0);
        Map<Integer, Object> groupsById = new HashMap<Integer, Object>();
        long totalEstimatedRgbaBytes = 0L;

        for (SffV2Archive.FrameDescriptor desc : descriptors) {
            Object group = groupsById.get(desc.group);
            if (group == null) {
                group = bindings.projectAddGroup.invoke(project, desc.group);
                groupsById.put(desc.group, group);
            }
            Object frame = bindings.frameCtor.newInstance(
                    desc.image,
                    sentinel,
                    desc.sourceName,
                    desc.originX,
                    desc.originY
            );
            registerLazyFrame(frame, managedArchive, desc, false, bindings);
            bindings.groupAddFrame.invoke(group, frame);
            totalEstimatedRgbaBytes += desc.estimatedRgbaBytes();
        }

        if (descriptors.isEmpty()) {
            archive.close();
        }

        bindings.projectSetSourcePath.invoke(project, archive.sourcePath());
        bindings.projectSortGroups.invoke(project);

        long elapsedMs = Math.max(0L, (clock.getAsLong() - startedNanos) / 1_000_000L);
        System.out.println(
                "[ram-saver] framestudio lazy sff2 indexed path=" + archive.sourcePath()
                        + " frames=" + descriptors.size()
                        + " estimatedRgbaMb=" + String.format(Locale.ROOT, "%.1f", totalEstimatedRgbaBytes / (double) MIB)
                        + " sourceMb=" + String.format(Locale.ROOT, "%.1f", archive.sourceByteLength() / (double) MIB)
                        + " diskBacked=" + archive.isDiskBacked()
                        + " cacheBudgetMb=" + (maxCacheBytes / MIB)
                        + " elapsedMs=" + elapsedMs
        );
        return loadResult;
    }

    public static Integer tryGetWidth(Object spriteFrame) {
        LazyFrameHandle handle = lookupHandle(spriteFrame);
        return handle == null ? null : handle.descriptor.width;
    }

    public static Integer tryGetHeight(Object spriteFrame) {
        LazyFrameHandle handle = lookupHandle(spriteFrame);
        return handle == null ? null : handle.descriptor.height;
    }

    public static void onSetNearestFilter(Object spriteFrame, boolean nearest) {
        Texture liveTexture = null;
        synchronized (LOCK) {
            LazyFrameHandle handle = LAZY_FRAMES.get(spriteFrame);
            if (handle == null || handle.disposed) {
                return;
            }
            handle.nearestFilter = nearest;
            CachedTexture cached = TEXTURE_CACHE.get(handle);
            if (cached != null && cached.nearestFilter != nearest) {
                cached.nearestFilter = nearest;
                liveTexture = cached.texture;
            }
        }
        if (liveTexture != null) {
            textureFilterApplier.apply(liveTexture, nearest);
        }
    }

    public static Texture tryGetTexture(Object spriteFrame) {
        LazyFrameHandle handle;
        boolean nearest;
        Pixmap existingMaterialized;
        long now = clock.getAsLong();

        synchronized (LOCK) {
            handle = LAZY_FRAMES.get(spriteFrame);
            if (handle == null) {
                return null;
            }
            if (handle.disposed) {
                return getOrCreateFallbackTextureLocked();
            }
            CachedTexture hit = TEXTURE_CACHE.get(handle);
            if (hit != null) {
                hit.lastUsedFrame = renderFrameCounter;
                hit.lastUsedNanos = now;
                if (hit.nearestFilter != handle.nearestFilter) {
                    hit.nearestFilter = handle.nearestFilter;
                    textureFilterApplier.apply(hit.texture, hit.nearestFilter);
                }
                return hit.texture;
            }
            nearest = handle.nearestFilter;
            existingMaterialized = handle.materializedPixmap;
        }

        // Cache miss: decode outside lock, then upload on the GL thread.
        Pixmap decoded = existingMaterialized;
        boolean disposePixmapAfterUpload = false;
        if (decoded == null) {
            try {
                decoded = framePixmapDecoder.decode(handle.archive.archive, handle.descriptor);
                disposePixmapAfterUpload = true;
            } catch (IOException | RuntimeException e) {
                logDecodeFailureOnce(handle, e);
                synchronized (LOCK) {
                    return getOrCreateFallbackTextureLocked();
                }
            }
        }
        if (decoded == null) {
            logDecodeFailureOnce(handle, null);
            synchronized (LOCK) {
                return getOrCreateFallbackTextureLocked();
            }
        }

        Texture uploaded;
        try {
            uploaded = textureUploader.upload(decoded, disposePixmapAfterUpload);
        } catch (RuntimeException | Error e) {
            if (disposePixmapAfterUpload) {
                safeDisposePixmap(decoded);
            }
            throw e;
        }
        if (uploaded == null) {
            if (disposePixmapAfterUpload) {
                safeDisposePixmap(decoded);
            }
            synchronized (LOCK) {
                return getOrCreateFallbackTextureLocked();
            }
        }

        textureFilterApplier.apply(uploaded, nearest);

        List<Texture> toDispose = null;
        Texture result = uploaded;
        synchronized (LOCK) {
            if (handle.disposed) {
                toDispose = new ArrayList<Texture>(1);
                toDispose.add(uploaded);
                result = getOrCreateFallbackTextureLocked();
            } else {
                CachedTexture existing = TEXTURE_CACHE.get(handle);
                if (existing != null) {
                    existing.lastUsedFrame = renderFrameCounter;
                    existing.lastUsedNanos = clock.getAsLong();
                    toDispose = new ArrayList<Texture>(1);
                    toDispose.add(uploaded);
                    result = existing.texture;
                } else {
                    long bytes = handle.descriptor.estimatedRgbaBytes();
                    CachedTexture entry = new CachedTexture(uploaded, bytes, renderFrameCounter, clock.getAsLong(), nearest);
                    TEXTURE_CACHE.put(handle, entry);
                    cachedTextureBytes += bytes;
                    hasActiveWork = true;
                    toDispose = evictOverBudgetOlderFramesLocked(renderFrameCounter);
                }
            }
        }

        disposeTextures(toDispose);
        return result;
    }

    public static Pixmap tryGetPixmap(Object spriteFrame) {
        LazyFrameHandle handle;
        synchronized (LOCK) {
            handle = LAZY_FRAMES.get(spriteFrame);
            if (handle == null) {
                return null;
            }
            if (handle.materializedPixmap != null) {
                return handle.materializedPixmap;
            }
            if (handle.disposed) {
                return getOrCreateSentinelPixmap();
            }
        }

        Pixmap decoded;
        try {
            decoded = framePixmapDecoder.decode(handle.archive.archive, handle.descriptor);
        } catch (IOException | RuntimeException e) {
            logDecodeFailureOnce(handle, e);
            return getOrCreateSentinelPixmap();
        }
        if (decoded == null) {
            logDecodeFailureOnce(handle, null);
            return getOrCreateSentinelPixmap();
        }

        synchronized (LOCK) {
            if (handle.disposed) {
                safeDisposePixmap(decoded);
                return getOrCreateSentinelPixmap();
            }
            if (handle.materializedPixmap != null) {
                safeDisposePixmap(decoded);
                return handle.materializedPixmap;
            }
            handle.materializedPixmap = decoded;
            return decoded;
        }
    }

    @SuppressWarnings("unchecked")
    public static Texture tryGetThumbnailTexture(Object spriteFrame, int maxSize) {
        LazyFrameHandle handle = lookupHandle(spriteFrame);
        if (handle == null) {
            return null;
        }
        int target = Math.max(8, maxSize);
        Map<Integer, Texture> thumbnails = readThumbnailsMap(spriteFrame, handle.bindings);
        if (thumbnails != null) {
            Texture cached = thumbnails.get(target);
            if (cached != null) {
                return cached;
            }
        }

        Pixmap full = null;
        boolean ownsFull = false;
        synchronized (LOCK) {
            if (handle.disposed) {
                return getOrCreateFallbackTextureLocked();
            }
            if (handle.materializedPixmap != null) {
                full = handle.materializedPixmap;
            }
        }
        if (full == null) {
            try {
                full = framePixmapDecoder.decode(handle.archive.archive, handle.descriptor);
                ownsFull = true;
            } catch (IOException | RuntimeException e) {
                logDecodeFailureOnce(handle, e);
                synchronized (LOCK) {
                    return getOrCreateFallbackTextureLocked();
                }
            }
        }
        if (full == null) {
            synchronized (LOCK) {
                return getOrCreateFallbackTextureLocked();
            }
        }

        Pixmap small = null;
        try {
            int width = full.getWidth();
            int height = full.getHeight();
            float scale = Math.min(1.0f, (float) target / (float) Math.max(1, Math.max(width, height)));
            int thumbWidth = Math.max(1, Math.round(width * scale));
            int thumbHeight = Math.max(1, Math.round(height * scale));
            small = new Pixmap(thumbWidth, thumbHeight, Pixmap.Format.RGBA8888);
            Pixmap.Blending prevBlending = Pixmap.getBlending();
            try {
                Pixmap.setBlending(Pixmap.Blending.None);
                small.drawPixmap(full, 0, 0, width, height, 0, 0, thumbWidth, thumbHeight);
            } finally {
                Pixmap.setBlending(prevBlending);
            }
            Texture texture = textureUploader.upload(small, true);
            small = null; // owned & disposed by upload
            textureFilterApplier.apply(texture, handle.nearestFilter);
            if (thumbnails != null) {
                thumbnails.put(target, texture);
            }
            return texture;
        } catch (RuntimeException | Error e) {
            if (small != null) {
                safeDisposePixmap(small);
            }
            throw e;
        } finally {
            if (ownsFull) {
                safeDisposePixmap(full);
            }
        }
    }

    public static Object tryCopy(Object spriteFrame, int newImageId) {
        LazyFrameHandle sourceHandle;
        synchronized (LOCK) {
            sourceHandle = LAZY_FRAMES.get(spriteFrame);
            if (sourceHandle == null || sourceHandle.disposed) {
                return null;
            }
        }
        FrameStudioBindings bindings = sourceHandle.bindings;
        try {
            int originX = bindings.frameOriginX.getInt(spriteFrame);
            int originY = bindings.frameOriginY.getInt(spriteFrame);
            boolean nearest = bindings.frameNearestFilter.getBoolean(spriteFrame);
            String sourceName = (String) bindings.frameSourceName.get(spriteFrame);
            Pixmap sentinel = getOrCreateSentinelPixmap();
            Object clone = bindings.frameCtor.newInstance(
                    newImageId,
                    sentinel,
                    sourceName,
                    originX,
                    originY
            );
            bindings.frameNearestFilter.setBoolean(clone, nearest);
            registerLazyFrame(clone, sourceHandle.archive, sourceHandle.descriptor, nearest, bindings);
            return clone;
        } catch (Exception e) {
            if (RamSaverDiag.enabled()) {
                RamSaverDiag.logRepeat(
                        "framestudio_lazy_copy_fallback",
                        sourceHandle.descriptor.sourceName,
                        "error=" + e.getClass().getName() + ":" + RamSaverDiag.safe(e.getMessage())
                );
            }
            return null;
        }
    }

    /**
     * Handles {@code SpriteFrame.dispose()} for lazy frames without disposing the shared sentinel
     * {@link Pixmap}. Returns {@code true} if the frame was managed lazily and disposal was handled.
     */
    public static boolean tryDispose(Object spriteFrame) {
        LazyFrameHandle handle;
        Texture cachedTexture = null;
        Pixmap materialized = null;
        SffV2Archive archiveToClose = null;

        synchronized (LOCK) {
            handle = LAZY_FRAMES.remove(spriteFrame);
            if (handle == null) {
                return false;
            }
            if (!handle.disposed) {
                handle.disposed = true;
                if (handle.gcRef != null) {
                    GC_REFS.remove(handle.gcRef);
                    handle.gcRef.clear();
                    handle.gcRef = null;
                }
                CachedTexture removed = TEXTURE_CACHE.remove(handle);
                if (removed != null) {
                    cachedTextureBytes = Math.max(0L, cachedTextureBytes - removed.estimatedBytes);
                    cachedTexture = removed.texture;
                }
                materialized = handle.materializedPixmap;
                handle.materializedPixmap = null;
                archiveToClose = handle.archive.releaseRef();
                updateHasActiveWorkLocked();
            }
        }

        disposeThumbnails(spriteFrame, handle.bindings);
        if (cachedTexture != null) {
            safeDisposeTexture(cachedTexture);
        }
        if (materialized != null) {
            safeDisposePixmap(materialized);
        }
        if (archiveToClose != null) {
            archiveToClose.close();
        }
        return true;
    }

    /**
     * Called once per frame from {@code RamSaver.update()} after rendering completes.
     * Safely disposes GC'd lazy frames, idle-expired textures, and any over-budget textures.
     */
    public static void onRenderFrameEnd() {
        if (!hasActiveWork) {
            return;
        }
        long now = clock.getAsLong();
        List<Texture> texturesToDispose = null;
        List<Pixmap> pixmapsToDispose = null;
        List<SffV2Archive> archivesToClose = null;

        synchronized (LOCK) {
            renderFrameCounter++;

            // 1. Reclaim frames whose SpriteFrame object was GC'd without an explicit dispose().
            FrameGcRef ref;
            while ((ref = (FrameGcRef) FRAME_GC_QUEUE.poll()) != null) {
                LazyFrameHandle handle = GC_REFS.remove(ref);
                if (handle == null || handle.disposed) {
                    continue;
                }
                handle.disposed = true;
                handle.gcRef = null;
                CachedTexture removed = TEXTURE_CACHE.remove(handle);
                if (removed != null) {
                    cachedTextureBytes = Math.max(0L, cachedTextureBytes - removed.estimatedBytes);
                    if (texturesToDispose == null) {
                        texturesToDispose = new ArrayList<Texture>();
                    }
                    texturesToDispose.add(removed.texture);
                }
                if (handle.materializedPixmap != null) {
                    if (pixmapsToDispose == null) {
                        pixmapsToDispose = new ArrayList<Pixmap>();
                    }
                    pixmapsToDispose.add(handle.materializedPixmap);
                    handle.materializedPixmap = null;
                }
                SffV2Archive closeCandidate = handle.archive.releaseRef();
                if (closeCandidate != null) {
                    if (archivesToClose == null) {
                        archivesToClose = new ArrayList<SffV2Archive>();
                    }
                    archivesToClose.add(closeCandidate);
                }
            }

            // 2. Evict idle-expired and over-budget GL textures safely between rendered frames.
            if (!TEXTURE_CACHE.isEmpty()) {
                Iterator<Map.Entry<LazyFrameHandle, CachedTexture>> it = TEXTURE_CACHE.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<LazyFrameHandle, CachedTexture> entry = it.next();
                    CachedTexture cached = entry.getValue();
                    boolean idleExpired = (now - cached.lastUsedNanos) >= idleNanos;
                    boolean overBudget = cachedTextureBytes > maxCacheBytes && cached.lastUsedFrame < renderFrameCounter;
                    if (!idleExpired && !overBudget) {
                        // LinkedHashMap is access-ordered: once we hit a non-expired entry within budget, stop.
                        break;
                    }
                    it.remove();
                    cachedTextureBytes = Math.max(0L, cachedTextureBytes - cached.estimatedBytes);
                    if (texturesToDispose == null) {
                        texturesToDispose = new ArrayList<Texture>();
                    }
                    texturesToDispose.add(cached.texture);
                }
            }

            updateHasActiveWorkLocked();
        }

        disposeTextures(texturesToDispose);
        if (pixmapsToDispose != null) {
            for (Pixmap pm : pixmapsToDispose) {
                safeDisposePixmap(pm);
            }
        }
        if (archivesToClose != null) {
            for (SffV2Archive archive : archivesToClose) {
                archive.close();
            }
        }
    }

    private static List<Texture> evictOverBudgetOlderFramesLocked(long currentFrame) {
        if (cachedTextureBytes <= maxCacheBytes || TEXTURE_CACHE.isEmpty()) {
            return null;
        }
        List<Texture> evicted = null;
        Iterator<Map.Entry<LazyFrameHandle, CachedTexture>> it = TEXTURE_CACHE.entrySet().iterator();
        while (cachedTextureBytes > maxCacheBytes && it.hasNext()) {
            Map.Entry<LazyFrameHandle, CachedTexture> entry = it.next();
            CachedTexture cached = entry.getValue();
            if (cached.lastUsedFrame >= currentFrame) {
                // Never dispose a texture that might still be queued in an unflushed SpriteBatch.
                continue;
            }
            it.remove();
            cachedTextureBytes = Math.max(0L, cachedTextureBytes - cached.estimatedBytes);
            if (evicted == null) {
                evicted = new ArrayList<Texture>();
            }
            evicted.add(cached.texture);
        }
        return evicted;
    }

    private static void registerLazyFrame(
            Object frame,
            ManagedArchive managedArchive,
            SffV2Archive.FrameDescriptor descriptor,
            boolean nearestFilter,
            FrameStudioBindings bindings
    ) {
        synchronized (LOCK) {
            managedArchive.addRef();
            LazyFrameHandle handle = new LazyFrameHandle(managedArchive, descriptor, nearestFilter, bindings);
            FrameGcRef gcRef = new FrameGcRef(frame, FRAME_GC_QUEUE);
            handle.gcRef = gcRef;
            LAZY_FRAMES.put(frame, handle);
            GC_REFS.put(gcRef, handle);
            hasActiveWork = true;
        }
    }

    private static LazyFrameHandle lookupHandle(Object spriteFrame) {
        if (spriteFrame == null) {
            return null;
        }
        synchronized (LOCK) {
            return LAZY_FRAMES.get(spriteFrame);
        }
    }

    private static void updateHasActiveWorkLocked() {
        hasActiveWork = !TEXTURE_CACHE.isEmpty() || !GC_REFS.isEmpty();
    }

    private static Pixmap getOrCreateSentinelPixmap() {
        synchronized (LOCK) {
            if (sentinelPixmap == null) {
                sentinelPixmap = sentinelPixmapFactory.get();
            }
            return sentinelPixmap;
        }
    }

    private static Texture getOrCreateFallbackTextureLocked() {
        if (fallbackTexture == null) {
            fallbackTexture = fallbackTextureFactory.get();
        }
        return fallbackTexture;
    }

    private static Texture uploadPixmapTexture(Pixmap pixmap, boolean disposeAfterUpload) {
        PixmapTextureData data = new PixmapTextureData(pixmap, null, false, disposeAfterUpload);
        return new RealTexture(data);
    }

    private static void disposeTextures(List<Texture> textures) {
        if (textures == null) {
            return;
        }
        for (Texture texture : textures) {
            safeDisposeTexture(texture);
        }
    }

    private static void safeDisposeTexture(Texture texture) {
        if (texture == null) {
            return;
        }
        try {
            textureDisposer.dispose(texture);
        } catch (RuntimeException ignored) {
        }
    }

    private static void safeDisposePixmap(Pixmap pixmap) {
        if (pixmap == null) {
            return;
        }
        synchronized (LOCK) {
            if (pixmap == sentinelPixmap) {
                return;
            }
        }
        try {
            pixmap.dispose();
        } catch (RuntimeException ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<Integer, Texture> readThumbnailsMap(Object spriteFrame, FrameStudioBindings bindings) {
        if (bindings == null || bindings.frameThumbnails == null) {
            return null;
        }
        try {
            Object raw = bindings.frameThumbnails.get(spriteFrame);
            return raw instanceof Map ? (Map<Integer, Texture>) raw : null;
        } catch (IllegalAccessException e) {
            return null;
        }
    }

    private static void disposeThumbnails(Object spriteFrame, FrameStudioBindings bindings) {
        Map<Integer, Texture> thumbnails = readThumbnailsMap(spriteFrame, bindings);
        if (thumbnails == null || thumbnails.isEmpty()) {
            return;
        }
        for (Texture texture : thumbnails.values()) {
            safeDisposeTexture(texture);
        }
        thumbnails.clear();
    }

    private static void logDecodeFailureOnce(LazyFrameHandle handle, Throwable error) {
        if (handle.loggedDecodeFailure) {
            return;
        }
        handle.loggedDecodeFailure = true;
        System.out.println(
                "[ram-saver] framestudio lazy frame decode failed source=" + RamSaverDiag.safe(handle.descriptor.sourceName)
                        + " format=" + handle.descriptor.format
                        + " size=" + handle.descriptor.width + "x" + handle.descriptor.height
                        + (error == null ? "" : " error=" + error.getClass().getName() + ":" + RamSaverDiag.safe(error.getMessage()))
        );
    }

    static FrameStudioBindings resolveBindings(ClassLoader loader) {
        FrameStudioBindings existing = cachedBindings;
        if (existing != null && existing.classLoader == loader) {
            return existing;
        }
        try {
            Class<?> loadResultCls = Class.forName("com.sts1.framestudio.format.LoadResult", false, loader);
            Class<?> projectCls = Class.forName("com.sts1.framestudio.model.SffProject", false, loader);
            Class<?> groupCls = Class.forName("com.sts1.framestudio.model.SpriteGroup", false, loader);
            Class<?> frameCls = Class.forName("com.sts1.framestudio.model.SpriteFrame", false, loader);

            Constructor<?> loadResultCtor = loadResultCls.getConstructor(Object.class);
            Method loadResultWarn = loadResultCls.getMethod("warn", String.class);
            Constructor<?> projectCtor = projectCls.getConstructor();
            Method projectAddGroup = projectCls.getMethod("addGroup", int.class);
            Method projectSetSourcePath = projectCls.getMethod("setSourcePath", String.class);
            Method projectSortGroups = projectCls.getMethod("sortGroups");
            Method groupAddFrame = groupCls.getMethod("addFrame", frameCls);
            Constructor<?> frameCtor = frameCls.getConstructor(int.class, Pixmap.class, String.class, int.class, int.class);

            Field frameOriginX = frameCls.getDeclaredField("originX");
            frameOriginX.setAccessible(true);
            Field frameOriginY = frameCls.getDeclaredField("originY");
            frameOriginY.setAccessible(true);
            Field frameNearestFilter = frameCls.getDeclaredField("nearestFilter");
            frameNearestFilter.setAccessible(true);
            Field frameSourceName = frameCls.getDeclaredField("sourceName");
            frameSourceName.setAccessible(true);
            Field frameThumbnails = frameCls.getDeclaredField("thumbnails");
            frameThumbnails.setAccessible(true);

            FrameStudioBindings bindings = new FrameStudioBindings(
                    loader,
                    loadResultCtor,
                    loadResultWarn,
                    projectCtor,
                    projectAddGroup,
                    projectSetSourcePath,
                    projectSortGroups,
                    groupAddFrame,
                    frameCtor,
                    frameOriginX,
                    frameOriginY,
                    frameNearestFilter,
                    frameSourceName,
                    frameThumbnails
            );
            cachedBindings = bindings;
            return bindings;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ---- Package-private test inspection & configuration hooks ----

    static int cachedTextureCount() {
        synchronized (LOCK) {
            return TEXTURE_CACHE.size();
        }
    }

    static long cachedTextureBytes() {
        synchronized (LOCK) {
            return cachedTextureBytes;
        }
    }

    static int trackedLazyFrameCount() {
        synchronized (LOCK) {
            return LAZY_FRAMES.size();
        }
    }

    static void configureForTests(
            boolean enabledFlag,
            boolean diskCacheFlag,
            long maxBytes,
            long idleDurationNanos,
            File cacheRoot,
            LongSupplier clockSupplier,
            Supplier<Pixmap> sentinelSupplier,
            FramePixmapDecoder pixmapDecoder,
            TextureUploader uploader,
            TextureFilterApplier filterApplier,
            TextureDisposer disposer,
            Supplier<Texture> fallbackSupplier
    ) {
        synchronized (LOCK) {
            resetStateLocked();
            enabled = enabledFlag;
            diskCacheEnabled = diskCacheFlag;
            maxCacheBytes = maxBytes;
            idleNanos = idleDurationNanos;
            cacheRootOverride = cacheRoot;
            clock = clockSupplier != null ? clockSupplier : System::nanoTime;
            sentinelPixmapFactory = sentinelSupplier != null
                    ? sentinelSupplier
                    : () -> new Pixmap(1, 1, Pixmap.Format.RGBA8888);
            framePixmapDecoder = pixmapDecoder != null
                    ? pixmapDecoder
                    : (archive, descriptor) -> archive.decodeFramePixmap(descriptor);
            textureUploader = uploader != null
                    ? uploader
                    : FrameStudioLazyRuntime::uploadPixmapTexture;
            textureFilterApplier = filterApplier != null
                    ? filterApplier
                    : (texture, nearest) -> {
                        Texture.TextureFilter filter = nearest ? Texture.TextureFilter.Nearest : Texture.TextureFilter.Linear;
                        texture.setFilter(filter, filter);
                    };
            textureDisposer = disposer != null
                    ? disposer
                    : texture -> {
                        if (texture != null) {
                            texture.dispose();
                        }
                    };
            fallbackTextureFactory = fallbackSupplier != null
                    ? fallbackSupplier
                    : () -> {
                        Pixmap px = new Pixmap(1, 1, Pixmap.Format.RGBA8888);
                        px.setColor(0f, 0f, 0f, 0f);
                        px.fill();
                        return uploadPixmapTexture(px, true);
                    };
        }
    }

    static void resetForTests() {
        configureForTests(
                readBoolean(ENABLED_PROPERTY, true),
                readBoolean(DISK_CACHE_PROPERTY, true),
                readLong(CACHE_MB_PROPERTY, 24L, 4L, 256L) * MIB,
                readLong(IDLE_SECONDS_PROPERTY, 15L, 1L, 300L) * NANOS_PER_SECOND,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
        );
    }

    private static void resetStateLocked() {
        for (CachedTexture cached : TEXTURE_CACHE.values()) {
            safeDisposeTexture(cached.texture);
        }
        TEXTURE_CACHE.clear();
        for (LazyFrameHandle handle : new ArrayList<LazyFrameHandle>(LAZY_FRAMES.values())) {
            handle.disposed = true;
            if (handle.materializedPixmap != null) {
                safeDisposePixmap(handle.materializedPixmap);
                handle.materializedPixmap = null;
            }
            handle.archive.archive.close();
        }
        LAZY_FRAMES.clear();
        GC_REFS.clear();
        while (FRAME_GC_QUEUE.poll() != null) {
            // drain
        }
        cachedTextureBytes = 0L;
        renderFrameCounter = 1L;
        sentinelPixmap = null;
        fallbackTexture = null;
        cachedBindings = null;
        hasActiveWork = false;
    }

    private static boolean readBoolean(String key, boolean defaultValue) {
        String value = System.getProperty(key);
        if (value == null || value.trim().isEmpty()) {
            return defaultValue;
        }
        return Boolean.parseBoolean(value.trim());
    }

    private static long readLong(String key, long defaultValue, long min, long max) {
        String value = System.getProperty(key);
        if (value == null || value.trim().isEmpty()) {
            return defaultValue;
        }
        try {
            long parsed = Long.parseLong(value.trim());
            return Math.max(min, Math.min(max, parsed));
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    @FunctionalInterface
    interface FramePixmapDecoder {
        Pixmap decode(SffV2Archive archive, SffV2Archive.FrameDescriptor descriptor) throws IOException;
    }

    @FunctionalInterface
    interface TextureUploader {
        Texture upload(Pixmap pixmap, boolean disposePixmapAfterUpload);
    }

    @FunctionalInterface
    interface TextureFilterApplier {
        void apply(Texture texture, boolean nearest);
    }

    @FunctionalInterface
    interface TextureDisposer {
        void dispose(Texture texture);
    }

    private static final class ManagedArchive {
        final SffV2Archive archive;
        private int refCount;

        ManagedArchive(SffV2Archive archive, int initialRefs) {
            this.archive = archive;
            this.refCount = initialRefs;
        }

        void addRef() {
            refCount++;
        }

        SffV2Archive releaseRef() {
            if (refCount > 0) {
                refCount--;
            }
            return refCount == 0 ? archive : null;
        }
    }

    private static final class LazyFrameHandle {
        final ManagedArchive archive;
        final SffV2Archive.FrameDescriptor descriptor;
        final FrameStudioBindings bindings;
        boolean nearestFilter;
        boolean disposed;
        boolean loggedDecodeFailure;
        Pixmap materializedPixmap;
        FrameGcRef gcRef;

        LazyFrameHandle(
                ManagedArchive archive,
                SffV2Archive.FrameDescriptor descriptor,
                boolean nearestFilter,
                FrameStudioBindings bindings
        ) {
            this.archive = archive;
            this.descriptor = descriptor;
            this.nearestFilter = nearestFilter;
            this.bindings = bindings;
        }
    }

    private static final class FrameGcRef extends WeakReference<Object> {
        FrameGcRef(Object referent, ReferenceQueue<Object> queue) {
            super(referent, queue);
        }
    }

    private static final class CachedTexture {
        final Texture texture;
        final long estimatedBytes;
        long lastUsedFrame;
        long lastUsedNanos;
        boolean nearestFilter;

        CachedTexture(Texture texture, long estimatedBytes, long lastUsedFrame, long lastUsedNanos, boolean nearestFilter) {
            this.texture = texture;
            this.estimatedBytes = estimatedBytes;
            this.lastUsedFrame = lastUsedFrame;
            this.lastUsedNanos = lastUsedNanos;
            this.nearestFilter = nearestFilter;
        }
    }

    static final class FrameStudioBindings {
        final ClassLoader classLoader;
        final Constructor<?> loadResultCtor;
        final Method loadResultWarn;
        final Constructor<?> projectCtor;
        final Method projectAddGroup;
        final Method projectSetSourcePath;
        final Method projectSortGroups;
        final Method groupAddFrame;
        final Constructor<?> frameCtor;
        final Field frameOriginX;
        final Field frameOriginY;
        final Field frameNearestFilter;
        final Field frameSourceName;
        final Field frameThumbnails;

        FrameStudioBindings(
                ClassLoader classLoader,
                Constructor<?> loadResultCtor,
                Method loadResultWarn,
                Constructor<?> projectCtor,
                Method projectAddGroup,
                Method projectSetSourcePath,
                Method projectSortGroups,
                Method groupAddFrame,
                Constructor<?> frameCtor,
                Field frameOriginX,
                Field frameOriginY,
                Field frameNearestFilter,
                Field frameSourceName,
                Field frameThumbnails
        ) {
            this.classLoader = classLoader;
            this.loadResultCtor = loadResultCtor;
            this.loadResultWarn = loadResultWarn;
            this.projectCtor = projectCtor;
            this.projectAddGroup = projectAddGroup;
            this.projectSetSourcePath = projectSetSourcePath;
            this.projectSortGroups = projectSortGroups;
            this.groupAddFrame = groupAddFrame;
            this.frameCtor = frameCtor;
            this.frameOriginX = frameOriginX;
            this.frameOriginY = frameOriginY;
            this.frameNearestFilter = frameNearestFilter;
            this.frameSourceName = frameSourceName;
            this.frameThumbnails = frameThumbnails;
        }
    }
}
