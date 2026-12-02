package com.arthenica.differentic.trace;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Compacts sealed raw JSONL segments into one Parquet file per segment using in-process DuckDB.
 *
 * <p>Reruns are safe: each segment has exactly one output file, written to a hidden temporary file
 * and moved into place atomically, and rows are deduplicated by {@code event_id}. Raw segments are
 * never modified. Only one compactor runs at a time per trace root, guarded by an OS file lock.
 *
 * <p>A forced rebuild of a segment that already has output first records a durable pending marker
 * under {@link TraceLayout#pendingDir}. Ordinary runs skip existing output only when no marker is
 * present, so a rebuild that fails keeps the last good Parquet and is retried by the next ordinary
 * run. The marker is cleared only after the replacement has been published.
 */
public final class TraceCompactor {

    static final String PARQUET_SUFFIX = ".parquet";
    static final String TEMP_SUFFIX = ".tmp";

    private static final Logger log = LoggerFactory.getLogger(TraceCompactor.class);

    private static final String COLUMNS = "{"
            + "event_id: 'VARCHAR', event_type: 'VARCHAR', schema_version: 'INTEGER', timestamp: 'VARCHAR', "
            + "writer_run_id: 'VARCHAR', seq: 'BIGINT', engine_version: 'VARCHAR', config_version: 'VARCHAR', "
            + "file_id: 'VARCHAR', comparison_id: 'VARCHAR', payload: 'JSON'}";

    private static final String VALID = "event_id IS NOT NULL AND event_type IS NOT NULL AND seq IS NOT NULL "
            + "AND TRY_CAST(timestamp AS TIMESTAMPTZ) IS NOT NULL";

    /** Runs after a segment's temporary output is written and before it is published. */
    @FunctionalInterface
    interface PublicationCheck {
        void beforePublish(String segmentName) throws IOException;
    }

    private final PublicationCheck publicationCheck;

    public TraceCompactor() {
        this(segmentName -> {});
    }

    /** For tests that inject a deterministic failure before publication. */
    TraceCompactor(PublicationCheck publicationCheck) {
        this.publicationCheck = publicationCheck;
    }

    public CompactionRun compact(Path traceRoot, boolean force) throws IOException {
        Path rawDir = TraceLayout.rawDir(traceRoot);
        Path parquetDir = TraceLayout.parquetDir(traceRoot);
        Files.createDirectories(parquetDir);
        try (FileChannel lockChannel = FileChannel.open(
                        TraceLayout.lockFile(traceRoot), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                FileLock lock = tryLock(lockChannel)) {
            if (lock == null) {
                return CompactionRun.lockHeld();
            }
            deleteTemporaryFiles(parquetDir);
            List<Path> segments = sealedSegments(rawDir);
            // Decide every segment, recording pending markers, before any DuckDB setup can fail.
            SegmentReport[] reports = new SegmentReport[segments.size()];
            List<Integer> rebuilds = new ArrayList<>();
            for (int i = 0; i < segments.size(); i++) {
                reports[i] = plan(traceRoot, parquetDir, segmentName(segments.get(i)), force);
                if (reports[i] == null) {
                    rebuilds.add(i);
                }
            }
            if (!rebuilds.isEmpty()) {
                try (Connection duckdb = DriverManager.getConnection("jdbc:duckdb:")) {
                    for (int i : rebuilds) {
                        reports[i] = compactSegment(duckdb, traceRoot, segments.get(i), parquetDir);
                    }
                } catch (SQLException e) {
                    throw new IOException("Could not open DuckDB for trace compaction", e);
                }
            }
            return new CompactionRun(false, List.of(reports));
        }
    }

    /**
     * Returns the final report for a segment that will not be rebuilt in this run, or {@code null}
     * when it should be rebuilt. A forced rebuild over existing output is marked pending first; if
     * the marker cannot be recorded the segment fails without starting the rebuild.
     */
    private static SegmentReport plan(Path traceRoot, Path parquetDir, String segmentName, boolean force) {
        Path target = parquetDir.resolve(segmentName + PARQUET_SUFFIX);
        if (!Files.isRegularFile(target)) {
            return null;
        }
        Path marker = TraceLayout.pendingMarker(traceRoot, segmentName);
        if (Files.isRegularFile(marker)) {
            log.info("Trace segment {} has a pending rebuild; retrying it", segmentName);
            return null;
        }
        if (!force) {
            return SegmentReport.skipped(segmentName);
        }
        try {
            markPending(marker);
            return null;
        } catch (IOException | RuntimeException e) {
            log.warn("Could not record a pending rebuild for trace segment {}; it was not rebuilt", segmentName, e);
            return SegmentReport.failed(segmentName, "could not record pending rebuild: " + e);
        }
    }

    private SegmentReport compactSegment(Connection duckdb, Path traceRoot, Path segment, Path parquetDir) {
        String segmentName = segmentName(segment);
        Path target = parquetDir.resolve(segmentName + PARQUET_SUFFIX);
        Path temp = parquetDir.resolve("." + segmentName + PARQUET_SUFFIX + "." + UUID.randomUUID() + TEMP_SUFFIX);
        try (Statement sql = duckdb.createStatement()) {
            long rawLines = countLines(segment);
            sql.execute("CREATE OR REPLACE TEMP TABLE segment_events AS SELECT * FROM read_json("
                    + literal(segment.toAbsolutePath().toString())
                    + ", format = 'newline_delimited', ignore_errors = true, columns = " + COLUMNS + ")");
            long valid = queryLong(sql, "SELECT count(*) FROM segment_events WHERE " + VALID);
            long distinct = queryLong(sql, "SELECT count(DISTINCT event_id) FROM segment_events WHERE " + VALID);
            sql.execute("COPY (SELECT event_id, event_type, schema_version, "
                    + "CAST(timestamp AS TIMESTAMPTZ) AS timestamp, writer_run_id, seq, engine_version, "
                    + "config_version, file_id, comparison_id, payload, " + literal(segmentName) + " AS source_segment "
                    + "FROM segment_events WHERE " + VALID + " "
                    + "QUALIFY row_number() OVER (PARTITION BY event_id ORDER BY seq) = 1 ORDER BY seq) "
                    + "TO " + literal(temp.toAbsolutePath().toString()) + " (FORMAT parquet)");
            publicationCheck.beforePublish(segmentName);
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            String clearError = clearPending(TraceLayout.pendingMarker(traceRoot, segmentName));
            SegmentReport report = SegmentReport.compacted(segmentName, rawLines, distinct, rawLines - valid,
                    valid - distinct, clearError);
            if (report.malformedLines() > 0) {
                log.warn("Trace segment {} had {} malformed line(s); they were left out of Parquet",
                        segmentName, report.malformedLines());
            }
            return report;
        } catch (SQLException | IOException | RuntimeException e) {
            log.warn("Could not compact trace segment {}; it will be retried on the next run", segmentName, e);
            return SegmentReport.failed(segmentName, e.toString());
        } finally {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException e) {
                log.warn("Could not delete temporary file {}", temp, e);
            }
            try (Statement cleanup = duckdb.createStatement()) {
                cleanup.execute("DROP TABLE IF EXISTS segment_events");
            } catch (SQLException e) {
                log.debug("Could not drop temporary table", e);
            }
        }
    }

    /** Durably records that a segment's existing output must be rebuilt. */
    private static void markPending(Path marker) throws IOException {
        Path dir = Files.createDirectories(marker.getParent());
        try (FileChannel channel = FileChannel.open(marker, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            channel.write(ByteBuffer.wrap(("forced rebuild requested " + Instant.now() + "\n")
                    .getBytes(StandardCharsets.UTF_8)));
            channel.force(true);
        }
        syncDirectory(dir);
    }

    /**
     * Clears a pending marker after publication. Returns an error description when the marker could
     * not be removed; the segment then stays eligible and the next run safely rebuilds it again.
     */
    private static String clearPending(Path marker) {
        try {
            if (Files.deleteIfExists(marker)) {
                syncDirectory(marker.getParent());
            }
            return null;
        } catch (IOException | RuntimeException e) {
            log.warn("Published trace segment output but could not clear pending marker {}; "
                    + "the next run will rebuild it again", marker, e);
            return "published, but could not clear pending marker: " + e;
        }
    }

    /** Best-effort fsync of a directory entry change; not every platform can open a directory. */
    private static void syncDirectory(Path dir) {
        try (FileChannel channel = FileChannel.open(dir, StandardOpenOption.READ)) {
            channel.force(true);
        } catch (IOException | RuntimeException e) {
            log.debug("Could not sync directory {}", dir, e);
        }
    }

    private static FileLock tryLock(FileChannel channel) throws IOException {
        try {
            return channel.tryLock();
        } catch (OverlappingFileLockException e) {
            return null;
        }
    }

    private static void deleteTemporaryFiles(Path parquetDir) throws IOException {
        try (DirectoryStream<Path> temps = Files.newDirectoryStream(parquetDir, ".*" + TEMP_SUFFIX)) {
            for (Path temp : temps) {
                Files.deleteIfExists(temp);
                log.info("Deleted leftover temporary file {}", temp.getFileName());
            }
        }
    }

    private static List<Path> sealedSegments(Path rawDir) throws IOException {
        if (!Files.isDirectory(rawDir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(rawDir)) {
            return files.filter(Files::isRegularFile)
                    .filter(path -> path.getFileName().toString().endsWith(JsonlTraceWriter.SEALED_SUFFIX))
                    .sorted()
                    .toList();
        }
    }

    private static String segmentName(Path segment) {
        String name = segment.getFileName().toString();
        return name.substring(0, name.length() - JsonlTraceWriter.SEALED_SUFFIX.length());
    }

    /** Counts non-blank lines, including a final line without a terminator. */
    private static long countLines(Path segment) throws IOException {
        long lines = 0;
        boolean content = false;
        try (InputStream in = new BufferedInputStream(Files.newInputStream(segment))) {
            int b;
            while ((b = in.read()) != -1) {
                if (b == '\n') {
                    if (content) {
                        lines++;
                    }
                    content = false;
                } else if (!Character.isWhitespace(b)) {
                    content = true;
                }
            }
        }
        return content ? lines + 1 : lines;
    }

    private static long queryLong(Statement sql, String query) throws SQLException {
        try (ResultSet result = sql.executeQuery(query)) {
            result.next();
            return result.getLong(1);
        }
    }

    private static String literal(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    /** The outcome of one compaction run. {@code busy} means another compactor held the lock. */
    public record CompactionRun(boolean busy, List<SegmentReport> segments) {

        static CompactionRun lockHeld() {
            return new CompactionRun(true, List.of());
        }

        public boolean hasFailures() {
            return segments.stream().anyMatch(segment -> segment.status() == SegmentStatus.FAILED);
        }

        public long compactedCount() {
            return segments.stream().filter(segment -> segment.status() == SegmentStatus.COMPACTED).count();
        }
    }

    public enum SegmentStatus {
        COMPACTED,
        SKIPPED_EXISTING,
        FAILED
    }

    public record SegmentReport(
            String segment,
            SegmentStatus status,
            long rawLines,
            long eventsWritten,
            long malformedLines,
            long duplicatesDropped,
            String error) {

        static SegmentReport compacted(
                String segment, long rawLines, long eventsWritten, long malformedLines, long duplicatesDropped) {
            return compacted(segment, rawLines, eventsWritten, malformedLines, duplicatesDropped, null);
        }

        /** A published segment; {@code error} notes a follow-up problem such as an uncleared marker. */
        static SegmentReport compacted(String segment, long rawLines, long eventsWritten, long malformedLines,
                long duplicatesDropped, String error) {
            return new SegmentReport(segment, SegmentStatus.COMPACTED, rawLines, eventsWritten, malformedLines,
                    duplicatesDropped, error);
        }

        static SegmentReport skipped(String segment) {
            return new SegmentReport(segment, SegmentStatus.SKIPPED_EXISTING, 0, 0, 0, 0, null);
        }

        static SegmentReport failed(String segment, String error) {
            return new SegmentReport(segment, SegmentStatus.FAILED, 0, 0, 0, 0, error);
        }
    }
}
