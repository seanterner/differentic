package com.arthenica.differentic.diff;

import java.util.ArrayList;
import java.util.List;

/**
 * One side of a word diff: display tokens for one or more paragraphs (with a break token between
 * paragraphs), the comparison keys of the tokens that take part under the Ignore settings, and the
 * display index of each comparison token.
 */
final class PreparedSide {

    final List<DiffToken> tokens;
    final List<String> paragraphIds;
    final int[] keys;
    final int[] displayIndex;

    private PreparedSide(List<DiffToken> tokens, List<String> paragraphIds, int[] keys, int[] displayIndex) {
        this.tokens = tokens;
        this.paragraphIds = paragraphIds;
        this.keys = keys;
        this.displayIndex = displayIndex;
    }

    static PreparedSide of(
            List<List<DiffToken>> paragraphs, List<String> paragraphIds, IgnoreSettings ignore, KeyInterner interner) {
        List<DiffToken> tokens = new ArrayList<>();
        for (int p = 0; p < paragraphs.size(); p++) {
            if (p > 0) {
                tokens.add(DiffToken.BREAK);
            }
            tokens.addAll(paragraphs.get(p));
        }
        int[] keys = new int[tokens.size()];
        int[] displayIndex = new int[tokens.size()];
        int count = 0;
        for (int i = 0; i < tokens.size(); i++) {
            String key = tokens.get(i).key(ignore);
            if (key != null) {
                keys[count] = interner.intern(key);
                displayIndex[count] = i;
                count++;
            }
        }
        return new PreparedSide(
                List.copyOf(tokens), List.copyOf(paragraphIds),
                java.util.Arrays.copyOf(keys, count), java.util.Arrays.copyOf(displayIndex, count));
    }

    KeySequence sequence() {
        return new KeySequence(keys);
    }

    int comparisonCount() {
        return keys.length;
    }

    int size() {
        return tokens.size();
    }

    /** Display index of comparison token {@code c}, or the token count past the last one. */
    int display(int c) {
        return c < keys.length ? displayIndex[c] : tokens.size();
    }

    String text(int from, int to) {
        StringBuilder out = new StringBuilder();
        for (int i = from; i < to; i++) {
            out.append(tokens.get(i).text());
        }
        return out.toString();
    }
}
