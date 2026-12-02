package com.arthenica.differentic.diff;

import com.arthenica.differentic.trace.TracePayload;
import java.util.List;

/** Payload of {@code word_diff_block_coarsened}: a block shown as whole removal and addition. */
public record WordDiffBlockCoarsenedPayload(
        String originalSectionId,
        String revisedSectionId,
        String blockId,
        BlockKind blockKind,
        List<String> originalParagraphIds,
        List<String> revisedParagraphIds,
        WordAlgorithm algorithm,
        BudgetKind exceededBudget,
        long workUsed,
        long workLimit,
        long memoryPeakBytes,
        long memoryLimitBytes,
        int originalTokenCount,
        int revisedTokenCount,
        Treatment treatment)
        implements TracePayload {

    public enum BlockKind {
        HEADING,
        PARAGRAPHS
    }

    public enum Treatment {
        WHOLE_BLOCK_REMOVED_AND_ADDED
    }
}
