package com.arthenica.differentic.diff;

import static org.assertj.core.api.Assertions.assertThat;

import com.arthenica.differentic.matching.SectionMatching;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Section placement for moved, removed, and added sections (see design: Result ordering). */
class UnifiedOrderingTest {

    /** Original sections are o0, o1, ...; revised sections are r0, r1, .... */
    private static SectionMatching matching(int originalCount, int revisedCount, int[]... pairs) {
        List<SectionMatching.Pair> matched = new ArrayList<>();
        boolean[] originalUsed = new boolean[originalCount];
        boolean[] revisedUsed = new boolean[revisedCount];
        for (int[] pair : pairs) {
            matched.add(new SectionMatching.Pair("o" + pair[0], pair[0], "r" + pair[1], pair[1], 1.0));
            originalUsed[pair[0]] = true;
            revisedUsed[pair[1]] = true;
        }
        matched.sort(java.util.Comparator.comparingInt(SectionMatching.Pair::originalIndex));
        List<SectionMatching.Unmatched> removed = new ArrayList<>();
        for (int i = 0; i < originalCount; i++) {
            if (!originalUsed[i]) {
                removed.add(new SectionMatching.Unmatched("o" + i, i));
            }
        }
        List<SectionMatching.Unmatched> added = new ArrayList<>();
        for (int i = 0; i < revisedCount; i++) {
            if (!revisedUsed[i]) {
                added.add(new SectionMatching.Unmatched("r" + i, i));
            }
        }
        return new SectionMatching(matched, removed, added);
    }

    /** {@code o0=r1} for a pair, {@code o0=r1*} when moved, {@code -o2} removed, {@code +r3} added. */
    private static List<String> order(SectionMatching matching) {
        return UnifiedOrdering.order(matching).stream().map(e -> switch (e.kind()) {
            case MATCHED -> e.pair().originalSectionId() + "=" + e.pair().revisedSectionId() + (e.moved() ? "*" : "");
            case REMOVED -> "-" + e.section().sectionId();
            case ADDED -> "+" + e.section().sectionId();
        }).toList();
    }

    @Test
    void unchangedOrderHasNoMoves() {
        assertThat(order(matching(3, 3, new int[] {0, 0}, new int[] {1, 1}, new int[] {2, 2})))
                .containsExactly("o0=r0", "o1=r1", "o2=r2");
    }

    @Test
    void swapKeepsTheEarlierRevisedSectionInPlace() {
        assertThat(order(matching(2, 2, new int[] {0, 1}, new int[] {1, 0}))).containsExactly("o1=r0", "o0=r1*");
    }

    @Test
    void ambiguousLongestRunPrefersEarliestRevisedMembers() {
        // A B C D -> C D A B: both {C, D} and {A, B} are longest runs; C and D come first in revised order.
        assertThat(order(matching(4, 4, new int[] {0, 2}, new int[] {1, 3}, new int[] {2, 0}, new int[] {3, 1})))
                .containsExactly("o2=r0", "o3=r1", "o0=r2*", "o1=r3*");
    }

    @Test
    void singleMovedSectionIsTheOnlyMove() {
        // A B C D -> B C D A
        assertThat(order(matching(4, 4, new int[] {0, 3}, new int[] {1, 0}, new int[] {2, 1}, new int[] {3, 2})))
                .containsExactly("o1=r0", "o2=r1", "o3=r2", "o0=r3*");
    }

    @Test
    void removedSectionFollowsItsMatchedPredecessor() {
        assertThat(order(matching(3, 2, new int[] {0, 0}, new int[] {2, 1}))).containsExactly("o0=r0", "-o1", "o2=r1");
        assertThat(order(matching(4, 2, new int[] {0, 0}, new int[] {3, 1}))).containsExactly("o0=r0", "-o1", "-o2", "o3=r1");
    }

    @Test
    void removedSectionWithoutMatchedPredecessorComesFirst() {
        assertThat(order(matching(2, 1, new int[] {1, 0}))).containsExactly("-o0", "o1=r0");
    }

    @Test
    void removedSectionMovesWithItsPredecessor() {
        // A X B C -> B C A: X follows A, which moved to the end.
        assertThat(order(matching(4, 3, new int[] {0, 2}, new int[] {2, 0}, new int[] {3, 1})))
                .containsExactly("o2=r0", "o3=r1", "o0=r2*", "-o1");
    }

    @Test
    void removedComesBeforeAddedAtTheSamePosition() {
        // A X B -> A Y B
        assertThat(order(matching(3, 3, new int[] {0, 0}, new int[] {2, 2}))).containsExactly("o0=r0", "-o1", "+r1", "o2=r2");
    }

    @Test
    void noPairsListsRemovedThenAdded() {
        assertThat(order(matching(2, 2))).containsExactly("-o0", "-o1", "+r0", "+r1");
    }
}
