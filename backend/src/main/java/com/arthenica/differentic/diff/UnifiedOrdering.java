package com.arthenica.differentic.diff;

import com.arthenica.differentic.matching.SectionMatching;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Orders the sections of a unified result (see design: Result ordering). Matched and added sections
 * follow revised order. A removed section follows its nearest preceding matched original section, or
 * comes first without one. A matched pair outside the longest in-order run of original indexes is
 * moved; among runs of equal length, the one earliest in revised order stays in place.
 */
final class UnifiedOrdering {

    enum Kind {
        MATCHED,
        ADDED,
        REMOVED
    }

    /** One unified entry: a pair, an added revised section, or a removed original section. */
    record Entry(Kind kind, SectionMatching.Pair pair, SectionMatching.Unmatched section, boolean moved) {}

    private UnifiedOrdering() {}

    static List<Entry> order(SectionMatching matching) {
        List<SectionMatching.Pair> pairs = new ArrayList<>(matching.pairs());
        pairs.sort(Comparator.comparingInt(SectionMatching.Pair::revisedIndex));
        boolean[] inPlace = inPlace(pairs);

        Map<Integer, SectionMatching.Pair> pairByRevised = new HashMap<>();
        Map<Integer, Boolean> movedByRevised = new HashMap<>();
        for (int i = 0; i < pairs.size(); i++) {
            pairByRevised.put(pairs.get(i).revisedIndex(), pairs.get(i));
            movedByRevised.put(pairs.get(i).revisedIndex(), !inPlace[i]);
        }
        Map<Integer, SectionMatching.Unmatched> addedByRevised = new HashMap<>();
        for (SectionMatching.Unmatched added : matching.addedSections()) {
            addedByRevised.put(added.index(), added);
        }

        // Anchor each removed section on the matched pair with the greatest smaller original index.
        List<SectionMatching.Pair> byOriginal = new ArrayList<>(matching.pairs());
        byOriginal.sort(Comparator.comparingInt(SectionMatching.Pair::originalIndex));
        int[] originalIndexes = byOriginal.stream().mapToInt(SectionMatching.Pair::originalIndex).toArray();
        List<Entry> leading = new ArrayList<>();
        Map<String, List<Entry>> anchored = new HashMap<>();
        List<SectionMatching.Unmatched> removed = new ArrayList<>(matching.removedSections());
        removed.sort(Comparator.comparingInt(SectionMatching.Unmatched::index));
        for (SectionMatching.Unmatched section : removed) {
            int position = Arrays.binarySearch(originalIndexes, section.index());
            int predecessor = (position >= 0 ? position : -position - 1) - 1;
            Entry entry = new Entry(Kind.REMOVED, null, section, false);
            if (predecessor < 0) {
                leading.add(entry);
            } else {
                anchored.computeIfAbsent(byOriginal.get(predecessor).originalSectionId(), k -> new ArrayList<>()).add(entry);
            }
        }

        int revisedCount = pairs.size() + matching.addedSections().size();
        List<Entry> out = new ArrayList<>(leading);
        for (int r = 0; r < revisedCount; r++) {
            SectionMatching.Pair pair = pairByRevised.get(r);
            if (pair != null) {
                out.add(new Entry(Kind.MATCHED, pair, null, movedByRevised.get(r)));
                out.addAll(anchored.getOrDefault(pair.originalSectionId(), List.of()));
            } else {
                out.add(new Entry(Kind.ADDED, null, addedByRevised.get(r), false));
            }
        }
        return out;
    }

    /**
     * Marks the pairs (in revised order) that form the longest increasing run of original indexes,
     * choosing the run whose members are earliest in revised order.
     */
    static boolean[] inPlace(List<SectionMatching.Pair> pairsInRevisedOrder) {
        int k = pairsInRevisedOrder.size();
        int[] original = pairsInRevisedOrder.stream().mapToInt(SectionMatching.Pair::originalIndex).toArray();
        // longestFrom[i]: longest increasing run starting at i, computed right to left as the longest
        // decreasing run ending at i in reverse order (patience sorting on negated values).
        int[] longestFrom = new int[k];
        int[] tails = new int[k];
        int length = 0;
        for (int i = k - 1; i >= 0; i--) {
            int value = -original[i];
            int position = Arrays.binarySearch(tails, 0, length, value);
            if (position < 0) {
                position = -position - 1;
            }
            tails[position] = value;
            length = Math.max(length, position + 1);
            longestFrom[i] = position + 1;
        }
        boolean[] inPlace = new boolean[k];
        int need = length;
        int previous = Integer.MIN_VALUE;
        for (int i = 0; i < k && need > 0; i++) {
            if (longestFrom[i] == need && original[i] > previous) {
                inPlace[i] = true;
                previous = original[i];
                need--;
            }
        }
        return inPlace;
    }
}
