package com.arthenica.differentic.diff;

import java.util.List;
import java.util.Objects;

/**
 * One section of the unified result.
 *
 * @param id {@code u1}, {@code u2}, ... in unified order
 * @param originalSectionId the original section, or {@code null} for an added section
 * @param originalIndex zero-based index in the original document, or {@code null}
 * @param revisedSectionId the revised section, or {@code null} for a removed section
 * @param revisedIndex zero-based index in the revised document, or {@code null}
 * @param moved a matched pair that sits outside the longest in-order run of original indexes
 * @param originalLevel original heading level (0 without a heading line), or {@code null}
 * @param revisedLevel revised heading level, or {@code null}
 * @param heading the heading block, or {@code null} when neither side has heading text
 * @param blocks body blocks in display order
 */
public record UnifiedSection(
        String id,
        ChangeType change,
        String originalSectionId,
        Integer originalIndex,
        String revisedSectionId,
        Integer revisedIndex,
        boolean moved,
        Integer originalLevel,
        Integer revisedLevel,
        DiffMode diffMode,
        UnifiedBlock heading,
        List<UnifiedBlock> blocks) {

    /** How the section's body was compared. */
    public enum DiffMode {
        /** One section-wide word diff with the selected algorithm. */
        WORD,
        /** Histogram paragraph alignment, then the selected algorithm on changed blocks. */
        PARAGRAPH_ALIGNED,
        /** An added or removed section, shown whole. */
        WHOLE_SECTION
    }

    public UnifiedSection {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(change, "change");
        Objects.requireNonNull(diffMode, "diffMode");
        blocks = List.copyOf(blocks);
    }
}
