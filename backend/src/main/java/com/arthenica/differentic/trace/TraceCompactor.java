package com.arthenica.differentic.trace;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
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
            List<SegmentReport> reports = new ArrayList<>(segments.size());
            if (!segments.isEmpty()) {
                try (Connection duckdb = DriverManager.getConnection("jdbc:duckdb:")) {
                    for (Path segment : segments) {
                        reports.add(compactSegment(duckdb, segment, parquetDir, force));
                    }
                } catch (SQLException e) {
                    throw new IOException("Could not open DuckDB for trace compaction", e);
                }
            }
            return new CompactionRun(false, List.copyOf(reports));
        }
    }

    private SegmentReport compactSegment(Connection duckdb, Path segment, Path parquetDir, boolean force) {
        String segmentName = segmentName(segment);
        Path target = parquetDir.resolve(segmentName + PARQUET_SUFFIX);
        if (!force && Files.isRegularFile(target)) {
            return SegmentReport.skipped(segmentName);
        }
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
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            SegmentReport report = SegmentReport.compacted(segmentName, rawLines, distinct, rawLines - valid,
                    valid - distinct);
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
            return new SegmentReport(
                    segment, SegmentStatus.COMPACTED, rawLines, eventsWritten, malformedLines, duplicatesDropped, null);
        }

        static SegmentReport skipped(String segment) {
            return new SegmentReport(segment, SegmentStatus.SKIPPED_EXISTING, 0, 0, 0, 0, null);
        }

        static SegmentReport failed(String segment, String error) {
            return new SegmentReport(segment, SegmentStatus.FAILED, 0, 0, 0, 0, error);
        }
    }
}
