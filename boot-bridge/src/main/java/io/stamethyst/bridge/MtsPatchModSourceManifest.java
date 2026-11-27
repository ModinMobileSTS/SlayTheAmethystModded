package io.stamethyst.bridge;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * Persists the ordered list of original mod JARs and optional per-mod patched-class
 * override JARs so cached launches can load mods in place without copying whole mod JARs
 * into {@code package/} or breaking sidecar-relative code-source paths.
 */
final class MtsPatchModSourceManifest {
    static final String FILE_NAME = "mod-sources.tsv";
    private static final String HEADER = "schema=1";

    private MtsPatchModSourceManifest() {
    }

    static File resolve(File cacheRoot) {
        return new File(cacheRoot, FILE_NAME);
    }

    static boolean exists(File cacheRoot) {
        return cacheRoot != null && resolve(cacheRoot).isFile();
    }

    static void delete(File cacheRoot) {
        if (cacheRoot == null) {
            return;
        }
        File file = resolve(cacheRoot);
        if (file.isFile() && !file.delete()) {
            System.out.println("[Amethyst] Failed to delete stale MTS mod source manifest: " + file.getAbsolutePath());
        }
    }

    static void write(File cacheRoot, final List<Entry> entries) throws IOException {
        if (cacheRoot == null) {
            throw new IOException("Cache root is required to write " + FILE_NAME);
        }
        File target = resolve(cacheRoot);
        final Base64.Encoder encoder = Base64.getEncoder();
        AtomicFileWriter.write(target, new AtomicFileWriter.ContentWriter() {
            @Override
            public void write(FileOutputStream output) throws IOException {
                output.write((HEADER + "\n").getBytes(StandardCharsets.UTF_8));
                for (Entry entry : entries) {
                    String sourceEncoded = encoder.encodeToString(
                            entry.sourceJar.getAbsolutePath().getBytes(StandardCharsets.UTF_8)
                    );
                    String overrideEncoded = encoder.encodeToString(
                            entry.overrideFileName.getBytes(StandardCharsets.UTF_8)
                    );
                    output.write((sourceEncoded + "\t" + overrideEncoded + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
        });
    }

    static List<Entry> read(File cacheRoot, File packageDir) throws IOException {
        if (cacheRoot == null) {
            return null;
        }
        File file = resolve(cacheRoot);
        if (!file.isFile()) {
            return null;
        }
        Base64.Decoder decoder = Base64.getDecoder();
        List<Entry> entries = new ArrayList<Entry>();
        BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)
        );
        try {
            String header = reader.readLine();
            if (!HEADER.equals(header)) {
                throw new IOException("Unsupported MTS mod source manifest header: " + header);
            }
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.length() == 0) {
                    continue;
                }
                int tab = line.indexOf('\t');
                if (tab <= 0 || line.indexOf('\t', tab + 1) >= 0) {
                    throw new IOException("Malformed MTS mod source manifest line");
                }
                String sourcePath;
                String overrideFileName;
                try {
                    sourcePath = new String(decoder.decode(line.substring(0, tab)), StandardCharsets.UTF_8);
                    overrideFileName = new String(decoder.decode(line.substring(tab + 1)), StandardCharsets.UTF_8);
                } catch (IllegalArgumentException error) {
                    throw new IOException("Invalid Base64 in MTS mod source manifest", error);
                }
                if (sourcePath.length() == 0) {
                    throw new IOException("Empty mod source path in MTS mod source manifest");
                }
                File overrideJar = null;
                if (overrideFileName.length() != 0) {
                    if (!isSafeSingleFileName(overrideFileName)) {
                        throw new IOException("Unsafe override jar name in MTS mod source manifest: " + overrideFileName);
                    }
                    if (packageDir == null) {
                        throw new IOException("Missing package dir for override jar: " + overrideFileName);
                    }
                    overrideJar = new File(packageDir, overrideFileName);
                }
                entries.add(new Entry(new File(sourcePath), overrideFileName, overrideJar));
            }
        } finally {
            reader.close();
        }
        return Collections.unmodifiableList(entries);
    }

    static List<Entry> readAndValidate(File cacheRoot, File packageDir) {
        try {
            List<Entry> entries = read(cacheRoot, packageDir);
            if (entries == null) {
                return null;
            }
            for (Entry entry : entries) {
                if (!entry.sourceJar.isFile() || entry.sourceJar.length() <= 0L) {
                    return null;
                }
                if (entry.overrideJar != null && (!entry.overrideJar.isFile() || entry.overrideJar.length() <= 0L)) {
                    return null;
                }
            }
            return entries;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isSafeSingleFileName(String name) {
        return name.indexOf('/') < 0 &&
                name.indexOf('\\') < 0 &&
                !".".equals(name) &&
                !"..".equals(name);
    }

    static final class Entry {
        final File sourceJar;
        final String overrideFileName;
        final File overrideJar;

        Entry(File sourceJar, String overrideFileName, File overrideJar) {
            this.sourceJar = sourceJar;
            this.overrideFileName = overrideFileName == null ? "" : overrideFileName;
            this.overrideJar = overrideJar;
        }
    }
}
