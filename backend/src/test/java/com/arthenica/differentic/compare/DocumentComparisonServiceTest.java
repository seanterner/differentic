package com.arthenica.differentic.compare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.arthenica.differentic.metrics.ReviewMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import com.arthenica.differentic.diff.ChangeType;
import com.arthenica.differentic.diff.DiffProperties;
import com.arthenica.differentic.diff.DocumentDiffService;
import com.arthenica.differentic.diff.IgnoreCategory;
import com.arthenica.differentic.diff.IgnoreSettings;
import com.arthenica.differentic.diff.UnifiedSection;
import com.arthenica.differentic.diff.WordAlgorithm;
import com.arthenica.differentic.document.DocumentFormat;
import com.arthenica.differentic.document.DocumentParagraph;
import com.arthenica.differentic.document.DocumentSection;
import com.arthenica.differentic.document.ExtractionWarning;
import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.matching.MatchingOutcomeCache;
import com.arthenica.differentic.matching.MatchingProperties;
import com.arthenica.differentic.matching.SectionMatcher;
import com.arthenica.differentic.matching.SectionMatching;
import com.arthenica.differentic.matching.SectionMatchingService;
import com.arthenica.differentic.trace.JsonlTraceWriter;
import com.arthenica.differentic.trace.TraceEventType;
import com.arthenica.differentic.trace.TraceKey;
import com.arthenica.differentic.trace.TracePayload;
import com.arthenica.differentic.trace.TraceRecorder;
import com.arthenica.differentic.trace.TraceVersions;
import com.arthenica.differentic.upload.ParsedDocumentCache;
import com.github.benmanes.caffeine.cache.Ticker;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Scoped lookup, the matching and diff pipeline, and the comparison lifecycle trace. */
class DocumentComparisonServiceTest {

    record Event(TraceEventType type, TraceKey key, TracePayload payload) {}

    static final class RecordingTrace implements TraceRecorder {
        final List<Event> events = new ArrayList<>();

        @Override
        public void append(TraceEventType type, TraceKey key, TracePayload payload) {
            events.add(new Event(type, key, payload));
        }

        List<TraceEventType> types() {
            return events.stream().map(Event::type).toList();
        }
    }

    static final class FakeTicker implements Ticker {
        final AtomicLong nanos = new AtomicLong();

        @Override
        public long read() {
            return nanos.get();
        }

        void advance(Duration duration) {
            nanos.addAndGet(duration.toNanos());
        }
    }

    private static final String SESSION = "session-a";
    private static final Duration IDLE = Duration.ofMinutes(30);

    private static final ParsedDocument ORIGINAL = new ParsedDocument(
            DocumentFormat.MARKDOWN,
            List.of(
                    section("s1", "Introduction", "Zanzibar ferries leave the pier at noon.", "Kept text stays the same."),
                    section("s2", "Obsolete appendix", "Retired paragraph about vellum archives and quills."),
                    section("s3", "Empty")),
            List.of(new ExtractionWarning(ExtractionWarning.Code.EMPTY_SECTION, "s3")));
    private static final ParsedDocument REVISED = new ParsedDocument(
            DocumentFormat.TEXT,
            List.of(
                    section("s1", "Introduction", "Zanzibar ferries leave the pier at dawn.", "Kept text stays the same."),
                    section("s2", "Glossary", "Brand new glossary of nautical knots and pulleys.")),
            List.of());

    private final FakeTicker ticker = new FakeTicker();
    private final ParsedDocumentCache cache = new ParsedDocumentCache(IDLE, 64L * 1024 * 1024, ticker);
    private final RecordingTrace trace = new RecordingTrace();
    private final AtomicInteger ids = new AtomicInteger();
    private final AtomicLong clock = new AtomicLong(1_000_000_000L);

    private DocumentComparisonService service(SectionMatchingService matching, DocumentDiffService differ) {
        return new DocumentComparisonService(
                cache, matching, differ, trace, new ReviewMetrics(new SimpleMeterRegistry()), () -> "C" + ids.incrementAndGet(), () -> clock.getAndAdd(2_500_000L));
    }

    private SectionMatchingService matching(TraceRecorder recorder) {
        return new SectionMatchingService(new SectionMatcher(MatchingProperties.defaults()), recorder,
                new ReviewMetrics(new SimpleMeterRegistry()), new MatchingOutcomeCache(IDLE, 128L << 20, ticker), "test");
    }

    private DocumentComparisonService service() {
        return service(
                matching(trace),
                new DocumentDiffService(defaultDiffProperties(), trace));
    }

    @Test
    void comparesCachedDocumentsAndRecordsTheLifecycle() {
        register("F1", SESSION, ORIGINAL);
        register("F2", SESSION, REVISED);

        ComparisonResult result = service().compare(
                SESSION, "F1", "F2", WordAlgorithm.LCS, IgnoreSettings.of(IgnoreCategory.CASE));

        assertThat(result.comparisonId()).isEqualTo("C1");
        assertThat(result.oldFileId()).isEqualTo("F1");
        assertThat(result.newFileId()).isEqualTo("F2");
        assertThat(result.diff().algorithm()).isEqualTo(WordAlgorithm.LCS);
        assertThat(result.diff().ignore()).containsExactly(IgnoreCategory.CASE);
        assertThat(result.diff().sections()).extracting(UnifiedSection::change)
                .containsExactlyInAnyOrder(ChangeType.MODIFIED, ChangeType.REMOVED, ChangeType.REMOVED, ChangeType.ADDED);

        // Every event belongs to this comparison, and the lifecycle brackets matching and word diff.
        assertThat(trace.events).allSatisfy(e -> assertThat(e.key()).isEqualTo(TraceKey.comparison("C1")));
        List<TraceEventType> types = trace.types();
        assertThat(types.get(0)).isEqualTo(TraceEventType.COMPARISON_STARTED);
        assertThat(types.get(1)).isEqualTo(TraceEventType.SECTIONS_EXTRACTED);
        assertThat(types.get(2)).isEqualTo(TraceEventType.SECTION_PAIR_SCORED);
        assertThat(types).contains(TraceEventType.SECTION_MATCH_DECIDED, TraceEventType.WORD_DIFF_COMPUTED);
        assertThat(types.getLast()).isEqualTo(TraceEventType.COMPARISON_COMPLETED);
        assertThat(types).doesNotContain(TraceEventType.COMPARISON_FAILED, TraceEventType.FILE_REGISTERED);
        assertThat(types.lastIndexOf(TraceEventType.SECTION_MATCH_DECIDED))
                .isLessThan(types.indexOf(TraceEventType.WORD_DIFF_COMPUTED));

        assertThat(trace.events.get(0).payload())
                .isEqualTo(new ComparisonStartedPayload("F1", "F2", WordAlgorithm.LCS, List.of(IgnoreCategory.CASE)));
        assertThat(trace.events.get(1).payload()).isEqualTo(new SectionsExtractedPayload(
                3, 2, 3, 3,
                List.of(new SectionsExtractedPayload.Warning(ExtractionWarning.Code.EMPTY_SECTION, "s3")),
                List.of(),
                1));
        ComparisonCompletedPayload completed = (ComparisonCompletedPayload) trace.events.getLast().payload();
        // The fake clock advances 2.5ms per read: start, then completion.
        assertThat(completed).isEqualTo(new ComparisonCompletedPayload("COMPLETED", 2_500, 4, 0, 1, 1, 2, 0));
    }

    @Test
    void twoComparisonsReuseOneRegistrationUnderTheirOwnIds() {
        register("F1", SESSION, ORIGINAL);
        register("F2", SESSION, REVISED);
        register("F3", SESSION, REVISED);
        DocumentComparisonService service = service();

        ComparisonResult first = service.compare(SESSION, "F1", "F2", WordAlgorithm.MYERS, IgnoreSettings.NONE);
        ComparisonResult second = service.compare(SESSION, "F1", "F3", WordAlgorithm.MYERS, IgnoreSettings.NONE);

        assertThat(first.comparisonId()).isNotEqualTo(second.comparisonId());
        List<Event> started = trace.events.stream()
                .filter(e -> e.type() == TraceEventType.COMPARISON_STARTED)
                .toList();
        assertThat(started).extracting(Event::key)
                .containsExactly(TraceKey.comparison(first.comparisonId()), TraceKey.comparison(second.comparisonId()));
        assertThat(started).extracting(e -> ((ComparisonStartedPayload) e.payload()).originalFileId())
                .containsExactly("F1", "F1");
        assertThat(started).extracting(e -> ((ComparisonStartedPayload) e.payload()).revisedFileId())
                .containsExactly("F2", "F3");
        // The comparison service never registers files; the upload did that once.
        assertThat(trace.types()).doesNotContain(TraceEventType.FILE_REGISTERED);
    }

    @Test
    void anExpiredOriginalIsReportedAloneAndStartsNoComparison() {
        register("F1", SESSION, ORIGINAL);
        register("F2", SESSION, REVISED);
        ticker.advance(Duration.ofMinutes(20));
        assertThat(cache.find(SESSION, "F2")).isPresent(); // the owner's use refreshes the revised entry
        ticker.advance(Duration.ofMinutes(10)); // the original reaches its 30-minute boundary

        assertThatThrownBy(() -> service().compare(SESSION, "F1", "F2", WordAlgorithm.MYERS, IgnoreSettings.NONE))
                .isInstanceOfSatisfying(InputsUnavailableException.class,
                        e -> assertThat(e.unavailable()).containsExactly(ComparisonInput.ORIGINAL));
        assertThat(trace.events).isEmpty();
        assertThat(ids).hasValue(0);
        // The retained revised ID keeps working with a replacement original.
        register("F1b", SESSION, ORIGINAL);
        assertThat(service().compare(SESSION, "F1b", "F2", WordAlgorithm.MYERS, IgnoreSettings.NONE).comparisonId())
                .isEqualTo("C1");
    }

    @Test
    void anExpiredRevisedIsReportedAlone() {
        register("F2", SESSION, REVISED);
        ticker.advance(Duration.ofMinutes(10));
        register("F1", SESSION, ORIGINAL);
        ticker.advance(Duration.ofMinutes(20));

        assertThatThrownBy(() -> service().compare(SESSION, "F1", "F2", WordAlgorithm.MYERS, IgnoreSettings.NONE))
                .isInstanceOfSatisfying(InputsUnavailableException.class,
                        e -> assertThat(e.unavailable()).containsExactly(ComparisonInput.REVISED));
    }

    @Test
    void bothExpiredInputsAreReportedInRequestOrder() {
        register("F1", SESSION, ORIGINAL);
        register("F2", SESSION, REVISED);
        ticker.advance(IDLE);

        assertThatThrownBy(() -> service().compare(SESSION, "F1", "F2", WordAlgorithm.MYERS, IgnoreSettings.NONE))
                .isInstanceOfSatisfying(InputsUnavailableException.class, e -> assertThat(e.unavailable())
                        .containsExactly(ComparisonInput.ORIGINAL, ComparisonInput.REVISED));
        assertThat(trace.events).isEmpty();
    }

    @Test
    void anotherSessionsFilesAreUnavailableLikeUnknownIds() {
        register("F1", "session-b", ORIGINAL);
        register("F2", "session-b", REVISED);

        assertThatThrownBy(() -> service().compare(SESSION, "F1", "F2", WordAlgorithm.MYERS, IgnoreSettings.NONE))
                .isInstanceOfSatisfying(InputsUnavailableException.class, e -> assertThat(e.unavailable())
                        .containsExactly(ComparisonInput.ORIGINAL, ComparisonInput.REVISED));
        assertThatThrownBy(() -> service().compare(SESSION, "nope", "F2", WordAlgorithm.MYERS, IgnoreSettings.NONE))
                .isInstanceOfSatisfying(InputsUnavailableException.class, e -> assertThat(e.unavailable())
                        .containsExactly(ComparisonInput.ORIGINAL, ComparisonInput.REVISED));
        assertThat(trace.events).isEmpty();

        // The foreign lookups did not refresh session B's entries.
        ticker.advance(IDLE);
        assertThat(cache.find("session-b", "F1")).isEmpty();
    }

    @Test
    void aRequestWithoutASessionHasNoAvailableInputs() {
        register("F1", SESSION, ORIGINAL);

        assertThatThrownBy(() -> service().compare(null, "F1", "F1", WordAlgorithm.MYERS, IgnoreSettings.NONE))
                .isInstanceOfSatisfying(InputsUnavailableException.class, e -> assertThat(e.unavailable())
                        .containsExactly(ComparisonInput.ORIGINAL, ComparisonInput.REVISED));
    }

    @Test
    void theSameFileMayBeComparedWithItself() {
        register("F1", SESSION, ORIGINAL);

        ComparisonResult result = service().compare(SESSION, "F1", "F1", WordAlgorithm.MYERS, IgnoreSettings.NONE);

        assertThat(result.diff().sections()).extracting(UnifiedSection::change).containsOnly(ChangeType.UNCHANGED);
    }

    @Test
    void aMatchingFailureRecordsAFailedComparisonWithWarningsAndDuration() {
        register("F1", SESSION, ORIGINAL);
        register("F2", SESSION, REVISED);
        SectionMatchingService matching = mock(SectionMatchingService.class);
        when(matching.match(any(), any(), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("Zanzibar ferries leave the pier at noon."));

        assertThatThrownBy(() -> service(matching, mock(DocumentDiffService.class))
                        .compare(SESSION, "F1", "F2", WordAlgorithm.MYERS, IgnoreSettings.NONE))
                .isInstanceOfSatisfying(ComparisonFailedException.class, e -> {
                    assertThat(e.comparisonId()).isEqualTo("C1");
                    assertThat(e.stage()).isEqualTo(ComparisonStage.MATCHING);
                    assertThat(e.getCause()).isInstanceOf(IllegalStateException.class);
                });

        assertThat(trace.types()).containsExactly(
                TraceEventType.COMPARISON_STARTED, TraceEventType.SECTIONS_EXTRACTED, TraceEventType.COMPARISON_FAILED);
        assertThat(trace.events).allSatisfy(e -> assertThat(e.key()).isEqualTo(TraceKey.comparison("C1")));
        assertThat(((SectionsExtractedPayload) trace.events.get(1).payload()).warningCount()).isEqualTo(1);
        assertThat(trace.events.get(2).payload()).isEqualTo(new ComparisonFailedPayload(
                "FAILED", 2_500, ComparisonStage.MATCHING, "COMPARISON_FAILED", "IllegalStateException"));
    }

    @Test
    void aDiffFailureNamesTheDiffStage() {
        register("F1", SESSION, ORIGINAL);
        register("F2", SESSION, REVISED);
        SectionMatchingService matching = mock(SectionMatchingService.class);
        when(matching.match(any(), any(), any(), any(), any(), any())).thenReturn(new SectionMatching(List.of(), List.of(), List.of()));
        DocumentDiffService differ = mock(DocumentDiffService.class);
        when(differ.diff(any(), any(), any(), any(), any(), any())).thenThrow(new IndexOutOfBoundsException());

        assertThatThrownBy(() -> service(matching, differ)
                        .compare(SESSION, "F1", "F2", WordAlgorithm.MYERS, IgnoreSettings.NONE))
                .isInstanceOfSatisfying(ComparisonFailedException.class,
                        e -> assertThat(e.stage()).isEqualTo(ComparisonStage.DIFF));
        ComparisonFailedPayload failed = (ComparisonFailedPayload) trace.events.getLast().payload();
        assertThat(failed.stage()).isEqualTo(ComparisonStage.DIFF);
        assertThat(failed.errorType()).isEqualTo("IndexOutOfBoundsException");
    }

    /** The lifecycle payloads serialize as snake_case metadata through the real writer, with no document text. */
    @Test
    void lifecycleRecordsAreMetadataOnly(@TempDir Path root) throws Exception {
        register("F1", SESSION, ORIGINAL);
        register("F2", SESSION, REVISED);
        TraceVersions versions = new TraceVersions("test", "cfg-0000000000000000");
        List<String> lines;
        try (JsonlTraceWriter writer = new JsonlTraceWriter(root, 1 << 20, Clock.systemUTC(), versions, null)) {
            new DocumentComparisonService(
                            cache,
                            matching(writer),
                            new DocumentDiffService(defaultDiffProperties(), writer),
                            writer,
                            new ReviewMetrics(new SimpleMeterRegistry()),
                            () -> "C9",
                            System::nanoTime)
                    .compare(SESSION, "F1", "F2", WordAlgorithm.MYERS, IgnoreSettings.NONE);
        }
        try (Stream<Path> files = Files.list(root.resolve("raw"))) {
            lines = new ArrayList<>();
            for (Path file : files.toList()) {
                lines.addAll(Files.readAllLines(file, StandardCharsets.UTF_8));
            }
        }
        JsonMapper json = JsonMapper.builder().build();
        List<JsonNode> records = lines.stream().map(json::readTree).toList();
        assertThat(records).allSatisfy(r -> {
            assertThat(r.get("comparison_id").asString()).isEqualTo("C9");
            assertThat(r.has("file_id")).isFalse();
        });
        JsonNode started = records.getFirst();
        assertThat(started.get("event_type").asString()).isEqualTo("comparison_started");
        assertThat(started.get("payload").get("original_file_id").asString()).isEqualTo("F1");
        assertThat(started.get("payload").get("revised_file_id").asString()).isEqualTo("F2");
        assertThat(started.get("payload").get("algorithm").asString()).isEqualTo("MYERS");
        JsonNode extracted = records.get(1).get("payload");
        assertThat(extracted.get("original_warnings").get(0).get("code").asString()).isEqualTo("EMPTY_SECTION");
        assertThat(extracted.get("original_warnings").get(0).get("section_id").asString()).isEqualTo("s3");
        JsonNode completed = records.getLast();
        assertThat(completed.get("event_type").asString()).isEqualTo("comparison_completed");
        assertThat(completed.get("payload").get("status").asString()).isEqualTo("COMPLETED");
        assertThat(completed.get("payload").get("duration_micros").asLong()).isNotNegative();
        assertThat(String.join("\n", lines)).doesNotContain("Zanzibar", "glossary", "Introduction");
    }

    private void register(String fileId, String session, ParsedDocument document) {
        cache.put(new ParsedDocumentCache.Entry(fileId, session, fileId + ".md", "hash-" + fileId, document));
    }

    private static DocumentSection section(String id, String heading, String... paragraphs) {
        List<DocumentParagraph> parsed = new ArrayList<>();
        for (int i = 0; i < paragraphs.length; i++) {
            parsed.add(new DocumentParagraph(id + ".p" + (i + 1), paragraphs[i]));
        }
        return new DocumentSection(id, 2, heading, "## " + heading, parsed);
    }

    private static DiffProperties defaultDiffProperties() {
        return new DiffProperties(
                new DiffProperties.Myers(20_000_000, org.springframework.util.unit.DataSize.ofMegabytes(1)),
                new DiffProperties.Lcs(16_000_000, org.springframework.util.unit.DataSize.ofMegabytes(64)),
                new DiffProperties.Histogram(64));
    }
}
