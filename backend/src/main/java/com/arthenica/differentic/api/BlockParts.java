package com.arthenica.differentic.api;

import com.arthenica.differentic.api.PagedComparison.Fragment;
import com.arthenica.differentic.api.PagedComparison.Item;
import com.arthenica.differentic.diff.Segment;
import com.arthenica.differentic.diff.UnifiedBlock;
import java.util.ArrayList;
import java.util.List;
import java.util.function.ObjIntConsumer;
import tools.jackson.databind.ObjectWriter;

/** Packs full segments first. An oversized segment advances through each of its text sides independently. */
final class BlockParts {
    private final ObjectWriter json;
    private final UnifiedBlock block;
    private final int budget;
    private final ObjIntConsumer<Item> output;

    private List<Fragment> part = new ArrayList<>();
    private int index;
    private int size;

    BlockParts(ObjectWriter json, UnifiedBlock block, int budget, ObjIntConsumer<Item> output) {
        this.json = json;
        this.block = block;
        this.budget = budget;
        this.output = output;
    }

    void emit() {
        List<Fragment> wholeBlock = new ArrayList<>();
        long minimum = 0;
        for (int i = 0; i < block.segments().size(); i++) {
            Fragment fragment = Fragment.from(i, block.segments().get(i));
            minimum += 20L + longestSide(fragment);
            if (minimum > budget) break;
            wholeBlock.add(fragment);
        }
        if (wholeBlock.size() == block.segments().size()) {
            Item item = Item.from(block, 0, true, wholeBlock);
            int bytes = json.writeValueAsBytes(item).length;
            if (bytes <= budget) {
                output.accept(item, bytes);
                return;
            }
        }
        size = emptySize();
        for (int i = 0; i < block.segments().size(); i++) {
            Segment segment = block.segments().get(i);
            Fragment whole = Fragment.from(i, segment);
            // Java string lengths are lower bounds on encoded JSON string size.
            int length = longestSide(whole) <= budget ? json.writeValueAsBytes(whole).length : Integer.MAX_VALUE;
            if (!part.isEmpty() && length > remaining()) finish(false);
            if (length <= remaining()) {
                append(whole, length);
            } else {
                split(whole);
            }
        }
        finish(true);
    }

    private int emptySize() {
        return json.writeValueAsBytes(Item.from(block, index, false, List.of())).length;
    }

    private int remaining() {
        return budget - size - (part.isEmpty() ? 0 : 1);
    }

    private void append(Fragment fragment, int length) {
        if (!part.isEmpty()) size++; // JSON array comma
        part.add(fragment);
        size += length;
    }

    private void finish(boolean last) {
        output.accept(Item.from(block, index++, last, part), size);
        if (!last) {
            part = new ArrayList<>();
            size = emptySize();
        }
    }

    private static int longestSide(Fragment f) {
        return f.text() == null ? Math.max(f.originalText().length(), f.revisedText().length()) : f.text().length();
    }

    private void split(Fragment whole) {
        int offsetA = 0;
        int offsetB = 0;
        boolean suppressed = whole.type() == Segment.Type.SUPPRESSED;
        String a = suppressed ? whole.originalText() : whole.text();
        String b = suppressed ? whole.revisedText() : "";
        while (offsetA < a.length() || offsetB < b.length()) {
            int available = remaining();
            int high = Math.min(available, Math.max(a.length() - offsetA, b.length() - offsetB));
            int low = 1;
            Fragment best = null;
            int bestSize = 0;
            // Bound every probe to one page, including the first probe on a multi-megabyte string.
            int count = high;
            while (low <= high) {
                String left = prefix(a, offsetA, count);
                String right = prefix(b, offsetB, count);
                Fragment candidate = suppressed
                        ? new Fragment(whole.index(), whole.type(), null, left, right, whole.ignored())
                        : new Fragment(whole.index(), whole.type(), left, null, null, null);
                int bytes = json.writeValueAsBytes(candidate).length;
                if (bytes <= available) {
                    best = candidate;
                    bestSize = bytes;
                    low = count + 1;
                } else {
                    high = count - 1;
                }
                count = low + (high - low) / 2;
            }
            if (best == null || longestSide(best) == 0) {
                throw new IllegalStateException("Page budget cannot hold a segment fragment");
            }
            append(best, bestSize);
            offsetA += suppressed ? best.originalText().length() : best.text().length();
            if (suppressed) offsetB += best.revisedText().length();
            if (offsetA < a.length() || offsetB < b.length()) finish(false);
        }
    }

    private static String prefix(String text, int offset, int count) {
        int end = offset + Math.min(count, text.length() - offset);
        if (end < text.length() && end > offset && Character.isHighSurrogate(text.charAt(end - 1))
                && Character.isLowSurrogate(text.charAt(end))) end--;
        return text.substring(offset, end);
    }
}
