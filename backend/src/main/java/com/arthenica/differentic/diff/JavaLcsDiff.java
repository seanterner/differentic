package com.arthenica.differentic.diff;

import java.util.function.IntFunction;
import org.eclipse.jgit.diff.Edit;
import org.eclipse.jgit.diff.EditList;
import org.eclipse.jgit.diff.HashedSequence;
import org.eclipse.jgit.diff.HashedSequenceComparator;
import org.eclipse.jgit.diff.LowLevelDiffAlgorithm;
import org.eclipse.jgit.diff.Sequence;

/**
 * Full-table longest common subsequence diff in Java.
 *
 * <p>It runs inside JGit's {@code DiffAlgorithm.diff}, so the common prefix and suffix are trimmed
 * first and pure insertions and deletions are normalised as for Myers. For the remaining region of
 * {@code n} and {@code m} tokens the table has {@code (n + 1) × (m + 1)} cells of 4 bytes. Work and
 * memory are checked against the budget before the table is allocated. The table holds the LCS
 * length of every suffix pair, so edits are read forward. A tie removes before it inserts.
 *
 * <p>An instance holds the budget of one run. Create a new instance for each diff.
 */
final class JavaLcsDiff extends LowLevelDiffAlgorithm {

    static final long CELL_BYTES = Integer.BYTES;

    private final DiffBudget budget;
    private final IntFunction<int[]> tableAllocator;

    JavaLcsDiff(DiffBudget budget) {
        this(budget, int[]::new);
    }

    /** The allocator lets tests observe that a rejected table is never allocated. */
    JavaLcsDiff(DiffBudget budget, IntFunction<int[]> tableAllocator) {
        this.budget = budget;
        this.tableAllocator = tableAllocator;
    }

    @Override
    public <S extends Sequence> void diffNonCommon(
            EditList edits, HashedSequenceComparator<S> cmp, HashedSequence<S> a, HashedSequence<S> b, Edit region) {
        int beginA = region.getBeginA();
        int beginB = region.getBeginB();
        int n = region.getLengthA();
        int m = region.getLengthB();
        int width = m + 1;
        long cells = (long) (n + 1) * width;
        budget.plan(cells, cells * CELL_BYTES);
        if (cells > Integer.MAX_VALUE - 8) {
            // Unreachable with validated limits; guards a misconfigured budget.
            throw new BudgetExceededException(BudgetKind.MEMORY);
        }
        int[] suffix = tableAllocator.apply((int) cells);

        // suffix[i * width + j] = LCS length of a[i..n) and b[j..m); row n and column m stay 0.
        for (int i = n - 1; i >= 0; i--) {
            int row = i * width;
            int below = row + width;
            for (int j = m - 1; j >= 0; j--) {
                if (cmp.equals(a, beginA + i, b, beginB + j)) {
                    suffix[row + j] = suffix[below + j + 1] + 1;
                } else {
                    suffix[row + j] = Math.max(suffix[below + j], suffix[row + j + 1]);
                }
            }
        }

        Edit current = null;
        int i = 0;
        int j = 0;
        while (i < n || j < m) {
            if (i < n && j < m && cmp.equals(a, beginA + i, b, beginB + j)) {
                if (current != null) {
                    edits.add(current);
                    current = null;
                }
                i++;
                j++;
                continue;
            }
            if (current == null) {
                current = new Edit(beginA + i, beginB + j);
            }
            if (j == m || (i < n && suffix[(i + 1) * width + j] >= suffix[i * width + j + 1])) {
                current.extendA();
                i++;
            } else {
                current.extendB();
                j++;
            }
        }
        if (current != null) {
            edits.add(current);
        }
    }
}
