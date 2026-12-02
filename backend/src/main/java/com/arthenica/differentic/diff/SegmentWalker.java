package com.arthenica.differentic.diff;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.eclipse.jgit.diff.Edit;

/**
 * Turns an edit script over comparison tokens into display segments.
 *
 * <p>Matched comparison tokens become {@code EQUAL}, or {@code SUPPRESSED} when their texts differ.
 * Ignored tokens between two anchors form a gap on each side, and differing gaps become
 * {@code SUPPRESSED}. For a replacement, the gaps before and after it pair across sides. For a pure
 * insertion or deletion, the other side's gap pairs with the gap before the edit, unless only the gap
 * after it matches exactly; the unpaired gap joins the edit. Removed text precedes added text.
 */
final class SegmentWalker {

    private final PreparedSide original;
    private final PreparedSide revised;
    private final IgnoreSettings ignore;
    private final BlockBuilder out;
    private int po;
    private int pr;
    private int suppressedCount;

    private SegmentWalker(PreparedSide original, PreparedSide revised, IgnoreSettings ignore, BlockBuilder out) {
        this.original = original;
        this.revised = revised;
        this.ignore = ignore;
        this.out = out;
    }

    /** Walks the sides and returns the number of suppressed differences emitted. */
    static int walk(PreparedSide original, PreparedSide revised, List<Edit> edits, IgnoreSettings ignore, BlockBuilder out) {
        SegmentWalker walker = new SegmentWalker(original, revised, ignore, out);
        walker.run(edits);
        return walker.suppressedCount;
    }

    private void run(List<Edit> edits) {
        int ci = 0;
        int cj = 0;
        for (Edit edit : edits) {
            while (ci < edit.getBeginA()) {
                matched(ci++, cj++);
            }
            switch (edit.getType()) {
                case REPLACE -> {
                    int a0 = original.display(edit.getBeginA());
                    int a1 = original.display(edit.getEndA() - 1) + 1;
                    int b0 = revised.display(edit.getBeginB());
                    int b1 = revised.display(edit.getEndB() - 1) + 1;
                    gap(a0, b0);
                    emitRemoved(a0, a1);
                    emitAdded(b0, b1);
                    po = a1;
                    pr = b1;
                }
                case DELETE -> {
                    int a0 = original.display(edit.getBeginA());
                    int a1 = original.display(edit.getEndA() - 1) + 1;
                    int aNext = original.display(edit.getEndA());
                    int bNext = revised.display(edit.getBeginB());
                    String other = revised.text(pr, bNext);
                    if (!original.text(po, a0).equals(other) && original.text(a1, aNext).equals(other)) {
                        emitRemoved(po, a1);
                        po = a1;
                        gap(aNext, bNext);
                    } else {
                        gap(a0, bNext);
                        emitRemoved(a0, aNext);
                    }
                    po = aNext;
                    pr = bNext;
                }
                case INSERT -> {
                    int b0 = revised.display(edit.getBeginB());
                    int b1 = revised.display(edit.getEndB() - 1) + 1;
                    int bNext = revised.display(edit.getEndB());
                    int aNext = original.display(edit.getBeginA());
                    String other = original.text(po, aNext);
                    if (!revised.text(pr, b0).equals(other) && revised.text(b1, bNext).equals(other)) {
                        emitAdded(pr, b1);
                        pr = b1;
                        gap(aNext, bNext);
                    } else {
                        gap(aNext, b0);
                        emitAdded(b0, bNext);
                    }
                    po = aNext;
                    pr = bNext;
                }
                case EMPTY -> {}
            }
            ci = edit.getEndA();
            cj = edit.getEndB();
        }
        while (ci < original.comparisonCount()) {
            matched(ci++, cj++);
        }
        gap(original.size(), revised.size());
    }

    private void matched(int ci, int cj) {
        int a = original.display(ci);
        int b = revised.display(cj);
        gap(a, b);
        DiffToken ta = original.tokens.get(a);
        DiffToken tb = revised.tokens.get(b);
        if (ta.isBreak()) {
            out.breakBoth();
        } else if (ta.text().equals(tb.text())) {
            out.equal(ta.text());
        } else {
            out.suppressed(ta.text(), tb.text(), pairCategories(ta.text(), tb.text()));
            suppressedCount++;
        }
        po = a + 1;
        pr = b + 1;
    }

    /** Emits the ignored tokens from the current positions up to {@code aTo} and {@code bTo}. */
    private void gap(int aTo, int bTo) {
        if (po >= aTo && pr >= bTo) {
            return;
        }
        String a = original.text(po, aTo);
        String b = revised.text(pr, bTo);
        if (a.equals(b)) {
            out.equal(a);
        } else {
            out.suppressed(a, b, gapCategories(original.tokens.subList(po, aTo), revised.tokens.subList(pr, bTo)));
            suppressedCount++;
        }
        po = aTo;
        pr = bTo;
    }

    private void emitRemoved(int from, int to) {
        StringBuilder run = new StringBuilder();
        for (int i = from; i < to; i++) {
            DiffToken token = original.tokens.get(i);
            if (token.isBreak()) {
                out.removed(run.toString());
                run.setLength(0);
                out.breakOriginal();
            } else {
                run.append(token.text());
            }
        }
        out.removed(run.toString());
    }

    private void emitAdded(int from, int to) {
        StringBuilder run = new StringBuilder();
        for (int i = from; i < to; i++) {
            DiffToken token = revised.tokens.get(i);
            if (token.isBreak()) {
                out.added(run.toString());
                run.setLength(0);
                out.breakRevised();
            } else {
                run.append(token.text());
            }
        }
        out.added(run.toString());
    }

    /** Categories that explain why two matched tokens with different text compare equal. */
    private List<IgnoreCategory> pairCategories(String a, String b) {
        List<IgnoreCategory> categories = new ArrayList<>();
        boolean punctuation = ignore.ignores(IgnoreCategory.PUNCTUATION);
        boolean lowerCase = ignore.ignores(IgnoreCategory.CASE);
        if (lowerCase && !strip(a, punctuation).equals(strip(b, punctuation))) {
            categories.add(IgnoreCategory.CASE);
        }
        if (punctuation && !lower(a, lowerCase).equals(lower(b, lowerCase))) {
            categories.add(IgnoreCategory.PUNCTUATION);
        }
        return categories.isEmpty() ? ignore.ordered() : categories;
    }

    /** Enabled categories whose tokens differ between the two gaps. */
    private List<IgnoreCategory> gapCategories(List<DiffToken> a, List<DiffToken> b) {
        List<IgnoreCategory> categories = new ArrayList<>();
        Set<IgnoreCategory> present = EnumSet.noneOf(IgnoreCategory.class);
        for (IgnoreCategory category : ignore.ordered()) {
            List<String> pa = project(a, category, present);
            List<String> pb = project(b, category, present);
            if (!pa.equals(pb)) {
                categories.add(category);
            }
        }
        if (categories.isEmpty()) {
            // Only the interleaving differs; report every ignored category in the gap.
            categories.addAll(present);
        }
        return categories;
    }

    private static List<String> project(List<DiffToken> tokens, IgnoreCategory category, Set<IgnoreCategory> present) {
        List<String> texts = new ArrayList<>();
        for (DiffToken token : tokens) {
            if (token.categories().contains(category)) {
                texts.add(token.text());
                present.add(category);
            }
        }
        return texts;
    }

    private static String strip(String text, boolean punctuation) {
        return punctuation ? DiffToken.stripPunctuation(text) : text;
    }

    private static String lower(String text, boolean lowerCase) {
        return lowerCase ? DiffToken.lower(text) : text;
    }
}
