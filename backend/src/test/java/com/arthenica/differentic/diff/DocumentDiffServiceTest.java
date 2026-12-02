package com.arthenica.differentic.diff;

import static com.arthenica.differentic.diff.DiffFixtures.document;
import static com.arthenica.differentic.diff.DiffFixtures.properties;
import static com.arthenica.differentic.diff.DiffFixtures.render;
import static com.arthenica.differentic.diff.DiffFixtures.section;
import static org.assertj.core.api.Assertions.assertThat;

import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.matching.MatchingProperties;
import com.arthenica.differentic.matching.SectionMatcher;
import com.arthenica.differentic.matching.SectionMatching;
import com.arthenica.differentic.trace.JsonlTraceWriter;
import com.arthenica.differentic.trace.TraceEventType;
import com.arthenica.differentic.trace.TraceKey;
import com.arthenica.differentic.trace.TracePayload;
import com.arthenica.differentic.trace.TraceRecorder;
import com.arthenica.differentic.trace.TraceVersions;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The unified result across sections and the word diff trace through the real JSONL writer. */
class DocumentDiffServiceTest {

    record Event(TraceEventType type, TraceKey key, TracePayload payload) {}

    static final class RecordingTrace implements TraceRecorder {
        final List<Event> events = new ArrayList<>();

        @Override
        public void append(TraceEventType type, TraceKey key, TracePayload payload) {
            events.add(new Event(type, key, payload));
        }
    }

    private static final String LONG = "Quokka marmalade lanterns drift over the harbour every evening in spring.";
    private static final String LONG_EDITED = "Quokka marmalade lanterns float over the harbour each evening in spring.";

    private static final ParsedDocument ORIGINAL = document(
            section("s1", "Introduction", "Zanzibar ferries leave the pier at noon.", "Kept text stays the same."),
            section("s2", "Obsolete appendix", "Retired paragraph about vellum archives and quills."),
            section("s3", "Harbour", "Unchanged harbour opening sentence here.", "Middle harbour paragraph unchanged.",
                    "Another unchanged harbour paragraph.", LONG));
    private static final ParsedDocument REVISED = document(
            section("s1", "Introduction", "Zanzibar ferries leave the pier at dawn.", "Kept text stays the same."),
            section("s2", "Harbour", "Unchanged harbour opening sentence here.", "Middle harbour paragraph unchanged.",
                    "Another unchanged harbour paragraph.", LONG_EDITED),
            section("s3", "Glossary", "Brand new glossary of nautical knots and pulleys."));

    @TempDir
    Path root;

    private static SectionMatching match() {
        return new SectionMatcher(MatchingProperties.defaults()).match(ORIGINAL, REVISED).matching();
    }

    @Test
    void unifiedResultContainsUnchangedTextWordEditsAndWholeSections() {
        RecordingTrace trace = new RecordingTrace();
        UnifiedDiff diff = new DocumentDiffService(DiffProperties.defaults(), trace)
                .diff("C1", ORIGINAL, REVISED, match(), WordAlgorithm.MYERS, IgnoreSettings.NONE);

        assertThat(diff.algorithm()).isEqualTo(WordAlgorithm.MYERS);
        assertThat(diff.sections()).extracting(UnifiedSection::id).containsExactly("u1", "u2", "u3", "u4");
        assertThat(diff.sections()).extracting(UnifiedSection::change).containsExactly(
                ChangeType.MODIFIED, ChangeType.REMOVED, ChangeType.MODIFIED, ChangeType.ADDED);

        UnifiedSection intro = diff.sections().getFirst();
        assertThat(render(intro.blocks())).isEqualTo("Zanzibar ferries leave the pier at [-noon-]{+dawn+}. ¶ Kept text stays the same.");
        assertThat(intro.blocks()).extracting(UnifiedBlock::id).containsExactly("u1.b1", "u1.b2");
        assertThat(intro.heading().id()).isEqualTo("u1.h");

        UnifiedSection removed = diff.sections().get(1);
        assertThat(removed.originalSectionId()).isEqualTo("s2");
        assertThat(removed.revisedSectionId()).isNull();
        assertThat(removed.diffMode()).isEqualTo(UnifiedSection.DiffMode.WHOLE_SECTION);
        assertThat(removed.heading().change()).isEqualTo(ChangeType.REMOVED);
        assertThat(render(removed.blocks())).isEqualTo("[-Retired paragraph about vellum archives and quills.-]");

        UnifiedSection added = diff.sections().get(3);
        assertThat(added.revisedSectionId()).isEqualTo("s3");
        assertThat(added.blocks()).extracting(UnifiedBlock::change).containsOnly(ChangeType.ADDED);

        // One word_diff_computed per matched pair, in unified order; whole sections write none.
        assertThat(trace.events).extracting(Event::type)
                .containsExactly(TraceEventType.WORD_DIFF_COMPUTED, TraceEventType.WORD_DIFF_COMPUTED);
        assertThat(trace.events).allMatch(e -> e.key().equals(TraceKey.comparison("C1")));
        assertThat(trace.events).extracting(e -> ((WordDiffComputedPayload) e.payload()).originalSectionId())
                .containsExactly("s1", "s3");
    }

    @Test
    void ignoreSettingsAreReportedAndDoNotChangePairing() {
        RecordingTrace trace = new RecordingTrace();
        UnifiedDiff diff = new DocumentDiffService(DiffProperties.defaults(), trace)
                .diff("C2", ORIGINAL, REVISED, match(), WordAlgorithm.LCS, IgnoreSettings.of(IgnoreCategory.PUNCTUATION, IgnoreCategory.CASE));
        assertThat(diff.ignore()).containsExactly(IgnoreCategory.CASE, IgnoreCategory.PUNCTUATION);
        WordDiffComputedPayload first = (WordDiffComputedPayload) trace.events.getFirst().payload();
        assertThat(first.requestedAlgorithm()).isEqualTo(WordAlgorithm.LCS);
        assertThat(first.actualAlgorithm()).isEqualTo(WordDiffComputedPayload.ActualAlgorithm.LCS);
        assertThat(first.ignore()).containsExactly(IgnoreCategory.CASE, IgnoreCategory.PUNCTUATION);
        assertThat(diff.sections()).extracting(UnifiedSection::originalSectionId).containsExactly("s1", "s2", "s3", null);
    }

    @Test
    void fallbackRerunAndCoarseningAreLinkedInTheJsonlTrace() throws IOException {
        // Section-wide Myers fails; Histogram aligns the unchanged paragraphs; the intro edit is a
        // one-token block that reruns within budget, and the long harbour paragraph is coarsened.
        DiffProperties limits = properties(12, 1 << 20, 1 << 20, 1 << 30);
        Path segment;
        TraceVersions versions = new TraceVersions("0.1.0-test", "cfg-0123456789abcdef");
        try (JsonlTraceWriter writer = new JsonlTraceWriter(root, 1 << 20, Clock.systemUTC(), versions, null)) {
            new DocumentDiffService(limits, writer).diff("C3", ORIGINAL, REVISED, match(), WordAlgorithm.MYERS, IgnoreSettings.NONE);
        }
        try (Stream<Path> files = Files.list(root.resolve("raw"))) {
            segment = files.filter(p -> p.toString().endsWith(".jsonl")).findFirst().orElseThrow();
        }
        String raw = Files.readString(segment);
        for (String word : List.of("Zanzibar", "noon", "dawn", "Quokka", "marmalade", "harbour", "Harbour",
                "vellum", "glossary", "Introduction", "Kept")) {
            assertThat(raw).doesNotContain(word);
        }
        JsonMapper json = JsonMapper.builder().build();
        List<JsonNode> records = Files.readAllLines(segment).stream().map(json::readTree).toList();
        assertThat(records).extracting(r -> r.get("event_type").asString()).containsExactly(
                "word_diff_computed", "word_diff_computed", "word_diff_fallback", "word_diff_block_coarsened");
        assertThat(records).allSatisfy(r -> assertThat(r.get("comparison_id").asString()).isEqualTo("C3"));

        JsonNode harbour = records.get(1).get("payload");
        assertThat(harbour.get("original_section_id").asString()).isEqualTo("s3");
        assertThat(harbour.get("revised_section_id").asString()).isEqualTo("s2");
        assertThat(harbour.get("requested_algorithm").asString()).isEqualTo("MYERS");
        assertThat(harbour.get("actual_algorithm").asString()).isEqualTo("HISTOGRAM");
        assertThat(harbour.get("budget_exceeded").asString()).isEqualTo("WORK");
        assertThat(harbour.get("work_limit").asLong()).isEqualTo(12);
        assertThat(harbour.has("duration_micros")).isTrue();
        assertThat(harbour.get("original_token_count").asInt()).isPositive();

        JsonNode fallback = records.get(2).get("payload");
        assertThat(fallback.get("reason").asString()).isEqualTo("MYERS_BUDGET_EXCEEDED");
        assertThat(fallback.get("histogram_ran").asBoolean()).isTrue();
        assertThat(fallback.get("selected_algorithm_rerun").asBoolean()).isTrue();
        assertThat(fallback.get("aligned_paragraph_count").asInt()).isEqualTo(3);
        JsonNode block = fallback.get("blocks").get(0);
        assertThat(block.get("block_id").asString()).isEqualTo("c1");
        assertThat(block.get("outcome").asString()).isEqualTo("COARSENED");
        assertThat(block.get("budget_exceeded").asString()).isEqualTo("WORK");

        JsonNode coarsened = records.get(3).get("payload");
        assertThat(coarsened.get("block_id").asString()).isEqualTo("c1");
        assertThat(coarsened.get("original_paragraph_ids").get(0).asString()).isEqualTo("s3.p4");
        assertThat(coarsened.get("revised_paragraph_ids").get(0).asString()).isEqualTo("s2.p4");
        assertThat(coarsened.get("exceeded_budget").asString()).isEqualTo("WORK");
        assertThat(coarsened.get("treatment").asString()).isEqualTo("WHOLE_BLOCK_REMOVED_AND_ADDED");

        // The intro section stayed within the same budget and was diffed section-wide.
        assertThat(records.get(0).get("payload").get("actual_algorithm").asString()).isEqualTo("MYERS");
        assertThat(records.get(0).get("payload").has("budget_exceeded")).isFalse();
    }
}
