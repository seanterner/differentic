package com.arthenica.differentic.matching;

import static com.arthenica.differentic.matching.MatchingDocs.doc;
import static com.arthenica.differentic.matching.MatchingDocs.sec;
import static org.assertj.core.api.Assertions.assertThat;

import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.metrics.ReviewMetrics;
import com.arthenica.differentic.trace.JsonlTraceWriter;
import com.arthenica.differentic.trace.TraceEventType;
import com.arthenica.differentic.trace.TraceKey;
import com.arthenica.differentic.trace.TracePayload;
import com.arthenica.differentic.trace.TraceRecorder;
import com.arthenica.differentic.trace.TraceVersions;
import com.github.benmanes.caffeine.cache.Ticker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** {@code section_pair_scored} and {@code section_match_decided} through the existing trace pipeline. */
class SectionMatchingTraceTest {

    record Event(TraceEventType type, TraceKey key, TracePayload payload) {}

    static final class RecordingTrace implements TraceRecorder {
        final List<Event> events = new ArrayList<>();

        @Override
        public void append(TraceEventType type, TraceKey key, TracePayload payload) {
            events.add(new Event(type, key, payload));
        }
    }

    /**
     * s1 wins a trigram tie for t2; s2 then takes its second choice t1; s3 has no eligible candidate;
     * s4 pairs empty bodies on an exact heading; s5 finds both eligible targets taken. Heading and
     * body words are distinctive so the trace can be checked for leaked text.
     */
    private static final ParsedDocument ORIGINAL = doc(
            sec("Contact", "Email the support team for help with any billing question."),
            sec("Helpdesk", "Email the support team for help with billing question quickly."),
            sec("Zanzibar", "Quixotic marmalade festival."),
            sec("Owner", ""),
            sec("Billing help", "Email the support team for help with any billing question today."));
    private static final ParsedDocument REVISED = doc(
            sec("Contact", "Email the support team for any billing question and help."),
            sec("Support", "Email the support team for help with billing question."),
            sec("Owner", ""));

    @TempDir
    Path root;

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    @AfterEach
    void closeRegistry() {
        registry.close();
    }

    @Test
    void emitsOnePairEventPerCandidateThenOneDecisionPerSource() {
        RecordingTrace trace = new RecordingTrace();
        SectionMatching matching = service(trace).match("C1", "session-a", "F1", "F2", ORIGINAL, REVISED);

        List<Event> pairs = trace.events.stream().filter(e -> e.type() == TraceEventType.SECTION_PAIR_SCORED).toList();
        List<Event> decisions = trace.events.stream().filter(e -> e.type() == TraceEventType.SECTION_MATCH_DECIDED).toList();
        assertThat(pairs).hasSize(5 * 3);
        assertThat(decisions).hasSize(5);
        assertThat(trace.events).hasSize(20);
        assertThat(trace.events.subList(0, 15)).allMatch(e -> e.type() == TraceEventType.SECTION_PAIR_SCORED);
        assertThat(trace.events).allMatch(e -> e.key().equals(TraceKey.comparison("C1")));

        assertThat(pairs).extracting(e -> {
                    SectionPairScoredPayload p = (SectionPairScoredPayload) e.payload();
                    return p.sourceSectionId() + ">" + p.targetSectionId();
                })
                .containsExactly("s1>s1", "s1>s2", "s1>s3", "s2>s1", "s2>s2", "s2>s3",
                        "s3>s1", "s3>s2", "s3>s3", "s4>s1", "s4>s2", "s4>s3", "s5>s1", "s5>s2", "s5>s3");
        assertThat(decisions).extracting(e -> ((SectionMatchDecidedPayload) e.payload()).sourceSectionId())
                .containsExactly("s1", "s2", "s3", "s4", "s5");

        assertThat(matching.pairs()).extracting(p -> p.originalSectionId() + ">" + p.revisedSectionId())
                .containsExactly("s1>s2", "s2>s1", "s4>s3");
        assertThat(matching.removedSections()).extracting(SectionMatching.Unmatched::sectionId).containsExactly("s3", "s5");
        assertThat(matching.addedSections()).isEmpty();
    }

    @Test
    void aCacheHitReplaysAllEvidenceAndRecordsNoMatchingComputeTime() {
        RecordingTrace trace = new RecordingTrace();
        SectionMatchingService service = service(trace);
        SectionMatching first = service.match("C1", "session-a", "F1", "F2", ORIGINAL, REVISED);
        SectionMatching repeated = service.match("C2", "session-a", "F1", "F2", ORIGINAL, REVISED);

        assertThat(repeated).isSameAs(first);
        List<Event> originalEvents = trace.events.subList(0, 20);
        assertThat(trace.events.subList(20, trace.events.size())).containsExactlyElementsOf(originalEvents.stream()
                .map(event -> new Event(event.type(), TraceKey.comparison("C2"), event.payload()))
                .toList());
        assertThat(registry.get("differentic.cache.requests").tags("cache", "matching", "reuse", "miss").counter().count())
                .isEqualTo(1);
        assertThat(registry.get("differentic.cache.requests").tags("cache", "matching", "reuse", "hit").counter().count())
                .isEqualTo(1);
        assertThat(registry.get("differentic.stage").tags("stage", "matching", "algorithm", "none", "outcome", "success").timer().count())
                .isEqualTo(1);
        assertThat(registry.getMeters()).allSatisfy(meter -> assertThat(meter.getId().getTags())
                .allSatisfy(tag -> assertThat(tag.getValue()).isIn("matching", "miss", "hit", "none", "success")));
    }

    @Test
    void pairEventsReportCalculatedAndSkippedComponents() throws IOException {
        List<JsonNode> records = writeAndRead();
        JsonNode tieWinner = pairRecord(records, "s1", "s2");
        JsonNode exactNoFallback = payload(tieWinner);
        assertThat(exactNoFallback.get("heading_method").asString()).isEqualTo("LEVENSHTEIN");
        assertThat(exactNoFallback.get("heading_distance").asInt()).isEqualTo(6);
        assertThat(exactNoFallback.get("token_jaccard").asDouble()).isEqualTo(0.9);
        assertThat(exactNoFallback.has("tfidf_cosine")).isFalse();
        assertThat(exactNoFallback.has("weighted_tfidf")).isFalse();
        assertThat(exactNoFallback.get("trigram_jaccard").asDouble()).isEqualTo(0.5);
        assertThat(exactNoFallback.get("eligibility").asString()).isEqualTo("BODY_FLOOR_MET");
        assertThat(exactNoFallback.has("overall_score")).isTrue();
        assertThat(skipped(exactNoFallback)).containsExactly("TFIDF_COSINE:PRIMARY_AT_OR_ABOVE_THRESHOLD");

        // Eligible but never in a tie: trigram skipped as outside the tie path.
        JsonNode outsideTie = payload(pairRecord(records, "s2", "s2"));
        assertThat(outsideTie.has("trigram_jaccard")).isFalse();
        assertThat(skipped(outsideTie)).contains("TRIGRAM_JACCARD:NOT_IN_TIE");

        // Unrelated: fallback calculated, overall and trigram skipped as ineligible.
        JsonNode unrelated = payload(pairRecord(records, "s3", "s1"));
        assertThat(unrelated.has("tfidf_cosine")).isTrue();
        assertThat(unrelated.get("body_evidence").asString()).isEqualTo("TOKEN_JACCARD");
        assertThat(unrelated.get("eligibility").asString()).isEqualTo("BELOW_BODY_FLOOR");
        assertThat(unrelated.has("overall_score")).isFalse();
        assertThat(skipped(unrelated)).containsExactly("OVERALL_SCORE:INELIGIBLE", "TRIGRAM_JACCARD:INELIGIBLE");

        // Empty bodies with an exact heading: no body components, heading-only eligibility.
        JsonNode empty = payload(pairRecord(records, "s4", "s3"));
        assertThat(empty.get("heading_method").asString()).isEqualTo("EXACT");
        assertThat(empty.has("heading_distance")).isFalse();
        assertThat(empty.has("token_jaccard")).isFalse();
        assertThat(empty.has("body_score")).isFalse();
        assertThat(empty.get("body_evidence").asString()).isEqualTo("EMPTY_BODIES");
        assertThat(empty.get("eligibility").asString()).isEqualTo("EMPTY_BODIES_EXACT_HEADING");
        assertThat(skipped(empty)).containsExactly(
                "HEADING_LEVENSHTEIN:HEADINGS_EQUAL",
                "TOKEN_JACCARD:EMPTY_BODIES",
                "TFIDF_COSINE:EMPTY_BODIES",
                "TRIGRAM_JACCARD:NOT_IN_TIE");
    }

    @Test
    void decisionEventsExplainTiesContentionAndUnmatchedSources() throws IOException {
        List<JsonNode> records = writeAndRead();

        JsonNode tie = payload(decisionRecord(records, "s1"));
        assertThat(tie.get("outcome").asString()).isEqualTo("MATCHED");
        assertThat(tie.get("target_section_id").asString()).isEqualTo("s2");
        assertThat(tie.get("tie_break").asString()).isEqualTo("TRIGRAM");
        assertThat(tie.get("rank").asInt()).isEqualTo(2);
        assertThat(tie.get("trigram_jaccard").asDouble()).isEqualTo(0.5);
        assertThat(strings(tie.get("contender_ids"))).containsExactly("s1", "s2");
        assertThat(tie.get("assignment_order").asInt()).isEqualTo(1);
        assertThat(tie.get("candidate_count").asInt()).isEqualTo(3);
        assertThat(tie.get("eligible_count").asInt()).isEqualTo(2);
        assertThat(tie.has("unmatched_reason")).isFalse();

        JsonNode secondChoice = payload(decisionRecord(records, "s2"));
        assertThat(secondChoice.get("outcome").asString()).isEqualTo("MATCHED");
        assertThat(secondChoice.get("target_section_id").asString()).isEqualTo("s1");
        assertThat(secondChoice.get("rank").asInt()).isEqualTo(2);
        assertThat(secondChoice.get("tie_break").asString()).isEqualTo("NONE");
        assertThat(strings(secondChoice.get("unavailable_target_ids"))).containsExactly("s2");
        assertThat(secondChoice.get("assignment_order").asInt()).isEqualTo(2);

        JsonNode taken = payload(decisionRecord(records, "s5"));
        assertThat(taken.get("outcome").asString()).isEqualTo("UNMATCHED");
        assertThat(taken.get("unmatched_reason").asString()).isEqualTo("ELIGIBLE_TARGETS_TAKEN");
        assertThat(taken.get("eligible_count").asInt()).isEqualTo(2);
        assertThat(strings(taken.get("unavailable_target_ids"))).containsExactly("s1", "s2");
        assertThat(taken.has("target_section_id")).isFalse();
        assertThat(taken.has("rank")).isFalse();
        assertThat(taken.has("tie_break")).isFalse();

        JsonNode none = payload(decisionRecord(records, "s3"));
        assertThat(none.get("unmatched_reason").asString()).isEqualTo("NO_ELIGIBLE_CANDIDATE");
        assertThat(none.get("eligible_count").asInt()).isZero();

        JsonNode exact = payload(decisionRecord(records, "s4"));
        assertThat(exact.get("tie_break").asString()).isEqualTo("NONE");
        assertThat(exact.has("body_score")).isFalse();
        assertThat(exact.get("heading_score").asDouble()).isEqualTo(1.0);
    }

    @Test
    void matchingEventsCarryTheEnvelopeAndNoDocumentText() throws IOException {
        Path segment = writeSegment();
        String raw = Files.readString(segment);
        for (String word : List.of("Contact", "contact", "Helpdesk", "helpdesk", "Zanzibar", "zanzibar",
                "quixotic", "marmalade", "festival", "billing", "quickly", "Owner", "owner")) {
            assertThat(raw).doesNotContain(word);
        }
        List<JsonNode> records = read(segment);
        assertThat(records).hasSize(20).allSatisfy(record -> {
            assertThat(record.get("comparison_id").asString()).isEqualTo("C7");
            assertThat(record.has("file_id")).isFalse();
            assertThat(record.get("schema_version").asInt()).isEqualTo(1);
            assertThat(record.get("config_version").asString()).isEqualTo("cfg-0123456789abcdef");
        });
        assertThat(records).extracting(r -> r.get("seq").asLong()).isSorted();
    }

    private SectionMatchingService service(TraceRecorder trace) {
        MatchingOutcomeCache cache = new MatchingOutcomeCache(Duration.ofMinutes(30), 1 << 20, Ticker.systemTicker());
        return new SectionMatchingService(new SectionMatcher(MatchingProperties.defaults()), trace, new ReviewMetrics(registry), cache, "test");
    }

    private List<JsonNode> writeAndRead() throws IOException {
        return read(writeSegment());
    }

    private Path writeSegment() throws IOException {
        TraceVersions versions = new TraceVersions("0.1.0-test", "cfg-0123456789abcdef");
        try (JsonlTraceWriter writer = new JsonlTraceWriter(root, 1 << 20, Clock.systemUTC(), versions, null)) {
            service(writer).match("C7", "session-a", "F1", "F2", ORIGINAL, REVISED);
        }
        try (Stream<Path> files = Files.list(root.resolve("raw"))) {
            return files.filter(p -> p.toString().endsWith(".jsonl")).findFirst().orElseThrow();
        }
    }

    private static List<JsonNode> read(Path segment) throws IOException {
        JsonMapper json = JsonMapper.builder().build();
        return Files.readAllLines(segment).stream().map(json::readTree).toList();
    }

    private static JsonNode pairRecord(List<JsonNode> records, String source, String target) {
        return records.stream()
                .filter(r -> r.get("event_type").asString().equals("section_pair_scored"))
                .filter(r -> payload(r).get("source_section_id").asString().equals(source)
                        && payload(r).get("target_section_id").asString().equals(target))
                .findFirst()
                .orElseThrow();
    }

    private static JsonNode decisionRecord(List<JsonNode> records, String source) {
        return records.stream()
                .filter(r -> r.get("event_type").asString().equals("section_match_decided"))
                .filter(r -> payload(r).get("source_section_id").asString().equals(source))
                .findFirst()
                .orElseThrow();
    }

    private static JsonNode payload(JsonNode record) {
        return record.get("payload");
    }

    private static List<String> skipped(JsonNode payload) {
        List<String> entries = new ArrayList<>();
        payload.get("skipped").forEach(e -> entries.add(e.get("component").asString() + ":" + e.get("reason").asString()));
        return entries;
    }

    private static List<String> strings(JsonNode array) {
        List<String> values = new ArrayList<>();
        array.forEach(v -> values.add(v.asString()));
        return values;
    }
}
