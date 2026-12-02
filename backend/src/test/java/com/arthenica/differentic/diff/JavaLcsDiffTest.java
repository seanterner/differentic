package com.arthenica.differentic.diff;

import static com.arthenica.differentic.diff.Sequences.apply;
import static com.arthenica.differentic.diff.Sequences.chars;
import static com.arthenica.differentic.diff.Sequences.keys;
import static com.arthenica.differentic.diff.Sequences.kept;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import org.eclipse.jgit.diff.Edit;
import org.eclipse.jgit.diff.EditList;
import org.junit.jupiter.api.Test;

class JavaLcsDiffTest {

    private static final AtomicInteger UNUSED = new AtomicInteger();

    private static EditList lcs(KeySequence a, KeySequence b) {
        return new JavaLcsDiff(new DiffBudget(Long.MAX_VALUE, Long.MAX_VALUE)).diff(KeySequence.COMPARATOR, a, b);
    }

    @Test
    void handCalculatedClassicExample() {
        // LCS("ABCBDAB", "BDCABA") has length 4 (for example BCBA).
        KeySequence a = chars("ABCBDAB");
        KeySequence b = chars("BDCABA");
        EditList edits = lcs(a, b);
        assertThat(kept(a, edits)).isEqualTo(4);
        assertThat(apply(a, b, edits)).isEqualTo(keys(b));
    }

    @Test
    void handCalculatedEditsAreRemovalThenInsertionWithinAReplacement() {
        // pcq -> rcs: LCS "c"; p->r and q->s are replacements around the kept c.
        EditList edits = lcs(chars("pcq"), chars("rcs"));
        assertThat(edits).containsExactly(new Edit(0, 1, 0, 1), new Edit(2, 3, 2, 3));

        // xy -> pq: nothing in common, one replacement.
        assertThat(lcs(chars("xy"), chars("pq"))).containsExactly(new Edit(0, 2, 0, 2));

        // abcd -> acbd: LCS length 3; the tie removes b before inserting it after c.
        KeySequence a = chars("abcd");
        KeySequence b = chars("acbd");
        EditList swap = lcs(a, b);
        assertThat(kept(a, swap)).isEqualTo(3);
        assertThat(swap).containsExactly(new Edit(1, 2, 1, 1), new Edit(3, 3, 2, 3));
        assertThat(apply(a, b, swap)).isEqualTo(keys(b));
    }

    @Test
    void ambiguousInsertionIsPlacedAtTheLatestPosition() {
        assertThat(lcs(chars("aa"), chars("aaa"))).containsExactly(new Edit(2, 2, 2, 3));
        assertThat(lcs(chars("xaay"), chars("xaaay"))).containsExactly(new Edit(3, 3, 3, 4));
    }

    @Test
    void reconstructsRevisedSequenceOnRandomInputs() {
        java.util.Random random = new java.util.Random(7);
        for (int round = 0; round < 300; round++) {
            KeySequence a = randomSequence(random);
            KeySequence b = randomSequence(random);
            EditList edits = lcs(a, b);
            assertThat(apply(a, b, edits)).isEqualTo(keys(b));
            assertThat(kept(a, edits)).isEqualTo(referenceLcs(a, b));
        }
    }

    @Test
    void tableAtTheCellLimitIsAllocated() {
        // Middle region after trimming "x...x": 3 x 3 tokens, so (3 + 1) x (3 + 1) = 16 cells.
        AtomicInteger allocations = new AtomicInteger();
        DiffBudget budget = new DiffBudget(16, 64);
        EditList edits = new JavaLcsDiff(budget, counting(allocations)).diff(KeySequence.COMPARATOR, chars("xabcx"), chars("xdefx"));
        assertThat(edits).containsExactly(new Edit(1, 4, 1, 4));
        assertThat(allocations).hasValue(1);
        assertThat(budget.usage()).isEqualTo(new BudgetUsage(16, 16, 64, 64));
    }

    @Test
    void tableOverTheCellLimitIsRejectedBeforeAllocation() {
        AtomicInteger allocations = new AtomicInteger();
        DiffBudget budget = new DiffBudget(15, Long.MAX_VALUE);
        assertThatThrownBy(() -> new JavaLcsDiff(budget, counting(allocations))
                        .diff(KeySequence.COMPARATOR, chars("xabcx"), chars("xdefx")))
                .isInstanceOfSatisfying(BudgetExceededException.class, e -> assertThat(e.kind()).isEqualTo(BudgetKind.WORK));
        assertThat(allocations).hasValue(0);
        assertThat(budget.usage().workUsed()).isEqualTo(16);
    }

    @Test
    void tableOverTheMemoryLimitIsRejectedBeforeAllocation() {
        AtomicInteger allocations = new AtomicInteger();
        DiffBudget budget = new DiffBudget(Long.MAX_VALUE, 63);
        assertThatThrownBy(() -> new JavaLcsDiff(budget, counting(allocations))
                        .diff(KeySequence.COMPARATOR, chars("xabcx"), chars("xdefx")))
                .isInstanceOfSatisfying(BudgetExceededException.class, e -> assertThat(e.kind()).isEqualTo(BudgetKind.MEMORY));
        assertThat(allocations).hasValue(0);
        assertThat(budget.usage().memoryPeakBytes()).isEqualTo(64);
    }

    @Test
    void hugeTableIsRejectedWithoutAllocating() {
        // 200,000 x 200,000 cells would need 160GB; the default check rejects it before allocation.
        int[] left = new int[200_000];
        int[] right = new int[200_000];
        for (int i = 0; i < left.length; i++) {
            left[i] = 2 * i;
            right[i] = 2 * i + 1;
        }
        AtomicInteger allocations = new AtomicInteger();
        DiffBudget budget = new DiffBudget(16_000_000, 64L << 20);
        assertThatThrownBy(() -> new JavaLcsDiff(budget, counting(allocations))
                        .diff(KeySequence.COMPARATOR, new KeySequence(left), new KeySequence(right)))
                .isInstanceOf(BudgetExceededException.class);
        assertThat(allocations).hasValue(0);
        assertThat(budget.usage().workUsed()).isEqualTo(200_001L * 200_001L);
    }

    @Test
    void trivialRegionsNeverReachTheTable() {
        DiffBudget budget = new DiffBudget(1, 1);
        JavaLcsDiff lcs = new JavaLcsDiff(budget, n -> {
            throw new AssertionError("allocated");
        });
        assertThat(lcs.diff(KeySequence.COMPARATOR, chars("abc"), chars("abc"))).isEmpty();
        assertThat(lcs.diff(KeySequence.COMPARATOR, chars("abc"), chars("axc"))).containsExactly(new Edit(1, 2, 1, 2));
        assertThat(lcs.diff(KeySequence.COMPARATOR, chars("abc"), chars("abxyc"))).containsExactly(new Edit(2, 2, 2, 4));
        assertThat(budget.usage().workUsed()).isZero();
    }

    private static IntFunction<int[]> counting(AtomicInteger allocations) {
        return n -> {
            allocations.incrementAndGet();
            return new int[n];
        };
    }

    static KeySequence randomSequence(java.util.Random random) {
        int[] keys = new int[random.nextInt(25)];
        for (int i = 0; i < keys.length; i++) {
            keys[i] = random.nextInt(4);
        }
        return new KeySequence(keys);
    }

    /** Textbook LCS length for cross-checking. */
    static int referenceLcs(KeySequence a, KeySequence b) {
        int[][] t = new int[a.size() + 1][b.size() + 1];
        for (int i = 1; i <= a.size(); i++) {
            for (int j = 1; j <= b.size(); j++) {
                t[i][j] = a.key(i - 1) == b.key(j - 1) ? t[i - 1][j - 1] + 1 : Math.max(t[i - 1][j], t[i][j - 1]);
            }
        }
        return t[a.size()][b.size()];
    }
}
