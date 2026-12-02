package com.arthenica.differentic.diff;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * One display token. Joining the texts of a paragraph's tokens reproduces the paragraph exactly.
 *
 * @param afterNumbering a whitespace token that directly follows a numbering marker; it also belongs
 *     to the numbering category
 */
record DiffToken(Type type, String text, boolean afterNumbering) {

    enum Type {
        WORD,
        WHITESPACE,
        PUNCTUATION,
        SYMBOL,
        NUMBERING,
        /** Structural boundary between two paragraphs of a section; never ignored. */
        BREAK
    }

    static final DiffToken BREAK = new DiffToken(Type.BREAK, "", false);

    DiffToken {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(text, "text");
    }

    static DiffToken of(Type type, String text) {
        return new DiffToken(type, text, false);
    }

    boolean isBreak() {
        return type == Type.BREAK;
    }

    /** The Ignore categories this token belongs to. */
    Set<IgnoreCategory> categories() {
        return switch (type) {
            case WHITESPACE -> afterNumbering
                    ? EnumSet.of(IgnoreCategory.WHITESPACE, IgnoreCategory.NUMBERING)
                    : EnumSet.of(IgnoreCategory.WHITESPACE);
            case PUNCTUATION -> EnumSet.of(IgnoreCategory.PUNCTUATION);
            case NUMBERING -> EnumSet.of(IgnoreCategory.NUMBERING);
            case WORD, SYMBOL, BREAK -> EnumSet.noneOf(IgnoreCategory.class);
        };
    }

    /**
     * The comparison key under the given settings, or {@code null} when the token leaves the
     * comparison. Keys carry a type prefix, so tokens of different types never compare equal.
     */
    String key(IgnoreSettings ignore) {
        for (IgnoreCategory category : categories()) {
            if (ignore.ignores(category)) {
                return null;
            }
        }
        return switch (type) {
            case BREAK -> "B";
            case WORD -> "W" + (ignore.ignores(IgnoreCategory.CASE) ? lower(text) : text);
            case NUMBERING -> "N" + normalizeMarker(text, ignore);
            case WHITESPACE -> "S" + text;
            case PUNCTUATION -> "P" + text;
            case SYMBOL -> "Y" + text;
        };
    }

    static String normalizeMarker(String marker, IgnoreSettings ignore) {
        String value = ignore.ignores(IgnoreCategory.PUNCTUATION) ? stripPunctuation(marker) : marker;
        return ignore.ignores(IgnoreCategory.CASE) ? lower(value) : value;
    }

    static String lower(String text) {
        return text.toLowerCase(Locale.ROOT);
    }

    static String stripPunctuation(String text) {
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints().filter(cp -> !WordTokenizer.isPunctuation(cp)).forEach(out::appendCodePoint);
        return out.toString();
    }
}
