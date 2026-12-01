package com.arthenica.differentic.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class JsonlTraceWriterTest {

    private static final TraceVersions VERSIONS = new TraceVersions("0.1.0-test", "cfg-0123456789abcdef");
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Set<String> ENVELOPE_FIELDS = Set.of(
            "event_id",
            "event_type",
            "schema_version",
            "timestamp",
            "writer_run_id",
            "seq",
            "engine_version",
            "config_version",
            "payload");

    record Registered(String name, String contentHash) implements TracePayload {}

    record Started(String originalFileId, String revisedFileId) implements TracePayload {}

    record Counted(int sectionCount, Integer warningCount) implements TracePayload {}

    @TempDir
    Path root;

    @Test
    void writesParseableEnvelopeKeyedByFileOrComparison() throws IOException {
        Instant at = Instant.parse("2026-12-01T10:15:30.123456789Z");
        try (JsonlTraceWriter writer = writer(Clock.fixed(at, ZoneOffset.UTC), 1 << 20)) {
            writer.append(TraceEventType.FILE_REGISTERED, TraceKey.file("F1"), new Registered("a.txt", "ab12"));
            writer.append(TraceEventType.COMPARISON_STARTED, TraceKey.comparison("C1"), new Started("F1", "F2"));
        }

        List<JsonNode> records = readAll();
        assertThat(records).hasSize(2);

        JsonNode registered = records.get(0);
        assertThat(registered.get("event_type").asString()).isEqualTo("file_registered");
        assertThat(registered.get("file_id").asString()).isEqualTo("F1");
        assertThat(registered.has("comparison_id")).isFalse();
        assertThat(registered.get("payload").get("name").asString()).isEqualTo("a.txt");
        assertThat(registered.get("payload").get("content_hash").asString()).isEqualTo("ab12");

        JsonNode started = records.get(1);
        assertThat(started.get("event_type").asString()).isEqualTo("comparison_started");
        assertThat(started.get("comparison_id").asString()).isEqualTo("C1");
        assertThat(started.has("file_id")).isFalse();
        assertThat(started.get("payload").get("original_file_id").asString()).isEqualTo("F1");

        for (JsonNode record : records) {
            assertThat(UUID.fromString(record.get("event_id").asString())).isNotNull();
            assertThat(record.get("schema_version").asInt()).isEqualTo(1);
            assertThat(record.get("timestamp").asString()).isEqualTo("2026-12-01T10:15:30.123456Z");
            assertThat(record.get("engine_version").asString()).isEqualTo("0.1.0-test");
            assertThat(record.get("config_version").asString()).isEqualTo("cfg-0123456789abcdef");
        }
        assertThat(records.get(0).get("writer_run_id").asString())
                .isEqualTo(records.get(1).get("writer_run_id").asString());
        assertThat(records.get(0).get("seq").asLong()).isEqualTo(1);
        assertThat(records.get(1).get("seq").asLong()).isEqualTo(2);
        assertThat(records.get(0).get("event_id").asString())
                .isNotEqualTo(records.get(1).get("event_id").asString());
    }

    @Test
    void routinePayloadCarriesOnlyItsDeclaredMetadata() throws IOException {
        try (JsonlTraceWriter writer = writer(Clock.systemUTC(), 1 << 20)) {
            writer.append(TraceEventType.SECTIONS_EXTRACTED, TraceKey.comparison("C1"), new Counted(4, null));
        }

        JsonNode record = readAll().getFirst();
        Set<String> fields = new java.util.HashSet<>(record.propertyNames());
        assertThat(fields).isEqualTo(union(ENVELOPE_FIELDS, Set.of("comparison_id")));
        // Null components are omitted; nothing beyond the declared payload is added.
        assertThat(record.get("payload").propertyNames()).containsExactly("section_count");
    }

    @Test
    void rejectsPayloadBoundToTheWrongKey() {
        try (JsonlTraceWriter writer = writer(Clock.systemUTC(), 1 << 20)) {
            assertThatThrownBy(() -> writer.append(
                            TraceEventType.FILE_REGISTERED, TraceKey.comparison("C1"), new Registered("a", "b")))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> writer.append(
                            TraceEventType.COMPARISON_STARTED, TraceKey.file("F1"), new Started("a", "b")))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rotatesBySizeAndKeepsSequenceAcrossSegments() throws IOException {
        List<Path> sealed = new CopyOnWriteArrayList<>();
        try (JsonlTraceWriter writer =
                new JsonlTraceWriter(root, 600, Clock.systemUTC(), VERSIONS, sealed::add)) {
            for (int i = 0; i < 10; i++) {
                writer.append(TraceEventType.SECTIONS_EXTRACTED, TraceKey.comparison("C1"), new Counted(i, 0));
            }
        }

        List<Path> segments = sealedSegments();
        assertThat(segments).hasSizeGreaterThan(1);
        assertThat(sealed).containsExactlyElementsOf(segments);
        assertThat(openSegments()).isEmpty();
        for (Path segment : segments) {
            assertThat(Files.size(segment)).isLessThanOrEqualTo(600);
        }
        assertThat(readAll()).extracting(node -> node.get("seq").asLong())
                .containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L);
    }

    @Test
    void rotatesWhenTheUtcDateChanges() throws IOException {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-01T23:59:59Z"));
        try (JsonlTraceWriter writer = writer(clock, 1 << 20)) {
            writer.append(TraceEventType.SECTIONS_EXTRACTED, TraceKey.comparison("C1"), new Counted(1, 0));
            clock.now = Instant.parse("2026-12-02T00:00:01Z");
            writer.append(TraceEventType.SECTIONS_EXTRACTED, TraceKey.comparison("C1"), new Counted(2, 0));
        }

        assertThat(sealedSegments()).extracting(path -> path.getFileName().toString())
                .satisfiesExactly(
                        first -> assertThat(first).startsWith("events-20261201T235959Z-"),
                        second -> assertThat(second).startsWith("events-20261202T000001Z-"));
    }

    @Test
    void sealsSegmentsLeftOpenByAnEarlierRun() throws IOException {
        Path raw = Files.createDirectories(root.resolve("raw"));
        Path stale = raw.resolve("events-20261130T120000Z-old-00001.jsonl.open");
        Files.writeString(stale, "{\"event_id\":\"x\"}\n{\"event_");

        try (JsonlTraceWriter ignored = writer(Clock.systemUTC(), 1 << 20)) {
            assertThat(stale).doesNotExist();
            assertThat(raw.resolve("events-20261130T120000Z-old-00001.jsonl"))
                    .hasContent("{\"event_id\":\"x\"}\n{\"event_");
        }
    }

    @Test
    void failsOpenWhenASegmentCannotBeOpened() throws IOException {
        AtomicInteger opens = new AtomicInteger();
        SegmentSink.Factory failingOnce = path -> {
            if (opens.getAndIncrement() == 0) {
                throw new IOException("disk full");
            }
            return SegmentSink.openFile(path);
        };
        try (JsonlTraceWriter writer =
                new JsonlTraceWriter(root, 1 << 20, Clock.systemUTC(), VERSIONS, null, failingOnce)) {
            writer.append(TraceEventType.SECTIONS_EXTRACTED, TraceKey.comparison("C1"), new Counted(1, 0));
            writer.append(TraceEventType.SECTIONS_EXTRACTED, TraceKey.comparison("C1"), new Counted(2, 0));

            assertThat(writer.stats()).isEqualTo(new TraceWriterStats(1, 1, 2));
        }
        // The dropped event leaves a sequence gap rather than a reused number.
        assertThat(readAll()).extracting(node -> node.get("seq").asLong()).containsExactly(2L);
    }

    @Test
    void sealsTheSegmentAfterAPartialWriteAndContinuesInANewOne() throws IOException {
        AtomicInteger writes = new AtomicInteger();
        SegmentSink.Factory tornSecondWrite = path -> {
            SegmentSink file = SegmentSink.openFile(path);
            return new SegmentSink() {
                @Override
                public void write(ByteBuffer record) throws IOException {
                    if (writes.incrementAndGet() == 2) {
                        record.limit(record.position() + record.remaining() / 2);
                        file.write(record);
                        throw new IOException("device error");
                    }
                    file.write(record);
                }

                @Override
                public void sync() throws IOException {
                    file.sync();
                }

                @Override
                public void close() throws IOException {
                    file.close();
                }
            };
        };
        List<Path> sealed = new ArrayList<>();
        try (JsonlTraceWriter writer =
                new JsonlTraceWriter(root, 1 << 20, Clock.systemUTC(), VERSIONS, sealed::add, tornSecondWrite)) {
            for (int i = 1; i <= 3; i++) {
                writer.append(TraceEventType.SECTIONS_EXTRACTED, TraceKey.comparison("C1"), new Counted(i, 0));
            }
            assertThat(writer.stats()).isEqualTo(new TraceWriterStats(2, 1, 3));
        }

        List<Path> segments = sealedSegments();
        assertThat(segments).hasSize(2).containsExactlyElementsOf(sealed);
        List<String> first = Files.readAllLines(segments.get(0));
        assertThat(first).hasSize(2);
        assertThat(JSON.readTree(first.get(0)).get("seq").asLong()).isEqualTo(1);
        assertThat(first.get(1)).doesNotEndWith("}");
        assertThat(Files.readAllLines(segments.get(1))).singleElement()
                .satisfies(line -> assertThat(JSON.readTree(line).get("seq").asLong()).isEqualTo(3));
    }

    @Test
    void dropsEventsAfterCloseWithoutThrowing() {
        JsonlTraceWriter writer = writer(Clock.systemUTC(), 1 << 20);
        writer.close();
        writer.append(TraceEventType.SECTIONS_EXTRACTED, TraceKey.comparison("C1"), new Counted(1, 0));
        assertThat(writer.stats()).isEqualTo(new TraceWriterStats(0, 1, 1));
    }

    @Test
    void concurrentAppendsKeepFileOrderEqualToSequenceOrder() throws Exception {
        int threads = 8;
        int perThread = 250;
        try (JsonlTraceWriter writer = writer(Clock.systemUTC(), 16 * 1024)) {
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            for (int t = 0; t < threads; t++) {
                String comparisonId = "C" + t;
                pool.execute(() -> {
                    for (int i = 0; i < perThread; i++) {
                        writer.append(TraceEventType.SECTIONS_EXTRACTED, TraceKey.comparison(comparisonId),
                                new Counted(i, 0));
                    }
                });
            }
            pool.shutdown();
            assertThat(pool.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
        }

        List<Long> seqs = readAll().stream().map(node -> node.get("seq").asLong()).toList();
        assertThat(seqs).hasSize(threads * perThread).isSorted().doesNotHaveDuplicates();
        assertThat(seqs.getLast()).isEqualTo(threads * perThread);
    }

    private JsonlTraceWriter writer(Clock clock, long segmentMaxBytes) {
        return new JsonlTraceWriter(root, segmentMaxBytes, clock, VERSIONS, null);
    }

    private List<Path> sealedSegments() throws IOException {
        return listRaw(JsonlTraceWriter.SEALED_SUFFIX);
    }

    private List<Path> openSegments() throws IOException {
        return listRaw(JsonlTraceWriter.OPEN_SUFFIX);
    }

    private List<Path> listRaw(String suffix) throws IOException {
        try (Stream<Path> files = Files.list(root.resolve("raw"))) {
            return files.filter(path -> path.getFileName().toString().endsWith(suffix)).sorted().toList();
        }
    }

    private List<JsonNode> readAll() throws IOException {
        List<JsonNode> records = new ArrayList<>();
        for (Path segment : sealedSegments()) {
            for (String line : Files.readAllLines(segment, StandardCharsets.UTF_8)) {
                records.add(JSON.readTree(line));
            }
        }
        return records;
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> all = new java.util.HashSet<>(a);
        all.addAll(b);
        return all;
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
