package com.arthenica.differentic.matching;

import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.trace.TraceEventType;
import com.arthenica.differentic.trace.TraceKey;
import com.arthenica.differentic.trace.TraceRecorder;
import java.util.Objects;

/**
 * Matches the sections of two parsed documents for a comparison and records the evidence: one
 * {@code section_pair_scored} per candidate pair, then one {@code section_match_decided} per original
 * section. The inputs are the parsed documents only; the diff Ignore settings never reach matching.
 */
public class SectionMatchingService {

    private final SectionMatcher matcher;
    private final TraceRecorder trace;

    public SectionMatchingService(SectionMatcher matcher, TraceRecorder trace) {
        this.matcher = Objects.requireNonNull(matcher, "matcher");
        this.trace = Objects.requireNonNull(trace, "trace");
    }

    public SectionMatching match(String comparisonId, ParsedDocument original, ParsedDocument revised) {
        TraceKey key = TraceKey.comparison(comparisonId);
        MatchingOutcome outcome = matcher.match(original, revised);
        for (PairEvidence evidence : outcome.candidates()) {
            trace.append(TraceEventType.SECTION_PAIR_SCORED, key, SectionPairScoredPayload.from(evidence));
        }
        for (MatchDecision decision : outcome.decisions()) {
            trace.append(TraceEventType.SECTION_MATCH_DECIDED, key, SectionMatchDecidedPayload.from(decision));
        }
        return outcome.matching();
    }
}
