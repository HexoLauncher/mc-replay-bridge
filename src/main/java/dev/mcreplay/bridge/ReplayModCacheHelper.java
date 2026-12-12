package dev.mcreplay.bridge;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;
import java.util.zip.Inflater;

/**
 * Speeds up Replay Mod's quick-mode analysis without changing its on-disk cache format:
 * <ul>
 *   <li>Reuses a per-thread {@link Deflater} and {@link Inflater} in ReplayStudio's
 *       {@code Utils.writeCompressedPacket} / {@code readCompressedPacket}, which otherwise
 *       allocate a new native zlib stream per packet without calling {@code end()}.</li>
 *   <li>Buffers {@code ZipReplayFile.writeCache} in front of {@link GZIPOutputStream} so
 *       single-byte {@code StreamNetOutput.writeByte} calls do not allocate a {@code byte[1]}
 *       and enter JNI per byte.</li>
 *   <li>Stages {@code quickModeCache.bin} and {@code quickModeCacheIndex.bin} to temporary
 *       {@code .part-*} files during {@code RandomAccessReplay.analyseReplay} and atomically
 *       publishes them only after analysis completes, deleting partial files immediately if
 *       indexing is interrupted (for example by {@code POST /close}).</li>
 * </ul>
 */
public final class ReplayModCacheHelper {
    private static final int IO_BUFFER_BYTES = 64 * 1024;
    private static final String QUICK_CACHE = "quickModeCache.bin";
    private static final String QUICK_CACHE_INDEX = "quickModeCacheIndex.bin";
    private static final String PART_MARKER = ".part-";

    private static final ThreadLocal<ReusableDeflater> DEFLATER = new ThreadLocal<>();
    private static final ThreadLocal<ReusableInflater> INFLATER = new ThreadLocal<>();
    private static final ThreadLocal<AnalysisStaging> STAGING = new ThreadLocal<>();
    private static final Set<Path> ACTIVE_PARTS = ConcurrentHashMap.newKeySet();

    private ReplayModCacheHelper() {}

    /** Returns a reset, thread-local {@link Deflater} for {@code Utils.writeCompressedPacket}. */
    public static Deflater borrowDeflater() {
        ReusableDeflater d = DEFLATER.get();
        if (d == null) {
            d = new ReusableDeflater();
            DEFLATER.set(d);
        } else {
            d.reset();
        }
        return d;
    }

    /** Returns a reset, thread-local {@link Inflater} for {@code Utils.readCompressedPacket}. */
    public static Inflater borrowInflater() {
        ReusableInflater i = INFLATER.get();
        if (i == null) {
            i = new ReusableInflater();
            INFLATER.set(i);
        } else {
            i.reset();
        }
        return i;
    }

    /** Ends and removes the current thread's cached {@link Deflater} after analysis finishes or aborts. */
    public static void releaseDeflater() {
        ReusableDeflater d = DEFLATER.get();
        if (d != null) {
            DEFLATER.remove();
            d.reallyEnd();
        }
    }

    /** Starts staging quick-mode cache writes for {@code RandomAccessReplay.analyseReplay}. */
    public static void beginAnalysis() {
        STAGING.set(new AnalysisStaging());
    }

    /** Marks the analysis body complete before {@code try-with-resources} closes the staged streams. */
    public static void markAnalysisComplete() {
        AnalysisStaging staging = STAGING.get();
        if (staging != null) staging.completed = true;
    }

    /**
     * Publishes staged cache files atomically after {@code analyseReplay} has closed both streams
     * cleanly, publishing the data file before the index file.
     */
    public static void commitAnalysis() {
        AnalysisStaging staging = STAGING.get();
        STAGING.remove();
        try {
            if (staging == null || staging.files.isEmpty()) return;
            if (!staging.completed) {
                deleteAll(staging.files);
                return;
            }
            // Publish quickModeCache.bin before quickModeCacheIndex.bin because Replay Mod checks
            // quickModeCacheIndex.bin first when loading from cache.
            staging.files.sort((a, b) -> Integer.compare(publishOrder(a.target), publishOrder(b.target)));
            try {
                for (StagedFile sf : staging.files) {
                    if (Files.exists(sf.part)) {
                        moveReplacing(sf.part, sf.target);
                    }
                    ACTIVE_PARTS.remove(sf.part);
                }
            } catch (IOException e) {
                BridgeMod.LOG.warn("Failed to publish staged Replay Mod quick-mode cache", e);
                deleteAll(staging.files);
            }
        } finally {
            releaseDeflater();
        }
    }

    /**
     * Replacement for {@code ZipReplayFile.writeCache(String)}: buffers writes in front of
     * {@link GZIPOutputStream} and stages quick-mode cache files when called inside
     * {@code RandomAccessReplay.analyseReplay}.
     */
    public static OutputStream openCacheOutput(File cacheDir, String entry) throws IOException {
        Path target = cacheDir.toPath().resolve(entry);
        Path parent = target.getParent();
        if (parent != null) Files.createDirectories(parent);

        AnalysisStaging staging = STAGING.get();
        if (staging != null && (QUICK_CACHE.equals(entry) || QUICK_CACHE_INDEX.equals(entry))) {
            if (parent != null) sweepStaleParts(parent);
            Path part = target.resolveSibling(entry + PART_MARKER + Thread.currentThread().getId() + "-" + System.nanoTime());
            ACTIVE_PARTS.add(part);
            boolean opened = false;
            try {
                OutputStream raw = Files.newOutputStream(part);
                OutputStream buffered = new BufferedOutputStream(
                    new GZIPOutputStream(new BufferedOutputStream(raw, IO_BUFFER_BYTES), IO_BUFFER_BYTES),
                    IO_BUFFER_BYTES
                );
                StagedFile sf = new StagedFile(part, target);
                staging.files.add(sf);
                staging.openCount++;
                opened = true;
                return new StagingOutputStream(buffered, staging, sf);
            } finally {
                if (!opened) {
                    ACTIVE_PARTS.remove(part);
                    deleteQuietly(part);
                }
            }
        }

        OutputStream raw = Files.newOutputStream(target);
        return new BufferedOutputStream(
            new GZIPOutputStream(new BufferedOutputStream(raw, IO_BUFFER_BYTES), 8192),
            IO_BUFFER_BYTES
        );
    }

    private static int publishOrder(Path target) {
        Path name = target.getFileName();
        return name != null && QUICK_CACHE_INDEX.equals(name.toString()) ? 1 : 0;
    }

    private static void moveReplacing(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException atomicUnsupported) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void sweepStaleParts(Path dir) {
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir, "*" + PART_MARKER + "*")) {
            for (Path p : stream) {
                if (!ACTIVE_PARTS.contains(p)) deleteQuietly(p);
            }
        } catch (IOException ignored) {
            // Best-effort cleanup of stale staging files from a prior crash.
        }
    }

    private static void deleteAll(List<StagedFile> files) {
        for (StagedFile sf : files) {
            ACTIVE_PARTS.remove(sf.part);
            deleteQuietly(sf.part);
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    private static final class AnalysisStaging {
        final List<StagedFile> files = new ArrayList<>(2);
        boolean completed;
        int openCount;
    }

    private record StagedFile(Path part, Path target) {}

    private static final class StagingOutputStream extends FilterOutputStream {
        private final AnalysisStaging staging;
        private final StagedFile staged;
        private boolean closed;

        StagingOutputStream(OutputStream out, AnalysisStaging staging, StagedFile staged) {
            super(out);
            this.staging = staging;
            this.staged = staged;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
        }

        @Override
        public void close() throws IOException {
            if (closed) return;
            closed = true;
            IOException closeErr = null;
            try {
                out.close();
            } catch (IOException e) {
                closeErr = e;
            } finally {
                staging.openCount--;
                if (!staging.completed || closeErr != null) {
                    ACTIVE_PARTS.remove(staged.part);
                    deleteQuietly(staged.part);
                    if (staging.openCount <= 0) {
                        STAGING.remove();
                        releaseDeflater();
                    }
                }
            }
            if (closeErr != null) throw closeErr;
        }
    }

    private static final class ReusableDeflater extends Deflater {
        @Override
        public void end() {
            reset();
        }

        void reallyEnd() {
            super.end();
        }
    }

    private static final class ReusableInflater extends Inflater {
        @Override
        public void end() {
            reset();
        }
    }
}
