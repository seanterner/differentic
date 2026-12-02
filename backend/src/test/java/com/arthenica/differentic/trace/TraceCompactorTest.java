package com.arthenica.differentic.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.arthenica.differentic.trace.TraceCompactor.CompactionRun;
import com.arthenica.differentic.trace.TraceCompactor.SegmentReport;
import com.arthenica.differentic.trace.TraceCompactor.SegmentStatus;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Verifies compaction output by querying the Parquet files with DuckDB. */
class TraceCompactorTest {

    private static final TraceVersions VERSIONS = new TraceVersions("0.1.0-test", "cfg-0123456789abcdef");

    record Registered(String name, String contentHash) implements TracePayload {}

    record Started(String originalFileId, String revisedFileId) implements TracePayload {}

    record Finished(String status, long durationMs, String errorCode) implements TracePayload {}

    @TempDir
    Path root;

    /** Segments whose rebuild fails just before publication, as an injected write fault. */
    private final Set<String> faults = new HashSet<>();

    /** Segments that reached publication, in order. */
    private final List<String> publishAttempts = new ArrayList<>();

    private final TraceCompactor compactor = new TraceCompactor(segment -> {
        publishAttempts.add(segment);
        if (faults.contains(segment)) {
            throw new IOException("injected fault for " + segment);
        }
    });

    @Test
    void compactingTwiceKeepsOneCopyOfEachEventAndTheRawJsonl() throws Exception {
        int events = writeLifecycleTrace(400);
        Map<Path, String> rawBefore = hashes(rawFiles());
        assertThat(rawBefore).hasSizeGreaterThan(1);

        CompactionRun first = compactor.compact(root, false);
        assertThat(first.segments()).extracting(SegmentReport::status).containsOnly(SegmentStatus.COMPACTED);
        assertThat(first.segments().stream().mapToLong(SegmentReport::eventsWritten).sum()).isEqualTo(events);
        assertUniqueEvents(events);

        CompactionRun second = compactor.compact(root, false);
        assertThat(second.segments()).extracting(SegmentReport::status)
                .containsOnly(SegmentStatus.SKIPPED_EXISTING);
        assertUniqueEvents(events);

        CompactionRun forced = compactor.compact(root, true);
        assertThat(forced.segments()).extracting(SegmentReport::status).containsOnly(SegmentStatus.COMPACTED);
        assertUniqueEvents(events);

        assertThat(hashes(rawFiles())).isEqualTo(rawBefore);
        assertThat(parquetFiles()).hasSameSizeAs(rawBefore.keySet());
        assertThat(tempFiles()).isEmpty();
    }

    @Test
    void reusedRegistrationJoinsToBothComparisonsAndFailureIsRecorded() throws Exception {
        writeLifecycleTrace(400);
        compactor.compact(root, false);

        try (Connection duckdb = duckdb()) {
            assertThat(queryLong(duckdb, "SELECT count(*) FROM events WHERE event_type = 'file_registered' "
                    + "AND file_id = 'F1' AND comparison_id IS NULL")).isEqualTo(1);
            assertThat(queryLong(duckdb, "SELECT count(DISTINCT s.comparison_id) FROM events s "
                    + "JOIN events r ON r.event_type = 'file_registered' "
                    + "AND r.file_id = s.payload->>'original_file_id' "
                    + "WHERE s.event_type = 'comparison_started' AND r.file_id = 'F1'")).isEqualTo(2);
            assertThat(queryLong(duckdb, "SELECT count(*) FROM events WHERE event_type = 'comparison_started' "
                    + "AND file_id IS NULL AND comparison_id IN ('C1', 'C2', 'C3')")).isEqualTo(3);
            try (Statement sql = duckdb.createStatement();
                    ResultSet failed = sql.executeQuery("SELECT payload->>'status', payload->>'error_code', "
                            + "(SELECT seq FROM events WHERE event_type = 'comparison_started' "
                            + "AND comparison_id = 'C3') < seq FROM events "
                            + "WHERE event_type = 'comparison_failed' AND comparison_id = 'C3'")) {
                assertThat(failed.next()).isTrue();
                assertThat(failed.getString(1)).isEqualTo("failed");
                assertThat(failed.getString(2)).isEqualTo("extraction_error");
                assertThat(failed.getBoolean(3)).isTrue();
                assertThat(failed.next()).isFalse();
            }
            assertThat(queryString(duckdb, "SELECT typeof(timestamp) || ',' || typeof(seq) || ',' "
                    + "|| typeof(schema_version) FROM events LIMIT 1"))
                    .isEqualTo("TIMESTAMP WITH TIME ZONE,BIGINT,INTEGER");
        }
    }

    @Test
    void dropsDuplicateLinesAndSkipsTornOrIncompleteRecords() throws Exception {
        try (JsonlTraceWriter writer = writer(1 << 20)) {
            for (int i = 0; i < 5; i++) {
                writer.append(TraceEventType.COMPARISON_STARTED, TraceKey.comparison("C" + i), new Started("F1", "F2"));
            }
        }
        Path segment = rawFiles().getFirst();
        List<String> lines = Files.readAllLines(segment);
        String content = String.join("\n", lines) + "\n"
                + lines.get(1) + "\n" // duplicated event
                + "{\"event_type\":\"comparison_started\",\"seq\":99,\"timestamp\":\"2026-12-01T00:00:00Z\"}\n"
                + "{\"event_id\":\"e-bad-ts\",\"event_type\":\"x\",\"seq\":100,\"timestamp\":\"yesterday\"}\n"
                + lines.get(2).substring(0, lines.get(2).length() / 2); // torn tail
        Files.writeString(segment, content);

        SegmentReport report = compactor.compact(root, false).segments().getFirst();

        assertThat(report.status()).isEqualTo(SegmentStatus.COMPACTED);
        assertThat(report.rawLines()).isEqualTo(9);
        assertThat(report.eventsWritten()).isEqualTo(5);
        assertThat(report.duplicatesDropped()).isEqualTo(1);
        assertThat(report.malformedLines()).isEqualTo(3);
        assertUniqueEvents(5);
    }

    @Test
    void recoversFromAPartialTraceWriteThroughSealingAndCompaction() throws Exception {
        // A crashed run leaves an unsealed segment with a torn last record.
        try (JsonlTraceWriter writer = writer(1 << 20)) {
            writer.append(TraceEventType.FILE_REGISTERED, TraceKey.file("F1"), new Registered("a.txt", "h1"));
            writer.append(TraceEventType.FILE_REGISTERED, TraceKey.file("F2"), new Registered("b.txt", "h2"));
        }
        Path sealed = rawFiles().getFirst();
        String text = Files.readString(sealed);
        Path open = sealed.resolveSibling(sealed.getFileName() + ".open");
        Files.writeString(open, text + text.substring(0, 40));
        Files.delete(sealed);

        // The open segment is not compacted while unsealed.
        assertThat(compactor.compact(root, false).segments()).isEmpty();

        // The next writer start seals it; compaction then keeps the complete records.
        new JsonlTraceWriter(root, 1 << 20, Clock.systemUTC(), VERSIONS, null).close();
        SegmentReport report = compactor.compact(root, false).segments().getFirst();
        assertThat(report.status()).isEqualTo(SegmentStatus.COMPACTED);
        assertThat(report.malformedLines()).isEqualTo(1);
        assertUniqueEvents(2);
    }

    @Test
    void removesLeftoverTemporaryFilesFromAnInterruptedRun() throws Exception {
        writeLifecycleTrace(1 << 20);
        Path parquetDir = Files.createDirectories(root.resolve("parquet"));
        Path leftover = parquetDir.resolve(".events-x.parquet.0000.tmp");
        Files.writeString(leftover, "PAR1 partial");

        compactor.compact(root, false);

        assertThat(leftover).doesNotExist();
        assertThat(tempFiles()).isEmpty();
    }

    @Test
    void aFailedSegmentLeavesNoOutputAndIsRetriedOnTheNextRun() throws Exception {
        int events = writeLifecycleTrace(1 << 20);
        Path segment = rawFiles().getFirst();
        String name = segment.getFileName().toString().replace(".jsonl", ".parquet");
        Path blocker = Files.createDirectories(root.resolve("parquet").resolve(name));
        Files.writeString(blocker.resolve("keep"), "x");

        CompactionRun failed = compactor.compact(root, false);
        assertThat(failed.hasFailures()).isTrue();
        assertThat(failed.segments().getFirst().status()).isEqualTo(SegmentStatus.FAILED);
        assertThat(tempFiles()).isEmpty();

        Files.delete(blocker.resolve("keep"));
        Files.delete(blocker);
        CompactionRun retried = compactor.compact(root, false);
        assertThat(retried.segments().getFirst().status()).isEqualTo(SegmentStatus.COMPACTED);
        assertUniqueEvents(events);
    }

    @Test
    void aFailedForcedRebuildKeepsTheLastGoodOutputAndTheNextOrdinaryRunRetriesIt() throws Exception {
        int events = writeLifecycleTrace(1 << 20);
        Map<Path, String> rawBefore = hashes(rawFiles());
        compactor.compact(root, false);
        String segment = segmentName(rawFiles().getFirst());
        Map<Path, String> goodOutput = hashes(parquetFiles());
        publishAttempts.clear();

        faults.add(segment);
        CompactionRun forced = compactor.compact(root, true);
        assertThat(forced.segments()).singleElement().satisfies(report -> {
            assertThat(report.status()).isEqualTo(SegmentStatus.FAILED);
            assertThat(report.error()).contains("injected fault");
        });
        assertThat(publishAttempts).containsExactly(segment);
        assertThat(hashes(parquetFiles())).isEqualTo(goodOutput);
        assertUniqueEvents(events);
        assertThat(pendingMarker(segment)).isRegularFile();
        assertThat(tempFiles()).isEmpty();

        faults.clear();
        CompactionRun retried = compactor.compact(root, false);
        assertThat(retried.segments()).singleElement().satisfies(report -> {
            assertThat(report.status()).isEqualTo(SegmentStatus.COMPACTED);
            assertThat(report.eventsWritten()).isEqualTo(events);
            assertThat(report.error()).isNull();
        });
        assertThat(pendingMarker(segment)).doesNotExist();
        assertThat(parquetFiles()).isEqualTo(List.copyOf(goodOutput.keySet()));
        assertUniqueEvents(events);

        assertThat(compactor.compact(root, false).segments()).extracting(SegmentReport::status)
                .containsExactly(SegmentStatus.SKIPPED_EXISTING);
        assertThat(publishAttempts).containsExactly(segment, segment);
        assertThat(hashes(rawFiles())).isEqualTo(rawBefore);
        assertThat(tempFiles()).isEmpty();
    }

    @Test
    void anOrdinaryRetryThatFailsAgainStaysPendingWhileAnUnaffectedSegmentCompacts() throws Exception {
        int events = writeLifecycleTrace(400);
        Map<Path, String> rawBefore = hashes(rawFiles());
        assertThat(rawBefore).hasSizeGreaterThanOrEqualTo(3);
        compactor.compact(root, false);
        List<Path> raw = rawFiles();
        String failing = segmentName(raw.get(0));
        String unaffected = segmentName(raw.get(1));
        Path failingOutput = parquetFile(failing);
        String goodFailingOutput = hashes(List.of(failingOutput)).get(failingOutput);

        faults.add(failing);
        CompactionRun forced = compactor.compact(root, true);
        assertThat(statuses(forced)).containsEntry(failing, SegmentStatus.FAILED)
                .doesNotContainValue(SegmentStatus.SKIPPED_EXISTING);
        assertThat(forced.segments()).filteredOn(report -> !report.segment().equals(failing))
                .extracting(SegmentReport::status).containsOnly(SegmentStatus.COMPACTED);

        // The unaffected segment loses its output, so the ordinary retry has other eligible work.
        Files.delete(parquetFile(unaffected));
        CompactionRun retry = compactor.compact(root, false);
        Map<String, SegmentStatus> retryStatuses = statuses(retry);
        assertThat(retryStatuses).containsEntry(failing, SegmentStatus.FAILED)
                .containsEntry(unaffected, SegmentStatus.COMPACTED);
        assertThat(retryStatuses.entrySet()).filteredOn(entry -> !entry.getKey().equals(failing)
                        && !entry.getKey().equals(unaffected))
                .extracting(Map.Entry::getValue).containsOnly(SegmentStatus.SKIPPED_EXISTING);
        assertThat(pendingMarker(failing)).isRegularFile();
        assertThat(pendingMarker(unaffected)).doesNotExist();
        assertThat(hashes(List.of(failingOutput)).get(failingOutput)).isEqualTo(goodFailingOutput);
        assertThat(parquetFiles()).hasSameSizeAs(rawBefore.keySet());
        assertUniqueEvents(events);

        faults.clear();
        Map<String, SegmentStatus> recovered = statuses(compactor.compact(root, false));
        assertThat(recovered).containsEntry(failing, SegmentStatus.COMPACTED);
        assertThat(recovered.entrySet()).filteredOn(entry -> !entry.getKey().equals(failing))
                .extracting(Map.Entry::getValue).containsOnly(SegmentStatus.SKIPPED_EXISTING);
        assertThat(pendingMarker(failing)).doesNotExist();
        assertUniqueEvents(events);
        assertThat(hashes(rawFiles())).isEqualTo(rawBefore);
    }

    @Test
    void aPendingMarkerSurvivesStaleTemporaryFileCleanup() throws Exception {
        int events = writeLifecycleTrace(1 << 20);
        compactor.compact(root, false);
        String segment = segmentName(rawFiles().getFirst());
        faults.add(segment);
        assertThat(compactor.compact(root, true).hasFailures()).isTrue();

        Path leftover = root.resolve("parquet").resolve("." + segment + ".parquet.0000.tmp");
        Files.writeString(leftover, "PAR1 partial");
        CompactionRun stillFailing = compactor.compact(root, false);
        assertThat(stillFailing.segments()).extracting(SegmentReport::status).containsExactly(SegmentStatus.FAILED);
        assertThat(leftover).doesNotExist();
        assertThat(pendingMarker(segment)).isRegularFile();

        faults.clear();
        assertThat(compactor.compact(root, false).segments()).extracting(SegmentReport::status)
                .containsExactly(SegmentStatus.COMPACTED);
        assertThat(pendingMarker(segment)).doesNotExist();
        assertUniqueEvents(events);
        assertThat(tempFiles()).isEmpty();
    }

    @Test
    void aForcedRebuildThatCannotRecordItsMarkerFailsBeforeRebuilding() throws Exception {
        int events = writeLifecycleTrace(1 << 20);
        compactor.compact(root, false);
        Map<Path, String> goodOutput = hashes(parquetFiles());
        publishAttempts.clear();
        // A regular file where the pending directory belongs makes the marker unwritable.
        Files.writeString(TraceLayout.pendingDir(root), "not a directory");

        CompactionRun forced = compactor.compact(root, true);

        assertThat(forced.segments()).singleElement().satisfies(report -> {
            assertThat(report.status()).isEqualTo(SegmentStatus.FAILED);
            assertThat(report.error()).contains("pending");
        });
        assertThat(publishAttempts).isEmpty();
        assertThat(hashes(parquetFiles())).isEqualTo(goodOutput);
        assertUniqueEvents(events);
    }

    @Test
    void aMarkerThatCannotBeClearedIsReportedAndLeavesTheSegmentEligible() throws Exception {
        int events = writeLifecycleTrace(1 << 20);
        compactor.compact(root, false);
        String segment = segmentName(rawFiles().getFirst());
        faults.add(segment);
        compactor.compact(root, true);
        faults.clear();

        Path pendingDir = TraceLayout.pendingDir(root);
        assumeTrue(pendingDir.getFileSystem().supportedFileAttributeViews().contains("posix"));
        Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(pendingDir);
        Files.setPosixFilePermissions(pendingDir, PosixFilePermissions.fromString("r-xr-xr-x"));
        CompactionRun published;
        try {
            Path probe = pendingDir.resolve("probe");
            assumeTrue(!Files.isWritable(pendingDir), "running with permission to write a read-only directory");
            published = compactor.compact(root, false);
            assertThat(probe).doesNotExist();
        } finally {
            Files.setPosixFilePermissions(pendingDir, permissions);
        }

        assertThat(published.segments()).singleElement().satisfies(report -> {
            assertThat(report.status()).isEqualTo(SegmentStatus.COMPACTED);
            assertThat(report.error()).contains("pending");
        });
        assertThat(pendingMarker(segment)).isRegularFile();
        assertUniqueEvents(events);

        assertThat(compactor.compact(root, false).segments()).extracting(SegmentReport::status)
                .containsExactly(SegmentStatus.COMPACTED);
        assertThat(pendingMarker(segment)).doesNotExist();
        assertThat(compactor.compact(root, false).segments()).extracting(SegmentReport::status)
                .containsExactly(SegmentStatus.SKIPPED_EXISTING);
    }

    @Test
    void reportsBusyWhileAnotherCompactorHoldsTheLock() throws Exception {
        writeLifecycleTrace(1 << 20);
        Files.createDirectories(root);
        try (FileChannel channel = FileChannel.open(
                        root.resolve(TraceLayout.LOCK_FILE), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                FileLock ignored = channel.lock()) {
            CompactionRun run = compactor.compact(root, false);
            assertThat(run.busy()).isTrue();
            assertThat(parquetFiles()).isEmpty();
            assertThat(compactor.compact(root, true).busy()).isTrue();
            assertThat(TraceLayout.pendingDir(root)).doesNotExist();
        }
        assertThat(compactor.compact(root, false).busy()).isFalse();
    }

    /** Writes registrations, two comparisons reusing F1, and a failed comparison. Returns the event count. */
    private int writeLifecycleTrace(long segmentMaxBytes) {
        try (JsonlTraceWriter writer = writer(segmentMaxBytes)) {
            writer.append(TraceEventType.FILE_REGISTERED, TraceKey.file("F1"), new Registered("a.txt", "h1"));
            writer.append(TraceEventType.FILE_REGISTERED, TraceKey.file("F2"), new Registered("b.txt", "h2"));
            writer.append(TraceEventType.FILE_REGISTERED, TraceKey.file("F3"), new Registered("c.txt", "h3"));
            writer.append(TraceEventType.COMPARISON_STARTED, TraceKey.comparison("C1"), new Started("F1", "F2"));
            writer.append(TraceEventType.COMPARISON_COMPLETED, TraceKey.comparison("C1"),
                    new Finished("completed", 12, null));
            writer.append(TraceEventType.COMPARISON_STARTED, TraceKey.comparison("C2"), new Started("F1", "F3"));
            writer.append(TraceEventType.COMPARISON_COMPLETED, TraceKey.comparison("C2"),
                    new Finished("completed", 9, null));
            writer.append(TraceEventType.COMPARISON_STARTED, TraceKey.comparison("C3"), new Started("F2", "F3"));
            writer.append(TraceEventType.COMPARISON_FAILED, TraceKey.comparison("C3"),
                    new Finished("failed", 3, "extraction_error"));
            assertThat(writer.stats().failed()).isZero();
            return (int) writer.stats().appended();
        }
    }

    private void assertUniqueEvents(long expected) throws SQLException {
        try (Connection duckdb = duckdb()) {
            assertThat(queryLong(duckdb, "SELECT count(*) FROM events")).isEqualTo(expected);
            assertThat(queryLong(duckdb, "SELECT count(DISTINCT event_id) FROM events")).isEqualTo(expected);
        }
    }

    private Connection duckdb() throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:duckdb:");
        try (Statement sql = connection.createStatement()) {
            sql.execute("CREATE VIEW events AS SELECT * FROM read_parquet('"
                    + root.resolve("parquet").toAbsolutePath().toString().replace("'", "''") + "/*.parquet')");
        }
        return connection;
    }

    private static long queryLong(Connection duckdb, String query) throws SQLException {
        try (Statement sql = duckdb.createStatement(); ResultSet result = sql.executeQuery(query)) {
            result.next();
            return result.getLong(1);
        }
    }

    private static String queryString(Connection duckdb, String query) throws SQLException {
        try (Statement sql = duckdb.createStatement(); ResultSet result = sql.executeQuery(query)) {
            result.next();
            return result.getString(1);
        }
    }

    private JsonlTraceWriter writer(long segmentMaxBytes) {
        return new JsonlTraceWriter(root, segmentMaxBytes, Clock.systemUTC(), VERSIONS, null);
    }

    private static String segmentName(Path rawSegment) {
        String name = rawSegment.getFileName().toString();
        return name.substring(0, name.length() - JsonlTraceWriter.SEALED_SUFFIX.length());
    }

    private Path parquetFile(String segment) {
        return root.resolve("parquet").resolve(segment + TraceCompactor.PARQUET_SUFFIX);
    }

    private Path pendingMarker(String segment) {
        return TraceLayout.pendingMarker(root, segment);
    }

    private static Map<String, SegmentStatus> statuses(CompactionRun run) {
        Map<String, SegmentStatus> statuses = new LinkedHashMap<>();
        run.segments().forEach(report -> statuses.put(report.segment(), report.status()));
        return statuses;
    }

    private List<Path> rawFiles() throws IOException {
        return list(root.resolve("raw"), ".jsonl");
    }

    private List<Path> parquetFiles() throws IOException {
        return Files.isDirectory(root.resolve("parquet")) ? list(root.resolve("parquet"), ".parquet") : List.of();
    }

    private List<Path> tempFiles() throws IOException {
        return list(root.resolve("parquet"), ".tmp");
    }

    private static List<Path> list(Path dir, String suffix) throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(path -> path.getFileName().toString().endsWith(suffix))
                    .filter(Files::isRegularFile)
                    .sorted()
                    .toList();
        }
    }

    private static Map<Path, String> hashes(List<Path> files) throws Exception {
        Map<Path, String> hashes = new LinkedHashMap<>();
        for (Path file : files) {
            hashes.put(file, HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))));
        }
        return hashes;
    }
}
