package com.arthenica.differentic.matching;

import java.util.List;
import java.util.Objects;

/**
 * The pairing that unified assembly consumes. Each section of both documents appears exactly once:
 * in a pair, in {@link #removedSections()}, or in {@link #addedSections()}. The matcher does not
 * place sections; reordering and placement of removed and added sections belong to unified assembly.
 *
 * @param pairs matched pairs in original document order
 * @param removedSections unmatched original sections in document order
 * @param addedSections unmatched revised sections in document order
 */
public record SectionMatching(List<Pair> pairs, List<Unmatched> removedSections, List<Unmatched> addedSections) {

    /** A matched original and revised section, with their zero-based indexes in their documents. */
    public record Pair(
            String originalSectionId, int originalIndex, String revisedSectionId, int revisedIndex, double overallScore) {

        public Pair {
            Objects.requireNonNull(originalSectionId, "originalSectionId");
            Objects.requireNonNull(revisedSectionId, "revisedSectionId");
        }
    }

    /** An unmatched section and its zero-based index in its document. */
    public record Unmatched(String sectionId, int index) {

        public Unmatched {
            Objects.requireNonNull(sectionId, "sectionId");
        }
    }

    public SectionMatching {
        pairs = List.copyOf(pairs);
        removedSections = List.copyOf(removedSections);
        addedSections = List.copyOf(addedSections);
    }
}
