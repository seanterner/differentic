package com.arthenica.differentic.trace;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Runs compaction and the trace size check on one background thread so requests never wait on it.
 * Requests made while a run is queued coalesce into that run.
 */
public final class TraceCompactionScheduler implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(TraceCompactionScheduler.class);

    private final TraceCompactor compactor;
    private final Path traceRoot;
    private final long sizeWarningBytes;
    private final AtomicBoolean queued = new AtomicBoolean();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "trace-compaction");
        thread.setDaemon(true);
        return thread;
    });

    public TraceCompactionScheduler(TraceCompactor compactor, Path traceRoot, long sizeWarningBytes) {
        this.compactor = compactor;
        this.traceRoot = traceRoot;
        this.sizeWarningBytes = sizeWarningBytes;
    }

    public void request() {
        if (queued.compareAndSet(false, true)) {
            try {
                executor.execute(this::run);
            } catch (RejectedExecutionException e) {
                queued.set(false);
            }
        }
    }

    private void run() {
        queued.set(false);
        try {
            TraceCompactor.CompactionRun result = compactor.compact(traceRoot, false);
            if (result.busy()) {
                log.info("Trace compaction skipped: another compactor holds the lock");
            } else if (result.compactedCount() > 0 || result.hasFailures()) {
                log.info("Trace compaction finished: {}", result.segments());
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Trace compaction failed; it will be retried on the next run", e);
        }
        warnIfOverSize();
    }

    void warnIfOverSize() {
        long size = directorySize(traceRoot);
        if (size > sizeWarningBytes) {
            log.warn("Trace directory {} uses {} bytes, above the {} byte warning threshold; "
                    + "prune raw segments together with their Parquet files", traceRoot, size, sizeWarningBytes);
        }
    }

    static long directorySize(Path root) {
        if (!Files.isDirectory(root)) {
            return 0;
        }
        try (Stream<Path> files = Files.walk(root)) {
            return files.filter(Files::isRegularFile).mapToLong(path -> {
                try {
                    return Files.size(path);
                } catch (IOException e) {
                    return 0;
                }
            }).sum();
        } catch (IOException | RuntimeException e) {
            log.warn("Could not measure trace directory {}", root, e);
            return 0;
        }
    }

    @Override
    public void close() {
        executor.shutdownNow();
        try {
            executor.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
