package com.arthenica.differentic.diff;

import com.arthenica.differentic.trace.TracePayload;
import java.util.List;

/** Payload of {@code word_diff_fallback}: why Histogram ran and what happened to each changed block. */
public record WordDiffFallbackPayload(
        String originalSectionId,
        String revisedSectionId,
        WordAlgorithm requestedAlgorithm,
        Reason reason,
        BudgetKind exceededBudget,
        boolean histogramRan,
        long histogramDurationMicros,
        int alignedParagraphCount,
        int changedBlockCount,
        boolean selectedAlgorithmRerun,
        int rerunBlockCount,
        int coarsenedBlockCount,
        List<Block> blocks)
        implements TracePayload {

    public enum Reason {
        MYERS_BUDGET_EXCEEDED,
        LCS_REJECTED_BEFORE_ALLOCATION
    }

    public enum Outcome {
        /** The selected algorithm diffed the block within budget. */
        DIFFED,
        /** The selected algorithm exceeded its budget; the block is whole removal and addition. */
        COARSENED,
        /** Only revised paragraphs; no rerun needed. */
        ADDED,
        /** Only original paragraphs; no rerun needed. */
        REMOVED
    }

    /** One changed block between aligned paragraphs. Usage fields are present for reruns only. */
    public record Block(
            String blockId,
            Outcome outcome,
            int originalTokenCount,
            int revisedTokenCount,
            Long workUsed,
            Long memoryPeakBytes,
            BudgetKind budgetExceeded) {}
}
