package com.arthenica.differentic.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

/**
 * DuckDB regression for a failed forced rebuild, run against the packaged {@code TraceCompactionMain}.
 * Every compaction is a fresh JVM, so the pending rebuild must survive between processes.
 *
 * <p>Run with {@code ./gradlew :backend:packagedCompactionTest}, which builds the jar first.
 */
@Tag("packaged")
@EnabledIfSystemProperty(named = PackagedCompactionRetryTest.JAR_PROPERTY, matches = ".+")
class PackagedCompactionRetryTest {

    static final String JAR_PROPERTY = "differentic.packagedJar";

    private static final String SEGMENT = "events-20261201T090000Z-7b1d4c2e-0f3a-4e5b-9c6d-1a2b3c4d5e6f-00001";

    private static final String FIXTURE = "/fixtures/trace/" + SEGMENT + ".jsonl";

    /** Valid fixture events with the seq that must survive deduplication (the lower one for e03). */
    private static final Map<String, Long> EXPECTED_EVENTS = expectedEvents();

    /** A sentinel mtime for the last good output; a published replacement is a new file with a new time. */
    private static final FileTime SENTINEL_TIME = FileTime.from(Instant.parse("2001-01-01T00:00:00Z"));

    @TempDir
    Path root;

    @Test
    void anOrdinaryRunInAFreshProcessRetriesAFailedForcedRebuild() throws Exception {
        Path raw = Files.createDirectories(TraceLayout.rawDir(root)).resolve(SEGMENT + JsonlTraceWriter.SEALED_SUFFIX);
        byte[] fixture;
        try (InputStream in = Objects.requireNonNull(getClass().getResourceAsStream(FIXTURE), FIXTURE)) {
            fixture = in.readAllBytes();
        }
        Files.write(raw, fixture);
        String rawHash = sha256(raw);
        Path target = TraceLayout.parquetDir(root).resolve(SEGMENT + TraceCompactor.PARQUET_SUFFIX);
        Path marker = TraceLayout.pendingMarker(root, SEGMENT);

        // A known good Parquet that DuckDB can query.
        CliResult built = compactCli(false);
        assertThat(built.exitCode()).as(built.output()).isZero();
        assertThat(built.statusOf(SEGMENT)).isEqualTo("COMPACTED");
        assertCorrectUniqueEvents(target);
        Files.setLastModifiedTime(target, SENTINEL_TIME);
        String goodHash = sha256(target);
        Object goodFileKey = fileKey(target);

        // Deterministic read failure before publication: the raw segment cannot be opened.
        Set<PosixFilePermission> rawPermissions = Files.getPosixFilePermissions(raw);
        Files.setPosixFilePermissions(raw, PosixFilePermissions.fromString("---------"));
        CliResult failed;
        try {
            assumeTrue(!Files.isReadable(raw), "running with permission to read an unreadable file");
            failed = compactCli(true);
        } finally {
            Files.setPosixFilePermissions(raw, rawPermissions);
        }
        assertThat(failed.exitCode()).as(failed.output()).isEqualTo(1);
        assertThat(failed.statusOf(SEGMENT)).isEqualTo("FAILED");
        assertThat(sha256(target)).isEqualTo(goodHash);
        assertThat(Files.getLastModifiedTime(target)).isEqualTo(SENTINEL_TIME);
        assertThat(fileKey(target)).isEqualTo(goodFileKey);
        assertCorrectUniqueEvents(target);
        assertThat(sha256(raw)).isEqualTo(rawHash);
        assertThat(marker).isRegularFile();
        assertThat(parquetDirEntries()).containsExactly(target);

        // The fault is cleared; an ordinary run in a new process retries the pending segment.
        CliResult retried = compactCli(false);
        assertThat(retried.exitCode()).as(retried.output()).isZero();
        assertThat(retried.statusOf(SEGMENT)).isEqualTo("COMPACTED");
        assertThat(parquetDirEntries()).as("one output at the same path, no temporary files")
                .containsExactly(target);
        assertThat(Files.getLastModifiedTime(target)).as("a newly published file replaced the old one")
                .isNotEqualTo(SENTINEL_TIME);
        if (goodFileKey != null) {
            assertThat(fileKey(target)).as("the replacement is a different file moved into place")
                    .isNotEqualTo(goodFileKey);
        }
        assertCorrectUniqueEvents(target);
        assertThat(sha256(raw)).isEqualTo(rawHash);
        assertThat(Files.readAllBytes(raw)).isEqualTo(fixture);
        assertThat(marker).doesNotExist();

        // The rebuilt segment is no longer pending.
        Files.setLastModifiedTime(target, SENTINEL_TIME);
        CliResult skipped = compactCli(false);
        assertThat(skipped.exitCode()).as(skipped.output()).isZero();
        assertThat(skipped.statusOf(SEGMENT)).isEqualTo("SKIPPED_EXISTING");
        assertThat(Files.getLastModifiedTime(target)).isEqualTo(SENTINEL_TIME);
        assertCorrectUniqueEvents(target);
        assertThat(sha256(raw)).isEqualTo(rawHash);
    }

    private void assertCorrectUniqueEvents(Path parquet) throws SQLException {
        try (Connection duckdb = DriverManager.getConnection("jdbc:duckdb:");
                Statement sql = duckdb.createStatement()) {
            String source = "read_parquet('" + parquet.toAbsolutePath().toString().replace("'", "''") + "')";
            try (ResultSet counts = sql.executeQuery(
                    "SELECT count(*), count(DISTINCT event_id), count(DISTINCT source_segment) FROM " + source)) {
                counts.next();
                assertThat(counts.getLong(1)).isEqualTo(EXPECTED_EVENTS.size());
                assertThat(counts.getLong(2)).isEqualTo(EXPECTED_EVENTS.size());
                assertThat(counts.getLong(3)).isEqualTo(1);
            }
            Map<String, Long> actual = new LinkedHashMap<>();
            try (ResultSet rows = sql.executeQuery("SELECT event_id, seq FROM " + source + " ORDER BY seq")) {
                while (rows.next()) {
                    actual.put(rows.getString(1), rows.getLong(2));
                }
            }
            assertThat(actual).containsExactlyEntriesOf(EXPECTED_EVENTS);
        }
    }

    /** Runs the packaged CLI in a fresh JVM, the way the README documents it. */
    private CliResult compactCli(boolean force) throws IOException, InterruptedException {
        String jar = System.getProperty(JAR_PROPERTY);
        assertThat(Path.of(jar)).isRegularFile();
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", jar,
                "-Dloader.main=com.arthenica.differentic.trace.TraceCompactionMain",
                "org.springframework.boot.loader.launch.PropertiesLauncher",
                root.toAbsolutePath().toString()));
        if (force) {
            command.add("--force");
        }
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        byte[] output = process.getInputStream().readAllBytes();
        assertThat(process.waitFor(2, TimeUnit.MINUTES)).isTrue();
        return new CliResult(process.exitValue(), new String(output, StandardCharsets.UTF_8));
    }

    private List<Path> parquetDirEntries() throws IOException {
        try (Stream<Path> entries = Files.list(TraceLayout.parquetDir(root))) {
            return entries.sorted().toList();
        }
    }

    private static Object fileKey(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class).fileKey();
    }

    private static String sha256(Path file) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    }

    private static Map<String, Long> expectedEvents() {
        Map<String, Long> events = new LinkedHashMap<>();
        for (int seq = 1; seq <= 5; seq++) {
            events.put("4f0c1a7e-1d2b-4c3d-8e4f-5a6b7c8d9e0" + seq, (long) seq);
        }
        return events;
    }

    private record CliResult(int exitCode, String output) {

        /** The status printed for a segment, as in {@code COMPACTED <segment> raw_lines=...}. */
        String statusOf(String segment) {
            return output.lines()
                    .map(line -> line.split(" ", 3))
                    .filter(parts -> parts.length >= 2 && parts[1].equals(segment))
                    .map(parts -> parts[0])
                    .reduce((first, second) -> {
                        throw new AssertionError("segment reported twice:\n" + output);
                    })
                    .orElseThrow(() -> new AssertionError("no report for " + segment + ":\n" + output));
        }
    }
}
