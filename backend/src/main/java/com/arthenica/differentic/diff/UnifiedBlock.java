package com.arthenica.differentic.diff;

import java.util.List;
import java.util.Objects;

/**
 * A heading or paragraph block of the unified result. A block ends at every paragraph break of
 * either side, so it holds content from at most one paragraph per side.
 *
 * @param id {@code <section id>.h} for a heading, {@code <section id>.b<n>} for body blocks
 * @param originalParagraphId the original paragraph that contributes content, if any
 * @param revisedParagraphId the revised paragraph that contributes content, if any
 * @param coarsened true for whole-block removal or addition after a budget limit; such a block has
 *     no inline word highlights
 */
public record UnifiedBlock(
        String id,
        Kind kind,
        ChangeType change,
        String originalParagraphId,
        String revisedParagraphId,
        boolean coarsened,
        List<Segment> segments) {

    public enum Kind {
        HEADING,
        PARAGRAPH
    }

    public UnifiedBlock {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(change, "change");
        segments = List.copyOf(segments);
    }

    public boolean hasSuppressed() {
        return segments.stream().anyMatch(s -> s.type() == Segment.Type.SUPPRESSED);
    }
}
