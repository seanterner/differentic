package com.arthenica.differentic.compare;

import com.arthenica.differentic.diff.DocumentDiffService;
import com.arthenica.differentic.diff.IgnoreSettings;
import com.arthenica.differentic.diff.UnifiedDiff;
import com.arthenica.differentic.diff.WordAlgorithm;
import com.arthenica.differentic.document.ParsedDocument;
import com.arthenica.differentic.matching.SectionMatching;
import com.arthenica.differentic.matching.SectionMatchingService;
import com.arthenica.differentic.metrics.ReviewMetrics;
import com.arthenica.differentic.trace.TraceEventType;
import com.arthenica.differentic.trace.TraceKey;
import com.arthenica.differentic.trace.TraceRecorder;
import com.arthenica.differentic.upload.FileIdGenerator;
import com.arthenica.differentic.upload.ParsedDocumentCache;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Compares two cached uploads of one browser session: scoped cache lookup, extraction, section
 * matching, and word diff. Availability is checked before a comparison ID is issued, so a request
 * with an unavailable input writes no trace. A started comparison writes {@code comparison_started},
 * {@code sections_extracted}, the matching and word diff events, and then exactly one of
 * {@code comparison_completed} or {@code comparison_failed}.
 */
@Service
public class DocumentComparisonService {

    private final ParsedDocumentCache cache;
    private final SectionMatchingService matching;
    private final DocumentDiffService differ;
    private final TraceRecorder trace;
    private final ReviewMetrics metrics;
    private final Supplier<String> comparisonIds;
    private final LongSupplier nanoTime;

    @Autowired
    public DocumentComparisonService(
            ParsedDocumentCache cache, SectionMatchingService matching, DocumentDiffService differ,
            TraceRecorder trace, ReviewMetrics metrics) {
        this(cache, matching, differ, trace, metrics, new FileIdGenerator()::next, System::nanoTime);
    }

    DocumentComparisonService(
            ParsedDocumentCache cache,
            SectionMatchingService matching,
            DocumentDiffService differ,
            TraceRecorder trace,
            ReviewMetrics metrics,
            Supplier<String> comparisonIds,
            LongSupplier nanoTime) {
        this.cache = Objects.requireNonNull(cache, "cache");
        this.matching = Objects.requireNonNull(matching, "matching");
        this.differ = Objects.requireNonNull(differ, "differ");
        this.metrics = metrics;
        this.trace = Objects.requireNonNull(trace, "trace");
        this.comparisonIds = Objects.requireNonNull(comparisonIds, "comparisonIds");
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
    }

    /**
     * @param sessionId the requesting browser session, or {@code null} when the request has none
     * @throws InputsUnavailableException when either input is unavailable to {@code sessionId}
     * @throws ComparisonFailedException when a started comparison fails
     */
    public ComparisonResult compare(
            String sessionId, String oldFileId, String newFileId, WordAlgorithm algorithm, IgnoreSettings ignore) {
        return compare(resolve(sessionId, oldFileId, newFileId), algorithm, ignore);
    }

    public ResolvedInputs resolve(String sessionId, String oldFileId, String newFileId) {
        Objects.requireNonNull(oldFileId, "oldFileId");
        Objects.requireNonNull(newFileId, "newFileId");

        // Both lookups run so an available input's idle timer is refreshed even if the other failed.
        Optional<ParsedDocumentCache.Entry> original = cache.find(sessionId, oldFileId);
        Optional<ParsedDocumentCache.Entry> revised = cache.find(sessionId, newFileId);
        List<ComparisonInput> unavailable = new ArrayList<>(2);
        if (original.isEmpty()) {
            unavailable.add(ComparisonInput.ORIGINAL);
        }
        if (revised.isEmpty()) {
            unavailable.add(ComparisonInput.REVISED);
        }
        if (!unavailable.isEmpty()) {
            throw new InputsUnavailableException(unavailable);
        }

        return new ResolvedInputs(sessionId, original.orElseThrow(), revised.orElseThrow());
    }

    public record ResolvedInputs(String sessionId, ParsedDocumentCache.Entry original, ParsedDocumentCache.Entry revised) {}

    public ComparisonResult compare(ResolvedInputs inputs, WordAlgorithm algorithm, IgnoreSettings ignore) {
        Objects.requireNonNull(algorithm, "algorithm");
        Objects.requireNonNull(ignore, "ignore");
        String oldFileId = inputs.original().fileId();
        String newFileId = inputs.revised().fileId();
        String comparisonId = comparisonIds.get();
        TraceKey key = TraceKey.comparison(comparisonId);
        long start = nanoTime.getAsLong();
        trace.append(
                TraceEventType.COMPARISON_STARTED,
                key,
                new ComparisonStartedPayload(oldFileId, newFileId, algorithm, ignore.ordered()));

        ComparisonStage stage = ComparisonStage.EXTRACTION;
        try {
            ParsedDocument a = inputs.original().document();
            ParsedDocument b = inputs.revised().document();
            trace.append(TraceEventType.SECTIONS_EXTRACTED, key, SectionsExtractedPayload.of(a, b));

            stage = ComparisonStage.MATCHING;
            SectionMatching pairing = matching.match(comparisonId, inputs.sessionId(), oldFileId, newFileId, a, b);

            stage = ComparisonStage.DIFF;
            UnifiedDiff diff = metrics.time(ReviewMetrics.Stage.diff, algorithm,
                    () -> differ.diff(comparisonId, a, b, pairing, algorithm, ignore));

            trace.append(
                    TraceEventType.COMPARISON_COMPLETED, key, ComparisonCompletedPayload.of(elapsedMicros(start), diff));
            return new ComparisonResult(comparisonId, oldFileId, newFileId, diff);
        } catch (RuntimeException e) {
            trace.append(
                    TraceEventType.COMPARISON_FAILED, key, ComparisonFailedPayload.of(elapsedMicros(start), stage, e));
            throw new ComparisonFailedException(comparisonId, stage, e);
        }
    }

    private long elapsedMicros(long start) {
        return Math.max(0, (nanoTime.getAsLong() - start) / 1_000);
    }
}
