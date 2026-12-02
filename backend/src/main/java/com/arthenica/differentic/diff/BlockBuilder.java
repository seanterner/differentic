package com.arthenica.differentic.diff;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Supplier;

/**
 * Collects segments into unified blocks. A paragraph break of either side closes the current block;
 * adjacent segments of the same type merge.
 */
final class BlockBuilder {

    private final UnifiedBlock.Kind kind;
    private final Supplier<String> ids;
    private final List<String> originalIds;
    private final List<String> revisedIds;
    private final List<UnifiedBlock> out;
    private int originalParagraph;
    private int revisedParagraph;
    private final List<Segment> segments = new ArrayList<>();
    private boolean hasOriginal;
    private boolean hasRevised;

    /** Paragraph ID lists may be {@code null} for a heading. */
    BlockBuilder(UnifiedBlock.Kind kind, Supplier<String> ids, List<String> originalIds, List<String> revisedIds, List<UnifiedBlock> out) {
        this.kind = kind;
        this.ids = ids;
        this.originalIds = originalIds;
        this.revisedIds = revisedIds;
        this.out = out;
    }

    void equal(String text) {
        if (!text.isEmpty()) {
            hasOriginal = hasRevised = true;
            append(Segment.equal(text));
        }
    }

    void removed(String text) {
        if (!text.isEmpty()) {
            hasOriginal = true;
            append(Segment.removed(text));
        }
    }

    void added(String text) {
        if (!text.isEmpty()) {
            hasRevised = true;
            append(Segment.added(text));
        }
    }

    void suppressed(String originalText, String revisedText, List<IgnoreCategory> categories) {
        if (originalText.isEmpty() && revisedText.isEmpty()) {
            return;
        }
        hasOriginal |= !originalText.isEmpty();
        hasRevised |= !revisedText.isEmpty();
        append(Segment.suppressed(originalText, revisedText, categories));
    }

    void breakOriginal() {
        close();
        originalParagraph++;
    }

    void breakRevised() {
        close();
        revisedParagraph++;
    }

    void breakBoth() {
        close();
        originalParagraph++;
        revisedParagraph++;
    }

    void finish() {
        close();
    }

    private void append(Segment segment) {
        int last = segments.size() - 1;
        if (last >= 0 && segments.get(last).type() == segment.type()) {
            segments.set(last, merge(segments.get(last), segment));
        } else {
            segments.add(segment);
        }
    }

    private static Segment merge(Segment a, Segment b) {
        return switch (a.type()) {
            case EQUAL -> Segment.equal(a.text() + b.text());
            case REMOVED -> Segment.removed(a.text() + b.text());
            case ADDED -> Segment.added(a.text() + b.text());
            case SUPPRESSED -> {
                EnumSet<IgnoreCategory> categories = EnumSet.noneOf(IgnoreCategory.class);
                categories.addAll(a.ignored());
                categories.addAll(b.ignored());
                yield Segment.suppressed(
                        a.originalText() + b.originalText(), a.revisedText() + b.revisedText(), List.copyOf(categories));
            }
        };
    }

    private void close() {
        if (segments.isEmpty()) {
            return;
        }
        boolean removed = segments.stream().anyMatch(s -> s.type() == Segment.Type.REMOVED);
        boolean added = segments.stream().anyMatch(s -> s.type() == Segment.Type.ADDED);
        ChangeType change;
        if (!removed && !added) {
            change = ChangeType.UNCHANGED;
        } else if (!hasOriginal) {
            change = ChangeType.ADDED;
        } else if (!hasRevised) {
            change = ChangeType.REMOVED;
        } else {
            change = ChangeType.MODIFIED;
        }
        out.add(new UnifiedBlock(
                ids.get(), kind, change,
                hasOriginal && originalIds != null ? originalIds.get(originalParagraph) : null,
                hasRevised && revisedIds != null ? revisedIds.get(revisedParagraph) : null,
                false, segments));
        segments.clear();
        hasOriginal = hasRevised = false;
    }
}
