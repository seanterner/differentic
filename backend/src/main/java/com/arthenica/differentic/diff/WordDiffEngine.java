package com.arthenica.differentic.diff;

import java.util.function.IntFunction;
import org.eclipse.jgit.diff.DiffAlgorithm;
import org.eclipse.jgit.diff.EditList;
import org.eclipse.jgit.diff.HistogramDiff;

/** Runs the selected word algorithm under its budget, and Histogram paragraph alignment. */
final class WordDiffEngine {

    /** A completed run has edits; an aborted run has the exceeded budget. Both report usage. */
    record Outcome(EditList edits, BudgetKind exceeded, BudgetUsage usage) {

        boolean completed() {
            return exceeded == null;
        }
    }

    private final DiffProperties properties;
    private final IntFunction<int[]> lcsTableAllocator;

    WordDiffEngine(DiffProperties properties) {
        this(properties, int[]::new);
    }

    WordDiffEngine(DiffProperties properties, IntFunction<int[]> lcsTableAllocator) {
        this.properties = properties;
        this.lcsTableAllocator = lcsTableAllocator;
    }

    Outcome run(WordAlgorithm algorithm, KeySequence original, KeySequence revised) {
        DiffBudget budget;
        DiffAlgorithm diff;
        if (algorithm == WordAlgorithm.MYERS) {
            budget = new DiffBudget(properties.myers().maxWork(), properties.myers().maxMemory().toBytes());
            diff = new BudgetedMyersDiff(budget);
        } else {
            budget = new DiffBudget(properties.lcs().maxCells(), properties.lcs().maxMemory().toBytes());
            diff = new JavaLcsDiff(budget, lcsTableAllocator);
        }
        try {
            EditList edits = diff.diff(KeySequence.COMPARATOR, original, revised);
            return new Outcome(edits, null, budget.usage());
        } catch (BudgetExceededException e) {
            return new Outcome(null, e.kind(), budget.usage());
        }
    }

    /** Aligns paragraph keys; an unalignable region is returned as one replacement. */
    EditList alignParagraphs(KeySequence original, KeySequence revised) {
        HistogramDiff histogram = new HistogramDiff();
        histogram.setFallbackAlgorithm(null);
        histogram.setMaxChainLength(properties.histogram().maxChainLength());
        return histogram.diff(KeySequence.COMPARATOR, original, revised);
    }

    BudgetUsage limits(WordAlgorithm algorithm) {
        return algorithm == WordAlgorithm.MYERS
                ? new BudgetUsage(0, properties.myers().maxWork(), 0, properties.myers().maxMemory().toBytes())
                : new BudgetUsage(0, properties.lcs().maxCells(), 0, properties.lcs().maxMemory().toBytes());
    }
}
