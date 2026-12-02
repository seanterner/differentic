package com.arthenica.differentic.matching;

import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.metrics.ReviewMetrics;
import com.arthenica.differentic.trace.TraceEventType;
import com.arthenica.differentic.trace.TraceKey;
import com.arthenica.differentic.trace.TraceRecorder;
import java.util.Objects;

/**
 * Matches the sections of two parsed documents for a comparison and records the evidence: one
 * {@code section_pair_scored} per candidate pair, then one {@code section_match_decided} per original
 * section. A retained outcome reuses scoring and assignment and emits evidence under the current
 * comparison ID. Callers resolve both uploads for the session before invoking this service.
 */
public class SectionMatchingService {

    private final SectionMatcher matcher;
    private final TraceRecorder trace;
    private final ReviewMetrics metrics;
    private final MatchingOutcomeCache cache;
    private final String engineVersion;

    public SectionMatchingService(
            SectionMatcher matcher, TraceRecorder trace, ReviewMetrics metrics, MatchingOutcomeCache cache,
            String engineVersion) {
        this.matcher = Objects.requireNonNull(matcher, "matcher");
        this.trace = Objects.requireNonNull(trace, "trace");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
        this.cache = Objects.requireNonNull(cache, "cache");
        this.engineVersion = Objects.requireNonNull(engineVersion, "engineVersion");
    }

    public SectionMatching match(
            String comparisonId, String sessionId, String oldFileId, String newFileId,
            ParsedDocument original, ParsedDocument revised) {
        TraceKey key = TraceKey.comparison(comparisonId);
        MatchingOutcomeCache.Key cacheKey =
                new MatchingOutcomeCache.Key(sessionId, oldFileId, newFileId, engineVersion, matcher.properties());
        MatchingOutcome outcome = cache.getIfPresent(cacheKey);
        if (outcome == null) {
            metrics.reuse(ReviewMetrics.Cache.matching, ReviewMetrics.Reuse.miss);
            outcome = metrics.time(ReviewMetrics.Stage.matching, null, () -> matcher.match(original, revised));
            cache.put(cacheKey, outcome);
        } else {
            metrics.reuse(ReviewMetrics.Cache.matching, ReviewMetrics.Reuse.hit);
        }
        for (PairEvidence evidence : outcome.candidates()) {
            trace.append(TraceEventType.SECTION_PAIR_SCORED, key, SectionPairScoredPayload.from(evidence));
        }
        for (MatchDecision decision : outcome.decisions()) {
            trace.append(TraceEventType.SECTION_MATCH_DECIDED, key, SectionMatchDecidedPayload.from(decision));
        }
        return outcome.matching();
    }
}
