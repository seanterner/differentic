package com.arthenica.differentic.diff;

import static com.arthenica.differentic.diff.Sequences.apply;
import static com.arthenica.differentic.diff.Sequences.chars;
import static com.arthenica.differentic.diff.Sequences.keys;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Random;
import org.eclipse.jgit.diff.Edit;
import org.eclipse.jgit.diff.EditList;
import org.eclipse.jgit.diff.MyersDiff;
import org.junit.jupiter.api.Test;

class BudgetedMyersDiffTest {

    private static final long UNLIMITED = Long.MAX_VALUE;

    private static EditList myers(DiffBudget budget, KeySequence a, KeySequence b) {
        return new BudgetedMyersDiff(budget).diff(KeySequence.COMPARATOR, a, b);
    }

    @Test
    void producesTheSameEditsAsStockJGitMyers() {
        Random random = new Random(11);
        for (int round = 0; round < 500; round++) {
            KeySequence a = JavaLcsDiffTest.randomSequence(random);
            KeySequence b = JavaLcsDiffTest.randomSequence(random);
            EditList stock = MyersDiff.INSTANCE.diff(KeySequence.COMPARATOR, a, b);
            EditList budgeted = myers(new DiffBudget(UNLIMITED, UNLIMITED), a, b);
            assertThat(budgeted).as("round %d", round).isEqualTo(stock);
            assertThat(apply(a, b, budgeted)).isEqualTo(keys(b));
        }
    }

    @Test
    void wordTokensProduceExpectedEdits() {
        KeyInterner interner = new KeyInterner();
        KeySequence a = Sequences.words("the quick brown fox jumps over the lazy dog", interner);
        KeySequence b = Sequences.words("the quick red fox leaps over the very lazy dog", interner);
        EditList edits = myers(new DiffBudget(UNLIMITED, UNLIMITED), a, b);
        // brown -> red, jumps -> leaps, insert "very" before lazy.
        assertThat(edits).containsExactly(new Edit(2, 3, 2, 3), new Edit(4, 5, 4, 5), new Edit(7, 7, 7, 8));
        assertThat(apply(a, b, edits)).isEqualTo(keys(b));
    }

    @Test
    void ambiguousInsertionIsPlacedAtTheLatestPosition() {
        DiffBudget budget = new DiffBudget(UNLIMITED, UNLIMITED);
        assertThat(myers(budget, chars("aa"), chars("aaa"))).containsExactly(new Edit(2, 2, 2, 3));
        assertThat(myers(budget, chars("xaay"), chars("xaaay"))).containsExactly(new Edit(3, 3, 3, 4));
        assertThat(myers(budget, chars("pcq"), chars("rcs"))).containsExactly(new Edit(0, 1, 0, 1), new Edit(2, 3, 2, 3));
    }

    @Test
    void workLimitEqualToUsagePassesAndOneLessAborts() {
        KeySequence a = chars("abcdefghij-klmnopqrst");
        KeySequence b = chars("abXdefghij+klmnopqYst");
        DiffBudget measure = new DiffBudget(UNLIMITED, UNLIMITED);
        EditList expected = myers(measure, a, b);
        long work = measure.usage().workUsed();
        assertThat(work).isPositive();

        DiffBudget exact = new DiffBudget(work, UNLIMITED);
        assertThat(myers(exact, a, b)).isEqualTo(expected);
        assertThat(exact.usage().workUsed()).isEqualTo(work);

        DiffBudget under = new DiffBudget(work - 1, UNLIMITED);
        assertThatThrownBy(() -> myers(under, a, b))
                .isInstanceOfSatisfying(BudgetExceededException.class, e -> assertThat(e.kind()).isEqualTo(BudgetKind.WORK));
        assertThat(under.usage().workUsed()).isEqualTo(work);
    }

    @Test
    void memoryLimitEqualToPeakPassesAndOneLessAborts() {
        KeySequence a = chars("abcdefghij-klmnopqrst");
        KeySequence b = chars("abXdefghij+klmnopqYst");
        DiffBudget measure = new DiffBudget(UNLIMITED, UNLIMITED);
        EditList expected = myers(measure, a, b);
        long peak = measure.usage().memoryPeakBytes();
        // Three edits plus at least one frontier entry per path.
        assertThat(peak).isGreaterThanOrEqualTo(3 * BudgetedMyersDiff.EDIT_BYTES + 2 * BudgetedMyersDiff.FRONTIER_ENTRY_BYTES);

        DiffBudget exact = new DiffBudget(UNLIMITED, peak);
        assertThat(myers(exact, a, b)).isEqualTo(expected);

        DiffBudget under = new DiffBudget(UNLIMITED, peak - 1);
        assertThatThrownBy(() -> myers(under, a, b))
                .isInstanceOfSatisfying(BudgetExceededException.class, e -> assertThat(e.kind()).isEqualTo(BudgetKind.MEMORY));
    }

    @Test
    void lopsidedRegionIsInvisibleToTheComparatorButStopsAtTheDefaultLimits() {
        // Stock JGit hides comparisons whose hashes differ, so a caller's comparator sees almost none.
        long[] visible = new long[1];
        org.eclipse.jgit.diff.SequenceComparator<KeySequence> counting = new org.eclipse.jgit.diff.SequenceComparator<>() {
            @Override
            public boolean equals(KeySequence a, int ai, KeySequence b, int bi) {
                visible[0]++;
                return a.key(ai) == b.key(bi);
            }

            @Override
            public int hash(KeySequence seq, int ptr) {
                return seq.key(ptr);
            }
        };
        DiffBudget measured = new DiffBudget(UNLIMITED, UNLIMITED);
        new BudgetedMyersDiff(measured).diff(counting, unrelated(50, 0), unrelated(10_000, 1_000));
        assertThat(visible[0]).isLessThan(10);
        assertThat(measured.usage().workUsed()).isGreaterThan(1_000_000);

        // Under the defaults, a long lopsided region hits memory first; a wider one hits work first.
        DiffBudget narrow = new DiffBudget(20_000_000, 1L << 20);
        assertThatThrownBy(() -> myers(narrow, unrelated(2, 0), unrelated(200_000, 1_000)))
                .isInstanceOfSatisfying(BudgetExceededException.class, e -> assertThat(e.kind()).isEqualTo(BudgetKind.MEMORY));
        assertThat(narrow.usage().workUsed()).isLessThan(20_000_000);

        DiffBudget wide = new DiffBudget(20_000_000, 1L << 20);
        assertThatThrownBy(() -> myers(wide, unrelated(100, 0), unrelated(100_000, 1_000)))
                .isInstanceOfSatisfying(BudgetExceededException.class, e -> assertThat(e.kind()).isEqualTo(BudgetKind.WORK));
        assertThat(wide.usage().workUsed()).isEqualTo(20_000_001);
    }

    private static KeySequence unrelated(int size, int offset) {
        int[] keys = new int[size];
        for (int i = 0; i < size; i++) {
            keys[i] = offset + i;
        }
        return new KeySequence(keys);
    }

    @Test
    void trivialRegionsUseNoWork() {
        DiffBudget budget = new DiffBudget(0, 0);
        assertThat(myers(budget, chars("abc"), chars("abc"))).isEmpty();
        assertThat(myers(budget, chars("abc"), chars("axc"))).containsExactly(new Edit(1, 2, 1, 2));
        assertThat(myers(budget, chars("abc"), chars("ac"))).containsExactly(new Edit(1, 2, 1, 1));
        assertThat(budget.usage().workUsed()).isZero();
    }
}
