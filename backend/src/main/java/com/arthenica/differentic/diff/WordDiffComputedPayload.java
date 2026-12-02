package com.arthenica.differentic.diff;

import com.arthenica.differentic.trace.TracePayload;
import java.util.List;

/**
 * Payload of {@code word_diff_computed}: one per matched section pair. Usage fields describe the
 * section-wide attempt; the duration covers the heading, the body, and any fallback.
 */
public record WordDiffComputedPayload(
        String originalSectionId,
        String revisedSectionId,
        WordAlgorithm requestedAlgorithm,
        ActualAlgorithm actualAlgorithm,
        List<IgnoreCategory> ignore,
        int originalTokenCount,
        int revisedTokenCount,
        int originalParagraphCount,
        int revisedParagraphCount,
        long durationMicros,
        long workUsed,
        long workLimit,
        long memoryPeakBytes,
        long memoryLimitBytes,
        BudgetKind budgetExceeded,
        int editCount,
        int suppressedCount)
        implements TracePayload {

    public enum ActualAlgorithm {
        MYERS,
        LCS,
        HISTOGRAM
    }
}
