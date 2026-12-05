package optispire.framestudio;

import com.badlogic.gdx.Files;
import com.badlogic.gdx.files.FileHandle;
import com.badlogic.gdx.graphics.Pixmap;
import com.badlogic.gdx.graphics.g2d.Gdx2DPixmap;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Lazy SFF v2 archive index and on-demand frame decoder for {@code com.sts1.framestudio}.
 *
 * <p>Parses only the header, palette table, and sprite metadata directory on load so large
 * SFF v2 sprite banks (such as multi-hundred-megabyte VFX banks) do not decode every frame
 * into permanent native {@link Pixmap} instances at startup.
 */
public final class SffV2Archive implements Closeable {
    private static final byte[] SIGNATURE = "ElecbyteSpr\0".getBytes(StandardCharsets.US_ASCII);
    private static final int MIN_HEADER_BYTES = 512;
    private static final int HEADER_PROBE_BYTES = 65536;
    private static final int STREAM_BUFFER_BYTES = 65536;
    private static final long MAX_SPRITE_PIXELS = 0x4000000L;
    private static final long STALE_CACHE_AGE_MS = 7L * 24L * 60L * 60L * 1000L;
    private static final long STALE_TMP_AGE_MS = 5L * 60L * 1000L;
    private static final String CACHE_DIR_NAME = "ramsaver-sff-cache";

    public static final int FORMAT_RAW = 0;
    public static final int FORMAT_RLE8 = 2;
    public static final int FORMAT_RLE5 = 3;
    public static final int FORMAT_LZ5 = 4;
    public static final int FORMAT_PNG8 = 10;
    public static final int FORMAT_PNG24 = 11;
    public static final int FORMAT_PNG32 = 12;

    private final SliceSource source;
    private final String sourcePath;
    private final List<FrameDescriptor> frames;
    private final List<String> warnings;
    private volatile boolean closed;

    private SffV2Archive(SliceSource source, String sourcePath, List<FrameDescriptor> frames, List<String> warnings) {
        this.source = source;
        this.sourcePath = sourcePath == null ? "" : sourcePath;
        this.frames = Collections.unmodifiableList(frames);
        this.warnings = Collections.unmodifiableList(warnings);
    }

    public String sourcePath() {
        return sourcePath;
    }

    public List<FrameDescriptor> frames() {
        return frames;
    }

    public List<String> warnings() {
        return warnings;
    }

    public boolean isDiskBacked() {
        return source instanceof FileSliceSource;
    }

    public long sourceByteLength() {
        return source.length();
    }

    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            source.close();
        } catch (IOException ignored) {
        }
    }

    /**
     * Reads raw encoded bytes for a frame descriptor from the underlying SFF v2 slice source.
     */
    public byte[] readEncodedFrameBytes(FrameDescriptor descriptor) throws IOException {
        if (closed) {
            throw new IOException("SFF v2 archive already closed: " + sourcePath);
        }
        if (descriptor == null || descriptor.dataLength <= 0) {
            return null;
        }
        return source.readSlice(descriptor.dataStart, descriptor.dataLength);
    }

    /**
     * Decodes a single frame on demand into an RGBA8888 {@link Pixmap}.
     * Callers own the returned {@link Pixmap} and must dispose it when finished.
     */
    public Pixmap decodeFramePixmap(FrameDescriptor descriptor) throws IOException {
        if (descriptor == null) {
            return null;
        }
        byte[] raw = readEncodedFrameBytes(descriptor);
        if (raw == null || raw.length < descriptor.dataLength) {
            return null;
        }
        return decodeSliceToPixmap(raw, 0, descriptor.dataLength, descriptor);
    }

    /**
     * Opens a libGDX {@link FileHandle} as a lazy SFF v2 archive.
     *
     * @return parsed archive, or {@code null} when the input is not SFF v2 (for example SFF v1)
     *         so callers can fall back to the original eager reader.
     */
    public static SffV2Archive open(FileHandle file, File cacheRootDir, boolean allowDiskCache, ClassLoader resourceLoader)
            throws IOException {
        if (file == null) {
            return null;
        }
        String fileName = file.name();
        String sourcePath = file.path();

        // Regular on-disk files can be sliced directly with zero copy and zero heap buffering.
        if (file.type() != Files.FileType.Internal && file.type() != Files.FileType.Classpath) {
            File diskFile = file.file();
            if (diskFile != null && diskFile.isFile() && diskFile.canRead()) {
                FileSliceSource diskSource = new FileSliceSource(diskFile);
                try {
                    if (!isSffV2Header(diskSource)) {
                        diskSource.close();
                        return null;
                    }
                    return parse(diskSource, fileName, sourcePath);
                } catch (IOException | RuntimeException e) {
                    closeQuietly(diskSource);
                    throw e;
                }
            }
        }

        // Classpath / JAR resources: probe header first without buffering the full asset in RAM.
        InputStream in = file.read();
        try {
            byte[] headerProbe = readUpTo(in, HEADER_PROBE_BYTES);
            if (!isSffV2HeaderBytes(headerProbe, headerProbe.length)) {
                return null;
            }
            long requiredEnd = computeRequiredEnd(headerProbe);
            SliceSource sliceSource = openStreamSliceSource(
                    file,
                    in,
                    headerProbe,
                    requiredEnd,
                    sourcePath,
                    cacheRootDir,
                    allowDiskCache,
                    resourceLoader
            );
            try {
                return parse(sliceSource, fileName, sourcePath);
            } catch (IOException | RuntimeException e) {
                closeQuietly(sliceSource);
                throw e;
            }
        } finally {
            closeQuietly(in);
        }
    }

    /**
     * Parses an in-memory SFF v2 byte buffer (primarily for unit tests and disk-cache fallback).
     */
    public static SffV2Archive openBytes(byte[] data, String fileName, String sourcePath) throws IOException {
        if (data == null || !isSffV2HeaderBytes(data, data.length)) {
            return null;
        }
        return parse(new ByteArraySliceSource(data), fileName, sourcePath);
    }

    /**
     * Parses a regular SFF v2 file directly on disk (zero copy).
     */
    public static SffV2Archive openFile(File file, String sourcePath) throws IOException {
        if (file == null || !file.isFile() || !file.canRead()) {
            return null;
        }
        FileSliceSource diskSource = new FileSliceSource(file);
        try {
            if (!isSffV2Header(diskSource)) {
                diskSource.close();
                return null;
            }
            return parse(diskSource, file.getName(), sourcePath == null ? file.getPath() : sourcePath);
        } catch (IOException | RuntimeException e) {
            closeQuietly(diskSource);
            throw e;
        }
    }

    private static SliceSource openStreamSliceSource(
            FileHandle file,
            InputStream remainderStream,
            byte[] headerProbe,
            long requiredEnd,
            String sourcePath,
            File cacheRootDir,
            boolean allowDiskCache,
            ClassLoader resourceLoader
    ) throws IOException {
        boolean remainderConsumed = false;
        if (allowDiskCache) {
            File cacheDir = resolveCacheDirectory(cacheRootDir);
            if (cacheDir != null) {
                try {
                    String cacheKey = buildCacheKey(sourcePath, headerProbe, resourceLoader);
                    File cacheFile = new File(cacheDir, cacheKey + ".sff2");
                    if (isReusableCacheFile(cacheFile, headerProbe, requiredEnd)) {
                        cacheFile.setLastModified(System.currentTimeMillis());
                        return new FileSliceSource(cacheFile);
                    }
                    remainderConsumed = true;
                    File materialized = writeCacheFileAtomically(cacheDir, cacheFile, headerProbe, remainderStream);
                    pruneStaleCacheFiles(cacheDir, materialized);
                    return new FileSliceSource(materialized);
                } catch (IOException ignored) {
                    // Fall through to in-memory byte slice fallback if temp dir is full or read-only.
                }
            }
        }

        // Fallback: keep only the compressed SFF v2 payload in memory (still far smaller than RGBA Pixmaps).
        ByteArrayOutputStream out = new ByteArrayOutputStream(
                requiredEnd > headerProbe.length && requiredEnd <= Integer.MAX_VALUE
                        ? (int) Math.min(requiredEnd, 128L * 1024L * 1024L)
                        : Math.max(headerProbe.length, 65536)
        );
        byte[] buffer = new byte[STREAM_BUFFER_BYTES];
        if (remainderConsumed) {
            // writeCacheFileAtomically already consumed part or all of remainderStream; reopen cleanly.
            InputStream reopened = file.read();
            try {
                int read;
                while ((read = reopened.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            } finally {
                closeQuietly(reopened);
            }
        } else {
            out.write(headerProbe);
            int read;
            while ((read = remainderStream.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
        return new ByteArraySliceSource(out.toByteArray());
    }

    static File resolveCacheDirectory(File explicitRoot) {
        File base = explicitRoot;
        if (base == null) {
            String tmp = System.getProperty("java.io.tmpdir");
            if (tmp == null || tmp.trim().isEmpty()) {
                return null;
            }
            base = new File(tmp);
        }
        File dir = new File(base, CACHE_DIR_NAME);
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        return dir.isDirectory() && dir.canWrite() ? dir : null;
    }

    private static String buildCacheKey(String sourcePath, byte[] headerProbe, ClassLoader resourceLoader) {
        String normalizedPath = sourcePath == null ? "" : sourcePath.replace('\\', '/');
        String containerFingerprint = resolveContainerFingerprint(normalizedPath, resourceLoader);
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(normalizedPath.getBytes(StandardCharsets.UTF_8));
            md.update((byte) '\n');
            md.update(containerFingerprint.getBytes(StandardCharsets.UTF_8));
            md.update((byte) '\n');
            md.update(headerProbe);
            byte[] digest = md.digest();
            StringBuilder hex = new StringBuilder(32);
            for (int i = 0; i < 16 && i < digest.length; i++) {
                int v = digest[i] & 0xFF;
                hex.append(Character.forDigit((v >>> 4) & 0xF, 16));
                hex.append(Character.forDigit(v & 0xF, 16));
            }
            return "v1-" + hex;
        } catch (NoSuchAlgorithmException e) {
            return "v1-" + Integer.toHexString(Arrays.hashCode(headerProbe))
                    + "-" + Integer.toHexString(normalizedPath.hashCode());
        }
    }

    private static String resolveContainerFingerprint(String normalizedPath, ClassLoader loader) {
        if (normalizedPath.isEmpty()) {
            return "";
        }
        String lookup = normalizedPath.startsWith("/") ? normalizedPath.substring(1) : normalizedPath;
        ClassLoader cl = loader != null ? loader : Thread.currentThread().getContextClassLoader();
        if (cl == null) {
            cl = SffV2Archive.class.getClassLoader();
        }
        if (cl == null) {
            return "";
        }
        try {
            URL url = cl.getResource(lookup);
            if (url == null) {
                return "";
            }
            if ("jar".equals(url.getProtocol())) {
                String spec = url.getPath();
                int sep = spec.indexOf("!/");
                if (sep > 0) {
                    String jarUrl = spec.substring(0, sep);
                    if (jarUrl.startsWith("file:")) {
                        File jarFile = new File(URI.create(jarUrl));
                        if (jarFile.isFile()) {
                            return jarFile.getAbsolutePath() + "|" + jarFile.length() + "|" + jarFile.lastModified();
                        }
                    }
                }
            } else if ("file".equals(url.getProtocol())) {
                File f = new File(url.toURI());
                if (f.isFile()) {
                    return f.getAbsolutePath() + "|" + f.length() + "|" + f.lastModified();
                }
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    private static boolean isReusableCacheFile(File cacheFile, byte[] headerProbe, long requiredEnd) {
        if (cacheFile == null || !cacheFile.isFile() || !cacheFile.canRead()) {
            return false;
        }
        long length = cacheFile.length();
        if (headerProbe.length < HEADER_PROBE_BYTES) {
            if (length != headerProbe.length) {
                return false;
            }
        } else if (length < requiredEnd) {
            return false;
        }
        try (FileChannel ch = FileChannel.open(cacheFile.toPath(), StandardOpenOption.READ)) {
            byte[] existingPrefix = readChannelFully(ch, 0L, headerProbe.length);
            return existingPrefix != null && Arrays.equals(existingPrefix, headerProbe);
        } catch (IOException e) {
            return false;
        }
    }

    private static File writeCacheFileAtomically(
            File cacheDir,
            File targetFile,
            byte[] headerProbe,
            InputStream remainderStream
    ) throws IOException {
        File tmpFile = new File(cacheDir, targetFile.getName() + ".tmp." + UUID.randomUUID());
        boolean moved = false;
        try {
            try (FileOutputStream fos = new FileOutputStream(tmpFile)) {
                fos.write(headerProbe);
                byte[] buffer = new byte[STREAM_BUFFER_BYTES];
                int read;
                while ((read = remainderStream.read(buffer)) != -1) {
                    fos.write(buffer, 0, read);
                }
                fos.flush();
            }
            Path src = tmpFile.toPath();
            Path dst = targetFile.toPath();
            try {
                java.nio.file.Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException atomicUnsupported) {
                java.nio.file.Files.move(src, dst, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
            return targetFile;
        } finally {
            if (!moved && tmpFile.exists()) {
                // Best-effort cleanup of incomplete temp file.
                tmpFile.delete();
            }
        }
    }

    private static void pruneStaleCacheFiles(File cacheDir, File activeFile) {
        File[] children = cacheDir.listFiles();
        if (children == null || children.length == 0) {
            return;
        }
        long now = System.currentTimeMillis();
        String activeName = activeFile == null ? "" : activeFile.getName();
        for (File child : children) {
            if (child == null || !child.isFile()) {
                continue;
            }
            String name = child.getName();
            if (name.equals(activeName)) {
                continue;
            }
            long age = now - child.lastModified();
            if (name.contains(".tmp.") && age > STALE_TMP_AGE_MS) {
                child.delete();
            } else if (name.endsWith(".sff2") && age > STALE_CACHE_AGE_MS) {
                child.delete();
            }
        }
    }

    private static boolean isSffV2Header(SliceSource source) throws IOException {
        if (source.length() < MIN_HEADER_BYTES) {
            return false;
        }
        byte[] header = source.readSlice(0L, 68);
        return isSffV2HeaderBytes(header, header == null ? 0 : header.length);
    }

    private static boolean isSffV2HeaderBytes(byte[] data, int length) {
        if (data == null || length < 68) {
            return false;
        }
        for (int i = 0; i < SIGNATURE.length; i++) {
            if (data[i] != SIGNATURE[i]) {
                return false;
            }
        }
        return (data[15] & 0xFF) == 2;
    }

    private static long computeRequiredEnd(byte[] header) {
        long spriteOffset = u32(header, 36);
        long spriteCount = u32(header, 40);
        long paletteOffset = u32(header, 44);
        long paletteCount = u32(header, 48);
        long ldataOffset = u32(header, 52);
        long ldataLength = u32(header, 56);
        long tdataOffset = u32(header, 60);
        long tdataLength = u32(header, 64);

        long end = MIN_HEADER_BYTES;
        if (spriteCount > 0 && spriteCount <= 1_000_000L) {
            end = Math.max(end, spriteOffset + spriteCount * 28L);
        }
        if (paletteCount > 0 && paletteCount <= 1_000_000L) {
            end = Math.max(end, paletteOffset + paletteCount * 16L);
        }
        end = Math.max(end, ldataOffset + ldataLength);
        end = Math.max(end, tdataOffset + tdataLength);
        return end;
    }

    private static SffV2Archive parse(SliceSource source, String fileName, String sourcePath) throws IOException {
        long fileLength = source.length();
        if (fileLength < MIN_HEADER_BYTES) {
            return null;
        }
        byte[] header = source.readSlice(0L, 68);
        if (!isSffV2HeaderBytes(header, header == null ? 0 : header.length)) {
            return null;
        }

        long spriteOffset = u32(header, 36);
        int spriteCount = (int) u32(header, 40);
        long paletteOffset = u32(header, 44);
        int paletteCount = (int) u32(header, 48);
        long ldataOffset = u32(header, 52);
        long ldataLength = u32(header, 56);
        long tdataOffset = u32(header, 60);
        long tdataLength = u32(header, 64);

        List<String> warnings = new ArrayList<String>();

        // 1. Parse palette directory.
        List<V2Palette> palettes = new ArrayList<V2Palette>(Math.max(0, Math.min(paletteCount, 4096)));
        if (paletteCount > 0 && paletteOffset >= 0L && paletteOffset < fileLength) {
            long maxReadablePalettes = (fileLength - paletteOffset) / 16L;
            int actualPalettes = (int) Math.min(paletteCount, maxReadablePalettes);
            if (actualPalettes > 0) {
                byte[] palTable = source.readSlice(paletteOffset, actualPalettes * 16);
                for (int i = 0; i < actualPalettes; i++) {
                    int p = i * 16;
                    V2Palette pal = new V2Palette();
                    pal.index = i;
                    pal.group = u16(palTable, p);
                    pal.image = u16(palTable, p + 2);
                    pal.colors = u16(palTable, p + 4);
                    pal.link = u16(palTable, p + 6);
                    pal.offset = u32(palTable, p + 8);
                    pal.length = u32(palTable, p + 12);
                    palettes.add(pal);
                }
            }
            if (actualPalettes < paletteCount) {
                warnings.add("SFF v2 \u8c03\u8272\u677f\u8868\u88ab\u622a\u65ad");
            }
        } else if (paletteCount > 0) {
            warnings.add("SFF v2 \u8c03\u8272\u677f\u8868\u88ab\u622a\u65ad");
        }

        int[][] paletteCache = new int[palettes.size()][];
        boolean[] paletteResolving = new boolean[palettes.size()];

        // 2. Parse sprite directory.
        if (spriteCount < 0 || spriteOffset < 0L || spriteOffset + (long) spriteCount * 28L > fileLength) {
            throw new IOException("Invalid SFF v2 sprite table bounds");
        }
        List<V2Node> nodes = new ArrayList<V2Node>(spriteCount);
        if (spriteCount > 0) {
            byte[] nodeTable = source.readSlice(spriteOffset, spriteCount * 28);
            for (int i = 0; i < spriteCount; i++) {
                int p = i * 28;
                V2Node node = new V2Node();
                node.index = i;
                node.group = u16(nodeTable, p);
                node.image = u16(nodeTable, p + 2);
                node.width = u16(nodeTable, p + 4);
                node.height = u16(nodeTable, p + 6);
                node.axisX = i16(nodeTable, p + 8);
                node.axisY = i16(nodeTable, p + 10);
                node.link = u16(nodeTable, p + 12);
                node.format = nodeTable[p + 14] & 0xFF;
                node.colorDepth = nodeTable[p + 15] & 0xFF;
                node.dataOffset = u32(nodeTable, p + 16);
                node.dataLength = u32(nodeTable, p + 20);
                node.paletteIndex = u16(nodeTable, p + 24);
                node.flags = u16(nodeTable, p + 26);
                nodes.add(node);
            }
        }

        // 3. Build lazy descriptors matching SffReader.readV2 validation and link resolution.
        FrameDescriptor[] indexed = new FrameDescriptor[nodes.size()];
        Map<Integer, Set<Integer>> seenByGroup = new HashMap<Integer, Set<Integer>>();
        List<FrameDescriptor> accepted = new ArrayList<FrameDescriptor>(nodes.size());
        int[] lastPalette = null;
        String safeFileName = fileName == null ? "" : fileName;

        for (V2Node node : nodes) {
            FrameDescriptor desc = buildDescriptor(
                    node,
                    indexed,
                    palettes,
                    paletteCache,
                    paletteResolving,
                    source,
                    fileLength,
                    ldataOffset,
                    ldataLength,
                    tdataOffset,
                    tdataLength,
                    safeFileName,
                    warnings,
                    lastPalette
            );
            if (desc == null) {
                continue;
            }
            indexed[node.index] = desc;
            int[] palette = resolvePalette(
                    node.paletteIndex, palettes, paletteCache, paletteResolving, source, fileLength, ldataOffset, ldataLength
            );
            if (palette != null) {
                lastPalette = palette;
            }
            Set<Integer> groupImages = seenByGroup.get(node.group);
            if (groupImages == null) {
                groupImages = new HashSet<Integer>();
                seenByGroup.put(node.group, groupImages);
            }
            if (!groupImages.add(node.image)) {
                warnings.add("SFF v2 \u91cd\u590d\u7684\u7cbe\u7075\u7f16\u53f7\u88ab\u8df3\u8fc7: " + node.group + "," + node.image);
                continue;
            }
            accepted.add(desc);
        }

        return new SffV2Archive(source, sourcePath, accepted, warnings);
    }

    private static FrameDescriptor buildDescriptor(
            V2Node node,
            FrameDescriptor[] indexed,
            List<V2Palette> palettes,
            int[][] paletteCache,
            boolean[] paletteResolving,
            SliceSource source,
            long fileLength,
            long ldataOffset,
            long ldataLength,
            long tdataOffset,
            long tdataLength,
            String fileName,
            List<String> warnings,
            int[] lastPalette
    ) throws IOException {
        if (node.dataLength == 0L) {
            if (node.link >= 0 && node.link < indexed.length && indexed[node.link] != null) {
                FrameDescriptor linked = indexed[node.link];
                return new FrameDescriptor(
                        node.group,
                        node.image,
                        linked.width,
                        linked.height,
                        node.axisX,
                        node.axisY,
                        linked.format,
                        linked.colorDepth,
                        linked.dataStart,
                        linked.dataLength,
                        linked.palette,
                        fileName + " \u00b7 \u94fe\u63a5 " + node.link
                );
            }
            warnings.add("SFF v2 \u7cbe\u7075 " + node.group + "," + node.image + " \u7684\u94fe\u63a5\u76ee\u6807\u65e0\u6548");
            return null;
        }

        long base = (node.flags & 1) == 0 ? ldataOffset : tdataOffset;
        long limit = (node.flags & 1) == 0 ? ldataLength : tdataLength;
        if (node.dataOffset < 0L || node.dataLength < 0L || node.dataOffset + node.dataLength > limit) {
            warnings.add("SFF v2 \u7cbe\u7075 " + node.group + "," + node.image + " \u6570\u636e\u8d85\u51fa\u6570\u636e\u5757");
            return null;
        }
        long start = base + node.dataOffset;
        if (start < 0L || start + node.dataLength > fileLength || node.dataLength > Integer.MAX_VALUE) {
            warnings.add("SFF v2 \u7cbe\u7075 " + node.group + "," + node.image + " \u6570\u636e\u8d85\u51fa\u6587\u4ef6");
            return null;
        }
        int width = node.width;
        int height = node.height;
        if (width <= 0 || height <= 0 || (long) width * (long) height > MAX_SPRITE_PIXELS) {
            warnings.add("SFF v2 \u7cbe\u7075\u5c3a\u5bf8\u5f02\u5e38: " + width + "x" + height);
            return null;
        }

        int[] effectivePalette = null;
        switch (node.format) {
            case FORMAT_PNG8:
            case FORMAT_PNG24:
            case FORMAT_PNG32:
                break;
            case FORMAT_RLE8:
            case FORMAT_RLE5:
            case FORMAT_LZ5:
            case FORMAT_RAW: {
                int[] pal = resolvePalette(
                        node.paletteIndex, palettes, paletteCache, paletteResolving, source, fileLength, ldataOffset, ldataLength
                );
                effectivePalette = pal != null ? pal : lastPalette;
                break;
            }
            default:
                warnings.add("SFF v2 \u6682\u4e0d\u652f\u6301\u7cbe\u7075\u683c\u5f0f fmt=" + node.format
                        + "\uff0c\u5df2\u8df3\u8fc7 " + node.group + "," + node.image);
                return null;
        }

        return new FrameDescriptor(
                node.group,
                node.image,
                width,
                height,
                node.axisX,
                node.axisY,
                node.format,
                node.colorDepth,
                start,
                (int) node.dataLength,
                effectivePalette,
                fileName + " \u00b7 " + node.group + "," + node.image
        );
    }

    private static int[] resolvePalette(
            int index,
            List<V2Palette> palettes,
            int[][] cache,
            boolean[] resolving,
            SliceSource source,
            long fileLength,
            long ldataOffset,
            long ldataLength
    ) throws IOException {
        if (index < 0 || index >= palettes.size()) {
            return null;
        }
        if (cache[index] != null) {
            return cache[index];
        }
        if (resolving[index]) {
            return null;
        }
        resolving[index] = true;
        try {
            V2Palette pal = palettes.get(index);
            if (pal.length == 0L) {
                cache[index] = resolvePalette(pal.link, palettes, cache, resolving, source, fileLength, ldataOffset, ldataLength);
                return cache[index];
            }
            if (pal.offset < 0L || pal.length < 0L || pal.offset + pal.length > ldataLength) {
                return null;
            }
            long start = ldataOffset + pal.offset;
            if (start < 0L || start >= fileLength) {
                return null;
            }
            int count = Math.min(256, Math.max(1, pal.colors));
            int bytesToRead = (int) Math.min((long) count * 4L, fileLength - start);
            byte[] raw = source.readSlice(start, bytesToRead);
            int[] colors = new int[256];
            for (int i = 0; i < count && i * 4 + 3 < raw.length; i++) {
                int p = i * 4;
                int r = raw[p] & 0xFF;
                int g = raw[p + 1] & 0xFF;
                int b = raw[p + 2] & 0xFF;
                int a = raw[p + 3] & 0xFF;
                colors[i] = (a << 24) | (r << 16) | (g << 8) | b;
            }
            cache[index] = colors;
            return colors;
        } finally {
            resolving[index] = false;
        }
    }

    // ---- Pixel decoding (matches com.sts1.framestudio.format.SffReader bit-for-bit) ----

    static Pixmap decodeSliceToPixmap(byte[] data, int start, int length, FrameDescriptor descriptor) {
        switch (descriptor.format) {
            case FORMAT_PNG8:
            case FORMAT_PNG24:
            case FORMAT_PNG32:
                return decodePng(data, start, length);
            case FORMAT_RLE8:
                return decodeIndexed(data, start, length, descriptor.width, descriptor.height, descriptor.palette, FORMAT_RLE8);
            case FORMAT_RLE5:
                return decodeIndexed(data, start, length, descriptor.width, descriptor.height, descriptor.palette, FORMAT_RLE5);
            case FORMAT_LZ5:
                return decodeIndexed(data, start, length, descriptor.width, descriptor.height, descriptor.palette, FORMAT_LZ5);
            case FORMAT_RAW:
                return decodeRaw(data, start, length, descriptor.width, descriptor.height, descriptor.colorDepth, descriptor.palette);
            default:
                return null;
        }
    }

    /**
     * Decodes a raw/indexed frame into RGBA8888 bytes (4 bytes per pixel, R,G,B,A order)
     * without requiring native libGDX JNI, used both by unit tests and Pixmap staging.
     */
    static byte[] decodeNonPngToRgbaBytes(byte[] data, int start, int length, FrameDescriptor descriptor) {
        int width = descriptor.width;
        int height = descriptor.height;
        int pixelCount = width * height;
        switch (descriptor.format) {
            case FORMAT_RLE8:
            case FORMAT_RLE5:
            case FORMAT_LZ5: {
                int[] palette = descriptor.palette != null ? descriptor.palette : grayscalePalette();
                int compressedStart = start + 4;
                int compressedLength = Math.max(0, length - 4);
                byte[] indices = descriptor.format == FORMAT_RLE8
                        ? decodeRle8(data, compressedStart, compressedLength, pixelCount)
                        : descriptor.format == FORMAT_RLE5
                        ? decodeRle5(data, compressedStart, compressedLength, pixelCount)
                        : decodeLz5(data, compressedStart, compressedLength, pixelCount);
                return indicesToRgbaBytes(indices, pixelCount, palette);
            }
            case FORMAT_RAW: {
                if (descriptor.colorDepth == 8) {
                    int[] palette = descriptor.palette != null ? descriptor.palette : grayscalePalette();
                    byte[] indices = new byte[Math.min(pixelCount, Math.max(0, length))];
                    System.arraycopy(data, start, indices, 0, indices.length);
                    return indicesToRgbaBytes(indices, pixelCount, palette);
                }
                byte[] rgba = new byte[pixelCount * 4];
                int step = descriptor.colorDepth == 24 ? 3 : 4;
                int end = start + length;
                for (int i = 0; i < pixelCount; i++) {
                    int p = start + i * step;
                    if (p + step > end) {
                        break;
                    }
                    int b = data[p] & 0xFF;
                    int g = data[p + 1] & 0xFF;
                    int r = data[p + 2] & 0xFF;
                    int a = descriptor.colorDepth == 32 ? (data[p + 3] & 0xFF) : 255;
                    int out = i * 4;
                    rgba[out] = (byte) r;
                    rgba[out + 1] = (byte) g;
                    rgba[out + 2] = (byte) b;
                    rgba[out + 3] = (byte) a;
                }
                return rgba;
            }
            default:
                return null;
        }
    }

    static int findPngOffset(byte[] data, int start, int length) {
        if (length >= 8 && isPngMagic(data, start)) {
            return start;
        }
        if (length >= 12 && isPngMagic(data, start + 4)) {
            return start + 4;
        }
        return -1;
    }

    private static boolean isPngMagic(byte[] data, int offset) {
        return data[offset] == (byte) 0x89
                && data[offset + 1] == 'P'
                && data[offset + 2] == 'N'
                && data[offset + 3] == 'G';
    }

    private static Pixmap decodePng(byte[] data, int start, int length) {
        int pngStart = findPngOffset(data, start, length);
        if (pngStart < 0) {
            return null;
        }
        int pngLength = start + length - pngStart;
        try {
            // Direct RGBA8888 decode in C avoids static Pixmap.setBlending state and extra copy.
            Gdx2DPixmap nativePixmap = new Gdx2DPixmap(data, pngStart, pngLength, Gdx2DPixmap.GDX2D_FORMAT_RGBA8888);
            return new Pixmap(nativePixmap);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Pixmap decodeIndexed(byte[] data, int start, int length, int width, int height, int[] palette, int format) {
        FrameDescriptor tmp = new FrameDescriptor(0, 0, width, height, 0, 0, format, 8, 0L, length, palette, "");
        byte[] rgba = decodeNonPngToRgbaBytes(data, start, length, tmp);
        return rgba == null ? null : rgbaBytesToPixmap(rgba, width, height);
    }

    private static Pixmap decodeRaw(byte[] data, int start, int length, int width, int height, int depth, int[] palette) {
        FrameDescriptor tmp = new FrameDescriptor(0, 0, width, height, 0, 0, FORMAT_RAW, depth, 0L, length, palette, "");
        byte[] rgba = decodeNonPngToRgbaBytes(data, start, length, tmp);
        return rgba == null ? null : rgbaBytesToPixmap(rgba, width, height);
    }

    private static Pixmap rgbaBytesToPixmap(byte[] rgba, int width, int height) {
        Gdx2DPixmap nativePixmap = new Gdx2DPixmap(width, height, Gdx2DPixmap.GDX2D_FORMAT_RGBA8888);
        try {
            ByteBuffer dst = nativePixmap.getPixels();
            dst.position(0);
            dst.put(rgba, 0, Math.min(rgba.length, dst.remaining()));
            dst.position(0);
            return new Pixmap(nativePixmap);
        } catch (RuntimeException e) {
            nativePixmap.dispose();
            throw e;
        }
    }

    private static byte[] indicesToRgbaBytes(byte[] indices, int pixelCount, int[] palette) {
        byte[] rgba = new byte[pixelCount * 4];
        int count = Math.min(pixelCount, indices.length);
        for (int i = 0; i < count; i++) {
            int index = indices[i] & 0xFF;
            if (index == 0) {
                continue;
            }
            int argb = index < palette.length ? palette[index] : 0xFF000000;
            int out = i * 4;
            rgba[out] = (byte) ((argb >>> 16) & 0xFF);
            rgba[out + 1] = (byte) ((argb >>> 8) & 0xFF);
            rgba[out + 2] = (byte) (argb & 0xFF);
            rgba[out + 3] = (byte) ((argb >>> 24) & 0xFF);
        }
        return rgba;
    }

    private static byte[] decodeRle8(byte[] data, int start, int length, int pixelCount) {
        byte[] out = new byte[pixelCount];
        int in = start;
        int end = start + length;
        int written = 0;
        while (written < pixelCount && in < end) {
            int control = data[in++] & 0xFF;
            if ((control & 0xC0) == 64) {
                int run = control & 0x3F;
                if (in >= end) {
                    break;
                }
                int color = data[in++] & 0xFF;
                for (int i = 0; i < run && written < pixelCount; i++) {
                    out[written++] = (byte) color;
                }
            } else {
                out[written++] = (byte) control;
            }
        }
        return out;
    }

    private static byte[] decodeRle5(byte[] data, int start, int length, int pixelCount) {
        byte[] out = new byte[pixelCount];
        int in = start;
        int end = start + length;
        int written = 0;
        while (written < pixelCount && in + 1 < end) {
            int packet = (data[in] & 0xFF) | ((data[in + 1] & 0xFF) << 8);
            in += 2;
            int run = packet & 0xFF;
            int dataLength = (packet >> 8) & 0x7F;
            int color = 0;
            if ((packet & 0x8000) != 0) {
                if (in >= end) {
                    break;
                }
                color = data[in++] & 0xFF;
            }
            for (int i = 0; i < run && written < pixelCount; i++) {
                out[written++] = (byte) color;
            }
            for (int i = 0; i < dataLength && in < end && written < pixelCount; i++) {
                int value = data[in++] & 0xFF;
                color = value & 0x1F;
                run = (value >> 5) & 7;
                for (int j = 0; j < run && written < pixelCount; j++) {
                    out[written++] = (byte) color;
                }
            }
        }
        return out;
    }

    private static byte[] decodeLz5(byte[] data, int start, int length, int pixelCount) {
        byte[] out = new byte[pixelCount];
        int in = start;
        int end = start + length;
        int written = 0;
        int control = 0;
        int controlBits = 8;
        int recycled = 0;
        int shortLzCount = 0;
        while (written < pixelCount && in < end) {
            if (controlBits >= 8) {
                control = data[in++] & 0xFF;
                controlBits = 0;
            }
            boolean backReference = (control & (1 << controlBits)) != 0;
            controlBits++;
            if (!backReference) {
                if (in >= end) {
                    break;
                }
                int value = data[in++] & 0xFF;
                if ((value >> 5) == 0) {
                    if (in >= end) {
                        break;
                    }
                    int color = value & 0x1F;
                    int run = (data[in++] & 0xFF) + 8;
                    for (int i = 0; i < run && written < pixelCount; i++) {
                        out[written++] = (byte) color;
                    }
                } else {
                    int color = value & 0x1F;
                    int run = value >> 5;
                    for (int i = 0; i < run && written < pixelCount; i++) {
                        out[written++] = (byte) color;
                    }
                }
                continue;
            }
            if (in >= end) {
                break;
            }
            int first = data[in++] & 0xFF;
            if ((first & 0x3F) != 0) {
                recycled = (recycled << 2) | (first >> 6);
                int second;
                if (shortLzCount == 3) {
                    second = recycled;
                    recycled = 0;
                    shortLzCount = 0;
                } else {
                    if (in >= end) {
                        break;
                    }
                    second = data[in++] & 0xFF;
                    shortLzCount++;
                }
                int run = (first & 0x3F) + 1;
                int offset = second + 1;
                copyBack(out, written, offset, run, pixelCount);
                written = Math.min(pixelCount, written + run);
            } else {
                if (in + 1 >= end) {
                    break;
                }
                int second = data[in++] & 0xFF;
                int third = data[in++] & 0xFF;
                int offset = ((first << 2) | second) + 1;
                int run = third + 3;
                copyBack(out, written, offset, run, pixelCount);
                written = Math.min(pixelCount, written + run);
            }
        }
        return out;
    }

    private static void copyBack(byte[] out, int written, int offset, int run, int pixelCount) {
        int source = written - offset;
        if (source < 0) {
            return;
        }
        for (int i = 0; i < run && written < pixelCount; i++) {
            out[written++] = out[source++];
        }
    }

    private static int[] grayscalePalette() {
        int[] colors = new int[256];
        for (int i = 0; i < 256; i++) {
            colors[i] = 0xFF000000 | (i << 16) | (i << 8) | i;
        }
        return colors;
    }

    private static int u16(byte[] data, int offset) {
        return (data[offset] & 0xFF) | ((data[offset + 1] & 0xFF) << 8);
    }

    private static int i16(byte[] data, int offset) {
        return (short) u16(data, offset);
    }

    private static long u32(byte[] data, int offset) {
        return (data[offset] & 0xFFL)
                | ((data[offset + 1] & 0xFFL) << 8)
                | ((data[offset + 2] & 0xFFL) << 16)
                | ((data[offset + 3] & 0xFFL) << 24);
    }

    private static byte[] readUpTo(InputStream in, int maxBytes) throws IOException {
        byte[] buf = new byte[maxBytes];
        int total = 0;
        while (total < maxBytes) {
            int n = in.read(buf, total, maxBytes - total);
            if (n < 0) {
                break;
            }
            total += n;
        }
        return total == maxBytes ? buf : Arrays.copyOf(buf, total);
    }

    private static byte[] readChannelFully(FileChannel ch, long offset, int length) throws IOException {
        if (length < 0) {
            return null;
        }
        byte[] dst = new byte[length];
        ByteBuffer buf = ByteBuffer.wrap(dst);
        long pos = offset;
        while (buf.hasRemaining()) {
            int n = ch.read(buf, pos);
            if (n < 0) {
                return null;
            }
            pos += n;
        }
        return dst;
    }

    private static void closeQuietly(Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (IOException ignored) {
        }
    }

    public static final class FrameDescriptor {
        public final int group;
        public final int image;
        public final int width;
        public final int height;
        public final int originX;
        public final int originY;
        public final int format;
        public final int colorDepth;
        public final long dataStart;
        public final int dataLength;
        final int[] palette;
        public final String sourceName;

        FrameDescriptor(
                int group,
                int image,
                int width,
                int height,
                int originX,
                int originY,
                int format,
                int colorDepth,
                long dataStart,
                int dataLength,
                int[] palette,
                String sourceName
        ) {
            this.group = group;
            this.image = image;
            this.width = width;
            this.height = height;
            this.originX = originX;
            this.originY = originY;
            this.format = format;
            this.colorDepth = colorDepth;
            this.dataStart = dataStart;
            this.dataLength = dataLength;
            this.palette = palette;
            this.sourceName = sourceName == null ? "" : sourceName;
        }

        public long estimatedRgbaBytes() {
            return Math.max(4L, (long) width * (long) height * 4L);
        }
    }

    private static final class V2Palette {
        int index;
        int group;
        int image;
        int colors;
        int link;
        long offset;
        long length;
    }

    private static final class V2Node {
        int index;
        int group;
        int image;
        int width;
        int height;
        int axisX;
        int axisY;
        int link;
        int format;
        int colorDepth;
        long dataOffset;
        long dataLength;
        int paletteIndex;
        int flags;
    }

    interface SliceSource extends Closeable {
        long length();

        byte[] readSlice(long offset, int length) throws IOException;
    }

    private static final class FileSliceSource implements SliceSource {
        private final FileChannel channel;
        private final long length;

        FileSliceSource(File file) throws IOException {
            this.channel = FileChannel.open(file.toPath(), StandardOpenOption.READ);
            this.length = this.channel.size();
        }

        @Override
        public long length() {
            return length;
        }

        @Override
        public byte[] readSlice(long offset, int length) throws IOException {
            byte[] bytes = readChannelFully(channel, offset, length);
            if (bytes == null) {
                throw new IOException("Unexpected EOF reading SFF v2 slice at " + offset + " len=" + length);
            }
            return bytes;
        }

        @Override
        public void close() throws IOException {
            channel.close();
        }
    }

    private static final class ByteArraySliceSource implements SliceSource {
        private final byte[] data;

        ByteArraySliceSource(byte[] data) {
            this.data = data;
        }

        @Override
        public long length() {
            return data.length;
        }

        @Override
        public byte[] readSlice(long offset, int length) throws IOException {
            if (offset < 0L || length < 0 || offset + length > data.length) {
                throw new IOException("SFF v2 slice out of bounds: " + offset + "+" + length + " > " + data.length);
            }
            byte[] slice = new byte[length];
            System.arraycopy(data, (int) offset, slice, 0, length);
            return slice;
        }

        @Override
        public void close() {
        }
    }
}
